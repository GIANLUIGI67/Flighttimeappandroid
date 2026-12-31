package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test

/** Spec B: no GGUF user text; fixed greetings/thanks/app/network; manuals only on clear match. */
class AletheiaOfflineFixedPathTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()


    private lateinit var runtime: FakeRuntime
    private lateinit var engine: AletheiaOfflineEngine

    @Before
    fun setUp() {
        AletheiaDutySessions.clearAll()
        runtime = FakeRuntime(output = "SECRET_GGUF_SHOULD_NOT_APPEAR")
        engine = AletheiaOfflineEngine(
            store = AletheiaLocalModelStore(TestFiles.tempDir("aletheia-fixed")),
            runtime = runtime
        )
    }

    @After
    fun tearDownTemps() {
        TestFiles.cleanupAll()
        AletheiaDutySessions.clearAll()
    }

    @Test
    fun localModelTextSwitchIsOff() {
        assertFalse(AletheiaOfflineEngine.ALETHEIA_LOCAL_MODEL_TEXT_ENABLED)
    }

    @Test
    fun ggufNeverShownForGeneralQuestion() = runBlocking {
        val r = engine.answer("Tell me a fun fact about rivers", "en")
        assertEquals(AletheiaEngine.DETERMINISTIC, r.engine)
        assertFalse(r.text.contains("SECRET_GGUF"))
        assertTrue(
            r.text.contains("needs network") || r.text.contains("serve la rete") ||
                r.text.contains("Offline")
        )
        assertTrue(runtime.prompts.isEmpty())
    }

    @Test
    fun greetingUsesFixedText() = runBlocking {
        val r = engine.answer("Hello", "en")
        assertEquals(AletheiaEngine.DETERMINISTIC, r.engine)
        assertTrue(r.text.contains("Offline") || r.text.contains("Aletheia"))
        assertTrue(runtime.prompts.isEmpty())
    }

    @Test
    fun thanksUsesFixedText() = runBlocking {
        val r = engine.answer("Thanks", "en")
        assertTrue(r.text.lowercase().contains("welcome") || r.text.lowercase().contains("prego"))
        assertTrue(runtime.prompts.isEmpty())
    }

    @Test
    fun appUseUsesFixedTextFromCodeFeatures() = runBlocking {
        val r = engine.answer("What can you do?", "en")
        assertTrue(r.text.contains("FTL") || r.text.contains("Offline"))
        assertTrue(r.text.contains("Online") || r.text.contains("Settings") || r.text.contains("manuals"))
        assertTrue(runtime.prompts.isEmpty())
    }

    @Test
    fun manualsCardStillReturnedOnClearKeyword() = runBlocking {
        val r = engine.answer("What is V1 decision speed?", "en")
        assertTrue(r.text.contains("V1"))
        assertEquals(AletheiaSource.MANUALS, r.source)
        assertTrue(runtime.prompts.isEmpty())
    }

    @Test
    fun italianNeedsNetwork() = runBlocking {
        val r = engine.answer("Spiegami la fotosintesi in dettaglio", "it")
        assertTrue(
            "expected needs-network or off-domain, got:\n${r.text}",
            r.text.contains("serve la rete") || r.text.contains("Offline") ||
                r.text.contains("rete") || r.text.contains("Online")
        )
        assertTrue(runtime.prompts.isEmpty())
    }

    @Test
    fun dutySummarySetsAwaitingConfirmOnEngine() = runBlocking {
        val r = engine.answer("GACA report time 06:00, 2 sectors", "en")
        assertTrue(r.awaitingDutyConfirm)
        assertTrue(AletheiaOfflineNativeGuards.isDutySummary(r.text))
        assertEquals(AletheiaEngine.DETERMINISTIC, r.engine)
    }
}
