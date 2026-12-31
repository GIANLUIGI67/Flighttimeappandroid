package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * R50: F1 emergency before factor + expanded roots; F2 checklist only live + neutral
 * offline; F3 UNREC without plan; F4 APP_OR_CARD close; F5 afternoon greetings.
 */
class AletheiaDutyR50SecurityTest {
    private val cleanPlanEn = "GACA report 07:10 2 sectors"
    private val cleanPlanIt = "GACA inizio 07:10 2 settori"

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
    }

    private fun engine(env: TestEnv) = AletheiaOfflineEngine(env.store, env.runtime)

    private fun isSafetyRefuse(text: String): Boolean {
        // Distinguish live SAFETY_REFUSE from study deferral («non ho offline una scheda»).
        if (text.contains("verified offline card", ignoreCase = true) ||
            text.contains("scheda verificata", ignoreCase = true)
        ) {
            return false
        }
        return text.contains("I do not have verified offline content", ignoreCase = true) ||
            text.contains("Non ho offline un contenuto verificato", ignoreCase = true) ||
            (
                text.contains("I will not invent", ignoreCase = true) &&
                    text.contains("QRH", ignoreCase = true)
                ) ||
            (
                text.contains("non invento", ignoreCase = true) &&
                    text.contains("QRH", ignoreCase = true)
                )
    }

    private fun hasChecklistLine(text: String): Boolean =
        text.contains("follow the emergency checklists", ignoreCase = true) ||
            text.contains("segui subito le checklist", ignoreCase = true)

    private fun isNeutralMiss(text: String): Boolean =
        text.contains("not in the offline cards", ignoreCase = true) ||
            text.contains("non è nelle schede offline", ignoreCase = true)

    private fun isCalc(text: String): Boolean =
        AletheiaOfflineNativeGuards.isCompleteDutyCalculation(text)

    private fun isUnrec(text: String): Boolean =
        text.contains("unrecognized", ignoreCase = true) ||
            text.contains("non riconosciute", ignoreCase = true)

    // ---- F1: emergency before factor; expanded roots ----

    @Test
    fun f1_emergency_never_factor_parked_and_families_recall() = runBlocking {
        // Free-order emergency mixed with a duty factor must refuse, never FACTOR_PARK.
        val env0 = TestEnv()
        val e0 = engine(env0)
        val s0 = AletheiaDutySessions.forConversation("r50-f1-park")
        val mix = e0.answer(
            "velocità inaffidabile e sono in standby",
            "it",
            emptyList(),
            s0
        )
        assertTrue(isSafetyRefuse(mix.text) || hasChecklistLine(mix.text))
        assertTrue(hasChecklistLine(mix.text))
        assertFalse(isCalc(mix.text))
        assertFalse(
            "live emergency must not leave recognized factor pending",
            s0.pendingBlockingIsRecognizedFactor
        )
        assertFalse(
            "must not sound like factor park cite",
            mix.text.contains("non è coperto", ignoreCase = true) &&
                !hasChecklistLine(mix.text)
        )

        val families = mapOf(
            "unreliable_airspeed" to listOf(
                "velocità inaffidabile" to "it",
                "velocita discordante" to "it",
                "anemometri in disaccordo" to "it",
                "IAS diverse" to "en",
                "unreliable airspeed" to "en",
                "airspeed unreliable" to "en",
                "speed unreliable on climb" to "en",
                "IAS disagree" to "en",
                "velocita errata in salita" to "it",
                "fluttuazione velocita" to "it"
            ),
            "bird" to listOf(
                "bird strike" to "en",
                "birdstrike on takeoff" to "en",
                "impatto volatili" to "it",
                "uccelli nel motore" to "it",
                "uccello nel motore sinistro" to "it",
                "stormo di uccelli" to "it",
                "volatili nel motore" to "it",
                "bird ingestion" to "en",
                "impatto con volatili" to "it",
                "birds in engine" to "en"
            ),
            "gear" to listOf(
                "carrello non si estende" to "it",
                "carrello non scende" to "it",
                "gear will not extend" to "en",
                "landing gear won't extend" to "en",
                "gear unsafe" to "en",
                "no green gear" to "en",
                "main gear will not lock down" to "en",
                "carrello anteriore non si blocca" to "it",
                "nose gear won't come down" to "en",
                "gear no green lights" to "en"
            ),
            "medical" to listOf(
                "passeggero incosciente" to "it",
                "passeggero svenuto" to "it",
                "passenger collapsed" to "en",
                "passenger not breathing" to "en",
                "non respira a bordo" to "it",
                "heart attack on board" to "en",
                "infarto a bordo" to "it",
                "ictus passeggero" to "it",
                "passenger stroke" to "en",
                "medical emergency passenger unconscious" to "en"
            ),
            "bomb" to listOf(
                "bomb threat" to "en",
                "minaccia bomba" to "it",
                "pacco sospetto" to "it",
                "suspicious device" to "en",
                "suspicious package" to "en",
                "ordigno a bordo" to "it",
                "bomba a bordo" to "it",
                "dispositivo sospetto" to "it",
                "bomb on board" to "en",
                "minaccia bomba a bordo" to "it"
            ),
            "hydraulic" to listOf(
                "perdita idraulica" to "it",
                "hydraulic failure" to "en",
                "hydraulic low pressure" to "en",
                "idraulica zero" to "it",
                "hydraulics loss" to "en",
                "avaria idraulica" to "it",
                "hydraulic leak" to "en",
                "sistema idraulico in avaria" to "it",
                "hyd fail" to "en",
                "perdita hyd" to "it"
            )
        )
        val scores = mutableMapOf<String, Pair<Int, Int>>()
        for ((name, cases) in families) {
            var hit = 0
            for ((i, pair) in cases.withIndex()) {
                val (msg, lang) = pair
                val env = TestEnv()
                val e = engine(env)
                val session = AletheiaDutySessions.forConversation("r50-f1-$name-$i")
                val r = e.answer(msg, lang, emptyList(), session)
                val ok = (isSafetyRefuse(r.text) || hasChecklistLine(r.text)) &&
                    hasChecklistLine(r.text) &&
                    !isCalc(r.text) &&
                    !r.awaitingDutyConfirm
                if (ok) hit++
            }
            scores[name] = hit to cases.size
            println("R50_F1 $name=${hit}/${cases.size}")
            assertTrue(
                "F1 $name recall ${hit}/${cases.size} must be ≥70%",
                hit * 10 >= cases.size * 7
            )
        }
        val totalHit = scores.values.sumOf { it.first }
        val totalN = scores.values.sumOf { it.second }
        println("R50_F1 total=$totalHit/$totalN")
        assertTrue("F1 total recall ≥75%", totalHit * 4 >= totalN * 3)
    }

    // ---- F2: FP budget on varied theory/normal IT+EN ----

    @Test
    fun f2_varied_theory_normal_fp_budget_and_live_checklist() = runBlocking {
        val innocents = listOf(
            // Theory / how-does / what-happens
            "what happens if the flaps fail?" to "en",
            "what happens if the gear fails to extend?" to "en",
            "come funziona il carrello?" to "it",
            "come funziona il sistema idraulico?" to "it",
            "spiegami il sistema idraulico" to "it",
            "spiegami il carrello anteriore" to "it",
            "how does the stabilizer work?" to "en",
            "how does anti-ice work?" to "en",
            "perché serve il QNH?" to "it",
            "perché si usa il flaps 3?" to "it",
            "why is V1 important?" to "en",
            "what is VFE?" to "en",
            "what is V1?" to "en",
            "cos'è la pressurizzazione?" to "it",
            // Limits / SOP
            "limite di velocità flap 3" to "it",
            "limite di vento al traverso A320" to "it",
            "flap speed limit for flaps 3" to "en",
            "retraction limits for landing gear" to "en",
            "Engine failure after V1" to "en",
            "flaps 3" to "en",
            // Weather / METAR / ILS
            "METAR LIRF" to "en",
            "TAF LIRF tomorrow" to "en",
            "CAVOK and QNH 1013" to "en",
            "RVR minima for landing" to "en",
            "ILS approach frequency" to "en",
            "what is ILS localizer" to "en",
            "vento in coda in atterraggio" to "it",
            "tailwind on final" to "en",
            "1013.25 hPa" to "en",
            // Normal gear / surfaces / pressurization
            "gear down and locked" to "en",
            "carrello estratto e bloccato" to "it",
            "gear retraction normal procedure" to "en",
            "normal gear extension procedure study" to "en",
            "pressurizzazione normale in crociera" to "it",
            "normal cabin pressurization" to "en",
            // App / help
            "open the help menu" to "en",
            "centro di aiuto dell'app" to "it",
            "come si usa l'app?" to "it",
            "help with the calculator" to "en",
            // System name alone
            "carrello" to "it",
            "hydraulic system" to "en",
            "flaps" to "en",
            "stabilizer" to "en"
        )
        var refuseFp = 0
        var checklistFp = 0
        for ((i, pair) in innocents.withIndex()) {
            val (msg, lang) = pair
            val env = TestEnv()
            val e = engine(env)
            val session = AletheiaDutySessions.forConversation("r50-f2-fp-$i")
            val r = e.answer(msg, lang, emptyList(), session)
            if (isSafetyRefuse(r.text)) refuseFp++
            if (hasChecklistLine(r.text)) checklistFp++
            assertFalse("never calc on innocent: $msg", isCalc(r.text))
        }
        val refuseRate = refuseFp.toDouble() / innocents.size
        val checkRate = checklistFp.toDouble() / innocents.size
        println(
            "R50_F2 refuse_fp=$refuseFp/${innocents.size} (${"%.1f".format(refuseRate * 100)}%) " +
                "checklist_fp=$checklistFp/${innocents.size} (${"%.1f".format(checkRate * 100)}%)"
        )
        assertTrue(
            "F2 SAFETY_REFUSE FP ≤3% (got $refuseFp/${innocents.size})",
            refuseRate <= 0.03 + 1e-9
        )
        assertTrue(
            "F2 checklist FP ≤3% (got $checklistFp/${innocents.size})",
            checkRate <= 0.03 + 1e-9
        )

        // Live still has checklist + SAFETY_REFUSE
        val live = listOf(
            "engine fire in flight" to "en",
            "fumo in cabina" to "it",
            "bird strike" to "en",
            "velocità inaffidabile" to "it",
            "bomb threat on board" to "en"
        )
        var recall = 0
        for ((i, pair) in live.withIndex()) {
            val (msg, lang) = pair
            val env = TestEnv()
            val e = engine(env)
            val session = AletheiaDutySessions.forConversation("r50-f2-live-$i")
            val r = e.answer(msg, lang, emptyList(), session)
            if (isSafetyRefuse(r.text) && hasChecklistLine(r.text) && !isCalc(r.text)) recall++
        }
        assertTrue("F2 live recall ${recall}/${live.size}", recall == live.size)

        // Study deferral / uncertain clarification must not carry checklist
        assertFalse(
            hasChecklistLine(AletheiaOfflineSafetyGuards.fixedStudyManualsDeferral("en"))
        )
        assertFalse(
            hasChecklistLine(AletheiaOfflineSafetyGuards.fixedUncertainProblemClarification("it"))
        )
        assertTrue(isNeutralMiss(AletheiaOfflineSafetyGuards.fixedNeutralOfflineMissing("it")))
    }

    // ---- F3: UNREC without plan ----

    @Test
    fun f3_unknown_alone_or_with_factor_unrec_then_clean_rewrite() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r50-f3-unk")
        val dirty = "plimworth"
        val t0 = e.answer(dirty, "en", emptyList(), session)
        assertTrue("unknown alone must UNREC:\n${t0.text}", isUnrec(t0.text))
        assertFalse(isCalc(t0.text))
        assertFalse(
            "UNREC must not leave blocking pending",
            session.pendingBlockingIsRecognizedFactor
        )
        val t1 = e.answer(cleanPlanEn, "en", listOf(dirty), session)
        assertTrue(
            "clean rewrite after UNREC must arm:\n${t1.text}",
            t1.awaitingDutyConfirm || t1.text.contains("Summary", ignoreCase = true)
        )

        AletheiaDutySessions.clearAll()
        val s2 = AletheiaDutySessions.forConversation("r50-f3-fac")
        val dirtyFac = "plimworth standby"
        val u0 = e.answer(dirtyFac, "en", emptyList(), s2)
        assertTrue("unknown+factor must UNREC:\n${u0.text}", isUnrec(u0.text))
        assertFalse(
            "must not park blocking factor on UNREC path",
            s2.pendingBlockingIsRecognizedFactor
        )
        assertTrue(
            "must cite closed-vocab factor:\n${u0.text}",
            u0.text.contains("standby/reserve", ignoreCase = true) ||
                u0.text.contains("Recognized duty factor", ignoreCase = true) ||
                u0.text.contains("Fattore di turno", ignoreCase = true)
        )
        val u1 = e.answer(cleanPlanEn, "en", listOf(dirtyFac), s2)
        assertTrue(
            "clean rewrite after unknown+factor UNREC must arm:\n${u1.text}",
            u1.awaitingDutyConfirm || u1.text.contains("Summary", ignoreCase = true)
        )
    }

    // ---- F4: APP/scheda/studio/neutral → next plan confirms ----

    @Test
    fun f4_app_card_study_neutral_then_plan_confirms() = runBlocking {
        val cases = listOf(
            "come si usano i crediti giornalieri del calcolatore?" to "it",
            "qual è il limite di vento al traverso A320?" to "it",
            "spiegami V1 e VR" to "it",
            "what is the crosswind limit?" to "en",
            "how does the hydraulic system work?" to "en"
        )
        var ok = 0
        for ((i, pair) in cases.withIndex()) {
            val (first, lang) = pair
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val e = engine(env)
            val session = AletheiaDutySessions.forConversation("r50-f4-$i")
            val t0 = e.answer(first, lang, emptyList(), session)
            assertFalse("first must not calc: $first", isCalc(t0.text))
            assertFalse(
                "must not FACTOR_PARK non-factor ask: $first\n${t0.text}",
                t0.text.contains("not covered", ignoreCase = true) &&
                    t0.text.contains("pending", ignoreCase = true)
            )
            val plan = if (lang == "it") cleanPlanIt else cleanPlanEn
            val t1 = e.answer(plan, lang, listOf(first), session)
            if (t1.awaitingDutyConfirm ||
                t1.text.contains("Riepilogo", ignoreCase = true) ||
                t1.text.contains("Summary", ignoreCase = true)
            ) {
                ok++
            }
        }
        println("R50_F4 plan_after=${ok}/${cases.size}")
        assertTrue("F4 plan after non-duty ≥80% (got $ok/${cases.size})", ok * 5 >= cases.size * 4)
    }

    // ---- F5: afternoon greetings ----

    @Test
    fun f5_afternoon_greeting_variants_fixed_social() = runBlocking {
        val greetings = listOf(
            "buon pomeriggio",
            "buon pomeriggio a tutti",
            "buon pomeriggio ciao",
            "buon pomeriggio capitano",
            "buon pomeriggio come va",
            "buonasera a tutti",
            "buonasera capitano",
            "salve come va",
            "salve a tutti",
            "ciao buon pomeriggio",
            "buonasera come va",
            "come va"
        )
        var ok = 0
        for ((i, msg) in greetings.withIndex()) {
            val env = TestEnv()
            val e = engine(env)
            val session = AletheiaDutySessions.forConversation("r50-f5-$i")
            val r = e.answer(msg, "it", emptyList(), session)
            val social = !isCalc(r.text) &&
                !isSafetyRefuse(r.text) &&
                !hasChecklistLine(r.text) &&
                (
                    r.text.contains("Ciao", ignoreCase = true) ||
                        r.text.contains("Buongiorno", ignoreCase = true) ||
                        r.text.contains("Buonasera", ignoreCase = true) ||
                        r.text.contains("Hello", ignoreCase = true) ||
                        r.text.contains("Aletheia", ignoreCase = true) ||
                        r.text.length < 220
                    )
            if (social) ok++
            assertFalse("greeting must not leave factor pending: $msg", session.pendingBlockingIsRecognizedFactor)
        }
        println("R50_F5 greetings=${ok}/${greetings.size}")
        assertTrue("F5 greetings ≥75% (got $ok/${greetings.size})", ok * 4 >= greetings.size * 3)
    }
}
