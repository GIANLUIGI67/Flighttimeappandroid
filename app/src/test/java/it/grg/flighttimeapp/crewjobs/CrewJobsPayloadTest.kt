package it.grg.flighttimeapp.crewjobs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CrewJobsPayloadTest {

    private val ts = Any()
    private val cv = CrewCv(
        fullName = "Jane Pilot", email = "jane@example.com", phone = "+1 555", base = "DXB",
        roleTitle = "A320 Captain", summary = "Line captain.",
        licences = listOf("ATPL", " ", "Class 1"), typeRatings = listOf("A320"),
        employers = listOf("Air One"), training = listOf("MCC"), languages = listOf("English", "Italian"),
        hoursEntries = listOf(HoursEntry("a320", "CPT", 4000.0), HoursEntry("A320", "CPT", 100.0)),
        hoursNote = "night 200", photoStoragePath = "crew_job_docs/uid1/cv_photo"
    )

    @Test
    fun topLevelKeys() {
        val p = CrewJobsPayload.build(cv, true, listOf(CrewJobCategory.FIRST_OFFICER, CrewJobCategory.CAPTAIN), ts)
        assertEquals(setOf("cv", "activelyLooking", "categories", "cvEditedAt", "cvUpdatedAt", "updatedAt"), p.keys)
        assertEquals(true, p["activelyLooking"])
        assertEquals(listOf("captain", "firstOfficer"), p["categories"])
        assertSame(ts, p["cvUpdatedAt"])
        assertSame(ts, p["updatedAt"])
    }

    @Test
    fun cvKeysAndValues() {
        @Suppress("UNCHECKED_CAST")
        val m = CrewJobsPayload.build(cv, false, emptyList(), ts)["cv"] as Map<String, Any?>
        assertEquals(
            setOf(
                "fullName", "email", "phone", "base", "roleTitle", "summary",
                "licences", "typeRatings", "employers", "training", "languages", "hours",
                "licencesList", "typeRatingsList", "employersList", "trainingList", "languagesList",
                "hoursEntries", "hoursTotalOverride", "hoursTotal", "hoursNote", "photoStoragePath"
            ),
            m.keys
        )
        assertEquals("ATPL\nClass 1", m["licences"])
        assertEquals(listOf("ATPL", "Class 1"), m["licencesList"])
        assertEquals("English\nItalian", m["languages"])
        assertEquals(listOf(mapOf("type" to "A320", "position" to "CPT", "hours" to 4100.0)), m["hoursEntries"])
        assertTrue(m.containsKey("hoursTotalOverride"))
        assertNull(m["hoursTotalOverride"])
        assertEquals(4100.0, m["hoursTotal"])
        assertEquals("Total: 4100.0 h\nA320 CPT: 4100.0 h\nnight 200", m["hours"])
        assertEquals("crew_job_docs/uid1/cv_photo", m["photoStoragePath"])
        val noPhoto = CrewJobsPayload.cvMap(cv.copy(photoStoragePath = ""))
        assertEquals("", noPhoto["photoStoragePath"])
    }

    @Test
    fun roundTripAndLegacyRead() {
        val back = CrewJobsPayload.parseCv(CrewJobsPayload.cvMap(cv))
        assertEquals(cv.copy(licences = listOf("ATPL", "Class 1"), hoursEntries = CrewHours.merge(cv.hoursEntries)), back)
        val legacy = CrewJobsPayload.parseCv(mapOf("fullName" to "Old", "licences" to "A\nB", "hours" to "6000"))
        assertEquals(listOf("A", "B"), legacy.licences)
        assertEquals(6000.0, legacy.hoursTotalOverride!!, 0.0)
        val legacyText = CrewJobsPayload.parseCv(mapOf("hours" to "about 6000"))
        assertEquals("about 6000", legacyText.hoursNote)
    }
}
