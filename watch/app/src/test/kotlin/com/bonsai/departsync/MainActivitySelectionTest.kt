package com.bonsai.departsync

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.os.SystemClock
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
 * The activity with several targets: it gives the app's targets and the
 * watch's position to the screen, and keeps the Ongoing Activity for a dial
 * only.  The Compose rule runs the screen's loops, which a plain Robolectric
 * activity does not do in every test.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w192dp-h192dp-round-xhdpi")
class MainActivitySelectionTest {
    private val app = ApplicationProvider.getApplicationContext<TestApp>()

    /** Before the Compose rule starts the activity. */
    @get:Rule(order = 0)
    val severalTargetsAndThePermissions = object : ExternalResource() {
        override fun before() {
            app.builtTargets = FOUR_TARGETS
            app.logoFiles = mapOf(TO_HARBOR.agency to plainLogoFile(80, 40, 0xFF0099D8))
            shadowOf(app).grantPermissions(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.POST_NOTIFICATIONS,
            )
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private fun notifications() = app.getSystemService(NotificationManager::class.java).activeNotifications.toList()

    /** The watch reads a good fix at [where], once [readers] parts of the screen read the position. */
    private fun fixAt(where: Position, readers: Int = 1) {
        compose.waitUntil { app.position.subscriptionCount.value == readers }
        app.position.tryEmit(Fix(where, SystemClock.elapsedRealtime(), accuracyMetres = 10f))
        compose.waitForIdle()
    }

    @Test
    fun aPositionNearOneTargetOpensItsDialAsAnOngoingActivity() {
        assertEquals(emptyList<Target>(), app.requestsTaken)
        assertTrue(notifications().isEmpty())

        fixAt(LIBRARY)
        assertEquals(listOf(TO_HARBOR), app.requestsTaken)
        val posted = notifications().single()
        assertEquals("Library", posted.notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("to Harbor", posted.notification.extras.getString(Notification.EXTRA_TEXT))

        // Back on the screen at another stop, the Ongoing Activity is the new dial's.
        offTheScreenAndBack()
        fixAt(POOL, readers = 2)
        assertEquals(listOf(TO_HARBOR, TO_DEPOT), app.requestsTaken)
        assertEquals("to Depot", notifications().single().notification.extras.getString(Notification.EXTRA_TEXT))

        // And where the app shows the chooser, there is none.
        offTheScreenAndBack()
        fixAt(MARKET, readers = 2)
        compose.onNodeWithText("Hills").assertIsDisplayed()
        assertTrue(notifications().isEmpty())
    }

    @Test
    fun theLogosComeFromTheAppAndAreKeptInItsStorage() {
        fixAt(MARKET)
        compose.onNodeWithText("Hills").assertIsDisplayed()

        // The app reads its kept copy on another thread, and then it asks.
        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("bus").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithContentDescription("bus").onFirst().assertIsDisplayed()
        // The stops of the chooser have one agency, and its logo is asked for once.
        assertEquals(listOf(TO_HARBOR.agency), app.logosAsked)
        // The app shows the logo first and writes its copy after that, on another thread.
        val kept = File(app.filesDir, "logos/${TO_HARBOR.agency}.png")
        compose.waitUntil(5_000) { kept.isFile }
        assertArrayEquals(app.logoFiles[TO_HARBOR.agency], kept.readBytes())
    }

    private fun offTheScreenAndBack() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
    }

    @Test
    fun theChooserIsNoOngoingActivityAndTheDialChosenInItIsOne() {
        fixAt(MARKET)
        compose.onNodeWithText("Hills").assertIsDisplayed()
        assertTrue(notifications().isEmpty())

        compose.onNodeWithText("Lake").performClick()
        compose.waitForIdle()
        assertEquals(listOf(TO_LAKE), app.requestsTaken)
        assertEquals("to Lake", notifications().single().notification.extras.getString(Notification.EXTRA_TEXT))

        // Back in the chooser by a swipe.
        compose.onRoot().performTouchInput { swipeRight() }
        compose.waitForIdle()
        compose.onNodeWithText("Hills").assertIsDisplayed()
        assertTrue(notifications().isEmpty())

        // The chooser stays none when the app leaves the front and comes back.
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        compose.onNodeWithText("Hills").assertIsDisplayed()
        assertTrue(notifications().isEmpty())
    }
}
