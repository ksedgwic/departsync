package com.bonsai.departsync

import kotlinx.serialization.Serializable
import java.net.HttpURLConnection
import java.net.URL

/**
 * Asks the departsync server at the address [server] for walking routes.  The
 * requests carry [accessToken] unless it is empty.
 */
class WalkClient(private val server: String, private val accessToken: String = "") {
    /**
     * The walking route from [from] to [to].  Throws an IOException when the
     * server cannot be reached or does not answer with 200, and a
     * SerializationException when the answer is not in the expected form.
     */
    suspend fun route(from: Position, to: Position): WalkAnswer {
        // The places go in the body: an address is written to logs on the way.
        val connection = URL("$server/v1/walk").openConnection() as HttpURLConnection
        val body = answerBody(connection, accessToken, post = JSON.encodeToString(WalkRequest(from, to)))
        return JSON.decodeFromString<WalkAnswer>(body)
    }
}

@Serializable
private data class WalkRequest(val from: Position, val to: Position)
