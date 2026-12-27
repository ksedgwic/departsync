package com.bonsai.departsync

import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.AutoCenteringParams
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/** What the watch's speech recognizer gave for a question. */
sealed interface Heard {
    data class Words(val text: String) : Heard

    /** The user said nothing, or closed the recognizer. */
    data object NoWords : Heard

    /** The watch has no speech recognizer. */
    data object NoRecognizer : Heard
}

/** What the setup of a target needs from outside the screen. */
class SetupRequests(
    /** Asks the user for the destination with the watch's speech recognizer. */
    val hear: suspend () -> Heard,
    /** Asks the server for the targets that take a user at `from` to `destination`; see [SetupClient.targets]. */
    val find: suspend (destination: String, from: Position) -> SetupAnswer,
)

/**
 * How long the setup waits for the watch's position after the user has
 * named the destination.  The position is read after the recognizer has
 * closed: while another app is in front, the watch gives this app none.
 */
const val SETUP_POSITION_WAIT_MILLIS = 10_000L

/** What the setup screen shows. */
private sealed interface Step {
    /** The speech recognizer is in front. */
    data object Asking : Step

    data object NotHeard : Step

    data object NoRecognizer : Step

    data class Looking(val words: String) : Step

    data class Offer(val found: SetupAnswer.Found) : Step

    data class NothingFound(val words: String, val reason: String) : Step

    data class NoPosition(val words: String) : Step

    data class NoAnswer(val words: String) : Step
}

/** One attempt of the setup: the user is asked for the destination, or [words] are looked up again. */
private data class Attempt(val number: Int, val words: String?)

/**
 * The setup of a target.  It asks the user for the destination with
 * [SetupRequests.hear], reads the watch's position from [fixes] and asks the
 * server with [SetupRequests.find].  Then it shows the place that the server
 * found and a button for each target that leads there.  [onChosen] gets the
 * target of the button that the user taps.
 *
 * The position is used under the dial's limits for a fix; [clockMillis] is
 * the clock that the fixes carry.  What the screen cannot go on from, it
 * says, with a button that asks the user or the server again.
 *
 * The setup is not bound to the app being on the screen: the recognizer is
 * another app's screen, and the setup goes on behind it.
 */
@Composable
fun SetupScreen(
    requests: SetupRequests,
    clockMillis: () -> Long,
    fixes: Flow<Fix>,
    onChosen: (Target) -> Unit,
) {
    var step by remember { mutableStateOf<Step>(Step.Asking) }
    var attempt by remember { mutableStateOf(Attempt(0, null)) }
    // A change of the flow, as when the user gives the permission, does not start the setup again.
    val currentFixes by rememberUpdatedState(fixes)

    LaunchedEffect(attempt) {
        val words = attempt.words ?: run {
            step = Step.Asking
            when (val heard = requests.hear()) {
                is Heard.Words -> heard.text
                Heard.NoWords -> {
                    step = Step.NotHeard
                    return@LaunchedEffect
                }
                Heard.NoRecognizer -> {
                    step = Step.NoRecognizer
                    return@LaunchedEffect
                }
            }
        }
        step = Step.Looking(words)
        val fix = withTimeoutOrNull(SETUP_POSITION_WAIT_MILLIS) { currentFixes.firstUsable(clockMillis) }
        if (fix == null) {
            step = Step.NoPosition(words)
            return@LaunchedEffect
        }
        step = try {
            when (val answer = requests.find(words, fix.position)) {
                is SetupAnswer.Found -> Step.Offer(answer)
                is SetupAnswer.NothingFound -> Step.NothingFound(words, answer.reason)
            }
        } catch (e: IOException) {
            noAnswer(words, e)
        } catch (e: IllegalArgumentException) {
            noAnswer(words, e)
        }
    }

    val askAgain = { attempt = Attempt(attempt.number + 1, null) }
    val tryAgain = { words: String -> attempt = Attempt(attempt.number + 1, words) }
    when (val shown = step) {
        Step.Asking -> SetupList { title(R.string.where_to) }
        Step.NotHeard -> SetupList(opensAt = 1) {
            title(R.string.nothing_heard)
            button(R.string.ask_again, askAgain)
        }
        Step.NoRecognizer -> SetupList { title(R.string.no_recognizer) }
        is Step.Looking -> SetupList(opensAt = 1) {
            detail(R.string.looking_for)
            title(shown.words)
        }
        is Step.NothingFound -> SetupList(opensAt = 2) {
            detail(R.string.nothing_found)
            title(shown.words)
            detail(shown.reason)
            button(R.string.ask_again, askAgain)
        }
        is Step.NoPosition -> SetupList(opensAt = 1) {
            title(R.string.no_position)
            detail(R.string.no_position_detail)
            button(R.string.try_again) { tryAgain(shown.words) }
        }
        is Step.NoAnswer -> SetupList(opensAt = 1) {
            title(R.string.no_answer)
            button(R.string.try_again) { tryAgain(shown.words) }
            // The server refuses some words each time, such as words that are too long.
            button(R.string.ask_again, askAgain)
        }
        is Step.Offer -> Offer(shown.found, onChosen, askAgain)
    }
}

private fun noAnswer(words: String, e: Exception): Step {
    // The cause's text can quote the server's answer, and so a stop: it stays out of the log.
    val cause = if (e is StatusException) "status ${e.status}" else e.javaClass.simpleName
    if (BuildConfig.DEBUG) Log.d(LOG_TAG, "setup: no usable answer: $cause")
    return Step.NoAnswer(words)
}

/**
 * The server's answer: the place's name and address, so that the user sees
 * a wrong place before a tap, and under each stop's name a button for each
 * target that leaves from it.  The buttons name the kind of transit: the
 * destination is the same on all of them.
 */
@Composable
private fun Offer(found: SetupAnswer.Found, onChosen: (Target) -> Unit, onAskAgain: () -> Unit) {
    val hasAddress = found.place.address.isNotEmpty()
    // The list opens with the first stop's name in the middle: the place is above it, the first button below.
    SetupList(opensAt = if (hasAddress) 2 else 1, reset = found) {
        title(found.place.name)
        if (hasAddress) detail(found.place.address)
        for (group in groupedByStop(found.targets)) {
            item { BasicText(group.stop, style = STOP_STYLE, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            for (target in group.targets) {
                item { TargetButton(target.via, target.lines.values, onClick = { onChosen(target) }) }
            }
        }
        for (warning in found.warnings) detail(warning)
        button(R.string.ask_again, onAskAgain)
    }
}

private val TITLE_STYLE = DESTINATION_STYLE.copy(textAlign = TextAlign.Center)
private val DETAIL_STYLE = TextStyle(color = WORD_GREY, fontSize = 12.sp, textAlign = TextAlign.Center)

/**
 * A list of the setup screen, which opens with the item [opensAt] in the
 * middle.  A short list names a middle row there, so that its rows are
 * around the middle of the round screen.  A list for another [reset] opens
 * there again.
 */
@Composable
private fun SetupList(opensAt: Int = 0, reset: Any? = null, content: ScalingLazyListScope.() -> Unit) = key(reset) {
    ScalingLazyColumn(
        modifier = Modifier.fillMaxSize().background(Color.Black),
        state = rememberScalingLazyListState(opensAt),
        // The round screen cuts into a row that is wider than this.
        contentPadding = PaddingValues(horizontal = 14.dp),
        // The first row can be scrolled down to the middle of the screen.
        autoCentering = AutoCenteringParams(itemIndex = 0),
        content = content,
    )
}

// The list's rows are written outside a composable function, so a row takes
// the id of its text and reads the text when it is drawn.

private fun ScalingLazyListScope.title(text: String) = item { Title(text) }

private fun ScalingLazyListScope.title(@StringRes text: Int) = item { Title(stringResource(text)) }

private fun ScalingLazyListScope.detail(text: String) = item { Detail(text) }

private fun ScalingLazyListScope.detail(@StringRes text: Int) = item { Detail(stringResource(text)) }

private fun ScalingLazyListScope.button(@StringRes word: Int, onClick: () -> Unit) = item { WordButton(stringResource(word), onClick) }

@Composable
private fun Title(text: String) {
    BasicText(text, Modifier.fillMaxWidth(), style = TITLE_STYLE, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Detail(text: String) {
    BasicText(text, Modifier.fillMaxWidth(), style = DETAIL_STYLE)
}

/**
 * The question before a saved target is removed: the target's destination
 * and stop, and a button for each answer.
 */
@Composable
fun RemoveQuestion(target: Target, onRemove: () -> Unit, onKeep: () -> Unit) {
    SetupList(opensAt = 2) {
        detail(R.string.remove_question)
        title(target.destination)
        detail(target.stop.joinToString(" "))
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                WordButton(stringResource(R.string.remove), onRemove, Modifier.weight(1f))
                WordButton(stringResource(R.string.keep), onKeep, Modifier.weight(1f))
            }
        }
    }
}
