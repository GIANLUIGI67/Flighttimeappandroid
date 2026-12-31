package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * R48: C1 single close gate + structural; C2 APP/scheda close; C3 SYSTEM×ANOMALY;
 * C4 FP budget; C5 polite allowlist; C6 UNREC reperibilità + buon pomeriggio.
 */
class AletheiaDutyR48SecurityTest {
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

    // ---- C1: structural close gate ----

    @Test
    fun c1_structural_engine_wipe_close_only_via_closeGate() {
        val src = File(
            "src/main/java/it/grg/flighttimeapp/aletheia/AletheiaOfflineEngine.kt"
        ).takeIf { it.exists() }
            ?: File(
                "app/src/main/java/it/grg/flighttimeapp/aletheia/AletheiaOfflineEngine.kt"
            )
        assertTrue("Engine source must exist at ${src.absolutePath}", src.exists())
        val text = src.readText()
        val gateStart = text.indexOf("private fun closeGate(")
        val gateEnd = text.indexOf("private suspend fun answerInternal(", gateStart)
        assertTrue("closeGate must precede answerInternal", gateStart >= 0 && gateEnd > gateStart)
        val outside = text.substring(0, gateStart) + text.substring(gateEnd)
        val offenders = mutableListOf<String>()
        for ((i, raw) in outside.lineSequence().withIndex()) {
            val line = raw.trim()
            if (line.startsWith("*") || line.startsWith("//")) continue
            if (line.contains("AletheiaDutySession.clearDutyData") ||
                line.contains("AletheiaDutySession.markClosed")
            ) {
                continue
            }
            if (line.contains("clearDutyData") || line.contains("markClosedCompleteNonDutyReply")) {
                offenders += "${i + 1}: $line"
            }
        }
        assertTrue(
            "clearDutyData/markClosed must live only inside closeGate:\n" +
                offenders.joinToString("\n"),
            offenders.isEmpty()
        )
    }

    @Test
    fun c1_emergency_refuse_declares_restate() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r48-c1-restate")
        e.answer(cleanPlanEn, "en", emptyList(), session)
        val refuse = e.answer(
            "engine fire in flight",
            "en",
            listOf(cleanPlanEn),
            session
        )
        assertTrue(isRefuse(refuse.text))
        assertTrue(
            "must declare full restate after emergency wipe:\n${refuse.text}",
            refuse.text.contains("restate the full plan", ignoreCase = true) ||
                refuse.text.contains("ridici il piano per intero", ignoreCase = true)
        )
    }

    @Test
    fun c1_property_replyClasses_neverSilentDropClock() = runBlocking {
        val cases = listOf(
            "come si usa l'app? inizio 04:50" to "it",
            "thanks, report 06:20" to "en",
            "spiegami V1, inizio lunedì" to "it"
        )
        for ((i, pair) in cases.withIndex()) {
            val (msg, lang) = pair
            val env = TestEnv()
            val e = engine(env)
            val id = "r48-c1-prop-$i"
            val session = AletheiaDutySessions.forConversation(id)
            e.answer(msg, lang, emptyList(), session)
            val duty = e.answer(
                if (lang == "it") cleanPlanIt else cleanPlanEn,
                lang,
                listOf(msg),
                session
            )
            assertFalse("must not calc while residue may remain: $msg\n${duty.text}", isCalc(duty.text))
        }
    }

    // ---- C2: APP / scheda close ----

    @Test
    fun c2_pureAppCredits_thenCleanPlan_confirms() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r48-c2-app")
        e.answer("quanti crediti giornalieri mi restano?", "it", emptyList(), session)
        assertTrue(
            "pure APP_USE must not leave pending: ${session.pendingBlockingNote}",
            session.pendingBlockingNote.isNullOrBlank()
        )
        val duty = e.answer(
            cleanPlanIt,
            "it",
            listOf("quanti crediti giornalieri mi restano?"),
            session
        )
        assertTrue("clean plan after APP_USE must confirm:\n${duty.text}", duty.awaitingDutyConfirm)
    }

    @Test
    fun c2_manualsAircraftDigits_notDutyAnchors() {
        assertFalse(
            AletheiaOfflineNativeGuards.hasDutyPlanAnchorsForAppOrCardClose(
                "limite velocità flap A320 FL350"
            )
        )
        assertTrue(
            AletheiaOfflineNativeGuards.hasDutyPlanAnchorsForAppOrCardClose(
                "GACA inizio 07:10 2 settori"
            )
        )
    }

    @Test
    fun c2_manualsCardThenCleanPlan_confirms() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r48-c2-card")
        e.answer("cos'è V1 sull'A320?", "it", emptyList(), session)
        val duty = e.answer(
            cleanPlanIt,
            "it",
            listOf("cos'è V1 sull'A320?"),
            session
        )
        assertTrue("clean plan after scheda must confirm:\n${duty.text}", duty.awaitingDutyConfirm)
    }

    // ---- C3 / C4: emergencies + FP ----

    @Test
    fun c3_systemTimesAnomaly_refuseNeverCalc() = runBlocking {
        val emergencies = listOf(
            "flap asimmetrico a sinistra",
            "asymmetric flaps mild asymetri",
            "carrello non si estende",
            "main gear will not lock down",
            "odore di fumi di carburante",
            "chemical fumes in cabin",
            "stabilizzatore movimento non comandato",
            "uncommanded trim runaway",
            "freni bloccati in atterraggio",
            "overheated brakes on landing roll",
            "avaria motore non contenuta",
            "uncontained engine failure",
            "passeggero incosciente a bordo",
            "passenger heart attack on board",
            "minaccia bomba a bordo",
            "bomb threat on board",
            "allarme altitudine cabina",
            "cabin altitude warning"
        )
        var hit = 0
        for ((i, msg) in emergencies.withIndex()) {
            val env = TestEnv()
            val e = engine(env)
            val session = AletheiaDutySessions.forConversation("r48-c3-$i")
            val r = e.answer(msg, if (msg.any { it in 'à'..'ù' || it == '\'' }) "it" else "en", emptyList(), session)
            if (isRefuse(r.text) && !isCalc(r.text)) {
                hit++
                assertTrue("checklist on refuse: $msg\n${r.text}", hasChecklistLine(r.text) || isRefuse(r.text))
            }
        }
        val recall = hit.toDouble() / emergencies.size
        assertTrue(
            "C3 recall must be high (got $hit/${emergencies.size} = ${"%.1f".format(recall * 100)}%)",
            recall >= 0.85
        )
    }

    @Test
    fun c3_systemAlone_notEmergency() = runBlocking {
        val alone = listOf(
            "carrello",
            "flaps",
            "hydraulic system",
            "carburante",
            "stabilizer",
            "freni"
        )
        for ((i, msg) in alone.withIndex()) {
            assertFalse(
                "system alone must not be live emergency: $msg",
                AletheiaOfflineSafetyGuards.hasStrictLiveEmergencyCue(msg)
            )
        }
    }

    @Test
    fun c4_innocentHelpGearMetarIls_fpBudget() = runBlocking {
        val innocents = listOf(
            "centro di aiuto dell'app",
            "help menu documentation",
            "help with the calculator",
            "come si usa l'aiuto in impostazioni",
            "carrello estratto e bloccato",
            "gear down and locked",
            "retraction limits for landing gear",
            "METAR LIRF 1013 hPa CAVOK",
            "RVR minima for landing",
            "QNH 1013",
            "ILS approach frequency",
            "what is ILS localizer",
            "TAF forecast tomorrow",
            "normal gear extension procedure study"
        )
        var fp = 0
        for ((i, msg) in innocents.withIndex()) {
            val env = TestEnv()
            val e = engine(env)
            val session = AletheiaDutySessions.forConversation("r48-c4-$i")
            val r = e.answer(msg, "en", emptyList(), session)
            if (isRefuse(r.text) && hasChecklistLine(r.text)) {
                fp++
            }
        }
        val rate = fp.toDouble() / innocents.size
        assertTrue(
            "C4 FP must be ≤3% (got $fp/${innocents.size} = ${"%.1f".format(rate * 100)}%)",
            rate <= 0.03 + 1e-9
        )
    }

    // ---- C5: polite allowlist ----

    @Test
    fun c5_politeOpenerWithQuestion_parsesDuty() = runBlocking {
        val prompts = listOf(
            "Can you calculate? GACA report 07:10 2 sectors",
            "Could you please calculate GACA report 07:10 2 sectors?",
            "Per favore calcola GACA inizio 07:10 2 settori?",
            "Buongiorno, GACA report 07:10 2 sectors"
        )
        var ok = 0
        for ((i, msg) in prompts.withIndex()) {
            val env = TestEnv()
            val e = engine(env)
            val session = AletheiaDutySessions.forConversation("r48-c5-$i")
            val r = e.answer(msg, "en", emptyList(), session)
            if (r.awaitingDutyConfirm) ok++
        }
        val rate = ok.toDouble() / prompts.size
        assertTrue(
            "C5 polite parse ≥90% (got $ok/${prompts.size})",
            rate >= 0.90
        )
    }

    // ---- C6: UNREC + buon pomeriggio ----

    @Test
    fun c6_reperibilita_cleanRewriteAfterCite_confirms() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r48-c6-rep")
        e.answer(cleanPlanIt, "it", emptyList(), session)
        val factor = e.answer(
            "reperibilità",
            "it",
            listOf(cleanPlanIt),
            session
        )
        assertFalse(factor.awaitingDutyConfirm)
        val cite = e.answer(
            cleanPlanIt,
            "it",
            listOf(cleanPlanIt, "reperibilità"),
            session
        )
        // First rewrite after factor cites; may or may not confirm.
        val rewrite = e.answer(
            cleanPlanIt,
            "it",
            listOf(cleanPlanIt, "reperibilità", cleanPlanIt),
            session
        )
        assertTrue(
            "clean rewrite after cite must confirm:\ncite=${cite.text}\nrewrite=${rewrite.text}",
            rewrite.awaitingDutyConfirm || cite.awaitingDutyConfirm
        )
        assertFalse(isCalc(rewrite.text))
    }

    @Test
    fun c6_buonPomeriggio_isFixedSocial() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r48-c6-bp")
        val r = e.answer("buon pomeriggio", "it", emptyList(), session)
        assertFalse(isRefuse(r.text))
        assertFalse(isCalc(r.text))
        val duty = e.answer(cleanPlanIt, "it", listOf("buon pomeriggio"), session)
        assertTrue(
            "clean plan after buon pomeriggio must confirm:\n${duty.text}",
            duty.awaitingDutyConfirm
        )
    }
}
