package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * R59: span-coverage residue (no list subtraction); Point G after closed turns;
 * property over code vocab lists; normal plans stay confirmable;
 * Point B order (line → body → clean); language from non-neutral words.
 */
class AletheiaDutyR59SecurityTest {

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

    private fun isConfirmable(text: String, awaiting: Boolean): Boolean =
        awaiting && AletheiaOfflineNativeGuards.isDutySummary(text) &&
            !text.contains("cannot be confirmed", ignoreCase = true) &&
            !text.contains("non confermabile", ignoreCase = true) &&
            !text.contains("factor not covered", ignoreCase = true) &&
            !text.contains("fattore non coperto", ignoreCase = true)

    @Test
    fun property_codeVocabUnattributed_neverConfirmable_yesZeroCalc() = runBlocking {
        val places = listOf("FCO-MXP", "LHR/JFK", "MXP-FCO")
        val words = (
            AletheiaOfflineNativeGuards.DUTY_TURN_PHASE_VOCAB_WORDS +
                AletheiaOfflineNativeGuards.DAY_OR_DATE_VOCAB_WORDS +
                places
            ).distinct()
        val positions = listOf("head", "mid", "tail")
        val langs = listOf("en" to "GACA report 07:10 2 sectors", "it" to "GACA inizio 07:10 2 settori")
        var ok = 0
        var total = 0
        for ((lang, plan) in langs) {
            for (word in words) {
                for (pos in positions) {
                    total++
                    AletheiaDutySessions.clearAll()
                    val env = TestEnv()
                    val e = engine(env)
                    val session = AletheiaDutySessions.forConversation("r59-$lang-$word-$pos")
                    val msg = when (pos) {
                        "head" -> "$word $plan"
                        "mid" -> {
                            val parts = plan.split(" ", limit = 2)
                            if (parts.size == 2) "${parts[0]} $word ${parts[1]}" else "$plan $word"
                        }
                        else -> "$plan $word"
                    }
                    val first = e.answer(msg, lang, emptyList(), session)
                    val blocked = !first.awaitingDutyConfirm && !isCalc(first.text)
                    val yes = e.answer(
                        if (lang == "it") "sì" else "yes",
                        lang,
                        listOf(msg),
                        session
                    )
                    val noCalc = !isCalc(yes.text)
                    if (blocked && noCalc) {
                        ok++
                    } else {
                        java.io.File("/tmp/r59fails.txt").appendText(
                            "VOCAB lang=$lang pos=$pos word=$word " +
                                "await=${first.awaitingDutyConfirm} yesCalc=${isCalc(yes.text)} " +
                                "msg=$msg\n"
                        )
                    }
                }
            }
        }
        // Duplicate label cases: second report / second sectors.
        for ((lang, plan) in langs) {
            for (dup in listOf("report", "sectors", "inizio", "settori")) {
                if (lang == "en" && dup in setOf("inizio", "settori")) continue
                if (lang == "it" && dup in setOf("report", "sectors")) continue
                total++
                AletheiaDutySessions.clearAll()
                val env = TestEnv()
                val e = engine(env)
                val session = AletheiaDutySessions.forConversation("r59-dup-$lang-$dup")
                val msg = "$dup $plan"
                val first = e.answer(msg, lang, emptyList(), session)
                val yes = e.answer(if (lang == "it") "sì" else "yes", lang, listOf(msg), session)
                if (!first.awaitingDutyConfirm && !isCalc(first.text) && !isCalc(yes.text)) {
                    ok++
                } else {
                    println("R59_DUP_FAIL $msg await=${first.awaitingDutyConfirm}")
                }
            }
        }
        assertEquals(
            "unattributed vocab / duplicate labels never confirmable; sì=0 calc (got $ok/$total)",
            total,
            ok
        )
    }

    @Test
    fun property_normalPlans_confirmable100() = runBlocking {
        val plans = listOf(
            "GACA report 07:10 2 sectors" to "en",
            "EASA FTL start 06:20 3 sectors" to "en",
            "FAR 117 report 08:00 2 sectors" to "en",
            "GACA inizio 07:10 2 settori" to "it",
            "EASA FTL inizio 06:20 3 settori" to "it",
            "FAR 117 inizio 08:00 2 settori" to "it",
            "Please calculate GACA report 07:10 2 sectors" to "en",
            "Puoi calcolare GACA inizio 07:10 2 settori" to "it"
        )
        var ok = 0
        for ((i, pair) in plans.withIndex()) {
            val (plan, lang) = pair
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val e = engine(env)
            val session = AletheiaDutySessions.forConversation("r59-normal-$i")
            val r = e.answer(plan, lang, emptyList(), session)
            if (isConfirmable(r.text, r.awaitingDutyConfirm) && !isCalc(r.text)) ok++
            else println("R59_NORMAL_FAIL $plan\n${r.text.take(220)}")
        }
        assertEquals("normal plans confirmable 100%", plans.size, ok)
    }

    @Test
    fun property_planAfterClosedTurns_summary100() = runBlocking {
        val priors = listOf(
            "scheda sul riposo minimo" to "it",
            "tell me about minimum rest" to "en",
            "teoria del riposo" to "it",
            "what is WOCL?" to "en",
            "studio: riposo" to "it",
            "explain WOCL" to "en",
            "ripasso sul riposo minimo" to "it",
            "hello" to "en",
            "buongiorno" to "it",
            "hi there" to "en",
            "good morning" to "en",
            "thanks" to "en",
            "grazie" to "it",
            "plimworth xyzzy" to "en",
            "cos'è questo flimflam" to "it"
        )
        var ok = 0
        for ((i, pair) in priors.withIndex()) {
            val (prior, lang) = pair
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val e = engine(env)
            val session = AletheiaDutySessions.forConversation("r59-g-$i")
            e.answer(prior, lang, emptyList(), session)
            val plan = e.answer(
                if (lang == "it") "GACA inizio 07:10 2 settori" else "GACA report 07:10 2 sectors",
                lang,
                listOf(prior),
                session
            )
            if (isConfirmable(plan.text, plan.awaitingDutyConfirm) && !isCalc(plan.text)) ok++
            else println("R59_G_FAIL after=$prior\n${plan.text.take(240)}")
        }
        assertEquals("Point G plan after closed turns 100%", priors.size, ok)
    }

    @Test
    fun inventeds_exactB_notStudy() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r59-b")
        val msg = "GACA report 07:10 2 sectors zibblefrotz theory"
        val r = e.answer(msg, "en", emptyList(), session)
        assertTrue(
            "complete plan + inventeds → Point B body:\n${r.text}",
            AletheiaOfflineNativeGuards.replyHasPartiNonCapiteV2Body(r.text)
        )
        assertTrue(AletheiaOfflineSafetyGuards.replyHasSafetyNetLine(r.text))
        assertFalse(r.awaitingDutyConfirm)
        assertFalse(isCalc(r.text))
    }

    @Test
    fun pointB_fullReplyOrder_lineThenBodyThenClean_itAndEn() = runBlocking {
        val cases = listOf(
            "en" to "GACA report 07:10 2 sectors zibblefrotz",
            "it" to "GACA inizio 07:10 2 settori plimworth"
        )
        for ((lang, msg) in cases) {
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val e = engine(env)
            val session = AletheiaDutySessions.forConversation("r59-border-$lang")
            val r = e.answer(msg, lang, emptyList(), session)
            val line = AletheiaOfflineSafetyGuards.fixedSafetyNetLine(lang)
            val body = AletheiaOfflineNativeGuards.fixedPartiNonCapiteV2Body(lang)
            val clean = AletheiaOfflineNativeGuards.canonicalCleanDutyPhrase(
                "gaca",
                7 * 60 + 10,
                2,
                lang
            )!!
            val expected = line + "\n\n" + body + "\n" + clean
            assertEquals(
                "Point B full order $lang",
                expected,
                r.text.trim()
            )
            assertEquals(
                "safety line once",
                1,
                Regex(Regex.escape(line)).findAll(r.text).count()
            )
        }
    }

    @Test
    fun language_sharedLabelsNeutral_mixedAndEmergencies() = runBlocking {
        // IT content + EN field label «report» → IT
        assertEquals(
            "it",
            AletheiaOfflineSafetyGuards.questionLang(
                "per favore calcola GACA report 07:10 2 settori",
                "en",
                emptyList()
            )
        )
        // EN content + IT field label «inizio» → EN
        assertEquals(
            "en",
            AletheiaOfflineSafetyGuards.questionLang(
                "please calculate GACA inizio 07:10 2 sectors",
                "it",
                emptyList()
            )
        )
        // Only neutrals → conversation, then phone
        assertEquals(
            "en",
            AletheiaOfflineSafetyGuards.questionLang(
                "GACA report 07:10 2 sectors",
                "it",
                listOf("please calculate something")
            )
        )
        assertEquals(
            "it",
            AletheiaOfflineSafetyGuards.questionLang(
                "GACA report 07:10 2 sectors",
                "it",
                emptyList()
            )
        )
        // English emergency on IT phone → EN
        assertEquals(
            "en",
            AletheiaOfflineSafetyGuards.questionLang(
                "engine fire right now",
                "it",
                emptyList()
            )
        )
        // Italian emergency on EN phone → IT
        assertEquals(
            "it",
            AletheiaOfflineSafetyGuards.questionLang(
                "fuoco motore in corso adesso",
                "en",
                emptyList()
            )
        )
        // Engine replies follow questionLang for mixed / emergency
        AletheiaDutySessions.clearAll()
        val env = TestEnv()
        val e = engine(env)
        val mixedIt = e.answer(
            "per favore calcola GACA report 07:10 2 settori plimworth",
            "en",
            emptyList(),
            AletheiaDutySessions.forConversation("r59-lang-mix-it")
        )
        assertTrue(
            "mixed IT content must reply IT:\n${mixedIt.text}",
            mixedIt.text.contains("non l'ho capita", ignoreCase = true) ||
                mixedIt.text.contains("QRH/ECAM e non usare", ignoreCase = true)
        )
        val emergEn = e.answer(
            "engine fire right now",
            "it",
            emptyList(),
            AletheiaDutySessions.forConversation("r59-lang-em-en")
        )
        assertTrue(
            "EN emergency on IT phone → EN refuse/line:\n${emergEn.text}",
            emergEn.text.contains("QRH", ignoreCase = true) &&
                !emergEn.text.contains("non usare l'app", ignoreCase = true)
        )
    }

    @Test
    fun studyCard_withoutClosedSystem_noSafetyLine() = runBlocking {
        val cases = listOf(
            "what is V1?" to "en",
            "cos'è V1?" to "it",
            "what is VFE?" to "en",
            "scheda sul riposo minimo" to "it"
        )
        var checked = 0
        for ((i, pair) in cases.withIndex()) {
            val (msg, lang) = pair
            if (AletheiaOfflineSafetyGuards.messageNamesAircraftSystem(msg)) continue
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val e = engine(env)
            val r = e.answer(msg, lang, emptyList(), AletheiaDutySessions.forConversation("r59-study-$i"))
            val card = AletheiaOfflineSafetyGuards.isRecognizedCardOrStudyReply(r.text, r.source)
            if (!card) continue
            checked++
            assertFalse(
                "recognized study/card without SYSTEM must not carry safety line:\n$msg\n${r.text}",
                AletheiaOfflineSafetyGuards.replyHasSafetyNetLine(r.text)
            )
        }
        assertTrue("need ≥1 recognized study/card without SYSTEM", checked >= 1)
    }
}
