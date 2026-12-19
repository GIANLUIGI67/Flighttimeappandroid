package it.grg.flighttimeapp.crewjobs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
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
        val fam = CrewHours.totalsByFamily(entries)
        assertEquals(listOf("A320" to 1750.5, "B737" to 300.0), fam.map { it.family to it.hours })
        assertEquals("B737 (B738)", fam[1].label)
        assertEquals("A320", fam[0].label)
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
        assertEquals(1234.5, CrewCvMigration.parseTotalOverride("1.234,5")!!, 0.0)
        assertEquals(7400.0, CrewCvMigration.parseTotalOverride("7400")!!, 0.0)
    }

    @Test
    fun legacyHoursString() {
        val cv = CrewCv(hoursEntries = entries, hoursNote = "Night 120 h")
        assertEquals(
            "Total: 2050.5 h\nA320 CPT: 1250.5 h\nA320 FO: 500.0 h\nB738 FO: 300.0 h\nNight 120 h",
            CrewJobsPayload.legacyHoursString(cv)
        )
        assertEquals("", CrewJobsPayload.legacyHoursString(CrewCv()))
        assertEquals("", CrewJobsPayload.legacyHoursString(CrewCv(hoursTotalOverride = 0.0)))
        assertEquals("Total: 9000.0 h", CrewJobsPayload.legacyHoursString(CrewCv(hoursTotalOverride = 9000.0)))
    }

    @Test
    fun logbookApplyReplaceAddAndRatings() {
        val cv = CrewCv(typeRatings = listOf("A320"), hoursEntries = listOf(HoursEntry("A320", "CPT", 10.0)))
        val imported = listOf(HoursEntry("A320", "CPT", 5.0), HoursEntry("B77W", "FO", 7.5), HoursEntry("UNKNOWN", "OTHER", 1.0))
        val replaced = CrewLogbookApply.apply(cv, imported, replace = true, addTypesToRatings = false)
        assertEquals(CrewHours.merge(imported), replaced.hoursEntries)
        assertEquals(listOf("A320"), replaced.typeRatings)
        val withOverride = cv.copy(hoursTotalOverride = 9000.0)
        assertNull(CrewLogbookApply.apply(withOverride, imported, replace = true, addTypesToRatings = false).hoursTotalOverride)
        assertEquals(9000.0, CrewLogbookApply.apply(withOverride, imported, replace = false, addTypesToRatings = false).hoursTotalOverride!!, 0.0)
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
            "Total: 6.0 h\nA320 SO: 3.0 h\nA320 CC: 2.0 h\nA320 OTHER: 1.0 h",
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

    @Test
    fun parseNumberThousandsAndDecimals() {
        val cases = mapOf(
            "12,500" to 12500.0, "1,234.5" to 1234.5,
            "12.500" to 12500.0, "1.234,5" to 1234.5,
            "1,5" to 1.5, "12,50" to 12.5, "1500.5" to 1500.5
        )
        for ((text, want) in cases) {
            assertEquals(text, want, CrewHours.parseNumber(text)!!, 0.0)
            assertEquals(text, want, CrewHours.parseHours(text)!!, 0.0)
            assertEquals(text, want, CrewCvMigration.parseTotalOverride(text)!!, 0.0)
        }
        for (text in listOf("abc", "1,2,3", "")) {
            assertNull(text, CrewHours.parseNumber(text))
            assertNull(text, CrewHours.parseHours(text))
            assertNull(text, CrewCvMigration.parseTotalOverride(text))
        }
        assertEquals(0.5, CrewHours.parseHours(".5")!!, 0.0)
    }

    @Test
    fun migrationReadsThousands() {
        val cv = CrewCvMigration.migrate(CrewCvMigration.LegacyCv(totalHours = "12,500"))
        assertEquals(12500.0, cv.hoursTotalOverride!!, 0.0)
        assertEquals("", cv.hoursNote)
    }

    @Test
    fun mergeDropsBlankAndZeroAndSortsLikeIos() {
        val raw = listOf(
            HoursEntry("b738", "OTHER", 5.0),
            HoursEntry("A320", "OTHER", 1.0),
            HoursEntry("", "CPT", 100.0),
            HoursEntry("A320", "CC", 2.0),
            HoursEntry("A330", "FO", 0.0),
            HoursEntry("A320", "CPT", 3.0),
            HoursEntry("A320", "FO", -4.0),
            HoursEntry(" a320", "cpt", 0.25)
        )
        val want = listOf(
            HoursEntry("A320", "CPT", 3.3), HoursEntry("A320", "CC", 2.0),
            HoursEntry("A320", "OTHER", 1.0), HoursEntry("B738", "OTHER", 5.0)
        )
        assertEquals(want, CrewHours.merge(raw))
        @Suppress("UNCHECKED_CAST")
        val stored = CrewJobsPayload.cvMap(CrewCv(hoursEntries = raw))["hoursEntries"] as List<Map<String, Any?>>
        assertEquals(want.map { listOf(it.type, it.position, it.hours) }, stored.map { listOf(it["type"], it["position"], it["hours"]) })
    }

    @Test
    fun zeroOrNegativeOverrideMeansNoOverride() {
        assertEquals(2050.5, CrewHours.totalTime(CrewCv(hoursEntries = entries, hoursTotalOverride = 0.0)), 0.0)
        assertEquals(2050.5, CrewHours.totalTime(CrewCv(hoursEntries = entries, hoursTotalOverride = -5.0)), 0.0)
        assertEquals(2050.5, CrewJobsPayload.cvMap(CrewCv(hoursEntries = entries, hoursTotalOverride = 0.0))["hoursTotal"])
    }

    @Test
    fun restoreDecidesEachItemOnItsOwn() {
        val fo = setOf(CrewJobCategory.fromRaw("firstOfficer")!!)
        val cpt = setOf(CrewJobCategory.fromRaw("captain")!!)
        val jane = CrewCv(fullName = "Jane")
        val d = CrewProfileRestore::decide
        // Everything still default here: take the cloud values.
        assertEquals(CrewProfileRestore.Decision(jane, true, fo), d(CrewCv(), null, false, emptySet(), jane, 100L, true, fo))
        // Looking turned on before the read returned: the cloud categories still come in.
        assertEquals(CrewProfileRestore.Decision(jane, null, fo), d(CrewCv(), null, true, emptySet(), jane, 100L, false, fo))
        // Categories chosen here: kept, while the cloud «looking» is taken.
        assertEquals(CrewProfileRestore.Decision(null, true, null), d(CrewCv(), null, false, cpt, CrewCv(), null, true, fo))
        // An empty cloud changes nothing.
        assertEquals(CrewProfileRestore.Decision(null, null, null), d(CrewCv(), null, false, emptySet(), CrewCv(), null, false, emptySet()))
    }

    @Test
    fun restoreCvNewestWins() {
        // Founder decision 19 Dec 2026, same cases as iOS swift-check. Times = user's edit time (ms).
        val old = CrewCv(fullName = "Old")
        val cloud = CrewCv(fullName = "New")
        val none = emptySet<CrewJobCategory>()
        fun d(l: CrewCv, la: Long?, r: CrewCv, ra: Long?) = CrewProfileRestore.decide(l, la, false, none, r, ra, false, none)
        val takeCloud = CrewProfileRestore.Decision(cloud, null, null, pushCv = false)
        val keepAndUpload = CrewProfileRestore.Decision(null, null, null, pushCv = true)
        val nothing = CrewProfileRestore.Decision(null, null, null, pushCv = false)
        // Local empty: take the cloud.
        assertEquals(takeCloud, d(CrewCv(), null, cloud, 2_000L))
        assertEquals(takeCloud, d(CrewCv(), 9_000L, cloud, null))
        // Both present: the later edit wins; a newer cloud replaces the local one and nothing goes up.
        assertEquals(takeCloud, d(old, 1_000L, cloud, 2_000L))
        assertEquals(keepAndUpload, d(old, 3_000L, cloud, 2_000L))
        // Edit time missing on either side, or equal: the cloud wins.
        assertEquals(takeCloud, d(old, null, cloud, 2_000L))
        assertEquals(takeCloud, d(old, 3_000L, cloud, null))
        assertEquals(takeCloud, d(old, null, cloud, null))
        assertEquals(takeCloud, d(old, 2_000L, cloud, 2_000L))
        // Same content: nothing to take, nothing to upload.
        assertEquals(nothing, d(cloud, 1_000L, cloud, 2_000L))
        // No CV in the cloud: the local one is the only copy and goes up.
        assertEquals(keepAndUpload, d(old, null, CrewCv(), null))
        // Both empty: nothing.
        assertEquals(nothing, d(CrewCv(), null, CrewCv(), null))
    }

    @Test
    fun oldLocalCvIsNotUploaded() {
        // 1.12.26 left an undated CV on the phone; the cloud holds a newer, dated one.
        val decision = CrewProfileRestore.decide(
            CrewCv(fullName = "Old"), null, false, emptySet(), CrewCv(fullName = "New"), 5_000L, false, emptySet()
        )
        assertFalse(decision.pushCv)
        // With pushCv false the store keeps the CV out of the upload: the payload has no cv at all.
        val payload = CrewJobsPayload.build(null, true, emptyList(), "ts", cvEditedAt = null)
        assertFalse(payload.containsKey("cv"))
        assertFalse(payload.containsKey("cvEditedAt"))
        assertFalse(payload.containsKey("cvUpdatedAt"))
    }

    @Test
    fun profileWithCvCarriesTheEditTime() {
        val p = CrewJobsPayload.build(CrewCv(fullName = "A"), false, emptyList(), "ts", cvEditedAt = 1_234L)
        assertEquals(1_234L, p["cvEditedAt"])
        assertEquals("ts", p["cvUpdatedAt"])
    }

    @Test
    fun parseNumberMatchesIos() {
        assertEquals(0.5, CrewHours.parseNumber(".5")!!, 0.0)
        assertEquals(0.5, CrewHours.parseNumber(",5")!!, 0.0)
        assertNull(CrewHours.parseNumber("1."))
        assertNull(CrewHours.parseNumber("."))
        assertEquals("4500.0", CrewHours.format1(4500.0))
    }

    @Test
    fun familiesMergeTypesButNotRows() {
        val e = listOf(
            HoursEntry("B738", "FO", 3000.0), HoursEntry("B38M", "FO", 1500.0), HoursEntry("B738", "CPT", 500.0)
        )
        assertEquals(3, CrewHours.merge(e).size)
        val f = CrewHours.totalsByFamily(e)
        assertEquals(1, f.size)
        assertEquals("B737", f[0].family)
        assertEquals("B737 (B38M, B738)", f[0].label)
        assertEquals(5000.0, f[0].hours, 0.0)
        assertEquals(listOf("CPT" to 500.0, "FO" to 4500.0), f[0].byPosition)
        val cv = CrewCv(hoursEntries = e)
        assertEquals(true, CrewCvPdf.hoursText(cv).contains("Total B737 (B38M, B738): 5000.0 h"))
        val letter = CrewCoverLetter.build(cv, CrewJobPosting("p", title = "FO", aircraftTypes = listOf("B737")))
        assertEquals(true, letter.contains("4500.0 hours on B737 (B38M, B738) as First Officer"))
    }

    @Test
    fun familyMatchesSharedJsonList() {
        val file = listOf("../docs/crew-jobs/type-families.json", "docs/crew-jobs/type-families.json")
            .map { java.io.File(it) }.first { it.exists() }
        // org.json is a stub in plain unit tests, so read the `"key": "value"` lines under "cases" directly.
        val text = file.readText().substringAfter("\"cases\"")
        val cases = Regex("\"([^\"]+)\"\\s*:\\s*\"([^\"]*)\"").findAll(text).associate { it.groupValues[1] to it.groupValues[2] }
        val keys = cases.keys.toList()
        assertEquals(true, keys.isNotEmpty())
        for (k in keys) assertEquals("family($k)", cases.getValue(k), CrewHours.family(k))
    }
}
