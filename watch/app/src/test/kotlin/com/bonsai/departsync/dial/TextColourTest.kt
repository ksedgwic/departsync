package com.bonsai.departsync.dial

import org.junit.Assert.assertEquals
import org.junit.Test

class TextColourTest {
    @Test
    fun aTextIsBlackOnALightColourAndWhiteOnADarkOne() {
        assertEquals(BLACK, textColourOn(0xFFFFFFFF))
        assertEquals(WHITE, textColourOn(0xFF000000))
        // A light blue, a yellow and a green; a dark purple and a dark blue.
        assertEquals(BLACK, textColourOn(0xFF90CAF9))
        assertEquals(BLACK, textColourOn(0xFFFDD835))
        assertEquals(BLACK, textColourOn(0xFF66BB6A))
        assertEquals(WHITE, textColourOn(0xFF6A1B9A))
        assertEquals(WHITE, textColourOn(0xFF1565C0))
    }

    @Test
    fun theTextIsTheOneWithTheHigherContrastRatio() {
        // On the grey 757575 the ratio is 4.61 to white and 4.56 to black.  On
        // 767676 it is 4.54 to white and 4.62 to black.
        assertEquals(WHITE, textColourOn(0xFF757575))
        assertEquals(BLACK, textColourOn(0xFF767676))
        // Green counts for the most and blue for the least.  The same amount
        // of green alone is light, and of red or blue alone it is dark.
        assertEquals(BLACK, textColourOn(0xFF00B000))
        assertEquals(WHITE, textColourOn(0xFFB00000))
        assertEquals(WHITE, textColourOn(0xFF0000B0))
        // All of the red is light, and all of the blue is dark.
        assertEquals(BLACK, textColourOn(0xFFFF0000))
        assertEquals(WHITE, textColourOn(0xFF0000FF))
    }
}

private const val WHITE = 0xFFFFFFFF
private const val BLACK = 0xFF000000
