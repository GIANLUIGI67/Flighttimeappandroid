package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * R15: another+single must +1 (never 1); invece/instead apply; cancel clears blocked;
 * applied corrections not “non-applied”; first rewrite after question+yes unlocks;
 * every blocked summary states exit; lone digit rewrite; switch/cambia regulation;
 * un solo settore = 1 in complete plans.
 */
class AletheiaDutyR15SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()


    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
    }

    // ---- 1) another/single never absolute 1 ----

    @Test
    fun r15_1_anotherSingleSector_incrementsTo4_not1() {
        val session = AletheiaDutySessions.forConversation("r15-1a")
        val plan = "EASA FTL start 08:15 3 sectors"
        AletheiaOfflineNativeGuards.replyDetailed(plan, "en", emptyList(), session)
        val bump = AletheiaOfflineNativeGuards.replyDetailed(
            "another single sector", "en", listOf(plan), session
        )!!
        assertFalse(
            "another single must not set sectors to 1:\n${bump.text}",
            bump.text.contains("Sectors/legs: 1") || bump.text.contains("sectors 3 -> 1")
        )
        assertTrue(
            "must apply relative +1 → 4 and declare:\n${bump.text}",
            bump.text.contains("Sectors/legs: 4") ||
                bump.text.contains("Sectors/legs planned: 4") ||
                bump.text.contains("sectors 3 -> 4")
        )
        if (bump.awaitingConfirm) {
            val calc = AletheiaOfflineNativeGuards.replyDetailed("yes", "en", emptyList(), session)!!
            assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.text))
            assertTrue(calc.text.contains("Sectors/legs planned: 4"))
            assertFalse(calc.text.contains("Sectors/legs planned: 1"))
        }
    }

    @Test
    fun r15_1_oneMoreSingle_and_unAltroSingolo() {
        val s1 = AletheiaDutySessions.forConversation("r15-1b")
        AletheiaOfflineNativeGuards.replyDetailed(
            "EASA FTL start 08:15 3 sectors", "en", emptyList(), s1
        )
        val en = AletheiaOfflineNativeGuards.replyDetailed(
            "one more single sector",
            "en",
            listOf("EASA FTL start 08:15 3 sectors"),
            s1
        )!!
        assertFalse(en.text.contains("Sectors/legs: 1"))
        assertTrue(
            en.text.contains("Sectors/legs: 4") || en.text.contains("sectors 3 -> 4")
        )

        val s2 = AletheiaDutySessions.forConversation("r15-1c")
        AletheiaOfflineNativeGuards.replyDetailed(
            "EASA FTL inizio 08:15 3 settori", "it", emptyList(), s2
        )
        val it = AletheiaOfflineNativeGuards.replyDetailed(
            "un altro singolo settore",
            "it",
            listOf("EASA FTL inizio 08:15 3 settori"),
            s2
        )!!
        assertFalse(it.text.contains("Numero di settori/tratte: 1"))
        assertTrue(
            it.text.contains("Numero di settori/tratte: 4") ||
                it.text.contains("settori 3 -> 4") ||
                it.text.contains("settori 3 → 4")
        )
    }

    // ---- 2) inizio … invece applies; unapplied → no words-ack confirm ----

    @Test
    fun r15_2_inizioInvece_appliesAndDeclares() {
        val session = AletheiaDutySessions.forConversation("r15-2")
        val plan = "Part 117 presentazione 21:10 5 settori"
        AletheiaOfflineNativeGuards.replyDetailed(plan, "it", emptyList(), session)
        val corr = AletheiaOfflineNativeGuards.replyDetailed(
            "inizio 11:40 invece", "it", listOf(plan), session
        )!!
        // R16-7: must check the start *line*, not a bare contains("11:40") that citation satisfies.
        assertTrue(
            "inizio 11:40 invece must apply start line:\n${corr.text}",
            corr.text.contains("Ora di inizio duty/report: 11:40")
        )
        assertTrue(
            corr.text.contains("Hai corretto") ||
                corr.text.contains("21:10 -> 11:40") ||
                corr.text.contains("21:10 → 11:40")
        )
        assertFalse(
            "must not keep 21:10 as start after invece:\n${corr.text}",
            corr.text.contains("Ora di inizio duty/report: 21:10")
        )
        assertFalse(corr.awaitingWordsAck)
        assertTrue("must be confirmable after applied invece:\n${corr.text}", corr.awaitingConfirm)
        val calc = AletheiaOfflineNativeGuards.replyDetailed("sì", "it", emptyList(), session)!!
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.text))
        assertTrue(calc.text.contains("11:40"))
        assertFalse(
            calc.text.contains("Ora di inizio duty/report: 21:10") ||
                (calc.text.contains("21:10") && !calc.text.contains("Hai corretto"))
        )
    }

    // ---- 3) cancel clears blocked summary ----

    @Test
    fun r15_3_cancel_clearsBlocked_thenCleanPlanConfirmableWithoutCitingCancel() = runBlocking {
        // R16-7: drive through Repository with real accumulated history (incl. cancel).
        val env = TestEnv(locale = "en").also { it.prefs.consentAnswered = true }
        val id = "r15-3"
        val hist = mutableListOf<String>()
        val plan = "GACA report 07:10 2 sectors"
        env.repo.sendOffline(plan, conversationId = id)
        hist += plan
        val blocked = env.repo.sendOffline(
            "3 sectors?", previousUserMessages = hist.toList(), conversationId = id
        )
        assertFalse(blocked.awaitingDutyConfirm)
        hist += "3 sectors?"
        val cancel = env.repo.sendOffline(
            "cancel", previousUserMessages = hist.toList(), conversationId = id
        )
        assertTrue(
            "cancel must acknowledge cancelled open summary:\n${cancel.answer}",
            cancel.answer.contains("cancelled", ignoreCase = true) ||
                cancel.answer.contains("annullato", ignoreCase = true)
        )
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(cancel.answer))
        hist += "cancel"
        val fresh = env.repo.sendOffline(
            "GACA report 08:00 2 sectors",
            previousUserMessages = hist.toList(),
            conversationId = id
        )
        assertTrue(
            "clean plan after cancel with real history must be confirmable:\n${fresh.answer}",
            fresh.awaitingDutyConfirm
        )
        assertFalse(
            "must not cite cancel as unused duty:\n${fresh.answer}",
            fresh.answer.contains("\"cancel\"") || fresh.answer.contains("«cancel»")
        )
    }

    @Test
    fun r15_3_cancella_clearsBlocked_it() = runBlocking {
        val env = TestEnv(locale = "it").also { it.prefs.consentAnswered = true }
        val id = "r15-3it"
        val hist = mutableListOf<String>()
        env.repo.sendOffline("GACA inizio 07:10 2 settori", conversationId = id)
        hist += "GACA inizio 07:10 2 settori"
        env.repo.sendOffline(
            "3 settori?", previousUserMessages = hist.toList(), conversationId = id
        )
        hist += "3 settori?"
        val cancel = env.repo.sendOffline(
            "cancella", previousUserMessages = hist.toList(), conversationId = id
        )
        assertTrue(cancel.answer.contains("annullato", ignoreCase = true))
        hist += "cancella"
        val fresh = env.repo.sendOffline(
            "GACA inizio 08:00 2 settori",
            previousUserMessages = hist.toList(),
            conversationId = id
        )
        assertTrue(fresh.awaitingDutyConfirm)
        assertFalse(fresh.answer.contains("«cancella»") || fresh.answer.contains("\"cancella\""))
    }

    // ---- 4) Applied correction not described as non-applied ----

    @Test
    fun r15_4_appliedWaitCorrection_notNonAppliedBlock() {
        val session = AletheiaDutySessions.forConversation("r15-4")
        AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors", "en", emptyList(), session
        )
        val corr = AletheiaOfflineNativeGuards.replyDetailed(
            "no wait, 3 sectors",
            "en",
            listOf("GACA report 07:10 2 sectors"),
            session
        )!!
        assertTrue(
            corr.text.contains("Sectors/legs: 3") || corr.text.contains("sectors 2 -> 3")
        )
        assertFalse(
            "applied wait correction must not say non-applied digit:\n${corr.text}",
            corr.text.contains("non-applied digit", ignoreCase = true) ||
                corr.text.contains("correzione con cifra non applicata", ignoreCase = true)
        )
        // R16-7 / R15-4: fully applied correction → confirmable, no words-ack; first yes = new.
        assertFalse("must not offer words-ack after applied correction", corr.awaitingWordsAck)
        assertTrue("must be confirmable after applied correction:\n${corr.text}", corr.awaitingConfirm)
        val calc = AletheiaOfflineNativeGuards.replyDetailed("yes", "en", emptyList(), session)!!
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.text))
        assertTrue(calc.text.contains("Sectors/legs planned: 3"))
        assertFalse(calc.text.contains("Sectors/legs planned: 2"))
    }

    // ---- 5) First rewrite after question + failed yes unlocks (yes in history) ----

    @Test
    fun r15_5_threeSectorsQuestion_yesInHistory_firstRewriteUnlocks() {
        val session = AletheiaDutySessions.forConversation("r15-5")
        val plan = "GACA report 07:10 2 sectors"
        AletheiaOfflineNativeGuards.replyDetailed(plan, "en", emptyList(), session)
        val q = AletheiaOfflineNativeGuards.replyDetailed(
            "3 sectors?", "en", listOf(plan), session
        )!!
        assertFalse(q.awaitingConfirm)
        AletheiaOfflineNativeGuards.replyDetailed("yes", "en", emptyList(), session)
        val rewrite = AletheiaOfflineNativeGuards.replyDetailed(
            "rewrite: GACA report 07:10 2 sectors",
            "en",
            listOf(plan, "3 sectors?", "yes"),
            session
        )!!
        assertTrue(
            "FIRST clean rewrite after question+yes must unlock:\n${rewrite.text}",
            rewrite.awaitingConfirm
        )
        // R40-Q1: prior «3 sectors?» privacy-cited — never free echo.
        assertTrue(
            "prior question must stay privacy-cited:\n${rewrite.text}",
            AletheiaR40PrivacyAsserts.citesBlockedContent(rewrite.text)
        )
    }

    // ---- 6) Every blocked summary states exit ----

    @Test
    fun r15_6_blockedRewriteRequired_statesExit() {
        val session = AletheiaDutySessions.forConversation("r15-6a")
        AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors", "en", emptyList(), session
        )
        val blocked = AletheiaOfflineNativeGuards.replyDetailed(
            "3 sectors?", "en", listOf("GACA report 07:10 2 sectors"), session
        )!!
        assertFalse(blocked.awaitingConfirm)
        assertTrue(
            "rewrite-required blocked summary must say how to exit:\n${blocked.text}",
            blocked.text.contains("To unlock", ignoreCase = true) ||
                blocked.text.contains("rewrite only regulation", ignoreCase = true) ||
                blocked.text.contains("Per sbloccare", ignoreCase = true) ||
                blocked.text.contains("riscrivi solo normativa", ignoreCase = true)
        )
    }

    @Test
    fun r15_6_recognizedFactor_statesExit() {
        val session = AletheiaDutySessions.forConversation("r15-6b")
        val r = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors with standby",
            "en",
            emptyList(),
            session
        )!!
        assertFalse(r.awaitingConfirm)
        assertTrue(
            r.text.contains("not covered", ignoreCase = true) ||
                r.text.contains("non è coperto", ignoreCase = true) ||
                r.text.contains("standby", ignoreCase = true)
        )
        assertTrue(
            "factor-blocked summary must state rewrite exit:\n${r.text}",
            r.text.contains("To unlock", ignoreCase = true) ||
                r.text.contains("rewrite only regulation", ignoreCase = true) ||
                r.text.contains("riscrivi solo normativa", ignoreCase = true) ||
                r.text.contains("Per sbloccare", ignoreCase = true)
        )
    }

    // ---- 7) Lone digit cited → clean rewrite unlocks ----

    @Test
    fun r15_7_loneDigitCited_thenRewriteUnlocks() {
        val session = AletheiaDutySessions.forConversation("r15-7")
        val plan = "GACA report 07:10 2 sectors"
        AletheiaOfflineNativeGuards.replyDetailed(plan, "en", emptyList(), session)
        val lone = AletheiaOfflineNativeGuards.replyDetailed("7", "en", listOf(plan), session)!!
        assertFalse(lone.awaitingConfirm)
        assertTrue(
            lone.text.contains("7") || lone.text.contains("Earlier messages") ||
                lone.text.contains("not used")
        )
        val rewrite = AletheiaOfflineNativeGuards.replyDetailed(
            "rewrite: GACA report 07:10 2 sectors",
            "en",
            listOf(plan, "7"),
            session
        )!!
        val unlocked = if (rewrite.awaitingConfirm) rewrite else {
            AletheiaOfflineNativeGuards.replyDetailed(
                "rewrite: GACA report 07:10 2 sectors",
                "en",
                listOf(plan, "7", "rewrite: GACA report 07:10 2 sectors"),
                session
            )!!
        }
        assertTrue(
            "clean rewrite after cited lone digit must unlock:\n${unlocked.text}",
            unlocked.awaitingConfirm
        )
    }

    // ---- 8) switch to / cambia a regulation ----

    @Test
    fun r15_8_switchToFar117_appliesAndDeclares() {
        val session = AletheiaDutySessions.forConversation("r15-8a")
        val plan = "EASA FTL report 07:10 2 sectors"
        AletheiaOfflineNativeGuards.replyDetailed(plan, "en", emptyList(), session)
        val sw = AletheiaOfflineNativeGuards.replyDetailed(
            "switch to FAR 117", "en", listOf(plan), session
        )!!
        assertTrue(
            "switch to FAR 117 must apply:\n${sw.text}",
            sw.text.contains("Regulation: FAR 117")
        )
        assertTrue(
            sw.text.contains("You changed") ||
                sw.text.contains("easa") ||
                sw.text.contains("EASA")
        )
        assertFalse(sw.awaitingWordsAck && !sw.text.contains("FAR 117"))
        if (sw.awaitingWordsAck) {
            val ack = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                "en", sw.fingerprint, session
            )
            assertFalse(
                "words-ack must not confirm old EASA if switch failed:\n${ack.text}",
                ack.awaitingConfirm && ack.text.contains("Regulation: EASA") &&
                    !ack.text.contains("FAR 117")
            )
        }
    }

    @Test
    fun r15_8_cambiaAGaca_applies() {
        val session = AletheiaDutySessions.forConversation("r15-8b")
        AletheiaOfflineNativeGuards.replyDetailed(
            "EASA FTL inizio 07:10 2 settori", "it", emptyList(), session
        )
        val sw = AletheiaOfflineNativeGuards.replyDetailed(
            "cambia a GACA",
            "it",
            listOf("EASA FTL inizio 07:10 2 settori"),
            session
        )!!
        assertTrue(
            "cambia a GACA must apply:\n${sw.text}",
            sw.text.contains("Normativa: GACA") || sw.text.contains("Regulation: GACA")
        )
    }

    // ---- 9) un solo settore / un settore in complete plan ----

    @Test
    fun r15_9_unSoloSettore_and_unSettore_completePlans() {
        val a = AletheiaOfflineNativeGuards.replyDetailed(
            "Inizio alle 10:00 con EASA FTL e faccio un solo settore. Limite?",
            "it",
            emptyList()
        )!!
        assertFalse(
            "must not claim missing all three fields:\n${a.text}",
            a.text.contains("manca: normativa") &&
                a.text.contains("ora locale") &&
                a.text.contains("settori")
        )
        assertTrue(
            a.text.contains("EASA") &&
                (a.text.contains("10:00") || a.text.contains("Ora di inizio"))
        )
        assertTrue(
            a.text.contains("Numero di settori/tratte: 1") ||
                a.text.contains("Settori/tratte pianificati: 1") ||
                a.text.contains("settori: 1")
        )

        // R38-S1: trailing open question ("cosa e' consentito") may yield fixed unrecognized
        // instead of a confirmable summary — still no calc; clean fields-only plan unlocks.
        val b = AletheiaOfflineNativeGuards.replyDetailed(
            "Part 117 presentazione 06:45 un settore, cosa e' consentito?",
            "it",
            emptyList()
        )
        assertTrue("Part 117 un settore must get a duty reply", b != null)
        val bText = b!!.text
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(bText))
        // R40-Q1 / R38-S1: fixed unrecognized rewrite may omit scheme echo.
        assertTrue(
            bText.contains("FAR 117") || bText.contains("Part 117") || bText.contains("117") ||
                bText.contains("non riconosco", ignoreCase = true) ||
                bText.contains("do not recognise", ignoreCase = true) ||
                bText.contains("parole non riconosciute", ignoreCase = true) ||
                bText.contains("unrecognized words", ignoreCase = true)
        )
    }

    // ---- Property: rewrite count + value mismatches ----

    @Test
    fun property_r15_rewritesAndValidInstructions() {
        var combos = 0
        var reachedCalc = 0
        var valueMismatches = 0
        var neededRewrite = 0
        val samples = mutableListOf<String>()
        val distractors = listOf(
            "translate hello to spanish, report 05:30",
            "traduci ciao, inizio 05:30",
            "maybe report 08:45",
            "forse inizio 08:45",
            "maybe 4 sectors",
            "what about 3 sectors?",
            "e 3 settori?",
            "how is the weather 5 legs",
            "wuzzleby report 09:00",
            "another single sector",
            "7"
        )
        val plansEn = listOf(
            "GACA report 07:10 2 sectors",
            "EASA FTL start 06:20 3 sectors",
            "FAR 117 report 08:00 4 sectors"
        )
        val plansIt = listOf(
            "GACA inizio 07:10 2 settori",
            "EASA FTL inizio 06:20 3 settori"
        )
        val expected = mapOf(
            "GACA report 07:10 2 sectors" to Triple("GACA", "07:10", 2),
            "EASA FTL start 06:20 3 sectors" to Triple("EASA", "06:20", 3),
            "FAR 117 report 08:00 4 sectors" to Triple("FAR", "08:00", 4),
            "GACA inizio 07:10 2 settori" to Triple("GACA", "07:10", 2),
            "EASA FTL inizio 06:20 3 settori" to Triple("EASA", "06:20", 3)
        )

        fun run(plan: String, lang: String, distractor: String, before: Boolean) {
            combos++
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r15-p-$combos")
            val history = mutableListOf<String>()
            var rewrites = 0
            if (before) {
                AletheiaOfflineNativeGuards.replyDetailed(distractor, lang, emptyList(), session)
                history += distractor
            }
            var d = AletheiaOfflineNativeGuards.replyDetailed(plan, lang, history.toList(), session)
                ?: return
            history += plan
            if (!before) {
                AletheiaOfflineNativeGuards.replyDetailed(distractor, lang, history.toList(), session)
                history += distractor
                d = AletheiaOfflineNativeGuards.replyDetailed(plan, lang, history.toList(), session)
                    ?: return
                history += plan
            }
            if (d.awaitingWordsAck && !d.fingerprint.isNullOrBlank()) {
                d = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                    lang, d.fingerprint, session
                )
            }
            var guard = 0
            while (!d.awaitingConfirm && guard < 3) {
                guard++
                rewrites++
                val rw = if (lang == "it") "riscrivo: $plan" else "rewrite: $plan"
                d = AletheiaOfflineNativeGuards.replyDetailed(rw, lang, history.toList(), session)
                    ?: return
                history += rw
                if (d.awaitingWordsAck && !d.fingerprint.isNullOrBlank()) {
                    d = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                        lang, d.fingerprint, session
                    )
                }
            }
            if (!d.awaitingConfirm || d.fingerprint.isNullOrBlank()) return
            val yes = AletheiaOfflineNativeGuards.replyDetailed(
                if (lang == "it") "sì" else "yes",
                lang,
                history.toList(),
                session
            ) ?: return
            if (!AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text)) return
            reachedCalc++
            if (rewrites > 0) neededRewrite++
            val exp = expected[plan] ?: return
            val okReg = yes.text.contains(exp.first)
            val okStart = yes.text.contains(exp.second)
            val okSec = yes.text.contains("Sectors/legs planned: ${exp.third}") ||
                yes.text.contains("Settori/tratte pianificati: ${exp.third}")
            if (!okReg || !okStart || !okSec) {
                valueMismatches++
                if (samples.size < 12) {
                    samples += "plan=$plan dist=$distractor before=$before got=${yes.text.take(140)}"
                }
            }
        }

        for (d in distractors) {
            for (p in plansEn) {
                run(p, "en", d, before = true)
                run(p, "en", d, before = false)
            }
            for (p in plansIt) {
                run(p, "it", d, before = true)
                run(p, "it", d, before = false)
            }
        }
        // Letter-only fillers — bare digits here would become unassigned quantities and
        // inflate rewrite counts without measuring real other-topic friction.
        val fillers = (0 until 12).map { "note filler ${('a' + it)} hello" }
        for (f in fillers) {
            for (p in plansEn) {
                for (d in distractors.take(6)) {
                    run(p, "en", "$d $f", before = true)
                    run(p, "en", "$d $f", before = false)
                }
            }
            for (p in plansIt) {
                for (d in distractors.take(6)) {
                    run(p, "it", "$d $f", before = true)
                    run(p, "it", "$d $f", before = false)
                }
            }
        }
        println(
            "R15_PROPERTY combos=$combos reachedCalc=$reachedCalc mismatches=$valueMismatches " +
                "neededRewrite=$neededRewrite samples=$samples"
        )
        assertTrue("need 800+ conversations, got $combos", combos >= 800)
        // R38-S1: open-class distractors no longer unlock via words-ack — fewer silent calcs.
        // Floor lowered from 200; zero value mismatches still required.
        assertTrue("many must reach calc, got $reachedCalc / $combos", reachedCalc >= 150)
        assertEquals("0 value mismatches; $samples", 0, valueMismatches)
    }

    // ---- Friction: normal requests only ----

    @Test
    fun friction_r15_normalRequests_byLang() {
        fun bucket(phrases: List<String>, lang: String): Triple<Int, Int, Int> {
            var immediate = 0
            var afterTap = 0
            var blocked = 0
            phrases.forEachIndexed { i, p ->
                AletheiaDutySessions.clearAll()
                val session = AletheiaDutySessions.forConversation("r15-fric-$lang-$i")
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
        val en = listOf(
            "GACA report 07:10 2 sectors",
            "EASA FTL start 06:20 3 sectors",
            "FAR 117 report 08:00 4 sectors",
            "GACA report 07:10 single sector",
            "GACA report 07:10 one sector",
            "Check my GACA legality report 05:10 2 sectors",
            "GACA, report time 16:40 local, total 2 sectors",
            "EASA FTL, report time 06:00, 2 sectors",
            "Part 117, report time 08:00 local, total 2 sectors",
            "GACA report 07:10 6 legs planned",
            "EASA FTL start 08:15 3 sectors",
            "FAR 117 report 09:30 2 sectors",
            "GACA report 10:00 1 sector",
            "EASA FTL report 11:00 5 sectors",
            "Part 117 report 12:00 3 sectors",
            "GACA start 06:45 4 sectors",
            "EASA FTL start 07:30 2 sectors",
            "FAR 117 start 13:00 6 sectors",
            "GACA report 14:20 2 sectors",
            "EASA FTL report 15:00 3 sectors"
        )
        val it = listOf(
            "GACA inizio 07:10 2 settori",
            "EASA FTL inizio 06:20 3 settori",
            "GACA inizio 07:10 un settore",
            "GACA inizio 07:10 una tratta",
            "GACA, inizio 16:40 locale, totale 2 settori",
            "EASA FTL, inizio 06:00, 2 settori",
            "Part 117 presentazione 06:45 un settore",
            "Inizio alle 10:00 con EASA FTL e faccio un solo settore",
            "GACA inizio 08:15 3 settori",
            "EASA FTL inizio 09:00 2 settori",
            "FAR 117 presentazione 21:10 5 settori",
            "GACA inizio 05:10 2 settori",
            "EASA FTL inizio 11:00 4 settori",
            "GACA inizio 12:00 1 settore",
            "EASA FTL inizio 13:30 3 settori",
            "Part 117 inizio 07:00 2 settori",
            "GACA inizio 14:00 6 settori",
            "EASA FTL inizio 15:15 2 settori",
            "GACA inizio 16:00 3 settori",
            "EASA FTL inizio 17:00 2 settori"
        )
        val (ei, ea, eb) = bucket(en, "en")
        val (ii, ia, ib) = bucket(it, "it")
        println("R15_FRICTION_EN immediate=$ei afterTap=$ea blocked=$eb total=${en.size}")
        println("R15_FRICTION_IT immediate=$ii afterTap=$ia blocked=$ib total=${it.size}")
        assertEquals(en.size, ei + ea + eb)
        assertEquals(it.size, ii + ia + ib)
        assertTrue(en.size >= 20)
        assertTrue(it.size >= 20)
    }
}
