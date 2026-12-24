package it.grg.flighttimeapp.aletheia
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
class AletheiaDutyR8BaselineFrictionTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()

    @Before fun wipe() { AletheiaDutySessions.clearAll() }
    private fun env() = TestEnv().also { it.prefs.consentAnswered = true }
    @Test fun baseline_beforeVocabChanges() = runBlocking {
        val prompts = AletheiaDutyR8FrictionPrompts.prompts
        assertTrue(prompts.size >= 120)
        var ok = 0
        val misses = mutableListOf<String>()
        for ((i, p) in prompts.withIndex()) {
            AletheiaDutySessions.clearAll()
            val a = env().repo.sendOffline(p, conversationId = "r8-base-$i")
            if (a.awaitingDutyConfirm) ok++ else misses += "$p => ${a.answer.take(100)}"
        }
        val rate = ok.toDouble() / prompts.size
        println("R8 FRICTION BASELINE (before vocab): $ok/${prompts.size} = ${"%.1f".format(rate * 100)}%")
        misses.take(40).forEach { println("  MISS: $it") }
        // Do not assert rate here — baseline measurement only
    }
}
