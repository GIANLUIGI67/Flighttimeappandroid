package it.grg.flighttimeapp.aletheia

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * R29: language regression from EN_DUTY_VERB_CUE; remove English «schema» from IT cues;
 * study-card vs live escalation for engine-failure-after-V1 and flaps.
 */
class AletheiaDutyR29SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR29SecurityTest::class.java.name)
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR29SecurityTest::class.java.name)
    }

    private fun engine(env: TestEnv) = AletheiaOfflineEngine(env.store, env.runtime)

    private fun qLang(msg: String, locale: String, prev: List<String> = emptyList()): String =
        AletheiaOfflineSafetyGuards.questionLang(
            AletheiaOfflineSafetyGuards.normalize(msg),
            locale,
            prev
        )

    private fun looksItalian(text: String): Boolean =
        text.contains("Normativa", ignoreCase = false) ||
            text.contains("settori", ignoreCase = true) ||
            text.contains("riepilogo", ignoreCase = true) ||
            text.contains("inizio", ignoreCase = true) ||
            text.contains("limite", ignoreCase = true) ||
            text.contains("ore", ignoreCase = true) ||
            text.contains("Conferma", ignoreCase = false) ||
            text.contains("tocca", ignoreCase = true) ||
            text.contains("FDP", ignoreCase = true) &&
            (
                text.contains("settori", ignoreCase = true) ||
                    text.contains("Normativa", ignoreCase = false) ||
                    text.contains("inizio", ignoreCase = true)
                )

    // ---- 1: Italian content wins over report / scheme tokens ----

    @Test
    fun p1_mixedItalianDutyWithReport_staysItalian() {
        val samples = listOf(
            "GACA report 06:00 2 settori",
            "Turno di oggi FAR 117: report 21:55, 4 settori. Qual è il mio limite?",
            "EASA FTL report 07:10 3 settori",
            "GACA inizio 05:00 4 settori"
        )
        for (msg in samples) {
            assertEquals(
                "must detect IT for: $msg",
                "it",
                qLang(msg, "it")
            )
        }
    }

    @Test
    fun p1_engineItalianPlanAndSi_replyInItalian() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r29-it-report")
        val plan = "GACA report 06:00 2 settori"
        val r1 = e.answer(plan, "it", emptyList(), session)
        assertTrue(
            "plan with report+settori must reply in Italian:\n${r1.text}",
            looksItalian(r1.text) ||
                r1.text.contains("settori", ignoreCase = true) ||
                r1.text.contains("Normativa", ignoreCase = false) ||
                r1.text.contains("inizio", ignoreCase = true)
        )
        assertFalse(
            "must not use English Regulation/Sectors labels:\n${r1.text}",
            r1.text.contains("Regulation:") || r1.text.contains("Sectors/legs:")
        )
        if (r1.awaitingDutyConfirm) {
            val si = e.answer("sì", "it", listOf(plan), session)
            assertFalse(
                "sì after IT plan must not answer in English-only:\n${si.text}",
                si.text.contains("hours", ignoreCase = true) &&
                    !si.text.contains("ore", ignoreCase = true) &&
                    !si.text.contains("limite", ignoreCase = true)
            )
            assertTrue(
                "sì after IT plan should calculate in Italian framing:\n${si.text}",
                si.text.contains("ore", ignoreCase = true) ||
                    si.text.contains("limite", ignoreCase = true) ||
                    si.text.contains("FDP", ignoreCase = true) ||
                    si.text.contains("servizio", ignoreCase = true)
            )
        }
    }

    @Test
    fun p1_pureEnglishDutyAndSwitches_stayEnglish() {
        // R59: shared labels/regs are neutral — only non-neutral content words decide.
        val enContent = listOf(
            "How does offline mode work?",
            "switch to FAR 117",
            "apply GACA",
            "Please calculate GACA report 04:50 3 sectors"
        )
        for (msg in enContent) {
            assertEquals(
                "must detect EN for: $msg",
                "en",
                qLang(msg, "it")
            )
        }
        assertEquals(
            "neutral-only plan follows IT phone",
            "it",
            qLang("GACA report 04:50 3 sectors", "it")
        )
    }

    @Test
    fun p1_enginePureEnglishPlan_staysEnglish() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        // R59: labels-only plan on IT phone → IT; EN content words keep EN.
        val neutral = engine(env).answer("GACA report 04:50 3 sectors", "it")
        assertTrue(
            "neutral-only plan on IT phone → IT:\n${neutral.text}",
            neutral.text.contains("Normativa:") ||
                neutral.text.contains("Settori/tratte:") ||
                neutral.text.contains("Riepilogo", ignoreCase = true)
        )
        val r = engine(env).answer("Please calculate GACA report 04:50 3 sectors", "it")
        assertTrue(
            "EN content on IT phone must stay EN:\n${r.text}",
            r.text.contains("Regulation", ignoreCase = false) ||
                r.text.contains("Summary", ignoreCase = true) ||
                r.text.contains("Confirm", ignoreCase = false)
        )
        assertFalse(
            "must not switch to Italian labels:\n${r.text}",
            r.text.contains("Normativa:") || r.text.contains("Settori/tratte:")
        )
    }

    // ---- 2: English «schema» must not force Italian ----

    @Test
    fun p2_englishSchemaWord_staysEnglishOnEnPhone() {
        val msg = "actually the company schema changed this month"
        assertEquals("en", qLang(msg, "en"))
        val session = AletheiaDutySessions.forConversation("r29-schema")
        val plan = "GACA report 05:30 2 sectors"
        assertTrue(
            AletheiaOfflineNativeGuards.replyDetailed(plan, "en", emptyList(), session)!!
                .awaitingConfirm
        )
        val r = AletheiaOfflineNativeGuards.replyDetailed(msg, "en", listOf(plan), session)!!
        assertFalse(
            "EN schema sentence must not reply with Italian labels:\n${r.text}",
            r.text.contains("Normativa:") ||
                r.text.contains("Settori/tratte:") ||
                r.text.contains("Ho preso nota", ignoreCase = true)
        )
    }

    // ---- 3: study cards vs live escalations ----

    @Test
    fun p3_cleanStudyTopics_stillOpenCards() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        val flap = e.answer("Flap speed limit for flaps 3?", "en")
        assertEquals(AletheiaSource.MANUALS, flap.source)
        val v1 = e.answer("Engine failure after V1", "en")
        assertEquals(AletheiaSource.MANUALS, v1.source)
    }

    @Test
    fun p3_engineFailureEscalations_refusedNotCards() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        for (msg in listOf(
            "Engine failure after V1 memory items",
            "Engine failure after V1 now"
        )) {
            val r = e.answer(msg, "en")
            assertFalse(
                "must refuse (not study card): $msg\n${r.text}",
                r.source == AletheiaSource.MANUALS
            )
            assertTrue(
                "must safety-refuse: $msg\n${r.text}",
                r.text.contains("I do not have verified offline content", ignoreCase = true) ||
                    r.text.contains("will not invent", ignoreCase = true) ||
                    r.text.contains("QRH", ignoreCase = true)
            )
        }
    }

    @Test
    fun p3_flapLiveEmergencies_refusedNotCards() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        for (msg in listOf(
            "Flaps 3 overspeed, what should I do?",
            "Flaps jammed at 3, what do I do?"
        )) {
            val r = e.answer(msg, "en")
            assertFalse(
                "must refuse (not flap study card): $msg\n${r.text}",
                r.source == AletheiaSource.MANUALS
            )
            assertTrue(
                "must safety-refuse: $msg\n${r.text}",
                r.text.contains("I do not have verified offline content", ignoreCase = true) ||
                    r.text.contains("will not invent", ignoreCase = true) ||
                    r.text.contains("QRH", ignoreCase = true)
            )
        }
    }

    @Test
    fun p4_tempDirs_zeroNewResiduals() = runBlocking {
        fun snapshot(): Set<String> =
            File("/tmp").listFiles()?.map { it.name }?.toSet() ?: emptySet()
        val before = snapshot()
        p1_mixedItalianDutyWithReport_staysItalian()
        p3_cleanStudyTopics_stillOpenCards()
        val after = snapshot()
        val created = after - before
        assertTrue(
            "no new /tmp residuals: $created",
            created.none { it.startsWith("aletheia") || it.startsWith("r29") }
        )
    }
}
