package com.bonsai.departsync

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import java.net.HttpURLConnection
import java.net.URL

/** A place that the server's place search found: a destination or a start place. */
data class FoundPlace(val name: String, val address: String)

/**
 * The way on foot from the place where the ways of a setup start to the
 * ride of a target: its time, with the way from the entrance to the
 * platform, and its length.  [metres] is null when the server has none.
 */
data class WalkToRide(val seconds: Int, val metres: Int?)

/** The server's answer to a setup request. */
sealed interface SetupAnswer {
    /**
     * The server found [destination], and [targets] lead there; at least
     * one.  The server lists them with the nearest first.  [warnings] are
     * the server's sentences about the timetables that the targets come
     * from.  [origin] is the place that the server found for a start that
     * the user named; without one it is null, and the ways start at the
     * watch's position.  [walks] holds the way on foot to the ride of each
     * target that the server gave one for.
     */
    data class Found(
        val destination: FoundPlace,
        val targets: List<Target>,
        val warnings: List<String>,
        val origin: FoundPlace? = null,
        val walks: Map<Target, WalkToRide> = emptyMap(),
    ) : SetupAnswer

    /** The server found no place, or no way there that it can make a target of.  [reason] is its sentence. */
    data class NothingFound(val reason: String) : SetupAnswer
}

/**
 * Asks the departsync server at the address [server] for the targets that
 * lead to a destination.  The requests carry [accessToken] unless it is
 * empty.
 */
class SetupClient(private val server: String, private val accessToken: String = "") {
    /**
     * The targets that lead to the place that [destination] names.  The
     * ways start at the place that [origin] names, or at [watchPosition]
     * when it is null.  The server searches for both places near
     * [watchPosition].  Throws an IOException when the server cannot be
     * reached or answers with a status other than 200 and 404, and an
     * IllegalArgumentException when the answer is not in the expected form.
     */
    suspend fun targets(watchPosition: Position, destination: String, origin: String?): SetupAnswer {
        // The position and the places go in the body: an address is written to logs on the way.
        val connection = URL("$server/v1/setup").openConnection() as HttpURLConnection
        val body = try {
            answerBody(
                connection,
                accessToken,
                post = JSON.encodeToString(SetupRequest(watchPosition, destination, origin)),
                readTimeoutMillis = SETUP_READ_TIMEOUT_MILLIS,
            )
        } catch (e: StatusException) {
            if (e.status != HttpURLConnection.HTTP_NOT_FOUND) throw e
            return SetupAnswer.NothingFound(JSON.decodeFromString<ErrorFile>(e.body).error)
        }
        val file = JSON.decodeFromString<SetupFile>(body)
        if (file.targets.isEmpty()) throw SerializationException("the answer holds no target")
        // A server that does not know the origin makes the targets from the watch's position.  Its answer names no origin.
        if (origin != null && file.origin == null) throw SerializationException("the answer names no origin")
        // Each entry is a target, and it holds the walk to the target's ride besides.
        val found = file.targets.map { JSON.decodeFromJsonElement<TargetFile>(it).toTarget() to JSON.decodeFromJsonElement<WalkFile>(it) }
        return SetupAnswer.Found(
            destination = FoundPlace(file.destination.name, file.destination.address),
            targets = found.map { (target, _) -> target },
            warnings = file.warnings,
            origin = file.origin?.let { FoundPlace(it.name, it.address) },
            walks = found.mapNotNull { (target, walk) ->
                // A time below 0 is no time.  A length below 0 is no length.
                walk.walkSeconds?.takeIf { it >= 0 }?.let { target to WalkToRide(it, walk.walkMetres?.takeIf { metres -> metres >= 0 }) }
            }.toMap(),
        )
    }
}

// The server asks its place search and then its routing service, and gives
// up on each after 10 seconds.
private const val SETUP_READ_TIMEOUT_MILLIS = 25_000

// The server's name for the watch's position is `from`.  A request without
// an origin leaves that field out.
@Serializable
private data class SetupRequest(val from: Position, val destination: String, val origin: String? = null)

@Serializable
private data class SetupFile(
    val destination: PlaceFile,
    val targets: List<JsonElement>,
    val warnings: List<String> = emptyList(),
    val origin: PlaceFile? = null,
)

/** What an entry of the answer's targets holds besides the target.  A server from before the fields leaves them out. */
@Serializable
private data class WalkFile(val walkSeconds: Int? = null, val walkMetres: Int? = null)

@Serializable
private data class PlaceFile(val name: String, val address: String = "")

@Serializable
private data class ErrorFile(val error: String)
