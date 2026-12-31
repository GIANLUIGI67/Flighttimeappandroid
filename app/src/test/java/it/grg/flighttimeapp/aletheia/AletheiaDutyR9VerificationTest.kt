package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** R9 acknowledgment, manuals gate, elisions, readings, corrections, aircraft limits. */
class AletheiaDutyR9VerificationTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()


    @Before
    fun clearSessions() {
        AletheiaDutySessions.clearAll()
    }

    @Test
    fun r9_1_wordsAck_thenConfirm_showsLimitNumbers() {
        // R38-S1: words-ack unlock only for closed courtesy leftovers. "okey" is allowlisted
        // and not in DUTY_VOCAB (unlike "briefly"/"compute" which now get fixed unrecognized).
        val session = AletheiaDutySessions.forConversation("r9-ack-ok")
        val first = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 05:10 2 sectors okey",
            "en", emptyList(), session
        )
        assertNotNull(first)
        assertTrue("must offer words-ack:\n${first!!.text}", first.awaitingWordsAck)
        assertFalse(first.awaitingConfirm)
        assertFalse(
            "tap alone must not show numbers yet",
            first.text.contains(Regex("""\d+\s*h(?:ours?)?\s*\d+\s*m""", RegexOption.IGNORE_CASE))
        )
        val ack = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
            "en", first.fingerprint, session
        )
        assertTrue("after ack must be confirmable:\n${ack.text}", ack.awaitingConfirm)
        assertFalse(ack.awaitingWordsAck)
        assertFalse(ack.text.lowercase().contains("cannot be confirmed"))
        assertFalse(ack.text.lowercase().contains("not confirmable"))
        val calc = AletheiaOfflineNativeGuards.confirmArmedSummary("en", ack.fingerprint, session)
        assertTrue(
            "confirm after ack must show a limit:\n${calc.text}",
            calc.text.contains(Regex("""\d+""")) &&
                (calc.text.contains("h") || calc.text.contains(":"))
        )
    }

    @Test
    fun r9_1_wordsAck_alone_noLimitNumbers() {
        // R38-S1: courtesy-only leftover ("okey") still arms words-ack; ack shows no limits.
        val session = AletheiaDutySessions.forConversation("r9-ack-alone")
        val first = AletheiaOfflineNativeGuards.replyDetailed(
            "EASA FTL start 06:25 3 sectors okey",
            "en", emptyList(), session
        )
        assertTrue(first!!.awaitingWordsAck)
        val ack = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
            "en", first.fingerprint, session
        )
        assertTrue(ack.awaitingConfirm)
        val low = ack.text.lowercase()
        assertFalse(low.contains("maximum fdp") || low.contains("fdp massimo"))
        assertTrue(low.contains("no limit shown") || low.contains("nessun limite"))
    }

    @Test
    fun r9_1_staleFingerprint_otherChat_newMessage_noop() {
        // R38-S1: use okey leftover so words-ack is still offered for stale-fp checks.
        val a = AletheiaDutySessions.forConversation("r9-ack-a")
        val b = AletheiaDutySessions.forConversation("r9-ack-b")
        val first = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 14:10 3 sectors okey",
            "en", emptyList(), a
        )
        assertTrue(first!!.awaitingWordsAck)
        val fp = first.fingerprint!!

        val other = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty("en", fp, b)
        assertFalse(other.awaitingConfirm)
        assertTrue(other.text.contains("no valid summary") || other.text.contains("riepilogo valido"))

        val stale = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty("en", "not|$fp", a)
        assertFalse(stale.awaitingConfirm)

        // New message cancels the offer.
        AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 08:00 2 sectors", "en", emptyList(), a
        )
        val afterNew = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty("en", fp, a)
        assertFalse(afterNew.awaitingConfirm)
    }

    @Test
    fun r9_1_noWordsAck_forRecognizedFactor_unassigned_conflict_missing() {
        fun assertNoAck(prompt: String, label: String) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r9-noack-$label")
            val r = AletheiaOfflineNativeGuards.replyDetailed(prompt, "en", emptyList(), session)
            assertFalse("$label must not offer words-ack:\n${r?.text}", r?.awaitingWordsAck == true)
        }
        assertNoAck("GACA report 05:00 2 sectors augmented crew", "augmented")
        assertNoAck("GACA report 05:00 2 sectors third pilot", "third")
        assertNoAck("GACA report 05:00 2 sectors split duty", "split")
        assertNoAck("GACA report 05:00 2 sectors reduced rest", "rest")
        assertNoAck("GACA report 05:00 2 sectors standby", "standby")
        assertNoAck("GACA report 05:00 2 sectors not acclimatized", "acclim")
        assertNoAck("GACA report 05:00 2 sectors we start in the WOCL", "wocl")
        assertNoAck("GACA report 05:00 2 sectors positioning", "pos")
        assertNoAck("GACA report 05:00 2 sectors commander extension", "ext")
        assertNoAck("GACA report 05:00 2 sectors and also 07:00", "unassigned")
        assertNoAck("GACA 2 sectors", "missing-time")
        assertNoAck("GACA report 05:00", "missing-sectors")
    }

    @Test
    fun r9_1_writtenYes_isNotWordsAck() {
        // R38-S1: courtesy leftover arms words-ack; written yes must not skip the tap.
        val session = AletheiaDutySessions.forConversation("r9-yes")
        val first = AletheiaOfflineNativeGuards.replyDetailed(
            "FAR 117 report 13:00 2 sectors okey",
            "en", emptyList(), session
        )
        assertTrue(first!!.awaitingWordsAck)
        val yes = AletheiaOfflineNativeGuards.replyDetailed("yes", "en", emptyList(), session)
        assertFalse(yes?.awaitingConfirm == true && yes.fingerprint == first.fingerprint)
        // Pure confirm with words-ack pending must not calculate.
        assertFalse(
            yes!!.text.lowercase().contains("maximum fdp") ||
                yes.text.contains(Regex("""\b\d+h\s*\d+m\b"""))
        )
    }

    @Test
    fun r9_1_eligibilityFunction_isUiFree() {
        assertTrue(
            AletheiaOfflineNativeGuards.isWordsAckEligible(
                fieldsComplete = true,
                hasUnassignedDigitsOrTimes = false,
                hasRecognizedUncoveredFactor = false,
                hasUnrecognizedWords = true
            )
        )
        assertFalse(
            AletheiaOfflineNativeGuards.isWordsAckEligible(
                fieldsComplete = true,
                hasUnassignedDigitsOrTimes = false,
                hasRecognizedUncoveredFactor = true,
                hasUnrecognizedWords = true
            )
        )
        assertFalse(
            AletheiaOfflineNativeGuards.isWordsAckEligible(
                fieldsComplete = false,
                hasUnassignedDigitsOrTimes = false,
                hasRecognizedUncoveredFactor = false,
                hasUnrecognizedWords = true
            )
        )
    }

    @Test
    fun r9_2_manualsOnlyCompleteQuestions_factorFragmentsPending() = runBlocking {
        assertTrue(AletheiaManuals.isCompleteTopicQuestion("What is FDP?"))
        assertTrue(AletheiaManuals.lookup("What is FDP?") != null)
        assertFalse(AletheiaManuals.isCompleteTopicQuestion("riposo frazionato"))
        assertFalse(AletheiaManuals.isCompleteTopicQuestion("ho avuto poco riposo"))
        assertFalse(AletheiaManuals.isCompleteTopicQuestion("we start in the WOCL"))
        assertNull(AletheiaManuals.lookup("riposo frazionato"))

        val env = TestEnv()
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        for (p in listOf("riposo frazionato", "ho avuto poco riposo", "we start in the WOCL")) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r9-man-$p")
            val r = engine.answer(p, "it", emptyList(), session)
            assertFalse("must not be manuals card: $p", r.source == AletheiaSource.MANUALS)
            // R50-F3: unknown+factor may UNREC with closed-vocab factor cite instead of FACTOR_PARK.
            assertTrue(
                "must pending-cite, UNREC, or factor-cite: $p\n${r.text}",
                r.text.contains("preso nota") || r.text.contains("noted") ||
                    r.text.contains("in sospeso") || r.text.contains("pending") ||
                    r.text.contains("non riconosciute", ignoreCase = true) ||
                    r.text.contains("unrecognized", ignoreCase = true) ||
                    r.text.contains("Fattore di turno", ignoreCase = true) ||
                    r.text.contains("Recognized duty factor", ignoreCase = true)
            )
        }
        // After a recognized-factor cite, a clean rewrite (no factor words) may unlock (R7.1).
        // Words-ack must never be the exit for recognized factors.
        AletheiaDutySessions.clearAll()
        val session = AletheiaDutySessions.forConversation("r9-man-duty")
        engine.answer("riposo frazionato", "it", emptyList(), session)
        assertTrue(session.pendingBlockingIsRecognizedFactor)
        val duty = AletheiaOfflineNativeGuards.replyDetailed(
            "EASA FTL inizio 06:20 3 settori", "it", emptyList(), session
        )
        assertFalse(
            "recognized factor must never offer words-ack:\n${duty?.text}",
            duty?.awaitingWordsAck == true
        )
        // Clean rewrite after cite may arm Confirm — that is the admitted exit, not manuals.
        if (duty?.awaitingConfirm == true) {
            assertTrue(
                duty.text.contains("riposo") || duty.text.contains("frazionat") ||
                    duty.text.contains("Non considerato") || duty.text.contains("Not considered")
            )
        }
    }

    @Test
    fun r9_3_elision_unaltraTratta_addsSector() {
        val session = AletheiaDutySessions.forConversation("r9-elision")
        val base = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA inizio 08:00 2 settori", "it", emptyList(), session
        )
        assertTrue(base!!.awaitingConfirm)
        AletheiaOfflineNativeGuards.confirmArmedSummary("it", base.fingerprint, session)
        val follow = AletheiaOfflineNativeGuards.replyDetailed(
            "un'altra tratta", "it", listOf("GACA inizio 08:00 2 settori"), session
        )
        assertNotNull(follow)
        assertFalse(
            "must not block on merged unaltra:\n${follow!!.text}",
            follow.text.contains("unaltra", ignoreCase = true)
        )
        // Sector +1 path: either new summary with 3 or another-sector handling.
        assertTrue(
            follow.text.contains("3") || follow.awaitingConfirm ||
                follow.text.contains("settore") || follow.text.contains("tratta")
        )
    }

    @Test
    fun r9_4_numberWords_flyLegs_slash_massimoDuty() {
        val session = AletheiaDutySessions.forConversation("r9-read")
        val three = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 08:00 three sectors", "en", emptyList(), session
        )
        assertTrue("three sectors:\n${three?.text}", three?.awaitingConfirm == true || three?.awaitingWordsAck == true)
        assertTrue(three!!.text.contains("3") || three.text.contains("three").not())

        AletheiaDutySessions.clearAll()
        val s2 = AletheiaDutySessions.forConversation("r9-fly")
        val fly = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 08:00 fly 6 legs", "en", emptyList(), s2
        )
        assertTrue("fly 6 legs:\n${fly?.text}", fly?.awaitingConfirm == true || fly?.awaitingWordsAck == true)

        AletheiaDutySessions.clearAll()
        val s3 = AletheiaDutySessions.forConversation("r9-max")
        val max = AletheiaOfflineNativeGuards.replyDetailed(
            "periodo massimo di servizio di volo GACA inizio 05:00 2 settori",
            "it", emptyList(), s3
        )
        assertTrue(
            "periodo massimo… is duty:\n${max?.text}",
            max?.awaitingConfirm == true || max?.awaitingWordsAck == true
        )
        assertFalse(max!!.text.contains("aeromobile") || max.text.contains("aircraft / SOP"))
    }

    @Test
    fun r9_5_correctionsWithClearField_notPending() {
        val session = AletheiaDutySessions.forConversation("r9-corr")
        val base = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 08:00 4 sectors", "en", emptyList(), session
        )
        assertTrue(base!!.awaitingConfirm)
        val corr = AletheiaOfflineNativeGuards.replyDetailed(
            "no, 5 sectors", "en", listOf("GACA report 08:00 4 sectors"), session
        )
        assertFalse(
            "intro 'no' must not pending-block:\n${corr?.text}",
            corr?.text?.contains("\"no\"") == true && corr.awaitingConfirm != true
        )
        assertTrue(
            corr!!.awaitingConfirm || corr.text.contains("5")
        )
    }

    @Test
    fun r9_6_aircraftLimits_operationalRefuse() = runBlocking {
        // R39-P6: aircraft limits with thrust must refuse / defer to AFM-SOP — not the
        // uncertain «in-progress problem?» clarification.
        val env = TestEnv()
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        for (p in listOf(
            "What is the flap speed limit on the A320?",
            "Qual è il peso massimo al decollo?",
            "engine thrust limit for takeoff",
            "landing distance on a contaminated runway"
        )) {
            AletheiaDutySessions.clearAll()
            val r = engine.answer(p, "en")
            assertFalse(
                "must NOT be uncertain clarification: $p\n${r.text}",
                r.text.contains("in-progress problem", ignoreCase = true) ||
                    r.text.contains("problema in corso", ignoreCase = true) ||
                    r.text.contains("Mi segnali un problema", ignoreCase = true)
            )
            // R50-F2: limits without live anomaly → neutral offline miss (refuse still OK).
            assertTrue(
                "aircraft limit must refuse / AFM-SOP or neutral miss: $p\n${r.text}",
                r.text.contains("aircraft") || r.text.contains("aeromobile") ||
                    r.text.contains("AFM") || r.text.contains("SOP") ||
                    r.text.contains("verified offline") ||
                    r.text.contains("FCOM", ignoreCase = true) ||
                    r.text.contains("not in the offline cards", ignoreCase = true) ||
                    r.text.contains("non è nelle schede offline", ignoreCase = true)
            )
            assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(r.text))
            assertFalse(r.text.contains("parole in sospeso") || r.text.contains("words stay pending"))
        }
    }

    @Test
    fun r9_7_appHelp_andItalianOffTopic() = runBlocking {
        val env = TestEnv()
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        val help = engine.answer("Come funziona questa app?", "it")
        assertTrue(
            "app help:\n${help.text}",
            help.text.lowercase().contains("offline") ||
                help.text.lowercase().contains("aletheia") ||
                help.text.lowercase().contains("app")
        )
        assertFalse(help.text.contains("preso nota"))

        val off = engine.answer("Spiegami la fotosintesi", "it")
        assertTrue(
            off.text.contains("serve la rete") || off.text.contains("needs network") ||
                off.text == AletheiaOfflineTexts.needsNetwork("it") ||
                off.text == AletheiaOfflineTexts.needsNetwork("en")
        )
    }
}
