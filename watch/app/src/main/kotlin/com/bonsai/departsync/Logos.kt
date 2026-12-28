package com.bonsai.departsync

import android.graphics.BitmapFactory
import android.util.AtomicFile
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** The directory in the app's own storage that keeps the agencies' logos. */
internal const val LOGOS_DIRECTORY = "logos"

/** The app asks the server again for a logo that it has kept for this long. */
internal const val LOGO_KEPT_MILLIS = 24 * 60 * 60 * 1000L

/** After a request for a logo that failed, the next one is made this much later. */
internal const val LOGO_RETRY_MILLIS = 60_000L

/**
 * The app draws no logo that is wider or higher than this many pixels.  On a
 * screen of 384 pixels a logo is drawn about 25 pixels high.
 */
internal const val MAX_LOGO_SIDE = 512

/** The longest agency code, as at the server. */
private const val MAX_AGENCY_LENGTH = 8

/**
 * The agencies' logos.  The server has them, and the app keeps a copy of
 * each one it has asked for in [directory], one file for each agency.  So a
 * logo is on the screen before the server answers, and without the server.
 *
 * A copy is asked for again after a day, which brings a logo that the
 * server got or changed since.  For an agency without a logo the app keeps
 * an empty file, so that it asks once a day and not each time.
 *
 * [fetch] asks the server; see [LogoClient.fetch].  [timeMillis] is the
 * system's time, which a file's date is in; the wait before a request is
 * made again goes by it too.  The files are read and written on [io].
 */
class Logos(
    private val directory: File,
    private val fetch: suspend (agency: String) -> ByteArray?,
    private val timeMillis: () -> Long = System::currentTimeMillis,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /** What the app knows of one agency's logo.  [file] keeps the copy. */
    private class Copy(file: File) {
        // A write replaces the file in one step, so a write that is cut short leaves the older copy.
        val file = AtomicFile(file)

        /** Held while the copy is made current, so that two callers make one request. */
        val lock = Mutex()

        /** The kept file has been read since the app started. */
        var read = false
    }

    private val copies = ConcurrentHashMap<String, Copy>()
    private val images = mutableStateMapOf<String, ImageBitmap>()

    /**
     * The logo of the agency with the code [agency], or null while the app
     * has none.  A composable that reads it is drawn again when that changes.
     */
    fun of(agency: String): ImageBitmap? = images[agency]

    /**
     * Makes the app's copy of [agency]'s logo current, and returns when it
     * is.  First it reads the kept file, so that [of] gives the logo.  Then
     * it asks the server, when the app has no copy or the copy is older
     * than [LOGO_KEPT_MILLIS].  A request that fails is made again after
     * [LOGO_RETRY_MILLIS], until the caller is cancelled.
     *
     * An [agency] that is no agency code has no logo, and no request is
     * made for it.
     */
    suspend fun keepCurrent(agency: String) {
        // The code becomes the name of the kept file.
        if (!isAgencyCode(agency)) return
        val copy = copies.getOrPut(agency) { Copy(File(directory, "$agency.png")) }
        copy.lock.withLock {
            if (!copy.read) {
                show(agency, withContext(io) { kept(copy.file)?.let(::logoImage) })
                copy.read = true
            }
            while (withContext(io) { !isCurrent(copy.file.baseFile) }) {
                try {
                    val bytes = fetch(agency)
                    val image = withContext(io) { bytes?.let(::logoImage) }
                    if (bytes != null && image == null) Log.w(LOG_TAG, "the server's logo of $agency is no picture that the app draws")
                    show(agency, image)
                    // A file that the app cannot draw is kept as no logo.
                    withContext(io) { keep(agency, copy.file, bytes.takeIf { image != null }) }
                    return
                } catch (e: IOException) {
                    if (BuildConfig.DEBUG) Log.d(LOG_TAG, "the request for the logo of $agency failed: $e")
                    waitUntil(timeMillis() + LOGO_RETRY_MILLIS, timeMillis)
                }
            }
        }
    }

    private fun show(agency: String, image: ImageBitmap?) {
        if (image == null) images.remove(agency) else images[agency] = image
    }

    /** The bytes of the kept [file].  Null without the file, and for the empty file of an agency without a logo. */
    private fun kept(file: AtomicFile): ByteArray? = try {
        if (file.baseFile.isFile) file.readFully().takeIf { it.isNotEmpty() } else null
    } catch (e: IOException) {
        Log.w(LOG_TAG, "a kept logo cannot be read", e)
        null
    }

    /** [file] is there and was written within the last [LOGO_KEPT_MILLIS].  A date in the future is not current. */
    private fun isCurrent(file: File): Boolean = file.isFile && timeMillis() - file.lastModified() in 0..<LOGO_KEPT_MILLIS

    /**
     * Writes [bytes] to [file], the copy of [agency]'s logo, or an empty
     * file for null.  When the file cannot be written, the older copy stays,
     * and the app asks for the logo again the next time it is shown.
     */
    private fun keep(agency: String, file: AtomicFile, bytes: ByteArray?) {
        try {
            val stream = file.startWrite()
            try {
                stream.write(bytes ?: ByteArray(0))
                file.finishWrite(stream)
            } catch (e: IOException) {
                file.failWrite(stream)
                throw e
            }
        } catch (e: IOException) {
            // The logo is on the screen; only the copy is missing.
            Log.w(LOG_TAG, "the logo of $agency cannot be kept", e)
        }
    }
}

/**
 * The picture in [bytes], the bytes of a logo file.  Null when they hold no
 * picture that Android reads, or one of more than [MAX_LOGO_SIDE] pixels on
 * a side.
 */
internal fun logoImage(bytes: ByteArray): ImageBitmap? {
    // The size is read first, so that a large picture takes no memory.
    val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
    if (size.outWidth !in 1..MAX_LOGO_SIDE || size.outHeight !in 1..MAX_LOGO_SIDE) return null
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
}

/** Whether [code] can be an agency's code at the server: letters and digits, at most 8. */
internal fun isAgencyCode(code: String): Boolean =
    code.length in 1..MAX_AGENCY_LENGTH && code.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' }

/**
 * Gives the logo of the agency with the code `agency`, or null while the
 * app has none.  The caller is drawn again when the logo comes.
 */
typealias LogoOf = @Composable (agency: String) -> ImageBitmap?

/**
 * The logo of [agency] from [logos], or null while the app has none.  While
 * the caller is on the screen, the app's copy is made current; see
 * [Logos.keepCurrent].
 */
@Composable
fun logoFrom(logos: Logos, agency: String): ImageBitmap? {
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(logos, agency, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) { logos.keepCurrent(agency) }
    }
    return logos.of(agency)
}
