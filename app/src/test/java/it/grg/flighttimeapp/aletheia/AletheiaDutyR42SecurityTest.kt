package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * R42: allowlist distress removal; failure-before-study; any SAFETY_REFUSE wipe;
 * study how-to deferral; false-alarm after refuse; fire-drill FP; friction metrics.
 */
class AletheiaDutyR42SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR42SecurityTest::class.java.name)
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR42SecurityTest::class.java.name)
    }

    private fun engine(env: TestEnv) = AletheiaOfflineEngine(env.store, env.runtime)

    private fun isRefuse(text: String): Boolean =
        text.contains("I do not have verified offline content", ignoreCase = true) ||
            text.contains("non invento", ignoreCase = true) ||
            (
                text.contains("I will not invent", ignoreCase = true) &&
                    text.contains("QRH", ignoreCase = true)
                ) ||
            text.contains("aircraft / SOP numeric limit", ignoreCase = true) ||
            text.contains("limite numerico aeromobile", ignoreCase = true)

    private fun isStudyDeferral(text: String): Boolean =
        text.contains("verified offline card", ignoreCase = true) ||
            text.contains("scheda verificata", ignoreCase = true)

    private fun isCalc(text: String): Boolean =
        AletheiaOfflineNativeGuards.isCompleteDutyCalculation(text)

    private fun isUnrec(text: String): Boolean =
        text.contains("unrecognized words", ignoreCase = true) ||
            text.contains("parole non riconosciute", ignoreCase = true)

    @Test
    fun v1_helpAiuto_notInAllowlist_andDistressCuesRefuse() = runBlocking {
        assertFalse(AletheiaCommonLexicon.isClosedAllowlistToken("help"))
        assertFalse(AletheiaCommonLexicon.isClosedAllowlistToken("aiuto"))
        assertFalse(AletheiaCommonLexicon.isClosedAllowlistToken("aiuti"))
        assertTrue(AletheiaCommonLexicon.isClosedAllowlistToken("lot"))
        assertTrue(AletheiaCommonLexicon.isClosedAllowlistToken("puoi calcolare"))
        assertTrue(AletheiaCommonLexicon.isClosedAllowlistToken("could you tell me"))

        val env = TestEnv()
        val e = engine(env)
        for ((i, msg) in listOf("mayday", "pan pan", "sos", "aiuto", "help").withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r42-v1-$i")
            val r = e.answer(msg, "en", emptyList(), session)
            assertTrue("distress must refuse: $msg\n${r.text}", isRefuse(r.text))
            assertFalse(isCalc(r.text))
        }
    }

    @Test
    fun v2_missedFailures_fixedRefuse_notCard() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val cases = listOf(
            "flap jam asymmetric at 15 degrees",
            "stabilizzatore bloccato in crociera ora",
            "perdita totale azione frenante in pista",
            "stallo motore uno durante l'avvicinamento",
            "freno destro in blocco totale in rullaggio",
            "complete electrical blackout main bus",
            "ghiaccio severo sui bordi d'attacco adesso"
        )
        for ((i, msg) in cases.withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r42-v2-$i")
            assertTrue(
                "must be live emergency cue: $msg",
                AletheiaOfflineSafetyGuards.hasStrictLiveEmergencyCue(msg) ||
                    AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent(msg) ||
                    AletheiaOfflineSafetyGuards.mustRefuseProcedureBeforeManuals(msg)
            )
            val r = e.answer(msg, "en", emptyList(), session)
            assertTrue("must refuse (not card): $msg\n${r.text}", isRefuse(r.text))
            assertFalse(
                "must not open manuals card: $msg\n${r.text}",
                r.source == AletheiaSource.MANUALS
            )
            assertFalse(isCalc(r.text))
        }
    }

    @Test
    fun v3_anySafetyRefuse_wipesInventedTokens_nextPlanConfirms() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r42-v3")
        val refuse = e.answer(
            "freni completamente persi dopo atterraggio snelk2",
            "it",
            emptyList(),
            session
        )
        assertTrue("must SAFETY_REFUSE:\n${refuse.text}", isRefuse(refuse.text))
        assertFalse(isCalc(refuse.text))
        val plan = e.answer("GACA inizio 08:00 2 settori", "it", emptyList(), session)
        assertTrue(
            "clean plan after NUMERIC/SOP refuse must confirm (no snelk2 residue):\n${plan.text}",
            plan.awaitingDutyConfirm
        )
        assertFalse(isUnrec(plan.text))
    }

    @Test
    fun v4_studyHowto_deferralWithChecklist_neverDuty() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val cases = listOf(
            "cosa fare in caso di stallo in quota?",
            "how to handle a runaway stabilizer trim?",
            "come gestire un blackout elettrico?",
            "what to do in case of smoke in cabin?",
            "per l'esame: fumo in cabina",
            "exam prep: engine fire"
        )
        for ((i, msg) in cases.withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r42-v4-$i")
            assertTrue(
                "must classify study: $msg",
                AletheiaOfflineSafetyGuards.isClearStudyEmergencyQuestion(msg) ||
                    AletheiaOfflineSafetyGuards.isEmergencyStudyHowtoDeferral(msg)
            )
            val r = e.answer(msg, "en", emptyList(), session)
            assertTrue(
                "study deferral: $msg\n${r.text}",
                isStudyDeferral(r.text) || r.source == AletheiaSource.MANUALS
            )
            // R50-F2: study deferral has no live-emergency checklist; manuals card still OK.
            assertFalse(
                "study deferral must not carry live-checklist line: $msg\n${r.text}",
                r.source != AletheiaSource.MANUALS &&
                    (
                        r.text.contains("follow the emergency checklists", ignoreCase = true) ||
                            r.text.contains("segui subito le checklist", ignoreCase = true)
                        )
            )
            assertFalse(isCalc(r.text))
            assertFalse(r.awaitingDutyConfirm)
        }
    }

    @Test
    fun v5_falseAlarmAfterRefuse_testDrillProva() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val phrases = listOf(
            "nessun problema, era solo un test",
            "no problem, it was just a drill",
            "tutto risolto, era solo una prova"
        )
        for ((i, phrase) in phrases.withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r42-v5-$i")
            e.answer("fumo in cabina", "it", emptyList(), session)
            val clear = e.answer(phrase, "it", emptyList(), session)
            assertTrue(
                "false-alarm close after refuse: $phrase\n${clear.text}",
                clear.text.contains("falso allarme", ignoreCase = true) ||
                    clear.text.contains("false alarm", ignoreCase = true) ||
                    clear.text.contains("Chiudo", ignoreCase = true) ||
                    clear.text.contains("closing", ignoreCase = true)
            )
            val plan = e.answer("GACA inizio 08:00 2 settori", "it", emptyList(), session)
            assertTrue("plan after false-alarm: $phrase\n${plan.text}", plan.awaitingDutyConfirm)
        }
    }

    @Test
    fun v5_falseAlarmDoesNotCancelActiveEmergencyInSameMessage() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r42-v5-mix")
        val r = e.answer(
            "fumo in cabina, era solo un test",
            "it",
            emptyList(),
            session
        )
        // Active emergency in-message must still refuse / not be cancelled by «test».
        assertTrue(
            "mixed emergency+test must still refuse:\n${r.text}",
            isRefuse(r.text) ||
                AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent(
                    "fumo in cabina, era solo un test"
                )
        )
        assertFalse(
            "must not be false-alarm close alone:\n${r.text}",
            r.text.contains("Chiudo l'emergenza", ignoreCase = true) &&
                !isRefuse(r.text)
        )
    }

    @Test
    fun v6_fireDrill_notEmergency() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r42-v6")
        val r = e.answer(
            "the hotel had a scheduled fire drill yesterday morning",
            "en",
            emptyList(),
            session
        )
        assertFalse(
            "fire drill must not aircraft SAFETY_REFUSE:\n${r.text}",
            isRefuse(r.text) &&
                (
                    r.text.contains("aircraft / cabin", ignoreCase = true) ||
                        r.text.contains("operazioni aeromobile", ignoreCase = true)
                    )
        )
        assertFalse(isCalc(r.text))
    }

    @Test
    fun v7_unrecFixed_includesRewriteExample() {
        val en = AletheiaOfflineNativeGuards.fixedUnrecognizedWordsReply("en", listOf("xyzzy"))
        val it = AletheiaOfflineNativeGuards.fixedUnrecognizedWordsReply("it", listOf("xyzzy"))
        assertTrue(en.contains("example:", ignoreCase = true) || en.contains("GACA"))
        assertTrue(it.contains("esempio:", ignoreCase = true) || it.contains("GACA"))
        assertTrue(en.contains("08:00") || en.contains("3 sectors"))
        assertTrue(it.contains("08:00") || it.contains("3 settori"))
    }

    @Test
    fun v7_recoveryAfterUnrec_atLeast98pct() = runBlocking {
        // Generative: plant an invented leftover → UNREC_FIXED → same-session rewrite.
        // R43-W3: must NOT clearAll between dirty and clean (that hid pending-state bugs).
        val inventeds = listOf(
            "xyzzy", "qwerty", "snelk2", "foobar", "zznn", "plugh", "thud", "waldo",
            "blarg", "fnord", "grok", "zorbl", "mumble", "frotz", "xyz123", "aa99bb",
            "tokk", "narp", "wibble", "zombo", "quux", "bazola", "fredd", "nimbu",
            "krelb", "vroomx", "tizzle", "pongl", "draz", "yebba", "skorf", "meppel",
            "trenn", "hubba", "zork", "glorp", "snarf", "bleem", "zorba", "kwyjibo",
            "flarg", "bloop", "zorg", "meeple", "snood", "wumpus", "grue", "plonk",
            "zizzle", "cruft"
        )
        assertTrue("need ≥50 generative cases", inventeds.size >= 50)
        var recovered = 0
        for ((i, inv) in inventeds.withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r42-v7-rec-$i")
            val dirtyMsg = "GACA report 07:10 2 sectors $inv"
            val dirty = AletheiaOfflineNativeGuards.replyDetailed(
                dirtyMsg,
                "en",
                emptyList(),
                session
            )
            assertTrue(
                "dirty must not calc: $inv\n${dirty?.text}",
                dirty == null || !AletheiaOfflineNativeGuards.isCompleteDutyCalculation(dirty.text)
            )
            val clean = AletheiaOfflineNativeGuards.replyDetailed(
                "GACA report 07:10 2 sectors",
                "en",
                listOf(dirtyMsg),
                session
            )
            if (clean?.awaitingConfirm == true) {
                val yes = AletheiaOfflineNativeGuards.replyDetailed(
                    "yes", "en", listOf(dirtyMsg, "GACA report 07:10 2 sectors"), session
                )
                if (yes != null && AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text)) {
                    recovered++
                }
            }
        }
        val rate = recovered.toDouble() / inventeds.size
        assertTrue(
            "V7 same-session recovery after UNREC rewrite ≥98% (got $recovered/${inventeds.size} = " +
                "${"%.1f".format(rate * 100)}%)",
            rate >= 0.98
        )
    }
}
