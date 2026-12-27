package com.bonsai.departsync

import com.bonsai.departsync.dial.Line
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.Locale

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
    /**
     * Where the walk on the street ends: the station's entrance, or the stop
     * itself.  The app selects a target by the distance to this point.
     */
    val entrance: Position,
    /** The seconds from the entrance to the platform.  0 at a stop on the street. */
    val secondsToPlatform: Int,
) {
    /**
     * This target and [other] are one entry of the app's list: they leave
     * from the same stop for a destination of the same name.  Their lines
     * can differ.
     */
    fun isSameEntryAs(other: Target): Boolean =
        agency == other.agency && stopId == other.stopId && destination == other.destination
}

// Entrance B4 of 19th Street station, on 20th Street east of Broadway.
private val ENTRANCE_19TH_STREET = Position(37.808983, -122.267860)

// The BART colours are the ones that Google's transit routing gives for the lines.
private const val BART_RED = 0xFFF20000
private const val BART_ORANGE = 0xFFF29130
private const val BART_YELLOW = 0xFFF2F230

/**
 * The sample targets.  The app is built with them unless the build had a
 * targets file.
 */
val SAMPLE_TARGETS = listOf(
    Target(
        stop = listOf("19th Street", "Oakland"),
        via = "BART",
        destination = "Richmond",
        agency = "BA",
        stopId = "900201",
        lines = mapOf("Red-N" to Line(BART_RED), "Orange-N" to Line(BART_ORANGE)),
        entrance = ENTRANCE_19TH_STREET,
        secondsToPlatform = 130,
    ),
    Target(
        stop = listOf("19th Street", "Oakland"),
        via = "BART",
        destination = "SF",
        agency = "BA",
        stopId = "900202",
        lines = mapOf("Red-S" to Line(BART_RED), "Yellow-S" to Line(BART_YELLOW)),
        entrance = ENTRANCE_19TH_STREET,
        secondsToPlatform = 130,
    ),
    Target(
        stop = listOf("Broadway", "& 17th St"),
        via = "bus",
        destination = "Jack London Sq",
        agency = "AC",
        stopId = "50958",
        // The 12 has the colour from Google's transit routing.
        lines = mapOf(
            "12" to Line(0xFF87D2DF, "12"),
            "72" to Line(0xFF66BB6A, "72"),
            "72M" to Line(0xFFBA68C8, "72M"),
        ),
        entrance = Position(37.806323, -122.270078),
        secondsToPlatform = 0,
    ),
)

/**
 * A target as a targets file holds it, and as the server's setup call
 * returns it.  `local-targets.example.json` shows the form.
 */
@Serializable
internal data class TargetFile(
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
internal data class LineFile(val colour: String, val name: String = "")

@Serializable
internal data class PositionFile(val latitude: Double, val longitude: Double)

private val COLOUR = Regex("#[0-9a-fA-F]{6}")

/** The colour that [text] names as `#rrggbb`, as an opaque 0xAARRGGBB, or null when the text has another form. */
internal fun colourOrNull(text: String): Long? =
    if (COLOUR.matches(text)) 0xFF000000 or text.drop(1).toLong(16) else null

/**
 * The targets that the text of a targets file describes, or null when the
 * text is blank: the build had no targets file.  A file can hold an empty
 * list.  An app that is built with such a file has no sample targets: its
 * targets are those that the user sets up.
 *
 * @throws IllegalArgumentException when the text is not a list of targets.
 */
fun targetsFromJson(json: String): List<Target>? {
    if (json.isBlank()) return null
    return Json.decodeFromString<List<TargetFile>>(json).map { it.toTarget() }
}

/**
 * The target that this entry of a targets file describes.
 *
 * @throws IllegalArgumentException when the entry is not a target that the
 * app can show.
 */
internal fun TargetFile.toTarget(): Target {
    require(stop.size in 1..2) { "stop: one or two rows, not ${stop.size}" }
    require(lines.isNotEmpty()) { "lines: at least one line" }
    require(secondsToPlatform >= 0) { "secondsToPlatform: $secondsToPlatform is below 0" }
    return Target(
        stop = stop,
        via = via,
        destination = destination,
        agency = agency,
        stopId = stopId,
        lines = lines.mapValues { (id, line) ->
            val colour = requireNotNull(colourOrNull(line.colour)) {
                "lines: the colour \"${line.colour}\" of $id is not of the form #rrggbb"
            }
            Line(colour, line.name)
        },
        entrance = Position(entrance.latitude, entrance.longitude),
        secondsToPlatform = secondsToPlatform,
    )
}

/** The text of a targets file that holds [targets].  [targetsFromJson] reads it back. */
fun targetsToJson(targets: List<Target>): String = Json.encodeToString(
    targets.map { target ->
        TargetFile(
            stop = target.stop,
            via = target.via,
            destination = target.destination,
            agency = target.agency,
            stopId = target.stopId,
            // The file has no place for a colour's opacity; the app's lines are all opaque.
            lines = target.lines.mapValues { (_, line) -> LineFile(String.format(Locale.ROOT, "#%06x", line.colour and 0xFFFFFF), line.name) },
            entrance = PositionFile(target.entrance.latitude, target.entrance.longitude),
            secondsToPlatform = target.secondsToPlatform,
        )
    },
)
