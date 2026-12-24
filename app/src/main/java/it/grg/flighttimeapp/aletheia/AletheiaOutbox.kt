package it.grg.flighttimeapp.aletheia

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Durable queue for `aletheiaLogTurn` / `aletheiaSubmitFeedback` when the network or the
 * callables are unavailable (iOS AletheiaSyncOutbox). Survives process death.
 * Prefs file [PREFS] is not included in Android backup / device transfer.
 *
 * Each entry keeps a stable [AletheiaOutboxEntry.messageId] across resends (server dedupe)
 * and a unique [AletheiaOutboxEntry.entryId] so a vote changed mid-flush is not dropped.
 *
 * Flush / clear / enqueue share process-wide locks so Hub, Chat, Settings and Application
 * instances of this class cannot race the same prefs file.
 */
class AletheiaOutbox(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    )

    private val gson = Gson()

    fun enqueue(entry: AletheiaOutboxEntry) {
        synchronized(processLock) {
            val list = loadUnlocked().toMutableList()
            list.removeAll { it.messageId == entry.messageId && kindOf(it) == kindOf(entry) }
            val withId = if (entry.entryId.isNullOrBlank()) {
                entry.copy(entryId = UUID.randomUUID().toString())
            } else {
                entry
            }
            list.add(withId)
            var dropped = 0
            while (list.size > MAX_ITEMS) {
                list.removeAt(0)
                dropped++
            }
            if (dropped > 0) {
                val prev = prefs.getInt(KEY_DROPPED_CAP, 0)
                prefs.edit()
                    .putInt(KEY_DROPPED_CAP, prev + dropped)
                    .putString(KEY, gson.toJson(list))
                    .commit()
            } else {
                saveUnlocked(list)
            }
        }
    }

    /**
     * Drop queued feedback for [messageId] that was already present when an online vote started.
     * Entries created at or after [olderThanExclusiveMs] (a newer vote queued mid-flight) are kept.
     */
    fun removeFeedback(messageId: String, olderThanExclusiveMs: Long = Long.MAX_VALUE) {
        synchronized(processLock) {
            val list = loadUnlocked().toMutableList()
            list.removeAll {
                it.messageId == messageId &&
                    kindOf(it) == AletheiaOutboxEntry.KIND_FEEDBACK &&
                    it.createdAtMs < olderThanExclusiveMs
            }
            saveUnlocked(list)
        }
    }

    /** Stop an in-flight [flush] without erasing the queue (used before a delete-my-data call). */
    fun abortFlush() {
        synchronized(processLock) { processClearGeneration++ }
    }

    /** Block new [flush] calls until [resumeDispatch] (delete-my-data in progress). */
    fun pauseDispatch() {
        processDispatchPaused = true
        abortFlush()
    }

    fun resumeDispatch() {
        processDispatchPaused = false
    }

    /** Wipe pending + discarded after the server confirmed delete-my-data. */
    suspend fun clearStorage() {
        if (processFlushMutex.tryLock()) {
            try {
                synchronized(processLock) {
                    prefs.edit()
                        .remove(KEY)
                        .remove(KEY_DISCARDED)
                        .remove(KEY_DROPPED_CAP)
                        .commit()
                }
            } finally {
                processFlushMutex.unlock()
            }
        } else {
            synchronized(processLock) {
                prefs.edit()
                    .remove(KEY)
                    .remove(KEY_DISCARDED)
                    .remove(KEY_DROPPED_CAP)
                    .commit()
            }
        }
    }

    fun pending(): List<AletheiaOutboxEntry> = synchronized(processLock) { loadUnlocked() }

    fun discarded(): List<AletheiaOutboxEntry> = synchronized(processLock) { loadDiscardedUnlocked() }

    fun pendingCount(): Int = pending().size

    fun discardedCount(): Int = discarded().size

    /** Entries dropped because the queue exceeded [MAX_ITEMS] (oldest first). */
    fun droppedDueToCapCount(): Int = synchronized(processLock) {
        prefs.getInt(KEY_DROPPED_CAP, 0)
    }

    /**
     * Bumps the clear generation so an in-flight [flush] stops further uploads, then clears
     * pending + discarded. Uses tryLock so a clear triggered from inside an upload callback
     * cannot deadlock the process-wide flush mutex.
     */
    suspend fun clear() {
        abortFlush()
        clearStorage()
    }

    /**
     * Uploads a snapshot under a process-wide single-flight mutex. Removes only by
     * [AletheiaOutboxEntry.entryId] so a newer vote enqueued during flush is kept.
     * Permanently rejected entries move to discarded. Returns how many items were uploaded.
     */
    suspend fun flush(
        backend: AletheiaBackend,
        currentUid: String?
    ): Int = processFlushMutex.withLock {
        withContext(Dispatchers.IO) {
            if (processDispatchPaused) {
                Log.i(TAG, "Outbox flush skipped: dispatch paused (delete-my-data)")
                return@withContext 0
            }
            val genAtStart = processClearGeneration
            val snapshot = synchronized(processLock) { loadUnlocked() }
            if (snapshot.isEmpty()) return@withContext 0
            val uploadedIds = linkedSetOf<String>()
            val permanentFailures = mutableListOf<AletheiaOutboxEntry>()
            for (item in snapshot) {
                if (processClearGeneration != genAtStart) {
                    Log.i(TAG, "Outbox flush aborted after delete-my-data / clear")
                    break
                }
                val owner = item.uid
                // Owner-tagged entries must only upload under that same signed-in uid.
                if (!owner.isNullOrBlank() && (currentUid.isNullOrBlank() || owner != currentUid)) {
                    Log.w(TAG, "Skipping outbox item ${item.messageId}: uid mismatch or missing")
                    continue
                }
                try {
                    val ok = when (kindOf(item)) {
                        AletheiaOutboxEntry.KIND_FEEDBACK -> backend.submitFeedback(toFeedback(item))
                        else -> backend.logTurn(toTurnLog(item))
                    }
                    if (ok) {
                        // A clear/delete-my-data that raced this upload must not keep the entry
                        // as a successful local sync; the server tombstone follows clear().
                        if (processClearGeneration != genAtStart) {
                            Log.i(TAG, "Discarding upload success after clear for ${item.messageId}")
                            break
                        }
                        item.entryId?.let { uploadedIds.add(it) }
                            ?: uploadedIds.add(legacyKey(item))
                    } else {
                        permanentFailures += bumpAttempts(item)
                    }
                } catch (e: AletheiaError.Backend) {
                    if (processClearGeneration != genAtStart) break
                    if (isPermanentBackendError(e)) {
                        permanentFailures += bumpAttempts(item)
                    } else {
                        Log.w(TAG, "Outbox sync failed for ${item.messageId}: ${e.message}")
                    }
                } catch (e: Exception) {
                    if (processClearGeneration != genAtStart) break
                    Log.w(TAG, "Outbox sync failed for ${item.messageId}: ${e.message}")
                }
            }
            if (processClearGeneration != genAtStart) {
                return@withContext uploadedIds.size
            }
            synchronized(processLock) {
                if (processClearGeneration != genAtStart) return@synchronized
                val latest = loadUnlocked().toMutableList()
                latest.removeAll { entry ->
                    val id = entry.entryId
                    (id != null && id in uploadedIds) || (id == null && legacyKey(entry) in uploadedIds)
                }
                val discarded = loadDiscardedUnlocked().toMutableList()
                for (failed in permanentFailures) {
                    val idx = latest.indexOfFirst { sameEntry(it, failed) }
                    if ((failed.attemptCount ?: 0) >= MAX_ATTEMPTS) {
                        if (idx >= 0) {
                            latest.removeAt(idx)
                            discarded.removeAll { sameEntry(it, failed) }
                            discarded.add(
                                failed.copy(permanentReason = failed.permanentReason ?: "rejected")
                            )
                        }
                        // If the entry was replaced mid-flight (idx < 0), do not invent a discard.
                    } else if (idx >= 0) {
                        latest[idx] = failed
                    }
                }
                while (discarded.size > MAX_DISCARDED) discarded.removeAt(0)
                // Persist pending + discarded in one commit so a crash cannot drop both.
                prefs.edit()
                    .putString(KEY, gson.toJson(latest))
                    .putString(KEY_DISCARDED, gson.toJson(discarded))
                    .commit()
            }
            uploadedIds.size
        }
    }

    private fun bumpAttempts(item: AletheiaOutboxEntry): AletheiaOutboxEntry =
        item.copy(
            attemptCount = (item.attemptCount ?: 0) + 1,
            permanentReason = "server_rejected"
        )

    private fun sameEntry(a: AletheiaOutboxEntry, b: AletheiaOutboxEntry): Boolean {
        val aId = a.entryId
        val bId = b.entryId
        return if (!aId.isNullOrBlank() && !bId.isNullOrBlank()) aId == bId
        else a.messageId == b.messageId && kindOf(a) == kindOf(b) && a.createdAtMs == b.createdAtMs
    }

    private fun legacyKey(e: AletheiaOutboxEntry): String =
        "legacy:${e.messageId}:${kindOf(e)}:${e.createdAtMs}"

    /**
     * Permanent only when the server rejected the payload itself ([INVALID_ARGUMENT] /
     * explicit feedback rejection). Never discard for network, UNAVAILABLE,
     * DEADLINE_EXCEEDED, INTERNAL, RESOURCE_EXHAUSTED, UNAUTHENTICATED, or App Check.
     * PERMISSION_DENIED / FAILED_PRECONDITION stay retryable (consent / entitlement can recover).
     */
    private fun isPermanentBackendError(e: AletheiaError.Backend): Boolean {
        val code = e.code.orEmpty().uppercase().replace('-', '_')
        if (code in TRANSIENT_BACKEND_CODES) return false
        if (code == "INVALID_ARGUMENT") return true
        val m = e.message.orEmpty().lowercase()
        if (m.contains("app check") || m.contains("appcheck")) return false
        if (m.contains("feedback rejected") || m.contains("invalid argument")) return true
        // Legacy hyphenated messages without a code field.
        if (code.isBlank() && (m.contains("invalid-argument") || m == "invalid")) return true
        return false
    }

    private fun kindOf(e: AletheiaOutboxEntry): String = e.kind ?: AletheiaOutboxEntry.KIND_LOG_TURN

    private fun modeOf(e: AletheiaOutboxEntry): String =
        e.mode ?: AletheiaSource.fromServer(e.source).logMode

    private fun toTurnLog(e: AletheiaOutboxEntry) = AletheiaTurnLog(
        messageId = e.messageId,
        prompt = e.prompt,
        answer = e.answer,
        mode = modeOf(e),
        locale = e.locale ?: "en",
        engine = AletheiaEngine.fromApi(e.engine),
        // Creation time only — never flush/retry time. Legacy/missing → null (do not invent).
        clientCreatedAt = e.createdAtMs.takeIf { it > 0L }
    )

    private fun toFeedback(e: AletheiaOutboxEntry) = AletheiaFeedbackPayload(
        messageId = e.messageId,
        rating = AletheiaFeedbackRating.entries.firstOrNull { it.apiValue == e.rating }
            ?: AletheiaFeedbackRating.PARTIAL,
        note = e.note,
        prompt = e.prompt,
        answer = e.answer,
        mode = modeOf(e),
        locale = e.locale ?: "en",
        engine = AletheiaEngine.fromApi(e.engine),
        clientCreatedAt = e.createdAtMs
    )

    private fun loadUnlocked(): List<AletheiaOutboxEntry> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<AletheiaOutboxEntry>>() {}.type
            gson.fromJson<List<AletheiaOutboxEntry>>(raw, type).orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun loadDiscardedUnlocked(): List<AletheiaOutboxEntry> {
        val raw = prefs.getString(KEY_DISCARDED, null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<AletheiaOutboxEntry>>() {}.type
            gson.fromJson<List<AletheiaOutboxEntry>>(raw, type).orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveUnlocked(list: List<AletheiaOutboxEntry>) {
        prefs.edit().putString(KEY, gson.toJson(list)).commit()
    }

    companion object {
        private const val TAG = "AletheiaOutbox"
        const val PREFS = "aletheia_outbox"
        private const val KEY = "entries"
        private const val KEY_DISCARDED = "discarded"
        const val MAX_ITEMS = 200
        const val MAX_DISCARDED = 50
        const val MAX_ATTEMPTS = 3
        private const val KEY_DROPPED_CAP = "dropped_due_to_cap"

        private val TRANSIENT_BACKEND_CODES = setOf(
            "UNAVAILABLE",
            "DEADLINE_EXCEEDED",
            "INTERNAL",
            "RESOURCE_EXHAUSTED",
            "UNAUTHENTICATED",
            "ABORTED",
            "CANCELLED",
            "PERMISSION_DENIED",
            "FAILED_PRECONDITION"
        )

        /** Shared across every AletheiaOutbox instance in the process. */
        private val processLock = Any()
        private val processFlushMutex = Mutex()

        @Volatile
        private var processClearGeneration = 0

        @Volatile
        private var processDispatchPaused = false
    }
}
