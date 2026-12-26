package com.bonsai.departsync.dial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.atan2

/**
 * The expected positions in the two "matches the design drawing" tests are
 * those of the design drawings of 2026-12-24, less the margin of 20 units
 * that the drawings have around the screen.  The drawings were made with
 * estimated text widths, and [ESTIMATE] is the same estimate.
 *
 * The departures' times are the exception.  The drawings give each one as the
 * time to the departure.  The expected places of the signed times are the
 * ones the layout gave when DialPictureTest's pictures were looked at.
 */
class DialLayoutTest {
    @Test
    fun trainsMatchTheDesignDrawing() {
        val shapes = layoutDial(TRAINS, ESTIMATE)

        assertEquals(
            listOf(
                Spot("16th Street", 200.0f, 168.2f),
                Spot("Mission", 200.0f, 192.2f),
                Spot("BART", 200.0f, 214.5f),
                // The user is 11:11 from the stop.  Two trains leave before that.
                Spot("${MINUS}1:16", 112.7f, 136.7f),
                Spot("${MINUS}2:58", 135.2f, 110.0f),
                Spot("+12:04", 128.0f, 293.0f),
                Spot("+14:38", 152.8f, 319.2f),
                Spot("+23:02", 250.8f, 316.0f),
                Spot("+32:04", 307.4f, 228.5f),
                Spot("+34:38", 310.8f, 199.1f),
                Spot("+43:02", 264.6f, 115.3f),
                Spot("11:11", 100.3f, 166.5f),
            ),
            shapes.labels().filter { it.text != "to" && it.text != "City" },
        )
        // "to" and the destination share the baseline of the last row.
        assertEquals(listOf(245.1f, 245.1f), shapes.labels().filter { it.text == "to" || it.text == "City" }.map { it.y })

        assertEquals(
            listOf(
                Spot("32.0", 69.6f, 87.8f),
                Spot("32.0", 51.8f, 112.7f),
                Spot("32.0", 88.3f, 330.8f),
                Spot("32.0", 127.0f, 355.8f),
                Spot("32.0", 273.5f, 355.5f),
                Spot("32.0", 369.1f, 231.3f),
                Spot("32.0", 371.4f, 185.3f),
                Spot("32.0", 297.9f, 58.6f),
                // The user's box.
                Spot("78.1", 100.3f, 157.9f),
            ),
            shapes.boxes(),
        )
        assertEquals(
            listOf(43.4f, 133.8f, 68.6f, 135.8f, 62.4f, 150.6f),
            shapes.filterIsInstance<Triangle>().single().run { listOf(x1, y1, x2, y2, x3, y3) }.map(::tenths),
        )
    }

    @Test
    fun busesMatchTheDesignDrawing() {
        val shapes = layoutDial(BUSES, ESTIMATE)

        assertEquals(
            listOf(
                Spot("Telegraph Av", 200.0f, 168.2f),
                Spot("& Claremont Av", 200.0f, 192.2f),
                Spot("bus", 200.0f, 214.5f),
                // A bus line's number is written in its square.
                Spot("12", 45.3f, 281.6f),
                Spot("12", 335.5f, 312.4f),
                Spot("12", 306.8f, 71.7f),
                // The user is 0:36 from the stop.
                Spot("+18:43", 104.1f, 255.2f),
                Spot("+38:04", 284.8f, 274.9f),
                Spot("+53:00", 269.4f, 121.0f),
                Spot("0:36", 191.6f, 75.9f),
            ),
            shapes.labels().filter { it.text != "to" && it.text != "City" },
        )
        assertEquals(
            listOf(
                Spot("32.0", 45.3f, 275.1f),
                Spot("32.0", 335.5f, 305.9f),
                Spot("32.0", 306.8f, 65.2f),
                Spot("64.4", 191.6f, 67.3f),
            ),
            shapes.boxes(),
        )
    }

    @Test
    fun aQuarterOfAnHourIsAtNineOClock() {
        val scene = TRAINS.copy(userSeconds = null, departures = listOf(Departure(Line(0xFFE53935), 15 * 60)))
        assertEquals(listOf(Spot("32.0", 28.0f, 200.0f)), layoutDial(scene, ESTIMATE).boxes())
    }

    @Test
    fun aWideLineNameWidensItsSquare() {
        val scene = BUSES.copy(departures = listOf(Departure(Line(0xFFBA68C8, "72M"), 20 * 60)))
        val square = layoutDial(scene, ESTIMATE).filterIsInstance<Box>().first()
        assertEquals(ESTIMATE.of("72M", 18f, true) + 8, square.width, 0.01f)
        assertEquals(32f, square.height, 0f)
    }

    @Test
    fun onlyDeparturesOnTheTimeLineAreDrawn() {
        val line = Line(0xFFE53935)
        val scene = TRAINS.copy(
            userSeconds = null,
            departures = listOf(-1, 0, DIAL_REACH_SECONDS, DIAL_REACH_SECONDS + 1).map { Departure(line, it) },
        )
        val shapes = layoutDial(scene, ESTIMATE)
        assertEquals(2, shapes.filterIsInstance<Box>().size)
        assertEquals(listOf("0:00", "57:00"), shapes.labels().map { it.text }.filter { ':' in it })
    }

    @Test
    fun withTheUsersMarkATimeIsCountedFromTheMomentTheUserReachesTheStop() {
        // The user at 5:00.  One train leaves a minute before, one at that moment, one 3:30 after.
        val scene = TRAINS.copy(
            userSeconds = 300,
            departures = listOf(Departure(RED, 240), Departure(RED, 300), Departure(RED, 510)),
        )
        // The last one is the user's own time.
        assertEquals(
            listOf("${MINUS}1:00", "+0:00", "+3:30", "5:00"),
            layoutDial(scene, ESTIMATE).labels().map { it.text }.filter { ':' in it },
        )
    }

    @Test
    fun withoutTheUsersTimeThereIsNoMarkAndEveryTimeIsTheOneToTheDeparture() {
        val shapes = layoutDial(TRAINS.copy(userSeconds = null), ESTIMATE)
        assertTrue(shapes.none { it is Triangle })
        assertEquals(TRAINS.departures.size, shapes.filterIsInstance<Box>().size)
        assertEquals(
            TRAINS.departures.map { minutesAndSeconds(it.seconds) }.toSet(),
            shapes.labels().map { it.text }.filter { ':' in it }.toSet(),
        )
    }

    @Test
    fun aUserBeyondTheTimeLineHasNoMark() {
        val shapes = layoutDial(TRAINS.copy(userSeconds = DIAL_REACH_SECONDS + 1), ESTIMATE)
        assertTrue(shapes.none { it is Triangle })
        // Without the mark the times are the ones to the departures.
        assertEquals(
            TRAINS.departures.map { minutesAndSeconds(it.seconds) }.toSet(),
            shapes.labels().map { it.text }.filter { ':' in it }.toSet(),
        )
    }

    @Test
    fun twoTimesOnOneRowAreKeptApart() {
        // Just inside their squares, these two times would touch at the bottom of the dial.
        val line = Line(0xFFE53935)
        val scene = TRAINS.copy(
            userSeconds = null,
            departures = listOf(Departure(line, 27 * 60 + 40), Departure(line, 32 * 60 + 13)),
        )
        val (left, right) = layoutDial(scene, ESTIMATE).filterIsInstance<Label>().filter { ':' in it.text }.sortedBy { it.x }
        assertTrue(abs(left.baseline - right.baseline) < 24f)
        val gap = right.x - ESTIMATE.of(right.text, 24f, false) / 2 - (left.x + ESTIMATE.of(left.text, 24f, false) / 2)
        assertTrue("the gap is $gap", gap >= 10f)
    }

    @Test
    fun aTimeBesideTheUsersMarkMovesAlongTheLineAwayFromTheUser() {
        // The user at 9:03, one train 50 seconds before and one 52 seconds after.
        val scene = TRAINS.copy(userSeconds = 543, departures = listOf(Departure(RED, 493), Departure(RED, 595)))
        val shapes = layoutDial(scene, ESTIMATE)
        val mark = shapes.filterIsInstance<Box>().single { it.colour == 0xFFFFFFFF }.bounds()
        val before = shapes.time("${MINUS}0:50")
        val after = shapes.time("+0:52")

        assertFalse(touch(before.bounds(), mark))
        assertFalse(touch(after.bounds(), mark))
        // The squares are at 310.7 and 300.5 degrees.  Toward the stop is clockwise.
        assertTrue("the time of the train before is at ${before.degrees()}", before.degrees() > 311.5f)
        assertTrue("the time of the train after is at ${after.degrees()}", after.degrees() < 299.5f)
    }

    @Test
    fun aTimeKeepsClearOfTheCentresRows() {
        // Just inside its square, the time of this bus would lie on the stop's second row.
        val scene = BUSES.copy(
            stop = listOf("Fruitvale Av", "& International Blvd"),
            userSeconds = null,
            departures = listOf(Departure(BUS, 13 * 60)),
        )
        val shapes = layoutDial(scene, ESTIMATE)
        val rows = shapes.filterIsInstance<Label>().filter { ':' !in it.text && it.text != "12" }
        assertEquals(5, rows.size)
        val time = shapes.time("13:00")
        assertTrue(rows.none { touch(time.bounds(), it.bounds()) })
        // It moved along the line, not off it.
        assertTrue("13:00 is at ${time.degrees()}", abs(time.degrees() - 282f) > 0.5f)
    }

    @Test
    fun aTimeKeepsClearOfTheOtherSquares() {
        // At the bottom of the dial the time of the first train would touch the square of the second.
        val scene = TRAINS.copy(userSeconds = null, departures = listOf(Departure(RED, 30 * 60), Departure(RED, 32 * 60)))
        val shapes = layoutDial(scene, ESTIMATE)
        val squares = shapes.filterIsInstance<Box>().map { it.bounds() }
        assertEquals(2, squares.size)
        assertTrue(touch(squares[1], Label(200f, 339f + 0.36f * 24f, "30:00", 24f, 0).bounds()))
        assertTrue(squares.none { touch(shapes.time("30:00").bounds(), it) })
        assertTrue(squares.none { touch(shapes.time("32:00").bounds(), it) })
    }

    @Test
    fun nearTheStopATimeMovesTowardTheCentreAndStaysOutOfTheStopsMark() {
        // The user at 2:30 and a train at 1:40.  The time would lie on the user's mark.
        val scene = TRAINS.copy(userSeconds = 150, departures = listOf(Departure(RED, 100)))
        val shapes = layoutDial(scene, ESTIMATE)
        val mark = shapes.filterIsInstance<Box>().single { it.colour == 0xFFFFFFFF }.bounds()
        val time = shapes.time("${MINUS}0:50")
        assertFalse(touch(time.bounds(), mark))
        // Still on the radius of its square, which is at 350 degrees.
        assertEquals(350f, time.degrees(), 0.5f)
    }

    @Test
    fun oldDeparturesAreOutlinesWithGreyTimes() {
        val live = layoutDial(BUSES, ESTIMATE)
        val old = layoutDial(BUSES.copy(old = true), ESTIMATE)

        // The same places.
        assertEquals(live.labels(), old.labels())
        assertEquals(live.boxes(), old.boxes())

        val squares = old.filterIsInstance<Box>().filter { it.colour == 0xFF90CAF9 }
        assertEquals(3, squares.size)
        assertTrue(squares.all { it.outline == 3f })
        assertTrue(live.filterIsInstance<Box>().all { it.outline == 0f })
        // The line's number is in the line's colour, the times are grey, the user's mark is as before.
        assertTrue(old.filterIsInstance<Label>().filter { it.text == "12" }.all { it.colour == 0xFF90CAF9 })
        val times = old.filterIsInstance<Label>().filter { it.text.startsWith("+") }
        assertEquals(3, times.size)
        assertTrue(times.all { it.colour == 0xFFBDBDBD })
        assertEquals(0xFF000000, old.filterIsInstance<Label>().single { it.text == "0:36" }.colour)
    }

    @Test
    fun aRoughTimeOutlinesTheUsersBox() {
        fun List<Shape>.usersBox() = filterIsInstance<Box>().single { it.height == 30f }

        val live = layoutDial(TRAINS, ESTIMATE)
        assertEquals(0f, live.usersBox().outline)
        assertEquals(0xFF000000, live.time("11:11").colour)

        val rough = layoutDial(TRAINS.copy(userRough = true), ESTIMATE)
        assertEquals(3f, rough.usersBox().outline)
        assertEquals(0xFFFFFFFF, rough.time("11:11").colour)
        // The box and the times are where they were.
        assertEquals(live.boxes(), rough.boxes())
        assertEquals(live.labels(), rough.labels())
    }

    @Test
    fun aNoticeIsTheLastRowOfTheCentre() {
        val shapes = layoutDial(TRAINS.copy(notice = "offline"), ESTIMATE)
        // Five rows of 20, 20, 18, 28 and 18 units, 4 units apart, centred on the dial.
        assertEquals(
            listOf(
                Spot("16th Street", 200.0f, 157.2f),
                Spot("Mission", 200.0f, 181.2f),
                Spot("BART", 200.0f, 203.5f),
                Spot("offline", 200.0f, 257.5f),
            ),
            shapes.labels().filter { it.x == 200.0f },
        )
        assertEquals(0xFFBDBDBD, shapes.filterIsInstance<Label>().single { it.text == "offline" }.colour)
    }

    @Test
    fun timesAreWrittenAsMinutesAndSeconds() {
        assertEquals("0:00", minutesAndSeconds(0))
        assertEquals("0:36", minutesAndSeconds(36))
        assertEquals("9:05", minutesAndSeconds(545))
        assertEquals("57:00", minutesAndSeconds(3420))
    }

    @Test
    fun aTimeCountedFromTheUserHasASign() {
        assertEquals("+0:00", signedMinutesAndSeconds(0))
        assertEquals("+0:07", signedMinutesAndSeconds(7))
        assertEquals("+12:04", signedMinutesAndSeconds(724))
        assertEquals("${MINUS}0:50", signedMinutesAndSeconds(-50))
        assertEquals("${MINUS}2:58", signedMinutesAndSeconds(-178))
    }
}

private val RED = Line(0xFFE53935)
private val BUS = Line(0xFF90CAF9, "12")

/** The minus sign of a departure that leaves before the user reaches the stop. */
private const val MINUS = '\u2212'

private class Bounds(val left: Float, val top: Float, val right: Float, val bottom: Float)

private fun Box.bounds() = Bounds(x - width / 2, y - height / 2, x + width / 2, y + height / 2)

/** The box of a text, with the widths that the design drawings were made with. */
private fun Label.bounds(): Bounds {
    val width = ESTIMATE.of(text, size, bold)
    val y = baseline - 0.36f * size
    return Bounds(x - width / 2, y - size / 2, x + width / 2, y + size / 2)
}

/** Whether two boxes are closer than 2 units. */
private fun touch(a: Bounds, b: Bounds) =
    a.left < b.right + 2 && b.left < a.right + 2 && a.top < b.bottom + 2 && b.top < a.bottom + 2

private fun List<Shape>.time(text: String) = filterIsInstance<Label>().single { it.text == text }

/** The clockwise angle from the top of the dial to the text's centre, in degrees. */
private fun Label.degrees(): Float {
    val degrees = Math.toDegrees(atan2((x - 200f).toDouble(), (200f - (baseline - 0.36f * size)).toDouble())).toFloat()
    return (degrees + 360f) % 360f
}

/** A text or a box width, with the position it is centred on, rounded to tenths of a unit. */
private data class Spot(val text: String, val x: Float, val y: Float)

private fun tenths(value: Float) = Math.round(value * 10) / 10f

private fun List<Shape>.labels() = filterIsInstance<Label>().map { Spot(it.text, tenths(it.x), tenths(it.baseline)) }

private fun List<Shape>.boxes() = filterIsInstance<Box>().map { Spot(tenths(it.width).toString(), tenths(it.x), tenths(it.y)) }

/** The text widths that the design drawings were made with. */
private val ESTIMATE = TextWidth { text, size, bold ->
    val timeOrLineName = text.any(Char::isDigit) && text.none { it.isLowerCase() || it == ' ' }
    if (timeOrLineName) {
        text.sumOf {
            when {
                it == ':' -> if (bold) 0.30 else 0.27
                it.isDigit() -> 0.572
                // A sign is taken to be as wide as a digit.
                it == '+' || it == MINUS -> 0.572
                else -> 0.93
            }
        }.toFloat() * size
    } else {
        0.56f * text.length * size
    }
}
