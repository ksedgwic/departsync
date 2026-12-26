package com.bonsai.departsync.dial

/*
 * Scenes with real stops and real predictions, read once from the feeds on
 * 2026-12-24.  The destination is made up.  The tests place the scenes, and
 * DialPictureTest draws them.
 */

private val RED = Line(0xFFE53935)
private val YELLOW = Line(0xFFFDD835)
private val BUS_12 = Line(0xFF90CAF9, "12")

/** Trains of two lines, two of them close together and close to the user's time. */
val TRAINS = DialScene(
    stop = listOf("16th Street", "Mission"),
    via = "BART",
    destination = "City",
    userSeconds = 11 * 60 + 11,
    departures = listOf(
        Departure(RED, 8 * 60 + 13),
        Departure(YELLOW, 9 * 60 + 55),
        Departure(RED, 23 * 60 + 15),
        Departure(YELLOW, 25 * 60 + 49),
        Departure(YELLOW, 34 * 60 + 13),
        Departure(RED, 43 * 60 + 15),
        Departure(YELLOW, 45 * 60 + 49),
        Departure(YELLOW, 54 * 60 + 13),
    ),
)

/** One bus line, a stop name of two wide rows, the user almost at the stop. */
val BUSES = DialScene(
    stop = listOf("Telegraph Av", "& Claremont Av"),
    via = "bus",
    destination = "City",
    userSeconds = 36,
    departures = listOf(
        Departure(BUS_12, 19 * 60 + 19),
        Departure(BUS_12, 38 * 60 + 40),
        Departure(BUS_12, 53 * 60 + 36),
    ),
)
