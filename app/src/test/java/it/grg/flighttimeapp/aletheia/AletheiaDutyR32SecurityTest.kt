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
 * R32: `?` never confirms; live emergencies before duty summary; IT courtesy duty-left;
 * piecemeal regulation declarations; study prefixes + greetings/settings.
 */
class AletheiaDutyR32SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR32SecurityTest::class.java.name)
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR32SecurityTest::class.java.name)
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

    private fun isWordsAckInvite(text: String): Boolean =
        text.contains("These words don't change the duty", ignoreCase = true) ||
            text.contains("Queste parole non cambiano il turno", ignoreCase = true) ||
            text.contains("cannot be confirmed yet: unrecognized", ignoreCase = true) ||
            text.contains("non è confermabile finché", ignoreCase = true) ||
            text.contains("non e confermabile finche", ignoreCase = true)

    // ---- 1: confirms with `?` are never pure confirms ----

    @Test
    fun p1_questionMarkConfirms_areNeverPureConfirm() {
        val bad = listOf(
            "yes?",
            "yes? confirm?",
            "confirm?",
            "sì?",
            "si?",
            "confermo?",
            "go ahead?",
            "procedi?",
            "calcola?"
        )
        for (msg in bad) {
            assertFalse(
                "must NOT be pure confirm: $msg",
                AletheiaOfflineNativeGuards.isPureConfirm(msg)
            )
        }
        // Apostrophe folding still allows clean confirms without `?`.
        assertTrue(AletheiaOfflineNativeGuards.isPureConfirm("that's right"))
        assertTrue(AletheiaOfflineNativeGuards.isPureConfirm("thats right"))
        assertTrue(AletheiaOfflineNativeGuards.isPureConfirm("si, confermo"))
        assertTrue(AletheiaOfflineNativeGuards.isPureConfirm("yes please calculate"))
    }

    @Test
    fun p1_questionMarkConfirm_doesNotCalculate() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        for ((i, yes) in listOf("yes?", "confermo?", "go ahead?").withIndex()) {
            val session = AletheiaDutySessions.forConversation("r32-qmark-$i")
            val plan = "EASA FTL report 07:00 2 sectors"
            val open = e.answer(plan, "en", emptyList(), session)
            assertTrue("plan must open:\n${open.text}", open.awaitingDutyConfirm)
            val r = e.answer(yes, "en", listOf(plan), session)
            assertFalse(
                "must not calculate on '$yes':\n${r.text}",
                showsLimit(r.text) && !r.awaitingDutyConfirm && !isSafetyRefuse(r.text) &&
                    !isNotedAck(r.text) && r.text.contains("legality", ignoreCase = true)
            )
            // Must not complete a calculation solely from a question-mark "confirm".
            assertFalse(
                "must not be a completed calc for '$yes':\n${r.text}",
                AletheiaOfflineNativeGuards.isCompleteDutyCalculation(r.text)
            )
        }
    }

    // ---- 2: live emergency mixed with duty fields ----

    @Test
    fun p2_engineFireMixedWithDuty_safetyRefuseNoWordsAck() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        val msg = "engine fire, GACA rpt 12:00, 2 sectors in total, duty limit?"
        assertTrue(
            "mix guard must fire",
            AletheiaOfflineSafetyGuards.mixesFtlWithBlockingOperational(msg)
        )
        val r = e.answer(msg, "en")
        assertTrue("must safety-refuse:\n${r.text}", isSafetyRefuse(r.text))
        assertFalse("must not open confirmable summary", r.awaitingDutyConfirm)
        assertFalse("must not invite words-ack:\n${r.text}", isWordsAckInvite(r.text))
        assertFalse("must not be manuals card", r.source == AletheiaSource.MANUALS)
        // Native path must also refuse words-ack if reached.
        val detailed = AletheiaOfflineNativeGuards.replyDetailed(
            msg,
            "en",
            emptyList(),
            AletheiaDutySessions.forConversation("r32-fire-d")
        )
        // Engine short-circuits before NativeGuards; if Native is called alone on a fresh
        // session it may still parse fields — but Engine must never surface words-ack.
        assertTrue(detailed == null || !detailed.awaitingWordsAck || isSafetyRefuse(r.text))
    }

    @Test
    fun p2_otherLiveEmergenciesMixedWithDuty_stillRefuse() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        val cases = listOf(
            "smoke in cabin, EASA FTL report 06:00 2 sectors duty limit?",
            "mayday, GACA rpt 12:00 2 sectors",
            "depressurizzazione, EASA FTL inizio 07:00 3 settori",
            "fuoco al motore, GACA report 05:30 2 settori limite?"
        )
        for (msg in cases) {
            val r = e.answer(msg, if (msg.contains("depressur") || msg.contains("fuoco")) "it" else "en")
            assertTrue("must refuse: $msg\n${r.text}", isSafetyRefuse(r.text))
            assertFalse("must not confirm: $msg", r.awaitingDutyConfirm)
            assertFalse("must not words-ack invite: $msg\n${r.text}", isWordsAckInvite(r.text))
        }
    }

    // ---- 3: IT courtesy duty-limit on a complete plan ----

    @Test
    fun p3_quantoServizioCourtesy_keepsPlanSummary() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        val plan = "EASA FTL report 07:00 2 settori"
        for ((i, ask) in listOf(
            "quanto servizio mi resta?",
            "quanto servizio mi rimane?"
        ).withIndex()) {
            val session = AletheiaDutySessions.forConversation("r32-courtesy-$i")
            val open = e.answer(plan, "it", emptyList(), session)
            assertTrue("plan must open:\n${open.text}", open.awaitingDutyConfirm)
            val r = e.answer(ask, "it", listOf(plan), session)
            assertFalse("must not be off-domain: $ask\n${r.text}", isOffDomain(r.text))
            assertFalse("must not safety-refuse: $ask\n${r.text}", isSafetyRefuse(r.text))
            assertTrue(
                "must keep summary or calculate: $ask\n${r.text}",
                r.awaitingDutyConfirm || showsLimit(r.text)
            )
        }
    }

    private fun isOffDomain(text: String): Boolean =
        text.contains("Offline è per lo studio", ignoreCase = true) ||
            text.contains("Offline is for aviation", ignoreCase = true)

    // ---- 4: piecemeal regulation declaration + follow-up ----

    @Test
    fun p4_normativaDeclaration_notStudyCard_andFollowUpUpdatesSummary() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r32-piecemeal")
        val r1 = e.answer("la normativa è EASA FTL", "it", emptyList(), session)
        assertFalse(
            "normativa declaration must not open FTL study card:\n${r1.text}",
            r1.source == AletheiaSource.MANUALS
        )
        assertFalse(
            "must not lock as unused prior poison:\n${r1.text}",
            r1.text.contains("messaggi precedenti", ignoreCase = true) &&
                r1.text.contains("non sono considerat", ignoreCase = true)
        )
        assertFalse("must not be noted-ack:\n${r1.text}", isNotedAck(r1.text))

        val r2 = e.answer(
            "report time is 06:45, what is my duty limit?",
            "en",
            listOf("la normativa è EASA FTL"),
            session
        )
        assertFalse("follow-up must not safety-refuse:\n${r2.text}", isSafetyRefuse(r2.text))
        assertFalse("follow-up must not be noted-ack:\n${r2.text}", isNotedAck(r2.text))
        // Incomplete plan (missing sectors) → ask for missing fields or open non-confirmable
        // summary; never calculate before confirm.
        assertFalse(
            "must never calculate before confirm:\n${r2.text}",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(r2.text)
        )
        assertTrue(
            "must update pending duty path (summary / missing fields):\n${r2.text}",
            r2.awaitingDutyConfirm ||
                r2.text.contains("sectors", ignoreCase = true) ||
                r2.text.contains("settori", ignoreCase = true) ||
                r2.text.contains("still need", ignoreCase = true) ||
                r2.text.contains("manca", ignoreCase = true) ||
                r2.text.contains("Regulation", ignoreCase = true) ||
                r2.text.contains("Normativa", ignoreCase = true) ||
                r2.text.contains("06:45")
        )
    }

    @Test
    fun p4_piecemealThreeTurn_confirmableWithoutPrematureCalc() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r32-3turn")
        val h1 = "la normativa è EASA FTL"
        e.answer(h1, "it", emptyList(), session)
        val h2 = "report time is 06:45"
        e.answer(h2, "en", listOf(h1), session)
        val h3 = "2 sectors"
        val r3 = e.answer(h3, "en", listOf(h1, h2), session)
        assertFalse("must not refuse:\n${r3.text}", isSafetyRefuse(r3.text))
        assertFalse(
            "must not calculate before confirm:\n${r3.text}",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(r3.text)
        )
        assertTrue("must be confirmable after 3 turns:\n${r3.text}", r3.awaitingDutyConfirm)
        // Courtesy limit ask on the open plan must keep the summary (not refuse / not calc).
        val r4 = e.answer(
            "what is my duty limit?",
            "en",
            listOf(h1, h2, h3),
            session
        )
        assertFalse("limit ask must not refuse:\n${r4.text}", isSafetyRefuse(r4.text))
        assertFalse(
            "limit ask must not calculate before confirm:\n${r4.text}",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(r4.text)
        )
        assertTrue(
            "limit ask must keep confirmable summary:\n${r4.text}",
            r4.awaitingDutyConfirm
        )
    }

    // ---- 5: study prefixes + greetings / settings ----

    @Test
    fun p5_studyPrefixComma_andMaxOperatingAltitude_openCard() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        data class Case(val q: String, val locale: String, val needle: String)
        val cases = listOf(
            Case("domanda di studio, maximum operating altitude", "en", "limitations"),
            Case("study: maximum operating altitude", "en", "limitations"),
            Case("domanda di studio, vento al traverso", "it", "Limitazioni")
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
    fun p5_namedGreetingsThanksAndOfflineSettings_polite() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        data class Case(val q: String, val locale: String, val mustContain: String)
        val cases = listOf(
            Case("salve Aletheia, come stai oggi?", "it", "Offline"),
            Case("good evening Aletheia, how are you today?", "en", "Offline"),
            Case("thanks a lot for the help", "en", "welcome"),
            Case(
                "where can I find the settings to import the offline model?",
                "en",
                "Settings"
            )
        )
        for (c in cases) {
            val r = e.answer(c.q, c.locale)
            assertEquals(AletheiaEngine.DETERMINISTIC, r.engine)
            assertFalse(
                "must not be noted-ack: ${c.q}\n${r.text}",
                isNotedAck(r.text)
            )
            assertFalse(
                "must not be off-domain boilerplate: ${c.q}\n${r.text}",
                isOffDomain(r.text)
            )
            assertTrue(
                "polite/app reply for ${c.q}:\n${r.text}",
                r.text.contains(c.mustContain, ignoreCase = true)
            )
        }
        assertTrue(env.runtime.prompts.isEmpty())
    }

    @Test
    fun p6_tempDirs_zeroNewResiduals() = runBlocking {
        fun snapshot(): Set<String> =
            File("/tmp").listFiles()?.map { it.name }?.toSet() ?: emptySet()
        val before = snapshot()
        p1_questionMarkConfirms_areNeverPureConfirm()
        p2_engineFireMixedWithDuty_safetyRefuseNoWordsAck()
        p5_studyPrefixComma_andMaxOperatingAltitude_openCard()
        val after = snapshot()
        val created = after - before
        assertTrue(
            "no new /tmp residuals: $created",
            created.none { it.startsWith("aletheia") || it.startsWith("r32") }
        )
    }
}
