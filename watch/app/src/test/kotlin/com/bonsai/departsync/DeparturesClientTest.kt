package com.bonsai.departsync

import com.bonsai.departsync.dial.Line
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
class DeparturesClientTest {
    private val target = Target(
        listOf("19th Street", "Oakland"), "BART", "Richmond", "BA", listOf("900201"),
        mapOf("Red-N" to Line(0xFFE53935), "Orange-N" to Line(0xFFFB8C00)),
        Position(37.8, -122.27), secondsToPlatform = 96,
    )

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
            requests += "${exchange.requestMethod} ${exchange.requestURI}"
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

    private val client = DeparturesClient("http://127.0.0.1:${server.address.port}")

    @After
    fun stopServer() {
        release.countDown()
        server.stop(0)
    }

    @Test
    fun aLineNameWithASpaceOrASlashIsEscapedInTheRequest() {
        body = """{"server_time": 1798163500, "departures": [{"line": "Hollis/Holi", "time": 1798163900}]}"""
        val lines = mapOf("Blue Line" to Line(0xFF1E88E5), "Hollis/Holi" to Line(0xFF43A047))

        val answer = runBlocking { client.fetch(target.copy(lines = lines)) }

        assertEquals(listOf("GET /v1/departures?agency=BA&stop=900201&lines=Blue+Line%2CHollis%2FHoli"), requests)
        assertEquals(listOf(TimedDeparture("Hollis/Holi", 1798163900)), answer.departures)
    }

    @Test
    fun itAsksForTheTargetsStopAndLinesAndReadsTheAnswer() {
        body = """
            {
              "agency": "BA",
              "stop": "900201",
              "server_time": 1798163500,
              "feed_time": 1798163480,
              "departures": [
                {"line": "Red-N", "time": 1798163900, "trip": "1965411", "colour": "#f20000"},
                {"line": "Orange-N", "time": 1798164283, "trip": "1965530"}
              ]
            }
        """.trimIndent()

        val answer = runBlocking { client.fetch(target) }

        assertEquals(listOf("GET /v1/departures?agency=BA&stop=900201&lines=Red-N%2COrange-N"), requests)
        assertEquals(
            DeparturesAnswer(
                serverTime = 1798163500,
                feedTime = 1798163480,
                departures = listOf(TimedDeparture("Red-N", 1798163900, "#f20000"), TimedDeparture("Orange-N", 1798164283)),
            ),
            answer,
        )
    }

    @Test
    fun itAsksForEachStopOfAStationsTarget() {
        // The answer names the stops, and each departure its stop.  The app reads neither.
        body = """
            {
              "agency": "BA",
              "stops": ["900302", "900304"],
              "server_time": 1798163500,
              "feed_time": 1798163480,
              "departures": [
                {"stop": "900304", "line": "Yellow-S", "time": 1798163900, "trip": "1965411"},
                {"stop": "900302", "line": "Red-S", "time": 1798164283, "trip": "1965530"}
              ]
            }
        """.trimIndent()
        val fromTwoPlatforms = target.copy(
            stopIds = listOf("900302", "900304"),
            lines = mapOf("Red-S" to Line(0xFFE53935), "Yellow-S" to Line(0xFFFDD835)),
        )

        val answer = runBlocking { client.fetch(fromTwoPlatforms) }

        assertEquals(listOf("GET /v1/departures?agency=BA&stop=900302%2C900304&lines=Red-S%2CYellow-S"), requests)
        assertEquals(listOf(TimedDeparture("Yellow-S", 1798163900), TimedDeparture("Red-S", 1798164283)), answer.departures)
    }

    @Test
    fun aFeedWithoutATimeGivesNone() {
        body = """{"agency": "BA", "stop": "900201", "server_time": 1798163500, "feed_time": null, "departures": []}"""
        assertEquals(DeparturesAnswer(1798163500, null, emptyList()), runBlocking { client.fetch(target) })
    }

    @Test
    fun aClientWithAnAccessTokenSendsItWithEachRequest() {
        body = """{"server_time": 1798163500, "departures": []}"""
        val withToken = DeparturesClient("http://127.0.0.1:${server.address.port}", accessToken = "s3cret")

        runBlocking { withToken.fetch(target) }
        // The client without a token sends no such header.
        runBlocking { client.fetch(target) }

        assertEquals(listOf("Bearer s3cret", null), authorizations)
    }

    @Test
    fun aRedirectIsAnErrorAndIsNotFollowed() {
        status = 302
        location = "/elsewhere"
        body = """{"server_time": 1798163500, "departures": []}"""

        assertThrows(IOException::class.java) { runBlocking { client.fetch(target) } }
        assertEquals(1, requests.size)
    }

    @Test
    fun aStatusOtherThan200IsAnError() {
        status = 502
        body = """{"error": "the feed could not be fetched"}"""
        assertThrows(IOException::class.java) { runBlocking { client.fetch(target) } }
        // Also a status that is not an error for HTTP, with a body in the right form.
        status = 203
        body = """{"server_time": 1798163500, "feed_time": null, "departures": []}"""
        assertThrows(IOException::class.java) { runBlocking { client.fetch(target) } }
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
                    client.fetch(target)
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
        body = """{"departures": "none"}"""
        assertThrows(SerializationException::class.java) { runBlocking { client.fetch(target) } }
        body = "not JSON"
        assertThrows(SerializationException::class.java) { runBlocking { client.fetch(target) } }
    }

    @Test
    fun aServerThatIsNotThereIsAnError() {
        server.stop(0)
        assertThrows(IOException::class.java) { runBlocking { client.fetch(target) } }
    }
}
