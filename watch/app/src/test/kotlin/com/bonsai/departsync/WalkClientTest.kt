package com.bonsai.departsync

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerializationException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The client against a stand-in for the server on this machine. */
class WalkClientTest {
    private val from = Position(37.811034, -122.26538)
    private val to = Position(37.808983, -122.26786)

    private val requests = CopyOnWriteArrayList<String>()
    private val authorizations = CopyOnWriteArrayList<String?>()
    private var status = 200
    private var body = ""
    private var location: String? = null
    private var holdMillis = 0L
    private val release = CountDownLatch(1)

    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { exchange ->
            authorizations += exchange.requestHeaders.getFirst("Authorization")
            val sent = exchange.requestBody.readBytes().decodeToString()
            requests += "${exchange.requestMethod} ${exchange.requestURI} ${exchange.requestHeaders.getFirst("Content-Type")} $sent"
            release.await(holdMillis, TimeUnit.MILLISECONDS)
            val bytes = body.toByteArray()
            // A redirect leads to "/elsewhere", which answers with the body.
            val elsewhere = exchange.requestURI.path == "/elsewhere"
            if (!elsewhere) location?.let { exchange.responseHeaders.add("Location", it) }
            exchange.sendResponseHeaders(if (elsewhere) 200 else status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        start()
    }

    private val client = WalkClient("http://127.0.0.1:${server.address.port}")

    @After
    fun stopServer() {
        release.countDown()
        server.stop(0)
    }

    @Test
    fun itSendsTheTwoPlacesInTheBodyAndReadsTheRoutesTime() {
        body = """{"seconds": 298, "metres": 371}"""

        val answer = runBlocking { client.route(from, to) }

        assertEquals(
            listOf(
                "POST /v1/walk application/json " +
                    """{"from":{"latitude":37.811034,"longitude":-122.26538},"to":{"latitude":37.808983,"longitude":-122.26786}}""",
            ),
            requests,
        )
        assertEquals(WalkAnswer(298), answer)
    }

    @Test
    fun aClientWithAnAccessTokenSendsItWithEachRequest() {
        body = """{"seconds": 298, "metres": 371}"""
        val withToken = WalkClient("http://127.0.0.1:${server.address.port}", accessToken = "s3cret")

        runBlocking { withToken.route(from, to) }
        // The client without a token sends no such header.
        runBlocking { client.route(from, to) }

        assertEquals(listOf("Bearer s3cret", null), authorizations)
    }

    @Test
    fun aRedirectIsAnErrorAndIsNotFollowed() {
        status = 302
        location = "/elsewhere"
        body = """{"seconds": 298, "metres": 371}"""

        assertThrows(IOException::class.java) { runBlocking { client.route(from, to) } }
        assertEquals(1, requests.size)
    }

    @Test
    fun aStatusOtherThan200IsAnError() {
        status = 404
        body = """{"error": "there is no walking route between the two places"}"""
        assertThrows(IOException::class.java) { runBlocking { client.route(from, to) } }
        // Also a status that is not an error for HTTP, with a body in the right form.
        status = 203
        body = """{"seconds": 298, "metres": 371}"""
        assertThrows(IOException::class.java) { runBlocking { client.route(from, to) } }
    }

    @Test
    fun aCancelledRequestEndsAtOnce() {
        // The stand-in holds its answer back for longer than the test waits.
        holdMillis = 20_000
        val started = System.nanoTime()
        var failure: Exception? = null
        runBlocking {
            val request = launch {
                try {
                    client.route(from, to)
                } catch (e: IOException) {
                    failure = e
                }
            }
            while (requests.isEmpty()) delay(10)
            request.cancelAndJoin()
        }
        val millis = (System.nanoTime() - started) / 1_000_000
        assertTrue("the request ended after $millis ms", millis < 5_000)
        // It ended as cancelled, not as failed.
        assertNull(failure)
    }

    @Test
    fun anAnswerInAnotherFormIsAnError() {
        body = """{"metres": 371}"""
        assertThrows(SerializationException::class.java) { runBlocking { client.route(from, to) } }
        body = """{"seconds": "soon"}"""
        assertThrows(SerializationException::class.java) { runBlocking { client.route(from, to) } }
        body = "not JSON"
        assertThrows(SerializationException::class.java) { runBlocking { client.route(from, to) } }
    }

    @Test
    fun aServerThatIsNotThereIsAnError() {
        server.stop(0)
        assertThrows(IOException::class.java) { runBlocking { client.route(from, to) } }
    }
}
