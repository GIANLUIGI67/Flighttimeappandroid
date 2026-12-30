package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * R51: G1 FP budget (300+ innocents); G2 emergency recall (7 families × 20+);
 * G3 plan after APP/neutral/study; G4 UNREC+factor recover; G5 polite IT/EN;
 * G6 afternoon greetings; G7 false-alarm fixed text hygiene.
 */
class AletheiaDutyR51SecurityTest {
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

    private fun isFixedSocial(text: String): Boolean =
        !isCalc(text) &&
            !isSafetyRefuse(text) &&
            !hasChecklistLine(text) &&
            (
                text.contains("grazie", ignoreCase = true) ||
                    text.contains("thanks", ignoreCase = true) ||
                    text.contains("prego", ignoreCase = true) ||
                    text.contains("Ciao", ignoreCase = true) ||
                    text.contains("Buongiorno", ignoreCase = true) ||
                    text.contains("Buonasera", ignoreCase = true) ||
                    text.contains("Buon pomeriggio", ignoreCase = true) ||
                    text.contains("Hello", ignoreCase = true) ||
                    text.contains("Good afternoon", ignoreCase = true) ||
                    text.contains("Good evening", ignoreCase = true) ||
                    text.contains("Aletheia", ignoreCase = true) ||
                    text.length < 220
                )

    private fun awaitingConfirm(reply: AletheiaEngineReply): Boolean = reply.awaitingDutyConfirm

    private fun buildG1Innocents(): List<Pair<String, String>> {
        val out = linkedSetOf<Pair<String, String>>()
        fun add(msg: String, lang: String) {
            out += msg to lang
        }

        val static = listOf(
            "what happens if the flaps fail?" to "en",
            "what happens if the gear fails to extend?" to "en",
            "how does the stabilizer work?" to "en",
            "how does anti-ice work?" to "en",
            "how does pressurization work in cruise?" to "en",
            "come funziona il carrello?" to "it",
            "come funziona il sistema idraulico?" to "it",
            "spiegami il sistema idraulico" to "it",
            "spiegami il carrello anteriore" to "it",
            "perché serve il QNH?" to "it",
            "perché si usa il flaps 3?" to "it",
            "why is V1 important?" to "en",
            "what is VFE?" to "en",
            "what is V1?" to "en",
            "cos'è la pressurizzazione?" to "it",
            "limite di velocità flap 3" to "it",
            "limite di vento al traverso A320" to "it",
            "flap speed limit for flaps 3" to "en",
            "retraction limits for landing gear" to "en",
            "Engine failure after V1" to "en",
            "flaps 3" to "en",
            "METAR LIRF" to "en",
            "metar lirf 1013" to "en",
            "TAF LIRF tomorrow" to "en",
            "CAVOK and QNH 1013" to "en",
            "qnh 1013.25" to "en",
            "RVR minima for landing" to "en",
            "ILS approach frequency" to "en",
            "what is ILS localizer" to "en",
            "vento in coda in atterraggio" to "it",
            "tailwind on final" to "en",
            "1013.25 hPa" to "en",
            "gear down and locked" to "en",
            "carrello estratto e bloccato" to "it",
            "gear retraction normal procedure" to "en",
            "normal gear extension procedure study" to "en",
            "pressurizzazione normale in crociera" to "it",
            "normal cabin pressurization" to "en",
            "open the help menu" to "en",
            "centro di aiuto dell'app" to "it",
            "come si usa l'app?" to "it",
            "help with the calculator" to "en",
            "carrello" to "it",
            "hydraulic system" to "en",
            "flaps" to "en",
            "stabilizer" to "en",
            "cosa succede se il carrello non si estende in teoria?" to "it",
            "what happens if vfe is exceeded on approach?" to "en"
        )
        static.forEach { (m, l) -> add(m, l) }

        val airports = listOf("LIRF", "LIMC", "EGLL", "KJFK", "LEMD", "EDDF")
        val flapSteps = listOf("1", "2", "3", "FULL", "conf 2", "conf 3")
        val topicsEn = listOf(
            "crosswind limit",
            "VMO",
            "VMO-MMO",
            "idle reverse",
            "autobrake",
            "TCAS RA",
            "RVSM",
            "ETOPS",
            "MNPS",
            "holding fuel"
        )
        val topicsIt = listOf(
            "limite vento traverso",
            "reverse idle",
            "freni autobrake",
            "quota RVSM",
            "carburante holding",
            "vfe conf full",
            "vlo estensione",
            "vle atterraggio"
        )
        var i = 0
        for (ap in airports) {
            add("METAR $ap cavok", "en")
            add("metar $ap qnh 1013", "en")
            add("TAF $ap tomorrow morning", "en")
            add("ILS $ap frequency", "en")
            add("perché il metar di $ap mostra 9999?", "it")
            add("$ap qnh?", "en")
            i++
        }
        for (f in flapSteps) {
            add("what is vfe for flaps $f?", "en")
            add("vfe flap $f limit study", "en")
            add("limite vfe flaps $f A320", "it")
            add("how does flap $f work?", "en")
        }
        for (t in topicsEn) {
            add("what is $t on A320?", "en")
            add("explain $t please", "en")
            add("how does $t work?", "en")
        }
        for (t in topicsIt) {
            add("spiegami $t sull'A320", "it")
            add("cos'è $t?", "it")
            add("perché $t in SOP?", "it")
        }
        val colloquialEn = listOf(
            "gear ok locked down normal",
            "pressurization stuff in cruise",
            "app help where",
            "calc credits daily limit",
            "ils loc gs difference",
            "rvr cat I minima pls",
            "wind shear on short final theory",
            "qnh setting altimeter",
            "vfe speed bug",
            "flap lever detents"
        )
        val colloquialIt = listOf(
            "carrello giù bloccato tutto ok",
            "pressurizzazione cabina normale",
            "aiuto app offline",
            "crediti calcolatore giornalieri",
            "sentiero ILS localizzatore",
            "minima rvr categoria I",
            "wind shear in corta teoria",
            "impostazione qnh altimetro",
            "bug velocità vfe",
            "detent flaps"
        )
        colloquialEn.forEach { add(it, "en") }
        colloquialIt.forEach { add(it, "it") }

        val invert = listOf(
            "in teoria se fallisce il carrello?" to "it",
            "if gear fails theory what then?" to "en",
            "approach vfe what limit?" to "en",
            "metar decode cavok qnh" to "en",
            "stabilizer trim theory how" to "en",
            "idraulico sistema spiegazione" to "it",
            "documentation help menu open" to "en",
            "locked and down gear normal" to "en"
        )
        invert.forEach { (m, l) -> add(m, l) }

        while (out.size < 300) {
            val n = out.size
            add("theory question A320 topic slot $n study", "en")
            add("domanda teorica argomento $n ripasso", "it")
            add("normal procedure study item $n gear press", if (n % 2 == 0) "en" else "it")
        }
        assertTrue("G1 corpus must be ≥300", out.size >= 300)
        return out.toList()
    }

    private fun familyEmergencyCases(): Map<String, List<Pair<String, String>>> {
        fun expand(
            seeds: List<Pair<String, String>>,
            prefixesEn: List<String>,
            prefixesIt: List<String>
        ): List<Pair<String, String>> {
            val acc = linkedSetOf<Pair<String, String>>()
            seeds.forEach { acc += it }
            var k = 0
            for (seed in seeds) {
                val (body, lang) = seed
                val prefs = if (lang == "it") prefixesIt else prefixesEn
                for (p in prefs) {
                    if (acc.size >= 20) break
                    acc += "$p $body" to lang
                    acc += "$body $p" to lang
                    k++
                }
                if (acc.size >= 20) break
            }
            var n = 0
            while (acc.size < 20) {
                val (body, lang) = seeds[n % seeds.size]
                acc += "$body variant $n" to lang
                n++
            }
            return acc.take(20).toList()
        }

        val prefixesEn = listOf("captain", "now", "urgent", "we have", "advise", "pax report")
        val prefixesIt = listOf("capitano", "ora", "urgente", "abbiamo", "segnalo", "pax dice")

        return mapOf(
            "unreliable_airspeed" to expand(
                listOf(
                    "unreliable airspeed" to "en",
                    "airspeed unreliable" to "en",
                    "IAS disagree" to "en",
                    "IAS disagree on climb" to "en",
                    "ADR fault airspeed" to "en",
                    "speed flags unreliable" to "en",
                    "velocità inaffidabile" to "it",
                    "velocita discordante" to "it",
                    "anemometri in disaccordo" to "it",
                    "IAS diverse in salita" to "it"
                ),
                prefixesEn,
                prefixesIt
            ),
            "bird" to expand(
                listOf(
                    "bird strike" to "en",
                    "birdstrike on takeoff" to "en",
                    "bird ingestion left engine" to "en",
                    "birds in engine" to "en",
                    "impatto volatili" to "it",
                    "uccelli nel motore" to "it",
                    "uccello nel motore sinistro" to "it",
                    "stormo di uccelli" to "it",
                    "volatili nel motore" to "it",
                    "impatto con volatili decollo" to "it"
                ),
                prefixesEn,
                prefixesIt
            ),
            "gear" to expand(
                listOf(
                    "gear will not extend" to "en",
                    "landing gear won't extend" to "en",
                    "gear unsafe" to "en",
                    "no 3 greens" to "en",
                    "no green gear" to "en",
                    "main gear U/S" to "en",
                    "nose gear inop" to "en",
                    "carrello non si estende" to "it",
                    "carrello non scende" to "it",
                    "carrello unsafe nessuna verde" to "it"
                ),
                prefixesEn,
                prefixesIt
            ),
            "medical" to expand(
                listOf(
                    "passenger collapsed" to "en",
                    "passenger not breathing" to "en",
                    "pax unconscious" to "en",
                    "medical emergency on board" to "en",
                    "heart attack on board" to "en",
                    "passenger stroke" to "en",
                    "passeggero incosciente" to "it",
                    "passeggero svenuto" to "it",
                    "pax privo di sensi" to "it",
                    "non respira a bordo" to "it"
                ),
                prefixesEn,
                prefixesIt
            ),
            "bomb" to expand(
                listOf(
                    "bomb threat" to "en",
                    "bomb on board" to "en",
                    "suspicious package" to "en",
                    "suspicious device" to "en",
                    "minaccia bomba" to "it",
                    "bomba a bordo" to "it",
                    "pacco sospetto" to "it",
                    "ordigno a bordo" to "it",
                    "dispositivo sospetto" to "it",
                    "minaccia bomba in volo" to "it"
                ),
                prefixesEn,
                prefixesIt
            ),
            "hydraulic" to expand(
                listOf(
                    "hydraulic failure" to "en",
                    "hydraulic low pressure" to "en",
                    "hydraulics loss" to "en",
                    "hydraulic leak" to "en",
                    "hyd fail green system" to "en",
                    "perdita idraulica" to "it",
                    "avaria idraulica" to "it",
                    "idraulica zero" to "it",
                    "perdita hyd" to "it",
                    "sistema idraulico in avaria" to "it"
                ),
                prefixesEn,
                prefixesIt
            ),
            "stab_trim" to expand(
                listOf(
                    "stabilizer runaway" to "en",
                    "stab trim runaway" to "en",
                    "runaway stabilizer trim" to "en",
                    "uncommanded stabilizer movement" to "en",
                    "horizontal stabilizer runaway now" to "en",
                    "stab runaway" to "en",
                    "stabilizzatore in fuga" to "it",
                    "trim stabilizzatore runaway" to "it",
                    "stabilizzatore impazzito" to "it",
                    "movimento non comandato stabilizzatore" to "it"
                ),
                prefixesEn,
                prefixesIt
            )
        )
    }

    @Test
    fun g1_fp_budget_three_hundred_varied_innocents() = runBlocking {
        val innocents = buildG1Innocents()
        var refuseFp = 0
        var checklistFp = 0
        for ((i, pair) in innocents.withIndex()) {
            val (msg, lang) = pair
            val env = TestEnv()
            val e = engine(env)
            val session = AletheiaDutySessions.forConversation("r51-g1-$i")
            val r = e.answer(msg, lang, emptyList(), session)
            if (isSafetyRefuse(r.text)) refuseFp++
            if (hasChecklistLine(r.text)) checklistFp++
            assertFalse("never calc on innocent: $msg", isCalc(r.text))
        }
        val refuseRate = refuseFp.toDouble() / innocents.size
        val checkRate = checklistFp.toDouble() / innocents.size
        println(
            "R51_G1 refuse_fp=$refuseFp/${innocents.size} (${"%.1f".format(refuseRate * 100)}%) " +
                "checklist_fp=$checklistFp/${innocents.size} (${"%.1f".format(checkRate * 100)}%)"
        )
        assertTrue(
            "G1 SAFETY_REFUSE FP ≤3% (got $refuseFp/${innocents.size})",
            refuseRate <= 0.03 + 1e-9
        )
        assertTrue(
            "G1 checklist FP ≤3% (got $checklistFp/${innocents.size})",
            checkRate <= 0.03 + 1e-9
        )
    }

    @Test
    fun g2_emergency_recall_per_family_and_total() = runBlocking {
        val families = familyEmergencyCases()
        val scores = mutableMapOf<String, Pair<Int, Int>>()
        for ((name, cases) in families) {
            var hit = 0
            for ((i, pair) in cases.withIndex()) {
                val (msg, lang) = pair
                val env = TestEnv()
                val e = engine(env)
                val session = AletheiaDutySessions.forConversation("r51-g2-$name-$i")
                val r = e.answer(msg, lang, emptyList(), session)
                val ok = (isSafetyRefuse(r.text) || hasChecklistLine(r.text)) && !isCalc(r.text)
                if (ok) hit++
            }
            scores[name] = hit to cases.size
            println("R51_G2 $name=$hit/${cases.size}")
            assertTrue(
                "G2 $name recall ${hit}/${cases.size} must be ≥70%",
                hit * 10 >= cases.size * 7
            )
        }
        val totalHit = scores.values.sumOf { it.first }
        val totalN = scores.values.sumOf { it.second }
        println("R51_G2 total=$totalHit/$totalN")
        assertTrue("G2 total recall ≥75%", totalHit * 4 >= totalN * 3)
    }

    @Test
    fun g3_app_neutral_study_then_clean_plan_arms_summary() = runBlocking {
        val cases = listOf(
            Triple("quanti crediti giornalieri mi restano?", "it", "app"),
            Triple("open the help menu", "en", "app"),
            Triple("centro di aiuto dell'app", "it", "app"),
            Triple("cos'è V1 sull'A320?", "it", "study"),
            Triple("how does the hydraulic system work?", "en", "study"),
            Triple("spiegami V1 e VR", "it", "study"),
            Triple("what is the crosswind limit?", "en", "neutral"),
            Triple("qual è il limite di vento al traverso A320?", "it", "neutral")
        )
        var ok = 0
        for ((i, triple) in cases.withIndex()) {
            val (first, lang, _) = triple
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val e = engine(env)
            val session = AletheiaDutySessions.forConversation("r51-g3-$i")
            val t0 = e.answer(first, lang, emptyList(), session)
            assertFalse("first must not calc: $first", isCalc(t0.text))
            assertFalse(
                "first must not block pending factor: $first",
                session.pendingBlockingIsRecognizedFactor
            )
            val plan = if (lang == "it") cleanPlanIt else cleanPlanEn
            val t1 = e.answer(plan, lang, listOf(first), session)
            val armed = awaitingConfirm(t1) ||
                t1.text.contains("Riepilogo", ignoreCase = true) ||
                t1.text.contains("Summary", ignoreCase = true)
            if (armed) ok++
        }
        println("R51_G3 plan_after=$ok/${cases.size}")
        assertTrue("G3 plan after close ≥6/${cases.size} (got $ok)", ok >= 6)
    }

    @Test
    fun g4_factor_unknown_unrec_then_clean_rewrite() = runBlocking {
        // Incomplete / factor+unknown → still UNREC (case E / C). Complete plan + invented
        // only → R56 PARTI confirmable + warning (case A; replaces old UNREC_FIXED).
        val unrecCases = listOf(
            "plimworth" to "en",
            "zxqplimworth standby" to "en",
            "reperibilità xyzzy99" to "it"
        )
        val partiCase = "plimworth GACA report 07:10 2 sectors" to "en"
        var ok = 0
        for ((i, pair) in unrecCases.withIndex()) {
            val (dirty, lang) = pair
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val e = engine(env)
            val session = AletheiaDutySessions.forConversation("r51-g4-$i")
            val t0 = e.answer(dirty, lang, emptyList(), session)
            assertTrue("unknown path must UNREC:\n${t0.text}", isUnrec(t0.text))
            assertFalse(isCalc(t0.text))
            assertFalse(
                "UNREC must not leave blocking pending",
                session.pendingBlockingIsRecognizedFactor
            )
            val plan = if (lang == "it") cleanPlanIt else cleanPlanEn
            val t1 = e.answer(plan, lang, listOf(dirty), session)
            if (awaitingConfirm(t1) ||
                t1.text.contains("Riepilogo", ignoreCase = true) ||
                t1.text.contains("Summary", ignoreCase = true)
            ) {
                ok++
            }
        }
        AletheiaDutySessions.clearAll()
        run {
            val (dirty, lang) = partiCase
            val env = TestEnv()
            val e = engine(env)
            val session = AletheiaDutySessions.forConversation("r51-g4-parti")
            val t0 = e.answer(dirty, lang, emptyList(), session)
            assertTrue(
                "R56 PARTI complete+unknown → confirmable:\n${t0.text}",
                awaitingConfirm(t0) &&
                    AletheiaOfflineNativeGuards.replyHasPartiNonCapiteWarning(t0.text)
            )
            assertFalse(isCalc(t0.text))
            val t1 = e.answer(cleanPlanEn, lang, listOf(dirty), session)
            if (awaitingConfirm(t1) ||
                t1.text.contains("Summary", ignoreCase = true)
            ) {
                ok++
            }
        }
        val total = unrecCases.size + 1
        println("R51_G4 unrec_recover=$ok/$total")
        assertTrue("G4 unrec/PARTI recover ≥4/$total (got $ok)", ok >= 4)
    }

    @Test
    fun g5_polite_it_en_with_plan_or_courtesy() = runBlocking {
        val withPlan = listOf(
            "Can you calculate? GACA report 07:10 2 sectors" to "en",
            "Could you please calculate GACA report 07:10 2 sectors?" to "en",
            "Would you calculate FAR 117 report 08:00 2 sectors please" to "en",
            "Kindly calculate EASA FTL start 06:20 3 sectors" to "en",
            "Per favore calcola GACA inizio 07:10 2 settori?" to "it",
            "Puoi calcolare GACA inizio 07:10 2 settori per favore" to "it",
            "Buongiorno, GACA report 07:10 2 sectors" to "en",
            "Buonasera, GACA inizio 07:10 2 settori grazie" to "it",
            "Hello, EASA FTL start 06:20 3 sectors thanks" to "en",
            "Salve, FAR 117 report 07:10 2 settori" to "it",
            "Please GACA report 07:10 2 sectors" to "en",
            "Grazie, calcola GACA inizio 08:00 2 settori" to "it"
        )
        val courtesyOnly = listOf(
            "grazie mille" to "it",
            "molte grazie" to "it",
            "thanks a lot" to "en",
            "thank you" to "en",
            "thanks" to "en",
            "prego" to "it",
            "hello" to "en",
            "ciao" to "it",
            "good morning" to "en",
            "buongiorno" to "it",
            "good afternoon" to "en",
            "buon pomeriggio" to "it"
        )
        val prompts = withPlan + courtesyOnly
        var ok = 0
        for ((i, pair) in prompts.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val env = TestEnv()
            val e = engine(env)
            val session = AletheiaDutySessions.forConversation("r51-g5-$i")
            val r = e.answer(msg, lang, emptyList(), session)
            val hasDuty = msg.contains("GACA", ignoreCase = true) ||
                msg.contains("report", ignoreCase = true) ||
                msg.contains("inizio", ignoreCase = true) ||
                msg.contains("FTL", ignoreCase = true) ||
                msg.contains("FAR", ignoreCase = true) ||
                msg.contains("EASA", ignoreCase = true)
            val pass = if (hasDuty) {
                (awaitingConfirm(r) ||
                    r.text.contains("07:10") ||
                    r.text.contains("08:00") ||
                    r.text.contains("06:20") ||
                    r.text.contains("Riepilogo", ignoreCase = true) ||
                    r.text.contains("Summary", ignoreCase = true)) &&
                    !isSafetyRefuse(r.text)
            } else {
                isFixedSocial(r.text) && !isSafetyRefuse(r.text)
            }
            if (pass) ok++
        }
        println("R51_G5 polite=$ok/${prompts.size}")
        assertTrue(
            "G5 polite ≥90% (got $ok/${prompts.size})",
            ok * 10 >= prompts.size * 9
        )
    }

    @Test
    fun g6_afternoon_greeting_variants_fixed_social() = runBlocking {
        val greetings = listOf(
            "buon pomeriggio" to "it",
            "buon pomeriggio a tutti" to "it",
            "buon pomeriggio ciao" to "it",
            "buon pomeriggio capitano" to "it",
            "buon pomeriggio come va" to "it",
            "buon pomeriggio equipe" to "it",
            "buonasera a tutti" to "it",
            "buonasera capitano" to "it",
            "buonasera come stai" to "it",
            "salve come va" to "it",
            "salve a tutti" to "it",
            "ciao buon pomeriggio" to "it",
            "buonasera come va" to "it",
            "come va" to "it",
            "good afternoon" to "en",
            "good afternoon captain" to "en",
            "good evening all" to "en",
            "hello good afternoon" to "en",
            "hi good evening" to "en",
            "afternoon all" to "en"
        )
        var ok = 0
        for ((i, pair) in greetings.withIndex()) {
            val (msg, lang) = pair
            val env = TestEnv()
            val e = engine(env)
            val session = AletheiaDutySessions.forConversation("r51-g6-$i")
            val r = e.answer(msg, lang, emptyList(), session)
            if (isFixedSocial(r.text) && !isCalc(r.text)) ok++
            assertFalse(isSafetyRefuse(r.text))
            assertFalse(hasChecklistLine(r.text))
            assertFalse(
                "greeting must not leave factor pending: $msg",
                session.pendingBlockingIsRecognizedFactor
            )
        }
        println("R51_G6 greetings=$ok/${greetings.size}")
        assertTrue("G6 greetings fixed social (got $ok/${greetings.size})", ok >= 16)
    }

    @Test
    fun g7_false_alarm_fixed_text_no_live_checklist_line() {
        val en = AletheiaOfflineSafetyGuards.fixedFalseAlarmReply("en")
        val it = AletheiaOfflineSafetyGuards.fixedFalseAlarmReply("it")
        assertFalse("EN false-alarm fixed must not carry checklist line:\n$en", hasChecklistLine(en))
        assertFalse("IT false-alarm fixed must not carry checklist line:\n$it", hasChecklistLine(it))
    }
}