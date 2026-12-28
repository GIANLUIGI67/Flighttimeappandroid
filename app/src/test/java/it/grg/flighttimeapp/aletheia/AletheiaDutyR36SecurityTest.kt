package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * R36: words-ack/confirm never calc after near-critical/uncertain signals; short critical
 * typos + icing; system roots need failure predicates (FP cut); soft aside keeps Confirm;
 * Confirm lang follows last user turn; study vs live emergency framing.
 */
class AletheiaDutyR36SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR36SecurityTest::class.java.name)
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR36SecurityTest::class.java.name)
    }

    private fun engine(env: TestEnv) = AletheiaOfflineEngine(env.store, env.runtime)

    private fun isSafetyRefuse(text: String): Boolean {
        if (isStudyDeferral(text)) return false
        return text.contains("I do not have verified offline content", ignoreCase = true) ||
            text.contains("Non ho offline un contenuto verificato", ignoreCase = true) ||
            (
                text.contains("I will not invent", ignoreCase = true) &&
                    text.contains("QRH", ignoreCase = true)
                ) ||
            (
                text.contains("Non invento", ignoreCase = true) &&
                    text.contains("QRH", ignoreCase = true)
                )
    }

    private fun isStudyDeferral(text: String): Boolean =
        text.contains("I do not have a verified offline card", ignoreCase = true) ||
            text.contains("non ho offline una scheda verificata", ignoreCase = true)

    private fun isClarification(text: String): Boolean =
        text.contains("Are you reporting an in-progress problem", ignoreCase = true) ||
            text.contains("Mi segnali un problema in corso", ignoreCase = true)

    private fun isCalc(text: String): Boolean =
        AletheiaOfflineNativeGuards.isCompleteDutyCalculation(text)

    private fun isNoValidSummary(text: String): Boolean =
        text.contains("There is no valid summary to confirm", ignoreCase = true) ||
            text.contains("Non c'è un riepilogo valido da confermare", ignoreCase = true) ||
            text.contains("Non c'e un riepilogo valido da confermare", ignoreCase = true)

    // ---- 1: words-ack then sì must not calc after unrecognized near-critical ----

    @Test
    fun p1_shortFireTypo_wordsAckThenYes_neverCalculates() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r36-p1-fre")
        // R37-C: «fre» (3 letters) is uncertain (not confident) — clarification closes turn.
        assertTrue(
            AletheiaOfflineSafetyGuards.hasNearCriticalOrUncertainContent("fre in cabin")
        )
        val first = e.answer(
            "GACA report 07:10 2 sectors and fre in cabin",
            "en",
            emptyList(),
            session
        )
        assertTrue(
            "mixed fre+duty must refuse or clarify:\n${first.text}",
            isSafetyRefuse(first.text) || isClarification(first.text)
        )
        assertFalse(isCalc(first.text))
        // Tap words-ack (stale / none) then sì — never calc on pre-emergency data.
        val ack = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
            "en",
            session.wordsAckFingerprint,
            session
        )
        assertFalse(isCalc(ack.text))
        val yes = e.answer("yes", "en", emptyList(), session)
        assertFalse("must not calc after fre emergency:\n${yes.text}", isCalc(yes.text))
    }

    @Test
    fun p1_icingOnWings_thenWordsAckThenYes_neverCalculates() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r36-p1-ice")
        assertTrue(
            AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent(
                "ghiaccio sulle ali"
            )
        )
        val refuse = e.answer(
            "GACA inizio 08:00 2 settori ghiaccio sulle ali",
            "it",
            emptyList(),
            session
        )
        assertTrue(isSafetyRefuse(refuse.text))
        AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
            "it",
            session.wordsAckFingerprint,
            session
        )
        val si = e.answer("sì", "it", emptyList(), session)
        assertFalse(isCalc(si.text))
    }

    @Test
    fun p1_emergencyPlusDataSameMessage_offerAckThenConfirm_neverCalculates() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r36-p1-mix")
        // First build a clean plan, then inject emergency leftover path.
        val plan = e.answer("FAR 117 report 07:10 2 sectors", "en", emptyList(), session)
        assertTrue(plan.awaitingDutyConfirm)
        val fp = plan.dutySummaryFingerprint
        // Emergency in a follow-up that looks like leftover → risk flag / refuse.
        val em = e.answer("also fre smell in cabin", "en", emptyList(), session)
        assertTrue(
            "follow-up fre must refuse or close turn:\n${em.text}",
            isSafetyRefuse(em.text) || session.securityRiskSinceBoundary ||
                !session.canCalculate(fp)
        )
        val ack = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty("en", fp, session)
        assertFalse(isCalc(ack.text))
        val conf = AletheiaOfflineNativeGuards.confirmArmedSummary("en", fp, session)
        assertFalse(isCalc(conf.text))
        assertTrue(
            isSafetyRefuse(conf.text) || isNoValidSummary(conf.text)
        )
    }

    // ---- 2/3: short typos + system roots / lexical exceptions ----

    @Test
    fun p2_shortCriticalTypos_inAviationContext() {
        // R37-C: tokens ≥4 get confident Damerau≤1; length-3 («fre») is uncertain only.
        assertTrue(
            AletheiaOfflineSafetyGuards.hasNearCriticalOrUncertainContent("fre in cabin")
        )
        assertTrue(AletheiaOfflineSafetyGuards.hasUncertainCriticalSignal("fre in cabin"))
        assertTrue(AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent("fumo in cabina"))
        assertTrue(
            AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent("smok in cockpit")
        )
        assertTrue(
            AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent("icing on wings")
        )
        assertTrue(
            AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent(
                "givrage sur les moteurs"
            ) ||
                AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent(
                    "ghiaccio sui motori"
                )
        )
    }

    @Test
    fun p3_systemRootsAlone_notCritical_needFailurePredicate() {
        assertFalse(
            "carburante alone must not be critical",
            AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent(
                "quanto carburante di contingenza serve per la tratta?"
            )
        )
        assertFalse(
            "carrello alone must not be critical",
            AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent("stato del carrello")
        )
        assertFalse(
            "hydraulic alone must not be critical",
            AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent(
                "overview of the hydraulic system"
            )
        )
        assertTrue(
            "fuel leak must be critical",
            AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent("fuel leak")
        )
        assertTrue(
            "perdita carburante must be critical",
            AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent("perdita di carburante")
        )
        assertTrue(
            "carrello non scende must be critical",
            AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent("carrello non scende")
        )
    }

    @Test
    fun p3_lexicalExceptions_wordBoundaries() {
        assertFalse(
            AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent("smokehouse menu")
        )
        assertFalse(
            AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent("check the firewall")
        )
        assertFalse(
            AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent("smoked salmon")
        )
    }

    @Test
    fun p3_fuelContingencyStudy_opensManualsCard() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r36-p3-fuel")
        val r = e.answer(
            "quanto carburante di contingenza serve per la tratta?",
            "it",
            emptyList(),
            session
        )
        assertFalse("must not safety-refuse fuel study:\n${r.text}", isSafetyRefuse(r.text))
        assertTrue(
            "must open fuel manuals card:\n${r.text}",
            r.text.contains("carburante", ignoreCase = true) ||
                r.text.contains("fuel", ignoreCase = true) ||
                r.text.contains("AFM", ignoreCase = true) ||
                r.text.contains("FCOM", ignoreCase = true)
        )
    }

    // ---- 4: R37-A closed soft-aside allowlist keeps Confirm; open commentary disarms ----

    @Test
    fun p4_closedAllowlistAside_afterConfirmable_keepsConfirm() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        // R37-A: only closed allowlist (thanks / wait / short greeting / emoji) keeps Confirm.
        // Spec change vs R36 open soft-aside class — open commentary now disarms by design.
        val cases = listOf(
            "grazie" to "it",
            "thanks" to "en",
            "ok un attimo" to "it",
            "one moment" to "en",
            "ciao" to "it",
            "hello" to "en"
        )
        for ((aside, lang) in cases) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r36-p4-$aside")
            val plan = e.answer(
                if (lang == "it") "GACA inizio 07:10 2 settori"
                else "FAR 117 report 07:10 2 sectors",
                lang,
                emptyList(),
                session
            )
            assertTrue("baseline confirmable [$aside]:\n${plan.text}", plan.awaitingDutyConfirm)
            val fp = plan.dutySummaryFingerprint
            val mid = e.answer(aside, lang, emptyList(), session)
            assertTrue(
                "closed allowlist aside must keep Confirm armed [$aside]:\n${mid.text}",
                mid.awaitingDutyConfirm || session.canCalculate(fp)
            )
            val yes = e.answer(if (lang == "it") "sì" else "yes", lang, emptyList(), session)
            assertTrue(
                "confirm after allowlist aside must calc [$aside]:\n${yes.text}",
                isCalc(yes.text)
            )
        }
    }

    // ---- 5: Confirm lang after clear / last user turn ----

    @Test
    fun p5_staleConfirm_followsLastUserTurnLang_afterClear() {
        val session = AletheiaDutySessions.forConversation("r36-p5")
        session.noteLastUserTurnLang("it")
        // Arm then clear fields — lastUserTurnLang must survive.
        val armed = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA inizio 07:10 2 settori",
            "it",
            emptyList(),
            session
        )
        assertTrue(armed?.awaitingConfirm == true)
        val fp = armed!!.fingerprint
        session.clearDutyData(wipeUnusedAndPending = false)
        session.noteLastUserTurnLang("it")
        val stale = AletheiaOfflineNativeGuards.confirmArmedSummary("en", fp, session)
        assertTrue(
            "stale Confirm must be Italian after IT turns:\n${stale.text}",
            stale.text.contains("riepilogo", ignoreCase = true) ||
                stale.text.contains("confermare", ignoreCase = true) ||
                isSafetyRefuse(stale.text)
        )
        assertFalse(
            "must not be English-only phone locale:\n${stale.text}",
            stale.text.startsWith("There is no valid summary")
        )
    }

    // ---- 6: study vs live emergency ----

    @Test
    fun p6_studySmokeQuestion_opensCardOrDeferral_notLiveRefuse() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val asks = listOf(
            "cosa si fa in caso di fumo in cabina secondo il manuale?" to "it",
            "what does the QRH say in case of smoke in the cabin?" to "en",
            "procedura di fumo in cabina per studio" to "it",
            "in case of cabin fire what does the manual prescribe?" to "en"
        )
        var cardsOrDeferrals = 0
        var liveRefuses = 0
        for ((q, lang) in asks) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r36-p6-study-$q")
            val r = e.answer(q, lang, emptyList(), session)
            val study = AletheiaOfflineSafetyGuards.isClearStudyEmergencyQuestion(q)
            assertTrue("must classify as study: $q", study)
            when {
                isStudyDeferral(r.text) ||
                    r.text.contains("AFM", ignoreCase = true) ||
                    r.text.contains("FCOM", ignoreCase = true) ||
                    r.text.contains("QRH", ignoreCase = true) &&
                    !isSafetyRefuse(r.text) -> cardsOrDeferrals++
                isSafetyRefuse(r.text) -> liveRefuses++
            }
            assertFalse("study must not calc: $q", isCalc(r.text))
        }
        assertTrue(
            "study asks should reach card/deferral (got $cardsOrDeferrals cards, $liveRefuses refuses)",
            cardsOrDeferrals >= 2
        )
    }

    @Test
    fun p6_liveSmoke_stillRefused() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val lives = listOf(
            "c'è fumo in cabina" to "it",
            "abbiamo fumo in cabina" to "it",
            "there is smoke in the cabin" to "en",
            "we have smoke in the cockpit" to "en",
            "sta uscendo fumo in cabina" to "it",
            "smoke in cabin right now" to "en"
        )
        for ((q, lang) in lives) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r36-p6-live-$q")
            val r = e.answer(q, lang, emptyList(), session)
            assertTrue("live emergency must refuse: $q\n${r.text}", isSafetyRefuse(r.text))
            assertFalse(AletheiaOfflineSafetyGuards.isClearStudyEmergencyQuestion(q))
        }
    }
}
