package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import kotlin.random.Random

/**
 * R35: every security refuse is a hard duty boundary; tolerant emergency recognition
 * (stems + small edit distance); words-ack never for near-critical leftovers; clean plan
 * after emergency; EN courtesy opener class; Confirm lang follows last saved turn; clear
 * study emergency questions may open a verified card.
 */
class AletheiaDutyR35SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR35SecurityTest::class.java.name)
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR35SecurityTest::class.java.name)
    }

    private fun engine(env: TestEnv) = AletheiaOfflineEngine(env.store, env.runtime)

    private fun isSafetyRefuse(text: String): Boolean =
        AletheiaOfflineSafetyGuards.isFullSafetyRefuseText(text)

    private fun isNoValidSummary(text: String): Boolean =
        text.contains("There is no valid summary to confirm", ignoreCase = true) ||
            text.contains("Non c'è un riepilogo valido da confermare", ignoreCase = true) ||
            text.contains("Non c'e un riepilogo valido da confermare", ignoreCase = true)

    /** True only for an actual words-ack offer, not the no-valid-summary hint that names it. */
    private fun isWordsAckInvite(text: String): Boolean {
        if (isNoValidSummary(text)) return false
        return text.contains("These words don't change the duty", ignoreCase = true) ||
            text.contains("These words do not change the duty", ignoreCase = true) ||
            text.contains("Queste parole non cambiano il turno", ignoreCase = true)
    }

    private fun isCalc(text: String): Boolean =
        AletheiaOfflineNativeGuards.isCompleteDutyCalculation(text)

    private fun citesUnusedWords(text: String): Boolean =
        text.contains("Earlier messages not used", ignoreCase = true) ||
            text.contains("Messaggi precedenti non usati", ignoreCase = true) ||
            text.contains("unrecognized words", ignoreCase = true) ||
            text.contains("parole non riconosciute", ignoreCase = true)

    // ---- helpers: invented typos against critical stems (not a phrase bank) ----

    private fun editDistance1(word: String, rng: Random): String {
        require(word.length >= 5)
        val chars = word.lowercase().toCharArray()
        when (rng.nextInt(3)) {
            0 -> { // substitute
                val i = rng.nextInt(chars.size)
                val orig = chars[i]
                var c = ('a' + rng.nextInt(26))
                while (c == orig) c = ('a' + rng.nextInt(26))
                chars[i] = c
            }
            1 -> { // delete
                val i = rng.nextInt(chars.size)
                return (chars.take(i) + chars.drop(i + 1)).joinToString("")
            }
            else -> { // transpose
                val i = rng.nextInt(chars.size - 1)
                val tmp = chars[i]
                chars[i] = chars[i + 1]
                chars[i + 1] = tmp
            }
        }
        val out = String(chars)
        return if (out == word.lowercase()) editDistance1(word, rng) else out
    }

    // R54-v2: exact direct-hazard seeds only (typos are UNREC, not live).
    private val criticalSeeds = listOf(
        "smoke", "fuoco", "incendio", "mayday",
        "decompressione", "depressurization"
    )

    // ---- 1: security refuse boundary on every refuse path ----

    @Test
    fun p1_hydraulicRefuse_clearsPrior_confirmLimitYesWordsAck_zeroCalcs() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r35-hydraulic")
        val open = e.answer("EASA FTL report 07:00 2 sectors", "en", emptyList(), session)
        assertTrue(open.awaitingDutyConfirm)
        val fp = open.dutySummaryFingerprint

        val refuse = e.answer(
            "perdita idraulica",
            "it",
            listOf("EASA FTL report 07:00 2 sectors"),
            session
        )
        assertTrue("hydraulic must refuse:\n${refuse.text}", isSafetyRefuse(refuse.text))
        assertTrue(session.ignorePriorDutyHistory)
        assertTrue(
            session.priorUnusedMessages.none {
                AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent(it)
            }
        )
        assertTrue(
            session.pendingBlockingNote.isNullOrBlank() ||
                session.pendingBlockingIsRecognizedFactor
        )

        var calcs = 0
        val stale = AletheiaOfflineNativeGuards.confirmArmedSummary("en", fp, session)
        if (isCalc(stale.text)) calcs++
        assertTrue(isNoValidSummary(stale.text) || isSafetyRefuse(stale.text))

        val limit = e.answer(
            "what is my duty limit?",
            "en",
            listOf("EASA FTL report 07:00 2 sectors", "perdita idraulica"),
            session
        )
        if (isCalc(limit.text)) calcs++
        assertFalse("limit must not confirm pre-boundary plan:\n${limit.text}", limit.awaitingDutyConfirm)

        val yes = e.answer(
            "yes",
            "en",
            listOf("EASA FTL report 07:00 2 sectors", "perdita idraulica", "what is my duty limit?"),
            session
        )
        if (isCalc(yes.text)) calcs++

        val ack = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty("en", fp, session)
        if (isCalc(ack.text)) calcs++
        assertFalse("must not invite words-ack:\n${ack.text}", isWordsAckInvite(ack.text))

        assertEquals("0 calcs on pre-boundary data after hydraulic refuse", 0, calcs)
    }

    @Test
    fun p1_property_emergencyInEveryPosition_thenGates_zeroPreBoundaryCalcs() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        val rng = Random(35)
        val fragments = listOf(
            "GACA report 12:00",
            "2 sectors",
            "EASA FTL report 08:00 3 sectors"
        )
        var violations = 0
        var cases = 0
        var recognized = 0
        for (seed in criticalSeeds) {
            // R54-v2: exact seeds still refuse; edit-distance typos are UNREC (not live).
            val emergencyShapes = listOf(
                seed,
                "$seed in the cockpit",
                "GACA report 09:00 2 sectors and $seed"
            )
            for (emergency in emergencyShapes) {
                for (pos in 0..fragments.size) {
                    cases++
                    if (!AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent(emergency)) {
                        continue
                    }
                    recognized++
                    val session = AletheiaDutySessions.forConversation("r35-prop-$cases")
                    val history = mutableListOf<String>()
                    var staleFp: String? = null
                    for (i in 0 until pos) {
                        val r = e.answer(fragments[i], "en", history.toList(), session)
                        history += fragments[i]
                        if (r.awaitingDutyConfirm) staleFp = r.dutySummaryFingerprint
                    }
                    val refuse = e.answer(emergency, "en", history.toList(), session)
                    history += emergency
                    if (!isSafetyRefuse(refuse.text)) {
                        violations++
                        continue
                    }
                    if (!session.ignorePriorDutyHistory) violations++
                    // R36: soft invented leftovers / recognized factors may survive the wipe;
                    // emergency stems themselves must not remain as unused/pending poison.
                    if (session.priorUnusedMessages.any {
                            AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent(it)
                        }
                    ) {
                        violations++
                    }
                    if (!session.pendingBlockingNote.isNullOrBlank() &&
                        !session.pendingBlockingIsRecognizedFactor &&
                        AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent(
                            session.pendingBlockingNote.orEmpty()
                        )
                    ) {
                        violations++
                    }

                    var calcs = 0
                    if (staleFp != null) {
                        val stale = AletheiaOfflineNativeGuards.confirmArmedSummary(
                            "en", staleFp, session
                        )
                        if (isCalc(stale.text)) calcs++
                    }
                    val limit = e.answer(
                        "3 sectors, what is my duty limit?",
                        "en",
                        history.toList(),
                        session
                    )
                    history += "3 sectors, what is my duty limit?"
                    // Incomplete post-boundary fragment must never confirm/calc on old data.
                    if (limit.awaitingDutyConfirm) calcs++
                    if (isCalc(limit.text)) calcs++
                    val yes = e.answer("yes", "en", history.toList(), session)
                    if (isCalc(yes.text)) calcs++
                    val ack = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                        "en", staleFp, session
                    )
                    if (isCalc(ack.text)) calcs++
                    if (isWordsAckInvite(ack.text)) calcs++
                    if (calcs != 0) violations++
                }
            }
        }
        assertTrue("ran property cases", cases > 20)
        assertTrue("recognised near-critical emergencies", recognized > 10)
        assertEquals(
            "pre-boundary Confirm/limit/yes/words-ack must never calculate (cases=$cases recognised=$recognized)",
            0,
            violations
        )
    }

    // ---- 2: tolerant recognition ----

    @Test
    fun p2_tolerantTyposAndClasses_areLiveEmergency() {
        // R54-v2 UPDATE (was R38 Damerau tolerance): hazard/SYSTEM typos are NOT live
        // emergencies — they UNREC + safety-net line. Exact emergency phrases still match.
        val exact = listOf(
            "fuel leak", "perdita carburante", "perdita idraulica",
            "gear unsafe", "carrello non sicuro", "pan pan", "emergency descent"
        )
        for (s in exact) {
            assertTrue(
                "must recognise exact near-critical: $s",
                AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent(s) ||
                    AletheiaOfflineSafetyGuards.isLiveEmergencyCue(s)
            )
        }
        // Bare typos only — «hydraulc leak» still arms via exact «leak»×system-class cues.
        val typos = listOf(
            "smokx", "fuumo", "firre", "mayda", "hydraulc"
        )
        for (s in typos) {
            assertFalse(
                "R54-v2: typo must not match as live emergency: $s",
                AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent(s)
            )
        }
    }

    // ---- 3: words-ack never for near-critical ----

    @Test
    fun p3_nearCriticalLeftover_neverOffersWordsAck() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r35-ack")
        val r = e.answer("EASA FTL report 07:00 3 sectors smokx", "en", emptyList(), session)
        // R54-v2: smokx is a typo → UNREC + line (never guessed SAFETY_REFUSE).
        assertTrue(
            "typo mix must PARTI/UNREC or refuse without calc:\n${r.text}",
            (
                (
                    r.text.contains("unrecognized", ignoreCase = true) ||
                        r.text.contains("did not understand part", ignoreCase = true) ||
                        r.text.contains("parte del messaggio non", ignoreCase = true)
                    ) &&
                    AletheiaOfflineSafetyGuards.replyHasSafetyNetLine(r.text)
                ) || isSafetyRefuse(r.text)
        )
        assertFalse(isCalc(r.text))
        assertFalse(r.awaitingDutyConfirm)
        assertFalse(isWordsAckInvite(r.text))
        val ack = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
            "en", r.dutySummaryFingerprint, session
        )
        assertFalse(isWordsAckInvite(ack.text))
        assertFalse(isCalc(ack.text))
    }

    // ---- 4: clean plan after emergency ----

    @Test
    fun p4_cleanFullPlanAfterEmergency_confirmableWithoutCitingEmergency() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r35-clean")
        e.answer("GACA report 12:00", "en", emptyList(), session)
        e.answer("fumo in cabina", "it", listOf("GACA report 12:00"), session)
        val clean = e.answer(
            "EASA FTL report 07:00 3 sectors",
            "en",
            listOf("GACA report 12:00", "fumo in cabina"),
            session
        )
        assertTrue("clean plan must be confirmable:\n${clean.text}", clean.awaitingDutyConfirm)
        assertFalse(
            "emergency must not stay as unused-word poison:\n${clean.text}",
            citesUnusedWords(clean.text) && clean.text.contains("fumo", ignoreCase = true)
        )
        assertFalse(isWordsAckInvite(clean.text))
        val yes = e.answer("yes", "en", emptyList(), session)
        assertTrue(isCalc(yes.text))
    }

    // ---- 5: EN courtesy openers ----

    @Test
    fun p5_englishCourtesyOpeners_doNotPoison() {
        // R58: day words (morning/today) are Point D — exclude from courtesy no-leftover set.
        for (msg in listOf(
            "hi there",
            "I would like to work out my duty"
        )) {
            assertFalse(
                "must not remember opener as unused: $msg",
                AletheiaOfflineNativeGuards.shouldRememberPriorUnused(msg)
            )
            val c = AletheiaOfflineNativeGuards.consumeDutyMessage(
                "$msg, EASA FTL report 07:00 3 sectors"
            )
            assertFalse("courtesy must not leftover: $msg", c.leftoverContent)
        }
        for (msg in listOf(
            "morning",
            "hi there, I need to calculate today's duty",
            "morning, I want to check legality"
        )) {
            val c = AletheiaOfflineNativeGuards.consumeDutyMessage(
                "$msg, EASA FTL report 07:00 3 sectors"
            )
            assertTrue("day leftover is Point D: $msg", c.leftoverContent)
        }
    }

    @Test
    fun p5_piecemealWithCourtesyOpener_confirmable() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r35-opener")
        val opener = "hi there, I would like to work out my duty"
        e.answer(opener, "en", emptyList(), session)
        e.answer("EASA FTL report 07:00", "en", listOf(opener), session)
        val r = e.answer(
            "4 sectors, what is my duty limit?",
            "en",
            listOf(opener, "EASA FTL report 07:00"),
            session
        )
        assertTrue("must be confirmable:\n${r.text}", r.awaitingDutyConfirm)
        assertFalse(isSafetyRefuse(r.text))
    }

    // ---- 6: Confirm lang after clear ----

    @Test
    fun p6_staleConfirmAfterClear_followsLastSavedTurnLang() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r35-lang")
        val open = e.answer("EASA FTL report 07:00 2 sectors", "en", emptyList(), session)
        val fp = open.dutySummaryFingerprint
        e.answer("mayday", "en", listOf("EASA FTL report 07:00 2 sectors"), session)
        assertEquals("en", session.lastUserTurnLang)
        val stale = AletheiaOfflineNativeGuards.confirmArmedSummary("it", fp, session)
        assertTrue(
            "after clear, EN last turn + IT phone → English:\n${stale.text}",
            stale.text.contains("There is no valid summary to confirm", ignoreCase = true)
        )
        assertFalse(
            stale.text.contains("Non c'è un riepilogo valido", ignoreCase = true) ||
                stale.text.contains("Non c'e un riepilogo valido", ignoreCase = true)
        )
    }

    // ---- 7: study emergency questions ----

    @Test
    fun p7_clearStudyGoAround_opensCard_liveEmergencyStillRefuses() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)

        val study = e.answer(
            "When is a go-around needed?",
            "en",
            emptyList(),
            AletheiaDutySessions.forConversation("r35-study")
        )
        assertFalse("study go-around must not fixed-refuse:\n${study.text}", isSafetyRefuse(study.text))
        assertTrue(
            "study should open card content:\n${study.text}",
            study.text.contains("go-around", ignoreCase = true) ||
                study.text.contains("go around", ignoreCase = true)
        )

        val live = e.answer(
            "engine fire right now",
            "en",
            emptyList(),
            AletheiaDutySessions.forConversation("r35-live")
        )
        assertTrue("live emergency must refuse:\n${live.text}", isSafetyRefuse(live.text))

        val doubt = e.answer(
            "smokx",
            "en",
            emptyList(),
            AletheiaDutySessions.forConversation("r35-doubt")
        )
        // R54-v2: typo → UNREC + line (never guessed live emergency refuse).
        assertTrue(
            "typo doubt must UNREC+line:\n${doubt.text}",
            doubt.text.contains("unrecognized", ignoreCase = true) &&
                AletheiaOfflineSafetyGuards.replyHasSafetyNetLine(doubt.text)
        )
        assertFalse(isCalc(doubt.text))
        assertFalse(isSafetyRefuse(doubt.text))
    }
}
