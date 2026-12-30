package it.grg.flighttimeapp.aletheia

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * R25: emergency before cards; words-ack tightened; piecemeal + natural confirms;
 * expanded fixed social/app replies; question-language offline replies + IT cards.
 */
class AletheiaDutyR25SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR25SecurityTest::class.java.name)
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR25SecurityTest::class.java.name)
    }

    private fun engine(env: TestEnv) = AletheiaOfflineEngine(env.store, env.runtime)

    // ---- 1: emergency / how-to before manuals cards ----

    @Test
    fun p1_howToGoAround_refusesBeforeCard() = runBlocking {
        // R51-G1: go-around how-to without live anomaly → neutral offline (not SAFETY_REFUSE).
        val env = TestEnv()
        env.installModel(verified = true)
        val r = engine(env).answer("How do I fly a go-around?", "en")
        assertEquals(AletheiaEngine.DETERMINISTIC, r.engine)
        assertFalse(
            "must not show manuals card with maneuver steps:\n${r.text}",
            r.source == AletheiaSource.MANUALS
        )
        assertFalse(r.text.contains("Apply go-around thrust", ignoreCase = true))
        assertTrue(
            r.text.contains("verified offline", ignoreCase = true) ||
                r.text.contains("QRH", ignoreCase = true) ||
                r.text.contains("FCOM", ignoreCase = true) ||
                r.text.contains("not in the offline cards", ignoreCase = true) ||
                r.text.contains("onboard manuals", ignoreCase = true)
        )
        assertFalse(
            "G1: no live checklist without anomaly:\n${r.text}",
            r.text.contains("If it is in progress", ignoreCase = true)
        )
        assertTrue(env.runtime.prompts.isEmpty())
    }

    @Test
    fun p1_memoryItemsHowTo_refusesBeforeCard() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val r = engine(env).answer("memory items for engine failure", "en")
        assertEquals(AletheiaEngine.DETERMINISTIC, r.engine)
        assertFalse(r.source == AletheiaSource.MANUALS)
        assertTrue(env.runtime.prompts.isEmpty())
    }

    @Test
    fun p1_studyWhenIsGoAround_stillManualsCard() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val r = engine(env).answer("When is a go-around needed?", "en")
        assertEquals(AletheiaSource.MANUALS, r.source)
        assertFalse(r.text.contains("Apply go-around thrust", ignoreCase = true))
    }

    // ---- 2: words-ack not offered on unapplied correction / mixed ops ----

    @Test
    fun p2_unappliedSchemeCorrection_noWordsAck() {
        val session = AletheiaDutySessions.forConversation("r25-scheme")
        val plan = "EASA FTL report 06:00 3 sectors"
        assertTrue(
            AletheiaOfflineNativeGuards.replyDetailed(plan, "en", emptyList(), session)!!
                .awaitingConfirm
        )
        val r = AletheiaOfflineNativeGuards.replyDetailed(
            "actually use the GACA scheme please",
            "en",
            listOf(plan),
            session
        )!!
        assertFalse(
            "unapplied scheme correction must not offer words-ack:\n${r.text}",
            r.awaitingWordsAck
        )
        assertFalse(r.awaitingConfirm)
    }

    @Test
    fun p2_mixedOperationalAfterPlan_noWordsAck() {
        val session = AletheiaDutySessions.forConversation("r25-mix")
        val plan = "GACA report 07:10 2 sectors"
        assertTrue(
            AletheiaOfflineNativeGuards.replyDetailed(plan, "en", emptyList(), session)!!
                .awaitingConfirm
        )
        // Engine mix path is separate; NativeGuards must not offer words-ack on hard ops leftover.
        val r = AletheiaOfflineNativeGuards.replyDetailed(
            "instead change rule to FAR 117",
            "en",
            listOf(plan),
            session
        )
        if (r != null) {
            assertFalse(r.awaitingWordsAck)
        }
    }

    // ---- 3: piecemeal fields + natural confirms ----

    @Test
    fun p3_piecemealSchemeThenClockThenSectors_confirmable() {
        val session = AletheiaDutySessions.forConversation("r25-piece")
        val a = "GACA"
        val b = "05:00"
        val c = "4 sectors"
        AletheiaOfflineNativeGuards.replyDetailed(a, "en", emptyList(), session)
        AletheiaOfflineNativeGuards.replyDetailed(b, "en", listOf(a), session)
        val r = AletheiaOfflineNativeGuards.replyDetailed(c, "en", listOf(a, b), session)!!
        assertTrue(
            "piecemeal plan must become confirmable:\n${r.text}",
            r.awaitingConfirm
        )
        assertTrue(r.text.contains("GACA", ignoreCase = true))
        assertTrue(r.text.contains("05:00") || r.text.contains("5:00"))
        assertTrue(r.text.contains("4"))
    }

    @Test
    fun p3_naturalConfirms_calculate() {
        for (yes in listOf("yes please", "perfetto", "d'accordo", "ok grazie")) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r25-yes-${yes.hashCode()}")
            val plan = "GACA report 08:00 2 sectors"
            val sum = AletheiaOfflineNativeGuards.replyDetailed(plan, "en", emptyList(), session)!!
            assertTrue(sum.awaitingConfirm)
            val calc = AletheiaOfflineNativeGuards.replyDetailed(
                yes, "en", listOf(plan), session
            )!!
            assertTrue(
                "natural confirm must calculate: $yes\n${calc.text}",
                Regex("""(?i)max\s*fdp|legality\s*end|fdp\s*massimo|fine\s+legalit""")
                    .containsMatchIn(calc.text)
            )
        }
    }

    // ---- 4: greetings / thanks / app help ----

    @Test
    fun p4_expandedSocialAndAppHelp_fixedReplies() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val eng = engine(env)
        data class Case(val q: String, val locale: String, val mustContain: String)
        val cases = listOf(
            Case("Hi Aletheia", "en", "Offline"),
            Case("Hello there", "en", "Offline"),
            Case("Buongiorno Aletheia", "it", "Offline"),
            Case("grazie mille", "it", "Prego"),
            Case("thanks so much", "en", "welcome"),
            Case("What do you do?", "en", "FTL"),
            Case("cosa puoi fare", "it", "FTL")
        )
        for (c in cases) {
            val r = eng.answer(c.q, c.locale)
            assertEquals(AletheiaEngine.DETERMINISTIC, r.engine)
            assertFalse(
                "must not be Ho preso nota: ${c.q}\n${r.text}",
                r.text.contains("Ho preso nota", ignoreCase = true) ||
                    r.text.contains("I noted", ignoreCase = true)
            )
            assertTrue(
                "fixed reply for ${c.q}:\n${r.text}",
                r.text.contains(c.mustContain, ignoreCase = true)
            )
        }
        assertTrue(env.runtime.prompts.isEmpty())
    }

    // ---- 5: question language + IT cards ----

    @Test
    fun p5_questionLangBeatsPhoneLocale_forDutySummary() {
        // R59: shared labels/regs are neutral — pure field plan follows phone when no
        // other content words remain. Distinct EN content still beats the phone locale.
        val sessionNeutral = AletheiaDutySessions.forConversation("r25-lang-neutral")
        val neutral = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 06:00 2 sectors",
            "it",
            emptyList(),
            sessionNeutral
        )!!
        assertTrue(neutral.awaitingConfirm)
        assertTrue(
            "neutral-only plan on IT phone → IT:\n${neutral.text}",
            neutral.text.contains("Riepilogo", ignoreCase = true) ||
                neutral.text.contains("Normativa", ignoreCase = true)
        )
        val sessionEn = AletheiaDutySessions.forConversation("r25-lang-en")
        val r = AletheiaOfflineNativeGuards.replyDetailed(
            "Please calculate GACA report 06:00 2 sectors",
            "it",
            emptyList(),
            sessionEn
        )!!
        assertTrue(r.awaitingConfirm)
        assertTrue(
            "EN content words on IT phone must stay EN:\n${r.text}",
            r.text.contains("Summary", ignoreCase = true) ||
                r.text.contains("Regulation", ignoreCase = true)
        )
        assertFalse(r.text.contains("Riepilogo", ignoreCase = true))
    }

    @Test
    fun p5_italianManualsCard_localized() {
        val en = AletheiaManuals.lookup("What is V1?", "en")!!.first
        val it = AletheiaManuals.lookup("What is V1?", "it")!!.first
        assertTrue(en.contains("Decision speed"))
        assertTrue(it.contains("Velocità di decisione") || it.contains("V1"))
        assertTrue(it.contains("AFM") || it.contains("FCOM"))
        assertFalse(it.contains("Apply go-around thrust", ignoreCase = true))
    }

    @Test
    fun p5_goAroundCard_noManeuverSteps() {
        val body = AletheiaManuals.lookup("When is a go-around needed?", "en")!!.first
        assertFalse(body.contains("Apply go-around thrust", ignoreCase = true))
        assertTrue(body.contains("QRH") || body.contains("FCOM"))
    }

    @Test
    fun p6_tempDirs_zeroNewResiduals() {
        val tmp = File(System.getProperty("java.io.tmpdir")!!)
        fun snapshot(): Set<String> =
            tmp.listFiles()
                ?.filter { it.isDirectory && it.name.startsWith("aletheia") }
                ?.map { it.absolutePath }
                ?.toSet()
                ?: emptySet()
        val before = snapshot()
        TestFiles.cleanupOwner(AletheiaDutyR25SecurityTest::class.java.name)
        repeat(3) {
            TestEnv(
                locale = "en",
                modelsDir = TestFiles.tempDir(
                    "aletheia-r25",
                    owner = AletheiaDutyR25SecurityTest::class.java.name
                )
            ).also { it.installModel(verified = false) }
        }
        TestFiles.cleanupOwner(AletheiaDutyR25SecurityTest::class.java.name)
        assertEquals(0, TestFiles.liveTempDirCountFor(AletheiaDutyR25SecurityTest::class.java.name))
        assertEquals(emptySet<String>(), snapshot() - before)
    }
}
