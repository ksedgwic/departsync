package com.bonsai.departsync

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.IOException

/**
 * The app's copies of the agencies' logos, with a stand-in for the server.
 * The logos are made up: a logo is told from another one by its width.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LogosTest {
    private val directory = File(ApplicationProvider.getApplicationContext<Application>().filesDir, "logos")

    /** The server's logo files, each under its agency's code. */
    private val atServer = mutableMapOf("BA" to plainLogoFile(40, 20, 0xFF0099D8))

    /** The server cannot be reached. */
    private var offline = false

    /** The agencies whose logos the server was asked for. */
    private val asked = mutableListOf<String>()

    /**
     * The system's time when the test starts.  It is a minute after the
     * real time, so that a file that the test writes is not from the future.
     * A test moves the time on by adding to it; the time also goes on with
     * the test's clock.
     */
    private var time = System.currentTimeMillis() + 60_000

    private fun TestScope.logos() = Logos(
        directory,
        fetch = { agency ->
            asked += agency
            if (offline) throw IOException("no server")
            atServer[agency]
        },
        timeMillis = { time + testScheduler.currentTime },
        io = StandardTestDispatcher(testScheduler),
    )

    private val kept get() = File(directory, "BA.png")

    @Test
    fun theFirstTimeTheServerIsAskedAndItsFileIsKept() = runTest {
        val logos = logos()
        assertNull(logos.of("BA"))

        logos.keepCurrent("BA")

        assertEquals(listOf("BA"), asked)
        assertEquals(40 to 20, logos.of("BA")?.let { it.width to it.height })
        assertArrayEquals(atServer["BA"], kept.readBytes())
        assertEquals(listOf("BA.png"), directory.list()?.toList())
    }

    @Test
    fun aCopyThatIsCurrentIsNotAskedForAgain() = runTest {
        val logos = logos()
        logos.keepCurrent("BA")

        logos.keepCurrent("BA")
        time += LOGO_KEPT_MILLIS / 2
        logos.keepCurrent("BA")

        assertEquals(listOf("BA"), asked)
    }

    @Test
    fun afterTheAppWasClosedTheKeptLogoIsShownWithoutARequest() = runTest {
        logos().keepCurrent("BA")
        // The server has another logo by now.  A copy that is current is not compared with it.
        atServer["BA"] = plainLogoFile(60, 20, 0xFF0099D8)

        val logos = logos()
        assertNull(logos.of("BA"))
        logos.keepCurrent("BA")

        assertEquals(40, logos.of("BA")?.width)
        assertEquals(listOf("BA"), asked)
    }

    @Test
    fun aCopyOfADayIsAskedForAgain() = runTest {
        val logos = logos()
        logos.keepCurrent("BA")
        atServer["BA"] = plainLogoFile(60, 20, 0xFF0099D8)

        kept.setLastModified(time - LOGO_KEPT_MILLIS + 1_000)
        logos.keepCurrent("BA")
        assertEquals(listOf("BA"), asked)

        kept.setLastModified(time - LOGO_KEPT_MILLIS)
        logos.keepCurrent("BA")
        assertEquals(listOf("BA", "BA"), asked)
        assertEquals(60, logos.of("BA")?.width)
        assertArrayEquals(atServer["BA"], kept.readBytes())

        // The new copy has a new date.
        logos.keepCurrent("BA")
        assertEquals(listOf("BA", "BA"), asked)
    }

    @Test
    fun aCopyWithADateInTheFutureIsAskedForAgain() = runTest {
        val logos = logos()
        logos.keepCurrent("BA")

        // The system's time was set back.
        kept.setLastModified(time + 1_000)
        logos.keepCurrent("BA")

        assertEquals(listOf("BA", "BA"), asked)
    }

    @Test
    fun anAgencyWithoutALogoAtTheServerIsAskedForOnceADay() = runTest {
        val logos = logos()

        logos.keepCurrent("AC")
        logos.keepCurrent("AC")
        // Also after the app was closed.
        logos().keepCurrent("AC")

        assertNull(logos.of("AC"))
        assertEquals(listOf("AC"), asked)
        assertEquals(0L, File(directory, "AC.png").length())

        // The server has got the logo since.
        atServer["AC"] = plainLogoFile(70, 30, 0xFF006F53)
        time += LOGO_KEPT_MILLIS
        logos.keepCurrent("AC")

        assertEquals(listOf("AC", "AC"), asked)
        assertEquals(70, logos.of("AC")?.width)
    }

    @Test
    fun aLogoThatTheServerHasNoMoreIsNotShownAnyMore() = runTest {
        val logos = logos()
        logos.keepCurrent("BA")
        atServer.remove("BA")

        time += LOGO_KEPT_MILLIS
        logos.keepCurrent("BA")

        assertNull(logos.of("BA"))
        assertEquals(0L, kept.length())
        // Nor after the app was closed.
        val later = logos()
        later.keepCurrent("BA")
        assertNull(later.of("BA"))
    }

    @Test
    fun withoutTheServerTheOlderCopyIsShownAndTheRequestIsMadeAgain() = runTest {
        logos().keepCurrent("BA")
        atServer["BA"] = plainLogoFile(60, 20, 0xFF0099D8)
        time += LOGO_KEPT_MILLIS
        offline = true
        asked.clear()

        val logos = logos()
        val keeping = launch { logos.keepCurrent("BA") }
        runCurrent()
        assertEquals(40, logos.of("BA")?.width)
        assertEquals(listOf("BA"), asked)

        advanceTimeBy(LOGO_RETRY_MILLIS - 1)
        assertEquals(listOf("BA"), asked)
        advanceTimeBy(2)
        assertEquals(listOf("BA", "BA"), asked)
        assertTrue(keeping.isActive)

        offline = false
        advanceTimeBy(LOGO_RETRY_MILLIS)
        assertEquals(listOf("BA", "BA", "BA"), asked)
        assertEquals(60, logos.of("BA")?.width)
        assertTrue(keeping.isCompleted)
    }

    @Test
    fun aCallerThatIsCancelledLeavesTheLogoToTheNextOne() = runTest {
        offline = true
        val logos = logos()
        val keeping = launch { logos.keepCurrent("BA") }
        runCurrent()
        assertEquals(listOf("BA"), asked)
        assertNull(logos.of("BA"))

        keeping.cancelAndJoin()
        // No request is left behind.
        advanceTimeBy(10 * LOGO_RETRY_MILLIS)
        assertEquals(listOf("BA"), asked)

        offline = false
        logos.keepCurrent("BA")
        assertEquals(40, logos.of("BA")?.width)
    }

    @Test
    fun twoCallersAtOnceMakeOneRequest() = runTest {
        val logos = logos()

        val first = launch { logos.keepCurrent("BA") }
        val second = launch { logos.keepCurrent("BA") }
        val other = launch { logos.keepCurrent("AC") }
        advanceTimeBy(1)

        assertTrue(first.isCompleted && second.isCompleted && other.isCompleted)
        assertEquals(listOf("AC", "BA"), asked.sorted())
    }

    @Test
    fun oneAgencysFailingRequestDoesNotHoldAnothers() = runTest {
        // The stand-in fails for BART alone.
        val logos = Logos(
            directory,
            fetch = { agency -> if (agency == "BA") throw IOException("no answer") else plainLogoFile(70, 30, 0xFF006F53) },
            timeMillis = { time + testScheduler.currentTime },
            io = StandardTestDispatcher(testScheduler),
        )
        val failing = launch { logos.keepCurrent("BA") }
        runCurrent()

        logos.keepCurrent("AC")

        assertEquals(70, logos.of("AC")?.width)
        failing.cancelAndJoin()
    }

    @Test
    fun aFileThatIsNoPictureIsKeptAsNoLogo() = runTest {
        atServer["BA"] = "<html>not found</html>".toByteArray()
        val logos = logos()

        logos.keepCurrent("BA")
        logos.keepCurrent("BA")

        assertNull(logos.of("BA"))
        assertEquals(listOf("BA"), asked)
        assertEquals(0L, kept.length())
    }

    @Test
    fun aPictureWithTooManyPixelsOnASideIsNoLogo() = runTest {
        atServer["BA"] = plainLogoFile(MAX_LOGO_SIDE, 4, 0xFF0099D8)
        atServer["AC"] = plainLogoFile(MAX_LOGO_SIDE + 1, 4, 0xFF006F53)
        atServer["SF"] = plainLogoFile(4, MAX_LOGO_SIDE + 1, 0xFFBF2B45)
        val logos = logos()

        for (agency in atServer.keys) logos.keepCurrent(agency)

        assertEquals(MAX_LOGO_SIDE, logos.of("BA")?.width)
        assertNull(logos.of("AC"))
        assertNull(logos.of("SF"))
    }

    @Test
    fun noRequestIsMadeForWhatIsNoAgencyCode() = runTest {
        val logos = logos()

        for (agency in listOf("", "../BA", "BA/..", "B A", "BA.png", "ABCDEFGHI", "BÄ", "B\u0000")) {
            logos.keepCurrent(agency)
            assertNull(logos.of(agency))
        }

        assertEquals(emptyList<String>(), asked)
        assertFalse(directory.exists())
        assertFalse(File(directory.parentFile, "BA.png").exists())
    }

    @Test
    fun whenTheCopyCannotBeWrittenTheLogoIsShownAndAskedForTheNextTime() = runTest {
        // A file stands where the directory would be.
        directory.writeText("in the way")
        val logos = logos()

        logos.keepCurrent("BA")
        assertEquals(40, logos.of("BA")?.width)
        assertEquals(listOf("BA"), asked)

        logos.keepCurrent("BA")
        assertEquals(listOf("BA", "BA"), asked)
    }

    @Test
    fun aLogoWhoseCopyCouldNotBeWrittenStaysWhileItIsAskedForAgain() = runTest {
        directory.writeText("in the way")
        val logos = logos()
        logos.keepCurrent("BA")
        offline = true

        val keeping = launch { logos.keepCurrent("BA") }
        runCurrent()

        // The kept file is read once.  A second look for it would find none and take the logo away.
        assertEquals(listOf("BA", "BA"), asked)
        assertEquals(40, logos.of("BA")?.width)
        keeping.cancelAndJoin()
    }

    @Test
    fun aCopyThatCannotBeWrittenWholeLeavesTheOlderCopy() = runTest {
        val logos = logos()
        logos.keepCurrent("BA")
        val older = kept.readBytes()
        atServer["BA"] = plainLogoFile(60, 20, 0xFF0099D8)
        time += LOGO_KEPT_MILLIS
        // The new copy is written beside the kept file first.  A directory stands in its place.
        File(directory, "BA.png.new").mkdir()

        logos.keepCurrent("BA")

        assertEquals(60, logos.of("BA")?.width)
        assertArrayEquals(older, kept.readBytes())
    }

    @Test
    fun aKeptFileThatIsNoPictureIsNoLogo() = runTest {
        directory.mkdirs()
        kept.writeText("not a picture")
        kept.setLastModified(time - 1_000)
        val logos = logos()

        logos.keepCurrent("BA")

        assertNull(logos.of("BA"))
        // It is asked for when it is a day old, as a copy that is one.
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun theTimesAndLimitsAreTheOnesInTheReadme() {
        assertEquals(24 * 60 * 60 * 1000L, LOGO_KEPT_MILLIS)
        assertEquals(60 * 1000L, LOGO_RETRY_MILLIS)
        assertEquals(65536, MAX_LOGO_BYTES)
        assertEquals(512, MAX_LOGO_SIDE)
    }

    @Test
    fun anAgencyCodeIsMadeOfLettersAndDigitsAtMostEight() {
        for (code in listOf("BA", "AC", "ba", "3D", "A", "ABCDEFGH")) assertTrue(code, isAgencyCode(code))
        for (code in listOf("", "ABCDEFGHI", "B A", "B-A", "B.A", "B/A", "BÄ", "ＢＡ", "٣")) assertFalse(code, isAgencyCode(code))
    }
}
