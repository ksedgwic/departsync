package com.bonsai.departsync

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.ByteArrayOutputStream

/*
 * Made-up logos for the tests: a rectangle in one colour.  The repository
 * holds no agency's logo.  A test that makes one runs with Robolectric's
 * native graphics, which draw and read real pictures.
 */

/** The colour of the tests' made-up logo, where a test looks for it in a picture. */
internal const val LOGO_BLUE = 0xFF0099D8

/** A logo of [width] by [height] pixels in [colour], which is 0xAARRGGBB. */
internal fun plainLogo(width: Int, height: Int, colour: Long): ImageBitmap =
    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(colour.toInt()) }.asImageBitmap()

/** The bytes of a PNG file with a picture of [width] by [height] pixels in [colour], which is 0xAARRGGBB. */
internal fun plainLogoFile(width: Int, height: Int, colour: Long): ByteArray {
    val picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(colour.toInt()) }
    return ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}
