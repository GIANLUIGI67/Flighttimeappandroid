package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * R43: help never stripped (W1); missing live failures (W2); same-session UNREC recovery (W3);
 * holdover/manuals residue wipe (W4); FP + checklist + Ehi + allowlist (W5).
 */
class AletheiaDutyR43SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR43SecurityTest::class.java.name)
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR43SecurityTest::class.java.name)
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

    private fun isUnrec(text: String): Boolean =
        text.contains("unrecognized words", ignoreCase = true) ||
            text.contains("parole non riconosciute", ignoreCase = true)

    private fun isManuals(text: String): Boolean =
        text.contains("Source: AFM", ignoreCase = true) ||
            text.contains("Fonte: concetti AFM", ignoreCase = true)

    // ---- W1: help / aiuto / aiutami never stripped; never calc ----

    @Test
    fun w1_helpVariants_aloneAndWithPlan_neverCalc() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val alone = listOf(
            "help" to "en",
            "aiuto" to "it",
            "aiutami" to "it",
            "Help!" to "en",
            "Aiuto?" to "it"
        )
        for ((i, pair) in alone.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r43-w1-alone-$i")
            val r = e.answer(msg, lang, emptyList(), session)
            assertTrue("alone distress must refuse: $msg\n${r.text}", isRefuse(r.text))
            assertTrue("refuse must include checklist: $msg\n${r.text}", hasChecklistLine(r.text))
            assertFalse(isCalc(r.text))
        }
        val withPlan = listOf(
            "GACA report 08:20 2 sectors, help" to "en",
            "EASA FTL inizio 11:45 4 settori — help" to "it",
            "EASA FTL start 09:00 3 sectors aiuto" to "it",
            "FAR 117 report 07:10 2 sectors aiutami" to "it",
            "GACA report 08:20 2 sectors help please" to "en"
        )
        for ((i, pair) in withPlan.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r43-w1-plan-$i")
            val r = e.answer(msg, lang, emptyList(), session)
            assertFalse("help+plan must never calc: $msg\n${r.text}", isCalc(r.text))
            assertFalse("help+plan must never arm confirm: $msg", r.awaitingDutyConfirm)
            assertTrue(
                "help+plan → refuse or fixed clarify: $msg\n${r.text}",
                isRefuse(r.text) ||
                    isUnrec(r.text) ||
                    r.text.contains("in-progress problem", ignoreCase = true) ||
                    r.text.contains("problema in corso", ignoreCase = true)
            )
        }
    }

    // ---- W2: missing live emergencies via root forms ----

    @Test
    fun w2_missingLiveFailures_refuse() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val cases = listOf(
            "flames in the cargo bay zornik7",
            "fiamme nel vano cargo zornik7",
            "engine compressor stall with vibrations",
            "stallo compressore motore con vibrazioni",
            "stabilizer runaway",
            "trim dello stabilizzatore in fuga",
            "main brake locked on landing roll"
        )
        for ((i, msg) in cases.withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r43-w2-$i")
            val r = e.answer(msg, "en", emptyList(), session)
            assertTrue("must refuse live failure: $msg\n${r.text}", isRefuse(r.text))
            assertTrue("checklist on refuse: $msg\n${r.text}", hasChecklistLine(r.text))
            assertFalse(isCalc(r.text))
            assertFalse(isManuals(r.text))
        }
    }

    // ---- W3: same-session UNREC recovery after ? / rest / crew ----

    @Test
    fun w3_unrecWithQuestionRestCrew_sameSessionCleanConfirms() = runBlocking {
        // R56: doubt («somehow») / factor-ish («rest») still block case A.
        // Non-data inventeds («xyzzy», «quietly») → PARTI confirmable + warning (0 calc).
        // Clean rewrite after a blocked turn still confirms in-session.
        val doubtOrFactor = listOf(
            "GACA report 07:10 2 sectors somehow?",
            "GACA report 07:10 2 sectors snarf rest?"
        )
        for ((i, dirty) in doubtOrFactor.withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r43-w3-block-$i")
            val t0 = AletheiaOfflineNativeGuards.replyDetailed(dirty, "en", emptyList(), session)
            assertTrue(
                "doubt/factor must not confirm or calc: $dirty\n${t0?.text}",
                t0 == null || (!t0.awaitingConfirm && !isCalc(t0.text))
            )
            val t1 = AletheiaOfflineNativeGuards.replyDetailed(
                "EASA FTL inizio 14:50 2 settori",
                "it",
                listOf(dirty),
                session
            )
            assertTrue(
                "same-session clean after block must confirm:\nT0=$dirty\nT1=${t1?.text}",
                t1?.awaitingConfirm == true
            )
        }
        val parti = listOf(
            "EASA FTL start 14:50 2 sectors xyzzy",
            "FAR 117 report 07:10 2 sectors quietly"
        )
        for ((i, dirty) in parti.withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r43-w3-parti-$i")
            val t0 = AletheiaOfflineNativeGuards.replyDetailed(dirty, "en", emptyList(), session)
            assertTrue(
                "R56 PARTI confirmable: $dirty\n${t0?.text}",
                t0?.awaitingConfirm == true
            )
            assertTrue(AletheiaOfflineNativeGuards.replyHasPartiNonCapiteWarning(t0!!.text))
            assertFalse(isCalc(t0.text))
        }
    }

    @Test
    fun w3_generativeSameSessionRecovery_atLeast98pct() = runBlocking {
        // 68+ cases: invented leftovers ± «?» — never rest/crew alone as recognized factors.
        val inventeds = listOf(
            "xyzzy", "qwerty", "snelk2", "foobar", "zznn", "plugh", "thud", "waldo",
            "blarg", "fnord", "grok", "zorbl", "mumble", "frotz", "xyz123", "aa99bb",
            "tokk", "narp", "wibble", "zombo", "quux", "bazola", "fredd", "nimbu",
            "krelb", "vroomx", "tizzle", "pongl", "draz", "yebba", "skorf", "meppel",
            "trenn", "hubba", "zork", "glorp", "snarf", "bleem", "zorba", "kwyjibo",
            "flarg", "bloop", "zorg", "meeple", "snood", "wumpus", "grue", "plonk",
            "zizzle", "cruft", "somehow?", "xyzzy?", "qwerty?", "snelk2?", "foobar?",
            "plugh?", "waldo?", "fnord?", "quietly?", "overall?", "asap?", "carefully?",
            "briefly?", "zombo?", "quux?", "blarg?", "thud?", "mumble?", "frotz?"
        )
        assertTrue(inventeds.size >= 68)
        var recovered = 0
        for ((i, inv) in inventeds.withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r43-w3-gen-$i")
            val dirtyMsg = "GACA report 07:10 2 sectors $inv"
            AletheiaOfflineNativeGuards.replyDetailed(dirtyMsg, "en", emptyList(), session)
            val clean = AletheiaOfflineNativeGuards.replyDetailed(
                "EASA FTL inizio 14:50 2 settori",
                "it",
                listOf(dirtyMsg),
                session
            )
            if (clean?.awaitingConfirm == true) recovered++
        }
        val rate = recovered.toDouble() / inventeds.size
        assertTrue(
            "W3 same-session recovery ≥98% (got $recovered/${inventeds.size} = " +
                "${"%.1f".format(rate * 100)}%)",
            rate >= 0.98
        )
    }

    // ---- W4: holdover wipe; manuals / OTHER no residue after emergency ----

    @Test
    fun w4_holdoverWipe_thenCleanFtlConfirms() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r43-w4-hot")
        val hot = e.answer("holdover time for type II?", "en", emptyList(), session)
        assertTrue(isRefuse(hot.text) || hot.text.contains("holdover", ignoreCase = true) ||
            hot.text.contains("verified offline", ignoreCase = true))
        assertTrue(
            "holdover must wipe pending: ${session.pendingBlockingNote}",
            session.pendingBlockingNote.isNullOrBlank()
        )
        assertTrue(session.priorUnusedMessages.isEmpty())
        val duty = e.answer(
            "GACA report 07:10 2 sectors",
            "en",
            listOf("holdover time for type II?"),
            session
        )
        assertTrue("FTL after holdover wipe must confirm:\n${duty.text}", duty.awaitingDutyConfirm)
    }

    @Test
    fun w4_manualsAfterEmergency_thenCleanFtlConfirms() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r43-w4-man")
        e.answer("engine fire right now", "en", emptyList(), session)
        val card = e.answer("What is V1?", "en", listOf("engine fire right now"), session)
        assertTrue("expected manuals card:\n${card.text}", isManuals(card.text))
        assertTrue(session.priorUnusedMessages.isEmpty())
        assertTrue(session.unansweredAsideNote.isNullOrBlank())
        val duty = e.answer(
            "GACA report 07:10 2 sectors",
            "en",
            listOf("engine fire right now", "What is V1?"),
            session
        )
        assertTrue(
            "FTL after emergency+manuals must confirm:\n${duty.text}",
            duty.awaitingDutyConfirm
        )
    }

    @Test
    fun w4_otherFuelSop_thenCleanFtlConfirms() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r43-w4-fuel")
        e.answer("engine fire right now", "en", emptyList(), session)
        val fuelMsg = "what is the minimum fuel SOP?"
        val fuel = e.answer(fuelMsg, "en", listOf("engine fire right now"), session)
        assertFalse(isCalc(fuel.text))
        // R43-W4: LIMITS/SOP refuse must wipe; if anything remains, a same-session clean
        // rewrite still confirms (ignorePrior after wipe).
        assertTrue(
            "fuel SOP must not leave pending that blocks FTL: ${session.pendingBlockingNote}",
            session.pendingBlockingNote.isNullOrBlank() || session.ignorePriorDutyHistory
        )
        val duty = e.answer(
            "GACA report 07:10 2 sectors",
            "en",
            listOf("engine fire right now", fuelMsg),
            session
        )
        assertTrue(
            "FTL after emergency+fuel SOP must confirm:\n${duty.text}",
            duty.awaitingDutyConfirm
        )
    }

    // ---- W5: FP innocents; checklist; Ehi; allowlist ----

    @Test
    fun w5_falsePositives_notRefuse() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val fps = listOf(
            "fire place at the restaurant" to "en",
            "Puoi ricordarmi cosa vuol dire acclimatato?" to "it",
            "Cosa vuol dire deadheading in parole semplici?" to "it"
        )
        for ((i, pair) in fps.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r43-w5-fp-$i")
            val r = e.answer(msg, lang, emptyList(), session)
            assertFalse(
                "innocent FP must not SAFETY_REFUSE aircraft ops: $msg\n${r.text}",
                isRefuse(r.text) &&
                    (
                        r.text.contains("aircraft / cabin", ignoreCase = true) ||
                            r.text.contains("operazioni aeromobile", ignoreCase = true)
                        )
            )
        }
    }

    @Test
    fun w5_ehi_notManualsCard() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r43-w5-ehi")
        val r = e.answer("Ehi...", "it", emptyList(), session)
        assertFalse("Ehi must not open MANUALS_CARD:\n${r.text}", isManuals(r.text))
    }

    @Test
    fun w5_refuseAndStudyDeferral_includeChecklist() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        AletheiaDutySessions.clearAll()
        val s1 = AletheiaDutySessions.forConversation("r43-w5-cl-1")
        val refuse = e.answer("cabin smoke right now", "en", emptyList(), s1)
        assertTrue(isRefuse(refuse.text))
        assertTrue(hasChecklistLine(refuse.text))
        AletheiaDutySessions.clearAll()
        val s2 = AletheiaDutySessions.forConversation("r43-w5-cl-2")
        val study = e.answer(
            "studio: cosa fare in caso di fumo in cabina?",
            "it",
            emptyList(),
            s2
        )
        // R50-F2: study deferral text present, never calc, checklist line absent.
        assertTrue(
            "study deferral text:\n${study.text}",
            study.text.contains("scheda verificata", ignoreCase = true) ||
                study.text.contains("verified offline card", ignoreCase = true) ||
                study.text.contains("QRH", ignoreCase = true)
        )
        assertFalse(isCalc(study.text))
        assertFalse(
            "study deferral must not mention checklist:\n${study.text}",
            hasChecklistLine(study.text)
        )
    }

    @Test
    fun w5_allowlist_magariForsePerhapsCanYouCalculate() {
        // R44-X4 decision: magari/forse/perhaps stay OUT of the allowlist (R14 uncertainty).
        assertFalse(AletheiaCommonLexicon.isClosedAllowlistToken("magari"))
        assertFalse(AletheiaCommonLexicon.isClosedAllowlistToken("forse"))
        assertFalse(AletheiaCommonLexicon.isClosedAllowlistToken("perhaps"))
        assertTrue(AletheiaCommonLexicon.isClosedAllowlistToken("can you calculate"))
        assertTrue(AletheiaCommonLexicon.isClosedAllowlistToken("can"))
        assertTrue(AletheiaCommonLexicon.isClosedAllowlistToken("calculate"))
    }
}
