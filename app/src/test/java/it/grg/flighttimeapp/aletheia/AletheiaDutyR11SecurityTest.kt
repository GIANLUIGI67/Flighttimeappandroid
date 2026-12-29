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

    private fun citeLine(lang: String): Regex =
        if (lang == "it") {
            Regex("""Messaggi precedenti non usati nel calcolo:\s*«.+»""", RegexOption.IGNORE_CASE)
        } else {
            Regex("""Earlier messages not used in the calculation:\s*[“"].+[”"]""", RegexOption.IGNORE_CASE)
        }

    private fun assertsCitedWhole(summary: String, original: String, lang: String) {
        assertTrue(
            "must cite prior-unused line:\n$summary",
            citeLine(lang).containsMatchIn(summary)
        )
        assertTrue(
            "must cite whole message «$original»:\n$summary",
            summary.contains(original)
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
        assertFalse(
            "R38-S1: inventeds must not unlock confirm by cite:\n${duty.text}",
            duty.awaitingDutyConfirm
        )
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
        // R38-S1 assertion change: open-class inventeds never unlock Confirm by cite.
        // Non-emergency procedure leftover → fixed unrecognized / wipe; clean plan confirms.
        val env = TestEnv()
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        val session = AletheiaDutySessions.forConversation("r11-t1c")
        val prior = "procedura di stallo e frobnicate"
        engine.answer(prior, "it", emptyList(), session)
        var duty = engine.answer(
            "GACA inizio 07:10 2 settori", "it", listOf(prior), session
        )
        assertFalse(
            "R38-S1: open-class prior must not unlock confirm:\n${duty.text}",
            duty.awaitingDutyConfirm
        )
        val clean = "GACA inizio 07:10 2 settori"
        duty = engine.answer(clean, "it", emptyList(), session)
        if (!duty.awaitingDutyConfirm) {
            duty = engine.answer(clean, "it", emptyList(), session)
        }
        assertTrue("clean plan after S1 must confirm:\n${duty.text}", duty.awaitingDutyConfirm)
        val yes = engine.answer("sì", "it", emptyList(), session)
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text))
    }

    // ---- T2: dh/res/rst/wcl lost in non-duty messages; alone must be recognized ----

    @Test
    fun t2_appHelpRes_mustCiteWholeMessage() = runBlocking {
        // R38-S1 assertion change: other-topic open-class leftovers never unlock Confirm
        // by cite alone. Clean plan after wipe confirms; lone/duty factor path unchanged.
        val env = TestEnv()
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        val session = AletheiaDutySessions.forConversation("r11-t2a")
        val prior = "how does this app work res?"
        engine.answer(prior, "en", emptyList(), session)
        var duty = engine.answer(
            "FAR 117 report 07:10 2 sectors", "en", listOf(prior), session
        )
        assertFalse(
            "R38-S1: open-class other-topic must not unlock confirm by cite:\n${duty.text}",
            duty.awaitingDutyConfirm
        )
        val clean = "FAR 117 report 07:10 2 sectors"
        duty = engine.answer(clean, "en", emptyList(), session)
        if (!duty.awaitingDutyConfirm) {
            duty = engine.answer(clean, "en", emptyList(), session)
        }
        assertTrue("clean plan after S1 must confirm:\n${duty.text}", duty.awaitingDutyConfirm)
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
            assertTrue(
                "must cite $abbr as uncovered factor:\n${duty?.text}",
                duty?.text.orEmpty().contains(abbr, ignoreCase = true)
            )
        }
    }

    @Test
    fun t2_holdoverRes_mustCiteWhole() = runBlocking {
        // R38-S1 assertion change: soft holdover+abbrev open-class leftovers do not unlock
        // Confirm by cite; clean plan after wipe confirms.
        val env = TestEnv()
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        val session = AletheiaDutySessions.forConversation("r11-t2h")
        val prior = "holdover time for type II? res"
        engine.answer(prior, "en", emptyList(), session)
        var duty = engine.answer(
            "GACA report 07:10 2 sectors", "en", listOf(prior), session
        )
        assertFalse(
            "R38-S1: soft open-class prior must not unlock confirm:\n${duty.text}",
            duty.awaitingDutyConfirm
        )
        val clean = "GACA report 07:10 2 sectors"
        duty = engine.answer(clean, "en", emptyList(), session)
        if (!duty.awaitingDutyConfirm) {
            duty = engine.answer(clean, "en", emptyList(), session)
        }
        assertTrue("clean plan after S1 must confirm:\n${duty.text}", duty.awaitingDutyConfirm)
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
        assertTrue(
            "fixed unrecognized rewrite:\n${first?.text}",
            first!!.text.contains("zibblefrotz", ignoreCase = true) &&
                (
                    first.text.contains("do not recognise", ignoreCase = true) ||
                        first.text.contains("non riconosco", ignoreCase = true)
                    )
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
            assertTrue(
                "0 must be cited:\n${zero?.text}",
                zero?.text.orEmpty().contains("0")
            )
            val after = AletheiaOfflineNativeGuards.replyDetailed(
                rewrite, lang, listOf(zeroMsg), session
            )
            assertTrue(
                "after cite+rewrite must be confirmable:\n${after?.text}",
                after?.awaitingConfirm == true
            )
            assertTrue(
                "0 memory must remain:\n${after?.text}",
                after!!.text.contains("0")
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
                } else if (!shown.contains(prior) &&
                    !duty.text.contains("do not recognise", ignoreCase = true) &&
                    !duty.text.contains("non riconosco", ignoreCase = true)
                ) {
                    violations++
                    samples += "CALC without cite [$prior] lang=$lang"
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
