package com.bonsai.departsync.dial

import kotlin.math.pow

/**
 * A transit line as the dial draws it.  [colour] is 0xAARRGGBB.  A line with
 * an empty [name] is known by its colour alone, as BART's lines are; a bus
 * line has its number as the name.
 */
data class Line(val colour: Long, val name: String = "")

/**
 * The colour of a text that is written on [colour], as 0xAARRGGBB: white on a
 * dark colour and black on a light one.  It is the one of the two with the
 * higher contrast ratio to the colour, as WCAG 2 defines that ratio.
 */
fun textColourOn(colour: Long): Long {
    fun linear(shift: Int): Double {
        val part = (colour shr shift and 0xFF) / 255.0
        return if (part <= 0.04045) part / 12.92 else ((part + 0.055) / 1.055).pow(2.4)
    }

    val luminance = 0.2126 * linear(16) + 0.7152 * linear(8) + 0.0722 * linear(0)
    // The ratio to white is 1.05 / (luminance + 0.05), and the ratio to black
    // is (luminance + 0.05) / 0.05.
    val whiteHasTheHigherRatio = (luminance + 0.05) * (luminance + 0.05) < 1.05 * 0.05
    return if (whiteHasTheHigherRatio) 0xFFFFFFFF else 0xFF000000
}

/**
 * A train or bus that leaves the stop [seconds] from now.  With the user's
 * mark on the dial, the time written beside it is counted from the moment the
 * user reaches the stop: "+4:10" leaves that long after it, "-1:30" that
 * long before it.
 */
data class Departure(val line: Line, val seconds: Int)

/** What the dial shows at one moment. */
data class DialScene(
    /** The stop's name, on one or two rows. */
    val stop: List<String>,
    /**
     * The kind of transit, such as "BART" or "bus".  The dial writes it when
     * it has no logo of the agency.
     */
    val via: String,
    val destination: String,
    /** The user's time to the stop in seconds, or null when it is not known. */
    val userSeconds: Int?,
    /**
     * The user's time is rough: it is from an old position, or it is counted
     * without a walking route.  The user's box is then drawn as an outline.
     */
    val userRough: Boolean = false,
    val departures: List<Departure>,
    /** The departures' times are old.  Their marks are then drawn as outlines. */
    val old: Boolean = false,
    /** A word or two for the last row of the centre, such as "offline". */
    val notice: String? = null,
)
