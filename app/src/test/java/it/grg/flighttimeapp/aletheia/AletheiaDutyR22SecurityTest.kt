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
 * R22: idiomatic «no need/…» must never switch regulation; «in total N sectors»;
 * IT «Sono in regola?»; follow-up «Duty limit?» stays confirmable (R3 rewrite still unlocks).
 */
class AletheiaDutyR22SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR22SecurityTest::class.java.name)
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR22SecurityTest::class.java.name)
    }

    // ---- 1: idiomatic «no need / no reason / …» never switches regulation ----

    @Test
    fun p1_noNeedToSwitch_neverAppliesOrConfirmsWrongRegulation() {
        data class Case(val plan: String, val neg: String, val keep: String, val refused: String)
        val cases = listOf(
            Case("EASA FTL report 06:00 3 sectors", "no need to switch to GACA", "EASA", "GACA"),
            Case("GACA report 07:10 2 sectors", "no need to switch to EASA FTL", "GACA", "EASA"),
            Case("FAR 117 report 08:00 2 sectors", "no reason to switch to GACA", "FAR", "GACA"),
            Case("EASA FTL report 06:00 3 sectors", "no point switching to FAR 117", "EASA", "FAR"),
            Case("GACA report 10:00 2 sectors", "no, no need to switch to EASA FTL", "GACA", "EASA"),
            Case("EASA FTL report 06:00 3 sectors", "no way to switch to GACA", "EASA", "GACA"),
            Case("FAR 117 report 08:00 2 sectors", "no change to GACA", "FAR", "GACA"),
            Case("EASA FTL report 06:00 3 sectors", "no switching to GACA", "EASA", "GACA")
        )
        for (c in cases) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r22-need-${c.neg.hashCode()}")
            val first = AletheiaOfflineNativeGuards.replyDetailed(c.plan, "en", emptyList(), session)!!
            assertTrue("plan must confirm:\n${first.text}", first.awaitingConfirm)
            val blocked = AletheiaOfflineNativeGuards.replyDetailed(
                c.neg, "en", listOf(c.plan), session
            )!!
            assertFalse(
                "must not confirm after idiomatic no-need: ${c.neg}\n${blocked.text}",
                blocked.awaitingConfirm
            )
            assertFalse(
                "must not offer tap after idiomatic no-need: ${c.neg}",
                blocked.awaitingWordsAck
            )
            // A switched summary would advertise the refused scheme as the active regulation.
            assertFalse(
                "must not apply refused scheme ${c.refused}: ${c.neg}\n${blocked.text}",
                Regex(
                    """(?i)(?:regulation|normativa|scheme)\s*[:\-].{0,20}${Regex.escape(c.refused)}"""
                ).containsMatchIn(blocked.text) ||
                    (
                        blocked.text.contains(c.refused, ignoreCase = true) &&
                            !blocked.text.contains(c.neg, ignoreCase = true) &&
                            !blocked.text.contains(c.keep, ignoreCase = true)
                        )
            )
            val yes = AletheiaOfflineNativeGuards.replyDetailed(
                "yes", "en", listOf(c.plan, c.neg), session
            )
            val yesText = yes?.text.orEmpty()
            val calculated = Regex("""(?i)max\s*fdp|fdp\s*massimo|legality\s*end""")
                .containsMatchIn(yesText)
            if (calculated) {
                assertTrue(
                    "yes must keep original ${c.keep} after: ${c.neg}\n$yesText",
                    yesText.contains(c.keep, ignoreCase = true)
                )
                assertFalse(
                    "yes must not calculate under refused ${c.refused}: ${c.neg}\n$yesText",
                    yesText.contains(c.refused, ignoreCase = true) &&
                        !yesText.contains(c.keep, ignoreCase = true)
                )
            }
        }
    }

    @Test
    fun p1_italianIdiomaticNoSwitch_stillBlocked() {
        val cases = listOf(
            "non serve passare a GACA",
            "non occorre passare a FAR 117",
            "non c'è bisogno di passare a EASA FTL",
            "non ha senso passare a GACA"
        )
        for (neg in cases) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r22-it-need-${neg.hashCode()}")
            val plan = "EASA FTL inizio 06:00 3 settori"
            AletheiaOfflineNativeGuards.replyDetailed(plan, "it", emptyList(), session)
            val r = AletheiaOfflineNativeGuards.replyDetailed(neg, "it", listOf(plan), session)!!
            assertFalse("IT idiomatic must not confirm: $neg\n${r.text}", r.awaitingConfirm)
            assertFalse(r.awaitingWordsAck)
        }
    }

    // ---- 2: «no, in total N sectors» ----

    @Test
    fun p2_noInTotalSectors_appliesCleanly() {
        AletheiaDutySessions.clearAll()
        val session = AletheiaDutySessions.forConversation("r22-in-total")
        val plan = "GACA report 10:00 2 sectors"
        AletheiaOfflineNativeGuards.replyDetailed(plan, "en", emptyList(), session)
        val r = AletheiaOfflineNativeGuards.replyDetailed(
            "no, in total 6 sectors", "en", listOf(plan), session
        )!!
        assertTrue(
            "«no, in total 6 sectors» must confirm:\n${r.text}",
            r.awaitingConfirm
        )
        assertTrue(
            "must show 6 sectors:\n${r.text}",
            r.text.contains("6") &&
                (r.text.contains("2 -> 6") || r.text.contains("2 → 6") ||
                    r.text.contains("Sectors", ignoreCase = true))
        )
    }

    // ---- 3: courtesy asks ----

    @Test
    fun p3_sonoInRegola_onCompletePlan_confirmable() {
        val cases = listOf(
            "GACA inizio 07:10 2 settori. Sono in regola?",
            "EASA FTL inizio 06:00 3 settori. Sono legale?",
            "FAR 117 inizio 08:00 2 settori. Limite di servizio?"
        )
        for (msg in cases) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r22-regola-${msg.hashCode()}")
            val r = AletheiaOfflineNativeGuards.replyDetailed(msg, "it", emptyList(), session)!!
            assertTrue(
                "IT legality ask must confirm: $msg\n${r.text}",
                r.awaitingConfirm
            )
            assertFalse(r.awaitingWordsAck)
        }
    }

    @Test
    fun p3_dutyLimit_followUp_staysConfirmable() {
        AletheiaDutySessions.clearAll()
        val session = AletheiaDutySessions.forConversation("r22-duty-limit")
        val plan = "GACA report 07:10 2 sectors"
        val first = AletheiaOfflineNativeGuards.replyDetailed(plan, "en", emptyList(), session)!!
        assertTrue(first.awaitingConfirm)
        val ask = AletheiaOfflineNativeGuards.replyDetailed(
            "Duty limit?", "en", listOf(plan), session
        )!!
        assertTrue(
            "follow-up Duty limit? must stay confirmable:\n${ask.text}",
            ask.awaitingConfirm
        )
        assertFalse(ask.awaitingWordsAck)
    }

    @Test
    fun p3_qualEIlLimite_and_limiteDiServizio_followUp() {
        AletheiaDutySessions.clearAll()
        val session = AletheiaDutySessions.forConversation("r22-limite-fu")
        val plan = "GACA inizio 07:10 2 settori"
        assertTrue(
            AletheiaOfflineNativeGuards.replyDetailed(plan, "it", emptyList(), session)!!
                .awaitingConfirm
        )
        for (ask in listOf("Qual è il limite?", "Limite di servizio?", "Sono in regola?")) {
            val r = AletheiaOfflineNativeGuards.replyDetailed(
                ask, "it", listOf(plan), session
            )!!
            assertTrue(
                "follow-up must stay confirmable: $ask\n${r.text}",
                r.awaitingConfirm
            )
        }
    }

    @Test
    fun p3_dutyLimit_thenCleanRewrite_stillConfirmable() {
        // Even if a prior calc ask were remembered, a clean full rewrite must unlock (R3).
        AletheiaDutySessions.clearAll()
        val session = AletheiaDutySessions.forConversation("r22-duty-r3")
        val plan = "GACA report 07:10 2 sectors"
        AletheiaOfflineNativeGuards.replyDetailed(plan, "en", emptyList(), session)
        AletheiaOfflineNativeGuards.replyDetailed("Duty limit?", "en", listOf(plan), session)
        val rewrite = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors",
            "en",
            listOf(plan, "Duty limit?"),
            session
        )!!
        assertTrue(
            "clean rewrite after Duty limit? must confirm:\n${rewrite.text}",
            rewrite.awaitingConfirm
        )
    }

    // ---- 4: temp cleanup ----

    @Test
    fun p4_tempDirs_zeroNewResiduals() {
        val tmp = File(System.getProperty("java.io.tmpdir")!!)
        fun snapshot(): Set<String> =
            tmp.listFiles()
                ?.filter { it.isDirectory && it.name.startsWith("aletheia") }
                ?.map { it.absolutePath }
                ?.toSet()
                ?: emptySet()
        val before = snapshot()
        TestFiles.cleanupOwner(AletheiaDutyR22SecurityTest::class.java.name)
        repeat(3) {
            TestEnv(
                locale = "en",
                modelsDir = TestFiles.tempDir(
                    "aletheia-r22",
                    owner = AletheiaDutyR22SecurityTest::class.java.name
                )
            ).also { it.installModel(verified = false) }
        }
        TestFiles.cleanupOwner(AletheiaDutyR22SecurityTest::class.java.name)
        assertEquals(0, TestFiles.liveTempDirCountFor(AletheiaDutyR22SecurityTest::class.java.name))
        assertEquals(
            "R22 must leave 0 new aletheia-* dirs",
            emptySet<String>(),
            snapshot() - before
        )
    }
}
