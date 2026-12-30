package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * R34: live-emergency conversation boundary wipes duty fragments; EN courtesy openers with
 * today's/todays stay neutral; stale Confirm button follows conversation language.
 */
class AletheiaDutyR34SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR34SecurityTest::class.java.name)
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR34SecurityTest::class.java.name)
    }

    private fun engine(env: TestEnv) = AletheiaOfflineEngine(env.store, env.runtime)

    private fun isSafetyRefuse(text: String): Boolean =
        text.contains("I do not have verified offline content", ignoreCase = true) ||
            text.contains("Non ho offline un contenuto verificato", ignoreCase = true) ||
            text.contains("QRH", ignoreCase = true)

    private fun isNoValidSummary(text: String): Boolean =
        text.contains("There is no valid summary to confirm", ignoreCase = true) ||
            text.contains("Non c'è un riepilogo valido da confermare", ignoreCase = true) ||
            text.contains("Non c'e un riepilogo valido da confermare", ignoreCase = true)

    private fun isEnglishNoValidSummary(text: String): Boolean =
        text.contains("There is no valid summary to confirm", ignoreCase = true)

    private fun isItalianNoValidSummary(text: String): Boolean =
        text.contains("Non c'è un riepilogo valido da confermare", ignoreCase = true) ||
            text.contains("Non c'e un riepilogo valido da confermare", ignoreCase = true)

    private fun citesUnusedOpener(text: String): Boolean =
        text.contains("messaggi precedenti", ignoreCase = true) ||
            text.contains("Earlier messages not used", ignoreCase = true) ||
            text.contains("parole non riconosciute", ignoreCase = true) ||
            text.contains("unrecognized", ignoreCase = true)

    // ---- 1: live emergency is a hard duty-collection boundary ----

    @Test
    fun p1_gacaThenMaydayThenSectors_yesDoesNotCalculate() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r34-mayday")

        e.answer("GACA report 12:00", "en", emptyList(), session)
        val fire = e.answer("mayday", "en", listOf("GACA report 12:00"), session)
        assertTrue("mayday must safety-refuse:\n${fire.text}", isSafetyRefuse(fire.text))
        assertTrue(
            "mayday must set ignorePriorDutyHistory",
            session.ignorePriorDutyHistory
        )
        assertFalse("mayday must not arm confirm", fire.awaitingDutyConfirm)

        val next = e.answer(
            "3 sectors, what is my duty limit?",
            "en",
            listOf("GACA report 12:00", "mayday"),
            session
        )
        assertFalse(
            "post-emergency fragments must not become confirmable:\n${next.text}",
            next.awaitingDutyConfirm
        )
        assertFalse(
            "must never calculate before confirm:\n${next.text}",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(next.text)
        )

        val yes = e.answer(
            "yes",
            "en",
            listOf("GACA report 12:00", "mayday", "3 sectors, what is my duty limit?"),
            session
        )
        assertFalse(
            "yes after emergency split must not calculate:\n${yes.text}",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text)
        )
    }

    @Test
    fun p1_standaloneEmergencies_wipePriorDutyAndBlockStaleConfirm() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        val emergencies = listOf(
            "engine fire on takeoff",
            "fumo in cabina",
            "decompressione rapida"
        )
        for ((i, emergency) in emergencies.withIndex()) {
            val session = AletheiaDutySessions.forConversation("r34-em-$i")
            val open = e.answer("EASA FTL report 07:00 2 sectors", "en", emptyList(), session)
            assertTrue("baseline confirmable:\n${open.text}", open.awaitingDutyConfirm)
            val fp = open.dutySummaryFingerprint

            val refuse = e.answer(
                emergency,
                if (emergency.any { it in 'à'..'ù' || it == 'ì' }) "it" else "en",
                listOf("EASA FTL report 07:00 2 sectors"),
                session
            )
            assertTrue("must refuse: $emergency\n${refuse.text}", isSafetyRefuse(refuse.text))
            assertTrue("must ignore prior history after: $emergency", session.ignorePriorDutyHistory)
            assertFalse("must not stay confirmable after: $emergency", refuse.awaitingDutyConfirm)

            val stale = AletheiaOfflineNativeGuards.confirmArmedSummary("en", fp, session)
            assertFalse(
                "stale Confirm must not calculate after: $emergency\n${stale.text}",
                AletheiaOfflineNativeGuards.isCompleteDutyCalculation(stale.text)
            )
            assertTrue(
                "stale Confirm must say no valid summary after: $emergency\n${stale.text}",
                isNoValidSummary(stale.text)
            )

            val follow = e.answer(
                "3 sectors, what is my duty limit?",
                "en",
                listOf("EASA FTL report 07:00 2 sectors", emergency),
                session
            )
            assertFalse(
                "pre-emergency plan must not recombine after: $emergency\n${follow.text}",
                follow.awaitingDutyConfirm
            )
        }
    }

    @Test
    fun p1_cleanFullPlanAfterEmergency_isAllowed() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r34-clean-after")

        e.answer("GACA report 12:00", "en", emptyList(), session)
        e.answer("mayday", "en", listOf("GACA report 12:00"), session)
        val clean = e.answer(
            "EASA FTL report 07:00 3 sectors",
            "en",
            listOf("GACA report 12:00", "mayday"),
            session
        )
        assertTrue(
            "clean full plan after emergency must be confirmable:\n${clean.text}",
            clean.awaitingDutyConfirm
        )
        assertFalse(
            "must not calculate before confirm:\n${clean.text}",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(clean.text)
        )
    }

    // ---- 2: today's / todays in EN courtesy openers ----

    @Test
    fun p2_todaysCourtesyOpeners_leaveNoLeftoverOrUnusedPoison() {
        // R58: unattributed today/todays is Point D — leftover expected.
        for (msg in listOf(
            "hi, I need to work out today's duty",
            "hi, I need to work out todays duty",
            "hello, I want to calculate today's duty"
        )) {
            val c = AletheiaOfflineNativeGuards.consumeDutyMessage(msg)
            assertTrue("day opener must leftover (Point D): $msg", c.leftoverContent)
        }
        // Day-free opener stays content-free.
        val clean = "hi, I need to work out my duty"
        val c = AletheiaOfflineNativeGuards.consumeDutyMessage(clean)
        assertFalse("no leftover: $clean", c.leftoverContent)
        assertFalse(
            "must not remember as unused: $clean",
            AletheiaOfflineNativeGuards.shouldRememberPriorUnused(clean)
        )
    }

    @Test
    fun p2_piecemealWithTodaysOpener_becomesConfirmable() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r34-todays")
        // R58: day-free opener (today would be Point D and never silent-confirm).
        val opener = "hi, I need to work out my duty"
        e.answer(opener, "en", emptyList(), session)
        e.answer("EASA FTL report 07:00", "en", listOf(opener), session)
        val r = e.answer(
            "4 sectors, what is my duty limit?",
            "en",
            listOf(opener, "EASA FTL report 07:00"),
            session
        )
        assertFalse("must not safety-refuse:\n${r.text}", isSafetyRefuse(r.text))
        assertFalse(
            "must never calculate before confirm:\n${r.text}",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(r.text)
        )
        assertTrue("must be confirmable:\n${r.text}", r.awaitingDutyConfirm)
    }

    // ---- 3: stale Confirm follows conversation language ----

    @Test
    fun p3_staleConfirm_followsConversationLanguageNotPhoneLocale() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)

        // EN conversation, phone locale IT → stale Confirm reply must be English.
        val sEn = AletheiaDutySessions.forConversation("r34-lang-en")
        val openEn = e.answer("EASA FTL report 07:00 2 sectors", "en", emptyList(), sEn)
        assertTrue(openEn.awaitingDutyConfirm)
        val fpEn = openEn.dutySummaryFingerprint
        e.answer(
            "actually wait, what about weather?",
            "en",
            listOf("EASA FTL report 07:00 2 sectors"),
            sEn
        )
        val staleEn = AletheiaOfflineNativeGuards.confirmArmedSummary("it", fpEn, sEn)
        assertTrue(
            "EN conversation + IT phone → English no-valid-summary:\n${staleEn.text}",
            isEnglishNoValidSummary(staleEn.text)
        )
        assertFalse(
            "must not answer in Italian when conversation is EN:\n${staleEn.text}",
            isItalianNoValidSummary(staleEn.text)
        )

        // IT conversation, phone locale EN → stale Confirm reply must be Italian.
        val sIt = AletheiaDutySessions.forConversation("r34-lang-it")
        val openIt = e.answer("EASA FTL inizio 07:00 2 settori", "it", emptyList(), sIt)
        assertTrue(openIt.awaitingDutyConfirm)
        val fpIt = openIt.dutySummaryFingerprint
        e.answer(
            "aspetta, e il meteo?",
            "it",
            listOf("EASA FTL inizio 07:00 2 settori"),
            sIt
        )
        val staleIt = AletheiaOfflineNativeGuards.confirmArmedSummary("en", fpIt, sIt)
        assertTrue(
            "IT conversation + EN phone → Italian no-valid-summary:\n${staleIt.text}",
            isItalianNoValidSummary(staleIt.text)
        )
        assertFalse(
            "must not answer in English when conversation is IT:\n${staleIt.text}",
            isEnglishNoValidSummary(staleIt.text)
        )
    }
}
