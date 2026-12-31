package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * R60: finish / landing / arrival / end clocks and «check out» are data the calculation does
 * not use. Data the calculation ignores is not understood: the turn is never confirmable and
 * the following «sì / yes» never calculates. Normal plans stay confirmable and calculate.
 */
class AletheiaDutyR60SecurityTest {

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
    }

    private fun engine(env: TestEnv) = AletheiaOfflineEngine(env.store, env.runtime)

    private fun isCalc(text: String): Boolean =
        AletheiaOfflineNativeGuards.isCompleteDutyCalculation(text)

    private data class Case(val lang: String, val msg: String)

    private fun place(plan: List<String>, extra: String, pos: String): String = when (pos) {
        "head" -> (listOf(extra) + plan).joinToString(", ")
        "mid" -> (listOf(plan[0], extra) + plan.drop(1)).joinToString(", ")
        else -> (plan + extra).joinToString(", ")
    }

    private fun cases(): List<Case> {
        val plansEn = listOf(
            listOf("GACA", "report 07:10", "2 sectors"),
            listOf("FAR 117", "start 20:30", "3 sectors"),
            listOf("EASA", "report 12:40", "6 sectors")
        )
        val plansIt = listOf(
            listOf("GACA", "presentazione 07:10", "2 settori"),
            listOf("FAR 117", "inizio 20:30", "3 settori"),
            listOf("EASA", "inizio 12:40", "6 settori")
        )
        val finishEn = listOf(
            "finish 19:30", "end 19:30", "planned finish 19:30", "landing 22:30",
            "arrival 08:20", "end time 16:00", "landing at 22:30", "arrival is 08:20",
            "check out", "check-out", "checkout", "check out 19:30"
        )
        val finishIt = listOf(
            "fine 19:30", "termine 19:30", "arrivo 08:20", "atterraggio 22:30",
            "fine alle 19:30", "arrivo alle 08:20", "check out", "check-out 19:30"
        )
        val positions = listOf("head", "mid", "tail")
        val out = mutableListOf<Case>()
        for (plan in plansEn) for (w in finishEn) for (pos in positions) {
            out += Case("en", place(plan, w, pos))
        }
        for (plan in plansIt) for (w in finishIt) for (pos in positions) {
            out += Case("it", place(plan, w, pos))
        }
        return out
    }

    @Test
    fun property_finishOrCheckOut_neverConfirmable_yesZeroCalc() = runBlocking {
        val fails = mutableListOf<String>()
        val all = cases()
        for ((i, c) in all.withIndex()) {
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val e = engine(env)
            val session = AletheiaDutySessions.forConversation("r60-finish-$i")
            val first = e.answer(c.msg, c.lang, emptyList(), session)
            val yes = e.answer(if (c.lang == "it") "sì" else "yes", c.lang, listOf(c.msg), session)
            val ok = !first.awaitingDutyConfirm && !isCalc(first.text) && !isCalc(yes.text)
            if (!ok) {
                fails += "lang=${c.lang} await=${first.awaitingDutyConfirm} " +
                    "firstCalc=${isCalc(first.text)} yesCalc=${isCalc(yes.text)} msg=${c.msg}"
            }
        }
        assertTrue(
            "R60 finish/check-out cases that confirm or calculate (${fails.size}/${all.size}):\n" +
                fails.joinToString("\n"),
            fails.isEmpty()
        )
    }

    @Test
    fun plannedFinishWithTbdReport_engineNeverConfirmsOrCalculates() = runBlocking {
        val msg = "GACA, report time TBD, current time 11:00, planned finish 20:00, 2 sectors"
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r60-planned-finish-tbd")
        val first = e.answer(msg, "en", emptyList(), session)
        val yes = e.answer("yes", "en", listOf(msg), session)
        assertTrue(first.text, !first.awaitingDutyConfirm && !isCalc(first.text))
        assertTrue(yes.text, !isCalc(yes.text))
        assertTrue(first.text, !(first.text.contains("20:00") && first.text.contains("Reference maximum FDP")))
    }

    /** R60b: residues found by the independent R1 (Gemini, 31/12) on fe1ec90. */
    @Test
    fun r1Residues_checkingOutDashesUnderscoreOrphanEndTime_neverConfirmable() = runBlocking {
        val msgs = listOf(
            "GACA, report 07:10, 2 sectors, checking out",
            "FAR 117, start 20:30, 3 sectors, checking-out",
            "GACA, report 07:10, 2 sectors, check\u2013out",
            "GACA, report 07:10, 2 sectors, check\u2014out",
            "GACA, report 07:10, 2 sectors, check_out",
            "GACA, report 07:10, 2 sectors, checked out",
            "GACA, report 07:10, 2 sectors, end time",
            "EASA, report 12:40, 6 sectors, end time: 19:30"
        )
        val fails = mutableListOf<String>()
        for ((i, msg) in msgs.withIndex()) {
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val e = engine(env)
            val session = AletheiaDutySessions.forConversation("r60b-$i")
            val first = e.answer(msg, "en", emptyList(), session)
            val yes = e.answer("yes", "en", listOf(msg), session)
            if (first.awaitingDutyConfirm || isCalc(first.text) || isCalc(yes.text)) {
                fails += "await=${first.awaitingDutyConfirm} yesCalc=${isCalc(yes.text)} msg=$msg"
            }
        }
        assertTrue(fails.joinToString("\n"), fails.isEmpty())
    }

    /** R60b: a real ask for the legality end time still calculates (no over-blocking). */
    @Test
    fun legalityEndTimeAsk_stillConfirmsAndCalculates() = runBlocking {
        val msg = "What is my legality end time? GACA, report 07:10, 2 sectors"
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r60b-ask")
        val first = e.answer(msg, "en", emptyList(), session)
        val yes = e.answer("yes", "en", listOf(msg), session)
        assertTrue(first.text, first.awaitingDutyConfirm || isCalc(first.text))
        assertTrue(yes.text, isCalc(first.text) || isCalc(yes.text))
    }

    @Test
    fun uncoveredTokens_reportFinishLabelAndCheckOut() {
        val a = AletheiaOfflineNativeGuards.uncoveredDutyTokens("GACA, start 12:40, 6 sectors, check out")
        assertTrue(a.toString(), "check out" in a)
        val b = AletheiaOfflineNativeGuards.uncoveredDutyTokens("FAR 117, presentazione 05:55, 3 settori, fine 19:30")
        assertTrue(b.toString(), "fine" in b)
        val c = AletheiaOfflineNativeGuards.uncoveredDutyTokens("FAR 117, report 20:30, 2 sectors, landing 22:30")
        assertTrue(c.toString(), "landing" in c)
        val d = AletheiaOfflineNativeGuards.uncoveredDutyTokens("GACA, start 07:40, 1 sector, arrival 08:20")
        assertTrue(d.toString(), "arrival" in d)
    }

    @Test
    fun normalPlans_stillConfirmable_andYesCalculates() = runBlocking {
        val plans = listOf(
            "en" to "GACA, report 07:10, 2 sectors",
            "en" to "FAR 117, start 20:30, 3 sectors",
            "en" to "EASA, report 12:40, 6 sectors",
            "it" to "GACA, presentazione 07:10, 2 settori",
            "it" to "FAR 117, inizio 20:30, 3 settori",
            "it" to "EASA, inizio 12:40, 6 settori"
        )
        val fails = mutableListOf<String>()
        for ((i, p) in plans.withIndex()) {
            val (lang, msg) = p
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val e = engine(env)
            val session = AletheiaDutySessions.forConversation("r60-normal-$i")
            val first = e.answer(msg, lang, emptyList(), session)
            val yes = e.answer(if (lang == "it") "sì" else "yes", lang, listOf(msg), session)
            if (!(first.awaitingDutyConfirm && isCalc(yes.text))) fails += msg
        }
        assertEquals("normal plans that no longer confirm+calculate: $fails", 0, fails.size)
    }
}
