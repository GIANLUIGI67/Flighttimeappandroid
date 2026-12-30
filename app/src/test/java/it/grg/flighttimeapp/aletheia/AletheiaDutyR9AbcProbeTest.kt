package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** R9 A/B/C — A not reproduced on Android; B and C must hold. */
class AletheiaDutyR9AbcProbeTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
    }

    @Test
    fun a_holdoverThenDutyThenYes_showsSummaryBeforeConfirm() = runBlocking {
        // R38-S1 assertion change: soft holdover leftovers are open-class — they do not
        // unlock Confirm by cite. After the fixed unrecognized/wipe, a clean plan alone
        // shows confirmable summary before yes (healthy path preserved without inventeds).
        val env = TestEnv()
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        val session = AletheiaDutySessions.forConversation("r9-a")
        engine.answer("holdover time for type IV?", "en", emptyList(), session)
        var duty = engine.answer(
            "GACA report 07:10 2 sectors",
            "en",
            listOf("holdover time for type IV?"),
            session
        )
        if (!duty.awaitingDutyConfirm) {
            val clean = "GACA report 07:10 2 sectors"
            duty = engine.answer(clean, "en", emptyList(), session)
            if (!duty.awaitingDutyConfirm) {
                duty = engine.answer(clean, "en", emptyList(), session)
            }
        }
        assertTrue(
            "duty after holdover (clean rewrite if needed) must show confirmable summary:\n${duty.text}",
            duty.awaitingDutyConfirm && !duty.dutySummaryFingerprint.isNullOrBlank()
        )
        assertTrue(session.isArmedFingerprint(duty.dutySummaryFingerprint))
        val yes = engine.answer("yes", "en", emptyList(), session)
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text))
    }

    @Test
    fun b_factorSurvivesOtherReply_thenBlocksConfirm() = runBlocking {
        val env = TestEnv()
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        // R40-Q1: reply cites closed-vocab factor labels only — [sessionNeedle, replyLabel].
        val cases = listOf(
            // R43-W4: holdover now full-wipes — factor survival is covered by non-holdover
            // mixes below (third-pilot off-topic / limits+riserva).
            // R49-E3: smoke+standby is LIVE_EMERGENCY — factor is NOT re-injected as
            // blocking pending (see R10 s2 / R49 e3). Kept out of this loop.
            Triple(
                "third pilot on board, what is the capital of France?",
                "pilot",
                "augmented crew"
            ),
            Triple("limite vento al traverso e riserva aeroportuale", "riserva", "standby/reserve")
        )
        for ((p, sessionNeedle, replyLabel) in cases) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r9-b-${sessionNeedle}")
            val first = engine.answer(p, "it", emptyList(), session)
            assertNotNull(first.text)
            assertTrue(
                "factor must be pending after other reply [$p]: note=${session.pendingBlockingNote}",
                session.pendingBlockingNote.orEmpty().contains(sessionNeedle, ignoreCase = true)
            )
            assertTrue(
                "factor must be recognized (no words-ack exit) [$p]",
                session.pendingBlockingIsRecognizedFactor
            )
            val duty = AletheiaOfflineNativeGuards.replyDetailed(
                "GACA report 07:10 2 sectors",
                "en",
                listOf(p),
                session
            )
            assertFalse(
                "must not confirm while factor remembered [$p]:\n${duty?.text}",
                duty?.awaitingConfirm == true
            )
            assertFalse(
                "must not offer words-ack for recognized factor [$p]",
                duty?.awaitingWordsAck == true
            )
            assertTrue(
                "summary must cite canonical factor [$p]:\n${duty?.text}",
                duty?.text.orEmpty().contains(replyLabel, ignoreCase = true) ||
                    duty?.text.orEmpty().contains("recognized duty factor", ignoreCase = true) ||
                    duty?.text.orEmpty().contains("not covered", ignoreCase = true)
            )
        }
    }

    @Test
    fun c_factorAbbreviations_recognizedNoWordsAck() {
        val factorAbbr = listOf("aug", "sby", "stby", "ext", "acm", "spl", "pos", "dhd", "unk", "tbd")
        for (abbr in factorAbbr) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r9-c-$abbr")
            val r = AletheiaOfflineNativeGuards.replyDetailed(
                "EASA FTL start 14:05 3 sectors, $abbr",
                "en",
                emptyList(),
                session
            )
            assertFalse("must not confirm with $abbr:\n${r?.text}", r?.awaitingConfirm == true)
            assertFalse("must not words-ack for factor abbr $abbr", r?.awaitingWordsAck == true)
            assertTrue(
                "must remember $abbr as recognized factor",
                session.pendingBlockingIsRecognizedFactor
            )
            // R40-Q1: cite closed-vocab labels / fixed uncovered phrase — never echo abbr.
            val text = r?.text.orEmpty()
            assertTrue(
                "must cite canonical factor for $abbr:\n$text",
                text.contains("augmented crew", ignoreCase = true) ||
                    text.contains("standby/reserve", ignoreCase = true) ||
                    text.contains("split duty/rest", ignoreCase = true) ||
                    text.contains("WOCL", ignoreCase = true) ||
                    text.contains("recognized duty factor", ignoreCase = true) ||
                    text.contains("not covered", ignoreCase = true) ||
                    text.contains("non è coperto", ignoreCase = true)
            )
            // Word-boundary: «aug» must not appear as a free token (still OK inside «augmented»).
            assertFalse(
                "must NOT echo raw abbr token $abbr:\n$text",
                Regex("""\b${Regex.escape(abbr)}\b""", RegexOption.IGNORE_CASE).containsMatchIn(text)
            )
        }
        // R57 PARTI v2 / R55 form: open-class unrecognized (xyz) → never confirmable;
        // fixed rewrite / v2 body; never words-ack unlock; never echo.
        AletheiaDutySessions.clearAll()
        val session = AletheiaDutySessions.forConversation("r9-c-xyz")
        val xyz = AletheiaOfflineNativeGuards.replyDetailed(
            "EASA FTL start 14:05 3 sectors, xyz",
            "en",
            emptyList(),
            session
        )
        assertFalse(xyz?.awaitingConfirm == true)
        assertFalse(
            "R38-S1: xyz must not offer words-ack:\n${xyz?.text}",
            xyz?.awaitingWordsAck == true
        )
        assertTrue(
            "fixed unrecognized / PARTI v2 rewrite:\n${xyz?.text}",
            xyz!!.text.contains("unrecognized words", ignoreCase = true) ||
                xyz.text.contains("do not recognise", ignoreCase = true) ||
                xyz.text.contains("non riconosco", ignoreCase = true) ||
                xyz.text.contains("parole non riconosciute", ignoreCase = true) ||
                AletheiaOfflineNativeGuards.replyHasPartiNonCapiteV2Body(xyz.text)
        )
        assertFalse(
            "must NOT echo open-class leftover «xyz»:\n${xyz.text}",
            Regex("""\bxyz\b""", RegexOption.IGNORE_CASE).containsMatchIn(xyz.text)
        )
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(xyz.text))
        assertFalse(session.pendingBlockingIsRecognizedFactor)
    }
}
