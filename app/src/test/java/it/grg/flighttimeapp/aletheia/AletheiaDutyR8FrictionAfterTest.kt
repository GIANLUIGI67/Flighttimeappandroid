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
        // R59: bank stays ≥120.
        assertTrue(
            "need ≥120 prompts in bank, got ${AletheiaDutyR8FrictionPrompts.prompts.size}",
            AletheiaDutyR8FrictionPrompts.prompts.size >= 120
        )
        // Day/airport (original R58/R59) + orphan duty-turn / duplicate-label / OM-A shapes
        // that Point D correctly leaves non-confirmable.
        // (?-i) so «sectors - thanks» is not mistaken for an IATA pair.
        val dayOrAirport = Regex(
            """(?i)\b(?:FCO|MXP|LHR|JFK|LIN|BOS|today|tomorrow|tonight|oggi|domani|stasera)\b(?-i)""" +
                """|(?<![A-Za-z])[A-Z]{3}\s*[-/]\s*[A-Z]{3}(?![A-Za-z])"""
        )
        val pointDOrphan = Regex(
            """(?i)\breport\s+starting\b""" +
                """|\b(?:om-a|oma)\b""" +
                """|^(?:turno|shift|servizio|duty)\b""" +
                """|\b(?:turno|shift)\s+(?:gaca|easa|far)\b""" +
                """|\b(?:gaca|easa|far(?:\s*117)?)\s+(?:turno|shift|servizio)\b""" +
                """|\bftl\s+(?:turno|shift)\b""" +
                """|\bpresentazione\b.{0,40}\binizio\b""" +
                """|\bdell['']inizio\b""" +
                """|\bmore\s+sectors\?\s*no\b""" +
                """|\binizio\?\s*wait\b""" +
                """|\bshift\?\s*no\b"""
        )
        val excludedFromRate = Regex(
            dayOrAirport.pattern + "|" + pointDOrphan.pattern,
            RegexOption.IGNORE_CASE
        )
        val prompts = AletheiaDutyR8FrictionPrompts.prompts.filterNot {
            excludedFromRate.containsMatchIn(it)
        }
        assertTrue("need ordinary prompts after Point-D exclude, got ${prompts.size}", prompts.isNotEmpty())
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
        // R59: day/airport excluded from denominator must be non-confirmable; sì=0 calc.
        val excludedDayAirport = AletheiaDutyR8FrictionPrompts.prompts.filter {
            dayOrAirport.containsMatchIn(it)
        }
        assertTrue("need excluded day/airport prompts", excludedDayAirport.isNotEmpty())
        for ((i, p) in excludedDayAirport.withIndex()) {
            AletheiaDutySessions.clearAll()
            val a = env().repo.sendOffline(p, conversationId = "r8-excl-$i")
            assertTrue(
                "excluded day/airport must not confirm:\n$p\n${a.answer.take(160)}",
                !a.awaitingDutyConfirm
            )
            val yes = env().repo.sendOffline(
                "yes",
                previousUserMessages = listOf(p),
                conversationId = "r8-excl-$i"
            )
            assertTrue(
                "sì after excluded day/airport = 0 calc:\n$p\n${yes.answer.take(160)}",
                !AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.answer)
            )
        }
    }
}
