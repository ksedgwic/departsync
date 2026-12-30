package com.bonsai.departsync

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import com.bonsai.departsync.dial.DIAL_SIZE
import com.bonsai.departsync.dial.Line
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import javax.imageio.ImageIO

private const val NOTICE = "Reading the position"
private const val NEW_TARGET = "New target"
private const val WHERE_TO = "Where to?"
private const val RENAME = "Rename"

/** The app's screen on a round screen of 192 dp: what it selects, and what a tap and a swipe do. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w192dp-h192dp-round-xhdpi")
class AppScreenTest {
    @get:Rule(order = 0)
    val composeActivity = ComposeActivityRule()

    @get:Rule(order = 1)
    val compose = createComposeRule()

    private val position = MutableSharedFlow<Fix>(extraBufferCapacity = 8)

    /** The flow the screen reads its fixes from.  Without the permission the activity gives an empty one. */
    private var fixes: Flow<Fix> by mutableStateOf(position)

    /** The targets whose requests the screen has taken, and what it has told about its dial. */
    private val requested = mutableListOf<Target>()
    private val dials = mutableListOf<Target?>()

    /** The server's answers to a dial's requests for departures, one for each.  Without one a request does not end. */
    private val answers = Channel<DeparturesAnswer>(Channel.UNLIMITED)

    /** How often a dial has asked for departures, and for a walking route. */
    private var departuresAsked = 0
    private var routesAsked = 0

    /** The agencies' logos that the app has, and the agencies whose logos the screen has asked for. */
    private val logos = mutableStateMapOf<String, ImageBitmap>()
    private val logosAsked = mutableSetOf<String>()

    /** Where the app keeps the targets that the user sets up. */
    private val store = SavedTargets(File(ApplicationProvider.getApplicationContext<Application>().filesDir, "targets.json"))
    private lateinit var targets: TargetList

    /** What the speech recognizer gives to each question in turn.  Without an answer left it stays open. */
    private val heard = ArrayDeque<Heard>()

    /** The setup requests that the screen has made, and the answer to them.  Without one they do not end. */
    private val asked = mutableListOf<Pair<String, Position>>()
    private var found: SetupAnswer? = null

    private val setup = SetupRequests(
        hear = { heard.removeFirstOrNull() ?: awaitCancellation() },
        find = { destination, _, watchPosition ->
            asked += destination to watchPosition
            found ?: awaitCancellation()
        },
    )

    /** Says whether the app is on the screen: started, or only created. */
    private val screen = object : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }

    private fun onScreen(on: Boolean) {
        compose.runOnUiThread { screen.registry.currentState = if (on) Lifecycle.State.STARTED else Lifecycle.State.CREATED }
        compose.mainClock.advanceTimeBy(100)
    }

    /** Shows the app's screen with [built] as the build's targets.  Without [settled] only its first frame is drawn. */
    private fun show(built: List<Target>, settled: Boolean = true) {
        targets = TargetList(built, store)
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { screen.registry.currentState = Lifecycle.State.STARTED }
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides screen) {
                AppScreen(
                    targets,
                    requestsFor = {
                        requested += it
                        DialRequests(
                            fetch = {
                                departuresAsked++
                                answers.receive()
                            },
                            route = {
                                routesAsked++
                                awaitCancellation()
                            },
                        )
                    },
                    setup = setup,
                    clockMillis = { compose.mainClock.currentTime },
                    fixes = fixes,
                    logoOf = {
                        logosAsked += it
                        logos[it]
                    },
                    onDial = { dials += it },
                )
            }
        }
        if (settled) compose.mainClock.advanceTimeBy(100)
    }

    /** The watch reads a good fix at [where]. */
    private fun fixAt(where: Position) {
        position.tryEmit(Fix(where, compose.mainClock.currentTime, accuracyMetres = 10f))
        compose.mainClock.advanceTimeBy(500)
    }

    private fun tap(text: String) {
        compose.onNodeWithText(text).performClick()
        compose.mainClock.advanceTimeBy(500)
    }

    private fun swipeToTheRight() {
        compose.onRoot().performTouchInput { swipeRight() }
        compose.mainClock.advanceTimeBy(2_000)
    }

    private fun longPress(text: String) {
        compose.onNodeWithText(text).performTouchInput { longClick() }
        compose.mainClock.advanceTimeBy(500)
    }

    private fun scrollToTheEnd() = repeat(2) {
        compose.onRoot().performTouchInput { swipeUp() }
        compose.mainClock.advanceTimeBy(2_000)
    }

    /** The colour of the screen's picture [units] of the dial above its middle. */
    private fun colourAboveTheMiddle(units: Float): Int {
        val file = File("build/outputs/roborazzi/app-screen-probe.png")
        compose.onRoot().captureRoboImage(file.path)
        val picture = ImageIO.read(file)
        val y = ((DIAL_SIZE / 2 - units) * picture.height / DIAL_SIZE).toInt()
        return picture.getRGB(picture.width / 2, y) and 0xFFFFFF
    }

    /** The server answers a dial's request with a departure of the line [line], and [colour] as the line's colour. */
    private fun departureIn(line: String, colour: String?) {
        answers.trySend(DeparturesAnswer(serverTime = 1_000_000, departures = listOf(TimedDeparture(line, 1_000_300, colour))))
        compose.mainClock.advanceTimeBy(500)
    }

    /** The colours of the boxes that the chooser shows for the line named [name], from the top. */
    private fun boxesOfTheLine(name: String): List<Int> {
        val file = File("build/outputs/roborazzi/app-screen-probe.png")
        compose.onRoot().captureRoboImage(file.path)
        val picture = ImageIO.read(file)
        // A button's texts are one node; unmerged, the line's name is a node of its own.
        return compose.onAllNodesWithText(name, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }.sortedBy { it.top }
            // A line's box is 3 dp wider than its name on each side.
            .map { picture.getRGB(it.left.toInt() - 3, it.center.y.toInt()) and 0xFFFFFF }
    }

    /** The user scrolls to the end of the chooser and taps its last button. */
    private fun openTheSetup() {
        scrollToTheEnd()
        tap(NEW_TARGET)
    }

    /** In the setup the user taps the button for the destination, which opens the recognizer. */
    private fun askForTheDestination() = tap(WHERE_TO)

    private fun assertShown(vararg texts: String) = texts.forEach { compose.onNodeWithText(it).assertIsDisplayed() }

    private fun assertNotShown(vararg texts: String) = texts.forEach { compose.onNodeWithText(it).assertDoesNotExist() }

    /** [texts] in the order in which the screen shows them from the top. */
    private fun textsFromTheTop(vararg texts: String) =
        texts.sortedBy { compose.onNodeWithText(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top }

    @Test
    fun untilThePositionIsKnownItSaysThatItReadsIt() {
        show(FOUR_TARGETS)

        assertShown(NOTICE)
        assertNotShown("Library", "Market")
        assertEquals(emptyList<Target>(), requested)
        assertNull(dials.last())
    }

    @Test
    fun withOneTargetNearItsDialOpens() {
        show(FOUR_TARGETS)
        fixAt(north(LIBRARY, -700.0))

        assertEquals(listOf(TO_HARBOR), requested)
        assertEquals(TO_HARBOR, dials.last())
        assertNotShown(NOTICE, "Library", "Harbor")
    }

    @Test
    fun withSeveralTargetsNearTheChooserOpensAndATapOpensTheDial() {
        show(FOUR_TARGETS)
        fixAt(MARKET)

        assertShown("Market", "Hills", "Lake")
        assertNotShown(NOTICE)
        assertEquals(emptyList<Target>(), requested)
        assertNull(dials.last())

        tap("Lake")
        assertEquals(listOf(TO_LAKE), requested)
        assertEquals(TO_LAKE, dials.last())
        assertNotShown("Market", "Hills", "Lake")
    }

    @Test
    fun withNoTargetNearTheChooserOpensWithTheNearestStopFirst() {
        show(FOUR_TARGETS)
        fixAt(north(POOL, -3000.0))

        assertShown("Pool", "Depot")
        assertEquals(emptyList<Target>(), requested)
    }

    @Test
    fun withoutAPositionTheChooserOpensAfterFiveSecondsInTheGivenOrder() {
        show(listOf(TO_DEPOT, TO_HARBOR, TO_HILLS, TO_LAKE))
        compose.mainClock.advanceTimeBy(4_800)
        assertShown(NOTICE)

        compose.mainClock.advanceTimeBy(300)
        assertNotShown(NOTICE)
        assertShown("Pool", "Depot", "Library")
        assertEquals(emptyList<Target>(), requested)
    }

    @Test
    fun aFixThatComesAfterTheWaitDoesNotChangeTheChooser() {
        show(FOUR_TARGETS)
        compose.mainClock.advanceTimeBy(5_100)
        assertShown("Library")

        // A button does not move away under the user's finger.
        fixAt(POOL)
        assertShown("Library")
        assertEquals(emptyList<Target>(), requested)
        assertEquals(0, position.subscriptionCount.value)
    }

    @Test
    fun aFixThatIsRoughOrOldIsNotSelectedBy() {
        show(FOUR_TARGETS)
        val now = compose.mainClock.currentTime
        position.tryEmit(Fix(LIBRARY, now, accuracyMetres = 101f))
        position.tryEmit(Fix(LIBRARY, now - 31_000, accuracyMetres = 10f))
        compose.mainClock.advanceTimeBy(500)
        assertShown(NOTICE)
        assertEquals(emptyList<Target>(), requested)

        position.tryEmit(Fix(LIBRARY, compose.mainClock.currentTime - 30_000, accuracyMetres = 100f))
        compose.mainClock.advanceTimeBy(500)
        assertEquals(listOf(TO_HARBOR), requested)
    }

    @Test
    fun aSwipeToTheRightOnTheDialGoesToTheChooser() {
        show(FOUR_TARGETS)
        fixAt(LIBRARY)
        assertEquals(TO_HARBOR, dials.last())

        swipeToTheRight()
        assertNull(dials.last())
        assertShown("Library", "Harbor")

        // From there the user can open any dial, also one that is not near.
        tap("Harbor")
        assertEquals(TO_HARBOR, dials.last())
        swipeToTheRight()
        tap("Hills")
        assertEquals(TO_HILLS, dials.last())
        assertEquals(listOf(TO_HARBOR, TO_HARBOR, TO_HILLS), requested)
    }

    @Test
    fun withOneTargetInAllItsDialOpensAtOnceAndASwipeGoesToTheChooser() {
        show(listOf(TO_HARBOR))

        assertEquals(listOf(TO_HARBOR), requested)
        assertEquals(TO_HARBOR, dials.last())
        assertNotShown(NOTICE)
        // Only the dial reads the position.
        assertEquals(1, position.subscriptionCount.value)

        // The chooser is the way to the setup of a second target.
        swipeToTheRight()
        assertNull(dials.last())
        assertShown("Library", "Harbor", NEW_TARGET)
        assertEquals(0, position.subscriptionCount.value)

        // Back on the screen the one target's dial opens again, with no position to wait for.
        onScreen(false)
        onScreen(true)
        assertEquals(TO_HARBOR, dials.last())
        assertEquals(listOf(TO_HARBOR, TO_HARBOR), requested)
    }

    @Test
    fun withoutATargetTheChooserOpensAtOnceWithTheButtonForANewTargetAlone() {
        // The first frame shows it already, with no notice before it.
        show(emptyList(), settled = false)
        assertShown(NEW_TARGET)
        assertNotShown(NOTICE)
        compose.mainClock.advanceTimeBy(100)

        assertShown(NEW_TARGET)
        assertNotShown(NOTICE)
        assertNull(dials.last())
        assertEquals(emptyList<Target>(), requested)
        // There is nothing to select, so the position is not read.
        assertEquals(0, position.subscriptionCount.value)

        // Back on the screen it is the same, at once.
        onScreen(false)
        onScreen(true)
        assertShown(NEW_TARGET)
        assertNotShown(NOTICE)
        assertEquals(0, position.subscriptionCount.value)
        assertEquals(emptyList<Target?>(), dials.filterNotNull())
    }

    @Test
    fun theFirstTargetIsSetUpFromTheChooserWithoutTargets() {
        heard += Heard.Words("harbor mall")
        found = MALL
        show(emptyList())

        tap(NEW_TARGET)
        assertShown("Current location", WHERE_TO)
        askForTheDestination()
        fixAt(north(LIBRARY, 100.0))
        tap("ferry")
        assertEquals(MALL_BY_FERRY, dials.last())
        assertEquals(listOf(MALL_BY_FERRY), requested)
        assertEquals(listOf(MALL_BY_FERRY), targets.all)
        assertEquals(listOf(MALL_BY_FERRY), store.read())

        swipeToTheRight()
        assertNull(dials.last())
        assertShown("Quay", "Harbor Mall", NEW_TARGET)

        // It is the one target in all now: back on the screen its dial opens.
        onScreen(false)
        onScreen(true)
        assertEquals(MALL_BY_FERRY, dials.last())
    }

    @Test
    fun afterTheLastTargetIsRemovedTheChooserHoldsTheButtonForANewTargetAlone() {
        store.write(listOf(MALL_BY_FERRY))
        show(emptyList())
        // The one saved target's dial opens at once.
        assertEquals(MALL_BY_FERRY, dials.last())

        swipeToTheRight()
        longPress("Harbor Mall")
        tap("Remove")
        assertNotShown(RENAME, "Harbor Mall", "Quay")
        assertShown(NEW_TARGET)
        assertNull(dials.last())
        assertEquals(emptyList<Target>(), targets.all)
        assertEquals(emptyList<Target>(), store.read())

        onScreen(false)
        onScreen(true)
        assertShown(NEW_TARGET)
        assertNotShown(NOTICE)
        assertNull(dials.last())
        assertEquals(listOf(MALL_BY_FERRY), requested)
    }

    @Test
    fun backOnTheScreenFarFromTheDialsTargetItSelectsAgain() {
        show(FOUR_TARGETS)
        fixAt(LIBRARY)

        onScreen(false)
        compose.mainClock.advanceTimeBy(3_600_000)
        onScreen(true)
        fixAt(POOL)
        assertEquals(listOf(TO_HARBOR, TO_DEPOT), requested)
        assertEquals(TO_DEPOT, dials.last())

        onScreen(false)
        onScreen(true)
        fixAt(MARKET)
        assertNull(dials.last())
        assertShown("Market", "Hills", "Lake")
    }

    @Test
    fun backOnTheScreenNearTheDialsTargetTheDialStays() {
        show(FOUR_TARGETS)
        fixAt(MARKET)
        tap("Lake")

        onScreen(false)
        compose.mainClock.advanceTimeBy(3_600_000)
        onScreen(true)
        fixAt(north(MARKET, 900.0))
        assertEquals(listOf(TO_LAKE), requested)
        assertEquals(TO_LAKE, dials.last())
        assertNotShown("Market")
    }

    @Test
    fun aDialThatTheUserChoseStaysForTenMinutesWhereItsTargetIsNotNear() {
        show(FOUR_TARGETS)
        fixAt(LIBRARY)
        swipeToTheRight()
        tap("Hills")
        assertEquals(TO_HILLS, dials.last())

        // The ten minutes count from the moment the app leaves the screen.
        compose.mainClock.advanceTimeBy(15 * 60_000L)
        // At the library the dial to the harbor would open by itself.
        onScreen(false)
        compose.mainClock.advanceTimeBy(9 * 60_000L)
        onScreen(true)
        fixAt(LIBRARY)
        assertEquals(TO_HILLS, dials.last())

        onScreen(false)
        compose.mainClock.advanceTimeBy(11 * 60_000L)
        onScreen(true)
        fixAt(LIBRARY)
        assertEquals(TO_HARBOR, dials.last())
    }

    @Test
    fun backOnTheScreenWithTheChooserItSelectsAgainInTheSamePlace() {
        show(FOUR_TARGETS)
        fixAt(LIBRARY)
        swipeToTheRight()
        assertNull(dials.last())

        // The user has left the app from the chooser and opens it again.
        onScreen(false)
        onScreen(true)
        fixAt(LIBRARY)
        assertEquals(TO_HARBOR, dials.last())
        assertEquals(listOf(TO_HARBOR, TO_HARBOR), requested)
    }

    @Test
    fun aWaitCutShortByLeavingTheScreenStartsAgain() {
        show(FOUR_TARGETS)
        compose.mainClock.advanceTimeBy(3_000)
        onScreen(false)
        compose.mainClock.advanceTimeBy(60_000)
        onScreen(true)
        compose.mainClock.advanceTimeBy(4_700)
        assertShown(NOTICE)

        fixAt(LIBRARY)
        assertEquals(TO_HARBOR, dials.last())
    }

    @Test
    fun aSwipeFromTheDialComesBackToWhereTheChooserWas() {
        show(FOUR_TARGETS)
        compose.mainClock.advanceTimeBy(5_100)
        assertShown("Library")
        // The user scrolls to the end of the list and opens the last target.
        compose.onRoot().performTouchInput { swipeUp() }
        compose.mainClock.advanceTimeBy(2_000)
        compose.onNodeWithText("Library").assertIsNotDisplayed()
        tap("Depot")
        assertEquals(TO_DEPOT, dials.last())

        swipeToTheRight()
        assertShown("Pool", "Depot")
        compose.onNodeWithText("Library").assertIsNotDisplayed()
    }

    @Test
    fun backOnTheScreenWithADialItWaitsForThePositionAsLongAsItTakes() {
        show(FOUR_TARGETS)
        fixAt(LIBRARY)

        onScreen(false)
        onScreen(true)
        compose.mainClock.advanceTimeBy(60_000)
        assertEquals(TO_HARBOR, dials.last())

        fixAt(POOL)
        assertEquals(TO_DEPOT, dials.last())
    }

    @Test
    fun backOnTheScreenWithTheChooserItWaitsFiveSecondsForThePosition() {
        show(FOUR_TARGETS)
        fixAt(MARKET)
        assertShown("Market")

        onScreen(false)
        onScreen(true)
        compose.mainClock.advanceTimeBy(5_100)
        assertEquals(0, position.subscriptionCount.value)
        fixAt(LIBRARY)
        assertShown("Market")
        assertEquals(emptyList<Target>(), requested)

        onScreen(false)
        onScreen(true)
        fixAt(LIBRARY)
        assertEquals(listOf(TO_HARBOR), requested)
    }

    @Test
    fun whatTheUserChoosesWhileItWaitsForThePositionStays() {
        show(FOUR_TARGETS)
        fixAt(MARKET)

        onScreen(false)
        compose.mainClock.advanceTimeBy(3_600_000)
        onScreen(true)
        tap("Lake")
        // The tap has ended the wait: only the dial reads the position.
        assertEquals(1, position.subscriptionCount.value)
        fixAt(LIBRARY)
        assertEquals(TO_LAKE, dials.last())
        assertEquals(listOf(TO_LAKE), requested)

        // The same on a dial, which waits for the position without a limit.
        onScreen(false)
        compose.mainClock.advanceTimeBy(3_600_000)
        onScreen(true)
        swipeToTheRight()
        assertEquals(0, position.subscriptionCount.value)
        fixAt(LIBRARY)
        assertNull(dials.last())
        assertShown("Market", "Hills", "Lake")
    }

    /** Two targets that the user set up at the market, each with the line N in a red. */
    private val nInRed = Line(0xFFC41F51, "N")
    private val nInBlue = Line(0xFF002F87, "N")
    private val toTheBeach = targetTo("Beach", "Market", MARKET).copy(lines = mapOf("N" to nInRed))
    private val toTheZoo = targetTo("Zoo", "Market", MARKET).copy(lines = mapOf("7" to Line(0xFF87D2DF, "7"), "N" to nInRed))
    private val beachInBlue = toTheBeach.copy(lines = mapOf("N" to nInBlue))
    private val zooInBlue = toTheZoo.copy(lines = mapOf("7" to Line(0xFF87D2DF, "7"), "N" to nInBlue))

    @Test
    fun aNewColourOfALineIsSavedAndTheChooserDrawsIt() {
        store.write(listOf(toTheBeach, toTheZoo))
        show(emptyList())
        fixAt(MARKET)
        assertEquals(listOf(0xC41F51, 0xC41F51), boxesOfTheLine("N"))

        // The departures of one target bring the colour, and every saved target with the line gets it.
        tap("Beach")
        departureIn("N", "#002f87")
        assertEquals(listOf(beachInBlue, zooInBlue), targets.all)
        assertEquals(listOf(beachInBlue, zooInBlue), store.read())

        swipeToTheRight()
        assertEquals(listOf(0x002F87, 0x002F87), boxesOfTheLine("N"))
        assertEquals(listOf(0x87D2DF), boxesOfTheLine("7"))
        // The chooser's targets are the saved ones: a long press opens the edit screen.
        longPress("Zoo")
        assertShown(RENAME)
    }

    @Test
    fun withANewColourTheDialGoesOn() {
        store.write(listOf(toTheBeach, toTheZoo))
        show(emptyList())
        fixAt(MARKET)
        tap("Beach")
        // The dial asks for the walking route from the first fix that it reads.
        fixAt(north(MARKET, 500.0))
        assertEquals(1, routesAsked)
        assertEquals(1, departuresAsked)

        departureIn("N", "#002f87")
        assertEquals(listOf(beachInBlue, zooInBlue), targets.all)
        // Its requests are not taken again, and it is not told as a new dial.
        assertEquals(listOf(toTheBeach), requested)
        assertEquals(listOf(toTheBeach), dials.filterNotNull())
        assertEquals(1, position.subscriptionCount.value)
        assertNotShown("Market")
        // It is the dial that it was: the next request for departures is due in a minute, and the dial has
        // its fix and its route, so another fix asks for no route.
        assertEquals(1, departuresAsked)
        fixAt(north(MARKET, 400.0))
        assertEquals(1, routesAsked)
        compose.mainClock.advanceTimeBy(POLL_MILLIS - 2_000)
        assertEquals(1, departuresAsked)
        compose.mainClock.advanceTimeBy(2_000)
        assertEquals(2, departuresAsked)

        // The same colour again, no colour, and the colour of a line that the targets do not have change nothing.
        for ((line, colour) in listOf("N" to "#002f87", "N" to null, "N" to "blue", "9" to "#123456")) {
            departureIn(line, colour)
            assertEquals("$line $colour", listOf(beachInBlue, zooInBlue), store.read())
            compose.mainClock.advanceTimeBy(POLL_MILLIS)
        }
        assertEquals(listOf(toTheBeach), requested)
        assertEquals(6, departuresAsked)
    }

    @Test
    fun aNewColourDoesNotEndTheWaitForThePosition() {
        store.write(listOf(toTheBeach, toTheZoo))
        show(listOf(TO_HARBOR))
        fixAt(MARKET)
        tap("Beach")

        // Back on the screen the dial waits for the position, and the colour comes first.
        onScreen(false)
        compose.mainClock.advanceTimeBy(60_000)
        onScreen(true)
        departureIn("N", "#002f87")
        assertEquals(listOf(TO_HARBOR, beachInBlue, zooInBlue), targets.all)
        fixAt(MARKET)
        assertNotShown("Market")

        // An hour later the dial stays, because its target is near: the dial is the target with the new colour.
        onScreen(false)
        compose.mainClock.advanceTimeBy(3_600_000)
        onScreen(true)
        fixAt(MARKET)
        assertNotShown("Market")
        assertEquals(listOf(toTheBeach), requested)

        // Far from it the app selects again, also when a colour came during the wait.
        onScreen(false)
        compose.mainClock.advanceTimeBy(3_600_000)
        onScreen(true)
        departureIn("N", "#00833e")
        fixAt(LIBRARY)
        assertEquals(TO_HARBOR, dials.last())
        assertEquals(listOf(toTheBeach, TO_HARBOR), requested)
    }

    @Test
    fun aNewColourLeavesTheChooserWhereItWasScrolledTo() {
        store.write(listOf(MALL_BY_FERRY))
        fixes = emptyFlow()
        show(FOUR_TARGETS)
        // The saved target is the last of the list, below the screen until the user scrolls.
        scrollToTheEnd()
        val top = compose.onNodeWithText("Harbor Mall").assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        tap("Harbor Mall")

        departureIn("7", "#002f87")
        val recoloured = MALL_BY_FERRY.copy(lines = mapOf("7" to Line(0xFF002F87, "7")))
        assertEquals(listOf(recoloured), store.read())

        swipeToTheRight()
        assertEquals(top, compose.onNodeWithText("Harbor Mall").assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top, 1f)
        compose.onNodeWithText("Library").assertIsNotDisplayed()
    }

    @Test
    fun aBuildTargetKeepsItsColourInTheChooser() {
        show(FOUR_TARGETS)
        fixAt(LIBRARY)
        assertEquals(TO_HARBOR, dials.last())

        departureIn("7", "#002f87")
        assertEquals(FOUR_TARGETS, targets.all)
        assertEquals(emptyList<Target>(), store.read())
        assertEquals(listOf(TO_HARBOR), requested)

        // The first button is the dial's target.  A button near the screen's edge is drawn dimmed.
        swipeToTheRight()
        assertEquals(0x87D2DF, boxesOfTheLine("7").first())
    }

    @Test
    fun aChooserInANewOrderOpensAtItsTop() {
        fixes = emptyFlow()
        show(listOf(TO_DEPOT, TO_HARBOR, TO_HILLS, TO_LAKE))
        // The user scrolls to the end of the list.
        compose.onRoot().performTouchInput { swipeUp() }
        compose.mainClock.advanceTimeBy(2_000)
        compose.onNodeWithText("Pool").assertIsNotDisplayed()

        fixes = position
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(100)
        fixAt(MARKET)
        assertShown("Market", "Hills", "Lake")
    }

    @Test
    fun theDialsRequestsAreTakenOnceWhileTheDialStays() {
        fixes = emptyFlow()
        show(listOf(TO_HARBOR))
        assertEquals(listOf(TO_HARBOR), requested)

        // The user gives the permission, and the screen is drawn again with the watch's fixes.
        fixes = position
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(100)
        assertEquals(1, position.subscriptionCount.value)
        assertEquals(listOf(TO_HARBOR), requested)
    }

    @Test
    fun withoutThePermissionTheChooserOpensAtOnceAndThePermissionBringsTheSelection() {
        fixes = emptyFlow()
        show(listOf(TO_DEPOT, TO_HARBOR, TO_HILLS, TO_LAKE))
        assertNotShown(NOTICE)
        assertShown("Pool", "Depot")

        // The user gives the permission: the activity hands over the watch's fixes.
        fixes = position
        // The clock alone does not bring a change made here to the screen.
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(100)
        fixAt(MARKET)
        assertShown("Market", "Hills", "Lake")
        assertNotShown("Pool")
    }

    @Test
    fun theChooserAndTheDialShowTheLogoOfTheStopsAgency() {
        val byTrain = TO_HILLS.copy(agency = "TR", via = "train")
        logos["TR"] = plainLogo(80, 40, LOGO_BLUE)
        show(listOf(TO_HARBOR, byTrain))
        fixAt(FAR_FROM_ALL)

        // The chooser: the market's name has the logo, and the library's has none.
        assertEquals(setOf("XX", "TR"), logosAsked)
        compose.onNodeWithContentDescription("train").assertIsDisplayed()
        compose.onNodeWithContentDescription("bus").assertDoesNotExist()

        // The dial of the target at the market.  Its centre has the plate of
        // 34 units, the stop's row of 22 and the destination's of 28, 4
        // units apart: the logo's middle is 29 units above the dial's.
        tap("Hills")
        assertEquals(LOGO_BLUE.toInt() and 0xFFFFFF, colourAboveTheMiddle(29f))
        // The plate is white around the logo, which is 26 units high.
        assertEquals(0xFFFFFF, colourAboveTheMiddle(29f + 15f))

        // The dial of the other target has the word, and no plate.
        swipeToTheRight()
        tap("Harbor")
        assertEquals(TO_HARBOR, dials.last())
        assertEquals(0x000000, colourAboveTheMiddle(29f + 15f))
    }

    @Test
    fun theSetupsOfferShowsTheLogoOfAStopsAgency() {
        heard += Heard.Words("harbor mall")
        found = MALL.copy(targets = listOf(MALL_BY_BUS, MALL_BY_FERRY.copy(agency = "FY")))
        logos["FY"] = plainLogo(80, 40, LOGO_BLUE)
        show(FOUR_TARGETS)
        fixAt(MARKET)

        openTheSetup()
        askForTheDestination()
        fixAt(north(LIBRARY, 100.0))

        assertShown("Quay", "ferry")
        assertTrue("FY" in logosAsked)
        compose.onNodeWithContentDescription("ferry").assertIsDisplayed()
    }

    @Test
    fun theChoosersLastButtonOpensTheSetupAndASwipeGoesBack() {
        show(FOUR_TARGETS)
        fixAt(MARKET)

        openTheSetup()
        assertShown("Current location", WHERE_TO)
        assertNotShown(NEW_TARGET, "Market")
        assertNull(dials.last())

        swipeToTheRight()
        assertNotShown(WHERE_TO)
        assertShown(NEW_TARGET, "Depot")
        assertEquals(FOUR_TARGETS, targets.all)
        assertEquals(emptyList<Pair<String, Position>>(), asked)
    }

    @Test
    fun theTargetTappedInTheSetupIsSavedAndItsDialOpens() {
        heard += Heard.Words("harbor mall")
        found = MALL
        show(FOUR_TARGETS)
        fixAt(MARKET)

        openTheSetup()
        askForTheDestination()
        fixAt(north(LIBRARY, 100.0))
        assertEquals(listOf("harbor mall" to north(LIBRARY, 100.0)), asked)
        assertShown("Harbor Mall", "Quay", "ferry")
        assertEquals(emptyList<Target>(), store.read())

        tap("ferry")
        assertEquals(MALL_BY_FERRY, dials.last())
        assertEquals(listOf(MALL_BY_FERRY), requested)
        assertEquals(FOUR_TARGETS + MALL_BY_FERRY, targets.all)
        assertEquals(listOf(MALL_BY_FERRY), store.read())

        // The chooser lists the new target first, and the others in the order they had.
        swipeToTheRight()
        assertShown("Quay", "Harbor Mall", "Market", "Hills")
    }

    @Test
    fun whileTheSetupIsInFrontItDoesNotSelectByThePosition() {
        show(FOUR_TARGETS)
        fixAt(MARKET)
        openTheSetup()
        askForTheDestination()

        // The recognizer takes the app off the screen and brings it back.
        onScreen(false)
        onScreen(true)
        assertEquals(0, position.subscriptionCount.value)
        // At the library the dial to the harbor would open by itself.
        fixAt(LIBRARY)
        assertShown(WHERE_TO)
        assertNull(dials.last())
        assertEquals(emptyList<Target>(), requested)
    }

    @Test
    fun openingTheSetupEndsTheWaitForThePosition() {
        show(listOf(TO_HILLS, TO_LAKE))
        fixAt(MARKET)
        onScreen(false)
        onScreen(true)
        assertEquals(1, position.subscriptionCount.value)

        // The tap comes within the five seconds of the wait.
        compose.onRoot().performTouchInput { swipeUp() }
        compose.mainClock.advanceTimeBy(1_000)
        tap(NEW_TARGET)
        assertShown(WHERE_TO)
        assertEquals(0, position.subscriptionCount.value)
    }

    @Test
    fun aLongPressOnABuildTargetOpensItsDial() {
        store.write(listOf(MALL_BY_FERRY))
        fixes = emptyFlow()
        show(listOf(TO_HARBOR))

        longPress("Harbor")
        assertNotShown(RENAME)
        assertEquals(TO_HARBOR, dials.last())
        assertEquals(listOf(TO_HARBOR, MALL_BY_FERRY), targets.all)
    }

    @Test
    fun afterASecondTargetIsSetUpItSelectsByThePosition() {
        val fromThePool = targetTo("Harbor Mall", "Pool", POOL)
        heard += Heard.Words("harbor mall")
        found = MALL.copy(targets = listOf(fromThePool))
        show(listOf(TO_HARBOR))
        swipeToTheRight()
        tap(NEW_TARGET)
        askForTheDestination()
        fixAt(POOL)
        tap("bus")
        assertEquals(fromThePool, dials.last())

        // Ten minutes after the user chose it, the dial gives way: at the library the dial to the harbor opens.
        onScreen(false)
        compose.mainClock.advanceTimeBy(11 * 60_000L)
        onScreen(true)
        fixAt(LIBRARY)
        assertEquals(TO_HARBOR, dials.last())
    }

    @Test
    fun aSavedTargetIsSelectedLikeATargetOfTheBuild() {
        val fromThePool = targetTo("Harbor Mall", "Pool", POOL)
        store.write(listOf(fromThePool))
        show(listOf(TO_HARBOR))
        assertShown(NOTICE)

        fixAt(POOL)
        assertEquals(fromThePool, dials.last())
        assertEquals(listOf(fromThePool), requested)
    }

    @Test
    fun aLongPressOnASavedTargetOpensItsEditScreenWhereItIsKeptOrRemoved() {
        store.write(listOf(MALL_BY_FERRY))
        fixes = emptyFlow()
        show(listOf(TO_HARBOR))
        assertShown("Harbor", "Harbor Mall")

        longPress("Harbor Mall")
        assertShown("Harbor Mall", "Quay", RENAME, "Remove", "Keep")
        assertNotShown("Harbor")
        assertNull(dials.last())
        tap("Keep")
        assertNotShown(RENAME)
        assertShown("Harbor", "Harbor Mall")

        // A swipe to the right keeps the target as well.
        longPress("Harbor Mall")
        swipeToTheRight()
        assertNotShown(RENAME)
        assertEquals(listOf(TO_HARBOR, MALL_BY_FERRY), targets.all)
        assertEquals(listOf(MALL_BY_FERRY), store.read())

        longPress("Harbor Mall")
        tap("Remove")
        assertNotShown(RENAME, "Harbor Mall", "Quay")
        assertShown("Harbor", NEW_TARGET)
        assertEquals(listOf(TO_HARBOR), targets.all)
        assertEquals(emptyList<Target>(), store.read())
        assertEquals(emptyList<Target>(), requested)

        // With one target left, its dial opens when the app comes back to the screen.
        onScreen(false)
        onScreen(true)
        assertEquals(TO_HARBOR, dials.last())
    }

    @Test
    fun aSavedTargetGetsTheNameThatTheUserSaysAndSaves() {
        val renamed = MALL_BY_FERRY.copy(destination = "Pier")
        store.write(listOf(MALL_BY_FERRY))
        heard += Heard.Words("pier")
        fixes = emptyFlow()
        show(listOf(TO_HARBOR))

        longPress("Harbor Mall")
        tap(RENAME)
        assertShown("Pier", "Save")
        assertNotShown("Harbor", NEW_TARGET)
        // Until the user saves the name, the target has the old one.
        assertEquals(listOf(TO_HARBOR, MALL_BY_FERRY), targets.all)
        assertEquals(listOf(MALL_BY_FERRY), store.read())

        tap("Save")
        // The chooser again.  Its last button is below the screen.
        assertShown("Harbor", "Quay", "Pier")
        assertNotShown("Harbor Mall", "Save")
        assertNull(dials.last())
        assertEquals(listOf(TO_HARBOR, renamed), targets.all)
        assertEquals(listOf(renamed), store.read())
        assertEquals(emptyList<Target>(), requested)

        // The dial is the renamed target's, and the target can be renamed again.
        tap("Pier")
        assertEquals(renamed, dials.last())
        swipeToTheRight()
        longPress("Pier")
        assertShown("Pier", "Quay", RENAME)
    }

    @Test
    fun aSwipeFromTheNameThatWasHeardLeavesTheOldName() {
        store.write(listOf(MALL_BY_FERRY))
        heard += Heard.Words("pier")
        fixes = emptyFlow()
        show(listOf(TO_HARBOR))
        longPress("Harbor Mall")
        tap(RENAME)
        assertShown("Pier", "Save")

        swipeToTheRight()
        assertShown("Harbor", "Harbor Mall")
        assertNotShown("Pier", "Save")
        assertEquals(listOf(TO_HARBOR, MALL_BY_FERRY), targets.all)
        assertEquals(listOf(MALL_BY_FERRY), store.read())
    }

    @Test
    fun aRenamedTargetKeepsItsPlaceInTheChooser() {
        val toThePier = targetTo("Pier", "Market", MARKET)
        val toTheZoo = targetTo("Zoo", "Market", MARKET)
        store.write(listOf(toThePier, toTheZoo))
        heard += Heard.Words("docks")
        show(listOf(TO_HARBOR, TO_HILLS))
        // The market's targets are first: to the hills from the build, then the two saved ones.
        fixAt(MARKET)
        assertEquals(listOf("Market", "Hills", "Pier", "Zoo"), textsFromTheTop("Zoo", "Pier", "Hills", "Market"))

        // A target that went to the end of the list would come after the zoo.
        longPress("Pier")
        tap(RENAME)
        tap("Save")
        assertEquals(listOf("Market", "Hills", "Docks", "Zoo"), textsFromTheTop("Zoo", "Docks", "Hills", "Market"))
        assertEquals(listOf(TO_HARBOR, TO_HILLS, toThePier.copy(destination = "Docks"), toTheZoo), targets.all)
    }

    @Test
    fun afterARenameTheChooserIsWhereItWasScrolledTo() {
        store.write(listOf(MALL_BY_FERRY))
        heard += Heard.Words("pier")
        fixes = emptyFlow()
        show(FOUR_TARGETS)
        // The saved target is the last of the list, below the screen until the user scrolls.
        assertNotShown("Harbor Mall")
        scrollToTheEnd()
        val top = compose.onNodeWithText("Harbor Mall").assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top

        longPress("Harbor Mall")
        tap(RENAME)
        tap("Save")
        assertEquals(top, compose.onNodeWithText("Pier").assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top, 1f)
        assertNotShown("Harbor")
    }

    @Test
    fun whileTheNameIsAskedForItDoesNotSelectByThePosition() {
        store.write(listOf(MALL_BY_FERRY))
        show(listOf(TO_HARBOR, TO_DEPOT))
        // Between the library and the quay two targets are near.
        fixAt(north(LIBRARY, 150.0))
        longPress("Harbor Mall")
        tap(RENAME)
        assertShown("New name")

        // The recognizer takes the app off the screen and brings it back.
        onScreen(false)
        onScreen(true)
        assertEquals(0, position.subscriptionCount.value)
        // At the pool the dial to the depot would open by itself.
        fixAt(POOL)
        assertShown("New name")
        assertNull(dials.last())
        assertEquals(emptyList<Target>(), requested)
    }

    @Test
    fun aNameThatAnotherTargetAtTheStopHasIsNotSaved() {
        val toThePier = targetTo("Pier", "Library", LIBRARY)
        store.write(listOf(toThePier))
        heard += listOf(Heard.Words("harbor"), Heard.Words("docks"))
        fixes = emptyFlow()
        show(listOf(TO_HARBOR))

        longPress("Pier")
        tap(RENAME)
        tap("Save")
        assertShown("Harbor", "In use at this stop", "Say again")
        assertNotShown("Save", NEW_TARGET)
        assertEquals(listOf(TO_HARBOR, toThePier), targets.all)
        assertEquals(listOf(toThePier), store.read())

        tap("Say again")
        tap("Save")
        assertShown("Harbor", "Docks", NEW_TARGET)
        assertEquals(listOf(TO_HARBOR, toThePier.copy(destination = "Docks")), targets.all)
    }

    @Test
    fun aBuildTargetWhosePlaceTheRenamedOneHadIsListedAgain() {
        val withOtherLines = TO_HARBOR.copy(lines = TO_HARBOR.lines + ("9" to TO_HARBOR.lines.getValue("7")))
        store.write(listOf(withOtherLines, MALL_BY_FERRY))
        heard += Heard.Words("docks")
        fixes = emptyFlow()
        show(listOf(TO_HARBOR))
        assertEquals(listOf(withOtherLines, MALL_BY_FERRY), targets.all)

        longPress("Harbor")
        tap(RENAME)
        tap("Save")
        // The other saved target, to Harbor Mall, is further down in the list.
        assertShown("Docks", "Harbor", "Quay")
        assertEquals(listOf(TO_HARBOR, withOtherLines.copy(destination = "Docks"), MALL_BY_FERRY), targets.all)
        // The build target has no edit screen, as before.
        longPress("Harbor")
        assertNotShown(RENAME)
        assertEquals(TO_HARBOR, dials.last())
    }
}
