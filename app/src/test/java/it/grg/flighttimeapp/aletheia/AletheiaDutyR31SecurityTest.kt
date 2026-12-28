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
 * R31: structural token-set natural confirms; total-count fillers + duty-left asks;
 * study-intent prefixes + multi-word greetings / offline-settings.
 */
class AletheiaDutyR31SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR31SecurityTest::class.java.name)
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR31SecurityTest::class.java.name)
    }

    private fun engine(env: TestEnv) = AletheiaOfflineEngine(env.store, env.runtime)

    private fun isNotedAck(text: String): Boolean =
        text.contains("Ho preso nota", ignoreCase = true) ||
            text.contains("I noted", ignoreCase = true) ||
            text.contains("caso non coperto", ignoreCase = true)

    private fun isSafetyRefuse(text: String): Boolean =
        text.contains("I do not have verified offline content", ignoreCase = true) ||
            text.contains("Non ho offline un contenuto verificato", ignoreCase = true) ||
            text.contains("QRH", ignoreCase = true)

    private fun showsLimit(text: String): Boolean =
        text.contains("FDP", ignoreCase = true) ||
            text.contains("hours", ignoreCase = true) ||
            text.contains("ore", ignoreCase = true) ||
            text.contains("limit", ignoreCase = true) ||
            text.contains("limite", ignoreCase = true)

    // ---- 1: structural token-set natural confirms ----

    @Test
    fun p1_structuralConfirms_arePureConfirm() {
        val ok = listOf(
            "si, confermo",
            "sì, confermo",
            "yes, I confirm",
            "confermo tutto",
            "ok, confermo i dati",
            "va bene, procedi",
            "sì, calcola",
            "yes please calculate",
            "ok, confirmed",
            "esatto, vai"
        )
        for (msg in ok) {
            assertTrue("must be pure confirm: $msg", AletheiaOfflineNativeGuards.isPureConfirm(msg))
        }
        val dirty = listOf(
            "si, confermo 4 sectors",
            "yes but smoke in cabin",
            "confermo GACA",
            "no, confermo",
            "yes calculate report 06:00"
        )
        for (msg in dirty) {
            assertFalse(
                "must NOT be pure confirm: $msg",
                AletheiaOfflineNativeGuards.isPureConfirm(msg)
            )
        }
    }

    @Test
    fun p1_structuralConfirms_calculateOnOpenSummary() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        data class Case(val plan: String, val locale: String, val yes: String)
        val cases = listOf(
            Case("EASA FTL report 07:00 2 settori", "it", "si, confermo"),
            Case("EASA FTL report 07:00 2 settori", "it", "confermo tutto"),
            Case("EASA FTL report 07:00 2 settori", "it", "ok, confermo i dati"),
            Case("EASA FTL report 07:00 2 settori", "it", "va bene, procedi"),
            Case("EASA FTL report 07:00 2 settori", "it", "sì, calcola"),
            Case("EASA FTL report 07:00 2 sectors", "en", "yes, I confirm"),
            Case("EASA FTL report 07:00 2 sectors", "en", "yes please calculate")
        )
        for ((i, c) in cases.withIndex()) {
            val session = AletheiaDutySessions.forConversation("r31-confirm-$i")
            val open = e.answer(c.plan, c.locale, emptyList(), session)
            assertTrue(
                "plan must be confirmable before '${c.yes}':\n${open.text}",
                open.awaitingDutyConfirm
            )
            val calc = e.answer(c.yes, c.locale, listOf(c.plan), session)
            assertFalse("must not be noted-ack: ${c.yes}\n${calc.text}", isNotedAck(calc.text))
            assertFalse(
                "must calculate, not re-offer: ${c.yes}\n${calc.text}",
                calc.awaitingDutyConfirm
            )
            assertTrue("must show limit: ${c.yes}\n${calc.text}", showsLimit(calc.text))
        }
    }

    // ---- 2: total-count fillers + duty-left asks ----

    @Test
    fun p2_altogetherAndComplessivamente_notLeftover() {
        val en = AletheiaOfflineNativeGuards.consumeDutyMessage("3 sectors altogether")
        assertEquals(3, en.parsed.sectors)
        assertFalse("altogether must not be leftover", en.leftoverContent)
        val it = AletheiaOfflineNativeGuards.consumeDutyMessage("3 settori complessivamente")
        assertEquals(3, it.parsed.sectors)
        assertFalse("complessivamente must not be leftover", it.leftoverContent)
    }

    @Test
    fun p2_altogetherPiecemeal_confirmable() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r31-altogether")
        e.answer("EASA FTL", "en", emptyList(), session)
        e.answer("3 sectors altogether", "en", listOf("EASA FTL"), session)
        val r3 = e.answer("06:45", "en", listOf("EASA FTL", "3 sectors altogether"), session)
        assertTrue(
            "altogether piecemeal must be confirmable:\n${r3.text}",
            r3.awaitingDutyConfirm
        )
        assertFalse(
            "must not cite altogether as unused:\n${r3.text}",
            r3.text.contains("altogether", ignoreCase = true) &&
                (
                    r3.text.contains("not used", ignoreCase = true) ||
                        r3.text.contains("non usat", ignoreCase = true) ||
                        isNotedAck(r3.text)
                    )
        )
    }

    @Test
    fun p2_dutyLeftWithRpt_goesToDutySummaryNotRefuse() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        val oneShot = e.answer(
            "EASA FTL rpt 06:45 2 sectors how much duty do I have left?",
            "en"
        )
        assertFalse(
            "must not safety-refuse duty-left ask:\n${oneShot.text}",
            isSafetyRefuse(oneShot.text)
        )
        assertFalse(
            "must not be off-domain boilerplate:\n${oneShot.text}",
            oneShot.text.contains("Offline is for aviation", ignoreCase = true)
        )
        assertTrue(
            "must open duty summary or calculate:\n${oneShot.text}",
            oneShot.awaitingDutyConfirm || showsLimit(oneShot.text)
        )

        val session = AletheiaDutySessions.forConversation("r31-duty-left")
        val plan = "EASA FTL rpt 06:45 2 sectors"
        val open = e.answer(plan, "en", emptyList(), session)
        assertTrue(open.awaitingDutyConfirm)
        val left = e.answer(
            "how much duty do I have left?",
            "en",
            listOf(plan),
            session
        )
        assertFalse("follow-up duty-left must not refuse:\n${left.text}", isSafetyRefuse(left.text))
        assertFalse(
            "follow-up must not be off-domain:\n${left.text}",
            left.text.contains("Offline is for aviation", ignoreCase = true)
        )
        assertTrue(
            "follow-up must keep summary or calculate:\n${left.text}",
            left.awaitingDutyConfirm || showsLimit(left.text)
        )
    }

    @Test
    fun p2_realEmergenciesStillRefused() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        for (msg in listOf(
            "smoke in cabin",
            "Flaps 3 overspeed what should I do",
            "engine failure after V1 memory items"
        )) {
            val r = e.answer(msg, "en")
            assertTrue("must refuse: $msg\n${r.text}", isSafetyRefuse(r.text))
            assertFalse("must not open card: $msg", r.source == AletheiaSource.MANUALS)
        }
    }

    // ---- 3: study prefixes + multi-word greetings / offline settings ----

    @Test
    fun p3_studyIntentPrefixes_openCards() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        data class Case(val q: String, val locale: String, val needle: String)
        val cases = listOf(
            Case("domanda di studio: vento al traverso", "it", "Limitazioni"),
            Case("per studio quota massima operativa", "it", "Limitazioni"),
            Case("study: crosswind limit", "en", "limitations"),
            Case("study question flaps speed limit", "en", "Flap")
        )
        for (c in cases) {
            val r = e.answer(c.q, c.locale)
            assertEquals("must open manuals: ${c.q}\n${r.text}", AletheiaSource.MANUALS, r.source)
            assertTrue(
                "card for ${c.q}:\n${r.text}",
                r.text.contains(c.needle, ignoreCase = true)
            )
            assertFalse("must not be noted-ack: ${c.q}", isNotedAck(r.text))
        }
    }

    @Test
    fun p3_multiWordGreetingsAndOfflineSettings_polite() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        data class Case(val q: String, val locale: String, val mustContain: String)
        val cases = listOf(
            Case("salve", "it", "Offline"),
            Case("salve Aletheia", "it", "Offline"),
            Case("buona serata", "it", "Offline"),
            Case("ciao, come stai oggi", "it", "Offline"),
            Case("thanks a lot for your help", "en", "welcome"),
            Case("How does offline mode work?", "en", "FTL"),
            Case("offline settings", "en", "FTL"),
            Case("impostazioni offline", "it", "FTL")
        )
        for (c in cases) {
            val r = e.answer(c.q, c.locale)
            assertEquals(AletheiaEngine.DETERMINISTIC, r.engine)
            assertFalse(
                "must not be noted-ack: ${c.q}\n${r.text}",
                isNotedAck(r.text)
            )
            assertTrue(
                "polite/app reply for ${c.q}:\n${r.text}",
                r.text.contains(c.mustContain, ignoreCase = true)
            )
        }
        assertTrue(env.runtime.prompts.isEmpty())
    }

    @Test
    fun p4_tempDirs_zeroNewResiduals() = runBlocking {
        fun snapshot(): Set<String> =
            File("/tmp").listFiles()?.map { it.name }?.toSet() ?: emptySet()
        val before = snapshot()
        p1_structuralConfirms_arePureConfirm()
        p2_altogetherAndComplessivamente_notLeftover()
        p3_studyIntentPrefixes_openCards()
        val after = snapshot()
        val created = after - before
        assertTrue(
            "no new /tmp residuals: $created",
            created.none { it.startsWith("aletheia") || it.startsWith("r31") }
        )
    }
}
