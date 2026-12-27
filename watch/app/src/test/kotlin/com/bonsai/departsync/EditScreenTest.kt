package com.bonsai.departsync

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val NEW_NAME = "New name"
private const val SAY_AGAIN = "Say again"
private const val NOT_HEARD = "Nothing heard"
private const val IN_USE = "In use at this stop"

/**
 * The edit screen of a saved target on a round screen of 192 dp: the bus from
 * Broadway to Jack London Square, of the sample targets.  The tests also
 * write its pictures to build/outputs/roborazzi/, for looking at.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w192dp-h192dp-round-xhdpi")
class EditScreenTest {
    @get:Rule(order = 0)
    val composeActivity = ComposeActivityRule()

    @get:Rule(order = 1)
    val compose = createComposeRule()

    /** The questions of the speech recognizer, and what it gives to each in turn.  Without an answer left it stays open. */
    private val questions = mutableListOf<String>()
    private val heard = ArrayDeque<Heard>()

    /** The names that the screen gave to save, and whether the target takes a name. */
    private val names = mutableListOf<String>()
    private var takesTheName = true

    private val answers = mutableListOf<String>()

    private fun show(target: Target = SAMPLE_TARGETS[2]) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            EditScreen(
                target,
                hear = { question ->
                    questions += question
                    heard.removeFirstOrNull() ?: awaitCancellation()
                },
                onRename = { name ->
                    names += name
                    takesTheName
                },
                onRemove = { answers += "remove" },
                onKeep = { answers += "keep" },
            )
        }
        compose.mainClock.advanceTimeBy(100)
    }

    /** The screen is shown, the user taps the rename button and says each of [words] in turn. */
    private fun showAfter(vararg words: String) {
        heard += words.map { Heard.Words(it) }
        show()
        tap("Rename")
    }

    private fun tap(text: String) {
        compose.onNodeWithText(text).performClick()
        compose.mainClock.advanceTimeBy(500)
    }

    private fun assertShown(vararg texts: String) = texts.forEach { compose.onNodeWithText(it).assertIsDisplayed() }

    private fun assertNotShown(vararg texts: String) = texts.forEach { compose.onNodeWithText(it).assertDoesNotExist() }

    /** The row with [text] is in the middle of the screen, where a list opens. */
    private fun assertInTheMiddle(text: String) {
        val row = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue("$text at ${row.center.y} of ${screen.height}", kotlin.math.abs(row.center.y - screen.center.y) <= 2f)
    }

    /** No row of the list is empty. */
    private fun assertNoEmptyRow() = compose.onAllNodesWithText("").assertCountEquals(0)

    private fun picture(name: String) = compose.onRoot().captureRoboImage("build/outputs/roborazzi/edit-$name.png")

    @Test
    fun itNamesTheTargetWithAButtonForEachChoiceAndAsksNothing() {
        show()

        assertShown("Jack London Sq", "Broadway & 17th St", "Rename", "Remove", "Keep")
        assertNotShown(NOT_HEARD, NEW_NAME)
        assertInTheMiddle("Rename")
        assertNoEmptyRow()
        assertEquals(emptyList<String>(), questions)
        picture("choices")

        tap("Keep")
        assertEquals(listOf("keep"), answers)
        tap("Remove")
        assertEquals(listOf("keep", "remove"), answers)
        assertEquals(emptyList<String>(), names)
    }

    @Test
    fun aDestinationOnTwoRowsLeavesTheButtonsOnTheScreen() {
        show(SAMPLE_TARGETS[2].copy(destination = "Oakland Museum of California"))

        assertShown("Oakland Museum of California", "Broadway & 17th St", "Rename", "Remove", "Keep")
        assertInTheMiddle("Rename")
        picture("choices-two-rows")
    }

    @Test
    fun whileTheRecognizerIsOpenItShowsTheQuestionAlone() {
        show()
        tap("Rename")

        assertEquals(listOf(NEW_NAME), questions)
        assertShown(NEW_NAME)
        assertNotShown("Jack London Sq", "Rename", "Remove", "Keep", "Save", SAY_AGAIN)
    }

    @Test
    fun theNameThatWasHeardIsShownBeforeItIsSaved() {
        showAfter("oak stop")

        assertShown(NEW_NAME, "Oak stop", "Save", SAY_AGAIN)
        assertNotShown("Jack London Sq", "Rename", "Remove", IN_USE)
        assertInTheMiddle("Save")
        assertNoEmptyRow()
        assertEquals(emptyList<String>(), names)
        picture("new-name")

        tap("Save")
        assertEquals(listOf("Oak stop"), names)
        assertEquals(emptyList<String>(), answers)
    }

    @Test
    fun sayAgainAsksAgainAndTheLaterNameIsTheOneSaved() {
        showAfter("oak stop", "Oakstop")
        tap(SAY_AGAIN)

        assertEquals(listOf(NEW_NAME, NEW_NAME), questions)
        assertShown("Oakstop", "Save")
        assertNotShown("Oak stop")
        tap("Save")
        assertEquals(listOf("Oakstop"), names)
    }

    @Test
    fun theNameGetsACapitalFirstLetterAndNoSpaceAround() {
        showAfter("  my office ", "1739 broadway", "école", "McGee's")

        assertShown("My office")
        tap(SAY_AGAIN)
        assertShown("1739 broadway")
        tap(SAY_AGAIN)
        assertShown("École")
        tap(SAY_AGAIN)
        assertShown("McGee's")
        tap("Save")
        assertEquals(listOf("McGee's"), names)
    }

    @Test
    fun aFullStopAtTheEndOfTheNameIsLeftOut() {
        // A recognizer can end the words with a full stop.  One inside the name stays.
        showAfter("oakstop.", " st. mary's . ", ".")

        assertShown("Oakstop")
        tap(SAY_AGAIN)
        assertShown("St. mary's")
        // A full stop alone is no name.
        tap(SAY_AGAIN)
        assertShown(NOT_HEARD)
        assertNotShown("Save")
    }

    @Test
    fun whenNothingWasHeardItSaysSoWithTheButtonThatAsksAgain() {
        heard += listOf(Heard.NoWords, Heard.Words("  "), Heard.Words("oakstop"))
        show()
        tap("Rename")

        assertShown(NOT_HEARD, SAY_AGAIN)
        // Under the label of a name the words would read as a name.
        assertNotShown(NEW_NAME, "Jack London Sq", "Rename", "Remove", "Keep", "Save")
        assertInTheMiddle(NOT_HEARD)
        assertNoEmptyRow()
        picture("nothing-heard")

        // Words of spaces alone are no name.
        tap(SAY_AGAIN)
        assertEquals(2, questions.size)
        assertShown(NOT_HEARD, SAY_AGAIN)
        assertNotShown("Save")

        tap(SAY_AGAIN)
        assertShown("Oakstop", "Save")
        assertNotShown(NOT_HEARD)
        assertEquals(emptyList<String>(), names)
    }

    @Test
    fun nothingHeardAfterSayAgainLeavesTheEarlierNameUnsaved() {
        heard += listOf(Heard.Words("oak stop"), Heard.NoWords)
        show()
        tap("Rename")
        tap(SAY_AGAIN)

        assertShown(NOT_HEARD, SAY_AGAIN)
        assertNotShown("Oak stop", "Save")
        assertEquals(emptyList<String>(), names)
    }

    @Test
    fun onAWatchWithoutASpeechRecognizerItSaysSo() {
        heard += Heard.NoRecognizer
        show()
        tap("Rename")

        assertShown("No speech input on this watch")
        assertNotShown("Rename", "Remove", "Save", SAY_AGAIN)
        assertEquals(emptyList<String>(), names)
        picture("no-recognizer")
    }

    @Test
    fun aNameThatTheTargetDoesNotTakeIsSaidToBeInUseAndCanBeSaidAgain() {
        takesTheName = false
        showAfter("richmond", "oakstop")
        assertNotShown(IN_USE)
        tap("Save")

        assertEquals(listOf("Richmond"), names)
        assertShown(NEW_NAME, "Richmond", IN_USE, SAY_AGAIN)
        assertNotShown("Save")
        assertInTheMiddle(IN_USE)
        assertNoEmptyRow()
        picture("in-use")

        takesTheName = true
        tap(SAY_AGAIN)
        assertShown("Oakstop", "Save")
        assertNotShown(IN_USE, "Richmond")
        tap("Save")
        assertEquals(listOf("Richmond", "Oakstop"), names)
    }

    @Test
    fun aLongNameLeavesTheButtonsOnTheScreen() {
        showAfter("the oakstop on broadway next to the nineteenth street station")

        assertShown("Save", SAY_AGAIN)
        assertInTheMiddle("Save")
        picture("long-name")
    }
}
