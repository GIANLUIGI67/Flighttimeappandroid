package it.grg.flighttimeapp.aletheia

import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * R23: clean EN «no, switch/use/change to X» apply; idiomatic «no switch/need…» stay blocked;
 * total-sector forms; «What is my maximum FDP?»; non-duty tire/wind stays OTHER.
 */
class AletheiaDutyR23SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR23SecurityTest::class.java.name)
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR23SecurityTest::class.java.name)
    }

    // ---- 1: clean EN regulation corrections with «no,» / «no sorry,» ----

    @Test
    fun p1_cleanNoCommaSwitchUseChange_apply() {
        val cases = listOf(
            "no, switch to EASA FTL" to "EASA",
            "no, switch to FAR 117" to "FAR",
            "no, switch to GACA" to "GACA",
            "no sorry, switch to EASA FTL" to "EASA",
            "no wait, switch to GACA" to "GACA",
            "no, use FAR 117" to "FAR",
            "no sorry, use GACA" to "GACA",
            "no, change to EASA FTL" to "EASA",
            "no, change to GACA" to "GACA"
        )
        for ((corr, scheme) in cases) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r23-sw-${corr.hashCode()}")
            val plan = when {
                scheme.contains("EASA", ignoreCase = true) -> "GACA report 10:00 2 sectors"
                scheme.contains("GACA", ignoreCase = true) -> "EASA FTL report 06:00 3 sectors"
                else -> "GACA report 08:00 2 sectors"
            }
            AletheiaOfflineNativeGuards.replyDetailed(plan, "en", emptyList(), session)
            val r = AletheiaOfflineNativeGuards.replyDetailed(corr, "en", listOf(plan), session)!!
            assertTrue(
                "clean no-correction must confirm: $corr\n${r.text}",
                r.awaitingConfirm
            )
            assertTrue(
                "must show $scheme: $corr\n${r.text}",
                r.text.contains(scheme, ignoreCase = true)
            )
            assertFalse(r.awaitingWordsAck)
        }
    }

    @Test
    fun p1_idiomaticNoSwitch_stillBlocked() {
        val blocked = listOf(
            "no switch to GACA",
            "no change to EASA FTL",
            "no switching to FAR 117",
            "no need to switch to GACA",
            "no reason to switch to EASA FTL",
            "no point switching to GACA",
            "no, no need to switch to FAR 117",
            "no, don't switch to GACA",
            "no use switching to EASA FTL"
        )
        for (neg in blocked) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r23-idiom-${neg.hashCode()}")
            val plan = "EASA FTL report 06:00 3 sectors"
            AletheiaOfflineNativeGuards.replyDetailed(plan, "en", emptyList(), session)
            val r = AletheiaOfflineNativeGuards.replyDetailed(neg, "en", listOf(plan), session)!!
            assertFalse("idiomatic must not confirm: $neg\n${r.text}", r.awaitingConfirm)
            assertFalse("idiomatic must not offer tap: $neg", r.awaitingWordsAck)
            val yes = AletheiaOfflineNativeGuards.replyDetailed(
                "yes", "en", listOf(plan, neg), session
            )
            val yesText = yes?.text.orEmpty()
            val calculated = Regex("""(?i)max\s*fdp|legality\s*end""").containsMatchIn(yesText)
            if (calculated) {
                assertTrue(
                    "yes must keep EASA after: $neg\n$yesText",
                    yesText.contains("EASA", ignoreCase = true)
                )
            }
        }
    }

    // ---- 2: sector total forms ----

    @Test
    fun p2_totalSectorForms_apply() {
        val cases = listOf(
            "no, total 6 sectors" to 6,
            "no, 5 sectors in total" to 5,
            "no, in total 4 sectors" to 4,
            "no, 3 sectors total" to 3
        )
        for ((corr, n) in cases) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r23-tot-${corr.hashCode()}")
            val plan = "GACA report 10:00 2 sectors"
            AletheiaOfflineNativeGuards.replyDetailed(plan, "en", emptyList(), session)
            val r = AletheiaOfflineNativeGuards.replyDetailed(corr, "en", listOf(plan), session)!!
            assertTrue("total form must confirm: $corr\n${r.text}", r.awaitingConfirm)
            assertTrue(
                "must show $n: $corr\n${r.text}",
                r.text.contains("$n")
            )
        }
    }

    // ---- 2b: R24 «no, it's N sectors» contraction ----

    @Test
    fun p2b_noItsNSectors_apply() {
        val cases = listOf(
            "no, it's 5 sectors" to 5,
            "no, it's 5 legs" to 5,
            "no sorry, it's 6 sectors" to 6,
            "no, it is 4 sectors" to 4
        )
        for ((corr, n) in cases) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r24-its-${corr.hashCode()}")
            val plan = "GACA report 10:00 2 sectors"
            AletheiaOfflineNativeGuards.replyDetailed(plan, "en", emptyList(), session)
            val r = AletheiaOfflineNativeGuards.replyDetailed(corr, "en", listOf(plan), session)!!
            assertTrue("it's-form must confirm: $corr\n${r.text}", r.awaitingConfirm)
            assertTrue(
                "must show sectors $n: $corr\n${r.text}",
                r.text.contains("$n")
            )
            assertFalse(r.awaitingWordsAck)
        }
    }

    // ---- 3: What is my maximum FDP? ----

    @Test
    fun p3_whatIsMyMaximumFdp_followUp_confirmable() {
        AletheiaDutySessions.clearAll()
        val session = AletheiaDutySessions.forConversation("r23-maxfdp")
        val plan = "GACA report 07:10 2 sectors"
        assertTrue(
            AletheiaOfflineNativeGuards.replyDetailed(plan, "en", emptyList(), session)!!
                .awaitingConfirm
        )
        val ask = AletheiaOfflineNativeGuards.replyDetailed(
            "What is my maximum FDP?", "en", listOf(plan), session
        )!!
        assertTrue(
            "What is my maximum FDP? must stay confirmable:\n${ask.text}",
            ask.awaitingConfirm
        )
        assertFalse(
            "must not be offline help text:\n${ask.text}",
            ask.text.contains("still need", ignoreCase = true) ||
                ask.text.contains("To complete the calculation", ignoreCase = true)
        )
        assertFalse(ask.awaitingWordsAck)
    }

    // ---- 4: non-duty after plan stays OTHER ----

    @Test
    fun p4_nonDutyAfterPlan_staysOutsideTurn() {
        data class Case(val plan: String, val lang: String, val ask: String)
        val cases = listOf(
            Case("GACA report 07:10 2 sectors", "en", "max tire speed?"),
            Case("GACA inizio 07:10 2 settori", "it", "qual è il vento in coda massimo?")
        )
        for (c in cases) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r23-nd-${c.ask.hashCode()}")
            val first = AletheiaOfflineNativeGuards.replyDetailed(
                c.plan, c.lang, emptyList(), session
            )!!
            assertTrue(first.awaitingConfirm)
            val r = AletheiaOfflineNativeGuards.replyDetailed(
                c.ask, c.lang, listOf(c.plan), session
            )
            assertNull(
                "non-duty must leave duty turn (OTHER): ${c.ask}\n${r?.text}",
                r
            )
        }
    }

    @Test
    fun p5_tempDirs_zeroNewResiduals() {
        val tmp = File(System.getProperty("java.io.tmpdir")!!)
        fun snapshot(): Set<String> =
            tmp.listFiles()
                ?.filter { it.isDirectory && it.name.startsWith("aletheia") }
                ?.map { it.absolutePath }
                ?.toSet()
                ?: emptySet()
        val before = snapshot()
        TestFiles.cleanupOwner(AletheiaDutyR23SecurityTest::class.java.name)
        repeat(3) {
            TestEnv(
                locale = "en",
                modelsDir = TestFiles.tempDir(
                    "aletheia-r23",
                    owner = AletheiaDutyR23SecurityTest::class.java.name
                )
            ).also { it.installModel(verified = false) }
        }
        TestFiles.cleanupOwner(AletheiaDutyR23SecurityTest::class.java.name)
        assertEquals(0, TestFiles.liveTempDirCountFor(AletheiaDutyR23SecurityTest::class.java.name))
        assertEquals(emptySet<String>(), snapshot() - before)
    }
}
