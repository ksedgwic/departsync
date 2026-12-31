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

private const val TARGET = """{
    "stop": ["Broadway", "& 17th St"], "via": "bus", "destination": "Jack London Square",
    "agency": "AC", "stopId": "50958", "stopIds": ["50958"],
    "lines": {"12": {"colour": "#87d2df", "name": "12"}, "Blue Line": {"colour": "#0000ff"}},
    "entrance": {"latitude": 37.806323, "longitude": -122.270078}, "secondsToPlatform": 0
}"""

private const val PLACE = """{"name": "Jack London Square", "address": "472 Water St, Oakland",
    "place": {"latitude": 37.7949, "longitude": -122.2764}}"""

/** The client against a stand-in for the server on this machine. */
class SetupClientTest {
    private val from = Position(37.8113, -122.2662)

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
            // An answer without a body has the length -1 for this server.
            exchange.sendResponseHeaders(if (elsewhere) 200 else status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        start()
    }

    private val client = SetupClient("http://127.0.0.1:${server.address.port}")

    private fun ask() = runBlocking { client.targets(from, "jack london square", origin = null) }

    @After
    fun stopServer() {
        release.countDown()
        server.stop(0)
    }

    @Test
    fun itSendsThePositionAndTheDestinationInTheBodyAndReadsThePlaceAndTheTargets() {
        body = """{"destination": $PLACE, "targets": [$TARGET], "warnings": ["The timetable of AC ended on 2027-04-03."]}"""

        val answer = ask()

        assertEquals(
            listOf(
                "POST /v1/setup application/json " +
                    """{"from":{"latitude":37.8113,"longitude":-122.2662},"destination":"jack london square"}""",
            ),
            requests,
        )
        val target = Target(
            stop = listOf("Broadway", "& 17th St"),
            via = "bus",
            destination = "Jack London Square",
            agency = "AC",
            stopIds = listOf("50958"),
            lines = mapOf("12" to Line(0xFF87D2DF, "12"), "Blue Line" to Line(0xFF0000FF)),
            entrance = Position(37.806323, -122.270078),
            secondsToPlatform = 0,
        )
        assertEquals(
            SetupAnswer.Found(
                FoundPlace("Jack London Square", "472 Water St, Oakland"),
                listOf(target),
                listOf("The timetable of AC ended on 2027-04-03."),
            ),
            answer,
        )
    }

    /** [TARGET] at another stop, with [fields] besides: the text of further fields, each with a comma before it. */
    private fun targetAt(stopId: String, fields: String) = TARGET.replace("50958", stopId).trimEnd().dropLast(1) + fields + "}"

    @Test
    fun itReadsTheWalkToTheRideOfEachTargetThatHasOne() {
        val withBoth = targetAt("1", """, "walkSeconds": 420, "walkMetres": 510""")
        val withTheTime = targetAt("2", """, "walkSeconds": 0""")
        val without = targetAt("3", "")
        // A time below 0 is no time, and the length does not stand without the time.  A length below 0 is no length.
        val noTime = targetAt("4", """, "walkSeconds": -1, "walkMetres": 30""")
        val noLength = targetAt("5", """, "walkSeconds": 60, "walkMetres": -30""")
        val alone = targetAt("6", """, "walkMetres": 30""")
        body = """{"destination": $PLACE, "targets": [$withBoth, $withTheTime, $without, $noTime, $noLength, $alone]}"""

        val answer = ask() as SetupAnswer.Found

        assertEquals(listOf("1", "2", "3", "4", "5", "6"), answer.targets.map { it.stopIds.single() })
        assertEquals(
            mapOf("1" to WalkToRide(420, 510), "2" to WalkToRide(0, null), "5" to WalkToRide(60, null)),
            answer.walks.mapKeys { (target, _) -> target.stopIds.single() },
        )
    }

    @Test
    fun withAStartPlaceItSendsTheOriginAndReadsThePlaceThatTheServerFound() {
        body = """{"origin": {"name": "Oakland Main Library", "address": "125 14th St, Oakland",
            "place": {"latitude": 37.8011, "longitude": -122.2634}},
            "destination": $PLACE, "targets": [$TARGET], "warnings": []}"""

        val answer = runBlocking { client.targets(from, "jack london square", origin = "main library") } as SetupAnswer.Found

        assertEquals(
            listOf(
                "POST /v1/setup application/json " +
                    """{"from":{"latitude":37.8113,"longitude":-122.2662},"destination":"jack london square","origin":"main library"}""",
            ),
            requests,
        )
        assertEquals(FoundPlace("Oakland Main Library", "125 14th St, Oakland"), answer.origin)
        assertEquals(FoundPlace("Jack London Square", "472 Water St, Oakland"), answer.destination)
    }

    @Test
    fun anAnswerWithoutTheOriginToARequestWithOneIsNotUsed() {
        // A server that does not know the field makes the targets from the watch's position.
        body = """{"destination": $PLACE, "targets": [$TARGET], "warnings": []}"""

        assertThrows(SerializationException::class.java) {
            runBlocking { client.targets(from, "jack london square", origin = "main library") }
        }
    }

    @Test
    fun theTargetsKeepTheServersOrderAndAPlaceNeedsNoAddress() {
        val second = TARGET.replace("50958", "53888").replace("Broadway", "Uptown")
        body = """{"destination": {"name": "Work", "place": {"latitude": 37.7949, "longitude": -122.2764}},
            "targets": [$second, $TARGET], "warnings": [], "added later": 1}"""

        val answer = ask() as SetupAnswer.Found

        assertEquals(FoundPlace("Work", ""), answer.destination)
        assertEquals(listOf(listOf("53888"), listOf("50958")), answer.targets.map { it.stopIds })
        assertEquals(emptyList<String>(), answer.warnings)
    }

    @Test
    fun aTargetOfAStationHasEachOfItsStops() {
        val station = TARGET.replace(""""stopIds": ["50958"]""", """"stopIds": ["50958", "50959"]""")
        // Without `stopIds`, as a server answers that gives a target one stop.
        val oneStop = TARGET.replace(""", "stopIds": ["50958"]""", "")
        assertTrue(station != TARGET && oneStop != TARGET)
        body = """{"destination": $PLACE, "targets": [$station, $oneStop], "warnings": []}"""

        val answer = ask() as SetupAnswer.Found

        assertEquals(listOf(listOf("50958", "50959"), listOf("50958")), answer.targets.map { it.stopIds })
    }

    @Test
    fun aClientWithAnAccessTokenSendsItWithEachRequest() {
        body = """{"destination": $PLACE, "targets": [$TARGET], "warnings": []}"""
        val withToken = SetupClient("http://127.0.0.1:${server.address.port}", accessToken = "s3cret")

        runBlocking { withToken.targets(from, "work", origin = null) }
        // The client without a token sends no such header.
        ask()

        assertEquals(listOf("Bearer s3cret", null), authorizations)
    }

    @Test
    fun theStatus404WithTheServersSentenceSaysThatNothingWasFound() {
        status = 404
        body = """{"error": "no place was found for the destination"}"""

        assertEquals(SetupAnswer.NothingFound("no place was found for the destination"), ask())
    }

    @Test
    fun ofALongErrorOnlyTheStartIsRead() {
        status = 404
        // The server's sentences are short.  This one would be read whole without the limit.
        body = """{"error": "${"no place ".repeat(400)}"}"""

        assertThrows(SerializationException::class.java) { ask() }
    }

    @Test
    fun theStatus404WithoutTheServersSentenceIsAnError() {
        // A server that does not have the call answers so, and so can a web server on the way.
        status = 404
        body = ""
        assertThrows(SerializationException::class.java) { ask() }
        body = "<html>404 Not Found</html>"
        assertThrows(SerializationException::class.java) { ask() }
        body = """{"message": "not found"}"""
        assertThrows(SerializationException::class.java) { ask() }
    }

    @Test
    fun aStatusOtherThan200And404IsAnError() {
        body = """{"error": "this server has fetched no timetable yet"}"""
        for (other in listOf(400, 401, 502, 503)) {
            status = other
            assertThrows("$other", IOException::class.java) { ask() }
        }
        // Also a status that is not an error for HTTP, with a body in the right form.
        status = 203
        body = """{"destination": $PLACE, "targets": [$TARGET], "warnings": []}"""
        assertThrows(IOException::class.java) { ask() }
    }

    @Test
    fun aRedirectIsAnErrorAndIsNotFollowed() {
        status = 302
        location = "/elsewhere"
        body = """{"destination": $PLACE, "targets": [$TARGET], "warnings": []}"""

        assertThrows(IOException::class.java) { ask() }
        assertEquals(1, requests.size)
    }

    @Test
    fun anAnswerInAnotherFormIsAnError() {
        for (other in listOf(
            "not JSON",
            """{"targets": [$TARGET], "warnings": []}""",
            """{"destination": $PLACE, "warnings": []}""",
            """{"destination": $PLACE, "targets": [{"stop": ["Broadway"]}], "warnings": []}""",
            """{"destination": "Jack London Square", "targets": [$TARGET], "warnings": []}""",
        )) {
            body = other
            assertThrows(other, SerializationException::class.java) { ask() }
        }
    }

    @Test
    fun anAnswerWithoutATargetIsAnError() {
        // The server answers with 404 when it has no target to give.
        body = """{"destination": $PLACE, "targets": [], "warnings": []}"""
        assertThrows(IllegalArgumentException::class.java) { ask() }
    }

    @Test
    fun anAnswerWithATargetThatTheAppCannotShowIsAnError() {
        for ((old, new) in listOf(
            "#87d2df" to "light blue",
            """["Broadway", "& 17th St"]""" to """["Broadway", "&", "17th St"]""",
            "\"secondsToPlatform\": 0" to "\"secondsToPlatform\": -1",
            // No stop: under neither name, and under a name that the app does not know.
            """ "stopId": "50958", "stopIds": ["50958"],""" to "",
            """ "stopId": "50958", "stopIds": ["50958"],""" to """ "stopID": "50958",""",
            """"stopIds": ["50958"]""" to """"stopIds": []""",
        )) {
            assertTrue(old, TARGET.contains(old))
            body = """{"destination": $PLACE, "targets": [$TARGET, ${TARGET.replace(old, new)}], "warnings": []}"""
            assertThrows(new, IllegalArgumentException::class.java) { ask() }
        }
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
                    client.targets(from, "work", origin = null)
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
    fun aServerThatIsNotThereIsAnError() {
        server.stop(0)
        assertThrows(IOException::class.java) { ask() }
    }
}
