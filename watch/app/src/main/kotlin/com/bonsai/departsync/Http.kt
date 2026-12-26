package com.bonsai.departsync

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.HttpURLConnection

/**
 * The body of the server's answer to the request on [connection]: a POST of
 * the JSON text [post], or a GET without one.  The request carries
 * [accessToken] unless it is empty.  Throws an IOException when the server
 * cannot be reached or does not answer with 200.
 */
internal suspend fun answerBody(
    connection: HttpURLConnection,
    accessToken: String,
    post: String? = null,
): String = withContext(Dispatchers.IO) {
    // Cancelling the coroutine does not end a connection that waits for
    // the network.  Closing the connection does.  The closer runs at once
    // up to its wait, so that it is waiting before the request is made.
    val closer = launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            connection.disconnect()
        }
    }
    try {
        ensureActive()
        connection.connectTimeout = CONNECT_TIMEOUT_MILLIS
        connection.readTimeout = READ_TIMEOUT_MILLIS
        // The token and a walk request's places go to the server's address
        // and to no other.
        connection.instanceFollowRedirects = false
        if (accessToken.isNotEmpty()) connection.setRequestProperty("Authorization", "Bearer $accessToken")
        if (post != null) {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(post.toByteArray()) }
        }
        val status = connection.responseCode
        if (status != HttpURLConnection.HTTP_OK) throw IOException("the server answered with status $status")
        connection.inputStream.use { it.readBytes() }.decodeToString()
    } catch (e: IOException) {
        // A request that was cancelled has not failed.
        ensureActive()
        throw e
    } finally {
        closer.cancel()
    }
}

private const val CONNECT_TIMEOUT_MILLIS = 10_000

// The server gives up on its feed source or its routing service after 10
// seconds and then answers with an error.
private const val READ_TIMEOUT_MILLIS = 15_000

// The server may add fields to its answers.
internal val JSON = Json { ignoreUnknownKeys = true }
