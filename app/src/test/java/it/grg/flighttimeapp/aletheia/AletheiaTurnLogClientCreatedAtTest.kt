package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * After delete-my-data, Functions keeps turn content only when the client sends
 * `clientCreatedAt` >= deletion time. Turns must carry the outbox creation time
 * (never flush/retry time).
 */
class AletheiaTurnLogClientCreatedAtTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()


    private val info = AletheiaClientInfo(
        appVersion = "1",
        appBuild = "1",
        aletheiaVersion = "test"
    )

    private fun consented(env: TestEnv) = runBlocking {
        env.prefs.consentAnswered = true
        env.prefs.trainingConsentGranted = true
        env.prefs.consentSyncPending = false
    }

    @Test
    fun logTurnPayload_includesClientCreatedAtWhenSet() {
        val turn = AletheiaTurnLog(
            messageId = "msg-turn",
            prompt = "q",
            answer = "a",
            mode = "offline",
            locale = "en",
            engine = AletheiaEngine.LOCAL_MODEL,
            clientCreatedAt = 1_700_000_000_100L
        )
        val payload = AletheiaPayloads.logTurn(turn, info)
        assertEquals(1_700_000_000_100L, payload["clientCreatedAt"])
    }

    @Test
    fun logTurnPayload_omitsClientCreatedAtWhenNull() {
        val turn = AletheiaTurnLog(
            "msg-legacy",
            "q",
            "a",
            "offline",
            "en",
            AletheiaEngine.LOCAL_MODEL
        )
        val payload = AletheiaPayloads.logTurn(turn, info)
        assertFalse(payload.containsKey("clientCreatedAt"))
        assertNull(turn.clientCreatedAt)
    }

    @Test
    fun outboxFlush_sendsCreatedAtMsAsClientCreatedAt() = runBlocking {
        val env = TestEnv()
        consented(env)
        val created = 1_700_000_000_200L
        env.outbox.enqueue(
            AletheiaOutboxEntry(
                messageId = "m-created",
                prompt = "p",
                answer = "a",
                source = "offline",
                createdAtMs = created,
                entryId = "e-created",
                uid = "uid-test",
                mode = "offline",
                locale = "en",
                engine = "offline"
            )
        )
        assertEquals(1, env.repo.flushOutbox())
        val logged = env.backend.turns.single()
        assertEquals(created, logged.clientCreatedAt)
        assertEquals(created, AletheiaPayloads.logTurn(logged, info)["clientCreatedAt"])
    }

    @Test
    fun temporaryFlushFailure_retryKeepsSameClientCreatedAt() = runBlocking {
        val env = TestEnv()
        consented(env)
        val created = 1_700_000_000_300L
        env.outbox.enqueue(
            AletheiaOutboxEntry(
                messageId = "m-retry",
                prompt = "p",
                answer = "a",
                source = "offline",
                createdAtMs = created,
                entryId = "e-retry",
                uid = "uid-test",
                mode = "offline",
                locale = "en",
                engine = "offline"
            )
        )
        env.backend.logTurnError = AletheiaError.Network("temporary")
        assertEquals(0, env.repo.flushOutbox())
        assertEquals(1, env.outbox.pendingCount())
        assertTrue(env.backend.turns.isEmpty())

        env.backend.logTurnError = null
        assertEquals(1, env.repo.flushOutbox())
        val logged = env.backend.turns.single()
        assertEquals(
            "retry must reuse creation time, not flush time",
            created,
            logged.clientCreatedAt
        )
        assertEquals(created, env.outbox.pending().firstOrNull()?.createdAtMs ?: created)
    }

    @Test
    fun legacyJsonWithoutCreatedAtMs_omitsClientCreatedAt() = runBlocking {
        val env = TestEnv()
        consented(env)
        // Gson defaults missing Long to 0 → must send null / omit field, never invent now().
        env.outboxStore.edit().putString(
            "entries",
            "[" +
                "{\"messageId\":\"old-no-ts\",\"prompt\":\"p\",\"answer\":\"a\"," +
                "\"source\":\"offline\",\"kind\":\"logTurn\"," +
                "\"mode\":\"offline\",\"locale\":\"en\",\"engine\":\"offline\"}" +
                "]"
        ).apply()
        val pending = env.outbox.pending().single()
        assertTrue(
            "legacy missing createdAtMs deserializes as <= 0, got ${pending.createdAtMs}",
            pending.createdAtMs <= 0L
        )
        assertEquals(1, env.repo.flushOutbox())
        val logged = env.backend.turns.single()
        assertNull(logged.clientCreatedAt)
        assertFalse(AletheiaPayloads.logTurn(logged, info).containsKey("clientCreatedAt"))
    }

    @Test
    fun clientCreatedAt_beforeAndAfterDeletionTimestamp() = runBlocking {
        val env = TestEnv()
        consented(env)
        val deletedAt = 1_700_000_000_500L
        val before = deletedAt - 60_000L
        val after = deletedAt + 60_000L
        env.outbox.enqueue(
            AletheiaOutboxEntry(
                messageId = "m-before",
                prompt = "p",
                answer = "a",
                source = "offline",
                createdAtMs = before,
                entryId = "e-before",
                uid = "uid-test"
            )
        )
        env.outbox.enqueue(
            AletheiaOutboxEntry(
                messageId = "m-after",
                prompt = "p2",
                answer = "a2",
                source = "offline",
                createdAtMs = after,
                entryId = "e-after",
                uid = "uid-test"
            )
        )
        assertEquals(2, env.repo.flushOutbox())
        val byId = env.backend.turns.associateBy { it.messageId }
        assertTrue(byId.getValue("m-before").clientCreatedAt!! < deletedAt)
        assertTrue(byId.getValue("m-after").clientCreatedAt!! >= deletedAt)
        assertEquals(before, AletheiaPayloads.logTurn(byId.getValue("m-before"), info)["clientCreatedAt"])
        assertEquals(after, AletheiaPayloads.logTurn(byId.getValue("m-after"), info)["clientCreatedAt"])
    }
}
