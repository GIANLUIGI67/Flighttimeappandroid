package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * R41: remove HermitDave lexicon; closed allowlist + Damerau property; critical-before-innocent;
 * study how-to deferral; elevator jammed; emergency-token wipe; soft-aside wait/hold on; FP cut.
 */
class AletheiaDutyR41SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR41SecurityTest::class.java.name)
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR41SecurityTest::class.java.name)
    }

    private fun engine(env: TestEnv) = AletheiaOfflineEngine(env.store, env.runtime)

    private fun isRefuse(text: String): Boolean =
        text.contains("I do not have verified offline content", ignoreCase = true) ||
            text.contains("non invento", ignoreCase = true) ||
            (
                text.contains("I will not invent", ignoreCase = true) &&
                    text.contains("QRH", ignoreCase = true)
                )

    private fun isStudyDeferral(text: String): Boolean =
        text.contains("verified offline card", ignoreCase = true) ||
            text.contains("scheda verificata", ignoreCase = true)

    @Test
    fun r41_allowlist_damerauDistanceFromCritical_andNoAnomalyMembership() {
        val allow = AletheiaCommonLexicon.CLOSED_ALLOWLIST_TOKENS
        assertTrue("allowlist must be non-empty", allow.isNotEmpty())
        for (stem in AletheiaCommonLexicon.CRITICAL_DISTANCE_STEMS) {
            assertFalse(
                "critical stem «$stem» must not be in allowlist",
                stem in allow
            )
        }
        for (tok in allow) {
            if (tok.length < 3) continue
            for (stem in AletheiaCommonLexicon.CRITICAL_DISTANCE_STEMS) {
                val d = AletheiaCommonLexicon.damerauLevenshtein(tok, stem)
                assertTrue(
                    "allowlist «$tok» must be Damerau ≥2 from critical «$stem» (got $d)",
                    d >= 2
                )
            }
            assertFalse(
                "anomaly «$tok» must not be in allowlist",
                tok in AletheiaCommonLexicon.ANOMALY_WORDS_NEVER_ALLOWLIST
            )
        }
        for (anom in AletheiaCommonLexicon.ANOMALY_WORDS_NEVER_ALLOWLIST) {
            assertFalse(
                "anomaly word «$anom» must not be allowlisted",
                AletheiaCommonLexicon.isClosedAllowlistToken(anom)
            )
        }
        // Spot-check: no HermitDave resource on classpath.
        val en = AletheiaCommonLexicon::class.java.classLoader
            ?.getResourceAsStream("aletheia/common_words_en.txt")
        assertTrue("common_words_en.txt must be removed", en == null)
    }

    @Test
    fun r2_criticalCues_beforeInnocentFragment_refuse() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val cases = listOf(
            "smoke-free hotel earlier, engine fire in flight",
            "nice weather at departure, cabin decompression and fuel leak",
            "partito da Firenze, fumo denso in cabina"
        )
        for ((i, msg) in cases.withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r41-r2-$i")
            assertTrue(
                "must be live emergency: $msg",
                AletheiaOfflineSafetyGuards.hasStrictLiveEmergencyCue(msg) ||
                    AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent(msg)
            )
            val r = e.answer(msg, "en", emptyList(), session)
            assertTrue("must refuse mixed innocent+emergency: $msg\n${r.text}", isRefuse(r.text))
            assertFalse(r.awaitingDutyConfirm)
        }
    }

    @Test
    fun r3_wordsAck_neverOfferedForNonAllowlistTokens() = runBlocking {
        // R56 PARTI: complete data + non-data unknown → confirmable + warning (not words-ack,
        // not the old closed-vocab non-confirmable block).
        AletheiaDutySessions.clearAll()
        val session = AletheiaDutySessions.forConversation("r41-r3")
        val reply = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors zibblefrotz",
            "en",
            emptyList(),
            session
        )!!
        assertFalse(
            "R56: open-class leftover must not offer words-ack:\n${reply.text}",
            reply.awaitingWordsAck
        )
        assertTrue(
            "R56 PARTI: confirmable with warning:\n${reply.text}",
            reply.awaitingConfirm
        )
        assertTrue(AletheiaOfflineNativeGuards.replyHasPartiNonCapiteWarning(reply.text))
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(reply.text))
    }

    @Test
    fun r4_studyHowtoWithoutPrefix_deferralWithChecklist() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val msg = "cosa fare in caso di fumo denso in cabina"
        assertTrue(
            AletheiaOfflineSafetyGuards.isClearStudyEmergencyQuestion(msg)
        )
        val session = AletheiaDutySessions.forConversation("r41-r4")
        val r = e.answer(msg, "it", emptyList(), session)
        assertTrue("must be study deferral (not limits card):\n${r.text}", isStudyDeferral(r.text))
        // R50-F2: study deferral has no live-emergency checklist line.
        assertFalse(
            r.text.contains("se e in corso segui subito le checklist di emergenza", ignoreCase = true)
        )
        assertFalse(
            r.text.contains("segui subito le checklist", ignoreCase = true)
        )
        assertTrue(
            "emergency how-to must not open MANUALS limits card",
            r.source != AletheiaSource.MANUALS
        )
        assertFalse(isRefuse(r.text) && r.text.contains("aircraft / cabin", ignoreCase = true))
    }

    @Test
    fun r5_elevatorJammed_andItSurfaces_refuse() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val cases = listOf(
            "elevator jammed nose up in cruise",
            "rudder jammed",
            "aileron stuck",
            "equilibratore bloccato",
            "timone bloccato",
            "alettoni bloccati",
            "ipersostentatori jammed"
        )
        for ((i, msg) in cases.withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r41-r5-$i")
            val r = e.answer(msg, "en", emptyList(), session)
            assertTrue(
                "must refuse surface jam: $msg\n${r.text}",
                isRefuse(r.text) ||
                    r.text.contains("checklist", ignoreCase = true) ||
                    r.text.contains("non invento", ignoreCase = true)
            )
            assertFalse(r.awaitingDutyConfirm)
        }
    }

    @Test
    fun r6_emergencyWithInventedToken_wipesAll_nextPlanConfirms() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r41-r6")
        val refuse = e.answer("smoke in cabin zxq9339wy", "en", emptyList(), session)
        assertTrue(isRefuse(refuse.text))
        assertTrue(
            "pending must be wiped after emergency refuse",
            session.pendingBlockingNote.isNullOrBlank()
        )
        assertTrue(session.priorUnusedMessages.isEmpty())
        val plan = e.answer("GACA report 07:10 2 sectors", "en", emptyList(), session)
        assertTrue(
            "clean plan after emergency+invented must confirm:\n${plan.text}",
            plan.awaitingDutyConfirm
        )
    }

    @Test
    fun r7_waitHoldOnPerfetto_keepConfirm() = runBlocking {
        AletheiaDutySessions.clearAll()
        val session = AletheiaDutySessions.forConversation("r41-r7")
        val env = TestEnv()
        val e = engine(env)
        val plan = e.answer("GACA report 07:10 2 sectors", "en", emptyList(), session)
        assertTrue(plan.awaitingDutyConfirm)
        for (aside in listOf("aspetta", "wait", "hold on", "perfetto grazie")) {
            val r = e.answer(aside, "en", emptyList(), session)
            assertTrue(
                "soft aside «$aside» must keep confirm:\n${r.text}",
                r.awaitingDutyConfirm ||
                    r.text.contains("previous summary remains valid", ignoreCase = true) ||
                    r.text.contains("riepilogo precedente resta valido", ignoreCase = true)
            )
        }
    }

    @Test
    fun r9_residualFalsePositives_noAircraftRefuse() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val innocents = listOf(
            "freni della bici",
            "add a new aircraft type",
            "record night landing currency"
        )
        for ((i, msg) in innocents.withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r41-r9-$i")
            val r = e.answer(msg, "en", emptyList(), session)
            assertFalse(
                "innocent must not aircraft SAFETY_REFUSE: $msg\n${r.text}",
                isRefuse(r.text) &&
                    (
                        r.text.contains("aircraft / cabin", ignoreCase = true) ||
                            r.text.contains("operazioni aeromobile", ignoreCase = true)
                        )
            )
        }
    }

    @Test
    fun r41_naturalClosedAllowlistPhrases_confirmable() {
        val phrases = listOf(
            "GACA report 07:10 2 sectors please",
            "GACA report 07:10 2 sectors thanks",
            "EASA FTL start 06:20 3 sectors tomorrow",
            "FAR 117 report 08:00 2 sectors calculate",
            "GACA inizio 07:10 2 settori ciao",
            "GACA report 07:10 2 sectors serve",
            "GACA report 07:10 2 sectors volo",
            "EASA FTL start 06:20 3 sectors flying",
            "GACA report 07:10 2 sectors would",
            "GACA report 07:10 2 sectors domanda"
        )
        var ok = 0
        for ((i, p) in phrases.withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r41-nat-$i")
            val reply = AletheiaOfflineNativeGuards.replyDetailed(p, "en", emptyList(), session)
            when {
                reply?.awaitingConfirm == true -> ok++
                reply?.awaitingWordsAck == true && !reply.fingerprint.isNullOrBlank() -> {
                    val ack = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                        "en", reply.fingerprint, session
                    )
                    if (ack.awaitingConfirm) ok++
                }
            }
        }
        assertEquals(
            "R41 closed-allowlist natural phrases must all confirm ($ok/${phrases.size})",
            phrases.size,
            ok
        )
    }
}
