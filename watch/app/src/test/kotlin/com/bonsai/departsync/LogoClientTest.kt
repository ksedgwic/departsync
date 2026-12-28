package com.bonsai.departsync

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

/** The client against a stand-in for the server on this machine. */
class LogoClientTest {
    private val requests = CopyOnWriteArrayList<String>()
    private val authorizations = CopyOnWriteArrayList<String?>()
    private var status = 200
    private var body = ByteArray(0)
    private var location: String? = null

    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { exchange ->
            authorizations += exchange.requestHeaders.getFirst("Authorization")
            requests += "${exchange.requestMethod} ${exchange.requestURI}"
            // A redirect leads to "/elsewhere", which answers with the body.
            val elsewhere = exchange.requestURI.path == "/elsewhere"
            if (!elsewhere) location?.let { exchange.responseHeaders.add("Location", it) }
            // A length of 0 would say that the length is not known.
            exchange.sendResponseHeaders(if (elsewhere) 200 else status, if (body.isEmpty()) -1 else body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        start()
    }

    private val address = "http://127.0.0.1:${server.address.port}"
    private val client = LogoClient(address)

    @After
    fun stopServer() = server.stop(0)

    @Test
    fun itAsksForTheAgencysLogoAndGivesTheFilesBytes() {
        // Bytes that are no text: the answer is not read as one.
        body = ByteArray(300) { (it * 7).toByte() }

        val logo = runBlocking { client.fetch("BA") }

        assertEquals(listOf("GET /v1/logo?agency=BA"), requests)
        assertArrayEquals(body, logo)
        assertEquals(listOf<String?>(null), authorizations)
    }

    @Test
    fun theRequestCarriesTheAccessToken() {
        body = byteArrayOf(1, 2, 3)

        runBlocking { LogoClient(address, "test-token").fetch("BA") }

        assertEquals(listOf<String?>("Bearer test-token"), authorizations)
    }

    @Test
    fun anAgencyWithoutALogoAtTheServerGivesNull() {
        status = 404
        body = """{"error":"this server has no logo for the agency"}""".toByteArray()

        assertNull(runBlocking { client.fetch("SF") })
        assertEquals(listOf("GET /v1/logo?agency=SF"), requests)
    }

    @Test
    fun anotherStatusIsAnError() {
        for (other in listOf(400, 401, 500, 503)) {
            status = other
            body = """{"error":"no"}""".toByteArray()

            val thrown = assertThrows(StatusException::class.java) { runBlocking { client.fetch("BA") } }
            assertEquals(other, thrown.status)
        }
    }

    @Test
    fun anAnswerOfTheLargestSizeIsTaken() {
        body = ByteArray(MAX_LOGO_BYTES) { 1 }

        assertEquals(MAX_LOGO_BYTES, runBlocking { client.fetch("BA") }?.size)
    }

    @Test
    fun anAnswerAboveTheLargestSizeIsAnError() {
        body = ByteArray(MAX_LOGO_BYTES + 1) { 1 }

        assertThrows(IOException::class.java) { runBlocking { client.fetch("BA") } }
    }

    @Test
    fun aRedirectIsNotFollowed() {
        status = 302
        location = "/elsewhere"
        body = byteArrayOf(1, 2, 3)

        val thrown = assertThrows(StatusException::class.java) { runBlocking { LogoClient(address, "test-token").fetch("BA") } }

        assertEquals(302, thrown.status)
        assertEquals(listOf("GET /v1/logo?agency=BA"), requests)
    }

    @Test
    fun aServerThatIsNotThereIsAnError() {
        server.stop(0)

        assertThrows(IOException::class.java) { runBlocking { client.fetch("BA") } }
    }

    @Test
    fun theAgencysCodeIsEscapedInTheRequest() {
        body = byteArrayOf(1)

        runBlocking { client.fetch("B A&stop=1") }

        assertEquals(listOf("GET /v1/logo?agency=B+A%26stop%3D1"), requests)
    }
}
