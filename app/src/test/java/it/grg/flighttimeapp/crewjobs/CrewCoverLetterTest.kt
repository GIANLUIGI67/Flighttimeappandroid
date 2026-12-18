package it.grg.flighttimeapp.crewjobs

import org.junit.Assert.assertEquals
import org.junit.Test

class CrewCoverLetterTest {

    private val jane = CrewCv(
        fullName = "Jane Pilot",
        roleTitle = "A320 Captain",
        email = "jane@example.com",
        phone = "+1 555",
        licences = listOf("ATPL(A) EASA", "Class 1 medical"),
        typeRatings = listOf("A320", "B737"),
        hoursEntries = listOf(
            HoursEntry("A320", "CPT", 4000.0),
            HoursEntry("A320", "FO", 2500.0),
            HoursEntry("B738", "FO", 900.0)
        )
    )
    private val posting = CrewJobPosting("p1", title = "A320 Captain", company = "Example Air", aircraftTypes = listOf("a320"))

    /** Exact iOS reference output (coordinator, 18/12/2026). */
    @Test
    fun matchesIosReference() {
        assertEquals(
            "Dear Hiring Team,\n\nI would like to apply for the A320 Captain position at Example Air.\n\n" +
                "I am an A320 Captain with 7400.0 hours total time, including 4000.0 hours on A320 as Captain and " +
                "2500.0 hours on A320 as First Officer.\nI hold ATPL(A) EASA; Class 1 medical.\nType ratings: A320, B737.\n\n" +
                "My CV is attached. I am available for interview at your convenience.\n\n" +
                "Kind regards,\nJane Pilot\njane@example.com · +1 555",
            CrewCoverLetter.build(jane, posting)
        )
    }

    @Test
    fun emptyCvAndPosting() {
        assertEquals(
            "Dear Hiring Team,\n\nMy CV is attached. I am available for interview at your convenience.\n\nKind regards,",
            CrewCoverLetter.build(CrewCv(), CrewJobPosting("x"))
        )
    }

    @Test
    fun titleOnlyCompanyOnlyAndPartialExperience() {
        assertEquals(
            "Dear Hiring Team,\n\nI would like to apply for the FO position.\n\nI am a Captain.\n\n" +
                "My CV is attached. I am available for interview at your convenience.\n\nKind regards,",
            CrewCoverLetter.build(CrewCv(roleTitle = "Captain"), CrewJobPosting("x", title = "FO"))
        )
        assertEquals(
            "Dear Hiring Team,\n\nI would like to apply for a position at Example Air.\n\n" +
                "I have 1200.5 hours total time.\n\n" +
                "My CV is attached. I am available for interview at your convenience.\n\nKind regards,\nJ\n+1",
            CrewCoverLetter.build(
                CrewCv(fullName = "J", phone = "+1", hoursTotalOverride = 1200.5),
                CrewJobPosting("x", company = "Example Air")
            )
        )
        assertEquals("an", CrewCoverLetter.article("engineer"))
        assertEquals("a", CrewCoverLetter.article("Captain"))
    }

    @Test
    fun includingIsAtMostTwoLargestFirst() {
        val cv = jane.copy(hoursEntries = jane.hoursEntries + HoursEntry("A320", "SO", 5000.0))
        val m = CrewCoverLetter.matchingEntries(cv, posting)
        assertEquals(listOf("SO" to 5000.0, "CPT" to 4000.0), m.map { it.position to it.hours })
    }

    @Test
    fun subject() {
        assertEquals("Application: A320 Captain – Jane Pilot", CrewCoverLetter.subject(posting, jane))
        assertEquals("Application: A320 Captain", CrewCoverLetter.subject(posting, CrewCv()))
    }
}
