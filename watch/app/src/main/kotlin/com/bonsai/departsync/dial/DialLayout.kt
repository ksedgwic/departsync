package com.bonsai.departsync.dial

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/*
 * The layout of the dial.
 *
 * The time line is a circle that covers one hour, with the stop at the top.
 * A thing that is t minutes from the stop sits where a minute hand stands
 * t minutes before the hour: 15 minutes away is at 9 o'clock.  So the user
 * and the departures move clockwise toward the stop.
 *
 * All lengths are in units.  The screen is DIAL_SIZE units across, whatever
 * its size in pixels; the code that draws the shapes scales them.
 */

/** The width and height of the dial in units.  On a screen 200 dp across, one unit is half a dp. */
const val DIAL_SIZE = 400f

/**
 * The time line ends this many seconds from the stop.  After that end comes
 * the gap that shows the line is a number line and not a closed circle.
 */
const val DIAL_REACH_SECONDS = 57 * 60

private const val CENTRE = DIAL_SIZE / 2
private const val LINE_RADIUS = 172f
private const val LINE_PAST_STOP_DEGREES = 6f
private const val SQUARE = 32f
private const val USER_BOX_OUTER_RADIUS = 150f
private const val USER_BOX_HEIGHT = 30f
private const val USER_SIZE = 24f
private const val TIME_SIZE = 24f
private const val LINE_NAME_SIZE = 18f
private const val DESTINATION_SIZE = 28f
private const val SMALL_WORD_SIZE = 18f
private const val ROW_GAP = 4f

/** Two times on one row are at least this far apart, so that they do not read as one. */
private const val TIME_GAP = 10f
private const val TO = "to"
private const val TO_GAP = 8f

/** A text's baseline lies this fraction of its size below its centre. */
private const val BASELINE_BELOW_CENTRE = 0.36f

private const val WHITE = 0xFFFFFFFF
private const val BLACK = 0xFF000000
private const val LINE_GREY = 0xFF9A9A9A
private const val WORD_GREY = 0xFFBDBDBD

/** Something the dial draws.  Positions and sizes are in units; colours are 0xAARRGGBB. */
sealed interface Shape

/** Part of a circle around the dial's centre.  Angles are clockwise from the top. */
data class Arc(
    val radius: Float,
    val startDegrees: Float,
    val sweepDegrees: Float,
    val width: Float,
    val colour: Long,
) : Shape

data class Segment(
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float,
    val width: Float,
    val colour: Long,
    val roundEnds: Boolean = false,
) : Shape

/**
 * A rectangle with rounded corners, centred on ([x], [y]).  It is filled with
 * its colour.  With an [outline] above 0 it is black instead, with a line of
 * that width in its colour along its inside edge.
 */
data class Box(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val corner: Float,
    val colour: Long,
    val outline: Float = 0f,
) : Shape

data class Triangle(
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float,
    val x3: Float,
    val y3: Float,
    val colour: Long,
) : Shape

/** One row of text, centred on [x], with its baseline at [baseline]. */
data class Label(
    val x: Float,
    val baseline: Float,
    val text: String,
    val size: Float,
    val colour: Long,
    val bold: Boolean = false,
) : Shape

/** The width in units of [text] written at [size] units. */
fun interface TextWidth {
    fun of(text: String, size: Float, bold: Boolean): Float
}

/** The shapes of the dial for [scene], in the order in which they are drawn. */
fun layoutDial(scene: DialScene, textWidth: TextWidth): List<Shape> {
    val shapes = mutableListOf<Shape>()

    // The time line, from its far end clockwise around to just past the stop.
    val gapEnd = angleOf(DIAL_REACH_SECONDS)
    shapes += Arc(LINE_RADIUS, gapEnd, 360 - gapEnd + LINE_PAST_STOP_DEGREES, 3f, LINE_GREY)

    // A tick every 5 minutes, longer every 15.
    for (minutes in 5..55 step 5) {
        val quarter = minutes % 15 == 0
        val half = if (quarter) 10f else 6f
        val angle = angleOf(minutes * 60)
        val inner = pointAt(LINE_RADIUS - half, angle)
        val outer = pointAt(LINE_RADIUS + half, angle)
        shapes += Segment(inner.x, inner.y, outer.x, outer.y, if (quarter) 3f else 2f, LINE_GREY)
    }

    // The stop, at the top.
    shapes += Segment(
        CENTRE, CENTRE - LINE_RADIUS - 18, CENTRE, CENTRE - LINE_RADIUS + 18, 6f, WHITE, roundEnds = true,
    )

    // What a departure's time keeps clear of: the user's mark and the centre's
    // rows, and the times that are already placed.
    val taken = mutableListOf<Bounds>()
    val times = mutableListOf<Bounds>()

    val user = scene.userSeconds?.takeIf { it in 0..DIAL_REACH_SECONDS }?.let { userMark(it, scene.userRough, textWidth) }
    if (user != null) taken += user.bounds

    centreRows(scene, textWidth, shapes, taken)

    // A departure is a square in its line's colour on the time line.  It looks
    // the same whether it leaves before or after the user reaches the stop;
    // the sign of its time tells the two apart.  When the times are old, the
    // square is an outline and the time is grey.
    val squares = scene.departures
        .filter { it.seconds in 0..DIAL_REACH_SECONDS }
        .map { departure ->
            val angle = angleOf(departure.seconds)
            val at = pointAt(LINE_RADIUS, angle)
            val name = departure.line.name
            val width = if (name.isEmpty()) SQUARE else max(SQUARE, textWidth.of(name, LINE_NAME_SIZE, true) + 8)
            val colour = departure.line.colour
            shapes += Box(at.x, at.y, width, SQUARE, 6f, colour, outline = if (scene.old) 3f else 0f)
            if (name.isNotEmpty()) {
                shapes += label(at.x, at.y, name, LINE_NAME_SIZE, if (scene.old) colour else BLACK, bold = true)
            }
            Square(departure.seconds, angle, width, boundsOf(at.x, at.y, width, SQUARE))
        }

    // A departure's time is counted from the moment the user reaches the stop,
    // with a sign.  Without the user's mark there is no such moment, and the
    // time is the one to the departure, without a sign.
    //
    // The times are placed after all squares are known: first the departures
    // before the user, from the user toward the stop, then the ones after the
    // user, outward.  A time that has to move tries the direction away from
    // the user first.
    val userSeconds = user?.seconds
    val before = squares.filter { userSeconds != null && it.seconds < userSeconds }.sortedByDescending { it.seconds }
    val after = squares.filter { userSeconds == null || it.seconds >= userSeconds }.sortedBy { it.seconds }
    for (square in before + after) {
        val text = userSeconds?.let { signedMinutesAndSeconds(square.seconds - it) } ?: minutesAndSeconds(square.seconds)
        val width = textWidth.of(text, TIME_SIZE, false)
        val others = taken + squares.filter { it !== square }.map { it.bounds }
        val awayFromUser = if (square in before) 1 else -1
        val spot = timeSpot(square, width, others, times, awayFromUser)
        times += boundsOf(spot.x, spot.y, width, TIME_SIZE)
        shapes += label(spot.x, spot.y, text, TIME_SIZE, if (scene.old) WORD_GREY else WHITE)
    }

    if (user != null) shapes += user.shapes
    return shapes
}

/** "m:ss" for a number of seconds. */
fun minutesAndSeconds(seconds: Int): String = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"

/**
 * "+m:ss" for a number of seconds, and "-m:ss" for a negative one.  The minus
 * is the minus sign U+2212, which is as wide as the plus.
 */
fun signedMinutesAndSeconds(seconds: Int): String =
    (if (seconds < 0) "\u2212" else "+") + minutesAndSeconds(abs(seconds))

private class Point(val x: Float, val y: Float)

private class Bounds(val left: Float, val top: Float, val right: Float, val bottom: Float)

private class Square(val seconds: Int, val angle: Float, val width: Float, val bounds: Bounds)

private class UserMark(val seconds: Int, val bounds: Bounds, val shapes: List<Shape>)

/** The clockwise angle from the top, in degrees, of a thing [seconds] from the stop. */
private fun angleOf(seconds: Int): Float = (360f - seconds / 10f) % 360f

private fun pointAt(radius: Float, degrees: Float): Point {
    val a = Math.toRadians(degrees.toDouble())
    return Point(CENTRE + radius * sin(a).toFloat(), CENTRE - radius * cos(a).toFloat())
}

/** How far an upright box reaches from its centre along the radius at [degrees]. */
private fun reach(degrees: Float, width: Float, height: Float): Float {
    val a = Math.toRadians(degrees.toDouble())
    return (abs(sin(a)) * width / 2 + abs(cos(a)) * height / 2).toFloat()
}

private fun boundsOf(x: Float, y: Float, width: Float, height: Float) =
    Bounds(x - width / 2, y - height / 2, x + width / 2, y + height / 2)

/** Whether two boxes are closer than [gap] from side to side and closer than 2 units from top to bottom. */
private fun touch(a: Bounds, b: Bounds, gap: Float = 2f) =
    a.left < b.right + gap && b.left < a.right + gap &&
        a.top < b.bottom + 2 && b.top < a.bottom + 2

/** A row of text centred on ([x], [y]). */
private fun label(x: Float, y: Float, text: String, size: Float, colour: Long, bold: Boolean = false) =
    Label(x, y + BASELINE_BELOW_CENTRE * size, text, size, colour, bold)

/**
 * The centre of the dial: the stop on one or two rows, the kind of transit,
 * then "to" and the destination on one row, then the notice if there is one.
 */
private fun centreRows(
    scene: DialScene,
    textWidth: TextWidth,
    shapes: MutableList<Shape>,
    taken: MutableList<Bounds>,
) {
    val stopSize = if (scene.stop.size == 1) 22f else 20f
    val sizes = scene.stop.map { stopSize } + SMALL_WORD_SIZE + DESTINATION_SIZE +
        listOfNotNull(scene.notice).map { SMALL_WORD_SIZE }
    var top = CENTRE - (sizes.sum() + ROW_GAP * (sizes.size - 1)) / 2

    fun row(text: String, size: Float, colour: Long) {
        val y = top + size / 2
        shapes += label(CENTRE, y, text, size, colour)
        taken += boundsOf(CENTRE, y, textWidth.of(text, size, false), size)
        top += size + ROW_GAP
    }

    scene.stop.forEach { row(it, stopSize, WHITE) }
    row(scene.via, SMALL_WORD_SIZE, WORD_GREY)

    // "to" is smaller than the destination and stands on the same baseline.
    val y = top + DESTINATION_SIZE / 2
    val baseline = y + BASELINE_BELOW_CENTRE * DESTINATION_SIZE
    val toWidth = textWidth.of(TO, SMALL_WORD_SIZE, false)
    val nameWidth = textWidth.of(scene.destination, DESTINATION_SIZE, false)
    val width = toWidth + TO_GAP + nameWidth
    val left = CENTRE - width / 2
    shapes += Label(left + toWidth / 2, baseline, TO, SMALL_WORD_SIZE, WORD_GREY)
    shapes += Label(left + width - nameWidth / 2, baseline, scene.destination, DESTINATION_SIZE, WHITE)
    taken += boundsOf(CENTRE, y, width, DESTINATION_SIZE)
    top += DESTINATION_SIZE + ROW_GAP

    scene.notice?.let { row(it, SMALL_WORD_SIZE, WORD_GREY) }
}

/** The user: a white box just inside the time line with the time in it, and a pointer to the line. */
private fun userMark(seconds: Int, rough: Boolean, textWidth: TextWidth): UserMark {
    val angle = angleOf(seconds)
    val text = minutesAndSeconds(seconds)
    val width = textWidth.of(text, USER_SIZE, true) + 16
    val centre = pointAt(USER_BOX_OUTER_RADIUS - reach(angle, width, USER_BOX_HEIGHT), angle)

    val tip = pointAt(LINE_RADIUS - 2, angle)
    val base = pointAt(USER_BOX_OUTER_RADIUS - 4, angle)
    val a = Math.toRadians(angle.toDouble())
    val alongX = (cos(a) * 8).toFloat()
    val alongY = (sin(a) * 8).toFloat()

    return UserMark(
        seconds,
        boundsOf(centre.x, centre.y, width, USER_BOX_HEIGHT),
        listOf(
            Triangle(tip.x, tip.y, base.x + alongX, base.y + alongY, base.x - alongX, base.y - alongY, WHITE),
            Box(centre.x, centre.y, width, USER_BOX_HEIGHT, 8f, WHITE, outline = if (rough) 3f else 0f),
            label(centre.x, centre.y, text, USER_SIZE, if (rough) WHITE else BLACK, bold = true),
        ),
    )
}

/**
 * Where a departure's time is written.  First just inside its square.  If it
 * touches one of [others] or of the [times] already written there: along the
 * line in the direction [awayFromUser] (1 is clockwise), up to 4 minutes; then
 * the other way; last, toward the centre.
 */
private fun timeSpot(
    square: Square,
    width: Float,
    others: List<Bounds>,
    times: List<Bounds>,
    awayFromUser: Int,
): Point {
    fun radiusAt(degrees: Float) =
        LINE_RADIUS - reach(degrees, square.width, SQUARE) - 5 - reach(degrees, width, TIME_SIZE)

    fun clear(p: Point): Boolean {
        val bounds = boundsOf(p.x, p.y, width, TIME_SIZE)
        return others.none { touch(bounds, it) } && times.none { touch(bounds, it, TIME_GAP) }
    }

    var spot = pointAt(radiusAt(square.angle), square.angle)
    if (clear(spot)) return spot

    for (direction in intArrayOf(awayFromUser, -awayFromUser)) {
        for (step in 1..24) {
            val degrees = square.angle + direction * step
            // Not into the stop's mark and the gap at the top.
            if (degrees < 20 || degrees > 340) break
            spot = pointAt(radiusAt(degrees), degrees)
            if (clear(spot)) return spot
        }
    }

    var radius = radiusAt(square.angle)
    spot = pointAt(radius, square.angle)
    while (radius > 40 && !clear(spot)) {
        radius -= 2
        spot = pointAt(radius, square.angle)
    }
    return spot
}
