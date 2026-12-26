package com.bonsai.departsync

import com.bonsai.departsync.dial.Line
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TargetTest {
    private val example = File("../local-target.example.json").readText()

    @Test
    fun theExampleFileHoldsTheSampleTarget() {
        assertEquals(RICHMOND_FROM_19TH_STREET, targetFromJson(example))
    }

    @Test
    fun aBlankTextIsNoTarget() {
        assertNull(targetFromJson(""))
        assertNull(targetFromJson(" \n"))
    }

    @Test
    fun aLineCanHaveANameForItsBox() {
        val target = targetFromJson(
            """
            {"stop": ["Main St & 1st St"], "via": "bus", "destination": "Harbor", "agency": "XX",
             "stopId": "55555", "lines": {"7": {"colour": "#87D2DF", "name": "7"}},
             "entrance": {"latitude": 37.81, "longitude": -122.27}, "secondsToPlatform": 0}
            """,
        )!!

        assertEquals(listOf("Main St & 1st St"), target.stop)
        assertEquals(mapOf("7" to Line(0xFF87D2DF, "7")), target.lines)
        assertEquals(Position(37.81, -122.27), target.entrance)
        assertEquals(0, target.secondsToPlatform)
    }

    @Test
    fun aColourThatIsNotSixHexDigitsIsRefused() {
        for (colour in listOf("f20000", "#f2000", "#f200000", "#g20000", "red")) {
            val error = assertThrows(IllegalArgumentException::class.java) {
                targetFromJson(example.replace("#f20000", colour))
            }
            assertTrue(error.message, error.message!!.contains("\"$colour\" of Red-N"))
        }
    }

    @Test
    fun aStopWithNoRowOrThreeRowsIsRefused() {
        for (rows in listOf("[]", """["19th", "Street", "Oakland"]""")) {
            assertThrows(IllegalArgumentException::class.java) {
                targetFromJson(example.replace("""["19th Street", "Oakland"]""", rows))
            }
        }
    }

    @Test
    fun aTargetWithoutLinesIsRefused() {
        val withoutLines = example.replace(Regex(""""lines": \{.*?\n  \}""", RegexOption.DOT_MATCHES_ALL), """"lines": {}""")
        assertTrue(withoutLines, withoutLines.contains(""""lines": {}"""))

        assertThrows(IllegalArgumentException::class.java) { targetFromJson(withoutLines) }
    }

    @Test
    fun aNegativeTimeToThePlatformIsRefused() {
        assertThrows(IllegalArgumentException::class.java) {
            targetFromJson(example.replace("\"secondsToPlatform\": 130", "\"secondsToPlatform\": -1"))
        }
    }

    @Test
    fun aMisspelledOrMissingKeyIsRefused() {
        assertThrows(IllegalArgumentException::class.java) { targetFromJson(example.replace("\"stopId\"", "\"stopID\"")) }
        assertThrows(IllegalArgumentException::class.java) { targetFromJson(example.replace("\"via\": \"BART\",", "")) }
    }

    @Test
    fun aTextThatIsNotJsonIsRefused() {
        assertThrows(IllegalArgumentException::class.java) { targetFromJson("19th Street") }
    }

    /** Fails when this machine has a `local-target.json` that the app could not start with. */
    @Test
    fun theTargetFileOfThisBuildIsATarget() {
        targetFromJson(BuildConfig.LOCAL_TARGET)
    }
}
