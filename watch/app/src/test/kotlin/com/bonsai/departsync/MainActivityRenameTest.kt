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
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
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
 * The activity in the rename of a saved target: it asks for the name with
 * the system's speech recognizer, and the name that the user saves is the
 * target's in the app's list and in its file.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w192dp-h192dp-round-xhdpi")
class MainActivityRenameTest {
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private val store = SavedTargets(File(app.filesDir, SAVED_TARGETS_FILE))

    /** Before the Compose rule starts the activity, and before the app reads its saved targets. */
    @get:Rule(order = 0)
    val aSavedTargetAndThePermissions = object : ExternalResource() {
        override fun before() {
            store.write(listOf(MALL_BY_FERRY))
            shadowOf(app).grantPermissions(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.POST_NOTIFICATIONS,
            )
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    /** Between the library and the quay both targets are near, so the chooser opens.  Then a long press on the saved one. */
    private fun openTheEditScreen() {
        compose.waitUntil { app.position.subscriptionCount.value == 1 }
        app.position.tryEmit(Fix(north(LIBRARY, 150.0), SystemClock.elapsedRealtime(), accuracyMetres = 10f))
        compose.waitForIdle()
        compose.onNodeWithText("Harbor Mall").performTouchInput { longClick() }
        compose.waitForIdle()
    }

    private fun tap(text: String) {
        compose.onNodeWithText(text).performClick()
        compose.waitForIdle()
    }

    @Test
    fun theNameIsAskedForWithTheSpeechRecognizerAndTheSavedNameIsTheTargets() {
        val renamed = MALL_BY_FERRY.copy(destination = "Pier")
        openTheEditScreen()
        // The edit screen opens no recognizer by itself.
        assertNull(shadowOf(compose.activity).nextStartedActivityForResult)
        tap("Rename")

        val question = shadowOf(compose.activity).nextStartedActivityForResult.intent
        assertEquals(RecognizerIntent.ACTION_RECOGNIZE_SPEECH, question.action)
        assertEquals("New name", question.getStringExtra(RecognizerIntent.EXTRA_PROMPT))

        // The recognizer is another app's screen: this app is off the screen until it closes.
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        val results = Intent().putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS, arrayListOf(" pier ", "peer"))
        shadowOf(compose.activity).receiveResult(question, Activity.RESULT_OK, results)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        compose.onNodeWithText("Pier").assertIsDisplayed()
        assertEquals(listOf(TO_HARBOR, MALL_BY_FERRY), app.targets.all)

        tap("Save")
        compose.onNodeWithText("Pier").assertIsDisplayed()
        compose.onNodeWithText("Harbor").assertIsDisplayed()
        compose.onNodeWithText("Harbor Mall").assertDoesNotExist()
        assertEquals(listOf(TO_HARBOR, renamed), app.targets.all)
        assertEquals(listOf(renamed), store.read())
        // No dial opened on the way.
        assertEquals(emptyList<Target>(), app.requestsTaken)

        // The dial's notification has the new name.
        tap("Pier")
        assertEquals(listOf(renamed), app.requestsTaken)
        val posted = app.getSystemService(NotificationManager::class.java).activeNotifications.single()
        assertEquals("to Pier", posted.notification.extras.getString(Notification.EXTRA_TEXT))
    }
}
