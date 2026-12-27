package com.bonsai.departsync

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.AutoCenteringParams
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyListState
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import com.bonsai.departsync.dial.Line

private val BUTTON_GREY = Color(0xFF2B2B2B)
private val WORD_GREY = Color(0xFFBDBDBD)

private val STOP_STYLE = TextStyle(color = WORD_GREY, fontSize = 12.sp)
private val DESTINATION_STYLE = TextStyle(color = Color.White, fontSize = 15.sp)
private val LINE_NAME_STYLE = TextStyle(color = Color.Black, fontSize = 9.sp, fontWeight = FontWeight.Bold)

/** The targets of one stop, as the chooser lists them under the stop's name. */
data class StopGroup(val stop: String, val targets: List<Target>)

/**
 * [targets] in groups: the targets that leave from a stop of one name are
 * one group.  The groups are in the order of their first targets, and a
 * group's targets are in the order of [targets].
 */
fun groupedByStop(targets: List<Target>): List<StopGroup> =
    targets.groupBy { it.stop.joinToString(" ") }.map { (stop, itsTargets) -> StopGroup(stop, itsTargets) }

/**
 * How far the chooser's list for [targets] is scrolled.  The list opens with
 * the middle target of the first stop in the middle of the screen.  With up
 * to three targets, that stop's name and all its targets are then on the
 * screen.  [targets] holds at least one target.
 */
@Composable
fun rememberChooserList(targets: List<Target>): ScalingLazyListState = key(targets) {
    // The list's items: a stop's name, then its targets.
    val opensAt = 1 + (groupedByStop(targets).first().targets.size - 1) / 2
    rememberScalingLazyListState(opensAt)
}

/**
 * The chooser: each stop's name, and under it a button for each of its
 * targets with the destination and the lines.  The stops are in the order of
 * [targets].  [onChoose] gets the target of the button that the user taps.
 * [list] is from [rememberChooserList].
 */
@Composable
fun Chooser(targets: List<Target>, list: ScalingLazyListState, onChoose: (Target) -> Unit, modifier: Modifier = Modifier) {
    ScalingLazyColumn(
        modifier = modifier.fillMaxSize().background(Color.Black),
        state = list,
        // The round screen cuts into a button that is wider than this.
        contentPadding = PaddingValues(horizontal = 14.dp),
        // The first stop's name can be scrolled down to the middle of the screen.
        autoCentering = AutoCenteringParams(itemIndex = 0),
    ) {
        for (group in groupedByStop(targets)) {
            item { BasicText(group.stop, style = STOP_STYLE, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            for (target in group.targets) {
                item { TargetButton(target) { onChoose(target) } }
            }
        }
    }
}

@Composable
private fun TargetButton(target: Target, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 42.dp)
            .clip(CircleShape)
            .background(BUTTON_GREY)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BasicText(target.destination, style = DESTINATION_STYLE, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (line in target.lines.values) LineBadge(line)
        }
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
        if (line.name.isNotEmpty()) BasicText(line.name, style = LINE_NAME_STYLE, maxLines = 1)
    }
}
