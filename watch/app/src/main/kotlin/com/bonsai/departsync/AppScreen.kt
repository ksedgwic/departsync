package com.bonsai.departsync

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.wear.compose.foundation.BasicSwipeToDismissBox
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * How long the app waits for the position before it shows the chooser
 * without one.
 */
const val POSITION_WAIT_MILLIS = 5_000L

/**
 * The app's screen.  It selects among [targets] by the position from
 * [fixes], and shows the chooser or the dial of the selected target.
 * [targets] holds at least one target.
 *
 * Each time the screen comes to the front, it waits for a position.  The
 * first time it shows nothing but a notice until then, for at most
 * [POSITION_WAIT_MILLIS]; then it selects with [selectionAt].  Later times
 * it keeps what it shows and applies [selectionOnReturn] to the position.
 * With the chooser in front it waits [POSITION_WAIT_MILLIS] for it; with a
 * dial in front, which reads the position anyway, as long as it takes.  A
 * tap or a swipe ends the wait, and what the user chose by it stays.
 *
 * A tap on a chooser button opens that target's dial, and a swipe to the
 * right on the dial goes back to the chooser.  The dial makes its requests
 * with [requestsFor]; [clockMillis] is the dial's clock.  [onDial] is told
 * the target whose dial is shown, and null when no dial is shown.
 */
@Composable
fun AppScreen(
    targets: List<Target>,
    requestsFor: (Target) -> DialRequests,
    clockMillis: () -> Long,
    fixes: Flow<Fix>,
    onDial: (Target?) -> Unit,
) {
    val hasChoice = targets.size > 1
    // With one target there is nothing to select, and the dial needs no position to open.
    var selection by remember { mutableStateOf(if (hasChoice) null else selectionAt(targets, null)) }

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, fixes) {
        // When the app last left the screen, by the dial's clock.
        var leftAtMillis = clockMillis()
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (!hasChoice) return@repeatOnLifecycle
            try {
                val before = selection
                val awayMillis = clockMillis() - leftAtMillis
                // The wait ends when the user taps or swipes: what the user chose stays, whatever the position.
                val fix = channelFlow {
                    launch {
                        send(
                            if (before?.dial != null) {
                                fixes.firstUsable(clockMillis)
                            } else {
                                withTimeoutOrNull(POSITION_WAIT_MILLIS) { fixes.firstUsable(clockMillis) }
                            },
                        )
                    }
                    launch {
                        snapshotFlow { selection }.first { it != before }
                        send(null)
                    }
                }.first()
                if (selection == before) {
                    selection = if (before == null) {
                        selectionAt(targets, fix?.position)
                    } else {
                        selectionOnReturn(targets, before, fix?.position, awayMillis)
                    }
                }
                awaitCancellation()
            } finally {
                leftAtMillis = clockMillis()
            }
        }
    }

    val shown = selection
    DisposableEffect(shown?.dial) {
        onDial(shown?.dial)
        onDispose {}
    }
    if (shown == null) {
        Notice(stringResource(R.string.reading_position))
        return
    }
    // One list for the chooser in front and the chooser behind the dial, so
    // that a swipe from the dial comes back to where the list was.
    val list = rememberChooserList(shown.targets)
    val dial = shown.dial
    if (dial == null) {
        Chooser(shown.targets, list, onChoose = { selection = shown.chosen(it) })
    } else {
        val requests = remember(dial) { requestsFor(dial) }
        key(dial) {
            // Without a choice the swipe is the system's, and it leaves the app.
            BasicSwipeToDismissBox(onDismissed = { selection = shown.inChooser() }, userSwipeEnabled = hasChoice) { behind ->
                if (behind) {
                    Chooser(shown.targets, list, onChoose = {})
                } else {
                    DialScreen(dial, requests.fetch, requests.route, clockMillis, fixes)
                }
            }
        }
    }
}

/**
 * The first fix of this flow that is good enough to select by: not old, and
 * with an accuracy radius within the limit that the dial has for its fixes.
 * Null when the flow ends without one.
 */
private suspend fun Flow<Fix>.firstUsable(clockMillis: () -> Long): Fix? =
    firstOrNull { it.accuracyMetres <= MAX_FIX_ACCURACY_METRES && clockMillis() - it.clockMillis <= FIX_OLD_AFTER_MILLIS }

@Composable
private fun Notice(text: String) {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        BasicText(text, style = TextStyle(color = Color(0xFFBDBDBD), fontSize = 14.sp))
    }
}
