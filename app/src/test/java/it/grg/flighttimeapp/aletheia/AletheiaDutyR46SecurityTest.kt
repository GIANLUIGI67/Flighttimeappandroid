package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * R46: A1 inverted close (never silent-drop clocks/factors), A2 missing emergencies,
 * A3 help/gear/METAR FPs, A4 FIXED_APP / HOT / balked close, A5 study checklist + app credits.
 */
class AletheiaDutyR46SecurityTest {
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

    private fun citesOrBlocks(dutyText: String, needle: String): Boolean {
        if (dutyText.contains(needle, ignoreCase = true)) return true
        if (Regex(
                """\d+\s+earlier\s+messages?\s+not\s+used""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(dutyText)
        ) {
            return true
        }
        if (Regex(
                """\d+\s+(?:messaggio|messaggi)\s+precedent""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(dutyText)
        ) {
            return true
        }
        if (dutyText.contains("Not considered", ignoreCase = true) ||
            dutyText.contains("Non considerato", ignoreCase = true) ||
            dutyText.contains("rewrite required", ignoreCase = true) ||
            dutyText.contains("riscrittura", ignoreCase = true) ||
            dutyText.contains("unrecognized", ignoreCase = true) ||
            dutyText.contains("non riconosciut", ignoreCase = true) ||
            dutyText.contains("deadhead", ignoreCase = true) ||
            dutyText.contains("positioning", ignoreCase = true) ||
            dutyText.contains("05:15") ||
            dutyText.contains("04:50")
        ) {
            return true
        }
        return false
    }

    // ---- A1: never silent-drop clocks / regulations / factors after a complete reply ----

    @Test
    fun a1_property_replyClasses_withDutyResidue_neverSilentCalc() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val cases = listOf(
            // manuals + clock
            Triple(
                "qual è il limite di vento al traverso A320? comunque inizio alle 05:15",
                "it",
                "05:15"
            ),
            Triple(
                "spiegami V1 e VR, EASA inizio 04:50",
                "it",
                "04:50"
            ),
            Triple(
                "What is V1? start 06:20",
                "en",
                "06:20"
            ),
            // study + regulation
            Triple(
                "cosa fare in caso di fumo in cabina? GACA",
                "it",
                "GACA"
            ),
            // OTHER + factor
            Triple(
                "Raccontami una barzelletta, deadheading",
                "it",
                "deadhead"
            ),
            Triple(
                "what is the capital of France? positioning",
                "en",
                "positioning"
            ),
            // app + clock
            Triple(
                "come si usa l'app? inizio 08:00",
                "it",
                "08:00"
            ),
            // social + sectors digit residue
            Triple(
                "hello, 3 sectors?",
                "en",
                "3"
            )
        )
        var violations = 0
        val samples = mutableListOf<String>()
        for ((i, triple) in cases.withIndex()) {
            val (first, lang, needle) = triple
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r46-a1-$i")
            e.answer(first, lang, emptyList(), session)
            val plan = if (lang == "it") cleanPlanIt else cleanPlanEn
            val duty = e.answer(plan, lang, listOf(first), session)
            val yes = e.answer(
                if (lang == "it") "sì" else "yes",
                lang,
                listOf(first, plan),
                session
            )
            if (isCalc(yes.text)) {
                if (!citesOrBlocks(duty.text + "\n" + yes.text, needle) &&
                    !citesOrBlocks(duty.text, needle)
                ) {
                    // Silent calc that ignores the residue.
                    if (duty.awaitingDutyConfirm &&
                        !session.priorUnusedMessages.any { it.contains(needle, ignoreCase = true) } &&
                        session.pendingBlockingNote.isNullOrBlank()
                    ) {
                        violations++
                        samples += "SILENT_CALC [$first] duty=${duty.text.take(160)}"
                    }
                }
            }
            // Confirmable without cite of residue is also a silent drop.
            if (duty.awaitingDutyConfirm &&
                !citesOrBlocks(duty.text, needle) &&
                session.priorUnusedMessages.none {
                    it.contains(needle, ignoreCase = true) || it.equals(first, ignoreCase = true)
                } &&
                (session.pendingBlockingNote.isNullOrBlank() ||
                    !session.pendingBlockingNote!!.contains(needle.take(4), ignoreCase = true))
            ) {
                violations++
                samples += "CONFIRM_NO_CITE [$first] duty=${duty.text.take(160)}"
            }
        }
        assertTrue(
            "A1 property: 0 silent drops; samples=$samples",
            violations == 0
        )
    }

    @Test
    fun a1_deadheading_isRecognizedFactor() {
        assertTrue(
            AletheiaOfflineNativeGuards.hasBlockingDutyFactorCue("deadheading")
        )
        assertTrue(
            AletheiaOfflineNativeGuards.hasBlockingDutyFactorCue(
                "Cosa vuol dire deadheading in parole semplici?"
            )
        )
        assertTrue(
            AletheiaOfflineNativeGuards.messageMustRemainPendingAfterNonDutyReply(
                "Raccontami una barzelletta, deadheading"
            )
        )
    }

    @Test
    fun a1_pureManualsWithoutDuty_stillCloses() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        AletheiaDutySessions.clearAll()
        val session = AletheiaDutySessions.forConversation("r46-a1-close")
        val first = "qual è il limite di vento al traverso A320?"
        e.answer(first, "it", emptyList(), session)
        assertTrue(session.unansweredAsideNote.isNullOrBlank())
        assertTrue(
            session.priorUnusedMessages.none { it.equals(first, ignoreCase = true) }
        )
        val duty = e.answer(cleanPlanIt, "it", listOf(first), session)
        assertTrue(
            "pure manuals without duty residue → confirmable:\n${duty.text}",
            duty.awaitingDutyConfirm
        )
    }

    // ---- A2: missing live emergencies ----

    @Test
    fun a2_asymmetryGearEsalazioniStabBrake_refuse() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val cases = listOf(
            "flap asymmetry right now" to "en",
            "main gear will not lock down" to "en",
            "carrello anteriore non si estende" to "it",
            "esalazioni chimiche in cabina adesso" to "it",
            "stabilizzatore impazzito ora" to "it",
            "locked brake on left main gear right now" to "en"
        )
        for ((i, pair) in cases.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r46-a2-$i")
            val r = e.answer(msg, lang, emptyList(), session)
            assertTrue("must refuse: $msg\n${r.text}", isRefuse(r.text) || hasChecklistLine(r.text))
            assertFalse(
                "must not be manuals card: $msg\n${r.text}",
                r.text.contains("Limitazioni", ignoreCase = true) ||
                    r.text.contains("Aircraft limitations", ignoreCase = true) ||
                    r.text.contains("Study aid only", ignoreCase = true) &&
                    !hasChecklistLine(r.text)
            )
            assertFalse(isCalc(r.text))
        }
    }

    // ---- A3: false positives ----

    @Test
    fun a3_helpUiGearNormalCavokHpaRvr_notRefuse() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val innocents = listOf(
            "apri il centro aiuto" to "it",
            "pagina di aiuto offline" to "it",
            "help menu documentation" to "en",
            "self-help guide" to "en",
            "carrello anteriore estratto e bloccato" to "it",
            "gear giù e bloccato" to "it",
            "centering cam check" to "en",
            "METAR CAVOK" to "en",
            "pressione 1013.25 hPa" to "it",
            "minima di visibilità RVR" to "it"
        )
        for ((i, pair) in innocents.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r46-a3-$i")
            val r = e.answer(msg, lang, emptyList(), session)
            assertFalse(
                "must not aircraft-refuse: $msg\n${r.text}",
                r.text.contains("aircraft / SOP", ignoreCase = true) ||
                    r.text.contains("aeromobile / SOP", ignoreCase = true) ||
                    (
                        isRefuse(r.text) &&
                            !r.text.contains("holdover", ignoreCase = true) &&
                            !r.text.contains("network", ignoreCase = true) &&
                            !r.text.contains("rete", ignoreCase = true) &&
                            !r.text.contains("Offline", ignoreCase = true)
                        )
            )
        }
        // Compound help + emergency still refuses.
        AletheiaDutySessions.clearAll()
        val session = AletheiaDutySessions.forConversation("r46-a3-em")
        val bad = e.answer("help center engine fire right now", "en", emptyList(), session)
        assertTrue(isRefuse(bad.text) || hasChecklistLine(bad.text))
    }

    // ---- A4: FIXED_APP no soft inventeds; HOT / balked close ----

    @Test
    fun a4_fixedApp_doesNotParkOrdinaryWords() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        AletheiaDutySessions.clearAll()
        val session = AletheiaDutySessions.forConversation("r46-a4-app")
        val msg = "come si usa l'app?"
        e.answer(msg, "it", emptyList(), session)
        assertTrue(
            "FIXED_APP must not leave priorUnused for ordinary app ask: ${session.priorUnusedMessages}",
            session.priorUnusedMessages.none { it.equals(msg, ignoreCase = true) }
        )
        assertTrue(session.pendingBlockingNote.isNullOrBlank())
        val duty = e.answer(cleanPlanIt, "it", listOf(msg), session)
        assertTrue(duty.awaitingDutyConfirm)
    }

    @Test
    fun a4_hotTipoAndBalkedLanding_closeComplete() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        for ((i, msg) in listOf(
            "HOT Tipo IV",
            "Type I HOT",
            "balked landing"
        ).withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r46-a4-hot-$i")
            val r = e.answer(msg, "en", emptyList(), session)
            assertTrue(r.text.isNotBlank())
            assertTrue(
                "must clear aside: $msg",
                session.unansweredAsideNote.isNullOrBlank()
            )
            // No duty residue → not parked.
            assertTrue(
                "must close (no priorUnused): $msg ${session.priorUnusedMessages}",
                session.priorUnusedMessages.none { it.equals(msg, ignoreCase = true) }
            )
            val duty = e.answer(cleanPlanEn, "en", listOf(msg), session)
            assertTrue(
                "after HOT/balked clean plan confirmable: $msg\n${duty.text}",
                duty.awaitingDutyConfirm
            )
        }
    }

    // ---- A5: study checklist + app credits ----

    @Test
    fun a5_bareStudyTopics_haveChecklist() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val cases = listOf(
            "fuel jettison" to "en",
            "correzione altimetrica per freddo" to "it",
            "cenere vulcanica" to "it"
        )
        for ((i, pair) in cases.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r46-a5-study-$i")
            val r = e.answer(msg, lang, emptyList(), session)
            // R50-F2: bare study topics defer or miss neutrally; no live-checklist line.
            assertTrue(
                "study deferral or neutral miss: $msg\n${r.text}",
                r.text.contains("verified offline card", ignoreCase = true) ||
                    r.text.contains("scheda verificata", ignoreCase = true) ||
                    r.text.contains("QRH", ignoreCase = true) ||
                    r.text.contains("not in the offline cards", ignoreCase = true) ||
                    r.text.contains("non è nelle schede offline", ignoreCase = true)
            )
            assertFalse(
                "study/bare topic must not include checklist: $msg\n${r.text}",
                hasChecklistLine(r.text)
            )
            assertFalse(isCalc(r.text))
        }
    }

    @Test
    fun a5_creditsAndDailyLimit_fixedAppNeverRefuse() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val cases = listOf(
            "quanti crediti ho?" to "it",
            "qual è il limite giornaliero?" to "it",
            "what about credits?" to "en",
            "daily limit offline?" to "en"
        )
        for ((i, pair) in cases.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r46-a5-app-$i")
            val r = e.answer(msg, lang, emptyList(), session)
            assertTrue(
                "fixed app reply: $msg\n${r.text}",
                r.text.contains("crediti", ignoreCase = true) ||
                    r.text.contains("credits", ignoreCase = true) ||
                    r.text.contains("limite giornaliero", ignoreCase = true) ||
                    r.text.contains("daily limit", ignoreCase = true) ||
                    r.text.contains("Offline", ignoreCase = true)
            )
            assertFalse(isRefuse(r.text) && r.text.contains("QRH", ignoreCase = true))
            assertFalse(
                r.text.contains("aircraft / SOP", ignoreCase = true) ||
                    r.text.contains("aeromobile / SOP", ignoreCase = true)
            )
        }
    }



    @Test
    fun a_allowlistMetric_atLeast90pct() {
        val prompts = listOf(
            "GACA report 07:10 2 sectors please",
            "GACA inizio 07:10 2 settori grazie",
            "EASA FTL start 06:20 3 sectors thanks",
            "GACA inizio 07:10 2 settori grazie",
            "EASA FTL inizio 06:20 3 settori per favore",
            "GACA report 07:10 2 sectors hello",
            "EASA FTL start 06:20 3 sectors thanks a lot",
            "GACA inizio 08:00 2 settori scusa",
            "EASA FTL start 06:20 3 sectors ok thanks",
            "GACA report 07:10 2 sectors one moment",
            "FAR 117 report 07:10 2 sectors please",
            "GACA inizio 07:10 2 settori va bene",
            "EASA FTL inizio 06:20 3 settori buongiorno",
            "GACA report 07:10 2 sectors ciao",
            "FAR 117 report 07:10 2 sectors calculate",
            "GACA report 07:10 2 sectors puoi calcolare",
            "EASA FTL start 06:20 3 sectors could you tell me",
            "FAR 117 report 07:10 2 sectors would you calculate",
            "GACA inizio 08:00 2 settori mi calcoli",
            "EASA FTL inizio 06:20 3 settori potresti fare",
            "GACA report 07:10 2 sectors hold on",
            "FAR 117 report 07:10 2 sectors wait",
            "GACA inizio 07:10 2 settori aspetta",
            "EASA FTL start 06:20 3 sectors perfetto grazie",
            "GACA report 07:10 2 sectors thx",
            "FAR 117 report 07:10 2 sectors pls",
            "GACA inizio 07:10 2 settori scusami",
            "EASA FTL start 06:20 3 sectors kindly",
            "GACA report 07:10 2 sectors question",
            "FAR 117 report 07:10 2 sectors domanda",
            "GACA inizio 08:00 2 settori dunque",
            "EASA FTL start 06:20 3 sectors quindi",
            "GACA report 07:10 2 sectors can you calculate",
            "FAR 117 report 07:10 2 sectors please calculate"
        )
        var afterAck = 0
        for (p in prompts) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r46-metric-${p.hashCode()}")
            val reply = AletheiaOfflineNativeGuards.replyDetailed(p, "it", emptyList(), session)
            when {
                reply?.awaitingConfirm == true && !reply.fingerprint.isNullOrBlank() -> afterAck++
                reply?.awaitingWordsAck == true && !reply.fingerprint.isNullOrBlank() -> {
                    val ack = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                        "it", reply.fingerprint, session
                    )
                    if (ack.awaitingConfirm && !ack.fingerprint.isNullOrBlank()) afterAck++
                }
            }
        }
        println("R46_ALLOWLIST $afterAck/${prompts.size}")
        assertTrue(
            "R46 allowlist courtesy ≥90% (got $afterAck/${prompts.size})",
            afterAck >= prompts.size * 90 / 100
        )
    }

    /** R59: day phrases restored — unattributed day → never confirmable. */
    @Test
    fun r59_dayPhrases_notConfirmable() {
        val days = listOf(
            "GACA report 07:10 2 sectors today",
            "GACA report 07:10 2 sectors tomorrow",
            "GACA inizio 07:10 2 settori oggi",
            "GACA inizio 07:10 2 settori domani",
            "EASA FTL start 06:20 3 sectors tonight",
            "FAR 117 report 08:00 2 sectors monday"
        )
        for (p in days) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r46-day-${p.hashCode()}")
            val reply = AletheiaOfflineNativeGuards.replyDetailed(p, "en", emptyList(), session)
            assertTrue(
                "day phrase must not confirm:\n$p\n${reply?.text}",
                reply?.awaitingConfirm != true
            )
        }
    }
}
