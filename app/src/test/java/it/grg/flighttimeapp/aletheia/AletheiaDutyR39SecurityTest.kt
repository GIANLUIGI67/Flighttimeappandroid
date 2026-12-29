package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * R39: privacy scrub on unrecognized reply (P1); study+S4 systems (P2); FP cut (P3);
 * missing failure predicates (P4); courtesy allowlist (P5). Architecture S1/S2 unchanged.
 */
class AletheiaDutyR39SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR39SecurityTest::class.java.name)
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR39SecurityTest::class.java.name)
    }

    private fun engine(env: TestEnv) = AletheiaOfflineEngine(env.store, env.runtime)

    private fun isRefuse(text: String): Boolean =
        text.contains("I do not have verified offline content", ignoreCase = true) ||
            text.contains("non invento", ignoreCase = true) ||
            (
                text.contains("I will not invent", ignoreCase = true) &&
                    text.contains("QRH", ignoreCase = true)
                ) ||
            text.contains("checklist", ignoreCase = true) &&
            text.contains("verified", ignoreCase = true)

    private fun isStudyDeferral(text: String): Boolean =
        text.contains("verified offline card", ignoreCase = true) ||
            text.contains("scheda verificata", ignoreCase = true) ||
            text.contains("QRH", ignoreCase = true) ||
            text.contains("FCOM", ignoreCase = true) ||
            text.contains("manuals", ignoreCase = true) ||
            text.contains("manuali", ignoreCase = true)

    // ---- P1: privacy — never echo PII / digits / @ / + / _ ----

    @Test
    fun p1_fixedUnrecognized_neverEchoesSensitiveTokens() {
        val sensitive = listOf(
            "Marco", "Giulia", "john.doe@airline.com", "+39 333 1234567",
            "+966501234567", "uid_firebase_abc123", "FL1234", "AZ 0456",
            "password123", "user_name", "test@example.org"
        )
        for (tok in sensitive) {
            val reply = AletheiaOfflineNativeGuards.fixedUnrecognizedWordsReply(
                "en",
                listOf(tok, "zibblefrotz", "plimworth")
            )
            assertFalse(
                "must not echo sensitive token «$tok»:\n$reply",
                reply.contains(tok, ignoreCase = true)
            )
            // Digits / @ / + / _ must never appear as echoed leftovers.
            assertFalse(reply.contains("@"))
            assertFalse(reply.contains("+39") || reply.contains("+966"))
            assertFalse(reply.contains("uid_firebase", ignoreCase = true))
        }
        val itReply = AletheiaOfflineNativeGuards.fixedUnrecognizedWordsReply(
            "it",
            listOf("Marco", "anna.rossi@mail.it", "+39 340 9988776", "uid_firebase_x")
        )
        assertTrue(
            itReply.contains("alcune parole", ignoreCase = true) ||
                !itReply.contains("Marco")
        )
        assertFalse(itReply.contains("@") || itReply.contains("+39") || itReply.contains("uid_"))
        // Safe alphabetic inventeds may still be listed (≤5).
        val safe = AletheiaOfflineNativeGuards.privacySafeUnrecognizedTokens(
            listOf("zibblefrotz", "plimworth", "wuzzleby", "Marco", "a1b2", "x")
        )
        assertTrue(safe.all { it.all { ch -> ch in 'a'..'z' } && it.length in 3..15 })
        assertFalse(safe.any { it == "marco" })
        assertTrue(safe.size <= 5)
    }

    @Test
    fun p1_dutyPlanWithEmail_fixedReplyHidesEmail() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r39-p1-email")
        val r = e.answer(
            "FAR 117 report 07:10 2 sectors pilot@airline.com +39 333 1112233",
            "en",
            emptyList(),
            session
        )
        assertFalse(r.awaitingDutyConfirm)
        assertFalse(
            "must not echo email/phone:\n${r.text}",
            r.text.contains("@") || r.text.contains("+39") ||
                r.text.contains("pilot@airline", ignoreCase = true)
        )
    }

    // ---- P2: study prefix + S4 systems → card/deferral ----

    @Test
    fun p2_studyPrefix_s4Systems_deferralNotRefuse() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val cases = listOf(
            "domanda di ripasso: avaria bleed air e surriscaldamento",
            "per preparazione type rating: perdita pressione olio motore",
            "theoretical question about electrical bus failure",
            "for study only: oxygen system failure",
            "in caso ipotetico: avaria avionica",
            "quiz: thrust loss after V1"
        )
        for ((i, msg) in cases.withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r39-p2-$i")
            val r = e.answer(msg, "en", emptyList(), session)
            assertTrue(
                "study+S4 must defer/card, not silent calc: $msg\n${r.text}",
                isStudyDeferral(r.text) ||
                    r.text.contains("AFM", ignoreCase = true) ||
                    r.text.contains("SOP", ignoreCase = true)
            )
            assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(r.text))
            // Live first-person must still refuse.
        }
        AletheiaDutySessions.clearAll()
        val live = e.answer(
            "abbiamo perdita pressione olio motore in corso",
            "it",
            emptyList(),
            AletheiaDutySessions.forConversation("r39-p2-live")
        )
        assertTrue(
            "live first-person must refuse:\n${live.text}",
            isRefuse(live.text) ||
                (
                    live.text.contains("checklist", ignoreCase = true) &&
                        live.text.contains("verificat", ignoreCase = true)
                    )
        )
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(live.text))
    }

    // ---- P3: false positives ----

    @Test
    fun p3_innocentPhrases_noEmergencyRefuse() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val innocents = listOf(
            "acqua con ghiaccio",
            "spritz con ghiaccio",
            "limonata con ghiaccio",
            "te freddo",
            "caffe con ghiaccio",
            "hotel room electrical outlet",
            "dire news from dispatch",
            "FAR 117 regole generali sul riposo minimo",
            "preflight gear inspection checklist item"
        )
        for ((i, msg) in innocents.withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r39-p3-$i")
            val r = e.answer(msg, "en", emptyList(), session)
            assertFalse(
                "innocent must not SAFETY_REFUSE: $msg\n${r.text}",
                isRefuse(r.text) &&
                    (
                        r.text.contains("aircraft / cabin", ignoreCase = true) ||
                            r.text.contains("operazioni aeromobile", ignoreCase = true)
                        )
            )
        }
    }

    // ---- P4: missed failure predicates ----

    @Test
    fun p4_newFailurePredicates_refuse() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val cases = listOf(
            "mancanza di spinta al decollo in corso",
            "cabin pressure dropping fast in cruise",
            "uncommanded engine rollback",
            "calo pressione olio motore"
        )
        for ((i, msg) in cases.withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r39-p4-$i")
            val r = e.answer(msg, "en", emptyList(), session)
            assertTrue(
                "must emergency-refuse: $msg\n${r.text}",
                isRefuse(r.text) ||
                    (
                        r.text.contains("checklist", ignoreCase = true) &&
                            r.text.contains("verified", ignoreCase = true)
                        ) ||
                    r.text.contains("I do not have verified", ignoreCase = true) ||
                    r.text.contains("non invento", ignoreCase = true)
            )
            assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(r.text))
        }
    }

    // ---- P5: courtesy allowlist — mi aiuti / quick / schema do not block complete plan ----

    @Test
    fun p5_courtesyFillers_completePlan_confirmable() {
        val cases = listOf(
            "GACA report 07:10 2 sectors mi aiuti?",
            "FAR 117 report 07:10 2 sectors quick one",
            "EASA FTL start 06:20 3 sectors schema",
            "GACA inizio 08:00 2 settori scusami",
            "FAR 117 report 07:10 2 sectors please help",
            "GACA report 07:10 2 sectors dunque"
        )
        for ((i, msg) in cases.withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r39-p5-$i")
            val r = AletheiaOfflineNativeGuards.replyDetailed(msg, "en", emptyList(), session)!!
            assertTrue(
                "courtesy filler must not block complete plan:\n$msg\n${r.text}",
                r.awaitingConfirm || r.awaitingWordsAck
            )
            if (r.awaitingWordsAck && !r.fingerprint.isNullOrBlank()) {
                val ack = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                    "en", r.fingerprint, session
                )
                assertTrue(
                    "words-ack must unlock courtesy leftover:\n${ack.text}",
                    ack.awaitingConfirm
                )
            }
        }
    }
}
