package it.grg.flighttimeapp.aletheia

import android.content.SharedPreferences
import org.junit.Assert.assertTrue
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.io.File
import java.nio.file.Files

/**
 * Duty free-text returns a summary; calculation only after an explicit confirm.
 * Use this helper wherever a test expects a complete FDP answer from a duty ask.
 * Returns null when NativeGuards would (non-duty / refuse).
 */
fun dutyReply(
    prompt: String,
    locale: String = "en",
    previousUserMessages: List<String> = emptyList()
): String? {
    // Isolate from other tests / prior helper calls: history is fully in previousUserMessages.
    val session = AletheiaDutySessions.forConversation("test")
    session.clear()
    val first = AletheiaOfflineNativeGuards.reply(prompt, locale, previousUserMessages, session) ?: return null
    if (AletheiaOfflineNativeGuards.isCompleteDutyCalculation(first)) return first
    if (session.phase != AletheiaDutySession.Phase.SUMMARY_PENDING) return first
    val token = AletheiaOfflineNativeGuards.confirmToken(locale)
    return AletheiaOfflineNativeGuards.reply(token, locale, previousUserMessages + prompt, session)
        ?: first
}

/** In-memory SharedPreferences so the real AletheiaPrefs / AletheiaOutbox run on the JVM. */
class InMemoryPrefs : SharedPreferences {
    val map = linkedMapOf<String, Any?>()

    override fun getAll(): MutableMap<String, *> = map.toMutableMap()
    override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        (map[key] as? Set<String>)?.toMutableSet() ?: defValues
    override fun getInt(key: String?, defValue: Int): Int = map[key] as? Int ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = map[key] as? Long ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = map[key] as? Float ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
    override fun contains(key: String?): Boolean = map.containsKey(key)
    override fun edit(): SharedPreferences.Editor = EditorImpl()
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    inner class EditorImpl : SharedPreferences.Editor {
        private val pending = linkedMapOf<String, Any?>()
        private val removed = mutableSetOf<String>()
        private var clear = false
        override fun putString(key: String, value: String?) = apply { pending[key] = value }
        override fun putStringSet(key: String, values: MutableSet<String>?) = apply { pending[key] = values?.toSet() }
        override fun putInt(key: String, value: Int) = apply { pending[key] = value }
        override fun putLong(key: String, value: Long) = apply { pending[key] = value }
        override fun putFloat(key: String, value: Float) = apply { pending[key] = value }
        override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
        override fun remove(key: String) = apply { removed.add(key) }
        override fun clear() = apply { clear = true }
        override fun commit(): Boolean { applyNow(); return true }
        override fun apply() = applyNow()
        private fun applyNow() {
            if (clear) map.clear()
            removed.forEach { map.remove(it) }
            pending.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
        }
    }
}

/** Records every callable the client makes and answers with scripted data. */
class FakeBackend : AletheiaBackend {
    val calls = mutableListOf<String>()
    val consentCalls = mutableListOf<Pair<Boolean, String>>()
    val chatRequests = mutableListOf<AletheiaChatRequest>()
    val turns = mutableListOf<AletheiaTurnLog>()
    val feedbacks = mutableListOf<AletheiaFeedbackPayload>()
    val deletes = mutableListOf<String>()

    var status = AletheiaStatus(true, "free", 0, 20, 20, 0, 0, 0)
    var statusError: Exception? = null
    var chatError: Exception? = null
    var consentError: Exception? = null
    var logTurnError: Exception? = null
    var feedbackError: Exception? = null
    /** When non-null, [logTurn] returns this without throwing (ok:false path). */
    var logTurnResult: Boolean? = null
    /** When non-null, [submitFeedback] returns this without throwing (ok:false path). */
    var feedbackResult: Boolean? = null
    var logTurnDelayMs: Long = 0L
    var feedbackDelayMs: Long = 0L
    var deleteDelayMs: Long = 0L
    var onLogTurn: ((AletheiaTurnLog) -> Unit)? = null
    var onSubmitFeedback: ((AletheiaFeedbackPayload) -> Unit)? = null
    var onDelete: ((String) -> Unit)? = null
    var deleteResult = AletheiaDeleteResult(true, false, 3, 1, 2)
    var chatAnswer = "Online answer."
    var chatSource: AletheiaSource = AletheiaSource.ONLINE
    var chatRemainingDaily = 19
    var purchase = AletheiaPurchaseResult(true, "plus", 40)

    override suspend fun setConsent(granted: Boolean, source: String): Boolean {
        calls += "aletheiaSetConsent"
        consentError?.let { throw it }
        consentCalls += granted to source
        status = status.copy(trainingConsent = granted)
        return granted
    }

    override suspend fun getStatus(): AletheiaStatus {
        calls += "aletheiaGetStatus"
        statusError?.let { throw it }
        return status
    }

    override suspend fun chat(request: AletheiaChatRequest): AletheiaChatResult {
        calls += "aletheiaChat"
        chatError?.let { throw it }
        chatRequests += request
        return AletheiaChatResult(
            messageId = request.clientRequestId,
            answer = chatAnswer,
            brand = AletheiaFeature.BRAND,
            source = chatSource,
            route = "online",
            remainingDaily = chatRemainingDaily,
            remainingHaiku = 0,
            creditsRemaining = 0,
            dailyUsed = 20 - chatRemainingDaily,
            dailyLimit = 20,
            trainingConsent = true,
            engine = if (chatSource == AletheiaSource.MANUALS) AletheiaEngine.DETERMINISTIC else AletheiaEngine.ONLINE
        )
    }

    override suspend fun logTurn(turn: AletheiaTurnLog): Boolean {
        calls += "aletheiaLogTurn"
        if (logTurnDelayMs > 0) kotlinx.coroutines.delay(logTurnDelayMs)
        logTurnError?.let { throw it }
        onLogTurn?.invoke(turn)
        turns += turn
        return logTurnResult ?: true
    }

    override suspend fun submitFeedback(feedback: AletheiaFeedbackPayload): Boolean {
        calls += "aletheiaSubmitFeedback"
        if (feedbackDelayMs > 0) kotlinx.coroutines.delay(feedbackDelayMs)
        feedbackError?.let { throw it }
        onSubmitFeedback?.invoke(feedback)
        feedbacks += feedback
        return feedbackResult ?: true
    }

    override suspend fun deleteMyData(source: String): AletheiaDeleteResult {
        calls += "aletheiaDeleteMyData"
        if (deleteDelayMs > 0) kotlinx.coroutines.delay(deleteDelayMs)
        onDelete?.invoke(source)
        deletes += source
        return deleteResult
    }

    override suspend fun verifyPlayPurchase(productId: String, purchaseToken: String): AletheiaPurchaseResult {
        calls += "aletheiaVerifyPlayPurchase"
        return purchase
    }
}

/** Stand-in for the native runtime: scripted load / generation results. */
class FakeRuntime(
    var native: Boolean = true,
    var loads: Boolean = true,
    var output: String = "1. FDP depends on the scheme and report time.\n2. Verify against your OM-A.",
    var generateError: Throwable? = null,
    var onGenerate: (suspend () -> Unit)? = null
) : AletheiaLocalRuntime {
    val prompts = mutableListOf<String>()
    val loadedPaths = mutableListOf<Pair<String, Int>>()
    val maxTokens = mutableListOf<Int>()

    override suspend fun probeNative(): Boolean = native
    override suspend fun ensureLoaded(path: String, nCtx: Int): Boolean {
        loadedPaths += path to nCtx
        return native && loads
    }
    override suspend fun generate(prompt: String, maxTokens: Int): String {
        prompts += prompt
        this.maxTokens += maxTokens
        onGenerate?.invoke()
        generateError?.let { throw it }
        return output
    }
}

object TestFiles {
    private val lock = Any()
    private val live = linkedSetOf<File>()
    /** R19: each temp dir is owned by the creating test class so cleanup is scoped. */
    private val byOwner = mutableMapOf<String, MutableSet<File>>()
    private val ownerOf = mutableMapOf<String, String>()

    /**
     * R18/R19: every temp directory is tracked and must be removed via [cleanupAll] /
     * [cleanupOwner] / [release] (also at end of each test class via [ClassTempCleanupRule]).
     * Fake GGUF models are ~1.1 MB — do not leak.
     */
    fun tempDir(prefix: String = "aletheia-test", owner: String? = null): File = synchronized(lock) {
        val dir = Files.createTempDirectory(prefix).toFile()
        val ownerName = owner ?: inferTestClassOwner()
        live += dir
        byOwner.getOrPut(ownerName) { linkedSetOf() }.add(dir)
        ownerOf[dir.absolutePath] = ownerName
        dir.deleteOnExit()
        dir
    }

    private fun inferTestClassOwner(): String {
        for (el in Throwable().stackTrace) {
            val c = el.className
            if (c.contains("TestFiles") || c.contains("TestEnv")) continue
            if (c.startsWith("org.junit") || c.startsWith("jdk.") || c.startsWith("java.")) continue
            if (c.contains("Test")) return c.substringBefore('$')
        }
        return "unknown"
    }

    fun release(dir: File) {
        synchronized(lock) {
            live.remove(dir)
            val o = ownerOf.remove(dir.absolutePath)
            if (o != null) byOwner[o]?.remove(dir)
        }
        dir.deleteRecursively()
    }

    fun cleanupOwner(owner: String) {
        val snapshot = synchronized(lock) {
            val dirs = byOwner.remove(owner)?.toList().orEmpty()
            for (d in dirs) {
                live.remove(d)
                ownerOf.remove(d.absolutePath)
            }
            dirs
        }
        for (dir in snapshot) {
            dir.deleteRecursively()
        }
    }

    fun cleanupAll() {
        val snapshot = synchronized(lock) {
            live.toList().also {
                live.clear()
                byOwner.clear()
                ownerOf.clear()
            }
        }
        for (dir in snapshot) {
            dir.deleteRecursively()
        }
    }

    fun liveTempDirCount(): Int = synchronized(lock) { live.size }

    fun liveTempDirCountFor(owner: String): Int = synchronized(lock) {
        byOwner[owner]?.size ?: 0
    }

    fun isTracked(dir: File): Boolean = synchronized(lock) { live.any { it.absolutePath == dir.absolutePath } }

    /**
     * R19: each test class cleans only its own temp dirs, even when a test fails.
     * Attach with `@JvmField @Rule val temps = TestFiles.ClassTempCleanupRule()`.
     */
    class ClassTempCleanupRule : TestWatcher() {
        override fun finished(description: Description) {
            cleanupOwner(description.className)
        }
    }

    /** A small fake model file: GGUF magic + filler bytes. */
    fun fakeGguf(size: Int = 1_100_000): ByteArray {
        val bytes = ByteArray(size) { (it % 251).toByte() }
        bytes[0] = 0x47; bytes[1] = 0x47; bytes[2] = 0x55; bytes[3] = 0x46
        return bytes
    }

    fun sha256(bytes: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** Locate a project file whether tests run from the module dir or the repo root. */
    fun project(path: String): File {
        val candidates = listOf(File(path), File("app", path), File("..", path))
        return candidates.firstOrNull { it.exists() } ?: error("not found: $path from ${File(".").absolutePath}")
    }
}

class TestEnv(
    val backend: FakeBackend = FakeBackend(),
    val runtime: FakeRuntime = FakeRuntime(),
    var online: Boolean = true,
    var locale: String = "en",
    var uid: String? = "uid-test",
    val modelsDir: File = TestFiles.tempDir()
) {
    val prefsStore = InMemoryPrefs()
    val outboxStore = InMemoryPrefs()
    val prefs = AletheiaPrefs(prefsStore)
    val outbox = AletheiaOutbox(outboxStore)
    val store = AletheiaLocalModelStore(modelsDir)
    private var ids = 0
    val offline = AletheiaOfflineEngine(store, runtime)
    val repo = AletheiaRepository(
        prefs = prefs,
        backend = backend,
        outbox = outbox,
        offline = offline,
        network = { online },
        localeProvider = { locale },
        newId = { "id-%08d".format(++ids) },
        currentUid = { uid }
    )

    /** Import a fake model; [verifiedAs] makes the store treat it as the recorded artifact. */
    fun installModel(verified: Boolean): AletheiaLocalModelStore.ModelRecord {
        val bytes = TestFiles.fakeGguf()
        val s = if (verified) {
            AletheiaLocalModelStore(modelsDir, expectedSha256 = TestFiles.sha256(bytes), expectedSize = bytes.size.toLong())
        } else store
        val r = s.import(AletheiaLocalModelStore.ALETHEIA_15B_FILE_NAME, bytes.inputStream())
        return (r as AletheiaLocalModelStore.ImportResult.Imported).record
    }
}
