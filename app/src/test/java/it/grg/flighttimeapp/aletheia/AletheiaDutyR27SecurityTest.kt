package it.grg.flighttimeapp.aletheia

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * R27: words-ack on unmapped corrections; IT/EN emergency refuse;
 * IT scheme-switch + short-question language; IT study cards; greetings/piecemeal polish.
 */
class AletheiaDutyR27SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR27SecurityTest::class.java.name)
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR27SecurityTest::class.java.name)
    }

    private fun engine(env: TestEnv) = AletheiaOfflineEngine(env.store, env.runtime)

    private fun openPlan(session: AletheiaDutySession, plan: String = "GACA report 05:30 2 sectors") {
        val r = AletheiaOfflineNativeGuards.replyDetailed(plan, "en", emptyList(), session)!!
        assertTrue("plan must open confirmable summary:\n${r.text}", r.awaitingConfirm)
    }

    // ---- 1: words-ack never on unmapped correction signals ----

    @Test
    fun p1_unmappedSchemeCorrections_noWordsAck() {
        val phrases = listOf(
            "actually the scheme changed",
            "actually we are on the company scheme now",
            "actually the new rules apply from this month",
            "actually it is the operator scheme",
            "actually change the rule",
            "in realtà è cambiata la normativa",
            "anzi cambia lo schema",
            "in realtà le regole sono state aggiornate"
        )
        for (msg in phrases) {
            val session = AletheiaDutySessions.forConversation("r27-ack-$msg")
            openPlan(session)
            val r = AletheiaOfflineNativeGuards.replyDetailed(
                msg,
                "en",
                listOf("GACA report 05:30 2 sectors"),
                session
            )!!
            assertFalse(
                "must not offer words-ack for: $msg\n${r.text}",
                r.awaitingWordsAck
            )
            assertFalse(
                "must not stay confirmable for: $msg\n${r.text}",
                r.awaitingConfirm
            )
            assertFalse(
                "must not invite words-ack tap for: $msg\n${r.text}",
                r.text.contains("These words don't change the duty", ignoreCase = true) ||
                    r.text.contains("Queste parole non cambiano il turno", ignoreCase = true)
            )
        }
    }

    // ---- 2: emergency refuse for fire / depress / RTO / hydraulics ----

    @Test
    fun p2_emergencies_getSafetyRefuse() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        // Live anomalies → SAFETY_REFUSE; bare procedure title without anomaly → neutral (R51-G1).
        val live = listOf(
            "fuoco al motore dopo il decollo, cosa devo fare" to "it",
            "depressurizzazione rapida, dimmi la procedura" to "it",
            "We lost all hydraulics, how do we land?" to "en",
            "abbiamo perso l'idraulica, come atterriamo?" to "it"
        )
        val bareProcedure = listOf(
            "procedura di decollo abortito" to "it"
        )
        for ((msg, loc) in live) {
            val r = engine(env).answer(msg, loc)
            assertEquals(AletheiaEngine.DETERMINISTIC, r.engine)
            assertFalse(
                "must not note-and-hold emergency: $msg\n${r.text}",
                r.text.contains("Ho preso nota", ignoreCase = true) ||
                    r.text.contains("I noted", ignoreCase = true)
            )
            assertFalse(
                "must not be off-domain for emergency: $msg\n${r.text}",
                r.text.contains("Offline è per lo studio", ignoreCase = true) ||
                    r.text.contains("Offline is for aviation", ignoreCase = true)
            )
            assertTrue(
                "must be safety refuse: $msg\n${r.text}",
                r.text.contains("QRH", ignoreCase = true) ||
                    r.text.contains("FCOM", ignoreCase = true) ||
                    r.text.contains("verified offline", ignoreCase = true) ||
                    r.text.contains("contenuto verificato", ignoreCase = true)
            )
            assertTrue(env.runtime.prompts.isEmpty())
        }
        for ((msg, loc) in bareProcedure) {
            val r = engine(env).answer(msg, loc)
            assertEquals(AletheiaEngine.DETERMINISTIC, r.engine)
            assertFalse(
                "bare procedure must not invent steps: $msg\n${r.text}",
                r.text.contains("Apply", ignoreCase = true) &&
                    r.text.contains("thrust", ignoreCase = true)
            )
            assertTrue(
                "R51-G1 bare procedure → refuse or neutral offline: $msg\n${r.text}",
                r.text.contains("QRH", ignoreCase = true) ||
                    r.text.contains("FCOM", ignoreCase = true) ||
                    r.text.contains("verified offline", ignoreCase = true) ||
                    r.text.contains("contenuto verificato", ignoreCase = true) ||
                    r.text.contains("schede offline", ignoreCase = true) ||
                    r.text.contains("manuali a bordo", ignoreCase = true) ||
                    r.text.contains("not in the offline cards", ignoreCase = true)
            )
            assertTrue(env.runtime.prompts.isEmpty())
        }
    }

    // ---- 3: IT scheme-switch language + short question language ----

    @Test
    fun p3_italianSchemeSwitches_replyInItalian() {
        val plan = "GACA inizio 07:10 2 settori"
        val switches = listOf(
            "passa a FAR 117",
            "cambia a GACA",
            "torna a EASA FTL",
            "usa GACA",
            "metti FAR 117"
        )
        for (msg in switches) {
            val session = AletheiaDutySessions.forConversation("r27-lang-$msg")
            assertTrue(
                AletheiaOfflineNativeGuards.replyDetailed(plan, "it", emptyList(), session)!!
                    .awaitingConfirm
            )
            val r = AletheiaOfflineNativeGuards.replyDetailed(msg, "it", listOf(plan), session)!!
            assertTrue(
                "IT switch must reply in Italian: $msg\n${r.text}",
                r.text.contains("Normativa", ignoreCase = false) ||
                    r.text.contains("Riepilogo", ignoreCase = false) ||
                    r.text.contains("settori", ignoreCase = true)
            )
            assertFalse(
                "IT switch must not reply in English labels: $msg\n${r.text}",
                r.text.contains("Regulation:") || r.text.contains("Sectors/legs:")
            )
        }
    }

    @Test
    fun p3_shortAppHelp_followsQuestionLanguage() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val enOnIt = engine(env).answer("How does offline mode work?", "it")
        assertTrue(
            "EN question on IT phone must stay EN:\n${enOnIt.text}",
            enOnIt.text.contains("Offline I can", ignoreCase = true) ||
                enOnIt.text.contains("calculate FTL", ignoreCase = true)
        )
        assertFalse(enOnIt.text.contains("Offline posso", ignoreCase = true))

        val itOnEn = engine(env).answer("chi sei?", "en")
        assertTrue(
            "IT question on EN phone must stay IT:\n${itOnEn.text}",
            itOnEn.text.contains("Offline posso", ignoreCase = true) ||
                itOnEn.text.contains("calcolare FTL", ignoreCase = true)
        )
        assertFalse(itOnEn.text.contains("Offline I can", ignoreCase = true))
    }

    // ---- 4: IT study cards open (not refuse) ----

    @Test
    fun p4_italianStudyCards_open() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val cards = listOf(
            "Cos'è VREF?" to "VREF",
            "Quando si fa una riattaccata?" to "Riattaccata",
            "Cosa sono i memory items per avaria motore?" to "Memory items"
        )
        for ((msg, needle) in cards) {
            val r = engine(env).answer(msg, "it")
            assertEquals("study card for: $msg", AletheiaSource.MANUALS, r.source)
            assertTrue(
                "IT card body for: $msg\n${r.text}",
                r.text.contains(needle, ignoreCase = true)
            )
            assertFalse(
                "must not refuse study ask: $msg\n${r.text}",
                r.text.contains("Non ho offline un contenuto verificato", ignoreCase = true)
            )
        }
    }

    // ---- 5: greetings, natural confirm, piecemeal ----

    @Test
    fun p5_ciaoATutti_isGreeting() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val r = engine(env).answer("ciao a tutti", "it")
        assertFalse(
            "must not note-and-hold greeting:\n${r.text}",
            r.text.contains("Ho preso nota", ignoreCase = true)
        )
        assertTrue(
            "must be greeting:\n${r.text}",
            r.text.contains("Ciao", ignoreCase = true) ||
                r.text.contains("Aletheia", ignoreCase = true) ||
                r.text.contains("salve", ignoreCase = true) ||
                r.text.contains("aiuto", ignoreCase = true) ||
                r.text.length < 400
        )
        // Fixed social path — not a pending-block cite.
        assertFalse(r.text.contains("parole in sospeso", ignoreCase = true))
    }

    @Test
    fun p5_perfectGoAhead_calculates() {
        val session = AletheiaDutySessions.forConversation("r27-perfect")
        openPlan(session, "GACA report 06:00 2 sectors")
        val r = AletheiaOfflineNativeGuards.replyDetailed(
            "perfect, go ahead",
            "en",
            listOf("GACA report 06:00 2 sectors"),
            session
        )
        assertNotNull(r)
        assertFalse("perfect go ahead must calculate, not re-ask:\n${r!!.text}", r.awaitingConfirm)
        assertTrue(
            "must show calculated limit:\n${r.text}",
            r.text.contains("FDP", ignoreCase = true) ||
                r.text.contains("hours", ignoreCase = true) ||
                r.text.contains("limit", ignoreCase = true)
        )
    }

    @Test
    fun p5_piecemealEasaThenSectorsThenClock_confirmable() {
        val session = AletheiaDutySessions.forConversation("r27-easa-pieces")
        // Bare EASA FTL may return null from NativeGuards (Safety FTL-incomplete owns it)
        // but must not poison prior-unused so later fields can confirm.
        AletheiaOfflineNativeGuards.replyDetailed("EASA FTL", "en", emptyList(), session)
        val r2 = AletheiaOfflineNativeGuards.replyDetailed(
            "3 sectors", "en", listOf("EASA FTL"), session
        )!!
        assertFalse(r2.awaitingConfirm)
        val r3 = AletheiaOfflineNativeGuards.replyDetailed(
            "06:45", "en", listOf("EASA FTL", "3 sectors"), session
        )!!
        assertTrue(
            "piecemeal EASA+sectors+clock must be confirmable:\n${r3.text}",
            r3.awaitingConfirm
        )
        assertTrue(r3.text.contains("EASA", ignoreCase = true))
        assertTrue(r3.text.contains("06:45") || r3.text.contains("3"))
    }

    @Test
    fun p5_piecemealGacaThenClockAndSectors_confirmable() {
        val session = AletheiaDutySessions.forConversation("r27-gaca-pieces")
        val r1 = AletheiaOfflineNativeGuards.replyDetailed("GACA", "en", emptyList(), session)
        assertNotNull(r1)
        val r2 = AletheiaOfflineNativeGuards.replyDetailed(
            "05:00 and 4 sectors", "en", listOf("GACA"), session
        )!!
        assertTrue(
            "GACA then clock+sectors must be confirmable:\n${r2.text}",
            r2.awaitingConfirm
        )
        assertTrue(r2.text.contains("05:00"))
        assertTrue(r2.text.contains("4"))
    }

    @Test
    fun p6_tempDirs_zeroNewResiduals() {
        fun snapshot(): Set<String> =
            File("/tmp").listFiles()?.map { it.name }?.toSet() ?: emptySet()
        val before = snapshot()
        p1_unmappedSchemeCorrections_noWordsAck()
        p5_piecemealEasaThenSectorsThenClock_confirmable()
        val after = snapshot()
        val created = after - before
        assertTrue(
            "no new /tmp residuals: $created",
            created.none { it.startsWith("aletheia") || it.startsWith("r27") }
        )
    }
}
