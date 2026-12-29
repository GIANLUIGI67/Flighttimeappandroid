package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * R8 independent verification: invert unrecognized→pending, make-it sectors,
 * session-only factor gate, unlocks, app-help IT, corrections.
 */
class AletheiaDutyR8VerificationTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()


    @Before
    fun wipe() {
        AletheiaDutySessions.clearAll()
    }

    private fun env() = TestEnv().also { it.prefs.consentAnswered = true }

    private fun sectorsInSummary(answer: String): Int? {
        val patterns = listOf(
            Regex("""(?i)sectors?/legs?\s*:\s*(\d+)"""),
            Regex("""(?i)settori(?:/tratte)?\s*:\s*(\d+)"""),
            Regex("""(?i)(?:total(?:e|i)?|totale)?\s*(\d+)\s*(?:sectors?|legs?|settori|tratte)"""),
            Regex("""(?i)(?:sectors?|legs?|settori|tratte)\s*[:=]?\s*(\d+)""")
        )
        for (p in patterns) {
            p.find(answer)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
        }
        return null
    }

    // ---- R8.1 invert / unknown factors ----

    @Test
    fun r8_1_augmentedToday_isolated_blocksThenRewrite() = runBlocking {
        val id = "r8-aug"
        val e = env()
        val f = e.repo.sendOffline("we are augmented today", conversationId = id)
        assertFalse(f.awaitingDutyConfirm)
        // R40-Q1: isolated factor → fixed note (no free «augmented today» echo).
        assertTrue(
            "isolated factor must use fixed note:\n${f.answer}",
            f.answer.contains("I noted", ignoreCase = true) ||
                f.answer.contains("preso nota", ignoreCase = true) ||
                f.answer.contains("not covered", ignoreCase = true)
        )
        assertFalse(AletheiaDutySessions.forConversation(id).pendingBlockingNote.isNullOrBlank())

        // After cite, a complete duty rewrite without the factor may arm; memory remains.
        val data = e.repo.sendOffline(
            "GACA report 07:10 2 sectors",
            previousUserMessages = listOf("we are augmented today"),
            conversationId = id
        )
        assertTrue(
            "after cite, clean data should arm or still recall factor: ${data.answer.take(200)}",
            data.awaitingDutyConfirm ||
                data.answer.contains("augmented crew", ignoreCase = true) ||
                data.answer.contains("not covered", ignoreCase = true) ||
                data.answer.contains("pending", ignoreCase = true) ||
                data.answer.contains("in sospeso", ignoreCase = true)
        )
        val rewrite = e.repo.sendOffline(
            "GACA report 07:10 2 sectors",
            previousUserMessages = listOf("we are augmented today", "GACA report 07:10 2 sectors"),
            conversationId = id
        )
        assertTrue(rewrite.awaitingDutyConfirm)
        assertTrue(
            rewrite.answer.contains("augmented crew", ignoreCase = true) ||
                rewrite.answer.contains("recognized duty factor", ignoreCase = true) ||
                rewrite.answer.contains("pending", ignoreCase = true) ||
                rewrite.answer.contains("in sospeso", ignoreCase = true) ||
                rewrite.answer.contains("not considered", ignoreCase = true) ||
                rewrite.answer.contains("non considerato", ignoreCase = true) ||
                rewrite.answer.contains("not covered", ignoreCase = true)
        )
        assertFalse(AletheiaDutySessions.forConversation(id).pendingBlockingNote.isNullOrBlank())
    }

    @Test
    fun r8_1_acclimatato_isolated_blocks() = runBlocking {
        val id = "r8-acc"
        val e = env()
        val f = e.repo.sendOffline("non sono acclimatato", conversationId = id)
        assertFalse(f.awaitingDutyConfirm)
        // R40-Q1: fixed note only — never echo «non sono acclimatato».
        assertTrue(
            "isolated acclimatization must use fixed note:\n${f.answer}",
            f.answer.contains("preso nota", ignoreCase = true) ||
                f.answer.contains("I noted", ignoreCase = true) ||
                f.answer.contains("not covered", ignoreCase = true) ||
                f.answer.contains("non è coperto", ignoreCase = true)
        )
        val data = e.repo.sendOffline(
            "EASA FTL inizio 06:20 3 settori",
            previousUserMessages = listOf("non sono acclimatato"),
            conversationId = id
        )
        // Not confirmable until clean rewrite after cite (first data may or may not arm).
        val rewrite = e.repo.sendOffline(
            "EASA FTL inizio 06:20 3 settori",
            previousUserMessages = listOf(
                "non sono acclimatato",
                "EASA FTL inizio 06:20 3 settori"
            ),
            conversationId = id
        )
        assertTrue(rewrite.awaitingDutyConfirm)
        assertFalse(data.awaitingDutyConfirm && !AletheiaDutySessions.forConversation(id).pendingBlockingCited)
    }

    @Test
    fun r8_1_unknownWordsNotInAnyList_pending() = runBlocking {
        val id = "r8-xyz"
        val e = env()
        val words = listOf(
            "xyzzy glorp",
            "three pilots today",
            "we have a relief pilot",
            "servizio frazionato con pausa",
            "fusi orari",
            "positioning",
            "deadhead"
        )
        for ((i, w) in words.withIndex()) {
            AletheiaDutySessions.clearAll()
            val cid = "$id-$i"
            val a = e.repo.sendOffline(w, conversationId = cid)
            assertFalse("$w should not confirm: ${a.answer.take(120)}", a.awaitingDutyConfirm)
            val session = AletheiaDutySessions.forConversation(cid)
            val unrec = a.answer.contains("unrecognized", ignoreCase = true) ||
                a.answer.contains("non riconosciute", ignoreCase = true)
            val neutralMiss = a.answer.contains("not in the offline cards", ignoreCase = true) ||
                a.answer.contains("non è nelle schede offline", ignoreCase = true)
            if (unrec) {
                // R50-F3: unknown open-class → UNREC_FIXED; do not park blocking pending.
                assertTrue(
                    "$w UNREC must not leave blocking pending: ${a.answer.take(160)}",
                    session.pendingBlockingNote.isNullOrBlank()
                )
            } else if (neutralMiss) {
                // R50-F2: aviation fragment without live anomaly may close as a neutral miss.
                assertFalse(
                    "$w neutral miss must not calc: ${a.answer.take(160)}",
                    AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a.answer)
                )
            } else {
                assertTrue(
                    "$w should cite pending: ${a.answer.take(160)}",
                    a.answer.contains("noted", ignoreCase = true) ||
                        a.answer.contains("preso nota", ignoreCase = true) ||
                        a.answer.contains("pending", ignoreCase = true) ||
                        a.answer.contains("in sospeso", ignoreCase = true)
                )
                assertFalse(session.pendingBlockingNote.isNullOrBlank())
            }
        }
    }

    @Test
    fun r8_1_factorBetweenData_notConfirmableUntilRewrite() = runBlocking {
        // R38-S1: open-class leftover (xyzzy) never unlocks via words-ack — fixed rewrite
        // + wipe. A later clean plan without the leftover confirms.
        val id = "r8-mid"
        val e = env()
        e.repo.sendOffline("EASA FTL", conversationId = id)
        e.repo.sendOffline(
            "xyzzy glorp",
            previousUserMessages = listOf("EASA FTL"),
            conversationId = id
        )
        val data = e.repo.sendOffline(
            "EASA FTL inizio 06:20 3 settori",
            previousUserMessages = listOf("EASA FTL", "xyzzy glorp"),
            conversationId = id
        )
        // R50-F3: UNREC wipes leftover; a later clean complete plan may arm.
        assertFalse(
            "R38-S1: open-class must not offer words-ack:\n${data.answer.take(200)}",
            data.answer.contains("Queste parole non cambiano", ignoreCase = true) ||
                data.answer.contains("These words don't change", ignoreCase = true)
        )
        assertFalse(
            "complete plan after UNREC must not silent-calc:\n${data.answer.take(200)}",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(data.answer)
        )
        val clean = e.repo.sendOffline(
            "EASA FTL inizio 06:20 3 settori",
            previousUserMessages = emptyList(),
            conversationId = id
        )
        assertTrue(
            "clean plan after UNREC wipe must confirm:\n data=${data.answer.take(160)}\n clean=${clean.answer}",
            data.awaitingDutyConfirm || clean.awaitingDutyConfirm
        )
        val armed = if (clean.awaitingDutyConfirm) clean else data
        val calc = e.repo.confirmDutyOffline(
            armed.dutySummaryFingerprint!!,
            conversationId = id
        )
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.answer))
    }

    // ---- R8.2 make it sectors ----

    @Test
    fun r8_2_makeIt2Sectors_exactCount() = runBlocking {
        val id = "r8-make"
        val e = env()
        e.repo.sendOffline("GACA report 08:00 1 sector", conversationId = id)
        e.repo.sendOffline(
            "total 4 sectors",
            previousUserMessages = listOf("GACA report 08:00 1 sector"),
            conversationId = id
        )
        val corr = e.repo.sendOffline(
            "make it 2 sectors total",
            previousUserMessages = listOf(
                "GACA report 08:00 1 sector",
                "total 4 sectors"
            ),
            conversationId = id
        )
        assertEquals(
            "sectors must be exactly 2, answer=${corr.answer.take(240)}",
            2,
            sectorsInSummary(corr.answer)
        )
        assertTrue(corr.awaitingDutyConfirm)
    }

    @Test
    fun r8_2_unapplicableNumber_disarmsPriorConfirm() = runBlocking {
        val id = "r8-disarm"
        val e = env()
        val first = e.repo.sendOffline("GACA report 08:00 2 sectors", conversationId = id)
        assertTrue(first.awaitingDutyConfirm)
        val weird = e.repo.sendOffline(
            "set altitude 350",
            previousUserMessages = listOf("GACA report 08:00 2 sectors"),
            conversationId = id
        )
        assertFalse(weird.awaitingDutyConfirm)
    }

    // ---- R8.4 unlocks ----

    @Test
    fun r8_4_noClearsPending() = runBlocking {
        // R17-A4: plain «no» rejects the summary but keeps pending factors (cancel closes the turn).
        val id = "r8-no"
        val e = env()
        e.repo.sendOffline("augmented crew", conversationId = id)
        assertFalse(AletheiaDutySessions.forConversation(id).pendingBlockingNote.isNullOrBlank())
        e.repo.sendOffline("no", conversationId = id)
        assertFalse(
            "R17: «no» must keep pending blocking factors",
            AletheiaDutySessions.forConversation(id).pendingBlockingNote.isNullOrBlank()
        )
    }

    @Test
    fun r8_4_nuovoTurno_opensClean() = runBlocking {
        val id = "r8-nuovo"
        val e = env()
        e.repo.sendOffline("split duty", conversationId = id)
        assertFalse(AletheiaDutySessions.forConversation(id).pendingBlockingNote.isNullOrBlank())
        val neu = e.repo.sendOffline(
            "nuovo turno: EASA FTL inizio 06:20 3 settori",
            previousUserMessages = listOf("split duty"),
            conversationId = id
        )
        assertTrue(
            "new duty should be confirmable or ask cleanly: ${neu.answer.take(200)}",
            neu.awaitingDutyConfirm ||
                neu.answer.lowercase().contains("altro turno") ||
                neu.answer.lowercase().contains("another duty") ||
                neu.answer.lowercase().contains("normativa")
        )
        // Pending from prior factor must not permanently block the new duty forever.
        if (neu.awaitingDutyConfirm) {
            assertTrue(AletheiaDutySessions.forConversation(id).pendingBlockingNote.isNullOrBlank() ||
                AletheiaDutySessions.forConversation(id).pendingBlockingCited)
        }
    }

    @Test
    fun r8_4_newDuty_english() = runBlocking {
        val id = "r8-newduty"
        val e = env()
        e.repo.sendOffline("standby", conversationId = id)
        val neu = e.repo.sendOffline(
            "new duty GACA report 08:00 2 sectors",
            previousUserMessages = listOf("standby"),
            conversationId = id
        )
        assertTrue(
            neu.awaitingDutyConfirm ||
                neu.answer.lowercase().contains("another duty") ||
                neu.answer.lowercase().contains("different duty")
        )
    }

    @Test
    fun r8_4_rewriteUnlocksAfterPermanentFactorHistory() = runBlocking {
        val id = "r8-hist"
        val e = env()
        e.repo.sendOffline("augmented crew", conversationId = id)
        e.repo.sendOffline(
            "GACA report 08:00 2 sectors",
            previousUserMessages = listOf("augmented crew"),
            conversationId = id
        )
        val rewrite = e.repo.sendOffline(
            "GACA report 08:00 2 sectors",
            previousUserMessages = listOf(
                "augmented crew",
                "GACA report 08:00 2 sectors"
            ),
            conversationId = id
        )
        assertTrue(
            "history must not permanently block after rewrite: ${rewrite.answer.take(200)}",
            rewrite.awaitingDutyConfirm
        )
    }

    // ---- R8.5 app / off-topic / corrections ----

    @Test
    fun r8_5_appHelpItalianVariants() = runBlocking {
        val e = env()
        for (q in listOf("Come si usa l'app?", "Mi spieghi come usare l'app?")) {
            AletheiaDutySessions.clearAll()
            val a = e.repo.sendOffline(q, conversationId = "r8-app-${q.hashCode()}")
            val low = a.answer.lowercase()
            assertTrue(
                "$q => ${a.answer.take(160)}",
                low.contains("app") || low.contains("offline") || low.contains("impostaz") ||
                    low.contains("settings") || low.contains("aletheia")
            )
            assertFalse(a.answer.contains("preso nota", ignoreCase = true))
        }
    }

    @Test
    fun r8_5_italianOffTopic_needsNetwork() = runBlocking {
        val a = env().repo.sendOffline(
            "Dimmi una barzelletta sui gatti",
            conversationId = "r8-off"
        )
        val low = a.answer.lowercase()
        assertTrue(
            a.answer.take(200),
            low.contains("rete") || low.contains("network") || low.contains("online") ||
                low.contains("aviazione") || low.contains("fuori")
        )
    }

    @Test
    fun r8_5_correctionsApply() = runBlocking {
        val e = env()
        val id1 = "r8-corr-it"
        e.repo.sendOffline("GACA inizio 08:00 2 settori", conversationId = id1)
        val c1 = e.repo.sendOffline(
            "no aspetta, 3 settori",
            previousUserMessages = listOf("GACA inizio 08:00 2 settori"),
            conversationId = id1
        )
        assertEquals(3, sectorsInSummary(c1.answer))

        val id2 = "r8-corr-en"
        e.repo.sendOffline("GACA report 08:00 2 sectors", conversationId = id2)
        val c2 = e.repo.sendOffline(
            "sorry wrong, report 07:00",
            previousUserMessages = listOf("GACA report 08:00 2 sectors"),
            conversationId = id2
        )
        assertTrue(
            c2.answer.contains("07:00") || c2.answer.contains("7:00")
        )

        val id3 = "r8-corr-porta"
        e.repo.sendOffline("GACA inizio 08:00 2 settori", conversationId = id3)
        val c3 = e.repo.sendOffline(
            "portalo a 4 settori",
            previousUserMessages = listOf("GACA inizio 08:00 2 settori"),
            conversationId = id3
        )
        assertEquals(4, sectorsInSummary(c3.answer))
    }
}
