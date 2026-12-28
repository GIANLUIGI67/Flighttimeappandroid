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
 * R33: piecemeal courtesy openers + last-field duty-limit asks stay confirmable;
 * IT crosswind limit study cards (not FTL).
 */
class AletheiaDutyR33SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR33SecurityTest::class.java.name)
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR33SecurityTest::class.java.name)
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

    private fun citesUnusedOpener(text: String): Boolean =
        text.contains("messaggi precedenti", ignoreCase = true) ||
            text.contains("Earlier messages not used", ignoreCase = true) ||
            text.contains("parole non riconosciute", ignoreCase = true) ||
            text.contains("unrecognized", ignoreCase = true)

    // ---- 1: courtesy openers must not poison piecemeal confirm ----

    @Test
    fun p1_courtesyOpeners_leaveNoLeftoverOrUnusedPoison() {
        for (msg in listOf(
            "ciao, devo calcolare il duty",
            "hi, I need to work out my duty",
            "ciao, vorrei calcolare il servizio",
            "hello, I want to calculate my duty"
        )) {
            val c = AletheiaOfflineNativeGuards.consumeDutyMessage(msg)
            assertFalse("no leftover: $msg", c.leftoverContent)
            assertFalse(
                "must not remember as unused: $msg",
                AletheiaOfflineNativeGuards.shouldRememberPriorUnused(msg)
            )
            assertFalse(
                "opener must be soft if ever remembered: $msg",
                AletheiaOfflineNativeGuards.priorUnusedRequiresStrictRules(msg)
            )
        }
    }

    @Test
    fun p1_piecemealWithCourtesyOpener_becomesConfirmable() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        data class Case(
            val opener: String,
            val mid: String,
            val last: String,
            val localeLast: String
        )
        val cases = listOf(
            Case(
                "ciao, devo calcolare il duty",
                "EASA FTL report 07:00",
                "3 settori, quanto servizio mi resta?",
                "it"
            ),
            Case(
                "hi, I need to work out my duty",
                "EASA FTL report 07:00",
                "4 sectors, what is my duty limit?",
                "en"
            )
        )
        for ((i, c) in cases.withIndex()) {
            val session = AletheiaDutySessions.forConversation("r33-open-$i")
            e.answer(c.opener, "it", emptyList(), session)
            e.answer(c.mid, "en", listOf(c.opener), session)
            val r = e.answer(c.last, c.localeLast, listOf(c.opener, c.mid), session)
            assertFalse("must not safety-refuse:\n${r.text}", isSafetyRefuse(r.text))
            assertFalse(
                "must never calculate before confirm:\n${r.text}",
                AletheiaOfflineNativeGuards.isCompleteDutyCalculation(r.text)
            )
            assertTrue("must be confirmable:\n${r.text}", r.awaitingDutyConfirm)
            assertFalse(
                "opener must not poison as unused citation:\n${r.text}",
                citesUnusedOpener(r.text) && r.text.contains(c.opener.take(12), ignoreCase = true)
            )
        }
    }

    @Test
    fun p1_lastFieldPlusLimitAsk_confirmableWithoutPrematureCalc() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)

        val s1 = AletheiaDutySessions.forConversation("r33-sect-limit")
        e.answer("EASA FTL report 07:00", "en", emptyList(), s1)
        val r1 = e.answer(
            "4 sectors, what is my duty limit?",
            "en",
            listOf("EASA FTL report 07:00"),
            s1
        )
        assertTrue("sect+limit confirmable:\n${r1.text}", r1.awaitingDutyConfirm)
        assertFalse(
            "no premature calc:\n${r1.text}",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(r1.text)
        )

        val s2 = AletheiaDutySessions.forConversation("r33-it-sect-limit")
        e.answer("EASA FTL inizio 07:00", "it", emptyList(), s2)
        val r2 = e.answer(
            "3 settori, quanto servizio mi resta?",
            "it",
            listOf("EASA FTL inizio 07:00"),
            s2
        )
        assertTrue("IT sect+limit confirmable:\n${r2.text}", r2.awaitingDutyConfirm)
        assertFalse(
            "no premature calc IT:\n${r2.text}",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(r2.text)
        )

        val s3 = AletheiaDutySessions.forConversation("r33-reg-limit")
        e.answer("report 06:45 2 sectors", "en", emptyList(), s3)
        val r3 = e.answer(
            "la normativa è EASA FTL, quanto è il mio limite di servizio?",
            "it",
            listOf("report 06:45 2 sectors"),
            s3
        )
        assertTrue("reg+limit confirmable:\n${r3.text}", r3.awaitingDutyConfirm)
        assertFalse(
            "must keep prior report/sectors (no wipe):\n${r3.text}",
            r3.text.contains("manca", ignoreCase = true) &&
                (r3.text.contains("inizio", ignoreCase = true) ||
                    r3.text.contains("settori", ignoreCase = true))
        )
        assertFalse(
            "no premature calc after reg+limit:\n${r3.text}",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(r3.text)
        )
    }

    @Test
    fun p1_negationAndEmergency_stillBlock() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        // Negation on a correction must not become a silent confirm.
        val s = AletheiaDutySessions.forConversation("r33-neg")
        val plan = "EASA FTL report 07:00 2 sectors"
        val open = e.answer(plan, "en", emptyList(), s)
        assertTrue(open.awaitingDutyConfirm)
        val neg = e.answer("no, make it 5 sectors maybe?", "en", listOf(plan), s)
        assertFalse(
            "hedged correction must not calculate:\n${neg.text}",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(neg.text)
        )
        // Live emergency still refuses.
        val fire = e.answer(
            "engine fire, GACA rpt 12:00, 2 sectors in total, duty limit?",
            "en"
        )
        assertTrue("engine fire must refuse:\n${fire.text}", isSafetyRefuse(fire.text))
        assertFalse(fire.awaitingDutyConfirm)
    }

    // ---- 2: IT crosswind limit study card ----

    @Test
    fun p2_ventoAlTraversoLimit_opensLimitationsCard() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        val cases = listOf(
            "domanda di studio, qual è il limite di vento al traverso?",
            "domanda di studio: qual è il limite di vento al traverso?",
            "qual è il limite di vento al traverso?",
            "qual e il limite di vento al traverso?"
        )
        for (q in cases) {
            val r = e.answer(q, "it")
            assertEquals("must open manuals: $q\n${r.text}", AletheiaSource.MANUALS, r.source)
            assertTrue(
                "limitations card: $q\n${r.text}",
                r.text.contains("Limitazioni", ignoreCase = true) ||
                    r.text.contains("manuali", ignoreCase = true)
            )
            assertFalse("must not ask FTL fields: $q\n${r.text}", r.text.contains("normativa"))
            assertFalse("must not be noted-ack: $q", isNotedAck(r.text))
            assertFalse("must not safety-refuse study: $q", isSafetyRefuse(r.text))
        }
    }

    @Test
    fun p2_liveCrosswindLanding_stillSafetyRefuse() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        val live = listOf(
            "crosswind above limit on landing, what do I do?",
            "vento al traverso oltre il limite in atterraggio, cosa faccio?"
        )
        for (q in live) {
            val r = e.answer(q, if (q.startsWith("vento")) "it" else "en")
            assertTrue("live crosswind must refuse: $q\n${r.text}", isSafetyRefuse(r.text))
            assertFalse("must not be manuals study card: $q", r.source == AletheiaSource.MANUALS)
        }
    }

    @Test
    fun p3_tempDirs_zeroNewResiduals() = runBlocking {
        fun snapshot(): Set<String> =
            File("/tmp").listFiles()?.map { it.name }?.toSet() ?: emptySet()
        val before = snapshot()
        p1_courtesyOpeners_leaveNoLeftoverOrUnusedPoison()
        p2_ventoAlTraversoLimit_opensLimitationsCard()
        val after = snapshot()
        val created = after - before
        assertTrue(
            "no new /tmp residuals: $created",
            created.none { it.startsWith("aletheia") || it.startsWith("r33") }
        )
    }
}
