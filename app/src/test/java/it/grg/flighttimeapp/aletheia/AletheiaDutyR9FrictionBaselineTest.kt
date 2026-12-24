package it.grg.flighttimeapp.aletheia

import org.junit.Assert.assertTrue
import org.junit.Test

/** Baseline BEFORE R9 ack/elision fixes — immediate confirmable only. */
class AletheiaDutyR9FrictionBaselineTest {
    @Test
    fun baselineImmediateConfirmableRate() {
        val prompts = AletheiaDutyR9FrictionPrompts.prompts
        assertTrue("need >= 120 prompts, got ${prompts.size}", prompts.size >= 120)
        var ok = 0
        val blocked = mutableListOf<String>()
        for (p in prompts) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r9-base-${p.hashCode()}")
            val reply = AletheiaOfflineNativeGuards.replyDetailed(p, "it", emptyList(), session)
            if (reply?.awaitingConfirm == true && !reply.fingerprint.isNullOrBlank()) {
                ok++
            } else {
                blocked.add("$p => ${reply?.text?.take(80)}")
            }
        }
        val rate = ok * 100.0 / prompts.size
        println("R9_BASELINE immediate=$ok/${prompts.size} (${"%.1f".format(rate)}%)")
        blocked.take(40).forEach { println("BLOCKED: $it") }
        // Do not assert a pass threshold — this is measurement only.
        assertTrue(true)
    }
}
