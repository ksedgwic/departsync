package com.bonsai.departsync

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.SystemClock
import android.speech.RecognizerIntent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The activity in the setup of a target: it asks the user with the system's
 * speech recognizer, gives the answer and the app's setup request to the
 * screen, and the target that the user taps is the app's from then on.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w192dp-h192dp-round-xhdpi")
class MainActivitySetupTest {
    private val app = ApplicationProvider.getApplicationContext<TestApp>()

    /** Before the Compose rule starts the activity. */
    @get:Rule(order = 0)
    val thePermissions = object : ExternalResource() {
        override fun before() {
            shadowOf(app).grantPermissions(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.POST_NOTIFICATIONS,
            )
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    /**
     * From the one target's dial to the chooser, and a tap on its last button.  The chooser has a button for a
     * new target above its one stop and another after it.
     */
    private fun openTheSetup() {
        compose.onRoot().performTouchInput { swipeRight() }
        compose.waitForIdle()
        val buttons = compose.onAllNodesWithText("Add trip")
        val last = buttons.fetchSemanticsNodes().withIndex().filter { it.value.layoutInfo.isPlaced }.maxBy { it.value.boundsInRoot.top }
        buttons[last.index].performClick()
        compose.waitForIdle()
    }

    private fun tap(text: String) {
        compose.onNodeWithText(text).performClick()
        compose.waitForIdle()
    }

    /** The time that the setup shows a question for passes. */
    private fun theQuestionsTimePasses() {
        compose.mainClock.advanceTimeBy(SETUP_QUESTION_SHOWN_MILLIS)
        compose.waitForIdle()
    }

    /**
     * The recognizer that the activity starts when the setup has shown its question for its time, and that has
     * not been taken here before.
     */
    private fun startedRecognizer(): Intent {
        theQuestionsTimePasses()
        return shadowOf(compose.activity).nextStartedActivityForResult.intent
    }

    /** The recognizer started with [question] closes with [resultCode] and [results]. */
    private fun recognizerGives(question: Intent, resultCode: Int, results: List<String>?) {
        val data = results?.let { Intent().putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS, ArrayList(it)) }
        shadowOf(compose.activity).receiveResult(question, resultCode, data)
        compose.waitForIdle()
    }

    @Test
    fun theSetupAsksWithTheSpeechRecognizerAndTheTappedTargetIsTheApps() {
        app.setupAnswer = MALL
        openTheSetup()
        // The setup opens no recognizer by itself.
        assertNull(shadowOf(compose.activity).nextStartedActivityForResult)
        tap("Walk from here")
        // The setup shows the question on its own screen first.
        compose.onNodeWithText("Ride to where?").assertIsDisplayed()
        assertNull(shadowOf(compose.activity).nextStartedActivityForResult)

        val question = startedRecognizer()
        assertEquals(RecognizerIntent.ACTION_RECOGNIZE_SPEECH, question.action)
        assertEquals(RecognizerIntent.LANGUAGE_MODEL_FREE_FORM, question.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL))
        assertEquals("Ride to where?", question.getStringExtra(RecognizerIntent.EXTRA_PROMPT))
        assertEquals(emptyList<Pair<String, Position>>(), app.setupsAsked)

        // The recognizer is another app's screen: this app is off the screen until it closes.
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        // The recognizer lists what it heard with the likeliest words first.
        recognizerGives(question, Activity.RESULT_OK, listOf(" harbor mall ", "harbour maul"))
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        compose.onNodeWithText("harbor mall").assertIsDisplayed()

        compose.waitUntil { app.position.subscriptionCount.value == 1 }
        app.position.tryEmit(Fix(LIBRARY, SystemClock.elapsedRealtime(), accuracyMetres = 10f))
        compose.waitForIdle()
        assertEquals(listOf("harbor mall" to LIBRARY), app.setupsAsked)
        assertEquals(listOf<String?>(null), app.setupOrigins)

        compose.onNodeWithText("ferry").performClick()
        compose.waitForIdle()
        assertEquals(listOf(TO_HARBOR, MALL_BY_FERRY), app.targets.all)
        assertEquals(listOf(TO_HARBOR, MALL_BY_FERRY), app.requestsTaken)
        assertEquals(listOf(MALL_BY_FERRY), SavedTargets(File(app.filesDir, SAVED_TARGETS_FILE)).read())
        // The new target's dial is in front, as an Ongoing Activity.
        val posted = app.getSystemService(NotificationManager::class.java).activeNotifications.single()
        assertEquals("to Harbor Mall", posted.notification.extras.getString(Notification.EXTRA_TEXT))
    }

    @Test
    fun theDeparturePointAndTheDestinationAreAskedOneAfterTheOtherAndBothGoToTheServer() {
        app.setupAnswer = MALL_FROM_CITY_HALL
        openTheSetup()
        tap("I know it")

        val first = startedRecognizer()
        assertEquals("Which station, stop or dock?", first.getStringExtra(RecognizerIntent.EXTRA_PROMPT))
        recognizerGives(first, Activity.RESULT_OK, listOf(" city hall ", "city hull"))
        // The second question follows the first answer without a tap: the setup shows it, then the recognizer opens.
        compose.onNodeWithText("Ride to where?").assertIsDisplayed()
        assertNull(shadowOf(compose.activity).nextStartedActivityForResult)
        val second = startedRecognizer()
        assertEquals("Ride to where?", second.getStringExtra(RecognizerIntent.EXTRA_PROMPT))
        // The start alone asks the server nothing.
        assertEquals(emptyList<Pair<String, Position>>(), app.setupsAsked)

        recognizerGives(second, Activity.RESULT_OK, listOf(" harbor mall ", "harbour maul"))
        // No third question.
        theQuestionsTimePasses()
        assertNull(shadowOf(compose.activity).nextStartedActivityForResult)
        compose.onNodeWithText("harbor mall").assertIsDisplayed()
        compose.onNodeWithText("from city hall").assertIsDisplayed()
        compose.waitUntil { app.position.subscriptionCount.value == 1 }
        app.position.tryEmit(Fix(LIBRARY, SystemClock.elapsedRealtime(), accuracyMetres = 10f))
        compose.waitForIdle()
        // Each answer is in its own place of the request.
        assertEquals(listOf("harbor mall" to LIBRARY), app.setupsAsked)
        assertEquals(listOf<String?>("city hall"), app.setupOrigins)
        compose.onNodeWithText("Departure point").assertIsDisplayed()
        compose.onNodeWithText("City Hall").assertIsDisplayed()
        compose.onNodeWithText("Harbor Mall").assertIsDisplayed()
    }

    @Test
    fun theStartOfAWalkFromElsewhereIsAskedWithItsOwnQuestionAndGoesToTheServerWithTheDestination() {
        app.setupAnswer = MALL_FROM_CITY_HALL
        openTheSetup()
        tap("Walk from elsewhere")

        val first = startedRecognizer()
        assertEquals("Walk from where?", first.getStringExtra(RecognizerIntent.EXTRA_PROMPT))
        recognizerGives(first, Activity.RESULT_OK, listOf("city hall"))
        val second = startedRecognizer()
        assertEquals("Ride to where?", second.getStringExtra(RecognizerIntent.EXTRA_PROMPT))
        recognizerGives(second, Activity.RESULT_OK, listOf("harbor mall"))
        compose.waitUntil { app.position.subscriptionCount.value == 1 }
        app.position.tryEmit(Fix(LIBRARY, SystemClock.elapsedRealtime(), accuracyMetres = 10f))
        compose.waitForIdle()
        assertEquals(listOf("harbor mall" to LIBRARY), app.setupsAsked)
        assertEquals(listOf<String?>("city hall"), app.setupOrigins)
        compose.onNodeWithText("Walk from").assertIsDisplayed()
        compose.onNodeWithText("City Hall").assertIsDisplayed()
    }

    @Test
    fun aRecognizerThatClosesWithoutWordsHeardNothing() {
        openTheSetup()
        tap("Walk from here")

        // The user closes the recognizer.  What it heard until then does not count.
        recognizerGives(startedRecognizer(), Activity.RESULT_CANCELED, listOf("harbor"))
        compose.onNodeWithText("Nothing heard").assertIsDisplayed()

        tap("Walk from here")
        recognizerGives(startedRecognizer(), Activity.RESULT_CANCELED, null)
        compose.onNodeWithText("Nothing heard").assertIsDisplayed()

        tap("Walk from here")
        recognizerGives(startedRecognizer(), Activity.RESULT_OK, emptyList())
        compose.onNodeWithText("Nothing heard").assertIsDisplayed()

        // Without words for the departure point the destination is not asked for.
        tap("I know it")
        recognizerGives(startedRecognizer(), Activity.RESULT_OK, listOf("  "))
        compose.onNodeWithText("Nothing heard").assertIsDisplayed()
        compose.onNodeWithText("Departure point").assertIsDisplayed()
        theQuestionsTimePasses()
        assertNull(shadowOf(compose.activity).nextStartedActivityForResult)

        // Without words for the destination the first screen is back as well.
        tap("Walk from elsewhere")
        recognizerGives(startedRecognizer(), Activity.RESULT_OK, listOf("city hall"))
        recognizerGives(startedRecognizer(), Activity.RESULT_CANCELED, null)
        compose.onNodeWithText("Nothing heard").assertIsDisplayed()
        compose.onNodeWithText("Walk from elsewhere").assertIsDisplayed()
        assertEquals(emptyList<Pair<String, Position>>(), app.setupsAsked)
    }

    @Test
    fun onAWatchWithoutASpeechRecognizerTheSetupSaysSo() {
        // From here on the start of an activity that the watch does not have fails, as on a watch.
        shadowOf(app).checkActivities(true)
        openTheSetup()
        tap("Walk from here")
        theQuestionsTimePasses()

        compose.onNodeWithText("No speech input on this watch").assertIsDisplayed()
        assertNull(shadowOf(compose.activity).nextStartedActivityForResult)
    }
}
