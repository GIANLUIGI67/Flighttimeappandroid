package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regression locks for the adversarial checklist items. */
class AletheiaAdversarialFixesTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()


    private fun consented(env: TestEnv, granted: Boolean = true) = runBlocking {
        env.prefs.consentAnswered = true
        env.prefs.trainingConsentGranted = granted
        env.prefs.consentSyncPending = false
    }

    @Test
    fun defaultMaxTokens_is320_not220() {
        assertEquals(
            "DEFAULT_MAX_TOKENS must stay 320 (raised from 220); do not silently revert",
            320,
            AletheiaLlamaRuntime.DEFAULT_MAX_TOKENS
        )
    }

    @Test
    fun brandPrefix_stripsAletheiaBetaHere_variant() {
        val cleaned = AletheiaAnswerFormatter.sanitizeLocalModelOutput(
            "Aletheia Beta here. Crosswind landings need practice."
        )
        assertNotNull(cleaned)
        assertFalse(cleaned!!.startsWith("Aletheia", ignoreCase = true))
        assertTrue(cleaned.contains("Crosswind"))
        // Removing `(?:\\s+here)?` from brandPrefixRegex must fail: a leading "here." remains.
        val raw = "Aletheia Beta here. More text."
        val again = AletheiaAnswerFormatter.sanitize(raw, forOnline = false)
        assertFalse(again.contains("Aletheia Beta here", ignoreCase = true))
        assertFalse(
            "brandPrefixRegex must consume optional 'here' (do not leave a leading here.), got:\n$again",
            again.lowercase().trimStart().startsWith("here")
        )
    }

    @Test
    fun trimIncomplete_preservesNewlines_andKeepsClosingParenQuote() {
        val withParen = AletheiaAnswerFormatter.trimIncompleteTrailingSentence(
            "First sentence. See the QRH (A320)"
        )
        assertTrue("expected to keep closing paren, got:\n$withParen", withParen.endsWith(")"))
        val withQuote = AletheiaAnswerFormatter.trimIncompleteTrailingSentence(
            "First sentence. He said \"check the AFM\""
        )
        assertTrue(
            "expected to keep closing quote, got:\n$withQuote",
            withQuote.trimEnd().endsWith('"')
        )
        val multiline = "Line one complete.\nLine two complete.\nTrailing fragment without end"
        val trimmed = AletheiaAnswerFormatter.trimIncompleteTrailingSentence(multiline)
        assertTrue(
            "must keep newline between complete sentences, got:\n$trimmed",
            trimmed.contains('\n')
        )
        assertFalse(trimmed.contains("Trailing fragment"))
    }

    @Test
    fun mapFunctionsError_retainsCode_andInvalidArgumentIsPermanentShape() {
        val err = AletheiaApi.mapFunctionsError("INVALID_ARGUMENT", "Malformed rating")
        assertTrue(err is AletheiaError.Backend)
        val backend = err as AletheiaError.Backend
        assertEquals("INVALID_ARGUMENT", backend.code)
        assertTrue(backend.message!!.contains("Malformed"))

        val unavailable = AletheiaApi.mapFunctionsError("UNAVAILABLE", "try later") as AletheiaError.Backend
        assertEquals("UNAVAILABLE", unavailable.code)
    }

    @Test
    fun questionLanguage_beatsPhoneLocale_forFixedTexts() {
        assertEquals(
            "en",
            AletheiaOfflineSafetyGuards.questionLang(
                AletheiaOfflineSafetyGuards.normalize("What is a NOTAM?"),
                "it"
            )
        )
        assertEquals(
            "it",
            AletheiaOfflineSafetyGuards.questionLang(
                AletheiaOfflineSafetyGuards.normalize("Ciao, cos'e un NOTAM?"),
                "en"
            )
        )
        assertEquals(
            "it",
            AletheiaOfflineSafetyGuards.questionLang(
                AletheiaOfflineSafetyGuards.normalize("Cos'e' un NOTAM?"),
                "en"
            )
        )
    }

    @Test
    fun feedbackPayload_includesClientCreatedAt() {
        val fb = AletheiaFeedbackPayload(
            messageId = "m12345678",
            rating = AletheiaFeedbackRating.GOOD,
            note = null,
            prompt = "p",
            answer = "a",
            mode = "offline",
            locale = "en",
            engine = AletheiaEngine.DETERMINISTIC,
            clientCreatedAt = 1_700_000_000_000L
        )
        val payload = AletheiaPayloads.feedback(
            fb,
            AletheiaClientInfo(
                appVersion = "1",
                appBuild = "1",
                aletheiaVersion = "test"
            )
        )
        assertEquals(1_700_000_000_000L, payload["clientCreatedAt"])
    }

    @Test
    fun outboxDroppedDueToCap_isCounted() = runBlocking {
        val env = TestEnv()
        consented(env)
        repeat(AletheiaOutbox.MAX_ITEMS + 3) { i ->
            env.outbox.enqueue(
                AletheiaOutboxEntry(
                    messageId = "m$i",
                    prompt = "p",
                    answer = "a",
                    source = "offline",
                    createdAtMs = i.toLong(),
                    entryId = "e$i",
                    uid = "uid-test"
                )
            )
        }
        assertEquals(AletheiaOutbox.MAX_ITEMS, env.outbox.pendingCount())
        assertEquals(3, env.outbox.droppedDueToCapCount())
    }

    @Test
    fun generationLimit_shortensInsteadOfRequiringFullBudget() {
        // Prompt of 900 on n_ctx 1024 with maxTokens 320 → stop at 1024, not refuse.
        assertEquals(1024, AletheiaLlamaRuntime.generationLimit(900, 320, 1024))
        assertEquals(1024, AletheiaLlamaRuntime.generationLimit(1000, 320, 1024))
    }

    @Test
    fun clearStorage_whileFlushMutexBusy_stillWipes() = runBlocking {
        val env = TestEnv(online = false)
        consented(env)
        env.repo.sendOffline("What is V1?")
        assertEquals(1, env.outbox.pendingCount())
        // Simulate Application/Settings race: clear without holding flush (busy path).
        env.outbox.abortFlush()
        env.outbox.clearStorage()
        assertTrue(env.outbox.pending().isEmpty())
        assertEquals(0, env.outbox.droppedDueToCapCount())
    }
}
