package com.bonsai.departsync

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.emptyFlow

/** Android wants the approximate location asked for together with the precise one. */
private val LOCATION_PERMISSIONS =
    listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

private const val ASKING = "asking"

class MainActivity : ComponentActivity() {
    /** The target whose dial is on the screen, or null while the app shows no dial. */
    private var dial: Target? = null

    /**
     * The app has the permission for the precise location.  Without it the
     * app does not select a target by itself and the dial has no user's
     * mark: an approximate position is of no use for the walk to a stop.
     */
    internal var mayReadPosition by mutableStateOf(false)
        private set

    /** The system's question about the permissions is on the screen. */
    private var asking = false

    private val askForPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        asking = false
        mayReadPosition = hasPrecisePosition()
        // The answer usually comes before the dial is in front again, and onResume declares it then.
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) declareOngoing()
    }

    /** Takes what the speech recognizer gives, while the recognizer is open. */
    private var hearing: CompletableDeferred<Heard>? = null

    private val recognizeSpeech = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val words = result.data
            ?.takeIf { result.resultCode == RESULT_OK }
            ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()
            ?.trim()
        // An activity that the system made anew while the recognizer was open has no one waiting.
        // The setup asks its next question when this one is answered, so the place is free before the answer is given.
        val waiting = hearing
        hearing = null
        waiting?.complete(if (words.isNullOrEmpty()) Heard.NoWords else Heard.Words(words))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as DepartsyncApp
        val targets = app.targets
        val setup = SetupRequests(hear = ::hear, find = app::targetsTo)

        mayReadPosition = hasPrecisePosition()
        asking = savedInstanceState?.getBoolean(ASKING) ?: false
        val missing = buildList {
            if (!mayReadPosition) addAll(LOCATION_PERMISSIONS)
            if (!mayNotify(this@MainActivity)) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (missing.isNotEmpty() && !asking) {
            asking = true
            askForPermissions.launch(missing.toTypedArray())
        }

        setContent {
            val fixes = remember(mayReadPosition) { if (mayReadPosition) app.fixes() else emptyFlow() }
            AppScreen(
                targets,
                app::requestsFor,
                setup,
                SystemClock::elapsedRealtime,
                fixes,
                logoOf = { logoFrom(app.logos, it) },
                ::showsDial,
            )
        }
    }

    override fun onStart() {
        super.onStart()
        // The user can change the permission in the system's settings while the app is off the screen.
        mayReadPosition = hasPrecisePosition()
    }

    override fun onResume() {
        super.onResume()
        declareOngoing()
    }

    override fun onPause() {
        endDialOngoing(this)
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(ASKING, asking)
    }

    /**
     * Opens the system's speech recognizer, which asks [question], and gives
     * what the user said.  The recognizer is another app's screen; this
     * app records no sound.
     */
    private suspend fun hear(question: String): Heard {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, question)
        val answer = CompletableDeferred<Heard>()
        // An earlier question that got no answer has none now.
        hearing?.complete(Heard.NoWords)
        hearing = answer
        try {
            recognizeSpeech.launch(intent)
        } catch (e: ActivityNotFoundException) {
            hearing = null
            return Heard.NoRecognizer
        }
        return answer.await()
    }

    /** The app's screen now shows the dial of [target], or no dial when it is null. */
    private fun showsDial(target: Target?) {
        dial = target
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        if (target == null) endDialOngoing(this) else declareOngoing()
    }

    /** Keeps a dial in front until the user leaves it.  The chooser gets no Ongoing Activity. */
    private fun declareOngoing() {
        dial?.let { declareDialOngoing(this, it) }
    }

    private fun hasPrecisePosition() =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
}
