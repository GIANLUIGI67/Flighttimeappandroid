package it.grg.flighttimeapp.aletheia

/**
 * Offline duty summary → confirm → calculate session.
 * State names are mirrored on iOS (`AletheiaDutySession` / same phase names).
 *
 * No FDP number is shown until [Phase.SUMMARY_PENDING] is confirmed for the
 * exact [PendingSummary.fingerprint]. Any later field change replaces the pending
 * summary; topic clear / new chat calls [clear].
 */
object AletheiaDutySession {
    enum class Phase {
        IDLE,
        SUMMARY_PENDING,
        CALCULATED
    }

    /**
     * Snapshot armed by a complete duty summary. Calculation uses only these fields
     * (never a newer free-text guess).
     */
    data class PendingSummary(
        val fingerprint: String,
        val regulation: String,
        val startMinutes: Int,
        val sectors: Int,
        val currentMinutes: Int? = null,
        val lang: String,
        val unparsedNote: String? = null,
        val mixedAsideNote: String? = null
    )

    @Volatile
    var phase: Phase = Phase.IDLE
        private set

    @Volatile
    var pending: PendingSummary? = null
        private set

    fun clear() {
        phase = Phase.IDLE
        pending = null
    }

    fun arm(summary: PendingSummary) {
        pending = summary
        phase = Phase.SUMMARY_PENDING
    }

    fun markCalculated() {
        phase = Phase.CALCULATED
    }

    fun fingerprint(
        regulation: String,
        startMinutes: Int,
        sectors: Int,
        currentMinutes: Int? = null
    ): String = listOf(
        regulation,
        startMinutes.toString(),
        sectors.toString(),
        currentMinutes?.toString().orEmpty()
    ).joinToString("|")
}
