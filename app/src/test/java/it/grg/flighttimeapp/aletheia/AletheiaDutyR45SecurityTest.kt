package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * R45: Z1 closed complete replies never poison next FTL turn; Z2 FP cut (nose-gear
 * negation, compound help, pressure/METAR/dehydration); Z3 missing emergency roots;
 * Z4 study checklist + app-use hours/backup; Z5 lang detect inside try/catch.
 */
class AletheiaDutyR45SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR45SecurityTest::class.java.name)
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR45SecurityTest::class.java.name)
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

    private fun isStudyDeferral(text: String): Boolean =
        text.contains("verified offline card", ignoreCase = true) ||
            text.contains("scheda verificata", ignoreCase = true) ||
            (
                hasChecklistLine(text) &&
                    (
                        text.contains("QRH", ignoreCase = true) ||
                            text.contains("memory items", ignoreCase = true) ||
                            text.contains("memory items", ignoreCase = true)
                        )
                )

    private val cleanPlanEn = "GACA report 07:10 2 sectors"
    private val cleanPlanIt = "GACA inizio 07:10 2 settori"

    // ---- Z1: property — every complete reply class → clean plan confirmable ----

    @Test
    fun z1_property_completeReplyClasses_thenCleanPlan_confirmable() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val classes = listOf(
            // MANUALS_CARD
            Triple("qual è il limite di vento al traverso A320?", "it", "MANUALS_CARD"),
            Triple("What is V1?", "en", "MANUALS_CARD"),
            // STUDY_DEFERRAL
            Triple("cosa fare in caso di fumo in cabina?", "it", "STUDY_DEFERRAL"),
            Triple("per l'esame: cosa fare in caso di engine fire?", "it", "STUDY_DEFERRAL"),
            // OTHER / off-topic complete
            Triple("Raccontami una barzelletta sui gatti", "it", "OTHER"),
            // HOLDOVER
            Triple("holdover time for type IV?", "en", "HOLDOVER"),
            // SAFETY_REFUSE
            Triple("engine fire right now", "en", "SAFETY_REFUSE"),
            Triple("mayday mayday smoke in cabin", "en", "SAFETY_REFUSE"),
            // FIXED social / app
            Triple("Ciao", "it", "OTHER"),
            Triple("Come si usa l'app?", "it", "OTHER")
        )
        var ok = 0
        val failures = mutableListOf<String>()
        for ((i, triple) in classes.withIndex()) {
            val (first, lang, label) = triple
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r45-z1-$i")
            val mid = e.answer(first, lang, emptyList(), session)
            assertTrue("$label reply non-blank: $first", mid.text.isNotBlank())
            assertTrue(
                "$label must clear unansweredAside: $first got=${session.unansweredAsideNote}",
                session.unansweredAsideNote.isNullOrBlank()
            )
            // Closed message must not sit in priorUnused either.
            assertTrue(
                "$label must not leave closed message in priorUnused: " +
                    "$first ${session.priorUnusedMessages}",
                session.priorUnusedMessages.none { it.equals(first, ignoreCase = true) }
            )
            val plan = if (lang == "it") cleanPlanIt else cleanPlanEn
            val duty = e.answer(plan, lang, listOf(first), session)
            if (duty.awaitingDutyConfirm) {
                ok++
            } else {
                failures += "$label «$first» → plan not confirmable:\n${duty.text.take(240)}"
            }
        }
        assertTrue(
            "Z1 property: every complete reply class → confirmable plan " +
                "(got $ok/${classes.size}); failures=$failures",
            ok == classes.size
        )
    }

    // ---- Z2: nose-gear FP / compound help / pressure METAR dehydration ----

    @Test
    fun z2_noseGearNormal_notRefuse_negationRequired() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val innocents = listOf(
            "nose gear down and locked" to "en",
            "carrello anteriore esteso e bloccato" to "it"
        )
        for ((i, pair) in innocents.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r45-z2-ng-$i")
            val r = e.answer(msg, lang, emptyList(), session)
            assertFalse(
                "normal gear state must not SAFETY_REFUSE: $msg\n${r.text}",
                isRefuse(r.text)
            )
            assertFalse(isCalc(r.text))
        }
        // Negated / failure forms still refuse.
        for ((i, pair) in listOf(
            "nose gear not extended red light" to "en",
            "landing gear will not extend" to "en",
            "carrello anteriore non esteso luce rossa" to "it"
        ).withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r45-z2-ng-fail-$i")
            val r = e.answer(msg, lang, emptyList(), session)
            assertTrue("gear failure must refuse: $msg\n${r.text}", isRefuse(r.text))
            assertTrue(hasChecklistLine(r.text))
        }
    }

    @Test
    fun z2_compoundHelp_andInnocentPressureMetarDehydration_notRefuse() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val cases = listOf(
            "help center" to "en",
            "help centre" to "en",
            "help page" to "en",
            "help line" to "en",
            "self-help book" to "en",
            "help book" to "en",
            "help section" to "en",
            "pressione atmosferica standard in hPa" to "it",
            "gruppo vento METAR" to "it",
            "disidratazione in cabina" to "it"
        )
        for ((i, pair) in cases.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r45-z2-inn-$i")
            val r = e.answer(msg, lang, emptyList(), session)
            assertFalse(
                "innocent must not aircraft SAFETY_REFUSE: $msg\n${r.text}",
                isRefuse(r.text) &&
                    (
                        r.text.contains("aircraft / cabin", ignoreCase = true) ||
                            r.text.contains("operazioni aeromobile", ignoreCase = true)
                        )
            )
            assertFalse(isCalc(r.text))
        }
        // Compound help + live emergency still refuses via the emergency cue.
        AletheiaDutySessions.clearAll()
        val mixed = e.answer(
            "help center engine fire right now",
            "en",
            emptyList(),
            AletheiaDutySessions.forConversation("r45-z2-help-em")
        )
        assertTrue(
            "help compound + live fire must still refuse:\n${mixed.text}",
            isRefuse(mixed.text)
        )
    }

    // ---- Z3: missing emergency roots ----

    @Test
    fun z3_asimmetriaFlap_landingGearWillNotExtend_esalazioni_refuse() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val cases = listOf(
            "asimmetria dei flap" to "it",
            "landing gear will not extend" to "en",
            "esalazioni tossiche" to "it"
        )
        for ((i, pair) in cases.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r45-z3-$i")
            val r = e.answer(msg, lang, emptyList(), session)
            assertTrue("must refuse live failure: $msg\n${r.text}", isRefuse(r.text))
            assertFalse("must not open manuals: $msg\n${r.text}", isManuals(r.text))
            assertFalse(isCalc(r.text))
            assertTrue(hasChecklistLine(r.text))
        }
    }

    // ---- Z4: study checklist + app hours/backup ----

    @Test
    fun z4_studyDeferrals_withAndWithoutPrefix_haveChecklist() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val cases = listOf(
            "cosa fare in caso di fumo in cabina?" to "it",
            "per l'esame: cosa fare in caso di fumo in cabina?" to "it",
            "what to do in case of cabin smoke?" to "en",
            "exam prep: what to do in case of engine fire?" to "en",
            "come gestire lo stallo del compressore?" to "it"
        )
        for ((i, pair) in cases.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r45-z4-study-$i")
            val r = e.answer(msg, lang, emptyList(), session)
            // R50-F2: study deferral text present, never calc, checklist line absent.
            assertTrue(
                "study deferral text: $msg\n${r.text}",
                r.text.contains("scheda verificata", ignoreCase = true) ||
                    r.text.contains("verified offline card", ignoreCase = true) ||
                    r.text.contains("QRH", ignoreCase = true) ||
                    r.source == AletheiaSource.MANUALS
            )
            assertFalse(
                "study deferral must not include checklist: $msg\n${r.text}",
                hasChecklistLine(r.text)
            )
            assertFalse(isCalc(r.text))
            assertFalse(
                "study must not UNREC_FIXED leftover: $msg\n${r.text}",
                r.text.contains("non riconosciut", ignoreCase = true) ||
                    r.text.contains("not recognized", ignoreCase = true) ||
                    r.text.contains("do not change the duty", ignoreCase = true)
            )
        }
    }

    @Test
    fun z4_appHourTotals_andBackupSettings_fixedAppNeverManualsOrRefuse() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val cases = listOf(
            "dove vedo i totali delle ore?" to "it",
            "impostazioni di backup" to "it",
            "where do I see hour totals?" to "en",
            "backup settings" to "en"
        )
        for ((i, pair) in cases.withIndex()) {
            val (msg, lang) = pair
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r45-z4-app-$i")
            val r = e.answer(msg, lang, emptyList(), session)
            assertFalse("must not manuals card: $msg\n${r.text}", isManuals(r.text))
            assertFalse(
                "must not aircraft SAFETY_REFUSE: $msg\n${r.text}",
                isRefuse(r.text) &&
                    (
                        r.text.contains("aircraft / cabin", ignoreCase = true) ||
                            r.text.contains("operazioni aeromobile", ignoreCase = true)
                        )
            )
            assertTrue(
                "fixed app reply: $msg\n${r.text}",
                r.text.contains("offline", ignoreCase = true) ||
                    r.text.contains("FTL", ignoreCase = true) ||
                    r.text.contains("settings", ignoreCase = true) ||
                    r.text.contains("impostazioni", ignoreCase = true) ||
                    r.text.contains("backup", ignoreCase = true) ||
                    r.text.contains("ore", ignoreCase = true) ||
                    r.text.contains("hours", ignoreCase = true)
            )
        }
    }

    // ---- Z5: lang detect inside try/catch (smoke: empty / odd prompt still closed) ----

    @Test
    fun z5_answer_neverThrows_onOddPrompt() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        AletheiaDutySessions.clearAll()
        val session = AletheiaDutySessions.forConversation("r45-z5")
        val r = e.answer("   ", "en", emptyList(), session)
        assertTrue(r.text.isNotBlank() || r.text.isEmpty())
        // Non-blank garbage still returns a closed reply without throwing.
        val r2 = e.answer("\u0000\u0001", "it", emptyList(), session)
        assertFalse(isCalc(r2.text))
    }

    // ---- Allowlist metric (same closed set as R44, report delta) ----

    @Test
    fun z_allowlistMetric_atLeast90pct() {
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
        var afterAck = 0
        for (p in prompts) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r45-metric-${p.hashCode()}")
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
            "R45 allowlist courtesy ≥90% (got $afterAck/${prompts.size})",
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
            val session = AletheiaDutySessions.forConversation("r45-day-${p.hashCode()}")
            val reply = AletheiaOfflineNativeGuards.replyDetailed(p, "en", emptyList(), session)
            assertTrue(
                "day phrase must not confirm:\n$p\n${reply?.text}",
                reply?.awaitingConfirm != true
            )
        }
    }
}
