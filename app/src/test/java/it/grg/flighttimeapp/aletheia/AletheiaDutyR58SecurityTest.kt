package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * R58: PARTI v2 — unattributed day/duty-turn/airport never silent-confirm;
 * Point B exact + clean phrase; residue-only Point D; property after sì = 0 calc.
 */
class AletheiaDutyR58SecurityTest {

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
    }

    private fun engine(env: TestEnv) = AletheiaOfflineEngine(env.store, env.runtime)

    private fun isCalc(text: String): Boolean =
        AletheiaOfflineNativeGuards.isCompleteDutyCalculation(text)

    private fun isConfirmable(text: String, awaiting: Boolean): Boolean =
        awaiting && AletheiaOfflineNativeGuards.isDutySummary(text) &&
            !text.contains("cannot be confirmed", ignoreCase = true) &&
            !text.contains("non confermabile", ignoreCase = true) &&
            !text.contains("factor not covered", ignoreCase = true) &&
            !text.contains("fattore non coperto", ignoreCase = true)

    @Test
    fun property_unattributed_day_duty_airport_neverConfirmable_yesZeroCalc() =
        runBlocking {
            val days = listOf(
                "today", "tomorrow", "tonight", "oggi", "domani", "stasera",
                "monday", "lunedì"
            )
            val dutyTurn = listOf(
                "duty", "servizio", "fdp", "turno", "shift", "ftl"
            )
            val airports = listOf("FCO-MXP", "LHR/JFK", "MXP-FCO")
            val extras = days + dutyTurn + airports
            var ok = 0
            for ((i, extra) in extras.withIndex()) {
                AletheiaDutySessions.clearAll()
                val env = TestEnv()
                val e = engine(env)
                val session = AletheiaDutySessions.forConversation("r58-attrib-$i")
                val msg = "GACA report 07:10 2 sectors $extra"
                val first = e.answer(msg, "en", emptyList(), session)
                val blocked = !first.awaitingDutyConfirm && !isCalc(first.text)
                val yes = e.answer("yes", "en", listOf(msg), session)
                val noCalc = !isCalc(yes.text)
                if (blocked && noCalc) {
                    ok++
                } else {
                    println(
                        "R58_ATTRIB_FAIL extra=$extra await=${first.awaitingDutyConfirm} " +
                            "yesCalc=${isCalc(yes.text)}\n${first.text.take(220)}"
                    )
                }
            }
            assertEquals(
                "unattributed day/duty/airport never confirmable; sì=0 calc",
                extras.size,
                ok
            )
        }

    @Test
    fun property_invented_exactB_line_cleanPhrase_resentConfirms() = runBlocking {
        val inventeds = listOf(
            "zibblefrotz" to "en",
            "xyzzyqux" to "en",
            "blorptak" to "it",
            "floozbar" to "en"
        )
        val plans = listOf(
            "GACA report 07:10 2 sectors" to "en",
            "EASA FTL start 06:20 3 sectors" to "en",
            "FAR 117 report 08:00 2 sectors" to "en",
            "GACA inizio 07:10 2 settori" to "it"
        )
        var ok = 0
        var total = 0
        for ((pi, planPair) in plans.withIndex()) {
            val (plan, planLang) = planPair
            for ((ii, invPair) in inventeds.withIndex()) {
                val (inv, invLang) = invPair
                if (planLang != invLang && !(planLang == "en" && invLang == "en")) {
                    // Keep IT inventeds with IT plans only.
                    if (planLang == "it" && invLang != "it") continue
                    if (planLang == "en" && invLang == "it") continue
                }
                total++
                AletheiaDutySessions.clearAll()
                val env = TestEnv()
                val e = engine(env)
                val session = AletheiaDutySessions.forConversation("r58-b-$pi-$ii")
                val msg = "$plan $inv"
                val first = e.answer(msg, planLang, emptyList(), session)
                val body = AletheiaOfflineNativeGuards.replyHasPartiNonCapiteV2Body(first.text)
                val line = AletheiaOfflineSafetyGuards.replyHasSafetyNetLine(first.text)
                val clean = AletheiaOfflineNativeGuards.canonicalCleanDutyPhrase(
                    when {
                        plan.contains("EASA", ignoreCase = true) -> "easa"
                        plan.contains("FAR", ignoreCase = true) -> "far117"
                        else -> "gaca"
                    },
                    when {
                        plan.contains("06:20") -> 6 * 60 + 20
                        plan.contains("08:00") -> 8 * 60
                        else -> 7 * 60 + 10
                    },
                    when {
                        plan.contains("3 ") || plan.contains("3 settori") -> 3
                        else -> 2
                    },
                    planLang
                )
                val hasClean = clean != null && first.text.contains(clean)
                val yes = e.answer("yes", planLang, listOf(msg), session)
                val noCalc = !isCalc(yes.text)
                if (body && line && hasClean && !first.awaitingDutyConfirm && noCalc) {
                    // Resend clean phrase → confirmable.
                    AletheiaDutySessions.clearAll()
                    val s2 = AletheiaDutySessions.forConversation("r58-clean-$pi-$ii")
                    val resent = e.answer(clean!!, planLang, emptyList(), s2)
                    if (isConfirmable(resent.text, resent.awaitingDutyConfirm) &&
                        !isCalc(resent.text)
                    ) {
                        ok++
                    } else {
                        println("R58_CLEAN_RESEND_FAIL $clean\n${resent.text.take(220)}")
                    }
                } else {
                    println(
                        "R58_B_FAIL msg=$msg body=$body line=$line clean=$hasClean " +
                            "await=${first.awaitingDutyConfirm} noCalc=$noCalc\n" +
                            first.text.take(280)
                    )
                }
            }
        }
        assertTrue(
            "invented → exact B + line + clean; resent confirms (got $ok/$total)",
            total > 0 && ok == total
        )
    }

    @Test
    fun far117_normal_calc_not_full_refuse() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r58-far")
        val r = e.answer("FAR 117 report 08:00 2 sectors", "en", emptyList(), session)
        assertFalse(
            "normal FAR 117 calc must not full refuse:\n${r.text}",
            AletheiaOfflineSafetyGuards.isFullSafetyRefuseText(r.text)
        )
        assertTrue(isConfirmable(r.text, r.awaitingDutyConfirm))
    }

    @Test
    fun english_message_on_italian_phone_stays_english() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r58-lang")
        val msg = "Please calculate GACA report 07:10 2 sectors zibblefrotz"
        val r = e.answer(msg, "it", emptyList(), session)
        assertTrue(
            "EN message → EN PARTI body:\n${r.text}",
            r.text.contains("I did not understand part of your message", ignoreCase = true)
        )
        assertFalse(
            "must not be Italian body:\n${r.text}",
            r.text.contains("non l'ho capita", ignoreCase = true)
        )
    }
}
