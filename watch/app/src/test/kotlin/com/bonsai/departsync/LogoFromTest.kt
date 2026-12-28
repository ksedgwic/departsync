package com.bonsai.departsync

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.IOException

/** A composable's logo from the app's copies, with a stand-in for the server. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LogoFromTest {
    @get:Rule(order = 0)
    val composeActivity = ComposeActivityRule()

    @get:Rule(order = 1)
    val compose = createComposeRule()

    /** The agencies whose logos the server was asked for. */
    private val asked = mutableListOf<String>()

    /** The server cannot be reached. */
    private var offline = false

    /**
     * The system's time when the test starts: a minute after the real time,
     * so that a file that the test writes is not from the future.  The time
     * goes on with the test's clock.
     */
    private var time = System.currentTimeMillis() + 60_000

    private val logos = Logos(
        File(ApplicationProvider.getApplicationContext<Application>().filesDir, "logos"),
        fetch = { agency ->
            asked += agency
            if (offline) throw IOException("no server")
            plainLogoFile(40, 20, 0xFF0099D8)
        },
        timeMillis = { time + compose.mainClock.currentTime },
        // The files are read and written in the test's own thread, so the clock below moves the requests alone.
        io = Dispatchers.Unconfined,
    )

    /** Says whether the caller is on the screen: started, or only created. */
    private val screen = object : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }

    private fun onScreen(on: Boolean) {
        compose.runOnUiThread { screen.registry.currentState = if (on) Lifecycle.State.STARTED else Lifecycle.State.CREATED }
        compose.mainClock.advanceTimeBy(100)
    }

    /** What the composable was given last. */
    private var given: ImageBitmap? = null

    /** The agency whose logo the composable asks for. */
    private var agency by mutableStateOf("BA")

    private fun show() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides screen) { given = logoFrom(logos, agency) }
        }
        compose.mainClock.advanceTimeBy(100)
    }

    @Test
    fun theLogoIsAskedForWhileTheCallerIsOnTheScreen() {
        compose.runOnUiThread { screen.registry.currentState = Lifecycle.State.CREATED }
        show()
        assertEquals(emptyList<String>(), asked)
        assertNull(given)

        onScreen(true)
        assertEquals(listOf("BA"), asked)
        assertEquals(40, given?.width)

        // Off the screen and on it again: the copy is current.
        onScreen(false)
        onScreen(true)
        assertEquals(listOf("BA"), asked)

        // On the screen again a day later.
        onScreen(false)
        time += LOGO_KEPT_MILLIS
        onScreen(true)
        assertEquals(listOf("BA", "BA"), asked)
    }

    @Test
    fun forAnotherAgencyThatOnesLogoIsAskedFor() {
        compose.runOnUiThread { screen.registry.currentState = Lifecycle.State.STARTED }
        show()
        assertEquals(listOf("BA"), asked)

        // The dial of a target of another agency takes the place of the first one.
        agency = "AC"
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(100)

        assertEquals(listOf("BA", "AC"), asked)
    }

    @Test
    fun offTheScreenNoRequestIsMadeAgain() {
        offline = true
        compose.runOnUiThread { screen.registry.currentState = Lifecycle.State.STARTED }
        show()
        assertEquals(listOf("BA"), asked)

        compose.mainClock.advanceTimeBy(LOGO_RETRY_MILLIS)
        assertEquals(listOf("BA", "BA"), asked)

        onScreen(false)
        compose.mainClock.advanceTimeBy(10 * LOGO_RETRY_MILLIS)
        assertEquals(listOf("BA", "BA"), asked)

        // Back on the screen the app asks at once.
        offline = false
        onScreen(true)
        assertEquals(listOf("BA", "BA", "BA"), asked)
        assertEquals(40, given?.width)
    }
}
