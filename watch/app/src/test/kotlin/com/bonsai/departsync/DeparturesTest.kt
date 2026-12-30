package com.bonsai.departsync

import com.bonsai.departsync.dial.Departure
import com.bonsai.departsync.dial.Line
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class DeparturesTest {
    private val red = Line(0xFFE53935)
    private val entrance = Position(37.8, -122.27)
    private val target = Target(
        listOf("19th Street", "Oakland"), "BART", "Richmond", "BA", listOf("900201"), mapOf("Red-N" to red),
        entrance, secondsToPlatform = 96,
    )

    /** An answer of the server at its time 1,000,000, with predictions [feedAge] seconds old. */
    private fun answer(feedAge: Long? = 20) = DeparturesAnswer(
        serverTime = 1_000_000,
        feedTime = feedAge?.let { 1_000_000 - it },
        departures = listOf(TimedDeparture("Yellow-N", 1_000_100), TimedDeparture("Red-N", 1_000_340)),
    )

    /** The answer came when the app's clock showed 5,000 ms. */
    private fun reading(feedAge: Long? = 20) = Reading(answer(feedAge), 1_000_000_000L - 5_000)

    @Test
    fun theColoursOfAnAnswerAreThoseThatTheServerGaveWithItsDepartures() {
        val answer = DeparturesAnswer(
            serverTime = 1_000_000,
            departures = listOf(
                TimedDeparture("Red-N", 1_000_100, colour = "#F20000"),
                TimedDeparture("N", 1_000_200, colour = "#002f87"),
                TimedDeparture("Red-N", 1_000_300, colour = "#F20000"),
                // A line of another target's, which the server was not asked for, has its colour as well.
                TimedDeparture("9", 1_000_350, colour = "#000001"),
                // Without a colour, and with one that is no colour, a line is not there.
                TimedDeparture("Yellow-N", 1_000_400),
                TimedDeparture("Orange-N", 1_000_500, colour = "orange"),
                TimedDeparture("Green-N", 1_000_600, colour = "abcdef"),
                TimedDeparture("Blue-N", 1_000_700, colour = "#abc"),
                TimedDeparture("L", 1_000_800, colour = "#abcdef0"),
                TimedDeparture("M", 1_000_900, colour = ""),
            ),
        )

        assertEquals(mapOf("Red-N" to 0xFFF20000, "N" to 0xFF002F87, "9" to 0xFF000001), coloursIn(answer))
        assertEquals(emptyMap<String, Long>(), coloursIn(answer()))
        assertEquals(emptyMap<String, Long>(), coloursIn(DeparturesAnswer(serverTime = 1_000_000, departures = emptyList())))
    }

    @Test
    fun aLineWithADepartureWithoutAColourKeepsTheColourOfItsOtherDepartures() {
        val departures = listOf(
            TimedDeparture("N", 1_000_100),
            TimedDeparture("N", 1_000_200, colour = "#002f87"),
            TimedDeparture("N", 1_000_300, colour = "blue"),
        )

        assertEquals(mapOf("N" to 0xFF002F87), coloursIn(DeparturesAnswer(serverTime = 1_000_000, departures = departures)))
    }

    @Test
    fun aDepartureHasTheColourThatTheServerGaveWithIt() {
        val orange = Line(0xFFF29130, "O")
        val answer = DeparturesAnswer(
            serverTime = 1_000_000,
            departures = listOf(
                TimedDeparture("Red-N", 1_000_100, colour = "#F20000"),
                TimedDeparture("Orange-N", 1_000_200, colour = "#abcdef"),
                // Without a colour, and with one that is no colour, a departure has the colour of the target's line.
                TimedDeparture("Red-N", 1_000_300),
                TimedDeparture("Orange-N", 1_000_400, colour = "orange"),
                TimedDeparture("Orange-N", 1_000_500, colour = "abcdef"),
                TimedDeparture("Orange-N", 1_000_600, colour = "#abc"),
                TimedDeparture("Orange-N", 1_000_700, colour = "#abcdef0"),
                TimedDeparture("Orange-N", 1_000_800, colour = ""),
            ),
        )
        val lines = mapOf("Red-N" to red, "Orange-N" to orange)

        val scene = sceneAt(target.copy(lines = lines), Departures(Reading(answer, 1_000_000_000L - 5_000)), null, null, 5_000)

        assertEquals(
            listOf(
                Departure(Line(0xFFF20000), 100),
                Departure(Line(0xFFABCDEF, "O"), 200),
                Departure(red, 300),
                Departure(orange, 400),
                Departure(orange, 500),
                Departure(orange, 600),
                Departure(orange, 700),
                Departure(orange, 800),
            ),
            scene.departures,
        )
    }

    @Test
    fun aSceneCountsEachDepartureFromTheServersClock() {
        val scene = sceneAt(target, Departures(reading()), fix = null, walkSecondsPerMetre = null, clockMillis = 5_000 + 40_000)
        assertEquals(listOf("19th Street", "Oakland"), scene.stop)
        assertEquals("BART", scene.via)
        assertEquals("Richmond", scene.destination)
        assertNull(scene.userSeconds)
        // 340 seconds at the answer, 40 seconds ago.  Yellow-N is not a line of the target.
        assertEquals(listOf(Departure(red, 300)), scene.departures)
        assertFalse(scene.old)
        assertNull(scene.notice)
    }

    @Test
    fun theUsersTimeComesFromTheLastFixAndIsRoughAfterHalfAMinute() {
        // 500 m from the entrance at 0.936 s for each metre: 468 s of walk and 96 s to the platform.
        val fix = Fix(north(entrance, 500.0), clockMillis = 7_000, accuracyMetres = 10f)
        val scene = sceneAt(target, Departures(), fix, 0.936, clockMillis = 7_000 + 30_000)
        assertEquals(564, scene.userSeconds)
        assertFalse(scene.userRough)

        val later = sceneAt(target, Departures(), fix, 0.936, clockMillis = 7_000 + 31_000)
        assertEquals(564, later.userSeconds)
        assertTrue(later.userRough)
    }

    @Test
    fun withoutAWalkingRouteTheUsersTimeIsRoughAndCountsASecondForEachMetre() {
        val fix = Fix(north(entrance, 500.0), clockMillis = 7_000, accuracyMetres = 10f)
        val scene = sceneAt(target, Departures(), fix, walkSecondsPerMetre = null, clockMillis = 7_000)
        assertEquals(500 + 96, scene.userSeconds)
        assertTrue(scene.userRough)
    }

    @Test
    fun aFixOlderThanFiveMinutesGivesNoMark() {
        val fix = Fix(north(entrance, 500.0), clockMillis = 7_000, accuracyMetres = 10f)
        val kept = sceneAt(target, Departures(), fix, 0.936, clockMillis = 7_000 + 300_000)
        assertEquals(564, kept.userSeconds)
        assertTrue(kept.userRough)

        val dropped = sceneAt(target, Departures(), fix, 0.936, clockMillis = 7_000 + 301_000)
        assertNull(dropped.userSeconds)
        assertFalse(dropped.userRough)

        // Without a fix there is no mark, with a walking route or without one.
        assertFalse(sceneAt(target, Departures(), fix = null, walkSecondsPerMetre = null, clockMillis = 7_000).userRough)
    }

    @Test
    fun beforeTheFirstAnswerTheSceneHasNoDepartures() {
        val scene = sceneAt(target, Departures(), null, null, 5_000)
        assertTrue(scene.departures.isEmpty())
        assertFalse(scene.old)
        assertNull(scene.notice)
    }

    @Test
    fun predictionsAreOldAfterTwoAndAHalfMinutes() {
        val departures = Departures(reading(feedAge = 20))
        assertFalse(sceneAt(target, departures, null, null, 5_000 + 130_000).old)
        val scene = sceneAt(target, departures, null, null, 5_000 + 131_000)
        assertTrue(scene.old)
        assertEquals("old data", scene.notice)
    }

    @Test
    fun withoutAFeedTimeTheAgeCountsFromTheAnswer() {
        val departures = Departures(reading(feedAge = null))
        assertFalse(sceneAt(target, departures, null, null, 5_000 + 150_000).old)
        assertTrue(sceneAt(target, departures, null, null, 5_000 + 151_000).old)
    }

    @Test
    fun aFailedRequestShowsOnlyWhenThePredictionsAreOldOrMissing() {
        val failing = Departures(reading(), failing = true)
        assertNull(sceneAt(target, failing, null, null, 5_000 + 60_000).notice)
        assertEquals("offline", sceneAt(target, failing, null, null, 5_000 + 200_000).notice)
        assertEquals("offline", sceneAt(target, Departures(failing = true), null, null, 5_000).notice)
    }

    @Test
    fun pollingAsksAgainAMinuteAfterAnAnswerAndSoonerAfterAFailure() = runTest {
        val asked = mutableListOf<Long>()
        val states = mutableListOf<Departures>()
        val outcomes = ArrayDeque<() -> DeparturesAnswer>(
            listOf({ answer() }, { throw IOException("no route") }, { throw SerializationException("not JSON") }, { answer() }),
        )
        val job = launch {
            pollDepartures(
                Departures(),
                fetch = {
                    asked += currentTime
                    // The request takes 400 ms.
                    delay(400)
                    outcomes.removeFirst()()
                },
                clockMillis = { currentTime },
                onChange = { states += it },
            )
        }
        advanceTimeBy(100_000)
        job.cancel()

        assertEquals(listOf(0L, 60_400L, 75_800L, 91_200L), asked)
        // The server's clock showed 1,000,000 s and a part of a second, taken
        // as half a second, when each answer came.
        val first = Reading(answer(), 1_000_000_500L - 400)
        val last = Reading(answer(), 1_000_000_500L - 91_600)
        assertEquals(
            listOf(Departures(first), Departures(first, failing = true), Departures(first, failing = true), Departures(last)),
            states,
        )
    }

    @Test
    fun pollingCountsTheTimeTheWatchSlept() = runTest {
        // With the screen dimmed the watch's processor sleeps at times.  The
        // app's clock goes on then; a delay stands still.
        var sleptMillis = 0L
        val asked = mutableListOf<Long>()
        val job = launch {
            pollDepartures(
                Departures(),
                fetch = {
                    asked += currentTime
                    answer()
                },
                clockMillis = { currentTime + sleptMillis },
                onChange = {},
            )
        }
        advanceTimeBy(10_000)
        assertEquals(listOf(0L), asked)

        // Two minutes of sleep: the next request is due, and it comes within a second.
        sleptMillis = 120_000
        advanceTimeBy(1_001)
        job.cancel()
        assertEquals(listOf(0L, 10_000L), asked)
    }

    @Test
    fun pollingKeepsWhatWasKnownWhenItStartsWithAFailure() = runTest {
        val known = Departures(reading())
        val states = mutableListOf<Departures>()
        val job = launch {
            pollDepartures(known, { throw IOException("no route") }, { currentTime }) { states += it }
        }
        advanceTimeBy(1)
        job.cancel()
        assertEquals(listOf(known.copy(failing = true)), states)
    }
}
