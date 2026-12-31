package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import kotlin.random.Random

/**
 * R18: regulation-switch verbs (passa a), words-ack gate, somehow/guess leftovers,
 * bare report digits, «no» copy, whole-factor cite, bare limit asks, question-form plans,
 * correction chains, temp-dir cleanup.
 */
class AletheiaDutyR18SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()


    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
    }

    @After
    fun cleanupTemps() {
        TestFiles.cleanupAll()
        AletheiaDutySessions.clearAll()
    }

    // ---- 1: passa a / regulation switch verbs ----

    @Test
    fun p1_passaA_appliesLikeCambiaA() = runBlocking {
        data class Case(val lang: String, val plan: String, val switch: String, val expectReg: String)
        val cases = listOf(
            Case("it", "FAR 117 inizio 10:00 2 settori", "passa a EASA FTL", "EASA"),
            Case("it", "GACA inizio 10:00 2 settori", "cambia a FAR 117", "FAR"),
            Case("it", "EASA FTL inizio 10:00 2 settori", "passa alla GACA", "GACA"),
            Case("it", "GACA inizio 10:00 2 settori", "metti EASA FTL", "EASA"),
            Case("it", "FAR 117 inizio 10:00 2 settori", "usa GACA", "GACA"),
            Case("it", "GACA inizio 10:00 2 settori", "anzi EASA FTL", "EASA"),
            Case("en", "FAR 117 report 10:00 2 sectors", "switch to EASA FTL", "EASA"),
            Case("en", "GACA report 10:00 2 sectors", "change to FAR 117", "FAR"),
            Case("en", "EASA FTL report 10:00 2 sectors", "use GACA", "GACA"),
            Case("en", "GACA report 10:00 2 sectors", "make it EASA FTL", "EASA")
        )
        for (c in cases) {
            AletheiaDutySessions.clearAll()
            val env = TestEnv(locale = c.lang).also { it.prefs.consentAnswered = true }
            val id = "r18-p1-${c.switch.hashCode()}"
            val hist = mutableListOf<String>()
            val armed = env.repo.sendOffline(c.plan, conversationId = id)
            assertTrue("${c.switch}: plan arms:\n${armed.answer}", armed.awaitingDutyConfirm)
            hist += c.plan
            val sw = env.repo.sendOffline(
                c.switch, previousUserMessages = hist.toList(), conversationId = id
            )
            assertTrue(
                "${c.switch}: must apply ${c.expectReg}:\n${sw.answer}",
                sw.answer.contains(c.expectReg, ignoreCase = true) &&
                    (
                        sw.answer.contains("normativa", ignoreCase = true) ||
                            sw.answer.contains("regulation", ignoreCase = true) ||
                            sw.answer.contains("->") ||
                            sw.answer.contains("→")
                        )
            )
            assertTrue(
                "${c.switch}: confirmable after switch:\n${sw.answer}",
                sw.awaitingDutyConfirm
            )
            assertFalse(
                "${c.switch}: no words-ack:\n${sw.answer}",
                AletheiaDutySessions.forConversation(id).phase ==
                    AletheiaDutySession.Phase.WORDS_ACK_PENDING
            )
            hist += c.switch
            val yes = if (c.lang == "it") "sì" else "yes"
            val calc = env.repo.sendOffline(
                yes, previousUserMessages = hist.toList(), conversationId = id
            )
            assertTrue(
                "${c.switch}: yes calculates ${c.expectReg}:\n${calc.answer}",
                AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.answer)
            )
            assertTrue(calc.answer.contains(c.expectReg, ignoreCase = true))
        }
    }

    @Test
    fun p1_grave_passaA_easa_notFarWithAck() = runBlocking {
        val env = TestEnv(locale = "it").also { it.prefs.consentAnswered = true }
        val id = "r18-p1-grave"
        val hist = mutableListOf<String>()
        env.repo.sendOffline("FAR 117 inizio 10:00 2 settori", conversationId = id)
        hist += "FAR 117 inizio 10:00 2 settori"
        val sw = env.repo.sendOffline(
            "passa a EASA FTL", previousUserMessages = hist.toList(), conversationId = id
        )
        assertFalse(
            "must not stay FAR with words-ack:\n${sw.answer}",
            sw.answer.contains("FAR 117") &&
                AletheiaDutySessions.forConversation(id).phase ==
                AletheiaDutySession.Phase.WORDS_ACK_PENDING
        )
        assertTrue(sw.awaitingDutyConfirm)
        assertTrue(sw.answer.contains("EASA", ignoreCase = true))
        hist += "passa a EASA FTL"
        val calc = env.repo.sendOffline("sì", previousUserMessages = hist.toList(), conversationId = id)
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.answer))
        assertTrue(calc.answer.contains("EASA", ignoreCase = true))
        assertFalse(calc.answer.contains("FAR 117"))
    }

    // ---- 2: words-ack gate — any unapplied duty-shaped content ----

    @Test
    fun p2_wordsAck_neverForUnappliedDutyShaped() {
        val msgs = listOf(
            "passa a EASA FTL" to "it",
            "maybe four sectors" to "en",
            "ancora un solo settore" to "it",
            "set sectors to 6 somehow" to "en",
            "I guess set sectors to 6" to "en",
            "set report to 6" to "en"
        )
        for ((msg, lang) in msgs) {
            AletheiaDutySessions.clearAll()
            val plan = if (lang == "it") {
                "GACA inizio 07:10 2 settori"
            } else {
                "GACA report 07:10 2 sectors"
            }
            val session = AletheiaDutySessions.forConversation("r18-p2-$msg")
            AletheiaOfflineNativeGuards.replyDetailed(plan, lang, emptyList(), session)
            val blocked = AletheiaOfflineNativeGuards.replyDetailed(
                msg, lang, listOf(plan), session
            )!!
            assertFalse(
                "words-ack must not be offered for: $msg\n${blocked.text}",
                blocked.awaitingWordsAck
            )
        }
    }

    // ---- 3: somehow / guess / in qualche modo — cite, keep 2, no tap ----

    @Test
    fun p3_somehowSectorSet_notApplied_noWordsAck() {
        data class Case(val lang: String, val plan: String, val msg: String)
        val cases = listOf(
            Case("en", "GACA report 07:10 2 sectors", "sectors should be set to 6 somehow"),
            Case("en", "GACA report 07:10 2 sectors", "set sectors to 6 somehow"),
            Case("en", "GACA report 07:10 2 sectors", "I guess set sectors to 6"),
            Case("it", "GACA inizio 07:10 2 settori", "imposta i settori a 6 in qualche modo")
        )
        for (c in cases) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r18-p3-${c.msg}")
            AletheiaOfflineNativeGuards.replyDetailed(c.plan, c.lang, emptyList(), session)
            val r = AletheiaOfflineNativeGuards.replyDetailed(
                c.msg, c.lang, listOf(c.plan), session
            )!!
            assertFalse("must not confirm: ${c.msg}\n${r.text}", r.awaitingConfirm)
            assertFalse("no words-ack: ${c.msg}\n${r.text}", r.awaitingWordsAck)
            // R40-Q1: somehow/guess messages → privacy cite only.
            assertTrue(
                "must privacy-cite whole: ${c.msg}\n${r.text}",
                AletheiaR40PrivacyAsserts.citesBlockedContent(r.text)
            )
            assertTrue(
                "sectors stay 2: ${c.msg}\n${r.text}",
                r.text.contains("Sectors/legs: 2") ||
                    r.text.contains("Numero di settori/tratte: 2")
            )
            assertFalse(
                "must not declare 2->6: ${c.msg}\n${r.text}",
                r.text.contains("2 -> 6") || r.text.contains("2 → 6")
            )
        }
    }

    // ---- 4: set report to 6 — bare digit not a clock ----

    @Test
    fun p4_setReportTo6_notAppliedAs0600() {
        AletheiaDutySessions.clearAll()
        val session = AletheiaDutySessions.forConversation("r18-p4")
        val plan = "GACA report 07:10 2 sectors"
        AletheiaOfflineNativeGuards.replyDetailed(plan, "en", emptyList(), session)
        val r = AletheiaOfflineNativeGuards.replyDetailed(
            "set report to 6", "en", listOf(plan), session
        )!!
        assertFalse(r.awaitingConfirm)
        assertFalse(r.awaitingWordsAck)
        // R40-Q1: unapplied «set report to 6» → privacy cite, never free echo.
        assertTrue(
            "must privacy-cite set-report-to-6:\n${r.text}",
            AletheiaR40PrivacyAsserts.citesBlockedContent(r.text)
        )
        assertFalse(
            "must not become 06:00:\n${r.text}",
            r.text.contains("06:00") &&
                (r.text.contains("Duty/report start: 06:00") ||
                    r.text.contains("report 07:10 -> 06:00"))
        )
        assertTrue(
            "start stays 07:10:\n${r.text}",
            r.text.contains("07:10")
        )
        val yes = AletheiaOfflineNativeGuards.replyDetailed("yes", "en", emptyList(), session)!!
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text))
    }

    // ---- 5: «no» copy — not cancelled ----

    @Test
    fun p5_noReply_saysNotConfirmed_dataRemain() {
        for ((lang, plan) in listOf(
            "en" to "GACA report 07:10 2 sectors",
            "it" to "GACA inizio 07:10 2 settori"
        )) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r18-p5-$lang")
            AletheiaOfflineNativeGuards.replyDetailed(plan, lang, emptyList(), session)
            val no = AletheiaOfflineNativeGuards.replyDetailed("no", lang, listOf(plan), session)!!
            assertFalse(
                "must not say cancelled/annullato for plain no ($lang):\n${no.text}",
                no.text.contains("cancelled", ignoreCase = true) ||
                    no.text.contains("annullato", ignoreCase = true) ||
                    no.text.contains("I cancelled", ignoreCase = true) ||
                    no.text.contains("Ho annullato", ignoreCase = true)
            )
            assertTrue(
                "must say not confirmed / data remain ($lang):\n${no.text}",
                (
                    no.text.contains("not confirmed", ignoreCase = true) ||
                        no.text.contains("non è confermato", ignoreCase = true) ||
                        no.text.contains("non e confermato", ignoreCase = true) ||
                        no.text.contains("not confirm", ignoreCase = true)
                    ) &&
                    (
                        no.text.contains("remain", ignoreCase = true) ||
                            no.text.contains("restano", ignoreCase = true) ||
                            no.text.contains("still", ignoreCase = true) ||
                            no.text.contains("keep", ignoreCase = true) ||
                            no.text.contains("dati", ignoreCase = true)
                        )
            )
        }
    }

    // ---- 6: factor whole message cited after no + clean plan ----

    @Test
    fun p6_factorWholeMessageCitedAfterNoAndCleanPlan() = runBlocking {
        for ((lang, plan, yes) in listOf(
            Triple("en", "GACA report 07:10 2 sectors", "yes"),
            Triple("it", "GACA inizio 07:10 2 settori", "sì")
        )) {
            AletheiaDutySessions.clearAll()
            val env = TestEnv(locale = lang).also { it.prefs.consentAnswered = true }
            val id = "r18-p6-$lang"
            val hist = mutableListOf<String>()
            val withFactor = "$plan, augmented crew"
            val first = env.repo.sendOffline(withFactor, conversationId = id)
            assertFalse(first.awaitingDutyConfirm)
            hist += withFactor
            env.repo.sendOffline("no", previousUserMessages = hist.toList(), conversationId = id)
            hist += "no"
            val clean = env.repo.sendOffline(
                plan, previousUserMessages = hist.toList(), conversationId = id
            )
            // R40-Q1: after no + clean plan, prior factor message is privacy-cited
            // (count and/or canonical label) — never free echo of the whole withFactor string.
            assertTrue(
                "must privacy-cite whole factor message ($lang):\n${clean.answer}",
                AletheiaR40PrivacyAsserts.citesPriorUnusedCount(clean.answer) ||
                    AletheiaR40PrivacyAsserts.citesCanonicalFactor(clean.answer) ||
                    AletheiaR40PrivacyAsserts.citesBlockedContent(clean.answer)
            )
        }
    }

    // ---- 7: bare limit asks without data ----

    @Test
    fun p7_bareLimitAsk_requestsFields_notCaseNotCovered() = runBlocking {
        val phrases = listOf(
            "en" to "what is my limit?",
            "en" to "Am I legal?",
            "it" to "qual e' il mio limite?",
            "it" to "qual è il mio limite?"
        )
        for ((lang, p) in phrases) {
            AletheiaDutySessions.clearAll()
            val env = TestEnv(locale = lang).also { it.prefs.consentAnswered = true }
            val a = env.repo.sendOffline(p, conversationId = "r18-p7-${p.hashCode()}")
            assertFalse(
                "must not say case not covered: $p\n${a.answer}",
                a.answer.contains("not covered", ignoreCase = true) ||
                    a.answer.contains("non è coperto", ignoreCase = true) ||
                    a.answer.contains("non e coperto", ignoreCase = true) ||
                    a.answer.contains("caso non coperto", ignoreCase = true)
            )
            assertTrue(
                "must ask regulation/start/sectors: $p\n${a.answer}",
                (
                    a.answer.contains("regulation", ignoreCase = true) ||
                        a.answer.contains("normativa", ignoreCase = true)
                    ) &&
                    (
                        a.answer.contains("report", ignoreCase = true) ||
                            a.answer.contains("start", ignoreCase = true) ||
                            a.answer.contains("inizio", ignoreCase = true)
                        ) &&
                    (
                        a.answer.contains("sector", ignoreCase = true) ||
                            a.answer.contains("settor", ignoreCase = true)
                        )
            )
        }
    }

    // ---- 8: complete question-form plans ----

    @Test
    fun p8_completeQuestionForm_confirmableIfPossible() {
        val cases = listOf(
            "it" to "Presentazione serale GACA 21:45, 2 settori, quanto puo' durare il servizio?",
            "it" to "La mia presentazione FAR 117 e' alle 14:00 e ho 2 settori, FDP massimo?"
        )
        for ((lang, p) in cases) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r18-p8-${p.hashCode()}")
            val r = AletheiaOfflineNativeGuards.replyDetailed(p, lang, emptyList(), session)
            // Prefer confirmable; if still blocked, test documents the limit (no soft-fail).
            if (r?.awaitingConfirm != true) {
                println("R18_P8_LIMIT still blocked: $p\n${r?.text}")
            }
            assertTrue(
                "complete Q-form should be confirmable:\n$p\n${r?.text}",
                r?.awaitingConfirm == true
            )
        }
    }

    // ---- 9: correction chain single line ----

    @Test
    fun p9_sectorCorrectionChain_singlePath() {
        AletheiaDutySessions.clearAll()
        val session = AletheiaDutySessions.forConversation("r18-p9")
        val plan = "GACA inizio 07:10 2 settori"
        AletheiaOfflineNativeGuards.replyDetailed(plan, "it", emptyList(), session)
        AletheiaOfflineNativeGuards.replyDetailed(
            "cambia a 5 settori", "it", listOf(plan), session
        )
        val final = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA inizio 07:10 3 settori",
            "it",
            listOf(plan, "cambia a 5 settori"),
            session
        )!!
        assertTrue(
            "must show chain 2 -> 5 -> 3:\n${final.text}",
            final.text.contains("2 -> 5 -> 3") || final.text.contains("2 → 5 → 3")
        )
        // Not three separate pairwise-only lines without the chain.
        val pairwiseOnly =
            (final.text.contains("2 -> 5") || final.text.contains("2 → 5")) &&
                (final.text.contains("5 -> 3") || final.text.contains("5 → 3")) &&
                (final.text.contains("2 -> 3") || final.text.contains("2 → 3")) &&
                !final.text.contains("2 -> 5 -> 3") &&
                !final.text.contains("2 → 5 → 3")
        assertFalse("must not show pairwise 2->5, 5->3 and 2->3 without chain:\n${final.text}", pairwiseOnly)
    }

    // ---- Property ≥300 seeded ----

    @Test
    fun property_r18_regulationSwitchAndWordsAck() = runBlocking {
        val seed = 20261224
        val rng = Random(seed)
        var combos = 0
        var reachedCalc = 0
        var skippedNoConfirm = 0
        var violations = 0
        val samples = mutableListOf<String>()
        val regs = listOf("GACA", "EASA FTL", "FAR 117")
        val switchVerbsIt = listOf(
            "passa a", "cambia a", "passa alla", "metti", "usa", "anzi"
        )
        val switchVerbsEn = listOf(
            "switch to", "change to", "use", "make it"
        )
        repeat(320) {
            combos++
            AletheiaDutySessions.clearAll()
            val itLang = it % 2 == 0
            val env = TestEnv(locale = if (itLang) "it" else "en")
                .also { e -> e.prefs.consentAnswered = true }
            val id = "r18-prop-$it"
            val hist = mutableListOf<String>()
            val reg0 = regs.random(rng)
            val reg1 = regs.filter { r -> r != reg0 }.random(rng)
            val plan = if (itLang) {
                "$reg0 inizio 07:10 2 settori"
            } else {
                "$reg0 report 07:10 2 sectors"
            }
            env.repo.sendOffline(plan, conversationId = id)
            hist += plan
            val verb = if (itLang) switchVerbsIt.random(rng) else switchVerbsEn.random(rng)
            val sw = "$verb $reg1"
            val mid = env.repo.sendOffline(
                sw, previousUserMessages = hist.toList(), conversationId = id
            )
            hist += sw
            val session = AletheiaDutySessions.forConversation(id)
            if (session.phase == AletheiaDutySession.Phase.WORDS_ACK_PENDING) {
                // Tap whenever offered before yes (must not unlock field-linked).
                val fp = session.wordsAckFingerprint ?: mid.dutySummaryFingerprint
                if (fp != null) {
                    AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                        if (itLang) "it" else "en", fp, session
                    )
                }
            }
            if (mid.awaitingDutyConfirm) {
                val yes = if (itLang) "sì" else "yes"
                val calc = env.repo.sendOffline(
                    yes, previousUserMessages = hist.toList(), conversationId = id
                )
                if (AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.answer)) {
                    reachedCalc++
                    val needle = when {
                        reg1.contains("EASA", ignoreCase = true) -> "EASA"
                        reg1.contains("GACA", ignoreCase = true) -> "GACA"
                        else -> "117"
                    }
                    if (!calc.answer.contains(needle, ignoreCase = true)) {
                        violations++
                        if (samples.size < 6) samples += "calc missing $reg1 after $sw"
                    }
                } else {
                    skippedNoConfirm++
                }
            } else {
                skippedNoConfirm++
            }
        }
        println(
            "R18_PROPERTY seed=$seed combos=$combos reachedCalc=$reachedCalc " +
                "skippedNoConfirm=$skippedNoConfirm violations=$violations samples=$samples"
        )
        assertTrue(combos >= 300)
        assertTrue("some must reach calc, got $reachedCalc", reachedCalc >= 20)
        assertEquals("0 violations; $samples", 0, violations)
    }

    // ---- Friction: prompts NOT used to write the code ----

    @Test
    fun friction_r18_freshPrompts_threeBuckets() {
        fun bucket(phrases: List<String>, lang: String): Triple<Int, Int, Int> {
            var immediate = 0
            var afterTap = 0
            var blocked = 0
            phrases.forEachIndexed { i, p ->
                AletheiaDutySessions.clearAll()
                val session = AletheiaDutySessions.forConversation("r18-fric-$lang-$i")
                val first = AletheiaOfflineNativeGuards.replyDetailed(p, lang, emptyList(), session)
                when {
                    first?.awaitingConfirm == true -> immediate++
                    first?.awaitingWordsAck == true && !first.fingerprint.isNullOrBlank() -> {
                        val ack = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                            lang, first.fingerprint, session
                        )
                        if (ack.awaitingConfirm) afterTap++ else blocked++
                    }
                    else -> blocked++
                }
            }
            return Triple(immediate, afterTap, blocked)
        }
        // Fresh corpus — distinct from R17 60/0/0 clean plans.
        val en = listOf(
            "GACA report 05:40 2 sectors please",
            "EASA FTL start 08:15 three sectors",
            "FAR 117 reporting 11:05 4 legs",
            "Part 117 report 16:20 1 sector",
            "Under GACA duty start 09:40 total 3 sectors",
            "Check EASA FTL report 12:10 2 sectors",
            "FAR 117, report time 18:00, 5 sectors",
            "GACA report 04:55 6 sectors",
            "EASA FTL report 13:45 2 sectors briefly",
            "Part 117 start 07:25 3 sectors today",
            "GACA report 10:05 2 sectors hello",
            "EASA FTL report 15:30 4 sectors",
            "FAR 117 report 06:50 2 sectors",
            "GACA start 19:10 3 sectors",
            "EASA FTL report 08:40 1 sector",
            "Part 117 report 14:15 2 sectors",
            "GACA report 17:00 3 sectors",
            "EASA FTL start 05:20 2 sectors",
            "FAR 117 report 20:00 4 sectors",
            "GACA report 09:15 2 sectors",
            "EASA FTL report 11:40 3 sectors",
            "Part 117 report 13:00 1 sector",
            "GACA report 22:10 2 sectors",
            "EASA FTL report 07:55 5 sectors",
            "FAR 117 start 16:45 2 sectors",
            "GACA report 03:30 3 sectors",
            "EASA FTL report 18:20 2 sectors",
            "Part 117 report 10:30 4 sectors",
            "GACA report 12:45 2 sectors",
            "EASA FTL report 21:00 3 sectors",
            "FAR 117 report 08:00 2 sectors please check",
            "GACA report 14:40 1 sector",
            "EASA FTL start 06:10 2 sectors",
            "Part 117 report 19:25 3 sectors",
            "GACA report 11:20 2 sectors",
            "EASA FTL report 15:05 4 sectors",
            "FAR 117 report 09:50 2 sectors",
            "GACA start 13:35 3 sectors",
            "EASA FTL report 17:45 2 sectors",
            "Part 117 report 04:10 1 sector",
            "GACA report 20:30 2 sectors",
            "EASA FTL report 08:25 3 sectors",
            "FAR 117 report 12:00 2 sectors",
            "GACA report 16:15 5 sectors",
            "EASA FTL start 10:50 2 sectors",
            "Part 117 report 07:40 3 sectors",
            "GACA report 18:55 2 sectors",
            "EASA FTL report 14:05 4 sectors",
            "FAR 117 report 05:35 2 sectors",
            "GACA report 21:20 3 sectors",
            "EASA FTL report 09:00 2 sectors",
            "Part 117 start 11:55 1 sector",
            "GACA report 15:40 2 sectors",
            "EASA FTL report 19:15 3 sectors",
            "FAR 117 report 06:25 2 sectors",
            "GACA start 13:10 4 sectors",
            "EASA FTL report 17:30 2 sectors",
            "Part 117 report 08:45 3 sectors",
            "GACA report 22:40 2 sectors",
            "EASA FTL report 10:20 5 sectors"
        )
        val it = listOf(
            "GACA inizio 05:40 2 settori per favore",
            "EASA FTL inizio 08:15 tre settori",
            "FAR 117 presentazione 11:05 4 tratte",
            "Part 117 inizio 16:20 un settore",
            "Sotto GACA inizio 09:40 totale 3 settori",
            "Controlla EASA FTL inizio 12:10 2 settori",
            "FAR 117, ora di inizio 18:00, 5 settori",
            "GACA inizio 04:55 6 settori",
            "EASA FTL inizio 13:45 2 settori ciao",
            "Part 117 presentazione 07:25 3 settori oggi",
            "GACA inizio 10:05 2 settori",
            "EASA FTL inizio 15:30 4 settori",
            "FAR 117 inizio 06:50 2 settori",
            "GACA presentazione 19:10 3 settori",
            "EASA FTL inizio 08:40 1 settore",
            "Part 117 inizio 14:15 2 settori",
            "GACA inizio 17:00 3 settori",
            "EASA FTL inizio 05:20 2 settori",
            "FAR 117 inizio 20:00 4 settori",
            "GACA inizio 09:15 2 settori",
            "EASA FTL inizio 11:40 3 settori",
            "Part 117 inizio 13:00 1 settore",
            "GACA inizio 22:10 2 settori",
            "EASA FTL inizio 07:55 5 settori",
            "FAR 117 presentazione 16:45 2 settori",
            "GACA inizio 03:30 3 settori",
            "EASA FTL inizio 18:20 2 settori",
            "Part 117 inizio 10:30 4 settori",
            "GACA inizio 12:45 2 settori",
            "EASA FTL inizio 21:00 3 settori",
            "FAR 117 inizio 08:00 2 settori controllami",
            "GACA inizio 14:40 un settore",
            "EASA FTL inizio 06:10 2 settori",
            "Part 117 presentazione 19:25 3 settori",
            "GACA inizio 11:20 2 settori",
            "EASA FTL inizio 15:05 4 settori",
            "FAR 117 inizio 09:50 2 settori",
            "GACA presentazione 13:35 3 settori",
            "EASA FTL inizio 17:45 2 settori",
            "Part 117 inizio 04:10 1 settore",
            "GACA inizio 20:30 2 settori",
            "EASA FTL inizio 08:25 3 settori",
            "FAR 117 inizio 12:00 2 settori",
            "GACA inizio 16:15 5 settori",
            "EASA FTL inizio 10:50 2 settori",
            "Part 117 inizio 07:40 3 settori",
            "GACA inizio 18:55 2 settori",
            "EASA FTL inizio 14:05 4 settori",
            "FAR 117 inizio 05:35 2 settori",
            "GACA inizio 21:20 3 settori",
            "EASA FTL inizio 09:00 2 settori",
            "Part 117 presentazione 11:55 un settore",
            "GACA inizio 15:40 2 settori",
            "EASA FTL inizio 19:15 3 settori",
            "FAR 117 inizio 06:25 2 settori",
            "GACA presentazione 13:10 4 settori",
            "EASA FTL inizio 17:30 2 settori",
            "Part 117 inizio 08:45 3 settori",
            "GACA inizio 22:40 2 settori",
            "EASA FTL inizio 10:20 5 settori"
        )
        val (ei, ea, eb) = bucket(en.take(60), "en")
        val (ii, ia, ib) = bucket(it.take(60), "it")
        println("R18_FRICTION_EN immediate=$ei afterTap=$ea blocked=$eb total=60")
        println("R18_FRICTION_IT immediate=$ii afterTap=$ia blocked=$ib total=60")
        assertEquals(60, ei + ea + eb)
        assertEquals(60, ii + ia + ib)
    }

    // ---- Temp dirs ----

    @Test
    fun tempDirs_cleanedAfterUse_countStable() {
        val prefix = "aletheia-test"
        fun countLive(): Int = TestFiles.liveTempDirCount()
        TestFiles.cleanupAll()
        val before = countLive()
        repeat(5) {
            TestEnv(locale = "en").also { env ->
                env.installModel(verified = false)
            }
        }
        assertTrue("created some temps", countLive() > before)
        TestFiles.cleanupAll()
        assertEquals("all temps deleted after cleanup", before, countLive())
        // Also ensure files are gone from disk for registered prefixes.
        val leftover = File(System.getProperty("java.io.tmpdir"))
            .listFiles()
            ?.count { it.isDirectory && it.name.startsWith(prefix) && TestFiles.isTracked(it) }
            ?: 0
        assertEquals(0, leftover)
    }
}
