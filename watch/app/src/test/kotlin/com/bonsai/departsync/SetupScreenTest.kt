package com.bonsai.departsync

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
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
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.IOException

/** The first screen: its title, and the three buttons for the place that the targets start at. */
private const val DEPARTURE_POINT = "Departure point"
private const val I_KNOW_IT = "I know it"
private const val WALK_FROM_HERE = "Walk from here"
private const val WALK_FROM_ELSEWHERE = "Walk from elsewhere"

/** The recognizer's questions: for a departure point, for the start of a walk, and for the destination. */
private const val WHICH_DEPARTURE_POINT = "Which station, stop or dock?"
private const val WALK_FROM_WHERE = "Walk from where?"
private const val RIDE_TO_WHERE = "Ride to where?"

/** In the server's answer: above the start of a walk, above the destination, and above the stops. */
private const val WALK_FROM = "Walk from"
private const val RIDE_TO = "Ride to"
private const val TAP_A_TRIP = "Tap a trip to add it"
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

    /** The targets that the user tapped, each with the watch's position that the screen gave with it. */
    private val chosen = mutableListOf<Pair<Target, Position>>()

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
            SetupScreen(
                requests,
                { compose.mainClock.currentTime },
                fixes,
                logoOf = { logos[it] },
                onChosen = { target, watchPosition -> chosen += target to watchPosition },
            )
        }
        compose.mainClock.advanceTimeBy(100)
    }

    /** The screen is shown, the user taps the button for a walk from the watch's position and says [words] for the destination. */
    private fun showAfter(words: String) {
        heard += Heard.Words(words)
        show()
        tap(WALK_FROM_HERE)
    }

    /**
     * The screen is shown, the user taps [button], which asks for the start, and says [origin] and then
     * [destination].
     */
    private fun showWithStart(origin: String, destination: String = "harbor mall", button: String = WALK_FROM_ELSEWHERE) {
        heard += Heard.Words(origin)
        heard += Heard.Words(destination)
        show()
        tap(button)
    }

    /** The watch reads a good fix at [where]. */
    private fun fixAt(where: Position) {
        position.tryEmit(Fix(where, compose.mainClock.currentTime, accuracyMetres = 10f))
        compose.mainClock.advanceTimeBy(500)
    }

    /**
     * The user taps the button with [text].  A button of the first screen asks one question or two, and the time
     * that the setup shows each for passes: the recognizer has been asked them.
     */
    private fun tap(text: String) {
        compose.onNodeWithText(text).performClick()
        val questionsAsked = when (text) {
            WALK_FROM_HERE -> 1
            I_KNOW_IT, WALK_FROM_ELSEWHERE -> 2
            else -> 0
        }
        compose.mainClock.advanceTimeBy(questionsAsked * SETUP_QUESTION_SHOWN_MILLIS + 500)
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

    /** [texts] in the order in which the screen shows them from the top. */
    private fun fromTheTop(vararg texts: String) = texts.sortedBy { boundsOf(it).top }

    /** The first screen is shown, with its title and its three buttons from the top. */
    private fun assertTheFirstScreen() {
        val rows = arrayOf(DEPARTURE_POINT, I_KNOW_IT, WALK_FROM_HERE, WALK_FROM_ELSEWHERE)
        assertShown(*rows)
        assertEquals(rows.toList(), fromTheTop(*rows.reversedArray()))
    }

    /**
     * In a picture of the first screen, nothing written is beyond the edge of the round screen.  The words are
     * brighter than a button's grey, which the screen's edge may cut.
     */
    private fun assertTheWordsAreOnTheRoundScreen(colourAt: (Int, Int) -> Int) {
        for (y in 0 until 384) {
            for (x in 0 until 384) {
                val beyondTheEdge = (x - 191.5) * (x - 191.5) + (y - 191.5) * (y - 191.5) > 192.0 * 192.0
                if (beyondTheEdge && colourAt(x, y) shr 16 > 0x50) fail("written at $x, $y")
            }
        }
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
    fun itOpensWithTheTitleAndTheThreeButtonsAndAsksNothing() {
        show()

        assertTheFirstScreen()
        assertNotShown(NOT_HEARD)
        // The middle button is in the middle of the screen.
        assertInTheMiddle(WALK_FROM_HERE)
        assertEquals(emptyList<String>(), questions)
        assertEquals(0, position.subscriptionCount.value)
        assertEquals(emptyList<Pair<String, Position>>(), asked)
        // The title and the words of the three buttons are on the round screen.
        assertTheWordsAreOnTheRoundScreen(pictureAs("start"))
    }

    @Test
    fun itShowsAQuestionForItsTimeBeforeTheRecognizerIsAsked() {
        show()
        compose.onNodeWithText(WALK_FROM_HERE).performClick()
        compose.mainClock.advanceTimeBy(500)

        // The recognizer's screen covers the question, so the user reads it here first.
        assertShown(RIDE_TO_WHERE)
        assertNotShown(DEPARTURE_POINT, I_KNOW_IT, WALK_FROM_HERE, WALK_FROM_ELSEWHERE)
        assertEquals(emptyList<String>(), questions)

        compose.mainClock.advanceTimeBy(SETUP_QUESTION_SHOWN_MILLIS - 700)
        assertEquals(emptyList<String>(), questions)

        compose.mainClock.advanceTimeBy(400)
        assertEquals(listOf(RIDE_TO_WHERE), questions)
        assertShown(RIDE_TO_WHERE)
    }

    @Test
    fun itShowsTheSecondQuestionForItsTimeAsWell() {
        heard += Heard.Words("city hall")
        show()
        compose.onNodeWithText(WALK_FROM_ELSEWHERE).performClick()
        compose.mainClock.advanceTimeBy(500)
        assertShown(WALK_FROM_WHERE)
        assertEquals(emptyList<String>(), questions)

        // The recognizer gives the start at once, and the next question is on the screen.
        compose.mainClock.advanceTimeBy(SETUP_QUESTION_SHOWN_MILLIS)
        assertEquals(listOf(WALK_FROM_WHERE), questions)
        assertShown(RIDE_TO_WHERE)
        assertNotShown(WALK_FROM_WHERE)

        compose.mainClock.advanceTimeBy(SETUP_QUESTION_SHOWN_MILLIS - 700)
        assertEquals(listOf(WALK_FROM_WHERE), questions)

        compose.mainClock.advanceTimeBy(400)
        assertEquals(listOf(WALK_FROM_WHERE, RIDE_TO_WHERE), questions)
    }

    @Test
    fun whileTheRecognizerIsOpenItShowsTheQuestionAndReadsNoPosition() {
        show()
        tap(WALK_FROM_HERE)

        assertShown(RIDE_TO_WHERE)
        assertNotShown(DEPARTURE_POINT, I_KNOW_IT, WALK_FROM_HERE, WALK_FROM_ELSEWHERE)
        // A walk from the watch's position has one question.
        assertEquals(listOf(RIDE_TO_WHERE), questions)
        assertEquals(0, position.subscriptionCount.value)
        assertEquals(emptyList<Pair<String, Position>>(), asked)
    }

    @Test
    fun whileTheRecognizerAsksForTheDeparturePointItShowsThatQuestion() {
        show()
        tap(I_KNOW_IT)

        assertShown(WHICH_DEPARTURE_POINT)
        assertNotShown(DEPARTURE_POINT, I_KNOW_IT, WALK_FROM_HERE, WALK_FROM_ELSEWHERE, RIDE_TO_WHERE)
        assertEquals(listOf(WHICH_DEPARTURE_POINT), questions)
        assertEquals(0, position.subscriptionCount.value)
    }

    @Test
    fun whileTheRecognizerAsksWhereTheWalkStartsItShowsThatQuestion() {
        show()
        tap(WALK_FROM_ELSEWHERE)

        assertShown(WALK_FROM_WHERE)
        assertNotShown(DEPARTURE_POINT, I_KNOW_IT, WALK_FROM_HERE, WALK_FROM_ELSEWHERE, RIDE_TO_WHERE)
        assertEquals(listOf(WALK_FROM_WHERE), questions)
        assertEquals(0, position.subscriptionCount.value)
    }

    @Test
    fun afterTheDeparturePointItAsksAtOnceForTheDestination() {
        // The recognizer gives the departure point and stays open at the next question.
        heard += Heard.Words("library station")
        show()
        tap(I_KNOW_IT)

        assertEquals(listOf(WHICH_DEPARTURE_POINT, RIDE_TO_WHERE), questions)
        assertShown(RIDE_TO_WHERE)
        // The first screen does not come back between the two questions.
        assertNotShown(DEPARTURE_POINT, I_KNOW_IT, WALK_FROM_HERE, WALK_FROM_ELSEWHERE, WHICH_DEPARTURE_POINT, NOT_HEARD)
        // The start alone asks the server nothing and reads no position.
        assertEquals(0, position.subscriptionCount.value)
        assertEquals(emptyList<Pair<String, Position>>(), asked)
    }

    @Test
    fun afterTheStartOfTheWalkItAsksAtOnceForTheDestination() {
        heard += Heard.Words("city hall")
        show()
        tap(WALK_FROM_ELSEWHERE)

        assertEquals(listOf(WALK_FROM_WHERE, RIDE_TO_WHERE), questions)
        assertShown(RIDE_TO_WHERE)
        assertNotShown(DEPARTURE_POINT, I_KNOW_IT, WALK_FROM_HERE, WALK_FROM_ELSEWHERE, WALK_FROM_WHERE, NOT_HEARD)
        assertEquals(0, position.subscriptionCount.value)
        assertEquals(emptyList<Pair<String, Position>>(), asked)
    }

    @Test
    fun withAStartPlaceItAsksTheServerWithBothAndShowsBothPlacesThatTheServerFound() {
        answers += { MALL_FROM_CITY_HALL }
        showWithStart("city hall")

        assertEquals(listOf(WALK_FROM_WHERE, RIDE_TO_WHERE), questions)
        assertShown(LOOKING, "harbor mall", "from city hall")
        picture("looking-from")

        fixAt(north(LIBRARY, 100.0))
        // The watch's position goes along: the server searches for the places near it.
        assertEquals(listOf("harbor mall" to north(LIBRARY, 100.0)), asked)
        assertEquals(listOf<String?>("city hall"), origins)
        // The start of the walk has that label, then comes the destination, then the row about the tap.
        val rows = arrayOf(WALK_FROM, "City Hall", "2 Main St, Portside", RIDE_TO, "Harbor Mall", "1 Water St, Portside", TAP_A_TRIP)
        assertShown(*rows)
        assertEquals(rows.toList(), fromTheTop(*rows.reversedArray()))
        assertNotShown(DEPARTURE_POINT, LOOKING)
        assertInTheMiddle("Harbor Mall")
        picture("offer-from")

        // The stops are further down.
        compose.onRoot().performTouchInput { swipeUp() }
        compose.mainClock.advanceTimeBy(2_000)
        tap("ferry")
        assertEquals(listOf(MALL_BY_FERRY to north(LIBRARY, 100.0)), chosen)
    }

    @Test
    fun withADeparturePointItAsksTheServerWithBothAndTheAnswerLabelsItAsTheDeparturePoint() {
        answers += { MALL_FROM_CITY_HALL }
        showWithStart("city hall", button = I_KNOW_IT)

        assertEquals(listOf(WHICH_DEPARTURE_POINT, RIDE_TO_WHERE), questions)
        assertShown(LOOKING, "harbor mall", "from city hall")

        fixAt(LIBRARY)
        // To the server a departure point is a start place as any other.
        assertEquals(listOf("harbor mall" to LIBRARY), asked)
        assertEquals(listOf<String?>("city hall"), origins)
        val rows = arrayOf(DEPARTURE_POINT, "City Hall", "2 Main St, Portside", RIDE_TO, "Harbor Mall", "1 Water St, Portside", TAP_A_TRIP)
        assertShown(*rows)
        assertEquals(rows.toList(), fromTheTop(*rows.reversedArray()))
        assertNotShown(WALK_FROM)
        assertInTheMiddle("Harbor Mall")
        picture("offer-departure-point")

        compose.onRoot().performTouchInput { swipeUp() }
        compose.mainClock.advanceTimeBy(2_000)
        tap("ferry")
        assertEquals(listOf(MALL_BY_FERRY to LIBRARY), chosen)
    }

    @Test
    fun aStartPlaceWithoutAnAddressHasNoEmptyRow() {
        answers += { MALL.copy(origin = FoundPlace("City Hall", "")) }
        showWithStart("city hall")
        fixAt(LIBRARY)

        assertShown(WALK_FROM, "City Hall", RIDE_TO, "Harbor Mall", "1 Water St, Portside", TAP_A_TRIP, "Library")
        assertInTheMiddle("Harbor Mall")
        assertNoEmptyRow()
    }

    @Test
    fun theWordsCurrentLocationAreAPlaceLikeAnyOther() {
        answers += { MALL_FROM_CITY_HALL }
        showWithStart("Current location.")

        // They are sent as the user said them, and do not stand for the watch's position.
        assertShown(LOOKING, "harbor mall", "from Current location.")
        fixAt(LIBRARY)
        assertEquals(listOf<String?>("Current location."), origins)
        assertShown(WALK_FROM, "City Hall")
    }

    @Test
    fun whenNothingIsHeardForTheStartItSaysSoAndDoesNotAskForTheDestination() {
        answers += { MALL }
        heard += Heard.NoWords
        show()
        tap(I_KNOW_IT)

        assertShown(NOT_HEARD)
        assertTheFirstScreen()
        assertEquals(listOf(WHICH_DEPARTURE_POINT), questions)
        assertEquals(0, position.subscriptionCount.value)
        assertEquals(emptyList<Pair<String, Position>>(), asked)

        // The next tap chooses the start anew.
        heard += Heard.Words("harbor mall")
        tap(WALK_FROM_HERE)
        assertEquals(listOf(WHICH_DEPARTURE_POINT, RIDE_TO_WHERE), questions)
        assertNotShown(NOT_HEARD)
        fixAt(LIBRARY)
        assertEquals(listOf<String?>(null), origins)
    }

    @Test
    fun whenNothingIsHeardForTheDestinationAfterAStartItSaysSoAndTheNextTapChoosesTheStartAnew() {
        answers += { MALL }
        heard += Heard.Words("city hall")
        heard += Heard.NoWords
        show()
        tap(WALK_FROM_ELSEWHERE)

        assertShown(NOT_HEARD)
        assertTheFirstScreen()
        // The first screen does not show the start that the user named.
        assertNotShown("city hall", "from city hall")
        assertEquals(listOf(WALK_FROM_WHERE, RIDE_TO_WHERE), questions)
        assertEquals(0, position.subscriptionCount.value)
        assertEquals(emptyList<Pair<String, Position>>(), asked)

        // A walk from the watch's position does not take the start that was named before.
        heard += Heard.Words("harbor mall")
        tap(WALK_FROM_HERE)
        assertEquals(listOf(WALK_FROM_WHERE, RIDE_TO_WHERE, RIDE_TO_WHERE), questions)
        assertShown(LOOKING, "harbor mall")
        assertNotShown("from city hall")
        fixAt(LIBRARY)
        assertEquals(listOf<String?>(null), origins)
        assertNotShown(WALK_FROM, "City Hall")
    }

    @Test
    fun askAgainGoesBackToTheFirstScreenWhereTheStartIsChosenAnew() {
        answers += { SetupAnswer.NothingFound("no place was found for the start") }
        answers += { MALL_FROM_CITY_HALL }
        showWithStart("sitty hall")
        fixAt(LIBRARY)

        assertShown("Nothing found for", "harbor mall", "from sitty hall", "no place was found for the start", ASK_AGAIN)
        assertInTheMiddle("no place was found for the start")
        picture("nothing-found-from")

        tap(ASK_AGAIN)
        assertTheFirstScreen()
        assertNotShown(NOT_HEARD, "sitty hall", "from sitty hall", "harbor mall")
        assertInTheMiddle(WALK_FROM_HERE)
        assertEquals(2, questions.size)
        assertEquals(1, asked.size)

        heard += Heard.Words("city hall")
        heard += Heard.Words("harbor mall")
        tap(WALK_FROM_ELSEWHERE)
        assertEquals(listOf(WALK_FROM_WHERE, RIDE_TO_WHERE, WALK_FROM_WHERE, RIDE_TO_WHERE), questions)
        fixAt(LIBRARY)
        assertEquals(listOf<String?>("sitty hall", "city hall"), origins)
        assertShown("City Hall", "Harbor Mall")
    }

    @Test
    fun afterAskAgainAWalkFromHereSendsNoStartPlace() {
        answers += { SetupAnswer.NothingFound("no place was found for the start") }
        answers += { MALL }
        showWithStart("sitty hall")
        fixAt(LIBRARY)
        assertEquals(listOf<String?>("sitty hall"), origins)

        tap(ASK_AGAIN)
        heard += Heard.Words("harbor mall")
        tap(WALK_FROM_HERE)
        // The start that was named for the request before is not asked for again and not sent again.
        assertEquals(listOf(WALK_FROM_WHERE, RIDE_TO_WHERE, RIDE_TO_WHERE), questions)
        assertShown(LOOKING, "harbor mall")
        assertNotShown("from sitty hall")
        fixAt(LIBRARY)
        assertEquals(listOf<String?>("sitty hall", null), origins)
        // The answer has no rows for a start place.
        assertShown(RIDE_TO, "Harbor Mall", "Library")
        assertNotShown(WALK_FROM, DEPARTURE_POINT)
        assertInTheMiddle("Library", below = NAME_BELOW_ITS_ROWS_MIDDLE)
    }

    @Test
    fun theStartPlacesLabelIsThatOfTheButtonOfEachSetup() {
        answers += { MALL_FROM_CITY_HALL }
        answers += { MALL_FROM_CITY_HALL }
        showWithStart("city hall", button = I_KNOW_IT)
        fixAt(LIBRARY)
        assertShown(DEPARTURE_POINT, "City Hall")
        assertNotShown(WALK_FROM)

        // The button to ask again is at the end of the list.
        repeat(2) {
            compose.onRoot().performTouchInput { swipeUp() }
            compose.mainClock.advanceTimeBy(2_000)
        }
        tap(ASK_AGAIN)
        assertTheFirstScreen()
        assertNotShown(NOT_HEARD)

        heard += Heard.Words("city hall")
        heard += Heard.Words("harbor mall")
        tap(WALK_FROM_ELSEWHERE)
        fixAt(LIBRARY)
        assertEquals(listOf<String?>("city hall", "city hall"), origins)
        assertShown(WALK_FROM, "City Hall")
        assertNotShown(DEPARTURE_POINT)
    }

    @Test
    fun tryAgainSendsTheStartPlaceAgain() {
        answers += { throw IOException("the server answered with status 503") }
        answers += { MALL_FROM_CITY_HALL }
        showWithStart("city hall")
        fixAt(LIBRARY)
        assertShown("No answer from the server")

        tap(TRY_AGAIN)
        assertShown(LOOKING, "harbor mall", "from city hall")
        fixAt(LIBRARY)
        assertEquals(listOf("harbor mall" to LIBRARY, "harbor mall" to LIBRARY), asked)
        assertEquals(listOf<String?>("city hall", "city hall"), origins)
        assertEquals(2, questions.size)
        assertShown(WALK_FROM, "City Hall")
    }

    @Test
    fun tryAgainKeepsADeparturePointAndItsLabel() {
        answers += { throw IOException("the server answered with status 503") }
        answers += { MALL_FROM_CITY_HALL }
        showWithStart("city hall", button = I_KNOW_IT)
        fixAt(LIBRARY)
        assertShown("No answer from the server")

        tap(TRY_AGAIN)
        fixAt(LIBRARY)
        assertEquals(listOf("harbor mall" to LIBRARY, "harbor mall" to LIBRARY), asked)
        assertEquals(listOf<String?>("city hall", "city hall"), origins)
        assertEquals(listOf(WHICH_DEPARTURE_POINT, RIDE_TO_WHERE), questions)
        assertShown(DEPARTURE_POINT, "City Hall")
        assertNotShown(WALK_FROM)
    }

    @Test
    fun withoutAPositionTryAgainSendsTheStartPlaceAsWell() {
        answers += { MALL_FROM_CITY_HALL }
        showWithStart("city hall")
        compose.mainClock.advanceTimeBy(SETUP_POSITION_WAIT_MILLIS)
        assertShown("No position", TRY_AGAIN)
        assertEquals(emptyList<Pair<String, Position>>(), asked)

        tap(TRY_AGAIN)
        assertShown(LOOKING, "harbor mall", "from city hall")
        fixAt(LIBRARY)
        assertEquals(listOf("harbor mall" to LIBRARY), asked)
        assertEquals(listOf<String?>("city hall"), origins)
        assertEquals(2, questions.size)
    }

    @Test
    fun itAsksTheServerWithTheWordsAndTheWatchsPositionAndOffersTheTargets() {
        answers += { MALL }
        showAfter("harbor mall")

        assertShown(LOOKING, "harbor mall")
        assertNotShown(RIDE_TO_WHERE)
        // Without a start place there is no row for one.
        compose.onAllNodesWithText("from", substring = true).assertCountEquals(0)
        assertEquals(emptyList<Pair<String, Position>>(), asked)
        picture("looking")

        fixAt(north(LIBRARY, 100.0))
        assertEquals(listOf("harbor mall" to north(LIBRARY, 100.0)), asked)
        assertEquals(listOf<String?>(null), origins)
        // The place with its address under its label, the row about the tap, and under each stop a button with
        // the kind of transit.
        assertShown(RIDE_TO, "Harbor Mall", "1 Water St, Portside", TAP_A_TRIP, "Library", "bus", "Quay", "ferry")
        assertEquals(
            listOf(RIDE_TO, "Harbor Mall", "1 Water St, Portside", TAP_A_TRIP, "Library", "bus"),
            fromTheTop("bus", "Library", TAP_A_TRIP, "1 Water St, Portside", "Harbor Mall", RIDE_TO),
        )
        // Without a start place the answer has no rows for one.
        assertNotShown(LOOKING, WALK_FROM, DEPARTURE_POINT)
        assertInTheMiddle("Library", below = NAME_BELOW_ITS_ROWS_MIDDLE)
        // The position is read no longer.
        assertEquals(0, position.subscriptionCount.value)
        picture("offer")

        tap("ferry")
        assertEquals(listOf(MALL_BY_FERRY to north(LIBRARY, 100.0)), chosen)
        assertEquals(listOf(RIDE_TO_WHERE), questions)
    }

    @Test
    fun aTapGivesTheTargetWithThePositionThatTheServerWasAskedWith() {
        answers += { throw IOException("the server answered with status 503") }
        answers += { MALL }
        showAfter("harbor mall")
        fixAt(POOL)
        assertShown("No answer from the server")

        tap(TRY_AGAIN)
        fixAt(north(LIBRARY, 50.0))
        assertEquals(listOf("harbor mall" to POOL, "harbor mall" to north(LIBRARY, 50.0)), asked)
        assertShown("Harbor Mall", "bus")

        // The watch has moved since the answer came.  The setup reads no position while it shows the answer.
        position.tryEmit(Fix(MARKET, compose.mainClock.currentTime, accuracyMetres = 10f))
        compose.mainClock.advanceTimeBy(500)
        tap("bus")
        assertEquals(listOf(MALL_BY_BUS to north(LIBRARY, 50.0)), chosen)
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
        assertEquals(listOf<String?>(null), origins)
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
        tap(WALK_FROM_HERE)

        // The note is under the title, above the buttons.
        assertTheFirstScreen()
        assertEquals(listOf(DEPARTURE_POINT, NOT_HEARD, I_KNOW_IT), fromTheTop(I_KNOW_IT, NOT_HEARD, DEPARTURE_POINT))
        assertNotShown(TRY_AGAIN, ASK_AGAIN)
        assertEquals(1, questions.size)
        assertEquals(0, position.subscriptionCount.value)
        assertEquals(emptyList<Pair<String, Position>>(), asked)
        // The title, the note and the words of the three buttons are on the round screen.
        assertTheWordsAreOnTheRoundScreen(pictureAs("nothing-heard"))

        tap(WALK_FROM_HERE)
        assertEquals(2, questions.size)
        assertShown(LOOKING, "quay")
        assertNotShown(NOT_HEARD)
    }

    @Test
    fun onAWatchWithoutARecognizerItSaysSo() {
        heard += Heard.NoRecognizer
        show()
        tap(WALK_FROM_HERE)

        assertShown("No speech input on this watch")
        assertNotShown(ASK_AGAIN, TRY_AGAIN, DEPARTURE_POINT, I_KNOW_IT, WALK_FROM_HERE, WALK_FROM_ELSEWHERE, RIDE_TO_WHERE)
        assertEquals(1, questions.size)
    }

    @Test
    fun onAWatchWithoutARecognizerItSaysSoAlsoForTheStart() {
        heard += Heard.NoRecognizer
        show()
        tap(I_KNOW_IT)

        assertShown("No speech input on this watch")
        assertNotShown(ASK_AGAIN, TRY_AGAIN, DEPARTURE_POINT, I_KNOW_IT, WALK_FROM_HERE, WALK_FROM_ELSEWHERE, WHICH_DEPARTURE_POINT)
        // It does not go on to the destination.
        assertEquals(listOf(WHICH_DEPARTURE_POINT), questions)
        assertEquals(0, position.subscriptionCount.value)
    }

    @Test
    fun whenTheRecognizerIsGoneAtTheSecondQuestionItSaysSo() {
        heard += Heard.Words("city hall")
        heard += Heard.NoRecognizer
        show()
        tap(WALK_FROM_ELSEWHERE)

        assertShown("No speech input on this watch")
        assertNotShown(ASK_AGAIN, TRY_AGAIN, DEPARTURE_POINT, WALK_FROM_ELSEWHERE, RIDE_TO_WHERE, NOT_HEARD)
        assertEquals(listOf(WALK_FROM_WHERE, RIDE_TO_WHERE), questions)
        assertEquals(0, position.subscriptionCount.value)
        assertEquals(emptyList<Pair<String, Position>>(), asked)
    }

    /** The user scrolls the list up by about a screen. */
    private fun scrollOn() {
        compose.onRoot().performTouchInput { swipeUp() }
        compose.mainClock.advanceTimeBy(2_000)
    }

    /**
     * The distances of the list from the top, walking minutes and miles: those that it has laid out now, and
     * those further down, to which the user scrolls.  The tests' stops have distances that differ.
     */
    private fun distances(): List<String> {
        fun laidOut() = compose.onAllNodesWithText(" mi", substring = true).fetchSemanticsNodes().sortedBy { it.boundsInRoot.top }
            .map { node -> node.config[SemanticsProperties.Text].single().text }
        val before = laidOut()
        scrollOn()
        return (before + laidOut()).distinct()
    }

    /** The two ways to the mall with the walks that the server found: 7 minutes to the bus, 40 minutes to the ferry. */
    private val mallWithWalks = MALL.copy(walks = mapOf(MALL_BY_BUS to WalkToRide(7 * 60, 510), MALL_BY_FERRY to WalkToRide(40 * 60, 3200)))

    @Test
    fun aWalkFromHereShowsTheServersWalkToEachStopAboveTheStopsName() {
        answers += { mallWithWalks }
        showAfter("harbor mall")
        // Far from both stops: the straight line from the watch would give other numbers.
        fixAt(POOL)

        assertShown("7 min", "Library")
        val time = boundsOf("7 min")
        assertTrue(boundsOf("Library").top - time.bottom in 0f..1f)
        assertTrue(time.top > boundsOf(TAP_A_TRIP).bottom)
        // The walking figure stands at the walking time alone.
        compose.onAllNodesWithContentDescription("on foot").assertCountEquals(1)
        picture("offer-walk")

        // The ferry is further than a walk of 30 minutes: its miles, and no walking figure.
        scrollOn()
        assertShown("2.0 mi", "Quay")
        assertTrue(boundsOf("Quay").top - boundsOf("2.0 mi").bottom in 0f..1f)
        picture("offer-miles")
    }

    @Test
    fun aWalkFromElsewhereShowsTheWalkFromThePlaceThatTheUserNamed() {
        answers += { mallWithWalks.copy(origin = FoundPlace("City Hall", "2 Main St, Portside")) }
        showWithStart("city hall")
        fixAt(POOL)

        assertShown(WALK_FROM, "City Hall")
        assertEquals(listOf("7 min", "2.0 mi"), distances())
    }

    @Test
    fun aStopWithoutAWalkFromTheServerHasNoDistance() {
        answers += { MALL.copy(walks = mapOf(MALL_BY_FERRY to WalkToRide(4 * 60, null))) }
        showAfter("harbor mall")
        fixAt(LIBRARY)

        assertShown("Library", "bus")
        // The ferry has its walk, the bus has none.
        assertEquals(listOf("4 min"), distances())
        assertTrue(boundsOf("Quay").top - boundsOf("4 min").bottom in 0f..1f)
    }

    @Test
    fun aDeparturePointThatTheUserNamedShowsHowFarItIsFromTheWatch() {
        // The server's ways start at the departure point, and its walks are those within the station.
        val walks = mapOf(MALL_BY_BUS to WalkToRide(60, 50), MALL_BY_FERRY to WalkToRide(5 * 60, 310))
        answers += { MALL.copy(origin = FoundPlace("Library", "3 Book St, Portside"), walks = walks) }
        showWithStart("library", button = I_KNOW_IT)
        // 4 km from the library, 3.7 km from the quay.
        fixAt(MARKET)

        assertShown(DEPARTURE_POINT)
        assertEquals(listOf("2.5 mi", "2.3 mi"), distances())
        picture("offer-departure-point-far")
    }

    @Test
    fun whenTheServerFindsNothingItShowsTheServersSentenceAndOffersToAskAgain() {
        answers += { SetupAnswer.NothingFound("there is no way to the destination by public transit") }
        heard += Heard.Words("moon")
        heard += Heard.Words("quay")
        show()
        tap(WALK_FROM_HERE)
        fixAt(LIBRARY)

        assertShown("Nothing found for", "moon", "there is no way to the destination by public transit", ASK_AGAIN)
        compose.onAllNodesWithText("from", substring = true).assertCountEquals(0)
        assertInTheMiddle("there is no way to the destination by public transit")
        assertNotShown(TRY_AGAIN)
        picture("nothing-found")

        // The first screen, without the note: the user is asked after a tap on a button.
        tap(ASK_AGAIN)
        assertTheFirstScreen()
        assertNotShown("moon", NOT_HEARD)
        assertEquals(1, questions.size)

        tap(WALK_FROM_HERE)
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
        assertEquals(listOf<String?>(null, null, null), origins)
        assertEquals(1, questions.size)
    }

    @Test
    fun whenTheServerDoesNotAnswerTheUserCanAlsoBeAskedAgain() {
        answers += { throw IOException("the server answered with status 400") }
        answers += { MALL }
        heard += Heard.Words("a destination in too many words")
        heard += Heard.Words("harbor mall")
        show()
        tap(WALK_FROM_HERE)
        fixAt(LIBRARY)
        assertShown("No answer from the server")

        tap(ASK_AGAIN)
        assertTheFirstScreen()
        assertNotShown(NOT_HEARD)
        tap(WALK_FROM_HERE)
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
        tap(WALK_FROM_HERE)
        fixAt(LIBRARY)
        // A place without an address has no empty row.
        assertShown(RIDE_TO, "Harbor Mall", TAP_A_TRIP, "Library", "bus")
        assertInTheMiddle("Library", below = NAME_BELOW_ITS_ROWS_MIDDLE)
        assertNoEmptyRow()

        compose.onRoot().performTouchInput { swipeUp() }
        compose.mainClock.advanceTimeBy(2_000)
        assertShown("The timetable of XX ended on 2027-04-03.", ASK_AGAIN)
        picture("offer-end")

        // The first screen, without the note.
        tap(ASK_AGAIN)
        assertTheFirstScreen()
        assertNotShown(NOT_HEARD, "Harbor Mall")
        tap(WALK_FROM_HERE)
        assertEquals(2, questions.size)
        assertShown(LOOKING, "quay")
        assertEquals(emptyList<Pair<Target, Position>>(), chosen)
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
        val tapATrip = boundsOf(TAP_A_TRIP)
        val bus = boundsOf("bus").center.y.toInt()
        var colourAt = pictureAs("offer-border")
        // The border's upper edge is 6 dp above the name.  The row about the tap is outside it, and so is the
        // place's address.
        for (dy in 9..12) assertEquals("$dy above the name", BORDER_COLOUR, colourAt(192, above - dy))
        assertEquals(SCREEN_COLOUR, colourAt(192, above - 15))
        assertTrue("$tapATrip", tapATrip.bottom <= above - 20f)
        for (row in listOf(address, tapATrip)) {
            for (x in LEFT_LINE + RIGHT_LINE) assertEquals("at $x", SCREEN_COLOUR, colourAt(x, row.center.y.toInt()))
        }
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
        fixAt(LIBRARY)

        // The list opens with the destination's name in the middle.  The destination's rows and the row about
        // the tap are outside the first stop's border, whose upper edge is 6 dp above the stop's name.
        val address = boundsOf("1 Water St, Portside")
        val tapATrip = boundsOf(TAP_A_TRIP)
        val above = boundsOf("Library").top.toInt()
        var colourAt = pictureAs("offer-from-border")
        for (row in listOf(address, tapATrip)) {
            for (x in LEFT_LINE + RIGHT_LINE) assertEquals("at $x", SCREEN_COLOUR, colourAt(x, row.center.y.toInt()))
        }
        assertEquals(SCREEN_COLOUR, colourAt(72, address.top.toInt() + 2))
        for (dy in 9..12) assertEquals("$dy above the name", BORDER_COLOUR, colourAt(192, above - dy))
        assertEquals(SCREEN_COLOUR, colourAt(192, above - 15))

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
        assertEquals(listOf(byTram to LIBRARY), chosen)
    }
}
