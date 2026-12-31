package com.bonsai.departsync

import com.bonsai.departsync.dial.Line
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** A target of the tests: to [destination], from the stop [stop] at [entrance]. */
internal fun targetTo(destination: String, stop: String, entrance: Position) =
    Target(listOf(stop), "bus", destination, "XX", listOf("55555"), mapOf("7" to Line(0xFF87D2DF, "7")), entrance, 0)

/*
 * Three stops on a line to the north, so far apart that no point is near two
 * of them.  One target leaves from the library and one from the pool, two
 * leave from the market.
 */
internal val LIBRARY = Position(37.8, -122.27)
internal val MARKET = north(LIBRARY, 4000.0)
internal val POOL = north(LIBRARY, 12_000.0)
internal val TO_HARBOR = targetTo("Harbor", "Library", LIBRARY)
internal val TO_HILLS = targetTo("Hills", "Market", MARKET)
internal val TO_LAKE = targetTo("Lake", "Market", MARKET)
internal val TO_DEPOT = targetTo("Depot", "Pool", POOL)
internal val FOUR_TARGETS = listOf(TO_HARBOR, TO_HILLS, TO_LAKE, TO_DEPOT)

/** A point with no target near: 3 km from the market, further from the others. */
internal val FAR_FROM_ALL = north(LIBRARY, 7000.0)

/** Longer off the screen than a dial that the user chose is kept. */
private const val LONG_AWAY_MILLIS = HAND_CHOICE_KEPT_MILLIS + 1

class SelectionTest {
    @Test
    fun aTargetIsNearWithinAKilometreAndAHalfOfItsEntrance() {
        assertEquals(listOf(TO_HARBOR), targetsNear(FOUR_TARGETS, LIBRARY))
        assertEquals(listOf(TO_HARBOR), targetsNear(FOUR_TARGETS, north(LIBRARY, 1499.0)))
        assertEquals(listOf(TO_HARBOR), targetsNear(FOUR_TARGETS, north(LIBRARY, -1499.0)))
        assertEquals(emptyList<Target>(), targetsNear(FOUR_TARGETS, north(LIBRARY, 1501.0)))
        assertEquals(listOf(TO_HILLS, TO_LAKE), targetsNear(FOUR_TARGETS, north(MARKET, -1499.0)))
        assertEquals(emptyList<Target>(), targetsNear(FOUR_TARGETS, FAR_FROM_ALL))
    }

    @Test
    fun targetsOfTwoStopsCanBeNearAtOnce() {
        val cafe = targetTo("Depot", "Cafe", north(LIBRARY, 800.0))

        assertEquals(listOf(TO_HARBOR, cafe), targetsNear(listOf(TO_HARBOR, TO_HILLS, cafe), north(LIBRARY, 400.0)))
    }

    @Test
    fun withOneTargetNearItsDialIsShown() {
        // On the far side of the stop, seen from the other stops.
        val selection = selectionAt(FOUR_TARGETS, north(LIBRARY, -700.0))

        assertEquals(TO_HARBOR, selection.dial)
        assertFalse(selection.byHand)
        assertEquals(FOUR_TARGETS, selection.targets)
    }

    @Test
    fun withSeveralTargetsNearTheChooserIsShownWithTheNearestFirst() {
        val selection = selectionAt(FOUR_TARGETS, north(MARKET, 300.0))

        assertNull(selection.dial)
        assertEquals(listOf(TO_HILLS, TO_LAKE, TO_HARBOR, TO_DEPOT), selection.targets)
    }

    @Test
    fun withNoTargetNearTheChooserIsShownWithTheNearestFirst() {
        val selection = selectionAt(FOUR_TARGETS, north(POOL, -3000.0))

        assertNull(selection.dial)
        assertEquals(listOf(TO_DEPOT, TO_HILLS, TO_LAKE, TO_HARBOR), selection.targets)
    }

    @Test
    fun withoutAPositionTheChooserIsShownInTheFilesOrder() {
        val targets = listOf(TO_DEPOT, TO_HARBOR, TO_LAKE, TO_HILLS)
        val selection = selectionAt(targets, null)

        assertNull(selection.dial)
        assertEquals(targets, selection.targets)
    }

    @Test
    fun aSelectionHoldsThePositionThatItsOrderIsFor() {
        val near = north(MARKET, 300.0)
        val chooser = selectionAt(FOUR_TARGETS, near)

        assertEquals(near, chooser.position)
        assertNull(selectionAt(FOUR_TARGETS, null).position)
        // What the user does with the chooser and the dial leaves the order, and the position with it.
        assertEquals(near, chooser.chosen(TO_LAKE).position)
        assertEquals(near, chooser.chosen(TO_LAKE).inChooser().position)
        assertEquals(near, chooser.without(FOUR_TARGETS - TO_DEPOT).position)
        val toThePier = TO_LAKE.copy(destination = "Pier")
        assertEquals(near, chooser.withRenamed(TO_LAKE, toThePier, FOUR_TARGETS - TO_LAKE + toThePier).position)
        assertEquals(LIBRARY, selectionWithNew(TO_HARBOR, FOUR_TARGETS, LIBRARY).position)
    }

    @Test
    fun backOnTheScreenTheSelectionHoldsTheNewPositionAndWithoutOneTheOldOne() {
        val chooser = selectionAt(FOUR_TARGETS, FAR_FROM_ALL)
        val dial = selectionAt(FOUR_TARGETS, LIBRARY)
        val further = north(LIBRARY, 900.0)

        assertEquals(further, selectionOnReturn(FOUR_TARGETS, chooser, further, awayMillis = 0).position)
        // A dial that stays has the chooser's order for the new position behind it.
        assertEquals(TO_HARBOR, selectionOnReturn(FOUR_TARGETS, dial, further, awayMillis = 0).dial)
        assertEquals(further, selectionOnReturn(FOUR_TARGETS, dial, further, awayMillis = 0).position)
        assertEquals(FAR_FROM_ALL, selectionOnReturn(FOUR_TARGETS, chooser, null, awayMillis = 0).position)
    }

    @Test
    fun withOneTargetInAllItsDialIsShownWhereverTheUserIs() {
        val targets = listOf(TO_HARBOR)

        assertEquals(TO_HARBOR, selectionAt(targets, null).dial)
        assertEquals(TO_HARBOR, selectionAt(targets, LIBRARY).dial)
        assertEquals(TO_HARBOR, selectionAt(targets, north(LIBRARY, 50_000.0)).dial)
    }

    @Test
    fun aDialThatOpenedByItselfStaysWhileItsTargetIsNear() {
        val cafe = targetTo("Depot", "Cafe", north(LIBRARY, 2500.0))
        val targets = listOf(TO_HARBOR, cafe)
        val dial = selectionAt(targets, LIBRARY)
        assertEquals(TO_HARBOR, dial.dial)

        // A second target is near by now: selecting again would give the chooser.
        val between = north(LIBRARY, 1200.0)
        assertEquals(targets, targetsNear(targets, between))
        val back = selectionOnReturn(targets, dial, between, LONG_AWAY_MILLIS)
        assertEquals(TO_HARBOR, back.dial)
        assertFalse(back.byHand)
    }

    @Test
    fun aDialThatTheUserChoseStaysWhileItsTargetIsNearHoweverLongTheAppWasAway() {
        val chosen = selectionAt(FOUR_TARGETS, MARKET).chosen(TO_LAKE)

        val back = selectionOnReturn(FOUR_TARGETS, chosen, north(MARKET, -900.0), LONG_AWAY_MILLIS)
        assertEquals(TO_LAKE, back.dial)
        assertTrue(back.byHand)
    }

    @Test
    fun whenTheTargetOfADialThatOpenedByItselfIsNoLongerNearTheAppSelectsAgain() {
        val atTheLibrary = selectionAt(FOUR_TARGETS, LIBRARY)

        // At once, also when the app was away for no time.
        assertEquals(selectionAt(FOUR_TARGETS, POOL), selectionOnReturn(FOUR_TARGETS, atTheLibrary, POOL, 0))
        assertEquals(TO_DEPOT, selectionOnReturn(FOUR_TARGETS, atTheLibrary, POOL, 0).dial)

        val atTheMarket = selectionOnReturn(FOUR_TARGETS, atTheLibrary, MARKET, 0)
        assertNull(atTheMarket.dial)
        assertEquals(listOf(TO_HILLS, TO_LAKE, TO_HARBOR, TO_DEPOT), atTheMarket.targets)

        val farFromAll = selectionOnReturn(FOUR_TARGETS, atTheLibrary, FAR_FROM_ALL, 0)
        assertNull(farFromAll.dial)
        assertEquals(listOf(TO_HILLS, TO_LAKE, TO_DEPOT, TO_HARBOR), farFromAll.targets)
    }

    @Test
    fun aDialThatTheUserChoseStaysForTenMinutesWhereItsTargetIsNotNear() {
        // Far from all targets the user has picked one.
        val byHand = selectionAt(FOUR_TARGETS, FAR_FROM_ALL).chosen(TO_DEPOT)

        assertEquals(TO_DEPOT, selectionOnReturn(FOUR_TARGETS, byHand, FAR_FROM_ALL, 10 * 60_000L).dial)
        // Also near another target, whose dial would open by itself.
        val nearTheLibrary = selectionOnReturn(FOUR_TARGETS, byHand, LIBRARY, 9 * 60_000L)
        assertEquals(TO_DEPOT, nearTheLibrary.dial)
        assertTrue(nearTheLibrary.byHand)

        // After that the app selects again.
        assertEquals(selectionAt(FOUR_TARGETS, FAR_FROM_ALL), selectionOnReturn(FOUR_TARGETS, byHand, FAR_FROM_ALL, 10 * 60_000L + 1))
        assertEquals(TO_HARBOR, selectionOnReturn(FOUR_TARGETS, byHand, LIBRARY, LONG_AWAY_MILLIS).dial)
        assertFalse(selectionOnReturn(FOUR_TARGETS, byHand, LIBRARY, LONG_AWAY_MILLIS).byHand)
    }

    @Test
    fun aDialChosenWithoutAPositionStaysTheSameWay() {
        val byHand = selectionAt(FOUR_TARGETS, null).chosen(TO_DEPOT)

        assertEquals(TO_DEPOT, selectionOnReturn(FOUR_TARGETS, byHand, LIBRARY, 60_000).dial)
        assertEquals(TO_HARBOR, selectionOnReturn(FOUR_TARGETS, byHand, LIBRARY, LONG_AWAY_MILLIS).dial)
    }

    @Test
    fun theChooserBehindADialThatStaysGetsTheOrderForTheNewPosition() {
        val byHand = selectionAt(FOUR_TARGETS, null).chosen(TO_DEPOT)
        assertEquals(FOUR_TARGETS, byHand.targets)

        assertEquals(listOf(TO_HILLS, TO_LAKE, TO_DEPOT, TO_HARBOR), selectionOnReturn(FOUR_TARGETS, byHand, FAR_FROM_ALL, 0).targets)
    }

    @Test
    fun backInTheChooserNoDialIsChosen() {
        val chooser = selectionAt(FOUR_TARGETS, MARKET)

        assertEquals(chooser, chooser.chosen(TO_LAKE).inChooser())
    }

    @Test
    fun fromTheChooserTheAppSelectsAgainEachTime() {
        // The user has swiped from the dial that opened by itself, and has left the app.
        val swiped = selectionAt(FOUR_TARGETS, LIBRARY).inChooser()
        assertEquals(TO_HARBOR, selectionOnReturn(FOUR_TARGETS, swiped, north(LIBRARY, 100.0), 0).dial)

        // With no target near before and after, the order follows the user.
        val chooser = selectionAt(FOUR_TARGETS, FAR_FROM_ALL)
        assertEquals(listOf(TO_HILLS, TO_LAKE, TO_DEPOT, TO_HARBOR), chooser.targets)
        val south = selectionOnReturn(FOUR_TARGETS, chooser, north(LIBRARY, -3000.0), 0)
        assertNull(south.dial)
        assertEquals(listOf(TO_HARBOR, TO_HILLS, TO_LAKE, TO_DEPOT), south.targets)
    }

    @Test
    fun aTargetThatTheUserSetUpIsShownAsChosenAndTheChooserHasTheOrderForThePosition() {
        val pier = targetTo("Pier", "Cafe", north(MARKET, 200.0))

        val added = selectionWithNew(pier, FOUR_TARGETS + pier, MARKET)

        assertEquals(pier, added.dial)
        assertTrue(added.byHand)
        assertEquals(pier, added.listAt)
        // The market's targets are nearer than the new one and come before it.
        assertEquals(listOf(TO_HILLS, TO_LAKE, pier, TO_HARBOR, TO_DEPOT), added.targets)
        assertEquals(selectionAt(FOUR_TARGETS + pier, MARKET).targets, added.targets)
    }

    @Test
    fun aTargetSetUpForAnotherPlaceIsWhereTheChooserHasItForTheWatchsPosition() {
        // At the library the user sets up a target that leaves from a stop near the pool.
        val fromTheBaths = targetTo("Pier", "Baths", north(POOL, 300.0))
        val all = FOUR_TARGETS + fromTheBaths
        // By the position alone the dial to the harbor would open there.
        assertEquals(TO_HARBOR, selectionAt(all, LIBRARY).dial)

        val added = selectionWithNew(fromTheBaths, all, LIBRARY)

        assertEquals(fromTheBaths, added.dial)
        assertTrue(added.byHand)
        assertEquals(fromTheBaths, added.listAt)
        assertEquals(listOf(TO_HARBOR, TO_HILLS, TO_LAKE, TO_DEPOT, fromTheBaths), added.targets)
    }

    @Test
    fun aTargetThatTheUserSetUpIsFirstInTheChooserWhenItIsTheNearest() {
        val pier = targetTo("Pier", "Cafe", north(MARKET, 200.0))

        val added = selectionWithNew(pier, FOUR_TARGETS + pier, north(MARKET, 250.0))

        assertEquals(listOf(pier, TO_HILLS, TO_LAKE, TO_HARBOR, TO_DEPOT), added.targets)
        assertEquals(pier, added.dial)
        assertEquals(pier, added.listAt)
    }

    @Test
    fun theFirstTargetThatTheUserSetsUpIsShownAsChosen() {
        val pier = targetTo("Pier", "Cafe", north(MARKET, 200.0))

        assertEquals(Selection(listOf(pier), dial = pier, byHand = true, listAt = pier, position = LIBRARY), selectionWithNew(pier, listOf(pier), LIBRARY))
    }

    @Test
    fun aTargetSetUpInThePlaceOfAnotherLeavesTheOtherOut() {
        val lakeAgain = TO_LAKE.copy(via = "tram")

        val added = selectionWithNew(lakeAgain, listOf(TO_HARBOR, TO_HILLS, TO_DEPOT, lakeAgain), MARKET)

        assertEquals(lakeAgain, added.dial)
        assertEquals(lakeAgain, added.listAt)
        assertEquals(listOf(TO_HILLS, lakeAgain, TO_HARBOR, TO_DEPOT), added.targets)
    }

    @Test
    fun theChoosersListOpensAtATargetOnlyRightAfterItsSetup() {
        val pier = targetTo("Pier", "Cafe", north(MARKET, 200.0))
        val all = FOUR_TARGETS + pier
        val added = selectionWithNew(pier, all, MARKET)
        assertEquals(pier, added.listAt)

        // A selection by the position has none, at the start and when the app comes back to the screen.
        assertNull(selectionAt(all, MARKET).listAt)
        assertNull(selectionAt(all, LIBRARY).listAt)
        assertNull(selectionAt(all, null).listAt)
        assertNull(selectionAt(listOf(pier), null).listAt)
        assertNull(selectionOnReturn(all, added, LIBRARY, LONG_AWAY_MILLIS).listAt)
        // Also when the new target's dial stays: the chooser behind it has the order for the new position.
        val stays = selectionOnReturn(all, added, POOL, 0)
        assertEquals(pier, stays.dial)
        assertEquals(listOf(TO_DEPOT, pier, TO_HILLS, TO_LAKE, TO_HARBOR), stays.targets)
        assertNull(stays.listAt)
        // A tap in the chooser gives none, and neither does a target that is removed or renamed.
        assertNull(selectionAt(all, MARKET).chosen(pier).listAt)
        assertNull(selectionAt(all, MARKET).chosen(pier).inChooser().listAt)
        assertNull(added.without(FOUR_TARGETS).listAt)
        val docks = pier.copy(destination = "Docks")
        assertNull(added.withRenamed(pier, docks, FOUR_TARGETS + docks).listAt)
    }

    @Test
    fun afterATargetIsRemovedTheChooserIsShownWithTheOthersInTheirOrder() {
        val chooser = selectionAt(FOUR_TARGETS, MARKET)

        val left = chooser.without(listOf(TO_HARBOR, TO_HILLS, TO_DEPOT))

        assertNull(left.dial)
        assertFalse(left.byHand)
        assertEquals(listOf(TO_HILLS, TO_HARBOR, TO_DEPOT), left.targets)
        // A build target that comes back in the place of the removed one is listed last.
        assertEquals(listOf(TO_HILLS, TO_HARBOR, TO_DEPOT, TO_LAKE), left.without(FOUR_TARGETS).targets)
        // From a dial it goes to the chooser as well.
        assertNull(chooser.chosen(TO_LAKE).without(listOf(TO_HARBOR, TO_HILLS, TO_DEPOT)).dial)
    }

    @Test
    fun afterATargetIsRenamedTheChooserIsShownWithItAtTheSamePlace() {
        val toThePier = TO_LAKE.copy(destination = "Pier")
        val chooser = selectionAt(FOUR_TARGETS, MARKET)
        assertEquals(listOf(TO_HILLS, TO_LAKE, TO_HARBOR, TO_DEPOT), chooser.targets)

        val renamed = chooser.withRenamed(TO_LAKE, toThePier, listOf(TO_HARBOR, TO_HILLS, TO_DEPOT, toThePier))

        assertNull(renamed.dial)
        assertFalse(renamed.byHand)
        assertEquals(listOf(TO_HILLS, toThePier, TO_HARBOR, TO_DEPOT), renamed.targets)
        // A build target that comes back in the place of the renamed one is listed last.
        assertEquals(
            listOf(TO_HILLS, toThePier, TO_HARBOR, TO_DEPOT, TO_LAKE),
            chooser.withRenamed(TO_LAKE, toThePier, FOUR_TARGETS + toThePier).targets,
        )
    }

    @Test
    fun newColoursOfTheLinesLeaveWhatIsShown() {
        val lakeRecoloured = TO_LAKE.copy(lines = mapOf("7" to Line(0xFF002F87, "7")))
        val depotRecoloured = TO_DEPOT.copy(lines = mapOf("7" to Line(0xFF002F87, "7")))
        val recoloured = mapOf(TO_LAKE to lakeRecoloured, TO_DEPOT to depotRecoloured)
        val chooser = selectionAt(FOUR_TARGETS, MARKET)
        assertEquals(listOf(TO_HILLS, TO_LAKE, TO_HARBOR, TO_DEPOT), chooser.targets)

        assertEquals(Selection(listOf(TO_HILLS, lakeRecoloured, TO_HARBOR, depotRecoloured), dial = null, position = MARKET), chooser.withRecoloured(recoloured))
        // The dial stays, and so does that the user chose it.
        assertEquals(
            Selection(listOf(TO_HILLS, lakeRecoloured, TO_HARBOR, depotRecoloured), dial = lakeRecoloured, byHand = true, position = MARKET),
            chooser.chosen(TO_LAKE).withRecoloured(recoloured),
        )
        assertEquals(
            Selection(listOf(TO_HILLS, lakeRecoloured, TO_HARBOR, depotRecoloured), dial = TO_HARBOR, byHand = true, position = MARKET),
            chooser.chosen(TO_HARBOR).withRecoloured(recoloured),
        )
        // A dial that the position opened stays one.
        val byThePosition = selectionAt(FOUR_TARGETS, POOL)
        assertEquals(TO_DEPOT, byThePosition.dial)
        assertFalse(byThePosition.byHand)
        assertEquals(
            Selection(listOf(depotRecoloured, TO_HILLS, lakeRecoloured, TO_HARBOR), dial = depotRecoloured, byHand = false, position = POOL),
            byThePosition.withRecoloured(recoloured),
        )
        assertEquals(chooser, chooser.withRecoloured(emptyMap()))
    }

    @Test
    fun newColoursAreAlsoThoseOfTheTargetThatTheChoosersListOpensAt() {
        val pier = targetTo("Pier", "Cafe", north(MARKET, 200.0))
        val pierRecoloured = pier.copy(lines = mapOf("7" to Line(0xFF002F87, "7")))
        val lakeRecoloured = TO_LAKE.copy(lines = mapOf("7" to Line(0xFF002F87, "7")))
        val added = selectionWithNew(pier, FOUR_TARGETS + pier, MARKET)

        assertEquals(
            Selection(
                listOf(TO_HILLS, TO_LAKE, pierRecoloured, TO_HARBOR, TO_DEPOT),
                dial = pierRecoloured,
                byHand = true,
                listAt = pierRecoloured,
                position = MARKET,
            ),
            added.withRecoloured(mapOf(pier to pierRecoloured)),
        )
        // New colours of another target leave it.
        assertEquals(
            Selection(listOf(TO_HILLS, lakeRecoloured, pier, TO_HARBOR, TO_DEPOT), dial = pier, byHand = true, listAt = pier, position = MARKET),
            added.withRecoloured(mapOf(TO_LAKE to lakeRecoloured)),
        )
    }

    @Test
    fun theTargetThatTheChoosersListOpensAtHasNoColoursInASelectionWithoutThem() {
        val pier = targetTo("Pier", "Cafe", north(MARKET, 200.0))
        val pierRecoloured = pier.copy(lines = mapOf("7" to Line(0xFF002F87, "7")))
        val added = selectionWithNew(pier, FOUR_TARGETS + pier, MARKET)
        val recoloured = added.withRecoloured(mapOf(pier to pierRecoloured))
        assertFalse(added == recoloured)

        assertEquals(pier.withoutColours(), recoloured.withoutColours().listAt)
        assertEquals(added.withoutColours(), recoloured.withoutColours())
        // A list that opens at another target, or at none, is still told apart.
        assertFalse(added.withoutColours() == recoloured.copy(listAt = TO_LAKE).withoutColours())
        assertFalse(added.withoutColours() == recoloured.copy(listAt = null).withoutColours())
    }

    @Test
    fun selectionsThatDifferInTheColoursOfTheLinesAloneAreEqualWithoutThem() {
        val lakeRecoloured = TO_LAKE.copy(lines = mapOf("7" to Line(0xFF002F87, "7")))
        val shown = selectionAt(FOUR_TARGETS, MARKET).chosen(TO_LAKE)
        val recoloured = shown.withRecoloured(mapOf(TO_LAKE to lakeRecoloured))
        assertFalse(shown == recoloured)

        assertEquals(shown.withoutColours(), recoloured.withoutColours())
        assertEquals(shown.inChooser().withoutColours(), recoloured.inChooser().withoutColours())
        // Another dial, another order and another way to the dial are still told apart.
        assertFalse(shown.withoutColours() == recoloured.chosen(TO_HILLS).withoutColours())
        assertFalse(shown.withoutColours() == recoloured.inChooser().withoutColours())
        assertFalse(shown.withoutColours() == recoloured.copy(byHand = false).withoutColours())
        assertFalse(shown.withoutColours() == recoloured.copy(targets = recoloured.targets.reversed()).withoutColours())
    }

    @Test
    fun withoutAPositionTheSelectionStays() {
        val shownOnes = listOf(
            selectionAt(FOUR_TARGETS, LIBRARY),
            selectionAt(FOUR_TARGETS, MARKET),
            selectionAt(FOUR_TARGETS, null),
            selectionAt(FOUR_TARGETS, FAR_FROM_ALL).chosen(TO_DEPOT),
        )
        for (shown in shownOnes) assertSame(shown, selectionOnReturn(FOUR_TARGETS, shown, null, LONG_AWAY_MILLIS))
    }

    @Test
    fun aChooserShownWithoutAPositionIsOrderedOnceThePositionIsKnown() {
        val targets = listOf(TO_DEPOT, TO_HARBOR, TO_LAKE, TO_HILLS)
        val unordered = selectionAt(targets, null)

        assertEquals(listOf(TO_LAKE, TO_HILLS, TO_DEPOT, TO_HARBOR), selectionOnReturn(targets, unordered, FAR_FROM_ALL, 0).targets)
        assertEquals(TO_HARBOR, selectionOnReturn(targets, unordered, LIBRARY, 0).dial)
    }
}
