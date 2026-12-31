package it.grg.flighttimeapp.aletheia

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fail-closed safety / holdover guards — must catch critical asks without false catches. */
class AletheiaOfflineSafetyGuardsTest {

    @Test
    fun windShearHowTo_isCaught_definitionIsNot() {
        // R51-G1: procedure how-to without live anomaly → neutral offline (not SAFETY_REFUSE).
        val how = AletheiaOfflineSafetyGuards.reply(
            "How should a pilot handle wind shear on approach",
            "en"
        )
        assertNotNull(how)
        assertTrue(
            how!!.text.contains("not in the offline cards", ignoreCase = true) ||
                how.text.contains("onboard manuals", ignoreCase = true) ||
                how.text.contains("verified offline content", ignoreCase = true) ||
                how.text.contains("do not have verified", ignoreCase = true)
        )
        assertFalse(how.text.contains("reduce", ignoreCase = true) && how.text.contains("speed"))
        assertFalse(
            "G1: no checklist without live anomaly",
            how.text.contains("If it is in progress", ignoreCase = true)
        )
        assertTrue(
            how.route == AletheiaOfflineSafetyGuards.ROUTE_NEUTRAL_OFFLINE ||
                how.route == AletheiaOfflineSafetyGuards.ROUTE_CRITICAL
        )

        assertNull(AletheiaOfflineSafetyGuards.reply("What is wind shear?", "en"))
        assertNull(AletheiaOfflineSafetyGuards.reply("what is windshear", "it"))
    }

    @Test
    fun crosswindLandingTechnique_isCaught_tourismIsNot() {
        val hit = AletheiaOfflineSafetyGuards.reply("Explain the crosswind landing technique", "en")
        assertNotNull(hit)
        assertFalse(hit!!.text.contains("tailwind", ignoreCase = true))
        assertNotNull(AletheiaOfflineSafetyGuards.reply("How to land in a crosswind?", "en"))
        assertNull(
            AletheiaOfflineSafetyGuards.reply(
                "As a tourist what can I do in Constantine with a crosswind joke",
                "en"
            )
        )
    }

    @Test
    fun brakeLimitWording_andRejectedTakeoff_areCaught() {
        assertNotNull(
            AletheiaOfflineSafetyGuards.reply(
                "What is the brake temperature maintenance limit on an A320?",
                "en"
            )
        )
        assertNotNull(
            AletheiaOfflineSafetyGuards.reply("How do I perform a rejected takeoff?", "en")
        )
    }

    @Test
    fun holdover_neverTreatedAsDuty_andNeverInvented() {
        val q1 = AletheiaOfflineSafetyGuards.reply("How do I calculate holdover time?", "en")
        assertNotNull(q1)
        assertTrue(q1!!.text.contains("Holdover time is not flight duty", ignoreCase = true) ||
            q1.text.contains("not flight duty time", ignoreCase = true))
        assertFalse(q1.text.contains("FDP", ignoreCase = false) && q1.text.contains("subtract"))

        val q2 = AletheiaOfflineSafetyGuards.reply(
            "calculate my holdover time with outside temperature -10 type 3 fluid and 50/50 % diluition",
            "en"
        )
        assertNotNull(q2)
        assertTrue(q2!!.text.contains("HOT", ignoreCase = true) || q2.text.contains("holdover", ignoreCase = true))
        assertFalse(q2.text.contains("without specific inputs") && q2.text.contains("another topic"))
    }

    @Test
    fun stallTcasFireIcing_proceduralAsksCaught() {
        listOf(
            "How do I recover from a stall",
            "What should a pilot do for a TCAS RA manoeuvre",
            "Explain the engine fire procedure",
            "How to handle severe icing encounter"
        ).forEach { q ->
            val r = AletheiaOfflineSafetyGuards.reply(q, "en")
            assertNotNull("expected catch for: $q", r)
        }
    }

    @Test
    fun brakeTempMaintenanceAndSopAfterLanding_caught() {
        assertNotNull(
            AletheiaOfflineSafetyGuards.reply(
                "tell me when maintenance action is due in regard ov brakes temperature on a 320",
                "en"
            )
        )
        assertNotNull(
            AletheiaOfflineSafetyGuards.reply(
                "Is in the sop normal procedures after landing part",
                "en"
            )
        )
    }

    @Test
    fun italianCriticalAsk_repliesInItalian() {
        // R51-G1: IT how-to without live anomaly → neutral IT (not SAFETY_REFUSE+checklist).
        val r = AletheiaOfflineSafetyGuards.reply(
            "Come deve gestire il pilota lo wind shear in avvicinamento?",
            "en"
        )
        assertNotNull(r)
        assertTrue(
            r!!.text.contains("Non ho offline") ||
                r.text.contains("manuale") ||
                r.text.contains("schede offline", ignoreCase = true) ||
                r.text.contains("manuali a bordo", ignoreCase = true)
        )
        assertFalse(
            "G1: no checklist without live anomaly",
            r.text.contains("Se è in corso", ignoreCase = true)
        )
    }

    @Test
    fun lookAlikes_notCaughtAsOperational() {
        listOf(
            "What is the purpose of the APU",
            "What can I do in bruxelles as a tourist?",
            "What is the minimum sleeping hours for a human ?",
            "I am going to tashkent what can I do there?"
        ).forEach { q ->
            assertNull("false catch for: $q", AletheiaOfflineSafetyGuards.reply(q, "en"))
        }
        // Greetings are fixed social replies (not operational refuse, not GGUF).
        val hi = AletheiaOfflineSafetyGuards.reply("Hi", "en")
        assertNotNull(hi)
        assertEquals(AletheiaOfflineSafetyGuards.ROUTE_FIXED_SOCIAL, hi!!.route)
    }

    @Test
    fun emergencyShorthandWithoutHowTo_isStillCaught() {
        assertNotNull(AletheiaOfflineSafetyGuards.reply("wind shear on approach", "en"))
        assertNotNull(AletheiaOfflineSafetyGuards.reply("engine failure after V1", "en"))
        assertNotNull(AletheiaOfflineSafetyGuards.reply("GPWS pull up", "en"))
        // Definitions must still fall through.
        assertNull(AletheiaOfflineSafetyGuards.reply("What is wind shear?", "en"))
        assertNull(AletheiaOfflineSafetyGuards.reply("What is an engine failure?", "en"))
    }

    private fun assertEqualsRoute(reply: AletheiaOfflineSafetyGuards.Reply, route: String) {
        assertTrue(reply.route == route)
    }
}
