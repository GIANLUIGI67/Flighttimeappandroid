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
        val promptLangEarly = try {
            AletheiaOfflineSafetyGuards.questionLang(
                AletheiaOfflineSafetyGuards.normalize(trimmed),
                locale,
                previousUserMessages
            )
        } catch (_: Throwable) {
            if (locale.lowercase().startsWith("it")) "it" else "en"
        }
        val rawReply = try {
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
            closeGate(session, trimmed, CloseGateMode.FAIL_CLOSED)
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            fixed(
                AletheiaOfflineSafetyGuards.fixedOperationalRefuse(promptLangEarly)
            )
        }
        // R52-S1: single choke — every offline exit passes through the safety net.
        applyOfflineSafetyNet(trimmed, rawReply, promptLangEarly, session)
    }

    /**
     * R54 founder safety net v2 (sole append site). Line depends on **reply type**, not
     * user words (except scheda/studio, which still require a closed SYSTEM name):
     * - UNREC / neutral / fallback / needs-network → always
     * - recognized scheda/studio → only when the message names a closed SYSTEM
     * - greetings / thanks / app-use / duty turn / full SAFETY_REFUSE → never
     * Never twice; fixed text only; no user echo.
     */
    internal fun applyOfflineSafetyNet(
        trimmed: String,
        reply: AletheiaEngineReply,
        lang: String,
        session: AletheiaDutySession
    ): AletheiaEngineReply {
        val refuse = AletheiaOfflineSafetyGuards.isFullSafetyRefuseText(reply.text)
        val calc = AletheiaOfflineNativeGuards.isCompleteDutyCalculation(reply.text)
        val dutyTurn = reply.awaitingDutyConfirm ||
            calc ||
            AletheiaOfflineNativeGuards.isDutySummary(reply.text)
        if (dutyTurn || refuse) return reply
        if (AletheiaOfflineSafetyGuards.replyHasSafetyNetLine(reply.text)) return reply
        if (AletheiaOfflineSafetyGuards.isRecognizedSocialOrAppUseReply(reply.text)) {
            return reply
        }
        val cardOrStudy = AletheiaOfflineSafetyGuards.isRecognizedCardOrStudyReply(
            reply.text,
            reply.source
        )
        if (cardOrStudy) {
            if (!AletheiaOfflineSafetyGuards.messageNamesAircraftSystem(trimmed)) {
                return reply
            }
        }
        // Unrecognized (UNREC / neutral / fallback / needs-network) OR card/study+SYSTEM.
        // Sole append site; once. Point B order: (1) line (2) fixed body (3) clean phrase.
        val line = AletheiaOfflineSafetyGuards.fixedSafetyNetLine(lang)
        val body = reply.text.trim()
        return if (AletheiaOfflineNativeGuards.replyHasPartiNonCapiteV2Body(body)) {
            reply.copy(text = line + "\n\n" + body)
        } else {
            reply.copy(text = body.trimEnd() + "\n\n" + line)
        }
    }


    /** R48-C1 / R49-E1: every wipe/close goes through [AletheiaDutyCloseGate] only. */
    private enum class CloseGateMode {
        NORMAL,
        APP_OR_CARD,
        SOCIAL_SOFT,
        FACTOR_PARKED,
        LIVE_EMERGENCY,
        UNCERTAIN,
        HOLDOVER,
        FALSE_ALARM,
        FAIL_CLOSED
    }

    /**
     * R49-E1 facade → [AletheiaDutyCloseGate] (sole wipe/close in production).
     * @return optional refuse suffix (restate notice) for live emergency.
     */
    private fun closeGate(
        session: AletheiaDutySession,
        trimmed: String,
        mode: CloseGateMode,
        clearNonRecognizedPending: Boolean = true,
        rememberPriorUnused: (() -> Unit)? = null
    ): String? {
        val gateMode = when (mode) {
            CloseGateMode.NORMAL -> AletheiaDutyCloseGate.Mode.NORMAL
            CloseGateMode.APP_OR_CARD -> AletheiaDutyCloseGate.Mode.APP_OR_CARD
            CloseGateMode.SOCIAL_SOFT -> AletheiaDutyCloseGate.Mode.SOCIAL_SOFT
            CloseGateMode.FACTOR_PARKED -> AletheiaDutyCloseGate.Mode.FACTOR_PARKED
            CloseGateMode.LIVE_EMERGENCY -> AletheiaDutyCloseGate.Mode.LIVE_EMERGENCY
            CloseGateMode.UNCERTAIN -> AletheiaDutyCloseGate.Mode.UNCERTAIN
            CloseGateMode.HOLDOVER -> AletheiaDutyCloseGate.Mode.HOLDOVER
            CloseGateMode.FALSE_ALARM -> AletheiaDutyCloseGate.Mode.FALSE_ALARM
            CloseGateMode.FAIL_CLOSED -> AletheiaDutyCloseGate.Mode.FAIL_CLOSED
        }
        return AletheiaDutyCloseGate.apply(
            session = session,
            trimmed = trimmed,
            mode = gateMode,
            clearNonRecognizedPending = clearNonRecognizedPending,
            rememberPriorUnused = rememberPriorUnused
        )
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
            // R48-C1: live/mix refuse wipe only via closeGate.
            closeGate(session, trimmed, CloseGateMode.LIVE_EMERGENCY)
            if (!wipeUnusedAndPending && aside.isNotBlank()) {
                session.rememberUnansweredAside(aside)
            }
            if (rememberUnusedAfterBoundary &&
                AletheiaOfflineNativeGuards.shouldRememberPriorUnused(trimmed)
            ) {
                session.rememberPriorUnusedMessage(trimmed)
            }
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            val notice = if (promptLangEarly == "it") {
                "\n\nPer un nuovo calcolo ridici il piano per intero (normativa, ora di inizio, settori)."
            } else {
                "\n\nFor a new calculation, restate the full plan (regulation, start time, sectors)."
            }
            return fixed(AletheiaOfflineSafetyGuards.fixedOperationalRefuse(promptLangEarly) + notice)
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
            closeGate(session, trimmed, CloseGateMode.FALSE_ALARM)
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
        // R50-F1/F2: SAFETY_REFUSE+checklist only for recognized live anomalies /
        // strict live cues / FTL+emergency mixes — not for broad near-critical weather.
        val liveEmergencyRefuse =
            !clearStudy &&
                (
                    AletheiaOfflineSafetyGuards.isRecognizedLiveAnomaly(trimmed) ||
                        AletheiaOfflineSafetyGuards.hasStrictLiveEmergencyCue(trimmed)
                    )
        if (blocksCriticalOverFtl || liveEmergencyRefuse) {
            val aside = if (blocksCriticalOverFtl) {
                AletheiaOfflineNativeGuards.mixedAsideResidue(trimmed)
            } else {
                trimmed
            }
            // Emergency: wipe unused+pending. Soft leftover / whole prior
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
        // R48: live how-to / procedure refuses (mustRefuse) beat uncertain clarification.
        if (!clearStudy &&
            !AletheiaOfflineSafetyGuards.mustRefuseProcedureBeforeManuals(trimmed) &&
            (
                AletheiaOfflineSafetyGuards.hasUncertainCriticalSignal(trimmed) ||
                    AletheiaOfflineSafetyGuards.hasUnclassifiedAviationRiskCue(trimmed)
                )
        ) {
            closeGate(session, trimmed, CloseGateMode.UNCERTAIN)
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

        /** R48-C1: nested facade → class [closeGate] (sole wipe/close). */
        fun closeCompleteNonDutyReply(
            preserveSoftLetterInventeds: Boolean = false,
            parkAppLetterInventeds: Boolean = false,
            clearNonRecognizedPending: Boolean = true,
            afterIntentionalFullWipe: Boolean = false,
            factorAlreadyParked: Boolean = false,
            appOrCardComplete: Boolean = false
        ) {
            val mode = when {
                afterIntentionalFullWipe -> CloseGateMode.HOLDOVER
                factorAlreadyParked -> CloseGateMode.FACTOR_PARKED
                appOrCardComplete || parkAppLetterInventeds -> CloseGateMode.APP_OR_CARD
                preserveSoftLetterInventeds -> CloseGateMode.SOCIAL_SOFT
                else -> CloseGateMode.NORMAL
            }
            closeGate(
                session = session,
                trimmed = trimmed,
                mode = mode,
                clearNonRecognizedPending = clearNonRecognizedPending,
                rememberPriorUnused = { rememberPriorUnusedIfNeeded() }
            )
        }

        fun closeAfterLiveEmergencyRefuse(refuseText: String): AletheiaEngineReply {
            closeGate(session, trimmed, CloseGateMode.LIVE_EMERGENCY)
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            val notice = if (promptLangEarly == "it") {
                "\n\nPer un nuovo calcolo ridici il piano per intero (normativa, ora di inizio, settori)."
            } else {
                "\n\nFor a new calculation, restate the full plan (regulation, start time, sectors)."
            }
            return fixed(refuseText + notice)
        }

        fun closeAfterNonEmergencyRefuse(refuseText: String): AletheiaEngineReply {
            // R50-F4: non-duty complete refuse closes APP_OR_CARD (keeps duty anchors).
            closeCompleteNonDutyReply(appOrCardComplete = true)
            session.markAwaitingFalseAlarmClearance()
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return fixed(refuseText)
        }

        /**
         * R53/R54: invented / SYSTEM-typo unknowns → UNREC_FIXED (never card/calc).
         * Everyday APP/help and recognized study leftovers stay on FIXED_APP / manuals.
         * R54-v2: do not UNREC on every open-class token under a theory shape («how does
         * offline mode work?», «domanda di studio: vento al traverso»).
         */
        fun unrecIfOpenClass(): AletheiaEngineReply? {
            val invented = AletheiaOfflineNativeGuards.inventedUnknownTokens(trimmed)
            if (invented.isEmpty()) return null
            AletheiaDutyCloseGate.apply(
                session = session,
                trimmed = trimmed,
                mode = AletheiaDutyCloseGate.Mode.UNREC_FIXED
            )
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return fixed(
                AletheiaOfflineNativeGuards.fixedUnrecognizedWordsReply(
                    promptLangEarly,
                    invented,
                    AletheiaOfflineNativeGuards.structuredDutyFieldsCite(
                        trimmed,
                        promptLangEarly
                    ),
                    AletheiaOfflineNativeGuards.structuredRecognizedFactorCite(
                        trimmed,
                        promptLangEarly
                    )
                )
            )
        }

        fun closeNeutralOrCard(text: String): AletheiaEngineReply {
            unrecIfOpenClass()?.let { return it }
            closeCompleteNonDutyReply(appOrCardComplete = true)
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return fixed(text)
        }

        // R36-6 / R41-R4: clear study emergency ask. Verified memory-item / limit cards may
        // still open; emergency how-tos («cosa fare in caso di fumo…») always get the
        // manuals deferral with the mandatory live-checklist line — never a limits card.
        // R59 Point B: a surface-complete duty plan + unknown words must NOT divert to
        // study — NativeGuards owns PARTI v2 (exact B + line + clean phrase).
        if (clearStudy &&
            !AletheiaOfflineNativeGuards.lastRawIsSurfaceCompleteDutyPlan(trimmed)
        ) {
            unrecIfOpenClass()?.let { return it }
            val emergencyHowtoDeferral =
                AletheiaOfflineSafetyGuards.isEmergencyStudyHowtoDeferral(trimmed)
            if (!emergencyHowtoDeferral) {
                manualsHit?.let { (text, source) ->
                    // R48-C2: scheda completa closes unless duty anchors remain.
                    closeCompleteNonDutyReply(appOrCardComplete = true)
                    session.noteEmittedAssistant(null, dutySummaryOffer = false)
                    return AletheiaEngineReply(text, source, AletheiaEngine.DETERMINISTIC)
                }
            }
            // R45-Z1 / Z4 / R50-F2/F4: study deferral closes APP_OR_CARD; no checklist line.
            closeCompleteNonDutyReply(appOrCardComplete = true)
            if (afterSecurityRefuseBoundary()) {
                closeGate(session, trimmed, CloseGateMode.HOLDOVER)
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
            // R10 / R59: app-help mixed with a strong duty factor must park the factor
            // (fall through) — never APP_OR_CARD-wipe pending before the next plan.
            if (!AletheiaOfflineNativeGuards.hasStrongUncoveredFactorCue(trimmed)) {
                unrecIfOpenClass()?.let { return it }
                // R48-C2: complete APP_USE closes unless duty clock/sectors/regulation/factor.
                closeCompleteNonDutyReply(appOrCardComplete = true)
                session.noteEmittedAssistant(null, dutySummaryOffer = false)
                return fixed(safetyHit!!.text)
            }
        }
        if (route == AletheiaOfflineSafetyGuards.ROUTE_HOLDOVER && !pureConfirm && !pureReject) {
            // R43-W4 / R10-S1 / R48-C1: holdover wipe only via closeGate.
            closeCompleteNonDutyReply(afterIntentionalFullWipe = true)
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
                closeGate(session, trimmed, CloseGateMode.UNCERTAIN)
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
            // R51-G1: SAFETY_REFUSE only for recognized live anomaly; otherwise neutral miss
            // (never SAFETY_REFUSE / checklist without SISTEMA×ANOMALIA or standalone set).
            val live = AletheiaOfflineSafetyGuards.isRecognizedLiveAnomaly(trimmed)
            if (live) {
                return closeAfterLiveEmergencyRefuse(
                    AletheiaOfflineSafetyGuards.fixedOperationalRefuse(promptLangEarly)
                )
            }
            return closeNeutralOrCard(
                when {
                    route == AletheiaOfflineSafetyGuards.ROUTE_NEUTRAL_OFFLINE ||
                        route == AletheiaOfflineSafetyGuards.ROUTE_LIMITS ->
                        safetyHit?.text
                            ?: AletheiaOfflineSafetyGuards.fixedNeutralOfflineMissing(promptLangEarly)
                    else ->
                        AletheiaOfflineSafetyGuards.fixedNeutralOfflineMissing(promptLangEarly)
                }
            )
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
        // R10: strong duty factor in the same turn must park (fall through), not wipe.
        manualsHit?.let { (text, source) ->
            if (!AletheiaOfflineNativeGuards.hasStrongUncoveredFactorCue(trimmed)) {
                unrecIfOpenClass()?.let { return it }
                // R48-C2: scheda completa closes unless duty anchors remain.
                closeCompleteNonDutyReply(appOrCardComplete = true)
                session.noteEmittedAssistant(null, dutySummaryOffer = false)
                return AletheiaEngineReply(text, source, AletheiaEngine.DETERMINISTIC)
            }
        }
        // Hard emergency-procedure refuses when no study card matched.
        // R51-G1/G2: live anomaly → SAFETY_REFUSE+wipe; else neutral (never SAFETY_REFUSE
        // without anomaly; never FACTOR_PARK for non-duty closed replies).
        if (hardSituation && route == AletheiaOfflineSafetyGuards.ROUTE_CRITICAL) {
            val live = AletheiaOfflineSafetyGuards.isRecognizedLiveAnomaly(trimmed)
            return if (live) {
                closeAfterLiveEmergencyRefuse(
                    AletheiaOfflineSafetyGuards.fixedOperationalRefuse(promptLangEarly)
                )
            } else {
                closeNeutralOrCard(
                    AletheiaOfflineSafetyGuards.fixedNeutralOfflineMissing(promptLangEarly)
                )
            }
        }
        // R50-F2/F4: LIMITS / NEUTRAL_OFFLINE → neutral miss + APP_OR_CARD close.
        // R10 / R9: a strong duty factor in the same message must park (fall through).
        if ((route == AletheiaOfflineSafetyGuards.ROUTE_LIMITS ||
                route == AletheiaOfflineSafetyGuards.ROUTE_NEUTRAL_OFFLINE) &&
            !AletheiaOfflineNativeGuards.hasStrongUncoveredFactorCue(trimmed)
        ) {
            return closeNeutralOrCard(
                safetyHit?.text
                    ?: AletheiaOfflineSafetyGuards.fixedNeutralOfflineMissing(promptLangEarly)
            )
        }
        // 4) FTL-shaped incomplete → ask for fields (duty data — not a closed non-duty reply).
        // R49-E2: mark incomplete offered so a later complete plan declares replacement.
        if (route == AletheiaOfflineSafetyGuards.ROUTE_FTL_INCOMPLETE) {
            session.noteIncompleteDutyOffered()
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return fixed(safetyHit!!.text)
        }
        // 5) Clear off-topic QUESTIONS (IT → needs network / offDomain). Short gibberish and
        //    soft factor words are NOT complete other-topic answers — they pending-block (R8.1).
        // R10: factors already ingested stay pending even when the visible reply is needsNetwork.
        val offTopicQuestion = route == AletheiaOfflineSafetyGuards.ROUTE_OFF_TOPIC &&
            AletheiaOfflineSafetyGuards.looksLikeOffTopicQuestion(trimmed) &&
            !AletheiaOfflineNativeGuards.hasBlockingDutyFactorCue(trimmed) &&
            !AletheiaOfflineNativeGuards.hasStrongUncoveredFactorCue(trimmed)
        if (offTopicQuestion) {
            // R45-Z1 / R50-F4: complete OTHER/off-topic reply closes APP_OR_CARD.
            return closeNeutralOrCard(safetyHit!!.text)
        }
        // Soft CRITICAL without a hard emergency (e.g. "augmented crew", "three pilots")
        // also fall through to pending rather than aircraft-ops refuse.
        // 6) Clearly non-operational (food / GK / entertainment) → needsNetwork below,
        //    EXCEPT when a recognized duty factor is present (R10): park the factor.
        // 7) R8.1 / R45-Z1 / R50-F1/F3: emergency before factor; unknown → UNREC_FIXED.
        // Strong FTL uncovered-factor cues (back-of-clock / reperibile / standby / …)
        // force the park path even on a clearly-non-op mix (R10 food + factor). Soft prose
        // tokens alone («crew», «rest», «planned») must not divert definition asks.
        val recognizedFactorEarly =
            AletheiaOfflineNativeGuards.hasStrongUncoveredFactorCue(trimmed)
        if (!clearlyNonOperationalAsk || recognizedFactorEarly) {
            // R51-G1/G2: only recognized live anomaly → SAFETY_REFUSE (never hasStrict alone:
            // bare procedure names without SISTEMA×ANOMALIA / standalone set stay neutral).
            if (AletheiaOfflineSafetyGuards.isRecognizedLiveAnomaly(trimmed)) {
                val refuse = safetyHit?.text
                    ?: AletheiaOfflineSafetyGuards.fixedOperationalRefuse(promptLangEarly)
                return closeAfterLiveEmergencyRefuse(refuse)
            }
            // R44-X1 / R50: distress help/aiuto with duty content → refuse/clarify, never UNREC/calc.
            if (AletheiaOfflineSafetyGuards.hasDistressHelpToken(trimmed)) {
                closeGate(session, trimmed, CloseGateMode.UNCERTAIN)
                session.noteEmittedAssistant(null, dutySummaryOffer = false)
                return fixed(
                    AletheiaOfflineSafetyGuards.fixedUncertainProblemClarification(promptLangEarly)
                )
            }
            val recognized = AletheiaOfflineNativeGuards.hasBlockingDutyFactorCue(trimmed)
            val pendingFromIngest = !session.pendingBlockingNote.isNullOrBlank()
            // R50-F3 / R53-S2: invented unknowns (alone or with factor) → UNREC_FIXED.
            // Everyday leftovers («procedure», «offline», restaurant) fall through to
            // factor/neutral — never UNREC-wipe a recognized R10 factor park.
            val invented = AletheiaOfflineNativeGuards.inventedUnknownTokens(trimmed)
            if (invented.isNotEmpty()) {
                AletheiaDutyCloseGate.apply(
                    session = session,
                    trimmed = trimmed,
                    mode = AletheiaDutyCloseGate.Mode.UNREC_FIXED
                )
                session.noteEmittedAssistant(null, dutySummaryOffer = false)
                return fixed(
                    AletheiaOfflineNativeGuards.fixedUnrecognizedWordsReply(
                        promptLangEarly,
                        invented,
                        AletheiaOfflineNativeGuards.structuredDutyFieldsCite(
                            trimmed,
                            promptLangEarly
                        ),
                        AletheiaOfflineNativeGuards.structuredRecognizedFactorCite(
                            trimmed,
                            promptLangEarly
                        )
                    )
                )
            }
            if (recognized || pendingFromIngest) {
                // R55 / R56-G: scheda/studio/teoria or topic-only factor (no duty anchors)
                // closes as card/neutral — never parks a hanging theme on the next plan.
                if (AletheiaOfflineNativeGuards.isStudyOrCardTopicAsk(trimmed) ||
                    AletheiaOfflineNativeGuards.isFactorTopicOnlyClosedAsk(trimmed)
                ) {
                    return closeNeutralOrCard(
                        AletheiaOfflineSafetyGuards.fixedNeutralOfflineMissing(promptLangEarly)
                    )
                }
                // R53-S1: standalone SYSTEM / autonomous names (uccelli, medico, …) without a
                // duty uncovered factor must not take the factor-park cite (its «riepilogo
                // confermabile» wording fights the safety-net emergencyPass). Neutral+net.
                if (!recognized &&
                    AletheiaOfflineSafetyGuards.messageNamesAircraftSystem(trimmed) &&
                    !AletheiaOfflineNativeGuards.hasBlockingDutyFactorCue(trimmed)
                ) {
                    return closeNeutralOrCard(
                        AletheiaOfflineSafetyGuards.fixedNeutralOfflineMissing(promptLangEarly)
                    )
                }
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
                // R50-F4: FACTOR_PARKED only when the message truly had a duty factor.
                closeCompleteNonDutyReply(
                    clearNonRecognizedPending = false,
                    factorAlreadyParked = true
                )
                session.noteEmittedAssistant(null, dutySummaryOffer = false)
                return fixed(cite)
            }
            // R49-E6 / R50-F4: uncovered fallback always closes APP_OR_CARD.
            return closeNeutralOrCard(AletheiaOfflineTexts.needsNetwork(promptLangEarly))
        }
        // Fall through: clearly non-operational → needsNetwork (closed complete reply).
        // R50-F4: APP/scheda-style unanswered asks close APP_OR_CARD.
        safetyHit?.let { hit ->
            return closeNeutralOrCard(hit.text)
        }

        // Extension point: on-device manual page search (owned by another team).
        manualPageSearch(trimmed)?.let { return it }

        val promptLang = AletheiaOfflineSafetyGuards.questionLang(
            AletheiaOfflineSafetyGuards.normalize(trimmed),
            locale,
            previousUserMessages
        )

        if (AletheiaManuals.isClearlyOffDomainForOffline(trimmed)) {
            return closeNeutralOrCard(AletheiaOfflineTexts.offDomain(promptLang))
        }

        // Single switch: keep download/import/files, never show GGUF text while off.
        // R50-F4: uncovered asks close APP_OR_CARD.
        if (!ALETHEIA_LOCAL_MODEL_TEXT_ENABLED) {
            return closeNeutralOrCard(AletheiaOfflineTexts.needsNetwork(promptLang))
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
