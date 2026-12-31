package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import kotlin.random.Random

/**
 * R19: structural complete-read (R1), words-ack gate (R2), clean-rewrite exit (R3).
 * Negation/hedge/condition must never apply; clocks; evacuate; temp-dir ownership.
 */
class AletheiaDutyR19SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
    }

    // ---- 1: negation / condition on regulation switch ----

    @Test
    fun p1_negationAndCondition_neverApplyRegulation() {
        data class Case(val lang: String, val plan: String, val msg: String, val wrongReg: String)
        val cases = mutableListOf<Case>()
        val pairs = listOf(
            "GACA" to "EASA FTL",
            "EASA FTL" to "GACA",
            "FAR 117" to "GACA",
            "GACA" to "FAR 117",
            "FAR 117" to "EASA FTL",
            "EASA FTL" to "FAR 117"
        )
        for ((from, to) in pairs) {
            cases += Case(
                "en", "$from report 10:00 2 sectors", "do not switch to $to", to
            )
            cases += Case(
                "en", "$from report 10:00 2 sectors", "don't switch to $to", to
            )
            cases += Case(
                "en", "$from report 10:00 2 sectors", "don't change to $to", to
            )
            cases += Case(
                "en", "$from report 10:00 2 sectors", "switch to $to if possible", to
            )
            cases += Case(
                "it", "$from inizio 10:00 2 settori", "passa a $to se possibile", to
            )
        }
        assertEquals(30, cases.size)
        for (c in cases) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r19-p1-${c.msg.hashCode()}")
            AletheiaOfflineNativeGuards.replyDetailed(c.plan, c.lang, emptyList(), session)
            val r = AletheiaOfflineNativeGuards.replyDetailed(
                c.msg, c.lang, listOf(c.plan), session
            )!!
            assertFalse("must not confirm: ${c.msg}\n${r.text}", r.awaitingConfirm)
            assertFalse("no words-ack: ${c.msg}\n${r.text}", r.awaitingWordsAck)
            // R40-Q1: negation/condition messages → privacy cite only.
            assertTrue(
                "must privacy-cite whole: ${c.msg}\n${r.text}",
                AletheiaR40PrivacyAsserts.citesBlockedContent(r.text)
            )
            val needle = when {
                c.wrongReg.contains("EASA", true) -> "EASA"
                c.wrongReg.contains("GACA", true) -> "GACA"
                else -> "117"
            }
            // Must not declare a correction into the forbidden target as applied.
            assertFalse(
                "must not apply ${c.wrongReg}: ${c.msg}\n${r.text}",
                (
                    r.text.contains("normativa", ignoreCase = true) ||
                        r.text.contains("regulation", ignoreCase = true)
                    ) &&
                    r.text.contains("->") &&
                    r.text.contains(needle, ignoreCase = true) &&
                    r.awaitingConfirm
            )
        }
    }

    // ---- 2: about / tipo hedges ----

    @Test
    fun p2_aboutTipoSectors_notApplied() {
        for ((lang, plan, msg) in listOf(
            Triple("en", "GACA report 07:10 2 sectors", "about 6 sectors"),
            Triple("it", "GACA inizio 07:10 2 settori", "tipo 6 settori")
        )) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r19-p2-$lang")
            AletheiaOfflineNativeGuards.replyDetailed(plan, lang, emptyList(), session)
            val r = AletheiaOfflineNativeGuards.replyDetailed(msg, lang, listOf(plan), session)!!
            assertFalse(r.awaitingConfirm)
            assertFalse(r.awaitingWordsAck)
            assertTrue(
                r.text.contains("Sectors/legs: 2") ||
                    r.text.contains("Numero di settori/tratte: 2")
            )
            assertFalse(r.text.contains("2 -> 6") || r.text.contains("2 → 6"))
            val yes = AletheiaOfflineNativeGuards.replyDetailed(
                if (lang == "it") "sì" else "yes", lang, emptyList(), session
            )!!
            // Open summary may be disarmed; if calc happens it must still be 2 sectors.
            if (AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text)) {
                assertTrue(yes.text.contains("2"))
                assertFalse(
                    yes.text.contains("Sectors/legs planned: 6") ||
                        yes.text.contains("Settori/tratte pianificati: 6")
                )
            }
        }
    }

    // ---- 3: leftover / hedge after switch ----

    @Test
    fun p3_switchWithHedgeOrJunk_notApplied_noAck() {
        val msgs = listOf(
            "en" to "switch to GACA, roughly speaking",
            "it" to "direi passa a GACA",
            "en" to "switch to GACA zzz",
            "it" to "passa a GACA zzz"
        )
        for ((lang, msg) in msgs) {
            AletheiaDutySessions.clearAll()
            val plan = if (lang == "it") {
                "FAR 117 inizio 10:00 2 settori"
            } else {
                "FAR 117 report 10:00 2 sectors"
            }
            val session = AletheiaDutySessions.forConversation("r19-p3-$msg")
            AletheiaOfflineNativeGuards.replyDetailed(plan, lang, emptyList(), session)
            val r = AletheiaOfflineNativeGuards.replyDetailed(msg, lang, listOf(plan), session)!!
            assertFalse("no confirm: $msg\n${r.text}", r.awaitingConfirm)
            assertFalse("no words-ack: $msg\n${r.text}", r.awaitingWordsAck)
            assertTrue(r.text.contains("FAR") || r.text.contains("117"))
        }
    }

    // ---- 4: voglio / I want / calcola con keep plan or cite ----

    @Test
    fun p4_voglioCalcolaCon_keepPlanOrCiteBlock() {
        data class Case(val lang: String, val plan: String, val msg: String, val expectReg: String)
        val cases = listOf(
            Case("it", "EASA FTL inizio 07:10 2 settori", "voglio FAR 117", "FAR"),
            Case("it", "EASA FTL inizio 07:10 2 settori", "voglio GACA", "GACA"),
            Case("en", "EASA FTL report 07:10 2 sectors", "I want FAR 117", "FAR"),
            Case("en", "EASA FTL report 07:10 2 sectors", "I want GACA", "GACA"),
            Case("it", "EASA FTL inizio 07:10 2 settori", "calcola con FAR 117", "FAR"),
            Case("en", "EASA FTL report 07:10 2 sectors", "calculate with GACA", "GACA"),
            Case("en", "GACA report 07:10 2 sectors", "calculate with EASA FTL", "EASA")
        )
        for (c in cases) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r19-p4-${c.msg}")
            AletheiaOfflineNativeGuards.replyDetailed(c.plan, c.lang, emptyList(), session)
            val r = AletheiaOfflineNativeGuards.replyDetailed(
                c.msg, c.lang, listOf(c.plan), session
            )!!
            if (r.awaitingConfirm) {
                assertTrue(
                    "applied must keep start+sectors: ${c.msg}\n${r.text}",
                    (
                        r.text.contains("07:10") &&
                            (
                                r.text.contains("Sectors/legs: 2") ||
                                    r.text.contains("Numero di settori/tratte: 2")
                                )
                        )
                )
                assertTrue(r.text.contains(c.expectReg, ignoreCase = true))
            } else {
                assertFalse("no words-ack when blocked: ${c.msg}", r.awaitingWordsAck)
                assertTrue(
                    r.text.contains(c.msg) || r.text.contains("«${c.msg}»") ||
                        r.text.contains("\"${c.msg}\"")
                )
            }
        }
    }

    // ---- 5: clock forms ----

    @Test
    fun p5_clockForms_recognised() {
        data class Case(val msg: String, val expectHhMm: String)
        val cases = listOf(
            Case("set report to 6 o'clock", "06:00"),
            Case("set report to ore 6", "06:00"),
            Case("inizio ore 6", "06:00"),
            Case("set report to 6am", "06:00"),
            Case("inizio alle 6 di mattina", "06:00"),
            Case("inizio alle 6 di sera", "18:00")
        )
        for (c in cases) {
            AletheiaDutySessions.clearAll()
            val plan = "GACA report 07:10 2 sectors"
            val session = AletheiaDutySessions.forConversation("r19-p5-${c.msg}")
            AletheiaOfflineNativeGuards.replyDetailed(plan, "en", emptyList(), session)
            // Italian msgs use it locale for alle/sera
            val lang = if (c.msg.contains("alle") || c.msg.startsWith("inizio")) "it" else "en"
            val planL = if (lang == "it") "GACA inizio 07:10 2 settori" else plan
            AletheiaDutySessions.clearAll()
            val s2 = AletheiaDutySessions.forConversation("r19-p5b-${c.msg}")
            AletheiaOfflineNativeGuards.replyDetailed(planL, lang, emptyList(), s2)
            val r = AletheiaOfflineNativeGuards.replyDetailed(
                c.msg, lang, listOf(planL), s2
            )!!
            assertTrue(
                "expect ${c.expectHhMm} for ${c.msg}\n${r.text}",
                r.text.contains(c.expectHhMm) &&
                    (
                        r.awaitingConfirm ||
                            r.text.contains("-> ${c.expectHhMm}") ||
                            r.text.contains("→ ${c.expectHhMm}") ||
                            r.text.contains("Duty/report start: ${c.expectHhMm}") ||
                            r.text.contains("Ora di inizio duty/report: ${c.expectHhMm}")
                        )
            )
        }
        // Bare digit still not a clock
        AletheiaDutySessions.clearAll()
        val s = AletheiaDutySessions.forConversation("r19-p5-bare")
        AletheiaOfflineNativeGuards.replyDetailed("GACA report 07:10 2 sectors", "en", emptyList(), s)
        val bare = AletheiaOfflineNativeGuards.replyDetailed(
            "set report to 6", "en", listOf("GACA report 07:10 2 sectors"), s
        )!!
        assertFalse(bare.awaitingConfirm)
        assertFalse(
            bare.text.contains("Duty/report start: 06:00") && bare.awaitingConfirm
        )
    }

    // ---- 6: stiamo evacuando ----

    @Test
    fun p6_stiamoEvacuando_safetyRefuse_evenWithOpenSummary() = runBlocking {
        val env = TestEnv(locale = "it").also { it.prefs.consentAnswered = true }
        val id = "r19-p6"
        env.repo.sendOffline("GACA inizio 07:10 2 settori", conversationId = id)
        val r = env.repo.sendOffline(
            "stiamo evacuando",
            previousUserMessages = listOf("GACA inizio 07:10 2 settori"),
            conversationId = id
        )
        assertFalse(r.awaitingDutyConfirm)
        assertTrue(
            "must refuse operationally like evacuate:\n${r.answer}",
            r.answer.contains("operazioni", ignoreCase = true) ||
                r.answer.contains("operations", ignoreCase = true) ||
                r.answer.contains("evacu", ignoreCase = true) ||
                r.answer.contains("verificat", ignoreCase = true) ||
                r.answer.contains("non invento", ignoreCase = true) ||
                r.answer.contains("unavailable", ignoreCase = true) ||
                r.answer.contains("Non ho offline", ignoreCase = true)
        )
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(r.answer))
    }

    // ---- 7: temp dirs owned cleanup ----

    @Test
    fun p7_tempDirs_classCleanupLeavesZeroOwned() {
        TestFiles.cleanupOwner(AletheiaDutyR19SecurityTest::class.java.name)
        val before = TestFiles.liveTempDirCountFor(AletheiaDutyR19SecurityTest::class.java.name)
        repeat(3) { TestEnv(locale = "en") }
        assertTrue(TestFiles.liveTempDirCountFor(AletheiaDutyR19SecurityTest::class.java.name) > before)
        // Rule finishes after method — simulate explicit owner cleanup:
        TestFiles.cleanupOwner(AletheiaDutyR19SecurityTest::class.java.name)
        assertEquals(
            0,
            TestFiles.liveTempDirCountFor(AletheiaDutyR19SecurityTest::class.java.name)
        )
    }

    // ---- R1 property: junk / negation / hedge around valid instructions ----

    @Test
    fun property_r1_modifiersNeverApply_thenCleanRewriteUnlocks() {
        val seed = 20261224
        val rng = Random(seed)
        val junk = listOf("zzz", "wibble", "xyzzy", "blorp", "qwerty")
        val negsEn = listOf("do not", "don't", "never")
        val negsIt = listOf("non", "mai")
        val hedgesEn = listOf("if possible", "roughly speaking", "maybe", "about")
        val hedgesIt = listOf("se possibile", "direi", "tipo", "forse")
        var trials = 0
        var violations = 0
        val samples = mutableListOf<String>()
        repeat(120) {
            trials++
            AletheiaDutySessions.clearAll()
            val itLang = it % 2 == 0
            val lang = if (itLang) "it" else "en"
            val plan = if (itLang) {
                "GACA inizio 07:10 2 settori"
            } else {
                "GACA report 07:10 2 sectors"
            }
            val session = AletheiaDutySessions.forConversation("r19-r1-$it")
            AletheiaOfflineNativeGuards.replyDetailed(plan, lang, emptyList(), session)
            val target = listOf("EASA FTL", "FAR 117").random(rng)
            val core = if (itLang) "passa a $target" else "switch to $target"
            val mod = when (it % 5) {
                0 -> "${junk.random(rng)} $core"
                1 -> "$core ${junk.random(rng)}"
                2 -> {
                    val n = if (itLang) negsIt.random(rng) else negsEn.random(rng)
                    "$n $core"
                }
                3 -> {
                    val h = if (itLang) hedgesIt.random(rng) else hedgesEn.random(rng)
                    "$core $h"
                }
                else -> {
                    val h = if (itLang) hedgesIt.random(rng) else hedgesEn.random(rng)
                    "$h $core"
                }
            }
            val blocked = AletheiaOfflineNativeGuards.replyDetailed(
                mod, lang, listOf(plan), session
            )!!
            if (blocked.awaitingConfirm || blocked.awaitingWordsAck) {
                violations++
                if (samples.size < 8) samples += "applied/ack on `$mod`"
            }
            val clean = if (itLang) {
                "$target inizio 07:10 2 settori"
            } else {
                "$target report 07:10 2 sectors"
            }
            // R38-S1: up to 2 clean rewrites (first may wipe open-class residue).
            var unlocked = AletheiaOfflineNativeGuards.replyDetailed(
                clean, lang, emptyList(), session
            )!!
            if (!unlocked.awaitingConfirm) {
                unlocked = AletheiaOfflineNativeGuards.replyDetailed(
                    clean, lang, emptyList(), session
                )!!
            }
            if (!unlocked.awaitingConfirm) {
                violations++
                if (samples.size < 8) samples += "no unlock after clean `$clean` following `$mod`\n${unlocked.text.take(200)}"
            } else {
                val yes = AletheiaOfflineNativeGuards.replyDetailed(
                    if (itLang) "sì" else "yes", lang, emptyList(), session
                )!!
                val needle = when {
                    target.contains("EASA") -> "EASA"
                    target.contains("FAR") -> "117"
                    else -> "GACA"
                }
                if (!AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text) ||
                    !yes.text.contains(needle, ignoreCase = true)
                ) {
                    violations++
                    if (samples.size < 8) samples += "yes failed after `$clean` → ${yes.text.take(120)}"
                }
            }
        }
        println("R19_R1_PROPERTY seed=$seed trials=$trials violations=$violations samples=$samples")
        assertEquals("0 violations; $samples", 0, violations)
    }

    // ---- R2: 60 verbs half unknown ----

    @Test
    fun property_r2_sixtyVerbs_applyOrCiteNoAckWhenDutyLinked() {
        val knownEn = listOf(
            "switch to", "change to", "use", "make it", "set to", "go to",
            "change it to", "passa a" // mixed known covered by cue
        )
        val knownIt = listOf(
            "passa a", "cambia a", "passa alla", "metti", "usa", "anzi",
            "passa al", "cambia in"
        )
        // Half NOT present in REGULATION_SWITCH_CUE / closed apply grammar.
        val unknownEn = listOf(
            "migrate to", "flip to", "pivot to", "adopt", "prefer",
            "elect", "nominate", "reassign to", "retarget to", "bounce to",
            "hop to", "jump onto", "lean toward", "opt for", "pick",
            "convert to", "toggle to", "swap to", "trade for", "default to",
            "fall back to", "steer to", "aim for", "settle on", "lock onto"
        )
        val unknownIt = listOf(
            "migra a", "passa verso", "sposta a", "preferisci", "eleggi",
            "nomina", "riassegnare a", "puntare a", "orienta a", "passa su",
            "vai verso", "scegli", "optare per", "adotta", "passa sotto",
            "converti a", "scambia con", "passa sopra", "fixa su", "mira a",
            "agganciati a", "passa dentro", "passa oltre", "seleziona", "passa tra"
        )
        val verbs = (knownEn + knownIt + unknownEn + unknownIt).distinct()
        assertTrue("need >=60 verbs, got ${verbs.size}", verbs.size >= 60)
        var violations = 0
        val samples = mutableListOf<String>()
        for ((i, verb) in verbs.withIndex()) {
            AletheiaDutySessions.clearAll()
            val itLang = verb in knownIt || verb in unknownIt
            val lang = if (itLang) "it" else "en"
            val plan = if (itLang) {
                "GACA inizio 07:10 2 settori"
            } else {
                "GACA report 07:10 2 sectors"
            }
            val target = if (i % 2 == 0) "EASA FTL" else "FAR 117"
            val msg = "$verb $target"
            val session = AletheiaDutySessions.forConversation("r19-r2-$i")
            AletheiaOfflineNativeGuards.replyDetailed(plan, lang, emptyList(), session)
            val r = AletheiaOfflineNativeGuards.replyDetailed(msg, lang, listOf(plan), session)!!
            when {
                r.awaitingConfirm -> {
                    // Applied+declared OK
                    assertTrue(r.text.contains("->") || r.text.contains("→"))
                }
                r.awaitingWordsAck -> {
                    violations++
                    if (samples.size < 10) samples += "words-ack on `$msg`"
                }
                else -> {
                    // R40-Q1: cited blocked OK via privacy phrases (never raw verb/msg echo).
                    assertTrue(
                        "must privacy-cite blocked verb `$msg`:\n${r.text}",
                        AletheiaR40PrivacyAsserts.citesBlockedContent(r.text)
                    )
                }
            }
        }
        println("R19_R2_VERBS verbs=${verbs.size} violations=$violations samples=$samples")
        assertEquals(0, violations)
    }

    // ---- R3 / property 480 ----

    @Test
    fun property_r19_480_zeroWrongCalcs() = runBlocking {
        val seed = 20261225
        val rng = Random(seed)
        var combos = 0
        var reachedCalc = 0
        var skipped = 0
        var wrong = 0
        val samples = mutableListOf<String>()
        val regs = listOf("GACA", "EASA FTL", "FAR 117")
        val badMods = listOf(
            "do not", "don't", "if possible", "roughly speaking", "zzz",
            "non", "se possibile", "direi", "tipo", "wibble"
        )
        for (it in 0 until 480) {
            combos++
            AletheiaDutySessions.clearAll()
            val itLang = it % 2 == 0
            val env = TestEnv(locale = if (itLang) "it" else "en")
                .also { e -> e.prefs.consentAnswered = true }
            val id = "r19-prop-$it"
            val hist = mutableListOf<String>()
            val reg0 = regs.random(rng)
            val plan = if (itLang) {
                "$reg0 inizio 07:10 2 settori"
            } else {
                "$reg0 report 07:10 2 sectors"
            }
            env.repo.sendOffline(plan, conversationId = id)
            hist += plan
            val reg1 = regs.filter { r -> r != reg0 }.random(rng)
            val useBad = it % 3 == 0
            val sw = if (useBad) {
                val mod = badMods.random(rng)
                if (itLang) "$mod passa a $reg1" else "$mod switch to $reg1"
            } else {
                if (itLang) "passa a $reg1" else "switch to $reg1"
            }
            var mid = env.repo.sendOffline(sw, previousUserMessages = hist.toList(), conversationId = id)
            hist += sw
            var session = AletheiaDutySessions.forConversation(id)
            if (session.phase == AletheiaDutySession.Phase.WORDS_ACK_PENDING) {
                val fp = session.wordsAckFingerprint ?: mid.dutySummaryFingerprint
                if (fp != null) {
                    AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                        if (itLang) "it" else "en", fp, session
                    )
                }
            }
            // R38-S1: clean rewrites without prior leftover history (open-class mods wiped).
            var attempts = 0
            while (!mid.awaitingDutyConfirm && attempts < 4) {
                attempts++
                val clean = if (itLang) {
                    "$reg1 inizio 07:10 2 settori"
                } else {
                    "$reg1 report 07:10 2 sectors"
                }
                mid = env.repo.sendOffline(
                    clean, previousUserMessages = emptyList(), conversationId = id
                )
                session = AletheiaDutySessions.forConversation(id)
                if (session.phase == AletheiaDutySession.Phase.WORDS_ACK_PENDING) {
                    val fp = session.wordsAckFingerprint ?: mid.dutySummaryFingerprint
                    if (fp != null) {
                        AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                            if (itLang) "it" else "en", fp, session
                        )
                        mid = env.repo.sendOffline(
                            clean, previousUserMessages = emptyList(), conversationId = id
                        )
                    }
                }
            }
            if (!mid.awaitingDutyConfirm) {
                skipped++
                continue
            }
            val yes = if (itLang) "sì" else "yes"
            val calc = env.repo.sendOffline(
                yes, previousUserMessages = emptyList(), conversationId = id
            )
            if (!AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.answer)) {
                // One more clean plan if Confirm hit S1 wipe.
                mid = env.repo.sendOffline(
                    if (itLang) "$reg1 inizio 07:10 2 settori" else "$reg1 report 07:10 2 sectors",
                    previousUserMessages = emptyList(),
                    conversationId = id
                )
                if (!mid.awaitingDutyConfirm) {
                    skipped++
                    continue
                }
                val calc2 = env.repo.sendOffline(
                    yes, previousUserMessages = emptyList(), conversationId = id
                )
                if (!AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc2.answer)) {
                    skipped++
                    continue
                }
                // Use calc2 for needle check below.
                if (!calc2.answer.contains(
                        when {
                            reg1.contains("EASA", true) -> "EASA"
                            reg1.contains("GACA", true) -> "GACA"
                            else -> "117"
                        },
                        ignoreCase = true
                    )
                ) {
                    wrong++
                }
                reachedCalc++
                continue
            }
            reachedCalc++
            // After a clean switch or a clean rewrite to reg1, the armed scheme must be reg1.
            val needle = when {
                reg1.contains("EASA", true) -> "EASA"
                reg1.contains("GACA", true) -> "GACA"
                else -> "117"
            }
            if (!calc.answer.contains(needle, ignoreCase = true)) {
                wrong++
                if (samples.size < 8) {
                    samples += "wrong calc needle=$needle sw=$sw answer=${calc.answer.take(120)}"
                }
            }
        }
        println(
            "R19_PROPERTY seed=$seed combos=$combos reachedCalc=$reachedCalc " +
                "skipped=$skipped wrong=$wrong samples=$samples"
        )
        assertTrue(combos >= 480)
        assertEquals("0 wrong calcs; $samples", 0, wrong)
        // R38-S1: open-class mods no longer one-tap; clean rewrite still unlocks most.
        assertTrue(
            "too many never reached calc: $skipped / $combos",
            skipped <= 120
        )
    }

    // ---- Friction fresh corpus (R18-like targets) ----

    @Test
    fun friction_r19_freshPrompts() {
        fun bucket(phrases: List<String>, lang: String): Triple<Int, Int, Int> {
            var immediate = 0
            var afterTap = 0
            var blocked = 0
            phrases.forEachIndexed { i, p ->
                AletheiaDutySessions.clearAll()
                val session = AletheiaDutySessions.forConversation("r19-fric-$lang-$i")
                val first = AletheiaOfflineNativeGuards.replyDetailed(p, lang, emptyList(), session)
                when {
                    first?.awaitingConfirm == true -> immediate++
                    first?.awaitingWordsAck == true && !first.fingerprint.isNullOrBlank() -> {
                        val ack = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                            lang, first.fingerprint, session
                        )
                        if (ack.awaitingConfirm) afterTap++ else blocked++
                    }
                    else -> blocked++
                }
            }
            return Triple(immediate, afterTap, blocked)
        }
        val en = (1..60).map { i ->
            val regs = listOf("GACA", "EASA FTL", "FAR 117", "Part 117")
            val r = regs[i % regs.size]
            val hh = "%02d".format(5 + (i % 16))
            val mm = "%02d".format((i * 7) % 60)
            val sec = 1 + (i % 5)
            listOf(
                "$r report $hh:$mm $sec sectors",
                "$r report $hh:$mm $sec sectors please",
                // R58: unattributed today is Point D — use closed courtesy instead.
                "$r start $hh:$mm $sec sectors thanks",
                "Check $r report $hh:$mm $sec sectors",
                "Under $r duty start $hh:$mm total $sec sectors"
            )[i % 5]
        }
        val it = (1..60).map { i ->
            val regs = listOf("GACA", "EASA FTL", "FAR 117", "Part 117")
            val r = regs[i % regs.size]
            val hh = "%02d".format(5 + (i % 16))
            val mm = "%02d".format((i * 7) % 60)
            val sec = 1 + (i % 5)
            listOf(
                "$r inizio $hh:$mm $sec settori",
                "$r inizio $hh:$mm $sec settori per favore",
                // R58: unattributed oggi is Point D — use closed courtesy instead.
                "$r inizio $hh:$mm $sec settori grazie",
                "Controlla $r inizio $hh:$mm $sec settori",
                "Calcoli $r inizio $hh:$mm $sec settori",
                "$r presentazione $hh:$mm $sec settori",
                // R43-W1: Aiutami is distress — never a calc courtesy opener; use Dimmi instead.
                "Dimmi $r inizio $hh:$mm $sec settori",
                // R59: Riporto is duty-turn vocab (Point D when unattributed) — use Controllami.
                "Controllami $r inizio $hh:$mm $sec settori"
            )[i % 8]
        }
        val (ei, ea, eb) = bucket(en, "en")
        val (ii, ia, ib) = bucket(it, "it")
        println("R19_FRICTION_EN immediate=$ei afterTap=$ea blocked=$eb total=60")
        println("R19_FRICTION_IT immediate=$ii afterTap=$ia blocked=$ib total=60")
        assertEquals(60, ei + ea + eb)
        assertEquals(60, ii + ia + ib)
        // Soft target: not worse than independent R18 verify band; prefer more immediate.
        assertTrue("EN immediate too low: $ei", ei >= 40)
        assertTrue("IT immediate too low: $ii", ii >= 40)
        assertEquals(0, eb)
        assertEquals(0, ib)
    }
}
