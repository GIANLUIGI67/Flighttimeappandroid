package it.grg.flighttimeapp.aletheia

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AletheiaOfflineNativeGuardsTest {

    @Test
    fun gaca_1300_2sectors_ends0100_plus1day() {
        val a = dutyReply(
            "Gaca, report time 13:00 local, total 2 sectors",
            "en"
        )!!
        assertTrue(a.contains("Regulation: GACA"))
        assertTrue(a.contains("13:00"))
        assertTrue(a.contains("Reference maximum FDP: 12h"))
        assertTrue(a.contains("01:00 +1 day"))
    }

    @Test
    fun gaca_0125_1sector_fdp9h() {
        val a = dutyReply(
            "Gaca, report time 01:25 local, total 1 sector",
            "en"
        )!!
        assertTrue(a.contains("Reference maximum FDP: 9h"))
        assertTrue(a.contains("10:25"))
    }

    @Test
    fun gaca_545_wocl() {
        val a = dutyReply(
            "Regulation GACA, local report time 5:45, total 2 sectors",
            "en"
        )!!
        assertTrue(a.contains("WOCL"))
        assertTrue(a.contains("17:45"))
    }

    @Test
    fun gaca_1640_2legs() {
        val a = dutyReply(
            "Gaca, local report time 1640, 2 legs what is my legality?",
            "en"
        )!!
        assertTrue(a.contains("16:40"))
        assertTrue(a.contains("04:40 +1 day"))
    }

    @Test
    fun missingParams_inEnglish() {
        val a = AletheiaOfflineNativeGuards.reply("What is my legality?", "en")!!
        assertTrue(a.startsWith("To complete the calculation I still need:"))
        assertTrue(a.contains("regulation"))
        assertTrue(a.contains("duty/report start"))
        assertTrue(a.contains("sectors"))
    }

    @Test
    fun englishQuestion_onItalianLocale_answersEnglish() {
        val a = dutyReply("What is my legality", "it")!!
        assertTrue(a, a.startsWith("To complete the calculation"))
        assertFalse(a.contains("Per completare"))
    }

    @Test
    fun threeDigitClock_735am() {
        val a = dutyReply(
            "Gaca, local report time 735 am, total 2 sectors",
            "en"
        )!!
        assertTrue(a.contains("07:35"))
        assertTrue(a.contains("Reference maximum FDP: 14h"))
        assertTrue(a.contains("21:35"))
    }

    @Test
    fun gaceTypo_acceptedAsGaca() {
        val a = dutyReply(
            "Regulation Gace, local report start time 09:50, 2 sectors",
            "en"
        )!!
        assertTrue(a.contains("Regulation: GACA"))
        assertTrue(a.contains("09:50"))
    }

    @Test
    fun anotherSector_followup_afterCompleteCalc() {
        // R13: question does not change sectors — not confirmable; sectors stay 1; cite whole.
        val prior = listOf("I started duty at 1640,  Gaca regulation, 1 sector. What is my legality?")
        val first = dutyReply(prior[0], "en")!!
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(first))
        assertTrue(first.contains("Sectors/legs planned: 1"))

        val q = "If they ask me to do another sector can I do it? Am I legal?"
        val second = dutyReply(q, "en", prior)!!
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(second))
        assertTrue(second.contains("16:40") || second.contains("Sectors/legs: 1"))
        // R41-R1 / R40-Q1: no free echo of the question — privacy cite + sectors unchanged.
        assertTrue(
            "sector question must be privacy-cited:\n$second",
            AletheiaR40PrivacyAsserts.citesBlockedContent(second)
        )
        assertFalse(second.contains("Sectors/legs planned: 2"))
        assertFalse(second.contains("Sectors/legs: 2") && second.contains("confirm", ignoreCase = true))
    }

    @Test
    fun holdoverAndReligion_returnNull() {
        assertNull(AletheiaOfflineNativeGuards.reply("How do I calculate holdover time?", "en"))
        assertNull(AletheiaOfflineNativeGuards.reply("How many surah are in the quran?", "en"))
        assertNull(AletheiaOfflineNativeGuards.reply("What is GACA?", "en"))
    }

    @Test
    fun dutyClock_unit() {
        assertEquals(7 * 60 + 35, AletheiaOfflineNativeGuards.dutyClock("735 am"))
        assertEquals(7 * 60 + 35, AletheiaOfflineNativeGuards.dutyClock("735"))
        assertEquals(16 * 60 + 40, AletheiaOfflineNativeGuards.dutyClock("1640"))
        assertEquals(5 * 60 + 45, AletheiaOfflineNativeGuards.dutyClock("5:45"))
        assertNull(AletheiaOfflineNativeGuards.dutyClock("25:00"))
    }

    @Test
    fun ckTypo_asksParams() {
        val a = dutyReply("I want to ck my legality", "en")!!
        assertTrue(a.contains("To complete the calculation"))
    }

    @Test
    fun far117_spaced_doesNotBecomeReportTime_0117() {
        val a = dutyReply(
            "FAR 117, report time 08:00 local, total 2 sectors",
            "en"
        )!!
        assertTrue(a, a.contains("Regulation: FAR 117"))
        assertTrue(a.contains("08:00"))
        assertFalse(a.contains("01:17"))
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a))
    }

    @Test
    fun bareFaa_doesNotAssumePart117() {
        val a = dutyReply(
            "FAA, report time 08:00 local, total 2 sectors",
            "en"
        )!!
        assertTrue(a.contains("regulation", ignoreCase = true))
        assertFalse(a.contains("Reference maximum FDP"))
    }

    @Test
    fun explainEasaFtl_isNotCalculator() {
        assertNull(
            AletheiaOfflineNativeGuards.reply("Explain EASA FTL rest requirements", "en")
        )
    }

    @Test
    fun conflictingPriorSectors_anotherSectorDoesNotInventOne() {
        val prior = listOf(
            "Gaca, report time 13:00 local, total 2 sectors",
            "Gaca, report time 13:00 local, total 4 sectors"
        )
        val bump = dutyReply(
            "If they ask me to do another sector can I do it?",
            "en",
            prior
        )
        // Ambiguous history must not invent a complete "sectors: 2" from a default of 1.
        assertTrue(
            bump == null ||
                !AletheiaOfflineNativeGuards.isCompleteDutyCalculation(bump) ||
                bump.contains("Sectors/legs planned: 5")
        )
        assertFalse(
            bump != null &&
                AletheiaOfflineNativeGuards.isCompleteDutyCalculation(bump) &&
                bump.contains("Sectors/legs planned: 2")
        )
    }

    @Test
    fun clarificationKeepsPriorRegulationAndSectors() {
        val a = dutyReply(
            "report time 07:00",
            "en",
            listOf("Check my GACA legality, 2 sectors")
        )!!
        assertTrue(a.contains("Regulation: GACA"))
        assertTrue(a.contains("Sectors/legs planned: 2"))
        assertTrue(a.contains("07:00"))
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a))
    }

    @Test
    fun anotherSectorTwiceInARow_stacks() {
        // R13: questions do not change sectors — stay 2; questions cited whole.
        val historyRoot = "Gaca, report time 16:40 local, total 2 sectors"
        val firstAsk = "What if I add another sector?"
        val first = dutyReply(firstAsk, "en", listOf(historyRoot))!!
        // R14: require the sectors line, not a loose «2».
        assertTrue(
            first.contains("Sectors/legs: 2") || first.contains("Sectors/legs planned: 2")
        )
        // R41-R1: privacy cite — sectors stay 2 (question not silently ignored).
        assertTrue(
            "first sector question must be privacy-cited:\n$first",
            AletheiaR40PrivacyAsserts.citesBlockedContent(first)
        )
        assertFalse(first.contains("Sectors/legs planned: 3"))
        val secondAsk = "can I do another sector?"
        val second = dutyReply(
            secondAsk,
            "en",
            listOf(historyRoot, firstAsk)
        )!!
        assertTrue(
            "second sector question must be privacy-cited:\n$second",
            AletheiaR40PrivacyAsserts.citesBlockedContent(second)
        )
        assertTrue(
            second.contains("Sectors/legs: 2") || second.contains("Sectors/legs planned: 2")
        )
        assertFalse(second.contains("Sectors/legs planned: 4"))
        assertFalse(second.contains("Sectors/legs: 4"))
    }

    @Test
    fun gaca735amWithoutReportWord_calculates() {
        val a = dutyReply("GACA 735 am 3 sectors", "en")!!
        assertTrue("expected complete calc, got:\n$a", AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a))
        assertTrue(a.contains("07:35"))
        assertTrue(a.contains("Sectors/legs planned: 3"))
    }

    @Test
    fun gaceWithoutReportWord_calculates() {
        val a = dutyReply("Gace 07:35 am 2 sectors", "en")!!
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a))
        assertTrue(a.contains("Regulation: GACA"))
        assertTrue(a.contains("07:35"))
    }

    @Test
    fun italianAltroSettore_answersInItalian() {
        val root = "Gaca, report time 16:40 local, total 2 sectors"
        val a = dutyReply(
            "Posso fare un altro settore?",
            "it",
            listOf(root)
        )!!
        assertTrue(a.contains("Settori/tratte pianificati: 3") || a.contains("Normativa: GACA"))
        assertTrue(a.contains("Normativa:") || a.contains("FDP massimo"))
        assertFalse(a.contains("Regulation:"))
    }

    @Test
    fun anotherSector_afterTwoCompleteCalcs_usesLatest() {
        // R13: question does not change sectors — not confirmable; stay 2; cite whole.
        val history = listOf(
            "Gaca, report time 08:00 local, total 2 sectors",
            "Gaca, report time 16:40 local, total 2 sectors"
        )
        val q = "If they ask me to do another sector can I do it?"
        val a = dutyReply(q, "en", history)!!
        assertTrue(a.contains("16:40"))
        // R14: require the sectors line, not a loose «2».
        assertTrue(
            a.contains("Sectors/legs: 2") || a.contains("Sectors/legs planned: 2")
        )
        // R41-R1: privacy cite — latest plan sectors stay 2.
        assertTrue(
            "sector question must be privacy-cited:\n$a",
            AletheiaR40PrivacyAsserts.citesBlockedContent(a)
        )
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a))
        assertFalse(a.contains("Sectors/legs planned: 3"))
    }

    @Test
    fun far117_part117_nospace_andPlusOneDay() {
        val spaced = dutyReply(
            "FAR 117 report 23:30 2 sectors",
            "en"
        )!!
        assertTrue(spaced.contains("Regulation: FAR 117"))
        assertTrue(spaced.contains("23:30"))
        assertFalse(spaced.contains("01:17"))
        assertTrue(spaced.contains("+1 day") || spaced.contains("Base legality ends at: 11:"))

        val part = AletheiaOfflineNativeGuards.reply(
            "Part 117, report time 08:00 local, total 2 sectors",
            "en"
        )!!
        assertTrue(part.contains("Regulation: FAR 117"))
        assertFalse(part.contains("01:17"))

        val nospace = dutyReply(
            "FAR117 report time 08:00 local total 2 sectors",
            "en"
        )!!
        assertTrue(nospace.contains("Regulation: FAR 117"))
        assertFalse(nospace.contains("01:17"))
    }

    @Test
    fun alternateReportTimes_asksWhichApplies() {
        val a = dutyReply(
            "Check my GACA duty: report time 09:00 or 07:00, 2 sectors",
            "en"
        )!!
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a))
        assertTrue(a.contains("start", ignoreCase = true) || a.contains("report", ignoreCase = true))
        assertFalse(a.contains("Reference maximum FDP"))
    }

    @Test
    fun easaWithReportAndSectors_calculates() {
        val a = dutyReply(
            "EASA, report time 08:00 local, total 2 sectors",
            "en"
        )!!
        assertTrue(a.contains("Regulation: EASA FTL"))
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a))
    }

    @Test
    fun faaThenEasaClarification_keepsReportAndSectors() {
        val a = dutyReply(
            "EASA",
            "en",
            listOf("FAA, report time 08:00 local, total 2 sectors")
        )!!
        assertTrue(a.contains("Regulation: EASA FTL"))
        assertTrue(a.contains("08:00"))
        assertTrue(a.contains("Sectors/legs planned: 2"))
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a))
    }

    @Test
    fun explicitTotalSectors_overridesConflictingHistory() {
        val a = dutyReply(
            "total 4 sectors",
            "en",
            listOf(
                "GACA, report time 07:00 local, total 2 sectors",
                "total 3 sectors"
            )
        )!!
        assertTrue(a.contains("Sectors/legs planned: 4"))
        assertTrue(a.contains("07:00"))
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a))
    }

    @Test
    fun cumulativeAnotherSector_afterThat_stacks() {
        // R13: questions do not change sectors — stay 2; questions cited whole.
        val root = "Gaca, report time 16:40 local, total 2 sectors"
        val firstAsk = "What if I add another sector?"
        val first = dutyReply(firstAsk, "en", listOf(root))!!
        assertTrue(
            "cumulative first ask privacy-cited:\n$first",
            AletheiaR40PrivacyAsserts.citesBlockedContent(first)
        )
        assertFalse(first.contains("Sectors/legs planned: 3"))
        val secondAsk = "And after that, can I do another sector?"
        val second = dutyReply(
            secondAsk,
            "en",
            listOf(root, firstAsk)
        )!!
        assertTrue(
            "cumulative second ask privacy-cited:\n$second",
            AletheiaR40PrivacyAsserts.citesBlockedContent(second)
        )
        assertFalse(second.contains("Sectors/legs planned: 4"))
    }

    @Test
    fun reportTimeClarification_keepsRegulationAndSectors() {
        val ambiguous = "Check my GACA duty: report time 09:00 or 07:00, 2 sectors"
        val ask = dutyReply(ambiguous, "en")!!
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(ask))
        val clarified = dutyReply("07:00", "en", listOf(ambiguous))!!
        assertTrue(
            "clarification must keep GACA + 2 sectors, got:\n$clarified",
            clarified.contains("Regulation: GACA")
        )
        assertTrue(clarified.contains("Sectors/legs planned: 2"))
        assertTrue(clarified.contains("07:00"))
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(clarified))
    }

    @Test
    fun currentTimeAlternatives_doNotInvalidateReportTime() {
        val a = AletheiaOfflineNativeGuards.reply(
            "GACA, report time 08:00 local, current time 10:00 or 11:00, total 2 sectors",
            "en"
        )!!
        assertTrue(
            "report time must stay valid while current-time alts are clarified, got:\n$a",
            a.contains("08:00") || a.contains("current", ignoreCase = true)
        )
        assertFalse(
            "must not re-ask for report/start when only current time is ambiguous, got:\n$a",
            a.contains("local duty/report start time")
        )
        assertTrue(a.contains("current", ignoreCase = true) || a.contains("ora", ignoreCase = true))
    }

    @Test
    fun easaSafetyReport_isNotDutyCalculator() {
        val a = AletheiaOfflineNativeGuards.reply(
            "Summarize the EASA report on sterile cockpit",
            "en"
        )
        assertEquals(
            "EASA safety-report wording must not open the FTL calculator",
            null,
            a
        )
    }

    @Test
    fun italianOraLocaleAlternatives_askWhichReportTime() {
        val a = dutyReply(
            "GACA, inizio servizio alle 09:00 ora locale oppure 07:00, 2 settori",
            "it"
        )!!
        assertFalse(
            "must not silently pick 09:00 when oppure offers 07:00, got:\n$a",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a)
        )
        assertTrue(a.contains("inizio", ignoreCase = true) || a.contains("report", ignoreCase = true))
    }

    @Test
    fun labeledReportTimeCorrection_updatesStartNotCurrent() {
        val prior = "GACA, report time 16:40 local, total 2 sectors"
        val first = dutyReply(prior, "en")!!
        assertTrue(first.contains("16:40"))
        val corrected = dutyReply(
            "Report time 17:00",
            "en",
            listOf(prior)
        )!!
        assertTrue(
            "labeled correction must recompute from 17:00, got:\n$corrected",
            corrected.contains("17:00")
        )
        assertFalse(corrected.contains("16:40"))
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(corrected))
    }

    @Test
    fun reportTimeWas_withCurrentTime_keepsStart() {
        val a = dutyReply(
            "GACA, report time was 08:00, current time 11:00, 2 sectors",
            "en"
        )!!
        assertTrue(
            "report time was 08:00 must be recognized, got:\n$a",
            a.contains("08:00")
        )
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a))
    }

    @Test
    fun easaReportAt_opensCalculatorAndSectorsFollowupCompletes() {
        val ask = dutyReply(
            "Under EASA I report at 07:00",
            "en"
        )!!
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(ask))
        assertTrue(ask.contains("sector", ignoreCase = true) || ask.contains("settori", ignoreCase = true))
        val done = dutyReply(
            "2 sectors",
            "en",
            listOf("Under EASA I report at 07:00")
        )!!
        assertTrue(done.contains("Regulation: EASA FTL"))
        assertTrue(done.contains("07:00"))
        assertTrue(done.contains("Sectors/legs planned: 2"))
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(done))
    }

    @Test
    fun plannedFinish_isNotUsedAsReportStart() {
        val a = dutyReply(
            "GACA, report time TBD, current time 11:00, planned finish 20:00, 2 sectors",
            "en"
        )
        // R60: a planned finish is data the calculation does not use, so the turn is not
        // understood and NativeGuards declines it (engine answers «not understood», never a
        // calculation; covered end-to-end by AletheiaDutyR60SecurityTest). Any reply it does
        // give must still not use the finish as the start.
            ?: return
        assertFalse(
            "planned finish must not become the report start, got:\n$a",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a)
        )
        assertFalse(a.contains("20:00") && a.contains("Reference maximum FDP"))
        assertTrue(a.contains("start", ignoreCase = true) || a.contains("report", ignoreCase = true))
    }

    @Test
    fun italianOraCurrentAlternatives_doNotInvalidateReportTime() {
        val a = dutyReply(
            "GACA, inizio servizio alle 09:00, ora 11:00 oppure 12:00, 2 settori",
            "it"
        )!!
        assertFalse(
            "must keep 09:00 as start and clarify current, got:\n$a",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a)
        )
        assertTrue(a.contains("attuale", ignoreCase = true) || a.contains("current", ignoreCase = true))
        assertFalse(a.contains("inizio duty/report") && !a.contains("09:00"))
    }

    @Test
    fun reportCorrection_keepsPendingCurrentAmbiguity() {
        val prior = "GACA, report time 08:00, now 10:00 or 11:00, 2 sectors"
        val ask = dutyReply(prior, "en")!!
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(ask))
        val corrected = dutyReply(
            "Report time 09:00",
            "en",
            listOf(prior)
        )!!
        assertFalse(
            "correcting report time must not drop current-time clarification, got:\n$corrected",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(corrected)
        )
        assertTrue(corrected.contains("current", ignoreCase = true) || corrected.contains("ora", ignoreCase = true))
    }

    @Test
    fun labeledNowFollowup_afterCompleteCalc_keepsKnownInputs() {
        val prior = "GACA, report time 08:00 local, total 2 sectors"
        val first = dutyReply(prior, "en")!!
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(first))
        val withNow = dutyReply(
            "Now 11:00",
            "en",
            listOf(prior)
        )!!
        assertTrue(
            "labeled Now follow-up must keep GACA/08:00/2 sectors, got:\n$withNow",
            withNow.contains("Regulation: GACA")
        )
        assertTrue(withNow.contains("08:00"))
        assertTrue(withNow.contains("Sectors/legs planned: 2"))
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(withNow))
    }

    @Test
    fun threeTurn_reportCorrectionThenCurrent_usesCorrectedStart() {
        val root = "GACA, report time 08:00, now 10:00 or 11:00, 2 sectors"
        val ask = dutyReply(root, "en")!!
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(ask))
        val afterReport = dutyReply(
            "Report time 09:00",
            "en",
            listOf(root)
        )!!
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(afterReport))
        val done = dutyReply(
            "Now 11:00",
            "en",
            listOf(root, "Report time 09:00")
        )!!
        assertTrue(
            "third turn must calculate from corrected 09:00, got:\n$done",
            done.contains("09:00")
        )
        assertFalse(done.contains("Duty/report start: 08:00"))
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(done))
    }

    @Test
    fun reportTimeWillBe_withCurrentTime_calculates() {
        val a = dutyReply(
            "GACA, my report time will be 08:00, current time 11:00, 2 sectors",
            "en"
        )!!
        assertTrue(
            "report time will be 08:00 must be recognized, got:\n$a",
            a.contains("08:00")
        )
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a))
    }

    @Test
    fun newDutyRequest_doesNotReuseOldPlanSectors() {
        val old = "GACA, report time 08:00 local, total 2 sectors"
        val newAsk = "Calculate my EASA duty"
        val first = dutyReply(newAsk, "en", listOf(old))!!
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(first))
        val clarified = dutyReply(
            "Report time 09:00",
            "en",
            listOf(old, newAsk)
        )!!
        assertFalse(
            "new EASA duty must ask for sectors, not reuse GACA 2-sector plan, got:\n$clarified",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(clarified)
        )
        assertTrue(
            clarified.contains("sector", ignoreCase = true) ||
                clarified.contains("EASA", ignoreCase = true)
        )
        assertFalse(clarified.contains("Regulation: GACA"))
    }

    @Test
    fun sectorCorrection_withClocks_usesNewSectorCount() {
        val root = "GACA, report time 08:00, now 10:00 or 11:00, 2 sectors"
        val ask = dutyReply(root, "en")!!
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(ask))
        val done = dutyReply(
            "Report time 09:00, 3 sectors, now 11:00",
            "en",
            listOf(root)
        )!!
        assertTrue(
            "must use corrected 3 sectors, got:\n$done",
            done.contains("Sectors/legs planned: 3")
        )
        assertTrue(done.contains("09:00"))
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(done))
    }

    @Test
    fun invalidLabeledReportCorrection_asksAgain() {
        val prior = "GACA, report time 08:00, current time 10:00, 2 sectors"
        val first = dutyReply(prior, "en")!!
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(first))
        val bad = dutyReply(
            "Report time 25:00, now 11:00",
            "en",
            listOf(prior)
        )!!
        assertFalse(
            "invalid report time must not keep 08:00 and complete, got:\n$bad",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(bad)
        )
        assertTrue(
            bad.contains("report", ignoreCase = true) ||
                bad.contains("start", ignoreCase = true) ||
                bad.contains("inizio", ignoreCase = true)
        )
    }

    @Test
    fun bareClock_whenBothClocksAmbiguous_doesNotResolveBoth() {
        val root = "GACA, report time 08:00 or 09:00, current time 10:00 or 11:00, 2 sectors"
        val ask = dutyReply(root, "en")!!
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(ask))
        val bare = dutyReply("11:00", "en", listOf(root))!!
        assertFalse(
            "bare 11:00 must not clear both clock ambiguities, got:\n$bare",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(bare)
        )
    }

    @Test
    fun clarifyingOnlyCurrent_doesNotConfirmUnpickedReportAlt() {
        // Devin 5036969798: startAltText must not collapse "08:00 or report time 09:00" to 08:00.
        val root =
            "GACA, report time 08:00 or report time 09:00, now 10:00 or 11:00, 2 sectors"
        val ask = dutyReply(root, "en")!!
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(ask))
        val nowOnly = dutyReply("Now 11:00", "en", listOf(root))!!
        assertFalse(
            "picking only current must still ask which report time, got:\n$nowOnly",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(nowOnly)
        )
        assertFalse(
            "must not treat unconfirmed 08:00 as report start, got:\n$nowOnly",
            nowOnly.contains("Duty/report start: 08:00")
        )
        assertTrue(
            nowOnly.contains("report", ignoreCase = true) ||
                nowOnly.contains("start", ignoreCase = true)
        )
    }

    @Test
    fun definitionAsk_doesNotStealRegulationFromDutyPlan() {
        // Devin 5036969951: "What is EASA?" must not rewrite a GACA plan.
        val root = "GACA, report time 08:00, 2 sectors"
        val first = dutyReply(root, "en")!!
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(first))
        assertTrue(first.contains("Regulation: GACA"))
        val def = dutyReply(
            "What is EASA?",
            "en",
            listOf(root)
        )
        assertTrue(
            "definition ask must not become a duty calc, got:\n$def",
            def == null || !def.contains("Regulation: EASA")
        )
        val corrected = dutyReply(
            "Report time 09:00",
            "en",
            listOf(root, "What is EASA?")
        )!!
        assertTrue(
            "report correction after definition must stay on GACA, got:\n$corrected",
            corrected.contains("Regulation: GACA")
        )
        assertFalse(corrected.contains("Regulation: EASA"))
        assertTrue(corrected.contains("09:00"))
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(corrected))
    }

    @Test
    fun bareClockAmbiguity_isNotStickyAcrossLaterLabeledClocks() {
        // Devin 5036970092: bareBothAmbiguous must not survive after labeled clocks arrive.
        val root = "GACA, report time 08:00 or 09:00, current time 10:00 or 11:00, 2 sectors"
        val ask = dutyReply(root, "en")!!
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(ask))
        val bare = dutyReply("11:00", "en", listOf(root))!!
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(bare))
        val labeled = dutyReply(
            "Report time 09:00, now 11:00",
            "en",
            listOf(root, "11:00")
        )!!
        assertTrue(
            "labeled clocks after bare ambiguity must complete, got:\n$labeled",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(labeled)
        )
        assertTrue(labeled.contains("09:00"))
        assertTrue(labeled.contains("Regulation: GACA"))
    }

    @Test
    fun dutyStartOrAlternatives_isFieldFragment_notNewDutyRequest() {
        // Devin 5036970295: "Duty start 09:00 or 10:00" must keep GACA + sectors.
        val root = "GACA, report time 08:00, 2 sectors"
        val first = dutyReply(root, "en")!!
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(first))
        val alts = dutyReply(
            "Duty start 09:00 or 10:00",
            "en",
            listOf(root)
        )!!
        assertFalse(
            "or-alts for duty start must ask which time, got:\n$alts",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(alts)
        )
        assertFalse(
            "must not drop regulation/sectors and re-ask them, got:\n$alts",
            alts.contains("regulation", ignoreCase = true) &&
                alts.contains("sector", ignoreCase = true) &&
                !alts.contains("GACA")
        )
        // Prefer: still mentions GACA context or only asks for start (not regulation+sectors).
        assertFalse(
            "must not ask for regulation as if this were a new duty, got:\n$alts",
            alts.lowercase().contains("to complete the calculation i still need") &&
                alts.lowercase().contains("regulation")
        )
        val picked = dutyReply(
            "Duty start 10:00",
            "en",
            listOf(root, "Duty start 09:00 or 10:00")
        )!!
        assertTrue(
            "picking duty start 10:00 must recalculate GACA 2-sector plan, got:\n$picked",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(picked)
        )
        assertTrue(picked.contains("Regulation: GACA"))
        assertTrue(picked.contains("10:00"))
        assertTrue(picked.contains("Sectors/legs planned: 2"))
        assertFalse(picked.contains("Duty/report start: 08:00"))
    }
}
