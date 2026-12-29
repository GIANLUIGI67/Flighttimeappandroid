package it.grg.flighttimeapp.aletheia

import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * R9 friction after acknowledgment + reading fixes.
 * Reports two rates: immediately confirmable, and confirmable after one words-ack tap.
 */
class AletheiaDutyR9FrictionAfterTest {

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
    }

    @Test
    fun afterImmediateAndOneTapRates() {
        // R38-S1: open-class leftovers no longer unlock via words-ack — they get the fixed
        // unrecognized rewrite (safe non-calc). Courtesy-only leftovers still one-tap.
        // Floor counts immediate + courtesy-ack + S1 fixed-unrecognized as handled safely.
        val prompts = AletheiaDutyR9FrictionPrompts.prompts
        assertTrue("need >= 120 prompts, got ${prompts.size}", prompts.size >= 120)
        var immediate = 0
        var afterAck = 0
        var s1Fixed = 0
        val stillBlocked = mutableListOf<String>()
        for (p in prompts) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r9-after-${p.hashCode()}")
            val reply = AletheiaOfflineNativeGuards.replyDetailed(p, "it", emptyList(), session)
            val text = reply?.text.orEmpty()
            when {
                reply?.awaitingConfirm == true && !reply.fingerprint.isNullOrBlank() -> {
                    immediate++
                    afterAck++
                }
                reply?.awaitingWordsAck == true && !reply.fingerprint.isNullOrBlank() -> {
                    val ack = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                        "it", reply.fingerprint, session
                    )
                    if (ack.awaitingConfirm && !ack.fingerprint.isNullOrBlank()) {
                        afterAck++
                    } else {
                        stillBlocked.add("$p => ack failed: ${ack.text.take(80)}")
                    }
                }
                text.contains("do not recognise", ignoreCase = true) ||
                    text.contains("non riconosco", ignoreCase = true) -> {
                    s1Fixed++
                }
                else -> stillBlocked.add("$p => ${text.take(80)}")
            }
        }
        val handled = afterAck + s1Fixed
        println(
            "R9_AFTER immediate=$immediate afterOneAck=$afterAck s1Fixed=$s1Fixed " +
                "handled=$handled/${prompts.size} still=${stillBlocked.size}"
        )
        stillBlocked.take(30).forEach { println("STILL: $it") }
        assertTrue(
            "R38-S1: immediate+courtesy-ack+fixed-unrecognized must cover ≥80% " +
                "(got $handled/${prompts.size})",
            handled >= prompts.size * 80 / 100
        )
        assertTrue(
            "must not leave a large unexplained residue (got ${stillBlocked.size})",
            stillBlocked.size <= prompts.size * 20 / 100
        )
    }
}
