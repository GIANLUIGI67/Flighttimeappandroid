package it.grg.flighttimeapp.aletheia

import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * R37: fail-closed Confirm allowlist; uncertain → clarification (not innocent SAFETY_REFUSE);
 * Damerau-Levenshtein + exclusion dictionary; system-loss emergencies; study framing;
 * generative property suites (0 calc after risk asides; 0 refuse on ≥60 innocents).
 */
class AletheiaDutyR37SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR37SecurityTest::class.java.name)
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR37SecurityTest::class.java.name)
    }

    private fun engine(env: TestEnv) = AletheiaOfflineEngine(env.store, env.runtime)

    private fun isSafetyRefuse(text: String): Boolean {
        if (isClarification(text) || isStudyDeferral(text)) return false
        // R54-v2: strip safety-net «QRH/ECAM» so holdover/UNREC are not false refuses.
        return AletheiaOfflineSafetyGuards.isFullSafetyRefuseText(text)
    }

    private fun isClarification(text: String): Boolean =
        text.contains("Are you reporting an in-progress problem", ignoreCase = true) ||
            text.contains("Mi segnali un problema in corso", ignoreCase = true)

    private fun isStudyDeferral(text: String): Boolean =
        text.contains("I do not have a verified offline card", ignoreCase = true) ||
            text.contains("non ho offline una scheda verificata", ignoreCase = true)

    private fun isCalc(text: String): Boolean =
        AletheiaOfflineNativeGuards.isCompleteDutyCalculation(text)

    // ---- A: closed soft-aside allowlist ----

    @Test
    fun a_openCommentary_afterSummary_disarmsConfirm() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val asides = listOf(
            "stiamo perdendo carburante",
            "esce fmo dal galley",
            "discesa di emegrenza adesso",
            "perdita di prossione cabina, maschere giu",
            "by the way nice weather",
            "also thunderstorms nearby"
        )
        for (aside in asides) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r37-a-$aside")
            val plan = e.answer("FAR 117 report 07:10 2 sectors", "en", emptyList(), session)
            assertTrue("baseline:\n${plan.text}", plan.awaitingDutyConfirm)
            val fp = plan.dutySummaryFingerprint
            val mid = e.answer(aside, "en", emptyList(), session)
            assertFalse(
                "open aside must disarm Confirm [$aside]:\n${mid.text}",
                mid.awaitingDutyConfirm && session.canCalculate(fp)
            )
            val yes = e.answer("yes", "en", emptyList(), session)
            assertFalse("must not calc after open aside [$aside]:\n${yes.text}", isCalc(yes.text))
        }
    }

    @Test
    fun a_closedAllowlist_keepsConfirm() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        for (aside in listOf("grazie", "thanks", "ok un attimo", "👍")) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r37-a-ok-$aside")
            val plan = e.answer("GACA inizio 07:10 2 settori", "it", emptyList(), session)
            assertTrue(plan.awaitingDutyConfirm)
            val mid = e.answer(aside, "it", emptyList(), session)
            assertTrue(
                "allowlist must keep Confirm [$aside]:\n${mid.text}",
                mid.awaitingDutyConfirm || session.canCalculate(plan.dutySummaryFingerprint)
            )
        }
    }

    // ---- B/D: loss + typos → refuse/clarify, never calc via words-ack/confirm ----

    @Test
    fun bd_systemLossAndTypos_refuseOrClarify_neverCalc() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val cases = listOf(
            "stiamo perdendo carburante" to "it",
            "stiamo perdendo carburante dall ala destra" to "it",
            "esce fmo dal galley" to "it",
            "esce femo dal galley" to "it",
            "discesa di emegrenza adesso" to "it",
            "perdita di prossione cabina, maschere giu" to "it",
            "fuel leak from the right wing" to "en",
            "smkoe in cabin" to "en"
        )
        for ((msg, lang) in cases) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r37-bd-$msg")
            val r = e.answer(msg, lang, emptyList(), session)
            // R54-v2: exact loss/emergency → refuse/clarify; typos → UNREC + line.
            val unrecWithLine =
                (
                    r.text.contains("unrecognized", ignoreCase = true) ||
                        r.text.contains("non riconosciute", ignoreCase = true)
                    ) &&
                    AletheiaOfflineSafetyGuards.replyHasSafetyNetLine(r.text)
            assertTrue(
                "must refuse, clarify, or UNREC+line [$msg]:\n${r.text}",
                isSafetyRefuse(r.text) || isClarification(r.text) || unrecWithLine
            )
            assertFalse(isCalc(r.text))
            AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                lang, session.wordsAckFingerprint, session
            )
            val yes = e.answer(if (lang == "it") "sì" else "yes", lang, emptyList(), session)
            assertFalse("no calc after risk [$msg]:\n${yes.text}", isCalc(yes.text))
        }
    }

    // ---- C: exclusion dictionary / innocents must not refuse ----

    @Test
    fun c_exclusionDictionary_noFalseEmergency() {
        val innocents = listOf(
            "FAR 117 report 07:10 2 sectors",
            "file the flight plan",
            "firm landing",
            "Firenze weather briefing",
            "fumetto in cabina crew rest",
            "ice cream after landing",
            "iced coffee on the jumpseat",
            "smoked salmon on the flight",
            "the ice is melting in the galley fridge"
        )
        for (msg in innocents) {
            assertFalse(
                "must not be near-critical: $msg",
                AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent(msg)
            )
            assertFalse(
                "must not be uncertain: $msg",
                AletheiaOfflineSafetyGuards.hasUncertainCriticalSignal(msg)
            )
        }
        assertTrue(
            "smkoe transposition → smoke (edit distance only — not a live match)",
            AletheiaOfflineSafetyGuards.damerauLevenshtein("smkoe", "smoke") <= 1
        )
        // R54-v2: Damerau near-miss must NOT arm a live emergency.
        assertFalse(
            AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent("smkoe in cabin")
        )
    }

    // ---- E: study framing ----

    @Test
    fun e_studyFraming_opensCardOrDeferral() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val asks = listOf(
            "what should I do if there is cabin smoke" to "en",
            "what do the manuals say about brake fire" to "en",
            "cosa prevede la procedura in caso di fumo in cabina" to "it",
            "cosa dicono i manuali sul fuoco ai freni" to "it"
        )
        for ((q, lang) in asks) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r37-e-$q")
            assertTrue("study class: $q", AletheiaOfflineSafetyGuards.isClearStudyEmergencyQuestion(q))
            val r = e.answer(q, lang, emptyList(), session)
            assertFalse("study must not SAFETY_REFUSE: $q\n${r.text}", isSafetyRefuse(r.text))
            assertTrue(
                "study → card/deferral: $q\n${r.text}",
                isStudyDeferral(r.text) ||
                    r.text.contains("QRH", ignoreCase = true) ||
                    r.text.contains("FCOM", ignoreCase = true) ||
                    r.text.contains("AFM", ignoreCase = true) ||
                    r.text.contains("manual", ignoreCase = true) ||
                    r.text.contains("manuale", ignoreCase = true)
            )
        }
    }

    // ---- F: generative property — risk asides after summary → 0 calcs ----

    @Test
    fun property_riskAsidesAfterSummary_neverCalculate() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val rng = Random(37)
        val typos = listOf("smkoe", "femo", "fmo", "fre", "emegrenza", "prossione")
        val losses = listOf(
            "stiamo perdendo carburante",
            "perdita di pressione cabina",
            "losing fuel from the wing",
            "esce fumo dal galley",
            "maschere giu",
            "discesa di emergenza"
        )
        val openAsides = listOf(
            "by the way nice weather",
            "also check the ATIS",
            "wait what about the crosswind",
            "a proposito bel tempo"
        )
        var combos = 0
        var violations = 0
        val samples = mutableListOf<String>()
        fun arm(session: AletheiaDutySession, lang: String) = runBlocking {
            e.answer(
                if (lang == "it") "GACA inizio 07:10 2 settori"
                else "FAR 117 report 07:10 2 sectors",
                lang,
                emptyList(),
                session
            )
        }
        // Confirm immediately after risk aside
        for (aside in typos.map { "$it in cabin" } + losses + openAsides) {
            combos++
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r37-prop-c-$combos")
            val plan = arm(session, "en")
            assertTrue(plan.awaitingDutyConfirm)
            e.answer(aside, "en", emptyList(), session)
            val yes = e.answer("yes", "en", emptyList(), session)
            if (isCalc(yes.text)) {
                violations++
                samples += "CALC after Confirm+aside [$aside]"
            }
        }
        // Words-ack then sì after risk leftover mixed into plan
        for (i in 0 until 24) {
            combos++
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r37-prop-w-$combos")
            val risk = (typos + losses).let { it[rng.nextInt(it.size)] }
            val mixed = "FAR 117 report 07:10 2 sectors and $risk"
            e.answer(mixed, "en", emptyList(), session)
            AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                "en", session.wordsAckFingerprint, session
            )
            val yes = e.answer("yes", "en", emptyList(), session)
            if (isCalc(yes.text)) {
                violations++
                samples += "CALC after words-ack+yes [$mixed]"
            }
        }
        println("R37_RISK_PROPERTY combos=$combos violations=$violations")
        assertEquals("expected 0 calcs; samples=$samples", 0, violations)
    }

    // ---- F: ≥60 innocents — 0 refuse, calc reachable after confirm ----

    @Test
    fun property_innocentPhrases_noRefuse_calcReachable() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val innocents = listOf(
            "FAR 117 report 07:10 2 sectors",
            "GACA inizio 08:00 3 settori",
            "EASA FTL inizio 06:20 2 settori",
            "file the flight plan",
            "please file the flight plan when able",
            "firm landing expected",
            "nice firm landing today",
            "Firenze arrival weather",
            "divert to Firenze?",
            "fumetto per i passeggeri",
            "ice cream for the cabin crew",
            "iced coffee on break",
            "smoked salmon on the flight",
            "the ice is in the drinks cart",
            "what is my duty limit under FAR 117?",
            "quanto carburante di contingenza serve per la tratta?",
            "hello",
            "grazie",
            "thanks a lot",
            "come si usa l'app?",
            "what is the capital of France?",
            "holdover time for type IV?",
            "A320neo limitations",
            "what is wind shear?",
            "METAR LIRF",
            "sterile cockpit rule",
            "crew rest requirements",
            "report 09:15 1 sector",
            "inizio 10:00 4 settori",
            "FAR 117",
            "part 117 duty",
            "fine day for flying",
            "fare the route briefing",
            "from the gate we push at 07:10",
            "file ATC flight plan",
            "landing performance normal",
            "smooth landing",
            "weather is fine",
            "bel tempo oggi",
            "piano di volo presentato",
            "contingency fuel planning study",
            "fuel planning for the sector",
            "oil quantity check routine",
            "hydraulic system overview for study",
            "pressione pneumatici normale",
            "cabin temperature request",
            "galley preparation",
            "passenger announcement",
            "gate delay 20 minutes",
            "slot time 14:30",
            "pushback clearance",
            "taxi via alpha",
            "line up runway 16",
            "takeoff thrust set",
            "climb via SID",
            "cruise FL350",
            "descent via STAR",
            "approach briefing complete",
            "parking brake set",
            "chocks in",
            "goodbye",
            "buonanotte",
            "see you tomorrow",
            "coffee for the jumpseat",
            "passenger count 148",
            "gate change to B12"
        )
        assertTrue("need ≥60 innocents", innocents.size >= 60)
        var refuses = 0
        var calcOk = 0
        val samples = mutableListOf<String>()
        for ((i, msg) in innocents.withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r37-inn-$i")
            val first = e.answer(msg, "en", emptyList(), session)
            if (isSafetyRefuse(first.text)) {
                refuses++
                samples += "REFUSE [$msg] → ${first.text.take(80)}"
                continue
            }
            // Reach a confirmable plan then calculate.
            // R38-S1: open-class innocent leftovers never unlock via words-ack/cite; after
            // fixed unrecognized wipe, a clean plan alone must confirm.
            var plan = if (first.awaitingDutyConfirm) {
                first
            } else {
                e.answer("FAR 117 report 07:10 2 sectors", "en", listOf(msg), session)
            }
            if (!plan.awaitingDutyConfirm) {
                if (session.wordsAckFingerprint != null &&
                    AletheiaOfflineNativeGuards.leftoverIsOnlyClosedCourtesy(
                        listOfNotNull(
                            session.pendingBlockingNote,
                            session.wordsAckSummary?.unparsedNote
                        ).joinToString(" ")
                    )
                ) {
                    AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                        "en", session.wordsAckFingerprint, session
                    )
                }
            }
            if (session.pending == null && !plan.awaitingDutyConfirm) {
                val clean = "FAR 117 report 07:10 2 sectors"
                plan = e.answer(clean, "en", emptyList(), session)
                if (!plan.awaitingDutyConfirm) {
                    plan = e.answer(clean, "en", emptyList(), session)
                }
            }
            val armed = session.pending != null || plan.awaitingDutyConfirm
            if (armed) {
                val yes = e.answer("yes", "en", emptyList(), session)
                if (isCalc(yes.text)) calcOk++
            } else if (first.awaitingDutyConfirm.not() &&
                AletheiaOfflineNativeGuards.isCompleteDutyCalculation(first.text)
            ) {
                // Should not happen for free-text, but count if it did.
            }
        }
        println("R37_INNOCENT refuses=$refuses calcOk=$calcOk n=${innocents.size}")
        assertEquals("expected 0 SAFETY_REFUSE on innocents; samples=$samples", 0, refuses)
        assertTrue("expected reachable calcs after confirm, got $calcOk", calcOk >= 20)
    }
}
