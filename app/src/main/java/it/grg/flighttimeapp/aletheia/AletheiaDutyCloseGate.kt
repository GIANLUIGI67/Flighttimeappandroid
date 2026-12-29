package it.grg.flighttimeapp.aletheia

/**
 * R49-E1: single production close gate. Sole caller of
 * [AletheiaDutySession.clearDutyData] and
 * [AletheiaDutySession.markClosedCompleteNonDutyReply] outside that class's own
 * definitions. Engine and NativeGuards both route wipe/close through here.
 */
internal object AletheiaDutyCloseGate {

    enum class Mode {
        NORMAL,
        APP_OR_CARD,
        SOCIAL_SOFT,
        FACTOR_PARKED,
        LIVE_EMERGENCY,
        UNCERTAIN,
        HOLDOVER,
        FALSE_ALARM,
        FAIL_CLOSED,
        /** Open-class leftover → full pending wipe; cite duty fields when present. */
        UNREC_FIXED,
        /** Risk/uncertain on confirm path: wipe but restore recognized factor. */
        UNREC_PRESERVE_FACTOR
    }

    /**
     * Apply the close/wipe for [mode]. Returns optional refuse suffix marker
     * (`"RESTATE"`) for live emergency.
     */
    fun apply(
        session: AletheiaDutySession,
        trimmed: String,
        mode: Mode,
        clearNonRecognizedPending: Boolean = true,
        rememberPriorUnused: (() -> Unit)? = null
    ): String? {
        fun letterInventedConsonantRatio(tok: String): Double {
            val letters = tok.lowercase().filter { it.isLetter() }
            if (letters.isEmpty()) return 0.0
            val vowels = letters.count { it in "aeiouàèéìòù" }
            val consonants = letters.length - vowels
            return if (vowels == 0) 99.0 else consonants.toDouble() / vowels.toDouble()
        }
        when (mode) {
            Mode.LIVE_EMERGENCY,
            Mode.UNCERTAIN,
            Mode.HOLDOVER,
            Mode.FALSE_ALARM,
            Mode.FAIL_CLOSED -> {
                // R49-E3: LIVE_EMERGENCY does not re-inject survivingRecognizedFactorAfterEmergency
                // as blocking pending — next plan starts clean. (Co-mentioned factors must be
                // restated after the refuse to park again.)
                session.clearDutyData(wipeUnusedAndPending = true)
                session.clearUnansweredAside()
                if (mode == Mode.LIVE_EMERGENCY ||
                    mode == Mode.HOLDOVER ||
                    mode == Mode.FAIL_CLOSED
                ) {
                    session.markAwaitingFalseAlarmClearance()
                }
                if (mode == Mode.FALSE_ALARM) {
                    session.clearSecurityRiskSinceBoundary()
                    session.clearAwaitingFalseAlarmClearance()
                }
                if (mode != Mode.FALSE_ALARM) {
                    session.markClosedCompleteNonDutyReply(
                        trimmed,
                        clearNonRecognizedPending = true
                    )
                }
                if (mode == Mode.LIVE_EMERGENCY) {
                    session.noteDutyRestateRequired()
                    return "RESTATE"
                }
                return null
            }
            Mode.UNREC_FIXED -> {
                // R49-E1: clock/sectors in this message must not vanish silently —
                // mark incomplete so the next complete plan declares replacement.
                if (AletheiaOfflineNativeGuards.messageHasDutyClockOrSectors(trimmed)) {
                    session.noteIncompleteDutyOffered()
                }
                session.clearDutyData(wipeUnusedAndPending = true)
                session.clearUnansweredAside()
                session.markClosedCompleteNonDutyReply(
                    trimmed,
                    clearNonRecognizedPending = true
                )
                return null
            }
            Mode.UNREC_PRESERVE_FACTOR -> {
                val keepFactor = if (session.pendingBlockingIsRecognizedFactor) {
                    session.pendingBlockingNote?.takeIf { it.isNotBlank() }
                } else {
                    null
                }
                session.clearDutyData(wipeUnusedAndPending = true)
                session.clearUnansweredAside()
                if (keepFactor != null) {
                    session.rememberPendingBlocking(keepFactor, recognizedFactor = true)
                }
                session.markClosedCompleteNonDutyReply(
                    trimmed,
                    clearNonRecognizedPending = false
                )
                return null
            }
            Mode.FACTOR_PARKED -> {
                session.markClosedCompleteNonDutyReply(
                    trimmed,
                    clearNonRecognizedPending = clearNonRecognizedPending
                )
                return null
            }
            Mode.NORMAL,
            Mode.APP_OR_CARD,
            Mode.SOCIAL_SOFT -> {
                val appOrCard = mode == Mode.APP_OR_CARD
                val softSocial = mode == Mode.SOCIAL_SOFT
                val mustKeep = if (appOrCard) {
                    AletheiaOfflineNativeGuards.hasDutyPlanAnchorsForAppOrCardClose(trimmed) ||
                        AletheiaOfflineNativeGuards.hasBlockingDutyFactorCue(trimmed)
                } else {
                    AletheiaOfflineNativeGuards.messageMustRemainPendingAfterNonDutyReply(trimmed)
                }
                val opaque = AletheiaOfflineNativeGuards.opaqueInventedOpenClassTokens(trimmed)
                val allToks = AletheiaOfflineNativeGuards
                    .unrecognizedTokensOutsideDutyAndCourtesy(trimmed)
                val soft = when {
                    softSocial -> allToks.filter { it.length >= 6 }
                    appOrCard -> allToks.filter { tok ->
                        tok.length >= 8 && letterInventedConsonantRatio(tok) >= 2.0
                    }
                    else -> emptyList()
                }
                val inventeds = (opaque + soft).distinct()
                val hasAmbiguousAbbrev = Regex(
                    """\b(?:dh|res|rst|wcl)\b""",
                    RegexOption.IGNORE_CASE
                ).containsMatchIn(trimmed)
                val citeBareAbbrev = appOrCard && hasAmbiguousAbbrev
                val factor = AletheiaOfflineNativeGuards.hasBlockingDutyFactorCue(trimmed)
                val keepCite = mustKeep || inventeds.isNotEmpty() || citeBareAbbrev
                if (keepCite) {
                    if (factor) {
                        val isolated = AletheiaOfflineNativeGuards.isolatedBlockingWords(trimmed)
                            ?: trimmed.trim().take(120)
                        session.rememberPendingBlocking(isolated, recognizedFactor = true)
                    } else if (inventeds.isNotEmpty() && !session.pendingBlockingIsRecognizedFactor) {
                        val note = inventeds.joinToString(" ")
                        if (note.isNotBlank()) {
                            session.rememberPendingBlocking(note, recognizedFactor = false)
                        }
                    }
                    rememberPriorUnused?.invoke()
                    session.clearUnansweredAside()
                    if (session.pendingBlockingIsRecognizedFactor && !clearNonRecognizedPending) {
                        session.markClosedCompleteNonDutyReply(
                            trimmed,
                            clearNonRecognizedPending = false
                        )
                    }
                    return null
                }
                session.markClosedCompleteNonDutyReply(
                    trimmed,
                    clearNonRecognizedPending = clearNonRecognizedPending
                )
                return null
            }
        }
    }
}
