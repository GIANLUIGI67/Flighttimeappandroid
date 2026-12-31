package it.grg.flighttimeapp.aletheia

import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * R11 author friction by language — report only; phrases are the author's (R9 bank).
 * Two separate rates: immediate, and only after one words-ack tap (not summed).
 */
class AletheiaDutyR11FrictionByLangTest {

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
    }

    @Test
    fun frictionByLanguage_immediateAndAfterOneAck() {
        val prompts = AletheiaDutyR9FrictionPrompts.prompts
        assertTrue("need >= 120 prompts, got ${prompts.size}", prompts.size >= 120)
        val en = prompts.take(60)
        val it = prompts.drop(60)
        assertTrue(en.size == 60 && it.size == 60)

        fun measure(bank: List<String>, lang: String, tag: String) {
            var imm = 0
            var afterOnly = 0
            for ((i, prompt) in bank.withIndex()) {
                AletheiaDutySessions.clearAll()
                val session = AletheiaDutySessions.forConversation("r11-fric-$tag-$i")
                val first = AletheiaOfflineNativeGuards.replyDetailed(prompt, lang, emptyList(), session)
                when {
                    first?.awaitingConfirm == true && !first.fingerprint.isNullOrBlank() -> {
                        imm++
                    }
                    first?.awaitingWordsAck == true && !first.fingerprint.isNullOrBlank() -> {
                        val ack = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                            lang, first.fingerprint, session
                        )
                        if (ack.awaitingConfirm && !ack.fingerprint.isNullOrBlank()) {
                            afterOnly++
                        }
                    }
                }
            }
            fun pct(n: Int) = n * 100.0 / bank.size
            println(
                "R11_FRICTION $tag immediate=$imm/${bank.size} (${"%.1f".format(pct(imm))}%) " +
                    "afterOneAckOnly=$afterOnly/${bank.size} (${"%.1f".format(pct(afterOnly))}%)"
            )
        }

        measure(en, "en", "EN")
        measure(it, "it", "IT")
        assertTrue(true)
    }
}
