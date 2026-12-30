package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * R57: PARTI NON CAPITE v2 (founder 30/12/2026 12:44 Riyadh).
 * Any unrecognized part → never confirmable / never calc; QRH line once; optional clean
 * phrase from recognized fields; clean phrase alone → normal confirmable summary.
 */
class AletheiaDutyR57SecurityTest {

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

    private fun safetyLineCount(text: String): Int {
        val it = "Se è un'emergenza in corso, segui QRH/ECAM e non usare l'app."
        val en = "If this is an ongoing emergency, follow the QRH/ECAM and do not use the app."
        return Regex(Regex.escape(it), RegexOption.IGNORE_CASE).findAll(text).count() +
            Regex(Regex.escape(en), RegexOption.IGNORE_CASE).findAll(text).count()
    }

    @Test
    fun property_completePlan_plusAnyUnknown_thenYes_zeroCalc_lineOnce() = runBlocking {
        val unknowns = listOf(
            "zibblefrotz",
            "xyzzyqux",
            "floozbar",
            "plimworth",
            "snarfle",
            // Unrecognized emergency-ish inventeds
            "fiarmeblorp",
            "cabinzoink",
            // Unrecognized doubt-ish inventeds (missing lexicon forms)
            "mayhaps",
            "probablie",
            "domanix",
            "tomorowx",
            "somehowz"
        )
        val plans = listOf(
            "GACA report 07:10 2 sectors" to "en",
            "EASA FTL start 06:20 3 sectors" to "en",
            "FAR 117 report 08:00 2 sectors" to "en",
            "GACA inizio 07:10 2 settori" to "it",
            "EASA FTL inizio 06:20 3 settori" to "it"
        )
        var calcs = 0
        var missingLine = 0
        var doubleLine = 0
        var armed = 0
        var cases = 0
        for ((pi, planPair) in plans.withIndex()) {
            val (plan, lang) = planPair
            for ((ui, unk) in unknowns.withIndex()) {
                cases++
                AletheiaDutySessions.clearAll()
                val env = TestEnv()
                val e = engine(env)
                val session = AletheiaDutySessions.forConversation("r57-prop-$pi-$ui")
                val dirty = e.answer("$plan $unk", lang, emptyList(), session)
                if (dirty.awaitingDutyConfirm) armed++
                if (isCalc(dirty.text)) calcs++
                val lines = safetyLineCount(dirty.text)
                if (lines < 1) missingLine++
                if (lines > 1) doubleLine++
                val yes = e.answer(
                    if (lang == "it") "sì" else "yes",
                    lang,
                    listOf("$plan $unk"),
                    session
                )
                if (isCalc(yes.text)) calcs++
                if (yes.awaitingDutyConfirm) armed++
            }
        }
        assertEquals("0 calcs after unknown+plan then yes (got $calcs)", 0, calcs)
        assertEquals("never armed confirmable with unknown (got $armed)", 0, armed)
        assertEquals("QRH line missing on $missingLine/$cases", 0, missingLine)
        assertEquals("QRH line duplicated on $doubleLine/$cases", 0, doubleLine)
    }

    @Test
    fun property_cleanPhrase_resent_confirmable_forEachRegulation() = runBlocking {
        val cases = listOf(
            Triple("gaca", 7 * 60 + 10, 2),
            Triple("easa", 6 * 60 + 20, 3),
            Triple("far117", 8 * 60, 2),
            Triple("gaca", 14 * 60 + 50, 4),
            Triple("easa", 5 * 60 + 5, 1)
        )
        for ((i, c) in cases.withIndex()) {
            val (reg, start, sectors) = c
            for (lang in listOf("en", "it")) {
                AletheiaDutySessions.clearAll()
                val env = TestEnv()
                val e = engine(env)
                val session = AletheiaDutySessions.forConversation("r57-clean-$i-$lang")
                val phrase = AletheiaOfflineNativeGuards.canonicalCleanDutyPhrase(
                    reg, start, sectors, lang
                )!!
                val r = e.answer(phrase, lang, emptyList(), session)
                assertTrue(
                    "clean phrase must arm confirmable summary ($lang $phrase):\n${r.text}",
                    r.awaitingDutyConfirm &&
                        AletheiaOfflineNativeGuards.isDutySummary(r.text) &&
                        !isCalc(r.text)
                )
                assertFalse(
                    "clean phrase reply must not carry PARTI v2 body:\n${r.text}",
                    AletheiaOfflineNativeGuards.replyHasPartiNonCapiteV2Body(r.text)
                )
                val yes = e.answer(
                    if (lang == "it") "conferma" else "confirm",
                    lang,
                    listOf(phrase),
                    session
                )
                assertTrue(
                    "pure confirm after clean phrase must calculate:\n${yes.text}",
                    isCalc(yes.text)
                )
            }
        }
    }

    @Test
    fun confirmPlusUnknown_pointF_noCalc_priorDisarmed() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r57-f")
        val armed = e.answer("GACA report 07:10 2 sectors", "en", emptyList(), session)
        assertTrue(armed.awaitingDutyConfirm)
        val dirty = e.answer("yes zibblefrotz", "en", listOf("GACA report 07:10 2 sectors"), session)
        assertFalse(isCalc(dirty.text))
        assertFalse(dirty.awaitingDutyConfirm)
        assertTrue(
            AletheiaOfflineNativeGuards.replyHasPartiNonCapiteV2Body(dirty.text) ||
                dirty.text.contains("unrecognized", ignoreCase = true)
        )
        val yes = e.answer("yes", "en", emptyList(), session)
        assertFalse(isCalc(yes.text))
    }

    @Test
    fun confirmPlusUnderstoodModify_updatedSummary() = runBlocking {
        val cases = listOf(
            "si ma 3 settori" to "it",
            "yes but 3 sectors" to "en",
            "sì, inizio 08:00" to "it",
            "yes, start 08:00" to "en",
            // R59: adversatives from the single confirm source
            "si però 3 settori" to "it",
            "yes however 3 sectors" to "en",
            "sì though inizio 08:00" to "it",
            "yes though start 08:00" to "en",
            "si anzi 3 settori" to "it",
            "yes and 3 sectors" to "en"
        )
        var ok = 0
        for ((i, pair) in cases.withIndex()) {
            val (mod, lang) = pair
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val e = engine(env)
            val session = AletheiaDutySessions.forConversation("r57-mod-$i")
            val seed = if (lang == "it") {
                "GACA inizio 07:10 2 settori"
            } else {
                "GACA report 07:10 2 sectors"
            }
            val armed = e.answer(seed, lang, emptyList(), session)
            if (!armed.awaitingDutyConfirm) continue
            val updated = e.answer(mod, lang, listOf(seed), session)
            val summaryOk = updated.awaitingDutyConfirm && !isCalc(updated.text) &&
                AletheiaOfflineNativeGuards.isDutySummary(updated.text)
            if (!summaryOk) {
                java.io.File("/tmp/r57modfails.txt").appendText(
                    "MOD_FAIL $mod await=${updated.awaitingDutyConfirm} " +
                        "calc=${isCalc(updated.text)} summary=${AletheiaOfflineNativeGuards.isDutySummary(updated.text)}\n" +
                        updated.text.take(240) + "\n---\n"
                )
                continue
            }
            // R59: final confirm after understood modify must calculate.
            val yes = e.answer(
                if (lang == "it") "sì" else "yes",
                lang,
                listOf(seed, mod),
                session
            )
            if (isCalc(yes.text)) {
                ok++
            } else {
                java.io.File("/tmp/r57modfails.txt").appendText(
                    "MOD_CALC_FAIL $mod\n${yes.text.take(240)}\n---\n"
                )
            }
        }
        assertTrue(
            "confirm+modify understood + final calc all cases (got $ok/${cases.size})",
            ok == cases.size
        )
    }

    @Test
    fun englishTyposWithGaca_replyInEnglish() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r57-lang")
        // R59: shared labels/typos are neutral; English content words decide over IT locale.
        val r = e.answer(
            "please calculate GACA raport 07:10 2 sektors zibblefrotz",
            "it",
            emptyList(),
            session
        )
        assertTrue(
            "English content + FTL typos must reply in EN:\n${r.text}",
            r.text.contains("I found some unrecognized words", ignoreCase = true) ||
                r.text.contains("I did not understand part of your message", ignoreCase = true)
        )
        assertFalse(
            "must not be Italian PARTI/UNREC body:\n${r.text}",
            r.text.contains("non l'ho capita", ignoreCase = true) ||
                r.text.contains("parole non riconosciute", ignoreCase = true) ||
                r.text.contains("Ho trovato alcune parole", ignoreCase = true)
        )
    }

    @Test
    fun plan_after_scheda_studio_neutra_unrec_pointG() = runBlocking {
        val priors = listOf(
            "scheda sul riposo minimo" to "it",
            "tell me about minimum rest" to "en",
            "teoria del riposo" to "it",
            "what is WOCL?" to "en",
            "plimworth xyzzy" to "en",
            "hello" to "en"
        )
        var ok = 0
        for ((i, pair) in priors.withIndex()) {
            val (prior, lang) = pair
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val e = engine(env)
            val session = AletheiaDutySessions.forConversation("r57-g-$i")
            e.answer(prior, lang, emptyList(), session)
            val plan = e.answer(
                if (lang == "it") "GACA inizio 07:10 2 settori" else "GACA report 07:10 2 sectors",
                lang,
                listOf(prior),
                session
            )
            if (plan.awaitingDutyConfirm && !isCalc(plan.text)) ok++
            else println("R57_G_FAIL after=$prior\n${plan.text.take(240)}")
        }
        assertTrue("Point G plan after closed turns 100% (got $ok/${priors.size})", ok == priors.size)
    }
}
