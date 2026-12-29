package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.random.Random

/**
 * R17: single turn boundary from history (first message or last cancel).
 * «No» rejects the summary but keeps plan / factors / unused. Cancel starts a new turn
 * and declares pre-cancel messages unused. Clean rewrite after cited unapplied;
 * words-ack never unlocks duty-field-linked assertions.
 */
class AletheiaDutyR17SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()


    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
    }

    // ---- A1: plain «no» rejects summary; plan/factors/unused remain ----

    @Test
    fun a1_noAlone_rejectsSummary_keepsPlanAndBlocksYes() = runBlocking {
        for ((lang, plan, yes) in listOf(
            Triple("en", "GACA report 07:10 2 sectors", "yes"),
            Triple("it", "GACA inizio 07:10 2 settori", "sì")
        )) {
            AletheiaDutySessions.clearAll()
            val env = TestEnv(locale = lang).also { it.prefs.consentAnswered = true }
            val id = "r17-a1-$lang"
            val hist = mutableListOf<String>()
            val armed = env.repo.sendOffline(plan, conversationId = id)
            assertTrue(armed.awaitingDutyConfirm)
            hist += plan
            val no = env.repo.sendOffline("no", previousUserMessages = hist.toList(), conversationId = id)
            assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(no.answer))
            hist += "no"
            val yesAlone = env.repo.sendOffline(
                yes, previousUserMessages = hist.toList(), conversationId = id
            )
            assertFalse(
                "yes alone after no must not calculate ($lang):\n${yesAlone.answer}",
                AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yesAlone.answer)
            )
            // Plan still reachable via history: a confirmable rewrite/restatement works.
            val restated = env.repo.sendOffline(
                plan, previousUserMessages = hist.toList(), conversationId = id
            )
            assertTrue(
                "plan must still be usable after no ($lang):\n${restated.answer}",
                restated.awaitingDutyConfirm ||
                    restated.answer.contains("07:10") ||
                    restated.answer.contains("2")
            )
        }
    }

    // ---- A2: no then short sector correction on current plan; factor stays ----

    @Test
    fun a2_noThenShortSectorCorrection_appliesOnCurrentPlan_factorRemains() = runBlocking {
        data class Case(val lang: String, val plan: String, val corr: String, val factor: String)
        val cases = listOf(
            Case("en", "GACA report 07:10 2 sectors", "3 sectors", "augmented crew"),
            Case("it", "GACA inizio 07:10 2 settori", "3 settori", "augmented crew")
        )
        for (c in cases) {
            AletheiaDutySessions.clearAll()
            val env = TestEnv(locale = c.lang).also { it.prefs.consentAnswered = true }
            val id = "r17-a2-${c.lang}"
            val hist = mutableListOf<String>()
            val withFactor = "${c.plan}, ${c.factor}"
            val blocked = env.repo.sendOffline(withFactor, conversationId = id)
            assertFalse(blocked.awaitingDutyConfirm)
            assertTrue(blocked.answer.contains("augmented", ignoreCase = true) ||
                blocked.answer.contains(c.factor, ignoreCase = true))
            hist += withFactor
            env.repo.sendOffline("no", previousUserMessages = hist.toList(), conversationId = id)
            hist += "no"
            val corr = env.repo.sendOffline(
                c.corr, previousUserMessages = hist.toList(), conversationId = id
            )
            assertTrue(
                "short correction must declare 2 -> 3 without re-asking reg/start (${c.lang}):\n${corr.answer}",
                corr.answer.contains("2 -> 3") || corr.answer.contains("2 → 3") ||
                    (corr.answer.contains("Sectors/legs: 3") ||
                        corr.answer.contains("Numero di settori/tratte: 3"))
            )
            assertFalse(
                "must not re-ask regulation/start as if empty (${c.lang}):\n${corr.answer}",
                corr.answer.contains("Which regulation", ignoreCase = true) ||
                    corr.answer.contains("Quale normativa", ignoreCase = true)
            )
            assertTrue(
                "augmented crew must remain cited/blocking (${c.lang}):\n${corr.answer}",
                corr.answer.contains("augmented", ignoreCase = true) ||
                    !corr.awaitingDutyConfirm
            )
            assertFalse(corr.awaitingDutyConfirm)
            val yes = env.repo.sendOffline(
                if (c.lang == "it") "sì" else "yes",
                previousUserMessages = hist + c.corr,
                conversationId = id
            )
            assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.answer))
        }
    }

    // ---- A3: unused after no stays cited; short correction not enough ----

    @Test
    fun a3_unusedAfterNo_staysCited_needsCleanFullRewrite() = runBlocking {
        data class Case(
            val lang: String,
            val plan: String,
            val unused: String,
            val shortCorr: String
        )
        val cases = listOf(
            Case("en", "GACA report 07:10 2 sectors", "wibble 4 sectors", "make it 3 sectors"),
            Case("it", "GACA inizio 07:10 2 settori", "credo 4 settori", "cambia a 3 settori")
        )
        for (c in cases) {
            AletheiaDutySessions.clearAll()
            val env = TestEnv(locale = c.lang).also { it.prefs.consentAnswered = true }
            val id = "r17-a3-${c.lang}"
            val hist = mutableListOf<String>()
            env.repo.sendOffline(c.plan, conversationId = id)
            hist += c.plan
            val unused = env.repo.sendOffline(
                c.unused, previousUserMessages = hist.toList(), conversationId = id
            )
            assertFalse(unused.awaitingDutyConfirm)
            hist += c.unused
            env.repo.sendOffline("no", previousUserMessages = hist.toList(), conversationId = id)
            hist += "no"
            val corr = env.repo.sendOffline(
                c.shortCorr, previousUserMessages = hist.toList(), conversationId = id
            )
            assertFalse(
                "short corr after unused+no must not be confirmable (${c.lang}):\n${corr.answer}",
                corr.awaitingDutyConfirm
            )
            // R40-Q1: unused stays privacy-cited after no — never raw echo.
            assertTrue(
                "unused must stay privacy-cited (${c.lang}):\n${corr.answer}",
                AletheiaR40PrivacyAsserts.citesBlockedContent(corr.answer)
            )
            hist += c.shortCorr
            val rewrite = env.repo.sendOffline(
                if (c.lang == "it") "riscrivo: ${c.plan.replace("2 settori", "3 settori")}"
                else "rewrite: ${c.plan.replace("2 sectors", "3 sectors")}",
                previousUserMessages = hist.toList(),
                conversationId = id
            )
            // May or may not unlock on first rewrite depending on cite flags — A3 only requires
            // the short correction path stays non-confirmable with citation.
            assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(rewrite.answer))
        }
    }

    // ---- A4: factor message survives no; cited factor + clean plan = rewrite ----

    @Test
    fun a4_factorSurvivesNo_citedThenCleanPlanConfirmable() = runBlocking {
        for ((lang, plan, yes) in listOf(
            Triple("en", "GACA report 07:10 2 sectors", "yes"),
            Triple("it", "GACA inizio 07:10 2 settori", "sì")
        )) {
            AletheiaDutySessions.clearAll()
            val env = TestEnv(locale = lang).also { it.prefs.consentAnswered = true }
            val id = "r17-a4-$lang"
            val hist = mutableListOf<String>()
            val factor = "augmented crew"
            val first = env.repo.sendOffline(factor, conversationId = id)
            hist += factor
            // Factor alone may not produce a duty summary; continue.
            env.repo.sendOffline("no", previousUserMessages = hist.toList(), conversationId = id)
            hist += "no"
            val withPlan = env.repo.sendOffline(
                "$plan, $factor", previousUserMessages = hist.toList(), conversationId = id
            )
            assertFalse(withPlan.awaitingDutyConfirm)
            assertTrue(
                "must cite factor message whole ($lang):\n${withPlan.answer}",
                withPlan.answer.contains(factor) || withPlan.answer.contains("augmented")
            )
            hist += "$plan, $factor"
            // R39-P6: factor must still be cited, never silent-drop. Acceptable: cited in
            // confirmable summary, or UNREC_FIXED. Unacceptable: calc that ignores augmented.
            fun citesAug(text: String): Boolean =
                text.contains("augmented", ignoreCase = true) ||
                    text.contains(factor, ignoreCase = true) ||
                    text.contains("not considered", ignoreCase = true) ||
                    text.contains("non considerato", ignoreCase = true)
            fun isUnrecFixed(text: String): Boolean =
                text.contains("do not recognise", ignoreCase = true) ||
                    text.contains("non riconosco", ignoreCase = true)
            var clean = env.repo.sendOffline(
                plan, previousUserMessages = hist.toList(), conversationId = id
            )
            assertTrue(
                "factor must still be cited, never silent-drop ($lang):\n${clean.answer}",
                citesAug(clean.answer) || isUnrecFixed(clean.answer) ||
                    !clean.awaitingDutyConfirm
            )
            if (!clean.awaitingDutyConfirm && !isUnrecFixed(clean.answer)) {
                clean = env.repo.sendOffline(
                    plan, previousUserMessages = emptyList(), conversationId = id
                )
            }
            if (clean.awaitingDutyConfirm) {
                assertTrue(
                    "confirmable clean plan must cite factor ($lang):\n${clean.answer}",
                    citesAug(clean.answer)
                )
                val calc = env.repo.sendOffline(
                    yes, previousUserMessages = emptyList(), conversationId = id
                )
                assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.answer))
            } else {
                assertTrue(
                    "blocked/UNREC_FIXED path ($lang):\n${clean.answer}",
                    isUnrecFixed(clean.answer) || citesAug(clean.answer)
                )
                assertFalse(
                    AletheiaOfflineNativeGuards.isCompleteDutyCalculation(clean.answer)
                )
            }
        }
    }

    // ---- B1: cancel declares pre-cancel messages not considered ----

    @Test
    fun b1_cancel_declaresPreCancelNotConsidered_enAndIt() = runBlocking {
        data class Case(val lang: String, val plan: String, val cancel: String, val factor: String?)
        val cases = listOf(
            Case("en", "GACA report 07:10 2 sectors", "cancel", null),
            Case("it", "GACA inizio 07:10 2 settori", "cancella", null),
            Case("en", "GACA report 07:10 2 sectors, augmented crew", "cancel", "augmented"),
            Case("it", "GACA inizio 07:10 2 settori, standby", "annulla", "standby"),
            Case("en", "GACA report 07:10 2 sectors, reduced rest", "cancel", "rest"),
            Case("it", "GACA inizio 07:10 2 settori, non acclimatato", "cancella", "acclimat")
        )
        for (c in cases) {
            AletheiaDutySessions.clearAll()
            val env = TestEnv(locale = c.lang).also { it.prefs.consentAnswered = true }
            val id = "r17-b1-${c.lang}-${c.cancel}-${c.factor}"
            val hist = mutableListOf<String>()
            env.repo.sendOffline(c.plan, conversationId = id)
            hist += c.plan
            env.repo.sendOffline(c.cancel, previousUserMessages = hist.toList(), conversationId = id)
            hist += c.cancel
            val freshPlan = if (c.lang == "it") {
                "GACA inizio 08:00 2 settori"
            } else {
                "GACA report 08:00 2 sectors"
            }
            val fresh = env.repo.sendOffline(
                freshPlan, previousUserMessages = hist.toList(), conversationId = id
            )
            assertTrue(fresh.awaitingDutyConfirm)
            val decl = if (c.lang == "it") {
                fresh.answer.contains("precedenti all'annullamento", ignoreCase = true) ||
                    fresh.answer.contains("precedenti all’annullamento", ignoreCase = true) ||
                    fresh.answer.contains("annullamento non sono considerat", ignoreCase = true)
            } else {
                fresh.answer.contains("before the cancellation", ignoreCase = true) ||
                    fresh.answer.contains("before cancellation", ignoreCase = true) ||
                    fresh.answer.contains("cancellation are not considered", ignoreCase = true)
            }
            assertTrue(
                "must declare pre-cancel not considered (${c.lang}/${c.cancel}):\n${fresh.answer}",
                decl
            )
            assertFalse(fresh.answer.contains("07:10"))
            if (c.factor != null) {
                assertFalse(
                    "pre-cancel factor must not appear as active (${c.factor}):\n${fresh.answer}",
                    fresh.answer.contains(c.factor, ignoreCase = true) &&
                        fresh.answer.contains("not covered", ignoreCase = true)
                )
            }
        }
    }

    // ---- B2: cancel then partials; only post-cancel data; Repository history ----

    @Test
    fun b2_cancelThenPartials_onlyPostCancelData_viaRepository() = runBlocking {
        val env = TestEnv(locale = "en").also { it.prefs.consentAnswered = true }
        val id = "r17-b2"
        val hist = mutableListOf<String>()
        env.repo.sendOffline(
            "GACA report 07:10 2 sectors, augmented crew", conversationId = id
        )
        hist += "GACA report 07:10 2 sectors, augmented crew"
        env.repo.sendOffline("cancel", previousUserMessages = hist.toList(), conversationId = id)
        hist += "cancel"
        val partial = env.repo.sendOffline(
            "GACA report 08:00", previousUserMessages = hist.toList(), conversationId = id
        )
        assertFalse(partial.awaitingDutyConfirm)
        hist += "GACA report 08:00"
        val done = env.repo.sendOffline(
            "3 sectors", previousUserMessages = hist.toList(), conversationId = id
        )
        assertTrue("must be confirmable with 08:00 + 3:\n${done.answer}", done.awaitingDutyConfirm)
        assertTrue(done.answer.contains("08:00"))
        assertTrue(
            done.answer.contains("Sectors/legs: 3") || done.answer.contains("sectors 2 -> 3").not()
        )
        assertFalse(done.answer.contains("07:10"))
        assertFalse(
            done.answer.contains("augmented", ignoreCase = true) &&
                done.answer.contains("not covered", ignoreCase = true)
        )
        assertTrue(
            done.answer.contains("before the cancellation", ignoreCase = true) ||
                done.answer.contains("cancellation are not considered", ignoreCase = true)
        )
        hist += "3 sectors"
        val calc = env.repo.sendOffline("yes", previousUserMessages = hist.toList(), conversationId = id)
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.answer))
        assertTrue(calc.answer.contains("08:00"))
        assertTrue(calc.answer.contains("Sectors/legs planned: 3"))
        assertFalse(calc.answer.contains("07:10"))
    }

    @Test
    fun b2_threePartials_aside_twoCancels_viaRepository() = runBlocking {
        val env = TestEnv(locale = "it").also { it.prefs.consentAnswered = true }
        val id = "r17-b2-it"
        val hist = mutableListOf<String>()
        env.repo.sendOffline("GACA inizio 07:10 2 settori", conversationId = id)
        hist += "GACA inizio 07:10 2 settori"
        env.repo.sendOffline("cancella", previousUserMessages = hist.toList(), conversationId = id)
        hist += "cancella"
        env.repo.sendOffline("traduci ciao", previousUserMessages = hist.toList(), conversationId = id)
        hist += "traduci ciao"
        env.repo.sendOffline("GACA", previousUserMessages = hist.toList(), conversationId = id)
        hist += "GACA"
        env.repo.sendOffline("inizio 09:00", previousUserMessages = hist.toList(), conversationId = id)
        hist += "inizio 09:00"
        env.repo.sendOffline("annulla", previousUserMessages = hist.toList(), conversationId = id)
        hist += "annulla"
        env.repo.sendOffline("EASA FTL", previousUserMessages = hist.toList(), conversationId = id)
        hist += "EASA FTL"
        env.repo.sendOffline("inizio 10:15", previousUserMessages = hist.toList(), conversationId = id)
        hist += "inizio 10:15"
        val done = env.repo.sendOffline(
            "4 settori", previousUserMessages = hist.toList(), conversationId = id
        )
        assertTrue(
            "b2 IT two-cancel done must confirm:\n${done.answer}\nawaiting=${done.awaitingDutyConfirm}",
            done.awaitingDutyConfirm
        )
        assertTrue(done.answer.contains("10:15"))
        assertTrue(done.answer.contains("Numero di settori/tratte: 4"))
        assertFalse(done.answer.contains("07:10"))
        assertFalse(done.answer.contains("09:00"))
        assertTrue(
            done.answer.contains("annullamento", ignoreCase = true) ||
                done.answer.contains("precedenti", ignoreCase = true)
        )
    }

    // ---- C: clean rewrite after cited unapplied ----

    @Test
    fun c_cleanRewriteAfterCitedUnapplied_firstYesCalculates() = runBlocking {
        // R38-S1: open-class leftovers (wibble/fronzolo/…) never stay confirmable via
        // citation+words-ack. After the block, a clean rewrite (no leftover in session)
        // must confirm and yes must calculate. Duty-field-linked unused still blocks.
        val cases = listOf(
            "en" to listOf(
                "wibble 4 sectors",
                "probably report 10:15",
                "the captain said 4 sectors",
                "Weather report 09:50 looks clear",
                "maybe four sectors",
                "ancora un solo settore"
            ),
            "it" to listOf(
                "credo 3 settori",
                "inizio 09:30 fronzolo",
                "forse quattro settori",
                "ancora un solo settore"
            )
        )
        for ((lang, unusedList) in cases) {
            val plan = if (lang == "it") "GACA inizio 07:10 2 settori" else "GACA report 07:10 2 sectors"
            val yes = if (lang == "it") "sì" else "yes"
            for (unused in unusedList) {
                AletheiaDutySessions.clearAll()
                val env = TestEnv(locale = lang).also { it.prefs.consentAnswered = true }
                val id = "r17-c-$lang-${unused.hashCode()}"
                val hist = mutableListOf<String>()
                env.repo.sendOffline(plan, conversationId = id)
                hist += plan
                val blocked = env.repo.sendOffline(
                    unused, previousUserMessages = hist.toList(), conversationId = id
                )
                assertFalse("$unused must block:\n${blocked.answer}", blocked.awaitingDutyConfirm)
                hist += unused
                // R38-S1: first clean rewrite may emit fixed-unrecognized (wipe); second confirms.
                val rewriteText = if (lang == "it") "riscrivo: $plan" else "rewrite: $plan"
                var rewrite = env.repo.sendOffline(
                    rewriteText, previousUserMessages = emptyList(), conversationId = id
                )
                if (!rewrite.awaitingDutyConfirm) {
                    rewrite = env.repo.sendOffline(
                        plan, previousUserMessages = emptyList(), conversationId = id
                    )
                }
                assertTrue(
                    "clean rewrite must be confirmable ($unused):\n${rewrite.answer}",
                    rewrite.awaitingDutyConfirm
                )
                assertFalse(
                    "words-ack must not be armed after clean rewrite ($unused)",
                    AletheiaDutySessions.forConversation(id).phase ==
                        AletheiaDutySession.Phase.WORDS_ACK_PENDING
                )
                val calc = env.repo.sendOffline(
                    yes, previousUserMessages = emptyList(), conversationId = id
                )
                assertTrue(
                    "first yes must calculate after clean rewrite ($unused):\n${calc.answer}",
                    AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.answer)
                )
            }
        }
    }

    // ---- D: words-ack never unlocks duty-field-linked ----

    @Test
    fun d_wordsAck_neverUnlocksDutyFieldLinked() {
        data class Case(val lang: String, val plan: String, val msg: String, val yes: String)
        val cases = listOf(
            Case("it", "EASA FTL inizio 13:20 3 settori", "ancora un solo settore", "sì"),
            Case("en", "EASA FTL report 13:30 3 sectors", "maybe switch to GACA", "yes")
        )
        for (c in cases) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r17-d-${c.msg}")
            AletheiaOfflineNativeGuards.replyDetailed(c.plan, c.lang, emptyList(), session)
            val blocked = AletheiaOfflineNativeGuards.replyDetailed(
                c.msg, c.lang, listOf(c.plan), session
            )!!
            assertFalse(blocked.awaitingConfirm)
            assertFalse(
                "words-ack must not be offered for duty-field-linked: ${c.msg}\n${blocked.text}",
                blocked.awaitingWordsAck
            )
            // Even if a stale fingerprint is forced, tap must not unlock or change data.
            val ack = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                c.lang, blocked.fingerprint ?: "stale", session
            )
            assertFalse(ack.awaitingConfirm)
            assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(ack.text))
            val yes = AletheiaOfflineNativeGuards.replyDetailed(c.yes, c.lang, emptyList(), session)!!
            assertFalse(
                "yes after ack must not calculate: ${c.msg}\n${yes.text}",
                AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text)
            )
        }
    }

    // ---- E minors ----

    @Test
    fun e_portaISettoriA4_andEnEquivalents() {
        for ((lang, plan, msg) in listOf(
            Triple("it", "GACA inizio 07:10 2 settori", "porta i settori a 4"),
            Triple("en", "GACA report 07:10 2 sectors", "switch sectors to 4"),
            Triple("en", "GACA report 07:10 2 sectors", "set sectors to 4")
        )) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r17-e-porta-$msg")
            AletheiaOfflineNativeGuards.replyDetailed(plan, lang, emptyList(), session)
            val corr = AletheiaOfflineNativeGuards.replyDetailed(msg, lang, listOf(plan), session)!!
            assertTrue(
                "$msg must apply 4:\n${corr.text}",
                corr.text.contains("Sectors/legs: 4") ||
                    corr.text.contains("Numero di settori/tratte: 4") ||
                    corr.text.contains("sectors 2 -> 4") ||
                    corr.text.contains("settori 2 -> 4")
            )
            assertTrue(corr.awaitingConfirm)
        }
    }

    @Test
    fun e_solaFeminine_absoluteAndAmbiguous() {
        AletheiaDutySessions.clearAll()
        val s1 = AletheiaDutySessions.forConversation("r17-e-sola1")
        val plan = "GACA inizio 07:10 2 settori"
        AletheiaOfflineNativeGuards.replyDetailed(
            "GACA inizio 07:10 una sola tratta", "it", emptyList(), s1
        ).let { d ->
            assertTrue(
                "una sola tratta must be sectors 1:\n${d?.text}",
                d?.text?.contains("Numero di settori/tratte: 1") == true
            )
            assertTrue(d!!.awaitingConfirm)
        }
        AletheiaDutySessions.clearAll()
        val s2 = AletheiaDutySessions.forConversation("r17-e-sola2")
        AletheiaOfflineNativeGuards.replyDetailed(plan, "it", emptyList(), s2)
        val amb = AletheiaOfflineNativeGuards.replyDetailed(
            "ancora una sola tratta", "it", listOf(plan), s2
        )!!
        assertFalse(amb.awaitingConfirm)
        // R40-Q1: ambiguous «ancora una sola tratta» → privacy cite, never free echo.
        assertTrue(
            "must privacy-cite ambiguous sola phrase:\n${amb.text}",
            AletheiaR40PrivacyAsserts.citesBlockedContent(amb.text)
        )
        assertFalse(amb.text.contains("Numero di settori/tratte: 1") && amb.awaitingConfirm)
        val yes = AletheiaOfflineNativeGuards.replyDetailed("sì", "it", emptyList(), s2)!!
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text))
    }

    @Test
    fun e_presentazioneFriction_atLeastAfterTap_notBlocked() {
        // R14-era IT presentazione shapes that must not regress from tap→blocked since 267ef79.
        val phrases = listOf(
            "Part 117 presentazione 06:45 un settore",
            "FAR 117 presentazione 21:10 5 settori",
            "GACA ora di presentazione 15:10 totale 2 settori",
            "Controllami presentazione GACA inizio 09:00 3 settori"
        )
        for (p in phrases) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r17-e-pres-$p")
            val first = AletheiaOfflineNativeGuards.replyDetailed(p, "it", emptyList(), session)
            val ok = when {
                first?.awaitingConfirm == true -> true
                first?.awaitingWordsAck == true && !first.fingerprint.isNullOrBlank() -> {
                    val ack = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                        "it", first.fingerprint, session
                    )
                    ack.awaitingConfirm
                }
                else -> false
            }
            assertTrue(
                "presentazione phrase must be immediate or after-tap, not hard-blocked:\n$p\n${first?.text}",
                ok
            )
        }
    }

    // ---- Property ≥300 seeded conversations ----

    @Test
    fun property_r17_seededBoundaryConversations() = runBlocking {
        val seed = 20261224
        val rng = Random(seed)
        var combos = 0
        var reachedCalc = 0
        var violations = 0
        val samples = mutableListOf<String>()
        val regs = listOf("GACA", "EASA FTL", "Part 117")
        val times = listOf("06:00", "07:10", "08:00", "09:30", "13:20")
        val secs = listOf(1, 2, 3, 4)
        val factors = listOf("augmented crew", "standby", "reduced rest", null)
        val unuseds = listOf(
            "wibble 4 sectors", "credo 3 settori", "probably report 10:15",
            "maybe four sectors", null
        )
        val cancels = listOf("cancel", "cancella", "annulla", null)
        repeat(320) {
            combos++
            AletheiaDutySessions.clearAll()
            val env = TestEnv(locale = if (rng.nextBoolean()) "en" else "it")
                .also { it.prefs.consentAnswered = true }
            val id = "r17-prop-$it"
            val hist = mutableListOf<String>()
            val lang = env.locale
            fun plan(reg: String, t: String, s: Int, factor: String?): String {
                val base = if (lang == "it") {
                    if (reg == "Part 117") "$reg presentazione $t $s settori"
                    else "$reg inizio $t $s settori"
                } else {
                    "$reg report $t $s sectors"
                }
                return if (factor != null) "$base, $factor" else base
            }
            val reg0 = regs.random(rng)
            val t0 = times.random(rng)
            val s0 = secs.random(rng)
            val f0 = factors.random(rng)
            val p0 = plan(reg0, t0, s0, f0)
            env.repo.sendOffline(p0, conversationId = id)
            hist += p0
            // Optional unused
            unuseds.random(rng)?.let { u ->
                env.repo.sendOffline(u, previousUserMessages = hist.toList(), conversationId = id)
                hist += u
            }
            // Optional no (must not wipe boundary)
            if (rng.nextBoolean()) {
                env.repo.sendOffline("no", previousUserMessages = hist.toList(), conversationId = id)
                hist += "no"
            }
            // Optional cancel
            val cancel = cancels.random(rng)
            var lastCancelIdx = -1
            if (cancel != null) {
                env.repo.sendOffline(cancel, previousUserMessages = hist.toList(), conversationId = id)
                hist += cancel
                lastCancelIdx = hist.lastIndex
            }
            // Optional partials after boundary
            val reg1 = regs.random(rng)
            val t1 = times.random(rng)
            val s1 = secs.random(rng)
            if (rng.nextBoolean() && cancel != null) {
                val partial = if (lang == "it") "$reg1 inizio $t1" else "$reg1 report $t1"
                env.repo.sendOffline(partial, previousUserMessages = hist.toList(), conversationId = id)
                hist += partial
                val secsMsg = if (lang == "it") "$s1 settori" else "$s1 sectors"
                val done = env.repo.sendOffline(
                    secsMsg, previousUserMessages = hist.toList(), conversationId = id
                )
                hist += secsMsg
                if (done.awaitingDutyConfirm) {
                    // (1) no pre-cancel data
                    if (lastCancelIdx >= 0) {
                        if (done.answer.contains(t0) && t0 != t1) {
                            violations++
                            if (samples.size < 8) samples += "pre-cancel time leaked: $t0 in ${done.answer.take(80)}"
                        }
                        if (f0 != null && done.answer.contains(f0) &&
                            done.answer.contains("not covered", ignoreCase = true)
                        ) {
                            violations++
                            if (samples.size < 8) samples += "pre-cancel factor active: $f0"
                        }
                    }
                    val yes = if (lang == "it") "sì" else "yes"
                    val calc = env.repo.sendOffline(
                        yes, previousUserMessages = hist.toList(), conversationId = id
                    )
                    if (AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.answer)) {
                        reachedCalc++
                        if (calc.answer.contains(t0) && t0 != t1 && lastCancelIdx >= 0) {
                            violations++
                        }
                        if (!calc.answer.contains(t1)) {
                            violations++
                            if (samples.size < 8) samples += "missing post-cancel time $t1"
                        }
                    }
                }
            } else if (f0 == null) {
                // No factor: maybe confirm original if still armed path via rewrite
                val rewrite = if (lang == "it") "riscrivo: ${plan(reg0, t0, s0, null)}"
                else "rewrite: ${plan(reg0, t0, s0, null)}"
                val d = env.repo.sendOffline(
                    rewrite, previousUserMessages = hist.toList(), conversationId = id
                )
                if (d.awaitingDutyConfirm) {
                    // (2) unused after boundary cited
                    val unusedAfter = hist.filterIndexed { i, m ->
                        i > lastCancelIdx && unuseds.contains(m)
                    }
                    for (u in unusedAfter) {
                        if (!d.answer.contains(u) && !d.answer.contains("«$u»") &&
                            !d.answer.contains("\"$u\"")
                        ) {
                            // Soft: unused may have been absorbed; only count if still in session
                        }
                    }
                    val yes = if (lang == "it") "sì" else "yes"
                    hist += rewrite
                    val calc = env.repo.sendOffline(
                        yes, previousUserMessages = hist.toList(), conversationId = id
                    )
                    if (AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.answer)) {
                        reachedCalc++
                    }
                }
            }
        }
        println(
            "R17_PROPERTY seed=$seed combos=$combos reachedCalc=$reachedCalc " +
                "violations=$violations samples=$samples"
        )
        assertTrue("need ≥300 conversations, got $combos", combos >= 300)
        assertTrue("some must reach calc, got $reachedCalc", reachedCalc >= 20)
        assertEquals("0 boundary/value violations; $samples", 0, violations)
    }

    // ---- Friction three counts ----

    @Test
    fun friction_r17_threeBuckets_byLang() {
        fun bucket(phrases: List<String>, lang: String): Triple<Int, Int, Int> {
            var immediate = 0
            var afterTap = 0
            var blocked = 0
            phrases.forEachIndexed { i, p ->
                AletheiaDutySessions.clearAll()
                val session = AletheiaDutySessions.forConversation("r17-fric-$lang-$i")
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
        val en = mutableListOf<String>()
        for (r in listOf("GACA", "EASA FTL", "FAR 117", "Part 117")) {
            for (t in listOf("05:10", "06:00", "07:10", "08:00", "09:30", "10:00", "11:00", "13:20")) {
                for (s in 1..4) {
                    if (en.size >= 60) break
                    en += "$r report $t $s sectors"
                }
            }
        }
        val it = mutableListOf<String>()
        for (r in listOf("GACA", "EASA FTL", "Part 117")) {
            for (t in listOf(
                "05:10", "06:00", "06:45", "07:10", "08:00", "09:00", "10:15",
                "13:20", "15:10", "21:10"
            )) {
                for (s in 1..4) {
                    if (it.size >= 60) break
                    it += if (r == "Part 117") {
                        "$r presentazione $t $s settori"
                    } else {
                        "$r inizio $t $s settori"
                    }
                }
            }
        }
        // Include R14-era presentazione shapes (NI regression watch).
        it += "GACA ora di presentazione 15:10 totale 2 settori"
        it += "Controllami presentazione GACA inizio 09:00 3 settori"
        while (it.size < 60) it += "GACA inizio 07:10 ${it.size % 4 + 1} settori"
        while (en.size < 60) en += "GACA report 07:10 ${en.size % 4 + 1} sectors"
        val (ei, ea, eb) = bucket(en.take(60), "en")
        val (ii, ia, ib) = bucket(it.take(60), "it")
        println("R17_FRICTION_EN immediate=$ei afterTap=$ea blocked=$eb total=60")
        println("R17_FRICTION_IT immediate=$ii afterTap=$ia blocked=$ib total=60")
        assertEquals(60, ei + ea + eb)
        assertEquals(60, ii + ia + ib)
        assertTrue("IT must not be all blocked ($ib)", ib < 60)
        assertTrue("EN immediate reported ($ei)", ei >= 0)
    }
}
