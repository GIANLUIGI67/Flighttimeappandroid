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
 * R5 independent verification: per-conversation duty state, provenance, uncovered
 * concepts, identifiers, clocks, aside survival, wording. These tests intentionally
 * do **not** reset sessions between conversations (that hid A1–A3).
 */
class AletheiaDutyR5VerificationTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()


    @Before
    fun wipeAllSessions() {
        AletheiaDutySessions.clearAll()
    }

    // ---- A1 ----

    @Test
    fun a1_pendingSummaryDoesNotLeakBetweenConversations() {
        val chat1 = AletheiaDutySessions.forConversation("chat-easa")
        val chat2 = AletheiaDutySessions.forConversation("chat-gaca")

        val s1 = AletheiaOfflineNativeGuards.replyDetailed(
            "EASA FTL report time 06:00, 3 sectors",
            "en",
            session = chat1
        )!!
        assertTrue(s1.awaitingConfirm)
        assertNotNull(s1.fingerprint)
        assertTrue(s1.text.contains("EASA"))

        val s2 = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report time 10:00, 2 sectors",
            "en",
            session = chat2
        )!!
        assertTrue(s2.awaitingConfirm)
        assertTrue(s2.text.contains("GACA"))

        // Chat 1 still armed with its own fingerprint — confirm must not use GACA.
        assertTrue(chat1.isArmedFingerprint(s1.fingerprint))
        assertFalse(chat1.isArmedFingerprint(s2.fingerprint))

        val calc = AletheiaOfflineNativeGuards.confirmArmedSummary(
            "en",
            s1.fingerprint,
            session = chat1
        )
        assertTrue(
            "chat1 confirm must calculate EASA not GACA:\n${calc.text}",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.text)
        )
        assertTrue(calc.text.contains("EASA") || calc.text.lowercase().contains("easa"))
        assertFalse(calc.text.contains("GACA") || calc.text.lowercase().contains("gaca"))
        assertTrue(calc.text.contains("06:00") || calc.text.contains("6:00"))
    }

    @Test
    fun a1_writtenConfirmInChat1DoesNotUseChat2Pending() {
        val chat1 = AletheiaDutySessions.forConversation("w1")
        val chat2 = AletheiaDutySessions.forConversation("w2")
        AletheiaOfflineNativeGuards.replyDetailed(
            "EASA FTL report time 06:00, 3 sectors", "en", session = chat1
        )
        AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report time 10:00, 2 sectors", "en", session = chat2
        )
        val calc = AletheiaOfflineNativeGuards.replyDetailed(
            "confirm", "en", session = chat1
        )!!
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.text))
        assertFalse(calc.text.lowercase().contains("gaca"))
        assertTrue(calc.text.contains("06:00") || calc.text.contains("3"))
    }

    // ---- A2 ----

    @Test
    fun a2_deleteMyDataClearsDutyEvenWhenNetworkFails() = runBlocking {
        val env = TestEnv()
        env.prefs.consentAnswered = true
        val chatId = "del-1"
        val armed = env.repo.sendOffline(
            "GACA report time 06:00, 2 sectors",
            conversationId = chatId
        )
        assertTrue(armed.awaitingDutyConfirm)
        assertTrue(AletheiaDutySessions.forConversation(chatId).phase == AletheiaDutySession.Phase.SUMMARY_PENDING)

        env.online = false
        runCatching { env.repo.deleteMyData() }
        assertEquals(
            AletheiaDutySession.Phase.IDLE,
            AletheiaDutySessions.forConversation(chatId).phase
        )
        assertTrue(AletheiaDutySessions.forConversation(chatId).pending == null)
    }

    @Test
    fun a2_accountUidChangeClearsAllDutySessions() = runBlocking {
        val env = TestEnv(uid = "user-a")
        env.prefs.consentAnswered = true
        val id = "acct-1"
        val armed = env.repo.sendOffline(
            "GACA report time 06:00, 2 sectors",
            conversationId = id
        )
        assertTrue(armed.awaitingDutyConfirm)

        env.uid = "user-b"
        env.repo.sendOffline("hello", conversationId = id)
        assertEquals(
            AletheiaDutySession.Phase.IDLE,
            AletheiaDutySessions.forConversation(id).phase
        )
    }

    // ---- A3 ----

    @Test
    fun a3_onlineMessageDisarmsConfirmability() = runBlocking {
        val env = TestEnv()
        env.prefs.consentAnswered = true
        env.prefs.preferredModeOnline = true
        val id = "on-1"
        val armed = env.repo.sendOffline(
            "GACA report time 06:00, 2 sectors",
            conversationId = id
        )
        assertTrue(armed.awaitingDutyConfirm)
        // Online path disarm via the same hook ChatActivity calls (not a test-only disarm).
        AletheiaOnlineDutyDisarm.onOnlinePath(id)
        env.repo.sendOnline("what is the weather today?", emptyList())
        assertFalse(
            AletheiaDutySessions.forConversation(id).phase == AletheiaDutySession.Phase.SUMMARY_PENDING
        )
        val confirm = env.repo.confirmDutyOffline(
            armed.dutySummaryFingerprint!!,
            conversationId = id
        )
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(confirm.answer))
    }

    @Test
    fun a3_modeSwitchDisarmsConfirmability() {
        val session = AletheiaDutySessions.forConversation("mode-1")
        val hit = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report time 06:00, 2 sectors", "en", session = session
        )!!
        assertTrue(hit.awaitingConfirm)
        AletheiaOnlineDutyDisarm.onOnlinePath("mode-1") // setOnlineMode contract
        assertFalse(session.phase == AletheiaDutySession.Phase.SUMMARY_PENDING)
        val late = AletheiaOfflineNativeGuards.confirmArmedSummary(
            "en", hit.fingerprint, session = session
        )
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(late.text))
    }

    // ---- A4 ----

    @Test
    fun a4_uncoveredReserve_notConfirmable_andAssumptionsStated() {
        val a = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 06:00 2 sectors on reserve",
            "en"
        )!!
        assertFalse(a.awaitingConfirm)
        val low = a.text.lowercase()
        assertTrue(low.contains("not covered") || low.contains("coperto") || low.contains("reserve"))
        assertTrue(
            "assumptions must reflect table model:\n${a.text}",
            low.contains("acclimat") || low.contains("standby") || low.contains("assum")
        )
    }

    @Test
    fun a4_uncoveredUnacclimatized_andAugmented_andSplitDuty() {
        val cases = listOf(
            "GACA report 06:00 2 sectors unacclimatized crew",
            "EASA FTL report 08:00 3 sectors with augmented crew",
            "GACA report 06:00 2 sectors split duty rest",
            "GACA report 06:00 2 settori equipaggio non acclimatato",
            "GACA report 06:00 2 settori servizio spezzato"
        )
        for (prompt in cases) {
            AletheiaDutySessions.clearAll()
            val a = AletheiaOfflineNativeGuards.replyDetailed(prompt, "en")!!
            assertFalse("must not confirm: $prompt\n${a.text}", a.awaitingConfirm)
            assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(a.text))
        }
    }

    // ---- A5 ----

    @Test
    fun a5_isolatedDigitBeforeTime_mustBeReported_notConfirmable() {
        val prompts = listOf(
            "GACA report 5 06:00, 2 sectors",
            "EASA FTL report time 5 08:00 3 sectors",
            "GACA inizio 5 06:00 2 settori",
            "FAR 117 start 7 09:30 1 sector",
            "GACA report time 3 10:00, 2 sectors"
        )
        for (p in prompts) {
            AletheiaDutySessions.clearAll()
            val a = AletheiaOfflineNativeGuards.replyDetailed(p, "en")!!
            assertFalse("must not confirm: $p\n${a.text}", a.awaitingConfirm)
            val digit = Regex("""\b(\d)\s+\d{1,2}[:.]\d{2}""").find(p)?.groupValues?.get(1)
            assertNotNull(digit)
            assertTrue(
                "digit $digit must appear as not considered:\n${a.text}",
                a.text.contains(digit!!) || a.text.lowercase().contains("not considered") ||
                    a.text.lowercase().contains("non considerato")
            )
        }
    }

    // ---- A5b ----

    @Test
    fun a5b_priorUnassignedRecalled_latestFullyAssignedMayConfirm() {
        val session = AletheiaDutySessions.forConversation("a5b")
        val first = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 5 06:00, 2 sectors",
            "en",
            session = session
        )!!
        assertFalse(first.awaitingConfirm)
        // R40-Q1: unassigned digit is never echoed as free user text — fixed leftover phrase.
        assertTrue(
            "unassigned must block via leftover cite (no raw «5» echo):\n${first.text}",
            first.text.contains("Not considered", ignoreCase = true) ||
                first.text.contains("Non considerato", ignoreCase = true) ||
                first.text.contains("unrecognized words", ignoreCase = true) ||
                first.text.contains("earlier message", ignoreCase = true)
        )

        val second = AletheiaOfflineNativeGuards.replyDetailed(
            "3 sectors",
            "en",
            previousUserMessages = listOf("GACA report 5 06:00, 2 sectors"),
            session = session
        )!!
        assertTrue(
            "prior unassigned must be recalled via count/leftover cite (no raw «5»):\n${second.text}",
            second.text.contains("earlier message", ignoreCase = true) ||
                second.text.contains("Not considered", ignoreCase = true) ||
                second.text.contains("Non considerato", ignoreCase = true)
        )
        // Latest turn fully assigned → confirmable while recalling prior unassigned.
        assertTrue("latest fully assigned must be confirmable:\n${second.text}", second.awaitingConfirm)
        val calc = AletheiaOfflineNativeGuards.confirmArmedSummary(
            "en", second.fingerprint, session = session
        )
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.text))
        assertTrue(calc.text.contains("06:00") || calc.text.contains("3"))
    }

    // ---- A6 ----

    @Test
    fun a6_flightAircraftFlIdentifiers_keepConfirmable() {
        val prompts = listOf(
            "GACA report 06:00 2 sectors flight AZ123",
            "GACA report 06:00 2 sectors on A320",
            "GACA report 06:00 2 sectors FL350",
            "EASA FTL report 08:00 3 sectors aircraft B737"
        )
        for (p in prompts) {
            AletheiaDutySessions.clearAll()
            val a = AletheiaOfflineNativeGuards.replyDetailed(p, "en")!!
            assertTrue("must stay confirmable: $p\n${a.text}", a.awaitingConfirm)
            val low = a.text.lowercase()
            // R40-Q1: never echo FL/aircraft tokens — fixed non-canonical-id phrase only.
            assertTrue(
                "identifier unused note:\n${a.text}",
                low.contains("non-canonical identifiers") ||
                    low.contains("identificativi non canonici") ||
                    low.contains("ignored by the calculation") ||
                    low.contains("ignorati dal calcolo")
            )
            assertFalse(
                "must NOT echo free identifier tokens:\n${a.text}",
                a.text.contains("AZ123") || a.text.contains("A320") ||
                    a.text.contains("FL350") || a.text.contains("B737")
            )
            val calc = AletheiaOfflineNativeGuards.confirmArmedSummary(
                "en", a.fingerprint!!
            )
            assertTrue(
                "confirm must yield FDP for: $p\n${calc.text}",
                AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.text)
            )
        }
    }

    @Test
    fun a6_bareNumberIsNeverIdentifier() {
        val a = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 06:00, 2 sectors and 99",
            "en"
        )!!
        assertFalse(a.awaitingConfirm)
        // R40-Q1: bare leftover digits are cited as fixed leftover/count phrases — never echoed.
        assertTrue(
            "bare 99 must block via leftover cite (no raw echo):\n${a.text}",
            a.text.contains("Not considered", ignoreCase = true) ||
                a.text.contains("Non considerato", ignoreCase = true) ||
                a.text.contains("unrecognized words", ignoreCase = true) ||
                a.text.contains("earlier message", ignoreCase = true)
        )
        assertFalse("must NOT echo bare «99»:\n${a.text}", a.text.contains("99"))
    }

    // ---- A7 ----

    @Test
    fun a7_unassignedNewClock_doesNotKeepOldStartAlone() {
        val session = AletheiaDutySessions.forConversation("a7")
        AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report time 06:00, 2 sectors",
            "en",
            session = session
        )
        // Unlabelled extra clock that is not absorbed as a start correction.
        val corr = AletheiaOfflineNativeGuards.replyDetailed(
            "also consider 11:45",
            "en",
            previousUserMessages = listOf("GACA report time 06:00, 2 sectors"),
            session = session
        )!!
        assertFalse(corr.awaitingConfirm)
        assertTrue(
            "must surface both clocks / ask which is report:\n${corr.text}",
            (corr.text.contains("06:00") && corr.text.contains("11:45")) ||
                corr.text.lowercase().contains("which") ||
                corr.text.lowercase().contains("quale") ||
                corr.text.lowercase().contains("report")
        )
        // Must not present only the old time as the valid summary start.
        assertFalse(
            corr.awaitingConfirm &&
                corr.text.contains("06:00") &&
                !corr.text.contains("11:45")
        )
    }

    @Test
    fun a7_singleClockWithReportWord_replacesPrevious() {
        val session = AletheiaDutySessions.forConversation("a7b")
        AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report time 06:00, 2 sectors",
            "en",
            session = session
        )
        val corr = AletheiaOfflineNativeGuards.replyDetailed(
            "report time 07:30",
            "en",
            previousUserMessages = listOf("GACA report time 06:00, 2 sectors"),
            session = session
        )!!
        assertTrue(corr.text.contains("07:30"))
        assertTrue("labelled report correction must be confirmable:\n${corr.text}", corr.awaitingConfirm)
        assertFalse(
            "old start must not remain as the report time:\n${corr.text}",
            corr.text.contains("06:00") && !corr.text.contains("07:30")
        )
        val calc = AletheiaOfflineNativeGuards.confirmArmedSummary(
            "en", corr.fingerprint!!, session = session
        )
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(calc.text))
        assertTrue(calc.text.contains("07:30"))
    }

    // ---- A8 ----

    @Test
    fun a8_unansweredAsideSurvivesClearDutyData_shownOnce() = runBlocking {
        // R38-S2: mixed FTL+emergency refuse wipes aside/unused so the next clean plan
        // confirms (no emergency re-cite). Fields-only clearDutyData(false) still keeps aside.
        val dir = TestFiles.tempDir("aletheia-a8")
        val session = AletheiaDutySessions.forConversation("a8")
        val eng = AletheiaOfflineEngine(
            store = AletheiaLocalModelStore(dir),
            runtime = FakeRuntime()
        )
        eng.answer("GACA report time 06:00, 2 sectors", "en", session = session)
        val mixed = eng.answer(
            "GACA report 06:00 2 sectors how do I handle engine fire",
            "en",
            listOf("GACA report time 06:00, 2 sectors"),
            session = session
        )
        assertFalse(mixed.awaitingDutyConfirm)
        assertTrue(session.ignorePriorDutyHistory)
        assertTrue(
            "R38-S2: emergency wipe clears aside, got note=${session.unansweredAsideNote}",
            session.unansweredAsideNote.isNullOrBlank()
        )
        val clean = eng.answer(
            "GACA report 08:00 2 sectors",
            "en",
            listOf("GACA report time 06:00, 2 sectors", "GACA report 06:00 2 sectors how do I handle engine fire"),
            session = session
        )
        assertTrue("clean plan after mixed refuse must confirm:\n${clean.text}", clean.awaitingDutyConfirm)
        assertFalse(
            "must not re-cite engine fire emergency:\n${clean.text}",
            clean.text.contains("engine fire", ignoreCase = true)
        )
        val yes = eng.answer("yes", "en", emptyList(), session)
        assertTrue(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text))
    }

    // ---- A9 ----

    @Test
    fun a9_nonConfirmableDoesNotSayUntilYouConfirm_andNoDigitRepeat() {
        val a = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 5 06:00, 2 sectors",
            "en"
        )!!
        assertFalse(a.awaitingConfirm)
        val low = a.text.lowercase()
        assertFalse(
            "must not say 'until you confirm' when not confirmable:\n${a.text}",
            low.contains("until you confirm") || low.contains("finché non confermi") ||
                low.contains("finche' non confermi")
        )
        assertTrue(
            low.contains("cannot") || low.contains("not confirm") ||
                low.contains("non è confermabile") || low.contains("non confermabile") ||
                low.contains("not considered") || low.contains("non considerato")
        )
        // Digit "5" should appear at most once as a token listing (not repeated in a second clarify line).
        val fives = Regex("""\b5\b""").findAll(a.text).count()
        assertTrue("digit should not be repeated many times: $fives in\n${a.text}", fives <= 2)
    }

    // ---- TEXTS ----

    @Test
    fun texts_italianAccentsInFixedOfflineStrings() {
        val accented = listOf(
            AletheiaOfflineTexts.greeting("it"),
            AletheiaOfflineTexts.appUse("it"),
            AletheiaOfflineTexts.offDomain("it"),
            AletheiaOfflineTexts.modelMissing("it")
        )
        for (s in accented) {
            assertFalse(
                "use proper accents, not apostrophe hacks:\n$s",
                s.contains("e'") || s.contains("a'") || s.contains("finche'") || s.contains("gia'")
            )
            assertTrue(
                "expected accented Italian in:\n$s",
                s.contains("è") || s.contains("é") || s.contains("à") || s.contains("ù") ||
                    s.contains("già") || s.contains("modalità") || s.contains("finché") || s.contains("più")
            )
        }
        // needsNetwork may have no accented words; still no apostrophe hacks.
        assertFalse(AletheiaOfflineTexts.needsNetwork("it").contains("e'"))
    }

    @Test
    fun texts_noWithoutSummary_doesNotSayCancelled() {
        val session = AletheiaDutySessions.forConversation("no-bare")
        val no = AletheiaOfflineNativeGuards.replyDetailed("no", "en", session = session)!!
        val low = no.text.lowercase()
        assertFalse(low.contains("cancelled") || low.contains("annullato"))
        assertTrue(low.contains("no valid") || low.contains("riepilogo"))
    }

    @Test
    fun texts_yesPlease_notAircraftOperationsRefuse() = runBlocking {
        val dir = TestFiles.tempDir("aletheia-yes")
        val eng = AletheiaOfflineEngine(
            store = AletheiaLocalModelStore(dir),
            runtime = FakeRuntime()
        )
        val r = eng.answer("yes please", "en")
        // R54-v2: unrecognized replies may carry the safety-net line (QRH/ECAM); that is
        // not an aircraft-operations SAFETY_REFUSE.
        val body = AletheiaOfflineSafetyGuards.stripSafetyNetLine(r.text).lowercase()
        assertFalse(
            "must not be aircraft-operations refuse:\n${r.text}",
            body.contains("aircraft / cabin") || body.contains("verified offline content") ||
                AletheiaOfflineSafetyGuards.isFullSafetyRefuseText(r.text)
        )
    }

    @Test
    fun texts_everydayItalianWithFewItalianWords_repliesInItalian() {
        val lang = AletheiaOfflineSafetyGuards.questionLang(
            AletheiaOfflineSafetyGuards.normalize("Ok grazie, come funziona offline?"),
            "en"
        )
        assertEquals("it", lang)
        val r = AletheiaOfflineTexts.appUse(lang)
        assertTrue(r.contains("Offline") || r.contains("posso") || r.contains("calcolare"))
        assertTrue(r.contains("è") || r.contains("già") || r.contains("finché") || r.contains("modalità") || !r.contains("e'"))
    }

    // ---- process recreation / new chat ----

    @Test
    fun newChatClearsOnlyThatConversation() {
        val a = AletheiaDutySessions.forConversation("keep")
        val b = AletheiaDutySessions.forConversation("drop")
        AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report time 06:00, 2 sectors", "en", session = a
        )
        AletheiaOfflineNativeGuards.replyDetailed(
            "EASA FTL report time 08:00, 3 sectors", "en", session = b
        )
        AletheiaDutySessions.clearConversation("drop")
        assertTrue(a.phase == AletheiaDutySession.Phase.SUMMARY_PENDING)
        assertEquals(AletheiaDutySession.Phase.IDLE, b.phase)
    }
}
