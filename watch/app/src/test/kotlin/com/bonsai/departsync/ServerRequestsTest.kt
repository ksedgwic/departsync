package com.bonsai.departsync

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

/** The dial's requests against a stand-in for the server on this machine. */
class ServerRequestsTest {
    private val target = RICHMOND_FROM_19TH_STREET
    private val requests = CopyOnWriteArrayList<String>()
    private var body = ""

    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { exchange ->
            val sent = exchange.requestBody.readBytes().decodeToString()
            requests += "${exchange.requestMethod} ${exchange.requestURI} ${exchange.requestHeaders.getFirst("Authorization")} $sent"
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        start()
    }

    private val dial = serverRequests("http://127.0.0.1:${server.address.port}", "s3cret", target)

    @After
    fun stopServer() = server.stop(0)

    @Test
    fun theDeparturesRequestIsForTheTargetsStopAndLines() {
        body = """{"server_time": 1798163500, "departures": [{"line": "Red-N", "time": 1798163900}]}"""

        val answer = runBlocking { dial.fetch() }

        assertEquals(listOf("GET /v1/departures?agency=BA&stop=900201&lines=Red-N%2COrange-N Bearer s3cret "), requests)
        assertEquals(listOf(TimedDeparture("Red-N", 1798163900)), answer.departures)
    }

    @Test
    fun theWalkRequestIsFromThePositionToTheTargetsEntrance() {
        body = """{"seconds": 298, "metres": 371}"""

        val answer = runBlocking { dial.route(Position(37.811034, -122.26538)) }

        assertEquals(
            listOf(
                "POST /v1/walk Bearer s3cret " +
                    """{"from":{"latitude":37.811034,"longitude":-122.26538},"to":{"latitude":37.808983,"longitude":-122.26786}}""",
            ),
            requests,
        )
        assertEquals(WalkAnswer(298), answer)
    }
}
