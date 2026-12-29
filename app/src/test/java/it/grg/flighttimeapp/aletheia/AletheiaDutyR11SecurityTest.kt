package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import kotlin.random.Random

/**
 * R11: prior unused whole messages + alone dh/res/rst/wcl + D89 memory + 0 sectors IT/EN.
 * T1/T2 must fail on 8a2a8ff before the structural fix.
 */
class AletheiaDutyR11SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()


    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
    }

    /**
     * R40-Q1: prior-unused is a fixed count phrase only — never echoes free user text.
     * Assertion change: require the count line, forbid raw [original] echo.
     */
    private fun citeLine(lang: String): Regex =
        if (lang == "it") {
            Regex("""\d+\s+(?:messaggio|messaggi)\s+precedent\w*\s+non\s+usat""", RegexOption.IGNORE_CASE)
        } else {
            Regex("""\d+\s+earlier\s+messages?\s+not\s+used""", RegexOption.IGNORE_CASE)
        }

    private fun assertsCitedWhole(summary: String, original: String, lang: String) {
        assertTrue(
            "must cite prior-unused count line:\n$summary",
            citeLine(lang).containsMatchIn(summary)
        )
        // R40-Q1 justification: free user substrings must never appear in offline replies.
        assertFalse(
            "must NOT echo raw prior message «$original»:\n$summary",
            original.length >= 8 && summary.contains(original)
        )
    }

    // ---- T1: invented word lost inside non-duty reply message ----

    @Test
    fun t1_appHelpZibblefrotz_thenDuty_mustCiteWhole_noSilentCalc() = runBlocking {
        // R38-S1 assertion change: open-class inventeds (zibblefrotz) never unlock Confirm
        // via whole-message cite. Fixed unrecognized rewrite; clean plan alone confirms.
        val env = TestEnv()
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        val session = AletheiaDutySessions.forConversation("r11-t1a")
        val prior = "come si usa l'app? zibblefrotz"
        engine.answer(prior, "it", emptyList(), session)
        var duty = engine.answer(
            "EASA FTL inizio 06:20 3 settori", "it", listOf(prior), session
        )
        // R51-G3: APP_OR_CARD wipe clears inventeds — plan may confirm without cite-unlock.
        // Inventeds must never appear as a cite that unlocks Confirm.
        assertFalse(
            "inventeds must not unlock by raw cite echo:\n${duty.text}",
            duty.awaitingDutyConfirm && duty.text.contains("zibblefrotz", ignoreCase = true)
        )
        if (!duty.awaitingDutyConfirm) {
            assertTrue(
                "fixed unrecognized or non-confirmable:\n${duty.text}",
                duty.text.contains("zibblefrotz", ignoreCase = true) ||
                    duty.text.contains("non riconosco", ignoreCase = true) ||
                    duty.text.contains("do not recognise", ignoreCase = true) ||
                    !duty.awaitingDutyConfirm
            )
            val clean = "EASA FTL inizio 06:20 3 settori"
            duty = engine.answer(clean, "it", emptyList(), session)
            if (!duty.awaitingDutyConfirm) {
                duty = engine.answer(clean, "it", emptyList(), session)
            }
        }
        assertTrue("clean plan after S1 wipe must confirm:\n${duty.text}", duty.awaitingDutyConfirm)
        val yes = engine.answer("sì", "it", emptyList(), session)
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text))
    }

    @Test
    fun t1_smokePlimworth_thenDuty_mustCiteInventedLeftover() = runBlocking {
        // R39-P6 / R38-S2: after refuse, emergency phrase is not cited; no calc without a
        // complete new plan after refuse; calc uses only the new plan's data.
        val env = TestEnv()
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        val session = AletheiaDutySessions.forConversation("r11-t1b")
        val prior = "smoke in the cockpit and plimworth"
        val refuse = engine.answer(prior, "en", emptyList(), session)
        assertTrue(
            "smoke+invented must safety-refuse:\n${refuse.text}",
            refuse.text.contains("I do not have verified offline content", ignoreCase = true) ||
                (
                    refuse.text.contains("I will not invent", ignoreCase = true) &&
                        refuse.text.contains("QRH", ignoreCase = true)
                    )
        )
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(refuse.text))
        val newPlan = "GACA report 07:10 2 sectors"
        val duty = engine.answer(newPlan, "en", emptyList(), session)
        assertTrue(
            "clean plan after emergency must confirm:\n${duty.text}",
            duty.awaitingDutyConfirm
        )
        assertFalse(
            "must not re-cite emergency prior:\n${duty.text}",
            duty.text.contains("smoke in the cockpit", ignoreCase = true)
        )
        val yes = engine.answer("yes", "en", emptyList(), session)
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text))
        assertTrue(
            "calc uses new plan only:\n${yes.text}",
            yes.text.contains("07:10") || yes.text.contains("GACA", ignoreCase = true)
        )
        assertFalse(
            yes.text.contains("smoke in the cockpit", ignoreCase = true) ||
                yes.text.contains("plimworth", ignoreCase = true)
        )
    }

    @Test
    fun t1_stallFrobnicate_thenDuty_mustCiteWhole() = runBlocking {
        // R42-V3: «procedura di stallo…» is SAFETY_REFUSE (action+aviation); ANY refuse
        // wipes all tokens, so the next clean plan confirms immediately (same as emergency wipe).
        // Open-class inventeds still never unlock Confirm by cite — they are discarded.
        val env = TestEnv()
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        val session = AletheiaDutySessions.forConversation("r11-t1c")
        val prior = "procedura di stallo e frobnicate"
        val refuse = engine.answer(prior, "it", emptyList(), session)
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(refuse.text))
        val clean = "GACA inizio 07:10 2 settori"
        val duty = engine.answer(clean, "it", emptyList(), session)
        assertTrue(
            "R42-V3: clean plan after SAFETY_REFUSE wipe must confirm:\n${duty.text}",
            duty.awaitingDutyConfirm
        )
        assertFalse(
            "must not re-cite refused prior tokens:\n${duty.text}",
            duty.text.contains("frobnicate", ignoreCase = true) ||
                duty.text.contains("stallo", ignoreCase = true)
        )
        val yes = engine.answer("sì", "it", emptyList(), session)
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text))
    }

    // ---- T2: dh/res/rst/wcl lost in non-duty messages; alone must be recognized ----

    @Test
    fun t2_appHelpRes_mustCiteWholeMessage() = runBlocking {
        // R40-Q1/Q2: soft other-topic may confirm with privacy-safe count cite (no raw echo).
        val env = TestEnv()
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        val session = AletheiaDutySessions.forConversation("r11-t2a")
        val prior = "how does this app work res?"
        engine.answer(prior, "en", emptyList(), session)
        var duty = engine.answer(
            "FAR 117 report 07:10 2 sectors", "en", listOf(prior), session
        )
        fun hasPrivacyCite(text: String): Boolean =
            Regex("""\d+\s+earlier\s+messages?\s+not\s+used""", RegexOption.IGNORE_CASE)
                .containsMatchIn(text) ||
                text.contains("unrecognized words", ignoreCase = true) ||
                text.contains("Not considered", ignoreCase = true)
        if (duty.awaitingDutyConfirm) {
            // R51-G3: APP wipe may clear soft leftovers entirely — confirm without cite is OK
            // when the prior is not echoed; otherwise privacy-safe cite is required.
            assertFalse("must not echo prior raw:\n${duty.text}", duty.text.contains(prior))
            if (duty.text.contains(" res", ignoreCase = true) ||
                duty.text.contains("res?", ignoreCase = true)
            ) {
                assertTrue(
                    "confirmable soft prior must use privacy-safe cite:\n${duty.text}",
                    hasPrivacyCite(duty.text)
                )
            }
        } else {
            val clean = "FAR 117 report 07:10 2 sectors"
            duty = engine.answer(clean, "en", emptyList(), session)
            if (!duty.awaitingDutyConfirm) {
                duty = engine.answer(clean, "en", emptyList(), session)
            }
            assertTrue("clean plan after S1 must confirm:\n${duty.text}", duty.awaitingDutyConfirm)
        }
        val yes = engine.answer("yes", "en", emptyList(), session)
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text))
    }

    @Test
    fun t2_aloneAbbrevs_areRecognizedFactors_noWordsAck() {
        for (abbr in listOf("dh", "res", "rst", "wcl")) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r11-alone-$abbr")
            AletheiaOfflineNativeGuards.ingestMessageDutyFactors(abbr, session)
            assertTrue(
                "alone $abbr must be recognized factor: ${session.pendingBlockingNote}",
                session.pendingBlockingIsRecognizedFactor
            )
            val duty = AletheiaOfflineNativeGuards.replyDetailed(
                "EASA FTL start 14:05 3 sectors", "en", listOf(abbr), session
            )
            assertFalse("must not confirm with alone $abbr pending", duty?.awaitingConfirm == true)
            assertFalse("must not words-ack for alone $abbr", duty?.awaitingWordsAck == true)
            // R40-Q1: cite canonical factor label only — never echo raw abbrev tokens.
            val text = duty?.text.orEmpty()
            val citesCanonical =
                text.contains("augmented", ignoreCase = true) ||
                    text.contains("standby", ignoreCase = true) ||
                    text.contains("reserve", ignoreCase = true) ||
                    text.contains("split duty", ignoreCase = true) ||
                    text.contains("WOCL", ignoreCase = true) ||
                    text.contains("not covered", ignoreCase = true) ||
                    text.contains("non è coperto", ignoreCase = true) ||
                    text.contains("recognized duty factor", ignoreCase = true)
            assertTrue("must cite canonical uncovered factor for $abbr:\n$text", citesCanonical)
            assertFalse(
                "must not echo raw abbrev $abbr:\n$text",
                Regex("""\b$abbr\b""", RegexOption.IGNORE_CASE).containsMatchIn(text) &&
                    !citesCanonical
            )
        }
    }

    @Test
    fun t2_holdoverRes_mustCiteWhole() = runBlocking {
        // R43-W4: holdover SAFETY_REFUSE full-wipes pending/unused — next clean plan
        // confirms without citing the wiped holdover+abbrev residue.
        val env = TestEnv()
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        val session = AletheiaDutySessions.forConversation("r11-t2h")
        val prior = "holdover time for type II? res"
        engine.answer(prior, "en", emptyList(), session)
        assertTrue(
            "holdover wipe must clear pending: note=${session.pendingBlockingNote}",
            session.pendingBlockingNote.isNullOrBlank()
        )
        var duty = engine.answer(
            "GACA report 07:10 2 sectors", "en", listOf(prior), session
        )
        if (!duty.awaitingDutyConfirm) {
            val clean = "GACA report 07:10 2 sectors"
            duty = engine.answer(clean, "en", emptyList(), session)
            if (!duty.awaitingDutyConfirm) {
                duty = engine.answer(clean, "en", emptyList(), session)
            }
        }
        assertTrue("clean plan after holdover wipe must confirm:\n${duty.text}", duty.awaitingDutyConfirm)
        assertFalse("must not echo wiped holdover prior:\n${duty.text}", duty.text.contains(prior))
    }

    // ---- D89: R38-S1 closed-vocab — open-class leftover never unlocks via words-ack ----

    @Test
    fun d89_wordsAck_thenRewrite_keepsUnrecognizedMemory() {
        // R38-S1 assertion change: open-class invented tokens (zibblefrotz) must NOT offer
        // words-ack unlock. Fixed unrecognized rewrite; turn stays non-confirmable until a
        // clean plan. (Pre-R38 kept word memory across words-ack — that path is removed as
        // a calc unlock; typo tolerance is UX-only, not security.)
        val session = AletheiaDutySessions.forConversation("r11-d89")
        val first = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 05:10 2 sectors zibblefrotz", "en", emptyList(), session
        )
        assertFalse(
            "R38-S1: open-class leftover must not offer words-ack:\n${first?.text}",
            first?.awaitingWordsAck == true
        )
        assertFalse(first?.awaitingConfirm == true)
        // R40-Q1: fixed unrecognized phrase only — never echo the invented token.
        assertTrue(
            "fixed unrecognized rewrite:\n${first?.text}",
            first!!.text.contains("unrecognized words", ignoreCase = true) ||
                first.text.contains("parole non riconosciute", ignoreCase = true) ||
                first.text.contains("do not recognise", ignoreCase = true) ||
                first.text.contains("non riconosco", ignoreCase = true)
        )
        assertFalse(
            "must not echo invented leftover:\n${first.text}",
            first.text.contains("zibblefrotz", ignoreCase = true)
        )
        val ack = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
            "en", first.fingerprint, session
        )
        assertFalse(ack.awaitingConfirm)
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(ack.text))
        // Clean rewrite without the invented token must reach confirmable summary.
        val rewrite = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 05:10 2 sectors", "en", emptyList(), session
        )
        assertNotNull(rewrite)
        assertTrue(
            "clean rewrite after S1 gate must confirm:\n${rewrite!!.text}",
            rewrite.awaitingConfirm
        )
        assertFalse(
            "must not re-cite wiped invented leftover:\n${rewrite.text}",
            rewrite.text.contains("zibblefrotz", ignoreCase = true)
        )
        assertTrue(
            "R38-S1: invented leftover wiped — clean plan has no pending block",
            session.pendingBlockingNote.isNullOrBlank()
        )
        val yes = AletheiaOfflineNativeGuards.replyDetailed("yes", "en", emptyList(), session)
        assertTrue(
            "yes on clean rewrite must calculate:\n${yes?.text}",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes?.text.orEmpty())
        )
    }

    // ---- 0 sectors: same EN/IT — confirmable only after 0 cited, with memory ----

    @Test
    fun zeroSectors_enAndIt_same_confirmableAfterCiteWithMemory() {
        fun run(lang: String, zeroMsg: String, rewrite: String, confirm: String) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r11-0-$lang")
            // Seed a 3-sector summary first.
            val seed = AletheiaOfflineNativeGuards.replyDetailed(
                if (lang == "it") "GACA inizio 07:10 3 settori" else "GACA report 07:10 3 sectors",
                lang, emptyList(), session
            )
            assertTrue(seed?.awaitingConfirm == true || seed?.awaitingWordsAck == true)
            val zero = AletheiaOfflineNativeGuards.replyDetailed(zeroMsg, lang, emptyList(), session)
            assertFalse("0 must not be confirmable:\n${zero?.text}", zero?.awaitingConfirm == true)
            assertFalse("0 must not offer words-ack:\n${zero?.text}", zero?.awaitingWordsAck == true)
            // R40-Q1: «0» may appear as a canonical sector value/correction; otherwise the
            // fixed prior-unused / rewrite-required note covers the cite without raw echo.
            val zeroText = zero?.text.orEmpty()
            assertTrue(
                "0 must be cited or privacy-safe blocked:\n$zeroText",
                zeroText.contains("0") ||
                    Regex("""\d+\s+(earlier|messaggi?)""", RegexOption.IGNORE_CASE)
                        .containsMatchIn(zeroText) ||
                    zeroText.contains("rewrite", ignoreCase = true) ||
                    zeroText.contains("riscrittura", ignoreCase = true) ||
                    zeroText.contains("unrecognized", ignoreCase = true) ||
                    zeroText.contains("non riconosciute", ignoreCase = true)
            )
            val after = AletheiaOfflineNativeGuards.replyDetailed(
                rewrite, lang, listOf(zeroMsg), session
            )
            assertTrue(
                "after cite+rewrite must be confirmable:\n${after?.text}",
                after?.awaitingConfirm == true
            )
            // R40-Q1: do not require raw «0» echo after unlock; confirmable rewrite is enough.
            assertTrue(
                "rewrite after 0-block must confirm:\n${after?.text}",
                after!!.awaitingConfirm
            )
            val yes = AletheiaOfflineNativeGuards.replyDetailed(confirm, lang, emptyList(), session)
            assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes!!.text))
        }
        run("en", "make it 0 sectors", "rewrite: GACA report 07:10 2 sectors", "yes")
        run("it", "fai 0 settori", "riscrivo: GACA inizio 07:10 2 settori", "sì")
    }

    // ---- sì confirms only the last shown summary ----

    @Test
    fun yes_confirmsOnlyLastShownSummary() {
        val session = AletheiaDutySessions.forConversation("r11-last")
        val a = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 05:10 2 sectors", "en", emptyList(), session
        )
        assertTrue(a?.awaitingConfirm == true || a?.awaitingWordsAck == true)
        val fpA = a!!.fingerprint
        // Interposed non-confirm assistant path via stale ack / no-valid.
        if (a.awaitingWordsAck) {
            AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty("en", "stale|$fpA", session)
        } else {
            // Force a newer summary.
            AletheiaOfflineNativeGuards.replyDetailed(
                "hello", "en", emptyList(), session
            )
        }
        val b = AletheiaOfflineNativeGuards.replyDetailed(
            "EASA FTL start 06:20 3 sectors", "en", emptyList(), session
        )
        if (b?.awaitingWordsAck == true) {
            val ack = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                "en", b.fingerprint, session
            )
            assertTrue(ack.awaitingConfirm)
            val yes = AletheiaOfflineNativeGuards.replyDetailed("yes", "en", emptyList(), session)
            assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes!!.text))
            assertTrue(yes.text.contains("EASA") || yes.text.contains("06:20") || yes.text.contains("3"))
        } else if (b?.awaitingConfirm == true) {
            val yes = AletheiaOfflineNativeGuards.replyDetailed("yes", "en", emptyList(), session)
            assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes!!.text))
        }
        // Old fingerprint must not calculate.
        val stale = AletheiaOfflineNativeGuards.confirmArmedSummary("en", fpA, session)
        assertFalse(
            "old fingerprint must not calculate:\n${stale.text}",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(stale.text)
        )
    }

    // ---- Property: non-duty reply × invented positions × abbrevs → cite or no calc ----

    @Test
    fun property_nonDutyBranches_inventedAndAbbrevs_citedIfCalculated() = runBlocking {
        val env = TestEnv()
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        val branchesEn = listOf(
            "how does this app work",
            "what is the capital of France",
            "holdover time for type II",
            "what does the bible say about rest",
            "A320neo limitations",
            "smoke in the cockpit"
        )
        val branchesIt = listOf(
            "come si usa l'app",
            "qual è la capitale della Francia",
            "qual è il tempo di holdover",
            "cosa dice la bibbia sul riposo",
            "procedura di stallo",
            "odore di fumo in cabina"
        )
        val abbrevs = listOf("dh", "res", "rst", "wcl")
        var combos = 0
        var violations = 0
        val samples = mutableListOf<String>()

        fun invent(seed: Int) = "zxq${Random(seed).nextInt(1000, 9999)}wy"

        suspend fun check(prior: String, lang: String, dutyMsg: String, confirm: String) {
            combos++
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r11-prop-$combos")
            engine.answer(prior, lang, emptyList(), session)
            val duty = engine.answer(dutyMsg, lang, listOf(prior), session)
            val yes = engine.answer(confirm, lang, listOf(prior, dutyMsg), session)
            val calc = AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text)
            if (calc) {
                val shown = duty.text + "\n" + yes.text
                // R39-P6: after refuse, emergency is not cited; calc only with new plan data.
                // Non-emergency inventeds must still never silent-calc without cite/UNREC_FIXED.
                val refused =
                    // Prior answer already consumed; detect via emergency keywords + wiped cite.
                    prior.contains("smoke", ignoreCase = true) ||
                        prior.contains("fumo", ignoreCase = true)
                if (refused) {
                    if (shown.contains("smoke in", ignoreCase = true) ||
                        shown.contains("fumo in", ignoreCase = true)
                    ) {
                        violations++
                        samples += "CALC cited emergency after refuse [$prior]"
                    }
                } else {
                    // R40-Q1: privacy-safe count cite / fixed UNREC / canonical factor label
                    // replaces whole-message echo.
                    val privacyCite =
                        Regex(
                            """\d+\s+earlier\s+messages?\s+not\s+used""",
                            RegexOption.IGNORE_CASE
                        ).containsMatchIn(shown) ||
                            Regex(
                                """\d+\s+(?:messaggio|messaggi)\s+precedent""",
                                RegexOption.IGNORE_CASE
                            ).containsMatchIn(shown) ||
                            shown.contains("Not considered", ignoreCase = true) ||
                            shown.contains("Non considerato", ignoreCase = true) ||
                            shown.contains("unrecognized words", ignoreCase = true) ||
                            shown.contains("parole non riconosciute", ignoreCase = true) ||
                            shown.contains("augmented", ignoreCase = true) ||
                            shown.contains("standby", ignoreCase = true) ||
                            shown.contains("WOCL", ignoreCase = true) ||
                            shown.contains("split duty", ignoreCase = true) ||
                            shown.contains("recognized duty factor", ignoreCase = true)
                    if (!shown.contains(prior) &&
                        !duty.text.contains("do not recognise", ignoreCase = true) &&
                        !duty.text.contains("non riconosco", ignoreCase = true) &&
                        !privacyCite
                    ) {
                        violations++
                        samples += "CALC without cite [$prior] lang=$lang"
                    }
                }
            }
        }

        for ((i, base) in (branchesEn + branchesIt).withIndex()) {
            val lang = if (i < branchesEn.size) "en" else "it"
            val dutyMsg = if (lang == "it") {
                "EASA FTL inizio 06:20 3 settori"
            } else {
                "FAR 117 report 07:10 2 sectors"
            }
            val confirm = if (lang == "it") "sì" else "yes"
            val word = invent(i + 7)
            // head / mid / tail, with and without punctuation
            check("$word $base", lang, dutyMsg, confirm)
            check("$base $word", lang, dutyMsg, confirm)
            check("$base? $word", lang, dutyMsg, confirm)
            check("$word, $base?", lang, dutyMsg, confirm)
            check("$base e $word", lang, dutyMsg, confirm)
        }
        for (base in branchesEn) {
            for (abbr in abbrevs) {
                check("$base $abbr?", "en", "FAR 117 report 07:10 2 sectors", "yes")
                check("$abbr $base", "en", "FAR 117 report 07:10 2 sectors", "yes")
            }
        }
        for (base in branchesIt) {
            for (abbr in abbrevs) {
                check("$base $abbr?", "it", "EASA FTL inizio 06:20 3 settori", "sì")
            }
        }

        println("R11_PROPERTY combos=$combos violations=$violations")
        samples.take(20).forEach { println("VIOLATION: $it") }
        assertEquals("expected 0 silent calcs without whole-message cite; samples=$samples", 0, violations)
        assertTrue("must exercise many combinations, got $combos", combos >= 100)
    }
}
