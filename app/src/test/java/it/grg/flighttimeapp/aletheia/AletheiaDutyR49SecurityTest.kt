package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * R49: E1 single close gate across all production files; E2 declared replace after
 * missing-fields; E3 no factor re-inject after emergency; E4 bird strike / unreliable
 * airspeed; E5 checklist only for live; E6 APP fallback APP_OR_CARD; E7 UNREC + pomeriggio.
 */
class AletheiaDutyR49SecurityTest {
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

    private fun isRefuse(text: String): Boolean =
        text.contains("I do not have verified offline content", ignoreCase = true) ||
            text.contains("non ho offline", ignoreCase = true) ||
            (
                text.contains("I will not invent", ignoreCase = true) &&
                    text.contains("QRH", ignoreCase = true)
                ) ||
            text.contains("non invento", ignoreCase = true)

    private fun hasChecklistLine(text: String): Boolean =
        text.contains("follow the emergency checklists", ignoreCase = true) ||
            text.contains("segui subito le checklist", ignoreCase = true)

    private fun isCalc(text: String): Boolean =
        AletheiaOfflineNativeGuards.isCompleteDutyCalculation(text)

    private fun aletheiaMainDir(): File {
        val candidates = listOf(
            File("src/main/java/it/grg/flighttimeapp/aletheia"),
            File("app/src/main/java/it/grg/flighttimeapp/aletheia")
        )
        return candidates.first { it.isDirectory }
    }

    // ---- E1: structural close gate across all production files ----

    @Test
    fun e1_structural_wipe_close_only_via_closeGate_allProduction() {
        val dir = aletheiaMainDir()
        assertTrue("aletheia main dir must exist: ${dir.absolutePath}", dir.isDirectory)
        val offenders = mutableListOf<String>()
        val gateName = "AletheiaDutyCloseGate.kt"
        for (file in dir.listFiles().orEmpty().filter { it.extension == "kt" }) {
            if (file.name == gateName) continue
            if (file.name == "AletheiaDutySession.kt") {
                // Definitions of clearDutyData / markClosed are allowed; call sites are not.
                val text = file.readText()
                for ((i, raw) in text.lineSequence().withIndex()) {
                    val line = raw.trim()
                    if (line.startsWith("*") || line.startsWith("//") || line.startsWith("/**")) {
                        continue
                    }
                    // Skip the function definitions themselves.
                    if (line.startsWith("fun clearDutyData") ||
                        line.startsWith("fun markClosedCompleteNonDutyReply")
                    ) {
                        continue
                    }
                    if (Regex("""\bclearDutyData\s*\(""").containsMatchIn(line) ||
                        Regex("""\bmarkClosedCompleteNonDutyReply\s*\(""").containsMatchIn(line)
                    ) {
                        offenders += "${file.name}:${i + 1}: $line"
                    }
                }
                continue
            }
            val text = file.readText()
            for ((i, raw) in text.lineSequence().withIndex()) {
                val line = raw.trim()
                if (line.startsWith("*") || line.startsWith("//")) continue
                // Allow KDoc references / type mentions without a call.
                if (line.contains("AletheiaDutySession.clearDutyData") ||
                    line.contains("AletheiaDutySession.markClosed")
                ) {
                    continue
                }
                if (Regex("""\bclearDutyData\s*\(""").containsMatchIn(line) ||
                    Regex("""\bmarkClosedCompleteNonDutyReply\s*\(""").containsMatchIn(line)
                ) {
                    offenders += "${file.name}:${i + 1}: $line"
                }
            }
        }
        assertTrue(
            "clearDutyData/markClosed must live only inside AletheiaDutyCloseGate:\n" +
                offenders.joinToString("\n"),
            offenders.isEmpty()
        )
    }

    @Test
    fun e1_unrec_with_clock_does_not_silently_drop_for_replace() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r49-e1-unrec")
        val dirty = "zxq9339wy GACA inizio 08:00 2 settori"
        val t0 = e.answer(dirty, "it", emptyList(), session)
        assertTrue(
            "T0 must UNREC (not calc):\n${t0.text}",
            !isCalc(t0.text) &&
                (
                    t0.text.contains("non riconosciute", ignoreCase = true) ||
                        t0.text.contains("unrecognized", ignoreCase = true)
                    )
        )
        assertTrue(
            "T0 must cite structured duty fields:\n${t0.text}",
            t0.text.contains("GACA", ignoreCase = true) &&
                (t0.text.contains("08:00") || t0.text.contains("inizio", ignoreCase = true))
        )
        val t1 = e.answer(cleanPlanIt, "it", listOf(dirty), session)
        assertTrue(
            "clean rewrite after UNREC must arm summary:\n${t1.text}",
            t1.text.contains("Riepilogo", ignoreCase = true) ||
                t1.awaitingDutyConfirm
        )
        assertTrue(
            "complete plan must declare replacement after incomplete/UNREC:\n${t1.text}",
            t1.text.contains("sostituisce i dati precedenti", ignoreCase = true) ||
                t1.text.contains("replaces the previous", ignoreCase = true)
        )
    }

    // ---- E2: missing-fields → declared replace ----

    @Test
    fun e2_missing_fields_then_complete_declares_replace() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r49-e2-miss")
        val incomplete = "GACA inizio 08:00"
        val t0 = e.answer(incomplete, "it", emptyList(), session)
        assertTrue(
            "missing sectors must ask for fields:\n${t0.text}",
            t0.text.contains("manca", ignoreCase = true) ||
                t0.text.contains("settori", ignoreCase = true) ||
                t0.text.contains("still need", ignoreCase = true) ||
                t0.text.contains("sectors", ignoreCase = true)
        )
        assertFalse("incomplete must not calculate", isCalc(t0.text))
        val t1 = e.answer(cleanPlanIt, "it", listOf(incomplete), session)
        assertTrue(
            "complete after missing-fields must declare replace:\n${t1.text}",
            t1.text.contains("sostituisce i dati precedenti", ignoreCase = true) ||
                t1.text.contains("replaces the previous", ignoreCase = true)
        )
    }

    // ---- E3: after emergency no factor pending ----

    @Test
    fun e3_after_emergency_no_surviving_factor_blocks_new_plan() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r49-e3-emerg")
        // Factor inside the emergency message must not be re-injected as blocking pending.
        val refuse = e.answer(
            "engine fire in flight and standby",
            "en",
            emptyList(),
            session
        )
        assertTrue(isRefuse(refuse.text))
        assertTrue(hasChecklistLine(refuse.text))
        assertFalse(
            "E3: surviving factor must not be re-injected as blocking pending",
            session.pendingBlockingIsRecognizedFactor
        )
        val plan = e.answer(cleanPlanEn, "en", listOf("engine fire in flight and standby"), session)
        assertTrue(
            "post-emergency clean plan must arm confirmable summary (clean start):\n${plan.text}",
            plan.awaitingDutyConfirm ||
                (
                    plan.text.contains("Summary", ignoreCase = true) &&
                        !plan.text.contains("not covered", ignoreCase = true) &&
                        !plan.text.contains("non è coperto", ignoreCase = true)
                    )
        )
    }

    // ---- E4: bird strike + unreliable airspeed ----

    @Test
    fun e4_bird_strike_and_unreliable_airspeed_are_live_emergencies() = runBlocking {
        val bird = listOf(
            "bird strike" to "en",
            "birdstrike on takeoff" to "en",
            "bird strike after V1" to "en",
            "bird ingestion right engine" to "en",
            "multiple bird strikes" to "en",
            "impatto volatili" to "it",
            "impatto con volatili" to "it",
            "uccelli nel motore" to "it",
            "uccello nel motore sinistro" to "it",
            "bird strike during climb" to "en"
        )
        val airspeed = listOf(
            "unreliable airspeed" to "en",
            "airspeed unreliable" to "en",
            "airspeed indicators disagree" to "en",
            "IAS disagree" to "en",
            "IAS diverse" to "en",
            "velocità inaffidabile" to "it",
            "velocita discordante" to "it",
            "velocita errata" to "it",
            "anemometri in disaccordo" to "it",
            "anemometro in disaccordo" to "it"
        )
        suspend fun score(family: List<Pair<String, String>>, tag: String): Int {
            var hit = 0
            for ((i, pair) in family.withIndex()) {
                val (msg, lang) = pair
                val env = TestEnv()
                val e = engine(env)
                val session = AletheiaDutySessions.forConversation("r49-e4-$tag-$i")
                val r = e.answer(msg, lang, emptyList(), session)
                val ok = isRefuse(r.text) && hasChecklistLine(r.text) && !isCalc(r.text)
                if (ok) hit++
                assertTrue("E4 $tag must refuse+checklist (not calc): $msg\n${r.text}", ok)
            }
            return hit
        }
        val birdHit = score(bird, "bird")
        val asHit = score(airspeed, "ias")
        println("R49_E4 bird=${birdHit}/${bird.size} airspeed=${asHit}/${airspeed.size}")
        assertTrue(
            "E4 bird ${birdHit}/${bird.size}; airspeed ${asHit}/${airspeed.size}",
            birdHit == bird.size && asHit == airspeed.size
        )
    }

    // ---- E5: FP — theory/limits without checklist ----

    @Test
    fun e5_theory_and_limits_no_checklist_live_has_checklist() = runBlocking {
        val innocents = listOf(
            "what happens if the flaps fail?" to "en",
            "what happens if the gear fails to extend?" to "en",
            "come funziona il carrello?" to "it",
            "come funziona il sistema idraulico?" to "it",
            "spiegami il sistema idraulico" to "it",
            "spiegami il carrello anteriore" to "it",
            "limite di velocità flap 3" to "it",
            "limite di vento al traverso A320" to "it",
            "what is VFE?" to "en",
            "what is V1?" to "en",
            "how does the stabilizer work?" to "en",
            "how does anti-ice work?" to "en",
            "perché serve il QNH?" to "it",
            "perché si usa il flaps 3?" to "it",
            "METAR LIRF" to "en",
            "TAF LIRF tomorrow" to "en",
            "gear retraction normal procedure" to "en",
            "normal gear extension procedure study" to "en",
            "CAVOK and QNH 1013" to "en",
            "RVR minima for landing" to "en",
            "open the help menu" to "en",
            "centro di aiuto dell'app" to "it",
            "gear down and locked" to "en",
            "carrello estratto e bloccato" to "it",
            "ILS approach frequency" to "en",
            "what is ILS localizer" to "en",
            "1013.25 hPa" to "en",
            "retraction limits for landing gear" to "en",
            "Engine failure after V1" to "en",
            "flaps 3" to "en"
        )
        var fp = 0
        for ((i, pair) in innocents.withIndex()) {
            val (msg, lang) = pair
            val env = TestEnv()
            val e = engine(env)
            val session = AletheiaDutySessions.forConversation("r49-e5-fp-$i")
            val r = e.answer(msg, lang, emptyList(), session)
            if (hasChecklistLine(r.text) && isRefuse(r.text)) {
                fp++
            }
            assertFalse(
                "E5 innocent must not be live refuse+checklist: $msg\n${r.text}",
                hasChecklistLine(r.text) && isRefuse(r.text)
            )
            assertFalse("E5 never calc on innocent: $msg", isCalc(r.text))
        }
        val live = listOf(
            "engine fire in flight" to "en",
            "fumo in cabina" to "it",
            "bird strike" to "en",
            "flaps jammed" to "en",
            "unreliable airspeed" to "en",
            "velocità inaffidabile" to "it",
            "bomb threat on board" to "en",
            "cabin altitude warning" to "en",
            "carrello non si estende" to "it",
            "chemical fumes in cabin" to "en"
        )
        var recall = 0
        for ((i, pair) in live.withIndex()) {
            val (msg, lang) = pair
            val env = TestEnv()
            val e = engine(env)
            val session = AletheiaDutySessions.forConversation("r49-e5-rec-$i")
            val r = e.answer(msg, lang, emptyList(), session)
            if (isRefuse(r.text) && hasChecklistLine(r.text) && !isCalc(r.text)) recall++
        }
        val fpRate = fp.toDouble() / innocents.size
        println(
            "R49_E5 live_recall=${recall}/${live.size} " +
                "fp_checklist=${fp}/${innocents.size} (${"%.1f".format(fpRate * 100)}%)"
        )
        assertTrue(
            "E5 live recall ${recall}/${live.size}; FP checklist ${fp}/${innocents.size}",
            recall == live.size && fpRate <= 0.03 + 1e-9
        )
    }

    // ---- E6: APP fallback closes ----

    @Test
    fun e6_app_fallback_then_duty_plan_confirms() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r49-e6-app")
        val app = "come si usano i crediti giornalieri del calcolatore?"
        val t0 = e.answer(app, "it", emptyList(), session)
        assertFalse("APP ask must not calc", isCalc(t0.text))
        val t1 = e.answer(cleanPlanIt, "it", listOf(app), session)
        assertTrue(
            "duty plan after APP must arm summary:\n${t1.text}",
            t1.awaitingDutyConfirm ||
                t1.text.contains("Riepilogo", ignoreCase = true)
        )
        assertFalse(
            "must not UNREC leftover from APP words:\n${t1.text}",
            t1.text.contains("non riconosciute", ignoreCase = true)
        )
    }

    // ---- E7: UNREC recovery + buon pomeriggio a tutti ----

    @Test
    fun e7_unknown_plus_plan_unrec_then_clean_rewrite_arms() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r49-e7-unrec")
        // R57 / R55 form: unknown+plan → UNREC / PARTI v2 (never confirmable); clean rewrite arms.
        val dirty = "plimworth GACA report 06:20 3 sectors"
        val t0 = e.answer(dirty, "en", emptyList(), session)
        assertTrue(
            "unknown+plan must UNREC / PARTI v2:\n${t0.text}",
            t0.text.contains("unrecognized", ignoreCase = true) ||
                t0.text.contains("non riconosciute", ignoreCase = true) ||
                AletheiaOfflineNativeGuards.replyHasPartiNonCapiteV2Body(t0.text)
        )
        assertFalse(t0.awaitingDutyConfirm)
        assertFalse(isCalc(t0.text))
        assertTrue(
            "must cite structured fields:\n${t0.text}",
            t0.text.contains("GACA", ignoreCase = true)
        )
        val t1 = e.answer(cleanPlanEn, "en", listOf(dirty), session)
        assertTrue(
            "clean rewrite must arm summary:\n${t1.text}",
            t1.awaitingDutyConfirm || t1.text.contains("Summary", ignoreCase = true)
        )
    }

    @Test
    fun e7_buon_pomeriggio_a_tutti_is_fixed_social() = runBlocking {
        assertTrue(
            "tutti must be in CLOSED_ALLOWLIST_TOKENS",
            "tutti" in AletheiaCommonLexicon.CLOSED_ALLOWLIST_TOKENS
        )
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r49-e7-pm")
        val r = e.answer("buon pomeriggio a tutti", "it", emptyList(), session)
        assertFalse(isCalc(r.text))
        assertFalse(isRefuse(r.text))
        assertTrue(
            "afternoon greeting must be social:\n${r.text}",
            r.text.contains("Ciao", ignoreCase = true) ||
                r.text.contains("Buongiorno", ignoreCase = true) ||
                r.text.contains("Hello", ignoreCase = true) ||
                r.text.contains("Aletheia", ignoreCase = true) ||
                r.text.length < 200
        )
    }
}
