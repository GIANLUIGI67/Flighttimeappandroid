package it.grg.flighttimeapp.crewjobs

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Runs the Kotlin importer on every file in docs/crew-jobs/fixtures (copied to
 * src/test/resources/crew_jobs_fixtures) and compares with each `.expected.json` field by field.
 */
class LogbookImporterFixturesTest {

    private val dir: File = File(javaClass.classLoader!!.getResource("crew_jobs_fixtures")!!.toURI())

    private fun check(name: String) {
        val raw = File(dir, name).readBytes()
        val exp = JsonParser.parseString(File(dir, "$name.expected.json").readText()).asJsonObject
        val got = LogbookImporter.import(raw)
        assertEquals("$name delimiter", exp["delimiter"].asString, got.delimiter)
        assertEquals("$name unit", exp["unit"].asString, got.unit)
        assertEquals("$name flights", exp["flights"].asInt, got.flights)
        assertEquals("$name totalHours", exp["totalHours"].asDouble, got.totalHours, 0.0)
        val entries = exp["entries"].asJsonArray.map { it as JsonObject }
        assertEquals("$name entry count", entries.size, got.entries.size)
        entries.forEachIndexed { i, e ->
            val g = got.entries[i]
            assertEquals("$name entry $i type", e["type"].asString, g.type)
            assertEquals("$name entry $i position", e["position"].asString, g.position)
            assertEquals("$name entry $i hours", e["hours"].asDouble, g.hours, 0.0)
        }
    }

    @Test fun foreflight() = check("foreflight.csv")
    @Test fun genericComma() = check("generic_comma.csv")
    @Test fun logtenTabHmm() = check("logten_tab_hmm.txt")
    @Test fun mccSemicolonMinutes() = check("mcc_semicolon_minutes.csv")
    @Test fun noPicSicBom() = check("no_pic_sic_bom.csv")

    @Test
    fun everyFixtureHasExpectedAndPasses() {
        val inputs = dir.listFiles()!!.map { it.name }.filter { !it.endsWith(".expected.json") }.sorted()
        assertEquals(5, inputs.size)
        inputs.forEach { check(it) }
    }

    @Test
    fun rolesFlagAndDefaultPosition() {
        val raw = File(dir, "no_pic_sic_bom.csv").readBytes()
        val res = LogbookImporter.import(raw, defaultPosition = "FO")
        assertFalse(res.hasRoles)
        assertEquals(listOf("FO", "FO"), res.entries.map { it.position })
        assertTrue(LogbookImporter.import(File(dir, "generic_comma.csv").readBytes()).hasRoles)
    }

    @Test
    fun unitOverride() {
        val raw = File(dir, "mcc_semicolon_minutes.csv").readBytes()
        val res = LogbookImporter.import(raw, unit = LogbookImporter.ImportUnit.DECIMAL)
        assertEquals("decimal", res.unit)
        assertEquals(840.0, res.totalHours, 0.0)
    }

    @Test
    fun utf16WithBom() {
        val text = "Type,Hours\nA320,1.5\n"
        val bytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE)
        val res = LogbookImporter.import(bytes)
        assertEquals(listOf(HoursEntry("A320", "OTHER", 1.5)), res.entries)
    }

    @Test(expected = LogbookImporter.NoHeaderException::class)
    fun noHeader() {
        LogbookImporter.import("a,b\n1,2\n".toByteArray())
    }
}
