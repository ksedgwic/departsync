package com.bonsai.departsync

import android.Manifest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The activity with several targets and without the permission for the precise location. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w192dp-h192dp-round-xhdpi")
class MainActivityWithoutPositionTest {
    private val app = ApplicationProvider.getApplicationContext<TestApp>()

    /** Before the Compose rule starts the activity. */
    @get:Rule(order = 0)
    val severalTargetsAndOnlyTheApproximateLocation = object : ExternalResource() {
        override fun before() {
            app.builtTargets = FOUR_TARGETS
            shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun itShowsTheChooserAndDoesNotReadThePosition() {
        compose.waitForIdle()

        compose.onNodeWithText("Harbor").assertIsDisplayed()
        assertEquals(0, app.position.subscriptionCount.value)
        assertEquals(emptyList<Target>(), app.requestsTaken)
    }
}
