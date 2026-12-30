package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** R58 smoke: elision, factor+day clean rewrite, hedge then yes calculates. */
class AletheiaDutyR58SanityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()

    @Before
    fun wipe() {
        AletheiaDutySessions.clearAll()
    }

    private fun env() = TestEnv().also { it.prefs.consentAnswered = true }

    @Test
    fun unaltra_tratta_addsSector_confirmable() {
        val session = AletheiaDutySessions.forConversation("r58-elision")
        val base = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA inizio 08:00 2 settori", "it", emptyList(), session
        )
        assertTrue(base!!.awaitingConfirm)
        AletheiaOfflineNativeGuards.confirmArmedSummary("it", base.fingerprint, session)
        val follow = AletheiaOfflineNativeGuards.replyDetailed(
            "un'altra tratta", "it", listOf("GACA inizio 08:00 2 settori"), session
        )
        assertTrue(
            "elision must apply without unrecognized leftover:\n${follow?.text}",
            follow!!.text.contains("3") || follow.awaitingConfirm
        )
    }

    @Test
    fun augmented_today_then_clean_rewrite_confirms() = runBlocking {
        val id = "r58-aug"
        val e = env()
        e.repo.sendOffline("we are augmented today", conversationId = id)
        e.repo.sendOffline(
            "GACA report 07:10 2 sectors",
            previousUserMessages = listOf("we are augmented today"),
            conversationId = id
        )
        val rewrite = e.repo.sendOffline(
            "GACA report 07:10 2 sectors",
            previousUserMessages = listOf(
                "we are augmented today",
                "GACA report 07:10 2 sectors"
            ),
            conversationId = id
        )
        assertTrue(rewrite.awaitingDutyConfirm)
    }

    @Test
    fun hedge_ifPossible_then_clean_yes_calculates() {
        val session = AletheiaDutySessions.forConversation("r58-hedge")
        AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors", "en", emptyList(), session
        )
        AletheiaOfflineNativeGuards.replyDetailed(
            "switch to FAR 117 if possible", "en",
            listOf("GACA report 07:10 2 sectors"), session
        )
        var unlocked = AletheiaOfflineNativeGuards.replyDetailed(
            "FAR 117 report 07:10 2 sectors", "en", emptyList(), session
        )!!
        if (!unlocked.awaitingConfirm) {
            unlocked = AletheiaOfflineNativeGuards.replyDetailed(
                "FAR 117 report 07:10 2 sectors", "en", emptyList(), session
            )!!
        }
        assertTrue("clean rewrite must confirm:\n${unlocked.text}", unlocked.awaitingConfirm)
        val yes = AletheiaOfflineNativeGuards.replyDetailed("yes", "en", emptyList(), session)!!
        assertTrue(
            "yes after hedge rewrite must calculate:\n${yes.text}",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text)
        )
        assertFalse(yes.awaitingConfirm)
    }
}
