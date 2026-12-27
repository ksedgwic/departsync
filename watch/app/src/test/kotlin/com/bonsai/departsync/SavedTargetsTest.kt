package com.bonsai.departsync

import android.app.Application
import android.content.pm.ApplicationInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException

/** The file of the targets set up on the watch, and the app's list of targets with them. */
@RunWith(RobolectricTestRunner::class)
class SavedTargetsTest {
    private val directory = ApplicationProvider.getApplicationContext<Application>().filesDir
    private val file = File(directory, "targets.json")
    private val store = SavedTargets(file)

    @Test
    fun withoutTheFileThereAreNoSavedTargets() {
        assertEquals(emptyList<Target>(), store.read())
        assertFalse(file.exists())
    }

    @Test
    fun whatIsWrittenIsReadBackInItsOrder() {
        store.write(listOf(TO_LAKE, TO_HARBOR))

        assertEquals(listOf(TO_LAKE, TO_HARBOR), store.read())
        // Another object for the same file, as after the app was closed.
        assertEquals(listOf(TO_LAKE, TO_HARBOR), SavedTargets(file).read())
    }

    @Test
    fun theFileHasTheFormOfATargetsFile() {
        store.write(SAMPLE_TARGETS)

        assertEquals(SAMPLE_TARGETS, targetsFromJson(file.readText()))
    }

    @Test
    fun aWriteReplacesTheList() {
        store.write(listOf(TO_LAKE, TO_HARBOR))
        store.write(listOf(TO_DEPOT))

        assertEquals(listOf(TO_DEPOT), store.read())
    }

    @Test
    fun writingNoTargetsTakesTheFileAway() {
        store.write(listOf(TO_LAKE))
        store.write(emptyList())

        assertFalse(file.exists())
        assertEquals(emptyList<Target>(), store.read())
    }

    @Test
    fun aFileThatCannotBeReadCountsAsNoTargetsAndTheNextWriteReplacesIt() {
        // The third is a file without targets, which the app does not write: it removes the file.
        for (text in listOf("not JSON", """[{"stop": []}]""", "[]", "")) {
            file.writeText(text)
            assertEquals(text, emptyList<Target>(), store.read())
        }

        store.write(listOf(TO_LAKE))
        assertEquals(listOf(TO_LAKE), store.read())
    }

    @Test
    fun aWriteLeavesNoOtherFileBehind() {
        store.write(listOf(TO_LAKE))
        store.write(listOf(TO_LAKE, TO_HARBOR))

        assertEquals(listOf("targets.json"), directory.list()!!.toList())
    }

    @Test
    fun theAppsListIsTheBuiltTargetsAndThenTheSavedOnes() {
        store.write(listOf(TO_DEPOT))
        val targets = TargetList(listOf(TO_HARBOR, TO_HILLS), store)

        assertEquals(listOf(TO_HARBOR, TO_HILLS, TO_DEPOT), targets.all)
        assertTrue(targets.isSaved(TO_DEPOT))
        assertFalse(targets.isSaved(TO_HARBOR))
    }

    @Test
    fun aSavedTargetIsKeptInTheFile() {
        val targets = TargetList(listOf(TO_HARBOR), store)
        targets.save(TO_LAKE)
        targets.save(TO_DEPOT)

        assertEquals(listOf(TO_HARBOR, TO_LAKE, TO_DEPOT), targets.all)
        assertTrue(targets.isSaved(TO_LAKE))
        assertEquals(listOf(TO_LAKE, TO_DEPOT), store.read())
        // The list of an app that is opened again.
        assertEquals(listOf(TO_HARBOR, TO_LAKE, TO_DEPOT), TargetList(listOf(TO_HARBOR), store).all)
    }

    @Test
    fun aSavedTargetTakesThePlaceOfTheSameEntry() {
        val withOtherLines = TO_HARBOR.copy(lines = TO_HARBOR.lines + ("9" to TO_HARBOR.lines.getValue("7")))
        val targets = TargetList(listOf(TO_HARBOR, TO_HILLS), store)

        // Of a build target: the stop does not list the destination twice.
        targets.save(withOtherLines)
        assertEquals(listOf(TO_HILLS, withOtherLines), targets.all)

        // Of a saved target: the later answer of the server stays.
        targets.save(TO_HARBOR)
        assertEquals(listOf(TO_HILLS, TO_HARBOR), targets.all)
        assertEquals(listOf(TO_HARBOR), store.read())
        assertTrue(targets.isSaved(TO_HARBOR))
    }

    @Test
    fun aRenamedTargetKeepsItsPlaceAndItsNameIsKeptInTheFile() {
        val toThePier = TO_LAKE.copy(destination = "Pier")
        val targets = TargetList(listOf(TO_HARBOR), store)
        targets.save(TO_HILLS)
        targets.save(TO_LAKE)
        targets.save(TO_DEPOT)

        assertEquals(toThePier, targets.rename(TO_LAKE, "Pier"))
        assertEquals(listOf(TO_HARBOR, TO_HILLS, toThePier, TO_DEPOT), targets.all)
        assertTrue(targets.isSaved(toThePier))
        assertFalse(targets.isSaved(TO_LAKE))
        assertEquals(listOf(TO_HILLS, toThePier, TO_DEPOT), store.read())
        // The list of an app that is opened again.
        assertEquals(listOf(TO_HARBOR, TO_HILLS, toThePier, TO_DEPOT), TargetList(listOf(TO_HARBOR), store).all)

        // The name that it has is free for it.
        assertEquals(toThePier, targets.rename(toThePier, "Pier"))
        assertEquals(listOf(TO_HILLS, toThePier, TO_DEPOT), store.read())
    }

    @Test
    fun aTargetDoesNotTakeTheNameOfAnotherAtTheSameStop() {
        // Three targets leave from the market: one of the build, two saved.  One leaves from another stop.
        val toTheZoo = targetTo("Zoo", "Market", MARKET)
        val fromAnotherStop = TO_DEPOT.copy(stopId = "55556")
        val targets = TargetList(listOf(TO_HILLS), store)
        targets.save(TO_LAKE)
        targets.save(toTheZoo)
        targets.save(fromAnotherStop)

        // Of a build target, and of a saved target.
        assertNull(targets.rename(TO_LAKE, "Hills"))
        assertNull(targets.rename(TO_LAKE, "Zoo"))
        assertEquals(listOf(TO_HILLS, TO_LAKE, toTheZoo, fromAnotherStop), targets.all)
        assertEquals(listOf(TO_LAKE, toTheZoo, fromAnotherStop), store.read())

        // At another stop the name is free.
        assertEquals(fromAnotherStop.copy(destination = "Hills"), targets.rename(fromAnotherStop, "Hills"))
        assertEquals(listOf(TO_LAKE, toTheZoo, fromAnotherStop.copy(destination = "Hills")), store.read())
    }

    @Test
    fun aBuildTargetIsNotRenamed() {
        val targets = TargetList(listOf(TO_HARBOR), store)
        targets.save(TO_LAKE)

        assertNull(targets.rename(TO_HARBOR, "Pier"))
        assertEquals(listOf(TO_HARBOR, TO_LAKE), targets.all)
        assertEquals(listOf(TO_LAKE), store.read())
    }

    @Test
    fun aBuildTargetInThePlaceOfTheRenamedOneComesBack() {
        val withOtherLines = TO_HARBOR.copy(lines = TO_HARBOR.lines + ("9" to TO_HARBOR.lines.getValue("7")))
        val targets = TargetList(listOf(TO_HARBOR), store)
        targets.save(withOtherLines)
        assertEquals(listOf(withOtherLines), targets.all)

        val renamed = targets.rename(withOtherLines, "Pier")
        assertEquals(withOtherLines.copy(destination = "Pier"), renamed)
        assertEquals(listOf(TO_HARBOR, renamed), targets.all)
        // The build target has its name now, so the saved one does not get it back.
        assertNull(targets.rename(renamed!!, "Harbor"))
    }

    @Test
    fun targetsAreTheSameEntryByTheirStopAndDestination() {
        assertTrue(TO_HILLS.isSameEntryAs(TO_HILLS.copy(via = "tram", lines = emptyMap(), secondsToPlatform = 60)))
        // The two leave from one stop.
        assertFalse(TO_HILLS.isSameEntryAs(TO_LAKE))
        assertFalse(TO_HILLS.isSameEntryAs(TO_HILLS.copy(stopId = "55556")))
        assertFalse(TO_HILLS.isSameEntryAs(TO_HILLS.copy(agency = "YY")))
    }

    @Test
    fun aRemovedTargetIsGoneFromTheFileAndABuiltOneInItsPlaceComesBack() {
        val withOtherLines = TO_HARBOR.copy(lines = TO_HARBOR.lines + ("9" to TO_HARBOR.lines.getValue("7")))
        val targets = TargetList(listOf(TO_HARBOR), store)
        targets.save(withOtherLines)
        targets.save(TO_LAKE)

        targets.remove(TO_LAKE)
        assertEquals(listOf(withOtherLines), targets.all)
        assertEquals(listOf(withOtherLines), store.read())

        targets.remove(withOtherLines)
        assertEquals(listOf(TO_HARBOR), targets.all)
        assertFalse(file.exists())
    }

    /** A directory where the store makes its new file, so that no write can start. */
    private fun blockWrites() {
        val inTheWay = File(directory, "targets.json.new")
        assertTrue(inTheWay.mkdir() && File(inTheWay, "kept").createNewFile())
    }

    @Test
    fun aWriteThatCannotStartThrowsAndLeavesTheOldList() {
        store.write(listOf(TO_HARBOR))
        blockWrites()

        assertThrows(IOException::class.java) { store.write(listOf(TO_LAKE)) }
        assertEquals(listOf(TO_HARBOR), store.read())
    }

    @Test
    fun whenTheFileCannotBeWrittenTheChangeHoldsWhileTheAppIsOpen() {
        blockWrites()
        val targets = TargetList(listOf(TO_HARBOR), store)

        targets.save(TO_LAKE)
        assertEquals(listOf(TO_HARBOR, TO_LAKE), targets.all)
        assertTrue(targets.isSaved(TO_LAKE))
        targets.remove(TO_LAKE)
        assertEquals(listOf(TO_HARBOR), targets.all)

        targets.save(TO_LAKE)
        val toThePier = targets.rename(TO_LAKE, "Pier")
        assertEquals(listOf(TO_HARBOR, TO_LAKE.copy(destination = "Pier")), targets.all)
        assertTrue(targets.isSaved(toThePier!!))
        // After the app was closed, the target is gone.
        assertEquals(listOf(TO_HARBOR), TargetList(listOf(TO_HARBOR), store).all)
    }

    @Test
    fun theAppsFilesAreInNoBackup() {
        val app = ApplicationProvider.getApplicationContext<Application>()

        assertEquals(0, app.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
    }
}
