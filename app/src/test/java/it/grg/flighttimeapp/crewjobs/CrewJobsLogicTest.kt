package it.grg.flighttimeapp.crewjobs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CrewJobsLogicTest {

    private val entries = listOf(
        HoursEntry(" a320 ", "CPT", 1000.0),
        HoursEntry("A320", "FO", 500.0),
        HoursEntry("A320", "cpt", 250.5),
        HoursEntry("B738", "FO", 300.0),
        HoursEntry("", "OTHER", 0.0)
    )

    @Test
    fun mergeAddsSameTypeAndPosition() {
        assertEquals(
            listOf(HoursEntry("A320", "CPT", 1250.5), HoursEntry("A320", "FO", 500.0), HoursEntry("B738", "FO", 300.0)),
            CrewHours.merge(entries)
        )
    }

    @Test
    fun totals() {
        assertEquals(listOf("CPT" to 1250.5, "FO" to 800.0), CrewHours.totalsByPosition(entries))
        assertEquals(listOf("A320" to 1750.5, "B738" to 300.0), CrewHours.totalsByType(entries))
        assertEquals(2050.5, CrewHours.totalTime(CrewCv(hoursEntries = entries)), 0.0)
        assertEquals(9000.0, CrewHours.totalTime(CrewCv(hoursEntries = entries, hoursTotalOverride = 9000.0)), 0.0)
    }

    @Test
    fun formatAndParse() {
        assertEquals("1234.5", CrewHours.format1(1234.45))
        assertEquals("0.0", CrewHours.format1(0.0))
        assertEquals("12345.0", CrewHours.format1(12345.0))
        assertEquals(12.5, CrewHours.parseHours("12,5")!!, 0.0)
        assertNull(CrewHours.parseHours("12 h"))
    }

    @Test
    fun migrationSplitsListsAndNumericTotal() {
        val cv = CrewCvMigration.migrate(
            CrewCvMigration.LegacyCv(
                fullName = "Jane", licences = "ATPL\n\n  Class 1 \n", typeRatings = "A320\nB737",
                totalHours = " 5400,5 ", employers = "Air One\nAir Two", training = "", languages = "English"
            )
        )
        assertEquals(listOf("ATPL", "Class 1"), cv.licences)
        assertEquals(listOf("A320", "B737"), cv.typeRatings)
        assertEquals(listOf("Air One", "Air Two"), cv.employers)
        assertEquals(emptyList<String>(), cv.training)
        assertEquals(listOf("English"), cv.languages)
        assertEquals(5400.5, cv.hoursTotalOverride!!, 0.0)
        assertEquals("", cv.hoursNote)
    }

    @Test
    fun migrationKeepsTextTotalAsNote() {
        val cv = CrewCvMigration.migrate(CrewCvMigration.LegacyCv(totalHours = "5400 h, 3000 PIC"))
        assertNull(cv.hoursTotalOverride)
        assertEquals("5400 h, 3000 PIC", cv.hoursNote)
        assertNull(CrewCvMigration.parseTotalOverride("1.234,5"))
        assertEquals(7400.0, CrewCvMigration.parseTotalOverride("7400")!!, 0.0)
    }

    @Test
    fun legacyHoursString() {
        val cv = CrewCv(hoursEntries = entries, hoursNote = "Night 120 h")
        assertEquals(
            "Total: 2050.5 h\nA320 CPT: 1250.5 h\nA320 FO: 500.0 h\nB738 FO: 300.0 h\nNight 120 h",
            CrewJobsPayload.legacyHoursString(cv)
        )
        assertEquals("Total: 0.0 h", CrewJobsPayload.legacyHoursString(CrewCv()))
        assertEquals("Total: 9000.0 h", CrewJobsPayload.legacyHoursString(CrewCv(hoursTotalOverride = 9000.0)))
    }

    @Test
    fun logbookApplyReplaceAddAndRatings() {
        val cv = CrewCv(typeRatings = listOf("A320"), hoursEntries = listOf(HoursEntry("A320", "CPT", 10.0)))
        val imported = listOf(HoursEntry("A320", "CPT", 5.0), HoursEntry("B77W", "FO", 7.5), HoursEntry("UNKNOWN", "OTHER", 1.0))
        val replaced = CrewLogbookApply.apply(cv, imported, replace = true, addTypesToRatings = false)
        assertEquals(CrewHours.merge(imported), replaced.hoursEntries)
        assertEquals(listOf("A320"), replaced.typeRatings)
        val added = CrewLogbookApply.apply(cv, imported, replace = false, addTypesToRatings = true)
        assertEquals(15.0, added.hoursEntries.first { it.type == "A320" && it.position == "CPT" }.hours, 0.0)
        assertEquals(listOf("A320", "B77W"), added.typeRatings)
    }

    @Test
    fun cabinCrewSortsBetweenSoAndOther() {
        assertEquals(listOf("CPT", "FO", "SO", "CC", "OTHER"), CrewPosition.codes)
        assertEquals("CC", CrewPosition.fromCode("cc").code)
        val mixed = listOf(
            HoursEntry("A320", "OTHER", 1.0), HoursEntry("A320", "CC", 2.0), HoursEntry("A320", "SO", 3.0)
        )
        assertEquals(listOf("SO", "CC", "OTHER"), CrewHours.totalsByPosition(mixed).map { it.first })
        val sorted = mixed.sortedBy { CrewPosition.order(it.position) }
        assertEquals(listOf("SO", "CC", "OTHER"), sorted.map { it.position })
        assertEquals(
            "Total: 6.0 h\nA320 OTHER: 1.0 h\nA320 CC: 2.0 h\nA320 SO: 3.0 h",
            CrewJobsPayload.legacyHoursString(CrewCv(hoursEntries = mixed))
        )
        // Importer: a no-roles file imported as cabin crew stores CC.
        val res = LogbookImporter.import("Type,Hours\nA320,1.0\n".toByteArray(), defaultPosition = "CC")
        assertEquals(listOf(HoursEntry("A320", "CC", 1.0)), res.entries)
        assertEquals("Cabin Crew", CrewCoverLetter.letterLabel("CC"))
    }

    @Test
    fun postingsNewestFirstWithoutDismissed() {
        val list = listOf(
            CrewJobPosting("a", foundAt = 100),
            CrewJobPosting("b", foundAt = 300, status = CrewJobPosting.STATUS_DISMISSED),
            CrewJobPosting("c", foundAt = 200, status = CrewJobPosting.STATUS_APPLIED)
        )
        assertEquals(listOf("c", "a"), CrewJobPosting.visibleNewestFirst(list).map { it.id })
    }
}
