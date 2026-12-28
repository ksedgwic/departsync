package com.bonsai.departsync

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.wear.compose.foundation.lazy.ScalingLazyListState
import com.bonsai.departsync.dial.Line
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import javax.imageio.ImageIO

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

    /** The agencies' logos that the app has. */
    private val logos = mutableStateMapOf<String, ImageBitmap>()

    /** How the text [text] is laid out on the screen: its rows, and whether it is cut off. */
    private fun layoutOf(text: String): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
        return layouts.single()
    }

    /** The text ends in an ellipsis in place of its last part. */
    private fun TextLayoutResult.isCutOff() = (0 until lineCount).any(::isLineEllipsized)

    private fun show(targets: List<Target>) = compose.setContent {
        list = rememberChooserList(targets)
        Chooser(
            targets,
            list,
            logoOf = { logos[it] },
            onChoose = { chosen += it },
            onNew = { news++ },
            canEdit = { it in saved },
            onEdit = { edited += it },
        )
    }

    @Test
    fun theTargetsOfOneStopAreOneGroup() {
        val (richmond, sf, jackLondon) = SAMPLE_TARGETS
        val oakland = StopGroup("BA", "19th Street Oakland", listOf(richmond, sf))
        val broadway = StopGroup("AC", "Broadway & 17th St", listOf(jackLondon))

        assertEquals(listOf(oakland, broadway), groupedByStop(listOf(richmond, sf, jackLondon)))
        // Also when another stop's target is between them in the list.
        assertEquals(listOf(oakland, broadway), groupedByStop(listOf(richmond, jackLondon, sf)))
        assertEquals(listOf(broadway, oakland.copy(targets = listOf(sf, richmond))), groupedByStop(listOf(jackLondon, sf, richmond)))
    }

    @Test
    fun twoAgenciesStopsOfOneNameAreTwoGroups() {
        val (byTrain, _, jackLondon) = SAMPLE_TARGETS
        val byBus = jackLondon.copy(stop = byTrain.stop)

        assertEquals(
            listOf(StopGroup("BA", "19th Street Oakland", listOf(byTrain)), StopGroup("AC", "19th Street Oakland", listOf(byBus))),
            groupedByStop(listOf(byTrain, byBus)),
        )
    }

    @Test
    fun aStopsNameHasTheLogoOfItsAgencyBeforeIt() {
        // Twice as wide as high.
        logos["BA"] = plainLogo(80, 40, LOGO_BLUE)
        show(SAMPLE_TARGETS)

        // A screen reader says the kind of transit for the logo.
        val logo = compose.onNodeWithContentDescription("BART").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val name = compose.onNodeWithText("19th Street Oakland").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        // 12 dp high, on a screen with two pixels for each dp.
        assertEquals(24f, logo.height, 0.5f)
        assertEquals(48f, logo.width, 0.5f)
        assertTrue(logo.right < name.left)
        assertEquals(name.center.y, logo.center.y, 1f)

        // The other stop's agency has no logo, and its name stands alone.
        compose.onNodeWithContentDescription("bus").assertDoesNotExist()
        compose.onNodeWithText("Broadway & 17th St").assertIsDisplayed()

        compose.onRoot().captureRoboImage("build/outputs/roborazzi/chooser-logo.png")
        val picture = ImageIO.read(File("build/outputs/roborazzi/chooser-logo.png"))
        fun colourAt(x: Float, y: Float) = picture.getRGB(x.toInt(), y.toInt()) and 0xFFFFFF
        assertEquals(LOGO_BLUE.toInt() and 0xFFFFFF, colourAt(logo.center.x, logo.center.y))
        // The logo is on a white plate, which is 2 dp wider on each side and higher.  Outside it the screen is black.
        for ((dx, dy) in listOf(-2 to 0, 2 to 0, 0 to -2, 0 to 2)) {
            val x = logo.center.x + dx * (logo.width / 4 + 1)
            val y = logo.center.y + dy * (logo.height / 4 + 1)
            assertEquals("$dx, $dy", 0xFFFFFF, colourAt(x, y))
            assertEquals("$dx, $dy", 0x000000, colourAt(x + dx * 3, y + dy * 3))
        }
    }

    @Test
    fun aLogoThatComesLaterIsShownThen() {
        show(SAMPLE_TARGETS)
        compose.onNodeWithContentDescription("BART").assertDoesNotExist()
        compose.onNodeWithText("19th Street Oakland").assertIsDisplayed()

        logos["BA"] = plainLogo(80, 40, LOGO_BLUE)

        compose.onNodeWithContentDescription("BART").assertIsDisplayed()
        compose.onNodeWithText("19th Street Oakland").assertIsDisplayed()
    }

    @Test
    fun aWideLogoIsDrawnLessHighAndLeavesTheNameItsRoom() {
        // Ten times as wide as high.  At 12 dp high it would be 120 dp wide.
        logos["BA"] = plainLogo(400, 40, LOGO_BLUE)
        show(SAMPLE_TARGETS)

        val logo = compose.onNodeWithContentDescription("BART").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        // 48 dp wide, and a tenth of that high.
        assertEquals(96f, logo.width, 0.5f)
        assertEquals(9.6f, logo.height, 1f)
        compose.onNodeWithText("19th Street Oakland").assertIsDisplayed()
        // The name has no room beside this logo in one row.  It goes on in a second row and is whole.
        val name = layoutOf("19th Street Oakland")
        assertEquals(2, name.lineCount)
        assertFalse(name.isCutOff())
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/chooser-wide-logo.png")
    }

    @Test
    fun aNameInTwoRowsIsBrokenNearItsMiddle() {
        val bus = SAMPLE_TARGETS.last()
        // 3.7 times as wide as high, as a wide logo of an agency is.
        logos[bus.agency] = plainLogo(148, 40, LOGO_BLUE)
        show(listOf(bus))

        val name = layoutOf("Broadway & 17th St")
        assertEquals(2, name.lineCount)
        assertFalse(name.isCutOff())
        // Not "Broadway & 17th" and "St".
        assertEquals("Broadway", "Broadway & 17th St".substring(0, name.getLineEnd(0, visibleEnd = true)))
    }

    @Test
    fun aNameThatHasRoomBesideTheLogoIsOnOneRow() {
        logos["BA"] = plainLogo(80, 40, LOGO_BLUE)
        show(SAMPLE_TARGETS)

        for (text in listOf("19th Street Oakland", "Broadway & 17th St")) {
            assertEquals(text, 1, layoutOf(text).lineCount)
            assertFalse(text, layoutOf(text).isCutOff())
        }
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
    fun aLinesNameIsWhiteOnADarkColourAndBlackOnALightOne() {
        val light = 0x87D2DF
        val dark = 0x6A1B9A
        val lines = mapOf("12" to Line(0xFF000000 or light.toLong(), "12"), "72M" to Line(0xFF000000 or dark.toLong(), "72M"))
        show(listOf(SAMPLE_TARGETS[2].copy(lines = lines)))
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/chooser-dark-line.png")
        val picture = ImageIO.read(File("build/outputs/roborazzi/chooser-dark-line.png"))

        // Whether the box of the line with [colour] holds a point that is
        // nearly white, and one that is nearly black.  The box is the
        // rectangle around the points of that colour.
        fun whiteAndBlackIn(colour: Int): Pair<Boolean, Boolean> {
            val points = (0 until picture.width).flatMap { x -> (0 until picture.height).map { y -> x to y } }
            val box = points.filter { (x, y) -> picture.getRGB(x, y) and 0xFFFFFF == colour }
            assertTrue("no point of the colour %06x".format(colour), box.isNotEmpty())
            val inside = points.filter { (x, y) ->
                x in box.minOf { it.first }..box.maxOf { it.first } && y in box.minOf { it.second }..box.maxOf { it.second }
            }.map { (x, y) -> listOf(16, 8, 0).map { picture.getRGB(x, y) shr it and 0xFF } }
            return inside.any { parts -> parts.all { it >= 0xE0 } } to inside.any { parts -> parts.all { it <= 0x20 } }
        }

        val (whiteOnDark, blackOnDark) = whiteAndBlackIn(dark)
        assertTrue(whiteOnDark)
        assertFalse(blackOnDark)
        val (whiteOnLight, blackOnLight) = whiteAndBlackIn(light)
        assertFalse(whiteOnLight)
        assertTrue(blackOnLight)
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
