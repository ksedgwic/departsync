package com.bonsai.departsync

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.IOException

private const val QUESTION = "Where to?"
private const val LOOKING = "Looking for"
private const val ASK_AGAIN = "Ask again"
private const val TRY_AGAIN = "Try again"

/** Two ways to the mall from a place near the library: a bus from the library, a ferry from the quay. */
internal val MALL_BY_BUS = targetTo("Harbor Mall", "Library", LIBRARY)
internal val MALL_BY_FERRY = targetTo("Harbor Mall", "Quay", north(LIBRARY, 300.0)).copy(via = "ferry", stopId = "66666")
internal val MALL = SetupAnswer.Found(FoundPlace("Harbor Mall", "1 Water St, Portside"), listOf(MALL_BY_BUS, MALL_BY_FERRY), emptyList())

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

    /** What the speech recognizer gives to each question in turn.  Without an answer left it stays open. */
    private val heard = ArrayDeque<Heard>()
    private var questions = 0

    /** The requests to the server, and what the server does with each in turn.  Without one left a request does not end. */
    private val asked = mutableListOf<Pair<String, Position>>()
    private val answers = ArrayDeque<() -> SetupAnswer>()

    private val chosen = mutableListOf<Target>()

    private val requests = SetupRequests(
        hear = {
            questions++
            heard.removeFirstOrNull() ?: awaitCancellation()
        },
        find = { destination, from ->
            asked += destination to from
            (answers.removeFirstOrNull() ?: awaitCancellation())()
        },
    )

    private fun show() {
        compose.mainClock.autoAdvance = false
        compose.setContent { SetupScreen(requests, { compose.mainClock.currentTime }, fixes, onChosen = { chosen += it }) }
        compose.mainClock.advanceTimeBy(100)
    }

    /** The user says [words] to the first question, and the screen is shown. */
    private fun showAfter(words: String) {
        heard += Heard.Words(words)
        show()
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

    private fun picture(name: String) = compose.onRoot().captureRoboImage("build/outputs/roborazzi/setup-$name.png")

    @Test
    fun whileTheRecognizerIsOpenItShowsTheQuestionAndReadsNoPosition() {
        show()

        assertShown(QUESTION)
        assertEquals(1, questions)
        assertEquals(0, position.subscriptionCount.value)
        assertEquals(emptyList<Pair<String, Position>>(), asked)
    }

    @Test
    fun itAsksTheServerWithTheWordsAndTheWatchsPositionAndOffersTheTargets() {
        answers += { MALL }
        showAfter("harbor mall")

        assertShown(LOOKING, "harbor mall")
        assertNotShown(QUESTION)
        assertEquals(emptyList<Pair<String, Position>>(), asked)
        picture("looking")

        fixAt(north(LIBRARY, 100.0))
        assertEquals(listOf("harbor mall" to north(LIBRARY, 100.0)), asked)
        // The place with its address, and under each stop a button with the kind of transit.
        assertShown("Harbor Mall", "1 Water St, Portside", "Library", "bus", "Quay", "ferry")
        assertNotShown(LOOKING)
        // The position is read no longer.
        assertEquals(0, position.subscriptionCount.value)
        picture("offer")

        tap("ferry")
        assertEquals(listOf(MALL_BY_FERRY), chosen)
        assertEquals(1, questions)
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
        compose.mainClock.advanceTimeBy(9_700)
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
        assertEquals(1, questions)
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
        assertEquals(1, questions)

        tap(TRY_AGAIN)
        fixAt(LIBRARY)
        assertEquals(listOf("harbor mall" to LIBRARY), asked)
        assertEquals(1, questions)
    }

    @Test
    fun whenNothingIsHeardItOffersToAskAgain() {
        heard += Heard.NoWords
        heard += Heard.Words("quay")
        show()

        assertShown("Nothing heard", ASK_AGAIN)
        assertNotShown(TRY_AGAIN)
        assertEquals(1, questions)
        picture("nothing-heard")

        tap(ASK_AGAIN)
        assertEquals(2, questions)
        assertShown(LOOKING, "quay")
    }

    @Test
    fun onAWatchWithoutARecognizerItSaysSo() {
        heard += Heard.NoRecognizer
        show()

        assertShown("No speech input on this watch")
        assertNotShown(ASK_AGAIN, TRY_AGAIN)
        assertEquals(1, questions)
    }

    @Test
    fun whenTheServerFindsNothingItShowsTheServersSentenceAndOffersToAskAgain() {
        answers += { SetupAnswer.NothingFound("there is no way to the destination by public transit") }
        heard += Heard.Words("moon")
        heard += Heard.Words("quay")
        show()
        fixAt(LIBRARY)

        assertShown("Nothing found for", "moon", "there is no way to the destination by public transit", ASK_AGAIN)
        assertNotShown(TRY_AGAIN)
        picture("nothing-found")

        tap(ASK_AGAIN)
        assertEquals(2, questions)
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
        assertEquals(1, questions)
    }

    @Test
    fun whenTheServerDoesNotAnswerTheUserCanAlsoBeAskedAgain() {
        answers += { throw IOException("the server answered with status 400") }
        answers += { MALL }
        heard += Heard.Words("a destination in too many words")
        heard += Heard.Words("harbor mall")
        show()
        fixAt(LIBRARY)
        assertShown("No answer from the server")

        tap(ASK_AGAIN)
        assertEquals(2, questions)
        fixAt(LIBRARY)
        assertShown("Harbor Mall", "bus", "ferry")
        assertEquals(listOf("a destination in too many words" to LIBRARY, "harbor mall" to LIBRARY), asked)
    }

    @Test
    fun theOfferEndsWithTheServersWarningsAndAButtonToAskAgain() {
        answers += { MALL.copy(place = FoundPlace("Harbor Mall", ""), targets = listOf(MALL_BY_BUS), warnings = listOf("The timetable of XX ended on 2027-04-03.")) }
        heard += Heard.Words("harbor mall")
        heard += Heard.Words("quay")
        show()
        fixAt(LIBRARY)
        // A place without an address has no empty row.
        assertShown("Harbor Mall", "Library", "bus")

        compose.onRoot().performTouchInput { swipeUp() }
        compose.mainClock.advanceTimeBy(2_000)
        assertShown("The timetable of XX ended on 2027-04-03.", ASK_AGAIN)
        picture("offer-end")

        tap(ASK_AGAIN)
        assertEquals(2, questions)
        assertShown(LOOKING, "quay")
        assertEquals(emptyList<Target>(), chosen)
    }

    @Test
    fun theTargetsOfOneStopAreUnderOneName() {
        val byTram = MALL_BY_BUS.copy(via = "tram", stopId = "77777")
        answers += { MALL.copy(targets = listOf(MALL_BY_BUS, MALL_BY_FERRY, byTram)) }
        showAfter("harbor mall")
        fixAt(LIBRARY)

        assertShown("Library", "bus", "tram")
        tap("tram")
        assertEquals(listOf(byTram), chosen)
    }
}

/** The question before a saved target is removed, on a round screen of 192 dp. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w192dp-h192dp-round-xhdpi")
class RemoveQuestionTest {
    @get:Rule(order = 0)
    val composeActivity = ComposeActivityRule()

    @get:Rule(order = 1)
    val compose = createComposeRule()

    private val answers = mutableListOf<String>()

    @Test
    fun itNamesTheTargetAndTakesTheAnswer() {
        compose.setContent { RemoveQuestion(SAMPLE_TARGETS[2], onRemove = { answers += "remove" }, onKeep = { answers += "keep" }) }

        for (text in listOf("Remove this target?", "Jack London Sq", "Broadway & 17th St", "Remove", "Keep")) {
            compose.onNodeWithText(text).assertIsDisplayed()
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/remove-question.png")

        compose.onNodeWithText("Keep").performClick()
        assertEquals(listOf("keep"), answers)
        compose.onNodeWithText("Remove").performClick()
        assertEquals(listOf("keep", "remove"), answers)
    }
}
