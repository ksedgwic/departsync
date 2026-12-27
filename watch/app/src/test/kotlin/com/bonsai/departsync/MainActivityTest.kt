package com.bonsai.departsync

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import androidx.wear.ongoing.OngoingActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

private const val PRECISE = Manifest.permission.ACCESS_FINE_LOCATION
private const val APPROXIMATE = Manifest.permission.ACCESS_COARSE_LOCATION
private const val NOTIFICATIONS = Manifest.permission.POST_NOTIFICATIONS

/** The activity's handling of its permissions, and the Ongoing Activity while the dial is in front. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w192dp-h192dp-round-xhdpi")
class MainActivityTest {
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private val started = mutableListOf<ActivityController<MainActivity>>()

    private fun start(savedState: Bundle? = null): ActivityController<MainActivity> {
        val controller = Robolectric.buildActivity(MainActivity::class.java)
        if (savedState == null) controller.setup() else controller.setup(savedState)
        return controller.also { started += it }
    }

    @After
    fun destroy() = started.forEach { it.pause().stop().destroy() }

    /** The notifications the app has posted and not cancelled. */
    private fun notifications() = app.getSystemService(NotificationManager::class.java).activeNotifications.toList()

    /** The permissions the activity asked the system for, or null if it did not ask. */
    private fun MainActivity.asked() = shadowOf(this).lastRequestedPermission?.requestedPermissions?.toList()

    /** The user's answer to the system's question: [granted] and no others. */
    @Suppress("DEPRECATION") // The system's way in; the activity's own code does not call it.
    private fun MainActivity.answer(vararg granted: String) {
        val question = shadowOf(this).lastRequestedPermission
        shadowOf(app).grantPermissions(*granted)
        val results = question.requestedPermissions.map {
            if (it in granted) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
        }
        onRequestPermissionsResult(question.requestCode, question.requestedPermissions, results.toIntArray())
    }

    @Test
    fun theDialsRequestsComeFromTheApp() {
        start()
        assertEquals(listOf(TO_HARBOR), app.requestsTaken)
    }

    @Test
    fun theManifestNamesTheAppWhoseRequestsGoToTheServer() {
        // The tests run in TestApp, so only the manifest says which app the watch runs.
        // `name` is the manifest's entry; Robolectric puts TestApp in `className`.
        assertEquals(DepartsyncApp::class.java.name, app.applicationInfo.name)
    }

    @Test
    fun withoutThePermissionsItAsksAndUsesTheAnswer() {
        val activity = start().get()
        assertEquals(listOf(PRECISE, APPROXIMATE, NOTIFICATIONS), activity.asked())
        assertFalse(activity.mayReadPosition)

        activity.answer(PRECISE, APPROXIMATE)
        assertTrue(activity.mayReadPosition)
    }

    @Test
    fun withThePermissionsItDoesNotAsk() {
        shadowOf(app).grantPermissions(PRECISE, APPROXIMATE, NOTIFICATIONS)
        val activity = start().get()
        assertNull(activity.asked())
        assertTrue(activity.mayReadPosition)
    }

    @Test
    fun itAsksOnlyForWhatIsMissing() {
        shadowOf(app).grantPermissions(PRECISE, APPROXIMATE)
        assertEquals(listOf(NOTIFICATIONS), start().get().asked())

        shadowOf(app).denyPermissions(PRECISE, APPROXIMATE)
        shadowOf(app).grantPermissions(NOTIFICATIONS)
        assertEquals(listOf(PRECISE, APPROXIMATE), start().get().asked())
    }

    @Test
    fun theApproximateLocationAloneIsNotEnough() {
        val activity = start().get()
        activity.answer(APPROXIMATE)
        assertFalse(activity.mayReadPosition)

        // The next time the app is opened it asks again.
        assertNotNull(start().get().asked())
    }

    @Test
    fun aPermissionGivenInTheSystemsSettingsIsSeenAtTheNextStart() {
        val controller = start()
        val activity = controller.get()
        activity.answer()
        assertFalse(activity.mayReadPosition)

        controller.pause().stop()
        shadowOf(app).grantPermissions(PRECISE, APPROXIMATE)
        controller.start().resume()
        assertTrue(activity.mayReadPosition)
    }

    @Test
    fun whileTheDialIsInFrontItIsAnOngoingActivity() {
        shadowOf(app).grantPermissions(NOTIFICATIONS)
        start()

        val posted = notifications().single()
        assertEquals(DIAL_NOTIFICATION, posted.id)
        assertEquals(DIAL_CHANNEL, posted.notification.channelId)
        assertTrue(posted.notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertEquals("Library", posted.notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("to Harbor", posted.notification.extras.getString(Notification.EXTRA_TEXT))

        // What Wear OS reads from the notification.
        val ongoing = OngoingActivity.recoverOngoingActivity(app)
        assertNotNull(ongoing)
        val opens = shadowOf(ongoing!!.touchIntent).savedIntent
        assertEquals(MainActivity::class.java.name, opens.component?.className)
    }

    @Test
    fun withSeveralTargetsItOpensNoDialByItselfAndIsNoOngoingActivity() {
        app.builtTargets = FOUR_TARGETS
        shadowOf(app).grantPermissions(PRECISE, APPROXIMATE, NOTIFICATIONS)
        val controller = start()

        assertEquals(emptyList<Target>(), app.requestsTaken)
        assertTrue(notifications().isEmpty())

        controller.pause().resume()
        assertTrue(notifications().isEmpty())
    }

    @Test
    fun withoutATargetItOpensNoDialAndIsNoOngoingActivity() {
        app.builtTargets = emptyList()
        shadowOf(app).grantPermissions(PRECISE, APPROXIMATE, NOTIFICATIONS)
        val controller = start()

        assertEquals(emptyList<Target>(), app.targets.all)
        assertEquals(emptyList<Target>(), app.requestsTaken)
        assertTrue(notifications().isEmpty())
        // Nothing is selected by the position, so it is not read.
        assertEquals(0, app.position.subscriptionCount.value)

        controller.pause().resume()
        assertTrue(notifications().isEmpty())
    }

    @Test
    fun theOngoingActivityEndsWhenTheDialLeavesTheFront() {
        shadowOf(app).grantPermissions(NOTIFICATIONS)
        val controller = start()

        controller.pause()
        assertTrue(notifications().isEmpty())
        assertNull(OngoingActivity.recoverOngoingActivity(app))

        controller.resume()
        assertEquals(1, notifications().size)
    }

    @Test
    fun withoutTheNotificationPermissionThereIsNoOngoingActivity() {
        shadowOf(app).grantPermissions(PRECISE, APPROXIMATE)
        start()
        assertTrue(notifications().isEmpty())
    }

    @Test
    fun theNotificationPermissionGivenInTheQuestionStartsTheOngoingActivity() {
        val activity = start().get()
        assertTrue(notifications().isEmpty())

        activity.answer(NOTIFICATIONS)
        assertEquals(1, notifications().size)
    }

    @Test
    fun anActivityThatTheSystemBringsBackAsksAgain() {
        val first = start()
        first.get().answer()
        val state = Bundle()
        first.saveInstanceState(state)

        assertNotNull(start(state).get().asked())
    }

    @Test
    fun anActivityBroughtBackWhileTheQuestionIsOpenDoesNotAskTwice() {
        val state = Bundle()
        start().saveInstanceState(state)

        assertNull(start(state).get().asked())
    }
}
