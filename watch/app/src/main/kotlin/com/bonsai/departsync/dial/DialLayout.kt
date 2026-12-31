package com.bonsai.departsync.dial

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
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

/** The stop's mark reaches this far inside and outside the time line, and is this wide. */
private const val STOP_MARK_REACH = 18f
private const val STOP_MARK_WIDTH = 6f

/** One second of the time line, in units along it. */
private const val UNITS_PER_SECOND = (2 * Math.PI * LINE_RADIUS / 3600).toFloat()

/** A departure's mark is this long along the time line and this high across it. */
private const val MARK_SIZE = 32f
private const val MARK_CORNER = 6f

/** Each departure of a group keeps at least this much of the line. */
private const val SMALLEST_SHARE = MARK_SIZE / 3

/** Two marks of a group are this far apart, and marks closer than this form a group. */
private const val MARK_GAP = 2f

/** A line's name keeps this far from the edges of its mark.  An old mark's outline takes 3 units of it. */
private const val NAME_MARGIN = 4f
private const val USER_BOX_OUTER_RADIUS = 150f
private const val USER_BOX_HEIGHT = 54f
private const val USER_SIZE = 24f

/** The user's box is this much wider than the user's time. */
private const val USER_BOX_ROOM = 10f

/** The middle of the user's time is this far above the lower edge of the user's box. */
private const val USER_TIME_ABOVE_EDGE = 15f

/** The walking figure in the user's box is this high, and its top is this far below the box's upper edge. */
private const val FIGURE_HEIGHT = 24f
private const val FIGURE_BELOW_EDGE = 5f
private const val TIME_SIZE = 24f
private const val LINE_NAME_SIZE = 18f
private const val DESTINATION_SIZE = 28f
private const val SMALL_WORD_SIZE = 18f
private const val ROW_GAP = 4f

/** The white plate under the agency's logo is this high.  The logo keeps [LOGO_MARGIN] from its edges. */
private const val LOGO_PLATE_HEIGHT = 34f
private const val LOGO_PLATE_CORNER = 6f
private const val LOGO_MARGIN = 4f

/**
 * A logo is at most this wide.  One that is wider at the plate's height is
 * drawn less high.  With this width the user's box covers no more than a
 * corner of the plate, when the user is about 54 minutes from the stop.
 */
private const val MAX_LOGO_WIDTH = 64f

/** Two times on one row are at least this far apart, so that they do not read as one. */
private const val TIME_GAP = 10f

/** A time that moves along the line stays within this many degrees of its mark, which is 4 minutes. */
private const val TIME_ALONG_DEGREES = 24

/**
 * A time that moves keeps this many degrees from the top, where the stop's
 * mark and the gap are.  Only the time of a departure before the user goes
 * there, when it has no other place: its side of the user ends in the gap.
 */
private const val TOP_DEGREES = 20f

/** A time does not come closer than this to the dial's centre, where the centre's rows are. */
private const val TIME_INNER_RADIUS = 40f

/** The black ground of a time that lies on the centre's rows is this much wider than the time. */
private const val TIME_GROUND_ROOM = 6f
private const val TO = "to"
private const val TO_GAP = 8f

/** A text's baseline lies this fraction of its size below its centre. */
private const val BASELINE_BELOW_CENTRE = 0.36f

/** A digit or a capital letter is this fraction of the text's size high. */
private const val CAPITAL_HEIGHT = 2 * BASELINE_BELOW_CENTRE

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

/**
 * A piece of a ring around the dial's centre, with rounded corners.  The ring
 * is [height] wide and has [radius] in its middle.  Angles are clockwise from
 * the top.  The piece is filled with its colour.  With an [outline] above 0 it
 * is black instead, with a line of that width in its colour along its inside
 * edge.
 */
data class RingPiece(
    val radius: Float,
    val height: Float,
    val startDegrees: Float,
    val sweepDegrees: Float,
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

/**
 * The place of the agency's logo, centred on ([x], [y]).  The picture is
 * drawn as wide and as high as the place.
 */
data class LogoPlace(val x: Float, val y: Float, val width: Float, val height: Float) : Shape

/** The walking figure, [height] units high, centred on ([x], [y]). */
data class WalkingFigure(val x: Float, val y: Float, val height: Float, val colour: Long) : Shape

/** The width in units of [text] written at [size] units. */
fun interface TextWidth {
    fun of(text: String, size: Float, bold: Boolean): Float
}

/**
 * The shapes of the dial for [scene], in the order in which they are drawn.
 * With the agency's logo, [logoAspect] says how many times as wide as high
 * the logo is.  The centre then has the logo in place of the word for the
 * kind of transit.
 */
fun layoutDial(scene: DialScene, textWidth: TextWidth, logoAspect: Float? = null): List<Shape> {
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
        CENTRE, CENTRE - LINE_RADIUS - STOP_MARK_REACH, CENTRE, CENTRE - LINE_RADIUS + STOP_MARK_REACH,
        STOP_MARK_WIDTH, WHITE, roundEnds = true,
    )

    // What a time keeps clear of: the user's mark, the centre's rows and the
    // times that are already placed.
    val centre = mutableListOf<Bounds>()
    val times = mutableListOf<Bounds>()

    val user = scene.userSeconds?.takeIf { it in 0..DIAL_REACH_SECONDS }?.let { userMark(it, scene.userRough, textWidth) }

    centreRows(scene, textWidth, logoAspect, shapes, centre)

    // A departure is a piece of the ring on the time line, in its line's
    // colour.  It looks the same whether it leaves before or after the user
    // reaches the stop; the sign of its time tells the two apart.  When the
    // times are old, the piece is an outline and the time is grey.
    //
    // Departures whose marks would overlap form a group and share that stretch
    // of the line.  At one time the order is that of the lines' names, so that
    // it is the same in every picture.
    val groups = groupsOf(
        scene.departures
            .filter { it.seconds in 0..DIAL_REACH_SECONDS }
            .sortedWith(compareBy({ it.seconds }, { it.line.name }, { it.line.colour }))
            .map { markOf(it, textWidth) },
    ).map { group ->
        val pieces = mutableListOf<RingPiece>()
        group.marks.forEachIndexed { k, mark ->
            val from = group.borders[k] + if (k > 0) MARK_GAP / 2 else 0f
            val to = group.borders[k + 1] - if (k < group.marks.lastIndex) MARK_GAP / 2 else 0f
            val line = mark.departure.line

            // The name is written where the share has the room for it.  Else
            // the colour alone tells the line.
            val middle = degreesAt((from + to) / 2)
            val room = nameRoom(line.name, middle, textWidth)
            val named = room != null && room.along <= to - from + 0.01f
            val height = if (named) max(MARK_SIZE, room.across) else MARK_SIZE
            pieces += RingPiece(
                radius = LINE_RADIUS,
                height = height,
                startDegrees = degreesAt(to),
                sweepDegrees = Math.toDegrees(((to - from) / LINE_RADIUS).toDouble()).toFloat(),
                // At most half the piece's length at its inner edge, where it is shortest.
                corner = min(MARK_CORNER, (to - from) / 2 * (LINE_RADIUS - height / 2) / (LINE_RADIUS - (to - from) / 2)),
                colour = line.colour,
                outline = if (scene.old) 3f else 0f,
            )
            shapes += pieces.last()
            if (named) {
                val at = pointAt(LINE_RADIUS, middle)
                shapes += label(at.x, at.y, line.name, LINE_NAME_SIZE, if (scene.old) line.colour else textColourOn(line.colour), bold = true)
            }
        }
        PlacedGroup(group.marks.first().departure.seconds, pieces)
    }

    // A group has one time, that of its first departure.  Each of the others
    // leaves less than two minutes after the one before it, or less than
    // three where a long name makes the marks longer.
    //
    // A time is counted from the moment the user reaches the stop, with a
    // sign.  Without the user's mark there is no such moment, and the time is
    // the one to the departure, without a sign.
    //
    // The times are placed after all marks are known.  A time that has no
    // room at its mark takes the free place nearest to the mark, on its own
    // side of the user.
    //
    // The first group after the user is placed first, so that its time has
    // the first choice of the places: it is the first departure the user can
    // reach.  Then come the groups before the user, from the user toward the
    // stop, then the other ones after the user, outward.
    val userSeconds = user?.seconds
    val before = groups.filter { userSeconds != null && it.seconds < userSeconds }.sortedByDescending { it.seconds }
    val after = groups.filter { userSeconds == null || it.seconds >= userSeconds }.sortedBy { it.seconds }
    for (group in after.take(1) + before + after.drop(1)) {
        val text = userSeconds?.let { signedMinutesAndSeconds(group.seconds - it) } ?: minutesAndSeconds(group.seconds)
        val width = textWidth.of(text, TIME_SIZE, false)
        val otherMarks = groups.filter { it !== group }.flatMap { it.pieces }
        val spot = timeSpot(group, width, user, centre, otherMarks, times) ?: continue
        times += boundsOf(spot.x, spot.y, width, TIME_SIZE)
        if (spot.onCentre) shapes += Box(spot.x, spot.y, width + TIME_GROUND_ROOM, TIME_SIZE, 4f, BLACK)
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

/** The middle of a time, and whether the time lies on the centre's rows there. */
private class TimeSpot(val x: Float, val y: Float, val onCentre: Boolean)

private class Bounds(val left: Float, val top: Float, val right: Float, val bottom: Float)

/**
 * A departure's mark as it is when it stands alone: [length] units of the
 * time line, with its middle [at] units along the line from the stop.
 */
private class Mark(val departure: Departure, val at: Float, val length: Float) {
    val start get() = at - length / 2
    val end get() = at + length / 2
}

/**
 * Departures whose marks would overlap, in the order of their times.  They
 * share the line from the first of [borders] to the last: the departure at k
 * has the stretch from `borders[k]` to `borders[k + 1]`, in units along the
 * line from the stop.
 */
private class Group(val marks: List<Mark>) {
    val borders = bordersOf(marks)
    val start get() = borders.first()
    val end get() = borders.last()
}

/** A group as it is drawn: the time of its first departure, and the pieces of its departures. */
private class PlacedGroup(val seconds: Int, val pieces: List<RingPiece>) {
    val angle = angleOf(seconds)
    val height = pieces.maxOf { it.height }
}

/** The room that a line's name takes on the ring: along the time line and across it. */
private class Room(val along: Float, val across: Float)

private class UserMark(val seconds: Int, val bounds: Bounds, val shapes: List<Shape>)

/** The clockwise angle from the top, in degrees, of a thing [seconds] from the stop. */
private fun angleOf(seconds: Int): Float = (360f - seconds / 10f) % 360f

/** The clockwise angle from the top, in degrees, of the place [along] units of the line from the stop. */
private fun degreesAt(along: Float): Float = 360f - Math.toDegrees((along / LINE_RADIUS).toDouble()).toFloat()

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

/** Whether [bounds] comes closer than 2 units to [piece]. */
private fun touch(bounds: Bounds, piece: RingPiece): Boolean {
    val left = bounds.left - 2
    val top = bounds.top - 2
    val right = bounds.right + 2
    val bottom = bounds.bottom + 2

    // A box whose corners all lie inside the ring's inner edge does not reach the ring.
    val inner = piece.radius - piece.height / 2
    val farthest = hypot(max(abs(left - CENTRE), abs(right - CENTRE)), max(abs(top - CENTRE), abs(bottom - CENTRE)))
    if (farthest < inner) return false

    fun inPiece(x: Float, y: Float): Boolean {
        val fromCentre = hypot(x - CENTRE, y - CENTRE)
        if (abs(fromCentre - piece.radius) > piece.height / 2) return false
        val degrees = Math.toDegrees(atan2((x - CENTRE).toDouble(), (CENTRE - y).toDouble())).toFloat()
        return ((degrees - piece.startDegrees) % 360 + 360) % 360 <= piece.sweepDegrees
    }

    // The piece lies inside the box.
    val middle = pointAt(piece.radius, piece.startDegrees + piece.sweepDegrees / 2)
    if (middle.x in left..right && middle.y in top..bottom) return true

    // Or a point of the box's edge lies in the piece.  The edge is tried at
    // points 1 unit apart, so a corner of a piece that reaches less than that
    // into the box can be missed.
    var x = left
    while (x < right) {
        if (inPiece(x, top) || inPiece(x, bottom)) return true
        x += 1
    }
    var y = top
    while (y < bottom) {
        if (inPiece(left, y) || inPiece(right, y)) return true
        y += 1
    }
    return inPiece(right, top) || inPiece(right, bottom)
}

/** A row of text centred on ([x], [y]). */
private fun label(x: Float, y: Float, text: String, size: Float, colour: Long, bold: Boolean = false) =
    Label(x, y + BASELINE_BELOW_CENTRE * size, text, size, colour, bold)

/**
 * The centre of the dial: the stop on one or two rows, the kind of transit,
 * then "to" and the destination on one row, then the notice if there is one.
 *
 * With [logoAspect] the agency's logo stands above the stop, on a white
 * plate, and the kind of transit is not written: the logo stands in its
 * place.  The logos are made for a light ground, so the plate is white on
 * the black dial.
 */
private fun centreRows(
    scene: DialScene,
    textWidth: TextWidth,
    logoAspect: Float?,
    shapes: MutableList<Shape>,
    taken: MutableList<Bounds>,
) {
    val stopSize = if (scene.stop.size == 1) 22f else 20f
    val aspect = logoAspect?.takeIf { it > 0 && it.isFinite() }
    val sizes = listOfNotNull(aspect).map { LOGO_PLATE_HEIGHT } + scene.stop.map { stopSize } +
        (if (aspect == null) listOf(SMALL_WORD_SIZE) else emptyList()) + DESTINATION_SIZE +
        listOfNotNull(scene.notice).map { SMALL_WORD_SIZE }
    var top = CENTRE - (sizes.sum() + ROW_GAP * (sizes.size - 1)) / 2

    if (aspect != null) {
        val y = top + LOGO_PLATE_HEIGHT / 2
        val height = min(LOGO_PLATE_HEIGHT - 2 * LOGO_MARGIN, MAX_LOGO_WIDTH / aspect)
        val width = height * aspect
        shapes += Box(CENTRE, y, width + 2 * LOGO_MARGIN, LOGO_PLATE_HEIGHT, LOGO_PLATE_CORNER, WHITE)
        shapes += LogoPlace(CENTRE, y, width, height)
        taken += boundsOf(CENTRE, y, width + 2 * LOGO_MARGIN, LOGO_PLATE_HEIGHT)
        top += LOGO_PLATE_HEIGHT + ROW_GAP
    }

    fun row(text: String, size: Float, colour: Long) {
        val y = top + size / 2
        shapes += label(CENTRE, y, text, size, colour)
        taken += boundsOf(CENTRE, y, textWidth.of(text, size, false), size)
        top += size + ROW_GAP
    }

    scene.stop.forEach { row(it, stopSize, WHITE) }
    if (aspect == null) row(scene.via, SMALL_WORD_SIZE, WORD_GREY)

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

/**
 * The user: a white box just inside the time line, with a walking figure and
 * under it the user's time to the stop, and a pointer to the line.  While the
 * time is [rough], the box is an outline.
 */
private fun userMark(seconds: Int, rough: Boolean, textWidth: TextWidth): UserMark {
    val angle = angleOf(seconds)
    val text = minutesAndSeconds(seconds)
    val width = textWidth.of(text, USER_SIZE, true) + USER_BOX_ROOM
    val centre = pointAt(USER_BOX_OUTER_RADIUS - reach(angle, width, USER_BOX_HEIGHT), angle)
    val top = centre.y - USER_BOX_HEIGHT / 2
    val ink = if (rough) WHITE else BLACK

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
            WalkingFigure(centre.x, top + FIGURE_BELOW_EDGE + FIGURE_HEIGHT / 2, FIGURE_HEIGHT, ink),
            label(centre.x, top + USER_BOX_HEIGHT - USER_TIME_ABOVE_EDGE, text, USER_SIZE, ink, bold = true),
        ),
    )
}

/** The mark of [departure] as it is when it stands alone. */
private fun markOf(departure: Departure, textWidth: TextWidth): Mark {
    val at = departure.seconds * UNITS_PER_SECOND
    val room = nameRoom(departure.line.name, degreesAt(at), textWidth)
    return Mark(departure, at, max(MARK_SIZE, room?.along ?: 0f))
}

/**
 * The room that a line's [name] takes in a mark with its middle at [degrees],
 * or null for a line without a name.  The name is written upright, and the
 * mark turns with the time line.  So the name takes its width along the line
 * at the top and the bottom of the dial, and across the line at 3 and 9
 * o'clock.  The room is such that each corner of the name keeps the margin
 * from the mark's sides, which point to the dial's centre, and from its
 * inner and outer edge.
 */
private fun nameRoom(name: String, degrees: Float, textWidth: TextWidth): Room? {
    if (name.isEmpty()) return null
    val halfWidth = textWidth.of(name, LINE_NAME_SIZE, true) / 2
    val halfHeight = CAPITAL_HEIGHT * LINE_NAME_SIZE / 2
    val a = Math.toRadians(degrees.toDouble())
    var halfAlong = 0f
    var halfAcross = 0f
    for (x in floatArrayOf(-halfWidth, halfWidth)) {
        for (y in floatArrayOf(-halfHeight, halfHeight)) {
            // Where this corner is, seen from the dial's centre with the mark's middle straight ahead.
            val ahead = LINE_RADIUS + (x * sin(a) - y * cos(a)).toFloat()
            val aside = abs(x * cos(a) + y * sin(a)).toFloat()
            val fromCentre = hypot(ahead, aside)
            halfAlong = max(halfAlong, LINE_RADIUS * (atan2(aside, ahead) + NAME_MARGIN / fromCentre))
            halfAcross = max(halfAcross, abs(fromCentre - LINE_RADIUS) + NAME_MARGIN)
        }
    }
    return Room(along = 2 * halfAlong, across = 2 * halfAcross)
}

/**
 * The groups of [marks], which are in the order of their times.  Marks that
 * overlap, or that are closer than the gap between two marks of a group, form
 * one group.
 */
private fun groupsOf(marks: List<Mark>): List<Group> {
    val groups = mutableListOf<Group>()
    for (mark in marks) {
        var group = Group(listOf(mark))
        // A group of many departures at one time is longer than its marks, so
        // a group can reach the one before it only after it has grown.
        while (groups.isNotEmpty() && group.start < groups.last().end + MARK_GAP) {
            group = Group(groups.removeAt(groups.lastIndex).marks + group.marks)
        }
        groups += group
    }
    return groups
}

/**
 * The borders of the shares of a group's [marks].  The group covers the line
 * from the earliest beginning of its marks to their latest end.  The border
 * between two neighbours is the middle of the stretch that both marks cover.
 * Where that leaves a departure less than the smallest share, the borders
 * move as little as they can.
 */
private fun bordersOf(marks: List<Mark>): List<Float> {
    val wanted = buildList {
        add(marks.minOf { it.start })
        for ((a, b) in marks.zipWithNext()) add((max(a.start, b.start) + min(a.end, b.end)) / 2)
        add(marks.maxOf { it.end })
    }
    return atLeastApart(wanted, SMALLEST_SHARE)
}

/**
 * The values nearest to [wanted] of which each is [apart] or more above the
 * one before it.  Nearest means the smallest sum of the squares of the moves.
 */
private fun atLeastApart(wanted: List<Float>, apart: Float): List<Float> {
    // With k times the distance taken off the value at k, the values only
    // have to stay in order.  Neighbours that are out of order get their mean.
    class Run(var sum: Float, var count: Int) {
        val mean get() = sum / count
    }

    val runs = mutableListOf<Run>()
    wanted.forEachIndexed { k, value ->
        runs += Run(value - k * apart, 1)
        while (runs.size > 1 && runs[runs.lastIndex - 1].mean > runs.last().mean) {
            val last = runs.removeAt(runs.lastIndex)
            runs.last().sum += last.sum
            runs.last().count += last.count
        }
    }
    var k = 0
    return runs.flatMap { run -> List(run.count) { run.mean + k++ * apart } }
}

/**
 * Where a group's time is written, or null when it has no place.
 *
 * First just inside the mark of its first departure.  A place is free when
 * the time there keeps clear of the [user]'s box, of the [centre]'s rows, of
 * the [otherMarks] and of the [times] already written.  When the place at the
 * mark is not free, the time takes the free place where it comes nearest to
 * the middle of its mark: along the line, up to 4 minutes to either side;
 * without one, toward the centre; without one, anywhere on its side of the
 * user, clear of the stop's mark.
 *
 * A time does not pass the user.  The time of a departure before the user
 * stands between the user and the end of the gap after the top, and the time
 * of a later one stands on the other side of the user.
 *
 * When no place is free, the time takes the nearest place that is free but
 * for the centre's rows, and lies on them.  Without such a place it is not
 * written.
 */
private fun timeSpot(
    group: PlacedGroup,
    width: Float,
    user: UserMark?,
    centre: List<Bounds>,
    otherMarks: List<RingPiece>,
    times: List<Bounds>,
): TimeSpot? {
    fun radiusAt(degrees: Float) =
        LINE_RADIUS - group.height / 2 - 5 - reach(degrees, width, TIME_SIZE)

    fun clearOfAllButTheCentre(p: Point): Boolean {
        val bounds = boundsOf(p.x, p.y, width, TIME_SIZE)
        return (user == null || !touch(bounds, user.bounds)) && times.none { touch(bounds, it, TIME_GAP) } &&
            otherMarks.none { touch(bounds, it) }
    }

    fun clear(p: Point): Boolean {
        val bounds = boundsOf(p.x, p.y, width, TIME_SIZE)
        return centre.none { touch(bounds, it) } && clearOfAllButTheCentre(p)
    }

    val atMark = pointAt(radiusAt(group.angle), group.angle)
    if (clear(atMark)) return TimeSpot(atMark.x, atMark.y, onCentre = false)

    // The angles count on past the top, so that the top is 360 and the gap
    // lies above it.  The time's side of the user is the stretch from
    // [first] to [last].
    val own = if (group.angle == 0f) 360f else group.angle
    val userAt = user?.let { if (it.seconds == 0) 360f else angleOf(it.seconds) }
    val beforeUser = user != null && group.seconds < user.seconds
    val first = if (beforeUser) userAt!! else TOP_DEGREES
    val last = if (beforeUser) 360f + angleOf(DIAL_REACH_SECONDS) - 2 else userAt ?: (360f - TOP_DEGREES)

    // The distance from the middle of the mark to the nearest point of the time written at [p].
    val mark = pointAt(LINE_RADIUS, group.angle)
    fun fromMark(p: Point) =
        hypot(max(abs(p.x - mark.x) - width / 2, 0f), max(abs(p.y - mark.y) - TIME_SIZE / 2, 0f))

    // Of two places that are equally near, the one that is first in the list comes first.
    fun List<Point>.nearestFirst() = map { it to fromMark(it) }.sortedBy { it.second }.map { it.first }

    // The places away from the user are first in each list.
    val awayFromUser = if (beforeUser) 1 else -1
    val along = buildList {
        for (direction in intArrayOf(awayFromUser, -awayFromUser)) {
            for (step in 1..TIME_ALONG_DEGREES) {
                val degrees = own + direction * step
                // Not into the stop's mark and the gap at the top, and not past the user.
                if (degrees < TOP_DEGREES || degrees > 360 - TOP_DEGREES || degrees < first || degrees > last) break
                add(pointAt(radiusAt(degrees), degrees))
            }
        }
    }
    val inward = buildList {
        var radius = radiusAt(group.angle)
        while (radius > TIME_INNER_RADIUS) {
            radius -= 2
            add(pointAt(radius, group.angle))
        }
    }
    (along.nearestFirst().firstOrNull(::clear) ?: inward.firstOrNull(::clear))
        ?.let { return TimeSpot(it.x, it.y, onCentre = false) }

    val stop = boundsOf(CENTRE, CENTRE - LINE_RADIUS, STOP_MARK_WIDTH, 2 * STOP_MARK_REACH + STOP_MARK_WIDTH)
    val anywhere = buildList {
        for (direction in intArrayOf(awayFromUser, -awayFromUser)) {
            var degrees = if (direction == awayFromUser) own else own + direction
            while (if (direction > 0) degrees <= last else degrees >= first) {
                var radius = radiusAt(degrees)
                while (degrees in first..last && radius > TIME_INNER_RADIUS) {
                    val place = pointAt(radius, degrees)
                    if (!touch(boundsOf(place.x, place.y, width, TIME_SIZE), stop)) add(place)
                    radius -= 2
                }
                degrees += direction
            }
        }
    }.nearestFirst()
    anywhere.firstOrNull(::clear)?.let { return TimeSpot(it.x, it.y, onCentre = false) }
    return anywhere.firstOrNull(::clearOfAllButTheCentre)?.let { TimeSpot(it.x, it.y, onCentre = true) }
}
