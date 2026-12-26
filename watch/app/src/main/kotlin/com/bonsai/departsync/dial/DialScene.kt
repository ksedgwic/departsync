package com.bonsai.departsync.dial

/**
 * A transit line as the dial draws it.  [colour] is 0xAARRGGBB.  A line with
 * an empty [name] is known by its colour alone, as BART's lines are; a bus
 * line has its number as the name.
 */
data class Line(val colour: Long, val name: String = "")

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
    /** The kind of transit, such as "BART" or "bus". */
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
    /** The departures' times are old.  Their squares are then drawn as outlines. */
    val old: Boolean = false,
    /** A word or two for the last row of the centre, such as "offline". */
    val notice: String? = null,
)
