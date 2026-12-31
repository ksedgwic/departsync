package com.bonsai.departsync.dial

import com.bonsai.departsync.plainLogo
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Draws the dial with the app's own code and writes the pictures to
 * build/outputs/roborazzi/.  The pictures are for looking at; one of them is
 * also checked at a few points.  The screen is a round one of 192 dp, 384
 * pixels across.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w192dp-h192dp-round-xhdpi")
class DialPictureTest {
    @Test
    fun trains() {
        draw("trains", TRAINS)
        val picture = ImageIO.read(File("build/outputs/roborazzi/dial-trains.png"))
        assertEquals(384, picture.width)
        val assertColour = colourCheckOf(picture)

        // The stop's mark at the top, and the time line just past it.
        assertColour(0xFFFFFF, 172f, 0f)
        assertColour(0x9A9A9A, 172f, 3f)
        // The gap, and the far end of the line after it.
        assertColour(0x000000, 172f, 12f)
        assertColour(0x9A9A9A, 172f, 24f)
        // The marks of the trains 54:13 and 43:15 away.
        assertColour(0xFDD835, 172f, 360 - 325.3f)
        assertColour(0xE53935, 172f, 360 - 259.5f)
        // Inside the line, between the marks and the times.
        assertColour(0x000000, 100f, 180f)
    }

    @Test
    fun buses() = draw("buses", BUSES)

    @Test
    fun oldTrains() {
        draw("old-trains", TRAINS.copy(old = true, notice = "offline"))
        val assertColour = colourCheckOf(ImageIO.read(File("build/outputs/roborazzi/dial-old-trains.png")))

        // The mark of the train 54:13 away is an outline 3 units wide, along
        // the inside of its edge.  It is black inside, also where the time
        // line runs under it.
        assertColour(0xFDD835, 172f + 14.5f, 360 - 325.3f)
        assertColour(0xFDD835, 172f - 14.5f, 360 - 325.3f)
        assertColour(0x000000, 172f + 10, 360 - 325.3f)
        assertColour(0x000000, 172f, 360 - 325.3f)
        assertColour(0x000000, 172f - 10, 360 - 325.3f)
    }

    @Test
    fun oldBuses() = draw("old-buses", BUSES.copy(old = true, notice = "old data"))

    @Test
    fun groups() {
        draw("groups", GROUPS)
        val assertColour = colourCheckOf(ImageIO.read(File("build/outputs/roborazzi/dial-groups.png")))

        // Three buses 33 minutes away, which is at 162 degrees.  Each has a
        // third of a mark, which is 3.6 degrees: the 12, the 72 and the 88,
        // clockwise from the 88.
        assertColour(0xFFB74D, 172f, 162f - 3.6f)
        assertColour(0x66BB6A, 172f, 162f)
        assertColour(0x90CAF9, 172f, 162f + 3.6f)
        // The line on both sides of the three, and a mark's upper and lower edge.
        assertColour(0x9A9A9A, 172f, 162f - 7f)
        assertColour(0x9A9A9A, 172f, 162f + 7f)
        assertColour(0x66BB6A, 172f + 13, 162f)
        assertColour(0x66BB6A, 172f - 13, 162f)
        assertColour(0x000000, 172f + 19, 162f)
        assertColour(0x000000, 172f - 19, 162f)

        // Two buses 21 minutes away, at 234 degrees: the 51A and the 72M, clockwise from the 72M.
        assertColour(0x6A1B9A, 172f, 234f - 2.7f)
        assertColour(0xC0CA33, 172f, 234f + 2.7f)

        // A bus alone 53 minutes away, at 42 degrees.  Its name is on the
        // line, so the mark's colour is looked for beside the name.
        assertColour(0xC0CA33, 172f + 12, 42f)
        assertColour(0xC0CA33, 172f - 12, 42f)

        // The 72M alone 27 minutes away, at 198 degrees.  Its colour is dark,
        // so its name is white: the mark's middle has white points and no
        // black ones.  The 51A's colour is light, and its name is black.
        val picture = ImageIO.read(File("build/outputs/roborazzi/dial-groups.png"))
        fun coloursAround(degrees: Float): List<List<Int>> {
            val a = Math.toRadians(degrees.toDouble())
            val x = ((200 + 172 * sin(a)) * picture.width / DIAL_SIZE).toInt()
            val y = ((200 - 172 * cos(a)) * picture.height / DIAL_SIZE).toInt()
            return (-10..10).flatMap { dx -> (-4..4).map { dy -> listOf(16, 8, 0).map { picture.getRGB(x + dx, y + dy) shr it and 0xFF } } }
        }
        assertTrue(coloursAround(198f).any { parts -> parts.all { it >= 0xE0 } })
        assertTrue(coloursAround(198f).none { parts -> parts.all { it <= 0x20 } })
        assertTrue(coloursAround(42f).any { parts -> parts.all { it <= 0x20 } })
        assertTrue(coloursAround(42f).none { parts -> parts.all { it >= 0xE0 } })
    }

    @Test
    fun oldGroups() = draw("old-groups", GROUPS.copy(old = true, notice = "old data"))

    /** The user 9:03 from the stop, one train 50 seconds before that moment and one 52 seconds after it. */
    @Test
    fun groupAroundTheUser() = draw(
        "group-around-the-user",
        TRAINS.copy(userSeconds = 543, departures = TRAINS.departures.drop(2) + listOf(Departure(TRAINS.departures[0].line, 493), Departure(TRAINS.departures[1].line, 595))),
    )

    /**
     * The user 3:30 from the stop, one train 0:30 from it and one 2:30.  The user's box leaves neither time a
     * place at its mark.  Both stand before the user: one under the box, one in the gap after the top.
     */
    @Test
    fun timesBeforeTheUserNearTheStop() = draw(
        "times-before-the-user-near-the-stop",
        TRAINS.copy(userSeconds = 210, departures = TRAINS.departures.drop(2) + listOf(Departure(TRAINS.departures[0].line, 30), Departure(TRAINS.departures[1].line, 150))),
    )

    /** The user 1:25 from the stop and five trains within six minutes.  The time of the train 0:10 from the stop lies on the centre's rows. */
    @Test
    fun timeOnTheCentresRows() = draw(
        "time-on-the-centres-rows",
        TRAINS.copy(userSeconds = 85, departures = listOf(10, 150, 230, 330, 340).map { Departure(TRAINS.departures[it / 100 % 2].line, it) }),
    )

    @Test
    fun roughUsersTime() = draw("rough-users-time", TRAINS.copy(userRough = true))

    /** The made-up logo is a blue rectangle, twice as wide as high. */
    @Test
    fun logo() {
        captureRoboImage("build/outputs/roborazzi/dial-logo.png") { Dial(TRAINS, logo = plainLogo(80, 40, 0xFF0099D8)) }
        val assertColour = colourCheckOf(ImageIO.read(File("build/outputs/roborazzi/dial-logo.png")))

        // The plate's middle is 40 units above the dial's.  The logo is 52
        // units wide and 26 high, and the plate 4 units more on each side.
        assertColour(0x0099D8, 40f, 0f)
        assertColour(0x0099D8, 40f + 11f, 0f)
        assertColour(0x0099D8, 40f - 11f, 0f)
        assertColour(0xFFFFFF, 40f + 15f, 0f)
        assertColour(0xFFFFFF, 40f - 15f, 0f)
        assertColour(0x000000, 40f + 19f, 0f)
        // Beside the logo, at the height of its middle: 24 and 28 units to the right, then outside the plate.
        for ((across, colour) in listOf(24f to 0x0099D8, 28f to 0xFFFFFF, 32f to 0x000000)) {
            assertColour(colour, hypot(across, 40f), Math.toDegrees(atan2(across.toDouble(), 40.0)).toFloat())
            assertColour(colour, hypot(across, 40f), -Math.toDegrees(atan2(across.toDouble(), 40.0)).toFloat())
        }
    }

    /** A logo that is higher than wide, and one that is much wider than high. */
    @Test
    fun logosOfOtherShapes() {
        captureRoboImage("build/outputs/roborazzi/dial-high-logo.png") { Dial(BUSES, logo = plainLogo(20, 40, 0xFF006F53)) }
        captureRoboImage("build/outputs/roborazzi/dial-wide-logo.png") {
            Dial(GROUPS.copy(old = true, notice = "old data"), logo = plainLogo(400, 40, 0xFF006F53))
        }
    }

    /** A check that the picture has a colour at a place: so many units from the centre, at so many degrees clockwise from the top. */
    private fun colourCheckOf(picture: BufferedImage): (expected: Int, radius: Float, degrees: Float) -> Unit =
        { expected, radius, degrees ->
            val a = Math.toRadians(degrees.toDouble())
            val pixelsForAUnit = picture.width / DIAL_SIZE
            val x = ((200 + radius * sin(a)) * pixelsForAUnit).toInt()
            val y = ((200 - radius * cos(a)) * pixelsForAUnit).toInt()
            val found = picture.getRGB(x, y)
            val apart = listOf(16, 8, 0).maxOf { abs((found shr it and 0xFF) - (expected shr it and 0xFF)) }
            assertTrue("at $radius units and $degrees degrees: %06x, not %06x".format(found and 0xFFFFFF, expected), apart <= 48)
        }

    private fun draw(name: String, scene: DialScene) {
        captureRoboImage("build/outputs/roborazzi/dial-$name.png") { Dial(scene) }
    }
}
