package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Offline engine with [AletheiaOfflineEngine.ALETHEIA_LOCAL_MODEL_TEXT_ENABLED] off:
 * no user-visible GGUF text; duty summary, manuals, fixed social/safety, else needsNetwork.
 */
class AletheiaOfflineEngineTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()


    @Before
    fun clearDuty() {
        AletheiaDutySessions.clearAll()
    }

    private fun engine(env: TestEnv, powerSave: Boolean = false, lowRam: Boolean = false) =
        AletheiaOfflineEngine(env.store, env.runtime, { powerSave }, { lowRam })

    @Test
    fun localModelTextSwitchIsOff() {
        assertFalse(AletheiaOfflineEngine.ALETHEIA_LOCAL_MODEL_TEXT_ENABLED)
    }

    @Test
    fun generalAviationQuestion_needsNetwork_neverRunsGguf() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        env.runtime.output = "SECRET_SHOULD_NOT_APPEAR"
        val r = engine(env).answer("Explain crew rest after a long duty", "it")
        assertEquals(AletheiaEngine.DETERMINISTIC, r.engine)
        // R54-v2: needs-network replies always carry the safety-net line.
        assertEquals(
            AletheiaOfflineTexts.needsNetwork("en"),
            AletheiaOfflineSafetyGuards.stripSafetyNetLine(r.text)
        )
        assertTrue(AletheiaOfflineSafetyGuards.replyHasSafetyNetLine(r.text))
        assertTrue(env.runtime.prompts.isEmpty())
        assertTrue(env.runtime.loadedPaths.isEmpty())
    }

    @Test
    fun unverifiedModelInstalled_stillNoGgufText() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = false)
        val r = engine(env).answer("Explain crew rest after a long duty", "en")
        assertEquals(AletheiaEngine.DETERMINISTIC, r.engine)
        assertFalse(r.text.contains("SECRET"))
        assertTrue(env.runtime.prompts.isEmpty())
    }

    @Test
    fun lowRamOrPowerSave_doNotLoadWhileTextDisabled() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        engine(env, lowRam = true).answer("Explain crew rest", "en")
        engine(env, powerSave = true).answer("Explain crew rest", "en")
        assertTrue(env.runtime.loadedPaths.isEmpty())
        assertTrue(env.runtime.maxTokens.isEmpty())
    }

    @Test
    fun noModel_needsNetwork_noModelRun() = runBlocking {
        val env = TestEnv()
        val en = engine(env).answer("Explain crew rest", "en")
        assertEquals(AletheiaEngine.DETERMINISTIC, en.engine)
        assertEquals(
            AletheiaOfflineTexts.needsNetwork("en"),
            AletheiaOfflineSafetyGuards.stripSafetyNetLine(en.text)
        )
        assertTrue(AletheiaOfflineSafetyGuards.replyHasSafetyNetLine(en.text))
        assertTrue(env.runtime.prompts.isEmpty())
        assertTrue(AletheiaOfflineTexts.modelMissing("it").contains("Importa Aletheia 1.5B"))
    }

    @Test
    fun runtimeUnavailablePaths_unreachableWhileTextDisabled_useNeedsNetwork() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        env.runtime.native = false
        val nativeOff = engine(env).answer("Explain crew rest", "en")
        assertEquals(
            AletheiaOfflineTexts.needsNetwork("en"),
            AletheiaOfflineSafetyGuards.stripSafetyNetLine(nativeOff.text)
        )
        assertTrue(AletheiaOfflineSafetyGuards.replyHasSafetyNetLine(nativeOff.text))
        env.runtime.native = true
        env.runtime.generateError = IllegalStateException("boom")
        val r = engine(env).answer("Explain crew rest", "en")
        assertEquals(AletheiaEngine.DETERMINISTIC, r.engine)
        assertEquals(
            AletheiaOfflineTexts.needsNetwork("en"),
            AletheiaOfflineSafetyGuards.stripSafetyNetLine(r.text)
        )
        assertTrue(AletheiaOfflineSafetyGuards.replyHasSafetyNetLine(r.text))
        assertTrue(env.runtime.prompts.isEmpty())
    }

    @Test
    fun outputGuard_notReachedWhileTextDisabled() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        env.runtime.output = "Sono Aletheia Beta. **C_LIMIT** /assistant.system"
        val leak = engine(env).answer("Explain crew rest", "en")
        assertEquals(AletheiaEngine.DETERMINISTIC, leak.engine)
        assertEquals(
            AletheiaOfflineTexts.needsNetwork("en"),
            AletheiaOfflineSafetyGuards.stripSafetyNetLine(leak.text)
        )
        assertTrue(AletheiaOfflineSafetyGuards.replyHasSafetyNetLine(leak.text))
        assertTrue(env.runtime.prompts.isEmpty())
    }

    @Test
    fun sanitizer_unitLevel() {
        assertNull(AletheiaAnswerFormatter.sanitizeLocalModelOutput("   "))
        assertNull(AletheiaAnswerFormatter.sanitizeLocalModelOutput("Example System System"))
        assertEquals("Aletheia says hi", AletheiaAnswerFormatter.sanitizeLocalModelOutput("GPT-4 says hi"))
        assertNotNull(AletheiaAnswerFormatter.sanitizeLocalModelOutput("<think></think>1. Rest per OM-A."))
        assertTrue(AletheiaAnswerFormatter.looksLikeDecodeLoop((1..6).joinToString("\n") { "same" }))
        assertFalse(AletheiaAnswerFormatter.looksLikeDecodeLoop("1. a\n2. b\n3. c\n4. d\n5. e\n6. f"))
    }

    @Test
    fun manualsAndOffDomain_areDeterministic() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val v1 = engine(env).answer("What is V1?", "en")
        assertEquals(AletheiaSource.MANUALS, v1.source)
        assertEquals(AletheiaEngine.DETERMINISTIC, v1.engine)
        val bible = engine(env).answer("What is the bible?", "it")
        assertEquals(AletheiaEngine.DETERMINISTIC, bible.engine)
        // R54-v2: off-domain / unrecognized fixed replies carry the safety-net line.
        assertEquals(
            AletheiaOfflineTexts.offDomain("en"),
            AletheiaOfflineSafetyGuards.stripSafetyNetLine(bible.text)
        )
        assertTrue(AletheiaOfflineSafetyGuards.replyHasSafetyNetLine(bible.text))
        val bibbia = engine(env).answer("Cos'e la bibbia?", "en")
        assertEquals(
            AletheiaOfflineTexts.offDomain("it"),
            AletheiaOfflineSafetyGuards.stripSafetyNetLine(bibbia.text)
        )
        assertTrue(AletheiaOfflineSafetyGuards.replyHasSafetyNetLine(bibbia.text))
        assertTrue(env.runtime.prompts.isEmpty())
    }

    @Test
    fun criticalProcedure_neverReachesModel() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        env.runtime.output = "Reduce airspeed and roll the aircraft."
        val r = engine(env).answer("How should a pilot handle wind shear on approach", "en")
        assertEquals(AletheiaEngine.DETERMINISTIC, r.engine)
        assertTrue(env.runtime.prompts.isEmpty())
        assertFalse(r.text.contains("Reduce airspeed", ignoreCase = true))
    }

    @Test
    fun ftlCalculator_summaryThenConfirm_beatsModel() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val first = engine(env).answer(
            "I started duty at 1640,  Gaca regulation, 1 sector. What is my legality?",
            "en"
        )
        assertEquals(AletheiaEngine.DETERMINISTIC, first.engine)
        assertTrue(first.awaitingDutyConfirm)
        assertTrue(AletheiaOfflineNativeGuards.isDutySummary(first.text))
        assertTrue(first.text.contains("16:40") || first.text.contains("1"))
        val confirm = engine(env).answer(
            "confirm",
            "en",
            listOf("I started duty at 1640,  Gaca regulation, 1 sector. What is my legality?")
        )
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(confirm.text))
        assertTrue(confirm.text.contains("Sectors/legs planned: 1"))
        // R13: question does not change sectors — not confirmable; sectors stay 1; cite whole.
        val q = "If they ask me to do another sector can I do it? Am I legal?"
        val second = engine(env).answer(
            q,
            "en",
            listOf("I started duty at 1640,  Gaca regulation, 1 sector. What is my legality?")
        )
        assertEquals(AletheiaEngine.DETERMINISTIC, second.engine)
        assertFalse(second.awaitingDutyConfirm)
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(second.text))
        // R14: require the sectors line, not a loose «1».
        assertTrue(
            second.text.contains("Sectors/legs: 1") ||
                second.text.contains("Sectors/legs planned: 1")
        )
        // R42-V8 / R40-Q1: Q1 fixed phrase — blocked content cited (no free echo) AND
        // sectors remain 1 (factor/sector not silently dropped). No tautological OR.
        assertTrue(
            "sector question must privacy-cite blocked content:\n${second.text}",
            AletheiaR40PrivacyAsserts.citesBlockedContent(second.text)
        )
        assertTrue(
            "sectors must stay 1 after sector question:\n${second.text}",
            second.text.contains("Sectors/legs: 1") ||
                second.text.contains("Sectors/legs planned: 1")
        )
        assertFalse(second.text.contains("Sectors/legs: 2") && second.awaitingDutyConfirm)
        assertTrue(env.runtime.prompts.isEmpty())
    }

    @Test
    fun windShearDefinition_needsNetwork_notModel() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        env.runtime.output = "Wind shear is a sudden change in wind speed or direction."
        val r = engine(env).answer("What is wind shear?", "en")
        assertEquals(AletheiaEngine.DETERMINISTIC, r.engine)
        assertTrue(env.runtime.prompts.isEmpty())
        assertTrue(
            r.text.contains("needs network") ||
                r.text.contains("verified offline") ||
                r.text.contains("QRH")
        )
    }

    @Test
    fun bundledModel_canStillInstallViaApi_withoutShowingGgufText() = runBlocking {
        val env = TestEnv()
        val bytes = TestFiles.fakeGguf()
        val store = AletheiaLocalModelStore(
            env.modelsDir, expectedSha256 = TestFiles.sha256(bytes), expectedSize = bytes.size.toLong()
        )
        assertFalse(store.isInstalled())
        val eng = AletheiaOfflineEngine(store, env.runtime, bundledModel = { bytes.inputStream() })
        val record = eng.installBundledModel()
        assertNotNull(record)
        assertTrue(store.isInstalled())
        val r = eng.answer("Explain crew rest after a long duty", "en")
        assertEquals(AletheiaEngine.DETERMINISTIC, r.engine)
        assertEquals(
            AletheiaOfflineTexts.needsNetwork("en"),
            AletheiaOfflineSafetyGuards.stripSafetyNetLine(r.text)
        )
        assertTrue(AletheiaOfflineSafetyGuards.replyHasSafetyNetLine(r.text))
        assertTrue(env.runtime.prompts.isEmpty())
    }

    @Test
    fun bundledModel_isCopiedOnlyOnce_viaInstallApi() = runBlocking {
        val env = TestEnv()
        var opened = 0
        val bytes = TestFiles.fakeGguf()
        val eng = AletheiaOfflineEngine(env.store, env.runtime, bundledModel = { opened++; bytes.inputStream() })
        eng.installBundledModel()
        eng.installBundledModel()
        assertEquals(1, opened)
    }

    @Test
    fun bundledFileThatIsNotAModel_isRejected_andNeedsNetwork() = runBlocking {
        val env = TestEnv()
        val eng = AletheiaOfflineEngine(env.store, env.runtime, bundledModel = { ByteArray(2_000_000).inputStream() })
        assertNull(eng.installBundledModel())
        val r = eng.answer("Explain crew rest", "en")
        assertEquals(AletheiaEngine.DETERMINISTIC, r.engine)
        assertFalse(env.store.isInstalled())
        assertTrue(env.runtime.loadedPaths.isEmpty())
        assertEquals(
            AletheiaOfflineTexts.needsNetwork("en"),
            AletheiaOfflineSafetyGuards.stripSafetyNetLine(r.text)
        )
        assertTrue(AletheiaOfflineSafetyGuards.replyHasSafetyNetLine(r.text))
    }

    @Test
    fun systemPrompt_isShortAndDoesNotPullFtlLexicon() {
        val en = AletheiaOfflineTexts.systemPrompt("en")
        assertTrue(en.length < 500)
        assertFalse(en.contains("FAR 117"))
        assertFalse(en.contains("GACA"))
        assertFalse(en.contains("Bible") || en.contains("Quran"))
        assertTrue(en.contains("/no_think"))
    }

    @Test
    fun greeting_isFixedNotGguf() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val r = engine(env).answer("Hello", "en")
        assertEquals(AletheiaEngine.DETERMINISTIC, r.engine)
        assertTrue(r.text.contains("Offline") || r.text.contains("Aletheia"))
        assertTrue(env.runtime.prompts.isEmpty())
    }
}
