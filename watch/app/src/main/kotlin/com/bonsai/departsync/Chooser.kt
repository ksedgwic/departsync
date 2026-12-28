package com.bonsai.departsync

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.AutoCenteringParams
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyListState
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import com.bonsai.departsync.dial.Line
import com.bonsai.departsync.dial.textColourOn

private val BUTTON_GREY = Color(0xFF2B2B2B)
internal val WORD_GREY = Color(0xFFBDBDBD)

/** A stop's name.  When it takes two rows, the rows are of about the same length. */
private val STOP_STYLE = TextStyle(color = Color.White, fontSize = 13.sp, lineBreak = LineBreak.Heading)
private val WORD_STYLE = TextStyle(color = WORD_GREY, fontSize = 14.sp)
internal val DESTINATION_STYLE = TextStyle(color = Color.White, fontSize = 15.sp)
private val LINE_NAME_STYLE = TextStyle(fontSize = 9.sp, fontWeight = FontWeight.Bold)

/** A logo beside a stop's name is this high, and it keeps [LOGO_MARGIN] from the edges of its plate. */
private val LOGO_HEIGHT = 12.dp
private val LOGO_MARGIN = 2.dp

/** A logo is at most this wide.  One that is wider at [LOGO_HEIGHT] is drawn less high. */
private val MAX_LOGO_WIDTH = 48.dp

/**
 * The targets of one stop, as the chooser lists them under the stop's
 * name.  [agency] is the code of the stop's agency.
 */
data class StopGroup(val agency: String, val stop: String, val targets: List<Target>)

/**
 * [targets] in groups: the targets that leave from a stop of one name are
 * one group.  Two agencies' stops of one name are two groups, each with
 * its agency's logo.  The groups are in the order of their first targets,
 * and a group's targets are in the order of [targets].
 */
fun groupedByStop(targets: List<Target>): List<StopGroup> =
    targets.groupBy { it.agency to it.stop.joinToString(" ") }
        .map { (stop, itsTargets) -> StopGroup(stop.first, stop.second, itsTargets) }

/**
 * How far the chooser's list for [targets] is scrolled.  The list opens with
 * the middle target of the first stop in the middle of the screen.  With up
 * to three targets, that stop's name and all its targets are then on the
 * screen.  Without a target the list holds the button for a new target
 * alone, in the middle of the screen.
 *
 * A list for other targets opens there again.  A new name of a target alone
 * leaves the list where it is: its rows are the same, and the user sees the
 * renamed target where the old name was.
 */
@Composable
fun rememberChooserList(targets: List<Target>): ScalingLazyListState = key(targets.map { it.copy(destination = "") }) {
    // The list's items: a stop's name, then its targets.  After the last target comes the button for a new one.
    val opensAt = groupedByStop(targets).firstOrNull()?.let { 1 + (it.targets.size - 1) / 2 } ?: 0
    rememberScalingLazyListState(opensAt)
}

/**
 * The chooser: each stop's name with the logo of its agency from [logoOf],
 * and under it a button for each of its targets with the destination and
 * the lines.  The stops are in the order of [targets].  [onChoose] gets the
 * target of the button that the user taps.  A long press on the button of a
 * target that [canEdit] accepts gives the target to [onEdit].  The last
 * button is for a new target, and a tap on it calls [onNew].  [list] is
 * from [rememberChooserList].
 */
@Composable
fun Chooser(
    targets: List<Target>,
    list: ScalingLazyListState,
    logoOf: LogoOf,
    onChoose: (Target) -> Unit,
    onNew: () -> Unit,
    canEdit: (Target) -> Boolean,
    onEdit: (Target) -> Unit,
    modifier: Modifier = Modifier,
) {
    ScalingLazyColumn(
        modifier = modifier.fillMaxSize().background(Color.Black),
        state = list,
        // The round screen cuts into a button that is wider than this.
        contentPadding = PaddingValues(horizontal = 14.dp),
        // The first stop's name can be scrolled down to the middle of the screen.
        autoCentering = AutoCenteringParams(itemIndex = 0),
    ) {
        for (group in groupedByStop(targets)) {
            item { StopHeader(group, logoOf(group.agency)) }
            for (target in group.targets) {
                item {
                    TargetButton(
                        target.destination,
                        target.lines.values,
                        onClick = { onChoose(target) },
                        onLongClick = if (canEdit(target)) ({ onEdit(target) }) else null,
                    )
                }
            }
        }
        item { WordButton(stringResource(R.string.new_target), onNew) }
    }
}

/**
 * What stands above the targets of [group]: the stop's name, and before it
 * [logo], the logo of the stop's agency.  The name stands alone while the
 * app has no logo.  It has up to two rows.
 *
 * The logo is on a white plate, because the agencies' logos are made for a
 * light ground.
 */
@Composable
internal fun StopHeader(group: StopGroup, logo: ImageBitmap?) {
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        if (logo != null) {
            val aspect = logo.width.toFloat() / logo.height
            val height = minOf(LOGO_HEIGHT, MAX_LOGO_WIDTH / aspect)
            Box(
                modifier = Modifier
                    .height(LOGO_HEIGHT + LOGO_MARGIN * 2)
                    .background(Color.White, RoundedCornerShape(3.dp))
                    .padding(horizontal = LOGO_MARGIN),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    bitmap = logo,
                    // A screen reader says the kind of transit in place of the logo.
                    contentDescription = group.targets.first().via,
                    modifier = Modifier.size(height * aspect, height),
                )
            }
        }
        // A name that has no room beside the logo goes on in a second row.
        BasicText(group.stop, style = STOP_STYLE, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** A button for a target: [word] and under it [lines].  The chooser writes the target's destination as the word. */
@Composable
internal fun TargetButton(word: String, lines: Collection<Line>, onClick: () -> Unit, onLongClick: (() -> Unit)? = null) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 42.dp)
            .clip(CircleShape)
            .background(BUTTON_GREY)
            .combinedClickable(role = Role.Button, onLongClick = onLongClick, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BasicText(word, style = DESTINATION_STYLE, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (line in lines) LineBadge(line)
        }
    }
}

/** A button with [word] alone, for what is not a target. */
@Composable
internal fun WordButton(word: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 36.dp)
            .clip(CircleShape)
            .background(BUTTON_GREY)
            .combinedClickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(word, style = WORD_STYLE, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A line as on the dial: a square in the line's colour, wider when the line has a name. */
@Composable
private fun LineBadge(line: Line) {
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 12.dp, minHeight = 12.dp)
            .background(Color(line.colour), RoundedCornerShape(2.dp))
            .padding(horizontal = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (line.name.isNotEmpty()) {
            BasicText(line.name, style = LINE_NAME_STYLE.copy(color = Color(textColourOn(line.colour))), maxLines = 1)
        }
    }
}
