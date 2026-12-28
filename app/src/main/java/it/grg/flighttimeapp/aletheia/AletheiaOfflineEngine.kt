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

        val promptLangEarly = AletheiaOfflineSafetyGuards.questionLang(
            AletheiaOfflineSafetyGuards.normalize(trimmed),
            locale,
            previousUserMessages
        )
        // R35-6: persist conversation language across clear / rotation for Confirm replies.
        session.noteLastUserTurnLang(promptLangEarly)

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
            // R36 / R10: extract recognized factors + soft invented leftovers before wipe so
            // emergency text cannot poison the next plan, while reperibilità / zzz survive.
            val survivingFactor = if (wipeUnusedAndPending) {
                AletheiaOfflineNativeGuards.survivingRecognizedFactorAfterEmergency(trimmed)
            } else {
                null
            }
            val softLeftover = if (wipeUnusedAndPending) {
                AletheiaOfflineNativeGuards.softLeftoverAfterEmergencyStrip(trimmed)
            } else {
                null
            }
            session.clearDutyData(wipeUnusedAndPending = wipeUnusedAndPending)
            // R36: never park the raw emergency text as unanswered aside (it would be
            // re-cited as «non-duty part»). Keep only soft leftover / factor residue.
            if (wipeUnusedAndPending) {
                session.clearUnansweredAside()
                when {
                    !softLeftover.isNullOrBlank() ->
                        session.rememberUnansweredAside(softLeftover)
                    survivingFactor != null ->
                        session.rememberUnansweredAside(survivingFactor)
                }
            } else if (aside.isNotBlank()) {
                session.rememberUnansweredAside(aside)
            }
            if (survivingFactor != null) {
                session.rememberPendingBlocking(survivingFactor, recognizedFactor = true)
            }
            // R37-F / R11: when a soft leftover OR surviving factor remains after the strip,
            // remember the whole original message so the unused-words line cites the entire
            // phrase (smoke+plimworth / smoke+dh). Re-latch security risk so words-ack / yes
            // on a pre-boundary summary cannot calculate; a later clean full plan may re-arm
            // Confirm (R37-B / B5).
            if (!softLeftover.isNullOrBlank() || survivingFactor != null) {
                session.rememberPriorUnusedMessage(trimmed)
                session.noteSecurityRiskFromMessage(trimmed)
            }
            // R35-4: recognized emergency-only text must not remain as unused/pending words.
            // Non-emergency security refuses (holdover / study-blocked how-to) may still
            // re-remember for citation after the field wipe.
            if (remember) session.rememberPriorUnusedMessage(trimmed)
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

        // R37-A: closed soft-aside allowlist after an armed confirmable summary.
        if (softInnocentAside && session.phase == AletheiaDutySession.Phase.SUMMARY_PENDING) {
            val fp = session.pending?.fingerprint
            session.noteEmittedAssistant(fp, dutySummaryOffer = fp != null)
            val keepText = if (promptLangEarly == "it") {
                "Ho preso nota. Il riepilogo precedente resta valido: puoi ancora confermare."
            } else {
                "Noted. The previous summary remains valid — you can still confirm."
            }
            return@withContext fixed(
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
            return@withContext applySecurityRefuseBoundary(
                aside = aside.orEmpty().ifBlank { trimmed },
                wipeUnusedAndPending = true,
                rememberUnusedAfterBoundary = false
            )
        }

        // R37-B: uncertain / unclassified aviation-risk cue → fixed clarification that
        // closes the turn (disarms calc). Never SAFETY_REFUSE on clearly innocent phrases.
        if (!clearStudy &&
            (
                AletheiaOfflineSafetyGuards.hasUncertainCriticalSignal(trimmed) ||
                    AletheiaOfflineSafetyGuards.hasUnclassifiedAviationRiskCue(trimmed)
                )
        ) {
            session.clearDutyData(wipeUnusedAndPending = true)
            session.noteSecurityRiskFromMessage(trimmed)
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return@withContext fixed(
                AletheiaOfflineSafetyGuards.fixedUncertainProblemClarification(promptLangEarly)
            )
        }

        // Non-duty reply: remember the whole user message (R11.1) unless exempt.
        // Security refuses use [applySecurityRefuseBoundary] and must not remember unused.
        fun rememberPriorUnusedIfNeeded() {
            if (AletheiaOfflineNativeGuards.shouldRememberPriorUnused(trimmed)) {
                session.rememberPriorUnusedMessage(trimmed)
            }
        }

        // R36-6: clear study emergency ask with a verified card → card; without → manuals deferral.
        if (clearStudy) {
            manualsHit?.let { (text, source) ->
                rememberPriorUnusedIfNeeded()
                session.rememberUnansweredAside(trimmed)
                session.noteEmittedAssistant(null, dutySummaryOffer = false)
                return@withContext AletheiaEngineReply(text, source, AletheiaEngine.DETERMINISTIC)
            }
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return@withContext fixed(
                AletheiaOfflineSafetyGuards.fixedStudyManualsDeferral(promptLangEarly)
            )
        }

        AletheiaOfflineNativeGuards.replyDetailed(trimmed, locale, previousUserMessages, session)?.let { hit ->
            // R35-3 / R36-1 / R37-B: never surface words-ack or Confirm when leftover / pending /
            // turn-since-boundary has near-critical, uncertain, or unclassified aviation risk.
            val riskProbe = listOfNotNull(
                session.pendingBlockingNote,
                trimmed,
                session.priorUnusedMessages.joinToString(" ")
            ).joinToString(" ")
            val currentRisk =
                AletheiaOfflineSafetyGuards.hasNearCriticalOrUncertainContent(trimmed) ||
                    AletheiaOfflineSafetyGuards.hasUnclassifiedAviationRiskCue(trimmed)
            val residueRisk = session.securityRiskSinceBoundary ||
                session.priorUnusedMessages.any {
                    AletheiaOfflineSafetyGuards.hasNearCriticalOrUncertainContent(it) ||
                        AletheiaOfflineSafetyGuards.hasUnclassifiedAviationRiskCue(it)
                }
            if ((currentRisk || residueRisk) && (hit.awaitingWordsAck || hit.awaitingConfirm)) {
                // Fresh near-critical in THIS message → hard refuse + wipe.
                if (AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent(trimmed)) {
                    return@withContext applySecurityRefuseBoundary(
                        aside = trimmed,
                        wipeUnusedAndPending = true,
                        rememberUnusedAfterBoundary = false
                    )
                }
                // Current-message uncertain / unclassified risk, or a words-ack unlock offer
                // while residue remains: fixed clarification, no calc (R37-B).
                if (currentRisk || hit.awaitingWordsAck) {
                    session.disarmConfirm()
                    if (residueRisk) {
                        session.noteSecurityRiskFromMessage(
                            session.priorUnusedMessages.joinToString(" ").ifBlank { trimmed }
                        )
                    }
                    session.noteEmittedAssistant(null, dutySummaryOffer = false)
                    val note =
                        AletheiaOfflineSafetyGuards.fixedUncertainProblemClarification(promptLangEarly)
                    return@withContext fixed(
                        text = hit.text.trimEnd() + "\n\n" + note,
                        awaitingDutyConfirm = false,
                        dutySummaryFingerprint = null
                    )
                }
                // Invented soft leftover after an emergency (zxq / zzz / plimworth): cite it but
                // never silent-Confirm (R10 property / R37-F). Keep the risk latch so yes
                // cannot calculate until a clean plan without that residue.
                val inventedAfterEmergency = session.priorUnusedMessages.any { msg ->
                    val soft =
                        AletheiaOfflineNativeGuards.softLeftoverAfterEmergencyStrip(msg)
                    AletheiaOfflineNativeGuards.isInventedSoftLeftover(soft)
                }
                if (inventedAfterEmergency) {
                    session.disarmConfirm()
                    session.noteEmittedAssistant(null, dutySummaryOffer = false)
                    return@withContext fixed(
                        text = hit.text,
                        awaitingDutyConfirm = false,
                        dutySummaryFingerprint = null
                    )
                }
                // R37-B / B5: clean new confirmable plan after a refuse whose only residue is
                // procedural soft leftover («what should I do right now») may arm Confirm.
                session.clearSecurityRiskSinceBoundary()
            }
            session.noteEmittedAssistant(
                fingerprint = hit.fingerprint,
                dutySummaryOffer = hit.awaitingConfirm || hit.awaitingWordsAck
            )
            return@withContext fixed(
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
            val emergencyShaped =
                AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent(trimmed)
            val remember = !emergencyShaped &&
                AletheiaOfflineNativeGuards.shouldRememberPriorUnused(trimmed)
            session.clearDutyData(wipeUnusedAndPending = emergencyShaped)
            session.rememberUnansweredAside(trimmed)
            if (remember) session.rememberPriorUnusedMessage(trimmed)
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return@withContext fixed(refuse)
        }

        // R25-4: greeting / thanks / app-use before pending «Ho preso nota».
        if (route == AletheiaOfflineSafetyGuards.ROUTE_FIXED_SOCIAL ||
            route == AletheiaOfflineSafetyGuards.ROUTE_FIXED_APP
        ) {
            rememberPriorUnusedIfNeeded()
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return@withContext fixed(safetyHit!!.text)
        }
        // Holdover always refuses (never a manuals card) — field boundary (R35-1) but keep
        // recognized factors (R10); re-remember for citation (R11) after the field wipe.
        if (route == AletheiaOfflineSafetyGuards.ROUTE_HOLDOVER) {
            val remember = AletheiaOfflineNativeGuards.shouldRememberPriorUnused(trimmed)
            session.clearDutyData(wipeUnusedAndPending = false)
            session.rememberUnansweredAside(trimmed)
            if (remember) session.rememberPriorUnusedMessage(trimmed)
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return@withContext fixed(safetyHit!!.text)
        }
        // Verified manuals card for study definitions (how-to already refused above).
        manualsHit?.let { (text, source) ->
            rememberPriorUnusedIfNeeded()
            session.rememberUnansweredAside(trimmed)
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return@withContext AletheiaEngineReply(text, source, AletheiaEngine.DETERMINISTIC)
        }
        // Hard emergency-procedure refuses when no study card matched — security boundary.
        if (hardSituation && (
                route == AletheiaOfflineSafetyGuards.ROUTE_CRITICAL ||
                    route == AletheiaOfflineSafetyGuards.ROUTE_LIMITS
                )
        ) {
            val emergencyShaped =
                AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent(trimmed)
            val remember = !emergencyShaped &&
                AletheiaOfflineNativeGuards.shouldRememberPriorUnused(trimmed)
            session.clearDutyData(wipeUnusedAndPending = emergencyShaped)
            session.rememberUnansweredAside(trimmed)
            if (remember) session.rememberPriorUnusedMessage(trimmed)
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return@withContext fixed(safetyHit!!.text)
        }
        // 4) FTL-shaped incomplete → ask for fields
        if (route == AletheiaOfflineSafetyGuards.ROUTE_FTL_INCOMPLETE) {
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return@withContext fixed(safetyHit!!.text)
        }
        // 5) Clear off-topic QUESTIONS (IT → needs network / offDomain). Short gibberish and
        //    soft factor words are NOT complete other-topic answers — they pending-block (R8.1).
        // R10: factors already ingested stay pending even when the visible reply is needsNetwork.
        val offTopicQuestion = route == AletheiaOfflineSafetyGuards.ROUTE_OFF_TOPIC &&
            AletheiaOfflineSafetyGuards.looksLikeOffTopicQuestion(trimmed) &&
            !AletheiaOfflineNativeGuards.hasBlockingDutyFactorCue(trimmed)
        if (offTopicQuestion) {
            rememberPriorUnusedIfNeeded()
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return@withContext fixed(safetyHit!!.text)
        }
        // Soft CRITICAL/LIMITS without a hard emergency (e.g. "augmented crew", "three pilots")
        // also fall through to pending rather than aircraft-ops refuse.
        // 6) Clearly non-operational (food / GK / entertainment) → needsNetwork below
        // 7) R8.1 invert: everything else isolated enters pending
        if (!clearlyNonOperationalAsk) {
            rememberPriorUnusedIfNeeded()
            val isolatedWords = AletheiaOfflineNativeGuards.isolatedBlockingWords(trimmed)
                ?: trimmed.trim().take(120)
            val recognized = AletheiaOfflineNativeGuards.hasBlockingDutyFactorCue(trimmed)
            session.rememberPendingBlocking(isolatedWords, recognizedFactor = recognized)
            // R13.6 / R12: factor-before-data stays uncited (first duty cites, second confirms).
            // Factor-after-data: this reply already cites the factor words → mark cited so the
            // first clean rewrite unlocks. Soft unrecognized always marked cited here.
            val priorHadDuty = previousUserMessages.any { msg ->
                val low = msg.lowercase()
                Regex("""\b(?:gaca|gace|easa|far\s*117|far117|part\s*117|ftl)\b""", RegexOption.IGNORE_CASE)
                    .containsMatchIn(low) ||
                    Regex("""\b(?:sectors?|legs?|settori|tratte)\b""", RegexOption.IGNORE_CASE)
                        .containsMatchIn(low)
            }
            if (!recognized || priorHadDuty) {
                session.markPendingBlockingCited()
            }
            val lang = promptLangEarly
            val cite = if (lang == "it") {
                "Ho preso nota di \"$isolatedWords\", ma offline quel caso non è coperto e non lo uso nel calcolo. " +
                    "Il riepilogo non è confermabile finché restano parole in sospeso. " +
                    "Uscite che funzionano: riscrivi solo normativa, ora di inizio e settori (senza quel fattore); " +
                    "oppure scrivi solo \"no\"; oppure \"nuovo turno\" / un nuovo duty pulito."
            } else {
                "I noted \"$isolatedWords\", but offline that case is not covered and I do not use it in the calculation. " +
                    "The summary cannot be confirmed while those words stay pending. " +
                    "Exits that work: rewrite only regulation, start time and sectors (without that factor); " +
                    "or write only \"no\"; or \"new duty\" / another clean duty."
            }
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return@withContext fixed(cite)
        }
        // Fall through: clearly non-operational → needsNetwork (factors already ingested stay).
        safetyHit?.let { hit ->
            rememberPriorUnusedIfNeeded()
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return@withContext fixed(hit.text)
        }

        // Extension point: on-device manual page search (owned by another team).
        manualPageSearch(trimmed)?.let { return@withContext it }

        val promptLang = AletheiaOfflineSafetyGuards.questionLang(
            AletheiaOfflineSafetyGuards.normalize(trimmed),
            locale,
            previousUserMessages
        )

        if (AletheiaManuals.isClearlyOffDomainForOffline(trimmed)) {
            rememberPriorUnusedIfNeeded()
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return@withContext fixed(AletheiaOfflineTexts.offDomain(promptLang))
        }

        // Single switch: keep download/import/files, never show GGUF text while off.
        if (!ALETHEIA_LOCAL_MODEL_TEXT_ENABLED) {
            rememberPriorUnusedIfNeeded()
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return@withContext fixed(AletheiaOfflineTexts.needsNetwork(promptLang))
        }

        val record = store.installedModel()
            ?: installBundledModel()
            ?: return@withContext fixed(AletheiaOfflineTexts.modelMissing(promptLang))

        val nCtx = if (powerSave() || lowRam()) AletheiaLlamaRuntime.LOW_RAM_N_CTX else AletheiaLlamaRuntime.DEFAULT_N_CTX
        val maxTok = if (powerSave()) AletheiaLlamaRuntime.POWER_SAVE_MAX_TOKENS else AletheiaLlamaRuntime.DEFAULT_MAX_TOKENS
        val loaded = try {
            runtime.ensureLoaded(store.modelFile.absolutePath, nCtx)
        } catch (t: Throwable) {
            Log.e(TAG, "on-device model load failed", t)
            false
        }
        if (!loaded) return@withContext fixed(AletheiaOfflineTexts.runtimeUnavailable(promptLang))
        val raw = try {
            runtime.generate(
                AletheiaOfflineTexts.chatMlPrompt(AletheiaOfflineTexts.systemPrompt(promptLang), trimmed),
                maxTok
            )
        } catch (t: Throwable) {
            Log.e(TAG, "on-device generation failed", t)
            return@withContext fixed(AletheiaOfflineTexts.generationFailed(promptLang))
        }
        if (AletheiaOfflineSafetyGuards.looksLikeOperationalModelOutput(raw)) {
            return@withContext fixed(AletheiaOfflineSafetyGuards.fixedOperationalRefuse(promptLang))
        }
        val cleaned = AletheiaAnswerFormatter.sanitizeLocalModelOutput(raw)
            ?: return@withContext fixed(AletheiaOfflineTexts.unusableOutput(promptLang))
        if (AletheiaOfflineSafetyGuards.looksLikeOperationalModelOutput(cleaned)) {
            return@withContext fixed(AletheiaOfflineSafetyGuards.fixedOperationalRefuse(promptLang))
        }
        Log.d(TAG, "on-device answer in ${System.currentTimeMillis() - started}ms verified=${record.verified}")
        AletheiaEngineReply(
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
