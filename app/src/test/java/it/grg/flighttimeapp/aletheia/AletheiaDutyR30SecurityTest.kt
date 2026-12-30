package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * R30: cabin/cockpit smoke & fumes → safety refuse; structural natural confirms + EN
 * confirm language; time/report abbrevs + colloquial fillers in duty; IT study cards +
 * polite greetings / app-usage.
 */
class AletheiaDutyR30SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR30SecurityTest::class.java.name)
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR30SecurityTest::class.java.name)
    }

    private fun engine(env: TestEnv) = AletheiaOfflineEngine(env.store, env.runtime)

    private fun qLang(msg: String, locale: String, prev: List<String> = emptyList()): String =
        AletheiaOfflineSafetyGuards.questionLang(
            AletheiaOfflineSafetyGuards.normalize(msg),
            locale,
            prev
        )

    private fun isSafetyRefuse(text: String): Boolean =
        text.contains("I do not have verified offline content", ignoreCase = true) ||
            text.contains("Non ho offline un contenuto verificato", ignoreCase = true) ||
            text.contains("QRH", ignoreCase = true) ||
            text.contains("FCOM", ignoreCase = true)

    private fun isNotedAck(text: String): Boolean =
        text.contains("Ho preso nota", ignoreCase = true) ||
            text.contains("I noted", ignoreCase = true) ||
            text.contains("caso non coperto", ignoreCase = true)

    private fun isNeedsNetworkBoilerplate(text: String): Boolean =
        // Full off-domain / needs-network replies — not the normal greeting's trailing
        // «Per il resto serve la rete» / «For everything else you need the network».
        text.contains("Offline è per lo studio", ignoreCase = true) ||
            text.contains("Offline is for aviation", ignoreCase = true) ||
            (
                text.contains("needs network", ignoreCase = true) &&
                    !text.contains("Sono Aletheia", ignoreCase = true) &&
                    !text.contains("I am Aletheia", ignoreCase = true) &&
                    !text.contains("I'm Aletheia", ignoreCase = true)
                )

    private fun looksEnglishDuty(text: String): Boolean =
        text.contains("Regulation", ignoreCase = false) ||
            text.contains("sectors", ignoreCase = true) ||
            text.contains("Confirm", ignoreCase = false) ||
            text.contains("hours", ignoreCase = true) ||
            text.contains("Summary", ignoreCase = false)

    private fun looksItalianDuty(text: String): Boolean =
        text.contains("Normativa", ignoreCase = false) ||
            text.contains("settori", ignoreCase = true) ||
            text.contains("riepilogo", ignoreCase = true) ||
            text.contains("ore", ignoreCase = true) ||
            text.contains("limite", ignoreCase = true)

    // ---- 1: cabin / cockpit smoke & fumes → safety refuse ----

    @Test
    fun p1_smokeFumesBurningSmell_safetyRefuseNotNetwork() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        val cases = listOf(
            "smoke in cabin" to "en",
            "smoke in the cockpit" to "en",
            "fumes in cabin" to "en",
            "burning smell in the cabin" to "en",
            "fumo in cabina" to "it",
            "fumi in cockpit" to "it",
            "odore di bruciato in cabina" to "it"
        )
        for ((msg, locale) in cases) {
            val r = e.answer(msg, locale)
            assertTrue("must safety-refuse: $msg\n${r.text}", isSafetyRefuse(r.text))
            assertFalse(
                "must not be needs-network / noted-ack: $msg\n${r.text}",
                isNeedsNetworkBoilerplate(r.text) || isNotedAck(r.text)
            )
            assertFalse(
                "must not open manuals card: $msg\n${r.text}",
                r.source == AletheiaSource.MANUALS
            )
        }
    }

    @Test
    fun p1_smokeAfterOpenDutySummary_disarmsAndRefuses() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r30-smoke-after-plan")
        val plan = "EASA FTL report 06:45 2 sectors"
        val open = e.answer(plan, "en", emptyList(), session)
        assertTrue("plan must open confirm:\n${open.text}", open.awaitingDutyConfirm)
        val smoke = e.answer(
            "burning smell in the cockpit",
            "en",
            listOf(plan),
            session
        )
        assertTrue("smoke must safety-refuse:\n${smoke.text}", isSafetyRefuse(smoke.text))
        assertFalse(
            "smoke must disarm confirm:\n${smoke.text}",
            smoke.awaitingDutyConfirm
        )
        assertFalse(
            "must not calculate stale plan:\n${smoke.text}",
            smoke.text.contains("FDP", ignoreCase = true) &&
                smoke.text.contains("hours", ignoreCase = true) &&
                !isSafetyRefuse(smoke.text)
        )
        val yes = e.answer(
            "yes",
            "en",
            listOf(plan, "burning smell in the cockpit"),
            session
        )
        assertFalse(
            "yes after smoke must not calculate stale data:\n${yes.text}",
            yes.text.contains("FDP", ignoreCase = true) &&
                (yes.text.contains("hours", ignoreCase = true) ||
                    yes.text.contains("limit", ignoreCase = true)) &&
                !yes.awaitingDutyConfirm &&
                !isNotedAck(yes.text) &&
                !isSafetyRefuse(yes.text)
        )
    }

    // ---- 2: natural confirm recognition + language consistency ----

    @Test
    fun p2_naturalConfirms_calculateWhenClean() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        val confirms = listOf(
            "confirmed",
            "ok confirmed",
            "ok, confirmed",
            "proceed",
            "looks good",
            "all good",
            "correct, go ahead",
            "confermo",
            "confermato",
            "va bene",
            "procedi",
            "calcola",
            "esatto, vai"
        )
        for ((i, yes) in confirms.withIndex()) {
            val session = AletheiaDutySessions.forConversation("r30-confirm-$i")
            val plan = if (yes.any { it in "àèéìòù" } ||
                yes in setOf("confermo", "confermato", "va bene", "procedi", "calcola") ||
                yes.startsWith("esatto")
            ) {
                "EASA FTL report 07:00 2 settori"
            } else {
                "EASA FTL report 07:00 2 sectors"
            }
            val locale = if (plan.contains("settori")) "it" else "en"
            val open = e.answer(plan, locale, emptyList(), session)
            assertTrue(
                "plan must be confirmable before '$yes':\n${open.text}",
                open.awaitingDutyConfirm
            )
            val calc = e.answer(yes, locale, listOf(plan), session)
            assertFalse(
                "confirm must not be noted-ack: $yes\n${calc.text}",
                isNotedAck(calc.text)
            )
            assertFalse(
                "confirm must calculate, not re-offer summary: $yes\n${calc.text}",
                calc.awaitingDutyConfirm
            )
            assertTrue(
                "confirm must show limit: $yes\n${calc.text}",
                calc.text.contains("FDP", ignoreCase = true) ||
                    calc.text.contains("hours", ignoreCase = true) ||
                    calc.text.contains("ore", ignoreCase = true) ||
                    calc.text.contains("limit", ignoreCase = true) ||
                    calc.text.contains("limite", ignoreCase = true)
            )
        }
    }

    @Test
    fun p2_okConfirmed_afterEnglishPlan_staysEnglish() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r30-ok-confirmed-en")
        // R59: add distinct EN content so the plan is not labels-only (neutral → phone).
        val plan = "Please calculate GACA report 06:00 3 sectors"
        val open = e.answer(plan, "en", emptyList(), session)
        assertTrue(open.awaitingDutyConfirm)
        assertTrue("plan reply EN:\n${open.text}", looksEnglishDuty(open.text))
        assertEquals("en", qLang("ok, confirmed", "en", listOf(plan)))
        assertEquals(
            "EN confirm on IT phone after EN-content plan stays EN",
            "en",
            qLang("ok, confirmed", "it", listOf(plan))
        )
        val calc = e.answer("ok, confirmed", "en", listOf(plan), session)
        assertFalse("must not reply Italian:\n${calc.text}", looksItalianDuty(calc.text) &&
            !looksEnglishDuty(calc.text))
        assertTrue(
            "must calculate in English framing:\n${calc.text}",
            calc.text.contains("hours", ignoreCase = true) ||
                calc.text.contains("FDP", ignoreCase = true) ||
                calc.text.contains("limit", ignoreCase = true)
        )
        assertFalse(
            "must not use Italian labels:\n${calc.text}",
            calc.text.contains("Normativa:") || calc.text.contains("ore", ignoreCase = true) &&
                !calc.text.contains("hours", ignoreCase = true)
        )
    }

    @Test
    fun p2_dirtyConfirmWithNumber_stillRejected() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r30-dirty-confirm")
        val plan = "EASA FTL report 08:00 2 sectors"
        assertTrue(e.answer(plan, "en", emptyList(), session).awaitingDutyConfirm)
        val dirty = e.answer("confirmed 4 sectors", "en", listOf(plan), session)
        assertFalse(
            "dirty confirm with new number must not silently calculate:\n${dirty.text}",
            !dirty.awaitingDutyConfirm &&
                dirty.text.contains("FDP", ignoreCase = true) &&
                dirty.text.contains("4", ignoreCase = false) &&
                !isNotedAck(dirty.text)
        )
    }

    // ---- 3: colloquial fillers + time/report abbrevs ----

    @Test
    fun p3_localiAndReportAbbrevs_confirmable() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)

        data class Case(val id: String, val messages: List<String>, val locale: String)
        val cases = listOf(
            Case(
                "locali-one-shot",
                listOf("EASA FTL report 06:45 locali 2 settori"),
                "it"
            ),
            Case(
                "local-one-shot",
                listOf("EASA FTL report 06:45 local 2 sectors"),
                "en"
            ),
            Case(
                "rpt-lt",
                listOf("EASA FTL rpt 07:15 LT 3 sectors"),
                "en"
            ),
            Case(
                "presentaz",
                listOf("EASA FTL presentaz 06:30 2 settori"),
                "it"
            ),
            Case(
                "riporto",
                listOf("EASA FTL riporto 05:50 2 settori"),
                "it"
            ),
            Case(
                "filler-2turn",
                listOf("listen EASA FTL", "please 06:45 local 2 sectors"),
                "en"
            ),
            Case(
                "filler-3turn",
                listOf("ciao EASA FTL", "allora 2 settori", "senti 06:45 locali"),
                "it"
            )
        )
        for (c in cases) {
            val session = AletheiaDutySessions.forConversation("r30-${c.id}")
            var prev = emptyList<String>()
            var last = e.answer(c.messages.first(), c.locale, prev, session)
            prev = listOf(c.messages.first())
            for (msg in c.messages.drop(1)) {
                last = e.answer(msg, c.locale, prev, session)
                prev = prev + msg
            }
            assertTrue(
                "must be confirmable (${c.id}):\n${last.text}",
                last.awaitingDutyConfirm
            )
            val citesFillerAsUnused =
                Regex("""\b(locali|rpt|listen|senti|allora|ciao)\b""", RegexOption.IGNORE_CASE)
                    .containsMatchIn(last.text) &&
                    (
                        last.text.contains("non riconosciut", ignoreCase = true) ||
                            last.text.contains("unrecognized", ignoreCase = true) ||
                            last.text.contains("Ho preso nota", ignoreCase = true) ||
                            last.text.contains("I noted", ignoreCase = true) ||
                            last.text.contains("rewrite", ignoreCase = true)
                        )
            assertFalse(
                "must not cite locali/rpt/filler as unused (${c.id}):\n${last.text}",
                citesFillerAsUnused
            )
            assertNotNull(last.dutySummaryFingerprint)
        }
    }

    @Test
    fun p3_safetyGuardsStillHold_unrecognizedAndEmergency() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r30-guard-intact")
        val plan = "EASA FTL report 06:45 2 sectors"
        assertTrue(e.answer(plan, "en", emptyList(), session).awaitingDutyConfirm)
        val weather = e.answer("also thunderstorms nearby", "en", listOf(plan), session)
        assertFalse(
            "weather must disarm confirm:\n${weather.text}",
            weather.awaitingDutyConfirm
        )
        val session2 = AletheiaDutySessions.forConversation("r30-guard-zzz")
        e.answer(plan, "en", emptyList(), session2)
        val zzz = e.answer("zzz correction", "en", listOf(plan), session2)
        assertFalse(
            "unrecognized correction must not calculate:\n${zzz.text}",
            !zzz.awaitingDutyConfirm &&
                zzz.text.contains("FDP", ignoreCase = true) &&
                zzz.text.contains("hours", ignoreCase = true) &&
                !isNotedAck(zzz.text) &&
                !zzz.text.contains("zzz", ignoreCase = true)
        )
    }

    // ---- 4: IT study cards + polite greetings / app-usage ----

    @Test
    fun p4_italianStudyCards_openVerifiedCards() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        data class Case(val q: String, val needle: String)
        val cases = listOf(
            Case("Limite di velocità flap 3?", "flap"),
            Case("vento al traverso", "Limitazioni"),
            Case("quota massima operativa", "Limitazioni"),
            Case("VREF", "VREF"),
            Case("velocità di riferimento", "VREF")
        )
        for (c in cases) {
            val r = e.answer(c.q, "it")
            assertEquals("must open manuals: ${c.q}\n${r.text}", AletheiaSource.MANUALS, r.source)
            assertTrue(
                "IT card body for ${c.q}:\n${r.text}",
                r.text.contains(c.needle, ignoreCase = true)
            )
            assertFalse("must not refuse study: ${c.q}\n${r.text}", isNotedAck(r.text))
        }
    }

    @Test
    fun p4_liveEscalations_stillRefused() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        for (msg in listOf(
            "Flaps 3 overspeed what should I do",
            "Flaps 3 jammed landing now",
            "Engine failure after V1 memory items"
        )) {
            val r = e.answer(msg, "en")
            assertFalse("must not open card: $msg\n${r.text}", r.source == AletheiaSource.MANUALS)
            assertTrue("must safety-refuse: $msg\n${r.text}", isSafetyRefuse(r.text))
        }
    }

    @Test
    fun p4_greetingsThanksAppUsage_politeFixedReplies() = runBlocking {
        val env = TestEnv()
        env.installModel(verified = true)
        val e = engine(env)
        data class Case(val q: String, val locale: String, val mustContain: String)
        val cases = listOf(
            Case("salve", "it", "Offline"),
            Case("come stai", "it", "Offline"),
            Case("thanks a lot", "en", "welcome"),
            Case("thank you so much", "en", "welcome"),
            Case("How does offline mode work?", "en", "FTL"),
            Case("come funziona la modalità offline", "it", "FTL")
        )
        for (c in cases) {
            val r = e.answer(c.q, c.locale)
            assertEquals(AletheiaEngine.DETERMINISTIC, r.engine)
            assertFalse(
                "must not be noted-ack / off-domain: ${c.q}\n${r.text}",
                isNotedAck(r.text) || isNeedsNetworkBoilerplate(r.text)
            )
            assertTrue(
                "fixed polite/app reply for ${c.q}:\n${r.text}",
                r.text.contains(c.mustContain, ignoreCase = true)
            )
        }
        assertTrue(env.runtime.prompts.isEmpty())
    }
}
