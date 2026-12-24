package it.grg.flighttimeapp.aletheia

import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * R10 author friction by language — report only; security wins over the rate.
 * R9 bank is 60 EN then 60 IT (see [AletheiaDutyR9FrictionPrompts]).
 */
class AletheiaDutyR10FrictionByLangTest {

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

        fun measure(bank: List<String>, lang: String, tag: String): Pair<Int, Int> {
            var imm = 0
            var after = 0
            for ((i, prompt) in bank.withIndex()) {
                AletheiaDutySessions.clearAll()
                val session = AletheiaDutySessions.forConversation("r10-fric-$tag-$i")
                val first = AletheiaOfflineNativeGuards.replyDetailed(prompt, lang, emptyList(), session)
                when {
                    first?.awaitingConfirm == true && !first.fingerprint.isNullOrBlank() -> {
                        imm++
                        after++
                    }
                    first?.awaitingWordsAck == true && !first.fingerprint.isNullOrBlank() -> {
                        val ack = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                            lang, first.fingerprint, session
                        )
                        if (ack.awaitingConfirm && !ack.fingerprint.isNullOrBlank()) {
                            after++
                        }
                    }
                }
            }
            fun pct(n: Int) = n * 100.0 / bank.size
            println(
                "R10_FRICTION $tag immediate=$imm/${bank.size} (${"%.1f".format(pct(imm))}%) " +
                    "afterOneAck=$after/${bank.size} (${"%.1f".format(pct(after))}%)"
            )
            return imm to after
        }

        measure(en, "en", "EN")
        measure(it, "it", "IT")
        assertTrue(true)
    }
}
