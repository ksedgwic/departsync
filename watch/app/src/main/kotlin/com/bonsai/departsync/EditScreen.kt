package com.bonsai.departsync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/** What the edit screen shows. */
private sealed interface EditStep {
    /** The target and a button for each thing the user can do with it. */
    data object Choices : EditStep

    /** The speech recognizer is in front and asks for the name. */
    data object Asking : EditStep

    /** The recognizer gave no words. */
    data object NothingHeard : EditStep

    data object NoRecognizer : EditStep

    /**
     * [name] is what the recognizer heard, before it is saved.  With
     * [inUse] the target cannot take it.
     */
    data class NewName(val name: String, val inUse: Boolean = false) : EditStep
}

/**
 * The edit screen of a saved target, which the chooser opens on a long
 * press: it names [target] and its stop, with a button for a new name, one
 * that removes the target and one that keeps it as it is.
 *
 * The user says the new name to [hear].  The screen shows what was heard
 * with a button that saves it and one that asks again, so that the user
 * sees the spelling before it is saved.  The name gets a capital first
 * letter, as the names from the server have, and loses a full stop at its
 * end: a recognizer can write a name in small letters and can end it with
 * a full stop.  [onRename] gets the name and says whether the target took
 * it; when it did not, the screen says that the name is in use.  When the
 * recognizer gave no words, the screen says so above the button that asks
 * again.
 */
@Composable
fun EditScreen(
    target: Target,
    hear: suspend (question: String) -> Heard,
    onRename: (name: String) -> Boolean,
    onRemove: () -> Unit,
    onKeep: () -> Unit,
) {
    var step by remember { mutableStateOf<EditStep>(EditStep.Choices) }
    // How often the name was asked for.  A new number asks again.
    var asked by remember { mutableIntStateOf(0) }
    val newName = stringResource(R.string.new_name)

    LaunchedEffect(asked) {
        if (asked == 0) return@LaunchedEffect
        step = EditStep.Asking
        step = when (val heard = hear(newName)) {
            is Heard.Words -> {
                val name = heard.text.trim().removeSuffix(".").trim().replaceFirstChar { it.titlecase() }
                if (name.isEmpty()) EditStep.NothingHeard else EditStep.NewName(name)
            }
            Heard.NoWords -> EditStep.NothingHeard
            Heard.NoRecognizer -> EditStep.NoRecognizer
        }
    }

    val ask = { asked += 1 }
    when (val shown = step) {
        // The list opens with the rename button in the middle: the target is above it, the two other buttons below.
        EditStep.Choices -> SetupList(opensAt = 2) {
            title(target.destination)
            detail(target.stop.joinToString(" "))
            button(R.string.rename, ask)
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    WordButton(stringResource(R.string.remove), onRemove, Modifier.weight(1f))
                    WordButton(stringResource(R.string.keep), onKeep, Modifier.weight(1f))
                }
            }
        }
        EditStep.Asking -> SetupList { title(newName) }
        EditStep.NothingHeard -> SetupList {
            title(R.string.nothing_heard)
            button(R.string.say_again, ask)
        }
        EditStep.NoRecognizer -> SetupList { title(R.string.no_recognizer) }
        is EditStep.NewName -> SetupList(opensAt = 2, reset = shown) {
            detail(R.string.new_name)
            title(shown.name)
            if (shown.inUse) {
                detail(R.string.name_in_use)
            } else {
                button(R.string.save) { if (!onRename(shown.name)) step = shown.copy(inUse = true) }
            }
            button(R.string.say_again, ask)
        }
    }
}
