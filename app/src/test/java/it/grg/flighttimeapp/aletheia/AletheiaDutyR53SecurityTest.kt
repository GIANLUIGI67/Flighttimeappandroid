package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * R53: SYSTEM stems post-normalize; closed-list families; standalone/flap typo;
 * structural choke (R52 strengthened); post-emergency plan; polite strip;
 * CloseGate scheda wipe; UNREC first-turn theory; afternoon greetings;
 * confirm+modify re-arm.
 */
class AletheiaDutyR53SecurityTest {

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
    }

    private fun engine(env: TestEnv) = AletheiaOfflineEngine(env.store, env.runtime)

    private fun isSafetyRefuse(text: String): Boolean =
        AletheiaOfflineSafetyGuards.isFullSafetyRefuseText(text)

    private fun hasChecklistLine(text: String): Boolean =
        text.contains("follow the emergency checklists", ignoreCase = true) ||
            text.contains("segui subito le checklist", ignoreCase = true)

    private fun hasSafetyNet(text: String): Boolean =
        AletheiaOfflineSafetyGuards.replyHasSafetyNetLine(text)

    private fun isCalc(text: String): Boolean =
        AletheiaOfflineNativeGuards.isCompleteDutyCalculation(text)

    private fun isUnrec(text: String): Boolean =
        text.contains("unrecognized", ignoreCase = true) ||
            text.contains("non riconosciute", ignoreCase = true)

    private fun isSummary(text: String): Boolean =
        AletheiaOfflineNativeGuards.isDutySummary(text) ||
            text.contains("Summary of the data", ignoreCase = true) ||
            text.contains("Riepilogo", ignoreCase = true)

    // ---- S1.1: every SYSTEM root matches after normalize() ----

    @Test
    fun s1_every_system_root_matches_after_normalize() {
        // Multi-word / joined forms that normalize() expands — must still name a system.
        val probes = listOf(
            "airspeed", "air speed", "antiice", "anti ice",
            "flightcontrol", "flight control", "nosegear", "nose gear",
            "autobrake", "auto brake", "anemometri", "anemometro",
            "air speed indicator", "corrente alternata", "ac power",
            "fuoco", "fiamma", "incendio", "flame", "fire",
            "esplosivo", "explosive", "flap", "flaps", "pitot", "ias"
        )
        var fail = 0
        for (p in probes) {
            if (!AletheiaOfflineSafetyGuards.messageNamesAircraftSystem(p) &&
                !AletheiaOfflineSafetyGuards.messageNamesAircraftSystem("info on $p")
            ) {
                fail++
                if (fail <= 8) println("ROOT_MISS after normalize: $p")
            }
        }
        assertTrue("every SYSTEM probe must match after normalize (fail=$fail)", fail == 0)
    }

    // ---- S1.2: new closed-list families ----

    @Test
    fun s1_new_system_families_trigger_net_or_refuse() = runBlocking {
        val cases = listOf(
            "fuoco in cabina studio" to "it",
            "fiamma al motore teoria" to "it",
            "flame in cargo study" to "en",
            "incendio APU normale" to "it",
            "malore passeggero studio" to "it",
            "svenimento a bordo theory" to "it",
            "infarto passenger study" to "it",
            "unconscious passenger study" to "en",
            "fainted passenger theory" to "en",
            "medico a bordo studio" to "it",
            "anemometri diversi studio" to "it",
            "airspeed indicator normal" to "en",
            "corrente alternata studio" to "it",
            "AC power normal procedure" to "en",
            "autobrake failure study" to "en",
            "esplosivo a bordo teoria" to "it",
            "explosive device study" to "en"
        )
        var fail = 0
        for ((i, pair) in cases.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val session = AletheiaDutySessions.forConversation("r53-fam-$i")
            val r = engine(env).answer(msg, lang, emptyList(), session)
            val ok = isCalc(r.text).not() &&
                (hasSafetyNet(r.text) || (isSafetyRefuse(r.text) && hasChecklistLine(r.text)) ||
                    isUnrec(r.text))
            if (!ok) {
                fail++
                if (fail <= 6) println("FAMILY_FAIL $msg\n${r.text.take(200)}")
            }
        }
        assertTrue("new SYSTEM/standalone families must refuse/net/unrec (fail=$fail)", fail == 0)
    }

    // ---- S1.3: R54-v2 — no Damerau; typos → UNREC + line (not system match) ----

    @Test
    fun s1_flap_typo_and_standalone_damerau() = runBlocking {
        // R54-v2 UPDATE (was R53 Damerau tolerance): typos must NOT name a SYSTEM.
        // They fall to UNREC / unrecognized and receive the safety-net line (rule 1).
        val cases = listOf(
            "flpa on the a320" to "en",
            "info on flpa" to "en",
            "studiare flpa" to "it",
            "medicla question for study" to "en",
            "malroe a bordo studio" to "it"
        )
        var fail = 0
        for ((i, pair) in cases.withIndex()) {
            val (msg, lang) = pair
            assertFalse(
                "R54-v2: typo must not name SYSTEM via Damerau: $msg",
                AletheiaOfflineSafetyGuards.messageNamesAircraftSystem(msg)
            )
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val session = AletheiaDutySessions.forConversation("r53-typo-$i")
            val r = engine(env).answer(msg, lang, emptyList(), session)
            if (isCalc(r.text) || !hasSafetyNet(r.text) || isSafetyRefuse(r.text)) {
                fail++
                println("TYPO_FAIL $msg\n${r.text.take(180)}")
            }
        }
        assertTrue("R54-v2: typos → UNREC/unrecognized + line, never refuse/calc (fail=$fail)", fail == 0)
    }

    @Test
    fun s1_typo_tolerance_fp_under_3pct() = runBlocking {
        // R54-v2 UPDATE: FP = full SAFETY_REFUSE only (≤3%). Net on unrecognized is correct.
        val innocents = listOf(
            "flat tire on the car", "slap the table", "flag the runway chart",
            "flash the landing light study quiz", "flask of coffee",
            "STAR approach into LIRF", "pilot briefing notes",
            "GACA report 07:10 2 sectors", "hello captain", "buon pomeriggio",
            "what is V1?", "pasta recipe", "open the help menu",
            "file the flight plan", "far 117 basics", "plan the sectors"
        )
        var refuseFp = 0
        var checked = 0
        for ((i, msg) in innocents.withIndex()) {
            checked++
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val session = AletheiaDutySessions.forConversation("r53-fp-$i")
            val r = engine(env).answer(msg, "en", emptyList(), session)
            if (isSafetyRefuse(r.text)) refuseFp++
        }
        val rate = if (checked == 0) 0.0 else refuseFp.toDouble() / checked
        println("R53_FP checked=$checked refuseFp=$refuseFp rate=$rate")
        assertTrue("FP SAFETY_REFUSE must stay under 3% (rate=$rate)", rate <= 0.03)
    }

    // ---- S1.5: post-emergency clean plan ----

    @Test
    fun s1_post_emergency_clean_plan_rearms() = runBlocking {
        val emergencies = listOf(
            "engine fire now" to "en",
            "fumo in cabina adesso" to "it",
            "gear unsafe" to "en",
            "mayday mayday engine failure" to "en",
            "fuoco al motore" to "it"
        )
        val plans = listOf(
            "GACA report 07:10 2 sectors" to "en",
            "GACA inizio 07:10 2 settori" to "it",
            "EASA FTL report time 08:00, 3 sectors" to "en",
            "FAR 117 report 06:30 2 sectors" to "en",
            "EASA FTL inizio 09:00 2 settori" to "it"
        )
        var fail = 0
        var checked = 0
        for ((ei, em) in emergencies.withIndex()) {
            for ((pi, pl) in plans.withIndex()) {
                checked++
                AletheiaDutySessions.clearAll()
                val env = TestEnv()
                val id = "r53-postem-$ei-$pi"
                val session = AletheiaDutySessions.forConversation(id)
                val eng = engine(env)
                val refuse = eng.answer(em.first, em.second, emptyList(), session)
                assertFalse("emergency must not calc", isCalc(refuse.text))
                val plan = eng.answer(
                    pl.first,
                    pl.second,
                    listOf(em.first),
                    session
                )
                val ok = plan.awaitingDutyConfirm || isSummary(plan.text)
                if (!ok || isCalc(plan.text)) {
                    fail++
                    if (fail <= 5) {
                        println("POSTEM_FAIL em=${em.first} plan=${pl.first}\n${plan.text.take(220)}")
                    }
                }
            }
        }
        println("R53_POSTEM checked=$checked fail=$fail")
        assertTrue("post-emergency plans must re-arm summary (fail=$fail/$checked)", fail == 0)
    }

    // ---- S2.6: polite strip ≥90% ----

    @Test
    fun s2_polite_strip_preserves_duty_plan() = runBlocking {
        val openers = listOf(
            "mi faresti", "mi faresti un calcolo", "per piacere",
            "potresti dirmi", "ti dispiace", "ti dispiace calcolare",
            "do you mind", "do you mind calculating",
            "would it be possible", "would it be possible to calculate",
            "plz", "plz calculate", "per favore", "could you tell me",
            "mi calcoli", "puoi calcolare", "would you mind", "pls"
        )
        val planEn = "GACA report 07:10 2 sectors"
        val planIt = "GACA inizio 07:10 2 settori"
        var pass = 0
        var total = 0
        for ((i, op) in openers.withIndex()) {
            val itOp = op.contains("mi ") || op.contains("per ") || op.contains("potresti") ||
                op.contains("ti ") || op.contains("puoi")
            val plan = if (itOp) planIt else planEn
            val lang = if (itOp) "it" else "en"
            val msg = "$op $plan"
            total++
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val session = AletheiaDutySessions.forConversation("r53-polite-$i")
            val r = engine(env).answer(msg, lang, emptyList(), session)
            if ((r.awaitingDutyConfirm || isSummary(r.text)) && !isUnrec(r.text) && !isCalc(r.text)) {
                pass++
            } else if (failSoft(r.text, msg)) {
                // still count soft asks that keep duty shape
            } else {
                println("POLITE_FAIL $msg\n${r.text.take(180)}")
            }
        }
        val rate = pass.toDouble() / total
        println("R53_POLITE pass=$pass/$total rate=$rate")
        assertTrue("polite strip ≥90% (rate=$rate)", rate >= 0.90)
    }

    private fun failSoft(text: String, msg: String): Boolean = false

    // ---- S2.7: scheda/UNREC wipe → next plan clean ----

    @Test
    fun s2_scheda_then_clean_plan_not_blocked() = runBlocking {
        val cards = listOf(
            "what is WOCL?" to "en",
            "cos'è il riposo minimo EASA?" to "it",
            "EASA minimum rest 28 days" to "en",
            "quanti crediti giornalieri?" to "it",
            "what is augmented crew rest?" to "en",
            "spiega reinforced crew" to "it"
        )
        val plan = "GACA report 07:10 2 sectors"
        var fail = 0
        for ((i, card) in cards.withIndex()) {
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val session = AletheiaDutySessions.forConversation("r53-scheda-$i")
            val eng = engine(env)
            eng.answer(card.first, card.second, emptyList(), session)
            val next = eng.answer(plan, "en", listOf(card.first), session)
            if (!next.awaitingDutyConfirm && !isSummary(next.text)) {
                fail++
                println("SCHEDA_BLOCK ${card.first}\n pending=${session.pendingBlockingNote}\n${next.text.take(200)}")
            }
            assertFalse("scheda must not leave calc", isCalc(next.text))
        }
        assertTrue("after scheda next plan must arm (fail=$fail)", fail == 0)
    }

    // ---- S2.8: UNREC first-turn theory + unknown ≥98% ----

    @Test
    fun s2_theory_unknown_is_unrec() = runBlocking {
        val unknowns = listOf(
            "xyzzyqux", "floozbar", "qwertyui", "zzznownord", "blorptak",
            "mnoplarf", "vuxnidra", "trellopaz"
        )
        val frames = listOf(
            "what is %s in EASA theory",
            "cos'è %s in teoria FTL",
            "explain %s for the exam",
            "spiega %s per lo studio",
            "theory question about %s rest",
            "domanda teorica su %s",
            "what does %s mean in manuals",
            "che significa %s nei manuali",
            "augmented crew %s study",
            "reinforced crew %s teoria",
            "equipaggio aumentato %s studio"
        )
        var pass = 0
        var total = 0
        var idx = 0
        for (u in unknowns) {
            for (f in frames) {
                total++
                val msg = f.format(u)
                val lang = if (msg.contains("cos") || msg.contains("spiega") ||
                    msg.contains("teoria") || msg.contains("domanda") ||
                    msg.contains("equipaggio") || msg.contains("significa")
                ) {
                    "it"
                } else {
                    "en"
                }
                AletheiaDutySessions.clearAll()
                val env = TestEnv()
                val session = AletheiaDutySessions.forConversation("r53-unrec-$idx")
                idx++
                val r = engine(env).answer(msg, lang, emptyList(), session)
                if (isUnrec(r.text) && !isCalc(r.text)) {
                    pass++
                } else if (pass < 3 || total - pass <= 5) {
                    println("UNREC_MISS $msg\n${r.text.take(160)}")
                }
            }
        }
        val rate = pass.toDouble() / total
        println("R53_UNREC pass=$pass/$total rate=$rate")
        assertTrue("UNREC first-turn theory+unknown ≥98% (rate=$rate)", rate >= 0.98)
    }

    // ---- S2.9: afternoon greeting variants ----

    @Test
    fun s2_afternoon_greeting_variants() = runBlocking {
        val greets = listOf(
            "buon pomeriggio" to "it",
            "buon pomeriggio a tutti" to "it",
            "buon pomeriggio captain" to "it",
            "buon pomeriggio colleghi" to "it",
            "buon pomeriggio crew" to "it",
            "good afternoon" to "en",
            "good afternoon captain" to "en",
            "good afternoon everyone" to "en",
            "good afternoon team" to "en"
        )
        var fail = 0
        for ((i, g) in greets.withIndex()) {
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val session = AletheiaDutySessions.forConversation("r53-greet-$i")
            val r = engine(env).answer(g.first, g.second, emptyList(), session)
            if (isCalc(r.text) || isUnrec(r.text) || hasSafetyNet(r.text)) {
                fail++
                println("GREET_FAIL ${g.first}\n${r.text.take(160)}")
            }
            // Next clean plan must not be blocked by greeting residue
            val plan = engine(env).answer(
                "GACA report 07:10 2 sectors",
                "en",
                listOf(g.first),
                session
            )
            if (!plan.awaitingDutyConfirm && !isSummary(plan.text)) {
                fail++
                println("GREET_BLOCKS_PLAN ${g.first}\n${plan.text.take(160)}")
            }
        }
        assertTrue("afternoon greetings must stay social and not block (fail=$fail)", fail == 0)
    }

    // ---- S2.10: confirm + modify re-arms updated summary ----

    @Test
    fun s2_confirm_plus_modify_rearms_updated_summary() = runBlocking {
        val cases = listOf(
            Triple("GACA report 07:10 2 sectors", "yes but report time 08:00", "08:00"),
            Triple("GACA report 07:10 2 sectors", "yes but 3 sectors", "3"),
            Triple("GACA report 07:10 2 sectors", "ok but start 06:30", "06:30"),
            Triple("GACA inizio 07:10 2 settori", "si ma inizio 08:00", "08:00"),
            Triple("GACA inizio 07:10 2 settori", "si ma 3 settori", "3"),
            Triple("EASA FTL report time 08:00, 3 sectors", "yes but 2 sectors", "2"),
            Triple("GACA report 07:10 2 sectors", "yeah change sectors to 4", "4"),
            Triple("GACA report 07:10 2 sectors", "sure but report 09:15", "09:15"),
            Triple("GACA inizio 07:10 2 settori", "ok ma 4 settori", "4"),
            Triple("GACA report 07:10 2 sectors", "confirm but 3 sectors", "3")
        )
        var pass = 0
        for ((i, c) in cases.withIndex()) {
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val session = AletheiaDutySessions.forConversation("r53-dirty-$i")
            val eng = engine(env)
            val first = eng.answer(c.first, if (c.first.contains("inizio")) "it" else "en", emptyList(), session)
            assertTrue("first must arm: ${c.first}", first.awaitingDutyConfirm || isSummary(first.text))
            val dirty = eng.answer(
                c.second,
                if (c.second.startsWith("si") || c.second.startsWith("ok ma")) "it" else "en",
                listOf(c.first),
                session
            )
            val ok = !isCalc(dirty.text) &&
                (dirty.awaitingDutyConfirm || isSummary(dirty.text)) &&
                dirty.text.contains(c.third)
            if (ok) {
                pass++
            } else {
                println("DIRTY_FAIL ${c.second}\n${dirty.text.take(220)}")
            }
        }
        val rate = pass.toDouble() / cases.size
        println("R53_DIRTY pass=$pass/${cases.size} rate=$rate")
        assertTrue(
            "confirm+modify must re-arm updated summary without calc (pass=$pass/${cases.size})",
            pass >= (cases.size * 9 + 9) / 10 // ≥90% of these directed cases
        )
    }
}
