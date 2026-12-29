package com.bonsai.departsync

import java.io.File
import javax.imageio.ImageIO

/*
 * What the tests look for in a picture of a list: the colour of the border
 * around a stop, of a button and of the screen behind the rows.  A colour
 * is 0xRRGGBB.
 */
internal const val BORDER_COLOUR = 0xD0D0D0
internal const val BUTTON_COLOUR = 0x2B2B2B
internal const val SCREEN_COLOUR = 0x000000

/** The first and the last pixel across a border's line at the left of a list and at its right, on a screen of 384 pixels. */
internal val LEFT_LINE = 28..31
internal val RIGHT_LINE = 352..355

/** The colours of the picture that a test wrote to [file]: the colour at a place in pixels. */
internal fun coloursOf(file: String): (Int, Int) -> Int {
    val picture = ImageIO.read(File(file))
    return { x, y -> picture.getRGB(x, y) and 0xFFFFFF }
}
