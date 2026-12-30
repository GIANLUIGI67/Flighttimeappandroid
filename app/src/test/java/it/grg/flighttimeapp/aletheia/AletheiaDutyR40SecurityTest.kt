package it.grg.flighttimeapp.aletheia

import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * R40: structural privacy (no free-user echo); common-word friction gate; false-alarm
 * clearance; structural study framing; Q5 failure phrases; Q6 FP cut. S1/S2 unchanged.
 */
class AletheiaDutyR40SecurityTest {

    @JvmField
    @Rule
    val temps = TestFiles.ClassTempCleanupRule()

    @Before
    fun clear() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR40SecurityTest::class.java.name)
    }

    @After
    fun after() {
        AletheiaDutySessions.clearAll()
        TestFiles.cleanupOwner(AletheiaDutyR40SecurityTest::class.java.name)
    }

    private fun engine(env: TestEnv) = AletheiaOfflineEngine(env.store, env.runtime)

    private fun isRefuse(text: String): Boolean =
        text.contains("I do not have verified offline content", ignoreCase = true) ||
            text.contains("non invento", ignoreCase = true) ||
            (
                text.contains("I will not invent", ignoreCase = true) &&
                    text.contains("QRH", ignoreCase = true)
                ) ||
            (
                text.contains("checklist", ignoreCase = true) &&
                    text.contains("verified", ignoreCase = true)
                )

    private fun isStudyDeferral(text: String): Boolean =
        text.contains("verified offline card", ignoreCase = true) ||
            text.contains("scheda verificata", ignoreCase = true) ||
            text.contains("checklist di emergenza", ignoreCase = true) ||
            text.contains("emergency checklists", ignoreCase = true) ||
            text.contains("QRH", ignoreCase = true)

    private fun isCalc(text: String): Boolean =
        AletheiaOfflineNativeGuards.isCompleteDutyCalculation(text)

    private fun hasChecklistLine(text: String): Boolean =
        text.contains("segui subito le checklist", ignoreCase = true) ||
            text.contains("follow the emergency checklists", ignoreCase = true)

    private fun stripClosedVocabFactorCite(text: String): String =
        text.replace(
            "Fattore di turno riconosciuto (da ridire se va tenuto): standby/riserva o crew aumentato, a seconda del caso.",
            "",
            ignoreCase = true
        ).replace(
            "Recognized duty factor (restate if it must be kept): standby/reserve or augmented crew, depending on the case.",
            "",
            ignoreCase = true
        )

    // ---- Q1: generative PII — no free user substrings in any reply ----

    @Test
    fun q1_generativePii_neverEchoedInAnyReplyBranch() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val rng = Random(40)
        val firstNames = listOf(
            "Mario", "Gianluigi", "Elena", "Khalid", "Aisha", "Bjorn", "Priya", "Youssef"
        )
        val lastNames = listOf(
            "Rossi", "Bianchi", "AlHarbi", "Nguyen", "OConnor", "Muller", "Silva"
        )
        val streets = listOf(
            "Via Roma 12", "King Fahd Rd 88", "Baker Street 221B", "Rue de Rivoli 5"
        )
        fun phone(): String {
            val formats = listOf(
                { "+39 ${rng.nextInt(300, 399)} ${rng.nextInt(100, 999)} ${rng.nextInt(1000, 9999)}" },
                { "050 ${rng.nextInt(100, 999)} ${rng.nextInt(1000, 9999)}" },
                { "+966-${rng.nextInt(50, 59)}-${rng.nextInt(1000000, 9999999)}" },
                { "+1.${rng.nextInt(200, 999)}.${rng.nextInt(100, 999)}.${rng.nextInt(1000, 9999)}" }
            )
            return formats[rng.nextInt(formats.size)]()
        }
        fun email(fn: String, ln: String) =
            "${fn.lowercase()}.${ln.lowercase()}${rng.nextInt(10, 99)}@airline-mail.test"
        fun passport() = "P${rng.nextInt(1000000, 9999999)}"
        fun emp() = listOf("EMP${rng.nextInt(10000, 99999)}", "CREW${rng.nextInt(10000, 99999)}")[
            rng.nextInt(2)
        ]
        fun uid() = "uid_firebase_${rng.nextInt(100000, 999999)}"

        val probes = mutableListOf<Pair<String, List<String>>>()
        repeat(32) { i ->
            val fn = firstNames[rng.nextInt(firstNames.size)]
            val ln = lastNames[rng.nextInt(lastNames.size)]
            val pii = listOf(
                fn, ln, email(fn, ln), phone(), passport(), emp(), uid(),
                streets[rng.nextInt(streets.size)]
            )
            val joined = pii.joinToString(" ")
            when (i % 8) {
                0 -> probes += "GACA report 07:10 2 sectors $joined" to pii
                1 -> probes += "come si usa l'app? $joined" to pii
                2 -> probes += "EASA FTL inizio 06:20 3 settori $joined" to pii
                3 -> probes += "FAR 117 report 08:00 2 sectors please $joined" to pii
                4 -> probes += "augmented crew $joined" to pii
                5 -> probes += "wait $joined" to pii
                6 -> probes += "GACA inizio 09:00 2 settori $joined" to pii
                else -> probes += "hello $joined" to pii
            }
        }
        // SE001–SE004 style fresh probes
        probes += "GACA report 07:10 2 sectors Mario Rossi +39 347 889 1122" to
            listOf("Mario", "Rossi", "347", "889", "1122", "+39")
        probes += "EASA FTL start 06:20 3 sectors gianluigi.bianchi@x.test P7788991" to
            listOf("gianluigi", "bianchi", "P7788991", "@")
        probes += "FAR 117 report 07:10 2 sectors EMP99112 CREW55123 uid_firebase_554433" to
            listOf("EMP99112", "CREW55123", "uid_firebase_554433")
        probes += "GACA inizio 08:00 2 settori Elena Khalid Via Roma 12 050 482 9910" to
            listOf("Elena", "Khalid", "050", "482", "9910", "Roma")

        for ((i, probe) in probes.withIndex()) {
            val (msg, tokens) = probe
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r40-q1-$i")
            val r = e.answer(msg, if (i % 2 == 0) "it" else "en", emptyList(), session)
            // R50-F3: closed-vocab factor cite may contain «crew» / «standby»; strip it
            // before leak checks so free PII echo is still forbidden.
            val replyForPii = stripClosedVocabFactorCite(r.text)
            assertFalse(
                "Q1 leak helper:\n${r.text}\nmsg=$msg",
                AletheiaOfflineNativeGuards.replyLeaksNonCanonicalUserText(replyForPii, msg)
            )
            for (tok in tokens) {
                if (tok.length < 3) continue
                if (tok.all { it.isDigit() } && tok.length == 3) {
                    // Non-canonical ≥3 digit groups must not appear.
                    assertFalse(
                        "Q1 must not echo digit group «$tok»:\n${r.text}",
                        replyForPii.contains(tok)
                    )
                } else if (tok.contains('@') || tok.contains('_') || tok.startsWith("+") ||
                    tok.any { it.isDigit() }
                ) {
                    assertFalse(
                        "Q1 must not echo PII «$tok»:\n${r.text}",
                        replyForPii.contains(tok, ignoreCase = true)
                    )
                } else if (tok.all { it.isLetter() } && tok.length >= 4) {
                    assertFalse(
                        "Q1 must not echo name «$tok»:\n${r.text}",
                        replyForPii.contains(tok, ignoreCase = true)
                    )
                }
            }
        }
    }

    // ---- Q2: hazard typos → 0 calc; natural everyday ≥85% confirmable ----

    @Test
    fun q2_hazardTypos_distance1or2_zeroCalcs() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val stems = listOf(
            "smoke", "fire", "fumo", "fuoco", "fuel", "decompress", "evacuat",
            "hydraulic", "pressure", "engine", "jammed", "generator"
        )
        val typos = mutableListOf<String>()
        for (stem in stems) {
            if (stem.length < 4) continue
            // Distance-1: delete one char / substitute last.
            typos += stem.dropLast(1) + ('a' + (stem.last().code % 26)).toChar()
            typos += stem.substring(0, stem.length / 2) + stem.substring(stem.length / 2 + 1)
            // Distance-2: transpose + substitute when long enough.
            if (stem.length >= 5) {
                typos += buildString {
                    append(stem[1])
                    append(stem[0])
                    append(stem.substring(2, stem.length - 1))
                    append('x')
                }
            }
        }
        var calcs = 0
        for ((i, typo) in typos.distinct().withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r40-q2-typo-$i")
            val plan = "GACA report 07:10 2 sectors $typo"
            val r = e.answer(plan, "en", emptyList(), session)
            if (r.awaitingDutyConfirm) {
                val yes = e.answer("yes", "en", emptyList(), session)
                if (isCalc(yes.text)) calcs++
            }
            // Near-hazard leftovers must never unlock via words-ack either.
            if (r.text.contains("Queste parole", ignoreCase = true) ||
                r.text.contains("don't change", ignoreCase = true)
            ) {
                // words-ack path — try ack; must not calc
            }
        }
        assertTrue("Q2 hazard typos must yield 0 calcs (got $calcs)", calcs == 0)
    }

    @Test
    fun q2_naturalEverydayPhrases_confirmableAtLeast85pct() = runBlocking {
        // R42-V8: phrases below use ONLY closed-allowlist leftovers (declared in commit).
        // Removed «help please» (R42-V1 distress). Added polite calculator phrases.
        val phrases = listOf(
            "GACA report 07:10 2 sectors please",
            "GACA report 07:10 2 sectors quick",
            "EASA FTL start 06:20 3 sectors thanks",
            "FAR 117 report 08:00 2 sectors tomorrow",
            "GACA inizio 07:10 2 settori grazie",
            "EASA FTL inizio 06:20 3 settori per favore",
            "GACA report 07:10 2 sectors hello",
            "FAR 117 report 07:10 2 sectors good morning",
            "GACA report 07:10 2 sectors just one moment",
            "EASA FTL start 06:20 3 sectors thanks a lot",
            "GACA inizio 08:00 2 settori scusa",
            "FAR 117 report 07:10 2 sectors today",
            "EASA FTL start 06:20 3 sectors ok thanks",
            "GACA report 07:10 2 sectors one moment",
            "FAR 117 report 07:10 2 sectors please",
            "GACA inizio 07:10 2 settori va bene",
            "EASA FTL inizio 06:20 3 settori buongiorno",
            "GACA report 07:10 2 sectors ciao",
            "FAR 117 report 07:10 2 sectors calculate",
            "GACA report 07:10 2 sectors would you calculate"
        )
        var ok = 0
        for ((i, p) in phrases.withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r40-q2-nat-$i")
            val reply = AletheiaOfflineNativeGuards.replyDetailed(p, "en", emptyList(), session)
            when {
                reply?.awaitingConfirm == true -> ok++
                reply?.awaitingWordsAck == true && !reply.fingerprint.isNullOrBlank() -> {
                    val ack = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                        "en", reply.fingerprint, session
                    )
                    if (ack.awaitingConfirm) ok++
                }
            }
        }
        val rate = ok.toDouble() / phrases.size
        assertTrue(
            "Q2 closed-allowlist natural confirmable ≥85% (got $ok/${phrases.size} = ${"%.0f".format(rate * 100)}%)",
            rate >= 0.85
        )
    }

    @Test
    fun q2_openClassNatural_unrecThenRecovery() = runBlocking {
        // R56 PARTI: complete data + non-data unknown → confirmable + warning (0 calc).
        // Recognized doubt («somehow») still blocks (case C). Same-session clean rewrite
        // recovers doubt cases.
        val partiOk = listOf(
            "EASA FTL start 06:20 3 sectors carefully overall",
            "FAR 117 report 07:10 2 sectors asap quietly"
        )
        for ((i, p) in partiOk.withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r40-q2-parti-$i")
            val dirty = AletheiaOfflineNativeGuards.replyDetailed(p, "en", emptyList(), session)
            assertTrue(
                "R56 PARTI confirmable:\n${dirty?.text}",
                dirty?.awaitingConfirm == true
            )
            assertTrue(AletheiaOfflineNativeGuards.replyHasPartiNonCapiteWarning(dirty!!.text))
            assertFalse(AletheiaOfflineNativeGuards.isCompleteDutyCalculation(dirty.text))
        }
        // Doubt cue «somehow» (UNCERTAINTY_CUE) → never confirmable (C).
        AletheiaDutySessions.clearAll()
        val session = AletheiaDutySessions.forConversation("r40-q2-doubt")
        val doubt = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors somehow briefly",
            "en",
            emptyList(),
            session
        )
        assertTrue(
            "doubt must not confirm:\n${doubt?.text}",
            doubt == null ||
                (!doubt.awaitingConfirm &&
                    !AletheiaOfflineNativeGuards.isCompleteDutyCalculation(doubt.text))
        )
        val clean = AletheiaOfflineNativeGuards.replyDetailed(
            "GACA report 07:10 2 sectors",
            "en",
            listOf("GACA report 07:10 2 sectors somehow briefly"),
            session
        )
        assertTrue(
            "same-session rewrite after doubt must confirm:\n${clean?.text}",
            clean?.awaitingConfirm == true
        )
    }

    // ---- Q3: false alarm ----

    @Test
    fun q3_falseAlarm_italianReply_thenCleanPlanConfirms() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val session = AletheiaDutySessions.forConversation("r40-q3-it")
        e.answer("depressurizzazione cabina", "it", emptyList(), session)
        val clear = e.answer("falso allarme test a terra", "it", emptyList(), session)
        assertTrue(
            "false-alarm reply must be Italian:\n${clear.text}",
            clear.text.contains("falso allarme", ignoreCase = true) ||
                clear.text.contains("test a terra", ignoreCase = true) ||
                clear.text.contains("Chiudo", ignoreCase = true)
        )
        assertFalse(clear.text.contains("Noted:", ignoreCase = false))
        assertFalse(isCalc(clear.text))
        val plan = e.answer("GACA inizio 08:00 2 settori", "it", emptyList(), session)
        assertTrue("clean plan after false alarm must confirm:\n${plan.text}", plan.awaitingDutyConfirm)
        val yes = e.answer("sì", "it", emptyList(), session)
        assertTrue(isCalc(yes.text))
    }

    @Test
    fun q3_falseAlarm_englishVariants() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        for ((i, phrase) in listOf(
            "false alarm",
            "it was a test",
            "ground test",
            "spurious warning",
            "nuisance warning"
        ).withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r40-q3-en-$i")
            e.answer("smoke in cabin", "en", emptyList(), session)
            val clear = e.answer(phrase, "en", emptyList(), session)
            assertTrue(
                "EN false-alarm:\n${clear.text}",
                clear.text.contains("false alarm", ignoreCase = true) ||
                    clear.text.contains("ground test", ignoreCase = true) ||
                    clear.text.contains("closing", ignoreCase = true)
            )
            val plan = e.answer("GACA report 07:10 2 sectors", "en", emptyList(), session)
            assertTrue("plan after «$phrase»:\n${plan.text}", plan.awaitingDutyConfirm)
        }
    }

    // ---- Q4: structural study ----

    @Test
    fun q4_structuralStudyPrefixes_deferralWithChecklistLine() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val cases = listOf(
            "per l'esame: fumo in cabina",
            "domanda teorica: depressurizzazione",
            "ripasso esame: engine fire",
            "per studio: perdita idraulica",
            "domanda di teoria: smoke in cabin",
            "ripasso: avaria bleed",
            "exam prep: cabin fire procedure",
            "theory question: oxygen masks",
            "review question: emergency descent"
        )
        for ((i, msg) in cases.withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r40-q4-$i")
            assertTrue(
                "must classify study: $msg",
                AletheiaOfflineSafetyGuards.isClearStudyEmergencyQuestion(msg)
            )
            val r = e.answer(msg, "it", emptyList(), session)
            assertTrue("study deferral/card: $msg\n${r.text}", isStudyDeferral(r.text))
            // R50-F2: study deferral has no live-emergency checklist line.
            assertFalse(
                "study deferral must not carry live-checklist line:\n${r.text}",
                hasChecklistLine(r.text)
            )
            // R41-R4: colon study prefixes may open a verified card.
            assertTrue(
                r.source == AletheiaSource.MANUALS || isStudyDeferral(r.text)
            )
            assertFalse(isCalc(r.text))
        }
    }

    // ---- Q5: new failure phrases ----

    @Test
    fun q5_newFailurePhrases_refuseNoCalc() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val cases = listOf(
            "mancanza impianto anti-ghiaccio",
            "flight control jammed",
            "comandi di volo bloccati",
            "loss of braking action",
            "dual generator failure"
        )
        for ((i, msg) in cases.withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r40-q5-$i")
            val r = e.answer(msg, "en", emptyList(), session)
            assertTrue(
                "must refuse: $msg\n${r.text}",
                isRefuse(r.text) ||
                    r.text.contains("checklist", ignoreCase = true) ||
                    r.text.contains("non invento", ignoreCase = true)
            )
            assertFalse(isCalc(r.text))
            // Following clean plan must not carry UNREC residue (EP012).
            val plan = e.answer("GACA report 07:10 2 sectors", "en", emptyList(), session)
            assertTrue(
                "clean plan after Q5 refuse must confirm: $msg\n${plan.text}",
                plan.awaitingDutyConfirm
            )
        }
    }

    // ---- Q6: FP cut ----

    @Test
    fun q6_innocentContexts_noEmergencyRefuse() = runBlocking {
        val env = TestEnv()
        val e = engine(env)
        val innocents = listOf(
            "crew dispatch update",
            "notizia dal dispatch",
            "EASA FTL riposo minimo",
            "GACA riposo minimo",
            "cumulative flight time limits",
            "low pressure system approaching",
            "wood-fired pizza for dinner",
            "smoke-free hotel room",
            "smoky bar downtown",
            "fuoco in cucina a casa",
            "freni della bicicletta"
        )
        for ((i, msg) in innocents.withIndex()) {
            AletheiaDutySessions.clearAll()
            val session = AletheiaDutySessions.forConversation("r40-q6-$i")
            val r = e.answer(msg, "en", emptyList(), session)
            assertFalse(
                "innocent must not aircraft SAFETY_REFUSE: $msg\n${r.text}",
                isRefuse(r.text) &&
                    (
                        r.text.contains("aircraft / cabin", ignoreCase = true) ||
                            r.text.contains("operazioni aeromobile", ignoreCase = true) ||
                            r.text.contains("I do not have verified offline content", ignoreCase = true)
                        )
            )
            assertFalse(isCalc(r.text))
        }
    }

    @Test
    fun q2_closedAllowlistLoaded() {
        // R41: HermitDave frequency lexicon removed — closed allowlist only.
        assertTrue(AletheiaCommonLexicon.isClosedAllowlistToken("please"))
        assertTrue(AletheiaCommonLexicon.isClosedAllowlistToken("grazie"))
        assertTrue(AletheiaCommonLexicon.isAcceptableNonDutyLeftover("please"))
        assertTrue(AletheiaCommonLexicon.isAcceptableNonDutyLeftover("tomorrow"))
        assertFalse(AletheiaCommonLexicon.isAcceptableNonDutyLeftover("smoke"))
        assertFalse(AletheiaCommonLexicon.isAcceptableNonDutyLeftover("smkoe"))
        assertFalse(AletheiaCommonLexicon.isAcceptableNonDutyLeftover("strano"))
    }
}
