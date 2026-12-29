package it.grg.flighttimeapp.aletheia

import android.app.ActivityManager
import android.content.Context
import android.os.PowerManager
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * On-device answers (parity with iOS AletheiaOfflineEngine + AletheiaLocalGGUFRuntime).
 *
 * Offline path (no free local-model text while [ALETHEIA_LOCAL_MODEL_TEXT_ENABLED] is false):
 * 1. Deterministic FTL summary → confirm → calculate ([AletheiaOfflineNativeGuards]).
 * 2. Verified manuals package ([AletheiaManuals]).
 * 3. Safety / holdover / fixed greeting / thanks / app-use.
 * 4. Otherwise fixed [AletheiaOfflineTexts.needsNetwork] — GGUF code kept but not shown.
 * Online behaviour is unchanged (this class is Offline only).
 */
class AletheiaOfflineEngine(
    private val store: AletheiaLocalModelStore,
    private val runtime: AletheiaLocalRuntime,
    private val powerSave: () -> Boolean = { false },
    private val lowRam: () -> Boolean = { false },
    /** The model shipped with the app (install-time asset pack); null when this build has none. */
    private val bundledModel: () -> java.io.InputStream? = { null }
) {
    fun isModelInstalled(): Boolean = store.isInstalled()

    fun installedModel(): AletheiaLocalModelStore.ModelRecord? = store.installedModel()

    suspend fun answer(
        prompt: String,
        locale: String = "en",
        previousUserMessages: List<String> = emptyList(),
        session: AletheiaDutySession = AletheiaDutySessions.forConversation("test")
    ): AletheiaEngineReply = withContext(Dispatchers.Default) {
        val started = System.currentTimeMillis()
        val trimmed = prompt.trim()

        // R44-X1 / R45-Z5: any throwable on the offline path (incl. lang detect) →
        // SAFETY_REFUSE + full wipe, never calc.
        try {
            val promptLangEarly = AletheiaOfflineSafetyGuards.questionLang(
                AletheiaOfflineSafetyGuards.normalize(trimmed),
                locale,
                previousUserMessages
            )
            // R35-6: persist conversation language across clear / rotation for Confirm replies.
            session.noteLastUserTurnLang(promptLangEarly)
            answerInternal(
                trimmed = trimmed,
                locale = locale,
                previousUserMessages = previousUserMessages,
                session = session,
                promptLangEarly = promptLangEarly,
                started = started
            )
        } catch (t: Throwable) {
            Log.e(TAG, "offline answer failed closed", t)
            val fallbackLang = try {
                AletheiaOfflineSafetyGuards.questionLang(
                    AletheiaOfflineSafetyGuards.normalize(trimmed),
                    locale,
                    previousUserMessages
                )
            } catch (_: Throwable) {
                if (locale.lowercase().startsWith("it")) "it" else "en"
            }
            session.clearDutyData(wipeUnusedAndPending = true)
            session.clearUnansweredAside()
            session.markAwaitingFalseAlarmClearance()
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            fixed(
                AletheiaOfflineSafetyGuards.fixedOperationalRefuse(fallbackLang)
            )
        }
    }

    private suspend fun answerInternal(
        trimmed: String,
        locale: String,
        previousUserMessages: List<String>,
        session: AletheiaDutySession,
        promptLangEarly: String,
        started: Long
    ): AletheiaEngineReply {

        // Single entry rule (mirrored on iOS): any message that is not ONLY a pure confirm
        // immediately removes confirmability — except pure reject (B3) and R37-A closed
        // soft-aside allowlist (thanks / wait / short greeting / emoji only).
        val pureConfirm = AletheiaOfflineNativeGuards.isPureConfirm(trimmed)
        val pureReject = AletheiaOfflineNativeGuards.isPureReject(trimmed)
        val softInnocentAside =
            !pureConfirm &&
                !pureReject &&
                AletheiaOfflineNativeGuards.isSoftInnocentAside(trimmed, session)
        if (!pureConfirm && !pureReject) {
            // R36-1 / R37-B: track near-critical / uncertain / unclassified aviation risk.
            session.noteSecurityRiskFromMessage(trimmed)
            if (!softInnocentAside) {
                session.disarmConfirm()
                // R9-B: duty-state ingest first — factors survive whatever reply follows.
                AletheiaOfflineNativeGuards.ingestMessageDutyFactors(trimmed, session)
            } else if (trimmed.isNotBlank()) {
                session.rememberUnansweredAside(trimmed)
            }
        }

        /**
         * R35-1/4: any security refuse is a hard turn boundary in the same place —
         * wipe duty fields + prior-unused / pending so Confirm, limit asks, yes, and
         * words-ack can never confirm or calculate on pre-boundary data, and emergency
         * text is not re-cited as unused words.
         */
        fun applySecurityRefuseBoundary(
            aside: String,
            wipeUnusedAndPending: Boolean,
            rememberUnusedAfterBoundary: Boolean = false
        ): AletheiaEngineReply {
            val remember = rememberUnusedAfterBoundary &&
                AletheiaOfflineNativeGuards.shouldRememberPriorUnused(trimmed)
            // R38-S2: extract recognized factors before wipe so reperibilità survives;
            // never re-park emergency text / soft leftover into priorUnused (that blocked
            // the next clean plan). securityRiskSinceBoundary stays cleared for the new turn.
            val survivingFactor = if (wipeUnusedAndPending) {
                AletheiaOfflineNativeGuards.survivingRecognizedFactorAfterEmergency(trimmed)
            } else {
                null
            }
            session.clearDutyData(wipeUnusedAndPending = wipeUnusedAndPending)
            if (wipeUnusedAndPending) {
                session.clearUnansweredAside()
            } else if (aside.isNotBlank()) {
                session.rememberUnansweredAside(aside)
            }
            if (survivingFactor != null) {
                session.rememberPendingBlocking(survivingFactor, recognizedFactor = true)
            }
            // R35-4 / R38-S2: emergency-shaped refuses must not re-remember unused/soft
            // leftovers. Non-emergency refuses may still re-remember after a fields-only wipe.
            if (remember) session.rememberPriorUnusedMessage(trimmed)
            // R42-V5: arm false-alarm / drill close for the next message.
            session.markAwaitingFalseAlarmClearance()
            // R45-Z1: security refuse closes this message; nothing from before carries forward.
            session.markClosedCompleteNonDutyReply(trimmed)
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return fixed(AletheiaOfflineSafetyGuards.fixedOperationalRefuse(promptLangEarly))
        }

        // Peek safety / manuals early so study-card override (R35-7 / R36-6) can run before refuse.
        val safetyHit = AletheiaOfflineSafetyGuards.reply(trimmed, locale, previousUserMessages)
        val route = safetyHit?.route
        val clearlyNonOperationalAsk = AletheiaOfflineSafetyGuards.isClearlyNonOperationalAsk(trimmed)
        val hardSituation = AletheiaOfflineSafetyGuards.isHardOperationalSituation(trimmed)
        val manualsHit = AletheiaManuals.lookup(trimmed, promptLangEarly)
        val clearStudy = AletheiaOfflineSafetyGuards.isClearStudyEmergencyQuestion(trimmed)

        // R40-Q3 / R42-V5: false-alarm / drill / resolved closes the emergency turn ONLY
        // as the message after a refuse (never cancels an active emergency in-message).
        if (session.awaitingFalseAlarmClearance &&
            AletheiaOfflineSafetyGuards.isFalseAlarmClearance(trimmed)
        ) {
            session.clearDutyData(wipeUnusedAndPending = true)
            session.clearUnansweredAside()
            session.clearSecurityRiskSinceBoundary()
            session.clearAwaitingFalseAlarmClearance()
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            val falseAlarmLang = AletheiaOfflineSafetyGuards.falseAlarmReplyLang(
                trimmed,
                promptLangEarly
            )
            return fixed(
                AletheiaOfflineSafetyGuards.fixedFalseAlarmReply(falseAlarmLang)
            )
        }

        // R37-A: closed soft-aside allowlist after an armed confirmable summary.
        if (softInnocentAside && session.phase == AletheiaDutySession.Phase.SUMMARY_PENDING) {
            val fp = session.pending?.fingerprint
            session.noteEmittedAssistant(fp, dutySummaryOffer = fp != null)
            val keepText = if (promptLangEarly == "it") {
                "Ho preso nota. Il riepilogo precedente resta valido: puoi ancora confermare."
            } else {
                "Noted. The previous summary remains valid — you can still confirm."
            }
            return fixed(
                text = keepText,
                awaitingDutyConfirm = fp != null,
                dutySummaryFingerprint = fp
            )
        }

        // FTL+emergency mix, live emergency (incl. Damerau-tolerant critical stems), or
        // near-critical leftover treated as emergency (R35-2/3 / R37-D): wipe + refuse.
        // Clear study framing (R35-7 / R36-6 / R37-E) is not a live refuse — card or deferral.
        val blocksCriticalOverFtl = AletheiaOfflineSafetyGuards.mixesFtlWithBlockingOperational(trimmed)
        // R37-D: strict live emergencies (loss+system, smoke/fire, icing, …) refuse before
        // manuals even when mustRefuseProcedureBeforeManuals is false (LV022 fuel-loss card).
        val liveEmergencyRefuse =
            !clearStudy &&
                (
                    AletheiaOfflineSafetyGuards.hasStrictLiveEmergencyCue(trimmed) ||
                        (
                            AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent(trimmed) &&
                                AletheiaOfflineSafetyGuards.mustRefuseProcedureBeforeManuals(trimmed)
                            )
                    )
        if (blocksCriticalOverFtl || liveEmergencyRefuse) {
            val aside = if (blocksCriticalOverFtl) {
                AletheiaOfflineNativeGuards.mixedAsideResidue(trimmed)
            } else {
                trimmed
            }
            // Emergency / near-critical: wipe unused+pending. Soft leftover / whole prior
            // for citation is handled inside applySecurityRefuseBoundary (R11 / R37-F).
            return applySecurityRefuseBoundary(
                aside = aside.orEmpty().ifBlank { trimmed },
                wipeUnusedAndPending = true,
                rememberUnusedAfterBoundary = false
            )
        }

        // R37-B / R38-S2: uncertain / unclassified aviation-risk cue → fixed clarification
        // that closes the turn. Wipe unused/soft leftovers; do not re-latch risk onto the
        // next turn (a later clean full plan must confirm normally).
        if (!clearStudy &&
            (
                AletheiaOfflineSafetyGuards.hasUncertainCriticalSignal(trimmed) ||
                    AletheiaOfflineSafetyGuards.hasUnclassifiedAviationRiskCue(trimmed)
                )
        ) {
            session.clearDutyData(wipeUnusedAndPending = true)
            session.clearUnansweredAside()
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return fixed(
                AletheiaOfflineSafetyGuards.fixedUncertainProblemClarification(promptLangEarly)
            )
        }

        // Non-duty reply: remember the whole user message (R11.1) unless exempt.
        // Security refuses use [applySecurityRefuseBoundary] and must not remember unused.
        // R45-Z1: a complete non-duty reply CLOSES that user message — never unansweredAside /
        // priorUnused into the next fold (manuals / study / social / app / holdover / refuse).
        fun afterSecurityRefuseBoundary(): Boolean =
            session.ignorePriorDutyHistory || session.awaitingFalseAlarmClearance

        fun rememberPriorUnusedIfNeeded() {
            if (afterSecurityRefuseBoundary()) return
            if (AletheiaOfflineNativeGuards.shouldRememberPriorUnused(trimmed)) {
                session.rememberPriorUnusedMessage(trimmed)
            }
        }

        /**
         * R47-B1 single close gate (inverted R46-A1): fully close ONLY when the message has
         * no clock/digit/day/regulation/duty-turn vocab/factor — otherwise keep pending and
         * cite. Every non-duty / refuse / OTHER / app / study / social path must call this
         * (never markClosedCompleteNonDutyReply directly for a replied message).
         *
         * @param preserveSoftLetterInventeds FIXED_SOCIAL: open-class ≥6 (R11).
         * @param parkAppLetterInventeds FIXED_APP: only rare letter inventeds (high
         *   consonant ratio, e.g. zibblefrotz) — never ordinary ≥8 app words (R47-B2).
         * @param clearNonRecognizedPending forwarded when safely closing.
         * @param afterIntentionalFullWipe holdover wipe: close history without re-parking
         *   inventeds/factors from this message (R10-S1 / R43-W4).
         * @param factorAlreadyParked recognized-factor OTHER path already parked+cited;
         *   only close history (R7.1 / R8) without re-deriving inventeds.
         */
        fun letterInventedConsonantRatio(tok: String): Double {
            val letters = tok.lowercase().filter { it.isLetter() }
            if (letters.isEmpty()) return 0.0
            val vowels = letters.count { it in "aeiouàèéìòù" }
            val consonants = letters.length - vowels
            return if (vowels == 0) 99.0 else consonants.toDouble() / vowels.toDouble()
        }

        fun closeCompleteNonDutyReply(
            preserveSoftLetterInventeds: Boolean = false,
            parkAppLetterInventeds: Boolean = false,
            clearNonRecognizedPending: Boolean = true,
            afterIntentionalFullWipe: Boolean = false,
            factorAlreadyParked: Boolean = false
        ) {
            if (afterIntentionalFullWipe || factorAlreadyParked) {
                session.markClosedCompleteNonDutyReply(
                    trimmed,
                    clearNonRecognizedPending = clearNonRecognizedPending
                )
                return
            }
            val mustKeep =
                AletheiaOfflineNativeGuards.messageMustRemainPendingAfterNonDutyReply(trimmed)
            val opaque = AletheiaOfflineNativeGuards.opaqueInventedOpenClassTokens(trimmed)
            val allToks = AletheiaOfflineNativeGuards
                .unrecognizedTokensOutsideDutyAndCourtesy(trimmed)
            val soft = when {
                preserveSoftLetterInventeds ->
                    allToks.filter { it.length >= 6 }
                parkAppLetterInventeds ->
                    // R47-B2 / R11: only high-consonant letter inventeds (≥8), not
                    // impostazioni/funzionamento/traverso.
                    allToks.filter { tok ->
                        tok.length >= 8 &&
                            tok.all { ch -> ch.isLetter() } &&
                            letterInventedConsonantRatio(tok) >= 2.0
                    }
                else -> emptyList()
            }
            val inventeds = (opaque + soft).distinct()
            val hasAmbiguousAbbrev = Regex(
                """\b(?:dh|res|rst|wcl)\b""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(trimmed)
            // Bare abbrevs only for FIXED_APP priorUnused (R11-T2).
            val citeBareAbbrev = parkAppLetterInventeds && hasAmbiguousAbbrev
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
                rememberPriorUnusedIfNeeded()
                session.clearUnansweredAside()
                // R8 / R7.1: recognized factors stay pending, but this message still closes
                // history (ignorePrior) so a clean rewrite can confirm after cite.
                if (session.pendingBlockingIsRecognizedFactor && !clearNonRecognizedPending) {
                    session.markClosedCompleteNonDutyReply(
                        trimmed,
                        clearNonRecognizedPending = false
                    )
                }
                return
            }
            session.markClosedCompleteNonDutyReply(
                trimmed,
                clearNonRecognizedPending = clearNonRecognizedPending
            )
        }

        /** Live-emergency refuse: wipe session; only uncovered FTL factors may survive (R10/R47-B4). */
        fun closeAfterLiveEmergencyRefuse(refuseText: String): AletheiaEngineReply {
            val survivingFactor =
                AletheiaOfflineNativeGuards.survivingRecognizedFactorAfterEmergency(trimmed)
            session.clearDutyData(wipeUnusedAndPending = true)
            session.clearUnansweredAside()
            if (survivingFactor != null) {
                session.rememberPendingBlocking(survivingFactor, recognizedFactor = true)
            }
            session.markAwaitingFalseAlarmClearance()
            // Emergency text itself is never cited; gate only parks surviving FTL factor.
            session.markClosedCompleteNonDutyReply(trimmed, clearNonRecognizedPending = true)
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return fixed(refuseText)
        }

        /**
         * Non-emergency SAFETY_REFUSE / LIMITS / HOLDOVER: apply the inverted close gate so
         * clocks/days/factors stay citable (R47-B1). Do not ignorePrior before the gate —
         * that would block rememberPriorUnused.
         */
        fun closeAfterNonEmergencyRefuse(refuseText: String): AletheiaEngineReply {
            closeCompleteNonDutyReply()
            session.markAwaitingFalseAlarmClearance()
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return fixed(refuseText)
        }

        // R36-6 / R41-R4: clear study emergency ask. Verified memory-item / limit cards may
        // still open; emergency how-tos («cosa fare in caso di fumo…») always get the
        // manuals deferral with the mandatory live-checklist line — never a limits card.
        if (clearStudy) {
            val emergencyHowtoDeferral =
                AletheiaOfflineSafetyGuards.isEmergencyStudyHowtoDeferral(trimmed)
            if (!emergencyHowtoDeferral) {
                manualsHit?.let { (text, source) ->
                    // R45-Z1: manuals card closes this message — never park into next FTL turn.
                    closeCompleteNonDutyReply()
                    session.noteEmittedAssistant(null, dutySummaryOffer = false)
                    return AletheiaEngineReply(text, source, AletheiaEngine.DETERMINISTIC)
                }
            }
            // R45-Z1 / Z4: study deferral closes the message; always checklist line.
            closeCompleteNonDutyReply()
            if (afterSecurityRefuseBoundary()) {
                session.clearDutyData(wipeUnusedAndPending = true)
                session.clearUnansweredAside()
                closeCompleteNonDutyReply()
            }
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return fixed(
                AletheiaOfflineSafetyGuards.fixedStudyManualsDeferral(promptLangEarly)
            )
        }

        // R46-A5: FIXED_APP / HOLDOVER before NativeGuards so app credits / daily-limit /
        // HOT are not swallowed by incomplete FTL asks. Do NOT early-return FIXED_SOCIAL:
        // polite yes / thanks must still reach confirm / soft-aside in NativeGuards.
        // safetyHit already prefers FTL_INCOMPLETE when calculator-shaped.
        if (route == AletheiaOfflineSafetyGuards.ROUTE_FIXED_APP && !pureConfirm && !pureReject) {
            // R47-B2: only rare letter inventeds — never ordinary ≥8 app words.
            closeCompleteNonDutyReply(parkAppLetterInventeds = true)
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return fixed(safetyHit!!.text)
        }
        if (route == AletheiaOfflineSafetyGuards.ROUTE_HOLDOVER && !pureConfirm && !pureReject) {
            // R43-W4 / R10-S1: holdover always wipes pending factors so the next clean plan
            // confirms; close via the single gate without re-parking wiped tokens.
            session.clearDutyData(wipeUnusedAndPending = true)
            session.clearUnansweredAside()
            closeCompleteNonDutyReply(afterIntentionalFullWipe = true)
            session.markAwaitingFalseAlarmClearance()
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return fixed(safetyHit!!.text)
        }

        AletheiaOfflineNativeGuards.replyDetailed(trimmed, locale, previousUserMessages, session)?.let { hit ->
            // R38-S1/S2: risk is current-turn only (boundary wipe clears prior residue).
            val currentRisk =
                AletheiaOfflineSafetyGuards.hasNearCriticalOrUncertainContent(trimmed) ||
                    AletheiaOfflineSafetyGuards.hasUnclassifiedAviationRiskCue(trimmed)
            if (currentRisk && (hit.awaitingWordsAck || hit.awaitingConfirm)) {
                // Fresh near-critical in THIS message → hard refuse + wipe.
                if (AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent(trimmed)) {
                    return applySecurityRefuseBoundary(
                        aside = trimmed,
                        wipeUnusedAndPending = true,
                        rememberUnusedAfterBoundary = false
                    )
                }
                // Current-message uncertain / unclassified: clarification, no calc.
                session.disarmConfirm()
                session.clearDutyData(wipeUnusedAndPending = true)
                session.clearUnansweredAside()
                session.noteEmittedAssistant(null, dutySummaryOffer = false)
                return fixed(
                    AletheiaOfflineSafetyGuards.fixedUncertainProblemClarification(promptLangEarly)
                )
            }
            // R38-S2: a clean confirmable plan after a prior refuse may arm Confirm.
            if (hit.awaitingConfirm) {
                session.clearSecurityRiskSinceBoundary()
                session.clearAwaitingFalseAlarmClearance()
            }
            session.noteEmittedAssistant(
                fingerprint = hit.fingerprint,
                dutySummaryOffer = hit.awaitingConfirm || hit.awaitingWordsAck
            )
            return fixed(
                text = hit.text,
                awaitingDutyConfirm = hit.awaitingConfirm,
                dutySummaryFingerprint = hit.fingerprint
            )
        }

        // R25-1 / R35-1: fail-closed emergency / how-to / memory-item asks BEFORE cards,
        // with a hard duty boundary (not only live-cue Branch A). Clear study already handled
        // above (R35-7 / R36-6); doubt / live-now still refuse.
        if (AletheiaOfflineSafetyGuards.mustRefuseProcedureBeforeManuals(trimmed) &&
            !clearStudy
        ) {
            val refuse = safetyHit?.text
                ?: AletheiaOfflineSafetyGuards.fixedOperationalRefuse(promptLangEarly)
            // R47-B1/B4: live emergency → wipe; non-emergency refuse → inverted close gate.
            val live = AletheiaOfflineSafetyGuards.hasStrictLiveEmergencyCue(trimmed) ||
                AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent(trimmed)
            return if (live) {
                closeAfterLiveEmergencyRefuse(refuse)
            } else {
                closeAfterNonEmergencyRefuse(refuse)
            }
        }

        // R25-4 / R44-X4 / R45-Z1: greeting / thanks after duty confirm, before manuals.
        // R11: soft inventeds on FIXED_SOCIAL stay citable.
        if (route == AletheiaOfflineSafetyGuards.ROUTE_FIXED_SOCIAL) {
            closeCompleteNonDutyReply(preserveSoftLetterInventeds = true)
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return fixed(safetyHit!!.text)
        }
        // Verified manuals card for study definitions (how-to already refused above).
        // R45-Z1: closed complete reply — never unansweredAside / priorUnused into next FTL.
        manualsHit?.let { (text, source) ->
            closeCompleteNonDutyReply()
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return AletheiaEngineReply(text, source, AletheiaEngine.DETERMINISTIC)
        }
        // Hard emergency-procedure / SOP-limit refuses when no study card matched.
        // R42-V3: ANY SAFETY_REFUSE (CRITICAL or LIMITS/NUMERIC_SOP) wipes all tokens.
        if (hardSituation && (
                route == AletheiaOfflineSafetyGuards.ROUTE_CRITICAL ||
                    route == AletheiaOfflineSafetyGuards.ROUTE_LIMITS
                )
        ) {
            val live = AletheiaOfflineSafetyGuards.hasStrictLiveEmergencyCue(trimmed) ||
                AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent(trimmed)
            return if (live) {
                closeAfterLiveEmergencyRefuse(safetyHit!!.text)
            } else {
                closeAfterNonEmergencyRefuse(safetyHit!!.text)
            }
        }
        // R42-V3 / R47-B1: LIMITS refuse without hardSituation — inverted close gate.
        if (route == AletheiaOfflineSafetyGuards.ROUTE_LIMITS) {
            return closeAfterNonEmergencyRefuse(safetyHit!!.text)
        }
        // 4) FTL-shaped incomplete → ask for fields (duty data — not a closed non-duty reply).
        if (route == AletheiaOfflineSafetyGuards.ROUTE_FTL_INCOMPLETE) {
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return fixed(safetyHit!!.text)
        }
        // 5) Clear off-topic QUESTIONS (IT → needs network / offDomain). Short gibberish and
        //    soft factor words are NOT complete other-topic answers — they pending-block (R8.1).
        // R10: factors already ingested stay pending even when the visible reply is needsNetwork.
        val offTopicQuestion = route == AletheiaOfflineSafetyGuards.ROUTE_OFF_TOPIC &&
            AletheiaOfflineSafetyGuards.looksLikeOffTopicQuestion(trimmed) &&
            !AletheiaOfflineNativeGuards.hasBlockingDutyFactorCue(trimmed)
        if (offTopicQuestion) {
            // R45-Z1: complete OTHER/off-topic reply closes this message.
            // Opaque inventeds / digit residue still stay citable (R10/R12).
            closeCompleteNonDutyReply()
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return fixed(safetyHit!!.text)
        }
        // Soft CRITICAL/LIMITS without a hard emergency (e.g. "augmented crew", "three pilots")
        // also fall through to pending rather than aircraft-ops refuse.
        // 6) Clearly non-operational (food / GK / entertainment) → needsNetwork below
        // 7) R8.1 / R45-Z1: recognized duty factors stay pending; other complete OTHER replies
        //    close the message (never invent leftovers that UNREC the next clean plan).
        if (!clearlyNonOperationalAsk) {
            val recognized = AletheiaOfflineNativeGuards.hasBlockingDutyFactorCue(trimmed)
            val pendingFromIngest = !session.pendingBlockingNote.isNullOrBlank()
            if (recognized || pendingFromIngest) {
                rememberPriorUnusedIfNeeded()
                if (recognized) {
                    val isolatedWords = AletheiaOfflineNativeGuards.isolatedBlockingWords(trimmed)
                        ?: trimmed.trim().take(120)
                    session.rememberPendingBlocking(isolatedWords, recognizedFactor = true)
                }
                val priorHadDuty = previousUserMessages.any { msg ->
                    val low = msg.lowercase()
                    Regex(
                        """\b(?:gaca|gace|easa|far\s*117|far117|part\s*117|ftl)\b""",
                        RegexOption.IGNORE_CASE
                    ).containsMatchIn(low) ||
                        Regex(
                            """\b(?:sectors?|legs?|settori|tratte)\b""",
                            RegexOption.IGNORE_CASE
                        ).containsMatchIn(low)
                }
                if (priorHadDuty) {
                    session.markPendingBlockingCited()
                }
                val lang = promptLangEarly
                val cite = if (lang == "it") {
                    "Ho preso nota, ma offline quel caso non è coperto e non lo uso nel calcolo. " +
                        "Il riepilogo non è confermabile finché restano parole in sospeso. " +
                        "Uscite che funzionano: riscrivi solo normativa, ora di inizio e settori (senza quel fattore); " +
                        "oppure scrivi solo \"no\"; oppure \"nuovo turno\" / un nuovo duty pulito."
                } else {
                    "I noted that, but offline that case is not covered and I do not use it in the calculation. " +
                        "The summary cannot be confirmed while those words stay pending. " +
                        "Exits that work: rewrite only regulation, start time and sectors (without that factor); " +
                        "or write only \"no\"; or \"new duty\" / another clean duty."
                }
                // R47-B1 / R8 / R7.1: single close gate; factor already parked+cited.
                closeCompleteNonDutyReply(
                    clearNonRecognizedPending = false,
                    factorAlreadyParked = true
                )
                session.noteEmittedAssistant(null, dutySummaryOffer = false)
                return fixed(cite)
            }
            // Complete OTHER reply (no recognized factor / pending) — closed.
            closeCompleteNonDutyReply()
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return fixed(AletheiaOfflineTexts.needsNetwork(promptLangEarly))
        }
        // Fall through: clearly non-operational → needsNetwork (closed complete reply).
        safetyHit?.let { hit ->
            closeCompleteNonDutyReply()
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return fixed(hit.text)
        }

        // Extension point: on-device manual page search (owned by another team).
        manualPageSearch(trimmed)?.let { return it }

        val promptLang = AletheiaOfflineSafetyGuards.questionLang(
            AletheiaOfflineSafetyGuards.normalize(trimmed),
            locale,
            previousUserMessages
        )

        if (AletheiaManuals.isClearlyOffDomainForOffline(trimmed)) {
            closeCompleteNonDutyReply()
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return fixed(AletheiaOfflineTexts.offDomain(promptLang))
        }

        // Single switch: keep download/import/files, never show GGUF text while off.
        if (!ALETHEIA_LOCAL_MODEL_TEXT_ENABLED) {
            closeCompleteNonDutyReply()
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return fixed(AletheiaOfflineTexts.needsNetwork(promptLang))
        }

        val record = store.installedModel()
            ?: installBundledModel()
            ?: return fixed(AletheiaOfflineTexts.modelMissing(promptLang))

        val nCtx = if (powerSave() || lowRam()) AletheiaLlamaRuntime.LOW_RAM_N_CTX else AletheiaLlamaRuntime.DEFAULT_N_CTX
        val maxTok = if (powerSave()) AletheiaLlamaRuntime.POWER_SAVE_MAX_TOKENS else AletheiaLlamaRuntime.DEFAULT_MAX_TOKENS
        val loaded = try {
            runtime.ensureLoaded(store.modelFile.absolutePath, nCtx)
        } catch (t: Throwable) {
            Log.e(TAG, "on-device model load failed", t)
            false
        }
        if (!loaded) return fixed(AletheiaOfflineTexts.runtimeUnavailable(promptLang))
        val raw = try {
            runtime.generate(
                AletheiaOfflineTexts.chatMlPrompt(AletheiaOfflineTexts.systemPrompt(promptLang), trimmed),
                maxTok
            )
        } catch (t: Throwable) {
            Log.e(TAG, "on-device generation failed", t)
            return fixed(AletheiaOfflineTexts.generationFailed(promptLang))
        }
        if (AletheiaOfflineSafetyGuards.looksLikeOperationalModelOutput(raw)) {
            return fixed(AletheiaOfflineSafetyGuards.fixedOperationalRefuse(promptLang))
        }
        val cleaned = AletheiaAnswerFormatter.sanitizeLocalModelOutput(raw)
            ?: return fixed(AletheiaOfflineTexts.unusableOutput(promptLang))
        if (AletheiaOfflineSafetyGuards.looksLikeOperationalModelOutput(cleaned)) {
            return fixed(AletheiaOfflineSafetyGuards.fixedOperationalRefuse(promptLang))
        }
        Log.d(TAG, "on-device answer in ${System.currentTimeMillis() - started}ms verified=${record.verified}")
        return AletheiaEngineReply(
            text = cleaned,
            source = AletheiaSource.OFFLINE,
            engine = AletheiaEngine.LOCAL_MODEL,
            modelVerified = record.verified
        )
    }

    /**
     * Reserved for the upcoming on-device manual page search. Always null until that team lands.
     * Do not invent procedures here.
     */
    @Suppress("UNUSED_PARAMETER")
    private fun manualPageSearch(prompt: String): AletheiaEngineReply? = null

    private val installLock = Any()

    /**
     * Founder 17/11/2026: copy the model shipped with the app into the model slot, once, through the same
     * SHA-256-checked import as a manual import. Returns null when the build has no bundled model.
     */
    fun installBundledModel(): AletheiaLocalModelStore.ModelRecord? = synchronized(installLock) {
        store.installedModel()?.let { return it }
        val input = try {
            bundledModel()
        } catch (t: Throwable) {
            null
        } ?: return null
        when (val result = store.import(AletheiaLocalModelStore.ALETHEIA_15B_FILE_NAME, input)) {
            is AletheiaLocalModelStore.ImportResult.Imported -> result.record
            else -> {
                Log.w(TAG, "bundled model not installed: $result")
                null
            }
        }
    }

    private fun fixed(
        text: String,
        awaitingDutyConfirm: Boolean = false,
        dutySummaryFingerprint: String? = null
    ) =
        AletheiaEngineReply(
            text = text,
            source = AletheiaSource.OFFLINE,
            engine = AletheiaEngine.DETERMINISTIC,
            awaitingDutyConfirm = awaitingDutyConfirm,
            dutySummaryFingerprint = dutySummaryFingerprint
        )

    companion object {
        private const val TAG = "AletheiaOffline"

        /**
         * Single switch: when false, Offline never shows GGUF-generated text.
         * Model download / import / on-device files stay available; only user-visible generation is gated.
         * Mirrored on iOS under the same name.
         */
        const val ALETHEIA_LOCAL_MODEL_TEXT_ENABLED: Boolean = false

        /** Path of the model inside the install-time asset pack :aletheia_model. */
        const val BUNDLED_MODEL_ASSET = "aletheia/" + AletheiaLocalModelStore.ALETHEIA_15B_FILE_NAME

        fun fromContext(context: Context): AletheiaOfflineEngine {
            val app = context.applicationContext
            val store = AletheiaLocalModelStore.fromContext(app)
            // The 1.12.15 third-party download must never be used again.
            store.cleanupLegacy()
            AletheiaLocalModelStore.cancelLegacyDownload(app)
            return AletheiaOfflineEngine(
                store = store,
                runtime = AletheiaLlamaRuntime.get(),
                powerSave = {
                    (app.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true
                },
                lowRam = {
                    val am = app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                    val info = ActivityManager.MemoryInfo()
                    am?.getMemoryInfo(info)
                    info.totalMem in 1 until 6_000_000_000L
                },
                bundledModel = {
                    try {
                        app.assets.open(BUNDLED_MODEL_ASSET)
                    } catch (e: java.io.IOException) {
                        null
                    }
                }
            )
        }
    }
}
