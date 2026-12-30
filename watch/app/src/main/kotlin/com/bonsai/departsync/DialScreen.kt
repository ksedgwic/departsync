package com.bonsai.departsync

import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.bonsai.departsync.dial.Dial
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull

/**
 * The dial for [target].  While it is on the screen, it asks for the
 * departures with [fetch] about once a minute, reads the position from
 * [fixes] and moves by the clock once a second.  Each time it comes to the
 * screen, it asks once with [route] for the walking route from the user's
 * position to the target's entrance.  [clockMillis] is a clock that the
 * system's time setting does not move; the fixes carry its time.  [logo] is
 * the logo of the target's agency, or null while the app has none.
 *
 * [onColours] gets the colours of each new answer; see [coloursIn].  A
 * [target] that differs from the one before in the colours of its lines
 * alone is the same dial, and its requests go on.
 */
@Composable
fun DialScreen(
    target: Target,
    fetch: suspend () -> DeparturesAnswer,
    route: suspend (from: Position) -> WalkAnswer,
    clockMillis: () -> Long,
    fixes: Flow<Fix>,
    logo: ImageBitmap?,
    onColours: (Map<String, Long>) -> Unit = {},
) {
    var departures by remember { mutableStateOf(Departures()) }
    var fix by remember { mutableStateOf<Fix?>(null) }
    var walkSecondsPerMetre by remember { mutableStateOf<Double?>(null) }
    var clock by remember { mutableLongStateOf(clockMillis()) }

    // The loops are apart so that a request that is slow to end does not
    // hold the clock when the dial comes back to the screen.
    val lifecycleOwner = LocalLifecycleOwner.current
    val tellColours by rememberUpdatedState(onColours)
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            pollDepartures(departures, fetch, clockMillis) { now ->
                // A failed request keeps the last answer, whose colours are told already.
                val isNewAnswer = now.reading != departures.reading
                departures = now
                if (isNewAnswer) now.reading?.let { tellColours(coloursIn(it.answer)) }
            }
        }
    }
    LaunchedEffect(lifecycleOwner, fixes) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            fixes.collect {
                if (BuildConfig.DEBUG) {
                    // The time and the accuracy only: the position stays out of the log.
                    val seconds = secondsToStop(target, it.position, walkSecondsPerMetre ?: ROUGH_WALK_SECONDS_PER_METRE)
                    Log.d(LOG_TAG, "fix: $seconds s to the stop, accuracy ${it.accuracyMetres} m")
                }
                val newest = fix?.clockMillis ?: Long.MIN_VALUE
                if (it.accuracyMetres <= MAX_FIX_ACCURACY_METRES && it.clockMillis >= newest) fix = it
            }
        }
    }
    // New colours of the target's lines do not ask for the walk again.
    LaunchedEffect(lifecycleOwner, target.withoutColours()) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // The user may have come to another place since the dial was last on the screen.
            walkSecondsPerMetre = null
            val perMetre = askWalkSecondsPerMetre(target, snapshotFlow { fix }.filterNotNull(), route, clockMillis)
            if (BuildConfig.DEBUG) Log.d(LOG_TAG, "walk: the route gives $perMetre s for each metre of straight line")
            walkSecondsPerMetre = perMetre
        }
    }
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                clock = clockMillis()
                // Wake when the server's clock reaches its next full second.
                val offset = departures.reading?.clockOffsetMillis ?: 0
                delay(1000 - (clock + offset).mod(1000L))
            }
        }
    }

    Dial(sceneAt(target, departures, fix, walkSecondsPerMetre, clock), logo = logo)
}
