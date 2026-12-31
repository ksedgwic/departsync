package com.bonsai.departsync

import org.junit.Assert.assertEquals
import org.junit.Test

private const val METRES_IN_A_MILE = 1609.344

class DistanceTest {
    @Test
    fun aWayOfUpToThirtyMinutesIsShownAsItsWalkingTimeInWholeMinutes() {
        assertEquals(DistanceShown.Walk(2), distanceShown(90, 100.0))
        assertEquals(DistanceShown.Walk(7), distanceShown(7 * 60 + 29, 500.0))
        assertEquals(DistanceShown.Walk(8), distanceShown(7 * 60 + 30, 500.0))
        // The length does not count: a way through a station takes its time.
        assertEquals(DistanceShown.Walk(30), distanceShown(30 * 60, 5 * METRES_IN_A_MILE))
    }

    @Test
    fun aWayOfLessThanAMinuteIsShownAsOneMinute() {
        assertEquals(DistanceShown.Walk(1), distanceShown(0, 0.0))
        assertEquals(DistanceShown.Walk(1), distanceShown(20, 15.0))
        assertEquals(DistanceShown.Walk(1), distanceShown(89, 80.0))
    }

    @Test
    fun aLongerWayIsShownInMilesWithATenthBelowTenMiles() {
        assertEquals(DistanceShown.Miles(15), distanceShown(30 * 60 + 1, 1.5 * METRES_IN_A_MILE))
        assertEquals(DistanceShown.Miles(32), distanceShown(4000, 3.24 * METRES_IN_A_MILE))
        assertEquals(DistanceShown.Miles(33), distanceShown(4000, 3.26 * METRES_IN_A_MILE))
        assertEquals(DistanceShown.Miles(99), distanceShown(20_000, 9.94 * METRES_IN_A_MILE))
        // A way that is long in time alone is not shown as no way.
        assertEquals(DistanceShown.Miles(1), distanceShown(2000, 10.0))
    }

    @Test
    fun fromTenMilesOnTheMilesAreWhole() {
        assertEquals(DistanceShown.Miles(100), distanceShown(20_000, 9.96 * METRES_IN_A_MILE))
        assertEquals(DistanceShown.Miles(120), distanceShown(20_000, 12.4 * METRES_IN_A_MILE))
        assertEquals(DistanceShown.Miles(130), distanceShown(20_000, 12.6 * METRES_IN_A_MILE))
    }

    @Test
    fun aLongerWayWithoutALengthIsShownByItsTime() {
        assertEquals(DistanceShown.Walk(45), distanceShown(45 * 60, null))
    }

    @Test
    fun theRoughDistanceIsTheDialsRoughTimeAndTheStraightLineToTheFirstTargetOfTheStop() {
        val market = StopGroup("XX", "Market", listOf(TO_HILLS, TO_LAKE))

        // A second for each metre.
        assertEquals(DistanceShown.Walk(10), roughDistance(market, north(MARKET, 600.0)))
        assertEquals(DistanceShown.Walk(30), roughDistance(market, north(MARKET, -1800.0)))
        assertEquals(DistanceShown.Miles(25), roughDistance(market, LIBRARY))

        // The way from the entrance to the platform is part of the time, as on the dial.
        val deep = StopGroup("XX", "Market", listOf(TO_HILLS.copy(secondsToPlatform = 150), TO_LAKE))
        assertEquals(DistanceShown.Walk(13), roughDistance(deep, north(MARKET, 630.0)))

        // The first target's entrance counts.
        val twoEntrances = StopGroup("XX", "Market", listOf(TO_HILLS.copy(entrance = north(MARKET, 300.0)), TO_LAKE))
        assertEquals(DistanceShown.Walk(5), roughDistance(twoEntrances, north(MARKET, 600.0)))
    }
}
