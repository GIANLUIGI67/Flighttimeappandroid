package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * R8 friction AFTER vocab/contraction/limit fixes — same 120 prompts written before changes.
 * Author measure on own phrases (≥90%), not independent proof.
 */
class AletheiaDutyR8FrictionAfterTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()

    @Before
    fun wipe() {
        AletheiaDutySessions.clearAll()
    }

    private fun env() = TestEnv().also { it.prefs.consentAnswered = true }

    @Test
    fun friction_afterVocab_atLeast90Percent() = runBlocking {
        val prompts = AletheiaDutyR8FrictionPrompts.prompts
        assertTrue(prompts.size >= 120)
        var ok = 0
        val misses = mutableListOf<String>()
        for ((i, p) in prompts.withIndex()) {
            AletheiaDutySessions.clearAll()
            val a = env().repo.sendOffline(p, conversationId = "r8-after-$i")
            if (a.awaitingDutyConfirm) ok++ else misses += "$p => ${a.answer.take(120)}"
        }
        val rate = ok.toDouble() / prompts.size
        println("R8 FRICTION AFTER: $ok/${prompts.size} = ${"%.1f".format(rate * 100)}%")
        misses.take(50).forEach { println("  MISS: $it") }
        assertTrue(
            "friction after vocab must be ≥90% (got ${"%.1f".format(rate * 100)}% = $ok/${prompts.size})",
            rate >= 0.90
        )
    }
}
