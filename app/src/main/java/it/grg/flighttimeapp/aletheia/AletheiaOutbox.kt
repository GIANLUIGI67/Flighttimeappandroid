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
 */
class AletheiaOutbox(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    )

    private val gson = Gson()
    private val lock = Any()
    private val flushMutex = Mutex()

    @Volatile
    private var clearGeneration = 0

    fun enqueue(entry: AletheiaOutboxEntry) {
        synchronized(lock) {
            val list = loadUnlocked().toMutableList()
            list.removeAll { it.messageId == entry.messageId && kindOf(it) == kindOf(entry) }
            val withId = if (entry.entryId.isNullOrBlank()) {
                entry.copy(entryId = UUID.randomUUID().toString())
            } else {
                entry
            }
            list.add(withId)
            while (list.size > MAX_ITEMS) list.removeAt(0)
            saveUnlocked(list)
        }
    }

    fun pending(): List<AletheiaOutboxEntry> = synchronized(lock) { loadUnlocked() }

    fun discarded(): List<AletheiaOutboxEntry> = synchronized(lock) { loadDiscardedUnlocked() }

    /** Waiting turns/votes still eligible to send. */
    fun pendingCount(): Int = pending().size

    /** Permanently rejected entries kept for visibility (not retried). */
    fun discardedCount(): Int = discarded().size

    /**
     * Clears the live queue and discarded list. Bumps [clearGeneration] so an in-flight
     * [flush] stops uploading and does not re-save cleared items.
     */
    fun clear() {
        synchronized(lock) {
            clearGeneration++
            prefs.edit()
                .remove(KEY)
                .remove(KEY_DISCARDED)
                .commit()
        }
    }

    /**
     * Uploads a snapshot under a single-flight mutex. Removes only by [AletheiaOutboxEntry.entryId]
     * so a newer vote enqueued during flush is kept. Permanently rejected entries move to discarded.
     * Returns how many items were successfully uploaded.
     */
    suspend fun flush(
        backend: AletheiaBackend,
        currentUid: String?
    ): Int = flushMutex.withLock {
        withContext(Dispatchers.IO) {
            val genAtStart = clearGeneration
            val snapshot = synchronized(lock) { loadUnlocked() }
            if (snapshot.isEmpty()) return@withContext 0
            val uploadedIds = linkedSetOf<String>()
            val permanentFailures = mutableListOf<AletheiaOutboxEntry>()
            for (item in snapshot) {
                if (clearGeneration != genAtStart) {
                    Log.i(TAG, "Outbox flush aborted after delete-my-data / clear")
                    break
                }
                val owner = item.uid
                if (!owner.isNullOrBlank() && !currentUid.isNullOrBlank() && owner != currentUid) {
                    Log.w(TAG, "Skipping outbox item ${item.messageId}: uid mismatch")
                    continue
                }
                try {
                    val ok = when (kindOf(item)) {
                        AletheiaOutboxEntry.KIND_FEEDBACK -> backend.submitFeedback(toFeedback(item))
                        else -> backend.logTurn(toTurnLog(item))
                    }
                    if (ok) {
                        item.entryId?.let { uploadedIds.add(it) }
                            ?: uploadedIds.add(legacyKey(item))
                    } else {
                        // Server returned ok:false — treat as permanent reject for this payload.
                        permanentFailures += bumpAttempts(item)
                    }
                } catch (e: AletheiaError.Backend) {
                    if (isPermanentBackendError(e)) {
                        permanentFailures += bumpAttempts(item)
                    } else {
                        Log.w(TAG, "Outbox sync failed for ${item.messageId}: ${e.message}")
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Outbox sync failed for ${item.messageId}: ${e.message}")
                }
            }
            if (clearGeneration != genAtStart) {
                // Delete won: do not write removals back onto a cleared queue.
                return@withContext uploadedIds.size
            }
            synchronized(lock) {
                if (clearGeneration != genAtStart) return@synchronized
                val latest = loadUnlocked().toMutableList()
                latest.removeAll { entry ->
                    val id = entry.entryId
                    (id != null && id in uploadedIds) || (id == null && legacyKey(entry) in uploadedIds)
                }
                val discarded = loadDiscardedUnlocked().toMutableList()
                for (failed in permanentFailures) {
                    val idx = latest.indexOfFirst { sameEntry(it, failed) }
                    if ((failed.attemptCount ?: 0) >= MAX_ATTEMPTS) {
                        if (idx >= 0) latest.removeAt(idx)
                        discarded.removeAll { sameEntry(it, failed) }
                        discarded.add(failed.copy(permanentReason = failed.permanentReason ?: "rejected"))
                    } else if (idx >= 0) {
                        latest[idx] = failed
                    }
                }
                while (discarded.size > MAX_DISCARDED) discarded.removeAt(0)
                saveUnlocked(latest)
                saveDiscardedUnlocked(discarded)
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

    private fun isPermanentBackendError(e: AletheiaError.Backend): Boolean {
        val m = e.message.orEmpty().lowercase()
        return m.contains("invalid") ||
            m.contains("invalid-argument") ||
            m.contains("failed-precondition") ||
            m.contains("permission-denied") ||
            m.contains("feedback rejected")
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
        engine = AletheiaEngine.fromApi(e.engine)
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
        engine = AletheiaEngine.fromApi(e.engine)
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

    private fun saveDiscardedUnlocked(list: List<AletheiaOutboxEntry>) {
        prefs.edit().putString(KEY_DISCARDED, gson.toJson(list)).commit()
    }

    companion object {
        private const val TAG = "AletheiaOutbox"
        const val PREFS = "aletheia_outbox"
        private const val KEY = "entries"
        private const val KEY_DISCARDED = "discarded"
        const val MAX_ITEMS = 200
        const val MAX_DISCARDED = 50
        const val MAX_ATTEMPTS = 3
    }
}
