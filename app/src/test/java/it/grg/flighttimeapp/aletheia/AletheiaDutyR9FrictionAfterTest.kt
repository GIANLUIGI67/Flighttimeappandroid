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
        // R41: closed hand-curated allowlist only (HermitDave removed — license + safety).
        // Metric = immediate Confirm + one courtesy words-ack tap. Floor restored to ≥55%
        // (R39 closed-vocab baseline); open-class inventeds stay in s1Fixed (S1).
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
                    text.contains("non riconosco", ignoreCase = true) ||
                    text.contains("unrecognized words", ignoreCase = true) ||
                    text.contains("parole non riconosciute", ignoreCase = true) -> {
                    s1Fixed++
                }
                else -> stillBlocked.add("$p => ${text.take(80)}")
            }
        }
        val confirmablePath = afterAck
        println(
            "R9_AFTER immediate=$immediate afterOneAck=$afterAck s1Fixed=$s1Fixed " +
                "confirmablePath=$confirmablePath/${prompts.size} still=${stillBlocked.size}"
        )
        stillBlocked.take(30).forEach { println("STILL: $it") }
        assertTrue(
            "R41: closed-allowlist immediate+one-tap confirmable must cover ≥55% " +
                "(got $confirmablePath/${prompts.size}; s1Fixed=$s1Fixed; " +
                "HermitDave lexicon removed — no CC-BY-SA / unsafe Damerau gate)",
            confirmablePath >= prompts.size * 55 / 100
        )
        assertTrue(
            "must not leave a large unexplained residue (got ${stillBlocked.size})",
            stillBlocked.size <= prompts.size * 45 / 100
        )
    }
}
