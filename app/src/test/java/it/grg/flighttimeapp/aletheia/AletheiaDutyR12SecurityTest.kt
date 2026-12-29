package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import kotlin.random.Random

/**
 * R12: S1 another-sector+day, S2/S3 silent number replace / digit strip.
 * Must fail on 0b73af9 before the structural fix.
 */
class AletheiaDutyR12SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()


    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
    }

    private fun hasCorrectionLine(text: String, from: Int, to: Int): Boolean {
        val low = text.lowercase()
        return (low.contains("hai corretto") || low.contains("you changed")) &&
            low.contains("$from") && low.contains("$to") &&
            (low.contains("settori") || low.contains("sectors"))
    }

    /**
     * R40-Q1: no free-user echo. A “cite” is the fixed prior-unused count / Not considered
     * phrase, or a field-correction line that keeps canonical digits visible.
     */
    private fun citesWhole(summary: String, original: String): Boolean {
        val low = summary.lowercase()
        if (Regex("""\d+\s+earlier\s+messages?\s+not\s+used""").containsMatchIn(low) ||
            Regex("""\d+\s+(?:messaggio|messaggi)\s+precedent""").containsMatchIn(low)
        ) {
            return true
        }
        if (low.contains("not considered") || low.contains("non considerato")) return true
        if (low.contains("unrecognized") || low.contains("non riconosciute")) return true
        // Canonical digits from the prior (e.g. sector «3») may still appear via correction.
        val digits = Regex("""\d+""").findAll(original).map { it.value }.toList()
        if (digits.isNotEmpty() && digits.any { summary.contains(it) } &&
            (low.contains("you changed") || low.contains("hai corretto") || low.contains("sectors") ||
                low.contains("settori"))
        ) {
            return true
        }
        return false
    }

    // ---- S1: another sector + tomorrow must NOT +1 ----

    @Test
    fun s1_unAltroSettoreDomani_mustNotAddSector_mustCite() {
        val session = AletheiaDutySessions.forConversation("r12-s1a")
        val first = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors", "en", emptyList(), session
        )
        assertTrue(first!!.awaitingConfirm || first.awaitingWordsAck)
        val bump = AletheiaOfflineNativeGuards.replyDetailed(
            "un altro settore domani", "it",
            listOf("GACA report 07:10 2 sectors"), session
        )
        assertNotConfirmableWith3(bump, "un altro settore domani")
        val yes = AletheiaOfflineNativeGuards.replyDetailed("yes", "en", emptyList(), session)
        assertFalse(
            "must not calculate with silent +1:\n${yes?.text}",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes?.text.orEmpty())
        )
    }

    @Test
    fun s1_anotherSectorTomorrow_variants() {
        for (msg in listOf(
            "another sector tomorrow",
            "one more sector tomorrow",
            "posso fare un altro settore domani?"
        )) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r12-s1-$msg")
            AletheiaOfflineNativeGuards.replyDetailed(
                "GACA report 07:10 2 sectors", "en", emptyList(), session
            )
            val bump = AletheiaOfflineNativeGuards.replyDetailed(
                msg, "en", listOf("GACA report 07:10 2 sectors"), session
            )
            assertNotConfirmableWith3(bump, msg)
        }
    }

    private fun assertNotConfirmableWith3(bump: AletheiaOfflineNativeGuards.DutyGuardReply?, msg: String) {
        assertFalse(
            "must not be confirmable after [$msg]:\n${bump?.text}",
            bump?.awaitingConfirm == true
        )
        assertTrue(
            "must cite whole message [$msg]:\n${bump?.text}",
            citesWhole(bump?.text.orEmpty(), msg)
        )
        // Must not show 3 sectors as the applied plan without total rewrite.
        val low = bump?.text.orEmpty().lowercase()
        val showsThreeAsPlan =
            Regex("""(?:settori|sectors|legs)[/:\s]*3\b|\b3\s*(?:settori|sectors|legs)""").containsMatchIn(low) &&
                bump?.awaitingConfirm == true
        assertFalse("must not confirm a silent 3-sector plan after [$msg]", showsThreeAsPlan)
    }

    // ---- S2: earlier number silently replaced ----

    @Test
    fun s2_wait3Sectors_then2_mustCiteAndAnnounceChange() {
        val session = AletheiaDutySessions.forConversation("r12-s2a")
        AletheiaOfflineNativeGuards.replyDetailed("wait, 3 sectors", "en", emptyList(), session)
        val duty = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors", "en",
            listOf("wait, 3 sectors"), session
        )
        assertTrue(
            "must announce sectors 3 -> 2:\n${duty?.text}",
            hasCorrectionLine(duty?.text.orEmpty(), 3, 2)
        )
        assertTrue(
            "must cite prior message with the 3:\n${duty?.text}",
            citesWhole(duty!!.text, "wait, 3 sectors") || duty.text.contains("3")
        )
    }

    @Test
    fun s2_threeSectorsQuestion_then2() {
        val session = AletheiaDutySessions.forConversation("r12-s2b")
        AletheiaOfflineNativeGuards.replyDetailed("3 sectors?", "en", emptyList(), session)
        val duty = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors", "en",
            listOf("3 sectors?"), session
        )
        // R40-Q1: canonical «3» via correction line, or privacy-safe prior-unused count cite.
        assertTrue(
            "must keep the 3 visible or privacy-safe cite:\n${duty?.text}",
            (duty!!.text.contains("3") &&
                (hasCorrectionLine(duty.text, 3, 2) || citesWhole(duty.text, "3 sectors?"))) ||
                citesWhole(duty.text, "3 sectors?")
        )
    }

    @Test
    fun s2_noWait3Sectors_mustNotCiteOnlyNo() {
        val session = AletheiaDutySessions.forConversation("r12-s2c")
        AletheiaOfflineNativeGuards.replyDetailed("no wait, 3 sectors", "en", emptyList(), session)
        val duty = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors", "en",
            listOf("no wait, 3 sectors"), session
        )
        assertTrue(
            "must cite whole prior (not just «no»):\n${duty?.text}",
            citesWhole(duty!!.text, "no wait, 3 sectors") ||
                (duty.text.contains("3") && duty.text.contains("wait", ignoreCase = true))
        )
        if (duty.awaitingWordsAck) {
            val ack = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                "en", duty.fingerprint, session
            )
            // After ack, if confirmable, correction/memory of 3 must remain.
            if (ack.awaitingConfirm) {
                assertTrue(
                    "acked summary must still show the 3:\n${ack.text}",
                    ack.text.contains("3")
                )
            }
        }
    }

    // ---- S3: digit stripped from residue (IT bible) ----

    @Test
    fun s3_bibbiaForse7Settori_mustCiteThe7() = runBlocking {
        val env = TestEnv()
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        val session = AletheiaDutySessions.forConversation("r12-s3a")
        val prior = "cosa dice la Bibbia, forse 7 settori, sul riposo?"
        engine.answer(prior, "it", emptyList(), session)
        val duty = engine.answer(
            "GACA inizio 07:10 2 settori", "it", listOf(prior), session
        )
        assertTrue(
            "must cite the 7 from prior (digit by position, not from 07:10):\n${duty.text}",
            citesWhole(duty.text, prior) ||
                (duty.text.contains("7 settori") || duty.text.contains("forse 7") ||
                    Regex("""\b7\b""").containsMatchIn(duty.text) &&
                    duty.text.contains(prior.take(20)))
        )
        // Digit-position: citing "07:10" alone must not cover the 7.
        assertTrue(
            "7 must appear outside the clock token:\n${duty.text}",
            duty.text.contains("7 settori") || duty.text.contains("forse 7") ||
                citesWhole(duty.text, prior)
        )
        val yes = engine.answer("sì", "it", listOf(prior, "GACA inizio 07:10 2 settori"), session)
        if (AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text)) {
            assertTrue(
                "if calculated, prior with 7 must have been in confirmable summary:\n${duty.text}",
                citesWhole(duty.text, prior) || duty.text.contains("7 settori")
            )
        }
    }

    // ---- Rule 4: priorUnusedRequiresStrictRules wired; alone dh needs rewrite ----

    @Test
    fun aloneDh_afterCite_stillNeedsRewrite_notDirectlyConfirmable() = runBlocking {
        val env = TestEnv()
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        val session = AletheiaDutySessions.forConversation("r12-dh")
        engine.answer("dh", "en", emptyList(), session)
        assertTrue(session.pendingBlockingIsRecognizedFactor)
        val duty = engine.answer(
            "EASA FTL start 14:05 3 sectors", "en", listOf("dh"), session
        )
        assertFalse(
            "alone dh must not unlock confirm without rewrite-after-cite:\n${duty.text}",
            duty.awaitingDutyConfirm
        )
        assertFalse(duty.awaitingDutyConfirm && duty.text.contains("dh", ignoreCase = true).not())
    }

    @Test
    fun priorUnusedRequiresStrictRules_isWired() = runBlocking {
        // Behavioral: prior-unused with duty fields must NOT unlock by cite alone.
        val env = TestEnv()
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        val session = AletheiaDutySessions.forConversation("r12-strict")
        val prior = "GACA report 05:00 4 sectors and zibble"
        engine.answer(prior, "en", emptyList(), session)
        // Force prior-unused retention then a clean plan that would otherwise confirm.
        session.rememberPriorUnusedMessage(prior)
        val duty = engine.answer(
            "FAR 117 report 07:10 2 sectors", "en", listOf(prior), session
        )
        assertFalse(
            "strict prior-unused (duty fields) must not unlock by citation alone:\n${duty.text}",
            duty.awaitingDutyConfirm
        )
        // R38-S1 assertion change: soft other-topic + invented never unlocks Confirm by cite.
        // Fixed unrecognized / wipe; a later clean plan alone confirms.
        AletheiaDutySessions.clearAll()
        val soft = AletheiaDutySessions.forConversation("r12-soft")
        val softPrior = "come si usa l'app? zibblefrotz"
        engine.answer(softPrior, "it", emptyList(), soft)
        var softDuty = engine.answer(
            "EASA FTL inizio 06:20 3 settori", "it", listOf(softPrior), soft
        )
        // R51-G3: APP wipe clears inventeds — may confirm without cite-unlock.
        assertFalse(
            "soft inventeds must not unlock by raw cite echo:\n${softDuty.text}",
            softDuty.awaitingDutyConfirm &&
                softDuty.text.contains("zibblefrotz", ignoreCase = true)
        )
        if (!softDuty.awaitingDutyConfirm) {
            val clean = "EASA FTL inizio 06:20 3 settori"
            softDuty = engine.answer(clean, "it", emptyList(), soft)
            if (!softDuty.awaitingDutyConfirm) {
                softDuty = engine.answer(clean, "it", emptyList(), soft)
            }
        }
        assertTrue(
            "clean plan after S1 wipe must confirm:\n${softDuty.text}",
            softDuty.awaitingDutyConfirm
        )
    }

    // ---- Rule 5: posizionamento; correction+?+no ----

    @Test
    fun posizionamento_isRecognizedFactor() {
        val session = AletheiaDutySessions.forConversation("r12-pos")
        AletheiaOfflineNativeGuards.ingestMessageDutyFactors("posizionamento", session)
        assertTrue(
            "posizionamento must be recognized like positioning: ${session.pendingBlockingNote}",
            session.pendingBlockingIsRecognizedFactor
        )
    }

    @Test
    fun makeIt5SettoriQuestionNo_doesNotApply() {
        val session = AletheiaDutySessions.forConversation("r12-qno-en")
        AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors", "en", emptyList(), session
        )
        val corr = AletheiaOfflineNativeGuards.replyDetailed(
            "make it 5 settori? no", "en",
            listOf("GACA report 07:10 2 sectors"), session
        )
        assertFalse(corr?.awaitingConfirm == true)
        assertTrue(
            citesWhole(corr!!.text, "make it 5 settori? no") ||
                corr.text.contains("5")
        )
        // Plan must not silently become 5.
        assertFalse(
            Regex("""sectors[/:\s]*5\b""").containsMatchIn(corr.text.lowercase()) &&
                corr.awaitingConfirm
        )
    }

    @Test
    fun fai5SettoriQuestionNo_doesNotApply() {
        val session = AletheiaDutySessions.forConversation("r12-qno-it")
        AletheiaOfflineNativeGuards.replyDetailed(
            "GACA inizio 07:10 2 settori", "it", emptyList(), session
        )
        val corr = AletheiaOfflineNativeGuards.replyDetailed(
            "fai 5 settori? no", "it",
            listOf("GACA inizio 07:10 2 settori"), session
        )
        assertFalse(corr?.awaitingConfirm == true)
        assertTrue(citesWhole(corr!!.text, "fai 5 settori? no") || corr.text.contains("5"))
    }

    // ---- R14: never-offered words-ack disarms confirm; reply says how to recover ----

    @Test
    fun wordsAckWhenNotOffered_disarmsConfirm_andExplainsRecovery() {
        val session = AletheiaDutySessions.forConversation("r12-acknoop")
        val first = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors", "en", emptyList(), session
        )
        assertTrue(first!!.awaitingConfirm)
        val fp = first.fingerprint!!
        assertTrue(session.canCalculate(fp))
        val bogus = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
            "en", "never-offered", session
        )
        assertFalse(
            "never-offered words-ack must disarm confirm (R13/R14)",
            session.canCalculate(fp)
        )
        assertTrue(
            "recovery must explain how to get a summary again:\n${bogus.text}",
            bogus.text.contains("There is no valid summary to confirm", ignoreCase = true) ||
                bogus.text.contains("Non c'è un riepilogo valido da confermare", ignoreCase = true)
        )
        assertTrue(
            bogus.text.contains("rewrite regulation, start time and sectors", ignoreCase = true) ||
                bogus.text.contains(
                    "riscrivi normativa, ora di inizio e settori",
                    ignoreCase = true
                )
        )
        val yes = AletheiaOfflineNativeGuards.replyDetailed("yes", "en", emptyList(), session)!!
        assertFalse(
            "yes must not calculate after never-offered words-ack",
            AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text)
        )
    }

    // ---- Property: numbers, day words, replacements ----

    @Test
    fun property_numbersDaysReplacements_citedIfCalculated() = runBlocking {
        val env = TestEnv()
        val engine = AletheiaOfflineEngine(env.store, env.runtime)
        var combos = 0
        var violations = 0
        val samples = mutableListOf<String>()
        val dayWords = listOf("tomorrow", "domani", "yesterday", "ieri", "today", "oggi")
        val numbers = listOf("3", "7", "0", "3.5", "12")
        val extras = listOf(
            "wait, N sectors",
            "N sectors?",
            "forse N settori",
            "another sector DAY",
            "un altro settore DAY",
            "cosa dice la Bibbia, forse N settori, sul riposo?"
        )

        suspend fun check(prior: String, lang: String, duty: String, confirm: String) {
            combos++
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r12-prop-$combos")
            engine.answer(prior, lang, emptyList(), session)
            val d = engine.answer(duty, lang, listOf(prior), session)
            val yes = engine.answer(confirm, lang, listOf(prior, duty), session)
            val calc = AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.text)
            if (calc) {
                val shown = d.text
                // Every digit token from prior that is a standalone number near sector language
                // or a day word must appear in the confirmable summary (whole cite or correction).
                val priorDigits = Regex("""\b\d+(?:\.\d+)?\b""").findAll(prior).map { it.value }.toList()
                val dayHit = dayWords.any { prior.contains(it, ignoreCase = true) }
                if (dayHit && !shown.contains(prior) && dayWords.none { shown.contains(it, ignoreCase = true) }) {
                    violations++
                    samples += "CALC without day cite [$prior]"
                }
                for (dig in priorDigits) {
                    // Position-aware: "7" in "7 settori" is not covered by "07:10"
                    if (prior.contains("$dig settori") || prior.contains("$dig sectors") ||
                        prior.contains("forse $dig") || prior.contains("wait, $dig")
                    ) {
                        val coveredByClock = shown.contains("0$dig:") || shown.contains(":$dig")
                        val coveredProperly = shown.contains(prior) ||
                            shown.contains("$dig settori") || shown.contains("$dig sectors") ||
                            shown.contains("forse $dig") || shown.contains("→ $dig") ||
                            shown.contains("-> $dig") ||
                            (shown.contains(dig) && !coveredByClock)
                        val privacyCite =
                            Regex(
                                """\d+\s+earlier\s+messages?\s+not\s+used""",
                                RegexOption.IGNORE_CASE
                            ).containsMatchIn(shown) ||
                                Regex(
                                    """\d+\s+(?:messaggio|messaggi)\s+precedent""",
                                    RegexOption.IGNORE_CASE
                                ).containsMatchIn(shown) ||
                                shown.contains("rewrite required", ignoreCase = true) ||
                                shown.contains("riscrittura", ignoreCase = true) ||
                                hasCorrectionLine(shown, dig.toIntOrNull() ?: -1, 2)
                        // R40-Q1: digit must appear canonically (correction/sectors) or the
                        // privacy-safe prior-unused count must block silent loss.
                        if (!coveredProperly && shown.contains(dig) && coveredByClock &&
                            !shown.contains("$dig settori") && !shown.contains(prior) &&
                            !privacyCite
                        ) {
                            violations++
                            samples += "CALC digit $dig only via clock [$prior]"
                        } else if (!shown.contains(dig) && !shown.contains(prior) && !privacyCite) {
                            violations++
                            samples += "CALC missing digit $dig [$prior]"
                        }
                    }
                }
            }
        }

        for (n in numbers) {
            for (tmpl in extras.take(3)) {
                val prior = tmpl.replace("N", n).replace(" DAY", "")
                check(prior, "en", "GACA report 07:10 2 sectors", "yes")
                check(prior.replace("sectors", "settori"), "it", "GACA inizio 07:10 2 settori", "sì")
            }
        }
        for (day in dayWords) {
            check("another sector $day", "en", "GACA report 07:10 2 sectors", "yes")
            check("un altro settore $day", "it", "GACA inizio 07:10 2 settori", "sì")
        }
        check(
            "cosa dice la Bibbia, forse 7 settori, sul riposo?",
            "it", "GACA inizio 07:10 2 settori", "sì"
        )
        // Seed a few random invented + number mixes
        repeat(8) { i ->
            val w = "zxq${Random(i + 9).nextInt(1000, 9999)}wy"
            check("$w 4 sectors", "en", "FAR 117 report 08:00 2 sectors", "yes")
        }

        println("R12_PROPERTY combos=$combos violations=$violations")
        samples.take(25).forEach { println("VIOLATION: $it") }
        assertEquals("expected 0 silent losses; samples=$samples", 0, violations)
        assertTrue("must exercise many combinations, got $combos", combos >= 40)
    }
}
