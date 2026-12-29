package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * B1–B8 independent verification: closed-vocabulary confirmability, lone-number gating,
 * reject-before-disarm, flight+sectors, aside recall, spaced identifiers, routing, accents.
 * Multi-turn tests use an explicit conversation id and do **not** reset mid-sequence.
 */
class AletheiaDutyBVerificationTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()


    @Before
    fun wipeAllSessions() {
        AletheiaDutySessions.clearAll()
    }

    private fun env(): TestEnv = TestEnv().also { it.prefs.consentAnswered = true }

    // ---- B1 ----

    @Test
    fun b1_equipaggioRinforzato_notConfirmable_quotesWords() = runBlocking {
        val id = "b1-rinforzato"
        val a = env().repo.sendOffline(
            "EASA FTL inizio 06:20 3 settori, equipaggio rinforzato",
            conversationId = id
        )
        assertFalse(a.awaitingDutyConfirm)
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a.answer))
        val low = a.answer.lowercase()
        assertTrue(a.answer.contains("equipaggio") || a.answer.contains("rinforzato"))
        assertTrue(
            low.contains("aumentat") || low.contains("augmented") ||
                low.contains("standby") || low.contains("spezzat") || low.contains("comandante")
        )
        assertTrue(
            low.contains("riscrivi") || low.contains("rewrite") ||
                low.contains("normativa") || low.contains("regulation")
        )
    }

    @Test
    fun b1_rewriteOnlyFields_confirmable_recallsPriorUnrecognized() = runBlocking {
        // R39-P6: restore factor citation (or UNREC_FIXED). Never calculate while silently
        // dropping equipaggio/rinforzato — S1 wipe preserves recognized factors.
        val id = "b1-rewrite"
        val e = env()
        val first = e.repo.sendOffline(
            "EASA FTL inizio 06:20 3 settori, equipaggio rinforzato",
            conversationId = id
        )
        assertFalse(first.awaitingDutyConfirm)
        fun citesFactor(text: String): Boolean =
            text.contains("equipaggio", ignoreCase = true) ||
                text.contains("rinforzat", ignoreCase = true) ||
                text.contains("non considerato", ignoreCase = true) ||
                text.contains("not considered", ignoreCase = true) ||
                text.contains("pending", ignoreCase = true) ||
                text.contains("in sospeso", ignoreCase = true)
        fun isUnrecFixed(text: String): Boolean =
            text.contains("non riconosco", ignoreCase = true) ||
                text.contains("do not recognise", ignoreCase = true)
        var second = e.repo.sendOffline(
            "EASA FTL inizio 06:20 3 settori",
            previousUserMessages = listOf(
                "EASA FTL inizio 06:20 3 settori, equipaggio rinforzato"
            ),
            conversationId = id
        )
        assertTrue(
            "factor must be cited or UNREC_FIXED, never silent-drop:\n${second.answer}",
            citesFactor(second.answer) || isUnrecFixed(second.answer) ||
                !second.awaitingDutyConfirm
        )
        if (!second.awaitingDutyConfirm && !isUnrecFixed(second.answer)) {
            second = e.repo.sendOffline(
                "EASA FTL inizio 06:20 3 settori",
                previousUserMessages = emptyList(),
                conversationId = id
            )
        }
        if (second.awaitingDutyConfirm) {
            assertTrue(
                "confirmable rewrite must still recall factor:\n${second.answer}",
                citesFactor(second.answer)
            )
            val calc = e.repo.confirmDutyOffline(
                second.dutySummaryFingerprint!!,
                conversationId = id
            )
            assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.answer))
            assertTrue(
                "calc must not ignore factor silently:\n${calc.answer}",
                citesFactor(second.answer) || citesFactor(calc.answer)
            )
        } else {
            assertTrue(
                "blocked path must be UNREC_FIXED or still cite factor:\n${second.answer}",
                isUnrecFixed(second.answer) || citesFactor(second.answer)
            )
            assertFalse(
                AletheiaOfflineNativeGuards.isCompleteDutyCalculation(second.answer)
            )
        }
    }

    @Test
    fun b1_explicitUncovered_stillClearerMessage() = runBlocking {
        val id = "b1-uncovered"
        val a = env().repo.sendOffline(
            "GACA report 08:00 3 sectors with standby",
            conversationId = id
        )
        assertFalse(a.awaitingDutyConfirm)
        assertTrue(
            a.answer.lowercase().contains("standby") ||
                a.answer.lowercase().contains("not covered") ||
                a.answer.lowercase().contains("non è coperto") ||
                a.answer.lowercase().contains("non e coperto")
        )
    }

    // ---- B2 ----

    @Test
    fun b2_loneNumberAfterSummary_doesNotBecomeStart() = runBlocking {
        val id = "b2-lone"
        val e = env()
        val s = e.repo.sendOffline("GACA report 08:00 3 sectors", conversationId = id)
        assertTrue(s.awaitingDutyConfirm)
        val lone = e.repo.sendOffline(
            "2",
            previousUserMessages = listOf("GACA report 08:00 3 sectors"),
            conversationId = id
        )
        assertFalse(lone.awaitingDutyConfirm)
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(lone.answer))
        val low = lone.answer.lowercase()
        assertTrue(
            (low.contains("start") || low.contains("inizio") || low.contains("report")) &&
                (low.contains("sector") || low.contains("settor") || low.contains("tratt"))
        )
        assertFalse(
            "must not silently set 02:00 as confirmable start:\n${lone.answer}",
            lone.awaitingDutyConfirm && lone.answer.contains("02:00")
        )
    }

    @Test
    fun b2_loneClockAnswersWhichTime_stillWorks() = runBlocking {
        val id = "b2-which"
        val e = env()
        e.repo.sendOffline("GACA report time 06:00, 2 sectors", conversationId = id)
        val ask = e.repo.sendOffline(
            "also consider 11:45",
            previousUserMessages = listOf("GACA report time 06:00, 2 sectors"),
            conversationId = id
        )
        assertFalse(ask.awaitingDutyConfirm)
        assertTrue(
            ask.answer.lowercase().contains("which") ||
                ask.answer.lowercase().contains("quale")
        )
        val answer = e.repo.sendOffline(
            "11:45",
            previousUserMessages = listOf(
                "GACA report time 06:00, 2 sectors",
                "also consider 11:45"
            ),
            conversationId = id
        )
        assertTrue(answer.awaitingDutyConfirm)
        assertTrue(answer.answer.contains("11:45"))
        val calc = e.repo.confirmDutyOffline(
            answer.dutySummaryFingerprint!!,
            conversationId = id
        )
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.answer))
    }

    // ---- B3 ----

    @Test
    fun b3_noAfterValidSummary_cancelsAndAsksCorrection() = runBlocking {
        val id = "b3-no"
        val e = env()
        val s = e.repo.sendOffline("GACA report 08:00 3 sectors", conversationId = id)
        assertTrue(s.awaitingDutyConfirm)
        val no = e.repo.sendOffline(
            "no",
            previousUserMessages = listOf("GACA report 08:00 3 sectors"),
            conversationId = id
        )
        val low = no.answer.lowercase()
        assertFalse(
            low.contains("no valid summary") || low.contains("non c'è un riepilogo valido") ||
                low.contains("non c'e un riepilogo valido")
        )
        assertTrue(
            low.contains("cancel") || low.contains("annull") ||
                low.contains("correct") || low.contains("corregg")
        )
    }

    @Test
    fun b3_noWithoutSummary_keepsNoValidText() = runBlocking {
        val id = "b3-no-idle"
        val no = env().repo.sendOffline("no", conversationId = id)
        val low = no.answer.lowercase()
        assertTrue(
            low.contains("no valid summary") || low.contains("non c'è un riepilogo") ||
                low.contains("non c'e un riepilogo") || low.contains("riepilogo valido")
        )
    }

    // ---- B4 ----

    @Test
    fun b4_flightIdentifierDoesNotStealSectors() = runBlocking {
        val id = "b4-flight"
        val e = env()
        val a = e.repo.sendOffline(
            "GACA flight SV123 report 09:00 3 sectors",
            conversationId = id
        )
        assertTrue("must be confirmable:\n${a.answer}", a.awaitingDutyConfirm)
        assertTrue(a.answer.contains("3"))
        assertTrue(a.answer.contains("09:00"))
        val calc = e.repo.confirmDutyOffline(
            a.dutySummaryFingerprint!!,
            conversationId = id
        )
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.answer))
    }

    // ---- B5 ----

    @Test
    fun b5_soloCriticalRefuse_recalledInNextSummary() = runBlocking {
        // R38-S2: emergency refuse wipes unused/aside so the next clean plan confirms
        // without re-citing the emergency (P_PIANO_DOPO_EMG). Changed from R37 aside-recall.
        val id = "b5-aside"
        val dir = TestFiles.tempDir("aletheia-b5")
        val session = AletheiaDutySessions.forConversation(id)
        val eng = AletheiaOfflineEngine(
            store = AletheiaLocalModelStore(dir),
            runtime = FakeRuntime()
        )
        val criticalAsk = "smoke in the cabin what should I do right now"
        val refuse = eng.answer(
            criticalAsk,
            locale = "en",
            session = session
        )
        assertTrue(
            refuse.text.lowercase().contains("offline") ||
                refuse.text.lowercase().contains("not invent") ||
                refuse.text.lowercase().contains("qrh")
        )
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(refuse.text))
        assertTrue(
            "R38-S2: emergency wipe clears aside residue",
            session.unansweredAsideNote.isNullOrBlank()
        )
        val summary = eng.answer(
            "GACA report 08:00 3 sectors",
            locale = "en",
            previousUserMessages = listOf(criticalAsk),
            session = session
        )
        assertTrue("clean plan after emergency must confirm:\n${summary.text}", summary.awaitingDutyConfirm)
        assertFalse(
            "must not re-cite emergency smoke:\n${summary.text}",
            summary.text.contains("smoke in the cabin", ignoreCase = true)
        )
        val yes = eng.answer("yes", "en", emptyList(), session)
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text))
    }

    // ---- B6 ----

    @Test
    fun b6_spacedIdentifiers_notTimes() = runBlocking {
        val id = "b6-spaced"
        val e = env()
        val a = e.repo.sendOffline(
            "GACA volo AZ 608 report 09:00 2 sectors FL 350",
            conversationId = id
        )
        assertTrue("must confirm:\n${a.answer}", a.awaitingDutyConfirm)
        assertTrue(a.answer.contains("09:00"))
        assertFalse(
            "350 must not become 03:50 start:\n${a.answer}",
            a.answer.contains("03:50")
        )
        assertFalse(
            "608 must not become 06:08 start:\n${a.answer}",
            a.answer.contains("06:08")
        )
        val calc = e.repo.confirmDutyOffline(
            a.dutySummaryFingerprint!!,
            conversationId = id
        )
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.answer))
    }

    // ---- B7 ----

    @Test
    fun b7_fullMaximumFdp_entersDutyFlow() = runBlocking {
        val id = "b7-fdp"
        val e = env()
        val a = e.repo.sendOffline(
            "What is the maximum FDP under GACA with report 08:00 and 3 sectors?",
            conversationId = id
        )
        assertTrue("must enter duty summary:\n${a.answer}", a.awaitingDutyConfirm)
        val calc = e.repo.confirmDutyOffline(
            a.dutySummaryFingerprint!!,
            conversationId = id
        )
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.answer))
    }

    @Test
    fun b7_offlineModeHow_appHelp() = runBlocking {
        val id = "b7-offline"
        val a = env().repo.sendOffline(
            "How does offline mode work in this app?",
            conversationId = id
        )
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a.answer))
        val low = a.answer.lowercase()
        assertTrue(
            low.contains("offline") &&
                (low.contains("ftl") || low.contains("confirm") || low.contains("settings") ||
                    low.contains("manual"))
        )
    }

    @Test
    fun b7_restaurant_needsNetwork() = runBlocking {
        val id = "b7-rest"
        val a = env().repo.sendOffline(
            "Where is a good restaurant near the hotel?",
            conversationId = id
        )
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a.answer))
        val low = a.answer.lowercase()
        assertTrue(
            low.contains("network") || low.contains("online") || low.contains("rete")
        )
    }

    // ---- B8 ----

    @Test
    fun b8_italianAccents_inCalculation() = runBlocking {
        val id = "b8-accent"
        val e = TestEnv(locale = "it").also { it.prefs.consentAnswered = true }
        val s = e.repo.sendOffline(
            "EASA FTL inizio 06:00 2 settori",
            conversationId = id
        )
        assertTrue(s.awaitingDutyConfirm)
        val calc = e.repo.confirmDutyOffline(
            s.dutySummaryFingerprint!!,
            conversationId = id
        )
        assertTrue(calc.answer.contains("legalità") || calc.answer.contains("legalit\u00e0"))
        assertTrue(calc.answer.contains("è") || calc.answer.contains("\u00e8"))
        assertFalse(calc.answer.contains("legalita'"))
        assertFalse(calc.answer.contains("e' un calcolo"))
    }

    @Test
    fun b8_ambiguousTimeFollowsMessageLanguage() = runBlocking {
        val id = "b8-lang"
        val e = TestEnv(locale = "it").also { it.prefs.consentAnswered = true }
        e.repo.sendOffline("GACA report time 06:00, 2 sectors", conversationId = id)
        val ask = e.repo.sendOffline(
            "also consider 11:45",
            previousUserMessages = listOf("GACA report time 06:00, 2 sectors"),
            conversationId = id
        )
        assertTrue(
            "English message → English ask:\n${ask.answer}",
            ask.answer.lowercase().contains("which") &&
                !ask.answer.lowercase().contains("quale è")
        )
    }

    // ---- Online disarm via Activity hook ----

    @Test
    fun onlineDisarm_usesActivityHookNotBareDisarmInTest() = runBlocking {
        val id = "online-hook"
        val e = env()
        val armed = e.repo.sendOffline(
            "GACA report time 06:00, 2 sectors",
            conversationId = id
        )
        assertTrue(armed.awaitingDutyConfirm)
        AletheiaOnlineDutyDisarm.onOnlinePath(id)
        assertFalse(
            AletheiaDutySessions.forConversation(id).phase ==
                AletheiaDutySession.Phase.SUMMARY_PENDING
        )
        val confirm = e.repo.confirmDutyOffline(
            armed.dutySummaryFingerprint!!,
            conversationId = id
        )
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(confirm.answer))
    }

    // ---- Friction: ≥60 ordinary first-message duty asks ----

    @Test
    fun friction_ordinaryDutyRequests_confirmableRate() = runBlocking {
        val prompts = ordinaryDutyRequests()
        assertTrue("need ≥60 prompts, got ${prompts.size}", prompts.size >= 60)
        var ok = 0
        val misses = mutableListOf<String>()
        for ((i, p) in prompts.withIndex()) {
            AletheiaDutySessions.clearAll()
            val id = "friction-$i"
            val a = env().repo.sendOffline(p, conversationId = id)
            if (a.awaitingDutyConfirm) {
                ok++
            } else {
                misses += "$p => ${a.answer.take(120)}"
            }
        }
        val rate = ok.toDouble() / prompts.size
        println("FRICTION: $ok/${prompts.size} = ${"%.1f".format(rate * 100)}% confirmable")
        if (misses.isNotEmpty()) {
            println("FRICTION misses (${misses.size}):")
            misses.take(25).forEach { println("  - $it") }
        }
        assertTrue(
            "friction confirmable rate $ok/${prompts.size} (${"%.1f".format(rate * 100)}%)",
            rate >= 0.90
        )
    }

    private fun ordinaryDutyRequests(): List<String> = listOf(
        "GACA report 08:00 3 sectors",
        "EASA FTL report 06:20 3 sectors",
        "FAR 117 report 07:00 2 sectors",
        "Please calculate GACA report 09:00 4 sectors",
        "Check my EASA FTL legality: start 05:30, 2 sectors",
        "Calculate FAR 117 duty report 10:15 1 sector",
        "GACA report time 06:00, total 3 sectors",
        "EASA FTL inizio 06:20 3 settori",
        "GACA inizio servizio 08:00 2 settori",
        "FAR 117 report at 07:30 with 4 sectors",
        "What is my maximum FDP under GACA report 08:00 3 sectors",
        "Calcola EASA FTL inizio 07:00 2 settori",
        "Controlla legalità GACA report 09:00 3 settori",
        "GACA 08:00 3 sectors",
        "EASA FTL 06:00 2 sectors",
        "Part 117 report 11:00 3 sectors",
        "Please check GACA FDP report 05:00 2 sectors",
        "I need GACA legality report 12:00 1 sector",
        "Tell me EASA FTL max FDP report 08:30 3 sectors",
        "GACA duty start 04:00 5 sectors",
        "EASA FTL start 13:00 2 sectors",
        "FAR 117 start 06:45 3 sectors",
        "Under GACA report 07:15 2 sectors",
        "Under EASA FTL report 09:00 4 sectors",
        "GACA reporting time 08:00 total 3 sectors",
        "EASA FTL reporting 06:30 2 sectors",
        "Vorrei calcolare GACA inizio 08:00 3 settori",
        "Puoi controllare EASA FTL inizio 07:00 2 settori",
        "Dimmi il FDP GACA report 10:00 1 settore",
        "Calcolare legalità FAR 117 report 06:00 3 sectors",
        "GACA report 08:00 local 3 sectors",
        "EASA FTL report 06:20 locale 3 settori",
        "Check legality GACA 09:30 2 sectors",
        "Calculate my duty GACA report 05:45 4 sectors",
        "GACA report time 14:00 2 sectors please",
        "EASA FTL sectors 3 report 07:00",
        "FAR 117 3 sectors report 08:15",
        "GACA 2 settori inizio 09:00",
        "EASA FTL 4 settori inizio 06:00",
        "GACA report 08:00 3 legs",
        "EASA FTL report 07:00 2 legs",
        "FAR 117 report 06:00 3 legs",
        "Please compute GACA report 11:00 2 sectors",
        "Can you check EASA FTL report 08:00 3 sectors",
        "GACA legality check report 06:30 1 sector",
        "EASA FTL legality report 10:00 2 sectors",
        "FAR 117 legality report 07:45 3 sectors",
        "GACA report 08:00 and 3 sectors",
        "EASA FTL inizio alle 06:20 e 3 settori",
        "GACA report time is 08:00 total 3 sectors",
        "EASA FTL start time 07:00 2 sectors",
        "FAR 117 duty/report 09:00 4 sectors",
        "GACA OM-A report 08:00 3 sectors",
        "Check GACA max duty report 05:00 2 sectors",
        "Calculate EASA FTL maximum FDP report 08:00 3 sectors",
        "GACA report 08:00 3 sectors thanks",
        "EASA FTL report 06:00 2 sectors please check",
        "FAR 117 report 07:00 1 sector calculate",
        "GACA inizio 08:00 totale 3 settori",
        "EASA FTL inizio 06:20 totale 2 settori",
        "GACA report 08:00 3 sectors for today",
        "EASA FTL report 09:00 2 sectors today",
        "What is the max FDP GACA report 08:00 3 sectors",
        "Qual è il FDP massimo EASA FTL inizio 06:20 3 settori",
        "GACA report 08:00 3 settori",
        "EASA FTL report 07:30 2 settori"
    )
}
