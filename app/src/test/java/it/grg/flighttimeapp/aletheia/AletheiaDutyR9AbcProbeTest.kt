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
        // A did not reproduce as a phantom confirm: Android shows a confirmable summary
        // before "yes". Guard the healthy path.
        val env = TestEnv()
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        val session = AletheiaDutySessions.forConversation("r9-a")
        engine.answer("holdover time for type IV?", "en", emptyList(), session)
        val duty = engine.answer(
            "GACA report 07:10 2 sectors",
            "en",
            listOf("holdover time for type IV?"),
            session
        )
        assertTrue(
            "duty after holdover must show confirmable summary:\n${duty.text}",
            duty.awaitingDutyConfirm && !duty.dutySummaryFingerprint.isNullOrBlank()
        )
        assertTrue(session.isArmedFingerprint(duty.dutySummaryFingerprint))
        val yes = engine.answer(
            "yes",
            "en",
            listOf("holdover time for type IV?", "GACA report 07:10 2 sectors"),
            session
        )
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text))
    }

    @Test
    fun b_factorSurvivesOtherReply_thenBlocksConfirm() = runBlocking {
        val env = TestEnv()
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        val cases = listOf(
            // R35/R36: holdover mix keeps factor survival without an emergency wipe.
            "holdover time for type II e siamo in standby" to "standby",
            // R36: original smoke+standby restored as an additional case — emergency refuse
            // strips smoke but maintains the recognized standby factor.
            "fumo in cabina e siamo in standby" to "standby",
            "third pilot on board, what is the capital of France?" to "pilot",
            "limite vento al traverso e riserva aeroportuale" to "riserva"
        )
        for ((p, needle) in cases) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r9-b-${needle}")
            val first = engine.answer(p, "it", emptyList(), session)
            assertNotNull(first.text)
            assertTrue(
                "factor must be pending after other reply [$p]: note=${session.pendingBlockingNote}",
                session.pendingBlockingNote.orEmpty().contains(needle, ignoreCase = true)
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
                "summary must cite factor [$p]:\n${duty?.text}",
                duty?.text.orEmpty().contains(needle, ignoreCase = true)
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
            assertTrue(
                r?.text.orEmpty().contains(abbr, ignoreCase = true)
            )
        }
        // Other 3-letter groups remain unrecognized words (words-ack OK when fields complete).
        AletheiaDutySessions.clearAll()
        val session = AletheiaDutySessions.forConversation("r9-c-xyz")
        val xyz = AletheiaOfflineNativeGuards.replyDetailed(
            "EASA FTL start 14:05 3 sectors, xyz",
            "en",
            emptyList(),
            session
        )
        assertFalse(xyz?.awaitingConfirm == true)
        assertTrue("xyz is unrecognized → words-ack:\n${xyz?.text}", xyz?.awaitingWordsAck == true)
        assertFalse(session.pendingBlockingIsRecognizedFactor)
    }
}
