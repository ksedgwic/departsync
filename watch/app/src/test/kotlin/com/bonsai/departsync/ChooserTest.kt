package com.bonsai.departsync

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyListState
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import com.bonsai.departsync.dial.Line
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.cos
import kotlin.math.sin

/** The word on the chooser's buttons for a new target.  The screens call a target a trip. */
private const val ADD_TRIP = "Add trip"

/**
 * The last button of a stop has 5 dp under it in its row, for the border.  So it is 2.5 dp above the row's
 * middle, in pixels.
 */
private const val LAST_BUTTON_ABOVE_ITS_ROWS_MIDDLE = 5f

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

    /** Where [text] is on the screen, in pixels.  For a button's word it is the button. */
    private fun boundsOf(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot

    /** The chooser's picture, which is also written as [name], as the colour at a place in pixels. */
    private fun pictureAs(name: String): (Int, Int) -> Int {
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
        return coloursOf("build/outputs/roborazzi/$name.png")
    }

    /**
     * The row with [text] is in the middle of the screen, where a list opens.  The text is [below] the row's
     * middle, in pixels.
     */
    private fun assertInTheMiddle(text: String, below: Float = 0f) {
        val row = boundsOf(text)
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue("$text at ${row.center.y} of ${screen.height}", kotlin.math.abs(row.center.y - below - screen.center.y) <= 2f)
    }

    /**
     * The chooser's buttons for a new target that the list draws now, from the top.  A list with targets has
     * two, and draws the ones that are on the screen or just beyond its edge.  A list keeps a row that it has
     * scrolled away, and such a row has no place: it does not count.
     */
    private fun addTripButtons() =
        compose.onAllNodesWithText(ADD_TRIP).fetchSemanticsNodes().filter { it.layoutInfo.isPlaced }.map { it.boundsInRoot }.sortedBy { it.top }

    /** Of the buttons for a new target that the list draws now, the one nearest to the top, or with [last] to the bottom. */
    private fun addTripButton(last: Boolean): SemanticsNodeInteraction {
        val buttons = compose.onAllNodesWithText(ADD_TRIP)
        val drawn = buttons.fetchSemanticsNodes().withIndex().filter { it.value.layoutInfo.isPlaced }
        val button = if (last) drawn.maxBy { it.value.boundsInRoot.top } else drawn.minBy { it.value.boundsInRoot.top }
        return buttons[button.index]
    }

    /**
     * The chooser for [targets].  Its list opens as in the app, there with [at] as the target to open at, or
     * with the row [opensAt] in the middle, or that row [above] pixels above the middle.  The button for a new
     * target is row 0 of a list with targets.  It fills the screen, or the place that [modifier] gives it.
     * With [from] the user is at that position.
     */
    private fun show(
        targets: List<Target>,
        opensAt: Int? = null,
        above: Int = 0,
        modifier: Modifier = Modifier,
        at: Target? = null,
        from: Position? = null,
    ) = compose.setContent {
        list = if (opensAt == null) rememberChooserList(targets, at) else rememberScalingLazyListState(opensAt, above)
        Chooser(
            targets,
            list,
            from,
            logoOf = { logos[it] },
            onChoose = { chosen += it },
            onNew = { news++ },
            canEdit = { it in saved },
            onEdit = { edited += it },
            modifier = modifier,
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
        // The name has no room beside this logo.  It is under the logo, in one row.
        val name = layoutOf("19th Street Oakland")
        assertEquals(1, name.lineCount)
        assertFalse(name.isCutOff())
        assertTrue(logo.bottom < boundsOf("19th Street Oakland").top)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/chooser-wide-logo.png")
    }

    @Test
    fun aNameThatHasNoRoomBesideTheLogoIsUnderItAndBothAreInTheMiddle() {
        val bus = SAMPLE_TARGETS.last()
        // 3.7 times as wide as high, as a wide logo of an agency is.
        logos[bus.agency] = plainLogo(148, 40, LOGO_BLUE)
        show(listOf(bus))

        val logo = compose.onNodeWithContentDescription("bus").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val name = boundsOf("Broadway & 17th St")
        assertEquals(1, layoutOf("Broadway & 17th St").lineCount)
        assertFalse(layoutOf("Broadway & 17th St").isCutOff())
        assertEquals(192f, logo.center.x, 1f)
        assertEquals(192f, name.center.x, 1f)
        // The plate goes on for 2 dp under the logo, and the name is 2 dp under the plate.
        assertEquals(8f, name.top - logo.bottom, 1f)
        pictureAs("chooser-logo-above-name")
    }

    @Test
    fun theLogoIsBeforeTheNameAsLongAsBothHaveRoomInOneRow() {
        val bus = SAMPLE_TARGETS.last()
        show(listOf(bus))
        // A stop's name and logo have a place of 148 dp: 296 pixels.  The plate is
        // 2 dp wider than the logo on each side, and the name is 5 dp from it.
        val widest = 296 - layoutOf("Broadway & 17th St").size.width - 8 - 10
        // This test needs a logo that is not drawn less high: at most 48 dp wide.
        assertTrue("$widest", widest in 1..96)

        logos[bus.agency] = plainLogo(widest, 24, LOGO_BLUE)
        var logo = compose.onNodeWithContentDescription("bus").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        var name = boundsOf("Broadway & 17th St")
        assertTrue(logo.right < name.left)
        assertEquals(name.center.y, logo.center.y, 1f)
        // The two take the whole width: the plate starts 22 dp from the screen's left, and the name ends as far from its right.
        assertEquals(44f, logo.left - 4, 0.5f)
        assertEquals(340f, name.right, 0.5f)

        // One pixel wider, and the name goes under the logo.
        logos[bus.agency] = plainLogo(widest + 1, 24, LOGO_BLUE)
        logo = compose.onNodeWithContentDescription("bus").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        name = boundsOf("Broadway & 17th St")
        assertTrue(logo.bottom < name.top)
        assertEquals(192f, logo.center.x, 1f)
        assertEquals(192f, name.center.x, 1f)
    }

    @Test
    fun aLongNameUnderTheLogoHasTwoRowsAndEachIsInTheMiddle() {
        val bus = SAMPLE_TARGETS.last().copy(stop = listOf("Telegraph Avenue", "& West Grand Avenue"))
        logos[bus.agency] = plainLogo(148, 40, LOGO_BLUE)
        show(listOf(bus))

        val text = "Telegraph Avenue & West Grand Avenue"
        val name = layoutOf(text)
        assertEquals(2, name.lineCount)
        assertFalse(name.isCutOff())
        // The rows are of about the same length: not all but the last word in the first one.
        assertEquals("Telegraph Avenue &", text.substring(0, name.getLineEnd(0, visibleEnd = true)))
        val left = boundsOf(text).left
        for (row in 0..1) {
            assertEquals("row $row", 192f, left + (name.getLineLeft(row) + name.getLineRight(row)) / 2, 1f)
        }
        val logo = compose.onNodeWithContentDescription("bus").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals(192f, logo.center.x, 1f)
        assertTrue(logo.bottom < boundsOf(text).top)
        pictureAs("chooser-logo-above-long-name")
    }

    @Test
    fun aNameInTwoRowsWithoutALogoHasEachRowInTheMiddle() {
        val text = "Telegraph Avenue & West Grand Avenue"
        show(listOf(SAMPLE_TARGETS.last().copy(stop = listOf("Telegraph Avenue", "& West Grand Avenue"))))

        val name = layoutOf(text)
        assertEquals(2, name.lineCount)
        val left = boundsOf(text).left
        for (row in 0..1) {
            assertEquals("row $row", 192f, left + (name.getLineLeft(row) + name.getLineRight(row)) / 2, 1f)
        }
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
    fun theWordToIsOnItsOwnRowBetweenAStopsNameAndItsFirstButton() {
        val (richmond, sf) = SAMPLE_TARGETS
        logos["BA"] = plainLogo(79, 48, LOGO_BLUE)
        show(listOf(richmond, sf))

        val name = boundsOf("19th Street Oakland")
        val to = compose.onNodeWithText("to").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val button = boundsOf("Richmond")
        // Right under the name with its logo, in the middle, and the first button is 4 dp under it as under any
        // row of the list.  The logo's plate is a pixel higher than the name.
        assertTrue("$name $to", to.top - name.bottom in 0f..1f)
        assertEquals(192f, to.center.x, 1f)
        assertEquals(8f, button.top - to.bottom, 0.5f)
        // Smaller than the name and grey, as the other words of the app that are no names.
        val style = layoutOf("to").layoutInput.style
        assertEquals(12.sp, style.fontSize)
        assertEquals(WORD_GREY, style.color)
        assertEquals(1, layoutOf("to").lineCount)
        // Once for a stop, not once for a button.
        compose.onAllNodesWithText("to").assertCountEquals(1)
        pictureAs("chooser-to")
    }

    @Test
    fun withAPositionAStopsFirstRowIsItsWalkingTimeWithTheWalkingFigure() {
        logos["XX"] = plainLogo(40, 40, LOGO_BLUE)
        // The market is a walk of about ten minutes away.
        show(listOf(TO_HILLS, TO_LAKE, TO_HARBOR), from = north(MARKET, -600.0))

        val time = compose.onNodeWithText("10 min").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val figure = compose.onNodeWithContentDescription("on foot").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val name = boundsOf("Market")
        // The first of the two stops' logos.
        val logo = compose.onAllNodesWithContentDescription("bus").onFirst().fetchSemanticsNode().boundsInRoot
        // Above the name and its logo, and the figure and the time are in the middle together.
        assertTrue("$time $name $logo", minOf(name.top, logo.top) - time.bottom in 0f..1f)
        assertTrue("$figure $time", time.left - figure.right in 5f..7f)
        assertEquals(192f, (figure.left + time.right) / 2, 1f)
        // The figure is 13 dp high, and as wide as the dial's figure is for that height.
        assertEquals(26f, figure.height, 0.5f)
        assertEquals(26f * 13 / 21.5f, figure.width, 1f)
        // White, as the name: it is a fact about the stop.
        val style = layoutOf("10 min").layoutInput.style
        assertEquals(12.sp, style.fontSize)
        assertEquals(Color.White, style.color)
        // Once for a stop, not once for a button.
        compose.onAllNodesWithText("10 min").assertCountEquals(1)
        pictureAs("chooser-walk")
    }

    @Test
    fun aStopThatIsFurtherThanAWalkOfThirtyMinutesHasItsMilesWithoutTheFigure() {
        // 4 km in a straight line.
        show(listOf(TO_HARBOR), from = MARKET)

        val miles = compose.onNodeWithText("2.5 mi").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(boundsOf("Library").top - miles.bottom in 0f..1f)
        assertEquals(192f, miles.center.x, 1f)
        compose.onNodeWithContentDescription("on foot").assertDoesNotExist()
        pictureAs("chooser-miles")
    }

    @Test
    fun fromTenMilesOnTheMilesAreWhole() {
        show(listOf(TO_HARBOR), from = north(LIBRARY, 20_000.0))

        compose.onNodeWithText("12 mi").assertIsDisplayed()
    }

    @Test
    fun withoutAPositionAStopHasNoDistance() {
        show(listOf(TO_HILLS, TO_LAKE, TO_HARBOR))

        assertTrue(boundsOf("Market").top > 0f)
        compose.onNodeWithContentDescription("on foot").assertDoesNotExist()
        // Neither minutes nor miles.
        compose.onAllNodesWithText(" mi", substring = true).assertCountEquals(0)
    }

    @Test
    fun theWordToIsUnderANameThatIsUnderItsLogo() {
        val bus = SAMPLE_TARGETS.last()
        // 3.7 times as wide as high, as a wide logo of an agency is.
        logos[bus.agency] = plainLogo(148, 40, LOGO_BLUE)
        show(listOf(bus))

        val logo = compose.onNodeWithContentDescription("bus").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val name = boundsOf("Broadway & 17th St")
        val to = compose.onNodeWithText("to").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(logo.bottom < name.top)
        assertEquals(name.bottom, to.top, 0.5f)
        assertEquals(192f, to.center.x, 1f)
        assertEquals(8f, boundsOf("Jack London Sq").top - to.bottom, 0.5f)
        pictureAs("chooser-to-under-logo")
    }

    @Test
    fun eachStopHasTheWordToUnderItsName() {
        // The first stop's second button is in the middle of the screen.  The stop's name is at the top, and the
        // second stop's name is at the bottom.
        show(SAMPLE_TARGETS, opensAt = 3)

        compose.onAllNodesWithText("to").assertCountEquals(2)
        val second = boundsOf("Broadway & 17th St")
        val under = compose.onAllNodesWithText("to").fetchSemanticsNodes().map { it.boundsInRoot }.single { it.top >= second.bottom - 0.5f }
        assertEquals(second.bottom, under.top, 0.5f)
    }

    @Test
    fun theRowsOfAStopAreItsNameAndItsTargets() {
        // Two targets at the first stop, one at the second.
        val groups = groupedByStop(SAMPLE_TARGETS)

        assertEquals(listOf(0..2, 3..4), rowsOfStops(groups, firstRow = 0))
        // In the chooser, where the button for a new target is above the stops.
        assertEquals(listOf(1..3, 4..5), rowsOfStops(groups, firstRow = 1))
        // In a list with two rows above the stops.
        assertEquals(listOf(2..4, 5..6), rowsOfStops(groups, firstRow = 2))
        assertEquals(emptyList<IntRange>(), rowsOfStops(emptyList(), firstRow = 0))
    }

    @Test
    fun aBorderGoesAroundAStopsNameAndItsTargets() {
        // The second stop's one button is in the middle of the screen, at its full size.
        show(SAMPLE_TARGETS, opensAt = 5)
        val button = boundsOf("Jack London Sq")
        val colourAt = pictureAs("chooser-border")
        val y = button.center.y.toInt()

        // The line is 2 dp wide and 14 dp from the screen's edge, as the list is.  Beside it the screen is black.
        for (x in LEFT_LINE + RIGHT_LINE) assertEquals("at $x", BORDER_COLOUR, colourAt(x, y))
        for (x in listOf(LEFT_LINE.first - 1, RIGHT_LINE.last + 1)) assertEquals("at $x", SCREEN_COLOUR, colourAt(x, y))
        for (x in listOf(LEFT_LINE.last + 1, RIGHT_LINE.first - 1)) assertEquals("at $x", SCREEN_COLOUR, colourAt(x, y))
        // The button keeps 5 dp from the border's outer edge, so 3 dp are free between the line and the button.
        assertEquals(38f, button.left, 0.5f)
        assertEquals(346f, button.right, 0.5f)
        assertEquals(BUTTON_COLOUR, colourAt(button.left.toInt() + 4, y))

        // The border's lower edge is under the stop's last button, with the same room.
        val under = button.bottom.toInt()
        assertEquals(SCREEN_COLOUR, colourAt(192, under + 5))
        for (dy in 6..9) assertEquals("$dy under the button", BORDER_COLOUR, colourAt(192, under + dy))
        // The button for a new target after the last stop is outside the border: 4 dp under it, and no line beside it.
        val newTarget = addTripButtons().single { it.top > button.bottom }
        assertEquals(under + 18f, newTarget.top, 0.5f)
        for (dy in listOf(10, 17)) assertEquals("$dy under the button", SCREEN_COLOUR, colourAt(192, under + dy))
        for (x in LEFT_LINE + RIGHT_LINE) assertTrue("at $x", colourAt(x, newTarget.center.y.toInt()) != BORDER_COLOUR)
    }

    @Test
    fun aBordersUpperEdgeIsAboveTheStopsName() {
        // The second stop's name is in the middle of the screen, at its full size.
        show(SAMPLE_TARGETS, opensAt = 4)
        val above = boundsOf("Broadway & 17th St").top.toInt()
        val colourAt = pictureAs("chooser-border-name")

        // The line's outer edge is 6 dp above the name.
        for (dy in 9..12) assertEquals("$dy above the name", BORDER_COLOUR, colourAt(192, above - dy))
        assertEquals(SCREEN_COLOUR, colourAt(192, above - 8))
        // Above it are 4 dp without a line, then the first stop's border.
        for (dy in listOf(13, 20)) assertEquals("$dy above the name", SCREEN_COLOUR, colourAt(192, above - dy))
        for (dy in 21..24) assertEquals("$dy above the name", BORDER_COLOUR, colourAt(192, above - dy))
        assertEquals(SCREEN_COLOUR, colourAt(192, above - 25))

        // A corner is a quarter of a circle of 20 dp.  Its middle is about 7 dp to the right of the left side and
        // as far under the upper edge, and where the two would meet the screen is black.
        val edge = above - 12
        assertEquals(BORDER_COLOUR, colourAt(LEFT_LINE.first + 13, edge + 13))
        assertEquals(SCREEN_COLOUR, colourAt(LEFT_LINE.first + 1, edge + 1))
    }

    @Test
    fun aLongNameKeepsItsRoomFromTheBorder() {
        show(listOf(SAMPLE_TARGETS.last().copy(stop = listOf("Ab cd ef gh ij kl mn op qr st uv wx yz ab cd ef gh ij kl mn op qr st uv wx yz"))), opensAt = 1)

        // The name fills its rows.  They end 8 dp from the border's outer edge: 3 dp more than the buttons do.
        val name = compose.onNodeWithText("Ab cd", substring = true).fetchSemanticsNode().boundsInRoot
        assertTrue("$name", name.left >= 44f && name.right <= 340f)
        assertTrue("$name", name.width > 260f)
        assertTheUpperCornersAreWhole(pictureAs("chooser-border-long-name"))
    }

    @Test
    fun aLogoAndANameThatTakeTheWholeWidthAreClearOfTheBordersCorners() {
        val bus = SAMPLE_TARGETS.last()
        show(listOf(bus), opensAt = 1)
        // The widest logo that leaves this name its one row beside it, in a place of 148 dp: 296 pixels.
        logos[bus.agency] = plainLogo(296 - layoutOf("Broadway & 17th St").size.width - 8 - 10, 24, LOGO_BLUE)

        val logo = compose.onNodeWithContentDescription("bus").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val name = boundsOf("Broadway & 17th St")
        assertTrue(logo.right < name.left)
        assertEquals(44f, logo.left - 4, 0.5f)
        assertTheUpperCornersAreWhole(pictureAs("chooser-border-wide-header"))
    }

    /**
     * The two upper corners of the first border from the top are drawn whole, with nothing over them, in a
     * picture of the chooser.  A corner's line is 2 dp wide, around a quarter of a circle of 20 dp.
     */
    private fun assertTheUpperCornersAreWhole(colourAt: (Int, Int) -> Int) {
        val edge = (0..383).first { colourAt(192, it) == BORDER_COLOUR }
        // In pixels: the middle of the left side's line is at 30, and the circle's centre is 40 to the right of it
        // and 40 under the middle of the upper edge's line.
        for (degrees in 0..90 step 5) {
            // One pixel inside each edge of the line, which is 4 pixels wide.
            for (radius in listOf(39.0, 41.0)) {
                val dx = radius * cos(Math.toRadians(degrees.toDouble()))
                val y = (edge + 42 - radius * sin(Math.toRadians(degrees.toDouble()))).toInt()
                assertEquals("left, $degrees degrees, $radius", BORDER_COLOUR, colourAt((70 - dx).toInt(), y))
                assertEquals("right, $degrees degrees, $radius", BORDER_COLOUR, colourAt((314 + dx).toInt(), y))
            }
        }
    }

    @Test
    fun aBordersEdgesAreSharpWithLargerText() {
        // With larger text a row's height is an odd number of pixels at some sizes.
        var textSize by mutableStateOf(1f)
        val bus = SAMPLE_TARGETS.last()
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, textSize)) {
                // The stop's name is in the middle of the screen.
                Chooser(listOf(bus), rememberScalingLazyListState(1), from = null, logoOf = { null }, onChoose = {}, onNew = {}, canEdit = { false }, onEdit = {})
            }
        }

        val heights = mutableSetOf<Int>()
        for (size in listOf(1f, 1.06f, 1.12f, 1.18f, 1.24f, 1.3f)) {
            textSize = size
            compose.waitForIdle()
            val name = boundsOf("Broadway & 17th St")
            val button = boundsOf("Jack London Sq")
            val colourAt = pictureAs("chooser-border-text-$size")
            heights += (button.top - name.top).toInt()
            // Above the name and under the button: the line of 2 dp, and the black screen on both sides of it.
            val above = (1..16).map { colourAt(192, name.top.toInt() - it) }
            val under = (0..15).map { colourAt(192, button.bottom.toInt() + it) }
            for (colours in listOf(above, under)) {
                assertEquals("$size: $colours", 4, colours.count { it == BORDER_COLOUR })
                assertEquals("$size: $colours", 12, colours.count { it == SCREEN_COLOUR })
            }
        }
        // The sizes gave rows of odd and of even heights.
        assertTrue("$heights", heights.any { it % 2 == 1 } && heights.any { it % 2 == 0 })
    }

    @Test
    fun onlyTheLastButtonOfAStopHasRoomUnderItForTheBorder() {
        // A stop with three targets, as the chooser opens: its buttons are at their full size.
        show(listOf(TO_HILLS, TO_LAKE, targetTo("Depot", "Market", MARKET), TO_HARBOR))
        val (hills, lake, depot) = listOf("Hills", "Lake", "Depot").map(::boundsOf)

        // Two buttons of a stop are 4 dp apart, as two rows of the list are.
        assertEquals(8f, lake.top - hills.bottom, 0.5f)
        assertEquals(8f, depot.top - lake.bottom, 0.5f)
    }

    @Test
    fun aStopThatIsNotOnTheScreenHasNoBorderThere() {
        // Four stops with one target each.  The first stop's button is in the middle of the screen.
        show(listOf(TO_HARBOR, TO_HILLS, TO_DEPOT, targetTo("Zoo", "Park", POOL)), opensAt = 2)
        compose.onNodeWithText("Park").assertDoesNotExist()
        val above = boundsOf("Library").top.toInt()
        val colourAt = pictureAs("chooser-border-first")

        // The first stop's border begins 6 dp above its name.  Above it the screen is black for 4 dp, and no
        // line is beside the button for a new target, which is further up.
        for (x in LEFT_LINE + RIGHT_LINE) {
            assertEquals("at $x", SCREEN_COLOUR, colourAt(x, above - 16))
            for (y in 0 until above - 12) assertTrue("at $x, $y", colourAt(x, y) != BORDER_COLOUR)
        }
    }

    @Test
    fun aBorderIsDrawnInTheListsPlaceAlone() {
        // The list begins 40 dp under the top of the screen.  The stop's name is above the list's upper edge.
        val six = listOf("Hills", "Lake", "Depot", "Mill", "Quay", "Zoo").map { targetTo(it, "Market", MARKET) }
        show(six, opensAt = 4, modifier = Modifier.padding(top = 40.dp))
        compose.onNodeWithText("Market").assertDoesNotExist()
        val colourAt = pictureAs("chooser-border-place")

        for (x in LEFT_LINE + RIGHT_LINE) {
            for (y in 0 until 80) assertTrue("at $x, $y", colourAt(x, y) != BORDER_COLOUR)
            for (y in 80 until 384) assertEquals("at $x, $y", BORDER_COLOUR, colourAt(x, y))
        }
    }

    @Test
    fun theRowsKeepTheirSizeAtTheTopAndTheBottomOfTheScreen() {
        // The stop's third button is in the middle of the screen.  Its first button is at the top of the screen,
        // and its fourth button is at the bottom.
        show(listOf("Hills", "Lake", "Depot", "Mill").map { targetTo(it, "Market", MARKET) }, opensAt = 4)
        val (hills, depot, mill) = listOf("Hills", "Depot", "Mill").map(::boundsOf)
        val colourAt = pictureAs("chooser-border-edges")

        // A Wear list draws a row at the top or at the bottom smaller.  Here the buttons there are as wide as the
        // one in the middle, and the round screen cuts into them.
        assertTrue("$hills", hills.top == 0f)
        assertTrue("$mill", mill.bottom > 320f)
        assertEquals(depot.width, hills.width, 0.5f)
        assertEquals(depot.width, mill.width, 0.5f)
        assertEquals(depot.height, mill.height, 0.5f)
        // The sides of the stop's border are straight lines from the top of the screen to the fourth button.  The
        // border's lower corners begin beside that button.
        for (y in 0..mill.top.toInt()) {
            for (x in LEFT_LINE + RIGHT_LINE) assertEquals("at $x, $y", BORDER_COLOUR, colourAt(x, y))
        }
    }

    @Test
    fun aStopsNameAndItsLogoKeepTheirSizeAtTheTopOfTheScreen() {
        // Twice as wide as high.
        logos["BA"] = plainLogo(80, 40, LOGO_BLUE)
        // The first stop's first button is 36 dp above the middle of the screen, and the stop's name is at the top.
        show(SAMPLE_TARGETS, opensAt = 2, above = 72)

        val logo = compose.onNodeWithContentDescription("BART").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val name = boundsOf("19th Street Oakland")
        assertTrue("$name", name.top > 0f && name.top < 30f)
        // 12 dp high, as in the middle of the screen.
        assertEquals(24f, logo.height, 0.5f)
        assertEquals(48f, logo.width, 0.5f)
        // The other stop's name is further from the edge, and both names are of one height.
        assertEquals(boundsOf("Broadway & 17th St").height, name.height, 0.5f)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/chooser-name-at-the-top.png")
    }

    @Test
    fun theBorderOfAStopThatIsHigherThanTheScreenGoesToTheScreensEdges() {
        // Six targets at one stop, and the third button is in the middle of the screen.
        show(listOf("Hills", "Lake", "Depot", "Mill", "Quay", "Zoo").map { targetTo(it, "Market", MARKET) }, opensAt = 4)
        compose.onNodeWithText("Market").assertDoesNotExist()
        compose.onNodeWithText("Zoo").assertDoesNotExist()
        val colourAt = pictureAs("chooser-border-high")

        // The sides go from the top of the screen to its bottom.  The upper edge and the lower edge are not on the screen.
        for (y in 0 until 384) {
            for (x in LEFT_LINE + RIGHT_LINE) assertEquals("at $x, $y", BORDER_COLOUR, colourAt(x, y))
            // Here a button has no text.
            assertTrue("at 100, $y", colourAt(100, y) != BORDER_COLOUR)
        }
    }

    @Test
    fun withThreeTargetsAtTheFirstStopItOpensWithTheNameWholeAndTheThirdButtonAtTheBottom() {
        // A stop's name with its logo as wide as the sample's, and three targets.
        val (richmond, sf) = SAMPLE_TARGETS
        logos["BA"] = plainLogo(79, 48, LOGO_BLUE)
        show(listOf(richmond, sf, sf.copy(destination = "Berkeley")))

        for (text in listOf("19th Street Oakland", "to", "Richmond", "SF", "Berkeley")) compose.onNodeWithText(text).assertIsDisplayed()
        // The items: the button for a new target, the stop's name with the word under it, then its three targets.
        // The first button is 6 dp above the middle.
        compose.runOnIdle { assertEquals(2 to 12, list.centerItemIndex to list.centerItemScrollOffset) }
        assertInTheMiddle("Richmond", below = -12f)
        pictureAs("chooser-one-stop")
        // The round screen does not cut into the logo before the stop's name, or into the name.
        val logo = compose.onNodeWithContentDescription("BART").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val name = boundsOf("19th Street Oakland")
        fun isOnTheRoundScreen(x: Float, y: Float) = (x - 192) * (x - 192) + (y - 192) * (y - 192) < 192 * 192
        assertTrue("$logo", isOnTheRoundScreen(logo.left - 4, logo.top - 4))
        assertTrue("$name", isOnTheRoundScreen(name.right, name.top))
        // The third button's row with the destination, 4 dp under the button's upper edge and 18 dp high, is on the screen.
        assertTrue(boundsOf("Berkeley").top + 44 < 384)
    }

    @Test
    fun withMoreTargetsAtTheFirstStopItOpensAsWithThree() {
        var count by mutableStateOf(4)
        compose.setContent {
            val targets = listOf("Hills", "Lake", "Depot", "Mill", "Quay").take(count).map { targetTo(it, "Market", MARKET) }
            list = rememberChooserList(targets)
            Chooser(targets, list, from = null, logoOf = { null }, onChoose = {}, onNew = {}, canEdit = { false }, onEdit = {})
        }

        for (targets in 4..5) {
            count = targets
            compose.waitForIdle()
            compose.runOnIdle { assertEquals("$targets", 2 to 12, list.centerItemIndex to list.centerItemScrollOffset) }
            for (text in listOf("Market", "to", "Hills", "Lake")) compose.onNodeWithText(text).assertIsDisplayed()
        }
    }

    @Test
    fun withTwoTargetsAtTheFirstStopItOpensWithTheFirstOneInTheMiddle() {
        show(SAMPLE_TARGETS)

        for (text in listOf("19th Street Oakland", "Richmond", "SF", "Broadway & 17th St")) {
            compose.onNodeWithText(text).assertIsDisplayed()
        }
        // The first button is row 2: the button for a new target and the stop's name are above it.
        compose.runOnIdle { assertEquals(2 to 0, list.centerItemIndex to list.centerItemScrollOffset) }
        assertInTheMiddle("Richmond")
        // All of the first stop is on the screen: its border's upper edge and its lower edge.
        val colourAt = pictureAs("chooser-two-stops-border")
        val upper = boundsOf("19th Street Oakland").top.toInt() - 12
        val lower = boundsOf("SF").bottom.toInt() + 10
        for (dy in 0..3) {
            assertEquals("upper $dy", BORDER_COLOUR, colourAt(192, upper + dy))
            assertEquals("lower $dy", BORDER_COLOUR, colourAt(192, lower - 1 - dy))
        }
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
    fun aButtonForANewTargetIsAboveTheFirstStopAndAnotherAfterTheLast() {
        show(listOf(TO_HARBOR))

        // The rows: the button, the stop's name, its one target, the button again.
        compose.runOnIdle { assertEquals(4, list.layoutInfo.totalItemsCount) }
        val buttons = addTripButtons()
        assertEquals(2, buttons.size)
        assertTrue("$buttons", buttons[0].bottom < boundsOf("Library").top)
        assertTrue("$buttons", buttons[1].top > boundsOf("Harbor").bottom)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/chooser-add-trip.png")

        addTripButton(last = true).assertIsDisplayed().performClick()
        assertEquals(1, news)
        // The user scrolls to the top of the list, where the first one is in the middle of the screen.
        compose.onRoot().performTouchInput { swipeDown() }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(0, list.centerItemIndex) }
        addTripButton(last = false).assertIsDisplayed().performClick()
        assertEquals(2, news)
        assertEquals(emptyList<Target>(), chosen)
    }

    @Test
    fun withOneTargetItOpensWithItsButtonInTheMiddle() {
        show(listOf(TO_HARBOR))
        pictureAs("chooser-one-target")

        for (text in listOf("Library", "to", "Harbor")) compose.onNodeWithText(text).assertIsDisplayed()
        // The rows: the button for a new target, the stop's name, then this button.
        compose.runOnIdle { assertEquals(2 to 0, list.centerItemIndex to list.centerItemScrollOffset) }
        assertInTheMiddle("Harbor", below = -LAST_BUTTON_ABOVE_ITS_ROWS_MIDDLE)
    }

    @Test
    fun theButtonsForANewTargetAreTheFirstRowAndTheLastRowOfALongList() {
        // Three stops with four targets: nine rows with the two buttons.
        show(FOUR_TARGETS, opensAt = 0)
        compose.runOnIdle { assertEquals(9, list.layoutInfo.totalItemsCount) }

        // The first row is in the middle of the screen, and the other button is far below it.
        assertEquals(1, addTripButtons().size)
        assertEquals(192f, addTripButtons().single().center.y, 2f)
        assertTrue(addTripButtons().single().bottom < boundsOf("Library").top)
        addTripButton(last = false).performClick()
        assertEquals(1, news)

        // The user scrolls to the end of the list: the last row is in the middle, under the last stop's button.
        repeat(3) {
            compose.onRoot().performTouchInput { swipeUp() }
            compose.waitForIdle()
        }
        compose.runOnIdle { assertEquals(8, list.centerItemIndex) }
        assertEquals(1, addTripButtons().size)
        assertTrue(addTripButtons().single().top > boundsOf("Depot").bottom)
        addTripButton(last = true).performClick()
        assertEquals(2, news)
        assertEquals(emptyList<Target>(), chosen)
    }

    @Test
    fun theFirstButtonForANewTargetIsAboveTheFirstStopsBorder() {
        // The first stop's name is in the middle of the screen, at its full size.
        show(SAMPLE_TARGETS, opensAt = 1)
        val above = boundsOf("19th Street Oakland").top.toInt()
        val button = addTripButtons().single { it.bottom <= above }
        val colourAt = pictureAs("chooser-add-trip-above")

        // The border's upper edge is 6 dp above the name.  The button is outside it: 4 dp above it, as wide as
        // the list, and no line beside it.
        for (dy in 9..12) assertEquals("$dy above the name", BORDER_COLOUR, colourAt(192, above - dy))
        for (dy in listOf(13, 20)) assertEquals("$dy above the name", SCREEN_COLOUR, colourAt(192, above - dy))
        assertEquals(above - 20f, button.bottom, 0.5f)
        assertEquals(28f, button.left, 0.5f)
        assertEquals(356f, button.right, 0.5f)
        for (x in LEFT_LINE + RIGHT_LINE) assertTrue("at $x", colourAt(x, button.center.y.toInt()) != BORDER_COLOUR)
    }

    @Test
    fun withoutATargetTheButtonForANewTargetIsAloneInTheMiddle() {
        show(emptyList())

        // One button, not one for each end of the list.
        compose.onAllNodesWithText(ADD_TRIP).assertCountEquals(1)
        compose.runOnIdle { assertEquals(1, list.layoutInfo.totalItemsCount) }
        val button = compose.onNodeWithText(ADD_TRIP).assertIsDisplayed()
        compose.runOnIdle { assertEquals(0 to 0, list.centerItemIndex to list.centerItemScrollOffset) }
        val bounds = button.fetchSemanticsNode().boundsInRoot
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertEquals(screen.center.y, bounds.center.y, 2f)
        button.performClick()
        assertEquals(1, news)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/chooser-no-targets.png")
    }

    @Test
    fun aTargetsButtonHasTheRowAfterTheButtonForANewTargetAndTheStopsNames() {
        val (richmond, sf, jackLondon) = SAMPLE_TARGETS
        val groups = groupedByStop(SAMPLE_TARGETS)

        // Row 0 is the button for a new target and row 1 the first stop's name.
        assertEquals(2, rowOfButton(richmond, groups))
        assertEquals(3, rowOfButton(sf, groups))
        // Row 4 is the second stop's name.
        assertEquals(5, rowOfButton(jackLondon, groups))
        // A target is under its stop's name, also when another stop's target is before it in the list.
        assertEquals(3, rowOfButton(sf, groupedByStop(listOf(richmond, jackLondon, sf))))
        assertEquals(5, rowOfButton(jackLondon, groupedByStop(listOf(richmond, jackLondon, sf))))
        assertNull(rowOfButton(TO_HARBOR, groups))
        assertNull(rowOfButton(richmond, emptyList()))
    }

    @Test
    fun theRowOfATargetsButtonIsItsRowInTheChoosersList() {
        val groups = groupedByStop(SAMPLE_TARGETS)
        show(SAMPLE_TARGETS, opensAt = checkNotNull(rowOfButton(SAMPLE_TARGETS[2], groups)))

        // The second stop's one button is in the middle of the screen.
        assertInTheMiddle("Jack London Sq", below = -LAST_BUTTON_ABOVE_ITS_ROWS_MIDDLE)
    }

    @Test
    fun withATargetToOpenAtItOpensWithThatTargetsButtonInTheMiddle() {
        // A target of the third stop.  A list that opens at its first stop shows that stop further down, or not at all.
        show(FOUR_TARGETS, at = TO_DEPOT)

        // The rows: the button for a new target, the library with one target, the market with two, the pool's
        // name, and this button.
        compose.runOnIdle { assertEquals(7 to 0, list.centerItemIndex to list.centerItemScrollOffset) }
        for (text in listOf("Pool", "Depot")) compose.onNodeWithText(text).assertIsDisplayed()
        assertInTheMiddle("Depot", below = -LAST_BUTTON_ABOVE_ITS_ROWS_MIDDLE)
        compose.onNodeWithText("Library").assertDoesNotExist()
        // The stop before it and the button for a new target after it are on the screen as well.
        compose.onNodeWithText("Lake").assertIsDisplayed()
        addTripButton(last = true).assertIsDisplayed()
        pictureAs("chooser-at-new-target")
    }

    @Test
    fun withATargetToOpenAtInAStopOfThreeItOpensWithThatButtonInTheMiddle() {
        val (hills, lake, depot) = listOf("Hills", "Lake", "Depot").map { targetTo(it, "Market", MARKET) }
        show(listOf(hills, lake, depot, TO_HARBOR), at = lake)

        // Not 6 dp above the middle, as the first button of such a stop is when the list opens at it.
        compose.runOnIdle { assertEquals(3 to 0, list.centerItemIndex to list.centerItemScrollOffset) }
        assertInTheMiddle("Lake")
        pictureAs("chooser-at-second-button")
    }

    @Test
    fun theListStaysWhereItIsWhenOnlyTheTargetToOpenAtChanges() {
        var at by mutableStateOf<Target?>(null)
        compose.setContent {
            list = rememberChooserList(FOUR_TARGETS, at)
            Chooser(FOUR_TARGETS, list, from = null, logoOf = { null }, onChoose = {}, onNew = {}, canEdit = { false }, onEdit = {})
        }
        val opened = compose.runOnIdle { list }
        compose.runOnIdle { assertEquals(2 to 0, list.centerItemIndex to list.centerItemScrollOffset) }

        // It is the list that it was, at the place that it opened at.
        at = TO_DEPOT
        compose.waitForIdle()
        compose.runOnIdle {
            assertSame(opened, list)
            assertEquals(2 to 0, list.centerItemIndex to list.centerItemScrollOffset)
        }

        // And at the place that the user has scrolled it to.
        compose.onRoot().performTouchInput { swipeUp() }
        compose.waitForIdle()
        val scrolledTo = compose.runOnIdle { list.centerItemIndex to list.centerItemScrollOffset }
        assertTrue("$scrolledTo", scrolledTo.first > 2)
        for (target in listOf(TO_HARBOR, TO_LAKE, null)) {
            at = target
            compose.waitForIdle()
            compose.runOnIdle {
                assertSame("$target", opened, list)
                assertEquals("$target", scrolledTo, list.centerItemIndex to list.centerItemScrollOffset)
            }
        }
    }

    @Test
    fun aListForOtherTargetsOpensAtTheTargetToOpenAt() {
        var targets by mutableStateOf(FOUR_TARGETS)
        var at by mutableStateOf<Target?>(null)
        compose.setContent {
            list = rememberChooserList(targets, at)
            Chooser(targets, list, from = null, logoOf = { null }, onChoose = {}, onNew = {}, canEdit = { false }, onEdit = {})
        }
        val opened = compose.runOnIdle { list }
        // The user scrolls to the end of the list.
        repeat(3) {
            compose.onRoot().performTouchInput { swipeUp() }
            compose.waitForIdle()
        }
        compose.runOnIdle { assertEquals(8, list.centerItemIndex) }

        // A target comes into the list after the library's, and the list is to open at it.
        targets = listOf(TO_HARBOR, MALL_BY_FERRY, TO_HILLS, TO_LAKE, TO_DEPOT)
        at = MALL_BY_FERRY
        compose.waitForIdle()

        // The rows: the button for a new target, the library with one target, the quay's name, and this button.
        compose.runOnIdle {
            assertNotSame(opened, list)
            assertEquals(4 to 0, list.centerItemIndex to list.centerItemScrollOffset)
        }
        assertInTheMiddle("Harbor Mall", below = -LAST_BUTTON_ABOVE_ITS_ROWS_MIDDLE)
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
