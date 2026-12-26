package com.bonsai.departsync.dial

import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.cos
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

        fun assertColour(expected: Int, radius: Float, degrees: Float) {
            val a = Math.toRadians(degrees.toDouble())
            val pixelsForAUnit = picture.width / DIAL_SIZE
            val x = ((200 + radius * sin(a)) * pixelsForAUnit).toInt()
            val y = ((200 - radius * cos(a)) * pixelsForAUnit).toInt()
            val found = picture.getRGB(x, y)
            val apart = listOf(16, 8, 0).maxOf { abs((found shr it and 0xFF) - (expected shr it and 0xFF)) }
            assertTrue("at $radius units and $degrees degrees: %06x, not %06x".format(found and 0xFFFFFF, expected), apart <= 48)
        }

        // The stop's mark at the top, and the time line just past it.
        assertColour(0xFFFFFF, 172f, 0f)
        assertColour(0x9A9A9A, 172f, 3f)
        // The gap, and the far end of the line after it.
        assertColour(0x000000, 172f, 12f)
        assertColour(0x9A9A9A, 172f, 24f)
        // The squares of the trains 54:13 and 43:15 away.
        assertColour(0xFDD835, 172f, 360 - 325.3f)
        assertColour(0xE53935, 172f, 360 - 259.5f)
        // Inside the line, between the squares and the times.
        assertColour(0x000000, 100f, 180f)
    }

    @Test
    fun buses() = draw("buses", BUSES)

    @Test
    fun oldTrains() = draw("old-trains", TRAINS.copy(old = true, notice = "offline"))

    @Test
    fun oldBuses() = draw("old-buses", BUSES.copy(old = true, notice = "old data"))

    @Test
    fun roughUsersTime() = draw("rough-users-time", TRAINS.copy(userRough = true))

    private fun draw(name: String, scene: DialScene) {
        captureRoboImage("build/outputs/roborazzi/dial-$name.png") { Dial(scene) }
    }
}
