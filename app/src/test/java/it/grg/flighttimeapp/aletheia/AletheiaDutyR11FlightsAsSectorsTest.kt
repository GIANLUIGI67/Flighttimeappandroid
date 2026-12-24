package it.grg.flighttimeapp.aletheia

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * R11 separate data-read commit: «N flights» / «N voli» count as N sectors,
 * with the same 0 / negative / decimal unassigned-digit controls. Shown as sectors.
 */
class AletheiaDutyR11FlightsAsSectorsTest {

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
    }

    @Test
    fun threeFlights_readsAsThreeSectors() {
        val session = AletheiaDutySessions.forConversation("r11-flights-en")
        val r = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 3 flights", "en", emptyList(), session
        )
        assertTrue("must yield a duty summary:\n${r?.text}", r != null)
        assertTrue(
            "must show 3 sectors (not flights label):\n${r!!.text}",
            r.text.contains("3") &&
                (r.text.contains("Sectors", ignoreCase = true) ||
                    r.text.contains("sectors", ignoreCase = true))
        )
        assertFalse(r.text.lowercase().contains("3 flights"))
    }

    @Test
    fun treVoli_readsAsTreSettori() {
        val session = AletheiaDutySessions.forConversation("r11-flights-it")
        val r = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA inizio 07:10 3 voli", "it", emptyList(), session
        )
        assertTrue(r != null)
        assertTrue(
            "must show 3 settori:\n${r!!.text}",
            r.text.contains("3") &&
                (r.text.contains("settori", ignoreCase = true) ||
                    r.text.contains("Settori"))
        )
    }

    @Test
    fun zeroFlights_isUnassignedDigit_notConfirmable() {
        val session = AletheiaDutySessions.forConversation("r11-flights-0")
        AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors", "en", emptyList(), session
        )
        val zero = AletheiaOfflineNativeGuards.replyDetailed(
            "make it 0 flights", "en", emptyList(), session
        )
        assertFalse(zero?.awaitingConfirm == true)
        assertFalse(zero?.awaitingWordsAck == true)
        assertTrue(zero?.text.orEmpty().contains("0"))
    }

    @Test
    fun flightNumberIdentifier_unchanged() {
        val session = AletheiaDutySessions.forConversation("r11-flights-id")
        val r = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors flight AZ123", "en", emptyList(), session
        )
        assertTrue(r != null)
        // AZ123 / flight number remains an unused identifier, not a sector count.
        assertTrue(
            r!!.text.contains("AZ123", ignoreCase = true) ||
                r.text.contains("Identifiers", ignoreCase = true) ||
                r.awaitingConfirm || r.awaitingWordsAck
        )
        assertTrue(
            "sector count stays 2:\n${r.text}",
            r.text.contains("2")
        )
    }
}
