package com.bonsai.departsync

import android.util.AtomicFile
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException

/**
 * The targets that the user set up on the watch, kept in [file] in the form
 * of a targets file.
 */
class SavedTargets(file: File) {
    // A write replaces the file in one step, so a write that is cut short leaves the old list.
    private val file = AtomicFile(file)

    /**
     * The saved targets; none without the file.  A file that cannot be read
     * counts as none, so that the app still starts; the next write replaces
     * it.
     */
    fun read(): List<Target> = try {
        if (file.baseFile.exists()) targetsFromJson(file.readFully().decodeToString()).orEmpty() else emptyList()
    } catch (e: IOException) {
        unreadable(e)
    } catch (e: IllegalArgumentException) {
        unreadable(e)
    }

    private fun unreadable(e: Exception): List<Target> {
        // The cause's text can quote the file, and so a stop: it stays out of the log.
        Log.w(LOG_TAG, "the saved targets cannot be read: ${e.javaClass.simpleName}")
        return emptyList()
    }

    /**
     * Replaces the saved targets by [targets].  Throws an IOException when
     * the new file cannot be made or written.  Android's AtomicFile reports
     * no failure of the last step, which puts the new file in the place of
     * the old one; the old list then stays.
     */
    fun write(targets: List<Target>) {
        if (targets.isEmpty()) {
            file.delete()
            return
        }
        val stream = file.startWrite()
        try {
            stream.write(targetsToJson(targets).toByteArray())
            file.finishWrite(stream)
        } catch (e: IOException) {
            file.failWrite(stream)
            throw e
        }
    }
}

/**
 * The app's targets: [built], which the app was built with, and then those
 * that the user set up on the watch, which [store] keeps.  The app's screen
 * follows a change of the list.
 */
class TargetList(private val built: List<Target>, private val store: SavedTargets) {
    private var saved by mutableStateOf(store.read())

    /**
     * All targets.  A saved target takes the place of a build target that is
     * the same entry, so that a stop does not list one destination twice.
     */
    val all: List<Target>
        get() = built.filter { one -> saved.none { it.isSameEntryAs(one) } } + saved

    /** The user set up [target] on the watch, so the user can rename and remove it there. */
    fun isSaved(target: Target): Boolean = target in saved

    /** Saves [target].  It takes the place of a saved target that is the same entry. */
    fun save(target: Target) = replaceSaved(saved.filterNot { it.isSameEntryAs(target) } + target)

    /**
     * Gives the saved target [target] the destination name [name], and
     * returns the target under that name.  The target keeps its place among
     * the saved targets.
     *
     * Returns null and changes nothing when another target of the list
     * leaves from the same stop under that name: the two would be one
     * entry.  The same holds for a [target] that is not saved.
     */
    fun rename(target: Target, name: String): Target? {
        val renamed = target.copy(destination = name)
        if (target !in saved || all.any { it != target && it.isSameEntryAs(renamed) }) return null
        replaceSaved(saved.map { if (it == target) renamed else it })
        return renamed
    }

    /** Removes the saved target [target]. */
    fun remove(target: Target) = replaceSaved(saved - target)

    /**
     * Gives the saved targets of [agency] the colours of [colours] for
     * their lines; see [Target.withColours].  The server keeps one colour
     * for a line of an agency, so a colour that came with one target's
     * departures holds for the line in every target.
     *
     * Returns the targets that have changed, each under the target that it
     * was; none, and nothing is written, when the saved targets have those
     * colours already.  A build target keeps its colours: the app cannot
     * write the targets of the build.
     */
    fun recolour(agency: String, colours: Map<String, Long>): Map<Target, Target> {
        val recoloured = saved.filter { it.agency == agency }
            .associateWith { it.withColours(colours) }
            .filter { (was, now) -> was != now }
        if (recoloured.isNotEmpty()) replaceSaved(saved.map { recoloured[it] ?: it })
        return recoloured
    }

    /**
     * When the file cannot be written, the change holds until the app is
     * closed: the user goes on with the list as the screen shows it.
     */
    private fun replaceSaved(targets: List<Target>) {
        saved = targets
        try {
            store.write(targets)
        } catch (e: IOException) {
            Log.w(LOG_TAG, "the saved targets cannot be written", e)
        }
    }
}
