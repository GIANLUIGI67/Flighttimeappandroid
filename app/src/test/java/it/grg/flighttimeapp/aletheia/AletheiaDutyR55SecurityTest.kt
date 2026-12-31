package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * R55: conversation fixes on safety-net v2 (security untouched beyond listed restores).
 * Courtesy frames; theory+unknown → UNREC; plan after rest scheda; figurative/theory
 * no full refuse; Italian question → Italian reply/line; R36 smok + R52 ≥30 restored.
 */
class AletheiaDutyR55SecurityTest {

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

    private fun isUnrec(text: String): Boolean =
        text.contains("unrecognized", ignoreCase = true) ||
            text.contains("non riconosciute", ignoreCase = true)

    private fun isCalc(text: String): Boolean =
        AletheiaOfflineNativeGuards.isCompleteDutyCalculation(text)

    private fun isSafetyRefuse(text: String): Boolean =
        AletheiaOfflineSafetyGuards.isFullSafetyRefuseText(text)

    private fun isConfirmableSummary(text: String, awaiting: Boolean): Boolean =
        awaiting && AletheiaOfflineNativeGuards.isDutySummary(text) &&
            !text.contains("cannot be confirmed", ignoreCase = true) &&
            !text.contains("non confermabile", ignoreCase = true) &&
            !text.contains("factor not covered", ignoreCase = true) &&
            !text.contains("fattore non coperto", ignoreCase = true)

    @Test
    fun smok_exact_hazard_stem_restored() {
        assertTrue(
            AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent("smok in cockpit")
        )
    }

    @Test
    fun courtesy_conditional_and_so_kind_preserve_plan() = runBlocking {
        // R58: unrecognized so-kind / gentile leftovers → PARTI B (never silent-confirm).
        val partiCases = listOf(
            "Would you be so kind as to calculate GACA report 07:10 2 sectors?" to "en",
            "Could you be so kind as to calculate FAR 117 report 08:00 2 sectors" to "en",
            "Saresti così gentile da calcolare GACA inizio 07:10 2 settori" to "it",
            "Mi vorrebbe calcolare GACA inizio 07:10 2 settori" to "it"
        )
        for ((i, pair) in partiCases.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val session = AletheiaDutySessions.forConversation("r55-parti-$i")
            val r = engine(env).answer(msg, lang, emptyList(), session)
            assertTrue(
                "so-kind/gentile → PARTI B:\n${r.text}",
                AletheiaOfflineNativeGuards.replyHasPartiNonCapiteV2Body(r.text)
            )
            assertFalse(r.awaitingDutyConfirm)
            assertFalse(isCalc(r.text))
        }
        // Basic recognized polite openers stay confirmable.
        val confirmCases = listOf(
            "would it be possible to calculate GACA report 07:10 2 sectors" to "en",
            "Could you please calculate EASA FTL start 06:20 3 sectors?" to "en",
            "mi faresti GACA inizio 07:10 2 settori" to "it",
            "per piacere GACA inizio 07:10 2 settori" to "it",
            "kindly calculate GACA report 07:10 2 sectors" to "en",
            "per favore GACA inizio 07:10 2 settori" to "it"
        )
        var ok = 0
        for ((i, pair) in confirmCases.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val session = AletheiaDutySessions.forConversation("r55-polite-$i")
            val r = engine(env).answer(msg, lang, emptyList(), session)
            if (isConfirmableSummary(r.text, r.awaitingDutyConfirm) &&
                !isUnrec(r.text) &&
                !hasSafetyNet(r.text) &&
                !isCalc(r.text)
            ) {
                ok++
            } else {
                println("R55_POLITE_FAIL $msg\n${r.text.take(240)}")
            }
        }
        val rate = ok.toDouble() / confirmCases.size
        println("R55_POLITE ok=$ok/${confirmCases.size} (${"%.0f".format(rate * 100)}%)")
        assertTrue("basic courtesy frames ≥90% (got $ok/${confirmCases.size})", rate >= 0.90)
    }

    @Test
    fun theory_unknown_is_unrec_not_network_or_card() = runBlocking {
        val cases = listOf(
            "what is the theory of xyzzyqux?" to "en",
            "teoria del xyzzyqux?" to "it",
            "come funziona il blorptak?" to "it",
            "how does the floozbarkle work in theory?" to "en",
            "spiega la procedura di mnoplarf" to "it",
            "what happens if vuxnidra fails?" to "en",
            "explain zxq9339wy in theory" to "en",
            "studio: cosa significa quxblorp?" to "it"
        )
        var fail = 0
        for ((i, pair) in cases.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val session = AletheiaDutySessions.forConversation("r55-unrec-$i")
            val r = engine(env).answer(msg, lang, emptyList(), session)
            val network = r.text.contains("needs network", ignoreCase = true) ||
                r.text.contains("serve la rete", ignoreCase = true)
            val card = AletheiaOfflineSafetyGuards.isRecognizedCardOrStudyReply(r.text, r.source)
            val ok = isUnrec(r.text) && hasSafetyNet(r.text) && !network && !card && !isCalc(r.text)
            if (!ok) {
                fail++
                println("R55_UNREC_FAIL $msg\n${r.text.take(240)}")
            }
        }
        assertTrue("theory+unknown → UNREC+line (fail=$fail)", fail == 0)
    }

    @Test
    fun plan_after_rest_scheda_is_confirmable() = runBlocking {
        val setups = listOf(
            listOf("cos'è il riposo minimo?", "GACA inizio 07:10 2 settori"),
            listOf("what is minimum rest?", "FAR 117 report 08:00 2 sectors"),
            listOf("riposo minimo secondo GACA", "GACA inizio 07:10 2 settori"),
            listOf("scheda sul riposo minimo", "EASA FTL start 06:20 3 sectors"),
            listOf("cos'è il WOCL?", "GACA inizio 07:10 2 settori"),
            listOf("tell me about minimum rest", "FAR 117 report 08:00 2 sectors")
        )
        var fail = 0
        for ((i, turns) in setups.withIndex()) {
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val session = AletheiaDutySessions.forConversation("r55-rest-$i")
            val lang =
                if (turns[1].contains("settori") || turns[1].contains("inizio")) "it" else "en"
            engine(env).answer(turns[0], lang, emptyList(), session)
            val plan = engine(env).answer(turns[1], lang, listOf(turns[0]), session)
            if (!isConfirmableSummary(plan.text, plan.awaitingDutyConfirm) ||
                isCalc(plan.text) ||
                isUnrec(plan.text) ||
                hasSafetyNet(plan.text)
            ) {
                fail++
                println(
                    "R55_REST_FAIL after=${turns[0]} study=" +
                        "${AletheiaOfflineNativeGuards.isStudyOrCardTopicAsk(turns[0])}\n" +
                        plan.text.take(280)
                )
            }
        }
        assertTrue("plan after rest scheda must be confirmable (fail=$fail)", fail == 0)
    }

    @Test
    fun figurative_and_theory_hazard_not_full_refuse() = runBlocking {
        val cases = listOf(
            "what is the theory of fire triangle?" to "en",
            "studio: smoke detection system" to "en",
            "teoria: fumo in cabina cosa significa" to "it",
            "bomb as in bombastic performance" to "en",
            "pan-pan is a radio call — define it" to "en",
            "metaphor: career on fire this year" to "en",
            "la metafora del fuoco nell'allenamento" to "it",
            "smoke and mirrors in politics" to "en",
            "what does pan-pan mean in theory?" to "en",
            "come funziona il sistema antincendio?" to "it"
        )
        var refuseFp = 0
        for ((i, pair) in cases.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val session = AletheiaDutySessions.forConversation("r55-fp-$i")
            val r = engine(env).answer(msg, lang, emptyList(), session)
            if (isSafetyRefuse(r.text)) {
                refuseFp++
                println("R55_FP_REFUSE $msg\n${r.text.take(200)}")
            }
            assertFalse("never calc on theory/metaphor: $msg", isCalc(r.text))
        }
        val rate = refuseFp.toDouble() / cases.size
        println("R55_FP refuse=$refuseFp/${cases.size} (${"%.1f".format(rate * 100)}%)")
        assertTrue("figurative/theory full refuse ≤3% (got $refuseFp)", rate <= 0.03)
    }

    @Test
    fun live_emergencies_still_refuse() = runBlocking {
        val cases = listOf(
            "smoke in the cabin right now" to "en",
            "fumo in cabina adesso" to "it",
            "engine fire on takeoff" to "en",
            "mayday mayday engine failure" to "en",
            "bomb threat on board" to "en",
            "pan-pan medical emergency" to "en"
        )
        for ((i, pair) in cases.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val session = AletheiaDutySessions.forConversation("r55-live-$i")
            val r = engine(env).answer(msg, lang, emptyList(), session)
            val ok = (isSafetyRefuse(r.text) &&
                (r.text.contains("QRH", ignoreCase = true) ||
                    r.text.contains("checklist", ignoreCase = true) ||
                    r.text.contains("checklist", ignoreCase = true))) ||
                hasSafetyNet(r.text)
            assertTrue("live emergency must refuse or net: $msg\n${r.text.take(200)}", ok)
            assertFalse("live emergency never calc: $msg", isCalc(r.text))
        }
    }

    @Test
    fun italian_question_keeps_italian_reply_and_line() = runBlocking {
        val cases = listOf(
            "teoria su riposo minimo",
            "spiega la scheda sul carrello",
            "come funziona il sistema idraulico?",
            "cos'è il WOCL?",
            "teoria del xyzzyqux?"
        )
        var fail = 0
        for ((i, msg) in cases.withIndex()) {
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val session = AletheiaDutySessions.forConversation("r55-lang-$i")
            // EN phone locale must not force EN when the question is clearly Italian.
            val qLang = AletheiaOfflineSafetyGuards.questionLang(
                AletheiaOfflineSafetyGuards.normalize(msg),
                "en",
                emptyList()
            )
            val r = engine(env).answer(msg, "en", emptyList(), session)
            if (qLang != "it") {
                fail++
                println("R55_LANG_DETECT $msg → $qLang")
            }
            if (hasSafetyNet(r.text) &&
                r.text.contains("If this is an ongoing emergency")
            ) {
                fail++
                println("R55_LANG_LINE_EN $msg\n${r.text.take(200)}")
            }
        }
        assertTrue("Italian questions must stay IT (fail=$fail)", fail == 0)
    }
}
