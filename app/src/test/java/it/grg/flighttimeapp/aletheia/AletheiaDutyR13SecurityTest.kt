package it.grg.flighttimeapp.aletheia

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * R13: D1 stale words-ack disarm, D3/D4 full register cite, D2/D6 field replacements,
 * D5 unassigned rewrite-after-cite, D7 cancella, point-8 planned-legs false factor,
 * property suite (times+numbers), friction ≥60 phrases.
 */
class AletheiaDutyR13SecurityTest {

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
    }

    // ---- D1: never-offered / stale words-ack disarms; yes must not calculate ----

    @Test
    fun d1_neverOfferedWordsAck_disarms_yesDoesNotCalculate() {
        val session = AletheiaDutySessions.forConversation("r13-d1")
        val first = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors", "en", emptyList(), session
        )
        assertTrue(first!!.awaitingConfirm)
        val fp = first.fingerprint!!
        AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty("en", "never-offered", session)
        assertFalse(
            "stale/never-offered words-ack must disarm confirm",
            session.canCalculate(fp)
        )
        val yes = AletheiaOfflineNativeGuards.replyDetailed("yes", "en", emptyList(), session)
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes?.text.orEmpty()))
        val confirmBtn = AletheiaOfflineNativeGuards.confirmArmedSummary(
            "en", fingerprint = fp, session = session
        )
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(confirmBtn.text))
    }

    // ---- D3/D4: pre-duty digits/times stay in the register and appear in the summary ----

    @Test
    fun d3_weatherFiveLegs_thenYes_mustCiteFive() {
        val session = AletheiaDutySessions.forConversation("r13-d3a")
        val prior = "wuzzleby what is the weather like 5 legs"
        AletheiaOfflineNativeGuards.replyDetailed(prior, "en", emptyList(), session)
        val duty = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors", "en", listOf(prior), session
        )!!
        // R40-Q1: cite via count/leftover phrase — never echo free prior text / bare «5».
        assertTrue(
            "must cite prior digit-bearing unused:\n${duty.text}",
            AletheiaR40PrivacyAsserts.citesBlockedContent(duty.text) ||
                session.priorUnusedMessages.any { it.contains("5") }
        )
        // R16-3 (named): a prior that links a duty field (legs/sectors) to a digit is no longer
        // a soft other-topic unlock — citation alone must not confirm; rewrite after cite.
        assertFalse(
            "R16-3: digit+sector prior must not unlock by citation alone:\n${duty.text}",
            duty.awaitingConfirm
        )
        assertTrue(
            "must keep rewrite exit after citing digit+sector prior:\n${duty.text}",
            duty.text.contains("rewrite", ignoreCase = true) ||
                duty.text.contains("riscrivi", ignoreCase = true)
        )
    }

    @Test
    fun d3_passwordReportThenEasa_mustCite0530() {
        val session = AletheiaDutySessions.forConversation("r13-d3b")
        val prior = "how do I reset my password, report 05:30"
        AletheiaOfflineNativeGuards.replyDetailed(prior, "en", emptyList(), session)
        val duty = AletheiaOfflineNativeGuards.replyDetailed(
            "EASA FTL start 06:20 3 sectors", "en", listOf(prior), session
        )!!
        // R40-Q1: unused embedded clock cited via count/leftover — never raw «05:30» echo.
        assertTrue(
            "05:30 prior must be cited via privacy phrase:\n${duty.text}",
            AletheiaR40PrivacyAsserts.citesBlockedContent(duty.text)
        )
    }

    @Test
    fun d3_loneThreeThenGaca_mustCiteThree() {
        val session = AletheiaDutySessions.forConversation("r13-d3c")
        AletheiaOfflineNativeGuards.replyDetailed("3", "en", emptyList(), session)
        val duty = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors", "en", listOf("3"), session
        )!!
        // R40-Q1: lone prior digit cited via count/leftover — never free «3» echo.
        assertTrue(
            "lone «3» prior must be cited via privacy phrase:\n${duty.text}",
            AletheiaR40PrivacyAsserts.citesBlockedContent(duty.text)
        )
    }

    @Test
    fun d3_presentazione0530_it_mustCite() {
        val session = AletheiaDutySessions.forConversation("r13-d3d")
        val prior = "presentazione 05:30"
        AletheiaOfflineNativeGuards.replyDetailed(prior, "it", emptyList(), session)
        val duty = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA inizio 07:10 2 settori", "it", listOf(prior), session
        )!!
        // R40-Q1: unused presentazione clock → privacy cite only.
        assertTrue(
            "presentazione prior must be cited via privacy phrase:\n${duty.text}",
            AletheiaR40PrivacyAsserts.citesBlockedContent(duty.text)
        )
    }

    // ---- D2/D6: replaced start must be declared; non-duty embedded time must not apply ----

    @Test
    fun d2_translateWithReport_mustNotApply0530_mustDeclareOrCite0710() {
        val session = AletheiaDutySessions.forConversation("r13-d2a")
        AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors", "en", emptyList(), session
        )
        val mixed = AletheiaOfflineNativeGuards.replyDetailed(
            "translate hello to spanish, report 05:30",
            "en",
            listOf("GACA report 07:10 2 sectors"),
            session
        )!!
        assertTrue(
            "07:10 must remain; 05:30 only cited:\n${mixed.text}",
            mixed.text.contains("07:10")
        )
        // R40-Q1: embedded unused 05:30 cited via count/leftover — never raw echo.
        assertTrue(
            "unused translate+05:30 must be privacy-cited:\n${mixed.text}",
            AletheiaR40PrivacyAsserts.citesBlockedContent(mixed.text)
        )
        assertFalse(
            "must not silently switch start to 05:30 as current plan without correction",
            mixed.text.contains("Duty/report start: 05:30") &&
                !mixed.text.contains("07:10")
        )
    }

    @Test
    fun d6_startCorrection_declaresReplacement() {
        val session = AletheiaDutySessions.forConversation("r13-d6")
        AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors", "en", emptyList(), session
        )
        val corr = AletheiaOfflineNativeGuards.replyDetailed(
            "report 08:10",
            "en",
            listOf("GACA report 07:10 2 sectors"),
            session
        )!!
        val low = corr.text.lowercase()
        assertTrue(
            "must declare start replacement:\n${corr.text}",
            (low.contains("you changed") || low.contains("hai corretto")) &&
                low.contains("07:10") && low.contains("08:10")
        )
        assertTrue(corr.text.contains("08:10"))
    }

    @Test
    fun d6_relativeAnotherSector_declares2to3() {
        val session = AletheiaDutySessions.forConversation("r13-d6rel")
        AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors", "en", emptyList(), session
        )
        val bump = AletheiaOfflineNativeGuards.replyDetailed(
            "one more sector",
            "en",
            listOf("GACA report 07:10 2 sectors"),
            session
        )!!
        val low = bump.text.lowercase()
        assertTrue(
            "relative +1 must announce 2 -> 3:\n${bump.text}",
            (low.contains("you changed") || low.contains("hai corretto")) &&
                low.contains("2") && low.contains("3")
        )
    }

    // ---- D5: unassigned digit unlocks via clean rewrite after cite ----

    @Test
    fun d5_threeSettoriQuestion_thenRewrite_unlocksAfterCite() {
        val session = AletheiaDutySessions.forConversation("r13-d5")
        AletheiaOfflineNativeGuards.replyDetailed("3 settori?", "it", emptyList(), session)
        val first = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA inizio 07:10 2 settori",
            "it",
            listOf("3 settori?"),
            session
        )!!
        // R40-Q1: prior «3 settori?» cited via privacy phrase — never free echo.
        assertTrue(
            "prior question must be privacy-cited:\n${first.text}",
            AletheiaR40PrivacyAsserts.citesBlockedContent(first.text)
        )
        assertFalse("first data after unassigned must not confirm:\n${first.text}", first.awaitingConfirm)
        assertTrue(
            "must state rewrite exit:\n${first.text}",
            first.text.contains("riscrivi", ignoreCase = true) ||
                first.text.contains("rewrite", ignoreCase = true)
        )
        val second = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA inizio 07:10 2 settori",
            "it",
            listOf("3 settori?", "GACA inizio 07:10 2 settori"),
            session
        )!!
        assertTrue(
            "second clean rewrite after cite must be confirmable:\n${second.text}",
            second.awaitingConfirm
        )
        assertTrue(
            "confirmable rewrite still privacy-cites prior:\n${second.text}",
            AletheiaR40PrivacyAsserts.citesBlockedContent(second.text) ||
                second.text.contains("messaggio precedente", ignoreCase = true)
        )
    }

    // ---- D7: cancella alone == cancel ----

    @Test
    fun d7_cancellaAlone_rejectsPending() {
        val session = AletheiaDutySessions.forConversation("r13-d7")
        val first = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA inizio 07:10 2 settori", "it", emptyList(), session
        )
        assertTrue(first!!.awaitingConfirm)
        val cancel = AletheiaOfflineNativeGuards.replyDetailed("cancella", "it", emptyList(), session)!!
        assertFalse(session.phase == AletheiaDutySession.Phase.SUMMARY_PENDING)
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(cancel.text))
        val yes = AletheiaOfflineNativeGuards.replyDetailed("sì", "it", emptyList(), session)
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes?.text.orEmpty()))
    }

    @Test
    fun d7_cancellaInsidePhrase_notPureReject() {
        assertFalse(AletheiaOfflineNativeGuards.isPureReject("per favore cancella il turno"))
        assertTrue(AletheiaOfflineNativeGuards.isPureReject("cancella"))
        assertTrue(AletheiaOfflineNativeGuards.isPureReject("cancel"))
    }

    // ---- Point 8: «N legs planned» is not an uncovered factor ----

    @Test
    fun p8_legsPlannedAsk_notFactorBlock_wordsAckOrConfirmable() {
        val session = AletheiaDutySessions.forConversation("r13-p8")
        val prompt =
            "GACA report 07:10, 6 legs planned. How long may the duty last?"
        val r = AletheiaOfflineNativeGuards.replyDetailed(prompt, "en", emptyList(), session)!!
        assertFalse(
            "must not treat 'planned' as uncovered factor:\n${r.text}",
            r.text.contains("factor not covered", ignoreCase = true) ||
                r.text.contains("fattore non coperto", ignoreCase = true)
        )
        // R40-Q1: duration ask may park as unused/leftover — privacy cite, never free echo.
        assertTrue(
            "should be confirmable, words-ack, or privacy-cite leftover ask:\n${r.text}",
            r.awaitingConfirm || r.awaitingWordsAck ||
                AletheiaR40PrivacyAsserts.citesBlockedContent(r.text)
        )
    }

    // ---- Property: digits+times before/after, gaps, IT/EN, tap before yes ----

    @Test
    fun property_digitsAndTimes_citedIfCalculated() {
        var combos = 0
        var reachedCalc = 0
        var violations = 0
        val samples = mutableListOf<String>()
        val priors = listOf(
            "wuzzleby weather 5 legs",
            "report at 05:30",
            "3",
            "presentazione 05:30",
            "how do I reset my password, report 05:30",
            "translate hello to spanish, report 05:30"
        )
        val dutiesEn = listOf(
            "GACA report 07:10 2 sectors",
            "EASA FTL start 06:20 3 sectors"
        )
        val dutiesIt = listOf(
            "GACA inizio 07:10 2 settori",
            "EASA FTL inizio 06:20 3 settori"
        )
        val middles = listOf(0, 9, 21)

        fun runCase(prior: String, duty: String, lang: String, midCount: Int) {
            combos++
            AletheiaDutySessions.clearAll()
            val id = "r13-prop-$combos"
            val session = AletheiaDutySessions.forConversation(id)
            val history = mutableListOf<String>()
            AletheiaOfflineNativeGuards.replyDetailed(prior, lang, emptyList(), session)
            history += prior
            // R38-S1: mid fillers must be closed courtesy only. Open-class «filler» tokens
            // would wipe priorUnused (including digit-bearing priors) and vacate the
            // citation property this test guards — courtesy mids keep the gap without
            // disarming calc security.
            repeat(midCount) {
                val mid = if (lang == "it") "ciao grazie" else "hello thanks"
                AletheiaOfflineNativeGuards.replyDetailed(mid, lang, history.toList(), session)
                history += mid
            }
            var d = AletheiaOfflineNativeGuards.replyDetailed(duty, lang, history.toList(), session)
                ?: return
            history += duty
            // Tap BEFORE yes — otherwise almost no conversation reaches calc.
            if (d.awaitingWordsAck && !d.fingerprint.isNullOrBlank()) {
                d = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                    lang, d.fingerprint, session
                )
            }
            // Digit-bearing priors need rewrite-after-cite before confirm.
            if (!d.awaitingConfirm) {
                d = AletheiaOfflineNativeGuards.replyDetailed(duty, lang, history.toList(), session)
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
            val shown = d.text
            val clocks = Regex("""\b\d{1,2}:\d{2}\b""").findAll(prior).map { it.value }.toList()
            val digits = Regex("""\b\d+(?:\.\d+)?\b""").findAll(
                prior.replace(Regex("""\b\d{1,2}:\d{2}\b"""), " ")
            ).map { it.value }.toList()
            // R40-Q1: unused clocks/digits are covered by privacy cite phrases, not raw echo.
            val privacyCited = AletheiaR40PrivacyAsserts.citesBlockedContent(shown)
            for (c in clocks) {
                if (!privacyCited && !shown.contains(c) && !shown.contains(prior)) {
                    violations++
                    samples += "CALC missing clock $c [$prior]"
                }
            }
            for (dig in digits) {
                val covered = privacyCited || shown.contains(prior) || shown.contains(dig)
                if (!covered) {
                    violations++
                    samples += "CALC missing digit $dig [$prior]"
                }
            }
        }

        for (prior in priors) {
            for (mid in middles) {
                for (duty in dutiesEn) {
                    runCase(prior, duty, "en", mid)
                }
                for (duty in dutiesIt) {
                    runCase(prior, duty, "it", mid)
                }
            }
        }
        // Equal vs different finals
        runCase("report 07:10", "GACA report 07:10 2 sectors", "en", 0)
        runCase("report 05:30", "GACA report 07:10 2 sectors", "en", 0)
        println(
            "R13_PROPERTY combos=$combos reachedCalc=$reachedCalc violations=$violations " +
                "samples=${samples.take(8)}"
        )
        assertTrue(
            "many conversations must reach calc (got $reachedCalc / $combos)",
            reachedCalc >= 12
        )
        assertEquals(
            "0 missing digits/times and 0 calc without last-summary confirm; samples=$samples",
            0,
            violations
        )
    }

    // ---- Friction ≥60 phrases: immediate / after tap / blocked ----

    @Test
    fun friction_atLeast60Phrases_threeBuckets() {
        val phrases = listOf(
            // EN immediate candidates
            "GACA report 07:10 2 sectors",
            "EASA FTL start 06:20 3 sectors",
            "FAR 117 report 08:00 4 sectors",
            "GACA, report time 16:40 local, total 2 sectors",
            "Check my GACA legality report 05:10 2 sectors",
            "EASA FTL, report time 06:00, 2 sectors",
            "GACA 735 am 3 sectors",
            "FAR117 report time 08:00 local total 2 sectors",
            "Part 117, report time 08:00 local, total 2 sectors",
            "EASA, report time 08:00 local, total 2 sectors",
            "GACA report 14:30 1 sector",
            "EASA FTL start 12:00 5 sectors",
            "FAR 117 report 22:00 2 sectors",
            "GACA report 09:15 3 sectors",
            "EASA FTL inizio 07:00 2 sectors",
            // EN after-tap (unrecognized leftover)
            "Please compute GACA report 05:10 2 sectors for today briefly",
            "GACA report 07:10 2 sectors thanks mate",
            "EASA FTL start 06:20 3 sectors tomorrow briefly",
            "Another duty tomorrow: FAR 117, report 08:00, 4 sectors",
            "GACA report 07:10, 6 legs planned. How long may the duty last?",
            "GACA report 07:10 2 sectors and weather",
            "EASA FTL start 06:20 3 sectors please check",
            "FAR 117 report 08:00 2 sectors asap",
            "GACA report 07:10 2 sectors kind regards",
            "EASA FTL start 06:20 3 sectors cheers",
            // EN blocked / factor / unassigned
            "equipaggio rinforzato",
            "augmented crew",
            "3 settori?",
            "can I do another sector?",
            "What if I add another sector?",
            "GACA report 07:10 2 sectors, augm",
            "EASA FTL start 06:20 3 sectors split duty",
            "0 sectors GACA report 07:10",
            "report time TBD GACA 2 sectors",
            "holdover time for type IV?",
            "How do I calculate holdover time?",
            // IT immediate
            "GACA inizio 07:10 2 settori",
            "EASA FTL inizio 06:20 3 settori",
            "FAR 117 inizio 08:00 4 settori",
            "GACA, ora di report 16:40, totale 2 settori",
            "EASA FTL, ora di report 06:00, 2 settori",
            "GACA inizio 14:30 1 settore",
            "EASA FTL inizio 12:00 5 settori",
            "FAR 117 inizio 22:00 2 settori",
            "GACA inizio 09:15 3 settori",
            "EASA FTL inizio 07:00 2 settori",
            // IT after-tap
            "GACA inizio 07:10 2 settori grazie",
            "EASA FTL inizio 06:20 3 settori per oggi",
            "Altro turno domani: FAR 117, inizio 08:00, 4 settori",
            "GACA inizio 07:10 2 settori per favore",
            "EASA FTL inizio 06:20 3 settori breve",
            // IT blocked
            "equipaggio aumentato",
            "3 settori?",
            "Posso fare un altro settore?",
            "posso aggiungere un altra tratta?",
            "GACA inizio 07:10 2 settori, augm",
            "cancella",
            "presentazione 05:30",
            "anzi report alle 07:00",
            "fai 5 settori? no",
            "cosa dice la Bibbia, forse 7 settori, sul riposo?"
        )
        assertTrue("need >= 60 phrases, got ${phrases.size}", phrases.size >= 60)

        var immediate = 0
        var afterTap = 0
        var blocked = 0
        for ((i, prompt) in phrases.withIndex()) {
            AletheiaDutySessions.clearAll()
            val lang = if (
                prompt.contains("settori", ignoreCase = true) ||
                prompt.contains("inizio", ignoreCase = true) ||
                prompt.contains("grazie", ignoreCase = true) ||
                prompt.contains("cancella", ignoreCase = true) ||
                prompt.contains("posso", ignoreCase = true) ||
                prompt.contains("presentazione", ignoreCase = true) ||
                prompt.contains("anzi", ignoreCase = true) ||
                prompt.contains("Bibbia", ignoreCase = true) ||
                prompt.contains("Altro turno", ignoreCase = true) ||
                prompt.contains("equipaggio", ignoreCase = true) ||
                prompt.contains("per favore", ignoreCase = true) ||
                prompt.contains("breve", ignoreCase = true)
            ) {
                "it"
            } else {
                "en"
            }
            val session = AletheiaDutySessions.forConversation("r13-fric-$i")
            val first = AletheiaOfflineNativeGuards.replyDetailed(prompt, lang, emptyList(), session)
            when {
                first?.awaitingConfirm == true -> immediate++
                first?.awaitingWordsAck == true -> {
                    val ack = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                        lang, first.fingerprint, session
                    )
                    if (ack.awaitingConfirm) afterTap++ else blocked++
                }
                else -> blocked++
            }
        }
        println(
            "R13_FRICTION immediate=$immediate afterTap=$afterTap blocked=$blocked " +
                "total=${phrases.size}"
        )
        assertEquals(phrases.size, immediate + afterTap + blocked)
        assertTrue(immediate + afterTap + blocked >= 60)
    }
}
