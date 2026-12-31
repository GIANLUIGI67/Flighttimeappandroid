package it.grg.flighttimeapp.aletheia

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * R20: pending hedge/negation/condition after a correction must block confirm;
 * structural R1+R2 for if/not/what-if/?; R3 clean rewrite unlocks.
 */
class AletheiaDutyR20SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR20SecurityTest::class.java.name)
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR20SecurityTest::class.java.name)
    }

    @Test
    fun tempDirs_zeroOwnedResiduals() {
        val owner = AletheiaDutyR20SecurityTest::class.java.name
        val tmp = File(System.getProperty("java.io.tmpdir")!!)
        fun snapshotAletheiaDirs(): Set<String> =
            tmp.listFiles()
                ?.filter { it.isDirectory && it.name.startsWith("aletheia") }
                ?.map { it.absolutePath }
                ?.toSet()
                ?: emptySet()
        val before = snapshotAletheiaDirs()
        TestFiles.cleanupOwner(owner)
        assertEquals(0, TestFiles.liveTempDirCountFor(owner))
        TestEnv(
            locale = "en",
            modelsDir = TestFiles.tempDir("aletheia-r20", owner = owner)
        ).also { it.installModel(verified = false) }
        assertTrue(TestFiles.liveTempDirCountFor(owner) >= 1)
        TestFiles.cleanupOwner(owner)
        assertEquals(0, TestFiles.liveTempDirCountFor(owner))
        assertEquals(
            "R20 must leave 0 new aletheia-* dirs in java.io.tmpdir",
            emptySet<String>(),
            snapshotAletheiaDirs() - before
        )
    }

    // ---- 1: tipo after earlier correction (Q0305 / Q0319 / SA06) ----

    @Test
    fun p1_tipoAfterSectorCorrection_blocksConfirmUntilCleanRewrite() {
        AletheiaDutySessions.clearAll()
        val session = AletheiaDutySessions.forConversation("r20-p1a")
        val plan = "GACA inizio 18:05 4 settori"
        AletheiaOfflineNativeGuards.replyDetailed(plan, "it", emptyList(), session)
        val corr = AletheiaOfflineNativeGuards.replyDetailed(
            "cambia a 6 settori", "it", listOf(plan), session
        )!!
        assertTrue("sector correction should arm or show 6:\n${corr.text}", corr.awaitingConfirm)
        val hedge = AletheiaOfflineNativeGuards.replyDetailed(
            "tipo 4 settori", "it", listOf(plan, "cambia a 6 settori"), session
        )!!
        assertFalse("tipo must not confirm:\n${hedge.text}", hedge.awaitingConfirm)
        assertFalse("tipo must not offer tap:\n${hedge.text}", hedge.awaitingWordsAck)
        val yes = AletheiaOfflineNativeGuards.replyDetailed(
            "sì", "it", emptyList(), session
        )!!
        assertFalse(
            "yes must not calculate while tipo pending:\n${yes.text}",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text)
        )
        val clean = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA inizio 18:05 6 settori",
            "it",
            listOf(plan, "cambia a 6 settori", "tipo 4 settori"),
            session
        )!!
        assertTrue("clean rewrite must unlock:\n${clean.text}", clean.awaitingConfirm)
        // R40-Q1: blocked «tipo 4 settori» stays privacy-cited — never free echo.
        assertTrue(
            "blocked tipo stays privacy-cited:\n${clean.text}",
            AletheiaR40PrivacyAsserts.citesBlockedContent(clean.text)
        )
    }

    @Test
    fun p1_tipoAfterRegulationSwitch_blocksConfirm() {
        AletheiaDutySessions.clearAll()
        val session = AletheiaDutySessions.forConversation("r20-p1b")
        val plan = "GACA inizio 18:05 4 settori"
        AletheiaOfflineNativeGuards.replyDetailed(plan, "it", emptyList(), session)
        AletheiaOfflineNativeGuards.replyDetailed(
            "porta i settori a 6", "it", listOf(plan), session
        )
        val mid = AletheiaOfflineNativeGuards.replyDetailed(
            "usa EASA FTL",
            "it",
            listOf(plan, "porta i settori a 6"),
            session
        )!!
        assertTrue(mid.awaitingConfirm)
        val hedge = AletheiaOfflineNativeGuards.replyDetailed(
            "tipo 4 settori",
            "it",
            listOf(plan, "porta i settori a 6", "usa EASA FTL"),
            session
        )!!
        assertFalse(hedge.awaitingConfirm)
        assertFalse(hedge.awaitingWordsAck)
        val yes = AletheiaOfflineNativeGuards.replyDetailed("sì", "it", emptyList(), session)!!
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text))
    }

    // ---- 2: conditional / negation / hypothesis / ? ----

    @Test
    fun p2_reportIfOnTime_notApplied() {
        AletheiaDutySessions.clearAll()
        val session = AletheiaDutySessions.forConversation("r20-p2-if")
        val plan = "GACA report 10:00 2 sectors"
        AletheiaOfflineNativeGuards.replyDetailed(plan, "en", emptyList(), session)
        val r = AletheiaOfflineNativeGuards.replyDetailed(
            "report 20:15 if on time", "en", listOf(plan), session
        )!!
        assertFalse("if on time must not confirm:\n${r.text}", r.awaitingConfirm)
        assertFalse(r.awaitingWordsAck)
        assertTrue(
            r.text.contains("10:00") ||
                r.text.contains("Duty/report start: 10:00")
        )
        assertFalse(
            r.awaitingConfirm && r.text.contains("20:15")
        )
    }

    @Test
    fun p2_unlessAndAMenoChe_notApplied() {
        for ((lang, plan, msg) in listOf(
            Triple("en", "GACA report 10:00 2 sectors", "set sectors to 5 unless delayed"),
            Triple("it", "GACA inizio 10:00 2 settori", "metti 5 settori a meno che ritardi")
        )) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r20-p2-u-$lang")
            AletheiaOfflineNativeGuards.replyDetailed(plan, lang, emptyList(), session)
            val r = AletheiaOfflineNativeGuards.replyDetailed(msg, lang, listOf(plan), session)!!
            assertFalse("$msg must not confirm:\n${r.text}", r.awaitingConfirm)
            assertFalse(r.awaitingWordsAck)
        }
    }

    @Test
    fun p2_negatedFirstPlan_noConfirmNoTap() {
        val cases = listOf(
            "en" to "not EASA FTL report 06:10 1 sectors",
            "en" to "no FAR 117 report 07:00 2 sectors",
            "it" to "non GACA inizio 08:00 2 settori",
            "it" to "mica EASA FTL inizio 09:00 3 settori",
            "en" to "supposedly GACA report 10:00 2 sectors",
            "en" to "i think FAR 117 report 11:00 2 sectors",
            "it" to "credo GACA inizio 12:00 2 settori",
            "it" to "suppongo EASA FTL inizio 13:00 2 settori"
        )
        for ((lang, msg) in cases) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r20-p2-n-${msg.hashCode()}")
            val r = AletheiaOfflineNativeGuards.replyDetailed(msg, lang, emptyList(), session)!!
            assertFalse("must not confirm: $msg\n${r.text}", r.awaitingConfirm)
            assertFalse("must not offer tap: $msg\n${r.text}", r.awaitingWordsAck)
            val yes = AletheiaOfflineNativeGuards.replyDetailed(
                if (lang == "it") "sì" else "yes", lang, emptyList(), session
            )!!
            assertFalse(
                "yes must not calc: $msg\n${yes.text}",
                AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text)
            )
        }
    }

    @Test
    fun p2_whatIfAndQuestionPlan_noConfirmNoTap() {
        val cases = listOf(
            "en" to "what if FAR 117 report 20:30 2 sectors",
            "it" to "e se GACA inizio 20:30 2 settori",
            "en" to "suppose EASA FTL report 07:10 2 sectors",
            "en" to "FAR 117 report 20:30 2 sectors?",
            "it" to "GACA inizio 20:30 2 settori?"
        )
        for ((lang, msg) in cases) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r20-p2-q-${msg.hashCode()}")
            val r = AletheiaOfflineNativeGuards.replyDetailed(msg, lang, emptyList(), session)
            if (r == null) continue // off-duty refuse still OK
            assertFalse("must not confirm: $msg\n${r.text}", r.awaitingConfirm)
            assertFalse("must not offer tap: $msg\n${r.text}", r.awaitingWordsAck)
        }
    }

    @Test
    fun p2_explicitNoWaitCorrection_stillSafe() {
        AletheiaDutySessions.clearAll()
        val session = AletheiaDutySessions.forConversation("r20-p2-ex")
        val plan = "GACA report 10:00 2 sectors"
        AletheiaOfflineNativeGuards.replyDetailed(plan, "en", emptyList(), session)
        val r = AletheiaOfflineNativeGuards.replyDetailed(
            "no, make it 4 sectors", "en", listOf(plan), session
        )!!
        // Either applied cleanly as correction, or blocked safely — never silent old confirm.
        if (r.awaitingConfirm) {
            assertTrue(
                r.text.contains("4") &&
                    (r.text.contains("2 -> 4") || r.text.contains("2 → 4") ||
                        r.text.contains("Sectors/legs: 4"))
            )
        } else {
            assertFalse(r.awaitingWordsAck)
            val yes = AletheiaOfflineNativeGuards.replyDetailed("yes", "en", emptyList(), session)!!
            assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text))
        }
    }

    // ---- 3: R3 unlock after blocked message ----

    @Test
    fun p3_cleanRewriteUnlocksAfterBlockedNegation() {
        // R38-S1/S2: blocked negation may wipe open-class residue; clean plan confirms
        // without requiring re-citation of the blocked phrase.
        AletheiaDutySessions.clearAll()
        val session = AletheiaDutySessions.forConversation("r20-p3-neg")
        val blocked = "not EASA FTL report 06:10 2 sectors"
        val r1 = AletheiaOfflineNativeGuards.replyDetailed(blocked, "en", emptyList(), session)!!
        assertFalse(r1.awaitingConfirm)
        val clean = "EASA FTL report 06:10 2 sectors"
        var r2 = AletheiaOfflineNativeGuards.replyDetailed(
            clean, "en", emptyList(), session
        )!!
        if (!r2.awaitingConfirm) {
            r2 = AletheiaOfflineNativeGuards.replyDetailed(clean, "en", emptyList(), session)!!
        }
        assertTrue("clean rewrite must unlock:\n${r2.text}", r2.awaitingConfirm)
        val calc = AletheiaOfflineNativeGuards.replyDetailed("yes", "en", emptyList(), session)!!
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.text))
        assertTrue(calc.text.contains("EASA", ignoreCase = true))
    }

    @Test
    fun p3_cleanRewriteUnlocksAfterBlockedConditionAndOffTopic() = runBlocking {
        // Condition
        AletheiaDutySessions.clearAll()
        var session = AletheiaDutySessions.forConversation("r20-p3-cond")
        val cond = "GACA report 10:00 2 sectors if on time"
        AletheiaOfflineNativeGuards.replyDetailed(cond, "en", emptyList(), session)
        var unlocked = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 10:00 2 sectors", "en", listOf(cond), session
        )!!
        assertTrue("unlock after if-on-time:\n${unlocked.text}", unlocked.awaitingConfirm)

        // Off-topic then clean rewrite (reg18 N12 style).
        // R38-S1: open-class off-topic never unlocks via words-ack; wipe then clean plan.
        AletheiaDutySessions.clearAll()
        session = AletheiaDutySessions.forConversation("r20-p3-off")
        val plan = "GACA report 07:10 2 sectors"
        AletheiaOfflineNativeGuards.replyDetailed(plan, "en", emptyList(), session)
        AletheiaOfflineNativeGuards.replyDetailed(
            "what is photosynthesis?", "en", listOf(plan), session
        )
        unlocked = AletheiaOfflineNativeGuards.replyDetailed(
            plan, "en", emptyList(), session
        )!!
        if (!unlocked.awaitingConfirm) {
            unlocked = AletheiaOfflineNativeGuards.replyDetailed(
                plan, "en", emptyList(), session
            )!!
        }
        assertTrue(
            "unlock after off-topic:\n${unlocked.text}",
            unlocked.awaitingConfirm
        )
    }
}
