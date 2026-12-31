package com.bonsai.departsync.dial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.random.Random

/**
 * The expected positions in the two "matches the design drawing" tests are
 * those of the design drawings of 2026-12-24, less the margin of 20 units
 * that the drawings have around the screen.  The drawings were made with
 * estimated text widths, and [ESTIMATE] is the same estimate.
 *
 * The departures' marks and times are the exception.  The drawings have a
 * square for each departure, and a time beside each one.  The expected marks
 * and times are the ones the layout gave when DialPictureTest's pictures were
 * looked at.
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
                // The user is 11:11 from the stop.  The time of the first train
                // after that is placed first.  Two trains leave before that.
                // Their marks overlap, so they have one time.
                Spot("+12:04", 123.7f, 298.0f),
                Spot("${MINUS}2:58", 115.5f, 122.1f),
                Spot("+14:38", 172.5f, 337.1f),
                Spot("+23:02", 258.1f, 316.6f),
                Spot("+32:04", 310.0f, 229.0f),
                Spot("+34:38", 312.1f, 199.0f),
                Spot("+43:02", 268.2f, 110.2f),
                Spot("11:11", 102.1f, 179.3f),
            ),
            shapes.labels().filter { it.text != "to" && it.text != "City" },
        )
        // "to" and the destination share the baseline of the last row.
        assertEquals(listOf(245.1f, 245.1f), shapes.labels().filter { it.text == "to" || it.text == "City" }.map { it.y })

        // Each train's mark is 32 units of the line, which is 10.7 degrees,
        // around the train's place.  The marks of the first two would overlap
        // from 305.4 to 305.8 degrees.  They meet in the middle of that, with
        // 2 units between them.
        assertEquals(
            listOf(
                Stretch(305.9f, 316.0f),
                Stretch(295.2f, 305.3f),
                Stretch(215.2f, 225.8f),
                Stretch(199.8f, 210.4f),
                Stretch(149.4f, 160.0f),
                Stretch(95.2f, 105.8f),
                Stretch(79.8f, 90.4f),
                Stretch(29.4f, 40.0f),
            ),
            shapes.stretches(),
        )
        assertEquals(listOf(Spot("72.1", 102.1f, 158.6f)), shapes.boxes())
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
                // A bus line's number is written in its mark.
                Spot("12", 45.3f, 281.6f),
                Spot("12", 335.5f, 312.4f),
                Spot("12", 306.8f, 71.7f),
                // The user is 0:36 from the stop.
                Spot("+18:43", 99.4f, 257.5f),
                Spot("+38:04", 289.8f, 278.8f),
                Spot("+53:00", 273.5f, 116.0f),
                Spot("0:36", 192.4f, 99.7f),
            ),
            shapes.labels().filter { it.text != "to" && it.text != "City" },
        )
        // The last one is where the line runs at a slant.  The name needs a
        // third of a unit more than the 32 there.
        assertEquals(
            listOf(Stretch(238.8f, 249.4f), Stretch(122.7f, 133.3f), Stretch(33.0f, 43.8f)),
            shapes.stretches(),
        )
        assertEquals(listOf(Spot("58.4", 192.4f, 79.0f)), shapes.boxes())
    }

    @Test
    fun aQuarterOfAnHourIsAtNineOClock() {
        val scene = TRAINS.copy(userSeconds = null, departures = listOf(Departure(RED, 15 * 60)))
        val piece = layoutDial(scene, ESTIMATE).pieces().single()
        // 32 units along the line and 32 across it, with the line in its middle.
        assertEquals(270f, piece.startDegrees + piece.sweepDegrees / 2, 0.01f)
        assertEquals(32f, piece.length(), 0.01f)
        assertEquals(32f, piece.height, 0f)
        assertEquals(172f, piece.radius, 0f)
        assertEquals(6f, piece.corner, 0f)
        assertEquals(RED.colour, piece.colour)
    }

    @Test
    fun aMarkHasTheRoomForItsLinesName() {
        // The name is upright and the mark turns with the line.  "72M" is 37.3
        // units wide and 13 high, and it keeps 4 units from the mark's edges.
        fun markAt(minutes: Int): Pair<RingPiece, Clearance> {
            val scene = BUSES.copy(departures = listOf(Departure(Line(0xFFBA68C8, "72M"), minutes * 60)))
            val shapes = layoutDial(scene, ESTIMATE)
            val piece = shapes.pieces().single()
            return piece to clearance(shapes.filterIsInstance<Label>().single { it.text == "72M" }, piece)
        }

        // At the bottom of the dial the name lies along the line.  The mark is
        // as much longer as the name needs, and no higher than without a name.
        val (bottom, atTheBottom) = markAt(30)
        assertTrue("${bottom.length()} units long", bottom.length() > 37.3f + 8)
        assertEquals(4f, atTheBottom.fromTheSides, 0.01f)
        assertEquals(32f, bottom.height, 0f)
        // At 9 o'clock it lies across the line.
        val (side, atTheSide) = markAt(15)
        assertEquals(32f, side.length(), 0.01f)
        assertTrue("${side.height} units high", side.height > 37.3f + 8)
        assertEquals(4f, atTheSide.fromTheEdges, 0.01f)
        // Between the two it needs some of both.
        val (between, inBetween) = markAt(22)
        assertTrue("${between.length()} units long", between.length() > 32f && between.length() < bottom.length())
        assertTrue("${between.height} units high", between.height > 32f && between.height < side.height)
        assertEquals(4f, inBetween.fromTheSides, 0.01f)
        assertEquals(4f, inBetween.fromTheEdges, 0.01f)

        // A name of two digits has the room in a mark of 32 units, or of a
        // third of a unit more where the line runs at a slant.
        for (minutes in 1..56) {
            val shapes = layoutDial(BUSES.copy(departures = listOf(Departure(BUS, minutes * 60))), ESTIMATE)
            val piece = shapes.pieces().single()
            assertTrue("${piece.length()} units long at $minutes minutes", piece.length() > 31.99f && piece.length() < 32.4f)
            assertTrue("${piece.height} units high at $minutes minutes", piece.height >= 32f && piece.height < 32.4f)
            val room = clearance(shapes.filterIsInstance<Label>().single { it.text == "12" }, piece)
            assertTrue(room.fromTheSides >= 4f - 0.01f && room.fromTheEdges >= 4f - 0.01f)
        }
    }

    @Test
    fun twoDeparturesAtOneTimeHaveHalfTheMarkEach() {
        // The yellow train is given first.  At one time the order is that of
        // the lines' names, and then of the colours.
        val scene = TRAINS.copy(userSeconds = null, departures = listOf(Departure(YELLOW, 20 * 60), Departure(RED, 20 * 60)))
        val shapes = layoutDial(scene, ESTIMATE)
        val (first, second) = shapes.pieces()

        // 20 minutes is at 240 degrees.  The first one has the half toward the
        // stop, which is the clockwise one.  Each mark ends 1 unit before the
        // border between the two.
        assertEquals(RED.colour, first.colour)
        assertEquals(YELLOW.colour, second.colour)
        assertEquals(240f + UNIT, first.startDegrees, 0.01f)
        assertEquals(240f + 16 * UNIT, first.startDegrees + first.sweepDegrees, 0.01f)
        assertEquals(240f - 16 * UNIT, second.startDegrees, 0.01f)
        assertEquals(240f - UNIT, second.startDegrees + second.sweepDegrees, 0.01f)

        // One time for the two.
        assertEquals(listOf("20:00"), shapes.times())
    }

    @Test
    fun atOneTimeTheOrderIsThatOfTheLinesNames() {
        val lines = listOf(Line(0xFF66BB6A, "72"), Line(0xFFBA68C8, "72M"), Line(0xFF90CAF9, "12"))
        val scene = BUSES.copy(departures = lines.map { Departure(it, 20 * 60) })
        val pieces = layoutDial(scene, ESTIMATE).pieces()
        assertEquals(listOf(0xFF90CAF9, 0xFF66BB6A, 0xFFBA68C8), pieces.sortedByDescending { it.startDegrees }.map { it.colour })
    }

    @Test
    fun threeDeparturesAtOneTimeHaveAThirdOfTheMarkEach() {
        val scene = TRAINS.copy(userSeconds = null, departures = listOf(RED, YELLOW, ORANGE).map { Departure(it, 30 * 60) })
        val shapes = layoutDial(scene, ESTIMATE)
        val pieces = shapes.pieces().sortedBy { it.startDegrees }

        // The three have the 32 units around 180 degrees.
        val third = 32f / 3
        assertEquals(180f - 16 * UNIT, pieces[0].startDegrees, 0.01f)
        assertEquals(third - 1, pieces[0].length(), 0.01f)
        assertEquals(third - 2, pieces[1].length(), 0.01f)
        assertEquals(180f, pieces[1].startDegrees + pieces[1].sweepDegrees / 2, 0.01f)
        assertEquals(third - 1, pieces[2].length(), 0.01f)
        assertEquals(180f + 16 * UNIT, pieces[2].startDegrees + pieces[2].sweepDegrees, 0.01f)
        assertEquals(listOf("30:00"), shapes.times())
        // A corner's radius is at most half the mark's length.
        // A corner's radius is at most half the mark's length at its inner
        // edge, which is 156 units from the centre where the line is 172.
        listOf(third - 1, third - 2, third - 1).forEachIndexed { k, length ->
            assertEquals(length / 2 * 156 / (172 - length / 2), pieces[k].corner, 0.01f)
        }
    }

    @Test
    fun fourDeparturesAtOneTimeMakeTheMarkAThirdLonger() {
        val lines = listOf(RED, YELLOW, ORANGE, Line(0xFF43A047))
        val scene = TRAINS.copy(userSeconds = null, departures = lines.map { Departure(it, 30 * 60) })
        val pieces = layoutDial(scene, ESTIMATE).pieces().sortedBy { it.startDegrees }

        // Each one keeps a third of 32 units, so the four take four thirds.
        val third = 32f / 3
        assertEquals(180f - 2 * third * UNIT, pieces.first().startDegrees, 0.01f)
        assertEquals(180f + 2 * third * UNIT, pieces.last().startDegrees + pieces.last().sweepDegrees, 0.01f)
        listOf(third - 1, third - 2, third - 2, third - 1).forEachIndexed { k, length ->
            assertEquals(length, pieces[k].length(), 0.01f)
        }
    }

    @Test
    fun onlyDeparturesOnTheTimeLineAreDrawn() {
        val line = Line(0xFFE53935)
        val scene = TRAINS.copy(
            userSeconds = null,
            departures = listOf(-1, 0, DIAL_REACH_SECONDS, DIAL_REACH_SECONDS + 1).map { Departure(line, it) },
        )
        val shapes = layoutDial(scene, ESTIMATE)
        assertEquals(2, shapes.pieces().size)
        assertEquals(listOf("0:00", "57:00"), shapes.times())
    }

    @Test
    fun withTheUsersMarkATimeIsCountedFromTheMomentTheUserReachesTheStop() {
        // The user at 5:00.  One train leaves two minutes before, one at that moment, one 3:30 after.
        val scene = TRAINS.copy(
            userSeconds = 300,
            departures = listOf(Departure(RED, 180), Departure(RED, 300), Departure(RED, 510)),
        )
        // The first one is that of the first train after the user, which is
        // placed first.  The last one is the user's own time.
        assertEquals(listOf("+0:00", "${MINUS}2:00", "+3:30", "5:00"), layoutDial(scene, ESTIMATE).times())
    }

    @Test
    fun withoutTheUsersTimeThereIsNoMarkAndEveryTimeIsTheOneToTheDeparture() {
        val shapes = layoutDial(TRAINS.copy(userSeconds = null), ESTIMATE)
        assertTrue(shapes.none { it is Triangle })
        assertTrue(shapes.none { it is Box })
        assertEquals(TRAINS.departures.size, shapes.pieces().size)
        assertEquals(TIMES_OF_THE_TRAINS, shapes.times().toSet())
    }

    @Test
    fun aUserBeyondTheTimeLineHasNoMark() {
        val shapes = layoutDial(TRAINS.copy(userSeconds = DIAL_REACH_SECONDS + 1), ESTIMATE)
        assertTrue(shapes.none { it is Triangle })
        // Without the mark the times are the ones to the departures.
        assertEquals(TIMES_OF_THE_TRAINS, shapes.times().toSet())
    }

    @Test
    fun twoTimesOnOneRowAreKeptApart() {
        // Just inside their marks, these two times would touch at the bottom of the dial.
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
        // The user at 9:03, one train a minute before and one a minute after.
        val scene = TRAINS.copy(userSeconds = 543, departures = listOf(Departure(RED, 483), Departure(RED, 603)))
        val shapes = layoutDial(scene, ESTIMATE)
        val mark = shapes.filterIsInstance<Box>().single().bounds()
        val before = shapes.time("${MINUS}1:00")
        val after = shapes.time("+1:00")

        assertFalse(touch(before.bounds(), mark))
        assertFalse(touch(after.bounds(), mark))
        // The trains are at 311.7 and 299.7 degrees.  Toward the stop is clockwise.
        assertTrue("the time of the train before is at ${before.degrees()}", before.degrees() > 312.5f)
        assertTrue("the time of the train after is at ${after.degrees()}", after.degrees() < 298.7f)
    }

    @Test
    fun aTimeKeepsClearOfTheCentresRows() {
        // Just inside its mark, the time of this bus would lie on the stop's second row.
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
        // It moved along the line, not off it: clockwise, where the free
        // place is nearer to its mark than the one on the other side.
        assertTrue("13:00 is at ${time.degrees()}", time.degrees() > 282.5f)
    }

    @Test
    fun aTimeKeepsClearOfTheOtherMarks() {
        // At the bottom of the dial a corner of the first train's time would
        // touch the mark of the second: on the right side of the dial when
        // the second leaves 2:30 later, and on the left side when 2:30 earlier.
        for (other in listOf(32 * 60 + 30, 27 * 60 + 30)) {
            val scene = TRAINS.copy(userSeconds = null, departures = listOf(Departure(RED, 30 * 60), Departure(YELLOW, other)))
            val shapes = layoutDial(scene, ESTIMATE)
            val pieces = shapes.pieces()
            assertEquals(2, pieces.size)
            val othersMark = pieces.single { it.colour == YELLOW.colour }
            assertTrue(touch(Label(200f, 339f + 0.36f * 24f, "30:00", 24f, 0).bounds(), othersMark))
            assertFalse(touch(shapes.time("30:00").bounds(), othersMark))
            assertTrue(pieces.none { touch(shapes.time(minutesAndSeconds(other)).bounds(), it) })
        }
    }

    @Test
    fun aTimeKeepsClearOfAMarkOnTheLeftHalfOfTheDial() {
        // The user at 35:00, trains at 30:00 and 27:30.  The time of the train
        // at 30:00 is placed first, so no other time is there to move it.
        // Just inside its mark, at the bottom of the dial, a corner of it
        // would touch the other train's mark, which is on the left half.
        val scene = TRAINS.copy(
            userSeconds = 35 * 60,
            departures = listOf(Departure(RED, 30 * 60), Departure(YELLOW, 27 * 60 + 30)),
        )
        val shapes = layoutDial(scene, ESTIMATE)
        val othersMark = shapes.pieces().single { it.colour == YELLOW.colour }
        assertTrue(touch(Label(200f, 339f + 0.36f * 24f, "${MINUS}5:00", 24f, 0).bounds(), othersMark))
        assertFalse(touch(shapes.time("${MINUS}5:00").bounds(), othersMark))
    }

    @Test
    fun aTimeWithoutAPlaceNearItsMarkStandsFurtherAway() {
        // The user at 3:30, one train at 2:30 and one at 0:30.  The user's
        // box takes the place at both marks, and this near to the stop a time
        // does not move along the line.  Between the user's box and the
        // centre's rows is room for one time, and the time of the train at
        // 2:30 is placed first.  The other one stands in the gap after the
        // top, clear of the stop's mark.
        val scene = TRAINS.copy(userSeconds = 210, departures = listOf(Departure(RED, 30), Departure(YELLOW, 150)))
        val shapes = layoutDial(scene, ESTIMATE)
        assertEquals(listOf("${MINUS}1:00", "${MINUS}3:00", "3:30"), shapes.times())
        val usersBox = shapes.usersBox().bounds()
        val first = shapes.time("${MINUS}1:00")
        val second = shapes.time("${MINUS}3:00")
        assertTrue(first.bounds().top > usersBox.bottom)
        assertTrue("the second time is at ${second.degrees()}", second.degrees() in 0f..18f)
        assertTrue(second.bounds().left > usersBox.right)
        // The stop's mark ends 21 units inside the time line.
        assertTrue(second.bounds().top > 200f - 172f + 21f + 2f)
    }

    @Test
    fun aTimeWithNoFreePlaceLiesOnTheCentresRowsOnABlackGround() {
        // The user at 1:25.  The trains from 2:30 to 5:40 are one group.  Its
        // time is placed first and takes the room between the user's box and
        // the centre's rows.  The train at 0:10 leaves before the user is at
        // the stop, and its side of the user has no other free place.
        val scene = TRAINS.copy(
            userSeconds = 85,
            departures = listOf(Departure(RED, 10), Departure(YELLOW, 150), Departure(RED, 230), Departure(YELLOW, 330), Departure(YELLOW, 340)),
        )
        val shapes = layoutDial(scene, ESTIMATE)
        assertEquals(listOf("+1:05", "${MINUS}1:15", "1:25"), shapes.times())
        val time = shapes.time("${MINUS}1:15")
        val row = shapes.filterIsInstance<Label>().single { it.text == "16th Street" }
        assertTrue(touch(time.bounds(), row.bounds()))
        assertFalse(touch(time.bounds(), shapes.usersBox().bounds()))
        // The ground is drawn after the row and before the time.
        val ground = shapes.filterIsInstance<Box>().single { it.colour == 0xFF000000 }
        assertEquals(listOf(time.x, time.baseline - 0.36f * 24f, 24f), listOf(ground.x, ground.y, ground.height))
        assertTrue(ground.width > ESTIMATE.of(time.text, 24f, false))
        assertTrue(shapes.indexOf(row) < shapes.indexOf(ground) && shapes.indexOf(ground) < shapes.indexOf(time))
        // The other time has no ground.
        assertEquals(1, shapes.filterIsInstance<Box>().count { it.colour == 0xFF000000 })
    }

    @Test
    fun theTimeOfTheFirstDepartureAfterTheUserIsPlacedFirst() {
        // The user at 3:30, one train at 2:00 and one at 4:00.  Between the
        // user's box and the centre's rows is room for one time.  The one that
        // stands there is that of the train the user can reach, and the other
        // one stands further from its mark, in the gap after the top.
        val scene = TRAINS.copy(userSeconds = 210, departures = listOf(Departure(RED, 120), Departure(YELLOW, 240)))
        val shapes = layoutDial(scene, ESTIMATE)
        assertEquals(listOf("+0:30", "${MINUS}1:30", "3:30"), shapes.times())
        assertTrue(shapes.time("+0:30").bounds().top > shapes.usersBox().bounds().bottom)
        assertTrue(shapes.time("${MINUS}1:30").degrees() in 0f..18f)
        assertEquals(2, shapes.pieces().size)
    }

    @Test
    fun aTimeOfAnyDeparturesKeepsClearOfTheOtherTexts() {
        val lines = listOf(RED, YELLOW, ORANGE, BUS, Line(0xFFBA68C8, "72M"))
        val random = Random(20261230)
        var few = 0
        var all = 0
        repeat(2000) {
            // Up to 12 departures in a stretch of 1 to 57 minutes.  One scene in five has no user's mark.
            val stretch = random.nextInt(60, DIAL_REACH_SECONDS + 1)
            val departures = List(random.nextInt(1, 13)) { Departure(lines.random(random), random.nextInt(0, stretch) / 10 * 10) }
            val user = if (random.nextInt(5) == 0) null else random.nextInt(0, DIAL_REACH_SECONDS + 1)
            // Every other scene has the agency's logo, as wide as it is high or up to five times as wide.
            val logoAspect = if (it % 2 == 0) null else 1 + 4 * random.nextFloat()
            val shapes = layoutDial(TRAINS.copy(userSeconds = user, departures = departures), ESTIMATE, logoAspect)

            // The layout keeps 2 units between a time and another text, and
            // 10 units between two times side by side.  A tenth of a unit
            // less is asked for here, for the rounding.
            val texts = shapes.filterIsInstance<Label>().filter { !it.bold }
            val times = texts.filter { ':' in it.text }
            val rows = texts.filter { ':' !in it.text }.map { it.bounds() }
            // The logo stands in place of the row with the kind of transit.
            assertEquals(if (logoAspect == null) 5 else 4, rows.size)
            // The user's box, and with the logo its plate.  The black boxes
            // are the grounds of the times that lie on the centre's rows.
            val (grounds, boxes) = shapes.filterIsInstance<Box>().partition { it.colour == 0xFF000000 }
            assertEquals(listOfNotNull(user, logoAspect).size, boxes.size)
            val usersBox = boxes.singleOrNull { it.height == 54f }?.bounds()
            val centre = rows + boxes.filter { it.height == 34f }.map { it.bounds() }
            for (time in times) {
                val bounds = time.bounds()
                assertTrue(usersBox == null || !touch(bounds, usersBox, 1.9f, 1.9f))
                assertTrue(times.none { it !== time && touch(bounds, it.bounds(), 9.9f, 1.9f) })
                if (centre.any { touch(bounds, it, 1.9f, 1.9f) }) {
                    assertTrue(grounds.any { it.x == time.x && abs(it.y - (bounds.top + bounds.bottom) / 2) < 0.01f })
                }
                // A time does not pass the user.  The angles count on past
                // the top, into the gap.
                if (user != null) {
                    val usersDegrees = 360f - user / 10f
                    val degrees = time.degrees()
                    if (time.text.startsWith(MINUS)) {
                        assertTrue("$degrees, $usersDegrees", (if (degrees < 18f) degrees + 360f else degrees) > usersDegrees - 0.01f)
                    } else {
                        assertTrue("$degrees, $usersDegrees", degrees < usersDegrees + 0.01f)
                    }
                }
            }
            // Every departure has its mark, and every group has its time.
            val pieces = shapes.pieces().sortedByDescending { it.startDegrees }
            assertEquals(departures.size, pieces.size)
            val groups = 1 + pieces.zipWithNext().count { (nearer, further) ->
                (nearer.startDegrees - (further.startDegrees + further.sweepDegrees)) / UNIT > 2.01f
            }
            assertEquals(groups, times.size)
            few += grounds.size
            all += times.size
        }
        // Of the 7067 times, 3 lie on the centre's rows.
        assertTrue("$few of $all", few * 1000 < all)
    }

    @Test
    fun aTimeIsWrittenInsideAMarkThatIsHigherForItsName() {
        // At 9 o'clock the mark of the 72M is 45.6 units high.  The time is 5
        // units inside the mark's inner edge.
        val scene = TRAINS.copy(userSeconds = null, departures = listOf(Departure(Line(0xFFBA68C8, "72M"), 15 * 60)))
        val shapes = layoutDial(scene, ESTIMATE)
        val piece = shapes.pieces().single()
        assertTrue(piece.height > 45f)
        assertEquals(200f - (172f - piece.height / 2) + 5, shapes.time("15:00").bounds().left, 0.01f)
    }

    @Test
    fun nearTheStopATimeMovesTowardTheCentreAndStaysOutOfTheStopsMark() {
        // The user at 2:30 and a train at 1:40.  The time would lie on the user's mark.
        val scene = TRAINS.copy(userSeconds = 150, departures = listOf(Departure(RED, 100)))
        val shapes = layoutDial(scene, ESTIMATE)
        val mark = shapes.filterIsInstance<Box>().single().bounds()
        val time = shapes.time("${MINUS}0:50")
        assertFalse(touch(time.bounds(), mark))
        // Still on the radius of its train, which is at 350 degrees.
        assertEquals(350f, time.degrees(), 0.5f)
    }

    @Test
    fun oldDeparturesAreOutlinesWithGreyTimes() {
        val live = layoutDial(BUSES, ESTIMATE)
        val old = layoutDial(BUSES.copy(old = true), ESTIMATE)

        // The same places.
        assertEquals(live.labels(), old.labels())
        assertEquals(live.boxes(), old.boxes())
        assertEquals(live.pieces(), old.pieces().map { it.copy(outline = 0f) })

        val marks = old.pieces()
        assertEquals(3, marks.size)
        assertTrue(marks.all { it.colour == 0xFF90CAF9 && it.outline == 3f })
        assertTrue(live.filterIsInstance<Box>().all { it.outline == 0f })
        // The line's number is in the line's colour, the times are grey, the user's mark is as before.
        assertTrue(old.filterIsInstance<Label>().filter { it.text == "12" }.all { it.colour == 0xFF90CAF9 })
        val times = old.filterIsInstance<Label>().filter { it.text.startsWith("+") }
        assertEquals(3, times.size)
        assertTrue(times.all { it.colour == 0xFFBDBDBD })
        assertEquals(0xFF000000, old.filterIsInstance<Label>().single { it.text == "0:36" }.colour)
    }

    @Test
    fun aLinesNameIsWhiteOnADarkColourAndBlackOnALightOne() {
        fun nameOn(colour: Long, old: Boolean = false): Label {
            val scene = BUSES.copy(departures = listOf(Departure(Line(colour, "72M"), 20 * 60)), old = old)
            return layoutDial(scene, ESTIMATE).filterIsInstance<Label>().single { it.text == "72M" }
        }

        assertEquals(0xFFFFFFFF, nameOn(0xFF6A1B9A).colour)
        assertEquals(0xFF000000, nameOn(0xFFBA68C8).colour)
        // An old mark is an outline on black, and its name has the line's colour.
        assertEquals(0xFF6A1B9A, nameOn(0xFF6A1B9A, old = true).colour)
    }

    @Test
    fun theUsersBoxHasTheWalkingFigureAboveTheTime() {
        val shapes = layoutDial(TRAINS, ESTIMATE)
        val box = shapes.usersBox()
        val figure = shapes.filterIsInstance<WalkingFigure>().single()
        val time = shapes.time("11:11")

        // The box is 54 units high and 10 units wider than the time.
        assertEquals(54f, box.height)
        assertEquals(ESTIMATE.of("11:11", 24f, true) + 10f, box.width, 0.01f)
        // The figure is 24 units high.  It stands in the middle, 5 units under the box's upper edge.
        assertEquals(listOf(box.x, 24f), listOf(figure.x, figure.height))
        assertEquals(box.y - 27f + 5f + 12f, figure.y, 0.01f)
        // The middle of the time is 15 units above the lower edge.
        assertEquals(box.x, time.x)
        assertEquals(box.y + 27f - 15f, time.baseline - 0.36f * 24f, 0.01f)

        // Without the user's box there is no figure.
        assertTrue(layoutDial(TRAINS.copy(userSeconds = null), ESTIMATE).none { it is WalkingFigure })
    }

    @Test
    fun aRoughTimeOutlinesTheUsersBox() {
        fun List<Shape>.figure() = filterIsInstance<WalkingFigure>().single()

        val live = layoutDial(TRAINS, ESTIMATE)
        assertEquals(0f, live.usersBox().outline)
        assertEquals(0xFF000000, live.time("11:11").colour)
        assertEquals(0xFF000000, live.figure().colour)

        val rough = layoutDial(TRAINS.copy(userRough = true), ESTIMATE)
        assertEquals(3f, rough.usersBox().outline)
        assertEquals(0xFFFFFFFF, rough.time("11:11").colour)
        assertEquals(0xFFFFFFFF, rough.figure().colour)
        assertEquals(live.figure().copy(colour = 0xFFFFFFFF), rough.figure())
        // The box and the times are where they were.
        assertEquals(live.boxes(), rough.boxes())
        assertEquals(live.labels(), rough.labels())
    }

    @Test
    fun marksThatOverlapInPartMeetInTheMiddleOfTheOverlap() {
        // A minute apart.  Each mark alone is 32 units long, and a minute is 18 units.
        val scene = TRAINS.copy(userSeconds = null, departures = listOf(Departure(RED, 20 * 60), Departure(YELLOW, 21 * 60)))
        val shapes = layoutDial(scene, ESTIMATE)
        val (first, second) = shapes.pieces()

        // The first mark begins where it would alone, and the second ends
        // where it would alone.  The border is at 20:30, which is 237 degrees.
        assertEquals(240f + 16 * UNIT, first.startDegrees + first.sweepDegrees, 0.01f)
        assertEquals(237f + UNIT, first.startDegrees, 0.01f)
        assertEquals(237f - UNIT, second.startDegrees + second.sweepDegrees, 0.01f)
        assertEquals(234f - 16 * UNIT, second.startDegrees, 0.01f)

        // The time is that of the first one, and it is written at its place.
        assertEquals(listOf("20:00"), shapes.times())
        assertEquals(240f, shapes.time("20:00").degrees(), 0.5f)
    }

    @Test
    fun aDepartureBetweenTwoOthersKeepsAThirdOfAMark() {
        // Three trains 10 seconds apart, which is 3 units.  The borders in the
        // middles of the overlaps would leave the second one 3 units.
        val scene = TRAINS.copy(
            userSeconds = null,
            departures = listOf(Departure(RED, 30 * 60 - 10), Departure(YELLOW, 30 * 60), Departure(ORANGE, 30 * 60 + 10)),
        )
        val pieces = layoutDial(scene, ESTIMATE).pieces()
        assertEquals(listOf(RED.colour, YELLOW.colour, ORANGE.colour), pieces.map { it.colour })

        // It has a third of 32 units around its own place, less a unit at each
        // border.  The group is as long as before: 32 units and the 6 between
        // the first and the last.
        val third = 32f / 3
        assertEquals(third - 2, pieces[1].length(), 0.01f)
        assertEquals(180f, pieces[1].startDegrees + pieces[1].sweepDegrees / 2, 0.01f)
        assertEquals(180f + 19 * UNIT, pieces[0].startDegrees + pieces[0].sweepDegrees, 0.02f)
        assertEquals(180f - 19 * UNIT, pieces[2].startDegrees, 0.02f)
    }

    @Test
    fun aGroupCoversTheWholeStretchOfItsMarks() {
        // At the bottom of the dial the mark of the 72M is 47 units long, and
        // a train's is 32.  Five seconds apart, the longer mark reaches
        // further at both ends, whichever of the two leaves first.
        val bus = Line(0xFFBA68C8, "72M")
        fun piecesOf(vararg departures: Departure) =
            layoutDial(TRAINS.copy(userSeconds = null, departures = departures.toList()), ESTIMATE).pieces()

        // The train leaves first.  The group begins where the bus's mark begins.
        val busSecond = piecesOf(Departure(bus, 1805)).single()
        val (train, itsBus) = piecesOf(Departure(RED, 1800), Departure(bus, 1805))
        assertEquals(RED.colour, train.colour)
        assertEquals(busSecond.startDegrees + busSecond.sweepDegrees, train.startDegrees + train.sweepDegrees, 0.001f)
        assertTrue(train.startDegrees + train.sweepDegrees > 180f + 16 * UNIT + 1f)
        assertEquals(busSecond.startDegrees, itsBus.startDegrees, 0.001f)
        // Both marks cover the train's 32 units.  The border is in the middle
        // of those, at the train's place, and not between the two times.
        assertEquals(180f + UNIT, train.startDegrees, 0.01f)
        assertEquals(180f - UNIT, itsBus.startDegrees + itsBus.sweepDegrees, 0.01f)

        // The bus leaves first.  The group ends where the bus's mark ends.
        val busFirst = piecesOf(Departure(bus, 1800)).single()
        val (firstBus, itsTrain) = piecesOf(Departure(bus, 1800), Departure(RED, 1805))
        assertEquals(bus.colour, firstBus.colour)
        assertEquals(busFirst.startDegrees, itsTrain.startDegrees, 0.001f)
        assertTrue(itsTrain.startDegrees < 179.5f - 16 * UNIT - 1f)
        assertEquals(busFirst.startDegrees + busFirst.sweepDegrees, firstBus.startDegrees + firstBus.sweepDegrees, 0.001f)
    }

    @Test
    fun marksThatAreTwoUnitsApartOrMoreAreNotAGroup() {
        // A mark is 32 units long, which is 106.6 seconds.  Two more units are 6.7 seconds.
        fun shapesWithTrains(secondsApart: Int) = layoutDial(
            TRAINS.copy(userSeconds = null, departures = listOf(Departure(RED, 1200), Departure(RED, 1200 + secondsApart))),
            ESTIMATE,
        )

        val apart = shapesWithTrains(114)
        assertEquals(listOf("20:00", "21:54"), apart.times())
        assertTrue(apart.pieces().all { abs(it.length() - 32f) < 0.01f })

        // One second closer they are a group.  The two marks are 2 units
        // apart then too, so a mark never comes closer to another.
        val group = shapesWithTrains(113)
        assertEquals(listOf("20:00"), group.times())
        val (first, second) = group.pieces()
        assertEquals(2 * UNIT, first.startDegrees - (second.startDegrees + second.sweepDegrees), 0.001f)
    }

    @Test
    fun aGroupThatGrewTakesInTheMarkItReaches() {
        // Four trains at one time take a third more than a mark: 5.3 units
        // more at each end.  A train 2:05 later is 5.5 units from the mark
        // of one train, and it is in the group of the four.
        val four = listOf(RED, YELLOW, ORANGE, Line(0xFF43A047)).map { Departure(it, 30 * 60) }
        val later = Departure(RED, 32 * 60 + 5)

        val alone = layoutDial(TRAINS.copy(userSeconds = null, departures = listOf(four.first(), later)), ESTIMATE)
        assertEquals(listOf("30:00", "32:05"), alone.times())

        val shapes = layoutDial(TRAINS.copy(userSeconds = null, departures = four + later), ESTIMATE)
        assertEquals(listOf("30:00"), shapes.times())
        shapes.pieces().assertApartAndLongEnough()
    }

    @Test
    fun aNameIsWrittenOnlyWhereItsShareHasTheRoom() {
        // Two buses at one time: half a mark has no room for "12".
        val together = layoutDial(BUSES.copy(departures = listOf(Departure(BUS, 1200), Departure(BUS, 1200))), ESTIMATE)
        assertEquals(2, together.pieces().size)
        assertTrue(together.none { it is Label && it.text == "12" })

        // At 9 o'clock the name lies across the line and needs 21 units
        // along it.  90 seconds apart each of the two keeps 28.5 units.
        val apart = layoutDial(BUSES.copy(departures = listOf(Departure(BUS, 900), Departure(BUS, 990))), ESTIMATE)
        assertEquals(2, apart.pieces().size)
        assertEquals(listOf("+14:24", "0:36"), apart.times())
        val names = apart.filterIsInstance<Label>().filter { it.text == "12" }
        assertEquals(2, names.size)
        // Each name is in the middle of its mark.
        apart.pieces().zip(names).forEach { (piece, name) ->
            assertEquals(piece.startDegrees + piece.sweepDegrees / 2, name.degrees(), 0.01f)
            assertEquals(172f, hypot(name.x - 200f, name.baseline - 0.36f * 18f - 200f), 0.01f)
        }
    }

    @Test
    fun aMarkWithoutItsNameIsNoHigherThanOneWithoutAName() {
        // At 9 o'clock the mark of one 72M is 45.6 units high, for the name.
        // Two of them at one time have no room for the name, and each is 32 high.
        val bus = Line(0xFFBA68C8, "72M")
        val shapes = layoutDial(BUSES.copy(departures = listOf(Departure(bus, 900), Departure(bus, 900))), ESTIMATE)
        assertTrue(shapes.none { it is Label && it.text == "72M" })
        assertEquals(listOf(32f, 32f), shapes.pieces().map { it.height })
    }

    @Test
    fun aGroupsTimeIsThatOfItsFirstDeparture() {
        // The user at 9:03, one train 50 seconds before and one 52 seconds after.
        val scene = TRAINS.copy(userSeconds = 543, departures = listOf(Departure(YELLOW, 595), Departure(RED, 493)))
        val shapes = layoutDial(scene, ESTIMATE)
        assertEquals(2, shapes.pieces().size)
        assertEquals(listOf("${MINUS}0:50", "9:03"), shapes.times())
    }

    @Test
    fun marksOfAnyDeparturesKeepApartAndKeepTheirSmallestLength() {
        val lines = listOf(RED, YELLOW, ORANGE, BUS, Line(0xFFBA68C8, "72M"))
        val random = Random(20261228)
        repeat(2000) {
            // Up to 12 departures in a stretch of 1 to 57 minutes, some of them at one time.
            val stretch = random.nextInt(60, DIAL_REACH_SECONDS + 1)
            val departures = List(random.nextInt(1, 13)) { Departure(lines.random(random), random.nextInt(0, stretch) / 10 * 10) }
            val shapes = layoutDial(TRAINS.copy(userSeconds = null, departures = departures), MEASURED)

            val pieces = shapes.pieces()
            assertEquals(departures.size, pieces.size)
            pieces.assertApartAndLongEnough()
            // The marks are in the order of the times, the first one nearest to
            // the stop, and at one time in the order of the lines' names.
            assertEquals(
                departures.sortedWith(compareBy({ it.seconds }, { it.line.name }, { it.line.colour })).map { it.line.colour },
                pieces.sortedByDescending { it.startDegrees }.map { it.colour },
            )
            // Each time is that of a departure, and no two are the same.
            val times = shapes.times()
            assertEquals(times.size, times.toSet().size)
            assertTrue(departures.map { minutesAndSeconds(it.seconds) }.containsAll(times))
        }
    }

    @Test
    fun noGroupOfAnyTrainsHasMoreThanOneTime() {
        val lines = listOf(RED, YELLOW, ORANGE)
        val random = Random(20261229)
        repeat(2000) {
            val stretch = random.nextInt(60, DIAL_REACH_SECONDS + 1)
            val departures = List(random.nextInt(1, 13)) { Departure(lines.random(random), random.nextInt(0, stretch) / 10 * 10) }
            val shapes = layoutDial(TRAINS.copy(userSeconds = null, departures = departures), MEASURED)

            // The marks of a group are 2 units apart, and two groups are
            // further apart.  The trains' times are whole tens of seconds, so
            // no two groups are within a hundredth of a unit of the 2.
            val pieces = shapes.pieces().sortedByDescending { it.startDegrees }
            val groups = 1 + pieces.zipWithNext().count { (nearer, further) ->
                (nearer.startDegrees - (further.startDegrees + further.sweepDegrees)) / UNIT > 2.01f
            }
            assertEquals(groups, shapes.times().size)
            // The time of a group is that of its first train: the first time
            // is that of the first train of all.
            assertEquals(minutesAndSeconds(departures.minOf { it.seconds }), shapes.times().first())
        }
    }

    @Test
    fun withTheLogoTheCentreHasItOnAPlateInPlaceOfTheKindOfTransit() {
        val shapes = layoutDial(TRAINS, ESTIMATE, logoAspect = 2f)

        // The plate of 34 units, then rows of 20, 20 and 28 units, 4 units
        // apart, centred on the dial.  The logo is 26 units high and keeps 4
        // units from the plate's edges.
        assertEquals(listOf(LogoPlace(200f, 160f, 52f, 26f)), shapes.filterIsInstance<LogoPlace>())
        val plate = shapes.filterIsInstance<Box>().single { it.y == 160f }
        assertEquals(Box(200f, 160f, 60f, 34f, 6f, 0xFFFFFFFF), plate)
        // The plate is drawn first, and the logo on it.
        assertTrue(shapes.indexOf(plate) < shapes.indexOfFirst { it is LogoPlace })
        assertEquals(
            listOf(Spot("16th Street", 200.0f, 198.2f), Spot("Mission", 200.0f, 222.2f)),
            shapes.labels().filter { it.x == 200.0f },
        )
        assertEquals(listOf(253.1f, 253.1f), shapes.labels().filter { it.text == "to" || it.text == "City" }.map { it.y })
        assertTrue(shapes.filterIsInstance<Label>().none { it.text == "BART" })
    }

    @Test
    fun withTheLogoANoticeIsStillTheLastRow() {
        val shapes = layoutDial(TRAINS.copy(notice = "offline"), ESTIMATE, logoAspect = 2f)

        // The plate of 34 units and rows of 20, 20, 28 and 18 units, 4 units apart, centred on the dial.
        assertEquals(149f, shapes.filterIsInstance<LogoPlace>().single().y)
        assertEquals(
            listOf(Spot("16th Street", 200.0f, 187.2f), Spot("Mission", 200.0f, 211.2f), Spot("offline", 200.0f, 265.5f)),
            shapes.labels().filter { it.x == 200.0f },
        )
    }

    @Test
    fun aLogoOfAnyShapeFillsThePlatesHeightOrTheLargestWidth() {
        fun placeOf(aspect: Float) = layoutDial(TRAINS, ESTIMATE, aspect).filterIsInstance<LogoPlace>().single()
        fun plateOf(aspect: Float) = layoutDial(TRAINS, ESTIMATE, aspect).filterIsInstance<Box>().single { it.height == 34f }

        // BART's logo and AC Transit's have about these shapes.
        assertEquals(listOf(42.6f, 26f), placeOf(1.64f).run { listOf(tenths(width), height) })
        assertEquals(listOf(61.4f, 26f), placeOf(2.36f).run { listOf(tenths(width), height) })
        // Wider than the limit of 64 units at the full height: the logo is
        // 64 units wide and less high.  The plate keeps its height.
        assertEquals(listOf(64f, 16f), placeOf(4f).run { listOf(width, height) })
        assertEquals(listOf(64f, 8f), placeOf(8f).run { listOf(width, height) })
        assertEquals(listOf(72f, 34f), plateOf(8f).run { listOf(width, height) })
        // Higher than wide.
        assertEquals(listOf(13f, 26f), placeOf(0.5f).run { listOf(width, height) })
        assertEquals(21f, plateOf(0.5f).width)
        // The row is as high for every logo, so the rows below stay where they are.
        fun rowsBelow(aspect: Float) = layoutDial(TRAINS, ESTIMATE, aspect).labels().filter { ':' !in it.text }
        assertEquals(rowsBelow(1.64f), rowsBelow(8f))
    }

    @Test
    fun theUsersBoxCoversNoMoreThanACornerOfTheLogosPlate() {
        // The widest plate, which is 72 units wide and 34 high.  A notice
        // makes the centre higher, which brings the plate nearer to the
        // user's box.  The box covers a corner of the plate while the user
        // is 53 to 55 minutes from the stop, and with the notice also at
        // about 5:30.  The largest corner is 9.2 units wide and 8.5 high,
        // which is less than a thirtieth of the plate.
        for (notice in listOf(null, "offline")) {
            for (seconds in 0..DIAL_REACH_SECONDS step 5) {
                val scene = TRAINS.copy(userSeconds = seconds, departures = emptyList(), notice = notice)
                val shapes = layoutDial(scene, ESTIMATE, logoAspect = 8f)
                val plate = shapes.filterIsInstance<Box>().single { it.height == 34f }.bounds()
                val usersBox = shapes.usersBox().bounds()
                val across = minOf(plate.right, usersBox.right) - maxOf(plate.left, usersBox.left)
                val down = minOf(plate.bottom, usersBox.bottom) - maxOf(plate.top, usersBox.top)
                assertTrue("$seconds s, $notice: $across by $down", across <= 0f || down <= 0f || across * down < 72f * 34f / 30)
            }
        }
    }

    @Test
    fun aShapeThatNoLogoHasGivesTheCentreWithoutALogo() {
        val without = layoutDial(TRAINS, ESTIMATE)
        assertTrue(without.none { it is LogoPlace })
        assertTrue(without.filterIsInstance<Label>().any { it.text == "BART" })

        for (aspect in listOf(0f, -2f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertEquals("$aspect", without, layoutDial(TRAINS, ESTIMATE, aspect))
        }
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
private val YELLOW = Line(0xFFFDD835)
private val ORANGE = Line(0xFFFB8C00)
private val BUS = Line(0xFF90CAF9, "12")

/** One unit along the time line, in degrees. */
private val UNIT = Math.toDegrees(1 / 172.0).toFloat()

/**
 * The times on the dial of [TRAINS] without the user's mark.  The marks of
 * the trains 8:13 and 9:55 away overlap, so the second one has no time.
 */
private val TIMES_OF_THE_TRAINS = (TRAINS.departures.map { minutesAndSeconds(it.seconds) } - "9:55").toSet()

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

/** Whether two boxes are closer than [across] from side to side and closer than [down] from top to bottom. */
private fun touch(a: Bounds, b: Bounds, across: Float = 2f, down: Float = 2f) =
    a.left < b.right + across && b.left < a.right + across && a.top < b.bottom + down && b.top < a.bottom + down

/** Whether a point within 2 units of the box [a] lies in [piece].  The points tried are half a unit apart. */
private fun touch(a: Bounds, piece: RingPiece): Boolean {
    var x = a.left - 2
    while (x <= a.right + 2) {
        var y = a.top - 2
        while (y <= a.bottom + 2) {
            val degrees = (Math.toDegrees(atan2((x - 200f).toDouble(), (200f - y).toDouble())).toFloat() + 360f) % 360f
            val along = ((degrees - piece.startDegrees) % 360f + 360f) % 360f
            if (abs(hypot(x - 200f, y - 200f) - piece.radius) <= piece.height / 2 && along <= piece.sweepDegrees) return true
            y += 0.5f
        }
        x += 0.5f
    }
    return false
}

private fun List<Shape>.pieces() = filterIsInstance<RingPiece>()

/** The user's box is the one that is 54 units high. */
private fun List<Shape>.usersBox() = filterIsInstance<Box>().single { it.height == 54f }

/** The piece's length along the time line, in units. */
private fun RingPiece.length() = Math.toRadians(sweepDegrees.toDouble()).toFloat() * radius

/**
 * Asserts that each of the marks is at least a third of 32 units long, less
 * the unit that it ends before each border, and that no two of them are
 * closer than 2 units.
 */
private fun List<RingPiece>.assertApartAndLongEnough() {
    forEach { assertTrue("a mark of ${it.length()} units", it.length() >= 32f / 3 - 2 - 0.01f) }
    sortedBy { it.startDegrees }.zipWithNext().forEach { (a, b) ->
        val apart = (b.startDegrees - (a.startDegrees + a.sweepDegrees)) / UNIT
        assertTrue("two marks $apart units apart", apart >= 2f - 0.01f)
    }
}

/** How far the corners of a name's box are inside its mark at the least. */
private class Clearance(val fromTheSides: Float, val fromTheEdges: Float)

/** The clearance of [name] in [piece].  The distance from a side is counted along the circle through the corner. */
private fun clearance(name: Label, piece: RingPiece): Clearance {
    val box = name.bounds()
    val middle = (box.top + box.bottom) / 2
    // The name's box as high as its digits and capitals, which is 0.72 of the size.
    val top = middle - 0.36f * name.size
    val bottom = middle + 0.36f * name.size
    var fromTheSides = Float.MAX_VALUE
    var fromTheEdges = Float.MAX_VALUE
    for (x in listOf(box.left, box.right)) {
        for (y in listOf(top, bottom)) {
            val fromCentre = hypot(x - 200f, y - 200f)
            val degrees = (Math.toDegrees(atan2((x - 200f).toDouble(), (200f - y).toDouble())).toFloat() + 360f) % 360f
            val toASide = minOf(degrees - piece.startDegrees, piece.startDegrees + piece.sweepDegrees - degrees)
            fromTheSides = minOf(fromTheSides, Math.toRadians(toASide.toDouble()).toFloat() * fromCentre)
            fromTheEdges = minOf(fromTheEdges, piece.height / 2 - abs(fromCentre - piece.radius))
        }
    }
    return Clearance(fromTheSides, fromTheEdges)
}

/** The times of the departures and the user's time, in the order in which they are drawn. */
private fun List<Shape>.times() = labels().map { it.text }.filter { ':' in it }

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

/** A mark's stretch of the time line, in degrees clockwise from the top, rounded to tenths. */
private data class Stretch(val from: Float, val to: Float)

private fun List<Shape>.stretches() = pieces().map { Stretch(tenths(it.startDegrees), tenths(it.startDegrees + it.sweepDegrees)) }

/** Text widths near those of the watch's font: a name of three characters is wider than a mark is high. */
private val MEASURED = TextWidth { text, size, _ -> 0.6f * text.length * size }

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
