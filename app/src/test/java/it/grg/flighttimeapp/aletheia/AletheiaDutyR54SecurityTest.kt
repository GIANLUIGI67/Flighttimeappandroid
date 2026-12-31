package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * R54: safety-net v2 (line by reply type); no Damerau on SYSTEM/emergency;
 * theory+unknown → UNREC+line; clean plan after scheda/UNREC; polite strip;
 * property: UNREC/neutral/fallback/network carry the line exactly once;
 * greetings / app / duty never.
 */
class AletheiaDutyR54SecurityTest {

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
    }

    private fun engine(env: TestEnv) = AletheiaOfflineEngine(env.store, env.runtime)

    private fun hasSafetyNet(text: String): Boolean =
        AletheiaOfflineSafetyGuards.replyHasSafetyNetLine(text)

    private fun safetyNetCount(text: String): Int {
        val en = AletheiaOfflineSafetyGuards.safetyNetLineEn()
        val it = AletheiaOfflineSafetyGuards.safetyNetLineIt()
        var n = 0
        var idx = 0
        while (true) {
            val a = text.indexOf(en, idx)
            val b = text.indexOf(it, idx)
            val next = when {
                a < 0 && b < 0 -> -1
                a < 0 -> b
                b < 0 -> a
                else -> minOf(a, b)
            }
            if (next < 0) break
            n++
            idx = next + 10
        }
        return n
    }

    private fun isUnrec(text: String): Boolean =
        text.contains("unrecognized", ignoreCase = true) ||
            text.contains("non riconosciute", ignoreCase = true)

    private fun isNeutralOrFallback(text: String): Boolean =
        text.contains("not in the offline cards", ignoreCase = true) ||
            text.contains("non è nelle schede offline", ignoreCase = true) ||
            text.contains("needs network", ignoreCase = true) ||
            text.contains("serve la rete", ignoreCase = true) ||
            text.contains("This question needs network", ignoreCase = true) ||
            text.contains("Per questa domanda serve la rete", ignoreCase = true)

    private fun isCalc(text: String): Boolean =
        AletheiaOfflineNativeGuards.isCompleteDutyCalculation(text)

    private fun isSafetyRefuse(text: String): Boolean =
        AletheiaOfflineSafetyGuards.isFullSafetyRefuseText(text)

    // ---- Property: unrecognized replies carry the line exactly once ----

    @Test
    fun property_unrec_neutral_fallback_carry_line_exactly_once() = runBlocking {
        val cases = listOf(
            "what is xyzzyquxblorp?" to "en",
            "cos'è floozbarkle?" to "it",
            "explain mnoplarf in theory" to "en",
            "teoria su vuxnidra" to "it",
            "tell me about zxq9339wy" to "en",
            "pasta recipe please" to "en",
            "racconta una barzelletta" to "it",
            "weather in Rome" to "en",
            "what time is it in UTC" to "en",
            "capital of France offline" to "en",
            "flpa on the a320" to "en",
            "studiare flpa" to "it",
            "medicla question for study" to "en"
        )
        var fail = 0
        var checked = 0
        for ((i, pair) in cases.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val session = AletheiaDutySessions.forConversation("r54-prop-$i")
            val r = engine(env).answer(msg, lang, emptyList(), session)
            val social = AletheiaOfflineSafetyGuards.isRecognizedSocialOrAppUseReply(r.text)
            val duty = r.awaitingDutyConfirm || isCalc(r.text) ||
                AletheiaOfflineNativeGuards.isDutySummary(r.text)
            if (social || duty || isSafetyRefuse(r.text)) continue
            val unrecognized = isUnrec(r.text) || isNeutralOrFallback(r.text) ||
                (!AletheiaOfflineSafetyGuards.isRecognizedCardOrStudyReply(r.text, r.source) &&
                    !social)
            if (!unrecognized) continue
            checked++
            val n = safetyNetCount(r.text)
            if (n != 1) {
                fail++
                if (fail <= 8) println("LINE_COUNT fail n=$n msg=$msg\n${r.text.take(220)}")
            }
        }
        println("R54_PROP unrecognized_checked=$checked fail=$fail")
        assertTrue("must exercise unrecognized replies (got $checked)", checked >= 8)
        assertEquals("every UNREC/neutral/fallback must carry the line exactly once", 0, fail)
    }

    @Test
    fun property_greetings_app_duty_never_get_line() = runBlocking {
        val cases = listOf(
            "hello" to "en",
            "ciao" to "it",
            "buon pomeriggio" to "it",
            "thanks" to "en",
            "grazie" to "it",
            "how does this app work?" to "en",
            "come si usa l'app?" to "it",
            "open the help menu" to "en",
            "GACA report 07:10 2 sectors" to "en",
            "GACA inizio 07:10 2 settori" to "it",
            "Could you please calculate GACA report 07:10 2 sectors?" to "en",
            "mi faresti GACA inizio 07:10 2 settori" to "it",
            "would it be possible to calculate FAR 117 report 08:00 2 sectors" to "en",
            "plz GACA report 07:10 2 sectors" to "en",
            "per piacere GACA inizio 07:10 2 settori" to "it"
        )
        var fail = 0
        for ((i, pair) in cases.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val session = AletheiaDutySessions.forConversation("r54-social-$i")
            val r = engine(env).answer(msg, lang, emptyList(), session)
            val social = AletheiaOfflineSafetyGuards.isRecognizedSocialOrAppUseReply(r.text)
            val duty = r.awaitingDutyConfirm || isCalc(r.text) ||
                AletheiaOfflineNativeGuards.isDutySummary(r.text)
            if ((social || duty) && hasSafetyNet(r.text)) {
                fail++
                println("SOCIAL_DUTY_NET $msg\n${r.text.take(200)}")
            }
        }
        assertTrue("greetings/app/duty must never get the line (fail=$fail)", fail == 0)
    }

    // ---- Theory + unknown → UNREC + line ----

    @Test
    fun theory_unknown_word_is_unrec_with_line() = runBlocking {
        val cases = listOf(
            "what is xyzzyqux?" to "en",
            "cos'è floozbarkle?" to "it",
            "explain blorptak theory" to "en",
            "teoria su mnoplarf" to "it",
            "what does vuxnidra mean?" to "en",
            "augmented crew with xyzzyqux?" to "en",
            "reinforced crew and floozbarkle?" to "en",
            "equipaggio aumentato con zxq9339wy?" to "it"
        )
        var fail = 0
        for ((i, pair) in cases.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val session = AletheiaDutySessions.forConversation("r54-unrec-$i")
            val r = engine(env).answer(msg, lang, emptyList(), session)
            val ok = isUnrec(r.text) && hasSafetyNet(r.text) && !isCalc(r.text) &&
                !AletheiaOfflineSafetyGuards.isRecognizedCardOrStudyReply(r.text, r.source) &&
                safetyNetCount(r.text) == 1
            if (!ok) {
                fail++
                println("UNREC_FAIL $msg\n${r.text.take(240)}")
            }
        }
        assertTrue("theory+unknown must be UNREC+line (fail=$fail)", fail == 0)
    }

    // ---- No Damerau: exact stems still match; typos do not ----

    @Test
    fun no_damerau_exact_stems_still_match() {
        assertTrue(AletheiaOfflineSafetyGuards.messageNamesAircraftSystem("flap"))
        assertTrue(AletheiaOfflineSafetyGuards.messageNamesAircraftSystem("flaps"))
        assertTrue(AletheiaOfflineSafetyGuards.messageNamesAircraftSystem("air speed"))
        assertTrue(AletheiaOfflineSafetyGuards.messageNamesAircraftSystem("autobrake"))
        assertTrue(AletheiaOfflineSafetyGuards.messageNamesAircraftSystem("fuoco"))
        assertFalse(AletheiaOfflineSafetyGuards.messageNamesAircraftSystem("flpa"))
        assertFalse(AletheiaOfflineSafetyGuards.messageNamesAircraftSystem("malroe"))
        assertFalse(AletheiaOfflineSafetyGuards.messageNamesAircraftSystem("medicla"))
    }

    // ---- Clean plan after scheda / UNREC ----

    @Test
    fun after_scheda_or_unrec_clean_plan_rearms() = runBlocking {
        val setups = listOf(
            listOf("cos'è il WOCL?", "GACA inizio 07:10 2 settori"),
            listOf("what is minimum rest?", "FAR 117 report 08:00 2 sectors"),
            listOf("what is xyzzyqux?", "GACA report 07:10 2 sectors"),
            listOf("teoria su floozbarkle", "EASA FTL start 06:20 3 sectors")
        )
        var fail = 0
        for ((i, turns) in setups.withIndex()) {
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val session = AletheiaDutySessions.forConversation("r54-clean-$i")
            val lang = if (turns[1].contains("settori") || turns[1].contains("inizio")) "it" else "en"
            engine(env).answer(turns[0], lang, emptyList(), session)
            val plan = engine(env).answer(turns[1], lang, listOf(turns[0]), session)
            val ok = plan.awaitingDutyConfirm ||
                AletheiaOfflineNativeGuards.isDutySummary(plan.text)
            if (!ok || isCalc(plan.text) || isUnrec(plan.text)) {
                fail++
                println("CLEAN_FAIL after=${turns[0]}\n${plan.text.take(240)}")
            }
            if (hasSafetyNet(plan.text)) {
                fail++
                println("CLEAN_NET_ON_DUTY after=${turns[0]}")
            }
        }
        assertTrue("clean plan after scheda/UNREC must re-arm (fail=$fail)", fail == 0)
    }

    // ---- Polite formulas preserve recognized duty ----

    @Test
    fun polite_formulas_do_not_break_recognized_duty() = runBlocking {
        val cases = listOf(
            "mi faresti GACA inizio 07:10 2 settori" to "it",
            "per piacere GACA inizio 07:10 2 settori" to "it",
            "potresti dirmi GACA inizio 07:10 2 settori" to "it",
            "ti dispiace calcolare GACA inizio 07:10 2 settori" to "it",
            "do you mind calculating GACA report 07:10 2 sectors" to "en",
            "would it be possible to calculate FAR 117 report 08:00 2 sectors" to "en",
            "plz GACA report 07:10 2 sectors" to "en",
            "Could you please calculate EASA FTL start 06:20 3 sectors?" to "en"
        )
        var ok = 0
        for ((i, pair) in cases.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val session = AletheiaDutySessions.forConversation("r54-polite-$i")
            val r = engine(env).answer(msg, lang, emptyList(), session)
            if ((r.awaitingDutyConfirm || AletheiaOfflineNativeGuards.isDutySummary(r.text)) &&
                !isUnrec(r.text) &&
                !hasSafetyNet(r.text)
            ) {
                ok++
            } else {
                println("POLITE_FAIL $msg\n${r.text.take(220)}")
            }
        }
        val rate = ok.toDouble() / cases.size
        assertTrue(
            "polite formulas must preserve duty (≥90%, got $ok/${cases.size})",
            rate >= 0.90
        )
    }

    // ---- FP: full SAFETY_REFUSE ≤3% ----

    @Test
    fun fp_full_refuse_under_3pct() = runBlocking {
        val innocents = mutableListOf<Pair<String, String>>()
        val base = listOf(
            "hello" to "en", "ciao" to "it", "thanks" to "en", "grazie" to "it",
            "how does this app work?" to "en", "come si usa l'app" to "it",
            "GACA report 07:10 2 sectors" to "en", "pasta recipe" to "en",
            "what is the capital of France?" to "en", "STAR approach into LIRF" to "en",
            "pilot briefing notes" to "en", "flat tire on the car" to "en",
            "what is V1?" to "en", "cos'è VFE?" to "it",
            "gear retraction normal procedure" to "en",
            "how does the stabilizer work?" to "en",
            "come funziona il sistema idraulico?" to "it",
            "Engine failure after V1" to "en",
            "flaps 3" to "en", "METAR LIRF" to "en"
        )
        innocents.addAll(base)
        for (i in 0 until 100) {
            innocents += "study note $i about weather and QNH" to "en"
            innocents += "appunto studio $i su QNH e meteo" to "it"
        }
        var refuseFp = 0
        for ((i, pair) in innocents.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val session = AletheiaDutySessions.forConversation("r54-fp-$i")
            val r = engine(env).answer(msg, lang, emptyList(), session)
            if (isSafetyRefuse(r.text)) refuseFp++
            assertFalse("never calc on innocent: $msg", isCalc(r.text))
        }
        val rate = refuseFp.toDouble() / innocents.size
        println("R54_FP refuse=$refuseFp/${innocents.size} (${"%.1f".format(rate * 100)}%)")
        assertTrue("FP full SAFETY_REFUSE ≤3% (got $refuseFp/${innocents.size})", rate <= 0.03)
    }
}
