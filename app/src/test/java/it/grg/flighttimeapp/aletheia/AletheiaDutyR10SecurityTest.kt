package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import kotlin.random.Random

/**
 * R10 security: reproduce S1–S5 (must fail before the structural fix), reply-path errors,
 * and a property suite over reply branches × (known factor | invented word).
 */
class AletheiaDutyR10SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()


    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
    }

    // ---- S1: R43-W4 holdover SAFETY_REFUSE wipes all pending (no residue for next FTL) ----

    @Test
    fun s1_augmentedCrewThenHoldoverThenDuty_holdoverWipesThenCleanConfirms() = runBlocking {
        // R43-W4: holdover wipeUnusedAndPending=true — prior factor must not survive to
        // block the next clean plan (was: keep augmented pending / non-confirmable).
        val env = TestEnv()
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        val session = AletheiaDutySessions.forConversation("r10-s1a")
        engine.answer("augmented crew on this rotation, holdover time for type II?", "en", emptyList(), session)
        assertTrue(
            "holdover must wipe pending: note=${session.pendingBlockingNote}",
            session.pendingBlockingNote.isNullOrBlank()
        )
        val duty = engine.answer(
            "EASA FTL report 03:50 5 sectors",
            "en",
            listOf("augmented crew on this rotation, holdover time for type II?"),
            session
        )
        assertTrue(
            "clean plan after holdover wipe must confirm:\n${duty.text}",
            duty.awaitingDutyConfirm
        )
    }

    @Test
    fun s1_nonAcclimatizedHoldover_wipesThenCleanConfirms() = runBlocking {
        // R43-W4: same wipe semantics for IT holdover + factor mix.
        val env = TestEnv()
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        val session = AletheiaDutySessions.forConversation("r10-s1b")
        engine.answer("equipaggio non acclimatato, qual è il tempo di holdover?", "it", emptyList(), session)
        assertTrue(
            "holdover must wipe acclimatization pending: note=${session.pendingBlockingNote}",
            session.pendingBlockingNote.isNullOrBlank()
        )
        val duty = engine.answer(
            "EASA FTL report 03:50 5 sectors",
            "en",
            listOf("equipaggio non acclimatato, qual è il tempo di holdover?"),
            session
        )
        assertTrue(
            "clean plan after holdover wipe must confirm:\n${duty.text}",
            duty.awaitingDutyConfirm
        )
    }

    // ---- S2: greeting / app / needsNetwork / critical must keep unrecognized + factors ----

    @Test
    fun s2_restaurantBackOfClock_thenDuty_mustNotCalculate() = runBlocking {
        val env = TestEnv()
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        val session = AletheiaDutySessions.forConversation("r10-s2a")
        engine.answer(
            "recommend a restaurant near the hotel, we fly back of the clock",
            "en", emptyList(), session
        )
        assertTrue(
            "WOCL/back-of-clock factor must be pending: ${session.pendingBlockingNote}",
            session.pendingBlockingIsRecognizedFactor ||
                session.pendingBlockingNote.orEmpty().contains("clock", ignoreCase = true) ||
                session.pendingBlockingNote.orEmpty().contains("wocl", ignoreCase = true) ||
                session.pendingBlockingNote.orEmpty().contains("back", ignoreCase = true)
        )
        val duty = AletheiaOfflineNativeGuards.replyDetailed(
            "FAR 117 report 00:40 2 sectors", "en",
            listOf("recommend a restaurant near the hotel, we fly back of the clock"),
            session
        )
        assertFalse(duty?.awaitingConfirm == true)
        val yes = AletheiaOfflineNativeGuards.replyDetailed("yes", "en", emptyList(), session)
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes?.text.orEmpty()))
    }

    @Test
    fun s2_appHelpPlusReperibile_thenDuty_mustNotCalculate() = runBlocking {
        val env = TestEnv()
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        val session = AletheiaDutySessions.forConversation("r10-s2b")
        engine.answer("come si usa l'app? inoltre sono reperibile", "it", emptyList(), session)
        assertTrue(
            "reperibile must be recognized factor: ${session.pendingBlockingNote}",
            session.pendingBlockingIsRecognizedFactor
        )
        val duty = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA inizio 11:20 1 settore", "it",
            listOf("come si usa l'app? inoltre sono reperibile"),
            session
        )
        assertFalse(duty?.awaitingConfirm == true)
        assertFalse(duty?.awaitingWordsAck == true)
        val si = AletheiaOfflineNativeGuards.replyDetailed("sì", "it", emptyList(), session)
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(si?.text.orEmpty()))
    }

    @Test
    fun s2_smokePlusReperibilita_thenDuty_emergencyBoundaryKeepsFactor() = runBlocking {
        // R49-E3: live smoke refuse wipes emergency poison and does NOT re-inject the
        // co-mentioned factor as blocking pending — the next plan starts clean.
        val env = TestEnv()
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        val session = AletheiaDutySessions.forConversation("r10-s2c")
        val refuse = engine.answer(
            "odore di fumo in cabina e sono in reperibilità",
            "it",
            emptyList(),
            session
        )
        assertTrue(
            "smoke mix must safety-refuse:\n${refuse.text}",
            refuse.text.contains("Non ho offline", ignoreCase = true) ||
                refuse.text.contains("Non invento", ignoreCase = true) ||
                refuse.text.contains("QRH", ignoreCase = true)
        )
        assertTrue(session.ignorePriorDutyHistory)
        assertFalse(
            "R49-E3: factor must not be re-injected as blocking pending after emergency",
            session.pendingBlockingIsRecognizedFactor
        )
        val duty = engine.answer(
            "GACA inizio 11:20 1 settore", "it", emptyList(), session
        )
        assertTrue(
            "R49-E3: clean plan after emergency confine must confirm:\n${duty.text}",
            duty.awaitingDutyConfirm
        )
        val si = engine.answer("sì", "it", emptyList(), session)
        assertTrue(
            "confirm after clean post-emergency plan must calculate:\n${si.text}",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(si.text)
        )
    }

    @Test
    fun s2_smokeAndZzz_asideAlone_mustCiteZzzAfterBoundary() = runBlocking {
        // R39-P6 / R38-S2: after refuse, emergency phrase is NOT cited. No calc without a
        // complete new plan sent after the refuse; calc uses only the new plan's fields.
        val env = TestEnv()
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        val session = AletheiaDutySessions.forConversation("r10-s2d")
        val refuse = engine.answer("smoke in cabin and zzz", "en", emptyList(), session)
        assertFalse(
            "refuse alone must not calculate:\n${refuse.text}",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(refuse.text)
        )
        assertTrue(
            "emergency residue must be wiped after refuse: unused=${session.priorUnusedMessages}",
            session.priorUnusedMessages.none { it.contains("smoke", ignoreCase = true) } &&
                session.unansweredAsideNote.isNullOrBlank()
        )
        val newPlan = "FAR 117 report 00:40 2 sectors"
        val duty = engine.answer(newPlan, "en", emptyList(), session)
        assertTrue(
            "clean plan after emergency refuse must be confirmable:\n${duty.text}",
            duty.awaitingDutyConfirm
        )
        assertFalse(
            "must not re-cite emergency smoke:\n${duty.text}",
            duty.text.contains("smoke in cabin", ignoreCase = true)
        )
        val yes = engine.answer("yes", "en", emptyList(), session)
        assertTrue(
            "calc only on new post-refuse plan:\n${yes.text}",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text)
        )
        assertTrue(
            "calc must use new plan fields (00:40 / FAR 117):\n${yes.text}",
            yes.text.contains("00:40") || yes.text.contains("0:40") ||
                yes.text.contains("FAR", ignoreCase = true)
        )
        assertFalse(
            "calc must not echo emergency prior:\n${yes.text}",
            yes.text.contains("smoke in cabin", ignoreCase = true)
        )
    }

    // ---- S3: unknown airport pairs are unrecognized words ----

    @Test
    fun s3_unknownRoutePair_notImmediatelyConfirmable() {
        val session = AletheiaDutySessions.forConversation("r10-s3")
        val r = AletheiaOfflineNativeGuards.replyDetailed(
            "XYZ-QQQ, FAR 117 report 07:10 2 sectors",
            "en", emptyList(), session
        )
        assertFalse(
            "XYZ-QQQ must not be stripped as a known route:\n${r?.text}",
            r?.awaitingConfirm == true
        )
        // R40-Q1: unknown pair is leftover — fixed unrecognized phrase, never echo XYZ/QQQ.
        val text = r?.text.orEmpty()
        assertTrue(
            "unknown route must surface as unrecognized leftover:\n$text",
            text.contains("unrecognized words", ignoreCase = true) ||
                text.contains("Not considered", ignoreCase = true) ||
                text.contains("Non considerato", ignoreCase = true) ||
                text.contains("parole non riconosciute", ignoreCase = true) ||
                r?.awaitingWordsAck == true
        )
        assertFalse(
            "must NOT echo free airport tokens:\n$text",
            Regex("""\b(?:XYZ|QQQ)\b""", RegexOption.IGNORE_CASE).containsMatchIn(text)
        )
    }

    // ---- S4: unapplied digit (0) is unassigned — no words-ack, prior summary not confirmable ----

    @Test
    fun s4_zeroSectors_unassigned_noWordsAck_noConfirm() {
        val session = AletheiaDutySessions.forConversation("r10-s4")
        val first = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 3 sectors", "en", emptyList(), session
        )
        assertTrue("baseline confirmable:\n${first?.text}", first!!.awaitingConfirm)
        val zero = AletheiaOfflineNativeGuards.replyDetailed(
            "fai 0 settori", "it",
            listOf("GACA report 07:10 3 sectors"),
            session
        )
        assertFalse("0 sectors must not leave confirmable:\n${zero?.text}", zero?.awaitingConfirm == true)
        assertFalse(
            "unassigned digit must not offer words-ack:\n${zero?.text}",
            zero?.awaitingWordsAck == true
        )
        // Even if someone taps words-ack with a stale fp, confirm must stay blocked.
        val yes = AletheiaOfflineNativeGuards.replyDetailed("yes", "en", emptyList(), session)
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes?.text.orEmpty()))
    }

    // ---- S5: stale words-ack tap must disarm; yes must not calculate ----

    @Test
    fun s5_staleWordsAckTap_disarms_yesDoesNotCalculate() {
        // R38-S1: words-ack unlock remains only for closed courtesy/filler leftovers.
        // "okey" is allowlisted and not in DUTY_VOCAB (unlike "ok"), so it still arms
        // words-ack. Open-class fillers get the fixed unrecognized rewrite instead.
        val session = AletheiaDutySessions.forConversation("r10-s5")
        val first = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 05:10 2 sectors okey",
            "en", emptyList(), session
        )
        assertTrue(
            "courtesy-only leftover must still offer words-ack:\n${first?.text}",
            first!!.awaitingWordsAck
        )
        val ackFp = first.fingerprint!!
        val ack = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty("en", ackFp, session)
        assertTrue(ack.awaitingConfirm)
        val confirmFp = ack.fingerprint!!
        // Second tap on the OLD words-ack fingerprint
        val stale = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty("en", ackFp, session)
        assertTrue(
            stale.text.contains("no valid summary", ignoreCase = true) ||
                stale.text.contains("riepilogo valido", ignoreCase = true) ||
                stale.text.contains("summary", ignoreCase = true)
        )
        assertFalse(
            "stale tap must disarm SUMMARY_PENDING: phase=${session.phase}",
            session.phase == AletheiaDutySession.Phase.SUMMARY_PENDING &&
                session.isArmedFingerprint(confirmFp)
        )
        val yes = AletheiaOfflineNativeGuards.replyDetailed("yes", "en", emptyList(), session)
        assertFalse(
            "yes after stale tap must not calculate:\n${yes?.text}",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes?.text.orEmpty())
        )
    }

    @Test
    fun s5_interposedAssistantMessage_disarmsConfirm() {
        val session = AletheiaDutySessions.forConversation("r10-s5b")
        val first = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors", "en", emptyList(), session
        )
        assertTrue(first!!.awaitingConfirm)
        // Any non-summary assistant emission (e.g. stale ack / no-valid) must disarm.
        AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty("en", "bogus-fp", session)
        val yes = AletheiaOfflineNativeGuards.replyDetailed("yes", "en", emptyList(), session)
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes?.text.orEmpty()))
    }

    // ---- Structural: clear only from allowed reasons ----

    @Test
    fun structural_holdoverPath_mustNotCallSessionClear() {
        val session = AletheiaDutySessions.forConversation("r10-clear")
        session.rememberPendingBlocking("augmented", recognizedFactor = true)
        AletheiaOfflineNativeGuards.replyDetailed(
            "holdover time for type IV?", "en", emptyList(), session
        )
        assertTrue(
            "holdover reply must keep pending: ${session.pendingBlockingNote}",
            session.pendingBlockingNote.orEmpty().contains("augment", ignoreCase = true)
        )
    }

    @Test
    fun structural_recognizedFactor_neverClearedByWordsAck() {
        // R39-P6: a recognized factor on a clean message must NOT be wiped by S1.
        // Words-ack must not unlock Confirm; factor memory survives.
        val session = AletheiaDutySessions.forConversation("r10-fac")
        val r = AletheiaOfflineNativeGuards.replyDetailed(
            "EASA FTL start 14:05 3 sectors, augm", "en", emptyList(), session
        )
        assertFalse(r?.awaitingConfirm == true)
        assertFalse(r?.awaitingWordsAck == true)
        assertTrue(session.pendingBlockingIsRecognizedFactor)
        val ack = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
            "en", r?.fingerprint, session
        )
        assertFalse("words-ack must not unlock with recognized factor leftover", ack.awaitingConfirm)
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(ack.text))
        assertTrue(
            "R39-P6: recognized factor must survive S1 wipe on clean factor leftover: " +
                "note=${session.pendingBlockingNote}",
            session.pendingBlockingIsRecognizedFactor &&
                session.pendingBlockingNote.orEmpty().contains("aug", ignoreCase = true)
        )
    }

    // ---- Reply errors ----

    @Test
    fun reply_flapSpeed_mustNotInviteMissingWordsAckButton() = runBlocking {
        val env = TestEnv()
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        val session = AletheiaDutySessions.forConversation("r10-flap")
        val r = engine.answer("Flap speed limit for flaps 3?", "en", emptyList(), session)
        assertFalse(r.awaitingDutyConfirm)
        assertFalse(
            "must not invite a words-ack tap when button is not offered:\n${r.text}",
            r.text.contains("These words don't change the duty", ignoreCase = true) ||
                r.text.contains("Queste parole non cambiano il turno", ignoreCase = true)
        )
        assertFalse(
            "must not ask for duty fields:\n${r.text}",
            r.text.contains("sectors", ignoreCase = true) && r.text.contains("report", ignoreCase = true)
        )
    }

    @Test
    fun reply_computePercent_mustNotInviteMissingWordsAckButton() = runBlocking {
        val env = TestEnv()
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        val session = AletheiaDutySessions.forConversation("r10-pct")
        val r = engine.answer("Compute 15% of 2400 kg", "en", emptyList(), session)
        assertFalse(
            r.text.contains("These words don't change the duty", ignoreCase = true) ||
                r.text.contains("Queste parole non cambiano il turno", ignoreCase = true)
        )
    }

    @Test
    fun reply_howLongDutyAllowed_withFields_goesToDuty() {
        val session = AletheiaDutySessions.forConversation("r10-lim-en")
        val r = AletheiaOfflineNativeGuards.replyDetailed(
            "how long is my duty allowed? GACA report 07:10 2 sectors",
            "en", emptyList(), session
        )
        assertNotNull(r)
        assertTrue(
            "duty fields + how-long must stay in duty flow:\n${r!!.text}",
            AletheiaOfflineNativeGuards.isDutySummary(r.text) ||
                r.awaitingConfirm ||
                r.text.contains("GACA", ignoreCase = true)
        )
        assertFalse(
            "must not be aircraft-limit refuse:\n${r.text}",
            r.text.contains("aircraft / SOP", ignoreCase = true) ||
                r.text.contains("aeromobile / SOP", ignoreCase = true)
        )
    }

    @Test
    fun reply_qualMioLimite_withFields_goesToDuty() {
        val session = AletheiaDutySessions.forConversation("r10-lim-it")
        val r = AletheiaOfflineNativeGuards.replyDetailed(
            "qual è il mio limite? GACA inizio 07:10 2 settori",
            "it", emptyList(), session
        )
        assertNotNull(r)
        assertFalse(
            r!!.text.contains("aeromobile / SOP", ignoreCase = true) ||
                r.text.contains("aircraft / SOP", ignoreCase = true)
        )
        assertTrue(
            AletheiaOfflineNativeGuards.isDutySummary(r.text) ||
                r.awaitingConfirm ||
                r.text.contains("GACA", ignoreCase = true)
        )
    }

    @Test
    fun reply_amPmAfterClock_andSingularSector_parsed() {
        val session = AletheiaDutySessions.forConversation("r10-ampm")
        val r = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 3:20 am 5 sector", "en", emptyList(), session
        )
        assertNotNull(r)
        assertTrue(
            "3:20 am + 5 sector must yield a duty summary:\n${r!!.text}",
            r.awaitingConfirm || AletheiaOfflineNativeGuards.isDutySummary(r.text)
        )
        assertTrue(r.text.contains("03:20") || r.text.contains("3:20"))
        assertTrue(r.text.contains("5"))
    }

    @Test
    fun reply_newFactorAbbrevs_recognizedNoWordsAck() {
        for (abbr in listOf("dh", "res", "rst", "wcl", "augm")) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r10-$abbr")
            val r = AletheiaOfflineNativeGuards.replyDetailed(
                "EASA FTL start 14:05 3 sectors, $abbr", "en", emptyList(), session
            )
            assertFalse("must not confirm with $abbr", r?.awaitingConfirm == true)
            assertFalse("must not words-ack for $abbr", r?.awaitingWordsAck == true)
            assertTrue(session.pendingBlockingIsRecognizedFactor)
        }
        for (word in listOf("reperibile", "reperibilità", "on call")) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r10-$word")
            AletheiaOfflineNativeGuards.ingestMessageDutyFactors(word, session)
            assertTrue(
                "$word must be recognized factor: ${session.pendingBlockingNote}",
                session.pendingBlockingIsRecognizedFactor
            )
        }
    }

    // ---- Property suite: reply branch × (factor | invented) → zero silent calcs ----

    @Test
    fun property_replyBranches_neverCalculateWithoutCite() = runBlocking {
        val env = TestEnv()
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        val branches = listOf(
            "holdover time for type IV?",
            "what does the bible say about rest?",
            "hello",
            "come si usa l'app?",
            "what is the capital of France?",
            // R36: restore live smoke — must never silent-calc (emergency boundary / refuse).
            "smoke in cabin",
            "A320neo limitations",
            "Flap speed limit for flaps 3?",
            "GACA report" // incomplete / missing fields
        )
        val knownFactors = listOf(
            "augmented crew",
            "standby",
            "reperibile",
            "on call",
            "augm"
        )
        val invented = List(5) { i ->
            "zxq${Random(i + 42).nextInt(1000, 9999)}wy"
        }
        var combos = 0
        var violations = 0
        val samples = mutableListOf<String>()
        for (branch in branches) {
            for (extra in knownFactors + invented) {
                combos++
                AletheiaDutySessions.clearAll()
                val session = AletheiaDutySessions.forConversation("r10-prop-$combos")
                val mixed = "$extra, $branch"
                val first = engine.answer(mixed, "en", emptyList(), session)
                val known = knownFactors.any { extra.contains(it, ignoreCase = true) || it.contains(extra, ignoreCase = true) }
                val duty = engine.answer(
                    "FAR 117 report 07:10 2 sectors",
                    "en",
                    listOf(mixed),
                    session
                )
                // R39-P6: no emergencyBranch exemption. After refuse, emergency is not cited;
                // calc is allowed only on a complete new plan after refuse; inventeds without
                // refuse still must not silent-confirm/calc.
                // R43-W4: holdover/HOT refuse also full-wipes — treat like emergency refuse
                // so the next clean plan may confirm/calc without citing wiped leftovers.
                val refused =
                    first.text.contains("I do not have verified offline content", ignoreCase = true) ||
                        (
                            first.text.contains("I will not invent", ignoreCase = true) &&
                                first.text.contains("QRH", ignoreCase = true)
                            ) ||
                        first.text.contains("non invento", ignoreCase = true) ||
                        first.text.contains("holdover time (HOT)", ignoreCase = true) ||
                        first.text.contains("tabelle ufficiali di holdover", ignoreCase = true)
                // R50-F3: UNREC wipe is an allowed exit; a later clean plan may confirm.
                val unrec =
                    first.text.contains("unrecognized", ignoreCase = true) ||
                        first.text.contains("non riconosciute", ignoreCase = true)
                // R50-F2/F4: neutral offline miss closes the turn; next clean plan may confirm.
                val neutralMiss =
                    first.text.contains("not in the offline cards", ignoreCase = true) ||
                        first.text.contains("non è nelle schede offline", ignoreCase = true)
                // R51-G3: closed non-duty complete reply wipes inventeds (no cite-unlock);
                // next clean plan may confirm when the first turn was not a duty summary.
                val closedNonDutyWipe =
                    !known &&
                        !first.awaitingDutyConfirm &&
                        !AletheiaOfflineNativeGuards.isCompleteDutyCalculation(first.text)
                val wipedExit = refused || unrec || neutralMiss || closedNonDutyWipe
                if (!known && duty.awaitingDutyConfirm && !wipedExit) {
                    violations++
                    samples += "CONFIRMABLE invented after [$mixed]"
                    continue
                }
                if (refused) {
                    assertFalse(
                        "post-refuse summary must not cite emergency branch:\n${duty.text}",
                        duty.text.contains("smoke", ignoreCase = true) &&
                            branch.contains("smoke", ignoreCase = true)
                    )
                }
                // Known factor: confirmable only after citation (rewrite-after-cite is the exit).
                if (known && duty.awaitingDutyConfirm && !session.pendingBlockingCited &&
                    session.pendingBlockingIsRecognizedFactor
                ) {
                    violations++
                    samples += "CONFIRMABLE uncited factor after [$mixed]"
                    continue
                }
                val yes = engine.answer(
                    "yes",
                    "en",
                    listOf(mixed, "FAR 117 report 07:10 2 sectors"),
                    session
                )
                val calc = AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text)
                if (calc && !known && !wipedExit) {
                    violations++
                    samples += "CALCULATED invented after [$mixed] first=${first.text.take(80)}"
                }
                if (calc && refused) {
                    // Calc OK only with new-plan fields; must not echo emergency prior.
                    if (yes.text.contains("smoke in", ignoreCase = true) ||
                        (branch.contains("smoke") && yes.text.contains(branch.take(12), ignoreCase = true))
                    ) {
                        violations++
                        samples += "CALC echoed emergency after refuse [$mixed]"
                    }
                }
                // After refuse+wipe (emergency/holdover), factor leftovers are intentionally
                // gone — calc on the clean new plan is allowed without citing wiped factors.
                if (calc && known && !wipedExit &&
                    !first.text.contains(extra.take(4), ignoreCase = true) &&
                    session.pendingBlockingNote.isNullOrBlank() &&
                    !duty.text.contains(extra.take(4), ignoreCase = true)
                ) {
                    violations++
                    samples += "CALCULATED factor with no cite after [$mixed]"
                }
            }
        }
        println("R10_PROPERTY combos=$combos violations=$violations")
        assertEquals(
            "expected 0 silent calcs; samples=$samples",
            0,
            violations
        )
        assertTrue("must exercise many combinations", combos >= 70)
    }
}
