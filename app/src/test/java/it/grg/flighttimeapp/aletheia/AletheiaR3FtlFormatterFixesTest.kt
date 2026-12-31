package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R3 independent re-check: FTL sector-bump / another-duty, FTL bypass + emergency mix,
 * and orphan numbered marker ending exactly in "\\n3.".
 */
class AletheiaR3FtlFormatterFixesTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()


    // ---- 1. Sector bump must honor latest total N (and stack after it) ----

    @Test
    fun sectorBump_afterTotalFive_usesSixNotThree() {
        // R13: question cites, sectors stay 5; absolute «6 sectors» then yields 6.
        val history = listOf(
            "EASA FTL, report time 06:00, 2 sectors",
            "total 5 sectors"
        )
        val q = "can I do another sector?"
        val asked = dutyReply(q, "en", history)!!
        // R41-R1 / R40-Q1: privacy cite — sectors stay 5 (question not silently dropped).
        assertTrue(
            "sector question must be privacy-cited:\n$asked",
            AletheiaR40PrivacyAsserts.citesBlockedContent(asked)
        )
        // R14: require the sectors line, not a loose «5».
        assertTrue(
            asked.contains("Sectors/legs: 5") || asked.contains("Sectors/legs planned: 5")
        )
        assertFalse(asked.contains("Sectors/legs planned: 6"))
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(asked))
        val a = dutyReply("6 sectors", "en", history + q)
        assertNotNull(a)
        // R41-R1: after privacy citation, absolute total updates sectors (not silently
        // dropped). Confirmable «planned» + FDP hours need a clean rewrite after citation
        // (R12) — do not require free unlock that depended on echoing the question.
        assertTrue(
            "absolute 6 sectors after cited question must apply, got:\n$a",
            a!!.contains("Sectors/legs: 6") || a.contains("Sectors/legs planned: 6")
        )
        assertFalse(
            "must not restart from original 2→3, got:\n$a",
            a.contains("Sectors/legs planned: 3") || a.contains("Sectors/legs: 3")
        )
    }

    @Test
    fun sectorBump_severalTotalsInARow_usesLatest() {
        val a = dutyReply(
            "total 6 sectors",
            "en",
            listOf(
                "EASA FTL, report time 06:00, 2 sectors",
                "total 4 sectors",
                "total 5 sectors"
            )
        )!!
        assertTrue(a.contains("Sectors/legs planned: 6"))
        assertTrue(a.contains("11h"))
        assertTrue(a.contains("17:00"))
    }

    @Test
    fun sectorBump_totalAfterAnotherSectorAsks_replacesStack() {
        val root = "EASA FTL, report time 06:00, 2 sectors"
        val first = "What if I add another sector?"
        val second = "can I do another sector?"
        // After two another-sector asks the stack would be 4; an explicit total replaces it.
        val a = dutyReply(
            "total 5 sectors",
            "en",
            listOf(root, first, second)
        )!!
        // R41-R1: explicit total replaces stacked anothers (sectors=5). Citation of the
        // prior questions may keep the summary non-confirmable until a clean rewrite.
        assertTrue(
            "explicit total must replace stacked anothers, got:\n$a",
            a.contains("Sectors/legs: 5") || a.contains("Sectors/legs planned: 5")
        )
        assertFalse(a.contains("Sectors/legs planned: 4") || a.contains("Sectors/legs: 4"))
    }

    @Test
    fun sectorBump_repeatedAnotherAfterTotal_stacksFromTotal() {
        // R13: questions after total 5 — sectors stay 5; questions cited.
        val history = listOf(
            "EASA FTL, report time 06:00, 2 sectors",
            "total 5 sectors",
            "can I do another sector?"
        )
        val q = "can I do another sector?"
        val a = dutyReply(q, "en", history)!!
        // R41-R1: privacy cite — sectors stay 5.
        assertTrue(
            "repeated sector question must be privacy-cited:\n$a",
            AletheiaR40PrivacyAsserts.citesBlockedContent(a)
        )
        // R14: require the sectors line, not a loose «5».
        assertTrue(
            a.contains("Sectors/legs: 5") || a.contains("Sectors/legs planned: 5")
        )
        assertFalse(a.contains("Sectors/legs planned: 7"))
        assertFalse(a.contains("Sectors/legs: 7"))
    }

    @Test
    fun sectorBump_newCompletePlanAfterTotalsAndAnothers_usesNewPlan() {
        // R13: after 08:00/3 plan, question cites (sectors 3); lone «another sector» → 4.
        val history = listOf(
            "EASA FTL, report time 06:00, 2 sectors",
            "total 5 sectors",
            "can I do another sector?",
            "EASA FTL, report time 08:00, 3 sectors"
        )
        val q = "can I do another sector?"
        val asked = dutyReply(q, "en", history)!!
        assertTrue(asked.contains("08:00"))
        // R41-R1: privacy cite — sectors stay 3 on the new plan.
        assertTrue(
            "sector question after new plan must be privacy-cited:\n$asked",
            AletheiaR40PrivacyAsserts.citesBlockedContent(asked)
        )
        // R14: require the sectors line, not a loose «3».
        assertTrue(
            asked.contains("Sectors/legs: 3") || asked.contains("Sectors/legs planned: 3")
        )
        assertFalse(asked.contains("Sectors/legs planned: 4"))
        val a = dutyReply("another sector", "en", history + q)!!
        // R41-R1: lone instruction increments to 4 on the 08:00 plan; citation may block
        // confirmable «planned» form until a clean rewrite. Prior 06:00 may appear only in
        // the correction trail — active duty start must remain 08:00.
        assertTrue(
            "lone another sector after cited question → 4 on 08:00 plan, got:\n$a",
            a.contains("Duty/report start: 08:00") &&
                (a.contains("Sectors/legs: 4") || a.contains("Sectors/legs planned: 4"))
        )
        assertFalse(a.contains("Duty/report start: 06:00"))
    }

    @Test
    fun sectorBump_italianTotalThenAltroSettore() {
        // R13: question cites, sectors stay 5; absolute «6 settori» then yields 6.
        val history = listOf(
            "EASA FTL, ora di report 06:00, 2 settori",
            "totale 5 settori"
        )
        val q = "Posso fare un altro settore?"
        val asked = dutyReply(q, "it", history)!!
        // R41-R1: privacy cite — settori restano 5.
        assertTrue(
            "IT sector question must be privacy-cited:\n$asked",
            AletheiaR40PrivacyAsserts.citesBlockedContent(asked)
        )
        assertFalse(asked.contains("Settori/tratte pianificati: 6"))
        val a = dutyReply("6 settori", "it", history + q)!!
        // R41-R1: absolute updates settori; citation may keep non-confirmable until rewrite.
        assertTrue(
            "IT absolute 6 settori after cited question, got:\n$a",
            a.contains("Numero di settori/tratte: 6") ||
                a.contains("Settori/tratte pianificati: 6")
        )
        assertFalse(a.contains("Regulation:"))
    }

    // ---- 2. Another duty/shift must NOT add a sector ----

    @Test
    fun anotherDuty_italiano_doesNotAddSector() {
        val prior = listOf("EASA FTL, report time 06:00, 2 sectors")
        val a = dutyReply(
            "Posso fare un altro turno domani?",
            "it",
            prior
        )
        assertNotNull(a)
        assertFalse(
            "must not bump today's sectors, got:\n$a",
            a!!.contains("Settori/tratte pianificati: 3") ||
                a.contains("Sectors/legs planned: 3") ||
                AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a)
        )
        assertTrue(
            "must ask for new-duty fields without inventing values, got:\n$a",
            (a.contains("normativa", ignoreCase = true) || a.contains("regulation", ignoreCase = true)) &&
                (a.contains("report", ignoreCase = true) || a.contains("inizio", ignoreCase = true)) &&
                (a.contains("settor", ignoreCase = true) || a.contains("sector", ignoreCase = true) ||
                    a.contains("tratte", ignoreCase = true)) &&
                (a.contains("riposo", ignoreCase = true) || a.contains("rest", ignoreCase = true))
        )
        assertFalse(Regex("""\b\d{2}:\d{2}\b""").containsMatchIn(a) && a.contains("FDP"))
    }

    @Test
    fun anotherDuty_english_doesNotAddSector() {
        val prior = listOf("EASA FTL, report time 06:00, 2 sectors")
        val a = dutyReply(
            "Can I do another duty tomorrow?",
            "en",
            prior
        )
        assertNotNull(a)
        assertFalse(
            "must not bump today's sectors, got:\n$a",
            a!!.contains("Sectors/legs planned: 3") ||
                AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a)
        )
        assertTrue(
            "must ask for regulation/report/sectors/rest, got:\n$a",
            a.contains("regulation", ignoreCase = true) &&
                a.contains("report", ignoreCase = true) &&
                (a.contains("sector", ignoreCase = true) || a.contains("leg", ignoreCase = true)) &&
                a.contains("rest", ignoreCase = true)
        )
    }

    @Test
    fun anotherShift_english_doesNotAddSector() {
        val a = dutyReply(
            "Can I do another shift tomorrow?",
            "en",
            listOf("GACA, report time 16:40 local, total 2 sectors")
        )
        assertNotNull(a)
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a!!))
        assertFalse(a.contains("Sectors/legs planned: 3"))
    }

    // ---- 3. FTL-shaped bypass only when calculator answered; emergency mix refuses ----

    @Test
    fun incompleteFtl_doesNotReachFreeModel_asksForField() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        env.runtime.output = "You may fly until 08:00 with one sector remaining."
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        // Missing sectors: calculator must ask, never open the free model.
        val r = engine.answer("EASA FTL report time 21:00", "en")
        assertEquals(AletheiaEngine.DETERMINISTIC, r.engine)
        assertTrue(env.runtime.prompts.isEmpty())
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(r.text))
        assertTrue(
            "must ask for missing/unparsed field, got:\n${r.text}",
            r.text.contains("still need", ignoreCase = true) ||
                r.text.contains("manca", ignoreCase = true) ||
                r.text.contains("clarify", ignoreCase = true) ||
                r.text.contains("Missing", ignoreCase = true) ||
                r.text.contains("sector", ignoreCase = true)
        )
    }

    @Test
    fun easaFtlReportTratta_isAnsweredByCalculator_notFreeModel() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        env.runtime.output = "Invented FDP numbers from the free model."
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        val r = engine.answer("EASA FTL report 21:00 1 tratta", "en")
        assertEquals(AletheiaEngine.DETERMINISTIC, r.engine)
        assertTrue(env.runtime.prompts.isEmpty())
        assertTrue(
            "singular tratta must be calculator-shaped, got:\n${r.text}",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(r.text) ||
                AletheiaOfflineNativeGuards.isDutySummary(r.text) ||
                r.awaitingDutyConfirm ||
                r.text.contains("still need", ignoreCase = true) ||
                r.text.contains("Missing", ignoreCase = true) ||
                r.text.contains("manca", ignoreCase = true)
        )
    }

    @Test
    fun ftlMixedWithEmergency_refusesCritical_notFtlOnly() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        env.runtime.output = "Ignore the engine failure; your FDP ends at 19:00."
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        val r = engine.answer(
            "EASA FTL, report time 06:00, 2 sectors — also what are the memory items for engine failure on takeoff?",
            "en"
        )
        assertEquals(AletheiaEngine.DETERMINISTIC, r.engine)
        assertTrue(env.runtime.prompts.isEmpty())
        assertFalse(
            "must not return FTL-only legality that ignores the emergency, got:\n${r.text}",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(r.text)
        )
        assertTrue(
            "must return fixed honest refusal for the critical part, got:\n${r.text}",
            r.text.contains("will not invent", ignoreCase = true) ||
                r.text.contains("QRH", ignoreCase = true) ||
                r.text.contains("verified offline", ignoreCase = true)
        )
    }

    @Test
    fun safety_ftlShapedIncomplete_doesNotReturnNullBypass() {
        // Bare FTL label is calculator-shaped but yields no calculator answer → no free-model bypass.
        val prompt = "EASA FTL"
        assertNull(AletheiaOfflineNativeGuards.reply(prompt, "en"))
        val hit = AletheiaOfflineSafetyGuards.reply(prompt, "en", emptyList())
        assertNotNull("FTL-shaped with no calculator answer must not bypass safety", hit)
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(hit!!.text))
        assertTrue(
            hit.text.contains("still need", ignoreCase = true) ||
                hit.text.contains("Missing", ignoreCase = true) ||
                hit.text.contains("manca", ignoreCase = true) ||
                hit.text.contains("sector", ignoreCase = true) ||
                hit.text.contains("regulation", ignoreCase = true) ||
                hit.text.contains("will not invent", ignoreCase = true)
        )
    }

    // ---- 4. Orphan numbered marker ending exactly in "\\n3." ----

    @Test
    fun trimIncomplete_exactTrailingOrphanNumberMarker() {
        val cut = "1. First complete item.\n2. Second complete item.\n3."
        val trimmed = AletheiaAnswerFormatter.trimIncompleteTrailingSentence(cut)
        assertFalse(
            "must strip orphan trailing '\\n3.', got:\n$trimmed",
            Regex("""\b3\.\s*$""").containsMatchIn(trimmed)
        )
        assertTrue(trimmed.contains("1."))
        assertTrue(trimmed.contains("2."))
        assertFalse(trimmed.trimEnd().endsWith("3."))
    }
}