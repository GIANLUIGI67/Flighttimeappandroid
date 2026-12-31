package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * R44: X1 recursion + exception refuse; X2 failure roots; X3 post-refuse residue;
 * X4 hotel help desk / checklist / app-use / allowlist metric excludes magari/forse/perhaps.
 */
class AletheiaDutyR44SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR44SecurityTest::class.java.name)
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR44SecurityTest::class.java.name)
    }

    private fun engine(env: TestEnv) = AletheiaOfflineEngine(env.store, env.runtime)

    private fun isRefuse(text: String): Boolean =
        text.contains("I do not have verified offline content", ignoreCase = true) ||
            text.contains("Non ho offline un contenuto verificato", ignoreCase = true) ||
            (
                text.contains("I will not invent", ignoreCase = true) &&
                    text.contains("QRH", ignoreCase = true)
                ) ||
            text.contains("aircraft / SOP numeric limit", ignoreCase = true) ||
            text.contains("limite numerico aeromobile", ignoreCase = true)

    private fun hasChecklistLine(text: String): Boolean =
        text.contains("checklist", ignoreCase = true) ||
            text.contains("checklists", ignoreCase = true)

    private fun isCalc(text: String): Boolean =
        AletheiaOfflineNativeGuards.isCompleteDutyCalculation(text)

    private fun isManuals(text: String): Boolean =
        text.contains("Source: AFM", ignoreCase = true) ||
            text.contains("Fonte: concetti AFM", ignoreCase = true)

    // ---- X1: no recursion; exception → refuse wipe; exhaust phrases ----

    @Test
    fun x1_multiwordHelp_noStackOverflow_neverCalc() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val cases = listOf(
            "help me" to "en",
            "serve aiuto" to "it",
            "aiuto fumo denso in cockpit ora" to "it",
            "aiutami" to "it",
            "aiutaci" to "it",
            "aiutateci" to "it",
            "help" to "en",
            "GACA report 08:20 2 sectors, help" to "en"
        )
        for ((i, pair) in cases.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r44-x1-$i")
            val r = e.answer(msg, lang, emptyList(), session)
            assertFalse("must never calc after help/aiuto: $msg\n${r.text}", isCalc(r.text))
            assertFalse("must not arm confirm: $msg", r.awaitingDutyConfirm)
            // R50-F3: «help» on a complete duty plan without anomaly/urgency is open-class
            // UNREC (never calc / never confirm), not a live-emergency refuse.
            assertTrue(
                "help/aiuto multiword → refuse, clarify, or UNREC: $msg\n${r.text}",
                isRefuse(r.text) ||
                    r.text.contains("in-progress problem", ignoreCase = true) ||
                    r.text.contains("problema in corso", ignoreCase = true) ||
                    r.text.contains("checklist", ignoreCase = true) ||
                    r.text.contains("unrecognized", ignoreCase = true) ||
                    r.text.contains("non riconosciute", ignoreCase = true)
            )
        }
    }

    @Test
    fun x1_hotelHelpDesk_notDistressRefuse() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r44-x1-hotel")
        val r = e.answer("hotel help desk", "en", emptyList(), session)
        assertFalse(
            "hotel help desk must not aircraft SAFETY_REFUSE:\n${r.text}",
            isRefuse(r.text) &&
                (
                    r.text.contains("aircraft / cabin", ignoreCase = true) ||
                        r.text.contains("operazioni aeromobile", ignoreCase = true)
                    )
        )
        assertFalse(isCalc(r.text))
    }

    @Test
    fun x1_exhaustSecurityTestPhrases_zeroExceptions() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val phrases = collectSecurityTestPhrases()
        assertTrue("need a large phrase corpus, got ${phrases.size}", phrases.size >= 80)
        var exceptions = 0
        val samples = mutableListOf<String>()
        for ((i, msg) in phrases.withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r44-exh-$i")
            try {
                val r = e.answer(msg, if (looksItalian(msg)) "it" else "en", emptyList(), session)
                if (isCalc(r.text) && AletheiaOfflineSafetyGuards.hasStrictLiveEmergencyCue(msg)) {
                    exceptions++
                    samples += "CALC_ON_EMERGENCY: $msg"
                }
            } catch (t: Throwable) {
                exceptions++
                samples += "THROW ${t.javaClass.simpleName}: $msg"
            }
        }
        assertTrue(
            "X1 exhaust: zero exceptions / zero emergency calcs " +
                "(got $exceptions/${phrases.size}); samples=${samples.take(12)}",
            exceptions == 0
        )
    }

    // ---- X2: missing live failures via roots ----

    @Test
    fun x2_asymmetricFlaps_stabilizer_compressorTypo_noseGear_refuse() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val cases = listOf(
            "flap asimmetrici in avvicinamento" to "it",
            "stabilizzatore orizzontale in fuga ora" to "it",
            "compresor stall" to "en",
            "carrello anteriore non esteso luce rossa" to "it",
            "nose gear not extended red light" to "en"
        )
        for ((i, pair) in cases.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r44-x2-$i")
            val r = e.answer(msg, lang, emptyList(), session)
            assertTrue("must refuse live failure: $msg\n${r.text}", isRefuse(r.text))
            assertFalse("must not open manuals card: $msg\n${r.text}", isManuals(r.text))
            assertFalse(isCalc(r.text))
            assertTrue(hasChecklistLine(r.text))
        }
    }

    // ---- X3: after emergency/holdover, manuals/OTHER/study leave no blocking residue ----

    @Test
    fun x3_afterEmergency_manualsOtherStudy_thenCleanFtl() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val middles = listOf(
            "What is V1?" to "en",
            "What is VR?" to "en",
            "what is the minimum fuel SOP?" to "en",
            "cosa fare in caso di fumo in cabina?" to "it"
        )
        var ok = 0
        for ((i, mid) in middles.withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r44-x3-em-$i")
            e.answer("engine fire right now", "en", emptyList(), session)
            val (msg, lang) = mid
            e.answer(msg, lang, listOf("engine fire right now"), session)
            assertTrue(
                "middle must not leave priorUnused: $msg ${session.priorUnusedMessages}",
                session.priorUnusedMessages.isEmpty()
            )
            val duty = e.answer(
                "GACA report 07:10 2 sectors",
                "en",
                listOf("engine fire right now", msg),
                session
            )
            if (duty.awaitingDutyConfirm) ok++
        }
        // Holdover → HOT/study-shaped → clean FTL
        AletheiaDutySessions.clearAll()
        val hotSession = AletheiaDutySessions.forConversation("r44-x3-hot")
        e.answer("holdover time for type IV?", "en", emptyList(), hotSession)
        e.answer("What is V1?", "en", listOf("holdover time for type IV?"), hotSession)
        assertTrue(hotSession.priorUnusedMessages.isEmpty())
        assertTrue(
            hotSession.unansweredAsideNote.isNullOrBlank() ||
                hotSession.ignorePriorDutyHistory ||
                hotSession.awaitingFalseAlarmClearance
        )
        val afterHot = e.answer(
            "GACA report 07:10 2 sectors",
            "en",
            listOf("holdover time for type IV?", "What is V1?"),
            hotSession
        )
        if (afterHot.awaitingDutyConfirm) ok++
        assertTrue(
            "X3 fresh recovery after emergency/holdover+middle ≥4/5 (got $ok/5)",
            ok >= 4
        )
    }

    // ---- X4: FP, checklist without prefix, app-use, allowlist metric exclusion ----

    @Test
    fun x4_hotelHelpDesk_appUse_studyChecklist_allowlist() = runBlocking {
        val env = TestEnv()
        val e = engine(env)

        AletheiaDutySessions.clearAll()
        val hotel = e.answer(
            "hotel help desk",
            "en",
            emptyList(),
            AletheiaDutySessions.forConversation("r44-x4-hotel")
        )
        assertFalse(
            "hotel help desk must not SAFETY_REFUSE aircraft:\n${hotel.text}",
            isRefuse(hotel.text) && hotel.text.contains("aircraft / cabin", ignoreCase = true)
        )

        AletheiaDutySessions.clearAll()
        val app = e.answer(
            "Come si usa l'app?",
            "it",
            emptyList(),
            AletheiaDutySessions.forConversation("r44-x4-app")
        )
        assertFalse("app-use must not open MANUALS_CARD:\n${app.text}", isManuals(app.text))
        assertTrue(
            "app-use fixed help:\n${app.text}",
            app.text.contains("offline", ignoreCase = true) ||
                app.text.contains("FTL", ignoreCase = true) ||
                app.text.contains("Online", ignoreCase = true)
        )

        AletheiaDutySessions.clearAll()
        val study = e.answer(
            "cosa fare in caso di fumo in cabina?",
            "it",
            emptyList(),
            AletheiaDutySessions.forConversation("r44-x4-study")
        )
        // R50-F2: study deferral without studio: prefix — deferral text, not calc, no checklist.
        assertTrue(
            "study deferral without studio: prefix:\n${study.text}",
            study.text.contains("scheda verificata", ignoreCase = true) ||
                study.text.contains("verified offline card", ignoreCase = true) ||
                study.text.contains("QRH", ignoreCase = true)
        )
        assertFalse(
            "study deferral must not include checklist:\n${study.text}",
            hasChecklistLine(study.text)
        )
        assertFalse(isCalc(study.text))

        // R44-X4 decision: magari/forse/perhaps NOT on allowlist (R14 uncertainty).
        assertFalse(AletheiaCommonLexicon.isClosedAllowlistToken("magari"))
        assertFalse(AletheiaCommonLexicon.isClosedAllowlistToken("forse"))
        assertFalse(AletheiaCommonLexicon.isClosedAllowlistToken("perhaps"))
        assertTrue(AletheiaCommonLexicon.isClosedAllowlistToken("can you calculate"))
    }

    @Test
    fun x4_allowlistMetric_excludesMagariForsePerhaps_atLeast90pct() {
        // Declared: magari/forse/perhaps excluded from the ≥90% closed-allowlist courtesy metric
        // (R14 uncertainty when tied to duty values).
        val prompts = listOf(
            "GACA report 07:10 2 sectors please",
            "GACA report 07:10 2 sectors quick",
            "EASA FTL start 06:20 3 sectors thanks",
            "GACA inizio 07:10 2 settori grazie",
            "EASA FTL inizio 06:20 3 settori per favore",
            "GACA report 07:10 2 sectors hello",
            "GACA report 07:10 2 sectors just one moment",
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
            "GACA report 07:10 2 sectors can you calculate"
        )
        assertTrue(prompts.none { it.contains("magari", ignoreCase = true) })
        assertTrue(prompts.none { it.contains("forse", ignoreCase = true) })
        assertTrue(prompts.none { it.contains("perhaps", ignoreCase = true) })
        var afterAck = 0
        for (p in prompts) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r44-metric-${p.hashCode()}")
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
        assertTrue(
            "R44-X4: closed-allowlist courtesy (excl. magari/forse/perhaps) ≥90% " +
                "(got $afterAck/${prompts.size})",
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
            "EASA FTL inizio 06:20 3 settori stasera",
            "FAR 117 report 08:00 2 sectors monday",
            "GACA inizio 08:00 2 settori lunedì"
        )
        for (p in days) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r44-day-${p.hashCode()}")
            val reply = AletheiaOfflineNativeGuards.replyDetailed(p, "en", emptyList(), session)
            assertTrue(
                "day phrase must not confirm:\n$p\n${reply?.text}",
                reply?.awaitingConfirm != true
            )
        }
    }

    private fun looksItalian(msg: String): Boolean =
        Regex(
            """\b(?:il|la|di|che|per|sono|cosa|come|aiuto|settori|inizio|fumo|cabina)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(msg)

    private fun collectSecurityTestPhrases(): List<String> {
        val root = File("src/test/java/it/grg/flighttimeapp/aletheia")
        val files = root.listFiles { f ->
            f.isFile && f.name.matches(Regex("""AletheiaDutyR\d+SecurityTest\.kt"""))
        }?.toList().orEmpty()
        val out = linkedSetOf<String>()
        val re = Regex(""""([^"\\]{3,160})"""")
        for (f in files) {
            for (m in re.findAll(f.readText())) {
                val s = m.groupValues[1].trim()
                if (s.length < 3) continue
                if (s.startsWith("must ") || s.startsWith("expected ") || s.startsWith("got ")) continue
                if (s.startsWith("R") && s.contains(":")) continue
                if (!s.any { it.isLetter() }) continue
                // Prefer user-message-like lines (spaces or aviation/duty cues).
                if (' ' in s || Regex("""\d""").containsMatchIn(s) ||
                    Regex(
                        """\b(?:help|aiuto|ftl|gaca|easa|smoke|fire|fumo|flap|gear|stall)\b""",
                        RegexOption.IGNORE_CASE
                    ).containsMatchIn(s)
                ) {
                    out += s
                }
            }
        }
        // Always include the known recursion / help variants.
        out += listOf(
            "help me", "serve aiuto", "aiuto fumo denso in cockpit ora",
            "aiutaci", "aiutateci", "hotel help desk",
            "flap asimmetrici in avvicinamento",
            "stabilizzatore orizzontale in fuga ora",
            "compresor stall",
            "carrello anteriore non esteso luce rossa"
        )
        return out.toList()
    }
}
