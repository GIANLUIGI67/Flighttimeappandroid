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
        val prompts = AletheiaDutyR9FrictionPrompts.prompts
        assertTrue("need >= 120 prompts, got ${prompts.size}", prompts.size >= 120)
        var immediate = 0
        var afterAck = 0
        val stillBlocked = mutableListOf<String>()
        for (p in prompts) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r9-after-${p.hashCode()}")
            val reply = AletheiaOfflineNativeGuards.replyDetailed(p, "it", emptyList(), session)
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
                else -> stillBlocked.add("$p => ${reply?.text?.take(80)}")
            }
        }
        val immRate = immediate * 100.0 / prompts.size
        val ackRate = afterAck * 100.0 / prompts.size
        println(
            "R9_AFTER immediate=$immediate/${prompts.size} (${"%.1f".format(immRate)}%) " +
                "afterOneAck=$afterAck/${prompts.size} (${"%.1f".format(ackRate)}%)"
        )
        stillBlocked.take(30).forEach { println("STILL: $it") }
        // Soft floor: method change must lift the one-tap rate well above the ~45% baseline.
        assertTrue(
            "after one ack must be majority confirmable, got $afterAck/${prompts.size}",
            afterAck >= prompts.size * 80 / 100
        )
    }
}
