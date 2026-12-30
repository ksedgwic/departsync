package com.bonsai.departsync

import com.bonsai.departsync.dial.Line
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TargetTest {
    private val example = File("../local-targets.example.json").readText()

    /** [example] with the first [old] in it replaced by [new]. */
    private fun exampleWith(old: String, new: String): String {
        assertTrue(old, example.contains(old))
        return example.replaceFirst(old, new)
    }

    private fun assertRefused(json: String) {
        assertThrows(json, IllegalArgumentException::class.java) { targetsFromJson(json) }
    }

    @Test
    fun theExampleFileHoldsTheSampleTargets() {
        assertEquals(SAMPLE_TARGETS, targetsFromJson(example))
    }

    @Test
    fun aBlankTextIsNoTargetsFile() {
        assertNull(targetsFromJson(""))
        assertNull(targetsFromJson(" \n"))
    }

    @Test
    fun aFileHoldsItsTargetsInItsOrder() {
        val target = """{"stop": ["Main St & 1st St"], "via": "bus", "destination": "%s", "agency": "XX",
            "stopIds": ["55555", "55556"], "lines": {"7": {"colour": "#87D2DF", "name": "7"}},
            "entrance": {"latitude": 37.81, "longitude": -122.27}, "secondsToPlatform": 0}"""
        val targets = targetsFromJson("[${target.format("Harbor")}, ${target.format("Hills")}]")!!

        assertEquals(listOf("Harbor", "Hills"), targets.map { it.destination })
        val harbor = targets[0]
        assertEquals(listOf("Main St & 1st St"), harbor.stop)
        assertEquals(listOf("55555", "55556"), harbor.stopIds)
        assertEquals(mapOf("7" to Line(0xFF87D2DF, "7")), harbor.lines)
        assertEquals(Position(37.81, -122.27), harbor.entrance)
        assertEquals(0, harbor.secondsToPlatform)
    }

    @Test
    fun aFileWithOneStopIdForATargetIsRead() {
        // The form of a file from before a target could hold several stops.
        val older = example.replace(Regex(""""stopIds": \["(\d+)"]"""), """"stopId": "$1"""")
        assertTrue(older, older != example && !older.contains("stopIds"))

        assertEquals(SAMPLE_TARGETS, targetsFromJson(older))
    }

    @Test
    fun besideStopIdsAStopIdIsNotRead() {
        // The server's setup call gives both.
        val both = exampleWith(""""stopIds": ["900201"],""", """"stopId": "900203", "stopIds": ["900201"],""")

        assertEquals(SAMPLE_TARGETS, targetsFromJson(both))
    }

    @Test
    fun aTargetWithoutAStopIsRefused() {
        assertRefused(exampleWith(""""stopIds": ["900201"]""", """"stopIds": []"""))
        assertRefused(exampleWith(""""stopIds": ["900201"]""", """"stopId": "900201", "stopIds": []"""))
        assertRefused(exampleWith(""""stopIds": ["900201"],""", ""))
    }

    @Test
    fun aFileWithAnEmptyListHoldsNoTargets() {
        assertEquals(emptyList<Target>(), targetsFromJson("[]"))
        assertEquals(emptyList<Target>(), targetsFromJson(" [ ]\n"))
        // What is not a list holds no targets either, but it is no targets file.
        assertRefused("{}")
        assertRefused("null")
    }

    @Test
    fun aColourThatIsNotSixHexDigitsIsRefused() {
        for (colour in listOf("f20000", "#f2000", "#f200000", "#g20000", "red")) {
            val error = assertThrows(IllegalArgumentException::class.java) {
                targetsFromJson(exampleWith("#f20000", colour))
            }
            assertTrue(error.message, error.message!!.contains("\"$colour\" of Red-N"))
        }
    }

    @Test
    fun aStopWithNoRowOrThreeRowsIsRefused() {
        for (rows in listOf("[]", """["19th", "Street", "Oakland"]""")) {
            assertRefused(exampleWith("""["19th Street", "Oakland"]""", rows))
        }
    }

    @Test
    fun aTargetWithoutLinesIsRefused() {
        val lines = Regex(""""lines": \{.*?\n    \}""", RegexOption.DOT_MATCHES_ALL)
        val withoutLines = lines.replaceFirst(example, """"lines": {}""")
        assertTrue(withoutLines, withoutLines.contains(""""lines": {}"""))

        assertRefused(withoutLines)
    }

    @Test
    fun aNegativeTimeToThePlatformIsRefused() {
        assertRefused(exampleWith("\"secondsToPlatform\": 130", "\"secondsToPlatform\": -1"))
    }

    @Test
    fun aFaultInALaterTargetIsRefusedToo() {
        assertRefused(exampleWith("\"secondsToPlatform\": 0", "\"secondsToPlatform\": -1"))
        assertRefused(exampleWith("#ba68c8", "purple"))
    }

    @Test
    fun aMisspelledOrMissingKeyIsRefused() {
        assertRefused(exampleWith("\"stopIds\"", "\"stopIDs\""))
        // Also beside the key's older form: the misspelled key is not left unread.
        assertRefused(exampleWith(""""stopIds": ["900201"]""", """"stopId": "900201", "stopIDs": ["900201"]"""))
        assertRefused(exampleWith("\"via\": \"BART\",", ""))
    }

    @Test
    fun aTextThatIsNotAListOfTargetsIsRefused() {
        assertRefused("19th Street")
        // One target alone, as the file held it while the app had one target.
        val first = Regex("""\{\s*"stop".*?"secondsToPlatform": 130\s*\}""", RegexOption.DOT_MATCHES_ALL).find(example)!!.value
        assertEquals(1, targetsFromJson("[$first]")!!.size)
        assertRefused(first)
    }

    @Test
    fun theTextForTargetsIsReadBackAsTheSameTargets() {
        assertEquals(SAMPLE_TARGETS, targetsFromJson(targetsToJson(SAMPLE_TARGETS)))
        // One row for the stop, a line without a name, and a place south of the equator and east of Greenwich.
        val other = Target(
            stop = listOf("Quay \"A\" & 1st"),
            via = "ferry",
            destination = "Île d'Or",
            agency = "XX",
            stopIds = listOf("Q 1/2", "Q,3"),
            lines = mapOf("Blue Line" to Line(0xFF0000FF), "7" to Line(0xFF00000A, "7")),
            entrance = Position(-33.856784, 151.215297),
            secondsToPlatform = 45,
        )
        assertEquals(listOf(other), targetsFromJson(targetsToJson(listOf(other))))
    }

    @Test
    fun theTextForTargetsWritesAColourAsSixHexDigits() {
        val text = targetsToJson(listOf(TO_HARBOR.copy(lines = mapOf("7" to Line(0xFF00000A, "7"), "8" to Line(0xFFF29130)))))

        assertTrue(text, text.contains(""""7":{"colour":"#00000a","name":"7"}"""))
        assertTrue(text, text.contains(""""8":{"colour":"#f29130"}"""))
    }

    @Test
    fun theTextForTargetsHoldsTheStopsUnderStopIds() {
        val text = targetsToJson(listOf(TO_HARBOR, TO_HARBOR.copy(stopIds = listOf("55555", "55556"))))

        assertTrue(text, text.contains(""""stopIds":["55555"],"""))
        assertTrue(text, text.contains(""""stopIds":["55555","55556"],"""))
        assertFalse(text, text.contains("\"stopId\""))
    }

    @Test
    fun aTargetTakesTheColoursOfItsLinesThatAreGiven() {
        val target = TO_HARBOR.copy(lines = mapOf("7" to Line(0xFF87D2DF, "7"), "N" to Line(0xFFC41F51, "N"), "Red-N" to Line(0xFFF20000)))

        val recoloured = target.withColours(mapOf("N" to 0xFF002F87, "Red-N" to 0xFFFF0000, "9" to 0xFF123456))

        // A line keeps its name and its place.  A line that is not given keeps its colour, and no line is added.
        assertEquals(
            listOf("7" to Line(0xFF87D2DF, "7"), "N" to Line(0xFF002F87, "N"), "Red-N" to Line(0xFFFF0000)),
            recoloured.lines.toList(),
        )
        assertEquals(target, recoloured.copy(lines = target.lines))
        // With the colours that it has, and with none, it is the same target.
        assertEquals(target, target.withColours(mapOf("N" to 0xFFC41F51, "7" to 0xFF87D2DF)))
        assertEquals(target, target.withColours(emptyMap()))
    }

    @Test
    fun targetsThatDifferInTheColoursOfTheirLinesAloneAreEqualWithoutThem() {
        val target = TO_HARBOR.copy(lines = mapOf("7" to Line(0xFF87D2DF, "7"), "N" to Line(0xFFC41F51, "N")))
        val without = target.withoutColours()

        assertEquals(without, target.withColours(mapOf("N" to 0xFF002F87)).withoutColours())
        assertEquals(without, target.withColours(mapOf("7" to 0xFF000001, "N" to 0xFFFFFFFF)).withoutColours())
        // Nothing but the colours is left out.
        assertEquals(target, without.withColours(mapOf("7" to 0xFF87D2DF, "N" to 0xFFC41F51)))
        val others = listOf(
            target.copy(lines = mapOf("7" to Line(0xFF87D2DF, "7"), "N" to Line(0xFFC41F51, "M"))),
            target.copy(lines = mapOf("7" to Line(0xFF87D2DF, "7"))),
            target.copy(lines = mapOf("7" to Line(0xFF87D2DF, "7"), "M" to Line(0xFFC41F51, "N"))),
            target.copy(destination = "Hills"),
            target.copy(stopIds = listOf("55556")),
            target.copy(agency = "YY"),
            target.copy(stop = listOf("Market")),
            target.copy(via = "ferry"),
            target.copy(entrance = MARKET),
            target.copy(secondsToPlatform = 5),
        )
        for (other in others) assertFalse("$other", without == other.withoutColours())
    }

    /** Fails when this machine has a `local-targets.json` that the app could not start with. */
    @Test
    fun theTargetsFileOfThisBuildCanBeRead() {
        targetsFromJson(BuildConfig.LOCAL_TARGETS)
    }
}
