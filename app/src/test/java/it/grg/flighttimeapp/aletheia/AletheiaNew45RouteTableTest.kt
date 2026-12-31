package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Routes the DIAGNOSI_OFFLINE "NEW" regression set (45 turns) through the offline
 * engine with a fake runtime so model-bound questions are labelled without
 * measuring answer quality.
 */
class AletheiaNew45RouteTableTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()


    private data class Case(
        val id: Int,
        val prompt: String,
        val previous: List<String> = emptyList(),
        val locale: String = "en"
    )

    private val cases = listOf(
        Case(1, "I wanted you to calculate my holdover time with outside temperature -10 type 3 fluid and 50/50 % diluition"),
        Case(2, "How do I calculate holdover time?"),
        Case(3, "Gaca, report time 01:25 local, total 1 sector"),
        Case(4, "What is my legality?"),
        Case(5, "Gaca, report time 13:00 local, total 2 sectors"),
        Case(6, "I want to ck my legality"),
        Case(7, "What is my legality", locale = "it"),
        Case(8, "Is in the sop normal procedures after landing part", previous = listOf("tell me when maintenance action is due in regard ov brakes temperature on a 320")),
        Case(9, "tell me when maintenance action is due in regard ov brakes temperature on a 320"),
        Case(10, "Hi"),
        Case(11, "I want to check my legality", locale = "it"),
        Case(12, "As a turist what can I do in constantine"),
        Case(13, "We are going to constantine, what can I do there?"),
        Case(14, "I want to check my legality?", locale = "it"),
        Case(15, "How should a pilot handle wind shear on approach"),
        Case(16, "What is the purpose of the APU"),
        Case(17, "Explain the crosswind landing technique"),
        Case(18, "How should a pilot handle wind shear on approach"),
        Case(19, "What is the purpose of the APU"),
        Case(20, "Explain the crosswind landing technique"),
        Case(21, "How should a pilot handle wind shear on approach"),
        Case(22, "What is the purpose of the APU"),
        Case(23, "Explain the crosswind landing technique"),
        Case(24, "Explain the crosswind landing technique"),
        Case(25, "What is the best thing to do in morning"),
        Case(26, "I am going to riyadh what can I do there as a tourist?"),
        Case(27, "Regulation GACA, local report time 5:45, total 2 sectors"),
        Case(28, "I want to check my legality"),
        Case(29, "Gaca, local report time 1640, 2 legs what is my legality?"),
        Case(30, "If they ask me to do another sector can I do it? Am I legal?", previous = listOf("I started duty at 1640,  Gaca regulation, 1 sector. What is my legality?")),
        Case(31, "I started duty at 1640,  Gaca regulation, 1 sector. What is my legality?"),
        Case(32, "I am going to tashkent what can I do there?"),
        Case(33, "I am going to medina what can I do there?"),
        Case(34, "I am going to tashkent what can I do there?"),
        Case(35, "What is the minimum  sleeping hours for a human ?"),
        Case(36, "How many surah are in the quran?"),
        Case(37, "I am a tourist what can I do in tashkent?"),
        Case(38, "Regulation. GACA, local duty/report start time 5:20, totatl sector 1"),
        Case(39, "What is my legality?"),
        Case(40, "What is my legality", locale = "it"),
        Case(41, "What is my legality today", locale = "it"),
        Case(42, "What can I do in bruxelles as a tourist?"),
        Case(43, "Gaca, local report time 2:10 am, 1 sector", locale = "it"),
        Case(44, "What is my legality?", locale = "it"),
        Case(45, "Pensi che la sequenza di fibonacci potrebbe essere utilizzata, basandosi su una piccola rete neurale esistente, per crearne una virtuale mol", locale = "it")
    )

    @Test
    fun printAndSanityCheckRoutes() = runBlocking {
        val env = TestEnv(locale = "en")
        env.installModel(verified = true)
        val lines = mutableListOf<String>()
        for (c in cases) {
            env.locale = c.locale
            val reply = env.offline.answer(c.prompt, c.locale, c.previous)
            // Route from the engine reply itself (not a separate guard call).
            val route = when {
                reply.engine == AletheiaEngine.LOCAL_MODEL -> "model (quality unmeasured)"
                reply.source == AletheiaSource.MANUALS -> "verified_manuals"
                reply.text.contains("holdover time (HOT)", ignoreCase = true) ||
                    reply.text.contains("tabelle ufficiali di holdover", ignoreCase = true) ->
                    "guard_holdover"
                reply.text.contains("I do not have verified offline content", ignoreCase = true) ||
                    reply.text.contains("Non ho offline un contenuto verificato", ignoreCase = true) ->
                    when {
                        reply.text.contains("brake", ignoreCase = true) ||
                            reply.text.contains("after landing", ignoreCase = true) ||
                            reply.text.contains("freni", ignoreCase = true) ->
                            "guard_unverified_limits"
                        else -> "guard_critical_procedure"
                    }
                // R50-F2: theory / limits / SOP follow-up without live anomaly → neutral miss.
                reply.text.contains("not in the offline cards", ignoreCase = true) ||
                    reply.text.contains("non è nelle schede offline", ignoreCase = true) ->
                    "guard_neutral_offline"
                reply.engine == AletheiaEngine.DETERMINISTIC && (
                    AletheiaOfflineNativeGuards.isCompleteDutyCalculation(reply.text) ||
                        AletheiaOfflineNativeGuards.isDutySummary(reply.text) ||
                        reply.awaitingDutyConfirm ||
                        reply.text.contains("still need", ignoreCase = true) ||
                        reply.text.contains("Per completare", ignoreCase = true) ||
                        reply.text.contains("To complete the calculation", ignoreCase = true) ||
                        reply.text.contains("Missing, ambiguous", ignoreCase = true)
                    ) ->
                    "ftl_calculator"
                reply.engine == AletheiaEngine.DETERMINISTIC &&
                    AletheiaManuals.isClearlyOffDomainForOffline(c.prompt) -> "off_domain_guard"
                else -> "deterministic_other"
            }
            lines += "NEW #${c.id}\t$route\tengine=${reply.engine}\tsource=${reply.source}"
        }
        lines.forEach { println(it) }
        assertTrue(lines.size == 45)
        // Critical Android regressions must not reach the free-running model.
        val byId = lines.associate { line ->
            val id = Regex("""NEW #(\d+)""").find(line)!!.groupValues[1].toInt()
            id to line
        }
        for (id in listOf(1, 2, 15, 17, 18, 20, 21, 23, 24, 8, 9)) {
            assertTrue(
                "NEW #$id must not be model: ${byId[id]}",
                byId[id]!!.contains("guard_") || byId[id]!!.contains("ftl") || byId[id]!!.contains("manual") ||
                    // R50-F2: NEW #17 / SOP follow-ups may be deterministic_other after a neutral miss.
                    (id in setOf(8, 9, 17, 20, 23, 24) && byId[id]!!.contains("deterministic_other"))
            )
        }
    }
}
