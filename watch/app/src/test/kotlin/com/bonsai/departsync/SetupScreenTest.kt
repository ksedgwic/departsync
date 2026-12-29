package com.bonsai.departsync

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.IOException

private const val WHERE_TO = "Where to?"
private const val WHERE_FROM = "Where from?"
private const val CURRENT_LOCATION = "Current location"
private const val NOT_HEARD = "Nothing heard"
private const val LOOKING = "Looking for"
private const val ASK_AGAIN = "Ask again"
private const val TRY_AGAIN = "Try again"

/** Two ways to the mall from a place near the library: a bus from the library, a ferry from the quay. */
internal val MALL_BY_BUS = targetTo("Harbor Mall", "Library", LIBRARY)
internal val MALL_BY_FERRY = targetTo("Harbor Mall", "Quay", north(LIBRARY, 300.0)).copy(via = "ferry", stopIds = listOf("66666"))
internal val MALL = SetupAnswer.Found(FoundPlace("Harbor Mall", "1 Water St, Portside"), listOf(MALL_BY_BUS, MALL_BY_FERRY), emptyList())

/** The server's answer to a request with the start "city hall". */
internal val MALL_FROM_CITY_HALL = MALL.copy(origin = FoundPlace("City Hall", "2 Main St, Portside"))

/** A stop's name has 6 dp above it in its row, for the border.  So it is 3 dp below the row's middle, in pixels. */
private const val NAME_BELOW_ITS_ROWS_MIDDLE = 6f

/**
 * The setup screen on a round screen of 192 dp.  The tests also write its
 * pictures to build/outputs/roborazzi/, for looking at.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w192dp-h192dp-round-xhdpi")
class SetupScreenTest {
    @get:Rule(order = 0)
    val composeActivity = ComposeActivityRule()

    @get:Rule(order = 1)
    val compose = createComposeRule()

    private val position = MutableSharedFlow<Fix>(extraBufferCapacity = 8)
    private var fixes: Flow<Fix> by mutableStateOf(position)

    /** The questions of the speech recognizer, and what it gives to each in turn.  Without an answer left it stays open. */
    private val questions = mutableListOf<String>()
    private val heard = ArrayDeque<Heard>()

    /**
     * The requests to the server: the destination and the watch's position,
     * and in [origins] the start place as the user named it.  [answers] is
     * what the server does with each in turn.  Without one left a request
     * does not end.
     */
    private val asked = mutableListOf<Pair<String, Position>>()
    private val origins = mutableListOf<String?>()
    private val answers = ArrayDeque<() -> SetupAnswer>()

    private val chosen = mutableListOf<Target>()

    /** The agencies' logos that the app has. */
    private val logos = mutableStateMapOf<String, ImageBitmap>()

    private val requests = SetupRequests(
        hear = { question ->
            questions += question
            heard.removeFirstOrNull() ?: awaitCancellation()
        },
        find = { destination, origin, watchPosition ->
            asked += destination to watchPosition
            origins += origin
            (answers.removeFirstOrNull() ?: awaitCancellation())()
        },
    )

    private fun show() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            SetupScreen(requests, { compose.mainClock.currentTime }, fixes, logoOf = { logos[it] }, onChosen = { chosen += it })
        }
        compose.mainClock.advanceTimeBy(100)
    }

    /** The screen is shown, the user taps the button for the destination and says [words]. */
    private fun showAfter(words: String) {
        heard += Heard.Words(words)
        show()
        tap(WHERE_TO)
    }

    /** The screen is shown, the user taps the button for the start and says [words]. */
    private fun showWithStart(words: String) {
        heard += Heard.Words(words)
        show()
        tap(CURRENT_LOCATION)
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

    private fun assertShown(vararg texts: String) = texts.forEach { compose.onNodeWithText(it).assertIsDisplayed() }

    private fun assertNotShown(vararg texts: String) = texts.forEach { compose.onNodeWithText(it).assertDoesNotExist() }

    /** Where [text] is on the screen, in pixels.  For a button's word it is the button. */
    private fun boundsOf(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot

    /**
     * The row with [text] is in the middle of the screen, where a list opens.  The text is [below] the row's
     * middle, in pixels.
     */
    private fun assertInTheMiddle(text: String, below: Float = 0f) {
        val row = boundsOf(text)
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue("$text at ${row.center.y} of ${screen.height}", kotlin.math.abs(row.center.y - below - screen.center.y) <= 2f)
    }

    /** No row of the list is empty. */
    private fun assertNoEmptyRow() = compose.onAllNodesWithText("").assertCountEquals(0)

    private fun picture(name: String) = compose.onRoot().captureRoboImage("build/outputs/roborazzi/setup-$name.png")

    /** The screen's picture, which is also written as [name], as the colour at a place in pixels. */
    private fun pictureAs(name: String): (Int, Int) -> Int {
        picture(name)
        return coloursOf("build/outputs/roborazzi/setup-$name.png")
    }

    @Test
    fun itOpensWithTheCurrentLocationAsTheStartAndAsksNothing() {
        show()

        assertShown("From", CURRENT_LOCATION, "To", WHERE_TO)
        assertNotShown(NOT_HEARD)
        assertInTheMiddle("To")
        assertEquals(emptyList<String>(), questions)
        assertEquals(0, position.subscriptionCount.value)
        assertEquals(emptyList<Pair<String, Position>>(), asked)
        picture("places")
    }

    @Test
    fun whileTheRecognizerIsOpenItShowsTheQuestionAndReadsNoPosition() {
        show()
        tap(WHERE_TO)

        assertShown(WHERE_TO)
        assertNotShown(CURRENT_LOCATION, "From", "To")
        assertEquals(listOf(WHERE_TO), questions)
        assertEquals(0, position.subscriptionCount.value)
        assertEquals(emptyList<Pair<String, Position>>(), asked)
    }

    @Test
    fun aTapOnTheStartAsksWhereFromAndTheButtonShowsTheWords() {
        showWithStart("city hall")

        assertEquals(listOf(WHERE_FROM), questions)
        assertShown("From", "city hall", "To", WHERE_TO)
        assertNotShown(CURRENT_LOCATION, NOT_HEARD)
        // The start alone asks the server nothing and reads no position.
        assertEquals(0, position.subscriptionCount.value)
        assertEquals(emptyList<Pair<String, Position>>(), asked)
        picture("places-from")
    }

    @Test
    fun whileTheRecognizerAsksForTheStartItShowsThatQuestion() {
        show()
        tap(CURRENT_LOCATION)

        assertShown(WHERE_FROM)
        assertNotShown(CURRENT_LOCATION, WHERE_TO)
        assertEquals(listOf(WHERE_FROM), questions)
    }

    @Test
    fun withAStartPlaceItAsksTheServerWithBothAndShowsBothPlacesThatTheServerFound() {
        answers += { MALL_FROM_CITY_HALL }
        showWithStart("city hall")
        heard += Heard.Words("harbor mall")
        tap(WHERE_TO)

        assertEquals(listOf(WHERE_FROM, WHERE_TO), questions)
        assertShown(LOOKING, "harbor mall", "from city hall")
        picture("looking-from")

        fixAt(north(LIBRARY, 100.0))
        // The watch's position goes along: the server searches for the places near it.
        assertEquals(listOf("harbor mall" to north(LIBRARY, 100.0)), asked)
        assertEquals(listOf<String?>("city hall"), origins)
        assertShown("From", "City Hall", "2 Main St, Portside", "To", "Harbor Mall", "1 Water St, Portside")
        assertInTheMiddle("To")
        picture("offer-from")

        // The stops are further down.
        compose.onRoot().performTouchInput { swipeUp() }
        compose.mainClock.advanceTimeBy(2_000)
        tap("ferry")
        assertEquals(listOf(MALL_BY_FERRY), chosen)
    }

    @Test
    fun aStartPlaceWithoutAnAddressHasNoEmptyRow() {
        answers += { MALL.copy(origin = FoundPlace("City Hall", "")) }
        showWithStart("city hall")
        heard += Heard.Words("harbor mall")
        tap(WHERE_TO)
        fixAt(LIBRARY)

        assertShown("From", "City Hall", "To", "Harbor Mall", "1 Water St, Portside", "Library")
        assertInTheMiddle("To")
        assertNoEmptyRow()
    }

    @Test
    fun theWordsOnTheButtonGiveTheWatchsPositionBack() {
        answers += { MALL }
        showWithStart("city hall")
        assertShown("city hall")

        // A recognizer writes the words in its own case and can end them with a full stop.
        heard += Heard.Words(" Current Location. ")
        tap("city hall")
        assertEquals(listOf(WHERE_FROM, WHERE_FROM), questions)
        assertShown(CURRENT_LOCATION)
        assertNotShown("city hall", "Current Location.")

        heard += Heard.Words("harbor mall")
        tap(WHERE_TO)
        assertNotShown("from city hall")
        fixAt(LIBRARY)
        assertEquals(listOf<String?>(null), origins)
    }

    @Test
    fun whenNothingIsHeardForTheStartItSaysSoAndKeepsTheStart() {
        showWithStart("city hall")

        heard += Heard.NoWords
        tap("city hall")
        assertShown(NOT_HEARD, "city hall", WHERE_TO)

        // A second place replaces the first.
        heard += Heard.Words("the depot")
        tap("city hall")
        assertShown("the depot")
        assertNotShown(NOT_HEARD, "city hall")
    }

    @Test
    fun whenNothingIsHeardForTheDestinationItKeepsTheStart() {
        answers += { MALL_FROM_CITY_HALL }
        showWithStart("city hall")

        heard += Heard.NoWords
        tap(WHERE_TO)
        assertShown(NOT_HEARD, "city hall", WHERE_TO)
        assertInTheMiddle("To")

        heard += Heard.Words("harbor mall")
        tap(WHERE_TO)
        fixAt(LIBRARY)
        assertEquals(listOf<String?>("city hall"), origins)
    }

    @Test
    fun otherWordsWithCurrentLocationInThemAreAPlace() {
        showWithStart("current location cafe")

        assertShown("current location cafe")
        assertNotShown(CURRENT_LOCATION)
    }

    @Test
    fun askAgainGoesBackToTheFirstScreenAndKeepsTheStart() {
        answers += { SetupAnswer.NothingFound("no place was found for the start") }
        answers += { MALL_FROM_CITY_HALL }
        showWithStart("sitty hall")
        heard += Heard.Words("harbor mall")
        tap(WHERE_TO)
        fixAt(LIBRARY)

        assertShown("Nothing found for", "harbor mall", "from sitty hall", "no place was found for the start", ASK_AGAIN)
        assertInTheMiddle("no place was found for the start")
        picture("nothing-found-from")

        tap(ASK_AGAIN)
        assertShown("From", "sitty hall", "To", WHERE_TO)
        assertEquals(2, questions.size)
        assertEquals(1, asked.size)

        heard += Heard.Words("city hall")
        tap("sitty hall")
        heard += Heard.Words("harbor mall")
        tap(WHERE_TO)
        fixAt(LIBRARY)
        assertEquals(listOf<String?>("sitty hall", "city hall"), origins)
        assertShown("City Hall", "Harbor Mall")
    }

    @Test
    fun tryAgainSendsTheStartPlaceAgain() {
        answers += { throw IOException("the server answered with status 503") }
        answers += { MALL_FROM_CITY_HALL }
        showWithStart("city hall")
        heard += Heard.Words("harbor mall")
        tap(WHERE_TO)
        fixAt(LIBRARY)
        assertShown("No answer from the server")

        tap(TRY_AGAIN)
        fixAt(LIBRARY)
        assertEquals(listOf("harbor mall" to LIBRARY, "harbor mall" to LIBRARY), asked)
        assertEquals(listOf<String?>("city hall", "city hall"), origins)
        assertEquals(2, questions.size)
        assertShown("City Hall")
    }

    @Test
    fun itAsksTheServerWithTheWordsAndTheWatchsPositionAndOffersTheTargets() {
        answers += { MALL }
        showAfter("harbor mall")

        assertShown(LOOKING, "harbor mall")
        assertNotShown(WHERE_TO)
        // Without a start place there is no row for one.
        compose.onAllNodesWithText("from", substring = true).assertCountEquals(0)
        assertEquals(emptyList<Pair<String, Position>>(), asked)
        picture("looking")

        fixAt(north(LIBRARY, 100.0))
        assertEquals(listOf("harbor mall" to north(LIBRARY, 100.0)), asked)
        assertEquals(listOf<String?>(null), origins)
        // The place with its address, and under each stop a button with the kind of transit.
        assertShown("Harbor Mall", "1 Water St, Portside", "Library", "bus", "Quay", "ferry")
        // Without a start place the answer has no rows for one.
        assertNotShown(LOOKING, "From", "To")
        assertInTheMiddle("Library", below = NAME_BELOW_ITS_ROWS_MIDDLE)
        // The position is read no longer.
        assertEquals(0, position.subscriptionCount.value)
        picture("offer")

        tap("ferry")
        assertEquals(listOf(MALL_BY_FERRY), chosen)
        assertEquals(listOf(WHERE_TO), questions)
    }

    @Test
    fun whileTheServerIsAskedItShowsTheWords() {
        showAfter("harbor mall")
        fixAt(LIBRARY)

        assertEquals(1, asked.size)
        assertShown(LOOKING, "harbor mall")
    }

    @Test
    fun aFixThatIsRoughOrOldIsNotUsed() {
        showAfter("harbor mall")
        val now = compose.mainClock.currentTime
        position.tryEmit(Fix(POOL, now, accuracyMetres = 101f))
        position.tryEmit(Fix(POOL, now - 31_000, accuracyMetres = 10f))
        compose.mainClock.advanceTimeBy(500)
        assertEquals(emptyList<Pair<String, Position>>(), asked)

        position.tryEmit(Fix(LIBRARY, compose.mainClock.currentTime - 30_000, accuracyMetres = 100f))
        compose.mainClock.advanceTimeBy(500)
        assertEquals(listOf("harbor mall" to LIBRARY), asked)
    }

    @Test
    fun withoutAPositionInTenSecondsItSaysSoAndTriesAgainWithTheSameWords() {
        answers += { MALL }
        showAfter("harbor mall")
        // The words were said half a second ago.
        compose.mainClock.advanceTimeBy(9_200)
        assertShown(LOOKING)

        compose.mainClock.advanceTimeBy(400)
        assertShown("No position", "The setup needs the precise location.", TRY_AGAIN)
        assertNotShown(LOOKING)
        assertEquals(0, position.subscriptionCount.value)
        picture("no-position")

        tap(TRY_AGAIN)
        assertShown(LOOKING, "harbor mall")
        fixAt(LIBRARY)
        assertEquals(listOf("harbor mall" to LIBRARY), asked)
        assertShown("Harbor Mall")
        // The user was asked once.
        assertEquals(1, questions.size)
    }

    @Test
    fun withoutThePermissionItSaysAtOnceThatItHasNoPosition() {
        // The activity gives a flow without fixes then.
        fixes = emptyFlow()
        showAfter("harbor mall")

        assertShown("No position", TRY_AGAIN)
        assertEquals(emptyList<Pair<String, Position>>(), asked)
    }

    @Test
    fun aChangeOfTheFixesDoesNotAskTheUserAgain() {
        fixes = emptyFlow()
        showAfter("harbor mall")
        assertShown("No position")

        // The user gives the permission: the activity hands over the watch's fixes.
        fixes = position
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(100)
        assertShown("No position")
        assertEquals(1, questions.size)

        tap(TRY_AGAIN)
        fixAt(LIBRARY)
        assertEquals(listOf("harbor mall" to LIBRARY), asked)
        assertEquals(1, questions.size)
    }

    @Test
    fun whenNothingIsHeardItSaysSoOnTheFirstScreen() {
        heard += Heard.NoWords
        heard += Heard.Words("quay")
        show()
        tap(WHERE_TO)

        assertShown(NOT_HEARD, "From", CURRENT_LOCATION, "To", WHERE_TO)
        assertInTheMiddle("To")
        assertNotShown(TRY_AGAIN, ASK_AGAIN)
        assertEquals(1, questions.size)
        assertEquals(0, position.subscriptionCount.value)
        picture("nothing-heard")

        tap(WHERE_TO)
        assertEquals(2, questions.size)
        assertShown(LOOKING, "quay")
        assertNotShown(NOT_HEARD)
    }

    @Test
    fun onAWatchWithoutARecognizerItSaysSo() {
        heard += Heard.NoRecognizer
        show()
        tap(WHERE_TO)

        assertShown("No speech input on this watch")
        assertNotShown(ASK_AGAIN, TRY_AGAIN, WHERE_TO, CURRENT_LOCATION)
        assertEquals(1, questions.size)
    }

    @Test
    fun onAWatchWithoutARecognizerItSaysSoAlsoForTheStart() {
        heard += Heard.NoRecognizer
        show()
        tap(CURRENT_LOCATION)

        assertShown("No speech input on this watch")
        assertNotShown(ASK_AGAIN, TRY_AGAIN, WHERE_TO, CURRENT_LOCATION)
    }

    @Test
    fun whenTheServerFindsNothingItShowsTheServersSentenceAndOffersToAskAgain() {
        answers += { SetupAnswer.NothingFound("there is no way to the destination by public transit") }
        heard += Heard.Words("moon")
        heard += Heard.Words("quay")
        show()
        tap(WHERE_TO)
        fixAt(LIBRARY)

        assertShown("Nothing found for", "moon", "there is no way to the destination by public transit", ASK_AGAIN)
        compose.onAllNodesWithText("from", substring = true).assertCountEquals(0)
        assertInTheMiddle("there is no way to the destination by public transit")
        assertNotShown(TRY_AGAIN)
        picture("nothing-found")

        // The first screen: the user is asked after a tap on a place.
        tap(ASK_AGAIN)
        assertShown(CURRENT_LOCATION, WHERE_TO)
        assertNotShown("moon", NOT_HEARD)
        assertEquals(1, questions.size)

        tap(WHERE_TO)
        assertEquals(2, questions.size)
        assertShown(LOOKING, "quay")
        assertNotShown("moon")
    }

    @Test
    fun whenTheServerDoesNotAnswerItTriesAgainWithTheSameWords() {
        answers += { throw IOException("the server answered with status 503") }
        answers += { throw SerializationException("an answer in another form") }
        answers += { MALL }
        showAfter("harbor mall")
        fixAt(LIBRARY)

        assertShown("No answer from the server", TRY_AGAIN, ASK_AGAIN)
        assertNotShown(LOOKING)
        picture("no-answer")

        // The second request starts from the position of its own time.
        tap(TRY_AGAIN)
        assertShown(LOOKING, "harbor mall")
        fixAt(north(LIBRARY, 50.0))
        assertShown("No answer from the server", TRY_AGAIN)

        tap(TRY_AGAIN)
        fixAt(LIBRARY)
        assertShown("Harbor Mall", "bus", "ferry")
        assertEquals(listOf("harbor mall" to LIBRARY, "harbor mall" to north(LIBRARY, 50.0), "harbor mall" to LIBRARY), asked)
        assertEquals(1, questions.size)
    }

    @Test
    fun whenTheServerDoesNotAnswerTheUserCanAlsoBeAskedAgain() {
        answers += { throw IOException("the server answered with status 400") }
        answers += { MALL }
        heard += Heard.Words("a destination in too many words")
        heard += Heard.Words("harbor mall")
        show()
        tap(WHERE_TO)
        fixAt(LIBRARY)
        assertShown("No answer from the server")

        tap(ASK_AGAIN)
        tap(WHERE_TO)
        assertEquals(2, questions.size)
        fixAt(LIBRARY)
        assertShown("Harbor Mall", "bus", "ferry")
        assertEquals(listOf("a destination in too many words" to LIBRARY, "harbor mall" to LIBRARY), asked)
    }

    @Test
    fun theOfferEndsWithTheServersWarningsAndAButtonToAskAgain() {
        answers += { MALL.copy(destination = FoundPlace("Harbor Mall", ""), targets = listOf(MALL_BY_BUS), warnings = listOf("The timetable of XX ended on 2027-04-03.")) }
        heard += Heard.Words("harbor mall")
        heard += Heard.Words("quay")
        show()
        tap(WHERE_TO)
        fixAt(LIBRARY)
        // A place without an address has no empty row.
        assertShown("Harbor Mall", "Library", "bus")
        assertInTheMiddle("Library", below = NAME_BELOW_ITS_ROWS_MIDDLE)
        assertNoEmptyRow()

        compose.onRoot().performTouchInput { swipeUp() }
        compose.mainClock.advanceTimeBy(2_000)
        assertShown("The timetable of XX ended on 2027-04-03.", ASK_AGAIN)
        picture("offer-end")

        tap(ASK_AGAIN)
        tap(WHERE_TO)
        assertEquals(2, questions.size)
        assertShown(LOOKING, "quay")
        assertEquals(emptyList<Target>(), chosen)
    }

    @Test
    fun theOfferHasNoWordBetweenAStopsNameAndItsButtons() {
        answers += { MALL }
        showAfter("harbor mall")
        fixAt(LIBRARY)

        // The chooser writes "to" under a stop's name, because its buttons name destinations.  The offer's
        // buttons name kinds of transit.  A button is 4 dp under the stop's name, as under any row of the list.
        assertShown("Library", "bus")
        compose.onAllNodesWithText("to").assertCountEquals(0)
        assertEquals(8f, boundsOf("bus").top - boundsOf("Library").bottom, 0.5f)
    }

    @Test
    fun aBorderGoesAroundEachStopOfTheOffer() {
        answers += { MALL }
        showAfter("harbor mall")
        fixAt(LIBRARY)

        // The first stop's name is in the middle of the screen, at its full size.
        val above = boundsOf("Library").top.toInt()
        val address = boundsOf("1 Water St, Portside")
        val bus = boundsOf("bus").center.y.toInt()
        var colourAt = pictureAs("offer-border")
        // The border's upper edge is 6 dp above the name, and the place's address is outside it.
        for (dy in 9..12) assertEquals("$dy above the name", BORDER_COLOUR, colourAt(192, above - dy))
        assertEquals(SCREEN_COLOUR, colourAt(192, above - 15))
        for (x in LEFT_LINE + RIGHT_LINE) assertEquals("at $x", SCREEN_COLOUR, colourAt(x, address.center.y.toInt()))
        // Its sides are beside the stop's button.
        for (x in LEFT_LINE + RIGHT_LINE) assertEquals("at $x", BORDER_COLOUR, colourAt(x, bus))
        // The second stop's name is near the bottom of the screen.  The list draws it as large as the first one.
        val quay = boundsOf("Quay")
        assertTrue("$quay", quay.top > 320f && quay.bottom < 384f)
        assertEquals(boundsOf("Library").height, quay.height, 0.5f)

        // The second stop has its own border, which ends above the button to ask again.
        compose.onRoot().performTouchInput { swipeUp() }
        compose.mainClock.advanceTimeBy(2_000)
        val ferry = boundsOf("ferry").center.y.toInt()
        val askAgain = boundsOf(ASK_AGAIN).top.toInt()
        colourAt = pictureAs("offer-border-end")
        for (x in LEFT_LINE + RIGHT_LINE) {
            assertEquals("at $x", BORDER_COLOUR, colourAt(x, ferry))
            assertEquals("at $x", SCREEN_COLOUR, colourAt(x, askAgain - 3))
        }
    }

    @Test
    fun withAStartPlaceTheBordersAreAroundTheStopsAsWell() {
        answers += { MALL_FROM_CITY_HALL }
        showWithStart("city hall")
        heard += Heard.Words("harbor mall")
        tap(WHERE_TO)
        fixAt(LIBRARY)

        // The list opens between the two places.  The destination's rows are outside the first stop's border.
        val address = boundsOf("1 Water St, Portside")
        var colourAt = pictureAs("offer-from-border")
        for (x in LEFT_LINE + RIGHT_LINE) assertEquals("at $x", SCREEN_COLOUR, colourAt(x, address.center.y.toInt()))
        assertEquals(SCREEN_COLOUR, colourAt(72, address.top.toInt() + 2))

        compose.onRoot().performTouchInput { swipeUp() }
        compose.mainClock.advanceTimeBy(2_000)
        val ferry = boundsOf("ferry").center.y.toInt()
        val askAgain = boundsOf(ASK_AGAIN).top.toInt()
        colourAt = pictureAs("offer-from-border-end")
        for (x in LEFT_LINE + RIGHT_LINE) {
            assertEquals("at $x", BORDER_COLOUR, colourAt(x, ferry))
            assertEquals("at $x", SCREEN_COLOUR, colourAt(x, askAgain - 3))
        }
    }

    @Test
    fun theBordersAreAroundTheStopsWhenTheTwoPlacesHaveRowsOfDifferentNumbers() {
        // The start place has no address and one row.  The destination has two.
        answers += { MALL.copy(origin = FoundPlace("City Hall", "")) }
        showWithStart("city hall")
        heard += Heard.Words("harbor mall")
        tap(WHERE_TO)
        fixAt(LIBRARY)

        compose.onRoot().performTouchInput { swipeUp() }
        compose.mainClock.advanceTimeBy(2_000)
        val ferry = boundsOf("ferry").center.y.toInt()
        val askAgain = boundsOf(ASK_AGAIN).top.toInt()
        val colourAt = pictureAs("offer-from-short-border-end")
        for (x in LEFT_LINE + RIGHT_LINE) {
            assertEquals("at $x", BORDER_COLOUR, colourAt(x, ferry))
            assertEquals("at $x", SCREEN_COLOUR, colourAt(x, askAgain - 3))
        }
    }

    @Test
    fun aStopsNameInTheOfferHasTheLogoOfItsAgency() {
        // The ferry is another agency's, and the app has only that one's logo.
        val byFerry = MALL_BY_FERRY.copy(agency = "FY")
        logos["FY"] = plainLogo(80, 40, 0xFF0099D8)
        answers += { MALL.copy(targets = listOf(MALL_BY_BUS, byFerry)) }
        showAfter("harbor mall")
        fixAt(LIBRARY)

        assertShown("Library", "bus", "Quay", "ferry")
        val logo = compose.onNodeWithContentDescription("ferry").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val quay = compose.onNodeWithText("Quay").fetchSemanticsNode().boundsInRoot
        assertTrue(logo.right < quay.left)
        assertEquals(quay.center.y, logo.center.y, 1f)
        compose.onNodeWithContentDescription("bus").assertDoesNotExist()
        picture("offer-logo")

        // A logo that comes while the offer is shown.
        logos["XX"] = plainLogo(40, 40, 0xFF006F53)
        // The clock alone does not bring a change made here to the screen.
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithContentDescription("bus").assertIsDisplayed()
    }

    @Test
    fun theTargetsOfOneStopAreUnderOneName() {
        val byTram = MALL_BY_BUS.copy(via = "tram", stopIds = listOf("77777"))
        answers += { MALL.copy(targets = listOf(MALL_BY_BUS, MALL_BY_FERRY, byTram)) }
        showAfter("harbor mall")
        fixAt(LIBRARY)

        assertShown("Library", "bus", "tram")
        tap("tram")
        assertEquals(listOf(byTram), chosen)
    }
}
