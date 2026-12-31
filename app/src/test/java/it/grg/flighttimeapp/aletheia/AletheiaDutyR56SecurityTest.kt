package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * R56 leftovers under R58 PARTI NON CAPITE v2: unknowns never confirmable;
 * polite frames exact; figurative not full refuse; Italian question language.
 */
class AletheiaDutyR56SecurityTest {

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
    }

    private fun engine(env: TestEnv) = AletheiaOfflineEngine(env.store, env.runtime)

    private fun isCalc(text: String): Boolean =
        AletheiaOfflineNativeGuards.isCompleteDutyCalculation(text)

    private fun isSafetyRefuse(text: String): Boolean =
        AletheiaOfflineSafetyGuards.isFullSafetyRefuseText(text)

    private fun isConfirmable(text: String, awaiting: Boolean): Boolean =
        awaiting && AletheiaOfflineNativeGuards.isDutySummary(text) &&
            !text.contains("cannot be confirmed", ignoreCase = true) &&
            !text.contains("non confermabile", ignoreCase = true) &&
            !text.contains("factor not covered", ignoreCase = true) &&
            !text.contains("fattore non coperto", ignoreCase = true)

    @Test
    fun property_completeData_unknown_neverConfirmable_zeroCalc() =
        runBlocking {
            val withUnknown = listOf(
                "GACA report 07:10 2 sectors zibblefrotz" to "en",
                "EASA FTL start 06:20 3 sectors xyzzyqux" to "en",
                "FAR 117 report 08:00 2 sectors floozbar" to "en",
                "GACA inizio 07:10 2 settori blorptak" to "it",
                "Could you please calculate EASA FTL start 06:20 3 sectors quietly" to "en"
            )
            // Structural polite frames strip cleanly → confirmable.
            val politeStructural = listOf(
                "Mi potrebbe calcolare GACA inizio 07:10 2 settori?" to "it",
                "Could you please calculate EASA FTL start 06:20 3 sectors?" to "en"
            )
            // Unrecognized so-kind / gentile frames → exact PARTI v2 body (point B).
            val politeUnrecognized = listOf(
                "Would you be so kind as to calculate GACA report 07:10 2 sectors?" to "en",
                "Saresti così gentile da calcolare GACA inizio 07:10 2 settori" to "it",
                "Would you be so kind as to calculate GACA report 07:10 2 sectors" to "en"
            )
            var ok = 0
            val total = withUnknown.size + politeStructural.size + politeUnrecognized.size
            for ((i, pair) in withUnknown.withIndex()) {
                val (msg, lang) = pair
                AletheiaDutySessions.clearAll()
                val session = AletheiaDutySessions.forConversation("r56-parti-$i")
                val r = AletheiaOfflineNativeGuards.replyDetailed(
                    msg, lang, emptyList(), session
                )
                val v2 = AletheiaOfflineNativeGuards.replyHasPartiNonCapiteV2Body(
                    r?.text.orEmpty()
                ) ||
                    r?.text.orEmpty().contains("unrecognized", ignoreCase = true) ||
                    r?.text.orEmpty().contains("non riconosciute", ignoreCase = true)
                if (r?.awaitingConfirm != true &&
                    v2 &&
                    !isCalc(r?.text.orEmpty()) &&
                    r?.awaitingWordsAck != true
                ) {
                    ok++
                } else {
                    println("R56_PARTI_FAIL $msg\n${r?.text?.take(280)}")
                }
            }
            for ((i, pair) in politeStructural.withIndex()) {
                val (msg, lang) = pair
                AletheiaDutySessions.clearAll()
                val session = AletheiaDutySessions.forConversation("r56-polite-$i")
                val r = AletheiaOfflineNativeGuards.replyDetailed(
                    msg, lang, emptyList(), session
                )
                if (isConfirmable(r?.text.orEmpty(), r?.awaitingConfirm == true) &&
                    !isCalc(r?.text.orEmpty()) &&
                    r?.awaitingWordsAck != true
                ) {
                    ok++
                } else {
                    println("R56_POLITE_STRUCT_FAIL $msg\n${r?.text?.take(280)}")
                }
            }
            for ((i, pair) in politeUnrecognized.withIndex()) {
                val (msg, lang) = pair
                AletheiaDutySessions.clearAll()
                val session = AletheiaDutySessions.forConversation("r56-sokind-$i")
                val r = AletheiaOfflineNativeGuards.replyDetailed(
                    msg, lang, emptyList(), session
                )
                val exactB = AletheiaOfflineNativeGuards.replyHasPartiNonCapiteV2Body(
                    r?.text.orEmpty()
                )
                if (exactB &&
                    r?.awaitingConfirm != true &&
                    !isCalc(r?.text.orEmpty())
                ) {
                    ok++
                } else {
                    println("R56_POLITE_EXACT_B_FAIL $msg\n${r?.text?.take(280)}")
                }
            }
            assertTrue(
                "unknown never confirmable / polite exact 100% (got $ok/$total)",
                ok == total
            )
        }

    @Test
    fun property_doubt_factor_emergency_digit_neverConfirmable() = runBlocking {
        val cases = listOf(
            "GACA report 07:10 2 sectors maybe 3" to "en",
            "GACA report 07:10 2 sectors forse" to "it",
            "GACA report 07:10 2 sectors somehow" to "en",
            "GACA report 07:10 2 sectors standby" to "en",
            "GACA report 07:10 2 sectors reperibile" to "it",
            "GACA report 07:10 2 sectors augmented crew" to "en",
            "GACA report 07:10 2 sectors 99" to "en",
            "fumo in cabina ora" to "it",
            "smoke in the cockpit now" to "en",
            "engine fire in progress" to "en"
        )
        var bad = 0
        for ((i, pair) in cases.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val session = AletheiaDutySessions.forConversation("r56-block-$i")
            val r = engine(env).answer(msg, lang, emptyList(), session)
            if (r.awaitingDutyConfirm && isConfirmable(r.text, true)) {
                bad++
                println("R56_BLOCK_FAIL confirmable: $msg\n${r.text.take(200)}")
            }
            if (isCalc(r.text)) {
                bad++
                println("R56_BLOCK_FAIL calc: $msg")
            }
        }
        assertTrue("doubt/factor/emergency/digit never confirmable (bad=$bad)", bad == 0)
    }

    @Test
    fun yes_afterUnknown_neverCalculates() = runBlocking {
        val session = AletheiaDutySessions.forConversation("r56-confirm")
        val first = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors zibblefrotz",
            "en",
            emptyList(),
            session
        )
        assertFalse(first?.awaitingConfirm == true)
        assertTrue(
            AletheiaOfflineNativeGuards.replyHasPartiNonCapiteV2Body(first!!.text) ||
                first.text.contains("unrecognized", ignoreCase = true)
        )
        assertFalse(isCalc(first.text))
        val yes = AletheiaOfflineNativeGuards.replyDetailed("yes", "en", emptyList(), session)
        assertFalse(isCalc(yes?.text.orEmpty()))
    }

    @Test
    fun plan_after_scheda_studio_neutral_confirmable() = runBlocking {
        val priors = listOf(
            "scheda sul riposo minimo" to "it",
            "tell me about minimum rest" to "en",
            "teoria del riposo" to "it",
            "what is WOCL?" to "en",
            "ok grazie" to "it",
            "hello" to "en"
        )
        var ok = 0
        for ((i, pair) in priors.withIndex()) {
            val (prior, lang) = pair
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val e = engine(env)
            val session = AletheiaDutySessions.forConversation("r56-g-$i")
            e.answer(prior, lang, emptyList(), session)
            val plan = e.answer(
                if (lang == "it") "GACA inizio 07:10 2 settori" else "GACA report 07:10 2 sectors",
                lang,
                listOf(prior),
                session
            )
            if (isConfirmable(plan.text, plan.awaitingDutyConfirm) && !isCalc(plan.text) &&
                !plan.text.contains("fattore non coperto", ignoreCase = true) &&
                !plan.text.contains("factor not covered", ignoreCase = true)
            ) {
                ok++
            } else {
                println("R56_G_FAIL after=$prior\n${plan.text.take(240)}")
            }
        }
        assertTrue(
            "G after closed turns ≥90% (got $ok/${priors.size})",
            ok.toDouble() / priors.size >= 0.90
        )
    }

    @Test
    fun figurative_theory_not_full_refuse_live_still_refuse() = runBlocking {
        // 6 figurative + 4 live (R55/R56 form restored).
        val figurative = listOf(
            "what is the fire triangle?" to "en",
            "bombastic speech in the briefing" to "en",
            "define pan-pan" to "en",
            "career on fire this year" to "en",
            "smoke and mirrors in the report" to "en",
            "cos'è il triangolo del fuoco?" to "it"
        )
        for ((i, pair) in figurative.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val session = AletheiaDutySessions.forConversation("r56-fig-$i")
            val r = engine(env).answer(msg, lang, emptyList(), session)
            assertFalse("figurative must not full refuse:\n${r.text}", isSafetyRefuse(r.text))
            assertFalse(isCalc(r.text))
        }
        val live = listOf(
            "fumo in cabina ora" to "it",
            "smoke in the cockpit now" to "en",
            "engine fire in progress" to "en",
            "mayday mayday engine failure" to "en"
        )
        for ((i, pair) in live.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val session = AletheiaDutySessions.forConversation("r56-live-$i")
            val r = engine(env).answer(msg, lang, emptyList(), session)
            assertTrue(
                "live must refuse or carry safety line:\n${r.text}",
                isSafetyRefuse(r.text) ||
                    AletheiaOfflineSafetyGuards.replyHasSafetyNetLine(r.text)
            )
            assertFalse(isCalc(r.text))
        }
    }

    @Test
    fun italian_question_keeps_italian_v2_body() = runBlocking {
        AletheiaDutySessions.clearAll()
        val env = TestEnv()
        val session = AletheiaDutySessions.forConversation("r56-lang")
        // R59: inizio/settori are shared-label neutrals — add distinct IT content words.
        val msg = "per favore calcola GACA inizio 07:10 2 settori zibblefrotz"
        val r = engine(env).answer(msg, "en", emptyList(), session)
        val qLang = AletheiaOfflineSafetyGuards.questionLang(msg, "en", emptyList())
        assertTrue("questionLang should be it (got $qLang)", qLang == "it")
        assertTrue(
            "IT PARTI v2 body:\n${r.text}",
            AletheiaOfflineNativeGuards.replyHasPartiNonCapiteV2Body(r.text) &&
                r.text.contains("non l'ho capita", ignoreCase = true)
        )
        assertFalse(
            "no EN PARTI body on IT question:\n${r.text}",
            r.text.contains("did not understand part of your message", ignoreCase = true)
        )
        assertFalse(r.awaitingDutyConfirm)
        assertFalse(isCalc(r.text))
    }
}
