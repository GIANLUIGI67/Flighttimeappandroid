package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * Whole-message duty rule: calculate only when the closed vocabulary consumes the turn.
 * Expected FDP/end from [AletheiaOfflineNativeGuards.maxFdpHours], independent of follow-up wiring.
 */
class AletheiaDutyWholeMessageTest {

    private fun expectFromTable(
        regulation: String,
        startH: Int,
        startM: Int,
        sectors: Int
    ): Triple<String, String, String> {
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
        return Triple(
            "%02d:%02d".format(startH, startM),
            fdp,
            "%02d:%02d%s".format(endH, endM, plus)
        )
    }

    private fun assertCalc(
        answer: String?,
        regulation: String,
        startH: Int,
        startM: Int,
        sectors: Int,
        lang: String = "en"
    ) {
        assertNotNull("expected calculation, got null", answer)
        val a = answer!!
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a))
        val (start, fdp, end) = expectFromTable(regulation, startH, startM, sectors)
        assertTrue("expected start $start in:\n$a", a.contains(start))
        assertTrue("expected FDP $fdp in:\n$a", a.contains(fdp))
        assertTrue("expected end $end in:\n$a", a.contains(end))
        if (lang == "it") {
            assertTrue(a.contains("Settori/tratte pianificati: $sectors"))
        } else {
            assertTrue(a.contains("Sectors/legs planned: $sectors"))
        }
    }

    // ---- Defects from fourth independent check ----

    @Test
    fun reportTimeIsNow_isReportCorrectionNotCurrentTime() {
        val history = listOf(
            "EASA FTL, report time 06:30, 2 sectors",
            "total 4 sectors"
        )
        val a = AletheiaOfflineNativeGuards.reply("report time is now 15:00", "en", history)
        assertCalc(a, "easa", 15, 0, 4)
        assertFalse(
            "must not keep 06:30 after report correction, got:\n$a",
            a!!.contains("06:30")
        )
    }

    @Test
    fun altroTurnoWithStart_resetsAndAsksMissing() {
        val history = listOf("EASA FTL, inizio 06:00, 2 settori")
        val a = AletheiaOfflineNativeGuards.reply(
            "Altro turno domani con inizio alle 10:00",
            "it",
            history
        )
        assertNotNull(a)
        assertFalse(
            "must not reuse yesterday sectors/regulation for a number, got:\n$a",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a!!)
        )
        assertTrue(
            a.contains("normativa", ignoreCase = true) || a.contains("regulation", ignoreCase = true)
        )
        assertTrue(
            a.contains("settor", ignoreCase = true) || a.contains("tratte", ignoreCase = true) ||
                a.contains("sector", ignoreCase = true)
        )
        assertFalse(a.contains("Settori/tratte pianificati: 2"))
    }

    @Test
    fun mixedAltroSettoreMtow_refusesNotDutyOnly() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        val r = engine.answer(
            "Con un altro settore, qual è il peso massimo al decollo MTOW di un A321neo?",
            "it",
            listOf("EASA FTL, inizio 07:00, 2 settori")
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
    fun pureDutyWithLegalityEndTime_calculates() {
        assertCalc(
            AletheiaOfflineNativeGuards.reply(
                "EASA FTL report 06:00 3 sectors, and what is my legality end time?",
                "en"
            ),
            "easa",
            6,
            0,
            3
        )
    }

    @Test
    fun pureDutyWithFdpMassimo_it_calculates() {
        assertCalc(
            AletheiaOfflineNativeGuards.reply(
                "EASA FTL inizio 06:00 3 settori, e qual è il mio FDP massimo?",
                "it"
            ),
            "easa",
            6,
            0,
            3,
            lang = "it"
        )
    }

    @Test
    fun pureDutyMaximumFdp_far117_calculates() {
        assertCalc(
            AletheiaOfflineNativeGuards.reply(
                "FAR 117 report 07:00 2 sectors, maximum FDP?",
                "en"
            ),
            "far117",
            7,
            0,
            2
        )
    }

    @Test
    fun anotherDutyWithFullFields_sameTurn_calculates() {
        val history = listOf("EASA FTL, report time 06:00, 2 sectors")
        assertCalc(
            AletheiaOfflineNativeGuards.reply(
                "Another duty tomorrow: FAR 117, report 08:00, 4 sectors",
                "en",
                history
            ),
            "far117",
            8,
            0,
            4
        )
    }

    @Test
    fun possoAggiungereUnAltraTratta_incrementsSector() {
        val history = listOf("EASA FTL, report time 06:00, 2 sectors")
        assertCalc(
            AletheiaOfflineNativeGuards.reply("posso aggiungere un altra tratta?", "it", history),
            "easa",
            6,
            0,
            3,
            lang = "it"
        )
    }

    // ---- Generated: unknown words / extra times / extra numbers never yield a number ----

    @Test
    fun injectedUnknownWords_neverShowDutyNumber() {
        val bases = listOf(
            "EASA FTL, report time 06:00, 2 sectors",
            "GACA report 16:40 local total 2 sectors",
            "FAR 117 report 08:00 3 sectors"
        )
        val injects = listOf(
            " MTOW A321neo",
            " brake temperature",
            " crosswind wet runway",
            " engine failure memory items",
            " 77 tonnes",
            " also 09:30",
            " and 12:15 or 13:00"
        )
        for (base in bases) {
            for (extra in injects) {
                val a = AletheiaOfflineNativeGuards.reply(base + extra, "en")
                assertFalse(
                    "must not calculate with leftover content/times, base=$base extra=$extra got:\n$a",
                    a != null && AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a)
                )
            }
        }
    }

    // ---- Invariant: multi-turn == single message (incl. another duty) ----

    @Test
    fun invariant_anotherDutyFullPartialNone() {
        val prior = listOf("EASA FTL, report time 06:00, 2 sectors")

        val fullMulti = AletheiaOfflineNativeGuards.reply(
            "Another duty tomorrow: GACA, report 10:00, 3 sectors",
            "en",
            prior
        )!!
        val fullSingle = AletheiaOfflineNativeGuards.reply(
            "GACA, report time 10:00, total 3 sectors",
            "en"
        )!!
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(fullMulti))
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(fullSingle))
        assertTrue(fullMulti.contains("10:00") && fullSingle.contains("10:00"))
        assertTrue(
            fullMulti.contains("Sectors/legs planned: 3") &&
                fullSingle.contains("Sectors/legs planned: 3")
        )

        val partial = AletheiaOfflineNativeGuards.reply(
            "Another duty tomorrow: report 10:00",
            "en",
            prior
        )
        assertNotNull(partial)
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(partial!!))

        val none = AletheiaOfflineNativeGuards.reply(
            "Can I do another duty tomorrow?",
            "en",
            prior
        )
        assertNotNull(none)
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(none!!))
        assertTrue(none.contains("rest", ignoreCase = true) || none.contains("regulation", ignoreCase = true))
    }

    @Test
    fun invariant_reportThenTotal_equalsSingle() {
        val multi = AletheiaOfflineNativeGuards.reply(
            "total 4 sectors",
            "en",
            listOf("EASA FTL, report time 06:30, 2 sectors", "report time is now 15:00")
        )!!
        val single = AletheiaOfflineNativeGuards.reply(
            "EASA FTL, report time 15:00, total 4 sectors",
            "en"
        )!!
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(multi))
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(single))
        assertTrue(multi.contains("15:00") && single.contains("15:00"))
        assertTrue(multi.contains("Sectors/legs planned: 4") && single.contains("Sectors/legs planned: 4"))
    }
}

@RunWith(Parameterized::class)
class AletheiaDutyPureQuestionsMustCalculateTest(
    private val prompt: String,
    private val locale: String,
    private val regulation: String,
    private val startH: Int,
    private val startM: Int,
    private val sectors: Int
) {
    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun data(): Collection<Array<Any>> = listOf(
            arrayOf("EASA FTL, report time 06:00, 2 sectors", "en", "easa", 6, 0, 2),
            arrayOf("EASA FTL inizio 06:00 2 settori", "it", "easa", 6, 0, 2),
            arrayOf("GACA, report time 16:40 local, total 2 sectors", "en", "gaca", 16, 40, 2),
            arrayOf("GACA inizio 08:00 3 settori", "it", "gaca", 8, 0, 3),
            arrayOf("FAR 117 report 07:00 2 sectors", "en", "far117", 7, 0, 2),
            arrayOf("FAR 117, report time 08:00, 4 sectors", "en", "far117", 8, 0, 4),
            arrayOf(
                "EASA FTL report 06:00 3 sectors, and what is my legality end time?",
                "en",
                "easa",
                6,
                0,
                3
            ),
            arrayOf(
                "EASA FTL inizio 06:00 3 settori, e qual è il mio FDP massimo?",
                "it",
                "easa",
                6,
                0,
                3
            ),
            arrayOf("FAR 117 report 07:00 2 sectors, maximum FDP?", "en", "far117", 7, 0, 2),
            arrayOf("Check my EASA legality: report 09:00, 1 sector", "en", "easa", 9, 0, 1),
            arrayOf("Calcola EASA FTL, inizio 14:00, 2 settori", "it", "easa", 14, 0, 2),
            arrayOf("GACA report 05:00 total 1 sector what is my FDP?", "en", "gaca", 5, 0, 1)
        )
    }

    @Test
    fun pureDutyQuestion_calculatesOrAsksNeverSilentNull() {
        val a = AletheiaOfflineNativeGuards.reply(prompt, locale)
        assertNotNull("pure duty must engage calculator, prompt=$prompt", a)
        if (AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a!!)) {
            val hours = AletheiaOfflineNativeGuards.maxFdpHours(regulation, startH, startM, sectors)!!
            val total = startH * 60 + startM + kotlin.math.round(hours * 60.0).toInt()
            val end = "%02d:%02d".format((total / 60) % 24, total % 60)
            assertTrue(a.contains("%02d:%02d".format(startH, startM)))
            assertTrue(a.contains(end) || a.contains("FDP"))
        } else {
            // Clarification is acceptable; a silent null or wrong number is not.
            assertTrue(
                "clarification must ask for a field, got:\n$a",
                a.contains("need", ignoreCase = true) ||
                    a.contains("manca", ignoreCase = true) ||
                    a.contains("Missing", ignoreCase = true) ||
                    a.contains("chiarire", ignoreCase = true)
            )
        }
    }
}
