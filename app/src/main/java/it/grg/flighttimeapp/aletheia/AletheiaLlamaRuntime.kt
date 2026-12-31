package it.grg.flighttimeapp.aletheia

import android.util.Log
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

/** On-device inference surface used by [AletheiaOfflineEngine] (fakes in unit tests). */
interface AletheiaLocalRuntime {
    /** True when the native library is linked on this device (null = not probed yet). */
    suspend fun probeNative(): Boolean
    suspend fun ensureLoaded(path: String, nCtx: Int): Boolean
    suspend fun generate(prompt: String, maxTokens: Int): String
}

/**
 * Single-threaded native runtime for the on-device Aletheia 1.5B file.
 * Mirrors the iOS session pattern: load once, generate, clear KV.
 */
class AletheiaLlamaRuntime private constructor() : AletheiaLocalRuntime {
    private val ready = AtomicBoolean(false)
    private val libraryOk = AtomicBoolean(false)

    private val runLoop = Executors.newSingleThreadExecutor { r ->
        thread(start = false, name = "Aletheia-Llama") {
            try {
                // 20/12/2026: dotprod build when every core has asimddp, base build otherwise or on failure.
                val lib = AletheiaNativeLibrary.load()
                AletheiaLlamaNative.nativeBackendInit()
                libraryOk.set(true)
                Log.i(TAG, "[$lib] " + AletheiaLlamaNative.nativeSystemInfo())
            } catch (t: Throwable) {
                libraryOk.set(false)
                Log.e(TAG, "Failed to load aletheia_llama native library", t)
            }
            r.run()
        }.apply {
            uncaughtExceptionHandler = Thread.UncaughtExceptionHandler { _, e ->
                Log.e(TAG, "Unhandled on llama thread", e)
            }
        }
    }.asCoroutineDispatcher()

    @Volatile private var model: Long = 0
    @Volatile private var context: Long = 0
    @Volatile private var batch: Long = 0
    @Volatile private var sampler: Long = 0
    @Volatile private var loadedPath: String? = null
    @Volatile private var loadedNCtx: Int = DEFAULT_N_CTX

    fun isNativeAvailable(): Boolean = libraryOk.get() || tryLoadProbe()

    private fun tryLoadProbe(): Boolean {
        // libraryOk is set on first runLoop task; callers should prefer ensureLoaded.
        return libraryOk.get()
    }

    override suspend fun probeNative(): Boolean = withContext(runLoop) { libraryOk.get() }

    /** Native library loaded in this process (aletheia_llama or aletheia_llama_dotprod), null if none. */
    fun loadedLibrary(): String? = AletheiaNativeLibrary.loaded

    override suspend fun ensureLoaded(path: String, nCtx: Int): Boolean =
        withContext(runLoop) {
            if (!libraryOk.get()) return@withContext false
            if (model != 0L && loadedPath == path) return@withContext true
            unloadLocked()
            try {
                val m = AletheiaLlamaNative.nativeLoadModel(path)
                if (m == 0L) return@withContext false
                val c = AletheiaLlamaNative.nativeNewContext(m, nCtx)
                if (c == 0L) {
                    AletheiaLlamaNative.nativeFreeModel(m)
                    return@withContext false
                }
                // Batch as large as the context: the ChatML prompt with the system prompt is already 420-570 tokens,
                // and a 512-slot batch overflows on longer questions (19/12/2026).
                val b = AletheiaLlamaNative.nativeNewBatch(nCtx, 0, 1)
                val s = AletheiaLlamaNative.nativeNewSampler()
                if (b == 0L || s == 0L) {
                    AletheiaLlamaNative.nativeFreeContext(c)
                    AletheiaLlamaNative.nativeFreeModel(m)
                    if (b != 0L) AletheiaLlamaNative.nativeFreeBatch(b)
                    if (s != 0L) AletheiaLlamaNative.nativeFreeSampler(s)
                    return@withContext false
                }
                model = m
                context = c
                batch = b
                sampler = s
                loadedPath = path
                loadedNCtx = nCtx
                ready.set(true)
                Log.i(TAG, "Loaded on-device model $path")
                true
            } catch (t: Throwable) {
                Log.e(TAG, "ensureLoaded failed", t)
                unloadLocked()
                false
            }
        }

    override suspend fun generate(prompt: String, maxTokens: Int): String =
        withContext(runLoop) {
            if (!ready.get() || context == 0L) {
                throw IllegalStateException("model not loaded")
            }
            // Fresh sampler per answer so repeat-penalty history never leaks across turns.
            val fresh = AletheiaLlamaNative.nativeNewSampler()
            if (fresh != 0L) {
                if (sampler != 0L) AletheiaLlamaNative.nativeFreeSampler(sampler)
                sampler = fresh
            }
            val nLen = maxTokens.coerceIn(16, 512)
            val promptTokens = AletheiaLlamaNative.nativeCompletionInit(
                context, batch, prompt, /* formatChat = */ true, nLen
            )
            if (promptTokens < 0) {
                // Prompt too long for the context window: refused natively, no answer rather than a crash.
                AletheiaLlamaNative.nativeKvClear(context)
                return@withContext ""
            }
            val ncur = AletheiaLlamaNative.IntVar(promptTokens)
            // 19/12/2026: the native loop stops at position n_len, and positions start after the prompt.
            // Passing nLen (220) made every answer empty once the prompt exceeded 220 tokens (it is ~420).
            val limit = generationLimit(promptTokens, maxTokens, loadedNCtx)
            val out = StringBuilder()
            while (ncur.getValue() < limit) {
                val piece = AletheiaLlamaNative.nativeCompletionLoop(
                    context, batch, sampler, limit, ncur
                ) ?: break
                out.append(piece)
            }
            AletheiaLlamaNative.nativeKvClear(context)
            out.toString().trim()
        }

    suspend fun unload() = withContext(runLoop) { unloadLocked() }

    private fun unloadLocked() {
        if (context != 0L) AletheiaLlamaNative.nativeFreeContext(context)
        if (model != 0L) AletheiaLlamaNative.nativeFreeModel(model)
        if (batch != 0L) AletheiaLlamaNative.nativeFreeBatch(batch)
        if (sampler != 0L) AletheiaLlamaNative.nativeFreeSampler(sampler)
        context = 0
        model = 0
        batch = 0
        sampler = 0
        loadedPath = null
        ready.set(false)
    }

    companion object {
        private const val TAG = "AletheiaLlama"
        const val DEFAULT_N_CTX = 2048
        const val LOW_RAM_N_CTX = 1024
        /**
         * Max new tokens for the 1.5B. Raised from 220 so mid-sentence cuts are less common;
         * unmeasured on-device quality — revert this commit alone if phone A/B regresses.
         */
        const val DEFAULT_MAX_TOKENS = 320
        const val POWER_SAVE_MAX_TOKENS = 160

        /**
         * Absolute KV position at which generation stops: the prompt plus at most [maxTokens] new tokens
         * (clamped to 16..512), never past the context window. A prompt that does not leave 16 tokens of room
         * never reaches here: nativeCompletionInit refuses it with -1 (the result for such a prompt is unused).
         */
        fun generationLimit(promptTokens: Int, maxTokens: Int, nCtx: Int): Int {
            val newTokens = maxTokens.coerceIn(16, 512)
            return (promptTokens + newTokens).coerceAtMost(nCtx).coerceAtLeast(promptTokens)
        }

        @Volatile private var instance: AletheiaLlamaRuntime? = null

        fun get(): AletheiaLlamaRuntime {
            return instance ?: synchronized(this) {
                instance ?: AletheiaLlamaRuntime().also { instance = it }
            }
        }
    }
}
