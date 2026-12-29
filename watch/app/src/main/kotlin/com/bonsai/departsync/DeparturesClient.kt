package com.bonsai.departsync

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Asks the departsync server at the address [server] for departures.  The
 * requests carry [accessToken] unless it is empty.
 */
class DeparturesClient(private val server: String, private val accessToken: String = "") {
    /**
     * The departures of [target]'s lines at its stops.  Throws an IOException
     * when the server cannot be reached or does not answer with 200, and a
     * SerializationException when the answer is not in the expected form.
     */
    suspend fun fetch(target: Target): DeparturesAnswer {
        val query = listOf(
            "agency" to target.agency,
            "stop" to target.stopIds.joinToString(","),
            "lines" to target.lines.keys.joinToString(","),
        ).joinToString("&") { (name, value) -> "$name=${URLEncoder.encode(value, "UTF-8")}" }

        val connection = URL("$server/v1/departures?$query").openConnection() as HttpURLConnection
        return JSON.decodeFromString<DeparturesAnswer>(answerBody(connection, accessToken))
    }
}
