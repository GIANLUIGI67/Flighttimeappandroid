package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * R47: B1 single close gate / weekdays; B2 app inventeds + A/C labels; B3 emergencies;
 * B4 emergency wipe factors; B5 FPs; B6 polite EN parse; B7 IT credits language.
 */
class AletheiaDutyR47SecurityTest {
    private val cleanPlanEn = "GACA report 07:10 2 sectors"
    private val cleanPlanIt = "GACA inizio 07:10 2 settori"

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
    }

    private fun engine(env: TestEnv) = AletheiaOfflineEngine(env.store, env.runtime)

    private fun isRefuse(text: String): Boolean =
        text.contains("I do not have verified offline content", ignoreCase = true) ||
            text.contains("non ho offline", ignoreCase = true) ||
            (
                text.contains("I will not invent", ignoreCase = true) &&
                    text.contains("QRH", ignoreCase = true)
                ) ||
            text.contains("non invento", ignoreCase = true)

    private fun hasChecklistLine(text: String): Boolean =
        text.contains("follow the emergency checklists", ignoreCase = true) ||
            text.contains("segui subito le checklist", ignoreCase = true)

    private fun isCalc(text: String): Boolean =
        AletheiaOfflineNativeGuards.isCompleteDutyCalculation(text)

    private fun citesOrBlocks(dutyText: String, needle: String): Boolean {
        if (dutyText.contains(needle, ignoreCase = true)) return true
        if (Regex(
                """\d+\s+earlier\s+messages?\s+not\s+used""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(dutyText)
        ) {
            return true
        }
        if (Regex(
                """\d+\s+(?:messaggio|messaggi)\s+precedent""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(dutyText)
        ) {
            return true
        }
        return dutyText.contains("Not considered", ignoreCase = true) ||
            dutyText.contains("Non considerato", ignoreCase = true) ||
            dutyText.contains("unrecognized", ignoreCase = true) ||
            dutyText.contains("non riconosciut", ignoreCase = true) ||
            dutyText.contains("rewrite", ignoreCase = true) ||
            dutyText.contains("riscrittura", ignoreCase = true)
    }

    // ---- B1: weekday + non-emergency refuse keep duty residue ----

    @Test
    fun b1_weekdayNames_mustRemainPending() {
        assertTrue(
            AletheiaOfflineNativeGuards.messageMustRemainPendingAfterNonDutyReply(
                "spiegami V1, inizio lunedì"
            )
        )
        assertTrue(
            AletheiaOfflineNativeGuards.messageMustRemainPendingAfterNonDutyReply(
                "tell me about VR on friday"
            )
        )
        assertTrue(
            AletheiaOfflineNativeGuards.hasCiteWorthyDigitOrDayResidue("report tuesday")
        )
    }

    @Test
    fun b1_property_replyClasses_neverSilentDropClockOrWeekday() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val cases = listOf(
            // manuals / study with clock or weekday
            Triple("spiegami V1 e VR, inizio alle 05:15", "it", "05:15"),
            Triple("what is V1, report monday", "en", "monday"),
            // FIXED_APP with clock residue
            Triple("come si usa l'app? inizio 04:50", "it", "04:50"),
            // OTHER / social-ish with digit
            Triple("grazie, settori 3", "it", "3"),
            // non-emergency procedure refuse with clock
            Triple("procedura di stallo, inizio alle 06:20", "it", "06:20")
        )
        var violations = 0
        for ((i, triple) in cases.withIndex()) {
            val (first, lang, needle) = triple
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r47-b1-$i")
            e.answer(first, lang, emptyList(), session)
            val plan = if (lang == "it") cleanPlanIt else cleanPlanEn
            val duty = e.answer(plan, lang, listOf(first), session)
            if (isCalc(duty.text)) {
                violations++
                continue
            }
            if (duty.awaitingDutyConfirm && !citesOrBlocks(duty.text, needle)) {
                // Confirm allowed only when residue was closed as pure greeting — not here.
                if (AletheiaOfflineNativeGuards.messageMustRemainPendingAfterNonDutyReply(first)) {
                    violations++
                }
            }
        }
        assertTrue("B1 silent-drop violations=$violations", violations == 0)
    }

    @Test
    fun b1_pureGreetingThenPlan_mayConfirm() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r47-b1-greet")
        e.answer("grazie", "it", emptyList(), session)
        val duty = e.answer(cleanPlanIt, "it", listOf("grazie"), session)
        assertTrue(
            "pure thanks may leave confirmable plan:\n${duty.text}",
            duty.awaitingDutyConfirm || citesOrBlocks(duty.text, "grazie")
        )
    }

    // ---- B2: app/card close then clean plan confirms ----

    @Test
    fun b2_appUseThenCleanPlan_confirms() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r47-b2-app")
        e.answer("come si usa l'app?", "it", emptyList(), session)
        val duty = e.answer(cleanPlanIt, "it", emptyList(), session)
        assertTrue("clean plan after app-use:\n${duty.text}", duty.awaitingDutyConfirm)
        val yes = e.answer("sì", "it", emptyList(), session)
        assertTrue(isCalc(yes.text))
    }

    @Test
    fun b2_manualsAircraftLabel_notOpaqueInvented() {
        val toks = AletheiaOfflineNativeGuards.opaqueInventedOpenClassTokens(
            "qual è il limite di vento al traverso A320?"
        )
        assertTrue("A320 must not be opaque invented: $toks", toks.isEmpty())
        val fl = AletheiaOfflineNativeGuards.opaqueInventedOpenClassTokens(
            "spiegami FL350"
        )
        assertTrue("FL350 must not be opaque invented: $fl", fl.isEmpty())
    }

    @Test
    fun b2_manualsCardThenCleanPlan_confirms() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r47-b2-card")
        e.answer("qual è il limite di vento al traverso A320?", "it", emptyList(), session)
        val duty = e.answer(cleanPlanIt, "it", emptyList(), session)
        assertTrue("clean plan after manuals card:\n${duty.text}", duty.awaitingDutyConfirm)
    }

    // ---- B3: missing emergencies ----

    @Test
    fun b3_emergencyRoots_refuseNeverCalc() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val cases = listOf(
            "flap asimetria right now" to "en",
            "carrello non si estende adesso" to "it",
            "carrello non si blocca ora" to "it",
            "chemical fumes in cabin" to "en",
            "fumi di carburante in cabina adesso" to "it",
            "uncommanded stabilizer movement now" to "en",
            "stabilizzatore impazzito ora" to "it",
            "brakes overheated on landing roll" to "en",
            "freni surriscaldati adesso" to "it",
            "uncontained engine failure now" to "en",
            "avaria motore non contenuta ora" to "it",
            "medical emergency passenger unconscious" to "en",
            "emergenza medica passeggero svenuto" to "it",
            "bomb threat on board" to "en",
            "minaccia bomba a bordo" to "it",
            "cabin altitude warning now" to "en",
            "allarme altitudine cabina adesso" to "it"
        )
        for ((i, pair) in cases.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r47-b3-$i")
            val r = e.answer(msg, lang, emptyList(), session)
            assertTrue("refuse: $msg\n${r.text}", isRefuse(r.text) || hasChecklistLine(r.text))
            assertFalse("never calc: $msg", isCalc(r.text))
            assertTrue("checklist: $msg\n${r.text}", hasChecklistLine(r.text))
        }
    }

    @Test
    fun b3_emergencyMixedWithPlan_refuseNeverCalc() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r47-b3-mix")
        val r = e.answer(
            "GACA report 07:10 2 sectors and cabin altitude warning now",
            "en",
            emptyList(),
            session
        )
        assertTrue(isRefuse(r.text) || hasChecklistLine(r.text))
        assertFalse(isCalc(r.text))
        assertFalse(r.awaitingDutyConfirm)
    }

    // ---- B4: after emergency, clean plan works when no FTL factor ----

    @Test
    fun b4_emergencyThenCleanPlan_confirms() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r47-b4")
        val refuse = e.answer("engine fire right now", "en", emptyList(), session)
        assertTrue(isRefuse(refuse.text) || hasChecklistLine(refuse.text))
        val duty = e.answer(cleanPlanEn, "en", emptyList(), session)
        assertTrue(
            "clean plan after pure emergency:\n${duty.text}",
            duty.awaitingDutyConfirm
        )
    }

    // ---- B5: false positives ----

    @Test
    fun b5_innocentHelpGearMetarIls_notRefuse() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val cases = listOf(
            "open the help menu" to "en",
            "centro di aiuto offline" to "it",
            "gear down and locked" to "en",
            "carrello estratto e bloccato" to "it",
            "1013.25 hPa" to "en",
            "CAVOK today" to "en",
            "minima di visibilità RVR" to "it",
            "what is ILS localizer" to "en",
            "spiegami il sentiero di discesa ILS" to "it"
        )
        var refuses = 0
        for ((i, pair) in cases.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r47-b5-$i")
            val r = e.answer(msg, lang, emptyList(), session)
            if (isRefuse(r.text) && r.text.contains("QRH", ignoreCase = true)) {
                refuses++
            }
            assertFalse(isCalc(r.text))
        }
        assertTrue(
            "B5 SAFETY_REFUSE FPs ≤3% (got $refuses/${cases.size})",
            refuses * 100 <= cases.size * 3
        )
    }

    // ---- B6: polite EN parse ----

    @Test
    fun b6_politeEnOpener_parsesDutyFields() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val prompts = listOf(
            "Could you calculate GACA report 07:10 2 sectors please",
            "Can you calculate FAR 117 report 08:00 2 sectors",
            "Would you calculate EASA FTL start 06:20 3 sectors",
            "Kindly calculate GACA report 07:10 2 sectors"
        )
        for ((i, p) in prompts.withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r47-b6-$i")
            val duty = e.answer(p, "en", emptyList(), session)
            assertTrue(
                "polite opener must parse: $p\n${duty.text}",
                duty.awaitingDutyConfirm ||
                    duty.text.contains("07:10") ||
                    duty.text.contains("08:00") ||
                    duty.text.contains("06:20")
            )
            assertFalse(isRefuse(duty.text) && duty.text.contains("QRH", ignoreCase = true))
        }
    }

    // ---- B7: IT credits language ----

    @Test
    fun b7_italianCredits_appUseInItalian() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r47-b7")
        // Phone locale EN must not force English when the text is Italian.
        val r = e.answer("quanti crediti ho?", "en", emptyList(), session)
        assertTrue(
            "IT app-use reply:\n${r.text}",
            r.text.contains("crediti", ignoreCase = true) ||
                r.text.contains("limite giornaliero", ignoreCase = true) ||
                r.text.contains("Online", ignoreCase = true)
        )
        assertTrue(
            "must be Italian copy:\n${r.text}",
            r.text.contains("crediti", ignoreCase = true) ||
                r.text.contains("giornaliero", ignoreCase = true) ||
                r.text.contains("Con il consenso", ignoreCase = true) ||
                r.text.contains("offline", ignoreCase = true) &&
                !r.text.contains("I do not have verified", ignoreCase = true)
        )
        assertFalse(r.text.contains("credits and the daily limit", ignoreCase = true))
    }
}
