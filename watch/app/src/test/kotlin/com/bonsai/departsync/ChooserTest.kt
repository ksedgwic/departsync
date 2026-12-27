package com.bonsai.departsync

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.wear.compose.foundation.lazy.ScalingLazyListState
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The chooser on a round screen of 192 dp.  The tests also write its picture
 * to build/outputs/roborazzi/, for looking at.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w192dp-h192dp-round-xhdpi")
class ChooserTest {
    @get:Rule(order = 0)
    val composeActivity = ComposeActivityRule()

    @get:Rule(order = 1)
    val compose = createComposeRule()

    private val chosen = mutableListOf<Target>()
    private val edited = mutableListOf<Target>()
    private var news = 0

    /** The targets that the user set up on the watch. */
    private var saved = emptyList<Target>()

    private lateinit var list: ScalingLazyListState

    private fun show(targets: List<Target>) = compose.setContent {
        list = rememberChooserList(targets)
        Chooser(targets, list, onChoose = { chosen += it }, onNew = { news++ }, canEdit = { it in saved }, onEdit = { edited += it })
    }

    @Test
    fun theTargetsOfOneStopAreOneGroup() {
        val (richmond, sf, jackLondon) = SAMPLE_TARGETS
        val oakland = StopGroup("19th Street Oakland", listOf(richmond, sf))
        val broadway = StopGroup("Broadway & 17th St", listOf(jackLondon))

        assertEquals(listOf(oakland, broadway), groupedByStop(listOf(richmond, sf, jackLondon)))
        // Also when another stop's target is between them in the list.
        assertEquals(listOf(oakland, broadway), groupedByStop(listOf(richmond, jackLondon, sf)))
        assertEquals(listOf(broadway, oakland.copy(targets = listOf(sf, richmond))), groupedByStop(listOf(jackLondon, sf, richmond)))
    }

    @Test
    fun withThreeTargetsAtTheFirstStopItOpensWithTheSecondOneInTheMiddle() {
        show(listOf(TO_HILLS, TO_LAKE, targetTo("Depot", "Market", MARKET), TO_HARBOR))

        for (text in listOf("Market", "Hills", "Lake", "Depot")) compose.onNodeWithText(text).assertIsDisplayed()
        // The items: the stop's name, then its three targets.
        compose.runOnIdle { assertEquals(2 to 0, list.centerItemIndex to list.centerItemScrollOffset) }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/chooser-one-stop.png")
    }

    @Test
    fun withTwoTargetsAtTheFirstStopItOpensWithTheFirstOneInTheMiddle() {
        show(SAMPLE_TARGETS)

        for (text in listOf("19th Street Oakland", "Richmond", "SF", "Broadway & 17th St")) {
            compose.onNodeWithText(text).assertIsDisplayed()
        }
        compose.runOnIdle { assertEquals(1 to 0, list.centerItemIndex to list.centerItemScrollOffset) }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/chooser-two-stops.png")
    }

    @Test
    fun aButtonShowsTheDestinationAndTheNamesOfTheLines() {
        show(listOf(SAMPLE_TARGETS[2]))

        for (text in listOf("Broadway & 17th St", "Jack London Sq", "12", "72", "72M")) {
            compose.onNodeWithText(text).assertIsDisplayed()
        }
    }

    @Test
    fun theLastButtonIsForANewTarget() {
        show(listOf(TO_HARBOR))

        compose.onNodeWithText("New target").assertIsDisplayed().performClick()
        assertEquals(1, news)
        assertEquals(emptyList<Target>(), chosen)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/chooser-new-target.png")
    }

    @Test
    fun withoutATargetTheButtonForANewTargetIsAloneInTheMiddle() {
        show(emptyList())

        val button = compose.onNodeWithText("New target").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0 to 0, list.centerItemIndex to list.centerItemScrollOffset) }
        val bounds = button.fetchSemanticsNode().boundsInRoot
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertEquals(screen.center.y, bounds.center.y, 2f)
        button.performClick()
        assertEquals(1, news)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/chooser-no-targets.png")
    }

    @Test
    fun aLongPressOnASavedTargetGivesItForAnEditAndOnAnotherItIsATap() {
        saved = listOf(TO_LAKE)
        show(listOf(TO_HILLS, TO_LAKE))

        compose.onNodeWithText("Lake").performTouchInput { longClick() }
        assertEquals(listOf(TO_LAKE), edited)
        // It does not open the dial as well.
        assertEquals(emptyList<Target>(), chosen)

        // A button that has nothing for a long press takes it as a tap, as any button does.
        compose.onNodeWithText("Hills").performTouchInput { longClick() }
        assertEquals(listOf(TO_LAKE), edited)
        assertEquals(listOf(TO_HILLS), chosen)
    }

    @Test
    fun aTapOnAButtonChoosesItsTarget() {
        val (richmond, sf) = SAMPLE_TARGETS
        show(SAMPLE_TARGETS)

        compose.onNodeWithText("SF").performClick()
        assertEquals(listOf(sf), chosen)
        compose.onNodeWithText("Richmond").performClick()
        assertEquals(listOf(sf, richmond), chosen)
    }
}
