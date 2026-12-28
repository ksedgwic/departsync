package com.bonsai.departsync

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection

/** The server answered with [status], which is not 200.  [body] is the start of what it sent with it. */
internal class StatusException(val status: Int, val body: String) : IOException("the server answered with status $status")

/**
 * The body of the server's answer to the request on [connection]: a POST of
 * the JSON text [post], or a GET without one.  The request carries
 * [accessToken] unless it is empty.  The answer is waited for
 * [readTimeoutMillis].  Throws an IOException when the server cannot be
 * reached, and a [StatusException] when it does not answer with 200.
 */
internal suspend fun answerBody(
    connection: HttpURLConnection,
    accessToken: String,
    post: String? = null,
    readTimeoutMillis: Int = READ_TIMEOUT_MILLIS,
): String = answerBytes(connection, accessToken, post, readTimeoutMillis).decodeToString()

/**
 * The body of the server's answer as [answerBody] gives it, in bytes.  A
 * body of more than [maxBytes] is not read to its end: it is an
 * IOException.
 */
internal suspend fun answerBytes(
    connection: HttpURLConnection,
    accessToken: String,
    post: String? = null,
    readTimeoutMillis: Int = READ_TIMEOUT_MILLIS,
    maxBytes: Int? = null,
): ByteArray = withContext(Dispatchers.IO) {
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
        connection.readTimeout = readTimeoutMillis
        // The token and a request's places go to the server's address and
        // to no other.
        connection.instanceFollowRedirects = false
        if (accessToken.isNotEmpty()) connection.setRequestProperty("Authorization", "Bearer $accessToken")
        if (post != null) {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(post.toByteArray()) }
        }
        val status = connection.responseCode
        if (status != HttpURLConnection.HTTP_OK) {
            throw StatusException(
                status,
                connection.errorStream?.use { startOf(it, MAX_ERROR_BYTES).decodeToString() }.orEmpty(),
            )
        }
        connection.inputStream.use { stream ->
            if (maxBytes == null) return@use stream.readBytes()
            // One byte more than the limit shows that the body is longer.
            val start = startOf(stream, maxBytes + 1)
            if (start.size > maxBytes) throw IOException("the server's answer has more than $maxBytes bytes")
            start
        }
    } catch (e: IOException) {
        // A request that was cancelled has not failed.
        ensureActive()
        throw e
    } finally {
        closer.cancel()
    }
}

/** The first [count] bytes of [stream], or all of them when it has fewer. */
private fun startOf(stream: InputStream, count: Int): ByteArray {
    val start = ByteArray(count)
    var length = 0
    while (length < start.size) {
        val read = stream.read(start, length, start.size - length)
        if (read < 0) break
        length += read
    }
    return start.copyOf(length)
}

private const val CONNECT_TIMEOUT_MILLIS = 10_000

// The server's errors are one short sentence; more than that is not read.
private const val MAX_ERROR_BYTES = 2_000

// The server gives up on its feed source or its routing service after 10
// seconds and then answers with an error.
private const val READ_TIMEOUT_MILLIS = 15_000

// The server may add fields to its answers.
internal val JSON = Json { ignoreUnknownKeys = true }
