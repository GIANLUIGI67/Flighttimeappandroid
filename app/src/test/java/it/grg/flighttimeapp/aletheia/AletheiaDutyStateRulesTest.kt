package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Spec round: confirmability entry gate, extra digits/times, fingerprint Confirm,
 * uncovered factors, clear messages, routing.
 */
class AletheiaDutyStateRulesTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()


    private fun session() = AletheiaDutySessions.forConversation("test")

    @Before
    fun clearSession() {
        AletheiaDutySessions.clearAll()
    }

    @Test
    fun mixedCriticalRefuse_thenConfirmDoesNotUseOldSummary() = runBlocking {
        val dir = TestFiles.tempDir("aletheia-state")
        val eng = AletheiaOfflineEngine(
            store = AletheiaLocalModelStore(dir),
            runtime = FakeRuntime()
        )
        val plan = "GACA report time 06:00, 2 sectors"
        val armed = eng.answer(plan, "en")
        assertTrue(armed.awaitingDutyConfirm)
        assertNotNull(armed.dutySummaryFingerprint)

        val mixed = eng.answer(
            "GACA report 06:00 2 sectors how do I handle engine fire",
            "en",
            listOf(plan)
        )
        assertFalse(mixed.awaitingDutyConfirm)
        assertTrue(session().ignorePriorDutyHistory || session().pending == null)

        val confirm = eng.answer("confirm", "en", listOf(plan, mixed.text))
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(confirm.text))
        assertTrue(
            confirm.text.lowercase().contains("no valid summary") ||
                confirm.text.lowercase().contains("riepilogo")
        )
    }

    @Test
    fun afterMixedCritical_anotherSectorAsksMissing_notReuse() = runBlocking {
        val dir = TestFiles.tempDir("aletheia-state2")
        val eng = AletheiaOfflineEngine(
            store = AletheiaLocalModelStore(dir),
            runtime = FakeRuntime()
        )
        eng.answer("GACA report time 06:00, 2 sectors", "en")
        eng.answer(
            "GACA report 06:00 2 sectors engine fire procedure",
            "en",
            listOf("GACA report time 06:00, 2 sectors")
        )
        val follow = eng.answer(
            "another sector",
            "en",
            listOf("GACA report time 06:00, 2 sectors", "GACA report 06:00 2 sectors engine fire procedure")
        )
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(follow.text))
        assertFalse(follow.awaitingDutyConfirm)
        val low = follow.text.lowercase()
        assertTrue(
            "must ask for missing fields, got:\n${follow.text}",
            low.contains("missing") || low.contains("manca") ||
                low.contains("need") || low.contains("regulation") || low.contains("normativa") ||
                low.contains("not covered") || low.contains("no valid")
        )
    }

    @Test
    fun extraSectorDigit_notSilentlyTaken_notConfirmable() {
        val a = AletheiaOfflineNativeGuards.replyDetailed("total 4 sectors 12", "en")!!
        assertFalse(a.awaitingConfirm)
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a.text))
        val low = a.text.lowercase()
        assertTrue(
            "must surface ambiguity or unassigned extras:\n${a.text}",
            low.contains("12") || low.contains("4") ||
                low.contains("not considered") || low.contains("non considerato") ||
                low.contains("missing") || low.contains("manca") || low.contains("sector")
        )
        assertEquals(AletheiaDutySession.Phase.IDLE, session().phase)
    }

    @Test
    fun trailingSectorAfterLabeledStart_ambiguousAcrossTurns() {
        val first = "GACA inizio 07:30 2 settori 7"
        val s1 = AletheiaOfflineNativeGuards.reply(first, "it")!!
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(s1))
        val s2 = AletheiaOfflineNativeGuards.reply("inizio 14:00", "it", listOf(first))!!
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(s2))
        assertFalse(
            session().phase == AletheiaDutySession.Phase.SUMMARY_PENDING &&
                session().pending?.sectors == 7
        )
    }

    @Test
    fun property_extraDigitsAndTimesInEveryPosition_neverSilent() {
        val bases = listOf(
            "GACA report time 06:00, 2 sectors",
            "EASA FTL report 08:00 3 sectors",
            "FAR 117 start 09:30 1 sector"
        )
        val extras = listOf("12", "7", "99", "11:00", "3:45", "15")
        val positions = listOf(
            { base: String, extra: String -> "$extra $base" },
            { base: String, extra: String -> "$base $extra" },
            { base: String, extra: String -> base.replace("sectors", "sectors $extra") },
            { base: String, extra: String -> base.replace("sector", "sector $extra") },
            { base: String, extra: String -> "$base and $extra" }
        )
        var checked = 0
        for (base in bases) {
            for (extra in extras) {
                for (place in positions) {
                    session().clear()
                    val prompt = place(base, extra)
                    val reply = AletheiaOfflineNativeGuards.replyDetailed(prompt, "en") ?: continue
                    checked++
                    val parsed = AletheiaOfflineNativeGuards.parseDutyInput(prompt)
                    val hasExtraDigit = prompt.contains(extra)
                    if (!hasExtraDigit) continue
                    // If the extra was not absorbed as the sole sector/start/current, it must
                    // appear in unassigned / issues / summary notes, and must not arm confirm
                    // when competing values exist.
                    val absorbedAsOnlySector =
                        parsed.sectors != null &&
                            "num_sectors" !in parsed.issues &&
                            parsed.unassignedQuantities.isEmpty() &&
                            (extra.toIntOrNull() == parsed.sectors)
                    val absorbedAsOnlyStart =
                        parsed.startMinutes != null &&
                            "start" !in parsed.issues &&
                            parsed.unassignedQuantities.isEmpty() &&
                            AletheiaOfflineNativeGuards.dutyClock(extra) == parsed.startMinutes
                    if (absorbedAsOnlySector || absorbedAsOnlyStart) continue
                    // R40-Q1: extras may surface as non-canonical-id / leftover phrases (no raw echo).
                    assertTrue(
                        "extra '$extra' in '$prompt' must not silently vanish:\n${reply.text}\nparsed=$parsed",
                        parsed.unassignedQuantities.isNotEmpty() ||
                            parsed.issues.isNotEmpty() ||
                            reply.text.contains(extra) ||
                            reply.text.lowercase().contains("not considered") ||
                            reply.text.lowercase().contains("missing") ||
                            AletheiaR40PrivacyAsserts.citesNonCanonicalIds(reply.text) ||
                            AletheiaR40PrivacyAsserts.citesLeftoverWords(reply.text) ||
                            !reply.awaitingConfirm
                    )
                    if (parsed.unassignedQuantities.isNotEmpty() || "num_sectors" in parsed.issues) {
                        assertFalse(
                            "unassigned/ambiguous must not be confirmable: $prompt",
                            reply.awaitingConfirm
                        )
                    }
                }
            }
        }
        assertTrue("property test exercised prompts", checked > 20)
    }

    @Test
    fun property_extraAcrossTwoMessages() {
        val roots = listOf(
            "GACA report time 06:00, 2 sectors",
            "EASA report 07:00 3 sectors"
        )
        val followUps = listOf("12", "7", "11:00", "total 4 sectors 9")
        for (root in roots) {
            for (follow in followUps) {
                session().clear()
                AletheiaOfflineNativeGuards.reply(root, "en")
                val second = AletheiaOfflineNativeGuards.replyDetailed(follow, "en", listOf(root))
                    ?: continue
                if (follow.any { it.isDigit() } && follow.toIntOrNull() != null && follow.length <= 2) {
                    // Bare digit follow-up: either clarifies a field or is listed / blocks confirm.
                    assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(second.text))
                }
                if (follow.contains("sectors") && follow.any { it.isDigit() }) {
                    val parsed = AletheiaOfflineNativeGuards.parseDutyInput(follow)
                    if (parsed.unassignedQuantities.isNotEmpty() || "num_sectors" in parsed.issues) {
                        assertFalse(second.awaitingConfirm)
                    }
                }
            }
        }
    }

    @Test
    fun confirmButton_fingerprintMismatch_lateTapInvalid() {
        val hit = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report time 05:00, 4 sectors",
            "en"
        )!!
        assertTrue(hit.awaitingConfirm)
        val fp = hit.fingerprint!!
        session().disarmConfirm()
        val late = AletheiaOfflineNativeGuards.confirmArmedSummary("en", fp)
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(late.text))
        assertTrue(late.text.lowercase().contains("no valid summary") || late.text.lowercase().contains("riepilogo"))
    }

    @Test
    fun confirmButton_doubleTap_singleCalculation() {
        val hit = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report time 05:00, 4 sectors",
            "en"
        )!!
        val fp = hit.fingerprint!!
        val first = AletheiaOfflineNativeGuards.confirmArmedSummary("en", fp)
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(first.text))
        val second = AletheiaOfflineNativeGuards.confirmArmedSummary("en", fp)
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(second.text))
    }

    @Test
    fun writtenConfirmWithArmedSummary_staysLocalEvenIfOnlinePreferred() = runBlocking {
        // Repository path: confirmDutyOffline never calls backend chat.
        val env = TestEnv(online = true)
        env.prefs.preferredModeOnline = true
        env.prefs.consentAnswered = true
        env.prefs.trainingConsentGranted = false
        val plan = "GACA report time 06:00, 2 sectors"
        val summary = env.repo.sendOffline(plan)
        assertTrue(summary.awaitingDutyConfirm)
        val fp = summary.dutySummaryFingerprint!!
        val before = env.backend.chatRequests.size
        val calc = env.repo.confirmDutyOffline(fp)
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.answer))
        assertEquals(before, env.backend.chatRequests.size)
        assertEquals(AletheiaSource.OFFLINE, calc.source)
    }

    @Test
    fun rejectNo_cancelsAndAsksCorrection() {
        AletheiaOfflineNativeGuards.reply("GACA report time 06:00, 2 sectors", "en")
        val no = AletheiaOfflineNativeGuards.reply("no", "en", listOf("GACA report time 06:00, 2 sectors"))!!
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(no))
        assertTrue(no.lowercase().contains("correct") || no.lowercase().contains("correggere"))
        assertFalse(no.lowercase().contains("qrh") || no.lowercase().contains("verified offline content"))
        assertEquals(AletheiaDutySession.Phase.IDLE, session().phase)
    }

    @Test
    fun uncoveredStandby_notConfirmable() {
        val a = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report time 06:00, 2 sectors standby",
            "en"
        )!!
        assertFalse(a.awaitingConfirm)
        assertTrue(
            a.text.lowercase().contains("not covered") ||
                a.text.lowercase().contains("non e' coperto") ||
                a.text.lowercase().contains("non è coperto")
        )
    }

    @Test
    fun uncoveredCommanderExtension_notConfirmable() {
        val a = AletheiaOfflineNativeGuards.replyDetailed(
            "EASA FTL report 08:00 3 sectors commander extension",
            "en"
        )!!
        assertFalse(a.awaitingConfirm)
        assertTrue(a.text.lowercase().contains("not covered") || a.text.lowercase().contains("coperto"))
    }

    @Test
    fun mixedAsideRecalledOnNextSummary() {
        // R38-S1: open-class leftover (mtow) → fixed unrecognized + wipe. Next clean
        // fields message must progress without requiring mtow recall.
        val mixed = "GACA report time 06:00, 2 sectors and what is my MTOW"
        val first = AletheiaOfflineNativeGuards.reply(mixed, "en")!!
        // R40-Q1 / R38-S1: open-class leftover → fixed unrecognized (never echo «mtow»).
        assertTrue(
            first.lowercase().contains("do not recognise") ||
                first.lowercase().contains("non riconosco") ||
                first.lowercase().contains("unrecognized words") ||
                first.lowercase().contains("parole non riconosciute") ||
                first.lowercase().contains("did not answer") ||
                first.lowercase().contains("not considered") ||
                first.lowercase().contains("did not understand part") ||
                first.lowercase().contains("parte del messaggio non")
        )
        val next = AletheiaOfflineNativeGuards.reply(
            "GACA report time 07:00, 2 sectors",
            "en",
            listOf(mixed)
        )!!
        assertTrue(
            "clean rewrite after S1 wipe must confirm or progress:\n$next",
            AletheiaOfflineNativeGuards.isDutySummary(next) ||
                next.contains("07:00") ||
                next.lowercase().contains("confirm")
        )
    }

    @Test
    fun butCorrection_notListedAsUnparsedPiece() {
        AletheiaOfflineNativeGuards.reply("GACA report time 06:00, 2 sectors", "en")
        val corr = AletheiaOfflineNativeGuards.reply(
            "si ma report time 07:00",
            "en",
            listOf("GACA report time 06:00, 2 sectors")
        )!!
        assertFalse(corr.lowercase().contains("\"ma\"") || corr.lowercase().contains("\"but\""))
        assertTrue(corr.contains("07:00") || corr.lowercase().contains("riepilogo") || corr.lowercase().contains("summary"))
    }

    @Test
    fun appUseQuestion_getsFixedAppText() = runBlocking {
        val dir = TestFiles.tempDir("aletheia-app")
        val eng = AletheiaOfflineEngine(
            store = AletheiaLocalModelStore(dir),
            runtime = FakeRuntime()
        )
        val r = eng.answer("How do I use this app?", "en")
        assertEquals(AletheiaOfflineTexts.appUse("en"), r.text)
    }

    @Test
    fun jokeRequest_needsNetwork_notGreeting() = runBlocking {
        val dir = TestFiles.tempDir("aletheia-joke")
        val eng = AletheiaOfflineEngine(
            store = AletheiaLocalModelStore(dir),
            runtime = FakeRuntime()
        )
        val r = eng.answer("Tell me a joke", "en")
        // R54-v2: unrecognized / needs-network always carries the safety-net line.
        assertEquals(
            AletheiaOfflineTexts.needsNetwork("en"),
            AletheiaOfflineSafetyGuards.stripSafetyNetLine(r.text)
        )
        assertTrue(AletheiaOfflineSafetyGuards.replyHasSafetyNetLine(r.text))
        assertFalse(
            AletheiaOfflineSafetyGuards.stripSafetyNetLine(r.text) ==
                AletheiaOfflineTexts.greeting("en")
        )
    }

    @Test
    fun filmRequest_needsNetwork() = runBlocking {
        val dir = TestFiles.tempDir("aletheia-film")
        val eng = AletheiaOfflineEngine(
            store = AletheiaLocalModelStore(dir),
            runtime = FakeRuntime()
        )
        val r = eng.answer("Consigliami un film", "it")
        assertEquals(
            AletheiaOfflineTexts.needsNetwork("it"),
            AletheiaOfflineSafetyGuards.stripSafetyNetLine(r.text)
        )
        assertTrue(AletheiaOfflineSafetyGuards.replyHasSafetyNetLine(r.text))
    }

    @Test
    fun regulationOnlyDuringSummary_isDutyField() {
        AletheiaOfflineNativeGuards.reply("GACA report time 06:00, 2 sectors", "en")
        val hit = AletheiaOfflineNativeGuards.replyDetailed(
            "EASA",
            "en",
            listOf("GACA report time 06:00, 2 sectors")
        )!!
        assertTrue(hit.text.contains("EASA") || hit.text.contains("easa") || hit.text.contains("EASA FTL"))
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(hit.text))
    }

    @Test
    fun entryDisarm_nonConfirmRemovesConfirmabilityBeforeEarlyExit() = runBlocking {
        val dir = TestFiles.tempDir("aletheia-entry")
        val eng = AletheiaOfflineEngine(
            store = AletheiaLocalModelStore(dir),
            runtime = FakeRuntime()
        )
        eng.answer("GACA report time 06:00, 2 sectors", "en")
        assertEquals(AletheiaDutySession.Phase.SUMMARY_PENDING, session().phase)
        // R37-A: closed soft-aside allowlist keeps Confirm for bare «hello»; use open
        // commentary that must disarm (spec change vs open soft-aside / entry-disarm hello).
        eng.answer("what time is it in Rome", "en", listOf("GACA report time 06:00, 2 sectors"))
        assertFalse(session().phase == AletheiaDutySession.Phase.SUMMARY_PENDING)
        val yes = eng.answer("yes", "en")
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text))
    }
}
