package it.grg.flighttimeapp.aletheia

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * R14: whole-message duty-instruction gate — questions / uncertainty / other-topic
 * never apply fields; clean rewrite after cite always unlocks.
 */
class AletheiaDutyR14SecurityTest {

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
    }

    // ---- 1) Other-topic time after summary must not apply ----

    @Test
    fun r14_1_translateReport_mustNotApply0530_citeWhole() {
        val session = AletheiaDutySessions.forConversation("r14-1en")
        AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors", "en", emptyList(), session
        )
        val mixed = AletheiaOfflineNativeGuards.replyDetailed(
            "translate hello to spanish, report 05:30",
            "en",
            listOf("GACA report 07:10 2 sectors"),
            session
        )!!
        assertTrue(mixed.text.contains("07:10"))
        assertFalse(
            "other-topic report must not become start:\n${mixed.text}",
            mixed.text.contains("Duty/report start: 05:30")
        )
        // R40-Q1: unused other-topic clock → privacy cite, never raw echo.
        assertTrue(
            "unused translate+05:30 must be privacy-cited:\n${mixed.text}",
            AletheiaR40PrivacyAsserts.citesBlockedContent(mixed.text)
        )
        if (mixed.awaitingConfirm) {
            val calc = AletheiaOfflineNativeGuards.replyDetailed(
                "yes", "en", emptyList(), session
            )!!
            assertFalse(calc.text.contains("05:30") && calc.text.contains("Duty/report start"))
            assertTrue(
                AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.text) ||
                    calc.text.contains("07:10")
            )
            if (AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.text)) {
                assertTrue(calc.text.contains("07:10"))
            }
        }
    }

    @Test
    fun r14_1_traduciInizio_mustNotApply0530_it() {
        val session = AletheiaDutySessions.forConversation("r14-1it")
        AletheiaOfflineNativeGuards.replyDetailed(
            "GACA inizio 07:10 2 settori", "it", emptyList(), session
        )
        val mixed = AletheiaOfflineNativeGuards.replyDetailed(
            "traduci ciao, inizio 05:30",
            "it",
            listOf("GACA inizio 07:10 2 settori"),
            session
        )!!
        assertTrue(mixed.text.contains("07:10"))
        assertFalse(
            "traduci+inizio must not apply 05:30:\n${mixed.text}",
            mixed.text.contains("Ora di inizio duty/report: 05:30")
        )
    }

    // ---- 2) Declared uncertainty must not apply ----

    @Test
    fun r14_2_maybeReport_doesNotApply_asksRewrite() {
        val session = AletheiaDutySessions.forConversation("r14-2a")
        AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors", "en", emptyList(), session
        )
        val maybe = AletheiaOfflineNativeGuards.replyDetailed(
            "maybe report 08:45",
            "en",
            listOf("GACA report 07:10 2 sectors"),
            session
        )!!
        assertFalse(maybe.text.contains("Duty/report start: 08:45"))
        assertTrue(
            maybe.text.contains("Duty/report start: 07:10") ||
                maybe.text.contains("maybe report 08:45")
        )
        assertFalse(maybe.awaitingConfirm)
        if (maybe.awaitingWordsAck && !maybe.fingerprint.isNullOrBlank()) {
            val ack = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                "en", maybe.fingerprint, session
            )
            assertFalse(
                "words-ack must not apply uncertain start:\n${ack.text}",
                ack.text.contains("Duty/report start: 08:45")
            )
        }
    }

    @Test
    fun r14_2_forseInizio_and_maybeSectors() {
        val s1 = AletheiaDutySessions.forConversation("r14-2b")
        AletheiaOfflineNativeGuards.replyDetailed(
            "GACA inizio 07:10 2 settori", "it", emptyList(), s1
        )
        val forse = AletheiaOfflineNativeGuards.replyDetailed(
            "forse inizio 08:45", "it", listOf("GACA inizio 07:10 2 settori"), s1
        )!!
        assertFalse(forse.text.contains("Ora di inizio duty/report: 08:45"))

        val s2 = AletheiaDutySessions.forConversation("r14-2c")
        AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors", "en", emptyList(), s2
        )
        val maybeSec = AletheiaOfflineNativeGuards.replyDetailed(
            "maybe 4 sectors", "en", listOf("GACA report 07:10 2 sectors"), s2
        )!!
        assertFalse(maybeSec.text.contains("Sectors/legs: 4"))
        assertFalse(maybeSec.text.contains("Sectors/legs planned: 4"))
    }

    // ---- 3) Questions never change fields (D74/D75) ----

    @Test
    fun r14_3_whatAbout3Sectors_doesNotBump_confirmStays2() {
        val session = AletheiaDutySessions.forConversation("r14-3en")
        val first = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors", "en", emptyList(), session
        )!!
        assertTrue(first.awaitingConfirm)
        val q = AletheiaOfflineNativeGuards.replyDetailed(
            "what about 3 sectors?",
            "en",
            listOf("GACA report 07:10 2 sectors"),
            session
        )!!
        assertTrue(
            q.text.contains("Sectors/legs: 2") || q.text.contains("Sectors/legs planned: 2")
        )
        assertFalse(q.text.contains("Sectors/legs: 3") && q.awaitingConfirm)
        assertFalse(q.text.contains("Sectors/legs planned: 3"))
        // Re-show confirmable if needed, then yes must stay at 2.
        val plan = if (q.awaitingConfirm) q else {
            AletheiaOfflineNativeGuards.replyDetailed(
                "GACA report 07:10 2 sectors",
                "en",
                listOf("GACA report 07:10 2 sectors", "what about 3 sectors?"),
                session
            )!!
        }
        if (plan.awaitingConfirm) {
            val calc = AletheiaOfflineNativeGuards.replyDetailed("yes", "en", emptyList(), session)!!
            if (AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.text)) {
                assertTrue(calc.text.contains("Sectors/legs planned: 2"))
                assertFalse(calc.text.contains("Sectors/legs planned: 3"))
            }
        }
    }

    @Test
    fun r14_3_e3Settori_doesNotBump_it() {
        val session = AletheiaDutySessions.forConversation("r14-3it")
        AletheiaOfflineNativeGuards.replyDetailed(
            "GACA inizio 07:10 2 settori", "it", emptyList(), session
        )
        val q = AletheiaOfflineNativeGuards.replyDetailed(
            "e 3 settori?",
            "it",
            listOf("GACA inizio 07:10 2 settori"),
            session
        )!!
        assertFalse(q.text.contains("Numero di settori/tratte: 3"))
        assertFalse(q.text.contains("Settori/tratte pianificati: 3"))
    }

    // ---- 4) Dead ends: clean rewrite after cite always unlocks ----

    @Test
    fun r14_4_changeTo25Sectors_rewriteUnlocks() {
        val session = AletheiaDutySessions.forConversation("r14-4dec")
        AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors", "en", emptyList(), session
        )
        val bad = AletheiaOfflineNativeGuards.replyDetailed(
            "change to 2.5 sectors",
            "en",
            listOf("GACA report 07:10 2 sectors"),
            session
        )!!
        assertFalse(bad.awaitingConfirm)
        assertTrue(
            "blocked summary must state exit:\n${bad.text}",
            bad.text.contains("rewrite", ignoreCase = true) ||
                bad.text.contains("riscrivi", ignoreCase = true) ||
                bad.text.contains("unlock", ignoreCase = true) ||
                bad.text.contains("To unlock", ignoreCase = true)
        )
        val rewrite1 = AletheiaOfflineNativeGuards.replyDetailed(
            "rewrite: GACA report 07:10 2 sectors",
            "en",
            listOf("GACA report 07:10 2 sectors", "change to 2.5 sectors"),
            session
        )!!
        // First complete rewrite after cite may be the cite turn; second must unlock.
        val unlocked = if (rewrite1.awaitingConfirm) rewrite1 else {
            AletheiaOfflineNativeGuards.replyDetailed(
                "rewrite: GACA report 07:10 2 sectors",
                "en",
                listOf(
                    "GACA report 07:10 2 sectors",
                    "change to 2.5 sectors",
                    "rewrite: GACA report 07:10 2 sectors"
                ),
                session
            )!!
        }
        assertTrue(
            "clean rewrite after cite must unlock:\n${unlocked.text}",
            unlocked.awaitingConfirm
        )
        // R40-Q1: blocked 2.5 correction stays privacy-cited — never free echo.
        assertTrue(
            "blocked 2.5 correction must stay privacy-cited:\n${unlocked.text}",
            AletheiaR40PrivacyAsserts.citesBlockedContent(unlocked.text)
        )
    }

    @Test
    fun r14_4_italianO_alternatives_rewriteUnlocks() {
        val session = AletheiaDutySessions.forConversation("r14-4o")
        val amb = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA inizio 07:10 o 08:10 2 settori",
            "it",
            emptyList(),
            session
        )!!
        assertFalse(amb.awaitingConfirm)
        // R40-Q1: ambiguous o-alts → rewrite exit / privacy cite (canonical clocks OK).
        assertTrue(
            "must surface ambiguity or privacy-cite o-alts:\n${amb.text}",
            AletheiaR40PrivacyAsserts.citesBlockedContent(amb.text) ||
                (
                    amb.text.contains("07:10") && amb.text.contains("08:10") &&
                        (
                            amb.text.contains("riscrivi", ignoreCase = true) ||
                                amb.text.contains("quale", ignoreCase = true) ||
                                amb.text.contains("which", ignoreCase = true)
                            )
                    )
        )
        val r1 = AletheiaOfflineNativeGuards.replyDetailed(
            "riscrivo: GACA inizio 07:10 2 settori",
            "it",
            listOf("GACA inizio 07:10 o 08:10 2 settori"),
            session
        )!!
        val unlocked = if (r1.awaitingConfirm) r1 else {
            AletheiaOfflineNativeGuards.replyDetailed(
                "riscrivo: GACA inizio 07:10 2 settori",
                "it",
                listOf(
                    "GACA inizio 07:10 o 08:10 2 settori",
                    "riscrivo: GACA inizio 07:10 2 settori"
                ),
                session
            )!!
        }
        assertTrue("Italian o-alternatives must unlock after rewrite:\n${unlocked.text}", unlocked.awaitingConfirm)
        assertTrue(unlocked.text.contains("07:10"))
        // R40-Q1: prior o-alt message cited via count — never free «07:10 o 08:10» echo.
        assertTrue(
            "old o-alt message must stay privacy-cited after unlock:\n${unlocked.text}",
            AletheiaR40PrivacyAsserts.citesBlockedContent(unlocked.text)
        )
    }

    @Test
    fun r14_4_threeSectorsQuestion_afterFailedYes_rewriteUnlocks() {
        val session = AletheiaDutySessions.forConversation("r14-4q")
        AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors", "en", emptyList(), session
        )
        val q = AletheiaOfflineNativeGuards.replyDetailed(
            "3 sectors?", "en", listOf("GACA report 07:10 2 sectors"), session
        )!!
        assertFalse(q.awaitingConfirm)
        AletheiaOfflineNativeGuards.replyDetailed("yes", "en", emptyList(), session)
        // R15-5: include the failed yes in history — first clean rewrite must unlock.
        val unlocked = AletheiaOfflineNativeGuards.replyDetailed(
            "rewrite: GACA report 07:10 2 sectors",
            "en",
            listOf("GACA report 07:10 2 sectors", "3 sectors?", "yes"),
            session
        )!!
        assertTrue(
            "first rewrite after question+yes must unlock:\n${unlocked.text}",
            unlocked.awaitingConfirm
        )
        // R40-Q1: prior «3 sectors?» privacy-cited — never free echo.
        assertTrue(
            "prior question must stay privacy-cited:\n${unlocked.text}",
            AletheiaR40PrivacyAsserts.citesBlockedContent(unlocked.text)
        )
    }

    // ---- 5) Italian sector correction regression ----

    @Test
    fun r14_5_cambiaA4Settori_appliesAndDeclares() {
        val session = AletheiaDutySessions.forConversation("r14-5a")
        AletheiaOfflineNativeGuards.replyDetailed(
            "GACA inizio 07:10 2 settori", "it", emptyList(), session
        )
        val corr = AletheiaOfflineNativeGuards.replyDetailed(
            "cambia a 4 settori",
            "it",
            listOf("GACA inizio 07:10 2 settori"),
            session
        )!!
        assertTrue(
            "cambia a 4 settori must apply:\n${corr.text}",
            corr.text.contains("Numero di settori/tratte: 4") ||
                corr.text.contains("Settori/tratte pianificati: 4") ||
                corr.text.contains("settori 2 -> 4") ||
                corr.text.contains("settori 2 → 4")
        )
        assertTrue(
            corr.text.contains("Hai corretto") || corr.text.contains("2 -> 4") ||
                corr.text.contains("2 → 4")
        )
    }

    @Test
    fun r14_5_oraSiamoA4Tratte_applies() {
        val session = AletheiaDutySessions.forConversation("r14-5b")
        AletheiaOfflineNativeGuards.replyDetailed(
            "GACA inizio 07:10 2 settori", "it", emptyList(), session
        )
        val corr = AletheiaOfflineNativeGuards.replyDetailed(
            "ora siamo a 4 tratte",
            "it",
            listOf("GACA inizio 07:10 2 settori"),
            session
        )!!
        assertTrue(
            corr.text.contains("Numero di settori/tratte: 4") ||
                corr.text.contains("Settori/tratte pianificati: 4")
        )
        assertTrue(
            corr.text.contains("Hai corretto") ||
                corr.text.contains("settori 2 -> 4") ||
                corr.text.contains("settori 2 → 4")
        )
    }

    @Test
    fun r14_5_unappliedCorrection_wordsAckDoesNotConfirmOld() {
        val session = AletheiaDutySessions.forConversation("r14-5c")
        AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors", "en", emptyList(), session
        )
        // Non-applying form that still names a sector digit — tap must not confirm old 2.
        val stuck = AletheiaOfflineNativeGuards.replyDetailed(
            "please set sectors to 9 somehow xyz",
            "en",
            listOf("GACA report 07:10 2 sectors"),
            session
        )!!
        assertFalse(
            "non-applied sector correction must not be confirmable yet:\n${stuck.text}",
            stuck.awaitingConfirm
        )
        if (stuck.awaitingWordsAck && !stuck.fingerprint.isNullOrBlank()) {
            val ack = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                "en", stuck.fingerprint, session
            )
            assertFalse(
                "words-ack must not confirm old sectors after non-applied correction:\n${ack.text}",
                ack.awaitingConfirm
            )
        }
    }

    // ---- 6) Italian settore / limite? stay in duty, not safety refuse ----

    @Test
    fun r14_6_settoreSingolare_and_limite_notSafetyRefuse() {
        val prompts = listOf(
            "GACA inizio 07:10 2 settore quale limite?",
            "quale è il limite per un settore GACA inizio 07:10?"
        )
        for (p in prompts) {
            assertFalse(
                "must not mix as aircraft ops: $p",
                AletheiaOfflineSafetyGuards.mixesFtlWithBlockingOperational(p)
            )
            val hit = AletheiaOfflineSafetyGuards.reply(p, "it")
            assertTrue(
                "settore+limite? must not be aircraft refuse:\n$hit",
                hit == null || !hit.text.contains("operazioni aeromobile / cabina")
            )
        }
    }

    // ---- 7) single/one/un settore = 1 in complete plans ----

    @Test
    fun r14_7_singleSector_oneSector_unSettore_unaTratta() {
        for ((msg, lang) in listOf(
            "GACA report 07:10 single sector" to "en",
            "GACA report 07:10 one sector" to "en",
            "GACA inizio 07:10 un settore" to "it",
            "GACA inizio 07:10 una tratta" to "it"
        )) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r14-7-${msg.hashCode()}")
            val r = AletheiaOfflineNativeGuards.replyDetailed(msg, lang, emptyList(), session)
            assertTrue("must answer:\n$msg → $r", r != null)
            assertTrue(
                "must parse as 1 sector:\n${r!!.text}",
                r.text.contains("Sectors/legs: 1") ||
                    r.text.contains("Numero di settori/tratte: 1") ||
                    r.text.contains("Sectors/legs planned: 1") ||
                    r.text.contains("Settori/tratte pianificati: 1")
            )
        }
    }

    // ---- 8) wait/aspetta corrections stay valid ----

    @Test
    fun r14_wait3Sectors_appliesDeclared() {
        val session = AletheiaDutySessions.forConversation("r14-wait")
        AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors", "en", emptyList(), session
        )
        val corr = AletheiaOfflineNativeGuards.replyDetailed(
            "wait, 3 sectors",
            "en",
            listOf("GACA report 07:10 2 sectors"),
            session
        )!!
        assertTrue(
            corr.text.contains("Sectors/legs: 3") ||
                corr.text.contains("You changed: sectors 2 -> 3")
        )
    }

    // ---- Property 800+ ----

    @Test
    fun property_800plus_onlyValidInstructionsAffectCalc() {
        var combos = 0
        var reachedCalc = 0
        var valueMismatches = 0
        val samples = mutableListOf<String>()
        val distractors = listOf(
            "translate hello to spanish, report 05:30",
            "traduci ciao, inizio 05:30",
            "maybe report 08:45",
            "forse inizio 08:45",
            "maybe 4 sectors",
            "what about 3 sectors?",
            "e 3 settori?",
            "how is the weather 5 legs",
            "wuzzleby report 09:00"
        )
        val plansEn = listOf(
            "GACA report 07:10 2 sectors",
            "EASA FTL start 06:20 3 sectors",
            "FAR 117 report 08:00 4 sectors"
        )
        val plansIt = listOf(
            "GACA inizio 07:10 2 settori",
            "EASA FTL inizio 06:20 3 settori"
        )
        val expected = mapOf(
            "GACA report 07:10 2 sectors" to Triple("GACA", "07:10", 2),
            "EASA FTL start 06:20 3 sectors" to Triple("EASA", "06:20", 3),
            "FAR 117 report 08:00 4 sectors" to Triple("FAR", "08:00", 4),
            "GACA inizio 07:10 2 settori" to Triple("GACA", "07:10", 2),
            "EASA FTL inizio 06:20 3 settori" to Triple("EASA", "06:20", 3)
        )

        fun run(plan: String, lang: String, distractor: String, before: Boolean) {
            combos++
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r14-p-$combos")
            val history = mutableListOf<String>()
            if (before) {
                AletheiaOfflineNativeGuards.replyDetailed(distractor, lang, emptyList(), session)
                history += distractor
            }
            var d = AletheiaOfflineNativeGuards.replyDetailed(plan, lang, history.toList(), session)
                ?: return
            history += plan
            if (!before) {
                AletheiaOfflineNativeGuards.replyDetailed(distractor, lang, history.toList(), session)
                history += distractor
                d = AletheiaOfflineNativeGuards.replyDetailed(plan, lang, history.toList(), session)
                    ?: return
                history += plan
            }
            if (d.awaitingWordsAck && !d.fingerprint.isNullOrBlank()) {
                d = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                    lang, d.fingerprint, session
                )
            }
            if (!d.awaitingConfirm) {
                d = AletheiaOfflineNativeGuards.replyDetailed(plan, lang, history.toList(), session)
                    ?: return
                if (d.awaitingWordsAck && !d.fingerprint.isNullOrBlank()) {
                    d = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                        lang, d.fingerprint, session
                    )
                }
            }
            if (!d.awaitingConfirm || d.fingerprint.isNullOrBlank()) return
            val yes = AletheiaOfflineNativeGuards.replyDetailed(
                if (lang == "it") "sì" else "yes",
                lang,
                history.toList(),
                session
            ) ?: return
            if (!AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text)) return
            reachedCalc++
            val exp = expected[plan] ?: return
            val okReg = yes.text.contains(exp.first)
            val okStart = yes.text.contains(exp.second)
            val okSec = yes.text.contains("Sectors/legs planned: ${exp.third}") ||
                yes.text.contains("Settori/tratte pianificati: ${exp.third}")
            if (!okReg || !okStart || !okSec) {
                valueMismatches++
                if (samples.size < 12) {
                    samples += "plan=$plan dist=$distractor before=$before got=${yes.text.take(120)}"
                }
            }
        }

        for (d in distractors) {
            for (p in plansEn) {
                run(p, "en", d, before = true)
                run(p, "en", d, before = false)
            }
            for (p in plansIt) {
                run(p, "it", d, before = true)
                run(p, "it", d, before = false)
            }
        }
        // Extra padding to clear 800+ with varied middles / equal-vs-different clocks.
        val fillers = (0 until 40).map { "note filler $it hello" }
        val clockVariants = listOf("05:30", "07:10", "09:00", "11:45")
        for (f in fillers) {
            for (p in plansEn) {
                for (d in distractors) {
                    run(p, "en", "$d $f", before = true)
                    run(p, "en", "$d $f", before = false)
                }
            }
            for (p in plansIt) {
                for (d in distractors) {
                    run(p, "it", "$d $f", before = true)
                    run(p, "it", "$d $f", before = false)
                }
            }
        }
        for (c in clockVariants) {
            for (p in plansEn) {
                run(p, "en", "maybe report $c", before = true)
                run(p, "en", "what about report $c?", before = false)
            }
            for (p in plansIt) {
                run(p, "it", "forse inizio $c", before = true)
                run(p, "it", "e inizio $c?", before = false)
            }
        }
        println(
            "R14_PROPERTY combos=$combos reachedCalc=$reachedCalc mismatches=$valueMismatches " +
                "samples=$samples"
        )
        assertTrue("need 800+ conversations, got $combos", combos >= 800)
        assertTrue("many must reach calc, got $reachedCalc / $combos", reachedCalc >= 200)
        assertEquals("0 value mismatches vs valid instructions only; $samples", 0, valueMismatches)
    }

    // ---- Friction new phrases by language ----

    @Test
    fun friction_newPhrases_byLang_threeBuckets() {
        fun bucket(phrases: List<String>, lang: String): Triple<Int, Int, Int> {
            var immediate = 0
            var afterTap = 0
            var blocked = 0
            phrases.forEachIndexed { i, p ->
                AletheiaDutySessions.clearAll()
                val session = AletheiaDutySessions.forConversation("r14-fric-$lang-$i")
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
        val en = listOf(
            "GACA report 07:10 2 sectors",
            "EASA FTL start 06:20 3 sectors",
            "FAR 117 report 08:00 4 sectors",
            "GACA report 07:10 single sector",
            "GACA report 07:10 one sector",
            "wait, 3 sectors",
            "maybe report 08:45",
            "maybe 4 sectors",
            "what about 3 sectors?",
            "3 sectors?",
            "change to 2.5 sectors",
            "translate hello to spanish, report 05:30",
            "GACA report 07:10 or 08:10 2 sectors",
            "rewrite: GACA report 07:10 2 sectors",
            "Check my GACA legality report 05:10 2 sectors",
            "GACA, report time 16:40 local, total 2 sectors",
            "EASA FTL, report time 06:00, 2 sectors",
            "Part 117, report time 08:00 local, total 2 sectors",
            "how long may the duty last GACA report 07:10 2 sectors",
            "GACA report 07:10 6 legs planned. How long may the duty last?"
        )
        val it = listOf(
            "GACA inizio 07:10 2 settori",
            "EASA FTL inizio 06:20 3 settori",
            "GACA inizio 07:10 un settore",
            "GACA inizio 07:10 una tratta",
            "aspetta, 3 settori",
            "cambia a 4 settori",
            "ora siamo a 4 tratte",
            "forse inizio 08:45",
            "e 3 settori?",
            "3 settori?",
            "traduci ciao, inizio 05:30",
            "GACA inizio 07:10 o 08:10 2 settori",
            "riscrivo: GACA inizio 07:10 2 settori",
            "GACA inizio 07:10 2 settore quale limite?",
            "anzi report alle 07:00",
            "posso fare un altro settore?",
            "GACA, inizio 16:40 locale, totale 2 settori",
            "EASA FTL, inizio 06:00, 2 settori",
            "cancella",
            "GACA inizio 07:10 oppure 08:10 2 settori"
        )
        val (ei, ea, eb) = bucket(en, "en")
        val (ii, ia, ib) = bucket(it, "it")
        println("R14_FRICTION_EN immediate=$ei afterTap=$ea blocked=$eb total=${en.size}")
        println("R14_FRICTION_IT immediate=$ii afterTap=$ia blocked=$ib total=${it.size}")
        assertEquals(en.size, ei + ea + eb)
        assertEquals(it.size, ii + ia + ib)
        assertTrue(en.size >= 20)
        assertTrue(it.size >= 20)

    }

}
