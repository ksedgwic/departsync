package com.bonsai.departsync

import com.bonsai.departsync.dial.Line
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A target: one stop and the lines that take the user from it to one
 * destination.
 */
data class Target(
    /** The stop's name, on one or two rows. */
    val stop: List<String>,
    /** The kind of transit, such as "BART" or "bus". */
    val via: String,
    val destination: String,
    /** The agency's code at the server's feed source. */
    val agency: String,
    /** The stop's id in the agency's feed. */
    val stopId: String,
    /** The lines, each under its name in the agency's feed. */
    val lines: Map<String, Line>,
    /** Where the walk on the street ends: the station's entrance, or the stop itself. */
    val entrance: Position,
    /** The seconds from the entrance to the platform.  0 at a stop on the street. */
    val secondsToPlatform: Int,
)

/**
 * The sample target.  The app shows it unless the build had a target file.
 * It is written here by hand because the app has no setup yet.
 */
val RICHMOND_FROM_19TH_STREET = Target(
    stop = listOf("19th Street", "Oakland"),
    via = "BART",
    destination = "Richmond",
    agency = "BA",
    stopId = "900201",
    // The colours that Google's transit routing gives for the two lines.
    lines = mapOf(
        "Red-N" to Line(0xFFF20000),
        "Orange-N" to Line(0xFFF29130),
    ),
    // Entrance B4, on 20th Street east of Broadway.
    entrance = Position(37.808983, -122.267860),
    secondsToPlatform = 130,
)

/** A target as a target file holds it.  `local-target.example.json` shows the form. */
@Serializable
private data class TargetFile(
    val stop: List<String>,
    val via: String,
    val destination: String,
    val agency: String,
    val stopId: String,
    val lines: Map<String, LineFile>,
    val entrance: PositionFile,
    val secondsToPlatform: Int,
)

/** A line's colour as `#rrggbb`, and the name to write in its box. */
@Serializable
private data class LineFile(val colour: String, val name: String = "")

@Serializable
private data class PositionFile(val latitude: Double, val longitude: Double)

private val COLOUR = Regex("#[0-9a-fA-F]{6}")

/**
 * The target that the text of a target file describes, or null when the
 * text is blank: the build had no target file.
 *
 * @throws IllegalArgumentException when the text is not a target.
 */
fun targetFromJson(json: String): Target? {
    if (json.isBlank()) return null
    val file = Json.decodeFromString<TargetFile>(json)
    require(file.stop.size in 1..2) { "stop: one or two rows, not ${file.stop.size}" }
    require(file.lines.isNotEmpty()) { "lines: at least one line" }
    require(file.secondsToPlatform >= 0) { "secondsToPlatform: ${file.secondsToPlatform} is below 0" }
    return Target(
        stop = file.stop,
        via = file.via,
        destination = file.destination,
        agency = file.agency,
        stopId = file.stopId,
        lines = file.lines.mapValues { (id, line) ->
            require(COLOUR.matches(line.colour)) { "lines: the colour \"${line.colour}\" of $id is not of the form #rrggbb" }
            Line(0xFF000000 or line.colour.drop(1).toLong(16), line.name)
        },
        entrance = Position(file.entrance.latitude, file.entrance.longitude),
        secondsToPlatform = file.secondsToPlatform,
    )
}
