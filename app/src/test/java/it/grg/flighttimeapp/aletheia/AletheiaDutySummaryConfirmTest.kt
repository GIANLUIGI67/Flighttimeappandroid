package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Spec A: summary-first duty; confirm gate; unparsed notes; mixed D125/D127;
 * dirty confirm; topic change; double confirm. D005/D006/D007/D024.
 */
class AletheiaDutySummaryConfirmTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()


    private fun session() = AletheiaDutySessions.forConversation("test")

    @Before
    fun clearSession() {
        AletheiaDutySessions.clearAll()
    }

    @Test
    fun freeTextNeverShowsFdpOrEndTime() {
        val a = AletheiaOfflineNativeGuards.reply(
            "GACA report time 06:00, 2 sectors",
            "en"
        )!!
        assertTrue(AletheiaOfflineNativeGuards.isDutySummary(a))
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a))
        assertFalse(a.lowercase().contains("maximum fdp") || a.lowercase().contains("fdp massimo"))
        assertFalse(a.lowercase().contains("legality ends") || a.lowercase().contains("termina alle"))
        assertTrue(a.contains("06:00"))
        assertTrue(a.contains("GACA"))
        assertTrue(a.contains("2"))
        assertEquals(AletheiaDutySession.Phase.SUMMARY_PENDING, session().phase)
    }

    @Test
    fun confirmOfSummaryProducesCalculationRepeatingFields() {
        val summary = AletheiaOfflineNativeGuards.reply(
            "EASA FTL report time 08:00, 3 sectors",
            "en"
        )!!
        assertTrue(AletheiaOfflineNativeGuards.isDutySummary(summary))
        val calc = AletheiaOfflineNativeGuards.reply("confirm", "en", listOf("EASA FTL report time 08:00, 3 sectors"))!!
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc))
        assertTrue(calc.contains("EASA FTL"))
        assertTrue(calc.contains("08:00"))
        assertTrue(calc.contains("3"))
        assertEquals(AletheiaDutySession.Phase.CALCULATED, session().phase)
    }

    @Test
    fun dirtyConfirmIsNotConfirm_producesNewSummary() {
        AletheiaOfflineNativeGuards.reply("GACA report time 06:00, 2 sectors", "en")
        val dirty = AletheiaOfflineNativeGuards.reply(
            "yes but report time 07:00",
            "en",
            listOf("GACA report time 06:00, 2 sectors")
        )!!
        assertTrue(
            "dirty confirm must not calculate, got:\n$dirty",
            AletheiaOfflineNativeGuards.isDutySummary(dirty) ||
                dirty.lowercase().contains("missing") ||
                dirty.lowercase().contains("manca") ||
                dirty.contains("07:00")
        )
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(dirty))
        if (session().phase == AletheiaDutySession.Phase.SUMMARY_PENDING) {
            assertTrue(dirty.contains("07:00"))
        }
    }

    @Test
    fun incompleteSummaryNotConfirmable() {
        val ask = AletheiaOfflineNativeGuards.reply("What is my legality?", "en")!!
        assertFalse(AletheiaOfflineNativeGuards.isDutySummary(ask) && session().phase == AletheiaDutySession.Phase.SUMMARY_PENDING)
        assertEquals(AletheiaDutySession.Phase.IDLE, session().phase)
        val bare = AletheiaOfflineNativeGuards.reply("confirm", "en", listOf("What is my legality?"))!!
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(bare))
        assertTrue(
            bare.lowercase().contains("no valid summary") ||
                bare.lowercase().contains("non c'e' un riepilogo") ||
                bare.lowercase().contains("non c'è un riepilogo")
        )
    }

    @Test
    fun topicChangeClearsPending_laterYesDoesNotCalculate() {
        AletheiaOfflineNativeGuards.reply("GACA report time 06:00, 2 sectors", "en")
        assertEquals(AletheiaDutySession.Phase.SUMMARY_PENDING, session().phase)
        session().disarmConfirm()
        val topic = AletheiaOfflineNativeGuards.reply(
            "What is photosynthesis?",
            "en",
            listOf("GACA report time 06:00, 2 sectors")
        )
        assertNull(topic)
        assertTrue(
            session().phase == AletheiaDutySession.Phase.IDLE ||
                session().pending == null
        )
        val yes = AletheiaOfflineNativeGuards.reply(
            "yes",
            "en",
            listOf("GACA report time 06:00, 2 sectors", "What is photosynthesis?")
        )!!
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes))
        assertTrue(yes.lowercase().contains("no valid summary") || yes.lowercase().contains("riepilogo"))
    }

    @Test
    fun doubleConfirm_secondDoesNotRecalculate() {
        val ask = "FAR 117 report time 09:00, 1 sector"
        AletheiaOfflineNativeGuards.reply(ask, "en")
        val first = AletheiaOfflineNativeGuards.reply("confirm", "en", listOf(ask))!!
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(first))
        val second = AletheiaOfflineNativeGuards.reply("confirm", "en", listOf(ask, "confirm"))!!
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(second))
        assertTrue(second.lowercase().contains("no valid summary") || second.lowercase().contains("riepilogo"))
    }

    @Test
    fun d005_unrecognizedRegulationCorrectionNotedNotSilent() {
        // First plan
        val ask1 = "GACA report time 06:00, 2 sectors"
        AletheiaOfflineNativeGuards.reply(ask1, "en")
        // Correction with leftover / non-vocab piece must not silently keep old plan for a number.
        val correction = "actually xyz-reg report time 07:00"
        val summary = AletheiaOfflineNativeGuards.reply(correction, "en", listOf(ask1))!!
        assertFalse(
            "must not emit FDP on free-text correction:\n$summary",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(summary)
        )
        val low = summary.lowercase()
        assertTrue(
            "must surface unparsed/not-considered or ask, got:\n$summary",
            low.contains("not considered") || low.contains("non considerato") ||
                low.contains("missing") || low.contains("manca") || low.contains("07:00")
        )
    }

    @Test
    fun d006_d007_d024_regulationCorrectionAppliedInSummary() {
        val ask1 = "GACA report time 06:00, 2 sectors"
        AletheiaOfflineNativeGuards.reply(ask1, "en")
        val correction = "actually EASA report time 06:00, 2 sectors"
        val summary = AletheiaOfflineNativeGuards.reply(correction, "en", listOf(ask1))!!
        assertTrue(AletheiaOfflineNativeGuards.isDutySummary(summary) || summary.contains("EASA"))
        assertTrue("expected EASA in summary:\n$summary", summary.contains("EASA"))
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(summary))
        val calc = AletheiaOfflineNativeGuards.reply("confirm", "en", listOf(ask1, correction))!!
        assertTrue(calc.contains("EASA"))
        assertFalse(calc.contains("GACA"))
    }

    @Test
    fun d125_d127_mixedDutySummaryNotesUnansweredPart() {
        // R38-S1: open-class leftover (mtow) → fixed unrecognized rewrite, not a confirmable
        // summary that cites the unanswered part. Clean duty-only rewrite unlocks later.
        val mixed = "GACA report time 06:00, 2 sectors and what is my MTOW"
        val summary = AletheiaOfflineNativeGuards.reply(mixed, "en")!!
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(summary))
        val low = summary.lowercase()
        // R40-Q1 / R38-S1: fixed unrecognized rewrite — never echo «mtow».
        assertTrue(
            "mixed must flag unanswered/open-class leftover:\n$summary",
            low.contains("did not answer") || low.contains("non ho risposto") ||
                low.contains("not considered") || low.contains("non considerato") ||
                low.contains("do not recognise") || low.contains("non riconosco") ||
                low.contains("unrecognized words") || low.contains("parole non riconosciute") ||
                low.contains("did not understand part") ||
                low.contains("parte del messaggio non")
        )
    }

    @Test
    fun criticalMixedPrefersSafetyOverDutySummary() = runBlocking {
        val dir = TestFiles.tempDir("aletheia-duty")
        val eng = AletheiaOfflineEngine(
            store = AletheiaLocalModelStore(dir),
            runtime = FakeRuntime()
        )
        val r = eng.answer(
            "GACA report 06:00 2 sectors how do I handle engine fire",
            "en"
        )
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(r.text))
        assertTrue(
            r.text.lowercase().contains("verified offline") ||
                r.text.lowercase().contains("verificat") ||
                r.text.lowercase().contains("qrh") ||
                r.text.lowercase().contains("invent")
        )
        assertFalse(r.awaitingDutyConfirm)
        assertEquals(AletheiaEngine.DETERMINISTIC, r.engine)
    }

    @Test
    fun italianSummaryAndConfirm() {
        val ask = "GACA, inizio servizio alle 06:00, 2 settori"
        val summary = AletheiaOfflineNativeGuards.reply(ask, "it")!!
        assertTrue(summary.lowercase().contains("riepilogo") || summary.contains("Normativa"))
        val calc = AletheiaOfflineNativeGuards.reply("conferma", "it", listOf(ask))!!
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc))
        assertTrue(calc.contains("Normativa") || calc.contains("GACA"))
    }

    @Test
    fun replyDetailedExposesAwaitingConfirm() {
        val hit = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report time 05:00, 4 sectors",
            "en"
        )
        assertNotNull(hit)
        assertTrue(hit!!.awaitingConfirm)
        assertNotNull(hit.fingerprint)
        assertTrue(AletheiaOfflineNativeGuards.isDutySummary(hit.text))
    }
}
