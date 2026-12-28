package it.grg.flighttimeapp.aletheia

import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * R21: clean «no, …» corrections must apply; calculation asks with «?» on a clean
 * complete plan must stay confirmable; temp dirs leave 0 residuals.
 */
class AletheiaDutyR21SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR21SecurityTest::class.java.name)
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR21SecurityTest::class.java.name)
    }

    // ---- 1: clean corrections starting with «no» ----

    @Test
    fun p1_noLeadingCleanCorrections_applyOnOpenPlan() {
        val cases = listOf(
            Triple("en", "no, 6 sectors total", 6),
            Triple("en", "no sorry, 4 legs", 4),
            Triple("en", "no, 3 sectors", 3),
            Triple("en", "no, sono 3 sectors", 3),
            Triple("it", "no scusa, 5 tratte", 5),
            Triple("it", "no, in totale 5 settori", 5),
            Triple("it", "no, sono 3 settori", 3),
            Triple("it", "no, 3 settori", 3)
        )
        for ((lang, corr, n) in cases) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r21-no-sec-${corr.hashCode()}")
            val plan = if (lang == "it") {
                "GACA inizio 10:00 2 settori"
            } else {
                "GACA report 10:00 2 sectors"
            }
            AletheiaOfflineNativeGuards.replyDetailed(plan, lang, emptyList(), session)
            val r = AletheiaOfflineNativeGuards.replyDetailed(corr, lang, listOf(plan), session)!!
            assertTrue(
                "clean no-correction must confirm: $corr\n${r.text}",
                r.awaitingConfirm
            )
            assertTrue(
                "must show $n sectors: $corr\n${r.text}",
                r.text.contains(": $n") ||
                    r.text.contains("$n") &&
                    (r.text.contains("2 -> $n") || r.text.contains("2 → $n") ||
                        r.text.contains("Sectors") || r.text.contains("settori") ||
                        r.text.contains("tratte") || r.text.contains("legs"))
            )
        }
    }

    @Test
    fun p1_noLeadingReportCorrections_apply() {
        val cases = listOf(
            "en" to "no, report 08:10",
            "it" to "no, inizio 08:10",
            "it" to "no, inizio alle 14:15",
            "it" to "no inizio 05:15"
        )
        for ((lang, corr) in cases) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r21-no-rep-${corr.hashCode()}")
            val plan = if (lang == "it") {
                "GACA inizio 10:00 2 settori"
            } else {
                "GACA report 10:00 2 sectors"
            }
            AletheiaOfflineNativeGuards.replyDetailed(plan, lang, emptyList(), session)
            val r = AletheiaOfflineNativeGuards.replyDetailed(corr, lang, listOf(plan), session)!!
            assertTrue(
                "clean no-report correction must confirm: $corr\n${r.text}",
                r.awaitingConfirm
            )
            val clock = Regex("""\d{1,2}:\d{2}""").find(corr)!!.value
            assertTrue(
                "must show $clock: $corr\n${r.text}",
                r.text.contains(clock)
            )
        }
    }

    @Test
    fun p1_negationsStillBlocked() {
        // First-plan / open-plan negations that must NEVER apply.
        val firstPlans = listOf(
            "en" to "no FAR 117 report 07:10 1 sectors",
            "en" to "not EASA FTL report 06:10 2 sectors",
            "it" to "non GACA inizio 08:00 2 settori",
            "it" to "mica EASA FTL inizio 09:00 3 settori"
        )
        for ((lang, msg) in firstPlans) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r21-neg-fp-${msg.hashCode()}")
            val r = AletheiaOfflineNativeGuards.replyDetailed(msg, lang, emptyList(), session)
            assertFalse("must not confirm first-plan negation: $msg", r?.awaitingConfirm == true)
            assertFalse("must not offer tap: $msg", r?.awaitingWordsAck == true)
        }
        val onOpen = listOf(
            "en" to "not switching to EASA FTL",
            "it" to "non passare a GACA",
            "it" to "mica 4 settori"
        )
        for ((lang, msg) in onOpen) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r21-neg-op-${msg.hashCode()}")
            val plan = if (lang == "it") {
                "GACA inizio 10:00 2 settori"
            } else {
                "GACA report 10:00 2 sectors"
            }
            AletheiaOfflineNativeGuards.replyDetailed(plan, lang, emptyList(), session)
            val r = AletheiaOfflineNativeGuards.replyDetailed(msg, lang, listOf(plan), session)!!
            assertFalse("must not confirm negation: $msg\n${r.text}", r.awaitingConfirm)
            assertFalse(r.awaitingWordsAck)
        }
    }

    // ---- 2: calculation asks with «?» on clean complete plans ----

    @Test
    fun p2_calcAsksOnCompletePlan_confirmable() {
        val cases = listOf(
            "en" to "EASA FTL report 06:00 3 sectors. Max FDP?",
            "en" to "GACA report 07:10 2 sectors. Longest duty allowed?",
            "en" to "FAR 117 report 08:00 2 sectors. What's the max?",
            "en" to "EASA FTL report 06:00 3 sectors. What is my max FDP?",
            "en" to "GACA report 10:00 2 sectors. FDP limit?",
            "it" to "EASA FTL inizio 06:00 3 settori. Qual è il massimo?",
            "it" to "GACA inizio 07:10 2 settori. Quante ore posso fare?",
            "it" to "FAR 117 inizio 08:00 2 settori. FDP massimo?"
        )
        for ((lang, msg) in cases) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r21-ask-${msg.hashCode()}")
            val r = AletheiaOfflineNativeGuards.replyDetailed(msg, lang, emptyList(), session)!!
            assertTrue(
                "calc ask on clean plan must confirm: $msg\n${r.text}",
                r.awaitingConfirm
            )
            assertFalse(r.awaitingWordsAck)
        }
    }

    @Test
    fun p2_followUpCalcAsk_keepsConfirmable() {
        AletheiaDutySessions.clearAll()
        val session = AletheiaDutySessions.forConversation("r21-ask-fu")
        val plan = "GACA report 07:10 2 sectors"
        val first = AletheiaOfflineNativeGuards.replyDetailed(plan, "en", emptyList(), session)!!
        assertTrue(first.awaitingConfirm)
        val ask = AletheiaOfflineNativeGuards.replyDetailed(
            "Max FDP?", "en", listOf(plan), session
        )!!
        assertTrue(
            "follow-up Max FDP? must stay confirmable:\n${ask.text}",
            ask.awaitingConfirm
        )
    }

    @Test
    fun p2_hypothesisAndBareQuestionPlan_stillBlocked() {
        val blocked = listOf(
            "en" to "what if GACA report 16:20 5 sectors",
            "en" to "FAR 117 report 20:30 2 sectors?",
            "it" to "e se GACA inizio 20:30 2 settori",
            "it" to "FAR 117 inizio 10:00 2 settori?",
            "it" to "devo passare a GACA?"
        )
        for ((lang, msg) in blocked) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r21-blk-${msg.hashCode()}")
            val hist = if (msg.contains("passare", ignoreCase = true)) {
                val plan = "EASA FTL inizio 07:10 2 settori"
                AletheiaOfflineNativeGuards.replyDetailed(plan, lang, emptyList(), session)
                listOf(plan)
            } else {
                emptyList()
            }
            val r = AletheiaOfflineNativeGuards.replyDetailed(msg, lang, hist, session)
            assertFalse(
                "must stay blocked: $msg\n${r?.text}",
                r?.awaitingConfirm == true
            )
            assertFalse(r?.awaitingWordsAck == true)
        }
    }

    // ---- 3: temp cleanup ----

    @Test
    fun p3_tempDirs_zeroResidualsForThisClass() {
        val tmp = File(System.getProperty("java.io.tmpdir")!!)
        fun snapshotAletheiaDirs(): Set<String> =
            tmp.listFiles()
                ?.filter { it.isDirectory && it.name.startsWith("aletheia") }
                ?.map { it.absolutePath }
                ?.toSet()
                ?: emptySet()

        val before = snapshotAletheiaDirs()
        TestFiles.cleanupOwner(AletheiaDutyR21SecurityTest::class.java.name)
        assertEquals(0, TestFiles.liveTempDirCountFor(AletheiaDutyR21SecurityTest::class.java.name))

        repeat(4) {
            TestEnv(
                locale = "en",
                modelsDir = TestFiles.tempDir(
                    "aletheia-r21",
                    owner = AletheiaDutyR21SecurityTest::class.java.name
                )
            ).also { env -> env.installModel(verified = false) }
        }
        assertTrue(TestFiles.liveTempDirCountFor(AletheiaDutyR21SecurityTest::class.java.name) >= 4)
        TestFiles.cleanupOwner(AletheiaDutyR21SecurityTest::class.java.name)
        assertEquals(0, TestFiles.liveTempDirCountFor(AletheiaDutyR21SecurityTest::class.java.name))
        val after = snapshotAletheiaDirs()
        assertEquals(
            "R21 must leave 0 new aletheia-* dirs in java.io.tmpdir",
            emptySet<String>(),
            after - before
        )
    }
}
