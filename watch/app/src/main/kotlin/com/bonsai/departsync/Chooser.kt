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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.AutoCenteringParams
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyColumnDefaults
import androidx.wear.compose.foundation.lazy.ScalingLazyListItemInfo
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.ScalingLazyListState
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import com.bonsai.departsync.dial.Line
import com.bonsai.departsync.dial.textColourOn
import kotlinx.coroutines.flow.first

private val BUTTON_GREY = Color(0xFF2B2B2B)
internal val WORD_GREY = Color(0xFFBDBDBD)

/** A stop's name.  When it takes two rows, the rows are of about the same length, and each is in the middle. */
private val STOP_STYLE =
    TextStyle(color = Color.White, fontSize = 13.sp, lineBreak = LineBreak.Heading, textAlign = TextAlign.Center)
private val WORD_STYLE = TextStyle(color = WORD_GREY, fontSize = 14.sp)

/** The word between a stop's name and its targets. */
private val WORD_UNDER_NAME_STYLE = TextStyle(color = WORD_GREY, fontSize = 12.sp)
internal val DESTINATION_STYLE = TextStyle(color = Color.White, fontSize = 15.sp)
private val LINE_NAME_STYLE = TextStyle(fontSize = 9.sp, fontWeight = FontWeight.Bold)

/** A logo at a stop's name is this high, and it keeps [LOGO_MARGIN] from the edges of its plate. */
private val LOGO_HEIGHT = 12.dp
private val LOGO_MARGIN = 2.dp

/** Between a logo's plate and the name: with the name beside the logo, and with the name under it. */
private val LOGO_BEFORE_NAME = 5.dp
private val LOGO_ABOVE_NAME = 2.dp

/** A logo is at most this wide.  One that is wider at [LOGO_HEIGHT] is drawn less high. */
private val MAX_LOGO_WIDTH = 48.dp

/** A list keeps this far from the screen's left and right edge.  The round screen cuts into a row that is wider. */
internal val LIST_MARGIN = 14.dp

/**
 * The border around a stop's name and its targets is a line of
 * [BORDER_WIDTH] with round corners.  It is as wide as the list, and the
 * buttons inside keep [BORDER_ROOM] from its outer edge.
 */
private val BORDER_GREY = Color(0xFFD0D0D0)
private val BORDER_WIDTH = 2.dp
private val BORDER_CORNER = 20.dp
private val BORDER_ROOM = 5.dp

/**
 * A stop's name and logo are further from the border's top edge and from
 * its sides than [BORDER_ROOM], because the border's corners are round: a
 * name or a logo that takes the whole width stays clear of them.
 */
private val BORDER_ROOM_ABOVE_NAME = 6.dp
private val BORDER_ROOM_BESIDE_NAME = 8.dp

/**
 * A list that shows stops draws its rows at their full size at the top and
 * the bottom of the screen as well, and the round screen cuts into them
 * there.  A Wear list draws a row smaller there unless it is told this.  A
 * stop's name and its buttons would then shrink inside their border, which
 * keeps its width.  The rows are still dimmed there.
 */
internal val FULL_SIZE_ROWS = ScalingLazyColumnDefaults.scalingParams(edgeScale = 1f)

/**
 * A stop's name, the word under it and three buttons are higher than the
 * screen.  With three or more targets at the first stop the list opens with
 * the first button this far above the middle, so that more of the third
 * button shows.  The stop's name is then as high as the round screen has
 * room for a name of the row's width.
 */
private val FIRST_BUTTON_ABOVE_THE_MIDDLE = 6.dp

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
 * the first button of the first stop in the middle of the screen.  The
 * stop's name and the word under it are above that button, and above them
 * the button for a new target shows at the screen's edge.  With one or two
 * targets all of that stop is on the screen.  With more, the list opens
 * [FIRST_BUTTON_ABOVE_THE_MIDDLE] further up, and the third button's
 * destination shows at the bottom.  Without a target the list holds one
 * button for a new target alone, in the middle of the screen.
 *
 * With [at], a target of [targets], the list opens with that target's
 * button in the middle of the screen.
 *
 * A list for other targets opens there again.  A new name of a target alone
 * leaves the list where it is: its rows are the same, and the user sees the
 * renamed target where the old name was.  New colours of the targets' lines
 * leave the list where it is as well.
 */
@Composable
fun rememberChooserList(targets: List<Target>, at: Target? = null): ScalingLazyListState =
    key(targets.map { it.copy(destination = "").withoutColours() }) {
        val groups = groupedByStop(targets)
        val first = groups.firstOrNull()
        val rowOfAt = at?.let { rowOfButton(it, groups) }
        val above = if (first != null && first.targets.size > 2) with(LocalDensity.current) { FIRST_BUTTON_ABOVE_THE_MIDDLE.roundToPx() } else 0
        val (row, offset) = when {
            rowOfAt != null -> rowOfAt to 0
            first == null -> 0 to 0
            else -> FIRST_STOP_ROW + 1 to above
        }
        // One call for every case: the list of these targets then stays where the user has scrolled it when [at] changes.
        val list = rememberScalingLazyListState(row, offset)
        // A short list cannot open at a row near its end at once.  The room under the last row, which lets that row
        // come to the middle of the screen, is there only when the list has been laid out with that row.  So the
        // list goes to its opening place once more when it has been laid out.
        LaunchedEffect(list) {
            snapshotFlow { list.layoutInfo.visibleItemsInfo.isNotEmpty() }.first { it }
            list.scrollToItem(row, offset)
        }
        list
    }

/**
 * The chooser's list with targets: the button for a new target is row 0,
 * and the first stop's name is this row.  Each stop has the rows that
 * [rowsOfStops] gives, and the second button for a new target comes last.
 * Without a target the list is the one button.
 */
private const val FIRST_STOP_ROW = 1

/** The row that the button of [target] has in the chooser's list of [groups]; null when no group holds the target. */
internal fun rowOfButton(target: Target, groups: List<StopGroup>): Int? =
    rowsOfStops(groups, firstRow = FIRST_STOP_ROW).zip(groups).firstNotNullOfOrNull { (rows, group) ->
        group.targets.indexOf(target).takeIf { it >= 0 }?.let { rows.first + 1 + it }
    }

/**
 * The chooser: each stop's name with the logo of its agency from [logoOf],
 * under it the word "to", and under that a button for each of its targets
 * with the destination and the lines.  A border goes around a stop's name
 * and its targets.  With [from], the user's position, the first row inside
 * a stop's border says how far the stop is; see [roughDistance].  The
 * stops are in the order of [targets].  [onChoose] gets the
 * target of the button that the user taps.  A long press on the button of a
 * target that [canEdit] accepts gives the target to [onEdit].  A button for
 * a new target stands above the first stop and another after the last, so
 * that a long list has one at each end; a tap on either calls [onNew].
 * Without a target the list is one such button.  [list] is from
 * [rememberChooserList].
 */
@Composable
fun Chooser(
    targets: List<Target>,
    list: ScalingLazyListState,
    from: Position?,
    logoOf: LogoOf,
    onChoose: (Target) -> Unit,
    onNew: () -> Unit,
    canEdit: (Target) -> Boolean,
    onEdit: (Target) -> Unit,
    modifier: Modifier = Modifier,
) {
    val groups = groupedByStop(targets)
    // A stop's buttons name destinations: the stop's name, "to", then the buttons.
    val to = stringResource(R.string.to_before_destinations)
    ScalingLazyColumn(
        modifier = modifier.fillMaxSize().background(Color.Black).stopBorders(list, rowsOfStops(groups, firstRow = FIRST_STOP_ROW)),
        state = list,
        contentPadding = PaddingValues(horizontal = LIST_MARGIN),
        scalingParams = FULL_SIZE_ROWS,
        // The first row can be scrolled down to the middle of the screen.
        autoCentering = AutoCenteringParams(itemIndex = 0),
    ) {
        if (groups.isNotEmpty()) item { WordButton(stringResource(R.string.add_trip), onNew) }
        for (group in groups) {
            stopRows(group, logoOf, wordUnderName = to, distance = from?.let { roughDistance(group, it) }) { target ->
                TargetButton(
                    target.destination,
                    target.lines.values,
                    onClick = { onChoose(target) },
                    onLongClick = if (canEdit(target)) ({ onEdit(target) }) else null,
                )
            }
        }
        item { WordButton(stringResource(R.string.add_trip), onNew) }
    }
}

/**
 * The rows of [group] in a list: the stop's name with the logo of its
 * agency from [logoOf], then [button] for each of its targets.  With
 * [wordUnderName], that word is under the name on a row of its own.  With
 * [distance], how far the stop is stands above the name and the logo: it
 * is the stop that is so far, not one of the targets.  Both are part of the
 * name's row of the list, so a stop has as many rows with them as without.
 * The rows leave room for the border that [stopBorders] draws around them.
 */
internal fun ScalingLazyListScope.stopRows(
    group: StopGroup,
    logoOf: LogoOf,
    wordUnderName: String? = null,
    distance: DistanceShown? = null,
    button: @Composable (Target) -> Unit,
) {
    item {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = BORDER_ROOM_BESIDE_NAME, top = BORDER_ROOM_ABOVE_NAME, end = BORDER_ROOM_BESIDE_NAME),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (distance != null) DistanceRow(distance)
            StopHeader(group, logoOf(group.agency))
            if (wordUnderName != null) BasicText(wordUnderName, style = WORD_UNDER_NAME_STYLE)
        }
    }
    for ((index, target) in group.targets.withIndex()) {
        val below = if (index == group.targets.lastIndex) BORDER_ROOM else 0.dp
        item {
            Box(Modifier.padding(start = BORDER_ROOM, end = BORDER_ROOM, bottom = below)) { button(target) }
        }
    }
}

/**
 * The rows that each of [groups] has in a list where the first group's
 * name is row [firstRow] and nothing is between two groups: one row for
 * the stop's name and one for each target, as [stopRows] adds them.
 */
internal fun rowsOfStops(groups: List<StopGroup>, firstRow: Int): List<IntRange> {
    var row = firstRow
    return groups.map { group -> (row..row + group.targets.size).also { row = it.last + 1 } }
}

/**
 * Draws a border around each of [stops], which are rows of [list], under
 * the rows.  The list fills the place that this is drawn in.
 *
 * A border is one piece, and it is as wide as the list at every row.
 * The round screen cuts its corners off at the top and the bottom of the
 * screen.  The list draws its rows with [FULL_SIZE_ROWS], so that they
 * keep their place in the border there.
 */
internal fun Modifier.stopBorders(list: ScalingLazyListState, stops: List<IntRange>): Modifier = if (stops.isEmpty()) this else drawBehind {
    // The rows that the list draws now, read here so that the borders are drawn again when the list moves.
    val rows = list.layoutInfo.visibleItemsInfo
    val line = BORDER_WIDTH.toPx()
    val corner = BORDER_CORNER.toPx()
    val left = LIST_MARGIN.toPx() + line / 2
    // The list places a row by the row's middle, counted from the middle of the screen.  It counts both in
    // whole pixels, and so does this: half a pixel off, a row of odd height would get a blurred edge.
    fun topOf(row: ScalingLazyListItemInfo) = size.height.toInt() / 2 + row.offset - row.size / 2
    clipRect {
        for (stop in stops) {
            if (rows.none { it.index in stop }) continue
            val first = rows.firstOrNull { it.index == stop.first }
            val last = rows.firstOrNull { it.index == stop.last }
            // An edge whose row the list does not draw now is beyond the screen, with its corners.
            val top = if (first != null) topOf(first) + line / 2 else -corner - line
            val bottom = if (last != null) topOf(last) + last.size - line / 2 else size.height + corner + line
            drawRoundRect(
                color = BORDER_GREY,
                topLeft = Offset(left, top),
                size = Size(size.width - 2 * left, bottom - top),
                cornerRadius = CornerRadius(corner),
                style = Stroke(line),
            )
        }
    }
}

/**
 * What stands above the targets of [group]: the stop's name with [logo], the
 * logo of the stop's agency.  The logo stands before the name when both
 * have room in one row.  Otherwise the logo is in a row of its own and the
 * name is under it, in up to two rows, and each row is in the middle.  The
 * name stands alone while the app has no logo.
 */
@Composable
internal fun StopHeader(group: StopGroup, logo: ImageBitmap?) {
    val name = @Composable { BasicText(group.stop, style = STOP_STYLE, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    if (logo == null) {
        name()
        return
    }
    Layout(
        content = {
            // A screen reader says the kind of transit in place of the logo.
            LogoPlate(logo, says = group.targets.first().via)
            name()
        },
    ) { (plateOfLogo, nameOfStop), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val plate = plateOfLogo.measure(loose)
        val roomBeside = constraints.maxWidth - plate.width - LOGO_BEFORE_NAME.roundToPx()
        if (nameOfStop.maxIntrinsicWidth(constraints.maxHeight) <= roomBeside) {
            val text = nameOfStop.measure(loose.copy(maxWidth = roomBeside))
            val height = maxOf(plate.height, text.height)
            layout(constraints.maxWidth - roomBeside + text.width, height) {
                plate.placeRelative(0, (height - plate.height) / 2)
                text.placeRelative(constraints.maxWidth - roomBeside, (height - text.height) / 2)
            }
        } else {
            val text = nameOfStop.measure(loose)
            val width = maxOf(plate.width, text.width)
            val below = plate.height + LOGO_ABOVE_NAME.roundToPx()
            layout(width, below + text.height) {
                plate.placeRelative((width - plate.width) / 2, 0)
                text.placeRelative((width - text.width) / 2, below)
            }
        }
    }
}

/**
 * [logo] on a white plate, because the agencies' logos are made for a light
 * ground.  A screen reader reads [says] for it.
 */
@Composable
private fun LogoPlate(logo: ImageBitmap, says: String) {
    val aspect = logo.width.toFloat() / logo.height
    val height = minOf(LOGO_HEIGHT, MAX_LOGO_WIDTH / aspect)
    Box(
        modifier = Modifier
            .height(LOGO_HEIGHT + LOGO_MARGIN * 2)
            .background(Color.White, RoundedCornerShape(3.dp))
            .padding(horizontal = LOGO_MARGIN),
        contentAlignment = Alignment.Center,
    ) {
        Image(bitmap = logo, contentDescription = says, modifier = Modifier.size(height * aspect, height))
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
