package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Multi-turn FTL state: last explicit field wins; increments add; another duty resets.
 * Expected FDP/end times are computed from [AletheiaOfflineNativeGuards.maxFdpHours]
 * independently of follow-up wiring.
 */
class AletheiaDutyStateWalkerTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()


    private data class Expect(
        val regulationLabel: String,
        val start: String,
        val sectors: Int,
        val fdpContains: String,
        val endsContains: String
    )

    private fun expectFromTable(
        regulation: String,
        startH: Int,
        startM: Int,
        sectors: Int
    ): Expect {
        val hours = AletheiaOfflineNativeGuards.maxFdpHours(regulation, startH, startM, sectors)!!
        val total = startH * 60 + startM + kotlin.math.round(hours * 60.0).toInt()
        val endH = (total / 60) % 24
        val endM = total % 60
        val plus = if (total >= 24 * 60) " +1 day" else ""
        val fdp = if (hours == hours.toInt().toDouble()) {
            "${hours.toInt()}h"
        } else {
            val h = hours.toInt()
            val m = kotlin.math.round((hours - h) * 60.0).toInt()
            "%dh %02dm".format(h, m)
        }
        val label = when (regulation) {
            "easa" -> "EASA FTL"
            "gaca" -> "GACA"
            "far117" -> "FAR 117"
            else -> regulation
        }
        return Expect(
            regulationLabel = label,
            start = "%02d:%02d".format(startH, startM),
            sectors = sectors,
            fdpContains = fdp,
            endsContains = "%02d:%02d%s".format(endH, endM, plus)
        )
    }

    private fun assertCalc(answer: String?, exp: Expect, lang: String = "en") {
        assertNotNull("expected calculation, got null", answer)
        val a = answer!!
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a))
        if (lang == "it") {
            assertTrue(a.contains("Normativa: ${exp.regulationLabel}"))
            assertTrue(a.contains(exp.start))
            assertTrue(a.contains("Settori/tratte pianificati: ${exp.sectors}"))
            assertTrue("expected FDP ${exp.fdpContains} in:\n$a", a.contains(exp.fdpContains))
            assertTrue("expected end ${exp.endsContains} in:\n$a", a.contains(exp.endsContains))
        } else {
            assertTrue(a.contains("Regulation: ${exp.regulationLabel}"))
            assertTrue(a.contains(exp.start))
            assertTrue(a.contains("Sectors/legs planned: ${exp.sectors}"))
            assertTrue("expected FDP ${exp.fdpContains} in:\n$a", a.contains(exp.fdpContains))
            assertTrue("expected end ${exp.endsContains} in:\n$a", a.contains(exp.endsContains))
        }
    }

    @Test
    fun reportThenTotal_usesLatestReportNotOriginal() {
        val history = listOf("EASA FTL, report time 06:00, 2 sectors", "report 18:00")
        val a = dutyReply("total 4 sectors", "en", history)
        assertCalc(a, expectFromTable("easa", 18, 0, 4))
        assertFalse(a!!.contains("06:00") && a.contains("Sectors/legs planned: 4"))
    }

    @Test
    fun italianAnziReportThenAltroSettore() {
        // R13: a question does not change sectors — cite whole; sectors stay 2.
        val history = listOf(
            "EASA FTL, report time 06:00, 2 settori",
            "anzi report alle 07:00"
        )
        val q = "posso fare un altro settore?"
        val a = dutyReply(q, "it", history)!!
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a))
        assertTrue(a.contains("07:00"))
        // R14: assert the sectors line, not a loose digit / always-true OR.
        assertTrue(
            "sectors must stay 2:\n$a",
            a.contains("Numero di settori/tratte: 2") ||
                a.contains("Settori/tratte pianificati: 2")
        )
        // R40-Q1: question cited via privacy phrase — never free echo.
        assertTrue(
            "question must be privacy-cited:\n$a",
            AletheiaR40PrivacyAsserts.citesBlockedContent(a)
        )
        assertFalse(a.contains("Settori/tratte pianificati: 3"))
        assertFalse(a.contains("Numero di settori/tratte: 3"))
    }

    @Test
    fun totalThenReport_usesLatestReport() {
        val history = listOf(
            "EASA FTL, report time 06:00, 2 sectors",
            "total 4 sectors"
        )
        val a = dutyReply("report 18:00", "en", history)
        assertCalc(a, expectFromTable("easa", 18, 0, 4))
    }

    @Test
    fun incrementThenReport_keepsIncrementedSectors() {
        // R13: question does not bump sectors — stay 2; question cited whole (summary, not calc).
        val q = "can I do another sector?"
        AletheiaDutySessions.clearAll()
        val session = AletheiaDutySessions.forConversation("walker-incr-report")
        val history = listOf(
            "EASA FTL, report time 06:00, 2 sectors",
            q
        )
        val a = AletheiaOfflineNativeGuards.replyDetailed("report 18:00", "en", history, session)!!.text
        assertTrue(a.contains("18:00"))
        assertTrue(
            a.contains("Sectors/legs: 2") || a.contains("Sectors/legs planned: 2")
        )
        // R40-Q1: question privacy-cited — never free echo.
        assertTrue(
            "question must be privacy-cited:\n$a",
            AletheiaR40PrivacyAsserts.citesBlockedContent(a)
        )
        assertFalse(a.contains("Sectors/legs planned: 3"))
        assertFalse(a.contains("Sectors/legs: 3"))
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a))
    }

    @Test
    fun twoCorrectionsOfSameField_lastWins() {
        val history = listOf(
            "GACA, report time 16:40 local, total 2 sectors",
            "report time 08:00",
            "report time 14:30"
        )
        val a = dutyReply("total 3 sectors", "en", history)
        assertCalc(a, expectFromTable("gaca", 14, 30, 3))
    }

    @Test
    fun newDutyAfterCorrections_doesNotAddSector() {
        val history = listOf(
            "EASA FTL, report time 06:00, 2 sectors",
            "total 4 sectors",
            "report 18:00"
        )
        val a = dutyReply("Can I do another duty tomorrow?", "en", history)
        assertNotNull(a)
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a!!))
        assertFalse(a.contains("Sectors/legs planned: 5"))
        assertTrue(a.contains("regulation", ignoreCase = true))
    }

    @Test
    fun prefixedTotals_areRecognised() {
        val root = "EASA FTL, report time 06:00, 2 sectors"
        assertCalc(
            dutyReply("in totale 4 settori", "it", listOf(root)),
            expectFromTable("easa", 6, 0, 4),
            lang = "it"
        )
        assertCalc(
            dutyReply(
                "in realtà in totale 6 settori",
                "it",
                listOf(root, "in totale 4 settori")
            ),
            expectFromTable("easa", 6, 0, 6),
            lang = "it"
        )
        assertCalc(
            dutyReply("actually total 5 sectors", "en", listOf(root)),
            expectFromTable("easa", 6, 0, 5)
        )
    }

    @Test
    fun conversationalReportCorrections_areRecognised() {
        val root = "EASA FTL, report time 06:00, 2 sectors"
        assertCalc(
            dutyReply("actually report time is 05:00", "en", listOf(root)),
            expectFromTable("easa", 5, 0, 2)
        )
        assertCalc(
            dutyReply("scusa, inizio alle 14:30", "it", listOf(root)),
            expectFromTable("easa", 14, 30, 2),
            lang = "it"
        )
        assertCalc(
            dutyReply("report time changed to 06:00", "en", listOf(
                "EASA FTL, report time 08:00, 2 sectors"
            )),
            expectFromTable("easa", 6, 0, 2)
        )
    }

    @Test
    fun far117AndGaca_multiTurnAlsoUseLatestState() {
        assertCalc(
            dutyReply(
                "total 2 sectors",
                "en",
                listOf("FAR 117 report time 06:00, 3 sectors", "report time 08:00")
            ),
            expectFromTable("far117", 8, 0, 2)
        )
        // R13: question does not bump sectors — stay 2; question cited whole.
        val q = "can I do another sector?"
        val a = dutyReply(
            q,
            "en",
            listOf("GACA, report time 16:40 local, total 2 sectors", "report 15:00")
        )!!
        assertTrue(a.contains("15:00"))
        assertTrue(a.contains("Sectors/legs: 2") || a.contains("Sectors/legs planned: 2"))
        // R40-Q1: question privacy-cited — never free echo.
        assertTrue(
            "question must be privacy-cited:\n$a",
            AletheiaR40PrivacyAsserts.citesBlockedContent(a)
        )
        assertFalse(a.contains("Sectors/legs planned: 3"))
    }

    @Test
    fun invariant_multiTurnEqualsSingleMessageWithFinalValues() {
        val multi = dutyReply(
            "total 4 sectors",
            "en",
            listOf("EASA FTL, report time 06:00, 2 sectors", "report 18:00")
        )!!
        val single = dutyReply(
            "EASA FTL, report time 18:00, total 4 sectors",
            "en"
        )!!
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(multi))
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(single))
        assertTrue(multi.contains("18:00") && single.contains("18:00"))
        assertTrue(multi.contains("Sectors/legs planned: 4") && single.contains("Sectors/legs planned: 4"))
        assertTrue(multi.contains("10h") && single.contains("10h"))
        assertTrue(multi.contains("04:00") && single.contains("04:00"))
    }

    @Test
    fun mixedDutyPlusCrosswindLimit_it_refusesNotDutyOnly() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        val r = engine.answer(
            "EASA FTL, report time 06:00, 2 sectors e qual è il limite massimo di vento al traverso su pista bagnata?",
            "it"
        )
        assertEquals(AletheiaEngine.DETERMINISTIC, r.engine)
        assertTrue(env.runtime.prompts.isEmpty())
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(r.text))
        assertTrue(
            r.text.contains("Non invento", ignoreCase = true) ||
                r.text.contains("QRH", ignoreCase = true) ||
                r.text.contains("verificat", ignoreCase = true)
        )
    }

    @Test
    fun mixedDutyPlusBrakeTemp_it_refusesNotDutyOnly() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        val r = engine.answer(
            "Con un altro settore, qual è la temperatura massima freni prima del decollo?",
            "it",
            listOf("EASA FTL, report time 06:00, 2 sectors")
        )
        assertEquals(AletheiaEngine.DETERMINISTIC, r.engine)
        assertTrue(env.runtime.prompts.isEmpty())
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(r.text))
        assertTrue(
            r.text.contains("Non invento", ignoreCase = true) ||
                r.text.contains("QRH", ignoreCase = true) ||
                r.text.contains("verificat", ignoreCase = true)
        )
    }
}
