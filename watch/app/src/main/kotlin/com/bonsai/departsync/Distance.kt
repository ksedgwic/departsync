package com.bonsai.departsync

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bonsai.departsync.dial.WALKING_FIGURE_WIDTH_FOR_HEIGHT
import com.bonsai.departsync.dial.drawWalkingFigure
import kotlin.math.roundToInt

/** How far a stop is, as a list shows it above the stop's name. */
sealed interface DistanceShown {
    /** A walk of [minutes], shown with the walking figure. */
    data class Walk(val minutes: Int) : DistanceShown

    /**
     * A way of [tenths] tenths of a mile.  From 10 miles on it is a whole
     * number of miles.
     */
    data class Miles(val tenths: Int) : DistanceShown
}

/**
 * A way that takes up to this long on foot is shown as its walking time.  A
 * longer one is shown in miles: the user does not walk there.
 */
const val WALK_SHOWN_UP_TO_SECONDS = 30 * 60

private const val METRES_IN_A_MILE = 1609.344

/**
 * What a list shows for a way that takes [seconds] on foot and is [metres]
 * long: the walking time in whole minutes, at least 1, for a way of up to
 * [WALK_SHOWN_UP_TO_SECONDS], and the miles for a longer one.  A longer way
 * whose length is not known is shown by its time as well.
 */
fun distanceShown(seconds: Int, metres: Double?): DistanceShown {
    if (seconds <= WALK_SHOWN_UP_TO_SECONDS || metres == null) {
        return DistanceShown.Walk(maxOf(1, (seconds / 60.0).roundToInt()))
    }
    val miles = metres / METRES_IN_A_MILE
    val tenths = (miles * 10).roundToInt()
    return DistanceShown.Miles(if (tenths < 100) maxOf(1, tenths) else miles.roundToInt() * 10)
}

/**
 * How far the stop of [group] is for a user at [from], without a walking
 * route: the time as the dial counts it before it has a route, and the
 * length of the straight line.  Both are those of the group's first target.
 */
fun roughDistance(group: StopGroup, from: Position): DistanceShown {
    val target = group.targets.first()
    return distanceShown(secondsToStop(target, from, ROUGH_WALK_SECONDS_PER_METRE), metresBetween(from, target.entrance))
}

private val DISTANCE_STYLE = TextStyle(color = Color.White, fontSize = 12.sp)

/** The walking figure before a walking time is this high. */
private val FIGURE_HEIGHT = 13.dp

/** [shown] on one row: a walking time with the dial's walking figure before it, or the miles. */
@Composable
internal fun DistanceRow(shown: DistanceShown) {
    val text = when (shown) {
        is DistanceShown.Walk -> stringResource(R.string.walk_minutes, shown.minutes)
        is DistanceShown.Miles ->
            if (shown.tenths < 100) {
                stringResource(R.string.miles_and_tenths, shown.tenths / 10.0)
            } else {
                stringResource(R.string.whole_miles, shown.tenths / 10)
            }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        if (shown is DistanceShown.Walk) {
            // A screen reader says the words in place of the figure.
            Canvas(
                Modifier.size(FIGURE_HEIGHT * WALKING_FIGURE_WIDTH_FOR_HEIGHT, FIGURE_HEIGHT),
                contentDescription = stringResource(R.string.on_foot),
            ) {
                drawWalkingFigure(Offset(size.width / 2, size.height / 2), size.height, Color.White)
            }
        }
        BasicText(text, style = DISTANCE_STYLE)
    }
}
