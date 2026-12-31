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
                // R53/R12: cite-worthy digit/day residue also latches incomplete so the
                // next confirmable summary privacy-cites (never silent-calc) — without
                // re-seeding priorUnused (that blocks same-session UNREC recovery).
                val citeWorthy =
                    AletheiaOfflineNativeGuards.hasCiteWorthyDigitOrDayResidue(trimmed)
                if (citeWorthy ||
                    AletheiaOfflineNativeGuards.messageHasDutyClockOrSectors(trimmed)
                ) {
                    session.noteIncompleteDutyOffered()
                    if (citeWorthy) {
                        session.noteIncompleteNeedsPrivacyCite()
                    }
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
                // R51-G3 / R52-S3: inventeds never park on closed non-duty.
                // Bare factors may stay on APP/neutral (R10 cite). Soft social/greetings
                // never keep a bare factor («crew» after «buon pomeriggio» must not block).
                // R53-S2: scheda/studio/neutra/UNREC replies must wipe WOCL/EASA/rest
                // residue so the next clean plan is not blocked — R10 APP+reperibile still
                // keeps when the message is not a study/card topic ask.
                val closedNonDuty = appOrCard || softSocial || mode == Mode.NORMAL
                val factor = AletheiaOfflineNativeGuards.hasBlockingDutyFactorCue(trimmed)
                val anchors = AletheiaOfflineNativeGuards
                    .hasDutyPlanAnchorsForAppOrCardClose(trimmed)
                val openUnknown = AletheiaOfflineNativeGuards
                    .unrecognizedTokensOutsideDutyAndCourtesy(trimmed)
                val studyOrCard = AletheiaOfflineNativeGuards.isStudyOrCardTopicAsk(trimmed)
                // R56-G: closed scheda/studio/neutra/UNREC leave no hanging theme on the next
                // complete plan. Topic-only factor words (no duty clock/sectors) wipe unless
                // this is R10 APP+factor mixed with unrelated OTHER on an open-plan aside.
                val topicOnlyFactor =
                    factor &&
                        !AletheiaOfflineNativeGuards.messageHasDutyClockOrSectors(trimmed) &&
                        !anchors &&
                        (
                            studyOrCard ||
                                AletheiaOfflineNativeGuards.isFactorTopicOnlyClosedAsk(trimmed)
                            )
                // R59 G: closed scheda / studio / saluto / neutra leave nothing — same wipe
                // path as UNREC. Doubts/factors of a still-open plan (SUMMARY_PENDING) stay.
                val openPlan = session.phase == AletheiaDutySession.Phase.SUMMARY_PENDING ||
                    session.phase == AletheiaDutySession.Phase.WORDS_ACK_PENDING
                val mustKeep = if (closedNonDuty) {
                    when {
                        softSocial -> anchors
                        // Scheda / study / definition / topic-only factor: wipe (G).
                        studyOrCard || topicOnlyFactor -> false
                        // R59 G: closed APP/card/neutra without anchors — full wipe (UNREC path).
                        appOrCard && !anchors -> false
                        // R10: APP + uncovered factor keeps only while a plan is still open.
                        factor && openPlan -> true
                        openUnknown.isNotEmpty() -> anchors
                        else -> anchors
                    }
                } else {
                    AletheiaOfflineNativeGuards.messageMustRemainPendingAfterNonDutyReply(trimmed)
                }
                val inventeds = emptyList<String>()
                val hasAmbiguousAbbrev = Regex(
                    """\b(?:dh|res|rst|wcl)\b""",
                    RegexOption.IGNORE_CASE
                ).containsMatchIn(trimmed)
                val citeBareAbbrev = closedNonDuty && hasAmbiguousAbbrev && anchors && !studyOrCard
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
                // R59 G: soft social / scheda / studio / closed APP without anchors — same
                // full wipe as UNREC/neutra so the next complete plan always summarises.
                if ((softSocial || studyOrCard || topicOnlyFactor ||
                        (appOrCard && !anchors)) && clearNonRecognizedPending
                ) {
                    session.clearDutyData(wipeUnusedAndPending = true)
                    session.clearUnansweredAside()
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
