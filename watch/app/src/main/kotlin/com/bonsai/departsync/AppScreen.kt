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

/** What the app's screen shows in front of the chooser, besides a dial. */
private sealed interface Aside {
    /** The setup of a new target. */
    data object Setup : Aside

    /** The edit screen of the saved target [target], where the user renames or removes it. */
    data class Editing(val target: Target) : Aside
}

/**
 * The app's screen.  It selects among [targets] by the position from
 * [fixes], and shows the chooser or the dial of the selected target.
 *
 * Each time the screen comes to the front, it waits for a position.  The
 * first time it shows nothing but a notice until then, for at most
 * [POSITION_WAIT_MILLIS]; then it selects with [selectionAt].  Later times
 * it keeps what it shows and applies [selectionOnReturn] to the position.
 * With the chooser in front it waits [POSITION_WAIT_MILLIS] for it; with a
 * dial in front, which reads the position anyway, as long as it takes.  A
 * tap or a swipe ends the wait, and what the user chose by it stays.  With
 * one target in all there is nothing to select by the position: its dial
 * is shown.  Without a target the chooser is shown, which then holds one
 * button for a new target alone.
 *
 * The chooser says how far each stop is from the position that the app
 * selected by; see [Selection.position].  With one target in all the app
 * selects without a position, and the chooser then has no distance.
 *
 * A tap on a chooser button opens that target's dial, and a swipe to the
 * right on the dial goes back to the chooser.  The dial makes its requests
 * with [requestsFor]; [clockMillis] is the dial's clock.  [onDial] is told
 * the target whose dial is shown, and null when no dial is shown.
 *
 * The chooser, the setup and the dial show a stop with the logo of its
 * agency, which [logoOf] gives.
 *
 * The chooser's buttons for a new target open the setup, which makes its
 * requests with [setup].  The target that the user taps there is saved in
 * [targets] and its dial is shown.  The chooser then has the order for the
 * position that the setup read, and its list is at the new target; see
 * [selectionWithNew].  A long press on the button of a
 * saved target opens its edit screen, where the user renames or removes it;
 * the new name is asked for with the recognizer of [setup].  A swipe to the
 * right goes from either back to the chooser.  While one of the two is in
 * front, the screen does not select by the position.
 *
 * A dial's departures come with the colours that the server has for their
 * lines.  A colour that differs from the saved one is saved in [targets];
 * see [TargetList.recolour].  The chooser draws the line in it from then
 * on.  The dial that is shown stays as it is, and so does the place that
 * the chooser's list is scrolled to.
 */
@Composable
fun AppScreen(
    targets: TargetList,
    requestsFor: (Target) -> DialRequests,
    setup: SetupRequests,
    clockMillis: () -> Long,
    fixes: Flow<Fix>,
    logoOf: LogoOf,
    onDial: (Target?) -> Unit,
) {
    // With one target the dial needs no position to open, and without a target neither does the chooser.
    var selection by remember { mutableStateOf(if (targets.all.size <= 1) selectionAt(targets.all, null) else null) }
    var aside by remember { mutableStateOf<Aside?>(null) }

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, fixes) {
        // When the app last left the screen, by the dial's clock.
        var leftAtMillis = clockMillis()
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                val before = selection
                when {
                    // The speech recognizer takes the app off the screen and brings it back.
                    aside != null -> {}
                    targets.all.size <= 1 -> if (before?.dial == null) selection = selectionAt(targets.all, null)
                    else -> {
                        val awayMillis = clockMillis() - leftAtMillis
                        // The wait ends when the user taps or swipes: what the user chose stays, whatever the position.
                        // New colours of the lines do not end it: the user has chosen nothing by them.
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
                                snapshotFlow { !selection.showsTheSameAs(before) || aside != null }.first { it }
                                send(null)
                            }
                        }.first()
                        val waited = selection
                        if (waited.showsTheSameAs(before) && aside == null) {
                            selection = if (waited == null) {
                                selectionAt(targets.all, fix?.position)
                            } else {
                                selectionOnReturn(targets.all, waited, fix?.position, awayMillis)
                            }
                        }
                    }
                }
                awaitCancellation()
            } finally {
                leftAtMillis = clockMillis()
            }
        }
    }

    val shown = selection
    // A dial whose lines have new colours is the same dial, and is not told again.
    DisposableEffect(shown?.dial?.withoutColours()) {
        onDial(shown?.dial)
        onDispose {}
    }
    if (shown == null) {
        Notice(stringResource(R.string.reading_position))
        return
    }
    // One list for the chooser in front and the chooser behind another
    // screen, so that a swipe from there comes back to where the list was.
    val list = rememberChooserList(shown.targets, at = shown.listAt)
    val chooser: @Composable (inFront: Boolean) -> Unit = { inFront ->
        if (inFront) {
            Chooser(
                shown.targets,
                list,
                shown.position,
                logoOf,
                onChoose = { selection = shown.chosen(it) },
                onNew = { aside = Aside.Setup },
                canEdit = targets::isSaved,
                onEdit = { aside = Aside.Editing(it) },
            )
        } else {
            Chooser(shown.targets, list, shown.position, logoOf, onChoose = {}, onNew = {}, canEdit = { false }, onEdit = {})
        }
    }
    val dial = shown.dial
    when (val front = aside) {
        Aside.Setup -> BasicSwipeToDismissBox(onDismissed = { aside = null }) { behind ->
            if (behind) {
                chooser(false)
            } else {
                SetupScreen(setup, clockMillis, fixes, logoOf, onChosen = { target, watchPosition ->
                    targets.save(target)
                    selection = selectionWithNew(target, targets.all, watchPosition)
                    aside = null
                })
            }
        }
        is Aside.Editing -> BasicSwipeToDismissBox(onDismissed = { aside = null }) { behind ->
            if (behind) {
                chooser(false)
            } else {
                EditScreen(
                    front.target,
                    setup.hear,
                    onRename = { name ->
                        val renamed = targets.rename(front.target, name)
                        if (renamed != null) {
                            selection = shown.withRenamed(front.target, renamed, targets.all)
                            aside = null
                        }
                        renamed != null
                    },
                    onRemove = {
                        targets.remove(front.target)
                        selection = shown.without(targets.all)
                        aside = null
                    },
                    onKeep = { aside = null },
                )
            }
        }
        null -> if (dial == null) {
            chooser(true)
        } else {
            // With new colours of its lines the dial goes on: it asks for the same departures and the same walk.
            val sameDial = dial.withoutColours()
            val requests = remember(sameDial) { requestsFor(dial) }
            key(sameDial) {
                // The selection of this moment: new colours can have come since the screen was drawn.
                BasicSwipeToDismissBox(onDismissed = { selection = selection?.inChooser() }) { behind ->
                    if (behind) {
                        chooser(false)
                    } else {
                        DialScreen(dial, requests.fetch, requests.route, clockMillis, fixes, logoOf(dial.agency), onColours = { colours ->
                            val recoloured = targets.recolour(dial.agency, colours)
                            if (recoloured.isNotEmpty()) selection = selection?.withRecoloured(recoloured)
                        })
                    }
                }
            }
        }
    }
}

/**
 * The two selections show the same, whatever the colours of their targets'
 * lines.  New colours come with a dial's departures, and the user has chosen
 * nothing by them.
 */
private fun Selection?.showsTheSameAs(other: Selection?) = this?.withoutColours() == other?.withoutColours()

/**
 * The first fix of this flow that is good enough to select by: not old, and
 * with an accuracy radius within the limit that the dial has for its fixes.
 * Null when the flow ends without one.
 */
internal suspend fun Flow<Fix>.firstUsable(clockMillis: () -> Long): Fix? =
    firstOrNull { it.accuracyMetres <= MAX_FIX_ACCURACY_METRES && clockMillis() - it.clockMillis <= FIX_OLD_AFTER_MILLIS }

@Composable
private fun Notice(text: String) {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        BasicText(text, style = TextStyle(color = Color(0xFFBDBDBD), fontSize = 14.sp))
    }
}
