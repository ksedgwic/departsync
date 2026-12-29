package com.bonsai.departsync

import com.bonsai.departsync.dial.Line
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class WalkTest {
    private val entrance = Position(37.8, -122.27)

    private fun target(secondsToPlatform: Int = 96) = Target(
        listOf("19th Street", "Oakland"), "BART", "Richmond", "BA", listOf("900201"), mapOf("Red-N" to Line(0xFFE53935)),
        entrance, secondsToPlatform,
    )

    /** A fix [metres] north of the entrance. */
    private fun fix(metres: Double, clockMillis: Long = 0, accuracyMetres: Float = 10f) =
        Fix(north(entrance, metres), clockMillis, accuracyMetres)

    @Test
    fun aThousandthOfADegreeNorthIs111Metres() {
        assertEquals(111.19, metresBetween(entrance, Position(37.801, -122.27)), 0.01)
    }

    @Test
    fun aThousandthOfADegreeEastIsShorterAwayFromTheEquator() {
        // 111.19 m times the cosine of 37.8 degrees.
        assertEquals(87.86, metresBetween(entrance, Position(37.8, -122.269)), 0.01)
        assertEquals(87.86, metresBetween(entrance, Position(37.8, -122.271)), 0.01)
    }

    @Test
    fun aPlaceIsNoDistanceFromItself() {
        assertEquals(0.0, metresBetween(entrance, entrance), 0.0)
    }

    @Test
    fun theTimeIsTheWalkAndTheWayToThePlatform() {
        // 500 m in a straight line at 0.936 s for each metre: 468 s.
        val from = north(entrance, 500.0)
        assertEquals(468, secondsToStop(target(secondsToPlatform = 0), from, 0.936))
        assertEquals(468 + 96, secondsToStop(target(secondsToPlatform = 96), from, 0.936))
        assertEquals(1240 + 96, secondsToStop(target(secondsToPlatform = 96), from, 2.48))
    }

    @Test
    fun theRoughFigureIsASecondForEachMetre() {
        assertEquals(500, secondsToStop(target(secondsToPlatform = 0), north(entrance, 500.0), ROUGH_WALK_SECONDS_PER_METRE))
    }

    @Test
    fun atTheEntranceTheTimeIsTheWayToThePlatform() {
        assertEquals(96, secondsToStop(target(secondsToPlatform = 96), entrance, 2.48))
    }

    @Test
    fun aRouteIsNotAskedForFromAnOldFix() {
        assertTrue(asksWalkFrom(target(), fix(300.0, clockMillis = 7_000), clockMillis = 7_000 + 30_000))
        assertFalse(asksWalkFrom(target(), fix(300.0, clockMillis = 7_000), clockMillis = 7_000 + 31_000))
    }

    @Test
    fun aRouteIsNotAskedForWhenTheEntranceMayBeWhereTheUserIs() {
        assertTrue(asksWalkFrom(target(), fix(60.0, accuracyMetres = 50f), clockMillis = 0))
        assertFalse(asksWalkFrom(target(), fix(40.0, accuracyMetres = 50f), clockMillis = 0))
        assertFalse(asksWalkFrom(target(), fix(0.0, accuracyMetres = 3f), clockMillis = 0))
    }

    @Test
    fun aRouteIsNotAskedForWhenTheUserIsTooFarForAMarkOnTheDial() {
        // The dial reaches 57 minutes: 3,324 s of walk and 96 s to the platform.
        assertTrue(asksWalkFrom(target(), fix(3_320.0), clockMillis = 0))
        assertFalse(asksWalkFrom(target(), fix(3_330.0), clockMillis = 0))
    }

    @Test
    fun theRoutesTimeIsSpreadOverTheStraightLineFromItsStart() = runTest {
        val askedFrom = mutableListOf<Position>()
        val perMetre = askWalkSecondsPerMetre(
            target(),
            // An old fix, a fix at the entrance, and one to ask from.
            flowOf(fix(500.0, clockMillis = -40_000), fix(2.0), fix(296.0), fix(100.0)),
            route = {
                askedFrom += it
                WalkAnswer(299)
            },
            clockMillis = { currentTime },
        )
        assertEquals(listOf(north(entrance, 296.0)), askedFrom)
        assertEquals(299 / 296.0, perMetre, 1e-6)
    }

    @Test
    fun afterARequestThatFailedTheNextOneIsFromTheFixOfThatTime() = runTest {
        // The user walks to the entrance at a metre a second.  A fix comes every five seconds.
        val fixes = MutableStateFlow(fix(600.0))
        val walking = launch {
            while (true) {
                delay(5_000)
                fixes.value = fix(600.0 - currentTime / 1000, clockMillis = currentTime)
            }
        }
        val asked = mutableListOf<Pair<Long, Position>>()
        val outcomes = ArrayDeque<() -> WalkAnswer>(
            listOf(
                { throw IOException("no route") },
                { throw SerializationException("not JSON") },
                { WalkAnswer(0) },
                { WalkAnswer(830) },
            ),
        )
        val perMetre = async {
            askWalkSecondsPerMetre(
                target(),
                fixes,
                route = {
                    asked += currentTime to it
                    // The request takes 400 ms.
                    delay(400)
                    outcomes.removeFirst()()
                },
                clockMillis = { currentTime },
            )
        }
        advanceTimeBy(60_000)
        walking.cancel()

        assertEquals(
            listOf(
                0L to north(entrance, 600.0),
                15_400L to north(entrance, 585.0),
                30_800L to north(entrance, 570.0),
                46_200L to north(entrance, 555.0),
            ),
            asked,
        )
        assertEquals(830 / 555.0, perMetre.await(), 1e-6)
    }
}

/** The place [metres] north of [from]. */
fun north(from: Position, metres: Double) = Position(from.latitude + metres / 111_194.93, from.longitude)
