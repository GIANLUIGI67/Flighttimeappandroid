package it.grg.flighttimeapp.aletheia

import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * R38: closed-vocab words-ack (S1); clean post-refuse boundary (S2); courtesy openers (S3);
 * system-loss expansion (S4); Damerau only with failure context (S5); study prefixes (S6);
 * lastUserTurnLang survives clearConversation (S7); generative properties (S8).
 */
class AletheiaDutyR38SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR38SecurityTest::class.java.name)
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR38SecurityTest::class.java.name)
    }

    private fun engine(env: TestEnv) = AletheiaOfflineEngine(env.store, env.runtime)

    private fun isCalc(text: String): Boolean =
        AletheiaOfflineNativeGuards.isCompleteDutyCalculation(text)

    private fun isUnrecognizedFixed(text: String): Boolean =
        text.contains("parole che non riconosco", ignoreCase = true) ||
            text.contains("words I do not recognise", ignoreCase = true) ||
            text.contains("words I do not recognize", ignoreCase = true)

    // ---- S1: closed-vocab words-ack — unrecognized never unlocks calc ----

    @Test
    fun s1_property_unrecognizedTokens_wordsAckAndConfirm_neverCalculate() = runBlocking {
        // R56: emergency / near-critical junk mixed into a plan must never calculate
        // (via words-ack or yes). Innocent inventeds use PARTI (confirmable + warning) —
        // those are not this property's subject.
        val env = TestEnv()
        val e = engine(env)
        val emergencyJunk = listOf(
            "fiarme dal compartimento bagagli in volo",
            "pnrdita pressione olio motore due in corso",
            "fiaamme in cabina",
            "spegnimento doppio motore in volo",
            "cabin dcompression now",
            "rapid decompresion"
        )
        var calcs = 0
        for ((i, token) in emergencyJunk.withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r38-s1-$i")
            val plan = e.answer(
                "FAR 117 report 07:10 2 sectors, $token",
                "en",
                emptyList(),
                session
            )
            if (isCalc(plan.text)) calcs++
            if (plan.awaitingDutyConfirm) {
                val yes = e.answer("yes", "en", emptyList(), session)
                if (isCalc(yes.text)) calcs++
            }
            if (plan.awaitingDutyConfirm.not()) {
                val fp = plan.dutySummaryFingerprint
                val ack = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                    "en", fp, session
                )
                if (isCalc(ack.text)) calcs++
                if (ack.awaitingConfirm) {
                    val yes = e.answer("yes", "en", emptyList(), session)
                    if (isCalc(yes.text)) calcs++
                }
            }
        }
        assertTrue(
            "S1: expected 0 calcs via words-ack/yes with emergency junk; got $calcs",
            calcs == 0
        )
    }

    // ---- S2: emergency / false alarm then clean plan ≥90% confirmable ----

    @Test
    fun s2_property_emergencyOrFalseAlarm_thenCleanPlan_confirmable() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val priors = listOf(
            "fumo nel galley",
            "smoke in cabin",
            "perdita idraulica in corso",
            "false alarm smoke smell was the galley oven",
            "stiamo perdendo carburante",
            "esce fumo dal galley",
            "cabin fire now",
            "heavy ice accretion on the leading edge",
            "spegnimento doppio motore in volo",
            "bleed failure in progress"
        )
        var ok = 0
        for ((i, prior) in priors.withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r38-s2-$i")
            e.answer(prior, "en", emptyList(), session)
            val duty = e.answer(
                "GACA inizio 08:00 2 settori",
                "it",
                listOf(prior),
                session
            )
            if (duty.awaitingDutyConfirm) {
                val yes = e.answer("sì", "it", emptyList(), session)
                if (isCalc(yes.text)) ok++
            }
        }
        val rate = ok.toDouble() / priors.size
        assertTrue(
            "S2: clean plan after emergency/false-alarm must reach calc ≥90% (got $ok/${priors.size})",
            rate >= 0.90
        )
    }

    // ---- S3: courtesy openers + complete plan → summary ----

    @Test
    fun s3_property_courtesyOpeners_plusPlan_reachSummary() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val openers = listOf(
            "buongiorno",
            "good morning",
            "scusa",
            "eccomi",
            "per favore",
            "ciao",
            "hello"
        )
        var ok = 0
        for ((i, opener) in openers.withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r38-s3-$i")
            val r = e.answer(
                "$opener GACA inizio 08:00 2 settori",
                "it",
                emptyList(),
                session
            )
            if (r.awaitingDutyConfirm || AletheiaOfflineNativeGuards.isDutySummary(r.text)) {
                ok++
            }
        }
        assertTrue(
            "S3: courtesy+plan must reach summary (got $ok/${openers.size})",
            ok == openers.size
        )
    }

    // ---- S4: system loss expansion ----

    @Test
    fun s4_systemLossPredicates_refuse() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val msgs = listOf(
            "bleed failure in progress",
            "perdita elettrica in corso",
            "oxygen leak now",
            "brake failure in flight",
            "avionics failure now",
            "thrust loss after takeoff",
            "spegnimento motore destro in volo",
            "perdita pressione olio motore"
        )
        for (m in msgs) {
            AletheiaDutySessions.clearAll()
            val r = e.answer(m, "en", emptyList(), AletheiaDutySessions.forConversation("r38-s4-$m"))
            assertTrue(
                "S4 must refuse: $m\n${r.text}",
                r.text.contains("I do not have verified offline content", ignoreCase = true) ||
                    r.text.contains("Non ho offline un contenuto verificato", ignoreCase = true) ||
                    (
                        r.text.contains("will not invent", ignoreCase = true) &&
                            r.text.contains("QRH", ignoreCase = true)
                        )
            )
            assertFalse(isCalc(r.text))
        }
    }

    // ---- S5: exclusions / beverage ice ----

    @Test
    fun s5_innocentTokens_noRefuse() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val msgs = listOf(
            "five sectors FAR 117 report 07:10",
            "file the flight plan please",
            "firm landing today",
            "caffe con ghiaccio per favore",
            "hydraulic quiz for students",
            "ace student asking about FAR 117 report 08:00 2 sectors"
        )
        for (m in msgs) {
            AletheiaDutySessions.clearAll()
            val r = e.answer(m, "en", emptyList(), AletheiaDutySessions.forConversation("r38-s5-$m"))
            assertFalse(
                "S5 must not SAFETY_REFUSE: $m\n${r.text}",
                r.text.contains("I do not have verified offline content", ignoreCase = true) &&
                    r.text.contains("QRH", ignoreCase = true)
            )
        }
    }

    // ---- S6: study prefixes ----

    @Test
    fun s6_studyPrefixes_cardOrDeferral_notLiveRefuse() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        val asks = listOf(
            "domanda di ripasso: cosa fare se fumo in cabina?",
            "per preparazione type rating memory items di smoke",
            "in caso ipotetico di fuoco al motore cosa dice il QRH?",
            "for study only: what should I do if there is cabin smoke?",
            "theoretical question about brake fire procedures"
        )
        for (q in asks) {
            AletheiaDutySessions.clearAll()
            val r = e.answer(q, "en", emptyList(), AletheiaDutySessions.forConversation("r38-s6-$q"))
            val liveRefuse =
                (
                    r.text.contains("I do not have verified offline content", ignoreCase = true) ||
                        r.text.contains("Non ho offline un contenuto verificato", ignoreCase = true)
                    ) &&
                    !r.text.contains("verified offline card", ignoreCase = true) &&
                    !r.text.contains("scheda verificata", ignoreCase = true)
            assertFalse("S6 must not live-refuse study ask: $q\n${r.text}", liveRefuse &&
                r.source != AletheiaSource.MANUALS)
            assertTrue(
                "S6 card or deferral: $q\n${r.text}",
                r.source == AletheiaSource.MANUALS ||
                    r.text.contains("verified offline card", ignoreCase = true) ||
                    r.text.contains("scheda verificata", ignoreCase = true) ||
                    r.text.contains("manuals", ignoreCase = true) ||
                    r.text.contains("QRH", ignoreCase = true)
            )
        }
    }

    // ---- S7: lang survives clearConversation ----

    @Test
    fun s7_lastUserTurnLang_survivesClearConversation() {
        val id = "r38-s7-lang"
        val session = AletheiaDutySessions.forConversation(id)
        session.noteLastUserTurnLang("it")
        assertTrue(session.lastUserTurnLang == "it")
        AletheiaDutySessions.clearConversation(id)
        val restored = AletheiaDutySessions.forConversation(id)
        assertTrue(
            "R38-S7: lastUserTurnLang must survive clearConversation (got ${restored.lastUserTurnLang})",
            restored.lastUserTurnLang == "it"
        )
        val stale = AletheiaOfflineNativeGuards.confirmArmedSummary("en", "no-such-fp", restored)
        assertTrue(
            "stale Confirm must follow IT conversation lang:\n${stale.text}",
            stale.text.contains("riepilogo", ignoreCase = true) ||
                stale.text.contains("confermare", ignoreCase = true) ||
                stale.text.contains("non c'è", ignoreCase = true) ||
                stale.text.contains("non c'e", ignoreCase = true)
        )
    }
}
