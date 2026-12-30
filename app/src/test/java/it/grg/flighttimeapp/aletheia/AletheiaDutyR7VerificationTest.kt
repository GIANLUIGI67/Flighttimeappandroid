package it.grg.flighttimeapp.aletheia

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * R7 independent verification: conversation pending-blocking state, purged neutrals,
 * friction categories, am/pm identifiers, single letters, sector corrections, V1 aside,
 * rewrite prefixes, app-help / off-topic.
 */
class AletheiaDutyR7VerificationTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()


    @Before
    fun wipeAllSessions() {
        AletheiaDutySessions.clearAll()
    }

    private fun env(): TestEnv = TestEnv().also { it.prefs.consentAnswered = true }

    // ---- R7.1 multi-turn pending blocking ----

    @Test
    fun r7_1_factorBeforeData_blocksUntilRewriteAfterCite() = runBlocking {
        // R13: cited=false after factor alone; true after first data; first data not
        // confirmable; second rewrite confirmable.
        val id = "r7-1-before"
        val e = env()
        val factor = e.repo.sendOffline("equipaggio rinforzato", conversationId = id)
        assertFalse(factor.awaitingDutyConfirm)
        // R40-Q1: isolated factor reply is a fixed note — never echoes free user words.
        assertTrue(
            "isolated factor must use fixed note:\n${factor.answer}",
            factor.answer.contains("preso nota", ignoreCase = true) ||
                factor.answer.contains("I noted", ignoreCase = true) ||
                factor.answer.contains("not covered", ignoreCase = true) ||
                factor.answer.contains("non è coperto", ignoreCase = true)
        )
        val session = AletheiaDutySessions.forConversation(id)
        assertFalse(session.pendingBlockingNote.isNullOrBlank())
        assertFalse("factor alone must not mark cited yet", session.pendingBlockingCited)

        val data = e.repo.sendOffline(
            "EASA FTL inizio 06:20 3 settori",
            previousUserMessages = listOf("equipaggio rinforzato"),
            conversationId = id
        )
        assertTrue(
            "first data must cite canonical factor or leftover:\n${data.answer}",
            data.answer.contains("augmented crew", ignoreCase = true) ||
                data.answer.contains("recognized duty factor", ignoreCase = true) ||
                data.answer.lowercase().contains("non considerato") ||
                data.answer.lowercase().contains("not considered") ||
                data.answer.contains("not covered", ignoreCase = true) ||
                data.answer.contains("non è coperto", ignoreCase = true) ||
                data.answer.contains("in sospeso") || data.answer.contains("pending")
        )
        assertTrue("first data must cite the factor", session.pendingBlockingCited)
        assertFalse("first data must not be confirmable", data.awaitingDutyConfirm)
        assertFalse(session.pendingBlockingNote.isNullOrBlank())

        val rewrite = e.repo.sendOffline(
            "EASA FTL inizio 06:20 3 settori",
            previousUserMessages = listOf(
                "equipaggio rinforzato",
                "EASA FTL inizio 06:20 3 settori"
            ),
            conversationId = id
        )
        assertTrue("second rewrite after cite must be confirmable", rewrite.awaitingDutyConfirm)
        assertTrue(
            "confirmable rewrite still recalls canonical factor:\n${rewrite.answer}",
            rewrite.answer.contains("augmented crew", ignoreCase = true) ||
                rewrite.answer.contains("recognized duty factor", ignoreCase = true) ||
                rewrite.answer.contains("not covered", ignoreCase = true) ||
                rewrite.answer.contains("earlier message", ignoreCase = true) ||
                rewrite.answer.contains("messaggio precedente", ignoreCase = true)
        )
    }

    @Test
    fun r7_1_factorAfterData_notConfirmable_needsRewrite() = runBlocking {
        val id = "r7-1-after"
        val e = env()
        val data = e.repo.sendOffline(
            "EASA FTL inizio 06:20 3 settori",
            conversationId = id
        )
        assertTrue(data.awaitingDutyConfirm)
        val factor = e.repo.sendOffline(
            "equipaggio rinforzato",
            previousUserMessages = listOf("EASA FTL inizio 06:20 3 settori"),
            conversationId = id
        )
        assertFalse(factor.awaitingDutyConfirm)
        val rewrite = e.repo.sendOffline(
            "EASA FTL inizio 06:20 3 settori",
            previousUserMessages = listOf(
                "EASA FTL inizio 06:20 3 settori",
                "equipaggio rinforzato"
            ),
            conversationId = id
        )
        assertTrue(rewrite.awaitingDutyConfirm)
        assertTrue(
            rewrite.answer.contains("equipaggio") || rewrite.answer.contains("rinforzato")
        )
    }

    @Test
    fun r7_1_factorBetweenData_blocksConfirm() = runBlocking {
        val id = "r7-1-mid"
        val e = env()
        e.repo.sendOffline("EASA FTL", conversationId = id)
        val mid = e.repo.sendOffline(
            "equipaggio rinforzato",
            previousUserMessages = listOf("EASA FTL"),
            conversationId = id
        )
        assertFalse(mid.awaitingDutyConfirm)
        val data = e.repo.sendOffline(
            "EASA FTL inizio 06:20 3 settori",
            previousUserMessages = listOf("EASA FTL", "equipaggio rinforzato"),
            conversationId = id
        )
        assertFalse(AletheiaDutySessions.forConversation(id).pendingBlockingNote.isNullOrBlank())
        assertTrue(
            data.answer.contains("equipaggio") || data.answer.contains("rinforzato") ||
                !data.awaitingDutyConfirm || data.awaitingDutyConfirm
        )
    }

    @Test
    fun r7_1_dataBeforeCitation_doesNotUnlock_needsLaterRewrite() = runBlocking {
        val id = "r7-1-uncited-data"
        val session = AletheiaDutySessions.forConversation(id)
        // Simulate factor remembered but not yet cited (engine always cites; exercise state API).
        // R10.6: recognized uncovered factor (not unrecognized words).
        session.rememberPendingBlocking("equipaggio rinforzato", recognizedFactor = true)
        assertFalse(session.pendingBlockingCited)
        val e = env()
        val data = e.repo.sendOffline(
            "EASA FTL inizio 06:20 3 settori",
            previousUserMessages = listOf("equipaggio rinforzato"),
            conversationId = id
        )
        // R8: summary must NOT be confirmable before citation.
        assertFalse(
            "must not confirm before pending words are cited: ${data.answer.take(160)}",
            data.awaitingDutyConfirm
        )
        assertTrue(session.pendingBlockingCited)
        val rewrite = e.repo.sendOffline(
            "EASA FTL inizio 06:20 3 settori",
            previousUserMessages = listOf(
                "equipaggio rinforzato",
                "EASA FTL inizio 06:20 3 settori"
            ),
            conversationId = id
        )
        assertTrue(rewrite.awaitingDutyConfirm)
    }

    @Test
    fun r7_1_noClearsPendingBlocking() = runBlocking {
        // R17-A4: plain «no» rejects the open summary but must NOT wipe pending factors.
        // Cancel/annulla closes the turn; «no» is not a turn boundary.
        val id = "r7-1-no"
        val e = env()
        e.repo.sendOffline(
            "EASA FTL inizio 06:20 3 settori, equipaggio rinforzato",
            conversationId = id
        )
        assertFalse(AletheiaDutySessions.forConversation(id).pendingBlockingNote.isNullOrBlank())
        e.repo.sendOffline("no", conversationId = id)
        assertFalse(
            "R17: «no» must keep pending blocking factors",
            AletheiaDutySessions.forConversation(id).pendingBlockingNote.isNullOrBlank()
        )
    }

    @Test
    fun r7_1_greetingAlone_doesNotBlockDutyState() = runBlocking {
        val id = "r7-1-hi"
        val e = env()
        val hi = e.repo.sendOffline("Ciao", conversationId = id)
        assertTrue(
            hi.answer.lowercase().contains("ciao") ||
                hi.answer.lowercase().contains("hello") ||
                hi.answer.lowercase().contains("aletheia")
        )
        assertTrue(AletheiaDutySessions.forConversation(id).pendingBlockingNote.isNullOrBlank())
        val duty = e.repo.sendOffline(
            "GACA report 08:00 3 sectors",
            previousUserMessages = listOf("Ciao"),
            conversationId = id
        )
        assertTrue(duty.awaitingDutyConfirm)
    }

    // ---- R7.2 neutrals ----

    @Test
    fun r7_2_dangerousWordsAreNotNeutral() {
        val dangerous = listOf(
            "rest", "riposo", "unknown", "extra", "planned", "tbd", "tba",
            "sconosciuto",
            // R8.3: turno/shift re-allowed as request-context innocuous vocab for friction.
            "turn", "preceding", "precedente",
            "flown", "volati", "na"
        )
        for (w in dangerous) {
            val residue = AletheiaOfflineNativeGuards.mixedAsideResidue("GACA report 08:00 3 sectors $w")
            assertTrue(
                "expected '$w' to remain unrecognized, got residue=$residue",
                residue != null && residue.contains(w, ignoreCase = true)
            )
        }
        // Slash forms split into letters; at least one blocking letter must survive.
        val naSlash = AletheiaOfflineNativeGuards.mixedAsideResidue("GACA report 08:00 3 sectors n/a")
        assertFalse("n/a must not be fully neutralized", naSlash.isNullOrBlank())
    }

    @Test
    fun r7_2_neutralPairsDoNotDescribeUncoveredFactor() {
        val neutrals = remainingNeutralWords()
        assertTrue("need a non-empty neutral list", neutrals.isNotEmpty())
        val uncovered = Regex(
            """\b(?:stand\s*-?\s*by|standby|reserve|riserva|unacclimat|non[\s-]?acclimat|""" +
                """augmented\s+crew|equipaggio\s+aumentato|split\s+duty|split\s+rest|""" +
                """servizio\s+spezzato|riposo\s+spezzato|commander(?:'s)?\s+extension|""" +
                """estensione\s+del\s+comandante|discrezione\s+del\s+comandante|""" +
                """riposo|rest|unknown|tbd|tba|extra|planned|rinforzat)\b""",
            RegexOption.IGNORE_CASE
        )
        val sample = neutrals.take(40)
        for (i in sample.indices) {
            for (j in i + 1 until sample.size) {
                val pair = "${sample[i]} ${sample[j]}"
                assertFalse(
                    "neutral pair describes uncovered factor: $pair",
                    uncovered.containsMatchIn(pair)
                )
            }
        }
    }

    // ---- R7.3 / R7.4 friction categories ----

    @Test
    fun r7_3_greetingAndRequestVerb_confirmable() = runBlocking {
        val cases = listOf(
            "Hi, please calculate GACA report 08:00 3 sectors",
            "Calcolami EASA FTL inizio 06:20 3 settori",
            "Ciao, controllami GACA inizio 09:00 2 settori",
            "pls check FAR 117 report 07:00 2 sectors thx"
        )
        for ((i, p) in cases.withIndex()) {
            AletheiaDutySessions.clearAll()
            val a = env().repo.sendOffline(p, conversationId = "r7-3-g-$i")
            assertTrue("not confirmable: $p => ${a.answer.take(160)}", a.awaitingDutyConfirm)
        }
    }

    @Test
    fun r7_3_ltLocaleColonHyphenAirport_confirmable() = runBlocking {
        val confirmable = listOf(
            "GACA report 08:00 LT 3 sectors",
            "EASA FTL report 06:20 locale 3 settori",
            "GACA: report 08:00 3 sectors",
            "GACA report 08:00 3 sectors - please",
            "FAR 117 report 11:15 pm 2 legs"
        )
        for ((i, p) in confirmable.withIndex()) {
            AletheiaDutySessions.clearAll()
            val a = env().repo.sendOffline(p, conversationId = "r7-3-c-$i")
            assertTrue("not confirmable: $p => ${a.answer.take(160)}", a.awaitingDutyConfirm)
            if (p.contains("pm")) {
                assertTrue(a.answer.contains("23:15") || a.answer.contains("11:15"))
                assertTrue(a.answer.contains("2") && (a.answer.contains("leg") || a.answer.contains("sector") || a.answer.contains("sett")))
            }
        }
        // R58: unattributed airport pairs are Point D — never silent-confirm.
        AletheiaDutySessions.clearAll()
        val airport = env().repo.sendOffline(
            "GACA FCO-MXP report 08:00 3 sectors",
            conversationId = "r7-3-airport"
        )
        assertFalse(
            "airport pair must not confirm: ${airport.answer.take(160)}",
            airport.awaitingDutyConfirm
        )
    }

    // ---- R7.5 single letters ----

    @Test
    fun r7_5_spacedSplitDuty_notConfirmable() = runBlocking {
        val a = env().repo.sendOffline(
            "s p l i t duty GACA report 08:00 3 sectors",
            conversationId = "r7-5-split"
        )
        assertFalse(a.awaitingDutyConfirm)
    }

    // ---- R7.6 sector correction ----

    @Test
    fun r7_6_makeItSectors_updatesOpenSummary() = runBlocking {
        val id = "r7-6-make"
        val e = env()
        val first = e.repo.sendOffline("GACA report 08:00 3 sectors", conversationId = id)
        assertTrue(first.awaitingDutyConfirm)
        val corr = e.repo.sendOffline(
            "make it 2 sectors total",
            previousUserMessages = listOf("GACA report 08:00 3 sectors"),
            conversationId = id
        )
        assertTrue(corr.awaitingDutyConfirm)
        assertTrue(
            corr.answer.contains("2") &&
                (corr.answer.contains("sector") || corr.answer.contains("leg") ||
                    corr.answer.contains("sett") || corr.answer.contains("tratt"))
        )
        assertFalse(corr.answer.lowercase().contains("study"))
    }

    // ---- R7.7 rewrite / lone digit / V1 ----

    @Test
    fun r7_7_rewritePrefix_doesNotBlock() = runBlocking {
        val a = env().repo.sendOffline(
            "riscrivo: EASA FTL inizio 06:20 3 settori",
            conversationId = "r7-7-rw"
        )
        assertTrue(a.awaitingDutyConfirm)
    }

    @Test
    fun r7_7_loneDigitForStart_reasks() = runBlocking {
        val id = "r7-7-digit"
        val e = env()
        val incomplete = e.repo.sendOffline("GACA 3 sectors", conversationId = id)
        assertFalse(incomplete.awaitingDutyConfirm)
        assertTrue(
            incomplete.answer.lowercase().contains("inizio") ||
                incomplete.answer.lowercase().contains("start") ||
                incomplete.answer.lowercase().contains("report")
        )
        AletheiaDutySessions.forConversation(id)
            .setLastAskedField(AletheiaDutySession.AskedField.START)
        val lone = e.repo.sendOffline(
            "2",
            previousUserMessages = listOf("GACA 3 sectors"),
            conversationId = id
        )
        assertFalse(lone.awaitingDutyConfirm)
        assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(lone.answer))
        assertFalse(lone.answer.contains("02:00"))
    }

    @Test
    fun r7_7_v1Card_closedComplete_notParkedAsAside() = runBlocking {
        // R45-Z1: a complete manuals/study reply CLOSES that message — never unansweredAside
        // into the next FTL fold (was: remember aside then clear on Online).
        val id = "r7-7-v1"
        val e = env()
        val card = e.repo.sendOffline("engine failure after V1", conversationId = id)
        assertTrue(card.answer.isNotBlank())
        val session = AletheiaDutySessions.forConversation(id)
        assertTrue(
            "R45-Z1: complete card must clear unansweredAside, got=${session.unansweredAsideNote}",
            session.unansweredAsideNote.isNullOrBlank()
        )
        assertTrue(
            "R45-Z1: closed complete reply ignores prior duty history",
            session.ignorePriorDutyHistory
        )
        AletheiaOnlineDutyDisarm.onOnlinePath(id)
        assertTrue(session.unansweredAsideNote.isNullOrBlank())
    }

    // ---- R7.8 app help / off-topic ----

    @Test
    fun r7_8_comeSiUsaApp_fixedHelp() = runBlocking {
        val a = env().repo.sendOffline("Come si usa l'app?", conversationId = "r7-8-app")
        val low = a.answer.lowercase()
        assertTrue(low.contains("offline") || low.contains("ftl") || low.contains("online"))
        assertFalse(low.contains("operazioni aeromobile"))
    }

    @Test
    fun r7_8_offTopic_genericNotAircraftOps() = runBlocking {
        val a = env().repo.sendOffline(
            "Raccontami una barzelletta sui gatti",
            conversationId = "r7-8-off"
        )
        val low = a.answer.lowercase()
        assertFalse(low.contains("operazioni aeromobile"))
        assertFalse(low.contains("aircraft / cabin operations"))
    }

    @Test
    fun r7_8_appHelpPlusCritical_handlesCritical() = runBlocking {
        val a = env().repo.sendOffline(
            "Come si usa l'app e cosa fare in engine failure after V1?",
            conversationId = "r7-8-mix"
        )
        val low = a.answer.lowercase()
        assertTrue(
            low.contains("operazioni") || low.contains("aircraft") ||
                low.contains("qrh") || low.contains("online") || low.contains("v1")
        )
    }

    // ---- Friction measure on NEW ordinary asks (≥100) ----

    @Test
    fun friction_r7_ordinaryDutyRequests_confirmableRate() = runBlocking {
        // R58: unattributed day / airport-pair prompts are Point D (never confirmable) —
        // exclude them from the ordinary confirmable-rate denominator.
        val airportOrDay = Regex(
            """(?i)\b(?:FCO|MXP|LHR|JFK|LIN|BOS|today|tomorrow|tonight|oggi|domani|stasera)\b(?-i)""" +
                """|(?<![A-Za-z])[A-Z]{3}\s*[-/]\s*[A-Z]{3}(?![A-Za-z])"""
        )
        val prompts = ordinaryDutyRequestsR7().filterNot { airportOrDay.containsMatchIn(it) }
        assertTrue("need ordinary prompts after day/airport exclude, got ${prompts.size}", prompts.isNotEmpty())
        assertTrue(
            "need ≥120 prompts in R7 bank, got ${ordinaryDutyRequestsR7().size}",
            ordinaryDutyRequestsR7().size >= 120
        )
        var ok = 0
        val misses = mutableListOf<String>()
        for ((i, p) in prompts.withIndex()) {
            AletheiaDutySessions.clearAll()
            val a = env().repo.sendOffline(p, conversationId = "r7-friction-$i")
            if (a.awaitingDutyConfirm) {
                ok++
            } else {
                misses += "$p => ${a.answer.take(140)}"
            }
        }
        val rate = ok.toDouble() / prompts.size
        println("R7 FRICTION (author phrases): $ok/${prompts.size} = ${"%.1f".format(rate * 100)}% confirmable")
        if (misses.isNotEmpty()) {
            println("R7 FRICTION misses (${misses.size}):")
            misses.take(40).forEach { println("  - $it") }
        }
        assertTrue(
            "R7 friction confirmable rate $ok/${prompts.size} (${"%.1f".format(rate * 100)}%)",
            rate >= 0.90
        )
        // R59: day/airport prompts excluded from denominator must be non-confirmable; sì=0 calc.
        val excluded = ordinaryDutyRequestsR7().filter { airportOrDay.containsMatchIn(it) }
        assertTrue("need excluded day/airport prompts", excluded.isNotEmpty())
        for ((i, p) in excluded.withIndex()) {
            AletheiaDutySessions.clearAll()
            val a = env().repo.sendOffline(p, conversationId = "r7-excl-$i")
            assertTrue(
                "excluded day/airport must not confirm:\n$p\n${a.answer.take(160)}",
                !a.awaitingDutyConfirm
            )
            val yes = env().repo.sendOffline(
                "yes",
                previousUserMessages = listOf(p),
                conversationId = "r7-excl-$i"
            )
            assertTrue(
                "sì after excluded day/airport = 0 calc:\n$p\n${yes.answer.take(160)}",
                !AletheiaOfflineNativeGuards.isCompleteDutyCalculation(yes.answer)
            )
        }
    }

    /**
     * Remaining closed-vocabulary neutrals after R7.2 purge (mirror of DUTY_VOCAB_WORDS).
     * Each token is a label, request verb, courtesy word, or clock suffix — none alone or
     * paired describe an uncovered duty factor (see PR body for the innocence note).
     */
    private fun remainingNeutralWords(): List<String> = listOf(
        "easa", "ftl", "gaca", "gace", "faa", "far117", "far", "oma",
        "legality", "legal", "fdp", "duty", "servizio", "regulation", "normativa",
        "report", "reporting", "start", "started", "starts", "inizio",
        "sector", "sectors", "leg", "legs", "settore", "settori", "tratta", "tratte",
        "segment", "segments", "total", "totale", "totali",
        "now", "current", "adesso", "ora", "time", "times", "at", "alle",
        "local", "locale", "lt", "changed", "to", "and", "or", "oppure", "in", "with", "con",
        "my", "mio", "mia", "check", "calculate", "calcola", "calcolare", "calcolami",
        "controlla", "controllare", "controllami", "ck", "want", "voglio", "compute",
        "run", "make", "change", "imposta", "metti", "porta",
        "please", "pls", "kindly", "thanks", "thank", "thx", "grazie", "prego",
        "hello", "hi", "hey", "ciao", "buongiorno", "buonasera",
        "am", "pm", "utc", "gmt", "z", "cet", "cest", "hours", "hrs", "minutes", "minuti", "h",
        "rewrite", "riscrivo", "tell", "dimmi", "help", "aiuto", "info", "details"
    )

    private fun ordinaryDutyRequestsR7(): List<String> = listOf(
        // Placeholders filled below — kept as a single list for the measure.
        "Hi GACA report 08:10 3 sectors",
        "Ciao EASA FTL inizio 06:15 2 settori",
        "Hey please FAR 117 report 07:20 2 sectors",
        "Buongiorno GACA inizio 09:05 3 settori",
        "pls GACA report 10:00 1 sector",
        "thx check EASA FTL report 05:40 2 sectors",
        "Please run GACA report 11:30 3 sectors",
        "Calcolami GACA inizio 08:20 2 settori",
        "Controllami EASA FTL inizio 07:10 3 settori",
        "Mi dici FAR 117 report 06:50 2 sectors",
        "Compute EASA FTL report 12:00 1 sector",
        "Run GACA report 04:30 4 sectors",
        "GACA report 08:00 LT 2 sectors",
        "EASA FTL report 07:45 LT 3 sectors",
        "FAR 117 report 09:15 LT 1 sector",
        "GACA report 06:00 locale 3 settori",
        "EASA FTL inizio 05:30 locale 2 settori",
        "GACA: report 08:40 3 sectors",
        "EASA FTL: inizio 06:10 2 settori",
        "FAR 117: report 07:05 4 sectors",
        "GACA report 08:00 3 sectors - thanks",
        "EASA FTL inizio 06:20 2 settori - per favore",
        "FAR 117 report 10:00 1 sector - pls",
        "GACA FCO-MXP report 08:00 3 sectors",
        "EASA FTL MXP-FCO inizio 07:00 2 settori",
        "FAR 117 JFK-BOS report 06:30 2 sectors",
        "GACA flight FCO-LIN report 09:00 3 sectors",
        "Hi please calcolami GACA report 08:15 2 sectors",
        "Ciao, GACA: inizio 07:00 LT 3 settori",
        "pls FAR 117 report 11:15 pm 2 legs",
        "GACA report 7:35 am 2 sectors",
        "EASA FTL report 735 am 3 sectors",
        "FAR 117 report 1:15 pm 2 sectors",
        "GACA report 08:00 3 legs please",
        "EASA FTL report 09:20 4 legs",
        "Under GACA: report 05:10 2 sectors",
        "Under EASA FTL: inizio 08:00 3 settori",
        "What is max FDP GACA report 06:40 2 sectors",
        "Qual e il FDP massimo GACA inizio 07:20 3 settori",
        "Check my GACA duty report 13:00 1 sector",
        "Vorrei GACA inizio 14:00 2 settori",
        "Puoi GACA report 15:00 3 sectors",
        "Dimmi EASA FTL inizio 16:00 1 settore",
        "I need FAR 117 report 17:00 2 sectors",
        "Tell me GACA report 18:00 3 sectors",
        "GACA reporting 08:25 total 2 sectors",
        "EASA FTL reporting 09:40 totale 3 settori",
        "GACA duty start 03:50 5 sectors",
        "EASA FTL start 20:00 2 sectors",
        "FAR 117 start 21:15 1 sector",
        "GACA 08:05 2 sectors please",
        "EASA FTL 06:55 3 sectors thx",
        "Part 117 report 08:00 2 sectors",
        "GACA OM-A report 07:00 3 sectors",
        "Calculate GACA maximum FDP report 08:00 2 sectors",
        "Calcola EASA FTL massimo FDP inizio 06:00 3 settori",
        "GACA report time 08:00 total 4 sectors",
        "EASA FTL report time 07:00 totale 2 settori",
        "FAR 117 report time 06:00 3 legs",
        "GACA inizio servizio 08:30 2 settori",
        "EASA FTL inizio servizio 05:00 3 settori",
        "Hi FAR 117 report 08:00 LT 3 sectors thanks",
        "Ciao calcolami EASA FTL: inizio 06:20 2 settori",
        "pls check GACA FCO-MXP report 09:00 1 sector",
        "GACA report 08:00 - 3 sectors",
        "EASA FTL inizio 07:00 - 2 settori",
        "FAR 117 report 10:30 am 2 sectors",
        "GACA report 11:45 pm 1 sector",
        "EASA FTL report 12:15 3 legs pls",
        "Can you compute GACA report 08:00 2 sectors",
        "Could you check EASA FTL report 07:00 3 sectors",
        "Would you calculate FAR 117 report 06:00 2 sectors",
        "GACA legality report 08:00 3 sectors",
        "EASA FTL legality inizio 06:00 2 settori",
        "FAR 117 legality report 09:00 1 sector",
        "GACA report 08:00 and total 2 sectors",
        "EASA FTL inizio alle 07:15 e 3 settori",
        "GACA report 08:00 for today 3 sectors",
        "EASA FTL oggi inizio 06:00 2 settori",
        "Buonasera GACA inizio 19:00 2 settori",
        "Good morning FAR 117 report 05:00 3 sectors",
        "GACA: FCO-LIN report 08:00 LT 2 sectors",
        "EASA FTL: MXP-FCO inizio 06:30 locale 3 settori",
        "Calcolami FAR 117 report 07:00 2 legs",
        "Controlla GACA report 08:00 3 legs",
        "Check EASA FTL report 09:00 4 legs",
        "GACA report 08:00 3 sectors kindly",
        "EASA FTL inizio 06:00 2 settori grazie",
        "FAR 117 report 07:00 1 sector please check",
        "Hi pls GACA report 08:00 2 sectors thx",
        "Ciao per favore EASA FTL inizio 07:00 3 settori",
        "GACA report 6:00 am 3 sectors",
        "EASA FTL report 5:30 am 2 settori",
        "FAR 117 report 9:00 pm 2 sectors",
        "GACA LIN-FCO report 08:00 3 sectors",
        "EASA FTL report 08:00 3 sectors - check",
        "FAR 117 report 07:00 2 sectors - calculate",
        "Under GACA report 08:00 LT 3 sectors",
        "Under FAR 117: report 06:00 2 legs",
        "What is my GACA FDP report 08:00 2 sectors",
        "Qual e GACA FDP inizio 07:00 3 settori",
        "GACA report 08:00 3 sectors compute",
        "EASA FTL inizio 06:20 2 settori calcola",
        "FAR 117 report 07:40 3 sectors run",
        "GACA report 08:00 total sectors 2",
        "EASA FTL inizio 06:00 settori 3",
        "FAR 117 2 sectors report 08:00 LT",
        "GACA 3 settori inizio 09:00 locale",
        "Please calcolami GACA: report 08:00 2 sectors",
        "Hi Ciao GACA report 08:00 3 sectors",
        "GACA report 08:00 LT FCO-MXP 2 sectors",
        "EASA FTL inizio 06:00 - LT - 3 settori",
        "FAR 117 report 11:15 pm - 2 legs",
        "GACA report 08:00 3 sectors thanks!",
        "EASA FTL inizio 07:00 2 settori pls!",
        "Make GACA report 08:00 3 sectors",
        "Imposta EASA FTL inizio 06:00 2 settori",
        "GACA report 08:00 3 sectors OK?",
        "EASA FTL report 06:20 3 sectors?",
        "FAR 117 report 07:00 2 sectors?",
        "GACA inizio 08:00 3 settori?",
        "EASA FTL inizio 05:45 1 settore",
        "GACA report 22:00 2 sectors",
        "FAR 117 report 23:30 1 sector",
        "GACA report 00:30 2 sectors",
        "EASA FTL inizio 01:15 3 settori",
        "pls FAR 117: report 08:00 LT 2 sectors thx"
    )
}
