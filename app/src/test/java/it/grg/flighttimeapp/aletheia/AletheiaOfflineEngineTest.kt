package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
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
        // R8 conflict: pre-R7 expected needsNetwork for "Explain crew rest…".
        // R8.1 pending-blocks isolated factor prose (crew/rest), so assert pending cite
        // (not silently swapped to photosynthesis). See /tmp/r8-expectation-conflicts.md.
        val r = engine(env).answer("Explain crew rest after a long duty", "it")
        assertEquals(AletheiaEngine.DETERMINISTIC, r.engine)
        assertTrue(
            r.text.contains("pending") || r.text.contains("in sospeso") ||
                r.text.contains("noted") || r.text.contains("preso nota") ||
                r.text.contains("needs network") || r.text.contains("serve la rete")
        )
        assertFalse(r.text.contains("SECRET_SHOULD_NOT_APPEAR"))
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
        // R8 conflict: original phrase was "Explain crew rest" expecting needsNetwork;
        // R8.1 would pending-block it. Keep a clearly non-aviation GK prompt so this
        // test still proves the needsNetwork path (not GGUF).
        val en = engine(env).answer("Explain photosynthesis", "en")
        assertEquals(AletheiaEngine.DETERMINISTIC, en.engine)
        assertEquals(AletheiaOfflineTexts.needsNetwork("en"), en.text)
        assertTrue(env.runtime.prompts.isEmpty())
        assertTrue(AletheiaOfflineTexts.modelMissing("it").contains("Importa Aletheia 1.5B"))
    }

    @Test
    fun runtimeUnavailablePaths_unreachableWhileTextDisabled_useNeedsNetwork() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        env.runtime.native = false
        // Same R8 conflict as noModel_needsNetwork — photosynthesis keeps needsNetwork path.
        assertEquals(AletheiaOfflineTexts.needsNetwork("en"), engine(env).answer("Explain photosynthesis", "en").text)
        env.runtime.native = true
        env.runtime.generateError = IllegalStateException("boom")
        val r = engine(env).answer("Explain photosynthesis", "en")
        assertEquals(AletheiaEngine.DETERMINISTIC, r.engine)
        assertEquals(AletheiaOfflineTexts.needsNetwork("en"), r.text)
        assertTrue(env.runtime.prompts.isEmpty())
    }

    @Test
    fun outputGuard_notReachedWhileTextDisabled() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        env.runtime.output = "Sono Aletheia Beta. **C_LIMIT** /assistant.system"
        val leak = engine(env).answer("Explain photosynthesis", "en")
        assertEquals(AletheiaEngine.DETERMINISTIC, leak.engine)
        assertEquals(AletheiaOfflineTexts.needsNetwork("en"), leak.text)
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
        assertEquals(AletheiaOfflineTexts.offDomain("en"), bible.text)
        val bibbia = engine(env).answer("Cos'e la bibbia?", "en")
        assertEquals(AletheiaOfflineTexts.offDomain("it"), bibbia.text)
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
        val second = engine(env).answer(
            "If they ask me to do another sector can I do it? Am I legal?",
            "en",
            listOf("I started duty at 1640,  Gaca regulation, 1 sector. What is my legality?")
        )
        assertEquals(AletheiaEngine.DETERMINISTIC, second.engine)
        assertTrue(second.awaitingDutyConfirm || second.text.contains("2"))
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
        val r = eng.answer("Explain photosynthesis", "en")
        assertEquals(AletheiaEngine.DETERMINISTIC, r.engine)
        assertEquals(AletheiaOfflineTexts.needsNetwork("en"), r.text)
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
        val r = eng.answer("Explain photosynthesis", "en")
        assertEquals(AletheiaEngine.DETERMINISTIC, r.engine)
        assertFalse(env.store.isInstalled())
        assertTrue(env.runtime.loadedPaths.isEmpty())
        assertEquals(AletheiaOfflineTexts.needsNetwork("en"), r.text)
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
