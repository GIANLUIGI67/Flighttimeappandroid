package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * CONTROLLO_CODA scenarios for the durable outbox: vote mid-resend, overlapping flush,
 * delete-my-data vs in-flight flush, uid ownership, permanent rejects, legacy load,
 * stable messageId, consent before turns.
 */
class AletheiaOutboxQueueTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()


    private fun consented(env: TestEnv, yes: Boolean = true) = runBlocking {
        env.prefs.consentAnswered = true
        env.prefs.trainingConsentGranted = yes
        env.prefs.consentSyncPending = false
    }

    @Test
    fun voteChangedWhileOlderResendRuns_keepsLatestChoice() = runBlocking {
        val env = TestEnv()
        consented(env, false)
        val msg = AletheiaChatMessage(
            id = "ans-vote",
            role = AletheiaChatMessage.Role.ASSISTANT,
            text = "Answer",
            source = AletheiaSource.OFFLINE,
            engine = AletheiaEngine.LOCAL_MODEL,
            prompt = "Q"
        )
        env.backend.feedbackError = AletheiaError.Network("down")
        assertEquals(
            AletheiaRepository.FeedbackOutcome.QUEUED,
            env.repo.feedback(msg, AletheiaFeedbackRating.BAD, "bad")
        )
        val firstEntryId = env.outbox.pending().single().entryId
        assertNotNull(firstEntryId)
        env.backend.feedbackError = null
        env.backend.feedbackDelayMs = 80
        env.backend.onSubmitFeedback = {
            // User flips the vote while the older BAD is still uploading; the new
            // choice lands in the outbox (same path as a failure/offline rate).
            env.outbox.enqueue(
                AletheiaOutboxEntry(
                    messageId = msg.id,
                    prompt = "Q",
                    answer = "Answer",
                    source = "offline",
                    createdAtMs = System.currentTimeMillis(),
                    kind = AletheiaOutboxEntry.KIND_FEEDBACK,
                    mode = "offline",
                    locale = "en",
                    engine = AletheiaEngine.LOCAL_MODEL.apiEngine,
                    rating = AletheiaFeedbackRating.GOOD.apiValue,
                    entryId = "entry-good-newer",
                    uid = env.uid
                )
            )
        }
        assertEquals(1, env.repo.flushOutbox())
        assertEquals(1, env.backend.feedbacks.size)
        assertEquals(AletheiaFeedbackRating.BAD, env.backend.feedbacks.single().rating)
        val pending = env.outbox.pending()
        assertEquals(1, pending.size)
        assertEquals("good", pending.single().rating)
        assertNotEquals(firstEntryId, pending.single().entryId)
        assertEquals("ans-vote", pending.single().messageId) // stable across resends
        assertEquals(1, env.repo.flushOutbox())
        assertEquals(AletheiaFeedbackRating.GOOD, env.backend.feedbacks.last().rating)
        assertTrue(env.outbox.pending().isEmpty())
    }

    @Test
    fun overlappingFlushes_sendEachEntryOnce() = runBlocking {
        val env = TestEnv(online = false)
        consented(env)
        env.repo.sendOffline("What is V1?")
        env.online = true
        env.backend.logTurnDelayMs = 60
        val a = async { env.repo.flushOutbox() }
        val b = async { env.repo.flushOutbox() }
        val total = a.await() + b.await()
        assertEquals(1, total)
        assertEquals(1, env.backend.turns.size)
        assertTrue(env.outbox.pending().isEmpty())
    }

    @Test
    fun deleteMyDataDuringFlush_stopsResendAndClearsQueue() = runBlocking {
        val env = TestEnv(online = false)
        consented(env, true)
        env.repo.sendOffline("Explain crew rest")
        env.repo.sendOffline("What is V1?")
        assertEquals(2, env.outbox.pending().size)
        env.online = true
        env.backend.logTurnDelayMs = 40
        env.backend.onLogTurn = {
            // First turn starts uploading; delete clears mid-flight.
            runBlocking { env.repo.deleteMyData() }
        }
        val uploaded = env.repo.flushOutbox()
        // At most the in-flight item may have been accepted by the fake backend,
        // but the queue (and discarded list) must be empty afterwards.
        assertTrue(uploaded <= 1)
        assertTrue(env.outbox.pending().isEmpty())
        assertTrue(env.outbox.discarded().isEmpty())
        assertEquals(0, env.repo.flushOutbox())
        // No further uploads after clear — only whatever raced before clearGeneration.
        assertTrue(env.backend.turns.size <= 1)
    }

    @Test
    fun flushSkipsEntriesOwnedByAnotherUid() = runBlocking {
        val env = TestEnv(uid = "uid-a")
        consented(env)
        env.outbox.enqueue(
            AletheiaOutboxEntry(
                messageId = "m1",
                prompt = "p",
                answer = "a",
                source = "offline",
                createdAtMs = 1,
                entryId = "e1",
                uid = "uid-other"
            )
        )
        env.outbox.enqueue(
            AletheiaOutboxEntry(
                messageId = "m2",
                prompt = "p2",
                answer = "a2",
                source = "offline",
                createdAtMs = 2,
                entryId = "e2",
                uid = "uid-a"
            )
        )
        assertEquals(1, env.repo.flushOutbox())
        assertEquals(listOf("m2"), env.backend.turns.map { it.messageId })
        assertEquals(1, env.outbox.pending().size)
        assertEquals("m1", env.outbox.pending().single().messageId)
    }

    @Test
    fun permanentRejectMovesToDiscardedAfterMaxAttempts_andStopsBlocking() = runBlocking {
        val env = TestEnv()
        consented(env)
        env.outbox.enqueue(
            AletheiaOutboxEntry(
                messageId = "bad",
                prompt = "p",
                answer = "a",
                source = "offline",
                createdAtMs = 1,
                entryId = "e-bad",
                uid = "uid-test"
            )
        )
        env.outbox.enqueue(
            AletheiaOutboxEntry(
                messageId = "good",
                prompt = "p2",
                answer = "a2",
                source = "offline",
                createdAtMs = 2,
                entryId = "e-good",
                uid = "uid-test"
            )
        )
        env.backend.onLogTurn = { turn ->
            if (turn.messageId == "bad") {
                env.backend.logTurnResult = false
            } else {
                env.backend.logTurnResult = true
            }
        }
        // Attempt 1–2: bad stays pending with bumped count; good uploads once.
        assertEquals(1, env.repo.flushOutbox())
        assertEquals(1, env.outbox.pending().size)
        assertEquals(1, env.outbox.pending().single().attemptCount)
        assertEquals(0, env.outbox.discardedCount())
        env.backend.turns.clear()
        assertEquals(0, env.repo.flushOutbox()) // only bad left, rejected again
        assertEquals(2, env.outbox.pending().single().attemptCount)
        assertEquals(0, env.repo.flushOutbox()) // third reject → discarded
        assertTrue(env.outbox.pending().isEmpty())
        assertEquals(1, env.outbox.discardedCount())
        assertEquals("bad", env.outbox.discarded().single().messageId)
        // Queue no longer blocked: a new entry flushes.
        env.backend.logTurnResult = true
        env.outbox.enqueue(
            AletheiaOutboxEntry(
                messageId = "later",
                prompt = "p3",
                answer = "a3",
                source = "offline",
                createdAtMs = 3,
                entryId = "e-later",
                uid = "uid-test"
            )
        )
        assertEquals(1, env.repo.flushOutbox())
        assertEquals("later", env.backend.turns.last().messageId)
        assertEquals(1, env.repo.outboxDiscardedCount()) // still visible
    }

    @Test
    fun permanentBackendExceptionAlsoDiscardsAfterMaxAttempts() = runBlocking {
        val env = TestEnv()
        consented(env)
        env.outbox.enqueue(
            AletheiaOutboxEntry(
                messageId = "inv",
                prompt = "p",
                answer = "a",
                source = "offline",
                createdAtMs = 1,
                entryId = "e-inv",
                uid = "uid-test"
            )
        )
        env.backend.logTurnError = AletheiaError.Backend("bad payload", code = "INVALID_ARGUMENT")
        repeat(AletheiaOutbox.MAX_ATTEMPTS) {
            assertEquals(0, env.repo.flushOutbox())
        }
        assertTrue(env.outbox.pending().isEmpty())
        assertEquals(1, env.outbox.discardedCount())
    }

    @Test
    fun legacyEntriesWithoutEntryIdOrUidStillFlush_andKeepStableMessageId() = runBlocking {
        val env = TestEnv()
        consented(env)
        env.outboxStore.edit().putString(
            "entries",
            "[" +
                "{\"messageId\":\"old-1\",\"prompt\":\"p\",\"answer\":\"a\"," +
                "\"source\":\"manuals\",\"createdAtMs\":1}," +
                "{\"messageId\":\"old-2\",\"prompt\":\"p2\",\"answer\":\"a2\"," +
                "\"source\":\"offline\",\"createdAtMs\":2,\"kind\":\"logTurn\"," +
                "\"mode\":\"offline\",\"locale\":\"en\",\"engine\":\"offline\"}" +
                "]"
        ).apply()
        val before = env.outbox.pending()
        assertEquals(2, before.size)
        assertTrue(before.all { it.entryId == null })
        assertEquals(2, env.repo.flushOutbox())
        assertTrue(env.outbox.pending().isEmpty())
        assertEquals(listOf("old-1", "old-2"), env.backend.turns.map { it.messageId })
    }

    @Test
    fun enqueueAssignsEntryId_andReplacesSameMessageKindWithoutLosingMessageId() {
        val env = TestEnv()
        env.outbox.enqueue(
            AletheiaOutboxEntry(
                messageId = "m",
                prompt = "p",
                answer = "a",
                source = "offline",
                createdAtMs = 1,
                kind = AletheiaOutboxEntry.KIND_FEEDBACK,
                rating = "bad"
            )
        )
        val first = env.outbox.pending().single()
        assertNotNull(first.entryId)
        env.outbox.enqueue(
            AletheiaOutboxEntry(
                messageId = "m",
                prompt = "p",
                answer = "a",
                source = "offline",
                createdAtMs = 2,
                kind = AletheiaOutboxEntry.KIND_FEEDBACK,
                rating = "good",
                entryId = "new-entry"
            )
        )
        val pending = env.outbox.pending()
        assertEquals(1, pending.size)
        assertEquals("m", pending.single().messageId)
        assertEquals("good", pending.single().rating)
        assertEquals("new-entry", pending.single().entryId)
        assertNotEquals(first.entryId, pending.single().entryId)
    }

    @Test
    fun consentPendingIsSyncedBeforeQueuedTurns() = runBlocking {
        val env = TestEnv(online = false)
        env.prefs.consentAnswered = true
        env.prefs.trainingConsentGranted = true
        env.prefs.consentSyncPending = true
        env.repo.sendOffline("What is V1?")
        env.online = true
        assertEquals(1, env.repo.flushOutbox())
        assertEquals(listOf("aletheiaSetConsent", "aletheiaLogTurn"), env.backend.calls)
        assertFalse(env.prefs.consentSyncPending)
        assertEquals(true, env.backend.consentCalls.single().first)
    }

    @Test
    fun twoOutboxInstances_shareFlushMutex_sendOnce() = runBlocking {
        val env = TestEnv(online = false)
        consented(env)
        env.repo.sendOffline("What is V1?")
        env.online = true
        env.backend.logTurnDelayMs = 60
        val other = AletheiaOutbox(env.outboxStore)
        val a = async { env.outbox.flush(env.backend, env.uid) }
        val b = async { other.flush(env.backend, env.uid) }
        assertEquals(1, a.await() + b.await())
        assertEquals(1, env.backend.turns.size)
    }

    @Test
    fun ownerTaggedEntry_skippedWhenCurrentUidMissing() = runBlocking {
        val env = TestEnv(uid = null)
        consented(env)
        env.outbox.enqueue(
            AletheiaOutboxEntry(
                messageId = "m1", prompt = "p", answer = "a", source = "offline",
                createdAtMs = 1, entryId = "e1", uid = "uid-a"
            )
        )
        assertEquals(0, env.repo.flushOutbox())
        assertEquals(1, env.outbox.pending().size)
        assertTrue(env.backend.turns.isEmpty())
    }

    @Test
    fun failedDeleteMyData_preservesQueue() = runBlocking {
        val env = TestEnv(online = false)
        consented(env, true)
        env.repo.sendOffline("What is V1?")
        assertEquals(1, env.outbox.pending().size)
        env.online = true
        val throwing = object : AletheiaBackend by env.backend {
            override suspend fun deleteMyData(source: String): AletheiaDeleteResult {
                throw AletheiaError.Backend("Delete request rejected")
            }
        }
        val repo = AletheiaRepository(
            prefs = env.prefs,
            backend = throwing,
            outbox = env.outbox,
            offline = env.offline,
            network = { true },
            localeProvider = { "en" },
            newId = { "id-del" },
            currentUid = { env.uid }
        )
        try {
            repo.deleteMyData()
            fail("expected delete failure")
        } catch (_: AletheiaError.Backend) {
        }
        assertEquals(1, env.outbox.pending().size)
        assertEquals(1, env.repo.flushOutbox())
    }

    @Test
    fun onlineVoteSuccess_doesNotDropNewerQueuedVote() = runBlocking {
        val env = TestEnv(online = true)
        consented(env, true)
        val msg = AletheiaChatMessage(
            id = "m-vote",
            role = AletheiaChatMessage.Role.ASSISTANT,
            text = "answer",
            prompt = "prompt",
            source = AletheiaSource.OFFLINE,
            engine = AletheiaEngine.DETERMINISTIC
        )
        env.backend.feedbackDelayMs = 40
        env.backend.onSubmitFeedback = {
            // While Good is in flight, Partial fails and queues.
            env.online = false
            runBlocking {
                env.repo.feedback(msg, AletheiaFeedbackRating.PARTIAL, "needs work")
            }
            env.online = true
        }
        val outcome = env.repo.feedback(msg, AletheiaFeedbackRating.GOOD, null)
        assertEquals(AletheiaRepository.FeedbackOutcome.SENT, outcome)
        val pending = env.outbox.pending().filter {
            it.messageId == "m-vote" && it.kind == AletheiaOutboxEntry.KIND_FEEDBACK
        }
        assertEquals(1, pending.size)
        assertEquals(AletheiaFeedbackRating.PARTIAL.apiValue, pending.single().rating)
    }

    @Test
    fun sendOfflineFinishingAfterDeleteMyData_doesNotRepopulateQueue() = runBlocking {
        val env = TestEnv(online = true)
        consented(env, true)
        env.installModel(verified = true)
        // Local model text is disabled (no generate). Delete after a finished offline turn
        // must clear the queue; a subsequent flush stays empty.
        val result = env.repo.sendOffline("What is the purpose of the APU")
        assertTrue(result.answer.isNotBlank())
        assertEquals(AletheiaEngine.DETERMINISTIC, result.engine)
        assertTrue(env.runtime.prompts.isEmpty())
        env.repo.deleteMyData()
        assertTrue(env.outbox.pending().isEmpty())
        assertTrue(env.backend.deletes.isNotEmpty())
        assertEquals(0, env.repo.flushOutbox())
    }

    @Test
    fun clearAbortsInFlightFlushWithoutRewritingQueue() = runBlocking {
        val env = TestEnv()
        consented(env)
        env.outbox.enqueue(
            AletheiaOutboxEntry(
                messageId = "m1", prompt = "p", answer = "a", source = "offline",
                createdAtMs = 1, entryId = "e1", uid = "uid-test"
            )
        )
        env.outbox.enqueue(
            AletheiaOutboxEntry(
                messageId = "m2", prompt = "p", answer = "a", source = "offline",
                createdAtMs = 2, entryId = "e2", uid = "uid-test"
            )
        )
        env.backend.logTurnDelayMs = 30
        env.backend.onLogTurn = {
            runBlocking { env.outbox.clear() }
        }
        env.repo.flushOutbox()
        assertTrue(env.outbox.pending().isEmpty())
        delay(50)
        // A second flush must not resurrect cleared items.
        assertEquals(0, env.repo.flushOutbox())
        assertTrue(env.outbox.pending().isEmpty())
    }

    @Test
    fun pauseDispatch_blocksFlushUntilResume() = runBlocking {
        val env = TestEnv()
        consented(env)
        env.outbox.enqueue(
            AletheiaOutboxEntry(
                messageId = "m1", prompt = "p", answer = "a", source = "offline",
                createdAtMs = 1, entryId = "e1", uid = "uid-test"
            )
        )
        env.outbox.pauseDispatch()
        assertEquals(0, env.repo.flushOutbox())
        assertEquals(1, env.outbox.pending().size)
        assertTrue(env.backend.turns.isEmpty())
        env.outbox.resumeDispatch()
        assertEquals(1, env.repo.flushOutbox())
        assertTrue(env.outbox.pending().isEmpty())
    }

    @Test
    fun deleteMyData_pausesFlushSoSettingsSyncCannotUpload() = runBlocking {
        val env = TestEnv(online = false)
        consented(env, true)
        env.repo.sendOffline("What is V1?")
        assertEquals(1, env.outbox.pending().size)
        env.online = true
        env.backend.deleteDelayMs = 80
        env.backend.onDelete = {
            // Mimic Settings onResume flush while delete awaits the server.
            runBlocking {
                assertEquals(0, env.repo.flushOutbox())
            }
            assertEquals(1, env.outbox.pending().size)
            assertTrue(env.backend.turns.isEmpty())
        }
        env.repo.deleteMyData()
        assertTrue(env.outbox.pending().isEmpty())
        assertTrue(env.backend.turns.isEmpty())
        assertEquals(0, env.repo.flushOutbox())
    }

    @Test
    fun olderFailedVote_afterNewerOnlineSuccess_doesNotRequeue() = runBlocking {
        val env = TestEnv(online = true)
        consented(env, true)
        val msg = AletheiaChatMessage(
            id = "m-super",
            role = AletheiaChatMessage.Role.ASSISTANT,
            text = "answer",
            prompt = "prompt",
            source = AletheiaSource.OFFLINE,
            engine = AletheiaEngine.DETERMINISTIC
        )
        env.backend.onSubmitFeedback = { payload ->
            if (payload.rating == AletheiaFeedbackRating.BAD) {
                // Newer Good completes online while this older Bad call is still open.
                env.backend.onSubmitFeedback = null
                runBlocking {
                    env.repo.feedback(msg, AletheiaFeedbackRating.GOOD, null)
                }
                throw AletheiaError.Network("stale fail")
            }
        }
        val olderOutcome = env.repo.feedback(msg, AletheiaFeedbackRating.BAD, "bad")
        assertEquals(AletheiaRepository.FeedbackOutcome.SENT, olderOutcome)
        assertTrue(
            "superseded Bad must not sit in the outbox after Good succeeded online",
            env.outbox.pending().none {
                it.messageId == "m-super" && it.kind == AletheiaOutboxEntry.KIND_FEEDBACK
            }
        )
        assertEquals(AletheiaFeedbackRating.GOOD, env.backend.feedbacks.last().rating)
    }
}
