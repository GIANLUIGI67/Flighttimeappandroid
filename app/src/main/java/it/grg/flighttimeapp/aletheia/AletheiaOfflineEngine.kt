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

        // Single entry rule (mirrored on iOS): any message that is not ONLY a pure confirm
        // immediately removes confirmability — except pure reject, which must see the
        // pre-message pending state (B3: "no" after a summary cancels it).
        val pureConfirm = AletheiaOfflineNativeGuards.isPureConfirm(trimmed)
        val pureReject = AletheiaOfflineNativeGuards.isPureReject(trimmed)
        if (!pureConfirm && !pureReject) {
            session.disarmConfirm()
        }

        // FTL + emergency/critical: refuse the critical ask; also wipe duty data so a later
        // "another sector" / confirm cannot reuse the previous plan.
        // A8/B5: remember unanswered non-duty words before clearDutyData (aside survives until shown once).
        val blocksCriticalOverFtl = AletheiaOfflineSafetyGuards.mixesFtlWithBlockingOperational(trimmed)
        if (blocksCriticalOverFtl) {
            AletheiaOfflineNativeGuards.mixedAsideResidue(trimmed)?.let {
                session.rememberUnansweredAside(it)
            }
            session.clearDutyData()
            return@withContext fixed(AletheiaOfflineSafetyGuards.fixedOperationalRefuse(promptLangEarly))
        }

        AletheiaOfflineNativeGuards.replyDetailed(trimmed, locale, previousUserMessages, session)?.let { hit ->
            return@withContext fixed(
                text = hit.text,
                awaitingDutyConfirm = hit.awaitingConfirm,
                dutySummaryFingerprint = hit.fingerprint
            )
        }

        AletheiaManuals.lookup(trimmed)?.let { (text, source) ->
            return@withContext AletheiaEngineReply(text, source, AletheiaEngine.DETERMINISTIC)
        }

        AletheiaOfflineSafetyGuards.reply(trimmed, locale, previousUserMessages)?.let { hit ->
            // B5: a solo critical/limits refuse is recalled on the next duty summary.
            if (hit.route == AletheiaOfflineSafetyGuards.ROUTE_CRITICAL ||
                hit.route == AletheiaOfflineSafetyGuards.ROUTE_LIMITS
            ) {
                session.rememberUnansweredAside(trimmed)
            }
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
            return@withContext fixed(AletheiaOfflineTexts.offDomain(promptLang))
        }

        // Single switch: keep download/import/files, never show GGUF text while off.
        if (!ALETHEIA_LOCAL_MODEL_TEXT_ENABLED) {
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
