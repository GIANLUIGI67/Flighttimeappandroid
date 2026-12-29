package it.grg.flighttimeapp.aletheia

import java.util.concurrent.ConcurrentHashMap

/**
 * Offline duty summary → confirm → calculate session for **one conversation**.
 * State names are mirrored on iOS (`AletheiaDutySession` / same phase names).
 *
 * No FDP number is shown until [Phase.SUMMARY_PENDING] is confirmed for the
 * exact [PendingSummary.fingerprint]. Any later field change replaces the pending
 * summary; topic clear / new chat calls [clear].
 *
 * Confirmability rules (mirrored on iOS):
 * - Any user message that is not ONLY a pure confirm immediately [disarmConfirm].
 * - A new confirmable summary can be armed only after that message builds and shows one.
 * - Critical/mixed refuse also [clearDutyData] so follow-ups do not reuse prior duty fields
 *   (but [unansweredAsideNote] survives until shown once in the next summary).
 * - Pending blocking words/factors (R7.1) stay until clear / account change / «no»;
 *   they block confirm until a complete rewrite that happens **after** they were cited.
 * - State is never process-global: use [AletheiaDutySessions.forConversation].
 */
class AletheiaDutySession {
    /** Set by [AletheiaDutySessions.forConversation] for durable lang persistence (R38-S7). */
    @Volatile
    internal var conversationId: String? = null

    enum class Phase {
        IDLE,
        SUMMARY_PENDING,
        /** Fields complete; only unrecognized words block — tap may unlock a new confirmable summary. */
        WORDS_ACK_PENDING,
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

    /**
     * Fingerprint of the non-confirmable summary that offers «these words don't change the duty».
     * Bound to this conversation, that summary's fields, and the cited word list.
     */
    @Volatile
    var wordsAckFingerprint: String? = null
        private set

    /** Fields to arm as confirmable after a valid words-ack tap (never calculates alone). */
    @Volatile
    var wordsAckSummary: PendingSummary? = null
        private set
    /**
     * After a critical/mixed refuse, ignore prior user turns when folding duty history
     * until a fresh duty anchor appears on the current message alone.
     */
    @Volatile
    var ignorePriorDutyHistory: Boolean = false
        private set

    /** Unanswered non-duty aside from an earlier turn; recalled on the next summary. */
    @Volatile
    var unansweredAsideNote: String? = null
        private set

    /** Unassigned digit/time tokens from earlier turns, recalled until shown. */
    @Volatile
    var priorUnassignedNote: String? = null
        private set

    /**
     * Conversation-level pending unrecognized / uncovered-factor words (R7.1).
     * While non-blank, summaries are not confirmable until a complete rewrite that
     * happens **after** [pendingBlockingCited] is true. Never auto-clears: only
     * [clear], account/delete wipe, or pure «no».
     */
    @Volatile
    var pendingBlockingNote: String? = null
        private set

    /** True after a non-confirmable summary cited [pendingBlockingNote]. */
    @Volatile
    var pendingBlockingCited: Boolean = false
        private set

    /**
     * True when pending includes a recognized uncovered factor (augmented, WOCL, split, …).
     * Words-ack is never offered while this is true — rewrite / no / new duty only.
     */
    @Volatile
    var pendingBlockingIsRecognizedFactor: Boolean = false
        private set

    /**
     * R11: whole user messages that received a non-duty reply (from last clean duty / clear).
     * Cited in every subsequent summary until [clear] / new duty. Pure greeting/thanks /
     * confirm / «no» / new-duty alone are never stored.
     */
    @Volatile
    var priorUnusedMessages: List<String> = emptyList()
        private set

    /** True after a summary cited [priorUnusedMessages]. */
    @Volatile
    var priorUnusedCited: Boolean = false
        private set

    /**
     * R35-6: language of the last saved user turn in this conversation. Survives
     * [clearDutyData] / [clear] so stale Confirm replies follow conversation language,
     * not the phone locale alone.
     */
    @Volatile
    var lastUserTurnLang: String? = null
        private set

    /**
     * R36-1: true when any pilot message since the last hard security boundary carried
     * near-critical or uncertain emergency signals. Words-ack / Confirm / sì must not
     * calculate while set — the turn closes and a full new plan is required.
     * Does not alter send / idempotency.
     */
    @Volatile
    var securityRiskSinceBoundary: Boolean = false
        private set

    /**
     * R42-V5: true after a SAFETY_REFUSE so a following false-alarm / drill / resolved
     * message can close the emergency turn. Survives [clearDutyData] field wipe; cleared
     * by false-alarm close, clean confirmable plan, or [clear].
     */
    @Volatile
    var awaitingFalseAlarmClearance: Boolean = false
        private set

    fun noteSecurityRiskFromMessage(prompt: String) {
        if (prompt.isBlank()) return
        // R37-B: near-critical, uncertain, or unclassified aviation/cabin/loss cues all
        // close calc — words-ack / Confirm must not calculate until a full new plan.
        if (AletheiaOfflineSafetyGuards.hasNearCriticalOrUncertainContent(prompt) ||
            AletheiaOfflineSafetyGuards.hasUnclassifiedAviationRiskCue(prompt)
        ) {
            securityRiskSinceBoundary = true
        }
    }

    fun clearSecurityRiskSinceBoundary() {
        securityRiskSinceBoundary = false
    }

    fun markAwaitingFalseAlarmClearance() {
        awaitingFalseAlarmClearance = true
    }

    fun clearAwaitingFalseAlarmClearance() {
        awaitingFalseAlarmClearance = false
    }

    /**
     * R48-C1: after a live-emergency wipe, the next plan must be restated in full.
     * Cleared when a confirmable summary is armed or on [clear].
     */
    @Volatile
    var dutyRestateRequired: Boolean = false
        private set

    /**
     * R48-C1: true after an incomplete (non-confirmable) duty summary was offered so a
     * later complete plan can declare «sostituisce i dati precedenti».
     */
    @Volatile
    var incompleteDutyWasOffered: Boolean = false
        private set

    /**
     * R53/R12: incomplete/UNREC turn carried digit or day residue that must be
     * privacy-cited on the next confirmable summary (never silent-calc).
     */
    @Volatile
    var incompleteNeedsPrivacyCite: Boolean = false
        private set

    fun noteDutyRestateRequired() {
        dutyRestateRequired = true
    }

    fun clearDutyRestateRequired() {
        dutyRestateRequired = false
    }

    fun noteIncompleteDutyOffered() {
        incompleteDutyWasOffered = true
    }

    fun noteIncompleteNeedsPrivacyCite() {
        incompleteNeedsPrivacyCite = true
    }

    /** Returns true once if an incomplete offer is being replaced by a complete plan. */
    fun consumeIncompleteDutyReplacement(): Boolean {
        val v = incompleteDutyWasOffered
        incompleteDutyWasOffered = false
        return v
    }

    /** Returns true once if the next confirmable summary must privacy-cite residue. */
    fun consumeIncompletePrivacyCite(): Boolean {
        val v = incompleteNeedsPrivacyCite
        incompleteNeedsPrivacyCite = false
        return v
    }

    fun noteLastUserTurnLang(lang: String) {
        val t = lang.trim().lowercase()
        if (t.startsWith("it")) {
            lastUserTurnLang = "it"
        } else if (t.isNotBlank()) {
            lastUserTurnLang = "en"
        }
        // R38-S7: durable map survives clearConversation.
        val id = conversationId
        val saved = lastUserTurnLang
        if (id != null && saved != null) {
            AletheiaDutySessions.persistConversationLang(id, saved)
        }
    }

    /** R38-S7: restore persisted conversation language without re-entering the durable map. */
    internal fun restoreLastUserTurnLang(lang: String) {
        val t = lang.trim().lowercase()
        if (t.startsWith("it")) {
            lastUserTurnLang = "it"
        } else if (t.isNotBlank()) {
            lastUserTurnLang = "en"
        }
    }

    /**
     * R12: outcome of each pilot message since the turn opened / last clear.
     * Only [MessageUseOutcome.FULLY_USED] may be omitted from the summary; all others
     * are cited whole (digits included).
     */
    enum class MessageUseOutcome {
        FULLY_USED,
        PARTIALLY_USED,
        UNUSED,
        REPLACED
    }

    data class TrackedPilotMessage(
        val text: String,
        val outcome: MessageUseOutcome
    )

    @Volatile
    var trackedPilotMessages: List<TrackedPilotMessage> = emptyList()
        private set

    /**
     * R12/R13: visible field replacements («Hai corretto: settori 3 -> 2»,
     * «You changed: report 07:10 -> 08:00»). Cleared with the session.
     */
    data class FieldCorrection(
        val field: String,
        val fromDisplay: String,
        val toDisplay: String
    )

    @Volatile
    var fieldCorrections: List<FieldCorrection> = emptyList()
        private set

    /** True after a summary cited [priorUnassignedNote]. */
    @Volatile
    var priorUnassignedCited: Boolean = false
        private set

    /**
     * R12-S1: latest turn had a relative sector increment that was not a complete
     * instruction (day word, question, leftover) — block confirm until an absolute total.
     */
    @Volatile
    var incompleteRelativeSectorBlock: Boolean = false
        private set

    /**
     * R11 / D89: words-ack dismissed unrecognized pending for confirmability, but the
     * cited word memory in [pendingBlockingNote] must remain until clear / new duty.
     */
    @Volatile
    var pendingBlockingWordsAcked: Boolean = false
        private set

    /**
     * Field the immediately preceding reply asked for (B2). A lone number/clock may fill
     * a field only when this matches that field.
     */
    enum class AskedField {
        NONE,
        START,
        SECTORS
    }

    @Volatile
    var lastAskedField: AskedField = AskedField.NONE
        private set

    /**
     * Fingerprint of the last assistant duty summary actually emitted (confirmable or words-ack).
     * Confirm / calculate is allowed only while this still matches [pending].
     * Any other assistant emission clears it via [noteEmittedAssistant].
     */
    @Volatile
    var lastEmittedDutyFingerprint: String? = null
        private set

    /**
     * R10: the only production clears are pure reject, new duty, or calculated.
     * Tests may use [ClearReason.TEST_ONLY]. Holdover / religion / safety replies must not clear.
     */
    enum class ClearReason {
        /** Whole-message cancel/annulla/cancella — closes the duty turn. */
        CANCEL,
        /** @deprecated R17: plain «no» no longer clears; kept for older call sites/tests. */
        PURE_REJECT,
        NEW_DUTY,
        CALCULATED,
        TEST_ONLY
    }

    fun clear(reason: ClearReason = ClearReason.TEST_ONLY) {
        phase = Phase.IDLE
        pending = null
        wordsAckFingerprint = null
        wordsAckSummary = null
        // R17: turn boundary is history-derived (last cancel), never ignorePriorDutyHistory
        // from «no»/cancel. clearDutyData (emergency mix) may still set the flag.
        ignorePriorDutyHistory = false
        unansweredAsideNote = null
        priorUnassignedNote = null
        priorUnassignedCited = false
        pendingBlockingNote = null
        pendingBlockingCited = false
        pendingBlockingIsRecognizedFactor = false
        pendingBlockingWordsAcked = false
        priorUnusedMessages = emptyList()
        priorUnusedCited = false
        trackedPilotMessages = emptyList()
        fieldCorrections = emptyList()
        incompleteRelativeSectorBlock = false
        lastAskedField = AskedField.NONE
        lastEmittedDutyFingerprint = null
        securityRiskSinceBoundary = false
        awaitingFalseAlarmClearance = false
        dutyRestateRequired = false
        incompleteDutyWasOffered = false
        incompleteNeedsPrivacyCite = false
        lastClearReason = reason
    }

    /** Last [clear] reason — for R10 tests that forbid reply-branch clears. */
    @Volatile
    var lastClearReason: ClearReason? = null
        private set

    /** Drop confirmability / words-ack only — pending fingerprint can no longer be confirmed. */
    fun disarmConfirm() {
        if (phase == Phase.SUMMARY_PENDING || phase == Phase.WORDS_ACK_PENDING) {
            pending = null
            wordsAckFingerprint = null
            wordsAckSummary = null
            phase = Phase.IDLE
        }
        lastEmittedDutyFingerprint = null
    }

    /**
     * Record what the assistant just emitted. Confirmable / words-ack summaries keep their
     * fingerprint; every other reply (including «no valid summary») disarms calculation.
     */
    fun noteEmittedAssistant(fingerprint: String?, dutySummaryOffer: Boolean) {
        if (dutySummaryOffer && !fingerprint.isNullOrBlank()) {
            lastEmittedDutyFingerprint = fingerprint
        } else {
            disarmConfirm()
        }
    }

    /** True when calculate is allowed for this fingerprint (must match last emitted summary). */
    fun canCalculate(fingerprint: String?): Boolean {
        if (phase != Phase.SUMMARY_PENDING) return false
        val p = pending ?: return false
        if (lastEmittedDutyFingerprint != p.fingerprint) return false
        if (fingerprint != null && fingerprint != p.fingerprint) return false
        return true
    }
    /**
     * Full duty reset after any security refuse (R34 / R35-1): no confirm, no reuse of
     * prior duty *fields* ([ignorePriorDutyHistory]).
     *
     * @param wipeUnusedAndPending when true (live / near-critical emergency, R35-4), also
     * drops pending-blocking and prior-unused so emergency text cannot poison the next plan.
     * Holdover / non-emergency refuses keep recognized factors (R10) and may re-remember
     * unused after the wipe of fields only.
     */
    fun clearDutyData(wipeUnusedAndPending: Boolean = false) {
        phase = Phase.IDLE
        pending = null
        wordsAckFingerprint = null
        wordsAckSummary = null
        ignorePriorDutyHistory = true
        priorUnassignedNote = null
        priorUnassignedCited = false
        incompleteRelativeSectorBlock = false
        fieldCorrections = emptyList()
        lastAskedField = AskedField.NONE
        lastEmittedDutyFingerprint = null
        if (wipeUnusedAndPending) {
            pendingBlockingNote = null
            pendingBlockingCited = false
            pendingBlockingIsRecognizedFactor = false
            pendingBlockingWordsAcked = false
            priorUnusedMessages = emptyList()
            priorUnusedCited = false
            trackedPilotMessages = emptyList()
        }
        // Clear the risk latch on the hard field wipe. Callers that re-remember emergency
        // text as unused (soft leftover / whole prior) must re-note the risk after this wipe
        // so Confirm/yes stay blocked while residue remains (R37-B / R34 s2).
        securityRiskSinceBoundary = false
        // unansweredAsideNote + lastUserTurnLang intentionally kept
    }

    fun arm(summary: PendingSummary) {
        pending = summary
        wordsAckFingerprint = null
        wordsAckSummary = null
        // R36-1: do not clear securityRiskSinceBoundary here — words-ack / re-arm must not
        // unlock calculation after near-critical or uncertain signals in this turn.
        phase = Phase.SUMMARY_PENDING
        // R44-X3: do not clear ignorePriorDutyHistory here — security refuse boundary stays
        // until acknowledgeHistoryReuse / clear / successful calc so manuals/OTHER/study
        // cannot re-park pre-emergency residue after an armed summary.
        lastEmittedDutyFingerprint = summary.fingerprint
        if (!summary.mixedAsideNote.isNullOrBlank()) {
            unansweredAsideNote = summary.mixedAsideNote
        }
    }

    /**
     * Arm the words-ack offer for [ackFingerprint]. [confirmSummary] holds the same duty
     * fields (with a confirm fingerprint) used only after a matching tap.
     */
    fun armWordsAck(ackFingerprint: String, confirmSummary: PendingSummary) {
        pending = null
        wordsAckFingerprint = ackFingerprint
        wordsAckSummary = confirmSummary
        phase = Phase.WORDS_ACK_PENDING
        // R44-X3: keep ignorePriorDutyHistory sticky after security refuse (see [arm]).
        lastEmittedDutyFingerprint = ackFingerprint
    }

    /**
     * After a successful duty calculation on a clean post-boundary plan, drop the security
     * risk latch so the next turn starts fresh.
     */
    fun clearSecurityRiskAfterSuccessfulCalc() {
        securityRiskSinceBoundary = false
    }

    fun markCalculated() {
        phase = Phase.CALCULATED
        pending = null
        wordsAckFingerprint = null
        wordsAckSummary = null
        lastEmittedDutyFingerprint = null
        lastClearReason = ClearReason.CALCULATED
        // Successful calc ends the risk latch for the next turn (R37-B).
        securityRiskSinceBoundary = false
        // Keep pending-blocking memory recalled on later turns until pure no / new duty.
    }
    fun rememberUnansweredAside(note: String?) {
        if (!note.isNullOrBlank()) unansweredAsideNote = note
    }

    fun clearUnansweredAside() {
        unansweredAsideNote = null
    }

    fun rememberPriorUnassigned(note: String?) {
        if (note.isNullOrBlank()) return
        val prev = priorUnassignedNote
        priorUnassignedNote = note
        // Re-folding the same conversation must not reset citation (R13-D5).
        // Only new/expanded unassigned content requires citing again.
        if (prev.isNullOrBlank() || !note.contains(prev) && prev != note) {
            priorUnassignedCited = false
        }
    }

    fun clearPriorUnassigned() {
        priorUnassignedNote = null
        priorUnassignedCited = false
    }

    /**
     * Drop tokens that were later applied as start/current/sectors. Does not reset
     * [priorUnassignedCited] — absorption is not a new unassigned event.
     */
    fun stripPriorUnassignedTokens(tokensToDrop: Collection<String>) {
        if (tokensToDrop.isEmpty()) return
        val note = priorUnassignedNote ?: return
        val drop = tokensToDrop.map { it.lowercase() }.toSet()
        val kept = note.split(Regex("""\s+"""))
            .filter { it.isNotEmpty() }
            .filter { it.lowercase() !in drop }
        if (kept.isEmpty()) {
            priorUnassignedNote = null
            // Absorbed fully — citation no longer needed as a gate.
            priorUnassignedCited = false
        } else {
            priorUnassignedNote = kept.joinToString(" ")
        }
    }

    fun markPriorUnassignedCited() {
        if (!priorUnassignedNote.isNullOrBlank()) priorUnassignedCited = true
    }

    /**
     * Bare clock/digit that was later applied as a field is no longer "unused" for
     * confirm gates — mark [MessageUseOutcome.FULLY_USED] and drop from [priorUnusedMessages].
     */
    fun markPriorMessageFullyUsed(message: String?) {
        val trimmed = message?.trim().orEmpty()
        if (trimmed.isEmpty()) return
        recordPilotMessage(trimmed, MessageUseOutcome.FULLY_USED)
        priorUnusedMessages = priorUnusedMessages.filterNot {
            it.equals(trimmed, ignoreCase = true)
        }
    }

    /**
     * Merge blocking words into conversation state. Does not mark them cited.
     * Data sent before citation does not unlock confirmability.
     * @param recognizedFactor true for uncovered-factor cues (augmented, WOCL, …); false for
     *   closed-vocab unrecognized tokens only.
     */
    fun rememberPendingBlocking(note: String?, recognizedFactor: Boolean = false) {
        if (note.isNullOrBlank()) return
        val parts = linkedSetOf<String>()
        pendingBlockingNote?.split(Regex("""\s+"""))?.filter { it.isNotEmpty() }?.forEach { parts += it }
        note.split(Regex("""\s+""")).filter { it.isNotEmpty() }.forEach { parts += it }
        pendingBlockingNote = parts.joinToString(" ")
        if (recognizedFactor) pendingBlockingIsRecognizedFactor = true
        // New words after a prior cite require citing again before a rewrite unlocks.
        if (pendingBlockingCited) {
            pendingBlockingCited = false
        }
        // New unrecognized content after a words-ack requires another ack.
        if (!recognizedFactor) {
            pendingBlockingWordsAcked = false
        }
        // A new blocking note cancels any prior words-ack offer.
        if (phase == Phase.WORDS_ACK_PENDING) {
            wordsAckFingerprint = null
            wordsAckSummary = null
            phase = Phase.IDLE
        }
    }

    /** Store a whole prior user message that received a non-duty reply (R11). */
    fun rememberPriorUnusedMessage(message: String?) {
        val trimmed = message?.trim().orEmpty()
        if (trimmed.isEmpty()) return
        if (priorUnusedMessages.any { it.equals(trimmed, ignoreCase = true) }) {
            // Already registered — keep citation state (re-fold must not disarm R13-D5).
            recordPilotMessage(trimmed, MessageUseOutcome.UNUSED)
            return
        }
        priorUnusedMessages = priorUnusedMessages + trimmed
        priorUnusedCited = false
        recordPilotMessage(trimmed, MessageUseOutcome.UNUSED)
    }

    fun markPriorUnusedCited() {
        if (priorUnusedMessages.isNotEmpty()) priorUnusedCited = true
    }

    /** R12: register / update the outcome of a pilot message in this turn. */
    fun recordPilotMessage(message: String?, outcome: MessageUseOutcome) {
        val trimmed = message?.trim().orEmpty()
        if (trimmed.isEmpty()) return
        val existing = trackedPilotMessages.indexOfFirst { it.text.equals(trimmed, ignoreCase = true) }
        if (existing >= 0) {
            val prev = trackedPilotMessages[existing]
            // Never downgrade REPLACED / PARTIALLY_USED to FULLY_USED.
            val next = when {
                prev.outcome == MessageUseOutcome.REPLACED -> MessageUseOutcome.REPLACED
                outcome == MessageUseOutcome.REPLACED -> MessageUseOutcome.REPLACED
                prev.outcome == MessageUseOutcome.PARTIALLY_USED &&
                    outcome == MessageUseOutcome.FULLY_USED -> MessageUseOutcome.PARTIALLY_USED
                outcome.ordinal > prev.outcome.ordinal &&
                    prev.outcome != MessageUseOutcome.FULLY_USED -> outcome
                prev.outcome == MessageUseOutcome.FULLY_USED -> outcome
                else -> prev.outcome
            }
            if (next != prev.outcome) {
                trackedPilotMessages = trackedPilotMessages.toMutableList().also {
                    it[existing] = TrackedPilotMessage(prev.text, next)
                }
            }
            return
        }
        trackedPilotMessages = trackedPilotMessages + TrackedPilotMessage(trimmed, outcome)
    }

    fun markPilotMessageReplaced(message: String?) {
        recordPilotMessage(message, MessageUseOutcome.REPLACED)
        // Keep an earlier citation of other unused messages (e.g. a sector question already
        // cited) — adding a replaced plan must not reset priorUnusedCited and re-block.
        val wasCited = priorUnusedCited
        rememberPriorUnusedMessage(message)
        if (wasCited) priorUnusedCited = true
    }

    fun recordSectorCorrection(from: Int, to: Int) {
        if (from == to) return
        val fromD = from.toString()
        val toD = to.toString()
        if (fieldCorrections.any {
                it.field == "sectors" && it.fromDisplay == fromD && it.toDisplay == toD
            }
        ) {
            return
        }
        fieldCorrections = fieldCorrections + FieldCorrection("sectors", fromD, toD)
    }

    fun recordStartCorrection(fromMinutes: Int, toMinutes: Int) {
        if (fromMinutes == toMinutes) return
        fun fmt(m: Int) = "%02d:%02d".format(m / 60, m % 60)
        val fromD = fmt(fromMinutes)
        val toD = fmt(toMinutes)
        if (fieldCorrections.any {
                it.field == "start" && it.fromDisplay == fromD && it.toDisplay == toD
            }
        ) {
            return
        }
        fieldCorrections = fieldCorrections + FieldCorrection("start", fromD, toD)
    }

    fun recordRegulationCorrection(from: String, to: String) {
        if (from.equals(to, ignoreCase = true)) return
        if (fieldCorrections.any {
                it.field == "regulation" &&
                    it.fromDisplay.equals(from, ignoreCase = true) &&
                    it.toDisplay.equals(to, ignoreCase = true)
            }
        ) {
            return
        }
        fieldCorrections = fieldCorrections + FieldCorrection("regulation", from, to)
    }

    fun setIncompleteRelativeSectorBlock(blocked: Boolean) {
        incompleteRelativeSectorBlock = blocked
    }

    /** Messages that must appear whole in the summary (R12 rule 1). */
    fun messagesRequiredInSummary(): List<String> {
        val fromTracked = trackedPilotMessages
            .filter { it.outcome != MessageUseOutcome.FULLY_USED }
            .map { it.text }
        return (fromTracked + priorUnusedMessages).distinct()
    }

    fun markPendingBlockingCited() {
        if (!pendingBlockingNote.isNullOrBlank()) pendingBlockingCited = true
    }

    fun clearPendingBlocking() {
        pendingBlockingNote = null
        pendingBlockingCited = false
        pendingBlockingIsRecognizedFactor = false
        pendingBlockingWordsAcked = false
    }

    /**
     * Consume a matching words-ack tap: returns the confirm snapshot and clears the ack arm.
     * R11/D89: unrecognized word **memory stays** in [pendingBlockingNote] for later citations;
     * only confirmability is unlocked via [pendingBlockingWordsAcked].
     * Recognized uncovered factors are never cleared by words-ack (R10.6).
     */
    fun takeWordsAck(ackFingerprint: String?): PendingSummary? {
        if (ackFingerprint.isNullOrBlank()) return null
        if (phase != Phase.WORDS_ACK_PENDING || wordsAckFingerprint != ackFingerprint) return null
        if (pendingBlockingIsRecognizedFactor) return null
        val summary = wordsAckSummary ?: return null
        wordsAckFingerprint = null
        wordsAckSummary = null
        pendingBlockingWordsAcked = true
        // Keep pendingBlockingNote / cited flags — memory must survive rewrite (D89).
        phase = Phase.IDLE
        lastEmittedDutyFingerprint = null
        return summary
    }
    fun setLastAskedField(field: AskedField) {
        lastAskedField = field
    }

    /**
     * Clear [ignorePriorDutyHistory] after a **complete** post-refuse plan on the current
     * message alone (emergency [clearDutyData] path). Must not be called for partial turns.
     */
    fun acknowledgeHistoryReuse() {
        ignorePriorDutyHistory = false
        // R53-S1: a complete post-emergency plan clears the restate latch.
        dutyRestateRequired = false
    }

    /**
     * R45-Z1: a user message that already received a complete non-duty reply
     * (manuals card, study deferral, fixed social/app, holdover, safety refuse, OTHER)
     * is CLOSED — never unansweredAside / whole-message priorUnused/tracked into the
     * next fold, and prior conversation history is ignored until a complete clean plan
     * acknowledges reuse.
     *
     * @param clearNonRecognizedPending when true (default), drop open-class pending that
     * was only an ingest side-effect of the closed ask (e.g. manuals «vento…»). When false,
     * keep pending so inventeds / R8 unknown-word notes survive a fixed OTHER reply.
     * Recognized factors ([pendingBlockingIsRecognizedFactor]) are always kept.
     */
    /** R48-C2: fold accents/apostrophes for closed-message ↔ pending token compare. */
    private fun foldClosedMatchToken(tok: String): String =
        tok.lowercase()
            .replace('\u2019', '\'')
            .replace('\u2018', '\'')
            .replace('`', '\'')
            .replace('\u00b4', '\'')
            .replace('à', 'a').replace('á', 'a').replace('â', 'a')
            .replace('è', 'e').replace('é', 'e').replace('ê', 'e')
            .replace('ì', 'i').replace('í', 'i').replace('î', 'i')
            .replace('ò', 'o').replace('ó', 'o').replace('ô', 'o')
            .replace('ù', 'u').replace('ú', 'u').replace('û', 'u')
            .replace("'", "")

    private fun tokenSetForClosedMatch(closed: String): Set<String> =
        foldClosedMatchToken(closed)
            .split(Regex("""[^a-z0-9]+"""))
            .filter { it.isNotEmpty() }
            .toSet()

    fun markClosedCompleteNonDutyReply(
        closedMessage: String? = null,
        clearNonRecognizedPending: Boolean = true
    ) {
        unansweredAsideNote = null
        ignorePriorDutyHistory = true
        val closed = closedMessage?.trim().orEmpty()
        if (clearNonRecognizedPending && !pendingBlockingIsRecognizedFactor) {
            val pending = pendingBlockingNote?.trim().orEmpty()
            if (pending.isNotEmpty() && closed.isNotEmpty()) {
                // Drop only pending that is residue of THIS closed message (manuals
                // «vento…» / «cos'è…» ingest). Keep earlier inventeds/factors (R10).
                // R48-C2: fold accents/apostrophes so «cos'è» matches pending «cose».
                val closedToks = tokenSetForClosedMatch(closed)
                val pendingToks = pending.lowercase()
                    .split(Regex("""\s+"""))
                    .filter { it.isNotEmpty() }
                    .map { foldClosedMatchToken(it) }
                    .filter { it.isNotEmpty() }
                if (pendingToks.isNotEmpty() && pendingToks.all { it in closedToks }) {
                    pendingBlockingNote = null
                    pendingBlockingCited = false
                    pendingBlockingIsRecognizedFactor = false
                }
            }
        }
        if (closed.isNotEmpty()) {
            priorUnusedMessages = priorUnusedMessages.filterNot {
                it.equals(closed, ignoreCase = true)
            }
            if (priorUnusedMessages.isEmpty()) {
                priorUnusedCited = false
            }
            // R45-Z1: tracked UNUSED/REPLACED entries for the closed message must not
            // reappear via [messagesRequiredInSummary] and UNREC the next clean plan.
            trackedPilotMessages = trackedPilotMessages.filterNot {
                it.text.equals(closed, ignoreCase = true)
            }
        }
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

    /** True when [fingerprint] is the currently armed confirmable summary. */
    fun isArmedFingerprint(fingerprint: String?): Boolean {
        if (fingerprint.isNullOrBlank()) return false
        return phase == Phase.SUMMARY_PENDING && pending?.fingerprint == fingerprint
    }

    /** True when [fingerprint] is the currently armed words-ack offer. */
    fun isWordsAckArmed(fingerprint: String?): Boolean {
        if (fingerprint.isNullOrBlank()) return false
        return phase == Phase.WORDS_ACK_PENDING && wordsAckFingerprint == fingerprint
    }

    /** Fingerprint for a words-ack offer bound to fields + cited words. */
    fun wordsAckFingerprintFor(
        regulation: String,
        startMinutes: Int,
        sectors: Int,
        currentMinutes: Int?,
        words: String
    ): String {
        val wordKey = words.lowercase().split(Regex("""\s+""")).filter { it.isNotEmpty() }
            .sorted().joinToString(",")
        return fingerprint(regulation, startMinutes, sectors, currentMinutes) + "|words|" + wordKey
    }
}

/**
 * Per-conversation duty sessions. Never share one pending summary across chats.
 * Deletion / account change must call [clearAll].
 */
object AletheiaDutySessions {
    private val sessions = ConcurrentHashMap<String, AletheiaDutySession>()
    /**
     * R38-S7: last user-turn language survives [clearConversation] / session drop
     * (same role as Activity Bundle restore across recreate). Keyed by conversation id.
     */
    private val conversationLang = ConcurrentHashMap<String, String>()

    fun forConversation(conversationId: String): AletheiaDutySession =
        sessions.getOrPut(conversationId) {
            AletheiaDutySession().also { s ->
                s.conversationId = conversationId
                conversationLang[conversationId]?.let { s.restoreLastUserTurnLang(it) }
            }
        }.also { s ->
            s.conversationId = conversationId
        }

    fun persistConversationLang(conversationId: String, lang: String) {
        val t = lang.trim().lowercase()
        if (t.startsWith("it")) {
            conversationLang[conversationId] = "it"
        } else if (t.isNotBlank()) {
            conversationLang[conversationId] = "en"
        }
    }

    fun clearConversation(conversationId: String) {
        // R38-S7: persist lang before drop; next forConversation restores it.
        sessions[conversationId]?.lastUserTurnLang?.let { conversationLang[conversationId] = it }
        sessions.remove(conversationId)?.clear()
    }

    fun clearAll() {
        sessions.values.forEach { it.clear() }
        sessions.clear()
        conversationLang.clear()
    }
}
