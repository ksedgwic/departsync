package com.bonsai.departsync

import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.AutoCenteringParams
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyColumnDefaults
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
    /** Asks the user `question` with the watch's speech recognizer. */
    val hear: suspend (question: String) -> Heard,
    /**
     * Asks the server for the targets that lead to `destination`.  They are
     * for a user at the place that `origin` names, and without one for a
     * user at `watchPosition`; see [SetupClient.targets].
     */
    val find: suspend (destination: String, origin: String?, watchPosition: Position) -> SetupAnswer,
)

/**
 * How long the setup waits for the watch's position after the user has
 * named the destination.  The position is read after the recognizer has
 * closed: while another app is in front, the watch gives this app none.
 */
const val SETUP_POSITION_WAIT_MILLIS = 10_000L

/** What the setup screen shows. */
private sealed interface Step {
    /**
     * The setup's first screen: a button with the start place and a button
     * that asks for the destination.  With [notHeard] it says that the
     * recognizer gave no words.
     */
    data class Places(val notHeard: Boolean = false) : Step

    /** The speech recognizer is in front and asks [question]. */
    data class Asking(val question: String) : Step

    data object NoRecognizer : Step

    /** The server is asked for the targets that lead to [destination], the user's words. */
    data class Looking(val destination: String) : Step

    data class Offer(val found: SetupAnswer.Found) : Step

    data class NothingFound(val destination: String, val reason: String) : Step

    data class NoPosition(val destination: String) : Step

    data class NoAnswer(val destination: String) : Step
}

/** What the setup does after a tap.  A new [number] makes equal work run again. */
private sealed interface Work {
    val number: Int

    /** The user is asked for the start place. */
    data class AskOrigin(override val number: Int) : Work

    /** The user is asked for the destination, and the server for the targets. */
    data class AskDestination(override val number: Int) : Work

    /** The server is asked again for the targets that lead to [destination]. */
    data class LookUp(override val number: Int, val destination: String) : Work
}

/**
 * The setup of a target.  Its first screen has a button with the start
 * place and a button that asks for the destination.  The start place is the
 * watch's position until the user taps its button and names another place.
 * The user names the places with [SetupRequests.hear].  After the
 * destination, the setup reads the watch's position from [fixes] and asks
 * the server with [SetupRequests.find].  Then it shows the places that the
 * server found and a button for each target that leads to the destination,
 * under its stop's name with the logo of the stop's agency from [logoOf].
 * [onChosen] gets the target of the button that the user taps.
 *
 * The server needs the watch's position also with a start place that the
 * user named: its place searches prefer places near it.  The position is
 * used under the dial's limits for a fix; [clockMillis] is the clock that
 * the fixes carry.  What the screen cannot go on from, it says, with a
 * button that goes back to the first screen or asks the server again.
 *
 * The setup is not bound to the app being on the screen: the recognizer is
 * another app's screen, and the setup goes on behind it.
 */
@Composable
fun SetupScreen(
    requests: SetupRequests,
    clockMillis: () -> Long,
    fixes: Flow<Fix>,
    logoOf: LogoOf,
    onChosen: (Target) -> Unit,
) {
    var step by remember { mutableStateOf<Step>(Step.Places()) }
    // What the user called the start place.  Without it the targets start at the watch's position.
    var origin by remember { mutableStateOf<String?>(null) }
    var work by remember { mutableStateOf<Work?>(null) }
    // A change of the flow, as when the user gives the permission, does not start the setup again.
    val currentFixes by rememberUpdatedState(fixes)
    val whereFrom = stringResource(R.string.where_from)
    val whereTo = stringResource(R.string.where_to)
    val currentLocation = stringResource(R.string.current_location)

    LaunchedEffect(work) {
        val destination = when (val now = work) {
            null -> return@LaunchedEffect
            is Work.AskOrigin -> {
                step = Step.Asking(whereFrom)
                step = when (val heard = requests.hear(whereFrom)) {
                    is Heard.Words -> {
                        // The words on the button give the watch's position back.  A recognizer can end them with a full stop.
                        origin = heard.text.takeUnless { it.trim { c -> !c.isLetterOrDigit() }.equals(currentLocation, ignoreCase = true) }
                        Step.Places()
                    }
                    Heard.NoWords -> Step.Places(notHeard = true)
                    Heard.NoRecognizer -> Step.NoRecognizer
                }
                return@LaunchedEffect
            }
            is Work.AskDestination -> {
                step = Step.Asking(whereTo)
                when (val heard = requests.hear(whereTo)) {
                    is Heard.Words -> heard.text
                    Heard.NoWords -> {
                        step = Step.Places(notHeard = true)
                        return@LaunchedEffect
                    }
                    Heard.NoRecognizer -> {
                        step = Step.NoRecognizer
                        return@LaunchedEffect
                    }
                }
            }
            is Work.LookUp -> now.destination
        }
        step = Step.Looking(destination)
        val fix = withTimeoutOrNull(SETUP_POSITION_WAIT_MILLIS) { currentFixes.firstUsable(clockMillis) }
        if (fix == null) {
            step = Step.NoPosition(destination)
            return@LaunchedEffect
        }
        step = try {
            when (val answer = requests.find(destination, origin, fix.position)) {
                is SetupAnswer.Found -> Step.Offer(answer)
                is SetupAnswer.NothingFound -> Step.NothingFound(destination, answer.reason)
            }
        } catch (e: IOException) {
            noAnswer(destination, e)
        } catch (e: IllegalArgumentException) {
            noAnswer(destination, e)
        }
    }

    // The work of the next tap.  Its number is new, so that work equal to the last runs again.
    val next = (work?.number ?: 0) + 1
    val backToPlaces = { step = Step.Places() }
    val tryAgain = { destination: String -> work = Work.LookUp(next, destination) }
    val originNow = origin
    when (val shown = step) {
        // The list opens with the To label in the middle, between the two buttons.
        is Step.Places -> SetupList(opensAt = if (shown.notHeard) 3 else 2, reset = shown) {
            if (shown.notHeard) detail(R.string.nothing_heard)
            detail(R.string.from_label)
            button(originNow ?: currentLocation) { work = Work.AskOrigin(next) }
            detail(R.string.to_label)
            button(R.string.where_to) { work = Work.AskDestination(next) }
        }
        is Step.Asking -> SetupList { title(shown.question) }
        Step.NoRecognizer -> SetupList { title(R.string.no_recognizer) }
        is Step.Looking -> SetupList(opensAt = 1) {
            detail(R.string.looking_for)
            title(shown.destination)
            fromPlace(originNow)
        }
        // The list opens with the server's sentence in the middle, so that the button below it is on the round screen.
        is Step.NothingFound -> SetupList(opensAt = if (originNow == null) 2 else 3) {
            detail(R.string.nothing_found)
            title(shown.destination)
            fromPlace(originNow)
            detail(shown.reason)
            button(R.string.ask_again, backToPlaces)
        }
        is Step.NoPosition -> SetupList(opensAt = 1) {
            title(R.string.no_position)
            detail(R.string.no_position_detail)
            button(R.string.try_again) { tryAgain(shown.destination) }
        }
        is Step.NoAnswer -> SetupList(opensAt = 1) {
            title(R.string.no_answer)
            button(R.string.try_again) { tryAgain(shown.destination) }
            // The server refuses some words each time, such as words that are too long.
            button(R.string.ask_again, backToPlaces)
        }
        is Step.Offer -> Offer(shown.found, logoOf, onChosen, backToPlaces)
    }
}

private fun noAnswer(destination: String, e: Exception): Step {
    // The cause's text can quote the server's answer, and so a stop: it stays out of the log.
    val cause = if (e is StatusException) "status ${e.status}" else e.javaClass.simpleName
    if (BuildConfig.DEBUG) Log.d(LOG_TAG, "setup: no usable answer: $cause")
    return Step.NoAnswer(destination)
}

/**
 * The server's answer: the name and the address of each place, so that the
 * user sees a wrong place before a tap, and under each stop's name a button
 * for each target that leaves from it.  The buttons name the kind of
 * transit: the destination is the same on all of them.  A stop's name has
 * the logo of its agency from [logoOf], and a border goes around the name
 * and the stop's buttons, as in the chooser.
 */
@Composable
private fun Offer(found: SetupAnswer.Found, logoOf: LogoOf, onChosen: (Target) -> Unit, onBackToPlaces: () -> Unit) {
    val origin = found.origin
    val groups = groupedByStop(found.targets)
    // The rows above the stops: with a start place its label, that place and the destination's label, then the destination.
    val rowsOfStart = if (origin == null) 0 else 2 + rows(origin)
    val rowsAbove = rowsOfStart + rows(found.destination)
    // Without a start place the list opens with the first stop's name in the middle: the destination is above
    // it, the first button below.  With one it opens between the two places, and the stops are further down.
    SetupList(
        opensAt = if (origin == null) rows(found.destination) else 1 + rows(origin),
        reset = found,
        stops = rowsOfStops(groups, firstRow = rowsAbove),
    ) {
        if (origin != null) {
            detail(R.string.from_label)
            place(origin)
            detail(R.string.to_label)
        }
        place(found.destination)
        for (group in groups) {
            stopRows(group, logoOf) { target -> TargetButton(target.via, target.lines.values, onClick = { onChosen(target) }) }
        }
        for (warning in found.warnings) detail(warning)
        button(R.string.ask_again, onBackToPlaces)
    }
}

private val TITLE_STYLE = DESTINATION_STYLE.copy(textAlign = TextAlign.Center)
private val DETAIL_STYLE = TextStyle(color = WORD_GREY, fontSize = 12.sp, textAlign = TextAlign.Center)

/**
 * A list of the setup screen or the edit screen, which opens with the
 * item [opensAt] in the middle.  A short list names a middle row there, so
 * that its rows are around the middle of the round screen.  A list for
 * another [reset] opens there again.  Each of [stops] is the rows of one
 * stop from [rowsOfStops], and gets a border around it.  A list with stops
 * draws its rows at their full size, as the chooser does.
 */
@Composable
internal fun SetupList(
    opensAt: Int = 0,
    reset: Any? = null,
    stops: List<IntRange> = emptyList(),
    content: ScalingLazyListScope.() -> Unit,
) = key(reset) {
    val list = rememberScalingLazyListState(opensAt)
    ScalingLazyColumn(
        modifier = Modifier.fillMaxSize().background(Color.Black).stopBorders(list, stops),
        state = list,
        contentPadding = PaddingValues(horizontal = LIST_MARGIN),
        scalingParams = if (stops.isEmpty()) ScalingLazyColumnDefaults.scalingParams() else FULL_SIZE_ROWS,
        // The first row can be scrolled down to the middle of the screen.
        autoCentering = AutoCenteringParams(itemIndex = 0),
        content = content,
    )
}

// The list's rows are written outside a composable function, so a row takes
// the id of its text and reads the text when it is drawn.

internal fun ScalingLazyListScope.title(text: String) = item { Title(text) }

internal fun ScalingLazyListScope.title(@StringRes text: Int) = item { Title(stringResource(text)) }

internal fun ScalingLazyListScope.detail(text: String) = item { Detail(text) }

internal fun ScalingLazyListScope.detail(@StringRes text: Int) = item { Detail(stringResource(text)) }

internal fun ScalingLazyListScope.button(word: String, onClick: () -> Unit) = item { WordButton(word, onClick) }

internal fun ScalingLazyListScope.button(@StringRes word: Int, onClick: () -> Unit) = item { WordButton(stringResource(word), onClick) }

/** Under the destination's words: the start place that the user named, when there is one. */
private fun ScalingLazyListScope.fromPlace(origin: String?) {
    if (origin != null) item { Detail(stringResource(R.string.from_place, origin)) }
}

/** The name of [place] and under it the address, when it has one. */
private fun ScalingLazyListScope.place(place: FoundPlace) {
    title(place.name)
    if (place.address.isNotEmpty()) detail(place.address)
}

/** The number of rows that [place] writes. */
private fun rows(place: FoundPlace) = if (place.address.isEmpty()) 1 else 2

@Composable
private fun Title(text: String) {
    BasicText(text, Modifier.fillMaxWidth(), style = TITLE_STYLE, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Detail(text: String) {
    BasicText(text, Modifier.fillMaxWidth(), style = DETAIL_STYLE)
}
