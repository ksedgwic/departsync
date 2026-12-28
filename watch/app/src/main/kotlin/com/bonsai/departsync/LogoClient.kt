package com.bonsai.departsync

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** The server takes no larger logo file, and the app reads no larger answer. */
internal const val MAX_LOGO_BYTES = 64 * 1024

/**
 * Asks the departsync server at the address [server] for the agencies'
 * logos.  The requests carry [accessToken] unless it is empty.
 */
class LogoClient(private val server: String, private val accessToken: String = "") {
    /**
     * The logo of the agency with the code [agency] as the bytes of a PNG
     * file, or null when the server has no logo for the agency.  Throws an
     * IOException when the server cannot be reached, when it answers with
     * a status other than 200 and 404, and when its answer has more than
     * [MAX_LOGO_BYTES].
     */
    suspend fun fetch(agency: String): ByteArray? {
        val query = "agency=${URLEncoder.encode(agency, "UTF-8")}"
        val connection = URL("$server/v1/logo?$query").openConnection() as HttpURLConnection
        return try {
            answerBytes(connection, accessToken, maxBytes = MAX_LOGO_BYTES)
        } catch (e: StatusException) {
            if (e.status == HttpURLConnection.HTTP_NOT_FOUND) null else throw e
        }
    }
}
