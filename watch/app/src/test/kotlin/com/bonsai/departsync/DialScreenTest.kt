package com.bonsai.departsync

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.bonsai.departsync.dial.DIAL_SIZE
import com.bonsai.departsync.dial.Line
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.IOException
import javax.imageio.ImageIO

/** The screen is a round one of 192 dp, 384 pixels across. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w192dp-h192dp-round-xhdpi")
class DialScreenTest {
    @get:Rule(order = 0)
    val composeActivity = ComposeActivityRule()

    @get:Rule(order = 1)
    val compose = createComposeRule()

    private val entrance = Position(37.8, -122.27)
    private val target = Target(
        listOf("19th Street", "Oakland"), "BART", "Richmond", "BA", listOf("900201"), mapOf("Red-N" to Line(0xFFE53935)),
        entrance, secondsToPlatform = 96,
    )
    private val fixes = MutableSharedFlow<Fix>(extraBufferCapacity = 8)

    /** Says whether the dial is on the screen: started, or only created. */
    private val screen = object : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }

    private fun show(state: Lifecycle.State) = compose.runOnUiThread { screen.registry.currentState = state }

    @Test
    fun itAsksAndMovesOnlyWhileItIsOnTheScreenAndAtOnceWhenItComesBack() {
        var asked = 0
        val fetch: suspend () -> DeparturesAnswer = {
            asked++
            DeparturesAnswer(serverTime = 1_000_000, departures = listOf(TimedDeparture("Red-N", 1_000_340)))
        }
        var clockReads = 0
        val clock = {
            clockReads++
            compose.mainClock.currentTime
        }
        compose.mainClock.autoAdvance = false
        show(Lifecycle.State.STARTED)
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides screen) {
                DialScreen(target, fetch, { WalkAnswer(804) }, clock, fixes, logo = null)
            }
        }

        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(1, asked)
        assertEquals(1, fixes.subscriptionCount.value)
        var before = clockReads
        compose.mainClock.advanceTimeBy(58_000)
        assertEquals(1, asked)
        // The dial moves once a second, and the wait for the next request
        // looks at the clock once a second.
        assertEquals(2 * 58.0, (clockReads - before).toDouble(), 2.0)
        compose.mainClock.advanceTimeBy(2_000)
        assertEquals(2, asked)

        // Off the screen for five minutes.
        show(Lifecycle.State.CREATED)
        before = clockReads
        compose.mainClock.advanceTimeBy(300_000)
        assertEquals(2, asked)
        assertEquals(before, clockReads)
        assertEquals(0, fixes.subscriptionCount.value)

        show(Lifecycle.State.STARTED)
        compose.mainClock.advanceTimeBy(10_000)
        assertEquals(3, asked)
        // The dial: one read at the start, one after the answer, then one a
        // second.  The request: one read for the answer, one for the time of
        // the next request, then one a second.
        assertEquals(2 * 12.0, (clockReads - before).toDouble(), 3.0)
        assertEquals(1, fixes.subscriptionCount.value)
    }

    @Test
    fun aFixPutsTheUsersMarkOnTheDial() {
        showWithoutDepartures()
        assertEquals(BLACK, usersBoxAtAQuarterOfAnHour())

        fixes.tryEmit(Fix(aQuarterOfAnHourAway, compose.mainClock.currentTime, accuracyMetres = 10f))
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(WHITE, usersBoxAtAQuarterOfAnHour())

        // No further fix: after half a minute the box is an outline.
        compose.mainClock.advanceTimeBy(31_000)
        assertEquals(BLACK, usersBoxAtAQuarterOfAnHour())
        assertEquals(WHITE, usersBoxAtAQuarterOfAnHour(fromItsEdge = 1.5f))
    }

    @Test
    fun aFixThatMayBeFarOffIsNotUsed() {
        showWithoutDepartures()
        fixes.tryEmit(Fix(aQuarterOfAnHourAway, compose.mainClock.currentTime, accuracyMetres = 101f))
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(BLACK, usersBoxAtAQuarterOfAnHour())

        fixes.tryEmit(Fix(aQuarterOfAnHourAway, compose.mainClock.currentTime, accuracyMetres = 100f))
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(WHITE, usersBoxAtAQuarterOfAnHour())

        // A later fix that is not used leaves the mark where it is.
        fixes.tryEmit(Fix(entrance, compose.mainClock.currentTime, accuracyMetres = 400f))
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(WHITE, usersBoxAtAQuarterOfAnHour())
    }

    @Test
    fun anOlderFixDoesNotReplaceANewerOne() {
        showWithoutDepartures()
        val now = compose.mainClock.currentTime
        fixes.tryEmit(Fix(aQuarterOfAnHourAway, now, accuracyMetres = 10f))
        fixes.tryEmit(Fix(entrance, now - 10_000, accuracyMetres = 10f))
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(WHITE, usersBoxAtAQuarterOfAnHour())
    }

    @Test
    fun afterFiveMinutesWithoutAFixTheMarkIsGone() {
        showWithoutDepartures()
        fixes.tryEmit(Fix(aQuarterOfAnHourAway, compose.mainClock.currentTime, accuracyMetres = 10f))
        compose.mainClock.advanceTimeBy(295_000)
        assertEquals(WHITE, usersBoxAtAQuarterOfAnHour(fromItsEdge = 1.5f))

        compose.mainClock.advanceTimeBy(10_000)
        assertEquals(BLACK, usersBoxAtAQuarterOfAnHour(fromItsEdge = 1.5f))
    }

    @Test
    fun theUsersBoxIsAnOutlineUntilTheWalkingRouteIsKnown() {
        val answer = CompletableDeferred<WalkAnswer>()
        showWithoutDepartures(route = { answer.await() })
        fixes.tryEmit(Fix(aQuarterOfAnHourAway, compose.mainClock.currentTime, accuracyMetres = 10f))
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(BLACK, usersBoxAtAQuarterOfAnHour())
        assertEquals(WHITE, usersBoxAtAQuarterOfAnHour(fromItsEdge = 1.5f))

        answer.complete(WalkAnswer(804))
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(WHITE, usersBoxAtAQuarterOfAnHour())
    }

    @Test
    fun theWalkingRouteMovesTheUsersMark() {
        val answer = CompletableDeferred<WalkAnswer>()
        showWithoutDepartures(route = { answer.await() })
        fixes.tryEmit(Fix(aQuarterOfAnHourAway, compose.mainClock.currentTime, accuracyMetres = 10f))
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(WHITE, usersBoxAtAQuarterOfAnHour(fromItsEdge = 1.5f))

        // The route takes half the rough time: the mark is at 498 s, not at 900 s.
        answer.complete(WalkAnswer(402))
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(BLACK, usersBoxAtAQuarterOfAnHour())
        assertEquals(BLACK, usersBoxAtAQuarterOfAnHour(fromItsEdge = 1.5f))
    }

    @Test
    fun withoutAnAnswerFromTheServerTheUsersBoxStaysAnOutline() {
        var asked = 0
        showWithoutDepartures(
            route = {
                asked++
                throw IOException("no server")
            },
        )
        // A fix every five seconds for 55 seconds.
        repeat(11) {
            fixes.tryEmit(Fix(aQuarterOfAnHourAway, compose.mainClock.currentTime, accuracyMetres = 10f))
            compose.mainClock.advanceTimeBy(5_000)
        }
        // The first request, and the next ones 15, 30 and 45 seconds after it.
        assertEquals(4, asked)
        assertEquals(BLACK, usersBoxAtAQuarterOfAnHour())
        assertEquals(WHITE, usersBoxAtAQuarterOfAnHour(fromItsEdge = 1.5f))
    }

    @Test
    fun withTheLogoOfTheTargetsAgencyTheCentreHasItOnAPlate() {
        logo = plainLogo(80, 40, 0xFF0099D8)
        showWithoutDepartures()

        // The plate of 34 units, the stop's two rows of 20, the destination's
        // of 28 and the notice's of 18, 4 units apart: the logo's middle is
        // 51 units above the dial's.
        assertEquals(0x0099D8, colourAboveTheMiddle(51f))
        // The plate is white around the logo, which is 26 units high.
        assertEquals(WHITE, colourAboveTheMiddle(51f + 15f))
        assertEquals(BLACK, colourAboveTheMiddle(51f + 19f))
    }

    @Test
    fun eachTimeTheDialComesToTheScreenItAsksForTheWalkingRouteOnce() {
        val askedFrom = mutableListOf<Position>()
        val secondAnswer = CompletableDeferred<WalkAnswer>()
        showWithoutDepartures(
            route = {
                askedFrom += it
                if (askedFrom.size == 1) WalkAnswer(804) else secondAnswer.await()
            },
        )
        fixes.tryEmit(Fix(aQuarterOfAnHourAway, compose.mainClock.currentTime, accuracyMetres = 10f))
        compose.mainClock.advanceTimeBy(5_000)
        // A later fix does not make a second request.
        val nearer = north(entrance, 790.0)
        fixes.tryEmit(Fix(nearer, compose.mainClock.currentTime, accuracyMetres = 10f))
        compose.mainClock.advanceTimeBy(5_000)
        assertEquals(listOf(aQuarterOfAnHourAway), askedFrom)

        // Off the screen for five minutes.  Back on it, the dial asks when
        // the next fix comes.
        show(Lifecycle.State.CREATED)
        compose.mainClock.advanceTimeBy(300_000)
        show(Lifecycle.State.STARTED)
        compose.mainClock.advanceTimeBy(2_000)
        assertEquals(listOf(aQuarterOfAnHourAway), askedFrom)

        val south = north(entrance, -804.0)
        fixes.tryEmit(Fix(south, compose.mainClock.currentTime, accuracyMetres = 10f))
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(listOf(aQuarterOfAnHourAway, south), askedFrom)
        // The route from the other place does not hold here: the box is an
        // outline until the new answer comes.
        assertEquals(BLACK, usersBoxAtAQuarterOfAnHour())
        assertEquals(WHITE, usersBoxAtAQuarterOfAnHour(fromItsEdge = 1.5f))

        secondAnswer.complete(WalkAnswer(804))
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(WHITE, usersBoxAtAQuarterOfAnHour())
    }

    @Test
    fun itTellsTheColoursOfEachNewAnswer() {
        val told = mutableListOf<Map<String, Long>>()
        var asked = 0
        val fetch: suspend () -> DeparturesAnswer = {
            asked++
            when (asked) {
                1 -> DeparturesAnswer(serverTime = 1_000_000, departures = listOf(TimedDeparture("Red-N", 1_000_340, "#f20000")))
                // A request that fails keeps the answer before it.
                2 -> throw IOException("no server")
                3 -> DeparturesAnswer(serverTime = 1_000_075, departures = listOf(TimedDeparture("Red-N", 1_000_340)))
                else -> DeparturesAnswer(serverTime = 1_000_075L + 60 * (asked - 3), departures = listOf(TimedDeparture("Red-N", 1_000_940, "#ff0000")))
            }
        }
        compose.mainClock.autoAdvance = false
        show(Lifecycle.State.STARTED)
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides screen) {
                DialScreen(target, fetch, { WalkAnswer(804) }, { compose.mainClock.currentTime }, fixes, logo = null, onColours = { told += it })
            }
        }

        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(listOf(mapOf("Red-N" to 0xFFF20000)), told)
        compose.mainClock.advanceTimeBy(POLL_MILLIS)
        assertEquals(2, asked)
        assertEquals(1, told.size)
        compose.mainClock.advanceTimeBy(RETRY_MILLIS)
        assertEquals(3, asked)
        assertEquals(listOf(mapOf("Red-N" to 0xFFF20000), emptyMap()), told)
        compose.mainClock.advanceTimeBy(POLL_MILLIS)
        assertEquals(4, asked)
        assertEquals(mapOf("Red-N" to 0xFFFF0000), told.last())
        assertEquals(3, told.size)
    }

    @Test
    fun theColoursGoToTheListenerOfTheMoment() {
        val first = mutableListOf<Map<String, Long>>()
        val second = mutableListOf<Map<String, Long>>()
        var listener: (Map<String, Long>) -> Unit by mutableStateOf({ first += it })
        var asked = 0
        val fetch: suspend () -> DeparturesAnswer = {
            asked++
            DeparturesAnswer(serverTime = 1_000_000L + 60 * asked, departures = listOf(TimedDeparture("Red-N", 1_000_940, "#f20000")))
        }
        compose.mainClock.autoAdvance = false
        show(Lifecycle.State.STARTED)
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides screen) {
                DialScreen(target, fetch, { WalkAnswer(804) }, { compose.mainClock.currentTime }, fixes, logo = null, onColours = listener)
            }
        }
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(1, first.size)

        // The screen is drawn again with another listener.  The requests go on, and the next answer goes to it.
        listener = { second += it }
        compose.mainClock.advanceTimeBy(POLL_MILLIS)
        assertEquals(2, asked)
        assertEquals(1, first.size)
        assertEquals(listOf(mapOf("Red-N" to 0xFFF20000)), second)
    }

    @Test
    fun withNewColoursOfTheTargetsLinesTheDialMakesNoRequestAgain() {
        var shown by mutableStateOf(target)
        var departuresAsked = 0
        val askedTo = mutableListOf<Position>()
        compose.mainClock.autoAdvance = false
        show(Lifecycle.State.STARTED)
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides screen) {
                val to = shown.entrance
                DialScreen(
                    shown,
                    {
                        departuresAsked++
                        DeparturesAnswer(serverTime = 1_000_000L + 60 * departuresAsked, departures = emptyList())
                    },
                    {
                        askedTo += to
                        WalkAnswer(804)
                    },
                    { compose.mainClock.currentTime },
                    fixes,
                    logo,
                )
            }
        }
        compose.mainClock.advanceTimeBy(1_000)
        fixes.tryEmit(Fix(aQuarterOfAnHourAway, compose.mainClock.currentTime, accuracyMetres = 10f))
        compose.mainClock.advanceTimeBy(5_000)
        assertEquals(1, departuresAsked)
        assertEquals(listOf(entrance), askedTo)
        assertEquals(WHITE, usersBoxAtAQuarterOfAnHour())

        shown = target.copy(lines = mapOf("Red-N" to Line(0xFFF20000)))
        compose.mainClock.advanceTimeBy(5_000)
        // The next request for departures is due a minute after the answer, as before.
        assertEquals(1, departuresAsked)
        assertEquals(listOf(entrance), askedTo)
        // The route's answer still holds: the user's box is not an outline.
        assertEquals(WHITE, usersBoxAtAQuarterOfAnHour())
        compose.mainClock.advanceTimeBy(48_000)
        assertEquals(1, departuresAsked)
        compose.mainClock.advanceTimeBy(2_000)
        assertEquals(2, departuresAsked)

        // A later fix asks for no route.  A target with another entrance asks again, from the next fix.
        fixes.tryEmit(Fix(aQuarterOfAnHourAway, compose.mainClock.currentTime, accuracyMetres = 10f))
        compose.mainClock.advanceTimeBy(5_000)
        assertEquals(listOf(entrance), askedTo)
        val other = north(entrance, 100.0)
        shown = shown.copy(entrance = other)
        compose.mainClock.advanceTimeBy(1_000)
        fixes.tryEmit(Fix(aQuarterOfAnHourAway, compose.mainClock.currentTime, accuracyMetres = 10f))
        compose.mainClock.advanceTimeBy(5_000)
        assertEquals(listOf(entrance, other), askedTo)
    }

    @Test
    fun itAsksForNoWalkingRouteAtTheStop() {
        var asked = 0
        showWithoutDepartures(
            route = {
                asked++
                WalkAnswer(60)
            },
        )
        fixes.tryEmit(Fix(north(entrance, 8.0), compose.mainClock.currentTime, accuracyMetres = 10f))
        compose.mainClock.advanceTimeBy(5_000)
        assertEquals(0, asked)
    }

    /**
     * 804 m from the entrance.  At a second for each metre, which is the
     * rough figure and what a route of 804 s gives, that is 804 s of walk.
     * With 96 s to the platform the user's mark is at nine o'clock.
     */
    private val aQuarterOfAnHourAway = north(entrance, 804.0)

    /** The logo of the target's agency, when the app has it. */
    private var logo: ImageBitmap? = null

    private fun showWithoutDepartures(route: suspend (Position) -> WalkAnswer = { WalkAnswer(804) }) {
        compose.mainClock.autoAdvance = false
        show(Lifecycle.State.STARTED)
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides screen) {
                DialScreen(target, { throw IOException("no server") }, route, { compose.mainClock.currentTime }, fixes, logo)
            }
        }
        compose.mainClock.advanceTimeBy(1_000)
    }

    /** The colour of the picture [units] above the dial's middle. */
    private fun colourAboveTheMiddle(units: Float): Int {
        val file = File("build/outputs/roborazzi/screen-probe.png")
        compose.onRoot().captureRoboImage(file.path)
        val picture = ImageIO.read(file)
        val y = ((DIAL_SIZE / 2 - units) * picture.height / DIAL_SIZE).toInt()
        return picture.getRGB(picture.width / 2, y) and 0xFFFFFF
    }

    /**
     * The colour of the picture inside the user's box for a time of 15:00,
     * [fromItsEdge] units from the box's outer end, where no letter is.  The
     * box ends 150 units from the centre and is 30 units high.
     */
    private fun usersBoxAtAQuarterOfAnHour(fromItsEdge: Float = 5f): Int {
        val file = File("build/outputs/roborazzi/screen-probe.png")
        compose.onRoot().captureRoboImage(file.path)
        val picture = ImageIO.read(file)
        val pixelsForAUnit = picture.width / DIAL_SIZE
        val x = ((DIAL_SIZE / 2 - 150 + fromItsEdge) * pixelsForAUnit).toInt()
        val y = (DIAL_SIZE / 2 * pixelsForAUnit).toInt()
        return picture.getRGB(x, y) and 0xFFFFFF
    }
}

private const val WHITE = 0xFFFFFF
private const val BLACK = 0x000000
