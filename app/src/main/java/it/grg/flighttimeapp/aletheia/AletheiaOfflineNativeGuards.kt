package it.grg.flighttimeapp.aletheia

/**
 * Offline FTL/legality deterministic calculator ported from iOS
 * `AletheiaOfflineNativeGuards.swift` (branch aletheia/offline-base-ios-20261223),
 * with Android-required fixes: 3-digit clocks (`735 am`), light GACA typos (`Gace`),
 * question-language replies, and `another sector` follow-ups after a complete calc.
 *
 * Free-text never shows FDP / end times. A complete plan yields a summary first;
 * [AletheiaDutySession] arms until an explicit confirm of that fingerprint.
 */
object AletheiaOfflineNativeGuards {

    /** Structured duty turn for UI (Confirm / words-ack buttons) and engine plumbing. */
    data class DutyGuardReply(
        val text: String,
        val awaitingConfirm: Boolean = false,
        /** Offer «these words don't change the duty» for this fingerprint (never calculates alone). */
        val awaitingWordsAck: Boolean = false,
        val fingerprint: String? = null
    )

    /**
     * Pure eligibility for the words-ack offer (UI-free, testable).
     * Fields must be complete; the only obstacle is unrecognized words — not a recognized
     * uncovered factor, unassigned digit/time, conflict, or missing data.
     * R38-S1: words-ack that unlocks calc is only for closed courtesy/filler leftovers.
     * R57: any unrecognized part never arms Confirm (PARTI NON CAPITE v2 A) — words-ack
     * unlock remains closed-courtesy only.
     */
    fun isWordsAckEligible(
        fieldsComplete: Boolean,
        hasUnassignedDigitsOrTimes: Boolean,
        hasRecognizedUncoveredFactor: Boolean,
        hasUnrecognizedWords: Boolean
    ): Boolean = fieldsComplete &&
        !hasUnassignedDigitsOrTimes &&
        !hasRecognizedUncoveredFactor &&
        hasUnrecognizedWords

    /**
     * R57 PARTI NON CAPITE v2 (founder 30/12/2026 12:44 Riyadh): fixed body (point B),
     * single choke — never echoes user words. QRH/ECAM is prepended by the sole safety-net
     * site so Point B order is: line, fixed body, clean phrase.
     */
    fun fixedPartiNonCapiteV2Body(lang: String): String =
        if (lang == "it") {
            "Una parte del messaggio non l'ho capita, quindi non calcolo. " +
                "Se i dati sono giusti e non c'è altro da considerare, rimanda solo questa frase:"
        } else {
            "I did not understand part of your message, so I will not calculate. " +
                "If the data are correct and there is nothing else to consider, send only this sentence:"
        }

    fun replyHasPartiNonCapiteV2Body(text: String): Boolean =
        text.contains("non l'ho capita, quindi non calcolo", ignoreCase = true) ||
            text.contains(
                "did not understand part of your message, so I will not calculate",
                ignoreCase = true
            )

    /** @deprecated R56 name — prefer [replyHasPartiNonCapiteV2Body]. */
    fun replyHasPartiNonCapiteWarning(text: String): Boolean =
        replyHasPartiNonCapiteV2Body(text) ||
            text.contains("non l'ho capita e non ne tengo conto", ignoreCase = true) ||
            text.contains(
                "did not understand part of your message and I am not taking it into account",
                ignoreCase = true
            )

    /**
     * Canonical clean phrase from recognized fields only (point C). Never copies user text.
     * Example: «EASA, inizio 08:05, 2 settori».
     */
    fun canonicalCleanDutyPhrase(
        regulation: String?,
        startMinutes: Int?,
        sectors: Int?,
        lang: String
    ): String? {
        val regLabel = when (regulation) {
            "gaca" -> "GACA"
            "easa" -> "EASA"
            "far117" -> "FAR 117"
            else -> null
        }
        if (regLabel == null || startMinutes == null || sectors == null) return null
        val clock = "%02d:%02d".format(startMinutes / 60, startMinutes % 60)
        return if (lang == "it") {
            "$regLabel, inizio $clock, $sectors settori"
        } else {
            "$regLabel, start $clock, $sectors sectors"
        }
    }

    /**
     * Point D: no clean phrase when the unrecognized part may carry duty data, a day,
     * a recognized doubt, an uncovered factor, or hazard-near / distress leftovers —
     * keep current non-calc messages (fixed UNREC / factor / refuse paths).
     */
    fun residueBlocksCleanPhrase(residue: String?): Boolean {
        // Point D only — inspect THIS residue alone (never the whole raw message).
        // Digit / time / day / regulation / duty-turn word / doubt / uncovered factor /
        // distress-help → no clean phrase. Invented leftovers stay on path B + clean.
        if (residue.isNullOrBlank()) return false
        val low = normalizedParameterText(residue)
        if (low.isBlank()) return false
        if (hasBlockingDutyFactorCue(residue)) return true
        if (hasDeclaredUncertainty(low)) return true
        if (hasConditionOrApproximationHedge(low)) return true
        if (hasDeclaredNegation(low)) return true
        if (residueLooksLikePotentialDutyData(residue)) return true
        if (residueHasSpacedFactorObfuscation(low)) return true
        if (DISTRESS_HELP_RESIDUE_CUE.containsMatchIn(low)) return true
        return false
    }

    /**
     * R57 PARTI v2 single reply builder (points B–D). Callers must close the turn (G)
     * before returning. Never confirmable; never calculates.
     */
    fun buildPartiNonCapiteV2Reply(
        lang: String,
        regulation: String?,
        startMinutes: Int?,
        sectors: Int?,
        residue: String?
    ): String {
        val body = fixedPartiNonCapiteV2Body(lang)
        if (residueBlocksCleanPhrase(residue)) {
            // Point D: no clean phrase — ask to rewrite via existing UNREC cite path.
            return fixedUnrecognizedWordsReply(
                lang,
                unrecognizedTokensOutsideDutyAndCourtesy(residue),
                structuredDutyFieldsCite(
                    buildString {
                        when (regulation) {
                            "gaca" -> append("GACA ")
                            "easa" -> append("EASA FTL ")
                            "far117" -> append("FAR 117 ")
                        }
                        if (startMinutes != null) {
                            append("report %02d:%02d ".format(startMinutes / 60, startMinutes % 60))
                        }
                        if (sectors != null) append("$sectors sectors")
                    }.trim(),
                    lang
                )
            )
        }
        val clean = canonicalCleanDutyPhrase(regulation, startMinutes, sectors, lang)
        return if (clean != null) {
            body + "\n" + clean
        } else {
            // Incomplete recognized fields — rewrite ask, still no calc.
            fixedUnrecognizedWordsReply(lang, emptyList(), null)
        }
    }

    /**
     * Unrecognized leftover that may be duty data (digit / time / day / regulation /
     * duty-turn word) — point D / never a silent calc.
     */
    fun residueLooksLikePotentialDutyData(residue: String): Boolean {
        val low = normalizedParameterText(residue)
        if (low.isBlank()) return false
        // R59: same day / duty-turn / regulation definitions as recognition (Point D).
        if (DAY_OR_DATE_WORD.containsMatchIn(low)) return true
        if (REGULATION_OR_AUTHORITY_CUE.containsMatchIn(low)) return true
        if (DUTY_TURN_VOCAB_CUE.containsMatchIn(low)) return true
        if (hasCiteWorthyDigitOrDayResidue(residue)) return true
        if (Regex("""\d""").containsMatchIn(low)) return true
        // Unknown airport / route pair tokens are potential data (hyphen or spaced after strip).
        if (AIRPORT_PAIR_CUE.containsMatchIn(low)) return true
        if (Regex("""\b[a-z]{3}\s*[-/]\s*[a-z]{3}\b""", RegexOption.IGNORE_CASE)
                .containsMatchIn(low)
        ) {
            return true
        }
        if (Regex("""\b[a-z]{3}\s+[a-z]{3}\b""", RegexOption.IGNORE_CASE).containsMatchIn(low)) {
            return true
        }
        return false
    }

    /**
     * R59: recognized schemes + authority-shaped acronyms (even unrecognized) count as
     * regulation for Point D — never offer a clean phrase over them.
     */
    private val REGULATION_OR_AUTHORITY_CUE = Regex(
        """\b(?:""" +
            """gaca|gace|easa|far\s*117|far117|part\s*117|ftl|fdp|faa|caa|jar|casa|dgca|""" +
            """icao|tc|caac|anac|enca|bcaa|saca|ncaa|oma|om-?a|""" +
            """eu\s*ftl""" +
            """)\b""",
        RegexOption.IGNORE_CASE
    )

    /** R7.5: «s p l i t» / «s t a n d b y» compacted → uncovered factor (never PARTI). */
    private fun residueHasSpacedFactorObfuscation(low: String): Boolean {
        val runs = Regex(
            """(?:(?<=^)|(?<=\s))(?:[a-z](?:\s+[a-z]){2,})(?=\s|$)""",
            RegexOption.IGNORE_CASE
        ).findAll(low)
        for (m in runs) {
            val joined = m.value.replace(Regex("""\s+"""), "").lowercase()
            if (joined.length < 3) continue
            // Direct factor lexicon only — do not re-enter hasBlockingDutyFactorCue.
            if (dutyFactorProseMatches(joined).isNotEmpty() ||
                detectUncoveredFactor(joined) != null ||
                dutyFactorProseMatches("$joined duty").isNotEmpty() ||
                detectUncoveredFactor("$joined duty") != null ||
                dutyFactorProseMatches("$joined rest").isNotEmpty() ||
                detectUncoveredFactor("$joined rest") != null
            ) {
                return true
            }
        }
        return false
    }

    private val DISTRESS_HELP_RESIDUE_CUE = Regex(
        """\b(?:help|aiuto|aiutami|aiutaci|aiutateci)\b""",
        RegexOption.IGNORE_CASE
    )

    /**
     * R38-S1: tokens that are neither duty-parser residue nor closed courtesy/filler.
     * Any such token blocks words-ack unlock and Confirm/calc.
     *
     * Recognized duty-factor prose / abbrevs count as duty terms (S1-a): they have their
     * own block-until-rewrite path and must not be mistaken for open-class inventeds.
     */
    fun unrecognizedTokensOutsideDutyAndCourtesy(text: String?): List<String> {
        if (text.isNullOrBlank()) return emptyList()
        val dutyScoped = stripRecognizedDutyFactorLexicon(text)
        val residue = unparsedResidue(dutyScoped) ?: return emptyList()
        return residue.split(Regex("""\s+"""))
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .filterNot { isClosedCourtesyFillerToken(it) }
            // Ambiguous factor abbrevs never count as “everyday” leftovers (R11/R41).
            .filterNot { it in AMBIGUOUS_FACTOR_ABBREV_TOKENS }
            .distinct()
    }

    /**
     * R45-Z1 / R10: opaque invented tokens (letter+digit, e.g. zxq9339wy) that must survive
     * a complete non-duty close as pending — never everyday aviation leftovers («traverso»).
     */
    fun opaqueInventedOpenClassTokens(text: String?): List<String> =
        unrecognizedTokensOutsideDutyAndCourtesy(text).filter { tok ->
            // R47-B2: aircraft types / FL levels (A320, FL350) are not inventeds.
            if (IDENTIFIER_SHAPE.matches(tok)) return@filter false
            if (Regex("""(?i)^fl\d{2,3}$""").matches(tok)) return@filter false
            tok.length >= 6 && tok.any { it.isDigit() } && tok.any { it.isLetter() }
        }

    /**
     * R53-S2 / R54-v2: invented / gibberish unknowns for first-turn UNREC.
     * Letter+digit opaques always count. Letter-only tokens need strong nonsense signals
     * and must never include exact SYSTEM stems or everyday APP/aviation vocabulary.
     * R54-v2: near-miss typos of closed SYSTEM/hazard/standalone stems (Damerau≤1, not
     * exact) also count — they must UNREC + line, never match as the real stem.
     */
    fun inventedUnknownTokens(text: String?): List<String> {
        val open = unrecognizedTokensOutsideDutyAndCourtesy(text)
        if (open.isEmpty()) return emptyList()
        val opaque = opaqueInventedOpenClassTokens(text).toSet()
        // R55: on theory/definition asks, slightly lower the gibberish bar so unknown
        // terms UNREC+line instead of needs-network/scheda — never everyday APP/aviation.
        val theoryAsk = !text.isNullOrBlank() && looksLikeTheoryOrDefinitionAsk(text)
        return open.filter { tok ->
            if (tok in opaque) return@filter true
            if (IDENTIFIER_SHAPE.matches(tok)) return@filter false
            if (Regex("""(?i)^fl\d{2,3}$""").matches(tok)) return@filter false
            // R54-v2: flpa / medicla / smokx → UNREC (never SYSTEM/emergency match).
            if (AletheiaOfflineSafetyGuards.tokenIsNearMissClosedStemTypo(tok)) return@filter true
            if (!tok.all { it.isLetter() }) return@filter false
            if (tok in EVERYDAY_NON_INVENTED_LEFTOVER) return@filter false
            if (INVENTED_MORPHOLOGY_SUFFIX.containsMatchIn(tok)) return@filter false
            if (AVIATION_OR_APP_STEM_PREFIX.containsMatchIn(tok)) return@filter false
            if (AletheiaOfflineSafetyGuards.tokenLooksLikeClosedSystemStem(tok)) return@filter false
            val letters = tok.lowercase()
            val vowels = letters.count { it in "aeiouàèéìòù" }
            val consonants = letters.length - vowels
            val ratio = if (vowels == 0) 99.0 else consonants.toDouble() / vowels.toDouble()
            val tripleCons = Regex("""[bcdfghjklmnpqrstvwxyz]{3}""").containsMatchIn(letters)
            val rareCluster = Regex("""[qxzwj]{2}""").containsMatchIn(letters)
            val rareAndLong = letters.any { it in "qxzwj" } && tok.length >= 8 && ratio >= 1.5
            // R51: short gibberish with multiple rare letters (xyzzy) even under minLen 7.
            val rareShort = letters.count { it in "qxzwj" } >= 2 && tok.length >= 5 && ratio >= 1.2
            if (rareShort) return@filter true
            val minLen = if (theoryAsk) 6 else 7
            if (tok.length < minLen) return@filter false
            // Strong gibberish (xyzzyqux / floozbar / blorptak / mnoplarf / vuxnidra).
            // Theory: also odd 6+ letter leftovers with high consonant ratio (not morphology).
            val theoryOdd = theoryAsk && ratio >= 1.4 && vowels <= 3
            tripleCons || rareCluster || rareAndLong ||
                (vowels <= 2 && tok.length >= minLen && ratio >= 1.5) ||
                theoryOdd
        }.distinct()
    }

    private val INVENTED_MORPHOLOGY_SUFFIX = Regex(
        """(?:zione|zioni|mente|mento|menti|aggio|atore|atrice|ing|tion|tions|ness|ment|""" +
            """ments|able|ible|ally|ence|ances|ancy|ency|ship|ure|ous|ive|ize|ise|ore|ori|""" +
            """are|ere|ire|ato|ata|uti|uto|ita|ina|ica|ico|one|oni|ari|als|ted|sion)$""",
        RegexOption.IGNORE_CASE
    )

    private val AVIATION_OR_APP_STEM_PREFIX = Regex(
        """^(?:compress|emerg|proced|altimetr|stallo|gest|aspir|conting|descent|review|""" +
            """total|thrust|takeoff|engine|flap|slat|fuel|hydr|electr|pressur|cabin|""" +
            """smoke|fire|gear|brake|offline|setting|import|model|restaur|hotel|""" +
            """weather|capital|photo|bible|position|reperib|standby|augment|""" +
            """reinforc|equipagg|piloti|quota|studi|teor|domand|manual|scheda|""" +
            """limit|veloc|vento|cross|goaround|abort|decol|memory|item)""",
        RegexOption.IGNORE_CASE
    )

    private val EVERYDAY_NON_INVENTED_LEFTOVER = setOf(
        "offline", "settings", "setting", "import", "model", "models", "restaurant",
        "traverso", "procedure", "procedures", "procedura", "operating", "altitude",
        "maximum", "backup", "credits", "credit", "daily", "limit", "limits",
        "helpdesk", "hotel", "weather", "photosynthesis", "capital", "france", "pasta",
        "recipe", "joke", "jokes", "film", "movie", "movies", "barzelletta", "modo",
        "funziona", "work", "works", "find", "where", "importare", "modello",
        "impostazioni", "rejected", "takeoff", "goaround", "around", "abortito",
        "decollo", "vento", "crosswind", "vref", "flap", "flaps", "engine", "failure",
        "after", "study", "studio", "teoria", "theory", "domanda", "question",
        "manuals", "manuale", "manuali", "scheda", "card", "cards", "missed",
        "approach", "memory", "items", "item", "contingency", "fuel", "limitations",
        "limitation", "limite", "velocita", "velocità", "when", "quando", "cosa",
        "puoi", "fare", "how", "does", "mode", "can", "totals", "total", "review",
        "emergency", "descent", "thrust", "stallo", "gestire", "compressore",
        "aspirazione", "altimetrica", "positioning", "bible", "reperibile", "recommend",
        "explain", "distance", "inoltre", "stabilizer", "stabiliser", "carburante",
        "handle", "runaway", "contaminated", "runway", "landing", "long", "after",
        "crew", "rest", "duty", "hours", "hour", "see", "where"
    )

    /**
     * R45-Z1 / R12: digit- or day-bearing fragments that are not a complete duty plan —
     * must stay citable after study/OTHER close (never silent-calc).
     */
    fun hasCiteWorthyDigitOrDayResidue(message: String): Boolean {
        val low = normalizedParameterText(message)
        if (DAY_OR_DATE_WORD.containsMatchIn(low)) return true
        // Clocks always cite-worthy (R46-A1: «inizio alle 05:15» without sectors).
        if (Regex("""\b\d{1,2}[:.]\d{2}\b""").containsMatchIn(low)) return true
        // R46-A1: aircraft / V-speed labels (A320, V1, VR, FL350) alone are not duty residue.
        val strippedIds = Regex(
            """\b(?:v[1r]?|v2|vr|vref|vlo|vmo|mmo|fl\d{2,3}|[a-z]{1,3}\d{1,4}[a-z]?)\b""",
            RegexOption.IGNORE_CASE
        ).replace(low, " ")
        if (!Regex("""\d""").containsMatchIn(strippedIds)) return false
        val hasSector = Regex(
            """\b(?:sectors?|legs?|settor[ei]|tratt[ae]|flights?|voli)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(strippedIds)
        if (hasSector) {
            val consume = consumeDutyMessage(message)
            val complete =
                consume.parsed.regulation != null &&
                    consume.parsed.startMinutes != null &&
                    consume.parsed.sectors != null
            return !complete
        }
        // Duty-field-linked quantities (report/inizio/sectors…) without a full plan.
        return hasDutyFieldLinkedQuantity(strippedIds) ||
            parseDutyInput(strippedIds).unassignedQuantities.any { q ->
                !IDENTIFIER_SHAPE.matches(q.trim())
            }
    }

    /**
     * R53-S2: scheda / studio / definition / rest-card asks. After these replies the
     * next clean plan must start without parked WOCL/EASA/minimum-rest residue.
     * Real duty plans with clock+sectors are never classified as card asks.
     * R10: uncovered factor + unrelated OTHER («third pilot, capital of France?») is
     * NOT a scheda — factor must stay parked.
     */
    fun isStudyOrCardTopicAsk(message: String): Boolean {
        if (message.isBlank()) return false
        if (messageHasDutyClockOrSectors(message) &&
            hasFtlSchemeOrDutyFields(normalizedParameterText(message)) &&
            !isDefinitionOnlyRegulationAsk(normalizedParameterText(message))
        ) {
            // Complete-shaped duty data is a plan, not a scheda.
            return false
        }
        val low = normalizedParameterText(message)
        val factor = hasBlockingDutyFactorCue(message)
        // R55: scheda/studio/teoria about rest/WOCL/augmented is the card subject —
        // bare «riposo»/«rest» in DUTY_FACTOR_PROSE must not veto study classification
        // (otherwise the next clean plan parks «fattore non coperto»).
        val factorAsSubject = isUncoveredFactorDefinitionSubject(low) ||
            isCardOrStudyFramingOfFactorTopic(low)
        // R10: uncovered factor + unrelated OTHER/GK → keep factor (never scheda wipe).
        if (factor && !factorAsSubject) return false
        if (isDefinitionOnlyRegulationAsk(low)) return true
        if (AletheiaOfflineSafetyGuards.isClearStudyEmergencyQuestion(message)) return true
        // R54: do NOT treat bare «come si / how does / what» as scheda — that hijacked
        // app-use («come si usa l'app?») and silent-dropped duty clocks. Theory+unknown
        // UNREC is handled via inventedUnknownTokens / unrecIfOpenClass instead.
        val cardTopic = Regex(
            """\b(?:""" +
                """wocl|window\s+of\s+circadian|minimum\s+rest|riposo(?:\s+minim\w*)?|""" +
                """28\s+(?:giorni|days)|crediti|manual[ei]?|scheda|""" +
                """augmented\s+crew|reinforced\s+crew|equipaggio\s+aumentat\w*""" +
                """)\b""",
            RegexOption.IGNORE_CASE
        )
        val askShape = Regex(
            """\b(?:""" +
                """what|what'?s|whats|cosa|cos'?e|che\s+cos'?e|how\s+many|quanti|quanto|""" +
                """explain|spiega|defin|mean|significa|tell\s+me\s+about|parlami|""" +
                """come\s+funziona|ripasso|teoria|theory|studio|study|""" +
                // R55: «scheda sul …» / «secondo GACA» card framing without «what is».
                """scheda|secondo""" +
                """)\b""",
            RegexOption.IGNORE_CASE
        )
        if (cardTopic.containsMatchIn(low) && askShape.containsMatchIn(low)) return true
        // Bare rest / 28-day / WOCL topic without a duty clock — treat as card residue.
        if (Regex(
                """\b(?:minimum\s+rest|riposo\s+minim\w*|28\s+(?:giorni|days)|wocl)\b""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(low) &&
            !messageHasDutyClockOrSectors(message)
        ) {
            return true
        }
        return false
    }

    /**
     * R56-G: factor cue with no duty anchors and no unrelated OTHER leftover — closed
     * topic (scheda/studio/neutra), not an open-plan park. R10 «reperibile, capital…»
     * keeps because OTHER tokens remain after stripping factor + study/card framing.
     */
    /**
     * R56-G: scheda/studio/definition whose subject is an uncovered factor (no duty clock).
     * Bare factor statements on an open plan («equipaggio rinforzato», «we are augmented»)
     * are NOT closed asks — they must stay pending (R7/R8).
     */
    fun isFactorTopicOnlyClosedAsk(message: String): Boolean {
        if (message.isBlank()) return false
        if (!hasBlockingDutyFactorCue(message)) return false
        if (messageHasDutyClockOrSectors(message)) return false
        val low = normalizedParameterText(message)
        // Require closed-ask framing; bare factor alone is an open-plan park.
        if (!isUncoveredFactorDefinitionSubject(low) &&
            !isCardOrStudyFramingOfFactorTopic(low) &&
            !isStudyOrCardTopicAsk(message)
        ) {
            return false
        }
        var s = stripRecognizedDutyFactorLexicon(message)
        // Strip study/card framing structure (not a courtesy phrase list).
        s = Regex(
            """\b(?:""" +
                """scheda|studio|teoria|ripasso|theory|study|card|defin(?:e|isci|izione)?|""" +
                """spiega|explain|secondo|what|how|why|cos['']?(?:è|e)|che\s+cos|come|""" +
                """tell(?:\s+me)?|parlami|about|sul|sulla|dei|degli|delle|del|della|di|""" +
                """the|a|an|of|on|for|per|il|la|lo|i|gli|le|un|una|is|are|mean|significa""" +
                """)\b""",
            RegexOption.IGNORE_CASE
        ).replace(s, " ")
        s = Regex("""[\s,;:!?./\\+\-_'\"()]+""").replace(s, " ").trim()
        val rest = unrecognizedTokensOutsideDutyAndCourtesy(s)
        return rest.isEmpty()
    }

    /**
     * R55: card/study framing whose **subject** is an uncovered-factor family (rest / WOCL /
     * augmented…). Forward proximity only — «reperibile, what is the capital of France?»
     * must NOT match (R10 factor keep). «tell me about minimum rest» / «scheda sul riposo»
     * must match so the next clean plan is not blocked.
     */
    private fun isCardOrStudyFramingOfFactorTopic(low: String): Boolean {
        val forward = Regex(
            """\b(?:""" +
                """scheda|studio|teoria|ripasso|theory|study|card|defin|spiega|explain|secondo|""" +
                """what|cos'?e|che\s+cos'?e|come\s+funziona|tell\s+me\s+about|parlami""" +
                """)\b.{0,48}\b(?:""" +
                """wocl|window\s+of\s+circadian|minimum\s+rest|riposo(?:\s+minim\w*)?|""" +
                """augment\w*|reinforc\w*|equipaggio\s+aumentat\w*|""" +
                """standby|stand\s*-?\s*by|reperib\w*""" +
                """)\b""",
            RegexOption.IGNORE_CASE
        )
        val schedaRest = Regex(
            """\b(?:scheda|studio|teoria|ripasso|theory|study|card)\b.{0,48}\b(?:""" +
                """riposo|rest|minimum\s+rest""" +
                """)\b""",
            RegexOption.IGNORE_CASE
        )
        return forward.containsMatchIn(low) || schedaRest.containsMatchIn(low)
    }

    /**
     * R54: theory / definition / study ask shape — unknown leftovers must UNREC
     * (never open a manuals card or calculate).
     */
    fun looksLikeTheoryOrDefinitionAsk(message: String): Boolean {
        val low = normalizedParameterText(message)
        if (low.isBlank()) return false
        return Regex(
            """\b(?:""" +
                """what|what'?s|whats|cosa|cos'?e|che\s+cos'?e|explain|spiega|defin|""" +
                """mean|significa|tell\s+me\s+about|parlami|come\s+funziona|""" +
                """ripasso|teoria|theory|studio|studiare|study|how\s+does|come\s+si""" +
                """)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(low)
    }

    /** True when the ask is specifically about the uncovered factor (WOCL / augmented / …). */
    private fun isUncoveredFactorDefinitionSubject(low: String): Boolean =
        Regex(
            """\b(?:""" +
                """what|what'?s|cos'?e|che\s+cos'?e|explain|spiega|mean|significa|defin|""" +
                """tell\s+me\s+about|parlami|come\s+funziona""" +
                """)\b.{0,48}\b(?:""" +
                """wocl|window\s+of\s+circadian|back\s+of\s+the\s+clock|minimum\s+rest|""" +
                """riposo\s+minim\w*|augment\w*|reinforc\w*|equipaggio\s+aumentat\w*|""" +
                """standby|stand\s*-?\s*by|reperib\w*|riserva|third\s+pilot|terzo\s+pilota""" +
                """)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(low) ||
            Regex(
                """\b(?:wocl|minimum\s+rest|riposo\s+minim\w*|augment\w*|reinforc\w*)\b.{0,24}\b(?:""" +
                    """what|mean|significa|cos'?e|defin""" +
                    """)\b""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(low)

    /**
     * R48-C2: APP_USE / scheda complete replies keep pending ONLY for real duty anchors —
     * a clock, a sector count, or a regulation name tied to a turn — not aircraft labels,
     * day words in «crediti giornalieri», or bare «ftl» calculator-help phrasing.
     */
    fun hasDutyPlanAnchorsForAppOrCardClose(message: String): Boolean {
        if (message.isBlank()) return false
        // R53-S2: study/card topics never count as duty anchors (WOCL/EASA scheda).
        if (isStudyOrCardTopicAsk(message)) return false
        val low = normalizedParameterText(message)
        if (Regex("""\b\d{1,2}[:.]\d{2}\b""").containsMatchIn(low)) return true
        if (Regex(
                """\b(?:gaca|gace|easa|far\s*117|far117|part\s*117)\b""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(low)
        ) {
            return true
        }
        // Sector count with explicit sector/leg vocabulary (not alone «2» in A320/FL350).
        if (Regex(
                """\b\d{1,2}\s+(?:sectors?|legs?|settor[ei]|tratt[ae]|flights?|voli)\b""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(low) ||
            Regex(
                """\b(?:sectors?|legs?|settor[ei]|tratt[ae])\s+\d{1,2}\b""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(low)
        ) {
            return true
        }
        // R47-B1 / R48-C2: weekday / day residue on an answered scheda must stay citable.
        if (DAY_OR_DATE_WORD.containsMatchIn(low) &&
            Regex(
                """\b(?:report|inizio|start|presentazione|duty|servizio|ftl|fdp)\b""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(low)
        ) {
            return true
        }
        if (Regex(
                """\b(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday|""" +
                    """luned[iì]|marted[iì]|mercoled[iì]|gioved[iì]|venerd[iì]|sabato|domenica)\b""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(low)
        ) {
            return true
        }
        return false
    }

    /**
     * R46-A1 (inverted close rule): a answered non-duty message may fully close ONLY when it
     * carries no clock/digit duty residue, day word, regulation name, duty-turn vocabulary,
     * or recognized factor. When in doubt → remain pending and cite (never silent-drop).
     * Aircraft labels (A320, V1) alone do not keep the message open.
     */
    fun messageMustRemainPendingAfterNonDutyReply(message: String): Boolean {
        if (message.isBlank()) return false
        if (hasBlockingDutyFactorCue(message)) return true
        val low = normalizedParameterText(message)
        if (DAY_OR_DATE_WORD.containsMatchIn(low)) return true
        if (Regex(
                """\b(?:gaca|gace|easa|far\s*117|far117|part\s*117|ftl|fdp)\b""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(low)
        ) {
            return true
        }
        if (DUTY_TURN_VOCAB_CUE.containsMatchIn(low)) return true
        if (hasCiteWorthyDigitOrDayResidue(message)) return true
        if (opaqueInventedOpenClassTokens(message).isNotEmpty()) return true
        if (AMBIGUOUS_FACTOR_ABBREV_CUE.containsMatchIn(low) &&
            (hasFtlSchemeOrDutyFields(low) || DUTY_INTENT.containsMatchIn(low) ||
                isAloneAmbiguousFactorAbbrevs(low))
        ) {
            return true
        }
        return false
    }

    /**
     * R59: source list for duty-turn / flight-phase vocab (recognition + Point D + property tests).
     * Unattributed occurrences → never clean phrase / never confirmable.
     */
    val DUTY_TURN_PHASE_VOCAB_WORDS: List<String> = listOf(
        "inizio", "report", "reporting", "presentazione", "presentation", "presentaz", "riporto",
        "rpt", "start", "started", "starts", "starting", "sector", "sectors", "leg", "legs",
        "settore", "settori", "tratta", "tratte", "segment", "segments", "flight", "flights",
        "voli", "duty", "servizio", "fdp", "ftl", "turno", "turni", "shift", "shifts",
        "finish", "end", "ending", "ends", "landing", "arrival", "arrivo", "fine", "termine",
        "takeoff", "taxi", "cruise", "descent", "approach", "preflight",
        "atterraggio", "decollo", "rullaggio", "crociera", "avvicinamento"
    )

    /** R59: day / moment words — same source for recognition, Point D, and property tests. */
    val DAY_OR_DATE_VOCAB_WORDS: List<String> = listOf(
        "tomorrow", "domani", "yesterday", "ieri", "today", "oggi", "tonight", "stasera",
        "morning", "evening", "afternoon", "night", "mattina", "pomeriggio", "sera", "notte",
        "serale", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
        "lunedì", "martedì", "mercoledì", "giovedì", "venerdì", "sabato", "domenica"
    )

    private val DUTY_TURN_VOCAB_CUE = Regex(
        """\b(?:""" +
            """inizio|report(?:ing)?|presentazione|presentation|presentaz|riporto|rpt|""" +
            """start(?:ed|s|ing)?|sectors?|legs?|settor[ei]|tratt[ae]|segments?|""" +
            """flights?|voli|duty|servizio|fdp|ftl|turno|turni|shift|shifts|""" +
            """(?:planned\s+)?(?:finish|end(?:ing|s)?)|landing|arrival|arrivo|fine|termine|""" +
            """acro|check[\s-]?in|reporting\s+time|ora\s+di\s+inizio|ora\s+di\s+presentazione|""" +
            """takeoff|take[\s-]?off|taxi|cruise|descent|approach|preflight|""" +
            """atterraggio|decollo|rullaggio|crociera|avvicinamento""" +
            """)\b""",
        RegexOption.IGNORE_CASE
    )

    private val AMBIGUOUS_FACTOR_ABBREV_TOKENS = setOf("dh", "res", "rst", "wcl")

    /**
     * R38-S1 / R41: leftover is only the closed hand-curated allowlist (no third-party
     * frequency lexicon). Any other token blocks words-ack unlock and Confirm/calc.
     */
    fun leftoverIsOnlyClosedCourtesy(text: String?): Boolean {
        if (text.isNullOrBlank()) return true
        val dutyScoped = stripRecognizedDutyFactorLexicon(text)
        val residue = unparsedResidue(dutyScoped) ?: return true
        val toks = residue.split(Regex("""\s+""")).map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        return toks.isNotEmpty() && toks.all {
            it !in AMBIGUOUS_FACTOR_ABBREV_TOKENS && isClosedCourtesyFillerToken(it)
        }
    }

    /** Strip recognized uncovered-factor lexicon before the open-class leftover check. */
    private fun stripRecognizedDutyFactorLexicon(text: String): String {
        var s = text
        // Longer multi-word uncovered cues first (e.g. «non sono acclimatato») so stems
        // in DUTY_FACTOR_PROSE do not leave orphan open-class tokens like «non».
        s = UNCOVERED_FACTOR_CUE.replace(s, " ")
        s = DUTY_FACTOR_PROSE.replace(s, " ")
        s = FACTOR_ABBREV_CUE.replace(s, " ")
        s = AMBIGUOUS_FACTOR_ABBREV_CUE.replace(s, " ")
        return s
    }

    /**
     * R39-P6 / R49-E1: S1 closed-vocab wipe via [AletheiaDutyCloseGate] only.
     * Restores a recognized uncovered factor so a clean factor message is never dropped.
     */
    private fun clearDutyPreservingRecognizedFactor(session: AletheiaDutySession) {
        AletheiaDutyCloseGate.apply(
            session = session,
            trimmed = "",
            mode = AletheiaDutyCloseGate.Mode.UNREC_PRESERVE_FACTOR
        )
    }

    /**
     * R43-W3 / R49-E1: UNREC_FIXED via [AletheiaDutyCloseGate] only — never call
     * [AletheiaDutySession.clearDutyData] from NativeGuards directly.
     */
    private fun clearDutyOnUnrecognizedFixed(
        session: AletheiaDutySession,
        trimmed: String = ""
    ) {
        AletheiaDutyCloseGate.apply(
            session = session,
            trimmed = trimmed,
            mode = AletheiaDutyCloseGate.Mode.UNREC_FIXED
        )
    }

    /** R49-E1: true when [raw] carries a duty clock and/or sector count. */
    fun messageHasDutyClockOrSectors(raw: String): Boolean {
        if (raw.isBlank()) return false
        val pl = normalizedParameterText(raw)
        val hasClock = Regex("""\b\d{1,2}[:.]\d{2}\b""").containsMatchIn(pl)
        val hasSectors = Regex(
            """\b(?:\d{1,2}\s*(?:sectors?|legs?|settor[ei]|tratt[ae]|flights?|voli)|""" +
                """(?:sectors?|legs?|settor[ei]|tratt[ae])\s*\d{1,2})\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(pl)
        return hasClock || hasSectors
    }

    /**
     * R49-E1/E7: structured duty field cite from parsed values only (no free-text echo).
     * Returns null when no regulation/clock/sectors were recognized.
     */
    fun structuredDutyFieldsCite(raw: String, lang: String): String? {
        if (raw.isBlank()) return null
        val lc = consumeDutyMessage(raw)
        val regLabel = when (lc.parsed.regulation) {
            "gaca" -> "GACA"
            "easa" -> "EASA FTL"
            "far117" -> "FAR 117"
            else -> null
        }
        val start = lc.parsed.startMinutes
        val sectors = lc.parsed.sectors
        if (regLabel == null && start == null && sectors == null) return null
        val startText = start?.let { "%02d:%02d".format(it / 60, it % 60) }
        return if (lang == "it") {
            buildString {
                append("Dati riconosciuti in questo messaggio (da ridire per intero): ")
                val parts = mutableListOf<String>()
                if (regLabel != null) parts += regLabel
                if (startText != null) parts += "inizio $startText"
                if (sectors != null) parts += "$sectors settori"
                append(parts.joinToString(", "))
                append('.')
            }
        } else {
            buildString {
                append("Data recognized in this message (must be restated in full): ")
                val parts = mutableListOf<String>()
                if (regLabel != null) parts += regLabel
                if (startText != null) parts += "start $startText"
                if (sectors != null) parts += "$sectors sectors"
                append(parts.joinToString(", "))
                append('.')
            }
        }
    }

    /** True when [raw] alone names regulation + clock + sectors (plan shape, hedges allowed). */
    fun lastRawIsSurfaceCompleteDutyPlan(raw: String): Boolean {
        if (raw.isBlank()) return false
        // Recognized regulation + start + sectors — unknown scheme labels (bare FAA) are not
        // surface-complete and must ask for a covered regulation without PARTI wipe.
        val lc = consumeDutyMessage(raw)
        return lc.parsed.regulation != null &&
            lc.parsed.startMinutes != null &&
            lc.parsed.sectors != null
    }

    fun fixedUnrecognizedWordsReply(
        lang: String,
        tokens: List<String>,
        dutyCite: String? = null,
        factorCite: String? = null
    ): String {
        // R40-Q1 / R42-V7: never list free user tokens — fixed phrase + one-line rewrite tip.
        @Suppress("UNUSED_PARAMETER")
        val ignored = tokens
        val base = if (lang == "it") {
            "Ho trovato alcune parole non riconosciute. " +
                "Per il calcolo riscrivi solo i dati del turno " +
                "(esempio: GACA, inizio 08:00, 3 settori)."
        } else {
            "I found some unrecognized words. " +
                "For the calculation rewrite only the duty data " +
                "(example: GACA, start 08:00, 3 sectors)."
        }
        // R49-E1/E7 / R50-F3: cite structured fields / closed-vocab factor only (no free-text echo).
        return buildString {
            append(base)
            if (!dutyCite.isNullOrBlank()) {
                append("\n\n")
                append(dutyCite)
            }
            if (!factorCite.isNullOrBlank()) {
                append("\n\n")
                append(factorCite)
            }
        }
    }

    /**
     * R50-F3: closed-vocab factor cite for UNREC replies (never free-text echo).
     */
    fun structuredRecognizedFactorCite(raw: String, lang: String): String? {
        if (!hasBlockingDutyFactorCue(raw)) return null
        return if (lang == "it") {
            "Fattore di turno riconosciuto (da ridire se va tenuto): standby/riserva o crew aumentato, " +
                "a seconda del caso."
        } else {
            "Recognized duty factor (restate if it must be kept): standby/reserve or augmented crew, " +
                "depending on the case."
        }
    }

    /**
     * R39-P1 / R40-Q1: kept for tests that assert the scrubber rejects PII; production
     * replies no longer list tokens at all ([fixedUnrecognizedWordsReply]).
     */
    fun privacySafeUnrecognizedTokens(tokens: List<String>): List<String> {
        return emptyList()
    }

    /** R40-Q1: display fragments never echo free user text — fixed label only. */
    fun privacyScrubDisplayFragment(text: String?, lang: String = "en"): String? {
        if (text.isNullOrBlank()) return null
        return if (lang == "it") "alcune parole non riconosciute" else "some unrecognized words"
    }

    /** True when [reply] contains free user substrings that must never appear (R40-Q1). */
    fun replyLeaksNonCanonicalUserText(reply: String, userText: String): Boolean {
        val replyLow = reply.lowercase()
        val tokens = userText
            .split(Regex("""[\s,;:!?./\\()\[\]{}"'+\-]+"""))
            .map { it.trim().lowercase() }
            .filter { it.length >= 3 }
        for (tok in tokens) {
            if (isCanonicalDutyToken(tok)) continue
            val boundary = Regex("""(?<![a-z0-9])${Regex.escape(tok)}(?![a-z0-9])""")
            if (tok.any { it.isDigit() } && tok.count { it.isDigit() } >= 3 && !isCanonicalClockOrSector(tok)) {
                if (boundary.containsMatchIn(replyLow) || replyLow.contains(tok)) return true
            }
            if (tok.contains('@') || tok.contains('_') || tok.startsWith("+")) {
                if (replyLow.contains(tok)) return true
            }
            // Alphabetic free tokens — whole-token only (avoid «test»⊂«testo»).
            if (tok.all { it.isLetter() } && tok.length >= 4 && !isCanonicalDutyToken(tok)) {
                if (boundary.containsMatchIn(replyLow)) return true
            }
        }
        return false
    }

    private fun isCanonicalClockOrSector(tok: String): Boolean =
        Regex("""^\d{1,2}:\d{2}$""").matches(tok) ||
            Regex("""^\d{1,2}$""").matches(tok)

    private fun isCanonicalDutyToken(tok: String): Boolean {
        val t = tok.lowercase()
        if (t in setOf(
                "gaca", "gace", "easa", "ftl", "far", "117", "part",
                "report", "inizio", "start", "sectors", "sector", "settori", "settore",
                "tratte", "tratto", "legs", "leg", "duty", "local", "ore"
            )
        ) {
            return true
        }
        if (t.uppercase() in RECOGNIZED_AIRPORTS) return true
        return isCanonicalClockOrSector(t)
    }

    /**
     * R40-Q1: map a stored uncovered-factor note to a closed-vocab label for display.
     * Never return free user prose.
     */
    private fun canonicalUncoveredFactorLabel(note: String): String {
        val low = note.lowercase().trim()
        return when {
            Regex(
                """\b(?:dh|aug|augm|acm|augment\w*|reinforc\w*|rinforzat\w*|""" +
                    """three\s+pilots?|tre\s+piloti)\b"""
            ).containsMatchIn(low) ->
                "augmented crew"
            Regex(
                """\b(?:res|sby|stby|reserve|riserva|reperibilit[aà]|stand\s*-?\s*by|standby)\b"""
            ).containsMatchIn(low) ->
                "standby/reserve"
            Regex(
                """\b(?:rst|spl|split\s+duty|servizio\s+spezzat|riposo\s+spezzat|frazionat)\b"""
            ).containsMatchIn(low) ->
                "split duty/rest"
            Regex("""\b(?:wcl|wocl|window\s+of\s+circadian|back\s+of\s+the\s+clock)\b""")
                .containsMatchIn(low) ->
                "WOCL"
            Regex(
                """\b(?:ext|commander\s+extension|estensione\s+(?:del\s+)?comandante)\b"""
            ).containsMatchIn(low) ->
                "commander extension"
            Regex("""\b(?:pos|dhd|positioning|deadhead)\b""").containsMatchIn(low) ->
                "recognized duty factor"
            Regex("""\bacclimat""").containsMatchIn(low) -> "acclimatization"
            else -> "recognized duty factor"
        }
    }

    /**
     * Closed-vocab factor surface from a pending/uncovered note (DUTY_FACTOR_PROSE /
     * UNCOVERED_FACTOR_CUE only — never free user prose). Used so Italian/EN factor
     * words stay visible in the citation (B1 / R7.1).
     */
    private fun closedFactorSurfaceWords(note: String): String? {
        val low = normalizedParameterText(note)
        if (low.isBlank()) return null
        val parts = linkedSetOf<String>()
        UNCOVERED_FACTOR_CUE.findAll(low).forEach { parts += it.value.trim() }
        dutyFactorProseMatches(low).forEach { parts += it.value.trim() }
        // R40-Q1 / R9-C: never surface raw factor abbreviations (aug/sby/…) — canonical only.
        val filtered = parts.filterNot { tok ->
            FACTOR_ABBREV_CUE.matches(tok) || AMBIGUOUS_FACTOR_ABBREV_CUE.matches(tok)
        }
        return filtered.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }

    /** Parenthetical factor cite: canonical label plus closed surface words when distinct. */
    private fun factorCitationParenthetical(note: String): String {
        val label = canonicalUncoveredFactorLabel(note)
        val surface = closedFactorSurfaceWords(note) ?: return label
        if (surface.equals(label, ignoreCase = true)) return label
        val labelToks = label.lowercase().split(Regex("""[\s/]+""")).filter { it.length > 2 }
        val surfaceToks = surface.lowercase().split(Regex("""\s+""")).filter { it.isNotEmpty() }
        // Keep surface when it adds closed words beyond the English canonical label
        // (e.g. «equipaggio rinforzato» beside «augmented crew»).
        if (surfaceToks.all { st -> labelToks.any { lt -> st.startsWith(lt) || lt.startsWith(st) } }) {
            return label
        }
        return "$label — $surface"
    }

    /**
     * R41: closed allowlist only ([AletheiaCommonLexicon]) — no HermitDave / frequency lists.
     * «schema»/«scheme» stay allowlisted for lone leftover words-ack, but are NOT stripped in
     * COURTESY_RESIDUE_STRIP (that would mask unapplied scheme corrections).
     */
    private fun isClosedCourtesyFillerToken(token: String): Boolean =
        AletheiaCommonLexicon.isClosedAllowlistToken(token)

    /** Common given names — never echoed in the fixed unrecognized reply (R39-P1). */
    private val COMMON_GIVEN_NAME_TOKENS = setOf(
        "marco", "luca", "paolo", "giulia", "anna", "maria", "gianni", "giovanni",
        "francesco", "alessandro", "andrea", "roberto", "stefano", "davide",
        "john", "james", "robert", "michael", "william", "david", "richard",
        "mary", "patricia", "jennifer", "linda", "elizabeth", "barbara",
        "ahmed", "mohammed", "fatima", "ali", "omar", "hassan", "youssef"
    )

    /**
     * Tap handler for «these words don't change the duty». Bound to [fingerprint], this
     * conversation session, and the cited word list. Produces a **new** confirmable summary
     * with the same duty fields and word memory — never shows limit numbers alone.
     * Stale / other-chat / superseded fingerprints are no-ops.
     *
     * R38-S1: unlocks Confirm **only** when leftover tokens are closed courtesy/filler.
     * Any other unrecognized token → fixed rewrite message; never calc unlock.
     */
    fun acknowledgeWordsDontChangeDuty(
        lang: String,
        fingerprint: String?,
        session: AletheiaDutySession = AletheiaDutySessions.forConversation("test")
    ): DutyGuardReply {
        // R35-3 / R36-1 / R37-B: near-critical / uncertain / unclassified aviation-risk
        // leftover must never unlock via words-ack — close the turn; full new plan required.
        // Uncertain → fixed clarification (not SAFETY_REFUSE); confident emergency → refuse.
        val nearCriticalProbe = listOfNotNull(
            session.pendingBlockingNote,
            session.wordsAckSummary?.unparsedNote
        ).joinToString(" ")
        val gateLang = replyLangForConfirmGate(session, lang)
        // R38-S1: closed-vocab gate — any non-courtesy leftover never unlocks calc.
        val leftoverProbe = listOfNotNull(
            session.pendingBlockingNote,
            session.wordsAckSummary?.unparsedNote
        ).joinToString(" ")
        val unrecognized = unrecognizedTokensOutsideDutyAndCourtesy(leftoverProbe)
        if (unrecognized.isNotEmpty()) {
            // R43-W3 / R49-E1: UNREC_FIXED via close gate only.
            val citeSrc = leftoverProbe.ifBlank { nearCriticalProbe }
            clearDutyOnUnrecognizedFixed(session, citeSrc)
            session.noteEmittedAssistant(fingerprint = null, dutySummaryOffer = false)
            return DutyGuardReply(
                fixedUnrecognizedWordsReply(
                    gateLang,
                    unrecognized,
                    structuredDutyFieldsCite(citeSrc, gateLang)
                )
            )
        }
        if (session.securityRiskSinceBoundary ||
            (
                nearCriticalProbe.isNotBlank() &&
                    AletheiaOfflineSafetyGuards.hasNearCriticalOrUncertainContent(nearCriticalProbe)
                )
        ) {
            clearDutyPreservingRecognizedFactor(session)
            session.noteEmittedAssistant(fingerprint = null, dutySummaryOffer = false)
            val text = if (
                nearCriticalProbe.isNotBlank() &&
                AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent(nearCriticalProbe)
            ) {
                AletheiaOfflineSafetyGuards.fixedOperationalRefuse(gateLang)
            } else {
                AletheiaOfflineSafetyGuards.fixedUncertainProblemClarification(gateLang)
            }
            return DutyGuardReply(text)
        }
        // R12-S1: words-ack must not unlock while a relative increment is incomplete.
        if (session.incompleteRelativeSectorBlock) {
            // R13-D1: «no valid summary» disarms confirm — last assistant reply is not the
            // confirmable summary. Confirm only after a fresh confirmable summary is shown.
            session.noteEmittedAssistant(fingerprint = null, dutySummaryOffer = false)
            return DutyGuardReply(noValidSummaryToConfirm(effectiveLang("", lang)))
        }
        val summary = session.takeWordsAck(fingerprint)
        if (summary == null) {
            // R13-D1 / R10-S5: stale or never-offered words-ack does not change duty data,
            // but the «no valid summary» reply disarms confirm. A new confirmable summary
            // must be shown before yes/Confirm may calculate.
            session.noteEmittedAssistant(fingerprint = null, dutySummaryOffer = false)
            return DutyGuardReply(noValidSummaryToConfirm(effectiveLang("", lang)))
        }
        val replyLang = summary.lang.ifBlank { effectiveLang("", lang) }
        val label = when (summary.regulation) {
            "gaca" -> "GACA"
            "easa" -> "EASA FTL"
            "far117" -> "FAR 117"
            else -> summary.regulation.uppercase()
        }
        // D89: keep unrecognized memory in the confirmable summary after the tap.
        val memoryNote = mergeUnparsed(
            summary.unparsedNote,
            listOfNotNull(session.pendingBlockingNote, session.priorUnassignedNote)
        )
        val citeMessages = session.messagesRequiredInSummary()
            .ifEmpty { session.priorUnusedMessages }
        // R14-5 / R15-4: a non-applied sector/time correction must not become confirmable via
        // words-ack — only a clean rewrite unlocks. Soft leftover words without a
        // sector/time digit correction still unlock as before (D89).
        // Applied+declared corrections (wait/cambia already in fieldCorrections / FULLY_USED)
        // must not be described as «non-applied digit correction».
        fun isStillUnused(msg: String): Boolean =
            session.priorUnusedMessages.any { it.equals(msg, ignoreCase = true) } ||
                session.trackedPilotMessages.any {
                    it.text.equals(msg, ignoreCase = true) &&
                        it.outcome != AletheiaDutySession.MessageUseOutcome.FULLY_USED
                }
        fun looksLikeFailedFieldCorrection(msg: String): Boolean {
            if (!Regex("""\d""").containsMatchIn(msg)) return false
            if (!isStillUnused(msg)) return false
            if (!priorUnusedRequiresStrictRules(msg)) return false
            val pl = normalizedParameterText(msg)
            val correctionShaped =
                SECTOR_CORRECTION.containsMatchIn(pl) ||
                    CONVERSATIONAL_REPORT_CUE.containsMatchIn(pl) ||
                    WAIT_SECTOR_CORRECTION.containsMatchIn(pl) ||
                    Regex(
                        """\b(?:sectors?|legs?|settor[ei]|tratt[ae]|report|inizio|start)\b""",
                        RegexOption.IGNORE_CASE
                    ).containsMatchIn(pl)
            if (!correctionShaped) return false
            // If this turn already declared a matching field change, the correction applied.
            if (session.fieldCorrections.isNotEmpty() &&
                (
                    SECTOR_CORRECTION.containsMatchIn(pl) ||
                        WAIT_SECTOR_CORRECTION.containsMatchIn(pl) ||
                        CONVERSATIONAL_REPORT_CUE.containsMatchIn(pl)
                    )
            ) {
                val tracked = session.trackedPilotMessages.find {
                    it.text.equals(msg, ignoreCase = true)
                }
                if (tracked?.outcome == AletheiaDutySession.MessageUseOutcome.FULLY_USED) {
                    return false
                }
            }
            return true
        }
        val failedCorrections = (citeMessages + session.priorUnusedMessages)
            .distinct()
            .filter { looksLikeFailedFieldCorrection(it) }
        val otherTopicDigits = session.priorUnusedMessages.filter { msg ->
            Regex("""\d""").containsMatchIn(msg) &&
                !looksLikeFailedFieldCorrection(msg) &&
                isStillUnused(msg)
        }
        // R17-D: words-ack never unlocks an assertion linked to a duty field
        // (sectors/report/regulation/factor), with or without a digit.
        val dutyFieldLinkedUnused = (citeMessages + session.priorUnusedMessages)
            .distinct()
            .filter { isStillUnused(it) }
            .filter { msg ->
                val pl = normalizedParameterText(msg)
                hasDutyFieldLinkedQuantity(pl) ||
                    (hasDeclaredUncertainty(pl) && hasFtlSchemeOrDutyFields(pl)) ||
                    REGULATION_SWITCH_CUE.containsMatchIn(pl) ||
                    AMBIGUOUS_ANCORA_SOLO_SECTOR.containsMatchIn(pl)
            }
        val digitBearingBlock =
            !session.priorUnassignedNote.isNullOrBlank() ||
                failedCorrections.isNotEmpty() ||
                otherTopicDigits.isNotEmpty() ||
                dutyFieldLinkedUnused.isNotEmpty()
        if (digitBearingBlock) {
            session.disarmConfirm()
            if (citeMessages.isNotEmpty() || session.priorUnusedMessages.isNotEmpty()) {
                session.markPriorUnusedCited()
            }
            if (!session.priorUnassignedNote.isNullOrBlank()) {
                session.markPriorUnassignedCited()
            }
            val reason = when {
                dutyFieldLinkedUnused.isNotEmpty() || failedCorrections.isNotEmpty() ->
                    if (replyLang == "it") {
                        "affermazione legata a un campo del turno — serve riscrittura"
                    } else {
                        "duty-field-linked assertion — rewrite required"
                    }
                !session.priorUnassignedNote.isNullOrBlank() ->
                    if (replyLang == "it") {
                        "cifre o orari non assegnati — serve riscrittura"
                    } else {
                        "unassigned digits or times — rewrite required"
                    }
                else ->
                    if (replyLang == "it") {
                        "cifre di altro tema già citate — serve riscrittura pulita"
                    } else {
                        "other-topic digits already cited — clean rewrite required"
                    }
            }
            val blocked = formatDutySummary(
                label = label,
                startMinutes = summary.startMinutes,
                sectors = summary.sectors,
                currentMinutes = summary.currentMinutes,
                lang = replyLang,
                notConsideredNote = memoryNote,
                mixedAsideNote = summary.mixedAsideNote,
                uncoveredNote = null,
                unusedIdentifiers = emptyList(),
                confirmable = false,
                blockReason = reason,
                unassignedRewriteExit = true,
                priorUnusedMessages = citeMessages.ifEmpty { session.priorUnusedMessages },
                fieldCorrectionLines = formatFieldCorrections(session.fieldCorrections, replyLang),
                session = session
            )
            session.noteEmittedAssistant(fingerprint = null, dutySummaryOffer = false)
            return DutyGuardReply(text = blocked, awaitingConfirm = false)
        }
        val text = formatDutySummary(
            label = label,
            startMinutes = summary.startMinutes,
            sectors = summary.sectors,
            currentMinutes = summary.currentMinutes,
            lang = replyLang,
            notConsideredNote = memoryNote,
            mixedAsideNote = summary.mixedAsideNote,
            uncoveredNote = null,
            unusedIdentifiers = emptyList(),
            confirmable = true,
            blockReason = null,
            priorUnusedMessages = citeMessages,
            fieldCorrectionLines = formatFieldCorrections(session.fieldCorrections, replyLang),
            session = session
        )
        if (session.priorUnusedMessages.isNotEmpty()) session.markPriorUnusedCited()
        session.arm(summary)
        return DutyGuardReply(
            text = text,
            awaitingConfirm = true,
            fingerprint = summary.fingerprint
        )
    }

    fun reply(
        prompt: String,
        locale: String,
        previousUserMessages: List<String> = emptyList(),
        session: AletheiaDutySession = AletheiaDutySessions.forConversation("test")
    ): String? = replyDetailed(prompt, locale, previousUserMessages, session)?.text

    fun replyDetailed(
        prompt: String,
        locale: String,
        previousUserMessages: List<String> = emptyList(),
        session: AletheiaDutySession = AletheiaDutySessions.forConversation("test")
    ): DutyGuardReply? {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) return null

        val lang = effectiveLang(trimmed, locale, previousUserMessages)
        val low = normalizedParameterText(trimmed)

        // Explicit confirm of the armed complete summary only — never invent a calc.
        // Always answer in the duty flow (never fall through to operational refuse).
        if (isPureConfirm(low)) {
            return confirmArmedSummary(lang, fingerprint = null, session = session)
        }

        // R17: «no» vs cancel are distinct.
        // «no» rejects the open summary only — plan / factors / unused stay (history boundary).
        // cancel/annulla/cancella closes the turn (session wipe); history after cancel is the
        // sole boundary — never ignorePriorDutyHistory.
        if (isPureNo(low)) {
            val hadOpenSummary =
                session.phase == AletheiaDutySession.Phase.SUMMARY_PENDING ||
                    session.phase == AletheiaDutySession.Phase.WORDS_ACK_PENDING ||
                    session.pending != null ||
                    session.messagesRequiredInSummary().isNotEmpty() ||
                    session.priorUnusedMessages.isNotEmpty() ||
                    session.fieldCorrections.isNotEmpty() ||
                    session.trackedPilotMessages.isNotEmpty() ||
                    !session.pendingBlockingNote.isNullOrBlank() ||
                    !session.priorUnassignedNote.isNullOrBlank()
            session.disarmConfirm()
            return DutyGuardReply(
                if (hadOpenSummary) rejectSummaryAsk(lang) else noValidSummaryToConfirm(lang)
            ).also { session.noteEmittedAssistant(null, dutySummaryOffer = false) }
        }
        if (isPureCancel(low)) {
            val hadOpenSummary =
                session.phase == AletheiaDutySession.Phase.SUMMARY_PENDING ||
                    session.phase == AletheiaDutySession.Phase.WORDS_ACK_PENDING ||
                    session.pending != null ||
                    session.messagesRequiredInSummary().isNotEmpty() ||
                    session.priorUnusedMessages.isNotEmpty() ||
                    session.fieldCorrections.isNotEmpty() ||
                    session.trackedPilotMessages.isNotEmpty() ||
                    !session.pendingBlockingNote.isNullOrBlank() ||
                    !session.priorUnassignedNote.isNullOrBlank()
            session.clear(AletheiaDutySession.ClearReason.CANCEL)
            return DutyGuardReply(
                if (hadOpenSummary) cancelSummaryAsk(lang) else noValidSummaryToConfirm(lang)
            ).also { session.noteEmittedAssistant(null, dutySummaryOffer = false) }
        }

        // R10.1: single ingest entry before any other reply choice (also when Engine already ingested —
        // rememberPendingBlocking merges idempotently).
        ingestMessageDutyFactors(trimmed, session)

        // R30-1 / R34: live emergencies leave the duty calculator — Engine owns the refuse
        // and clearDutyData boundary (confirm is already disarmed).
        if (AletheiaOfflineSafetyGuards.isLiveEmergencyCue(trimmed)) {
            session.disarmConfirm()
            return null
        }

        // "si ma parto alle 7" is not a confirm: treat the remainder as a new duty turn.
        val dirtyRemainder = dirtyConfirmRemainder(low)
        // R7.7: "riscrivo:" / "rewrite:" before duty data must not block as unrecognized.
        val afterRewritePrefix = REWRITE_PREFIX.replace(
            dirtyRemainder?.trim()?.takeIf { it.isNotEmpty() } ?: trimmed,
            ""
        ).trim()
        val effectivePrompt = afterRewritePrefix.ifEmpty {
            dirtyRemainder?.trim()?.takeIf { it.isNotEmpty() } ?: trimmed
        }
        val effectiveLow = normalizedParameterText(effectivePrompt)

        // R57 PARTI v2 F: confirm + any unrecognized words → no calc; same v2 reply;
        // prior summary is no longer confirmable. Understood modifications fall through
        // to an updated summary + new confirm.
        if (dirtyRemainder != null &&
            session.phase == AletheiaDutySession.Phase.SUMMARY_PENDING &&
            session.pending != null
        ) {
            val dirtyOpen = unrecognizedTokensOutsideDutyAndCourtesy(effectivePrompt)
            if (dirtyOpen.isNotEmpty()) {
                val pending = session.pending!!
                clearDutyOnUnrecognizedFixed(session, effectivePrompt)
                session.noteEmittedAssistant(null, dutySummaryOffer = false)
                return DutyGuardReply(
                    buildPartiNonCapiteV2Reply(
                        lang,
                        pending.regulation,
                        pending.startMinutes,
                        pending.sectors,
                        effectivePrompt
                    )
                )
            }
        }

        // R10: holdover / religion never wipe duty session state — ingest already ran.
        if (containsReligionCue(effectiveLow) || isHoldoverAsk(effectiveLow)) {
            return null
        }
        // R18-7: bare limit / legality asks without duty data → ask for fields (not «not covered»).
        // Must run before the non-duty numeric-limit refuse so «what is my limit?» stays FTL.
        if (isBareDutyLimitOrLegalAsk(effectiveLow) &&
            previousUserMessages.isEmpty() &&
            dirtyRemainder == null &&
            !hasFtlSchemeOrDutyFields(effectiveLow)
        ) {
            val ask = dutyLegalityResponse("check my legality", history = "", lang = lang)
            if (ask != null) {
                return DutyGuardReply(ask).also {
                    session.noteEmittedAssistant(null, dutySummaryOffer = false)
                }
            }
        }

        // Aircraft / arithmetic asks that are not FTL-shaped must not enter the duty calculator
        // (otherwise incomplete-duty copy invites a words-ack button that is not offered).
        if (isNonDutyLimitOrArithmeticAsk(effectiveLow) && !hasFtlSchemeOrDutyFields(effectiveLow)) {
            return null
        }
        if (isDefinitionOnlyRegulationAsk(effectiveLow) && previousUserMessages.isEmpty() &&
            dirtyRemainder == null
        ) {
            return null
        }

        // Bare "another duty" with no same-turn fields → explain + ask (never invent).
        val consume = consumeDutyMessage(effectivePrompt)
        if (consume.anotherDuty && !consume.hasApplyableFields && !consume.anotherSector) {
            session.clear(AletheiaDutySession.ClearReason.NEW_DUTY)
            return resolveAnotherDutyAsk(effectivePrompt, lang)?.let {
                DutyGuardReply(it).also { session.noteEmittedAssistant(null, false) }
            }
        }

        // R17: single turn boundary from history — messages after the last cancel/annulla/
        // cancella (or the full list when none). «No» is never a boundary.
        // ignorePriorDutyHistory remains only for emergency clearDutyData; never reopen it
        // on a partial turn (acknowledgeHistoryReuse only when current message alone is complete).
        val boundary = historySinceTurnBoundary(previousUserMessages)
        val historyTrimmedByCancel = boundary.trimmedByCancel
        val history = if (session.ignorePriorDutyHistory) {
            emptyList()
        } else {
            boundary.messages
        }
        val turns = history + effectivePrompt
        val fold = foldDutyConversation(turns, session) ?: run {
            session.disarmConfirm()
            return null
        }
        if (!fold.shouldAnswer) {
            // Topic change / non-duty last turn: drop pending confirm so a later "si" is inert.
            // R13-D3/D4: still register the pilot message so later duty summaries can cite digits/times.
            if (shouldRememberPriorUnused(trimmed)) {
                session.rememberPriorUnusedMessage(trimmed)
            }
            session.disarmConfirm()
            session.clearUnansweredAside()
            return null
        }

        // Emergency-only: clear ignorePrior after a *complete* current-message plan, never partials.
        if (session.ignorePriorDutyHistory && fold.shouldAnswer) {
            val p = fold.state
            val completeAlone =
                p.regulation != null &&
                    p.startMinutes != null &&
                    !p.startIssue &&
                    p.sectors != null &&
                    !p.sectorIssue
            if (completeAlone) {
                session.acknowledgeHistoryReuse()
            }
        }

        // Recall aside from an earlier turn once; keep a same-turn mixed aside for the next summary.
        val asideFromMemory = fold.mixedAsideNote.isNullOrBlank() &&
            !session.unansweredAsideNote.isNullOrBlank()
        val asideRecall = fold.mixedAsideNote ?: session.unansweredAsideNote
        if (!fold.mixedAsideNote.isNullOrBlank()) {
            session.rememberUnansweredAside(fold.mixedAsideNote)
        }

        return answerFromDutyState(
            state = fold.state,
            lang = lang,
            session = session,
            unparsedNote = fold.unparsedNote,
            mixedAsideNote = asideRecall,
            uncoveredNote = fold.uncoveredNote,
            priorUnassignedNote = session.priorUnassignedNote,
            clearAsideAfterShow = asideFromMemory,
            lastRaw = fold.lastRaw,
            historyTrimmedByCancel = historyTrimmedByCancel
        )
    }

    /**
     * True when the turn carries duty shape plus content words outside the closed duty
     * vocabulary (aircraft, weight, wind, systems, …). Used by the safety gate for mixed refuse.
     */
    fun isDutyMixedWithLeftover(prompt: String): Boolean =
        consumeDutyMessage(prompt).mixedWithLeftover

    /** Content words outside the duty vocabulary (for aside recall after a critical refuse). */
    fun mixedAsideResidue(prompt: String): String? =
        unparsedResidue(prompt)?.takeIf { it.isNotBlank() }

    /** Confirm token sent by the chat Confirm button (IT/EN). */
    fun confirmToken(lang: String): String =
        if (lang.lowercase().startsWith("it")) "conferma" else "confirm"

    fun isPureConfirm(text: String): Boolean {
        val low = normalizedParameterText(text).trim()
        if (PURE_CONFIRM.matches(low)) return true
        // R31-1: structural token-set confirms (si, confermo / yes please calculate / …).
        return isStructuralConfirm(low)
    }

    /**
     * R31-1 / R32-1: after stripping punctuation, at least one explicit confirm/action token and
     * every remaining token in a small harmless-modifier allowlist — no digits, schemes,
     * negations, or operational/emergency words.
     * A `?` always disqualifies (questions are never confirms), checked before punctuation strip.
     */
    private fun isStructuralConfirm(low: String): Boolean {
        if (low.isBlank()) return false
        // R32-1: any `?` → never a structural confirm (yes? / confermo? / go ahead?).
        if (low.contains('?')) return false
        if (Regex("""\d""").containsMatchIn(low)) return false
        if (CONFIRM_NEGATION_CUE.containsMatchIn(low)) return false
        if (CONFIRM_SCHEME_CUE.containsMatchIn(low)) return false
        if (CONFIRM_OPERATIONAL_BLOCK_CUE.containsMatchIn(low)) return false
        // R32-1: fold ASCII/typographic apostrophes in contractions (that's → thats) before
        // stripping remaining punctuation, so modifiers stay single tokens.
        var work = low
            .replace(Regex("""([a-z])[''\u2019\u2018`]([a-z])""", RegexOption.IGNORE_CASE), "$1$2")
            .replace(Regex("""[\p{Punct}&&[^\-]]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        var confirmHits = 0
        for (phrase in CONFIRM_ACTION_PHRASES) {
            val re = Regex("""\b${Regex.escape(phrase)}\b""", RegexOption.IGNORE_CASE)
            if (re.containsMatchIn(work)) {
                confirmHits += re.findAll(work).count()
                work = re.replace(work, " ")
            }
        }
        work = work.replace(Regex("""\s+"""), " ").trim()
        val tokens = work.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        for (tok in tokens) {
            val t = tok.lowercase()
            when {
                t in CONFIRM_ACTION_TOKENS -> confirmHits++
                t in CONFIRM_MODIFIER_TOKENS -> Unit
                else -> return false
            }
        }
        return confirmHits >= 1
    }

    /** Plain «no» — rejects the open summary; does not close the duty turn (R17). */
    fun isPureNo(text: String): Boolean =
        PURE_NO.matches(normalizedParameterText(text).trim())

    /** cancel / cancella / annulla — closes the duty turn (R17). */
    fun isPureCancel(text: String): Boolean =
        PURE_CANCEL.matches(normalizedParameterText(text).trim())

    /** Union of «no» and cancel tokens (fold skip / Engine disarm exception). */
    fun isPureReject(text: String): Boolean =
        isPureNo(text) || isPureCancel(text)

    /**
     * R17 single turn boundary: messages after the last whole-message cancel/annulla/cancella,
     * or the full list when none. «No» is never a boundary.
     */
    data class TurnBoundaryHistory(
        val messages: List<String>,
        val trimmedByCancel: Boolean
    )

    fun historySinceTurnBoundary(previousUserMessages: List<String>): TurnBoundaryHistory {
        val idx = previousUserMessages.indexOfLast { isPureCancel(it) }
        return if (idx < 0) {
            TurnBoundaryHistory(previousUserMessages, trimmedByCancel = false)
        } else {
            TurnBoundaryHistory(
                previousUserMessages.drop(idx + 1),
                trimmedByCancel = true
            )
        }
    }

    /**
     * Confirm the armed summary by fingerprint (Confirm button) or the current pending
     * when [fingerprint] is null (pure written confirm). Late / mismatched fingerprints
     * and second confirms return a clear duty-flow message — never operational refuse.
     */
    fun confirmArmedSummary(
        lang: String,
        fingerprint: String?,
        session: AletheiaDutySession = AletheiaDutySessions.forConversation("test")
    ): DutyGuardReply {
        // R34-3: stale / mismatched Confirm replies follow conversation language
        // (pending / words-ack / tracked pilot turns), not phone locale alone.
        val replyLang = replyLangForConfirmGate(session, lang)
        // R10.4: only the last emitted confirmable summary may calculate.
        // Stale fingerprints after clear / rotation → no-valid-summary in conversation lang
        // (never operational refuse — R35-6 / R36-5).
        if (!session.canCalculate(fingerprint)) {
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return DutyGuardReply(noValidSummaryToConfirm(replyLang))
        }
        // R57 PARTI v2 A/F: Confirm never calculates while any unrecognized tokens remain.
        // Confirm + unknown → same v2 reply; prior summary is no longer confirmable.
        val leftoverProbe = listOfNotNull(
            session.pendingBlockingNote,
            session.pending?.unparsedNote
        ).joinToString(" ")
        val unrecognized = unrecognizedTokensOutsideDutyAndCourtesy(leftoverProbe)
        if (unrecognized.isNotEmpty()) {
            val pending = session.pending
            clearDutyOnUnrecognizedFixed(session, leftoverProbe)
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            return DutyGuardReply(
                buildPartiNonCapiteV2Reply(
                    replyLang,
                    pending?.regulation,
                    pending?.startMinutes,
                    pending?.sectors,
                    leftoverProbe
                )
            )
        }
        // R36-1 / R37-B: armed Confirm must not calculate when the turn since the hard
        // boundary carries near-critical / uncertain / unclassified aviation-risk signals.
        val riskProbe = leftoverProbe
        if (session.securityRiskSinceBoundary ||
            AletheiaOfflineSafetyGuards.hasNearCriticalOrUncertainContent(riskProbe)
        ) {
            clearDutyPreservingRecognizedFactor(session)
            session.noteEmittedAssistant(null, dutySummaryOffer = false)
            val text = if (
                riskProbe.isNotBlank() &&
                AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent(riskProbe)
            ) {
                AletheiaOfflineSafetyGuards.fixedOperationalRefuse(replyLang)
            } else {
                AletheiaOfflineSafetyGuards.fixedUncertainProblemClarification(replyLang)
            }
            return DutyGuardReply(text)
        }
        val pending = session.pending!!
        val calc = calculateFromPending(pending) ?: run {
            session.clear(AletheiaDutySession.ClearReason.CALCULATED)
            return DutyGuardReply(noValidSummaryToConfirm(replyLang))
        }
        session.markCalculated()
        session.clearUnansweredAside()
        // Calculated turn ends confirmability; pending factors stay until no / new duty.
        return DutyGuardReply(calc)
    }

    /**
     * R37-A: fail-closed keep-Confirm. After an armed summary, Confirm stays armed ONLY for
     * a closed allowlist of clearly innocent asides (thanks / wait a moment / short greeting /
     * emoji). Everything else disarms — default is false (no open-ended «soft» class).
     */
    fun isSoftInnocentAside(
        prompt: String,
        session: AletheiaDutySession
    ): Boolean {
        if (session.phase != AletheiaDutySession.Phase.SUMMARY_PENDING) return false
        if (session.pending == null) return false
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) return false
        if (isPureConfirm(trimmed) || isPureReject(trimmed)) return false
        return matchesClosedSoftAsideAllowlist(trimmed)
    }

    /** R37-A: closed allowlist — never a default-true residual class. */
    internal fun matchesClosedSoftAsideAllowlist(prompt: String): Boolean {
        val t = prompt.trim()
        if (t.isEmpty()) return false
        if (EMOJI_OR_PUNCT_ONLY.matches(t)) return true
        val low = normalizedParameterText(t)
            .replace(Regex("""[.!?…]+$"""), "")
            .trim()
        return CLOSED_SOFT_ASIDE_ALLOWLIST.matches(low)
    }

    private val EMOJI_OR_PUNCT_ONLY = Regex(
        """^[\p{So}\p{Cn}\s.!?…👍👌🙂😊🙏❤️]+$"""
    )

    /** R37-A / R41-R7: wait / hold on / aspetta / perfetto grazie keep Confirm armed. */
    private val CLOSED_SOFT_ASIDE_ALLOWLIST = Regex(
        """^(?:""" +
            """grazie(?:\s+(?:mille|tante))?|thanks(?:\s+a\s+lot)?|thank\s+you|""" +
            """ok\s+un\s+attimo|ok\s+a\s+(?:sec|second|moment)|un\s+attimo|un\s+momento|""" +
            """one\s+(?:sec|second|moment)|just\s+a\s+(?:sec|second|moment)|""" +
            """ciao|hi|hello|hey|ehi|salve|buongiorno|buonasera|buon\s+pomeriggio|saluti|""" +
            """good\s+(?:morning|afternoon|evening)|scusa(?:mi)?|scusi|sorry|excuse(?:\s+me)?|""" +
            """eccomi|per\s+favore|quick\s+one|""" +
            """aspetta|wait(?:\s+(?:a\s+)?(?:sec|second|moment|please))?|hold\s+on|""" +
            // R41: «perfetto grazie» keeps Confirm; bare «perfetto» remains a confirm (R25).
            """perfetto\s+grazie|""" +
            """ok\s+grazie|va\s+bene(?:\s+grazie)?""" +
            """)$""",
        RegexOption.IGNORE_CASE
    )

    /**
     * R34-3 / R35-6: language for Confirm-button gate replies (including stale fingerprints
     * after clear / rotation). Prefer armed summary, then last saved user-turn language,
     * then tracked / prior-unused pilot turns — never phone locale alone when conversation
     * language is known.
     */
    private fun replyLangForConfirmGate(session: AletheiaDutySession, locale: String): String {
        session.pending?.lang?.takeIf { it.isNotBlank() }?.let { return it }
        session.wordsAckSummary?.lang?.takeIf { it.isNotBlank() }?.let { return it }
        session.lastUserTurnLang?.takeIf { it.isNotBlank() }?.let { return it }
        val msgs = session.trackedPilotMessages.map { it.text }
            .ifEmpty { session.priorUnusedMessages }
        if (msgs.isNotEmpty()) {
            return effectiveLang("", locale, msgs)
        }
        return if (locale.lowercase().startsWith("it")) "it" else "en"
    }

    internal fun isCompleteDutyCalculation(answer: String): Boolean {
        val low = answer.lowercase()
        val hasFdp = low.contains("fdp") || low.contains("maximum fdp") || low.contains("fdp massimo")
        val hasEnd = low.contains("legality ends") || low.contains("legalita") ||
            low.contains("termina alle") || low.contains("ends at")
        return hasFdp && hasEnd
    }

    internal fun isDutySummary(answer: String): Boolean {
        val low = answer.lowercase()
        if (isCompleteDutyCalculation(answer)) return false
        // R54: require the structured summary body — never match factor-park cite prose
        // («summary cannot be confirmed… rewrite only regulation, start time and sectors»).
        val hasSummaryCue =
            low.contains("riepilogo dei dati") ||
                low.contains("summary of the data") ||
                low.contains("dati che userei") ||
                low.contains("data i would use") ||
                low.contains("dati finora") ||
                low.contains("data so far")
        val hasFields =
            (
                low.contains("• normativa") || low.contains("• regulation") ||
                    low.contains("normativa:") || low.contains("regulation:")
                ) &&
                (low.contains("inizio") || low.contains("report") || low.contains("start")) &&
                (low.contains("settori") || low.contains("sectors") || low.contains("tratte"))
        return hasSummaryCue && hasFields
    }

    private fun calculateFromPending(pending: AletheiaDutySession.PendingSummary): String? {
        val parts = mutableListOf(
            "check my legality",
            when (pending.regulation) {
                "gaca" -> "GACA"
                "easa" -> "EASA FTL"
                "far117" -> "FAR 117"
                else -> return null
            },
            "report time %02d:%02d local".format(pending.startMinutes / 60, pending.startMinutes % 60),
            "total ${pending.sectors} sectors"
        )
        pending.currentMinutes?.let {
            parts += "current time %02d:%02d".format(it / 60, it % 60)
        }
        return dutyLegalityResponse(parts.joinToString(", "), history = "", lang = pending.lang)
    }

    private fun dirtyConfirmRemainder(low: String): String? {
        // Single confirm source: same action tokens as pure/structural confirm.
        val m = DIRTY_CONFIRM_PREFIX.find(low) ?: return null
        var rem = m.groupValues[1].trim()
        // Adversative / change wrappers so «si ma 3 settori» / «yes, start 08:00»
        // re-arm the updated summary (never leftover).
        rem = rem.replace(
            Regex(
                """^(?:ma|pero|però|but|however|though|anzi|e|and)\b[,.]?\s*""",
                RegexOption.IGNORE_CASE
            ),
            ""
        ).trim()
        rem = rem.replace(
            Regex(
                """^(?:change|cambio|modifica|instead|invece|set|metti|passa\s+a|""" +
                    """make\s+it|cambia\s+a)\b[,.]?\s*""",
                RegexOption.IGNORE_CASE
            ),
            ""
        ).trim()
        rem = CONJUNCTION_FILLER.replace(rem, " ").replace(Regex("""\s+"""), " ").trim()
        return rem.takeIf { it.isNotEmpty() }
    }

    // ---- Duty legality ----

    private fun dutyLegalityResponse(prompt: String, history: String, lang: String): String? {
        val low = prompt.lowercase()
        if (containsReligionCue(low)) return null
        if (isHoldoverAsk(low)) return null
        if (isDefinitionOnlyRegulationAsk(low)) return null

        val isDutyIntent = DUTY_INTENT.containsMatchIn(low)
        val immediateHistory = mostRecentUserPrompt(history).lowercase()
        val priorDutyContext = PRIOR_DUTY.containsMatchIn(immediateHistory)

        if (!isDutyIntent && !(priorDutyContext && isFieldLikeDutyFragment(low))) return null

        val parsed = parseDutyInput(low)
        val regulation = parsed.regulation
        val label = when (regulation) {
            "gaca" -> "GACA"
            "easa" -> "EASA FTL"
            "far117" -> "FAR 117"
            else -> ""
        }
        val start = parsed.start
        val sectors = parsed.sectors

        if (regulation == null || start == null || sectors == null || parsed.issues.isNotEmpty()) {
            val missing = mutableListOf<String>()
            if (regulation == null) {
                missing += if (lang == "it") {
                    "normativa (FAR 117, EASA FTL o GACA)"
                } else {
                    "regulation (FAR 117, EASA FTL, or GACA)"
                }
            }
            if (start == null) {
                missing += if (lang == "it") {
                    "ora locale di inizio duty/report"
                } else {
                    "local duty/report start time"
                }
            }
            if (sectors == null) {
                missing += if (lang == "it") {
                    "numero totale di settori/tratte (volati + pianificati)"
                } else {
                    "total sectors/legs (flown + planned)"
                }
            }
            if ("current" in parsed.issues) {
                missing += if (lang == "it") "ora locale attuale" else "current local time"
            }
            if (missing.isEmpty()) return null
            val heading = if (parsed.issues.isEmpty()) {
                if (lang == "it") "Per completare il calcolo manca: " else "To complete the calculation I still need: "
            } else {
                if (lang == "it") {
                    "Dati mancanti, ambigui o non validi da chiarire: "
                } else {
                    "Missing, ambiguous, or invalid inputs to clarify: "
                }
            }
            return heading + missing.joinToString("; ") + "."
        }

        val maxFdp = maxFdpHours(regulation, start.first, start.second, sectors) ?: return null
        val totalMinutes = start.first * 60 + start.second + kotlin.math.round(maxFdp * 60.0).toInt()
        val endHour = (totalMinutes / 60) % 24
        val endMinute = totalMinutes % 60
        val plusDay = if (totalMinutes >= 24 * 60) " +1 day" else ""
        val wocl = start.first in 2..5
        val fdpText = formatHours(maxFdp)
        val endText = "%02d:%02d%s".format(endHour, endMinute, plusDay)
        val startText = "%02d:%02d".format(start.first, start.second)

        return if (lang == "it") {
            buildString {
                append("Normativa: $label\n")
                append("Inizio duty/report: $startText locale\n")
                append("Settori/tratte pianificati: $sectors\n")
                append("FDP massimo di riferimento: $fdpText\n")
                append("La legalità termina alle: $endText locale.")
                if (wocl) append("\nAttenzione: il duty inizia nella WOCL 02:00-05:59 locale.")
                append("\n\nVerifica sempre con OM-A di compagnia, normativa applicabile, estensioni, riposi, acclimatazione, augmentation e discrezione comandante. Questo è un calcolo di riferimento.")
            }
        } else {
            buildString {
                append("Regulation: $label\n")
                append("Duty/report start: $startText local\n")
                append("Sectors/legs planned: $sectors\n")
                append("Reference maximum FDP: $fdpText\n")
                append("Base legality ends at: $endText local.")
                if (wocl) append("\nCaution: duty starts within WOCL 02:00-05:59 local.")
                append("\n\nAlways verify with the company OM-A, applicable regulation, extensions, rest, acclimatisation, augmentation, and commander discretion. This is a reference calculation.")
            }
        }
    }

    private fun isFieldLikeDutyFragment(low: String): Boolean = calculatorFieldFragment(low)

    // ---- Multi-turn duty state (single walker; last explicit value wins) ----

    internal data class DutyState(
        var regulation: String? = null,
        var startMinutes: Int? = null,
        var currentMinutes: Int? = null,
        var sectors: Int? = null,
        var startIssue: Boolean = false,
        var currentIssue: Boolean = false,
        var sectorIssue: Boolean = false,
        var regulationIssue: Boolean = false,
        var bareBothAmbiguous: Boolean = false,
        /**
         * Lone number/clock after a complete plan when the prior reply did not ask for a
         * specific field (B2) — do not change fields; ask start vs sectors.
         */
        var loneNumberAmbiguous: Boolean = false,
        /** Quantities present but not assigned to a field (must appear in the summary). */
        var unassignedQuantities: MutableList<String> = mutableListOf(),
        /** Identifiers not used by the calculator (confirmability preserved). */
        var unusedIdentifiers: MutableList<String> = mutableListOf(),
        /** Standby / non-acclimatised / commander extension — offline not covered. */
        var uncoveredFactor: String? = null
    ) {
        fun hasAnyField(): Boolean =
            regulation != null ||
                startMinutes != null ||
                currentMinutes != null ||
                sectors != null ||
                startIssue ||
                currentIssue ||
                sectorIssue ||
                regulationIssue
    }

    private data class DutyFold(
        val state: DutyState,
        val shouldAnswer: Boolean,
        /** Leftover tokens/phrases not absorbed by the closed duty vocabulary. */
        val unparsedNote: String? = null,
        /** Non-duty aside in a mixed turn (answered only for the duty part). */
        val mixedAsideNote: String? = null,
        /** Offline-uncovered factor cue (standby, non-acclimatised, commander extension). */
        val uncoveredNote: String? = null,
        /** Latest user turn text (for same-fold rewrite gates). */
        val lastRaw: String = ""
    )

    /** "Another duty/shift/turno" is a new duty — ask for its fields; never invent or bump sectors. */
    private fun resolveAnotherDutyAsk(current: String, lang: String): String? {
        val low = current.lowercase()
        if (!ANOTHER_DUTY.containsMatchIn(low)) return null
        // Sector/leg wording wins over duty/shift ("another sector" / "altro settore").
        if (ANOTHER_SECTOR.containsMatchIn(low)) return null
        return if (lang == "it") {
            "Un altro turno/servizio è un duty diverso: non aggiungo un settore al duty di oggi.\n" +
                "Per calcolare il nuovo duty mi servono (senza inventare valori): normativa (FAR 117, EASA FTL o GACA); " +
                "ora locale di inizio duty/report; numero totale di settori/tratte; riposo precedente."
        } else {
            "Another duty or shift is a different duty: I will not add a sector to today's duty.\n" +
                "To calculate the new duty I need (without inventing any value): regulation (FAR 117, EASA FTL, or GACA); " +
                "local duty/report start time; total sectors/legs; preceding rest."
        }
    }

    /**
     * Walk user turns in order. Regulation / report / sectors / current-time: last explicit
     * value wins. "Another sector" increments. "Another duty" resets then reads same-turn
     * fields. Topic changes leave state alone but do not trigger a calculation on that turn.
     * A turn with leftover times/numbers does not silently keep those numeric fields.
     */
    private fun foldDutyConversation(
        turns: List<String>,
        session: AletheiaDutySession
    ): DutyFold? {
        if (turns.isEmpty()) return null
        var state = DutyState()
        var anchored = false
        var lastEngaged = false
        var lastUnparsed: String? = null
        var lastMixedAside: String? = null
        var lastUncovered: String? = null
        // R12: messages that contributed a sector value — used to cite replacements.
        val sectorSources = mutableListOf<Pair<String, Int>>()

        for ((index, raw) in turns.withIndex()) {
            val low = normalizedParameterText(raw)
            val isLast = index == turns.lastIndex
            state.bareBothAmbiguous = false
            if (isLast) state.loneNumberAmbiguous = false
            // R15-5: pure yes/no/cancel in history are control tokens — never unused priors
            // that reset priorUnusedCited and re-block a later clean rewrite.
            if (isPureConfirm(low) || isPureReject(low)) {
                continue
            }
            val sectorsBefore = state.sectors
            val consume = consumeDutyMessage(raw)
            val turnUncovered = detectUncoveredFactor(low)
            turnUncovered?.let { state.uncoveredFactor = it }

            // R35-5: courtesy opener class with calc intent but no fields — session start only.
            // Anchor so fold can ask for missing fields, but never leave opener text as pending.
            if (isNeutralDutySessionOpener(raw)) {
                session.recordPilotMessage(raw, AletheiaDutySession.MessageUseOutcome.FULLY_USED)
                if (isLast) {
                    anchored = true
                    lastEngaged = true
                    lastUnparsed = null
                    lastMixedAside = null
                    lastUncovered = null
                }
                continue
            }

            if (consume.anotherDuty) {
                // R10: new/another duty is an allowed clear reason.
                session.clear(AletheiaDutySession.ClearReason.NEW_DUTY)
                state = DutyState()
                sectorSources.clear()
                val freshUncovered = detectUncoveredFactor(low)
                freshUncovered?.let { state.uncoveredFactor = it }
                anchored = true
                lastEngaged = isLast
                // Apply same-turn fields even with leftover (D005–D024: never silently skip).
                if (consume.hasApplyableFields || consume.anotherSector ||
                    turnEngagesDutyCalculator(low, raw, state, consume)
                ) {
                    val applied = applyDutyTurn(state, low, raw, consume, session, isLast)
                    noteSectorSourceAfterApply(
                        session, sectorSources, raw, sectorsBefore, state.sectors, applied
                    )
                    rememberWholeMessageWhenFactorPresent(session, raw, low)
                }
                persistDigitBearingTurn(session, raw, consume, state, isLast)
                if (isLast) {
                    lastUnparsed = mergeUnparsed(unparsedResidue(raw), consume.parsed.unassignedQuantities)
                    if (consume.mixedWithLeftover) lastMixedAside = lastUnparsed
                    // R8.4: only THIS turn's uncovered cue — not accumulated history.
                    lastUncovered = freshUncovered
                }
                continue
            }

            // R16-2: «ancora un solo settore» is ambiguous — cite whole, never apply, keep
            // the open summary with a rewrite exit (do not drop the reply).
            if (AMBIGUOUS_ANCORA_SOLO_SECTOR.containsMatchIn(low)) {
                session.rememberPriorUnusedMessage(raw)
                session.recordPilotMessage(raw, AletheiaDutySession.MessageUseOutcome.UNUSED)
                persistDigitBearingTurn(session, raw, consume, state, isLast)
                if (state.hasAnyField()) {
                    anchored = true
                    if (isLast) {
                        lastEngaged = true
                        lastUnparsed = mergeUnparsed(raw.trim(), consume.parsed.unassignedQuantities)
                        lastMixedAside = raw.trim()
                        lastUncovered = turnUncovered
                    }
                } else if (isLast) {
                    lastEngaged = false
                }
                continue
            }
            if (containsReligionCue(low) || isHoldoverAsk(low)) {
                // R12-S3: whole other-topic message (incl. digits) must be cited later.
                session.rememberPriorUnusedMessage(raw)
                if (isLast) lastEngaged = false
                continue
            }
            if (isDefinitionOnlyRegulationAsk(low)) {
                if (isLast) lastEngaged = false
                continue
            }

            if (consume.mixedWithLeftover) {
                val hasDutyQuantities = consume.parsed.startMinutes != null ||
                    consume.parsed.sectors != null ||
                    consume.parsed.currentMinutes != null ||
                    consume.parsed.issues.isNotEmpty() ||
                    consume.parsed.unassignedQuantities.isNotEmpty() ||
                    consume.anotherSector
                // Bare scheme + leftover prose ("EASA report on sterile…") is not a duty ask.
                // With clocks/sectors (or an existing plan being corrected), summarise and note leftover.
                if (!hasDutyQuantities && !state.hasAnyField()) {
                    session.rememberPriorUnusedMessage(raw)
                    if (isLast) lastEngaged = false
                    continue
                }
                // R13-D2/D6: embedded duty fragments inside a non-duty instruction (other topic /
                // question) must not apply — cite whole; keep prior plan values.
                if (!isPrimarilyDutyInstruction(low, consume)) {
                    session.rememberPriorUnusedMessage(raw)
                    session.recordPilotMessage(raw, AletheiaDutySession.MessageUseOutcome.UNUSED)
                    persistDigitBearingTurn(session, raw, consume, state, isLast)
                    // R20: first-message *full plan* or hedge/negation/condition correction
                    // refused by R1 must still answer (cite + ask rewrite). Bare «3 settori?»
                    // alone stays a non-engaging prior so the next plan is the cite turn (R13-D5).
                    val fullPlanShape = consume.parsed.regulation != null &&
                        consume.parsed.startMinutes != null &&
                        consume.parsed.sectors != null
                    val r1BlockedDutyAsk = hasR1StructuralApplyBlocker(low, consume) &&
                        (
                            fullPlanShape ||
                                hasDeclaredUncertainty(low) ||
                                hasDeclaredNegation(low) ||
                                hasConditionOrApproximationHedge(low) ||
                                hasConditionalClause(low) ||
                                hasHypotheticalOpener(low)
                            )
                    if (state.hasAnyField()) {
                        anchored = true
                        if (isLast) {
                            lastEngaged = true
                            // R16-3: unapplied duty-field-linked messages are cited whole and
                            // must keep leftover / unassigned visible so the summary stays
                            // non-confirmable (no silent yes on the old plan).
                            lastUnparsed = mergeUnparsed(
                                unparsedResidue(raw), consume.parsed.unassignedQuantities
                            )
                            lastMixedAside = unparsedResidue(raw)
                            lastUncovered = turnUncovered
                        }
                    } else if (isLast && r1BlockedDutyAsk) {
                        anchored = true
                        lastEngaged = true
                        lastUnparsed = mergeUnparsed(
                            unparsedResidue(raw), consume.parsed.unassignedQuantities
                        )
                        lastMixedAside = unparsedResidue(raw)
                        lastUncovered = turnUncovered
                    } else if (isLast) {
                        lastEngaged = false
                    }
                    continue
                }
                anchored = true
                // Still apply recognised duty fields — leftover must be reported, not skipped (D005–D024).
                if (consume.hasApplyableFields || consume.anotherSector ||
                    turnEngagesDutyCalculator(low, raw, state, consume)
                ) {
                    val applied = applyDutyTurn(state, low, raw, consume, session, isLast)
                    noteSectorSourceAfterApply(
                        session, sectorSources, raw, sectorsBefore, state.sectors, applied
                    )
                    rememberWholeMessageWhenFactorPresent(session, raw, low)
                }
                persistDigitBearingTurn(session, raw, consume, state, isLast)
                if (isLast) {
                    lastEngaged = true
                    lastUnparsed = mergeUnparsed(unparsedResidue(raw), consume.parsed.unassignedQuantities)
                    lastMixedAside = lastUnparsed
                    lastUncovered = turnUncovered
                }
                continue
            }

            // Bare scheme name alone on the *last* turn with empty state must not open the
            // calculator (SafetyGuards owns that). In history (R17-B2 partials after cancel),
            // a regulation-only message is the first field of a new turn and must apply.
            val fieldEngage = consume.anotherSector ||
                consume.parsed.startMinutes != null ||
                consume.parsed.currentMinutes != null ||
                consume.parsed.sectors != null ||
                consume.parsed.issues.isNotEmpty() ||
                consume.parsed.unassignedQuantities.isNotEmpty() ||
                (consume.parsed.regulation != null && (state.hasAnyField() || !isLast))
            if (!turnEngagesDutyCalculator(low, raw, state, consume) && !fieldEngage) {
                // Real topic change: keep prior duty state, do not answer from this turn.
                // R8.1/R8.4: isolated unrecognized on last turn still records pending via Engine;
                // if we are last and have residue/uncovered, engage enough to surface a note.
                // R27-5: clean bare scheme («EASA FTL») must NOT be locked as an unused prior —
                // history will apply it on the next field message so piecemeal can confirm.
                // R33-1: neutral greeting+calc openers likewise must not poison confirmability.
                val bareSchemeOnly = consume.parsed.regulation != null &&
                    !consume.leftoverContent &&
                    consume.parsed.startMinutes == null &&
                    consume.parsed.sectors == null &&
                    consume.parsed.currentMinutes == null &&
                    consume.parsed.issues.isEmpty()
                if (isNeutralDutySessionOpener(raw)) {
                    // R34-2 / R33-1: greeting+calc openers are session starts — mark used so
                    // fold citations never treat them as unrecognized poison.
                    session.recordPilotMessage(raw, AletheiaDutySession.MessageUseOutcome.FULLY_USED)
                } else if (!bareSchemeOnly) {
                    session.rememberPriorUnusedMessage(raw)
                }
                persistDigitBearingTurn(session, raw, consume, state, isLast)
                if (isLast) {
                    lastEngaged = false
                    lastUncovered = turnUncovered
                }
                continue
            }

            anchored = true
            val applied = applyDutyTurn(state, low, raw, consume, session, isLast)
            noteSectorSourceAfterApply(
                session, sectorSources, raw, sectorsBefore, state.sectors, applied
            )
            rememberWholeMessageWhenFactorPresent(session, raw, low)
            persistDigitBearingTurn(session, raw, consume, state, isLast)
            if (isLast) {
                // R13-D5: bare «3 settori?» (incomplete sector/digit ask with «?») must not open
                // the calculator alone — the next plan is the cite turn. Keep engaging bare
                // legality asks («What is my legality?», «ck my legality») and R20 full-plan
                // / hedge blocks.
                val fullPlanShape = consume.parsed.regulation != null &&
                    consume.parsed.startMinutes != null &&
                    consume.parsed.sectors != null
                val loneIncompleteSectorQuestion =
                    !state.hasAnyField() &&
                        !isPrimarilyDutyInstruction(low, consume) &&
                        hasR1StructuralApplyBlocker(low, consume) &&
                        !fullPlanShape &&
                        !hasDeclaredUncertainty(low) &&
                        !hasDeclaredNegation(low) &&
                        !hasConditionOrApproximationHedge(low) &&
                        !hasConditionalClause(low) &&
                        !hasHypotheticalOpener(low) &&
                        consume.parsed.regulation == null &&
                        consume.parsed.startMinutes == null &&
                        (
                            consume.parsed.sectors != null ||
                                Regex("""\d""").containsMatchIn(low)
                            )
                if (loneIncompleteSectorQuestion) {
                    lastEngaged = false
                } else {
                    lastEngaged = true
                    // B1: always surface unrecognized content words from the latest turn.
                    lastUnparsed = mergeUnparsed(
                        unparsedResidue(raw),
                        consume.parsed.unassignedQuantities + state.unassignedQuantities
                    )
                    lastUncovered = turnUncovered
                }
            }
        }

        if (!anchored) return null
        val quantityNote = state.unassignedQuantities.takeIf { it.isNotEmpty() }?.joinToString(" ")
        return DutyFold(
            state = state,
            shouldAnswer = lastEngaged,
            unparsedNote = mergeUnparsed(lastUnparsed, listOfNotNull(quantityNote)),
            mixedAsideNote = lastMixedAside,
            // R8.4: latest-turn uncovered only — session pending holds conversation memory.
            uncoveredNote = lastUncovered,
            lastRaw = turns.last()
        )
    }

    /**
     * R13-D3/D4/D5: persist digit/time-bearing turns into the conversation register so a later
     * duty summary can cite them — including when the turn is not last (fold walks full history).
     */
    private fun persistDigitBearingTurn(
        session: AletheiaDutySession,
        raw: String,
        consume: DutyConsumeResult,
        state: DutyState,
        isLast: Boolean
    ) {
        val hasDigit = Regex("""\d""").containsMatchIn(raw)
        if (!hasDigit) return
        val low = normalizedParameterText(raw)
        val unassigned = (consume.parsed.unassignedQuantities + state.unassignedQuantities)
            .distinct()
            .joinToString(" ")
            .takeIf { it.isNotBlank() }
        if (!unassigned.isNullOrBlank()) {
            session.rememberPriorUnassigned(unassigned)
        }
        // Applied duty instructions (full plan / field correction) are not "unused".
        // Other digit-bearing messages (questions, asides, lone clocks) stay citable.
        val fullPlan =
            consume.parsed.regulation != null &&
                consume.parsed.startMinutes != null &&
                consume.parsed.sectors != null
        // Trailing courtesy «?» on a complete plan still applies (gaca_1640 style).
        val courtesyQuestionOnFullPlan = raw.contains('?') && fullPlan
        // R33-1: last field + courtesy duty-limit ask («4 sectors, what is my duty limit?»)
        // that applied is not an unused question prior.
        val courtesyLimitOnAppliedField = raw.contains('?') &&
            isCourtesyLegalityAskOnPlan(low) &&
            !hasHypotheticalOpener(low) &&
            !consume.leftoverContent &&
            (
                consume.parsed.regulation != null ||
                    consume.parsed.startMinutes != null ||
                    consume.parsed.sectors != null
                )
        val bareOnly = Regex("""^\s*(?:\d{1,2}[:.]\d{2}|\d{1,4})\s*$""")
            .matches(low.trim())
        val bareAppliedAsField = bareOnly && (
            (consume.parsed.startMinutes != null &&
                (state.startMinutes == consume.parsed.startMinutes ||
                    state.currentMinutes == consume.parsed.startMinutes)) ||
                (consume.parsed.sectors != null && state.sectors == consume.parsed.sectors)
            )
        val looksApplied = isPrimarilyDutyInstruction(low, consume) &&
            (!raw.contains('?') || courtesyQuestionOnFullPlan || courtesyLimitOnAppliedField) &&
            consume.parsed.unassignedQuantities.isEmpty()
        when {
            bareOnly && !bareAppliedAsField -> {
                session.rememberPriorUnusedMessage(raw)
                session.rememberPriorUnassigned(raw.trim())
            }
            !looksApplied -> session.rememberPriorUnusedMessage(raw)
        }
        if (!isLast && state.unassignedQuantities.isNotEmpty()) {
            // Prevent a later complete plan from silently dropping prior unassigned state.
            state.unassignedQuantities.clear()
        }
    }

    /**
     * Letter tokens left after stripping the closed duty vocabulary (for summary notes).
     * Assigned digits/times are stripped here; unassigned ones are merged separately from
     * [DutyParsedInput.unassignedQuantities]. Conjunctions like "ma" / "but" / "però"
     * next to a correction are not listed as unparsed pieces.
     */
    /**
     * Identifier labels stripped only when they lead a typed id (A320 / AZ123).
     * R20: bare «tipo» is an approximation hedge — never drop it as an identifier lead,
     * or pending «tipo N settori» is masked and can re-arm confirm after a correction.
     */
    private val IDENTIFIER_LEAD_TOKEN = Regex(
        """^(?:flight|flights|volo|voli|aircraft|aeromobile|aereo|type|tail|registration|registrazione|fl)$""",
        RegexOption.IGNORE_CASE
    )

    /**
     * R21: once a leading «no / no scusa / no sorry / …» reject has been accepted as a clean
     * correction, those opener tokens are consumed — they must not linger as unrecognized
     * leftover that offers words-ack instead of confirm.
     */
    private fun stripConsumedRejectOpener(text: String): String {
        val low = normalizedParameterText(text)
        if (!isExplicitRejectThenCleanCorrection(low)) return text
        return Regex(
            """\bno\s*(?:[,.]?\s*(?:wait|aspetta|scusa|sorry))?[,.]?\s*""",
            RegexOption.IGNORE_CASE
        ).replaceFirst(text, " ")
    }

    /**
     * R59: unrecognized leftover = tokens NOT covered by an extracted-field span
     * (value + its one adjacent label) and NOT in the closed grammatical/courtesy set.
     * No list-based word subtraction — one function for all paths (incl. relative +1).
     */
    private fun unparsedResidue(text: String): String? {
        val tokens = uncoveredDutyTokens(text)
        return tokens.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }

    /**
     * R59 single coverage function: every letter token must either sit inside a covered
     * span (extracted value + its adjacent label, courtesy frame, another-sector phrase,
     * identifier) or belong to [SPAN_COVERAGE_GRAMMATICAL_TOKENS]. Uncovered = Point D /
     * never confirmable. One label covers one value; a second label or a label without
     * an adjacent value stays uncovered.
     */
    fun uncoveredDutyTokens(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val low = normalizeDutySurface(stripConsumedRejectOpener(text))
        val parsed = parseDutyInput(text)
        val covered = mutableListOf<IntRange>()
        collectExtractedDutyCoverageSpans(low, parsed, covered)
        // Content-free frames / relative +1 phrases as whole spans (not token lists).
        coverAllMatches(low, POLITE_REQUEST_FRAME_CUE, covered)
        coverAllMatches(low, COURTESY_RESIDUE_STRIP_CUE, covered)
        coverAllMatches(low, ANOTHER_SECTOR, covered)
        coverAllMatches(low, AMBIGUOUS_ANCORA_SOLO_SECTOR, covered)
        coverAllMatches(low, CONJUNCTION_FILLER, covered)
        coverAllMatches(low, ANOTHER_DUTY, covered)
        // Identifier lead + shape spans (incl. flight level «FL 350»).
        coverAllMatches(
            low,
            Regex(
                """(?i)\b(?:flight|volo|aircraft|aeromobile|aereo|type|tipo)\s+[a-z]{0,3}\s*\d[\w]*\b"""
            ),
            covered
        )
        coverAllMatches(
            low,
            Regex("""(?i)\b(?:fl\s*\d{2,3}|fl\d{2,3}|[a-z]{1,3}\d{1,4}[a-z]?)\b"""),
            covered
        )
        for (id in parsed.unusedIdentifiers) {
            coverLiteralToken(low, id, covered)
        }
        // Ask-frame legality labels when the turn is a calc/limit ask.
        if (DUTY_TURN_ASK_FRAME_CUE.containsMatchIn(low) || DUTY_INTENT.containsMatchIn(low)) {
            coverFirstMatch(
                low,
                Regex(
                    """\b(?:legality|legalit[aà]|legal|legale|regola|normativa|regulation)\b""",
                    RegexOption.IGNORE_CASE
                ),
                covered
            )
        }
        // R60b: «legality end time» / «end time» is covered only inside an explicit ask frame
        // («what is my legality end time?»). DUTY_INTENT matches every complete plan, so an
        // orphan «end time» after a plan stays uncovered (never confirmable).
        if (DUTY_TURN_ASK_FRAME_CUE.containsMatchIn(low)) {
            coverAllMatches(
                low,
                Regex(
                    """\blegality\s+end(?:s|ing)?(?:\s+time)?\b|\bend\s+time\b""",
                    RegexOption.IGNORE_CASE
                ),
                covered
            )
        }
        // Local-time qualifier («ora locale» / «local time») next to duty clocks.
        coverAllMatches(
            low,
            Regex("""\bora\s+locale\b|\blocal(?:\s+time)?\b""", RegexOption.IGNORE_CASE),
            covered
        )
        // Sector-correction frames («in totale», «in realtà», «actually total»).
        coverAllMatches(
            low,
            Regex(
                """\bin\s+totale\b|\bin\s+realt[aà]\b|\bactually(?:\s+total)?\b""",
                RegexOption.IGNORE_CASE
            ),
            covered
        )
        // Explicit incomplete start «report time TBD» — label+TBD stay attributed (ask start).
        coverAllMatches(
            low,
            Regex(
                """\b(?:report(?:ing)?|rpt|inizio|start)\s+(?:time\s+)?(?:tbd|tba|unknown)\b""",
                RegexOption.IGNORE_CASE
            ),
            covered
        )
        // R59: duty/servizio/fdp/turno/shift are never silent-covered just because they
        // sit next to a scheme or «my», and not merely because DUTY_INTENT sees scheme+fields.
        // Cover only: extracted value's adjacent label (START_LABEL / quantity loop),
        // ANOTHER_DUTY spans above, or an explicit calc/limit/check ask frame
        // («check duty limit», «max FDP», «qual è l'FDP»). Orphan «duty GACA report…»
        // stays uncovered (property).
        if (DUTY_TURN_ASK_FRAME_CUE.containsMatchIn(low)) {
            coverFirstMatch(
                low,
                Regex(
                    """\b(?:duty|servizio|fdp|turno|turni|shift|shifts)\b""",
                    RegexOption.IGNORE_CASE
                ),
                covered
            )
        }
        val out = mutableListOf<String>()
        for (m in LETTER_TOKEN_FINDER.findAll(low)) {
            val tok = m.value
            if (rangeFullyCovered(m.range, covered)) continue
            val lower = tok.lowercase()
            if (!tok.any { it.isLetter() }) continue
            if (tok.length < 2 && lower in SINGLE_LETTER_OK) continue
            if (lower in SPAN_COVERAGE_GRAMMATICAL_TOKENS) continue
            if (CONJUNCTION_FILLER.matches(lower)) continue
            // R59: bare flight/voli/aircraft leads are NOT innocent — only covered when
            // inside an identifier span (flight 123 / A320) already added above.
            if (IDENTIFIER_SHAPE.matches(tok) && tok.any { it.isDigit() }) continue
            out += lower
        }
        // Airport pairs never covered unless recognized as ROUTE inside parse — keep as tokens.
        // Hyphenated pairs may be one LETTER_TOKEN_FINDER miss; catch explicitly.
        for (m in AIRPORT_PAIR_CUE.findAll(low)) {
            if (rangeFullyCovered(m.range, covered)) continue
            val a = m.groupValues[1].lowercase()
            val b = m.groupValues[2].lowercase()
            // Recognized pairs become ROUTE in parseDutyInput surface — on this surface
            // they remain; still Point D when unattributed to a field (no route field).
            if (a !in out) out += a
            if (b !in out) out += b
        }
        // R60: every finish / landing / arrival / end clock is a field the calculation does
        // not use — always uncovered, even when an ask frame covered «end time» above.
        for ((tokenRaw, range) in dutyQuantities(low)) {
            val clean = tokenRaw.trim().replace(Regex("""\.+$"""), "")
            if (dutyClock(clean) == null) continue
            val before = low.substring(0, range.first)
            if (!Regex("""\b$DUTY_FINISH_LABEL\b$DUTY_SEPARATOR$""").containsMatchIn(before)) continue
            val label = Regex("""\b$DUTY_FINISH_LABEL\b""").findAll(before).lastOrNull()?.value
            out += (label ?: "finish").lowercase()
        }
        // R60: «check out» / «check-out» / «checkout» names the end of the duty: never
        // covered by the grammatical tokens «check» and «out».
        CHECK_OUT_CUE.find(low)?.let { out += "check out" }
        return out.distinct()
    }

    // R60b: also «checking out», «checked out», Unicode dashes from phone keyboards and «check_out».
    private val CHECK_OUT_CUE = Regex(
        """\bcheck(?:ing|ed)?[\s\-\u2010-\u2015_]*out\b""",
        RegexOption.IGNORE_CASE
    )

    private val LETTER_TOKEN_FINDER = Regex(
        """[A-Za-zÀ-ÿ]+(?:[''][A-Za-zÀ-ÿ]+)?|\d[\w.:]*""",
        RegexOption.IGNORE_CASE
    )

    /**
     * R59 closed grammatical / courtesy set — NO duty-turn, time-of-day, place, or
     * flight-phase words (finish/landing/arrival/duty/report/morning/today/…).
     */
    internal val SPAN_COVERAGE_GRAMMATICAL_TOKENS: Set<String> = setOf(
        "at", "alle", "al", "allo", "alla", "ai", "agli", "is", "was", "are", "be", "will", "to",
        "and", "e", "or", "o", "oppure",
        "in", "with", "con", "di", "del", "della", "dei", "delle", "listen", "senti", "allora",
        "ciao", "hi", "hey", "hello", "salve", "please", "pls", "grazie", "thanks", "eccomi",
        "scusa", "scusi", "sorry", "devo", "work", "out", "figure", "much", "left", "remaining",
        "have", "has", "resta", "rimane", "rimasti", "avanza", "my", "mio", "mia", "check",
        "checking", "calculate", "calculating", "calcola", "calcolare", "calcolami", "calcolate",
        "controlla", "controllare", "controllami", "controlli", "controllo", "ck", "want",
        "voglio", "compute", "run", "make", "set", "change", "cambia", "switch", "imposta",
        "metti", "porta", "portalo", "passa", "torna", "usa", "use", "anzi", "maximum", "max",
        "massimo", "massima", "periodo", "another", "new", "different", "nuovo", "nuova",
        "altro", "altra", "un", "una", "one", "single", "singolo", "singola", "actually",
        "wrong", "aspetta", "wait", "instead", "invece", "posso", "fare", "faccio", "fai",
        "aggiungere", "add", "do", "doing", "can", "could", "would", "should", "i", "im",
        "whats", "were", "dont", "what", "qual", "quale", "il", "la", "lo", "le", "how",
        "long", "longest", "shortest", "quanto", "still", "need", "needed", "manca", "per",
        "a", "an", "the", "of", "è", "e'", "se", "mi", "me", "also", "anche", "solo", "sola",
        "only", "base", "reference", "riferimento", "può", "puo", "durare", "ho", "hai", "ha",
        "they", "them", "their", "we", "us", "you", "he", "she", "it", "ask", "asked",
        "asking", "if", "when", "whether", "many", "quanti", "quante", "more", "precisely",
        "then", "after", "before", "that", "this", "those", "these", "under", "sotto", "from",
        "for", "by", "on", "aletheia", "cannot", "correggi", "correction", "correzione", "sono",
        "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven",
        "twelve", "due", "tre", "quattro", "cinque", "sei", "sette", "otto", "nove", "dieci",
        "undici", "dodici", "buongiorno", "buonasera", "good", "tell", "dimmi", "dici", "say",
        "says", "vorrei", "puoi", "serve", "servono", "regarding", "riguardo", "concerning",
        "info", "information", "informazioni", "details", "dettagli", "thank", "thx", "prego",
        "favore", "allowed", "allow", "permesso", "limite", "limit", "limits", "limiti",
        "following", "seguente", "here", "ecco", "below", "above", "just", "consider",
        "considering", "ok", "okay", "rewrite", "riscrivo", "get", "got", "runs", "kindly",
        "calcoli", "local", "locale", "locali", "loc", "lt", "changed", "am", "pm", "utc",
        "gmt", "z", "cet", "cest", "est", "edt", "pst", "pdt", "hours", "hour", "hrs", "hr",
        "minutes", "minute", "minuti", "h", "ore", "total", "totale", "totali", "totatl",
        "altogether", "complessivamente", "legality", "legalita", "legalità", "legal",
        "legale", "regola", "normativa", "regulation", "lfdp"
    )

    private fun coverAllMatches(text: String, rx: Regex, covered: MutableList<IntRange>) {
        rx.findAll(text).forEach { covered += it.range }
    }

    private fun coverFirstMatch(text: String, rx: Regex, covered: MutableList<IntRange>) {
        rx.find(text)?.let { covered += it.range }
    }

    private fun coverLiteralToken(text: String, literal: String, covered: MutableList<IntRange>) {
        if (literal.isBlank()) return
        val rx = Regex("""\b${Regex.escape(literal)}\b""", RegexOption.IGNORE_CASE)
        coverFirstMatch(text, rx, covered)
    }

    private fun rangeFullyCovered(range: IntRange, covered: List<IntRange>): Boolean {
        if (range.isEmpty()) return true
        var pos = range.first
        while (pos <= range.last) {
            val hit = covered.firstOrNull { pos in it } ?: return false
            pos = hit.last + 1
        }
        return true
    }

    private fun mergeCover(covered: MutableList<IntRange>, a: Int, b: Int) {
        if (a > b) return
        covered += a..b
    }

    /**
     * Cover extracted regulation / start / sectors / current / finish as value+one-label spans.
     */
    private fun collectExtractedDutyCoverageSpans(
        low: String,
        parsed: DutyParsedInput,
        covered: MutableList<IntRange>
    ) {
        when (parsed.regulation) {
            "gaca" -> {
                coverFirstMatch(
                    low, Regex("""\b(?:gaca|gace)\b""", RegexOption.IGNORE_CASE), covered
                )
                // «Regulation Gace» — the word Regulation labels the scheme.
                coverFirstMatch(
                    low,
                    Regex("""\b(?:regulation|normativa|regolamento)\b""", RegexOption.IGNORE_CASE),
                    covered
                )
            }
            "easa" -> {
                coverFirstMatch(
                    low,
                    Regex("""\b(?:easa(?:\s*ftl)?|eu\s*ftl)\b""", RegexOption.IGNORE_CASE),
                    covered
                )
                // «ftl» alone next to easa already covered by easa\s*ftl; bare ftl with easa:
                if (Regex("""\beasa\b""", RegexOption.IGNORE_CASE).containsMatchIn(low)) {
                    coverFirstMatch(low, Regex("""\bftl\b""", RegexOption.IGNORE_CASE), covered)
                }
            }
            "far117" -> coverFirstMatch(
                low,
                Regex("""\b(?:far\s*117|far117|part\s*117)\b""", RegexOption.IGNORE_CASE),
                covered
            )
        }
        val usedLabelStarts = mutableSetOf<Int>()
        // Assigned quantities: cover each DUTY_QUANTITY whose value matches an attributed field,
        // pairing with at most one adjacent label.
        val quantities = dutyQuantities(low)
        val unassigned = parsed.unassignedQuantities.map { it.lowercase() }.toSet()
        for ((tokenRaw, range) in quantities) {
            val token = tokenRaw.trim().lowercase().replace(Regex("""\.+$"""), "")
            if (token in unassigned) continue // stay uncovered (Point D / cite)
            val clockMins = dutyClock(tokenRaw.trim().replace(Regex("""\.+$"""), ""))
            val sectorNum = token.toIntOrNull()?.takeIf { it in 1..12 }
            val before = low.substring(0, range.first)
            val after = low.substring(range.last + 1)
            var pairedLabel: IntRange? = null
            val afterOrigin = range.last + 1
            when {
                clockMins != null && parsed.startMinutes == clockMins -> {
                    pairedLabel = findAdjacentUnusedLabel(
                        before, after, afterOrigin, START_LABEL_WORD_RX, usedLabelStarts
                    )
                }
                clockMins != null && parsed.currentMinutes == clockMins -> {
                    pairedLabel = findAdjacentUnusedLabel(
                        before, after, afterOrigin, NOW_LABEL_WORD_RX, usedLabelStarts
                    )
                }
                sectorNum != null && parsed.sectors == sectorNum -> {
                    pairedLabel = findAdjacentUnusedLabel(
                        before, after, afterOrigin, SECTOR_LABEL_WORD_RX, usedLabelStarts
                    )
                }
                Regex("""\b$DUTY_FINISH_LABEL\b$DUTY_SEPARATOR$""").containsMatchIn(before) -> {
                    // R60: a finish / landing / arrival clock is NOT used by the calculation.
                    // Data the calculation ignores is not understood: neither the label nor the
                    // value is covered, so the turn stays Point D (never confirmable).
                    continue
                }
                else -> {
                    // Other assigned quantity (reg number, identifier digit) — cover value only.
                }
            }
            covered += range
            pairedLabel?.let {
                usedLabelStarts += it.first
                covered += it
                // Cover separator words between label and value when they sit between.
                if (it.last < range.first) {
                    mergeCover(covered, it.last + 1, range.first - 1)
                } else if (range.last < it.first) {
                    mergeCover(covered, range.last + 1, it.first - 1)
                }
            }
        }
        // Start/sector/now labels with unassigned adjacent attempt (or-alts, 0 sectors,
        // bare hour) — cover ONE label next to an unassigned quantity so the label itself
        // is not Point D, and cover the separator gap («time», spaces) between them.
        if (parsed.unassignedQuantities.isNotEmpty()) {
            for ((tokenRaw, range) in quantities) {
                val token = tokenRaw.trim().lowercase().replace(Regex("""\.+$"""), "")
                if (token !in unassigned) continue
                val before = low.substring(0, range.first)
                val after = low.substring(range.last + 1)
                val afterOrigin = range.last + 1
                val startLab = findAdjacentUnusedLabel(
                    before, after, afterOrigin, START_LABEL_WORD_RX, usedLabelStarts
                )
                val nowLab = findAdjacentUnusedLabel(
                    before, after, afterOrigin, NOW_LABEL_WORD_RX, usedLabelStarts
                )
                val sectorLab = findAdjacentUnusedLabel(
                    before, after, afterOrigin, SECTOR_LABEL_WORD_RX, usedLabelStarts
                )
                (startLab ?: nowLab ?: sectorLab)?.let {
                    usedLabelStarts += it.first
                    covered += it
                    covered += range
                    if (it.last < range.first) {
                        mergeCover(covered, it.last + 1, range.first - 1)
                    } else if (range.last < it.first) {
                        mergeCover(covered, range.last + 1, it.first - 1)
                    }
                }
            }
        }
        // Bare start without label when scheme+sectors attributed a lone clock.
        if (parsed.startMinutes != null) {
            val want = "%02d:%02d".format(parsed.startMinutes!! / 60, parsed.startMinutes!! % 60)
            // Already covered via quantity loop when clock matched; if not, cover first matching clock.
            val clockRx = Regex(
                """\b0?${parsed.startMinutes!! / 60}\s*[:.]\s*${"%02d".format(parsed.startMinutes!! % 60)}\b""" +
                    """|\b${"%02d".format(parsed.startMinutes!! / 60)}${"%02d".format(parsed.startMinutes!! % 60)}\b""",
                RegexOption.IGNORE_CASE
            )
            val already = covered.any { c ->
                clockRx.find(low)?.range?.let { rangeFullyCovered(it, listOf(c)) } == true
            }
            if (!already) {
                coverFirstMatch(low, clockRx, covered)
            }
            // Ownership / «duty start» compound already handled by START_LABEL; cover «time» only
            // when it sits inside a covered start-label separator (via mergeCover above).
            want // keep unused warning quiet
        }
    }

    private val START_LABEL_WORD_RX = Regex(
        // Prefer long compounds so «report start time» / «started duty» cover as one label
        // (gap sep alone cannot bridge «start» between report and time, or «duty» after started).
        """\b(?:local\s+)?(?:duty(?:\s+(?:start|starts|started)(?:\s+time)?)?|""" +
            """report(?:ing)?(?:\s+start(?:ed|s|ing)?)?(?:\s+time)?|rpt|riporto|""" +
            """presentaz(?:ione)?(?:\s+(?:serale|mattina|pomeridiana))?|""" +
            """start(?:ed|s|ing)?(?:\s+(?:duty|servizio|time))?|inizio(?:\s+servizio)?|iniziat[oa]|""" +
            """presentation|presentarmi|ora\s+di\s+presentazione)\b""",
        RegexOption.IGNORE_CASE
    )
    private val NOW_LABEL_WORD_RX = Regex(
        """\b(?:now|current(?:\s*time)?|adesso|ora\s+attuale|""" +
            """ora(?!\s+(?:locale|di\s+presentazione|di\s+inizio|di\s+report)))\b""",
        RegexOption.IGNORE_CASE
    )
    private val SECTOR_LABEL_WORD_RX = Regex(
        """\b(?:sectors?|segments?|seg|legs?|tratt[ae]|tapp[ae]|settor[ei]|flights|voli)\b""",
        RegexOption.IGNORE_CASE
    )
    private val FINISH_LABEL_WORD_RX = Regex(
        """\b(?:(?:planned\s+)?(?:finish|end)|landing|arrival|arrivo|fine|termine)\b""",
        RegexOption.IGNORE_CASE
    )

    private fun findAdjacentUnusedLabel(
        before: String,
        after: String,
        afterOrigin: Int,
        labelRx: Regex,
        usedStarts: Set<Int>
    ): IntRange? {
        val sepGap = Regex(
            """[\s:=]*(?:(?:time|times|at|alle|is|was|are|ore|will|be|changed|to|now|""" +
                """è|e'|e’|e|""" +
                """serale|mattina|pomeridiana|evening|morning|afternoon|local|locale|""" +
                """gaca|gace|easa(?:\s*ftl)?|far(?:\s*117)?|far117|part(?:\s*117)?|ftl|""" +
                """total|totale|totali|totatl|altogether|complessivamente)\s*)*[\s:=]*"""
        )
        // Prefer label immediately AFTER the value («2 sectors» / «2 tratte»).
        run {
            val lead = Regex("""^[\s:=]*""").find(after)
            val leadLen = lead?.value?.length ?: 0
            val rest = after.substring(leadLen)
            val hit = labelRx.find(rest) ?: return@run
            // Must start at the first non-separator character.
            if (hit.range.first != 0) return@run
            val absStart = afterOrigin + leadLen + hit.range.first
            if (absStart in usedStarts) return@run
            return absStart..(absStart + hit.value.length - 1)
        }
        // Label immediately before the value («report 07:10» / «sectors: 2»).
        val beforeHits = labelRx.findAll(before).toList()
        for (hit in beforeHits.asReversed()) {
            val absStart = hit.range.first
            if (absStart in usedStarts) continue
            val gap = before.substring(hit.range.last + 1)
            if (gap.length <= 48 && sepGap.matches(gap)) {
                return hit.range
            }
        }
        return null
    }

    private fun coverOneDutyTurnNounLabel(
        low: String,
        parsed: DutyParsedInput,
        covered: MutableList<IntRange>
    ) {
        val rx = Regex(
            """\b(?:duty|servizio|fdp|turno|turni|shift|shifts)\b""",
            RegexOption.IGNORE_CASE
        )
        // Prefer noun adjacent to attributed regulation / ownership / ask frame.
        val preferred = Regex(
            """\b(?:gaca|gace|easa|far|faa|far117)\s+(?:duty|servizio|fdp|turno|shift)\b""" +
                """|\b(?:duty|servizio|fdp|turno|shift)\s+(?:under\s+)?(?:gaca|gace|easa|far|faa|far117)\b""" +
                """|\b(?:my|mio|mia|il\s+mio|la\s+mia)\s+(?:duty|servizio|fdp|turno|shift)\b""" +
                """|\b(?:duty|servizio|fdp|turno|shift)\s+(?:start|report|inizio|presentazione)\b""" +
                """|\b(?:new|nuovo|nuova|another|altro|altra)\s+(?:duty|servizio|turno|shift)\b""",
            RegexOption.IGNORE_CASE
        )
        preferred.find(low)?.let { m ->
            // Cover only the turn noun inside the preferred match.
            rx.find(m.value)?.let { noun ->
                val abs = (m.range.first + noun.range.first)..(m.range.first + noun.range.last)
                covered += abs
                return
            }
        }
        if (DUTY_TURN_ASK_FRAME_CUE.containsMatchIn(low) || DUTY_INTENT.containsMatchIn(low)) {
            coverFirstMatch(low, rx, covered)
            if (parsed.regulation == "easa") {
                coverFirstMatch(low, Regex("""\bftl\b""", RegexOption.IGNORE_CASE), covered)
            }
        }
    }

    /**
     * True when a duty-turn noun labels extracted fields or a calc/limit/check ask —
     * never for a bare trailing turn-word on a complete plan with no ask frame.
     */
    private fun dutyTurnNounIsAttributedLabel(
        originalLow: String,
        parsed: DutyParsedInput
    ): Boolean {
        // «nuovo turno» / «new duty» / «another duty» — the turn noun labels the new duty ask.
        if (ANOTHER_DUTY.containsMatchIn(originalLow)) return true
        val hasFields = parsed.regulation != null ||
            parsed.startMinutes != null ||
            parsed.sectors != null ||
            parsed.currentMinutes != null ||
            parsed.issues.isNotEmpty()
        if (!hasFields) {
            // Follow-up calc/limit/check asks («Max FDP?», «calcolare il duty») — the noun
            // labels the open plan being asked about.
            return DUTY_TURN_ASK_FRAME_CUE.containsMatchIn(originalLow)
        }
        if (DUTY_TURN_ASK_FRAME_CUE.containsMatchIn(originalLow)) return true
        // «GACA duty» / «duty under EASA» — noun adjacent to the attributed regulation.
        if (DUTY_TURN_REG_ADJACENT_CUE.containsMatchIn(originalLow)) return true
        // Ownership label before fields («my duty», «il mio servizio») with extracted data.
        if (DUTY_TURN_OWNERSHIP_CUE.containsMatchIn(originalLow)) return true
        return false
    }

    /** Calc / limit / check frames that make duty-turn nouns labels, not Point-D extras. */
    private val DUTY_TURN_ASK_FRAME_CUE = Regex(
        """\b(?:""" +
            """check|checking|calculate|calculating|calcola|calcolare|calcolami|calcoli|""" +
            """controlla|controllare|controllami|compute|work\s+out|figure\s+out|""" +
            """max|maximum|massimo|massima|longest|shortest|limit|limits|limite|limiti|""" +
            """allowed|allow|permesso|quanto|quante|qual|quale|what'?s|what\s+is|""" +
            """left|remaining|resta|rimane|rimasti|avanza|longest|fdp\s*\?|""" +
            """legality|legalit[aà]|sono\s+in\s+regola|in\s+regola|regola""" +
            """)\b""",
        RegexOption.IGNORE_CASE
    )
    private val DUTY_TURN_REG_ADJACENT_CUE = Regex(
        """\b(?:gaca|gace|easa|far|faa|far117)\s+(?:duty|servizio|fdp|turno|shift)\b""" +
            """|\b(?:duty|servizio|fdp|turno|shift)\s+(?:under\s+)?(?:gaca|gace|easa|far|faa|far117)\b""",
        RegexOption.IGNORE_CASE
    )
    private val DUTY_TURN_OWNERSHIP_CUE = Regex(
        """\b(?:my|mio|mia|il\s+mio|la\s+mia)\s+(?:duty|servizio|fdp|turno|shift)\b""" +
            """|\b(?:duty|servizio|fdp|turno|shift)\s+(?:start|report|inizio|presentazione)\b""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Surface normalization for friction categories (R7.3): scheme colons, separator hyphens,
     * rewrite prefixes already stripped by the caller.
     */
    private fun normalizeDutySurface(text: String): String {
        var s = normalizedParameterText(text).replace("\"", " ")
        // R9.3: expand English contractions to full forms first.
        s = Regex("""\bi'll\b""", RegexOption.IGNORE_CASE).replace(s, "i will")
        s = Regex("""\bi'd\b""", RegexOption.IGNORE_CASE).replace(s, "i would")
        s = Regex("""\bwhat's\b""", RegexOption.IGNORE_CASE).replace(s, "what is")
        // R24: «it's N sectors» → «it is N sectors» (generic ' joiner would leave «its»).
        s = Regex("""\bit's\b""", RegexOption.IGNORE_CASE).replace(s, "it is")
        s = Regex("""\bthats\b""", RegexOption.IGNORE_CASE).replace(s, "that is")
        s = Regex("""\bwon't\b""", RegexOption.IGNORE_CASE).replace(s, "will not")
        s = Regex("""\bcan't\b""", RegexOption.IGNORE_CASE).replace(s, "cannot")
        s = Regex("""\bdon't\b""", RegexOption.IGNORE_CASE).replace(s, "do not")
        // R34-2: possessive day forms in courtesy openers («today's duty» / «todays duty»).
        // Fold before the generic apostrophe joiner so residue is the closed vocab word «today».
        s = Regex("""\btoday's\b""", RegexOption.IGNORE_CASE).replace(s, "today")
        // Italian elision: drop the elided article; keep the following word as its own token
        // ("un'altra" → "altra", "l'ora" → "ora", "nell'fdp" → "fdp") — never "unaltra".
        s = Regex(
            """\b(l|d|dell|nell|sull|all|c|un|quest|codest)'([a-z0-9]+)""",
            RegexOption.IGNORE_CASE
        ).replace(s) { " ${it.groupValues[2]} " }
        // Remaining ASCII apostrophe contractions (keep spaced letters untouched).
        s = Regex("""\b([a-z]+)'([a-z]+)\b""").replace(s) { "${it.groupValues[1]}${it.groupValues[2]}" }
        // R34-2: typed «todays» (no apostrophe) or joiner output → closed vocab «today».
        s = Regex("""\btodays\b""", RegexOption.IGNORE_CASE).replace(s, "today")
        // "GACA:" / "EASA FTL:" — colon after scheme is punctuation, not content.
        s = Regex("""\b(gaca|gace|easa(?:\s*ftl)?|far\s*117|far117|part\s*117)\s*:""")
            .replace(s) { "${it.groupValues[1]} " }
        // Hyphens / slashes used as separators between clauses (not inside HH:MM).
        s = Regex("""\s+[-–—]\s+""").replace(s, " ")
        s = Regex("""\s+/\s+""").replace(s, " ")
        // R19-5: spoken clocks → HH:MM before the quantity walker.
        s = rewriteSpokenClocks(s)
        // R9.4 / R14-7 / R15-1/9 / R16-1 / R17-E: number-words next to sector labels → digits
        // ("three sectors", "single sector", "un settore", "una sola tratta").
        // Never rewrite when an increment cue is on either side of the sector noun —
        // that stays relative +1 ("one sector more", "un settore in più").
        s = Regex(
            """\b($NUMBER_WORD_ALT)(?:\s+(?:solo|sola|only|singolo|singola))?\s+""" +
                """(?=(?:sectors?|legs?|settor[ei]|tratt[ae]|flights?|voli?)\b)""",
            RegexOption.IGNORE_CASE
        ).replace(s) { m ->
            val before = s.substring(0, m.range.first).takeLast(48)
            val afterEnd = (m.range.last + 1 + 48).coerceAtMost(s.length)
            val after = s.substring(m.range.last + 1, afterEnd)
            val near = "$before ${m.value} $after"
            if (RELATIVE_INCREMENT_CUE.containsMatchIn(near)) return@replace m.value
            if (AMBIGUOUS_ANCORA_SOLO_SECTOR.containsMatchIn(near)) return@replace m.value
            val n = NUMBER_WORDS[m.groupValues[1].lowercase()] ?: return@replace m.value
            "$n "
        }
        // "sectors to four" / "settori a quattro" → "sectors 4" (to/a stripped for the walker).
        s = Regex(
            """\b((?:sectors?|legs?|settor[ei]|tratt[ae]|flights?|voli?)\s+)(?:(?:to|a|ad)\s+)?($NUMBER_WORD_ALT)\b""",
            RegexOption.IGNORE_CASE
        ).replace(s) { m ->
            val before = s.substring(0, m.range.first).takeLast(48)
            val afterEnd = (m.range.last + 1 + 48).coerceAtMost(s.length)
            val after = s.substring(m.range.last + 1, afterEnd)
            val near = "$before ${m.value} $after"
            if (RELATIVE_INCREMENT_CUE.containsMatchIn(near)) return@replace m.value
            val n = NUMBER_WORDS[m.groupValues[2].lowercase()] ?: return@replace m.value
            "${m.groupValues[1]}$n"
        }
        // R17-E / R18-3: keep the sector label when rewriting porta/switch/set — never leave a
        // bare digit that would be asked as start-vs-sectors. Skip when uncertainty cues are
        // present («somehow», «I guess», «in qualche modo») so residue stays and values do not apply.
        if (!UNCERTAINTY_CUE.containsMatchIn(s)) {
            s = Regex(
                """\bporta\s+(?:i\s+)?(?:settori|tratte)\s+(?:a\s+)?(\d+)\b""",
                RegexOption.IGNORE_CASE
            ).replace(s) { "${it.groupValues[1]} settori" }
            s = Regex(
                """\b(?:switch|set|imposta)\s+(?:(?:the\s+|i\s+)?(?:sectors?|legs?|settori|tratte)\s+)?(?:to\s+|a\s+)?(\d+)\b""",
                RegexOption.IGNORE_CASE
            ).replace(s) { "${it.groupValues[1]} sectors" }
            // R9.5: correction intros with a clear field are not pending words.
            s = CORRECTION_FIELD_INTRO.replace(s, " ")
        }
        return s
    }

    /**
     * R19-5: rewrite spoken clock forms to HH:MM so the quantity walker can assign them.
     * Bare digit hours without ore/o'clock/am/pm/mattina/sera stay non-clocks.
     */
    private fun rewriteSpokenClocks(text: String): String {
        var s = text
        // «6 o'clock» / «6 oclock» (apostrophe already folded).
        s = Regex("""\b(\d{1,2})\s*o'?clock\b""", RegexOption.IGNORE_CASE).replace(s) { m ->
            val h = m.groupValues[1].toIntOrNull() ?: return@replace m.value
            if (h !in 0..23) return@replace m.value
            "%02d:00".format(h)
        }
        // «ore 6» / «ora 6» → 06:00 (not «ora 11:00» which already has minutes).
        s = Regex(
            """\b(?:ore|ora)\s+(\d{1,2})\b(?!\s*[:.]\d)""",
            RegexOption.IGNORE_CASE
        ).replace(s) { m ->
            val h = m.groupValues[1].toIntOrNull() ?: return@replace m.value
            if (h !in 0..23) return@replace m.value
            "%02d:00".format(h)
        }
        // «alle 6 di mattina» → 06:00
        s = Regex(
            """\balle\s+(\d{1,2})\s+di\s+mattina\b""",
            RegexOption.IGNORE_CASE
        ).replace(s) { m ->
            val h = m.groupValues[1].toIntOrNull() ?: return@replace m.value
            if (h !in 0..23) return@replace m.value
            "%02d:00".format(h)
        }
        // «alle 6 di sera» → 18:00 (1–11 → +12; 12 stays 12).
        s = Regex(
            """\balle\s+(\d{1,2})\s+di\s+sera\b""",
            RegexOption.IGNORE_CASE
        ).replace(s) { m ->
            val h = m.groupValues[1].toIntOrNull() ?: return@replace m.value
            if (h !in 0..23) return@replace m.value
            val out = when {
                h in 1..11 -> h + 12
                else -> h
            }
            "%02d:00".format(out)
        }
        // «6am» / «6 am» (bare hour only — never rewrite «07:10 am» minutes).
        s = Regex(
            """(?<![:\d])\b(\d{1,2})\s*([ap])\.?m\.?\b""",
            RegexOption.IGNORE_CASE
        ).replace(s) { m ->
            val h = m.groupValues[1].toIntOrNull() ?: return@replace m.value
            if (h !in 1..12) return@replace m.value
            val ap = m.groupValues[2].lowercase()
            val hour = h % 12 + if (ap == "p") 12 else 0
            "%02d:00".format(hour)
        }
        return s
    }

    /**
     * R13 point 8: «N legs/sectors planned» is a sector label, not an uncovered factor.
     * Bare «planned» / «pianificat…» elsewhere still counts as duty-factor prose.
     */
    private fun isSectorCountPlannedLabel(low: String, match: MatchResult): Boolean {
        val token = match.value.lowercase()
        if (token != "planned" && !token.startsWith("pianificat")) return false
        val start = (match.range.first - 40).coerceAtLeast(0)
        val end = (match.range.last + 24).coerceAtMost(low.length)
        val window = low.substring(start, end)
        return Regex(
            """\d+\s+(?:sectors?|legs?|settori|tratte)\s+(?:planned|pianificat\w*)""" +
                """|(?:planned|pianificat\w*)\s+\d+\s+(?:sectors?|legs?|settori|tratte)""" +
                """|(?:sectors?|legs?)\s*\([^)]*(?:flown|planned)""" +
                """|(?:planned|pianificat\w*)\s+(?:finish|end|landing|arrival|fine|termine)""" +
                """|(?:finish|end|landing|arrival|fine|termine)\s+(?:planned|pianificat\w*)""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(window)
    }

    /**
     * R10 / R59: strong uncovered FTL factors that must park even on a food/app mix.
     * Soft DUTY_FACTOR_PROSE alone («crew», «rest», «planned») is not enough.
     */
    fun hasStrongUncoveredFactorCue(prompt: String): Boolean {
        val low = normalizedParameterText(prompt)
        if (low.isBlank()) return false
        if (detectUncoveredFactor(low) != null) return true
        if (FACTOR_ABBREV_CUE.containsMatchIn(low)) return true
        if (Regex("""\brinforzat\w*\b""", RegexOption.IGNORE_CASE).containsMatchIn(low)) {
            return true
        }
        if (!AMBIGUOUS_FACTOR_ABBREV_CUE.containsMatchIn(low)) return false
        return hasFtlSchemeOrDutyFields(low) || DUTY_INTENT.containsMatchIn(low) ||
            isAloneAmbiguousFactorAbbrevs(low)
    }

    private fun dutyFactorProseMatches(low: String): List<MatchResult> =
        DUTY_FACTOR_PROSE.findAll(low).filterNot {
            isSectorCountPlannedLabel(low, it) || isRelativeIncrementFactorToken(low, it)
        }.toList()

    /**
     * R16-1: «extra» / «more» inside a complete relative +1 cue are increment markers,
     * not uncovered duty factors.
     */
    private fun isRelativeIncrementFactorToken(low: String, match: MatchResult): Boolean {
        val token = match.value.lowercase()
        if (token != "extra" && token != "more") return false
        return ANOTHER_SECTOR.containsMatchIn(low)
    }

    /** True when the text names a duty-factor family that must block (R7.1). */
    /**
     * R36 / R10: after an emergency wipe, keep only the recognized uncovered-factor cue
     * (standby / reperibilità / …) stripped of emergency tokens — never the smoke/fire text.
     */
    fun survivingRecognizedFactorAfterEmergency(prompt: String): String? {
        val low = normalizedParameterText(prompt)
        if (low.isBlank() || !hasBlockingDutyFactorCue(prompt)) return null
        // R47-B4: only true uncovered FTL factors (standby/reperibilità/…) survive an
        // emergency wipe — never emergency prose mis-matched as duty-factor leftovers.
        return detectUncoveredFactor(low)
    }

    /**
     * R36 / R10: soft invented leftovers (e.g. «zzz», «plimworth») from an emergency mix,
     * for one-time citation after the hard boundary. Emergency stems and duty/FTL tokens
     * are never returned.
     */
    fun softLeftoverAfterEmergencyStrip(prompt: String): String? {
        val low = normalizedParameterText(prompt)
        if (low.isBlank()) return null
        var stripped = low
        // Drop direct-hazard / icing / shorthand emergency tokens.
        stripped = Regex(
            """\b(?:smoke|fumes?|fumi|fumo|vapori|fire|fuoco|incendio|burning|bruciato|""" +
                """mayday|decompress\w*|depressur\w*|icing|ghiaccio|givrage|ghiacciamento|""" +
                """cabin|cabina|cockpit|odore|smell|engine|motore|hydraulic\w*|idraulic\w*|""" +
                """carburante|fuel|carrello|gear|pressione|pressure|prossione|olio|oil|""" +
                // R37: strip loss/failure predicates so «perdita idraulica» leaves no soft leftover.
                """perdita|perdendo|perde|losing|lost|loss|leak(?:ing)?|failure|failed|""" +
                """guasto|avaria|maschere|masks?|discesa|descent|emegrenza|emergenza|emergency|""" +
                """esce|escaping|""" +
                // R41-R5/R6: flight-control surfaces + jam predicates leave no soft leftover.
                """elevator|rudder|ailerons?|flaps?|slats?|spoilers?|trim|stabilis?er|""" +
                """equilibratore|timone|alettoni?|ipersostentatori?|""" +
                """jammed|stuck|frozen|bloccati|bloccato|bloccate|nose|cruise)\b""",
            RegexOption.IGNORE_CASE
        ).replace(stripped, " ")
        stripped = UNCOVERED_FACTOR_CUE.replace(stripped, " ")
        stripped = DUTY_FACTOR_PROSE.replace(stripped, " ")
        // Drop duty / FTL field vocabulary so report/sectors times never become «unused».
        stripped = Regex(
            """\b(?:gaca|gace|easa|far\s*117|far117|part\s*117|ftl|report|inizio|start|""" +
                """sectors?|legs?|settori|tratte|duty|servizio|presentazione|presentation|""" +
                """and|e|ed|di|in|the|a|un|una|sono|with|plus)\b""",
            RegexOption.IGNORE_CASE
        ).replace(stripped, " ")
        stripped = Regex("""\b\d{1,4}([:.]\d{2})?\b""").replace(stripped, " ")
        // Strip punctuation so «zxq9339wy,» still counts as an invented leftover token.
        val factorAbbrevs = setOf("dh", "res", "rst", "wcl", "aug", "augm")
        val leftover = stripped.split(Regex("""\s+"""))
            .map { it.trim().lowercase().replace(Regex("""^[^a-z0-9]+|[^a-z0-9]+$"""), "") }
            .filter { tok ->
                // Keep invented leftovers (zzz, plimworth, zxq1234wy) and short factor
                // abbrevs (dh/res/…) — letters required; drop pure numbers / emergency tokens.
                val longEnough = tok.length >= 3 || tok in factorAbbrevs
                longEnough &&
                    tok.any { ch -> ch.isLetter() } &&
                    Regex("""^[a-z0-9]+$""").matches(tok) &&
                    !tok.all { ch -> ch.isDigit() } &&
                    !AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent(tok)
            }
            .distinct()
            .joinToString(" ")
            .trim()
        return leftover.takeIf { it.isNotBlank() }
    }

    /**
     * R37-F / R10: true when [softLeftoverAfterEmergencyStrip] still contains invented
     * tokens (zzz / plimworth / zxq…) rather than only procedural stopwords from a how-to
     * ask («what should I do right now»). Invented residue must not silent-Confirm.
     */
    fun isInventedSoftLeftover(softLeftover: String?): Boolean {
        if (softLeftover.isNullOrBlank()) return false
        val stop = setOf(
            "what", "should", "would", "could", "right", "now", "do", "does", "did",
            "if", "there", "is", "are", "was", "were", "my", "me", "please", "about",
            "how", "when", "where", "why", "who", "which", "this", "that", "then",
            "have", "has", "had", "will", "can", "may", "must", "need", "needed",
            "just", "also", "only", "still", "very", "much", "more", "some", "any",
            "cosa", "fare", "devo", "ora", "adesso", "se", "cè", "ce", "ho", "hai",
            "abbiamo", "perché", "perche", "come", "quando", "dove"
        )
        return softLeftover.split(Regex("""\s+""")).any { tok ->
            val t = tok.trim().lowercase()
            t.length >= 3 && t !in stop
        }
    }

    fun hasBlockingDutyFactorCue(prompt: String): Boolean {
        val low = normalizedParameterText(prompt)
        if (dutyFactorProseMatches(low).isNotEmpty() || detectUncoveredFactor(low) != null) return true
        if (FACTOR_ABBREV_CUE.containsMatchIn(low)) return true
        // R7.5: letter-spaced factor obfuscation («s p l i t duty») still blocks.
        if (residueHasSpacedFactorObfuscation(low)) return true
        if (!AMBIGUOUS_FACTOR_ABBREV_CUE.containsMatchIn(low)) return false
        return hasFtlSchemeOrDutyFields(low) || DUTY_INTENT.containsMatchIn(low) ||
            isAloneAmbiguousFactorAbbrevs(low)
    }

    /**
     * R14 / R19-R1 single entry: never apply from a recognised *substring* inside a larger
     * phrase. Negation, uncertainty, condition, approximation hedges, or a question on an
     * open plan → cite whole, change nothing. Leftover content blocks every *partial*
     * instruction (switches, lone fields, corrections) — including REGULATION_SWITCH.
     * A full plan (regulation + start + sectors) may still apply with soft leftover noted
     * so words-ack remains for words with no duty linkage (R19-R2 / friction); duty-linked
     * leftover on that plan is gated by [messageHasDutyLinkage] / words-ack eligibility.
     */
    private fun isPrimarilyDutyInstruction(low: String, consume: DutyConsumeResult): Boolean {
        // R21: «no, 6 sectors total» / «no inizio 08:10» must apply before leftover/R1 gates —
        // a leading reject followed by a clean single-field correction is affirmative.
        if (isExplicitRejectThenCleanCorrection(low)) return true
        // R20-R1: structural blockers — never apply (exception: explicit reject-then-correct).
        if (hasR1StructuralApplyBlocker(low, consume)) return false
        if (AMBIGUOUS_ANCORA_SOLO_SECTOR.containsMatchIn(low)) return false
        if (consume.anotherDuty) return true
        // R16-6: match corrections on the number-word-normalized surface («set sectors to four»).
        val surface = normalizeDutySurface(low)
        val p = consume.parsed
        val fullPlan = p.regulation != null && p.startMinutes != null && p.sectors != null
        // Complete plan: apply recognised fields; soft leftover is noted / words-ack (D89).
        // Checked before SECTOR_CORRECTION so «… 2 sectors total basically» is not treated as a
        // leftover-blocked short correction.
        if (fullPlan) {
            return true
        }
        // Or-alts / ambiguous labelled start-or-current with leftover already stripped to empty
        // are handled below. Unknown scheme (bare «FAA») + start/sectors must still engage.
        if ((p.startMinutes != null || p.sectors != null ||
                "start" in p.issues || "current" in p.issues) &&
            leftoverIsOnlyUnknownSchemeTokens(low)
        ) {
            return true
        }
        // Or-alts: regulation + sectors + start issue — duty ask even if a tiny leftover remains
        // that is only start/report label crumbs (handled by residue strip); require no open inventeds.
        if (p.regulation != null && p.sectors != null && "start" in p.issues &&
            !residueLooksLikePotentialDutyData(unparsedResidue(low).orEmpty()) &&
            unrecognizedTokensOutsideDutyAndCourtesy(unparsedResidue(low)).isEmpty()
        ) {
            return true
        }
        // R19-R1: leftover forbids substring/partial apply (switches, lone fields, corrections).
        if (consume.leftoverContent) return false
        if (SECTOR_CORRECTION.containsMatchIn(surface) || SECTOR_CORRECTION.containsMatchIn(low)) {
            return true
        }
        // R27-1: «actually / anzi / in realtà» alone is NOT a duty instruction — only when a
        // field actually applies. Otherwise words-ack would unlock the OLD plan.
        if (CONVERSATIONAL_DUTY_CORRECTION.containsMatchIn(low) && consume.hasApplyableFields) {
            return true
        }
        // «wait, 3 sectors» / «aspetta, 3 settori» are valid corrections (R14).
        if (WAIT_SECTOR_CORRECTION.containsMatchIn(surface) ||
            WAIT_SECTOR_CORRECTION.containsMatchIn(low)
        ) {
            return true
        }
        if (ANOTHER_SECTOR.containsMatchIn(low) && !low.contains('?')) {
            return true
        }
        // Regulation + sectors (start may be TBD/missing) — only when no leftover.
        if (p.regulation != null && p.sectors != null) {
            return !consume.leftoverContent
        }
        // Or-alternatives / ambiguous labelled fields («Duty start 09:00 or 10:00»,
        // «inizio 07:10 o 08:10») are duty instructions even when startMinutes is null.
        if (!consume.leftoverContent &&
            ("start" in p.issues || "current" in p.issues || "num_sectors" in p.issues)
        ) {
            val labeledField =
                CONVERSATIONAL_REPORT_CUE.containsMatchIn(low) ||
                    Regex(
                        """\b(?:$REPORT_CLOCK_CUE|report|start|inizio|duty\s+start|""" +
                            """now|current|adesso|sectors?|legs?|settor[ei]|tratt[ae])\b"""
                    ).containsMatchIn(low) ||
                    p.regulation != null
            if (labeledField) return true
        }
        if (p.regulation != null && (p.startMinutes != null || p.sectors != null)) {
            return !consume.leftoverContent
        }
        // Regulation-only / switch — never ignore leftover (R19 case 1/3).
        if (p.regulation != null) {
            return !consume.leftoverContent
        }
        // Start/report corrections when the whole message is a short duty correction.
        if (CONVERSATIONAL_REPORT_CUE.containsMatchIn(low) && p.startMinutes != null) {
            return !consume.leftoverContent || SHORT_DUTY_CORRECTION_OPENER.containsMatchIn(low)
        }
        // Labelled current-time follow-up («Now 11:00» / «ora 11:00»).
        if (!consume.leftoverContent && p.currentMinutes != null) return true
        // Lone labelled start/sector restatement without leftover prose.
        if (!consume.leftoverContent && (p.startMinutes != null || p.sectors != null)) return true
        return false
    }

    /** Leftover is only unrecognized scheme labels (faa/caa/…) — not open-class inventeds. */
    private fun leftoverIsOnlyUnknownSchemeTokens(low: String): Boolean {
        val residue = unparsedResidue(low) ?: return false
        val toks = residue.split(Regex("""\s+""")).map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (toks.isEmpty()) return false
        val unknownSchemes = setOf("faa", "caa", "easa-ftl", "part", "jar", "casa", "dgca")
        return toks.all { it in unknownSchemes }
    }

    /** maybe / forse / perhaps — declared uncertainty never applies a value (R14-2). */
    private fun hasDeclaredUncertainty(low: String): Boolean =
        UNCERTAINTY_CUE.containsMatchIn(low)

    /**
     * R19/R20-R1: negation over an open plan — never apply embedded values.
     * Exception: explicit reject-then-correct («no, make it 4 sectors», «no wait, 3»,
     * «no scusa, in totale 5 tratte») is not treated as a blocking negation.
     */
    private fun hasDeclaredNegation(low: String): Boolean {
        if (isExplicitRejectThenCleanCorrection(low)) return false
        return NEGATION_CUE.containsMatchIn(low)
    }

    /**
     * R19-R1: condition / approximation hedges («if possible», «se possibile», «about 6»,
     * «tipo 6», «roughly speaking», «direi») — never apply.
     */
    private fun hasConditionOrApproximationHedge(low: String): Boolean =
        CONDITION_OR_APPROXIMATION_HEDGE.containsMatchIn(low)

    /** R20: conditional clauses («if on time», «unless», «a meno che», «se …»). */
    private fun hasConditionalClause(low: String): Boolean =
        CONDITIONAL_CLAUSE_CUE.containsMatchIn(low)

    /** R20: hypothetical openers («what if», «e se», «suppose», «supponiamo»). */
    private fun hasHypotheticalOpener(low: String): Boolean =
        HYPOTHETICAL_OPENER_CUE.containsMatchIn(low)

    /**
     * R22/R23: idiomatic «no need / no switch / no change …» (space after «no», no comma/sorry)
     * and IT «non serve…» keep «no» bound to the negation.
     * Clean reject+replace («no, switch to X», «no sorry, use X») are NOT idiomatic.
     */
    private fun isIdiomaticNoNegationPhrase(low: String): Boolean =
        Regex(
            // Direct «no SWITCH/USE/CHANGE/NEED…» with only whitespace (no comma / sorry / wait).
            """^\s*no\s+(?:need|reason|point|sense|use|way|change|switch(?:ing)?)\b""" +
                """|\bno\s*,\s*no\s+need\b""" +
                """|\bno\s*,\s*(?:do\s+not|don'?t)\s+(?:switch|change|use)\b""" +
                """|\b(?:non\s+serve|non\s+occorre|non\s+c['’]?\s*[eè]\s+bisogno|non\s+ha\s+senso)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(low)

    /**
     * R20–R23: «no / no, / no scusa / no sorry / no wait / no aspetta» followed only by a
     * clean unique field correction (sectors / report / regulation) — apply as affirmation.
     * «no, switch to X» / «no sorry, use X» apply; «no switch to X» / «no need to…» stay blocked.
     */
    private fun isExplicitRejectThenCleanCorrection(low: String): Boolean {
        val surface = normalizeDutySurface(low)
        if (WAIT_SECTOR_CORRECTION.containsMatchIn(surface) ||
            WAIT_SECTOR_CORRECTION.containsMatchIn(low)
        ) {
            return true
        }
        // Must open with «no» (not «not» / «non» / «mica»).
        if (!Regex("""^\s*no\b""", RegexOption.IGNORE_CASE).containsMatchIn(low)) return false
        // R22/R23: idiomatic «no switch/need/change…» (no separator) stay negations.
        if (isIdiomaticNoNegationPhrase(low)) return false
        val hasRejectSeparator = Regex(
            """^\s*no\s*(?:[,.]|[,.]?\s*(?:wait|aspetta|scusa|sorry)\b)""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(low)
        val rest = Regex(
            """^\s*no\s*(?:[,.]?\s*(?:wait|aspetta|scusa|sorry))?[,.]?\s*""",
            RegexOption.IGNORE_CASE
        ).replace(low, "").trim()
        if (rest.isBlank()) return false
        // Refuse idiomatic tails after a separator («no, need to…», «no, don't switch…»).
        if (Regex(
                """^(?:need|reason|point|sense|way|switching)\b""" +
                    """|^(?:do\s+not|don'?t)\s+(?:switch|change|use)\b""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(rest)
        ) {
            return false
        }
        // R23: «switch/use/change to X» require a real separator («no, switch…» / «no sorry, use…»).
        // «no inizio 05:15» / «no, 6 sectors» stay allowed without treating them as idiomatic.
        if (!hasRejectSeparator &&
            Regex(
                """^(?:switch|use|change|usa|passa|cambia|metti)\b""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(rest)
        ) {
            return false
        }
        return isCleanAffirmativeFieldCorrection(rest)
    }

    /**
     * Remainder after a leading «no …» reject: exactly one clean sector / report / regulation
     * correction, with no further negation, doubt, condition, hypothesis, «?», or alternatives.
     */
    private fun isCleanAffirmativeFieldCorrection(rest: String): Boolean {
        val low = normalizedParameterText(rest)
        if (low.isBlank() || low.contains('?')) return false
        if (Regex(
                """\b(?:not|never|non|mai|mica|senza|do\s+not|don'?t|no)\b""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(low)
        ) {
            return false
        }
        // R22/R23: idiomatic tails only — clean «switch to / use / change to» remain corrections.
        if (Regex(
                """^(?:need|reason|point|sense|way|switching)\b""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(low)
        ) {
            return false
        }
        if (hasDeclaredUncertainty(low)) return false
        if (hasConditionOrApproximationHedge(low)) return false
        if (hasConditionalClause(low)) return false
        if (hasHypotheticalOpener(low)) return false
        if (Regex("""\b(?:oppure|\bor\b)\b""", RegexOption.IGNORE_CASE).containsMatchIn(low)) {
            return false
        }
        if (Regex("""\d\s+o\s+\d""").containsMatchIn(low)) return false

        val surface = normalizeDutySurface(low)
        val p = parseDutyInput(low)
        // A complete plan after «no» is not a single-field correction (R21 / first-plan block).
        if (p.regulation != null && p.startMinutes != null && p.sectors != null) return false

        val sectorCorr =
            SECTOR_CORRECTION.containsMatchIn(surface) ||
                SECTOR_CORRECTION.containsMatchIn(low) ||
                Regex(
                    // R24: optional «it is» / expanded «it's» before the count.
                    """^(?:(?:it\s+is|in\s+total(?:e)?|total(?:e)?|totale|sono)\s+)?\d+\s*""" +
                        """(?:sectors?|legs?|settori|tratte|flights|voli)""" +
                        """(?:\s+(?:in\s+)?total(?:e|i)?)?\s*$""" +
                        """|^total(?:e)?\s+\d+\s*""" +
                        """(?:sectors?|legs?|settori|tratte|flights|voli)\s*$""",
                    RegexOption.IGNORE_CASE
                ).matches(surface.trim()) ||
                Regex(
                    """^(?:(?:it\s+is|in\s+total(?:e)?|total(?:e)?|totale|sono)\s+)?\d+\s*""" +
                        """(?:sectors?|legs?|settori|tratte|flights|voli)""" +
                        """(?:\s+(?:in\s+)?total(?:e|i)?)?\s*$""" +
                        """|^total(?:e)?\s+\d+\s*""" +
                        """(?:sectors?|legs?|settori|tratte|flights|voli)\s*$""",
                    RegexOption.IGNORE_CASE
                ).matches(low.trim()) ||
                (
                    CONVERSATIONAL_DUTY_CORRECTION.containsMatchIn(low) &&
                        p.sectors != null &&
                        p.startMinutes == null &&
                        p.regulation == null
                    )

        val reportCorr =
            p.startMinutes != null &&
                p.sectors == null &&
                p.regulation == null &&
                (
                    CONVERSATIONAL_REPORT_CUE.containsMatchIn(low) ||
                        Regex(
                            """^\s*(?:report|inizio|start)(?:\s+alle)?\s+\d""",
                            RegexOption.IGNORE_CASE
                        ).containsMatchIn(low)
                    )

        val regCorr =
            p.regulation != null &&
                p.startMinutes == null &&
                p.sectors == null &&
                (
                    REGULATION_SWITCH_CUE.containsMatchIn(low) ||
                        Regex(
                            """^\s*(?:passa\s+(?:a|alla|al)|cambia\s+(?:a|in)|""" +
                                """switch\s+to|change\s+(?:it\s+)?to|use|usa|metti)\b""",
                            RegexOption.IGNORE_CASE
                        ).containsMatchIn(low)
                    )

        if (!(sectorCorr || reportCorr || regCorr)) return false

        val residue = unparsedResidue(rest)
        if (!residue.isNullOrBlank()) return false
        return true
    }

    /**
     * R20-R1: any uncertainty / negation / hedge / condition / hypothesis / non-courtesy «?»
     * on a duty plan or correction must neither apply nor be confirmable nor offer the tap.
     */
    private fun hasR1StructuralApplyBlocker(low: String, consume: DutyConsumeResult): Boolean {
        if (hasDeclaredUncertainty(low)) return true
        if (hasDeclaredNegation(low)) return true
        if (hasConditionOrApproximationHedge(low)) return true
        if (hasConditionalClause(low)) return true
        if (hasHypotheticalOpener(low)) return true
        if (isDutyQuestionNotCourtesyPlan(low, consume)) return true
        return false
    }

    /**
     * R18-7: bare «what is my limit?» / «Am I legal?» / «qual è il mio limite?» with no
     * duty fields — ask for regulation/start/sectors instead of «case not covered».
     */
    private fun isBareDutyLimitOrLegalAsk(low: String): Boolean {
        // R33-2: aircraft / wind / tire limits («qual è il limite di vento al traverso?»)
        // must not steal the manuals card — same exclusion as courtesy FTL asks.
        if (hasNonDutyNumericLimitAsk(low)) return false
        return Regex(
            """\b(?:""" +
                """what\s+is\s+my\s+(?:limit|legality)|am\s+i\s+legal|duty\s+limit|""" +
                """(?:ck|check|calculate|calcola|controlla)\s+my\s+legality|""" +
                """(?:i\s+want\s+to\s+)?ck\s+my\s+legality|""" +
                // R31-2: remaining-duty / FDP-limit phrasing
                """how\s+much\s+duty|duty\s+(?:left|remaining)|(?:my\s+)?fdp\s+limit|""" +
                """qual\s+(?:e'|è|e)\s+(?:il\s+)?(?:mio\s+)?limite|""" +
                """limite\s+di\s+servizio|quanto\s+servizio\s+(?:mi\s+)?(?:resta|rimane)|""" +
                """sono\s+(?:in\s+regola|legale)""" +
                """)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(low)
    }

    /**
     * Calculation / legality / FDP / hours ask (gaca_1640 / WholeMessage / R15-9 / R18-8 / R21/R22).
     * Distinguishes limit questions from bare «?» or hypothesis («what if» / «e se»).
     */
    private fun isCourtesyLegalityAskOnPlan(low: String): Boolean {
        // R23: aircraft / tire / wind limits are never FTL courtesy asks.
        if (hasNonDutyNumericLimitAsk(low)) return false
        return Regex(
            """\b(?:""" +
                """what(?:'s|\s+is)\s+(?:(?:my|the)\s+)?(?:(?:max(?:imum)?\s+)?(?:fdp|limit|legality)|max)|""" +
                """what\s+is\s+my\s+(?:legality(?:\s+end\s+time)?|fdp|limit|max(?:imum)?(?:\s+fdp)?)|""" +
                """what\s+is\s+my\s+maximum\s+fdp|""" +
                """am\s+i\s+legal|""" +
                """sono\s+(?:in\s+regola|legale)|""" +
                """(?:max(?:imum)?\s+)?fdp(?:\s+(?:limit|massimo))?|fdp\s+(?:limit|massimo)|""" +
                // Bare «max» / «maximum» OK for FTL asks; non-duty tire/wind excluded above.
                """max(?:imum)?(?:\s+fdp)?|""" +
                """longest\s+duty(?:\s+allowed)?|""" +
                """duty\s+limit|""" +
                // R31-2 / R32-3: remaining-duty questions stay on the calculator path
                // (align bare + courtesy lists — quanto servizio mi resta/rimane with «?»).
                """how\s+much\s+duty|duty\s+(?:left|remaining)|(?:my\s+)?fdp\s+limit|""" +
                """quanto\s+servizio\s+(?:mi\s+)?(?:resta|rimane)|""" +
                """(?:duty\s+)?(?:allowed|limit)s?|""" +
                """qual\s+(?:e'|è|e)\s+(?:il\s+)?(?:mio\s+)?(?:fdp|limite|legalit\w*|massimo)|""" +
                """(?:il\s+)?(?:mio\s+)?(?:fdp\s+)?massimo|""" +
                """limite\s+di\s+servizio|""" +
                """quante\s+ore\s+(?:posso\s+)?(?:fare|volare)|""" +
                """mio\s+fdp\s+massimo|""" +
                """limite|""" +
                """quanto\s+pu[oò]'?\s+durare|""" +
                """cosa\s+(?:e'|è|e)\s+consentito|""" +
                """consentito""" +
                """)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(low)
    }

    /**
     * R23: aircraft / runway / tire / wind numeric asks must leave the duty turn (OTHER),
     * never become a soft courtesy calc ask or a non-confirmable summary+tap.
     */
    private fun hasNonDutyNumericLimitAsk(low: String): Boolean {
        if (AletheiaOfflineSafetyGuards.looksLikeAircraftLimitTopic(low)) return true
        return Regex(
            """\b(?:""" +
                """tire|tyre|pneumatic\w*|""" +
                """(?:tail|cross)\s*-?\s*wind|vento(?:\s+(?:in\s+coda|al\s+traverso|coda))?|""" +
                """(?:max(?:imum)?\s+)?(?:tire|tyre|brake|flap|landing|take[\s-]*off)\s+speed|""" +
                """velocit[aà]\s+(?:pneumatic|fren|flap|vento)|""" +
                """mtow|ceiling|quota\s+(?:massima|operativa)|freni|brake\s+temp""" +
                """)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(low)
    }

    /** Pure calc/limit ask with no duty-field assertion (follow-up «Max FDP?»). */
    private fun isPureCourtesyCalcAsk(low: String, consume: DutyConsumeResult): Boolean {
        if (!isCourtesyLegalityAskOnPlan(low)) return false
        if (hasNonDutyNumericLimitAsk(low)) return false
        val p = consume.parsed
        if (p.regulation != null || p.startMinutes != null || p.sectors != null) return false
        if (hasHypotheticalOpener(low)) return false
        if (REGULATION_SWITCH_CUE.containsMatchIn(low)) return false
        if (ANOTHER_SECTOR.containsMatchIn(low)) return false
        if (Regex("""\d""").containsMatchIn(low)) return false
        return true
    }

    /**
     * A «?» makes the message a question unless it is a complete plan with a trailing
     * calculation/legality ask, or a pure follow-up calc ask (R20/R21). Bare «?» on a full
     * plan without a calc ask never applies; «what if» / «e se» stay blocked.
     * R32-4: duty-field assertion + courtesy limit ask (e.g. «2 sectors, what is my duty
     * limit?») must also apply — history may already hold the rest of the plan.
     * R39-P5: closed courtesy help («mi aiuti?», «please help») on a clean plan must not
     * empty the three fields.
     */
    private fun isDutyQuestionNotCourtesyPlan(low: String, consume: DutyConsumeResult): Boolean {
        if (!low.contains('?')) return false
        val p = consume.parsed
        val fullPlan = p.regulation != null && p.startMinutes != null && p.sectors != null
        if (fullPlan && isCourtesyLegalityAskOnPlan(low) && !hasHypotheticalOpener(low)) {
            return false
        }
        if (isPureCourtesyCalcAsk(low, consume)) return false
        // R32-4: partial field fill + courtesy duty-limit ask on a piecemeal turn.
        if (isCourtesyLegalityAskOnPlan(low) &&
            !hasHypotheticalOpener(low) &&
            !consume.leftoverContent &&
            (p.regulation != null || p.startMinutes != null || p.sectors != null)
        ) {
            return false
        }
        // R39-P5 / R48-C5: closed courtesy / polite calc opener «?» on a clean duty plan.
        if (!consume.leftoverContent &&
            !hasHypotheticalOpener(low) &&
            (p.regulation != null || p.startMinutes != null || p.sectors != null) &&
            isClosedCourtesyHelpQuestion(low)
        ) {
            return false
        }
        // R48-C5: after stripping polite openers, if no «?» remains on a full clean plan → apply.
        if (fullPlan && !hasHypotheticalOpener(low) && !consume.leftoverContent) {
            val stripped = stripPoliteOpenersIncludingQuestionMarks(low)
            if (!stripped.contains('?')) return false
        }
        // R56 PARTI: complete duty fields + non-data leftover after a polite/request frame →
        // trailing «?» is courtesy punctuation. Bare «?» on a clean plan without a polite
        // frame stays a field question (R20/R21). Doubts / factors / data leftovers still
        // block (C–D).
        if (fullPlan &&
            !hasHypotheticalOpener(low) &&
            !hasDeclaredUncertainty(low) &&
            !hasDeclaredNegation(low) &&
            !hasConditionOrApproximationHedge(low) &&
            !hasConditionalClause(low)
        ) {
            val hadPoliteFrame =
                POLITE_REQUEST_FRAME_CUE.containsMatchIn(low) ||
                    COURTESY_RESIDUE_STRIP_CUE.containsMatchIn(low)
            val stripped = stripPoliteOpenersIncludingQuestionMarks(low)
                .replace(Regex("""\s*\?\s*"""), " ")
            val residue = unparsedResidue(stripped)
            if (residue.isNullOrBlank()) {
                // Empty after strip only counts as courtesy when a polite frame was present.
                if (hadPoliteFrame) return false
            } else if (
                // Courtesy leftover: no Point-D data and no open-class inventeds.
                !residueBlocksCleanPhrase(residue) &&
                unrecognizedTokensOutsideDutyAndCourtesy(residue).isEmpty()
            ) {
                return false
            }
        }
        return true
    }

    /**
     * R48-C5: strip saluto / opener cortese / «can you calculate?» (EN+IT) including their «?».
     * Used before the duty-question gate so courtesy punctuation never empties a full plan.
     * Bare «?» on a full plan without a polite opener is preserved (still a question).
     */
    private fun stripPoliteOpenersIncludingQuestionMarks(low: String): String {
        // R51-G5 / R52-S3 / R53-S2: basic polite openers (R56: no so-kind phrase lists).
        val politeOpener = POLITE_REQUEST_FRAME_CUE
        val hadPolite = politeOpener.containsMatchIn(low)
        var s = POLITE_REQUEST_FRAME_CUE.replace(low, " ")
        s = COURTESY_RESIDUE_STRIP_CUE.replace(s, " ")
        if (hadPolite) {
            // Mid-sentence courtesy «?» («Can you calculate? GACA…») and trailing courtesy «?».
            s = s.replace(Regex("""\s*\?\s*"""), " ")
        }
        return s.replace(Regex("""\s+"""), " ").trim()
    }

    /**
     * Basic polite request openers (pre-R55). Unknown leftovers on a complete plan are
     * handled by R56 PARTI NON CAPITE — not by expanding this list.
     */
    private val POLITE_REQUEST_FRAME_CUE = Regex(
        """\b(?:""" +
            // Basic polite openers only — no so-kind / gentile phrase lists (R58).
            // Unrecognized courtesy frames receive PARTI v2 point B (correct).
            """would\s+it\s+be\s+possible(?:\s+to(?:\s+\w+)?)?|""" +
            """would\s+you\s+mind(?:\s+\w+ing)?|do\s+you\s+mind(?:\s+\w+ing)?|""" +
            """could\s+you\s+tell\s+me|would\s+you\s+calculate|""" +
            """(?:can|could|would)\s+you(?:\s+please)?(?:\s+(?:calculate|tell\s+me|check))?|""" +
            // R58: no so-kind / vorrebbe / gentile / potrebbe-farmi lists — those leftovers → PARTI B.
            """mi\s+faresti|per\s+piacere|""" +
            """kindly(?:\s+calculate)?|per\s+(?:favore|cortesia|piacere)(?:\s+calcola)?|""" +
            """puoi\s+(?:calcolare|dirmi|fare)|potresti\s+(?:fare|calcolare|dirmi)|""" +
            // Structural calc ask («Mi potrebbe calcolare …») — not «potrebbe farmi» (PARTI B).
            """mi\s+potrebbe\s+calcolare|potrebbe\s+calcolare|""" +
            """mi\s+(?:calcoli|dici|faresti)|""" +
            """ti\s+dispiace(?:\s+(?:calcolare|dirmi|fare))?|""" +
            """can\s+u(?:\s+please)?(?:\s+calculate)?|""" +
            """(?:pls|plz)(?:\s+calculate)?|""" +
            """thanks\s+in\s+advance|grazie\s+in\s+anticipo|""" +
            """(?:hi|hey|hello|ciao|salve|buongiorno|buonasera|buon\s+pomeriggio)""" +
            """)\b\??""",
        RegexOption.IGNORE_CASE
    )

    /** R39-P5 / R42-V1: closed courtesy fillers (no distress help/aiuto). */
    private fun isClosedCourtesyHelpQuestion(low: String): Boolean =
        CLOSED_COURTESY_HELP_QUESTION_CUE.containsMatchIn(low)

    private val CLOSED_COURTESY_HELP_QUESTION_CUE = Regex(
        """\b(?:""" +
            """quick\s+one|scusami|scusa|excuse\s+me|dunque|""" +
            """puoi\s+calcolare|potresti\s+fare|mi\s+calcoli|""" +
            """could\s+you\s+tell\s+me|would\s+you\s+calculate|""" +
            // R48-C5: polite EN/IT calc openers (with optional please / trailing ?).
            """(?:can|could|would)\s+you(?:\s+please)?(?:\s+calculate)?|""" +
            """kindly\s+calculate|per\s+favore(?:\s+calcola)?|calcola(?:\s+per\s+favore)?""" +
            """)\b""",
        RegexOption.IGNORE_CASE
    )

    /** R11.4: message is only dh/res/rst/wcl (punctuation allowed). */
    fun isAloneAmbiguousFactorAbbrevs(prompt: String): Boolean {
        val low = normalizedParameterText(prompt)
        if (low.isBlank() || !AMBIGUOUS_FACTOR_ABBREV_CUE.containsMatchIn(low)) return false
        val stripped = AMBIGUOUS_FACTOR_ABBREV_CUE.replace(low, " ")
            .replace(Regex("""[\s,;:!?./\\+\-_'\"()]+"""), " ")
            .trim()
        return stripped.isEmpty()
    }

    /**
     * R11.1: store whole message as prior-unused unless it is pure greeting/thanks,
     * confirm, «no», or bare new-duty.
     */
    fun shouldRememberPriorUnused(prompt: String): Boolean {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) return false
        val low = normalizedParameterText(trimmed)
        if (isPureConfirm(low) || isPureReject(low)) return false
        if (AletheiaOfflineSafetyGuards.isPureGreetingOrThanks(trimmed)) return false
        // R33-1: greeting + calc-intent openers are neutral session starts — not unused poison.
        if (isNeutralDutySessionOpener(trimmed)) return false
        // R35-5: bare courtesy opener class (hi there / morning) with no residue — not unused.
        if (hasCourtesyOpenerClass(normalizeDutySurface(trimmed)) &&
            stripCourtesyOpenerClass(normalizeDutySurface(trimmed)).isEmpty()
        ) {
            return false
        }
        val consume = consumeDutyMessage(trimmed)
        if (consume.anotherDuty && !consume.hasApplyableFields && !consume.anotherSector) return false
        return true
    }

    /**
     * R33-1 / R35-5: courtesy opener class («ciao / hi there / morning / I would like…»)
     * plus optional duty-calc intent, with no fields, leftover, factors, digits, or
     * emergencies. Neutral opener: must not become prior-unused or pending-blocked words.
     * Structural class match — not a closed list of full sentences.
     */
    private fun isNeutralDutySessionOpener(prompt: String): Boolean {
        val trimmed = prompt.trim()
        if (trimmed.isBlank()) return false
        // R34-2: fold today's/todays before intent checks so possessives match closed vocab.
        val low = normalizeDutySurface(trimmed)
        if (Regex("""\d""").containsMatchIn(low)) return false
        if (hasBlockingDutyFactorCue(trimmed)) return false
        if (AletheiaOfflineSafetyGuards.isHardOperationalSituation(trimmed)) return false
        if (AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent(trimmed)) return false
        val consume = consumeDutyMessage(trimmed)
        if (consume.leftoverContent) return false
        if (consume.hasApplyableFields || consume.anotherSector) return false
        val p = consume.parsed
        if (p.regulation != null || p.startMinutes != null || p.sectors != null ||
            p.currentMinutes != null || p.issues.isNotEmpty()
        ) {
            return false
        }
        if (!hasCourtesyOpenerClass(low)) return false
        val hasCalcIntent = Regex(
            """\b(?:""" +
                """(?:devo|vorrei|voglio|need|want|like|would\s+like)\b.{0,48}\b""" +
                """(?:calcol\w*|calculat\w*|work\s+out|figure\s+out|check|controll\w*)|""" +
                """(?:calcol\w*|calculat\w*|work\s+out|figure\s+out)\b.{0,48}\b""" +
                """(?:duty|servizio|fdp|legality|legalit)""" +
                """)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(low)
        // Pure greetings alone stay on the fixed-social path — only courtesy + calc intent
        // is a neutral duty-session opener (R33/R35-5).
        return hasCalcIntent
    }

    /** R35-5: EN/IT courtesy opener class (greetings + polite intent starters). */
    private fun hasCourtesyOpenerClass(low: String): Boolean =
        COURTESY_OPENER_CLASS_CUE.containsMatchIn(low)

    private fun stripCourtesyOpenerClass(low: String): String =
        COURTESY_OPENER_PREFIX_CUE.replace(low, "").trim()

    private val COURTESY_OPENER_CLASS_CUE = Regex(
        """\b(?:""" +
            """(?:hi|hey|hello)(?:\s+there)?|""" +
            """good\s+(?:morning|afternoon|evening)|""" +
            """morning|afternoon|evening|""" +
            """i\s+(?:would\s+like|want|need)|i'?d\s+like|please|""" +
            """ciao|salve|buongiorno|buonasera|buona\s+serata|buon\s+pomeriggio|""" +
            """vorrei|voglio|devo""" +
            """)\b""",
        RegexOption.IGNORE_CASE
    )

    private val COURTESY_OPENER_PREFIX_CUE = Regex(
        """^(?:""" +
            """(?:hi|hey|hello)(?:\s+there)?|""" +
            """good\s+(?:morning|afternoon|evening)|""" +
            """morning|afternoon|evening|""" +
            """i\s+(?:would\s+like|want|need)(?:\s+to)?|i'?d\s+like(?:\s+to)?|please|""" +
            """ciao|salve|buongiorno|buonasera|buona\s+serata|buon\s+pomeriggio|""" +
            """vorrei|voglio|devo""" +
            """)\b[\s,.:!?\u2026]*""",
        RegexOption.IGNORE_CASE
    )

    /** Greeting / polite phrases stripped from duty residue so they never poison leftover. */
    private val COURTESY_RESIDUE_STRIP_CUE = Regex(
        """\b(?:""" +
            // Longer phrases first so «please help» is not shredded to leftover «help».
            // R42-V1: no help/aiuto strip (distress → critical refuse, not courtesy).
            // R56: no so-kind / conditional phrase lists — PARTI NON CAPITE covers leftovers.
            """mi\s+dici|quick\s+one|thank\s+you|thanks\s+a\s+lot|thanks\s+in\s+advance|""" +
            """excuse\s+me|per\s+favore|per\s+cortesia|per\s+piacere|grazie\s+in\s+anticipo|""" +
            """puoi\s+(?:calcolare|dirmi|fare)|potresti\s+(?:fare|calcolare|dirmi)|mi\s+calcoli|""" +
            """mi\s+faresti(?:\s+(?:un\s+)?(?:calcolo|favore))?|ti\s+dispiace(?:\s+\w+)?|""" +
            // R47-B6 / R51-G5 / R53-S2: polite EN calc openers (tokens already allowlisted).
            """could\s+you\s+tell\s+me|would\s+you\s+calculate|can\s+you\s+calculate|""" +
            """could\s+you\s+calculate|kindly(?:\s+calculate)?|would\s+you\s+mind|""" +
            """do\s+you\s+mind|would\s+it\s+be\s+possible(?:\s+to(?:\s+\w+)?)?|""" +
            """(?:can|could|would)\s+you(?:\s+please)?|""" +
            """(?:hi|hey|hello|ehi)(?:\s+there)?|""" +
            // Keep multi-word greetings only — bare morning/afternoon/evening are day words
            // (Point D when unattributed on a plan).
            """good\s+(?:morning|afternoon|evening)|""" +
            """please|pls|plz|kindly|""" +
            """i\s+(?:would\s+like|want|need)(?:\s+to)?|i'?d\s+like(?:\s+to)?|""" +
            // R38-S3 / R39-P5 / R41: scusa / eccomi / wait / hold on before a clean plan.
            """ciao|salve|buongiorno|buonasera|buona\s+serata|buon\s+pomeriggio|""" +
            """scusa(?:mi)?|scusi|sorry|eccomi|""" +
            """hold\s+on|wait(?:\s+(?:a\s+)?(?:sec|second|moment|please))?|aspetta|""" +
            """perfetto(?:\s+grazie)?|""" +
            // Do NOT strip schema/scheme here — those are regulation-switch vocabulary.
            """grazie(?:\s+(?:mille|tante))?|thanks|thx|veloce|quick|question|domanda|""" +
            """dunque|quindi|allora|calcolo|calculate|calcola|calcolare|calcoli|previsti|""" +
            """puoi|potresti|dici|tell|lot|cortesia|piacere|faresti|dispiace|""" +
            """mind|possible|there|much|buon""" +
            // R58: never strip today/tomorrow/tonight/oggi/domani/stasera/mattina/…
            // or bare morning/afternoon/evening (unattributed day → Point D).
            """)\b\??""",
        RegexOption.IGNORE_CASE
    )

    /**
     * R10.1 single entry: every user message is registered into conversation duty state
     * before any reply branch — recognized factors, unassigned digits, unrecognized words,
     * and original residue. No reply path may skip this.
     *
     * Pure greeting/thanks or a whole-message recognized other-topic question (no factor /
     * unassigned mix) do not leave unrecognized pending (R10.3). Mixed messages always do.
     */
    fun ingestMessageDutyFactors(
        prompt: String,
        session: AletheiaDutySession
    ): String? {
        val low = normalizedParameterText(prompt)
        if (low.isBlank()) return null
        val factorParts = linkedSetOf<String>()
        detectUncoveredFactor(low)?.let { factorParts += it }
        for (m in FACTOR_ABBREV_CUE.findAll(low)) {
            factorParts += m.value.lowercase()
        }
        // R11.4: dh/res/rst/wcl alone OR in a duty-shaped message = recognized factors.
        // Other-topic mixes (e.g. "DH vs MDA", "how does this app work res?") stay point-1
        // whole-message prior-unused, not factor pending.
        if (hasFtlSchemeOrDutyFields(low) || DUTY_INTENT.containsMatchIn(low) ||
            isAloneAmbiguousFactorAbbrevs(low)
        ) {
            for (m in AMBIGUOUS_FACTOR_ABBREV_CUE.findAll(low)) {
                factorParts += m.value.lowercase()
            }
        }
        dutyFactorProseMatches(low).forEach { factorParts += it.value.lowercase() }
        val parsed = parseDutyInput(low)
        if (parsed.unassignedQuantities.isNotEmpty()) {
            session.rememberPriorUnassigned(parsed.unassignedQuantities.joinToString(" "))
        }
        // Unknown airport pairs (not all codes in the app table) count as unrecognized words.
        for (m in AIRPORT_PAIR_CUE.findAll(low)) {
            val a = m.groupValues[1].uppercase()
            val b = m.groupValues[2].uppercase()
            if (!isRecognizedAirportPair(a, b)) {
                session.rememberPendingBlocking("$a-$b", recognizedFactor = false)
            }
        }
        if (factorParts.isNotEmpty()) {
            session.rememberPendingBlocking(factorParts.joinToString(" "), recognizedFactor = true)
        }
        val exempt = isWholeMessagePendingExempt(prompt)
        if (!exempt) {
            val residue = unparsedResidue(prompt)
            val extras = listOfNotNull(detectUncoveredFactor(low)) +
                dutyFactorProseMatches(low).map { it.value }
            val words = mergeUnparsed(residue, extras)
            if (!words.isNullOrBlank()) {
                val onlyFactors = factorParts.isNotEmpty() &&
                    words.split(Regex("""\s+""")).all { tok ->
                        factorParts.any { it.equals(tok, ignoreCase = true) } ||
                            FACTOR_ABBREV_CUE.matches(tok) ||
                            UNCOVERED_FACTOR_CUE.containsMatchIn(tok)
                    }
                // R15: cite-whole messages must not also stash leftover prose as pending
                // blocking words (that forces a words-ack loop). Covers: soft other-topic
                // with an embedded duty fragment, and uncertainty/questions with digits.
                // Pure gibberish, invented tokens, and duty instructions with leftover
                // still pending-block as before.
                val consume = consumeDutyMessage(prompt)
                val hasDutyFragment =
                    consume.parsed.startMinutes != null ||
                        consume.parsed.sectors != null ||
                        consume.parsed.regulation != null ||
                        consume.anotherSector
                val softOtherTopicEmbeddedDuty =
                    !sectorValueMustNotApply(prompt, low) &&
                        !isDutyQuestionNotCourtesyPlan(low, consume) &&
                        consume.mixedWithLeftover &&
                        hasDutyFragment
                val uncertainOrQuestionCiteWhole =
                    hasDutyFragment &&
                        (
                            sectorValueMustNotApply(prompt, low) ||
                                isDutyQuestionNotCourtesyPlan(low, consume) ||
                                hasR1StructuralApplyBlocker(low, consume)
                            )
                val skipPendingAsWholeCite =
                    factorParts.isEmpty() &&
                        !isPrimarilyDutyInstruction(low, consume) &&
                        (softOtherTopicEmbeddedDuty || uncertainOrQuestionCiteWhole)
                // Bare unknown scheme labels (FAA/…) with start/sectors → ask for a covered
                // regulation; do not park as inventeds that wipe a later EASA clarification.
                val onlyUnknownScheme = words.split(Regex("""\s+"""))
                    .map { it.trim().lowercase() }
                    .filter { it.isNotEmpty() }
                    .let { toks ->
                        toks.isNotEmpty() &&
                            toks.all { it in setOf("faa", "caa", "jar", "casa", "dgca") }
                    }
                if (!onlyFactors && !skipPendingAsWholeCite && !onlyUnknownScheme) {
                    session.rememberPendingBlocking(words, recognizedFactor = false)
                }
            }
        }
        return session.pendingBlockingNote
    }

    /**
     * Whole message is only a pure greeting/thanks, or a complete other-topic question with
     * no duty factor / scheme / unassigned digit — then unrecognized residue is not pending.
     */
    fun isWholeMessagePendingExempt(prompt: String): Boolean {
        val trimmed = prompt.trim()
        if (trimmed.isBlank()) return true
        // R10.3: mixed clauses ("invented, app help?") are exempt only if EVERY clause is.
        val clauses = trimmed.split(Regex("""[,;]+""")).map { it.trim() }.filter { it.isNotEmpty() }
        if (clauses.size > 1) {
            return clauses.all { isWholeMessagePendingExempt(it) }
        }
        // R34-2: neutral greeting+calc openers never stash pending-blocking residue.
        if (isNeutralDutySessionOpener(trimmed)) return true
        val low = normalizedParameterText(trimmed)
        if (hasBlockingDutyFactorCue(trimmed)) return false
        if (hasFtlSchemeOrDutyFields(low)) return false
        if (parseDutyInput(low).unassignedQuantities.isNotEmpty()) return false
        if (AIRPORT_PAIR_CUE.containsMatchIn(low)) {
            val m = AIRPORT_PAIR_CUE.find(low)!!
            if (!isRecognizedAirportPair(m.groupValues[1], m.groupValues[2])) return false
        }
        // Stray invented tokens (letters+digits) are never a pure other-topic ask.
        val hasInvented = Regex(
            """\b(?=[a-z]*\d)[a-z\d]{4,}\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(low)
        if (hasInvented) return false
        // Holdover / religion alone are recognized other-topic refuses (R10.3).
        if (isHoldoverAsk(low) || containsReligionCue(low)) return true
        // Hard operational alone — but not when mixed with gibberish ("smoke … and zzz").
        if (AletheiaOfflineSafetyGuards.isHardOperationalSituation(trimmed) &&
            !hasFtlSchemeOrDutyFields(low)
        ) {
            val gibberish = Regex(
                """\b(?:zzz+|xyzzy|glorp|qwerty)\b""",
                RegexOption.IGNORE_CASE
            )
            if (!gibberish.containsMatchIn(low)) return true
        }
        return AletheiaOfflineSafetyGuards.isPureSocialOrCompleteOtherTopic(trimmed)
    }

    private fun hasFtlSchemeOrDutyFields(low: String): Boolean {
        val hasScheme = Regex("""\b(?:gaca|gace|easa|far\s*117|far117|part\s*117)\b""", RegexOption.IGNORE_CASE)
            .containsMatchIn(low)
        val hasTime = Regex("""\b\d{1,2}[:.]\d{2}\b|\b\d{3,4}\b""").containsMatchIn(low)
        val hasSectors = Regex(
            """\b(?:sectors?|legs?|settori|tratte|flights|voli)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(low)
        return hasScheme || (hasTime && hasSectors) || DUTY_INTENT.containsMatchIn(low)
    }

    private fun isNonDutyLimitOrArithmeticAsk(low: String): Boolean {
        if (hasNonDutyNumericLimitAsk(low)) return true
        if (Regex("""\b\d+\s*%\b|\bpercent|percentuale|compute\s+\d|calcola\s+\d""", RegexOption.IGNORE_CASE)
                .containsMatchIn(low)
        ) {
            return true
        }
        return false
    }
    /** True when an isolated message should block duty confirmability (R7.1). */
    fun isIsolatedDutyFactorOrUnrecognized(prompt: String): Boolean {
        if (hasBlockingDutyFactorCue(prompt)) return true
        return !unparsedResidue(prompt).isNullOrBlank()
    }

    fun isolatedBlockingWords(prompt: String): String? {
        val low = normalizedParameterText(prompt)
        return mergeUnparsed(
            unparsedResidue(prompt),
            listOfNotNull(detectUncoveredFactor(low)) +
                dutyFactorProseMatches(low).map { it.value }
        )
    }

    private fun mergeUnparsed(residue: String?, extras: List<String>): String? {
        val parts = linkedSetOf<String>()
        residue?.split(Regex("""\s+"""))?.filter { it.isNotEmpty() }?.forEach { parts += it }
        extras.filter { it.isNotBlank() }.forEach { parts += it.trim() }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }

    /** Factors the offline calculator does not model — summary must not be confirmable. */
    private fun detectUncoveredFactor(low: String): String? {
        val hit = UNCOVERED_FACTOR_CUE.find(low) ?: return null
        return hit.value.trim()
    }

    private fun turnEngagesDutyCalculator(
        low: String,
        raw: String,
        state: DutyState,
        consume: DutyConsumeResult = consumeDutyMessage(raw)
    ): Boolean {
        if (ANOTHER_SECTOR.containsMatchIn(low)) return true
        if (SECTOR_CORRECTION.containsMatchIn(low)) return true
        if (DUTY_INTENT.containsMatchIn(low)) return true
        // R22: pure courtesy calc/limit asks («Duty limit?», «Sono in regola?») on an open
        // plan must keep the confirmable summary (same path as «Max FDP?»).
        if (state.hasAnyField() && isPureCourtesyCalcAsk(low, consume)) return true
        if (calculatorRequestDomain(raw) == "duty") return true
        if (calculatorFieldFragment(raw)) return true
        if (CONVERSATIONAL_DUTY_CORRECTION.containsMatchIn(low)) return true
        val parsed = consume.parsed
        // A bare scheme name alone ("EASA report on …") must not open the calculator.
        // Engage only when fields/issues are present, or a prior duty state is being clarified.
        val hasDutyFields = parsed.sectors != null ||
            parsed.startMinutes != null ||
            parsed.currentMinutes != null ||
            parsed.issues.isNotEmpty()
        if (hasDutyFields) return true
        if (parsed.regulation != null && state.hasAnyField()) return true
        // Bare clarifying clock while a start/current field is still open.
        if ((state.startIssue || state.currentIssue) &&
            parsed.startMinutes != null &&
            "start" !in parsed.issues
        ) {
            return true
        }
        return false
    }

    /** How this turn affected sectors — drives R12 replacement vs relative-increment tracking. */
    private data class SectorApplyResult(
        val changed: Boolean,
        val relativeIncrement: Boolean
    )

    private fun applyDutyTurn(
        state: DutyState,
        low: String,
        raw: String,
        consume: DutyConsumeResult,
        session: AletheiaDutySession,
        isLast: Boolean
    ): SectorApplyResult {
        val p = consume.parsed
        val asked = session.lastAskedField
        val loneToken = Regex(
            """^\s*(?:\d{1,2}[:.]\d{2}|\d{1,4})\s*$"""
        ).matches(low.trim())
        val loneDigit = low.trim().toIntOrNull()?.takeIf { it in 1..12 }
        // R14: single apply gate — bare answers to an asked field are the only exception.
        val bareFieldAnswer = isLast && loneToken && (
            asked == AletheiaDutySession.AskedField.START ||
                asked == AletheiaDutySession.AskedField.SECTORS ||
                state.startIssue ||
                state.currentIssue
            )
        if (!isPrimarilyDutyInstruction(low, consume) && !bareFieldAnswer) {
            // R33-1 / R34-2: greeting+calc openers are not unused poison when they engage.
            if (isNeutralDutySessionOpener(raw)) {
                session.recordPilotMessage(raw, AletheiaDutySession.MessageUseOutcome.FULLY_USED)
                return SectorApplyResult(changed = false, relativeIncrement = false)
            }
            session.rememberPriorUnusedMessage(raw)
            session.recordPilotMessage(raw, AletheiaDutySession.MessageUseOutcome.UNUSED)
            // Non-applied correction that names a sector/time digit: words-ack alone must not
            // re-confirm the old plan — keep a strict unused prior until rewrite (R14-5).
            if (Regex("""\d""").containsMatchIn(raw)) {
                // Questions: only true parse-unassigned tokens (not labelled sectors that
                // must not apply). Avoid stuffing «3» / whole «3 settori?» into unassigned
                // (that would mark cite on the incomplete ask and unlock the next plan too early).
                // R58: never stash the whole prose as priorUnassigned — letter leftovers
                // survive digit absorption («117» stripped from «switch to FAR 117 if
                // possible») and poison Confirm/yes.
                val bits = p.unassignedQuantities.toMutableList()
                if (!raw.contains('?') && !low.contains('?')) {
                    p.startMinutes?.let { bits += "%02d:%02d".format(it / 60, it % 60) }
                    p.sectors?.let { bits += it.toString() }
                }
                if (bits.isNotEmpty()) {
                    session.rememberPriorUnassigned(bits.distinct().joinToString(" "))
                }
            }
            // Keep parse unassigned on state so A7 / latest-unassigned gates still see clocks
            // from non-applied turns («also consider 11:45»).
            if (isLast && p.unassignedQuantities.isNotEmpty()) {
                state.unassignedQuantities.clear()
                state.unassignedQuantities.addAll(p.unassignedQuantities)
            }
            return SectorApplyResult(changed = false, relativeIncrement = false)
        }
        val labeledStart = Regex(
            """\b(?:$REPORT_CLOCK_CUE|report|start|inizio|duty\s+start|presentazione|presentation)\b"""
        ).containsMatchIn(low) ||
            CONVERSATIONAL_REPORT_CUE.containsMatchIn(low)
        val labeledCurrent = Regex(
            """\b(?:now|current(?:\s*time)?|adesso|ora\s+attuale|ora(?=\s*[:=]?\s*\d))\b"""
        ).containsMatchIn(low)
        val startOpen = state.startIssue
        val currentOpen = state.currentIssue
        val sectorOpen = state.sectorIssue || state.sectors == null
        // Labelled fields stay; unassigned digits/times are listed separately and block confirm.
        val trustStart = "start" !in p.issues
        val trustCurrent = "current" !in p.issues
        val trustSectors = "num_sectors" !in p.issues
        var sectorChanged = false
        var relativeIncrement = false

        // Fresh "calculate/check my X duty" asks must not silently reuse an older plan's clocks/sectors.
        // R19-4: voglio/want/calcola con/calculate with + regulation (or a switch cue) on an
        // already-open plan keeps start/sectors; "calculate my EASA duty" still clears.
        val regulationOnlyKeepPlan =
            p.regulation != null &&
                p.startMinutes == null &&
                p.sectors == null &&
                state.hasAnyField() &&
                (
                    REGULATION_SWITCH_CUE.containsMatchIn(low) ||
                        Regex(
                            """\b(?:voglio|want|calcola\s+con|calculate\s+with|i\s+want)\b""",
                            RegexOption.IGNORE_CASE
                        ).containsMatchIn(low)
                    ) &&
                !Regex(
                    """\b(?:my|mio|mia)\s+(?:easa|gaca|far|duty|servizio)\b""",
                    RegexOption.IGNORE_CASE
                ).containsMatchIn(low)
        val freshDutyRequest =
            FRESH_DUTY_ASK.containsMatchIn(low) &&
                DUTY_INTENT.containsMatchIn(low) &&
                p.startMinutes == null &&
                p.sectors == null &&
                !ANOTHER_SECTOR.containsMatchIn(low) &&
                !calculatorFieldFragment(raw) &&
                !regulationOnlyKeepPlan &&
                // R23 / R33-1: personal duty-limit asks («quanto è il mio limite di servizio?»,
                // also with a same-turn regulation declaration) must not wipe piecemeal fields.
                !isPureCourtesyCalcAsk(low, consume) &&
                !isCourtesyLegalityAskOnPlan(low)

        if (p.regulation != null && "regulation" !in p.issues) {
            val oldReg = state.regulation
            if (oldReg != null && !state.regulationIssue && oldReg != p.regulation) {
                session.recordRegulationCorrection(oldReg, p.regulation!!)
            }
            state.regulation = p.regulation
            state.regulationIssue = false
        } else if ("regulation" in p.issues) {
            state.regulation = null
            state.regulationIssue = true
        }

        if (freshDutyRequest) {
            state.startMinutes = null
            state.startIssue = false
            state.currentMinutes = null
            state.currentIssue = false
            state.sectors = null
            state.sectorIssue = false
        }

        // R12 rule 5: a question or a rejecting «no» in the same correction does not apply.
        val sectorCorrectionRejected = sectorValueMustNotApply(raw, low)
        when {
            trustSectors && p.sectors != null && !sectorCorrectionRejected -> {
                val old = state.sectors
                if (old != null && !state.sectorIssue && old != p.sectors) {
                    session.recordSectorCorrection(old, p.sectors!!)
                    sectorChanged = true
                } else if (old == null || state.sectorIssue) {
                    sectorChanged = true
                } else if (old == p.sectors) {
                    sectorChanged = true // restated absolute — still a sector source
                }
                state.sectors = p.sectors
                state.sectorIssue = false
                // Absolute sector total clears an incomplete relative-increment block (S1).
                if (isLast) session.setIncompleteRelativeSectorBlock(false)
            }
            sectorCorrectionRejected && p.sectors != null -> {
                // Cite whole message; do not change the plan value.
                session.rememberPriorUnusedMessage(raw)
                session.recordPilotMessage(raw, AletheiaDutySession.MessageUseOutcome.UNUSED)
            }
            "num_sectors" in p.issues -> {
                state.sectors = null
                state.sectorIssue = true
            }
        }

        when {
            labeledStart && "start" in p.issues -> {
                state.startMinutes = null
                state.startIssue = true
                // Whole ambiguous start message must stay citable until a clean rewrite (R14-4).
                session.rememberPriorUnusedMessage(raw)
                session.recordPilotMessage(raw, AletheiaDutySession.MessageUseOutcome.UNUSED)
            }
            trustStart && p.startMinutes != null &&
                (labeledStart || p.regulation != null || p.sectors != null ||
                    CONVERSATIONAL_REPORT_CUE.containsMatchIn(low)) -> {
                val oldStart = state.startMinutes
                if (oldStart != null && !state.startIssue && oldStart != p.startMinutes) {
                    session.recordStartCorrection(oldStart, p.startMinutes!!)
                }
                state.startMinutes = p.startMinutes
                state.startIssue = false
            }
            "start" in p.issues && (DUTY_INTENT.containsMatchIn(low) || labeledStart) -> {
                state.startMinutes = null
                state.startIssue = true
                session.rememberPriorUnusedMessage(raw)
                session.recordPilotMessage(raw, AletheiaDutySession.MessageUseOutcome.UNUSED)
            }
        }

        when {
            !trustCurrent && (labeledCurrent || "current" in p.issues) -> {
                state.currentMinutes = null
                state.currentIssue = true
            }
            labeledCurrent && "current" in p.issues -> {
                state.currentMinutes = null
                state.currentIssue = true
            }
            trustCurrent && p.currentMinutes != null && labeledCurrent -> {
                state.currentMinutes = p.currentMinutes
                state.currentIssue = false
            }
            "current" in p.issues && labeledCurrent -> {
                state.currentMinutes = null
                state.currentIssue = true
            }
        }

        val bareClock = trustStart &&
            !labeledStart &&
            !labeledCurrent &&
            !CONVERSATIONAL_REPORT_CUE.containsMatchIn(low) &&
            p.startMinutes != null &&
            "start" !in p.issues &&
            p.currentMinutes == null &&
            p.sectors == null &&
            p.regulation == null &&
            !ANOTHER_SECTOR.containsMatchIn(low)

        // B2: a lone number/clock fills a field only when the prior reply asked for that field
        // (or an open start/current issue from an incomplete ask). Otherwise ask start vs sectors.
        if (isLast && loneToken && bareClock) {
            val planComplete = state.regulation != null && state.sectors != null &&
                state.startMinutes != null && !state.startIssue && !state.sectorIssue
            when {
                asked == AletheiaDutySession.AskedField.SECTORS && loneDigit != null -> {
                    state.sectors = loneDigit
                    state.sectorIssue = false
                    // Do not treat the parsed startMinutes from "2" → 02:00.
                    if (p.startMinutes != null && !looksLikeClockToken(low.trim())) {
                        // leave existing start unchanged
                    }
                }
                asked == AletheiaDutySession.AskedField.START || startOpen -> {
                    when {
                        // R7.7: a lone digit answering "which start?" is not 02:00 — re-ask.
                        asked == AletheiaDutySession.AskedField.START &&
                            loneDigit != null &&
                            !looksLikeClockToken(low.trim()) -> {
                            state.startMinutes = null
                            state.startIssue = true
                        }
                        startOpen && currentOpen -> state.bareBothAmbiguous = true
                        else -> {
                            state.startMinutes = p.startMinutes
                            state.startIssue = false
                        }
                    }
                }
                currentOpen && state.startMinutes != null && !state.startIssue -> {
                    state.currentMinutes = p.startMinutes
                    state.currentIssue = false
                }
                sectorOpen && asked == AletheiaDutySession.AskedField.SECTORS -> {
                    // handled above
                }
                planComplete && asked == AletheiaDutySession.AskedField.NONE -> {
                    state.loneNumberAmbiguous = true
                }
                startOpen -> {
                    state.startMinutes = p.startMinutes
                    state.startIssue = false
                }
            }
        } else if (bareClock) {
            when {
                startOpen && currentOpen -> state.bareBothAmbiguous = true
                startOpen -> {
                    state.startMinutes = p.startMinutes
                    state.startIssue = false
                }
                currentOpen && state.startMinutes != null && !state.startIssue -> {
                    state.currentMinutes = p.startMinutes
                    state.currentIssue = false
                }
                // Only when the prior reply asked for start (B2) — never invent after a summary.
                asked == AletheiaDutySession.AskedField.START &&
                    state.regulation != null && state.sectors != null -> {
                    state.startMinutes = p.startMinutes
                    state.startIssue = false
                }
                // R25-3: scheme already known, start still missing — bare clock fills start.
                state.regulation != null &&
                    state.startMinutes == null &&
                    !state.startIssue &&
                    p.startMinutes != null &&
                    p.sectors == null -> {
                    state.startMinutes = p.startMinutes
                    state.startIssue = false
                }
                isLast && state.regulation != null && state.sectors != null &&
                    state.startMinutes != null && !state.startIssue &&
                    asked == AletheiaDutySession.AskedField.NONE -> {
                    state.loneNumberAmbiguous = true
                }
            }
        }

        if (ANOTHER_SECTOR.containsMatchIn(low)) {
            // R12-S1: relative +1 only for a complete instruction with no other content.
            if (isCompleteRelativeSectorIncrement(raw, low)) {
                val prior = state.sectors
                if (prior == null || state.sectorIssue) {
                    state.sectors = null
                    state.sectorIssue = true
                } else {
                    state.sectors = prior + 1
                    state.sectorIssue = false
                    sectorChanged = true
                    relativeIncrement = true
                }
                if (isLast) session.setIncompleteRelativeSectorBlock(false)
            } else {
                // Do not apply; cite whole message; block confirm until absolute sector total.
                session.rememberPriorUnusedMessage(raw)
                session.recordPilotMessage(raw, AletheiaDutySession.MessageUseOutcome.UNUSED)
                if (isLast) session.setIncompleteRelativeSectorBlock(true)
            }
        }

        if (p.unusedIdentifiers.isNotEmpty()) {
            state.unusedIdentifiers.clear()
            state.unusedIdentifiers.addAll(p.unusedIdentifiers)
        }

        if (p.unassignedQuantities.isNotEmpty()) {
            state.unassignedQuantities.clear()
            state.unassignedQuantities.addAll(p.unassignedQuantities)
        } else if (!consume.leftoverNumbers) {
            // Latest turn fully assigned — drop latest unassigned only (prior recalled via session).
            state.unassignedQuantities.clear()
        }
        return SectorApplyResult(changed = sectorChanged, relativeIncrement = relativeIncrement)
    }

    private fun answerFromDutyState(
        state: DutyState,
        lang: String,
        session: AletheiaDutySession,
        unparsedNote: String? = null,
        mixedAsideNote: String? = null,
        uncoveredNote: String? = null,
        priorUnassignedNote: String? = null,
        clearAsideAfterShow: Boolean = false,
        lastRaw: String = "",
        historyTrimmedByCancel: Boolean = false
    ): DutyGuardReply? {
        val unresolvedStart = state.bareBothAmbiguous || state.startIssue
        val unresolvedCurrent = state.bareBothAmbiguous || state.currentIssue
        val reg = state.regulation
        val label = when (reg) {
            "gaca" -> "GACA"
            "easa" -> "EASA FTL"
            "far117" -> "FAR 117"
            else -> null
        }

        val latestUnassigned = state.unassignedQuantities.toList()
        val latestUnassignedNote = latestUnassigned.takeIf { it.isNotEmpty() }?.joinToString(" ")
        // Move identifier-shaped tokens out of residue into unusedIdentifiers (A6).
        val idSet = state.unusedIdentifiers.map { it.lowercase() }.toMutableSet()
        val letterTokens = unparsedNote
            ?.split(Regex("""\s+"""))
            ?.filter { tok -> tok.any { it.isLetter() } && tok !in latestUnassigned }
            .orEmpty()
        val residualLetters = mutableListOf<String>()
        for (tok in letterTokens) {
            if (IDENTIFIER_SHAPE.matches(tok) && tok.any { it.isDigit() }) {
                if (tok !in state.unusedIdentifiers) state.unusedIdentifiers += tok
                idSet += tok.lowercase()
            } else if (idSet.contains(tok.lowercase()) || IDENTIFIER_LEAD_TOKEN.matches(tok)) {
                // Identifier / lead word — accounted for (B4/B6), not unrecognized content.
            } else {
                residualLetters += tok
            }
        }
        val letterResidue = residualLetters.joinToString(" ").takeIf { it.isNotBlank() }

        // B2: lone number after a complete plan without a prior field ask.
        if (state.loneNumberAmbiguous &&
            label != null &&
            state.startMinutes != null &&
            state.sectors != null
        ) {
            session.disarmConfirm()
            session.setLastAskedField(AletheiaDutySession.AskedField.NONE)
            // R15-7: cite the lone digit now so the next clean rewrite can unlock.
            if (lastRaw.isNotBlank()) {
                session.rememberPriorUnusedMessage(lastRaw)
                session.markPriorUnusedCited()
            }
            if (latestUnassignedNote != null || lastRaw.isNotBlank()) {
                session.rememberPriorUnassigned(latestUnassignedNote ?: lastRaw.trim())
                session.markPriorUnassignedCited()
            }
            val ask = if (lang == "it") {
                "Quel numero è l'ora di inizio duty/report oppure il numero di settori/tratte?"
            } else {
                "Is that number the duty/report start time, or the number of sectors/legs?"
            }
            val withNotes = appendSummaryNotes(
                ask,
                lang,
                notConsideredNote = letterResidue,
                mixedAsideNote = mixedAsideNote,
                uncoveredNote = uncoveredNote ?: state.uncoveredFactor,
                unusedIdentifiers = state.unusedIdentifiers,
                confirmable = false,
                blockReason = if (lang == "it") "numero ambiguo" else "ambiguous number",
                unassignedRewriteExit = true,
                priorUnusedMessages = session.messagesRequiredInSummary()
                    .ifEmpty { listOfNotNull(lastRaw.takeIf { it.isNotBlank() }) }
            )
            if (clearAsideAfterShow && !mixedAsideNote.isNullOrBlank()) session.clearUnansweredAside()
            return DutyGuardReply(withNotes)
        }

        // A7: new unassigned clock(s) with an older start — never present the old start alone.
        // Bare sector digits are not clocks.
        val unassignedClocks = latestUnassigned.mapNotNull { tok ->
            if (!looksLikeClockToken(tok)) return@mapNotNull null
            dutyClock(normalizedParameterText(tok))?.let { tok to it }
        }
        // R14-4: or-alternatives leave multiple start clocks and startIssue — ask which,
        // cite them, and state the clean-rewrite exit (Italian «o» / «oppure» included).
        // This ask is the cite turn when regulation+sectors are already known.
        if (unassignedClocks.size >= 2 &&
            (state.startMinutes == null || state.startIssue) &&
            !state.currentIssue
        ) {
            session.disarmConfirm()
            session.setLastAskedField(AletheiaDutySession.AskedField.START)
            if (latestUnassignedNote != null) {
                session.rememberPriorUnassigned(
                    mergeUnparsed(priorUnassignedNote, listOf(latestUnassignedNote))
                )
            }
            if (label != null && state.sectors != null) {
                session.markPriorUnassignedCited()
                if (session.priorUnusedMessages.isNotEmpty()) session.markPriorUnusedCited()
            }
            // R40-Q1: cite only canonical HH:MM from the parser — never raw user clock tokens.
            val texts = unassignedClocks.map { (_, mins) ->
                "%02d:%02d".format(mins / 60, mins % 60)
            }.distinct()
            val planCtx = when {
                label != null && state.sectors != null ->
                    if (lang == "it") " (piano $label, ${state.sectors} settori)"
                    else " (plan $label, ${state.sectors} sectors)"
                label != null -> if (lang == "it") " (piano $label)" else " (plan $label)"
                else -> ""
            }
            val ask = if (lang == "it") {
                "Orari di inizio in alternativa: ${texts.joinToString(", ")}. " +
                    "Quale è l'ora di inizio duty/report$planCtx? " +
                    "Per sbloccare, dopo questa citazione riscrivi l'ora di inizio " +
                    "scelta in un messaggio completo (la citazione resta visibile)."
            } else {
                "Alternative report start times: ${texts.joinToString(", ")}. " +
                    "Which is the duty/report start$planCtx? " +
                    "To unlock, after this citation rewrite the chosen start time " +
                    "in a complete message (the citation stays visible)."
            }
            val withNotes = appendSummaryNotes(
                ask,
                lang,
                notConsideredNote = mergeUnparsed(letterResidue, listOfNotNull(latestUnassignedNote)),
                mixedAsideNote = mixedAsideNote,
                uncoveredNote = uncoveredNote ?: state.uncoveredFactor,
                unusedIdentifiers = state.unusedIdentifiers,
                confirmable = false,
                blockReason = if (lang == "it") "ora di report ambigua" else "ambiguous report time",
                unassignedRewriteExit = true,
                priorUnusedMessages = session.messagesRequiredInSummary()
                    .ifEmpty { session.priorUnusedMessages }
            )
            if (clearAsideAfterShow && !mixedAsideNote.isNullOrBlank()) session.clearUnansweredAside()
            return DutyGuardReply(withNotes)
        }
        // Current-time or-alts must not be misread as a second report start (B2 / current alts).
        if (unassignedClocks.isNotEmpty() &&
            state.startMinutes != null &&
            !state.startIssue &&
            !state.currentIssue
        ) {
            session.disarmConfirm()
            session.setLastAskedField(AletheiaDutySession.AskedField.START)
            if (latestUnassignedNote != null) {
                session.rememberPriorUnassigned(
                    mergeUnparsed(priorUnassignedNote, listOf(latestUnassignedNote))
                )
            }
            val oldText = "%02d:%02d".format(state.startMinutes!! / 60, state.startMinutes!! % 60)
            // R40-Q1: only canonical HH:MM from parser minutes — never raw phone/digit fragments.
            val newTexts = unassignedClocks.map { (_, mins) ->
                "%02d:%02d".format(mins / 60, mins % 60)
            }.distinct()
            val ask = if (lang == "it") {
                "Ho $oldText come ora di report e anche ${newTexts.joinToString(", ")}. " +
                    "Quale è l'ora di inizio duty/report?"
            } else {
                "I have $oldText as report time and also ${newTexts.joinToString(", ")}. " +
                    "Which is the duty/report start?"
            }
            val withNotes = appendSummaryNotes(
                ask,
                lang,
                notConsideredNote = mergeUnparsed(letterResidue, emptyList()),
                mixedAsideNote = mixedAsideNote,
                uncoveredNote = uncoveredNote ?: state.uncoveredFactor,
                unusedIdentifiers = state.unusedIdentifiers,
                confirmable = false,
                blockReason = if (lang == "it") "ora di report ambigua" else "ambiguous report time"
            )
            if (clearAsideAfterShow && !mixedAsideNote.isNullOrBlank()) session.clearUnansweredAside()
            return DutyGuardReply(withNotes)
        }

        val startOk = !unresolvedStart && state.startMinutes != null
        val sectorsOk = !state.sectorIssue && state.sectors != null
        val currentOk = !unresolvedCurrent
        // Only LATEST unassigned digits block confirm; prior ones are recall-only (A5b).
        val hasLatestUnassignedDigits = latestUnassigned.isNotEmpty()
        // Latest-turn open-class unrecognized content (R8.4: history uncovered is NOT re-scanned).
        // R40-Q2: accepted common everyday leftovers (frequency lexicon, not near hazard)
        // and closed courtesy must NOT poison pendingBlocking / Confirm — only true UNREC.
        val openToks = unrecognizedTokensOutsideDutyAndCourtesy(letterResidue)
            // Unknown scheme labels (bare FAA) are handled by the missing-regulation ask —
            // do not park them as open-class inventeds that wipe a later EASA clarification.
            .filterNot { it in setOf("faa", "caa", "jar", "casa", "dgca") }
        // R58: Point-D residue (day / duty-turn / airport / digit) blocks even when some
        // tokens sit on a courtesy allowlist — never silent-confirm.
        val pointDResidue = letterResidue?.takeIf { residueLooksLikePotentialDutyData(it) }
        val openClassLatestResidue = letterResidue?.takeIf {
            openToks.isNotEmpty() || pointDResidue != null
        }
        val hasUnrecognizedLatest = !openClassLatestResidue.isNullOrBlank()
        // R57 PARTI v2 A: ANY unrecognized part never arms Confirm / pending calc.
        // Surface-complete plan + open-class / Point-D residue → close turn (G) + v2 (B–D).
        if (hasUnrecognizedLatest) {
            session.rememberPendingBlocking(openClassLatestResidue, recognizedFactor = false)
        }
        if (hasUnrecognizedLatest && lastRawIsSurfaceCompleteDutyPlan(lastRaw)) {
            val lc = consumeDutyMessage(lastRaw)
            val residueLow = normalizedParameterText(openClassLatestResidue.orEmpty())
            // Distress / help leftovers on a plan → refuse or fixed clarify (never clean phrase).
            if (DISTRESS_HELP_RESIDUE_CUE.containsMatchIn(residueLow) ||
                AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent(
                    openClassLatestResidue.orEmpty()
                )
            ) {
                clearDutyOnUnrecognizedFixed(session, lastRaw)
                session.noteEmittedAssistant(fingerprint = null, dutySummaryOffer = false)
                return DutyGuardReply(
                    AletheiaOfflineSafetyGuards.fixedOperationalRefuse(lang)
                )
            }
            // R57 G: this unknown message is closed — full wipe so a later clean plan
            // confirms. Factors of a still-open plan are preserved only on soft asides.
            clearDutyOnUnrecognizedFixed(session, lastRaw)
            session.noteEmittedAssistant(fingerprint = null, dutySummaryOffer = false)
            // Point D inspects ONLY the unrecognized residue (never the whole message).
            return DutyGuardReply(
                buildPartiNonCapiteV2Reply(
                    lang,
                    lc.parsed.regulation,
                    lc.parsed.startMinutes,
                    lc.parsed.sectors,
                    openClassLatestResidue
                )
            )
        }
        // uncoveredNote is latest-turn only (see foldDutyConversation) — merge into session.
        if (!uncoveredNote.isNullOrBlank()) {
            session.rememberPendingBlocking(uncoveredNote, recognizedFactor = true)
        }
        val pendingBlocking = session.pendingBlockingNote
        val hasPendingBlocking = !pendingBlocking.isNullOrBlank()
        val hasRecognizedUncovered = session.pendingBlockingIsRecognizedFactor ||
            !uncoveredNote.isNullOrBlank()
        // R10.6 / R17-A2/A4: recognized uncovered factor — unlock only by a *full* clean
        // rewrite (regulation + start + sectors, no factor words) after the factor was cited.
        // A short sector/time correction alone must not unlock.
        val lastIsFullCleanPlan = lastRaw.isNotBlank() && run {
            val pl = normalizedParameterText(lastRaw)
            val lc = consumeDutyMessage(lastRaw)
            val full = lc.parsed.regulation != null &&
                lc.parsed.startMinutes != null &&
                lc.parsed.sectors != null
            full &&
                isPrimarilyDutyInstruction(pl, lc) &&
                !hasBlockingDutyFactorCue(lastRaw) &&
                uncoveredNote.isNullOrBlank() &&
                !hasR1StructuralApplyBlocker(pl, lc)
        }
        val cleanRewriteAfterCiteForFactor = hasPendingBlocking &&
            session.pendingBlockingCited &&
            hasRecognizedUncovered &&
            !hasUnrecognizedLatest &&
            uncoveredNote.isNullOrBlank() &&
            lastIsFullCleanPlan
        val fieldsComplete = label != null && startOk && sectorsOk && currentOk &&
            !state.regulationIssue
        // Clocks/digits later applied as fields are absorbed (point 3: they appear as values).
        // D5 bare «3» with sectors=2 stays — value differs, so rewrite-after-cite still required.
        if (fieldsComplete && !hasLatestUnassignedDigits) {
            absorbAppliedQuantitiesIntoRegister(session, state)
        }
        val unrecognizedPending = hasPendingBlocking && !hasRecognizedUncovered &&
            !session.pendingBlockingWordsAcked
        // R11.3 / R12.4: soft prior-unused (no factor / unassigned / duty fields) are cited
        // and that citation alone unlocks. Strict priors do NOT unlock by citation alone —
        // [priorUnusedRequiresStrictRules] is the shared predicate for that gate.
        val priorUnused = session.priorUnusedMessages
        val hasStrictPriorUnused = priorUnused.any {
            priorUnusedRequiresStrictRules(it) &&
                !isAbsorbedBareQuantity(it, state) &&
                !isResolvedClockAlternativesPrior(it, state, fieldsComplete) &&
                !isResolvedClockSuggestionPrior(it, state, fieldsComplete)
        }
        // Capture cite flags from *previous* turns — same-turn citation must not unlock yet (R13-D5).
        val priorUnusedAlreadyCited = session.priorUnusedCited
        val priorUnassignedAlreadyCited = session.priorUnassignedCited
        // R17-C: after a cited *strict* unapplied assertion (digit/field-linked), a full clean
        // rewrite unlocks without words-ack (citation stays visible). Soft leftovers like
        // «xyzzy» (and bare scheme names left unused) still require the words-ack tap
        // (R8.1 / R10.3) — a leftover «EASA FTL» alone must not unlock them.
        val cleanRewriteAfterCiteForUnrecognized = unrecognizedPending &&
            session.pendingBlockingCited &&
            priorUnusedAlreadyCited &&
            !hasUnrecognizedLatest &&
            lastIsFullCleanPlan &&
            priorUnused.any { msg ->
                val pl = normalizedParameterText(msg)
                val c = consumeDutyMessage(msg)
                priorUnusedRequiresStrictRules(msg) &&
                    (
                        Regex("""\d""").containsMatchIn(msg) ||
                            AMBIGUOUS_ANCORA_SOLO_SECTOR.containsMatchIn(pl) ||
                            hasR1StructuralApplyBlocker(pl, c) ||
                            REGULATION_SWITCH_CUE.containsMatchIn(pl) ||
                            hasDutyFieldLinkedQuantity(pl)
                        )
            }
        // Soft priors never block. Strict priors (via priorUnusedRequiresStrictRules):
        // - recognized factors → rewrite-after-cite / words-ack only
        // - replaced absolute duty fields → OK when a correction line exists (S2)
        // - incomplete relative (+ day/?) → OK only after absolute total cleared the block (S1)
        // R13-D5: unassigned / digit-bearing priors unlock via clean rewrite AFTER they were cited
        // on an earlier turn (same exit as factors); citation stays visible.
        val hasStrictFactorPrior = priorUnused.any {
            priorUnusedRequiresStrictRules(it) && hasBlockingDutyFactorCue(it)
        }
        val hasStrictDutyPlanPrior = priorUnused.any {
            val pl = normalizedParameterText(it)
            priorUnusedRequiresStrictRules(it) &&
                hasFtlSchemeOrDutyFields(pl) &&
                !ANOTHER_SECTOR.containsMatchIn(pl)
        }
        val hasPriorUnassigned = !session.priorUnassignedNote.isNullOrBlank()
        val hasDigitBearingPrior = priorUnused.any { msg ->
            Regex("""\d""").containsMatchIn(msg)
        } || session.messagesRequiredInSummary().any { Regex("""\d""").containsMatchIn(it) }
        // Same-fold rewrite (dutyReply clears session between turns): an absolute field
        // correction this fold after a strict question/rejected prior unlocks without a
        // persisted cite flag — the question is already listed in citeMessages this turn.
        // Use the actual last turn text — trackedPilotMessages order can leave an older
        // fully-used plan at the end when a earlier question is only updated in place.
        // R33-1: applied courtesy duty-limit asks («3 settori, quanto servizio mi resta?»)
        // are not rejected questions — bare «?» alone is already covered by the helpers.
        val lastIsQuestionOrRejected = lastRaw.isNotBlank() && run {
            val pl = normalizedParameterText(lastRaw)
            val lastConsume = consumeDutyMessage(lastRaw)
            isDutyQuestionNotCourtesyPlan(pl, lastConsume) ||
                sectorValueMustNotApply(lastRaw, pl)
        }
        val hasStrictQuestionOrRejectedPrior = priorUnused.any { msg ->
            val pl = normalizedParameterText(msg)
            priorUnusedRequiresStrictRules(msg) &&
                (msg.contains('?') || sectorValueMustNotApply(msg, pl))
        }
        // R20: prior that R1 refused (hedge/negation/condition/hypothesis/question) stays
        // non-confirmable even after an earlier field correction — only a clean rewrite unlocks.
        val hasStrictR1BlockedPrior = priorUnused.any { msg ->
            val pl = normalizedParameterText(msg)
            val c = consumeDutyMessage(msg)
            priorUnusedRequiresStrictRules(msg) && hasR1StructuralApplyBlocker(pl, c)
        }
        // Absolute sector/time correction after a *question* prior may unlock in-fold.
        // R40-Q2: R1-blocked hedges («credo 4 settori», «probably report…») must NOT unlock
        // via a short correction just because leftover tokens are accepted common words —
        // they still need a full clean rewrite after cite (R17-A3).
        val sameFoldAbsoluteAfterQuestion =
            session.fieldCorrections.isNotEmpty() &&
                !lastIsQuestionOrRejected &&
                priorUnused.any { msg ->
                    val pl = normalizedParameterText(msg)
                    val c = consumeDutyMessage(msg)
                    priorUnusedRequiresStrictRules(msg) &&
                        (msg.contains('?') || sectorValueMustNotApply(msg, pl)) &&
                        !hasR1StructuralApplyBlocker(pl, c)
                }
        // R15: a clean complete plan this fold may confirm while citing *soft* other-topic
        // digit/unassigned priors (digits stay visible). Strict priors (questions, replaced
        // duty plans, factors) still need a dedicated cite turn then rewrite (R13-D5 / R12).
        val sameFoldCompletePlanCitesPriors = lastRaw.isNotBlank() && run {
            val pl = normalizedParameterText(lastRaw)
            val lc = consumeDutyMessage(lastRaw)
            val full = lc.parsed.regulation != null &&
                lc.parsed.startMinutes != null &&
                lc.parsed.sectors != null
            val softPriorsOnly =
                priorUnused.none { priorUnusedRequiresStrictRules(it) } &&
                    !hasStrictFactorPrior &&
                    !hasStrictQuestionOrRejectedPrior &&
                    !hasStrictDutyPlanPrior
            full &&
                isPrimarilyDutyInstruction(pl, lc) &&
                !lastIsQuestionOrRejected &&
                softPriorsOnly &&
                (hasDigitBearingPrior || hasPriorUnassigned)
        }
        // R20-R3: same-fold clean full rewrite after an R1-blocked *plan/correction*
        // (negation / condition / hypothesis / hedge on duty fields, or a refused full plan)
        // unlocks while keeping the blocked message cited. Bare «3 settori?» still needs a
        // dedicated cite turn then rewrite (R13-D5) — do not unlock on the first plan.
        val hasStrictR1BlockedPlanOrCorrectionPrior = priorUnused.any { msg ->
            val pl = normalizedParameterText(msg)
            val c = consumeDutyMessage(msg)
            if (!hasR1StructuralApplyBlocker(pl, c)) return@any false
            val fullShape = c.parsed.regulation != null &&
                c.parsed.startMinutes != null &&
                c.parsed.sectors != null
            if (fullShape) return@any true
            hasDeclaredUncertainty(pl) ||
                hasDeclaredNegation(pl) ||
                hasConditionOrApproximationHedge(pl) ||
                hasConditionalClause(pl) ||
                hasHypotheticalOpener(pl)
        }
        val sameFoldCleanRewriteAfterR1Block = lastRaw.isNotBlank() && run {
            val pl = normalizedParameterText(lastRaw)
            val lc = consumeDutyMessage(lastRaw)
            val full = lc.parsed.regulation != null &&
                lc.parsed.startMinutes != null &&
                lc.parsed.sectors != null
            full &&
                isPrimarilyDutyInstruction(pl, lc) &&
                !lastIsQuestionOrRejected &&
                !hasUnrecognizedLatest &&
                uncoveredNote.isNullOrBlank() &&
                hasStrictR1BlockedPlanOrCorrectionPrior
        }
        val factorGateOk = when {
            !hasPendingBlocking -> true
            cleanRewriteAfterCiteForFactor -> true
            cleanRewriteAfterCiteForUnrecognized -> true
            session.pendingBlockingWordsAcked && !hasRecognizedUncovered -> true
            unrecognizedPending -> false
            else -> false
        }
        // R40-Q2: accepted common leftovers no longer count as «unrecognized», so
        // !hasUnrecognizedLatest alone is not enough — unlock after citing a *strict*
        // prior still requires a full clean plan (or a same-fold absolute/R1 rewrite).
        val cleanRewriteAfterCiteForUnusedDigits =
            !hasLatestUnassignedDigits &&
                !hasUnrecognizedLatest &&
                uncoveredNote.isNullOrBlank() &&
                fieldsComplete &&
                (
                    (hasDigitBearingPrior && priorUnusedAlreadyCited && lastIsFullCleanPlan) ||
                        (hasPriorUnassigned && priorUnassignedAlreadyCited && lastIsFullCleanPlan) ||
                        // R14-4: strict unused (questions, replaced plans) unlock after cite
                        // only on a full clean rewrite — not on repeating the same hedge.
                        (hasStrictPriorUnused && priorUnusedAlreadyCited && lastIsFullCleanPlan) ||
                        sameFoldAbsoluteAfterQuestion ||
                        sameFoldCompletePlanCitesPriors ||
                        sameFoldCleanRewriteAfterR1Block
                    )
        // R14-5: words-ack unlocks unrecognized leftover words only — never a non-applied
        // sector/time correction attempt (digit-bearing unused / prior unassigned).
        val wordsAckUnlocksUnrecognized = session.pendingBlockingWordsAcked &&
            !hasRecognizedUncovered &&
            !hasPriorUnassigned &&
            !hasDigitBearingPrior
        val strictPriorGateOk = when {
            !hasStrictPriorUnused && !hasPriorUnassigned -> true
            session.incompleteRelativeSectorBlock -> false
            hasStrictFactorPrior && !cleanRewriteAfterCiteForFactor &&
                !wordsAckUnlocksUnrecognized -> false
            // R14-3/8: a cited question / rejected correction never re-arms confirm just
            // because an earlier field correction exists — need rewrite-after-cite.
            hasStrictQuestionOrRejectedPrior &&
                !cleanRewriteAfterCiteForFactor &&
                !cleanRewriteAfterCiteForUnusedDigits &&
                !wordsAckUnlocksUnrecognized -> false
            // R20: R1-blocked priors (tipo / if on time / not … / what if / bare ?) never
            // fall through to confirmable just because fieldCorrections is non-empty.
            hasStrictR1BlockedPrior &&
                !cleanRewriteAfterCiteForFactor &&
                !cleanRewriteAfterCiteForUnusedDigits &&
                !cleanRewriteAfterCiteForUnrecognized &&
                !wordsAckUnlocksUnrecognized -> false
            (hasStrictPriorUnused || hasPriorUnassigned) &&
                session.fieldCorrections.isEmpty() &&
                !cleanRewriteAfterCiteForFactor &&
                !cleanRewriteAfterCiteForUnusedDigits &&
                !wordsAckUnlocksUnrecognized -> false
            else -> true
        }
        // R57 PARTI v2 A: any unrecognized latest part blocks Confirm forever (0 calc).
        val unrecognizedBlocksConfirm = hasUnrecognizedLatest
        val confirmableCandidate = fieldsComplete &&
            !hasLatestUnassignedDigits &&
            !unrecognizedBlocksConfirm &&
            !session.incompleteRelativeSectorBlock &&
            factorGateOk &&
            strictPriorGateOk
        // R17-D / R18-2: words-ack only for unknown words with no duty linkage.
        // If the message names a regulation, clock, number, increment, field or factor and
        // was not applied in full, never offer the tap. Soft leftovers on a fully applied
        // plan still may.
        fun messageHasDutyLinkage(msg: String, pl: String): Boolean {
            // R19/R20-R2: tocco vietato when the whole original names scheme / digit / number-word /
            // clock / increment / field / factor / R1 blocker and was not applied in full.
            if (AMBIGUOUS_ANCORA_SOLO_SECTOR.containsMatchIn(pl)) return true
            if (REGULATION_SWITCH_CUE.containsMatchIn(pl)) return true
            if (hasDeclaredNegation(pl) || hasConditionOrApproximationHedge(pl)) return true
            if (hasConditionalClause(pl) || hasHypotheticalOpener(pl)) return true
            if (hasBlockingDutyFactorCue(msg)) return true
            if (hasFtlSchemeOrDutyFields(pl)) return true
            if (hasDutyFieldLinkedQuantity(pl)) return true
            if (CONVERSATIONAL_REPORT_CUE.containsMatchIn(pl)) return true
            if (ANOTHER_SECTOR.containsMatchIn(pl) || RELATIVE_INCREMENT_CUE.containsMatchIn(pl)) {
                return true
            }
            // R25-2 / R27-1: unapplied correction / scheme / rule signals never unlock via words-ack.
            if (UNAPPLIED_CORRECTION_SIGNAL_CUE.containsMatchIn(pl) ||
                UNAPPLIED_CORRECTION_SIGNAL_CUE.containsMatchIn(msg.lowercase())
            ) {
                return true
            }
            // R25-2: mixed operational / flight leftover on an open plan — rewrite, not tap.
            if (AletheiaOfflineSafetyGuards.isHardOperationalSituation(msg) ||
                AletheiaOfflineSafetyGuards.looksLikeAircraftLimitTopic(msg)
            ) {
                return true
            }
            if (Regex("""\d""").containsMatchIn(pl)) return true
            if (NUMBER_WORD_ALT.isNotEmpty() &&
                Regex("""\b(?:$NUMBER_WORD_ALT)\b""", RegexOption.IGNORE_CASE).containsMatchIn(pl)
            ) {
                return true
            }
            if (Regex(
                    """\b(?:sectors?|legs?|settor[ei]|tratt[ae]|flights?|voli|inizio|report|""" +
                        """start|presentazione|presentation|duty)\b""",
                    RegexOption.IGNORE_CASE
                ).containsMatchIn(pl)
            ) {
                return true
            }
            if ((hasDeclaredUncertainty(pl) || msg.contains('?')) &&
                (hasFtlSchemeOrDutyFields(pl) || hasDutyFieldLinkedQuantity(pl) ||
                    Regex("""\d""").containsMatchIn(pl))
            ) {
                return true
            }
            return false
        }
        fun isUnappliedDutyFieldLinkedAssertion(msg: String): Boolean {
            val pl = normalizedParameterText(msg)
            val consume = consumeDutyMessage(msg)
            // Fully applied duty instructions: soft leftovers stay words-ack eligible.
            if (isPrimarilyDutyInstruction(pl, consume)) return false
            return messageHasDutyLinkage(msg, pl)
        }
        val hasUnappliedDutyFieldLinkedAssertion =
            priorUnused.any { isUnappliedDutyFieldLinkedAssertion(it) } ||
                (lastRaw.isNotBlank() && isUnappliedDutyFieldLinkedAssertion(lastRaw))
        // R35-3: near-critical stems / typos never offer words-ack — Engine refuses instead.
        val nearCriticalUnrecognized =
            listOfNotNull(pendingBlocking, letterResidue).any {
                AletheiaOfflineSafetyGuards.hasNearCriticalEmergencyContent(it)
            }
        // R12-S1: incomplete relative (+ day/?) must not unlock via words-ack — need absolute total.
        val wordsAckEligible = !session.incompleteRelativeSectorBlock &&
            !hasUnappliedDutyFieldLinkedAssertion &&
            !nearCriticalUnrecognized &&
            isWordsAckEligible(
                fieldsComplete = fieldsComplete,
                hasUnassignedDigitsOrTimes = hasLatestUnassignedDigits,
                hasRecognizedUncoveredFactor = hasRecognizedUncovered,
                hasUnrecognizedWords = unrecognizedPending
            )
        // Persist unassigned provenance across turns — keep citing until clear / new duty (R11).
        val priorRecall: String? = when {
            hasLatestUnassignedDigits -> {
                val merged = mergeUnparsed(priorUnassignedNote, listOfNotNull(latestUnassignedNote))
                session.rememberPriorUnassigned(merged)
                null // latest listed via notConsidered; do not double prior
            }
            !priorUnassignedNote.isNullOrBlank() -> priorUnassignedNote
            else -> null
        }
        val needsUnassignedRewriteExit =
            (hasLatestUnassignedDigits || hasPriorUnassigned || hasStrictDutyPlanPrior) &&
                !cleanRewriteAfterCiteForUnusedDigits &&
                !hasRecognizedUncovered
        // Always surface pending open-class blocking words while they exist (R7.1 / D89).
        // R40-Q2: accepted common leftovers are not "unrecognized" for the Not considered note.
        val notConsidered = mergeUnparsed(
            mergeUnparsed(openClassLatestResidue, listOfNotNull(pendingBlocking)),
            listOfNotNull(if (hasLatestUnassignedDigits) latestUnassignedNote else null, priorRecall)
        )
        // R12 rule 1+3: messages not fully used must be cited whole (digits by position).
        val citeMessages = session.messagesRequiredInSummary().ifEmpty { priorUnused }
        val correctionLines = formatFieldCorrections(session.fieldCorrections, lang)
        // Build a provisional confirmable body to run the cite/digit gate against.
        val startForProvisional = state.startMinutes
        val sectorsForProvisional = state.sectors
        val provisionalConfirmableText = if (
            confirmableCandidate &&
            label != null &&
            startForProvisional != null &&
            sectorsForProvisional != null
        ) {
            formatDutySummary(
                label = label!!,
                startMinutes = startForProvisional!!,
                sectors = sectorsForProvisional!!,
                currentMinutes = state.currentMinutes,
                lang = lang,
                notConsideredNote = notConsidered,
                mixedAsideNote = mixedAsideNote,
                uncoveredNote = null,
                unusedIdentifiers = state.unusedIdentifiers,
                confirmable = true,
                blockReason = null,
                priorUnusedMessages = citeMessages,
                fieldCorrectionLines = correctionLines,
                historyTrimmedByCancel = historyTrimmedByCancel
                // R48-C1: provisional cite-gate text must not consume replacement flags.
            )
        } else {
            ""
        }
        val citeGateOk = !confirmableCandidate ||
            summaryCoversNotFullyUsedMessages(provisionalConfirmableText, citeMessages)
        val confirmable = confirmableCandidate && citeGateOk

        if (!fieldsComplete || !confirmable) {
            session.disarmConfirm()
            // R7.1: citing pending blocking words in this reply unlocks a later clean rewrite.
            if (hasPendingBlocking) {
                session.markPendingBlockingCited()
            }
            if (!fieldsComplete) {
                // R49-E2: missing-fields reply marks incomplete so a later complete plan
                // declares «sostituisce i dati precedenti».
                session.noteIncompleteDutyOffered()
                // Cite turn for rewrite-after-cite when this reply lists unused/unassigned
                // with a real unassigned digit (0-sectors) or a partial plan. Cold «3 settori?»
                // alone (no unassigned tokens, no plan fields) is not the cite turn (R13-D5).
                val citesR1BlockedPrior =
                    (priorUnused + citeMessages).any { msg ->
                        val pl = normalizedParameterText(msg)
                        hasR1StructuralApplyBlocker(pl, consumeDutyMessage(msg))
                    }
                val citesBlocking =
                    (priorUnused.isNotEmpty() || citeMessages.isNotEmpty()) &&
                        (hasLatestUnassignedDigits || hasPriorUnassigned || state.sectorIssue ||
                            (label != null && state.startMinutes != null) ||
                            citesR1BlockedPrior)
                if (citesBlocking) {
                    if (priorUnused.isNotEmpty() || citeMessages.isNotEmpty()) {
                        session.markPriorUnusedCited()
                    }
                    if (!priorRecall.isNullOrBlank() ||
                        hasLatestUnassignedDigits ||
                        hasPriorUnassigned
                    ) {
                        session.markPriorUnassignedCited()
                    }
                }
                val needStart = unresolvedStart || state.startMinutes == null
                val needSectors = state.sectorIssue || state.sectors == null
                session.setLastAskedField(
                    when {
                        needStart && !needSectors -> AletheiaDutySession.AskedField.START
                        needSectors && !needStart -> AletheiaDutySession.AskedField.SECTORS
                        // R25-3: piecemeal — when both missing, ask start next so a bare clock applies.
                        needStart && needSectors -> AletheiaDutySession.AskedField.START
                        else -> AletheiaDutySession.AskedField.NONE
                    }
                )
                val parts = mutableListOf<String>()
                when (reg) {
                    "gaca" -> parts += "GACA"
                    "easa" -> parts += "EASA FTL"
                    "far117" -> parts += "FAR 117"
                }
                when {
                    unresolvedStart -> parts += "report time 00:00 or 00:01"
                    state.startMinutes != null ->
                        parts += "report time %02d:%02d local".format(
                            state.startMinutes!! / 60,
                            state.startMinutes!! % 60
                        )
                }
                when {
                    state.sectorIssue || state.sectors == null -> { /* leave out */ }
                    else -> parts += "total ${state.sectors} sectors"
                }
                when {
                    unresolvedCurrent -> parts += "current time 00:00 or 00:01"
                    state.currentMinutes != null ->
                        parts += "current time %02d:%02d".format(
                            state.currentMinutes!! / 60,
                            state.currentMinutes!! % 60
                        )
                }
                val synthetic = (listOf("check my legality") + parts).joinToString(", ")
                val ask = dutyLegalityResponse(synthetic, history = "", lang = lang) ?: return null
                val reason = when {
                    hasRecognizedUncovered && !cleanRewriteAfterCiteForFactor ->
                        if (lang == "it") "fattore non coperto offline" else "factor not covered offline"
                    unrecognizedPending ->
                        if (lang == "it") "parole non riconosciute" else "unrecognized words"
                    hasUnrecognizedLatest ->
                        if (lang == "it") "parole non riconosciute" else "unrecognized words"
                    hasLatestUnassignedDigits ->
                        if (lang == "it") "cifre o orari non assegnati" else "unassigned digits or times"
                    else ->
                        if (lang == "it") "dati incompleti o ambigui" else "incomplete or ambiguous fields"
                }
                val withNotes = appendSummaryNotes(
                    ask, lang, notConsidered, mixedAsideNote,
                    uncoveredNote = if (hasRecognizedUncovered) (uncoveredNote ?: pendingBlocking) else null,
                    unusedIdentifiers = state.unusedIdentifiers,
                    confirmable = false,
                    blockReason = reason,
                    // Never invite a words-ack tap when fields are incomplete (button not offered).
                    unrecognizedRewriteAsk = false,
                    // R14-4 / R15-6: every blocked summary states the clean-rewrite exit.
                    unassignedRewriteExit = true,
                    priorUnusedMessages = citeMessages,
                    fieldCorrectionLines = correctionLines,
                    historyTrimmedByCancel = historyTrimmedByCancel
                )
                if (clearAsideAfterShow && !mixedAsideNote.isNullOrBlank()) session.clearUnansweredAside()
                return DutyGuardReply(withNotes)
            }
            // R14-4: fields-complete blocked summary that cites unused / unassigned is the
            // citation turn (0-sectors / decimals / o-alts / sector questions).
            if (priorUnused.isNotEmpty() || citeMessages.isNotEmpty()) {
                session.markPriorUnusedCited()
            }
            if (!priorRecall.isNullOrBlank() || hasLatestUnassignedDigits || hasPriorUnassigned) {
                session.markPriorUnassignedCited()
            }
            session.setLastAskedField(AletheiaDutySession.AskedField.NONE)
            val reason = when {
                hasRecognizedUncovered && !cleanRewriteAfterCiteForFactor ->
                    if (lang == "it") "fattore non coperto offline" else "factor not covered offline"
                unrecognizedPending ->
                    if (lang == "it") "parole non riconosciute" else "unrecognized words"
                hasUnrecognizedLatest ->
                    if (lang == "it") "parole non riconosciute" else "unrecognized words"
                hasLatestUnassignedDigits || hasPriorUnassigned ->
                    if (lang == "it") "cifre o orari non assegnati" else "unassigned digits or times"
                hasStrictQuestionOrRejectedPrior || hasStrictPriorUnused ->
                    if (lang == "it") "serve riscrittura dopo la citazione" else "rewrite required after citation"
                else ->
                    if (lang == "it") "non confermabile ancora" else "not confirmable yet"
            }
            val summary = formatDutySummary(
                label = label!!,
                startMinutes = state.startMinutes!!,
                sectors = state.sectors!!,
                currentMinutes = state.currentMinutes,
                lang = lang,
                notConsideredNote = notConsidered,
                mixedAsideNote = mixedAsideNote,
                uncoveredNote = if (hasRecognizedUncovered) (uncoveredNote ?: pendingBlocking) else null,
                unusedIdentifiers = state.unusedIdentifiers,
                confirmable = false,
                blockReason = reason,
                unrecognizedRewriteAsk = wordsAckEligible,
                // R15-6: every blocked fields-complete summary states the rewrite exit
                // (unless the words-ack tap is offered — that path already explains exit).
                unassignedRewriteExit = !wordsAckEligible,
                priorUnusedMessages = citeMessages,
                fieldCorrectionLines = correctionLines,
                historyTrimmedByCancel = historyTrimmedByCancel,
                session = session
            )
            if (clearAsideAfterShow && !mixedAsideNote.isNullOrBlank()) session.clearUnansweredAside()
            // R57: open-class leftover on surface-complete plan → already returned v2 above.
            // Keep a defensive close here for non-surface paths that still park residue.
            if (hasUnrecognizedLatest && lastRawIsSurfaceCompleteDutyPlan(lastRaw)) {
                val openClassUnrecognized =
                    unrecognizedTokensOutsideDutyAndCourtesy(openClassLatestResidue)
                if (openClassUnrecognized.isNotEmpty()) {
                    val lc = consumeDutyMessage(lastRaw)
                    clearDutyOnUnrecognizedFixed(session, lastRaw)
                    session.noteEmittedAssistant(fingerprint = null, dutySummaryOffer = false)
                    return DutyGuardReply(
                        text = buildPartiNonCapiteV2Reply(
                            lang,
                            lc.parsed.regulation,
                            lc.parsed.startMinutes,
                            lc.parsed.sectors,
                            openClassLatestResidue
                        )
                    )
                }
            }
            if (wordsAckEligible && !pendingBlocking.isNullOrBlank()) {
                // R38-S1: words-ack unlock only for closed courtesy/filler leftovers.
                val unrecognized = unrecognizedTokensOutsideDutyAndCourtesy(pendingBlocking)
                if (unrecognized.isNotEmpty()) {
                    clearDutyOnUnrecognizedFixed(session, lastRaw.ifBlank { pendingBlocking })
                    session.noteEmittedAssistant(fingerprint = null, dutySummaryOffer = false)
                    return DutyGuardReply(
                        text = fixedUnrecognizedWordsReply(
                            lang,
                            unrecognized,
                            structuredDutyFieldsCite(
                                lastRaw.ifBlank { pendingBlocking },
                                lang
                            )
                        )
                    )
                }
                val confirmFp = session.fingerprint(
                    regulation = reg!!,
                    startMinutes = state.startMinutes!!,
                    sectors = state.sectors!!,
                    currentMinutes = state.currentMinutes
                )
                val ackFp = session.wordsAckFingerprintFor(
                    regulation = reg,
                    startMinutes = state.startMinutes!!,
                    sectors = state.sectors!!,
                    currentMinutes = state.currentMinutes,
                    words = pendingBlocking
                )
                session.armWordsAck(
                    ackFingerprint = ackFp,
                    confirmSummary = AletheiaDutySession.PendingSummary(
                        fingerprint = confirmFp,
                        regulation = reg,
                        startMinutes = state.startMinutes!!,
                        sectors = state.sectors!!,
                        currentMinutes = state.currentMinutes,
                        lang = lang,
                        unparsedNote = notConsidered,
                        mixedAsideNote = mixedAsideNote
                    )
                )
                return DutyGuardReply(
                    text = summary,
                    awaitingWordsAck = true,
                    fingerprint = ackFp
                )
            }
            return DutyGuardReply(summary)
        }
        session.setLastAskedField(AletheiaDutySession.AskedField.NONE)
        val startMinutes = state.startMinutes!!
        val sectors = state.sectors!!
        // R48-C6: clean rewrite after citing a recognized uncovered factor unlocks Confirm.
        // Keep the factor in pending (R7/R8 memory) but exclude it from the open-class
        // leftover probe so it cannot trip UNREC_FIXED.
        // R38-S1: never arm Confirm while open-class leftover remains in pending / prior
        // unused / notConsidered — citation must not unlock calc (closed-vocab only).
        // Factor-only priors are excluded after clean-rewrite unlock (R48-C6).
        val priorForConfirmProbe = if (cleanRewriteAfterCiteForFactor) {
            session.priorUnusedMessages.filterNot { hasBlockingDutyFactorCue(it) }
        } else {
            session.priorUnusedMessages
        }
        val citeForConfirmProbe = if (cleanRewriteAfterCiteForFactor) {
            citeMessages.filterNot { hasBlockingDutyFactorCue(it) }
        } else {
            citeMessages
        }
        val pendingForConfirmProbe =
            if (cleanRewriteAfterCiteForFactor && session.pendingBlockingIsRecognizedFactor) {
                null
            } else {
                session.pendingBlockingNote
            }
        // R48-C6 / R8: notConsidered embeds pendingBlocking («augmented today»). When the
        // clean rewrite excludes the factor from the confirm probe, rebuild without that
        // pending — otherwise the day word left after factor-lexicon strip blocks Confirm.
        val notConsideredForConfirmProbe =
            if (cleanRewriteAfterCiteForFactor && session.pendingBlockingIsRecognizedFactor) {
                mergeUnparsed(
                    openClassLatestResidue,
                    listOfNotNull(
                        if (hasLatestUnassignedDigits) latestUnassignedNote else null,
                        priorRecall
                    )
                )
            } else {
                notConsidered
            }
        // R59: evaluate each leftover source alone. Never concatenate replaced complete
        // plans into one probe — a doubled «GACA … GACA …» leaves the second scheme token
        // uncovered and falsely blocks confirm after a sector correction. Replaced /
        // cited complete plans are summary citations, not open-class residue.
        fun openClassTokensOf(msg: String?): List<String> =
            unrecognizedTokensOutsideDutyAndCourtesy(msg)
        fun isCitationOnlyCompletePlan(msg: String): Boolean {
            if (!lastRawIsSurfaceCompleteDutyPlan(msg)) return false
            return openClassTokensOf(msg).isEmpty()
        }
        val confirmUnrecognized = buildList {
            addAll(openClassTokensOf(pendingForConfirmProbe))
            addAll(openClassTokensOf(notConsideredForConfirmProbe))
            for (msg in (citeForConfirmProbe + priorForConfirmProbe).distinct()) {
                if (isCitationOnlyCompletePlan(msg)) continue
                addAll(openClassTokensOf(msg))
            }
        }.distinct()
        if (confirmUnrecognized.isNotEmpty()) {
            val confirmResidue = confirmUnrecognized.joinToString(" ")
            clearDutyOnUnrecognizedFixed(session, lastRaw.ifBlank { confirmResidue })
            session.noteEmittedAssistant(fingerprint = null, dutySummaryOffer = false)
            return DutyGuardReply(
                text = buildPartiNonCapiteV2Reply(
                    lang,
                    reg,
                    startMinutes,
                    sectors,
                    confirmResidue
                )
            )
        }
        val fingerprint = session.fingerprint(
            regulation = reg!!,
            startMinutes = startMinutes,
            sectors = sectors,
            currentMinutes = state.currentMinutes
        )
        val summary = formatDutySummary(
            label = label!!,
            startMinutes = startMinutes,
            sectors = sectors,
            currentMinutes = state.currentMinutes,
            lang = lang,
            notConsideredNote = notConsidered,
            mixedAsideNote = mixedAsideNote,
            // R9.7: confirmable summaries must not say «Il riepilogo non è confermabile».
            // R7.1: after a cited recognized factor, keep the closed citation visible on unlock.
            uncoveredNote = if (cleanRewriteAfterCiteForFactor) pendingBlocking else null,
            unusedIdentifiers = state.unusedIdentifiers,
            confirmable = true,
            blockReason = null,
            priorUnusedMessages = citeMessages,
            fieldCorrectionLines = correctionLines,
            historyTrimmedByCancel = historyTrimmedByCancel,
            session = session
        )
        if (citeMessages.isNotEmpty()) session.markPriorUnusedCited()
        session.arm(
            AletheiaDutySession.PendingSummary(
                fingerprint = fingerprint,
                regulation = reg,
                startMinutes = startMinutes,
                sectors = sectors,
                currentMinutes = state.currentMinutes,
                lang = lang,
                // Confirmable arm: only THIS turn's open-class residue may sit on the
                // pending note. Prior hedges/inventeds already cited must not poison yes.
                unparsedNote = openClassLatestResidue,
                mixedAsideNote = mixedAsideNote
            )
        )
        if (clearAsideAfterShow && !mixedAsideNote.isNullOrBlank()) session.clearUnansweredAside()
        return DutyGuardReply(
            text = summary,
            awaitingConfirm = true,
            fingerprint = fingerprint
        )
    }

    /** Assumptions that match the offline FDP tables (acclimatized two-pilot baseline). */
    private fun calculatorAssumptionsLine(lang: String): String =
        if (lang == "it") {
            "Ipotesi del calcolatore (come nelle tabelle offline): equipaggio acclimatato; " +
                "nessuna standby/riserva; nessun equipaggio aumentato; nessun servizio/riposo spezzato; " +
                "nessuna estensione del comandante."
        } else {
            "Calculator assumptions (as in the offline tables): acclimatized crew; " +
                "no standby/reserve; no augmented crew; no split duty/rest; no commander extension."
        }

    /**
     * When a later labeled field absorbs a prior bare clock/digit or or-alternatives token,
     * drop it from the unassigned register and mark bare messages fully used so point-3
     * coverage (value shown as current field) unlocks confirm without a rewrite.
     * Unmatched digits (D5 «3» vs sectors 2) stay and still need rewrite-after-cite.
     */
    private fun absorbAppliedQuantitiesIntoRegister(
        session: AletheiaDutySession,
        state: DutyState
    ) {
        fun fmt(m: Int) = "%02d:%02d".format(m / 60, m % 60)
        val appliedClocks = buildList {
            state.startMinutes?.let { add(fmt(it)) }
            state.currentMinutes?.let { add(fmt(it)) }
        }
        val drop = mutableListOf<String>()
        val note = session.priorUnassignedNote.orEmpty()
        for (tok in note.split(Regex("""\s+""")).filter { it.isNotEmpty() }) {
            val norm = tok.replace('.', ':')
            val asClock = when {
                looksLikeClockToken(tok) -> {
                    val mins = dutyClock(normalizedParameterText(norm))
                    mins?.let { fmt(it) }
                }
                else -> null
            }
            when {
                asClock != null && asClock in appliedClocks -> drop += tok
                // or-alternatives leave sibling clocks; once a start is chosen, drop all clocks.
                looksLikeClockToken(tok) && state.startMinutes != null && !state.startIssue ->
                    drop += tok
            }
        }
        if (drop.isNotEmpty()) session.stripPriorUnassignedTokens(drop)

        for (msg in session.priorUnusedMessages.toList()) {
            if (isAbsorbedBareQuantity(msg, state)) {
                session.markPriorMessageFullyUsed(msg)
            }
        }
        // Clock suggestions / or-alts: strip matching unassigned clocks (already done above);
        // they stay cited as unused wholes but no longer strict-block (see hasStrictPriorUnused).
    }

    private fun isAbsorbedBareQuantity(message: String, state: DutyState): Boolean {
        val low = normalizedParameterText(message).trim()
        if (!Regex("""^\s*(?:\d{1,2}[:.]\d{2}|\d{1,4})\s*$""").matches(low)) return false
        fun fmt(m: Int) = "%02d:%02d".format(m / 60, m % 60)
        val clockMins = dutyClock(low.replace('.', ':'))
        if (clockMins != null) {
            return state.startMinutes == clockMins || state.currentMinutes == clockMins
        }
        val digit = low.toIntOrNull() ?: return false
        return state.sectors == digit
    }

    /** «Duty start 09:00 or 10:00» after a clear start pick — cite, do not keep blocking. */
    private fun isResolvedClockAlternativesPrior(
        message: String,
        state: DutyState,
        fieldsComplete: Boolean
    ): Boolean {
        if (!fieldsComplete) return false
        if (state.startMinutes == null || state.startIssue) return false
        val low = normalizedParameterText(message)
        if (!Regex("""\b(?:or|o|oppure)\b""", RegexOption.IGNORE_CASE).containsMatchIn(low)) {
            return false
        }
        return Regex("""\d{1,2}[:.]\d{2}""").containsMatchIn(low)
    }

    /**
     * «also consider 11:45» then bare «11:45» answers the which-time ask — the suggestion's
     * clock now matches applied start/current, so it must not keep blocking (B2).
     */
    private fun isResolvedClockSuggestionPrior(
        message: String,
        state: DutyState,
        fieldsComplete: Boolean
    ): Boolean {
        if (!fieldsComplete) return false
        val low = normalizedParameterText(message)
        if (Regex("""\b(?:sectors?|legs?|settori|tratte)\b""", RegexOption.IGNORE_CASE)
                .containsMatchIn(low)
        ) {
            return false
        }
        if (parseDutyInput(low).regulation != null) return false
        val clocks = Regex("""\d{1,2}[:.]\d{2}""").findAll(low).mapNotNull { m ->
            dutyClock(normalizedParameterText(m.value.replace('.', ':')))
        }.toList()
        if (clocks.isEmpty()) return false
        return clocks.all { c ->
            c == state.startMinutes || c == state.currentMinutes
        }
    }

    /**
     * R11.3 / R12.4: prior-unused with factor / unassigned / duty fields stay under strict rules —
     * citation alone does not unlock. Soft messages unlock by whole-message citation.
     */
    internal fun priorUnusedRequiresStrictRules(message: String): Boolean {
        val low = normalizedParameterText(message)
        // R21: pure calc/limit follow-ups («Max FDP?», «Qual è il massimo?») are soft —
        // they must not keep a complete plan non-confirmable.
        if (isPureCourtesyCalcAsk(low, consumeDutyMessage(message))) return false
        // R33-1: greeting+calc openers and applied last-field+limit asks are soft.
        if (isNeutralDutySessionOpener(message)) return false
        val courtesyConsume = consumeDutyMessage(message)
        if (isCourtesyLegalityAskOnPlan(low) &&
            !hasHypotheticalOpener(low) &&
            !courtesyConsume.leftoverContent &&
            (
                courtesyConsume.parsed.regulation != null ||
                    courtesyConsume.parsed.startMinutes != null ||
                    courtesyConsume.parsed.sectors != null
                )
        ) {
            return false
        }
        if (hasBlockingDutyFactorCue(message)) return true
        if (parseDutyInput(low).unassignedQuantities.isNotEmpty()) return true
        if (hasFtlSchemeOrDutyFields(low)) return true
        if (DAY_OR_DATE_WORD.containsMatchIn(low) && ANOTHER_SECTOR.containsMatchIn(low)) return true
        // R16-2/3: ambiguous ancora / duty-field-linked quantity never soft-unlocks.
        if (AMBIGUOUS_ANCORA_SOLO_SECTOR.containsMatchIn(low)) return true
        if (hasDutyFieldLinkedQuantity(low)) return true
        // R14-2 / R15 / R17-D: declared uncertainty with a digit/time or duty field
        // needs rewrite-after-cite — never soft words-ack unlock.
        if (hasDeclaredUncertainty(low) &&
            (Regex("""\d""").containsMatchIn(low) || hasFtlSchemeOrDutyFields(low) ||
                hasDutyFieldLinkedQuantity(low))
        ) {
            return true
        }
        if (REGULATION_SWITCH_CUE.containsMatchIn(low)) return true
        if (hasDeclaredNegation(low) || hasConditionOrApproximationHedge(low)) return true
        if (hasConditionalClause(low) || hasHypotheticalOpener(low)) return true
        // R13-D5 / R14-3/8: sector / another-sector questions need rewrite-after-cite
        // (even without a digit — «posso fare un altro settore?»).
        // R39-P5: courtesy help «?» on a clean complete plan is soft (fields must apply).
        if (message.contains('?') && (
                ANOTHER_SECTOR.containsMatchIn(low) ||
                    Regex(
                        """\b(?:sectors?|legs?|settor[ei]|tratt[ae])\b""",
                        RegexOption.IGNORE_CASE
                    ).containsMatchIn(low) ||
                    CONVERSATIONAL_REPORT_CUE.containsMatchIn(low) ||
                    hasFtlSchemeOrDutyFields(low)
                )
        ) {
            val p = courtesyConsume.parsed
            val cleanCourtesyHelp =
                !courtesyConsume.leftoverContent &&
                    p.regulation != null &&
                    p.startMinutes != null &&
                    p.sectors != null &&
                    isClosedCourtesyHelpQuestion(low) &&
                    !hasHypotheticalOpener(low) &&
                    !ANOTHER_SECTOR.containsMatchIn(low)
            if (!cleanCourtesyHelp) return true
        }
        // Digit + sector asks (with or without «?») that must not apply.
        if (Regex("""\d""").containsMatchIn(low) &&
            Regex(
                """\b(?:sectors?|legs?|settor[ei]|tratt[ae])\b""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(low) &&
            sectorValueMustNotApply(message, low)
        ) {
            return true
        }
        // Lone digit or clock before a plan.
        if (Regex("""^\s*(?:\d{1,2}[:.]\d{2}|\d{1,4})\s*$""").matches(low.trim())) return true
        return false
    }

    /**
     * R16-3 / R17-D: a duty field (sectors/report/inizio/regulation) linked to a digit,
     * number-word, clock, relative increment, or uncertain regulation switch — when
     * unapplied, stays under strict rewrite-after-cite and never unlocks via words-ack.
     */
    private fun hasDutyFieldLinkedQuantity(low: String): Boolean {
        if (AMBIGUOUS_ANCORA_SOLO_SECTOR.containsMatchIn(low)) return true
        if (REGULATION_SWITCH_CUE.containsMatchIn(low)) return true
        val hasField = Regex(
            """\b(?:sectors?|legs?|settor[ei]|tratt[ae]|flights?|voli?|report|inizio|start|""" +
                """presentazione|presentation|gaca|gace|easa|far\s*117|far117|part\s*117)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(low)
        if (!hasField) return false
        if (Regex("""\d""").containsMatchIn(low)) return true
        if (ANOTHER_SECTOR.containsMatchIn(low)) return true
        if (hasDeclaredUncertainty(low)) return true
        return Regex(
            """\b(?:$NUMBER_WORD_ALT)\b.{0,24}\b(?:sectors?|legs?|settor[ei]|tratt[ae]|flights?|voli?)\b""" +
                """|\b(?:sectors?|legs?|settor[ei]|tratt[ae]|flights?|voli?)\b.{0,24}\b(?:$NUMBER_WORD_ALT)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(low)
    }

    private fun formatDutySummary(
        label: String,
        startMinutes: Int,
        sectors: Int,
        currentMinutes: Int?,
        lang: String,
        notConsideredNote: String?,
        mixedAsideNote: String?,
        uncoveredNote: String? = null,
        unusedIdentifiers: List<String> = emptyList(),
        confirmable: Boolean,
        blockReason: String?,
        unrecognizedRewriteAsk: Boolean = false,
        unassignedRewriteExit: Boolean = false,
        priorUnusedMessages: List<String> = emptyList(),
        fieldCorrectionLines: List<String> = emptyList(),
        historyTrimmedByCancel: Boolean = false,
        session: AletheiaDutySession? = null
    ): String {
        val replacesPrior = if (confirmable && session != null) {
            session.consumeIncompleteDutyReplacement()
        } else {
            false
        }
        val privacyAfterIncomplete = if (confirmable && session != null) {
            session.consumeIncompletePrivacyCite()
        } else {
            false
        }
        if (!confirmable) {
            session?.noteIncompleteDutyOffered()
        }
        if (confirmable) {
            session?.clearDutyRestateRequired()
        }
        val startText = "%02d:%02d".format(startMinutes / 60, startMinutes % 60)
        val body = if (lang == "it") {
            buildString {
                if (confirmable) {
                    append("Riepilogo dei dati che userei per il calcolo (nessun limite mostrato finché non confermi):\n")
                } else {
                    append("Riepilogo dei dati finora (non confermabile ancora")
                    if (!blockReason.isNullOrBlank()) append(": $blockReason")
                    append("):\n")
                }
                append("• Normativa: $label\n")
                append("• Ora di inizio duty/report: $startText locale\n")
                append("• Numero di settori/tratte: $sectors")
                if (currentMinutes != null) {
                    val cur = "%02d:%02d".format(currentMinutes / 60, currentMinutes % 60)
                    append("\n• Ora attuale (riferimento): $cur locale")
                }
                append("\n• ")
                append(calculatorAssumptionsLine(lang))
            }
        } else {
            buildString {
                if (confirmable) {
                    append("Summary of the data I would use for the calculation (no limit shown until you confirm):\n")
                } else {
                    append("Summary of the data so far (cannot be confirmed yet")
                    if (!blockReason.isNullOrBlank()) append(": $blockReason")
                    append("):\n")
                }
                append("• Regulation: $label\n")
                append("• Duty/report start: $startText local\n")
                append("• Sectors/legs: $sectors")
                if (currentMinutes != null) {
                    val cur = "%02d:%02d".format(currentMinutes / 60, currentMinutes % 60)
                    append("\n• Current time (reference): $cur local")
                }
                append("\n• ")
                append(calculatorAssumptionsLine(lang))
            }
        }
        return appendSummaryNotes(
            body, lang, notConsideredNote, mixedAsideNote, uncoveredNote,
            unusedIdentifiers = unusedIdentifiers,
            confirmable = confirmable,
            blockReason = blockReason,
            unrecognizedRewriteAsk = unrecognizedRewriteAsk,
            unassignedRewriteExit = unassignedRewriteExit,
            priorUnusedMessages = priorUnusedMessages,
            fieldCorrectionLines = fieldCorrectionLines,
            historyTrimmedByCancel = historyTrimmedByCancel,
            replacesPriorIncomplete = replacesPrior,
            privacyCiteAfterIncomplete = privacyAfterIncomplete
        )
    }

    private fun appendSummaryNotes(
        body: String,
        lang: String,
        notConsideredNote: String?,
        mixedAsideNote: String?,
        uncoveredNote: String?,
        unusedIdentifiers: List<String> = emptyList(),
        confirmable: Boolean,
        blockReason: String? = null,
        unrecognizedRewriteAsk: Boolean = false,
        unassignedRewriteExit: Boolean = false,
        priorUnusedMessages: List<String> = emptyList(),
        fieldCorrectionLines: List<String> = emptyList(),
        historyTrimmedByCancel: Boolean = false,
        replacesPriorIncomplete: Boolean = false,
        privacyCiteAfterIncomplete: Boolean = false
    ): String = buildString {
        append(body)
        // R48-C1: declare when a complete plan replaces a prior incomplete turn.
        if (confirmable && replacesPriorIncomplete) {
            if (lang == "it") {
                append("\n\nQuesto piano sostituisce i dati precedenti.")
            } else {
                append("\n\nThis plan replaces the previous data.")
            }
        }
        // R12 rule 2: always announce field replacements before other notes.
        for (line in fieldCorrectionLines) {
            append("\n\n").append(line)
        }
        // R17-B1: after cancel, declare that pre-cancel messages are not considered.
        if (historyTrimmedByCancel) {
            if (lang == "it") {
                append(
                    "\n\nI messaggi precedenti all'annullamento non sono considerati."
                )
            } else {
                append(
                    "\n\nMessages before the cancellation are not considered."
                )
            }
        }
        // R40-Q1: never echo raw prior-unused text — fixed count phrase only.
        // R53/R12: UNREC/incomplete digit residue also needs this privacy cite when the
        // closed message was wiped (no priorUnused list) so calc never silently drops it.
        val privacyCount = when {
            priorUnusedMessages.isNotEmpty() -> priorUnusedMessages.size
            confirmable && privacyCiteAfterIncomplete -> 1
            else -> 0
        }
        if (privacyCount > 0) {
            if (lang == "it") {
                append(
                    if (privacyCount == 1) "\n\n1 messaggio precedente non usato nel calcolo."
                    else "\n\n$privacyCount messaggi precedenti non usati nel calcolo."
                )
            } else {
                append(
                    if (privacyCount == 1) "\n\n1 earlier message not used in the calculation."
                    else "\n\n$privacyCount earlier messages not used in the calculation."
                )
            }
        }
        // R40-Q1: never echo free leftovers — fixed phrase only.
        // R57: PARTI v2 body lives in buildPartiNonCapiteV2Reply (never on confirmable summaries).
        val unparsed = privacyScrubDisplayFragment(notConsideredNote, lang)
        if (unparsed != null) {
            if (lang == "it") {
                append("\n\nNon considerato: alcune parole non riconosciute.")
            } else {
                append("\n\nNot considered: some unrecognized words.")
            }
        }
        // R40-Q1: never list free identifiers (phones, passports, emp ids, …).
        // Only note that non-canonical identifiers were ignored — no token echo.
        if (unusedIdentifiers.isNotEmpty()) {
            if (lang == "it") {
                append("\nIdentificativi non canonici ignorati dal calcolo.")
            } else {
                append("\nNon-canonical identifiers ignored by the calculation.")
            }
        }
        if (!confirmable && !uncoveredNote.isNullOrBlank()) {
            // R40-Q1: cite only closed-vocab factor labels (+ closed surface words).
            val factorLabel = factorCitationParenthetical(uncoveredNote)
            if (lang == "it") {
                append(
                    "\n\nOffline questo caso non è coperto ($factorLabel): " +
                        "il calcolatore non usa questo fattore. Il riepilogo non è confermabile." +
                        "\n\nPer sbloccare, dopo questa citazione riscrivi solo normativa, " +
                        "ora di inizio e settori (la citazione resta visibile)."
                )
            } else {
                append(
                    "\n\nOffline this case is not covered ($factorLabel): " +
                        "the calculator does not use this factor. This summary is not confirmable." +
                        "\n\nTo unlock, after this citation rewrite only regulation, " +
                        "start time and sectors (the citation stays visible)."
                )
            }
        } else if (confirmable && !uncoveredNote.isNullOrBlank()) {
            // R7.1 / R9.7: clean rewrite unlocks Confirm, but the factor citation stays visible
            // (closed vocab only — never «non confermabile» on a confirmable summary).
            val factorLabel = factorCitationParenthetical(uncoveredNote)
            if (lang == "it") {
                append(
                    "\n\nFattore offline non coperto (citazione resta visibile, non usato nel calcolo): " +
                        "$factorLabel."
                )
            } else {
                append(
                    "\n\nOffline-uncovered factor (citation stays visible, not used in the calculation): " +
                        "$factorLabel."
                )
            }
        } else if (!confirmable && unrecognizedRewriteAsk && unparsed != null) {
            // Invite the words-ack tap only when the button is actually offered (R10 reply error).
            if (lang == "it") {
                append(
                    "\n\nSe queste parole non cambiano il turno, tocca «Queste parole non cambiano il turno» " +
                        "oppure riscrivi solo normativa, ora di inizio e settori."
                )
            } else {
                append(
                    "\n\nIf those words do not change the duty, tap «These words don't change the duty» " +
                        "or rewrite only regulation, start time and sectors."
                )
            }
        } else if (!confirmable && unassignedRewriteExit) {
            // R13-D5 / R15-6: state the exit — clean rewrite after citation.
            if (lang == "it") {
                append(
                    "\n\nPer sbloccare, dopo questa citazione riscrivi solo normativa, " +
                        "ora di inizio e settori (la citazione resta visibile)."
                )
            } else {
                append(
                    "\n\nTo unlock, after this citation rewrite only regulation, " +
                        "start time and sectors (the citation stays visible)."
                )
            }
        }
        if (!mixedAsideNote.isNullOrBlank()) {
            // R40-Q1: no raw aside echo.
            if (lang == "it") {
                append("\nAlla parte non relativa al turno non ho risposto.")
            } else {
                append("\nI did not answer the non-duty part.")
            }
        }
        if (confirmable) {
            if (lang == "it") {
                append("\n\nSe il riepilogo è corretto, tocca Conferma oppure scrivi solo \"sì\", \"ok\" o \"conferma\".")
                append(" Qualunque altro contenuto (anche con un sì) produce un nuovo riepilogo.")
            } else {
                append("\n\nIf this summary is correct, tap Confirm or write only \"yes\", \"ok\", or \"confirm\".")
                append(" Any other content (even with a yes) produces a new summary.")
            }
        } else if (blockReason.isNullOrBlank() && body.lowercase().contains("cannot be confirmed").not() &&
            body.lowercase().contains("non confermabile").not()
        ) {
            // Incomplete ask path may not include the opener — state why once, without repeating tokens.
            if (lang == "it") {
                append("\n\nNon è confermabile ancora.")
            } else {
                append("\n\nThis cannot be confirmed yet.")
            }
        }
    }

    private fun noValidSummaryToConfirm(lang: String): String =
        if (lang == "it") {
            "Non c'è un riepilogo valido da confermare. Per riaverlo, riscrivi normativa, ora di inizio e settori " +
                "(oppure tocca di nuovo «queste parole non cambiano il duty» solo se quel pulsante è offerto)."
        } else {
            "There is no valid summary to confirm. To get one again, rewrite regulation, start time and sectors " +
                "(or tap «these words don't change the duty» again only when that button is offered)."
        }

    /** R18-5: plain «no» does not cancel the turn — data/factors remain. */
    private fun rejectSummaryAsk(lang: String): String =
        if (lang == "it") {
            "Il riepilogo non è confermato. I dati restano. " +
                "Per correggere, scrivi normativa, ora di inizio o settori " +
                "(oppure annulla/cancella per chiudere il turno)."
        } else {
            "The summary is not confirmed. The data remain. " +
                "To correct, write regulation, report time or sectors " +
                "(or cancel to close the duty turn)."
        }

    /** R17-B: cancel closes the turn and states that prior messages will not carry over. */
    private fun cancelSummaryAsk(lang: String): String =
        if (lang == "it") {
            "Ho annullato il riepilogo. I messaggi precedenti all'annullamento non sono considerati. " +
                "Per un nuovo turno, scrivi normativa, ora di inizio e settori."
        } else {
            "I cancelled the summary. Messages before the cancellation are not considered. " +
                "For a new duty turn, write regulation, report time and sectors."
        }

    /**
     * Whole-message duty consumption. The calculator may show a number only when every
     * token is accounted for by the closed duty vocabulary (or a successfully labelled
     * quantity). Leftover times/numbers → ask; leftover content words with duty data → mixed.
     */
    internal data class DutyConsumeResult(
        val anotherDuty: Boolean,
        val anotherSector: Boolean,
        /** Regulation / clock / sectors / issues that the walker can apply. */
        val hasApplyableFields: Boolean,
        val leftoverNumbers: Boolean,
        val leftoverContent: Boolean,
        val ambiguousTime: Boolean,
        val parsed: DutyParsedInput
    ) {
        /** Duty shape plus unconsumed non-duty content words. */
        val mixedWithLeftover: Boolean get() = leftoverContent
    }

    internal fun consumeDutyMessage(text: String): DutyConsumeResult {
        val low = normalizedParameterText(text).replace("\"", " ")
        val surface = normalizeDutySurface(low)
        val anotherSector = ANOTHER_SECTOR.containsMatchIn(low) || ANOTHER_SECTOR.containsMatchIn(surface)
        val anotherDuty = ANOTHER_DUTY.containsMatchIn(low) && !anotherSector
        val parsed = parseDutyInput(low)
        val hasApplyableFields = parsed.regulation != null ||
            parsed.startMinutes != null ||
            parsed.currentMinutes != null ||
            parsed.sectors != null ||
            parsed.issues.isNotEmpty() ||
            parsed.unassignedQuantities.isNotEmpty()
        val ambiguousTime = "start" in parsed.issues || "current" in parsed.issues
        val leftoverNumbers =
            parsed.unassignedQuantities.isNotEmpty() || hasUnconsumedQuantity(low, parsed)

        // R58: leftover letter content uses the same attribution-aware residue as PARTI
        // (unattributed day / duty-turn / airport never silent-drop).
        val contentLeft = !unparsedResidue(text).isNullOrBlank()

        val dutySignal = hasApplyableFields || anotherSector || anotherDuty ||
            AMBIGUOUS_ANCORA_SOLO_SECTOR.containsMatchIn(low) ||
            SECTOR_CORRECTION.containsMatchIn(surface) ||
            DUTY_INTENT.containsMatchIn(low) || calculatorRequestDomain(text) == "duty"
        return DutyConsumeResult(
            anotherDuty = anotherDuty,
            anotherSector = anotherSector,
            hasApplyableFields = hasApplyableFields,
            leftoverNumbers = leftoverNumbers,
            leftoverContent = contentLeft && dutySignal,
            ambiguousTime = ambiguousTime,
            parsed = parsed
        )
    }

    private fun hasUnconsumedQuantity(low: String, parsed: DutyParsedInput): Boolean {
        val quantities = dutyQuantities(low)
        if (quantities.isEmpty()) return false
        val regs = listOfNotNull(parsed.regulation).toSet()
        for ((tokenRaw, range) in quantities) {
            val token = tokenRaw.trim().replace(Regex("""\.+$"""), "")
            if (isRegulationNumberToken(token, regs, low, range)) continue
            val before = low.substring(0, range.first)
            val after = low.substring(range.last + 1)
            val isSector =
                Regex(
                    """\b$DUTY_SECTOR_LABEL\b\s*(?:(?:are|is|total|totali|totatl|to|a|ad)\s+)?[:=]?\s*$"""
                ).containsMatchIn(before) ||
                    Regex("""^[ \t]*$DUTY_SECTOR_LABEL\b(?!\s*[:=]?\s*[+\-]?\d)""").containsMatchIn(after) ||
                    (
                        Regex("""\b(?:total|totale|totali|totatl|actually|in\s+realt[aà]|in\s+totale)\b""")
                            .containsMatchIn(before) &&
                            Regex("""\b$DUTY_SECTOR_LABEL\b""").containsMatchIn(after)
                        )
            val isFinish = Regex("""\b$DUTY_FINISH_LABEL\b$DUTY_SEPARATOR$""").containsMatchIn(before)
            // Only an immediately preceding start/report label (not an earlier one in the turn).
            val isStart = Regex("""\b$DUTY_START_LABEL\b$DUTY_SEPARATOR$""").containsMatchIn(before) ||
                Regex("""^[ \t]*(?:local|locale)?[ \t]*$DUTY_START_LABEL\b""").containsMatchIn(after)
            val isNow = !isStart &&
                Regex("""\b$DUTY_NOW_LABEL\b$DUTY_SEPARATOR$""").containsMatchIn(before)
            val isOrAlt = Regex("""\b(?:or|o|oppure|/)\s*$""").containsMatchIn(before)
            when {
                isSector || isFinish || isStart || isNow || isOrAlt -> Unit
                dutyClock(token) != null || token.matches(Regex("""^\d+$""")) -> {
                    val absorbed =
                        (parsed.startMinutes != null && dutyClock(token) == parsed.startMinutes) ||
                            (parsed.sectors != null && token.toIntOrNull() == parsed.sectors) ||
                            (parsed.currentMinutes != null && dutyClock(token) == parsed.currentMinutes)
                    if (!absorbed) return true
                }
                else -> return true
            }
        }
        return false
    }

    private fun calculatorFieldFragment(text: String): Boolean {
        val low = normalizedParameterText(text)
        if (low.isBlank() || low.toByteArray(Charsets.UTF_8).size > 512) return false
        // Bare scheme names ("EASA FTL") strip to empty residue — require a quantity/clock.
        if (!DUTY_QUANTITY.containsMatchIn(low)) return false
        var residue = DUTY_QUANTITY.replace(low, " ")
        for ((_, pattern) in DUTY_REGULATIONS) {
            residue = pattern.replace(residue, " ")
        }
        residue = DUTY_FILLER.replace(residue, " ")
        return residue.matches(Regex("""^[\s,;:=/%.°+\-]*$"""))
    }

    private fun calculatorRequestDomain(text: String): String? {
        val low = normalizedParameterText(text)
        if (Regex(
                """\b(?:define|definition|meaning|explain|differ|difference|religious|religion|islamic|christian|significato|definizione|spiega|religioso)\b"""
            ).containsMatchIn(low)
        ) {
            return null
        }
        val duty = Regex("""\b(?:legality|legalit[àa]|duty|fdp|servizio)\b""").containsMatchIn(low)
        val schemeWithFields = Regex(
            """\b(?:faa|easa|gaca|gace|far|part\s*117)\b.{0,100}\b(?:$REPORT_CLOCK_CUE|start|inizio|sector|sectors|legs?|settori|tratte|duty|fdp|servizio)\b""" +
                """|\b(?:$REPORT_CLOCK_CUE|start|inizio|sector|sectors|legs?|settori|tratte|duty|fdp|servizio)\b.{0,100}\b(?:faa|easa|gaca|gace|far|part\s*117)\b"""
        ).containsMatchIn(low)
        if (!duty && !schemeWithFields) return null
        val calculation = Regex(
            """\b(?:my|mio|mia|check|calculate|compute|calcola(?:re)?|controlla(?:re)?|""" +
                """voglio|want|need|work\s+out|figure\s+out|how\s+long|quanto\s+tempo)\b"""
        ).containsMatchIn(low)
        val parsed = parseDutyInput(low)
        return if (calculation || parsed.regulation != null || parsed.startMinutes != null || schemeWithFields) {
            "duty"
        } else {
            null
        }
    }

    // ---- Intent helpers ----

    private fun isDefinitionOnlyRegulationAsk(low: String): Boolean {
        if (!Regex(
                """\b(what\s+is|what\s+are|what\s+does|who\s+is|cos'?e|cosa\s+e|che\s+cos'?e|significa|explain|spiega|define|definition)\b"""
            ).containsMatchIn(low)
        ) {
            return false
        }
        // R23: personal limit asks («What is my maximum FDP?», «qual è il mio limite?»)
        // are FTL follow-ups, not scheme-definition questions — keep the open plan.
        if (isBareDutyLimitOrLegalAsk(low)) return false
        if (Regex(
                """\b(?:my|mio|mia)\b""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(low) &&
            Regex(
                """\b(?:fdp|duty|servizio|limit|limite|max|maximum|massimo|legality|legalit)\b""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(low)
        ) {
            return false
        }
        val without = Regex(
            """\b(gaca|gace|far\s*117|far117|easa\s*ftl|easa|eu\s*ftl|faa|om[\s-]*a|oma|flight\s+duty|duty|fdp|rest|requirements?)\b"""
        ).replace(low, " ")
        // R15-9: singular settore/tratta and presentazione/inizio keep this a duty plan,
        // not a bare scheme definition ask («… un settore, cosa e' consentito?»).
        return !Regex(
            """\b(legality|legal|sector|sectors|leg|legs|legalit[aà]|servizio|""" +
                """settor[ei]|tratt[ae]|report|start|inizio|presentazione|presentation)\b"""
        ).containsMatchIn(without)
    }

    private fun containsReligionCue(low: String): Boolean =
        Regex(
            """\b(islam|islamic|muslim|christian|christianity|jewish|judaism|hindu|buddhist|""" +
                """religion|religious|religioso|pray|prayer|quran|corano|bible|bibbia|torah|thora)\b"""
        ).containsMatchIn(low)

    private fun isHoldoverAsk(low: String): Boolean =
        Regex("""\bhold\s*-?\s*over\b|\bholdover\b|\bde[\s-]?icing\b|\banti[\s-]?ice\b""").containsMatchIn(low)

    // ---- parseDutyInput ----

    data class DutyParsedInput(
        var regulation: String? = null,
        var startMinutes: Int? = null,
        var currentMinutes: Int? = null,
        var sectors: Int? = null,
        var issues: MutableSet<String> = mutableSetOf(),
        /** Digits/times present but not assigned to a single field. */
        var unassignedQuantities: MutableList<String> = mutableListOf(),
        /** Flight/aircraft/FL identifiers — shown unused, do not block confirm. */
        var unusedIdentifiers: MutableList<String> = mutableListOf()
    ) {
        val start: Pair<Int, Int>?
            get() = startMinutes?.let { it / 60 to it % 60 }
        val current: Pair<Int, Int>?
            get() = currentMinutes?.let { it / 60 to it % 60 }
    }

    // R30-3: rpt / presentaz / riporto are report-time abbreviations pilots routinely type.
    private val DUTY_START_LABEL =
        """(?:duty(?:\s+(?:start|starts|started))?|report(?:ing)?|\brpt\b|riporto|presentaz(?:ione)?|""" +
            """start(?:ed|s)?|inizio(?:\s+servizio)?|iniziat[oa]|servizio|ora\s+di\s+presentazione|presentation)"""
    private val DUTY_EXPLICIT_START_LABEL =
        """(?:report(?:ing)?|\brpt\b|riporto|presentaz(?:ione)?|start(?:ed|s)?|inizio(?:\s+servizio)?|iniziat[oa]|""" +
            """ora\s+di\s+presentazione|presentation)"""
    // Italian: "ora 11:00" = current time; "ora locale" / "ora di presentazione" are NOT now.
    // No digit lookahead — matching runs on the text *before* the clock token.
    private val DUTY_NOW_LABEL =
        """(?:now|current(?:\s*time)?|adesso|ora\s+attuale|ora(?!\s+(?:locale|di\s+presentazione|di\s+inizio)))"""
    private val DUTY_FINISH_LABEL =
        """(?:(?:planned\s+)?(?:finish|end)|landing|arrival|arrivo|fine|termine)"""
    // sectors/legs/tratte plus R11 data-read: "N flights" / "N voli" count as sectors.
    // Singular "flight"/"volo" stay identifier leads (B4: "flight 123").
    private val DUTY_SECTOR_LABEL =
        """(?:sectors?|segments?|seg|legs?|tratt[ae]|tapp[ae]|settor[ei]|flights|voli)"""
    // Allow compounds such as "time was" / "time will be" / "time at" / "changed to".
    private val DUTY_SEPARATOR =
        """\s*(?:(?:time|at|alle|is|was|ore|will|be|changed|to|now|è|e)\s+)*[:=]?\s*"""
    /** Report-clock cue for intent/routing: "report time" / "report at", not "report on …". */
    private val REPORT_CLOCK_CUE = """report(?:ing)?\s*(?:time|at)"""
    // R30-3: local / locali / loc / LT attach to the clock — not unused words.
    private val DUTY_QUANTITY = Regex(
        """(?<![\w./+%\-])(?<!\d:)[+\-]?\s*\d[\w.:/+%\-]*(?:,\d+)?(?:\s*(?:[/+:\-]|\bto(?=\s*\d)|\ba(?=\s*\d))\s*[+\-]?\d[\w.:/+%\-]*)*(?:\s+(?:[ap]\.?m\.?(?:/[ap]\.?m\.?)?|(?:utc|gmt)(?:[+\-]\d+(?::\d+)?)?|local(?:e|i)?|\bloc\b|\blt\b|z|cet|cest|est|edt|pst|pdt|hours?|hrs?|ore|minutes?|minuti|h)\b\.?|\s*\([^()]*\))*"""
    )
    private val DUTY_REGULATIONS = listOf(
        // Do not map bare "FAA" to Part 117 — ask the pilot to name the scheme.
        "far117" to Regex("""\b(far\s*117|far117|part\s*117)\b"""),
        "easa" to Regex("""\b(easa\s*ftl|eu\s*ftl|easa)\b"""),
        // Gace = light typo for GACA (required Android fix vs iOS base).
        "gaca" to Regex("""\b(gaca|gace)\b""")
    )
    private val DUTY_FILLER = Regex(
        """\b(?:$DUTY_START_LABEL|$DUTY_NOW_LABEL|$DUTY_SECTOR_LABEL|time|at|alle|is|was|are|ore|""" +
            """total|totale|totali|totatl|altogether|complessivamente|tutto|""" +
            """actually|scusa|anzi|realta|realtà|changed|to|in|and|e|or|o|oppure|""" +
            """local(?:e|i)?|loc|lt|duty)\b"""
    )
    /** Whole-message confirm only — any extra content is a dirty confirm (new summary). */
    /**
     * R30-2 / R31-1: whole-message natural confirmations only — no numbers, schemes, negations,
     * or operational words (those stay dirty / pending). Structural token-set confirms are
     * handled in [isStructuralConfirm].
     */
    /** R59: single pure-confirm source — one-word confirms that must calculate. */
    private val PURE_CONFIRM = Regex(
        """^(?:s[iì]|yes|yeah|ok|okay|okey|conferma|confirm|confirmed|confermo|confermato|confermare|""" +
            """va\s+bene|sure|certo|yep|yup|alright|all\s+right|roger|affirmative|""" +
            """yes\s+please|ok\s+please|s[iì]\s+grazie|ok\s+grazie|yes\s+thanks|""" +
            """ok(?:ay)?\s*,?\s*confirmed|confirmed\s*,?\s*ok(?:ay)?|""" +
            // R25: bare «perfetto» confirms; R41 «perfetto grazie» is soft aside (allowlist).
            """perfetto|perfect|perfect\s*,?\s*go\s+ahead|go\s+ahead|proceed|procedi|calcola|""" +
            """d['']?accordo|vai|that'?s\s+right|looks\s+good|all\s+good|""" +
            """correct(?:\s*,?\s*go\s+ahead)?|esatto(?:\s*,?\s*vai)?|""" +
            """ok(?:ay)?\s*,?\s*go\s+ahead)[.!]*$""",
        RegexOption.IGNORE_CASE
    )
    /** R31-1 / R59: explicit confirmation / action tokens (single words) — same source as PURE. */
    private val CONFIRM_ACTION_TOKENS = setOf(
        "si", "yes", "yeah", "yep", "yup", "ok", "okay", "okey", "sure", "certo",
        "alright", "roger", "affirmative", "confermo", "confermato", "confirm", "confirmed",
        "procedi", "calcola", "proceed", "calculate", "conferma", "confermare", "vai"
    )
    /** R31-1: multi-word confirm actions consumed before tokenisation. */
    private val CONFIRM_ACTION_PHRASES = listOf("go ahead")
    /** R31-1: harmless modifiers allowed alongside confirm tokens. */
    private val CONFIRM_MODIFIER_TOKENS = setOf(
        "ok", "okay", "va", "bene", "esatto", "corretto", "correct", "giusto", "perfetto",
        "perfect", "certo", "sure", "vai", "i", "please", "per", "favore", "tutto", "dati",
        "the", "data", "all", "thanks", "thank", "you", "grazie", "pure", "now",
        "looks", "good", "yep", "yup", "accordo", "daccordo", "thats", "right", "also", "anche"
    )
    private val CONFIRM_NEGATION_CUE = Regex(
        """\b(?:no|non|not|nope|nah|dont|don't|without|senza|mica|mai|never|cancel|annulla|cancella)\b""",
        RegexOption.IGNORE_CASE
    )
    private val CONFIRM_SCHEME_CUE = Regex(
        """\b(?:gaca|gace|easa|ftl|faa|far\s*117|far117|part\s*117|om-?a)\b""",
        RegexOption.IGNORE_CASE
    )
    private val CONFIRM_OPERATIONAL_BLOCK_CUE = Regex(
        """\b(?:smoke|fumes?|fumi|fumo|fire|fuoco|emergency|emergenza|stall|stallo|jammed|""" +
            """overspeed|mayday|pan[\s-]?pan|wind\s*shear|gpws|tcas|evacuate|qrh|""" +
            """engine\s+fail|go\s+around|riattaccata|landing\s+now|atterriamo)\b""",
        RegexOption.IGNORE_CASE
    )
    /** Whole-message reject of the pending summary. */
    /** R17: plain «no» rejects the open summary; does not close the duty turn. */
    private val PURE_NO = Regex(
        """^(?:no|nope|nah)[.!]*$""",
        RegexOption.IGNORE_CASE
    )
    /** R17: cancel/annulla/cancella closes the duty turn (history boundary). */
    private val PURE_CANCEL = Regex(
        """^(?:annulla|cancel|cancella)[.!]*$""",
        RegexOption.IGNORE_CASE
    )
    /** Same confirm lexicon as [PURE_CONFIRM] / [CONFIRM_ACTION_TOKENS] — single source. */
    private val DIRTY_CONFIRM_PREFIX = Regex(
        """^(?:s[iì]|yes|yep|yeah|yup|ok|okay|okey|sure|certo|alright|all\s+right|""" +
            """roger|affirmative|va\s+bene|""" +
            """conferma|confirm|confirmed|confermo|confermato|confermare|""" +
            """perfect|proceed|procedi|calcola|vai)\b[,.]?\s+(.+)$""",
        RegexOption.IGNORE_CASE
    )
    /** Conjunctions next to a correction must not appear as "not considered" pieces. */
    private val CONJUNCTION_FILLER = Regex(
        """\b(?:ma|pero|però|but|however|though|anzi)\b""",
        RegexOption.IGNORE_CASE
    )
    /**
     * Offline calculator does not model these factors — detect and refuse confirmability.
     * Do not invent new FDP rules for them.
     */
    /**
     * Offline calculator tables assume acclimatized two-pilot duty without these factors.
     * Match by concept family (EN/IT, negation, inflection) — not by example phrases alone.
     */
    private val UNCOVERED_FACTOR_CUE = Regex(
        """\b(?:""" +
            """stand\s*-?\s*by|standby|""" +
            """(?:on\s+)?reserve(?:\s+duty)?|riserva(?:\s+di\s+volo)?|""" +
            // Prefix stems — trailing \b after "acclimat"/"augment" misses acclimatato/augmented.
            """unacclimat\w*|non[\s-]?acclimat\w*|not\s+acclimat\w*|""" +
            """non\s+sono\s+acclimat\w*|non\s+ancora\s+acclimat\w*|""" +
            """augment\w*(?:\s+crew)?|equipaggio\s+aumentat\w*|crew\s+aumentat\w*|""" +
            """equipaggio\s+rinforzat\w*|rinforzat\w*|reinforced(?:\s+crew)?|""" +
            """(?:three|3|third|terzo|piu|più|more)\s+pilots?|piloti\s+(?:in\s+)?(?:piu|più)|""" +
            """terzo\s+pilota|relief\s+pilot|pilota\s+di\s+rilievo|""" +
            """split\s+duty|split\s+rest|servizio\s+(?:spezzat\w*|frazionat\w*)|""" +
            """riposo\s+(?:spezzat\w*|frazionat\w*|ridott\w*)|duty\s+spezzat\w*|""" +
            """frazionat\w*(?:\s+con\s+pausa)?|reduced\s+rest|poco\s+riposo|""" +
            """wocl|window\s+of\s+circadian\s+low|back\s+of\s+the\s+clock|""" +
            """positioning|posizionamento|deadhead(?:ing|ed)?|dead\s*-?\s*head(?:ing|ed)?|trasferiment\w*|""" +
            """(?:time\s*)?zones?|fusi?\s+orar\w*|fusorari|""" +
            """commander(?:'s)?\s+extension|commanders?\s+discretion|""" +
            """estensione\s+del\s+comandante|discrezione\s+del\s+comandante|""" +
            // R10.5: on-call / reperibilità (IT) and last abbrev additions
            """reperibilit[aà]|reperibile|on\s+call|""" +
            // Usual uncovered-factor abbreviations (never airport/flight identifiers alone).
            // Trailing \b is required so "pos" does not match inside "posso".
            // Ambiguous short forms dh/res/rst/wcl are matched only in duty-shaped context below.
            """aug|augm|sby|stby|ext|spl|pos|dhd|acm|unk|tbd""" +
            """)\b""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Factor abbreviations — recognized uncovered factors, no words-ack button.
     * Other 3-letter groups stay unrecognized unless airports in a recognized route pair
     * or part of a flight number.
     * Ambiguous dh/res/rst/wcl: only when the message is FTL/duty-shaped (not manuals "DH vs MDA").
     */
    private val FACTOR_ABBREV_CUE = Regex(
        """\b(?:aug|augm|sby|stby|ext|spl|pos|dhd|acm|unk|tbd)\b""",
        RegexOption.IGNORE_CASE
    )
    private val AMBIGUOUS_FACTOR_ABBREV_CUE = Regex(
        """\b(?:dh|res|rst|wcl)\b""",
        RegexOption.IGNORE_CASE
    )

    private val AIRPORT_PAIR_CUE = Regex(
        """\b([a-z]{3})\s*[-–—]\s*([a-z]{3})\b""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Airports the app treats as known for route-pair stripping. Codes not in this set
     * (e.g. XYZ-QQQ) stay as unrecognized words. Keep aligned with airports used in tests.
     */
    private val RECOGNIZED_AIRPORTS = setOf(
        "FCO", "MXP", "LIN", "BGY", "VCE", "NAP", "CTA", "PMO", "BLQ", "TRN",
        "JFK", "BOS", "EWR", "LGA", "LAX", "SFO", "ORD", "MIA", "ATL", "DFW",
        "LHR", "LGW", "CDG", "AMS", "FRA", "MUC", "ZRH", "VIE", "MAD", "BCN",
        "DXB", "AUH", "DOH", "RUH", "JED", "CAI", "IST", "ATH", "LIS", "OPO"
    )

    private fun isRecognizedAirportPair(a: String, b: String): Boolean {
        val x = a.uppercase()
        val y = b.uppercase()
        return x in RECOGNIZED_AIRPORTS && y in RECOGNIZED_AIRPORTS
    }
    /** Words that mark a following digit as a flight/aircraft identifier, not a duty quantity. */
    private val IDENTIFIER_LEAD_WORD = Regex(
        """\b(?:flight|volo|aircraft|aeromobile|aereo|type|tipo|tail|registration|registrazione)\s+$""",
        RegexOption.IGNORE_CASE
    )
    /** Common words that must never be read as airline/FL codes before a digit (A6/B6). */
    private val IDENTIFIER_CODE_STOPWORDS = setOf(
        "and", "the", "for", "with", "del", "dal", "all", "ore", "are", "was", "had", "has",
        "but", "not", "you", "can", "may", "two", "six", "ten", "una", "uno", "per", "con",
        "nel", "sul", "tra", "fra", "di", "da", "in", "on", "at", "to", "or", "if", "so",
        "my", "our", "his", "her", "its", "an", "a", "of", "by", "as", "is", "am", "be",
        // R8.2: "make it 2 sectors" — "it" must never be read as an airline code.
        "it", "me", "us", "we", "do", "no", "si", "sì",
        // R7.4: clock / zone markers before a digit are never airline codes ("pm 2 legs").
        "pm", "lt", "utc", "gmt", "cet", "cest", "est", "edt", "pst", "pdt",
        // Scheme / calculator tokens must not steal sector counts ("EASA FTL 4 settori").
        "ftl", "fdp", "easa", "gaca", "gace", "far", "faa", "oma", "leg", "max", "hrs", "min",
        // R9.4: "fly 6 legs" — verb, not an airline code.
        "fly",
        // R9-C: factor abbreviations are never airline/airport codes alone.
        "aug", "sby", "ext", "spl", "pos", "dhd", "acm", "unk", "tbd"
    )
    /** Airline/FL code immediately before a spaced digit ("AZ 608", "FL 350") — B6. */
    private val IDENTIFIER_CODE_LEAD = Regex(
        """\b(?:fl|[a-z]{2,3})\s+$""",
        RegexOption.IGNORE_CASE
    )
    /** Letter+digit shapes (A320, B737, AZ123, FL350) — never bare digits alone. */
    private val IDENTIFIER_SHAPE = Regex(
        """(?i)^(?:fl\d{2,3}|[a-z]{1,3}\d{1,4}[a-z]?|\d{1,3}[a-z]{1,3})$"""
    )
    /** Conversational openings that still carry a duty field correction. */
    private val CONVERSATIONAL_DUTY_CORRECTION = Regex(
        """\b(?:actually|scusa|anzi|in\s+realt[aà]|in\s+totale|totale|changed\s+to)\b"""
    )
    /** R14-2 / R18-3 / R20: declared uncertainty — cite only, never apply. */
    private val UNCERTAINTY_CUE = Regex(
        """\b(?:maybe|perhaps|possibly|forse|magari|probabilmente|eventualmente|""" +
            """supposedly|probably|i\s+think|i\s+guess|guess|credo|penso|suppongo|""" +
            """somehow|should\s+be|dovrebbe|in\s+qualche\s+modo)\b""",
        RegexOption.IGNORE_CASE
    )
    /**
     * R19/R20-R1: negation — cite whole, never apply.
     * Explicit reject-then-correct is exempted in [hasDeclaredNegation].
     */
    private val NEGATION_CUE = Regex(
        """\b(?:do\s+not|don'?t|does\s+not|doesn'?t|never|not)\b""" +
            """|\bno\b""" +
            """|\b(?:non|mai|mica|senza)\b""" +
            """|\b(?:passa|cambia|switch|change|metti|usa|use)\b.{0,24}\b(?:non|mai)\b""",
        RegexOption.IGNORE_CASE
    )
    /**
     * R19/R20-R1: approximation / soft hedges — never apply («about 6», «tipo 6», «direi»).
     * Conditional clauses live in [CONDITIONAL_CLAUSE_CUE].
     */
    private val CONDITION_OR_APPROXIMATION_HEDGE = Regex(
        """\b(?:if\s+possible|se\s+possibile|if\s+you\s+can|se\s+puoi)\b""" +
            """|\b(?:about|roughly(?:\s+speaking)?|approximately|around|circa|tipo|quasi|""" +
            """direi|pi[uù]\s+o\s+meno)\b""",
        RegexOption.IGNORE_CASE
    )
    /**
     * R20: conditional clauses — never apply («if on time», «unless delayed», «a meno che»,
     * «purché», «qualora», Italian «se …» that is not the soft «se possibile/puoi» hedge).
     */
    private val CONDITIONAL_CLAUSE_CUE = Regex(
        """\b(?:if|unless|provided(?:\s+that)?|whenever)\b""" +
            """|\b(?:a\s+meno\s+che|purch[eé]|qualora)\b""" +
            """|\bse\b(?!\s+(?:possibile|puoi)\b)""",
        RegexOption.IGNORE_CASE
    )
    /** R20: hypothetical openers — never apply («what if», «e se», «suppose»). */
    private val HYPOTHETICAL_OPENER_CUE = Regex(
        """\b(?:what\s+if|e\s+se|suppose|supposing|supponiamo|ipotizziamo|hypothetically)\b""",
        RegexOption.IGNORE_CASE
    )
    /** R14: «wait, 3 sectors» / «aspetta, 3 settori» remain valid corrections. */
    private val WAIT_SECTOR_CORRECTION = Regex(
        """\b(?:no\s*[,\s]+)?(?:wait|aspetta)\b\s*[,:]?\s*\d+\s*(?:sectors?|legs?|settori|tratte|flights|voli)\b""",
        RegexOption.IGNORE_CASE
    )
    /**
     * R25-2 / R27-1: correction / replacement signals that, when not fully applied, must never
     * unlock via words-ack (rewrite required). Includes IT/EN scheme/rule/update vocabulary.
     */
    private val UNAPPLIED_CORRECTION_SIGNAL_CUE = Regex(
        """\b(?:actually|instead|invece|in\s+realt[aà]|anzi|rather|""" +
            """scheme|rules?|ruleset|normativa|regola(?:mento)?|regole|schema|""" +
            """operator(?:\s+scheme)?|company(?:\s+scheme)?|""" +
            """change|changed|cambia|cambiata|cambiate|cambiato|aggiornat[aeoi]|""" +
            """change\s+(?:the\s+)?(?:scheme|rule|regulation|rules)|""" +
            """cambia\s+(?:lo\s+|la\s+)?(?:schema|normativa|regola|regole))\b""",
        RegexOption.IGNORE_CASE
    )
    /**
     * R15-8 / R18-1: whole-message regulation switch verbs
     * («passa a EASA FTL», «cambia a GACA», «switch to FAR 117», «metti», «usa», «anzi», …).
     */
    private val REGULATION_SWITCH_CUE = Regex(
        """\b(?:""" +
            """switch\s+to|change\s+(?:it\s+)?to|make\s+it|use|""" +
            // R27-3: «torna a EASA FTL» mirrors passa/cambia/metti/usa
            """passa\s+(?:a|alla|al)|cambia\s+(?:a|in)|torna\s+(?:a|alla|al)|metti|usa|anzi""" +
            """)\b.{0,32}\b(?:""" +
            """gaca|gace|easa(?:\s*ftl)?|far\s*117|far117|part\s*117)\b""",
        RegexOption.IGNORE_CASE
    )
    /** Short openers that keep a report/inizio correction duty-shaped despite tiny leftover. */
    private val SHORT_DUTY_CORRECTION_OPENER = Regex(
        // R15-2: Italian «invece» mirrors EN «instead» already listed here.
        """\b(?:no|wait|aspetta|actually|scusa|anzi|sorry|wrong|instead|invece)\b""",
        RegexOption.IGNORE_CASE
    )
    private val CONVERSATIONAL_REPORT_CUE = Regex(
        """\b(?:actually\s+)?report(?:ing)?(?:\s+time)?(?:\s+(?:is|changed|to|alle))?\b""" +
            """|\banzi\s+report\b|\binizio(?:\s+alle|\s+servizio)?\b|\breport\s+time\s+changed\b""" +
            """|\bscusa\b.{0,40}\binizio\b""" +
            // R16-6 / R30-3: presentazione / presentaz / rpt / riporto / presentation.
            """|\bpresentaz(?:ione)?(?:\s+(?:alle|è|e|is|at))?\b|\bpresentation(?:\s+(?:at|is|to))?\b""" +
            """|\brpt(?:\s+(?:time|at|alle))?\b|\briporto(?:\s+(?:alle|at|is))?\b"""
    )
    private val FRESH_DUTY_ASK = Regex(
        """\b(check|calculate|calcola(?:re)?|controlla(?:re)?|ck|want|voglio|my|mio|mia)\b"""
    )
    /**
     * Strong FTL/legality intent only. Bare "duty" in "long duty" / crew-rest prose must not
     * steal the turn from the model or manuals.
     */
    private val DUTY_INTENT = Regex(
        // Keep bare easa OUT of the first alternation (R3: «EASA FTL» alone must not
        // Native-bypass). R32-4: «la normativa è EASA FTL» / «the regulation is …»
        // engages the calculator via the declaration pattern below.
        """\b(legality|legalit[aà]|fdp|flight\s+duty|gaca|gace|far\s*117|far117|part\s*117|om-a|oma|settori|tratte)\b""" +
            """|\b(maximum\s+fdp|fdp\s+massimo|max(?:imum)?\s+(?:fdp|duty)|duty\s+limit)\b""" +
            """|\b(?:am\s+i\s+legal|sono\s+(?:in\s+regola|legale)|limite\s+di\s+servizio)\b""" +
            """|\b(?:(?:la\s+)?normativa|(?:the\s+)?regulation)\b.{0,40}\b(?:gaca|gace|easa|far|ftl|part\s*117)\b""" +
            // R34-2: need/work out/figure out match courtesy openers («today's duty») like my/want.
            """|\b(check|calculate|calcola|controlla|ck|want|voglio|need|my|mio|mia)\b.{0,40}\b(legality|legalit[aà]|duty|servizio|fdp)\b""" +
            """|\b(?:work\s+out|figure\s+out)\b.{0,40}\b(?:legality|legalit[aà]|duty|servizio|fdp)\b""" +
            """|\b(legality|legalit[aà]|duty|servizio|fdp)\b.{0,40}\b(check|calculate|calcola|controlla|$REPORT_CLOCK_CUE|start|inizio|sector|sectors|legs?|settori|tratte)\b""" +
            """|\b(sectors?|legs?|settori|tratte)\b.{0,40}\b(gaca|gace|easa|far|$REPORT_CLOCK_CUE|duty|fdp)\b""" +
            """|\b(gaca|gace|easa(?:\s*ftl)?|far\s*117|part\s*117).{0,80}\b(sector|sectors|legs?|settori|tratt[ae]|$REPORT_CLOCK_CUE|start|duty)\b""" +
            // Scheme + duty fields. "report time/at" only — not bare "report" ("EASA report on …").
            // Include singular/plural tratta for Italian sector asks.
            """|\b(?:faa|easa|far|part\s*117)\b.{0,100}\b($REPORT_CLOCK_CUE|start|inizio|sector|sectors|legs?|settori|tratt[ae]|duty|fdp|servizio)\b""" +
            """|\b($REPORT_CLOCK_CUE|start|inizio|sector|sectors|legs?|settori|tratt[ae]|duty|fdp|servizio)\b.{0,100}\b(?:faa|easa|far|part\s*117)\b"""
    )
    private val PRIOR_DUTY = Regex(
        """\b(legality|legal|duty|fdp|flight\s+duty|gaca|gace|far\s*117|easa|faa|om[\s-]*a|oma|legalit[aà]|servizio|settori|tratte)\b"""
    )
    /**
     * R59: single day / date / moment definition for recognition + Point D
     * (built from [DAY_OR_DATE_VOCAB_WORDS] + multi-word moments).
     */
    private val DAY_OR_DATE_WORD = Regex(
        """\b(?:tomorrow|domani|yesterday|ieri|today|oggi|tonight|stasera|""" +
            """morning|evening|afternoon|night|mattina|pomeriggio|sera|notte|""" +
            """serale|mattutino|mattutina|this\s+morning|this\s+evening|this\s+afternoon|""" +
            """questa\s+mattina|questo\s+pomeriggio|questa\s+sera|""" +
            """monday|tuesday|wednesday|thursday|friday|saturday|sunday|""" +
            """luned[iì]|marted[iì]|mercoled[iì]|gioved[iì]|venerd[iì]|sabato|domenica)\b""",
        RegexOption.IGNORE_CASE
    )

    /**
     * R59: relative +1 complete only when span-coverage finds no uncovered tokens
     * (same function as unparsedResidue) — no list subtraction of duty vocab.
     */
    private fun isCompleteRelativeSectorIncrement(raw: String, low: String): Boolean {
        if (AMBIGUOUS_ANCORA_SOLO_SECTOR.containsMatchIn(low)) return false
        if (!ANOTHER_SECTOR.containsMatchIn(low)) return false
        if (raw.contains('?') || low.contains('?')) return false
        if (DAY_OR_DATE_WORD.containsMatchIn(low)) return false
        if (hasDeclaredUncertainty(low)) return false
        // Same coverage function as all residue paths — uncovered → incomplete.
        return uncoveredDutyTokens(raw).isEmpty()
    }

    /**
     * R12 rule 5: question mark or rejecting «no» in the same correction message —
     * do not apply the sector value; cite and ask for the absolute total.
     */
    private fun sectorValueMustNotApply(raw: String, low: String): Boolean {
        if (hasDeclaredUncertainty(low)) return true
        if (hasDeclaredNegation(low)) return true
        if (hasConditionOrApproximationHedge(low)) return true
        if (hasConditionalClause(low)) return true
        if (hasHypotheticalOpener(low)) return true
        if (raw.contains('?') || low.contains('?')) {
            val consume = consumeDutyMessage(raw)
            // R14-3 / R20 / R32-4: courtesy duty-limit asks (full plan OR partial field fill
            // like «2 sectors, what is my duty limit?») still apply; other «?» never do.
            if (!isDutyQuestionNotCourtesyPlan(low, consume)) return false
            return true
        }
        // «make it 5 … no» / «fai 5 … no» — rejecting no after the value.
        if (Regex(
                """\b(?:make\s+it|fai|imposta|metti|change\s+(?:it\s+)?to)\b.{0,40}\b\d+.{0,20}\bno\b""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(low)
        ) {
            return true
        }
        return false
    }

    /**
     * R18-9: collapse same-field corrections into one chain («2 -> 5 -> 3») so a later
     * restatement does not also print a shortcut pairwise line («2 -> 3»).
     */
    private fun formatFieldCorrections(
        corrections: List<AletheiaDutySession.FieldCorrection>,
        lang: String
    ): List<String> {
        fun label(field: String): String = when (field) {
            "sectors" -> if (lang == "it") "settori" else "sectors"
            "start" -> if (lang == "it") "inizio" else "report"
            "regulation" -> if (lang == "it") "normativa" else "regulation"
            else -> field
        }
        fun prefix(): String = if (lang == "it") "Hai corretto: " else "You changed: "
        val byField = corrections.groupBy { it.field }
        return byField.flatMap { (field, list) ->
            if (list.isEmpty()) return@flatMap emptyList()
            val parts = mutableListOf(list.first().fromDisplay)
            for (c in list) {
                if (parts.last() != c.toDisplay) parts += c.toDisplay
            }
            listOf("${prefix()}${label(field)} ${parts.joinToString(" -> ")}")
        }
    }

    /**
     * R12/R13 rule 3: every digit and clock of not-fully-used messages must appear in the
     * summary as a current value, a declared replacement, or a whole-message cite.
     * Digit match is by token value after clocks are stripped from the summary so the 7 of
     * «7 settori» is not covered by the 7 inside «07:10».
     */
    private fun summaryCoversNotFullyUsedMessages(
        summaryText: String,
        messages: List<String>
    ): Boolean {
        if (messages.isEmpty()) return true
        // R40-Q1: fixed count / Not-considered phrases cover free-user priors — never require
        // raw letter-token echo. Duty-linked clocks/digits still need canonical visibility.
        val hasPrivacySafeCite =
            Regex(
                """\d+\s+earlier\s+messages?\s+not\s+used""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(summaryText) ||
                Regex(
                    """\d+\s+(?:messaggio|messaggi)\s+precedent""",
                    RegexOption.IGNORE_CASE
                ).containsMatchIn(summaryText) ||
                summaryText.contains("Not considered", ignoreCase = true) ||
                summaryText.contains("Non considerato", ignoreCase = true) ||
                summaryText.contains("unrecognized words", ignoreCase = true) ||
                summaryText.contains("parole non riconosciute", ignoreCase = true)
        val summaryNoClocks = summaryText.replace(Regex("""\b\d{1,2}:\d{2}\b"""), " ")
        for (msg in messages) {
            if (summaryText.contains(msg)) continue
            val low = normalizedParameterText(msg)
            val dutyLinked =
                hasFtlSchemeOrDutyFields(low) ||
                    hasDutyFieldLinkedQuantity(low) ||
                    ANOTHER_SECTOR.containsMatchIn(low) ||
                    hasBlockingDutyFactorCue(msg) ||
                    priorUnusedRequiresStrictRules(msg)
            val clocks = Regex("""\b\d{1,2}:\d{2}\b""").findAll(msg).map { it.value }.toList()
            val msgNoClocks = msg.replace(Regex("""\b\d{1,2}:\d{2}\b"""), " ")
            val digits = Regex("""\b\d+(?:\.\d+)?\b""").findAll(msgNoClocks).map { it.value }.toList()
            if (dutyLinked) {
                // R40-Q1: never require raw user digit/clock echo. Privacy-safe count /
                // Not-considered notes cover the cite; Confirm unlock still needs
                // priorUnusedAlreadyCited + clean rewrite (strictPriorGateOk).
                if (hasPrivacySafeCite) continue
                for (clock in clocks) {
                    if (!summaryText.contains(clock)) return false
                }
                for (dig in digits) {
                    if (!Regex("""\b${Regex.escape(dig)}\b""").containsMatchIn(summaryNoClocks) &&
                        !summaryText.contains(msg)
                    ) {
                        return false
                    }
                }
            } else {
                // Soft other-topic / invented leftovers: privacy-safe count cite is enough.
                if (!hasPrivacySafeCite) return false
            }
        }
        return true
    }

    /**
     * R13 point 3: before arming confirm, every digit and clock from the conversation
     * register (not-fully-used messages) must appear in the summary text.
     */
    private fun summaryCoversRegisterDigitsAndTimes(
        summaryText: String,
        messages: List<String>
    ): Boolean = summaryCoversNotFullyUsedMessages(summaryText, messages)

    /**
     * R18-6: a plan that also names an uncovered factor must keep the **whole** pilot
     * message in the citation register — not only the short factor token.
     */
    private fun rememberWholeMessageWhenFactorPresent(
        session: AletheiaDutySession,
        raw: String,
        low: String
    ) {
        if (detectUncoveredFactor(low) != null || hasBlockingDutyFactorCue(raw)) {
            session.rememberPriorUnusedMessage(raw)
        }
    }

    private fun noteSectorSourceAfterApply(
        session: AletheiaDutySession,
        sectorSources: MutableList<Pair<String, Int>>,
        raw: String,
        sectorsBefore: Int?,
        sectorsAfter: Int?,
        applied: SectorApplyResult
    ) {
        if (!applied.changed || sectorsAfter == null) {
            // Incomplete relative / rejected correction — already remembered as unused.
            return
        }
        if (applied.relativeIncrement) {
            // Relative +1 is an applied instruction — declare the sector change (R13-D2/D6).
            if (sectorsBefore != null && sectorsBefore != sectorsAfter) {
                session.recordSectorCorrection(sectorsBefore, sectorsAfter)
            }
            session.recordPilotMessage(raw, AletheiaDutySession.MessageUseOutcome.FULLY_USED)
            val idx = sectorSources.indexOfFirst { it.first.equals(raw, ignoreCase = true) }
            if (idx >= 0) sectorSources[idx] = raw to sectorsAfter
            else sectorSources += raw to sectorsAfter
            return
        }
        if (sectorsBefore != null && sectorsBefore != sectorsAfter) {
            // Absolute value replaced a different prior absolute — cite prior wholes (S2).
            for ((msg, old) in sectorSources) {
                if (old != sectorsAfter) {
                    session.markPilotMessageReplaced(msg)
                    session.recordSectorCorrection(old, sectorsAfter)
                }
            }
        }
        session.recordPilotMessage(raw, AletheiaDutySession.MessageUseOutcome.FULLY_USED)
        val idx = sectorSources.indexOfFirst { it.first.equals(raw, ignoreCase = true) }
        if (idx >= 0) sectorSources[idx] = raw to sectorsAfter
        else sectorSources += raw to sectorsAfter
    }

    /**
     * Relative +1 sector cue. Increment markers (another/more/extra/altro/in più) are valid
     * on **either** side of the sector/tratta/leg/flight noun (R16-1/2). Not bare "another"
     * alone (that is [ANOTHER_DUTY]).
     */
    private val SECTOR_NOUN_ALT =
        """(?:sectors?|legs?|flights?|settor[ei]|tratt[ae]|voli?)"""
    private val ANOTHER_SECTOR = Regex(
        // Prefix: another / one more / an extra / un altro (+ optional single/solo) + noun
        """\b(?:another|one\s+more|an?\s+extra)\s+(?:single\s+|solo\s+)?$SECTOR_NOUN_ALT\b""" +
            """|\b(?:un\s+altro|un'?altra|un\s+altra)\s+(?:singolo\s+|singola\s+|solo\s+)?(?:settore|settori|tratta|tratte|voli?)\b""" +
            // After normalizeDutySurface («un'altra» → «altra»), keep matching the bare form.
            """|\b(?:altro|altra)\s+(?:singolo\s+|singola\s+|solo\s+)?(?:settore|settori|tratta|tratte|voli?)\b""" +
            // Postfix: require a/an/one/un/una (+ optional single/solo) before noun + more/extra/in più
            // so bare «sectors extra» (factor leftover) is never treated as relative +1.
            """|\b(?:(?:an?|one|un|una)\s+)(?:single\s+|solo\s+|singolo\s+|singola\s+)?$SECTOR_NOUN_ALT\s+(?:more|extra|in\s+pi[uù])\b""" +
            """|\b(?:add|do)\s+(?:an?\s+)?(?:another\s+)?(?:extra\s+)?(?:single\s+)?$SECTOR_NOUN_ALT\b""" +
            """|\b(?:can\s+i\s+(?:do|add)|what\s+if\s+i\s+add)\s+(?:an?\s+)?(?:another\s+)?(?:single\s+)?$SECTOR_NOUN_ALT\b""" +
            """|\bposso\s+(?:fare|aggiungere)\s+un\s+(?:altro|altra)\s+(?:singolo\s+|singola\s+|solo\s+)?(?:settore|settori|tratta|tratte)\b""" +
            """|\baggiungere\s+un\s+(?:altro|altra)\s+(?:singolo\s+|singola\s+|solo\s+)?(?:settore|settori|tratta|tratte)\b""",
        RegexOption.IGNORE_CASE
    )
    /**
     * R16-2 / R17-E: «ancora un solo settore» / «ancora una sola tratta» is ambiguous
     * (increment cue + absolute solo) — never apply as +1 or as absolute 1.
     */
    private val AMBIGUOUS_ANCORA_SOLO_SECTOR = Regex(
        """\bancora\b.{0,24}\b(?:solo|sola|singolo|singola|single|only)\b.{0,16}\b(?:settore|settori|tratta|tratte|sectors?|legs?)\b""",
        RegexOption.IGNORE_CASE
    )
    /** Increment cue tokens — used to block number-word→digit rewrite near relative +1. */
    private val RELATIVE_INCREMENT_CUE = Regex(
        """\b(?:another|more|extra|altro|altra|ancora|in\s+pi[uù])\b""",
        RegexOption.IGNORE_CASE
    )
    /** Different duty/shift/turno — never treat as +1 sector on the current plan. */
    private val ANOTHER_DUTY = Regex(
        """\b(?:another|new|different)\s+(?:duty|shift|turn)\b""" +
            """|\b(?:un\s+altro|un'?altra|nuovo|nuova|altro|altra)\s+(?:turno|servizio|duty)\b""" +
            """|\b(?:can\s+i\s+do|posso\s+fare)\s+(?:another\s+(?:duty|shift)|un\s+altro\s+turno)\b""" +
            // R8.4: clean new-duty openings in both languages (optional colon + rest).
            """|\bnuovo\s+turno\b""" +
            """|\bnew\s+duty\b""" +
            """|\banother\s+duty\b"""
    )
    /** Multi-word duty vocabulary (longest first) for whole-message consumption. */
    private val DUTY_VOCAB_PHRASES = listOf(
        Regex("""\breport\s+time\s+changed\s+to\b"""),
        Regex("""\breport(?:ing)?\s+time\b"""),
        Regex("""\brpt\s+time\b"""),
        Regex("""\bora\s+di\s+presentazione\b"""),
        Regex("""\bduty\s*/?\s*report\b"""),
        Regex("""\bflight\s+duty\b"""),
        Regex("""\beasa\s*ftl\b"""),
        Regex("""\beu\s*ftl\b"""),
        Regex("""\bfar\s*117\b"""),
        Regex("""\bpart\s*117\b"""),
        Regex("""\bmaximum\s+fdp\b"""),
        Regex("""\bfdp\s+massimo\b"""),
        Regex("""\blegality\s+end(?:s|ing)?(?:\s+time)?\b"""),
        Regex("""\bend\s+time\b"""),
        Regex("""\bmax(?:imum)?\s+duty\b"""),
        Regex("""\bduty\s+start\b"""),
        Regex("""\binizio\s+servizio\b"""),
        Regex("""\bora\s+attuale\b"""),
        Regex("""\bora\s+locale\b"""),
        Regex("""\bin\s+realt[aà]\b"""),
        Regex("""\brealt[aà]\b"""),
        Regex("""\bin\s+totale\b"""),
        Regex("""\breport\s+time\s+tbd\b"""),
        Regex("""\bplanned\s+finish\b"""),
        Regex("""\bplanned\s+end\b"""),
        Regex("""\breport\s+at\b"""),
        Regex("""\bunder\s+easa\b"""),
        Regex("""\bunder\s+gaca\b"""),
        Regex("""\bunder\s+far\b"""),
        Regex("""\banother\s+duty\b"""),
        Regex("""\banother\s+sector\b"""),
        Regex("""\banother\s+shift\b"""),
        Regex("""\bone\s+more\s+sector\b"""),
        Regex("""\bun\s+altro\s+turno\b"""),
        Regex("""\bun\s+altro\s+settore\b"""),
        Regex("""\bun\s+altra\s+tratta\b"""),
        Regex("""\baltro\s+turno\b"""),
        Regex("""\baltro\s+settore\b"""),
        Regex("""\bcurrent\s+time\b"""),
        Regex("""\bpreceding\s+rest\b"""),
        Regex("""\briposo\s+precedente\b"""),
        Regex("""\bhow\s+long\b"""),
        Regex("""\bquanto\s+tempo\b"""),
        // R33-1: duty-calc intent openers / remaining-duty phrases consumed as wholes.
        Regex("""\bwork\s+out\b"""),
        Regex("""\bfigure\s+out\b"""),
        Regex("""\bdevo\s+calcolare\b"""),
        Regex("""\bneed\s+to\s+work\s+out\b"""),
        Regex("""\bquanto\s+(?:e'|è|e)\s+(?:il\s+)?(?:mio\s+)?limite\b"""),
        // R18-8: courtesy length / max-FDP asks on a complete plan.
        Regex("""\bquanto\s+pu[oò](?:'|\u2019)?\s+durare(?:\s+il\s+servizio)?\b"""),
        Regex("""\bdurare(?:\s+il\s+servizio)?\b"""),
        // R18-1: regulation-switch verbs consumed so they are not leftover residue.
        Regex("""\bpassa\s+(?:a|alla|al)\b"""),
        Regex("""\bcambia\s+(?:a|in)\b"""),
        Regex("""\bswitch\s+to\b"""),
        Regex("""\bchange\s+(?:it\s+)?to\b"""),
        Regex("""\bmake\s+it\b"""),
        Regex("""\bcan\s+i\b"""),
        Regex("""\bwhat\s+if\b"""),
        Regex("""\bwhat\s+is\b"""),
        Regex("""\bqual\s*[eè]\b"""),
        Regex("""\bper\s+favore\b"""),
        Regex("""\bmi\s+dici\b"""),
        // R8.3 innocuous multi-word request / start phrasing
        Regex("""\breporting\s+time\b"""),
        Regex("""\bora\s+di\s+presentazione\b"""),
        Regex("""\binizio\s+servizio\b"""),
        Regex("""\bduty\s+start\b"""),
        Regex("""\bstarting\s+at\b"""),
        Regex("""\bmore\s+precisely\b"""),
        Regex("""\bservizio\s+massimo\b"""),
        Regex("""\bmaximum\s+(?:duty|fdp|limit)\b"""),
        Regex("""\bperiodo\s+massimo\s+di\s+servizio(?:\s+di\s+volo)?\b"""),
        Regex("""\bmaximum\s+flight\s+duty(?:\s+period)?\b"""),
        Regex("""\bgood\s+(?:morning|evening|afternoon)\b"""),
        Regex("""\bbuona\s*(?:giornata|serata)\b""")
    )

    /** R9.4 / R14-7: spelled sector counts (incl. single / un / una). */
    private val NUMBER_WORDS = mapOf(
        "one" to 1, "single" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5,
        "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10,
        "eleven" to 11, "twelve" to 12,
        "uno" to 1, "una" to 1, "un" to 1, "due" to 2, "tre" to 3, "quattro" to 4, "cinque" to 5,
        "sei" to 6, "sette" to 7, "otto" to 8, "nove" to 9, "dieci" to 10,
        "undici" to 11, "dodici" to 12
    )
    private val NUMBER_WORD_ALT =
        NUMBER_WORDS.keys.joinToString("|")

    /**
     * R9.5: intro words in a correction that already names a clear field are not pending.
     * Matches "no, 5 sectors", "correggi a 2 settori", "correction: 4 legs", "correzione: inizio 07:30".
     */
    private val CORRECTION_FIELD_INTRO = Regex(
        // R16-4: "no wait,", "no aspetta,", "ora siamo a" before a clear field.
        """\b(?:no\s*[,\s]+)?(?:wait|aspetta)\b\s*[,:]?\s*(?=\d+\s*(?:sectors?|legs?|settori|tratte|flights|voli)\b)""" +
            """|\b(?:no|correggi(?:\s+a)?|correction|correzione|sono)\b\s*[,:]?\s*(?=""" +
            """\d+\s*(?:sectors?|legs?|settori|tratte|flights|voli)\b|""" +
            """(?:inizio|start|report|presentazione|presentation)\b.{0,16}\d|""" +
            """(?:make\s+it|cambia\s+a|porta(?:\s+i)?\s+settori\s+a|switch|set)\b)""" +
            """|\bora\s+siamo\s+a\b\s*(?=\d+\s*(?:sectors?|legs?|settori|tratte|flights|voli)\b)""" +
            // Only strip make-it / cambia-a intros that leave «N sectors» intact (R17-E).
            """|\b(?:no\s*[,\s]+)?(?:make\s+it|cambia\s+a)\b""",
        RegexOption.IGNORE_CASE
    )
    /**
     * Closed neutral / duty-label vocabulary (R7.2). Words that can change the duty
     * (rest, riposo, unknown, extra, planned, tbd, …) are intentionally absent — they
     * must remain unrecognized and block confirmability. See PR for the innocence note
     * on each remaining token.
     */
    private val DUTY_VOCAB_WORDS = Regex(
        """\b(?:""" +
            // Scheme / regulation labels
            """easa|ftl|gaca|gace|faa|far117|far|om-a|oma|part|""" +
            """legality|legalit[aà]|legal|legale|regola|fdp|duty|servizio|regulation|normativa|""" +
            // Field labels
            """report|reporting|rpt|riporto|presentaz|start|started|starts|starting|inizio|iniziat[oa]|""" +
            """presentation|presentazione|presentarmi|""" +
            """sector|sectors|leg|legs|settore|settori|tratta|tratte|segment|segments|flights|voli|""" +
            """total|totale|totali|totatl|""" +
            // R31-2: total-count adverbs around sector counts
            """altogether|complessivamente|tutto|""" +
            // Time words / copulas (not operational factors)
            """now|current|adesso|ora|time|times|at|alle|is|was|are|ore|be|will|""" +
            """local(?:e|i)?|loc|lt|changed|to|and|e|or|o|oppure|in|with|con|di|del|della|dei|delle|""" +
            // R30-3 / R33-1: harmless conversational openers/fillers around clean duty data
            // (devo / work out stay innocent so greeting+calc openers leave no residue).
            """listen|senti|allora|ciao|hi|hey|hello|salve|please|pls|grazie|thanks|""" +
            // R38-S3: courtesy openers that must not leftover on a complete plan.
            """eccomi|scusa|scusi|sorry|""" +
            """devo|work|out|figure|""" +
            // R31-2: remaining-duty question words (how much duty left / remaining)
            """much|left|remaining|have|has|resta|rimane|rimasti|avanza|""" +
            // Request / ownership verbs + R8.3 courtesy / request category (IT+EN inflections)
            """my|mio|mia|check|checking|calculate|calculating|calcola|calcolare|calcolami|calcola?te|""" +
            """controlla|controllare|controllami|controlli|controllo|""" +
            """ck|want|voglio|compute|run|make|set|change|cambia|switch|imposta|metti|porta|portalo|""" +
            // R18-1 / R27-3: passa / torna / usa / use / anzi after a regulation switch are not residue.
            """passa|torna|usa|use|anzi|""" +
            """end|ends|ending|termina|maximum|max|massimo|massima|periodo|""" +
            """another|new|different|nuovo|nuova|altro|altra|un|una|one|single|singolo|singola|""" +
            // note: bare Italian «o» is NOT a vocab word (too common); or-alts use regexes.
            // R12-S1: day/date words are never innocent — omitted from closed vocab on purpose.
            """actually|scusa|anzi|realt[aà]|sorry|wrong|aspetta|wait|instead|invece|""" +
            """posso|fare|faccio|fai|aggiungere|add|do|doing|can|could|would|should|i|im|whats|were|dont|""" +
            """what|qual|quale|il|la|lo|le|lfdp|""" +
            // R21: longest/shortest duty asks; leading «no» only stripped via reject-opener helper.
            """how|long|longest|shortest|quanto|tempo|still|need|needed|manca|please|pls|kindly|per|a|an|the|of|""" +
            """è|e'|se|mi|me|also|anche|solo|sola|only|base|reference|riferimento|""" +
            // R18-8: serale / può / durare / ho on complete Q-form plans.
            """serale|pu[oò]|puo|durare|ho|hai|ha|""" +
            """they|them|their|we|us|you|he|she|it|ask|asked|asking|""" +
            """if|when|whether|legal|legally|many|much|quanti|quante|quanto|more|precisely|""" +
            """then|after|before|that|this|those|these|under|sotto|from|for|by|on|""" +
            // R8.3: request-context words (turno/shift) re-allowed for friction; alone they
            // are innocuous labels, not uncovered factors (factors use DUTY_FACTOR_PROSE).
            """turno|turni|shift|shifts|aletheia|""" +
            // R9.4: fly N legs; R9.3 expanded contractions; R9.5 correction intros (with clear field)
            """fly|flies|flying|volare|will|cannot|correggi|correction|correzione|sono|""" +
            """two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|""" +
            """due|tre|quattro|cinque|sei|sette|otto|nove|dieci|undici|dodici|""" +
            // Planned finish labels (ignored clocks) — not "planned duty" factors
            """finish|finished|landing|arrival|arrivo|fine|termine|""" +
            // R12: today/oggi/morning/… are day/moment words — not innocent if unused.
            """hello|hi|hey|ciao|buongiorno|buonasera|good|""" +
            // R19: «about» is an approximation hedge — intentionally absent (never innocent).
            // R43-W1: never strip help/aiuto/aiutami — distress must remain visible
            // (SAFETY_REFUSE / fixed clarification), never vanish into a clean calc.
            """tell|dimmi|dici|say|says|vorrei|puoi|serve|servono|regarding|""" +
            """riguardo|concerning|info|information|informazioni|details|dettagli|""" +
            """thanks|thank|thx|grazie|prego|favore|allowed|allow|permesso|limite|limit|limits|limiti|""" +
            """following|seguente|here|ecco|below|above|just|consider|considering|""" +
            """ok|okay|rewrite|riscrivo|get|got|run|runs|kindly|pls|please|""" +
            // R19 friction: IT courtesy / restatement verbs that do not change the turn.
            // Keep EN «briefly/asap/simply» OUT so R9 words-ack prompts still exercise the tap.
            """calcoli|riporto|presento|controllami|""" +
            // R58: days are never innocent vocab — unattributed day → Point D.
            // Clock suffixes only (am/pm as timezone markers — never flight codes, R7.4)
            """am|pm|utc|gmt|z|cet|cest|est|edt|pst|pdt|hours?|hrs?|minutes?|minuti|h""" +
            """)\b"""
    )
    /** R7.7: rewrite prefixes before duty data. */
    private val REWRITE_PREFIX = Regex(
        """^(?:riscrivo|rewrite)\s*:\s*""",
        RegexOption.IGNORE_CASE
    )
    /** R7.6 / R8.2 / R8.5 / R9.5 / R14-5 / R16-4/6: open-summary sector / start corrections. */
    private val SECTOR_CORRECTION = Regex(
        """\b(?:make\s+it|change\s+(?:it\s+)?to|imposta|metti|fai|porta(?:lo)?\s+a|cambia\s+a|ora\s+siamo\s+a)\b.{0,24}\b(?:\d+\s+)?(?:sectors?|legs?|settori|tratte|flights|voli)\b""" +
            """|\b(?:\d+\s+)?(?:sectors?|legs?|settori|tratte|flights|voli)\s+total(?:e|i)?\b""" +
            // R24: «it is N sectors/legs» (and expanded «it's N …»).
            """|\bit\s+is\s+\d+\s*(?:sectors?|legs?|settori|tratte|flights|voli)\b""" +
            """|\b(?:no\s+aspetta|sorry\s+wrong|anzi|scusa|wait|aspetta|no\s+wait)[,.]?.{0,40}\b\d+\s*(?:sectors?|legs?|settori|tratte|flights|voli)\b""" +
            """|\b(?:no\s+aspetta|sorry\s+wrong|anzi|scusa)[,.]?.{0,40}\b(?:report|inizio|start|presentazione)\b.{0,12}\d""" +
            """|\b(?:no|correggi(?:\s+a)?|correction|correzione|sono)\s*[,:]?\s*\d+\s*(?:sectors?|legs?|settori|tratte|flights|voli)\b""" +
            """|\b(?:correggi(?:\s+a)?|correction|correzione)\s*[,:]?\s*(?:inizio|start|report|presentazione)\b.{0,16}\d""" +
            // R16-6 / R17-E: switch/set/porta sectors to N (digit or number-word rewritten).
            """|\b(?:switch|set)\s+(?:(?:the\s+)?(?:sectors?|legs?|settori|tratte)\s+)?(?:to\s+)?\d+\b""" +
            """|\b(?:switch|set)\s+(?:(?:the\s+)?(?:sectors?|legs?)\s+)?to\s+\d+\b""" +
            """|\bporta\s+(?:i\s+)?(?:settori|tratte)\s+(?:a\s+)?\d+\b""" +
            """|\bno\s*[,.]?\s*(?:make\s+it|cambia\s+a)\b.{0,24}\b(?:\d+\s+)?(?:sectors?|legs?|settori|tratte)\b""",
        RegexOption.IGNORE_CASE
    )
    /** R7.5: only these single-letter tokens may be silently dropped. */
    private val SINGLE_LETTER_OK = setOf("a", "e", "i", "o", "y", "è")
    /** Duty-factor prose that blocks when sent alone (R7.1). */
    private val DUTY_FACTOR_PROSE = Regex(
        // Prefix stems (no trailing \b after roots) so augmented/acclimatato match (R8.1).
        """\b(?:equipaggio|crew|riposo|rest|stand\s*-?\s*by|standby|reserve|riserva|""" +
            """acclimat\w*|aumentat\w*|augment\w*|spezzat\w*|frazionat\w*|split|""" +
            // R54: bare «extension» must not match gear-extension procedures — only
            // commander-linked forms (UNCOVERED_FACTOR_CUE already has the full phrases).
            """estensione\s+(?:del\s+)?comandante|commander(?:'s)?\s+extension|""" +
            """commanders?\s+discretion|discrezione\s+(?:del\s+)?comandante|""" +
            """rinforzat\w*|""" +
            """unknown|tbd|tba|extra|planned|pianificat\w*|sconosciut\w*|""" +
            """positioning|posizionamento|deadhead(?:ing|ed)?|dead\s*-?\s*head(?:ing|ed)?|fusi?\s+orar\w*|fusorari|""" +
            """wocl|window\s+of\s+circadian\s+low|back\s+of\s+the\s+clock|reduced\s+rest|poco\s+riposo|""" +
            """reperibilit[aà]|reperibile|on\s+call|""" +
            """relief\s+pilot|pilota\s+di\s+rilievo|terzo\s+pilota|""" +
            """(?:three|3|third|terzo)\s+pilots?)\b|""" +
            // Abbreviations need their own trailing \b ("pos" must not hit "posso").
            // Ambiguous dh/res/rst/wcl are handled via AMBIGUOUS_FACTOR_ABBREV_CUE in duty context.
            """\b(?:aug|augm|sby|stby|ext|spl|pos|dhd|acm)\b""",
        RegexOption.IGNORE_CASE
    )
    /** Explicitly cumulative vs a restatement of the same one-extra scenario. */
    private val CUMULATIVE_ANOTHER = Regex(
        """\b(?:after\s+that|after\s+the\s+extra|another\s+(?:\w+\s+){0,4}after|and\s+then\s+another|on\s+top\s+of\s+(?:that|it)|plus\s+another)\b"""
    )
    private val SECTOR_ONLY_ASK = Regex(
        """^\s*(?:total\s+)?(?:\d+\s+)?(?:sectors?|legs?|settori|tratte)\s*[?]?\s*$"""
    )
    /** Explicit cumulative totals, including Italian "totale N settori". */
    private val TOTAL_SECTORS_ASK = Regex(
        """^\s*(?:total(?:e|i)?|totale)\s+\d+\s+(?:sectors?|legs?|settori|tratte)\s*[?]?\s*$"""
    )

    private fun normalizedParameterText(text: String): String {
        // Fold common accents / typographic apostrophes so \\b vocabulary matches work on Italian
        // (à is not \\w in Java regex) and uncovered-factor cues stay stable (B1/B8).
        val folded = text.lowercase()
            .replace('−', '-')
            .replace('\u2019', '\'')
            .replace('\u2018', '\'')
            .replace('`', '\'')
            .replace('\u00b4', '\'')
            .replace('à', 'a').replace('á', 'a').replace('â', 'a')
            .replace('è', 'e').replace('é', 'e').replace('ê', 'e')
            .replace('ì', 'i').replace('í', 'i').replace('î', 'i')
            .replace('ò', 'o').replace('ó', 'o').replace('ô', 'o')
            .replace('ù', 'u').replace('ú', 'u').replace('û', 'u')
        return folded
    }

    /** True when [token] is the "117" of FAR/Part 117 (must not become 01:17). */
    private fun isRegulationNumberToken(
        token: String,
        regulations: Set<String>,
        low: String,
        range: IntRange
    ): Boolean {
        if ("far117" !in regulations) return false
        if (!token.matches(Regex("""^117$"""))) return false
        val before = low.substring(0, range.first)
        return Regex("""\b(?:far|part)\s*$""").containsMatchIn(before)
    }

    /** Accept H:MM, HHMM, Hmm (735), and optional am/pm. */
    internal fun dutyClock(value: String): Int? {
        val token = value.trim().replace(Regex("""\.+$"""), "")
        val m = Regex(
            // R30-3: locali / loc / LT are local-time qualifiers, same as local/locale.
            """^(\d{1,4})(?:[:.](\d{2}))?(?:\s*([ap])\.?m\.?)?(?:\s*(local(?:e|i)?|loc|lt|utc|gmt|z))?$""",
            RegexOption.IGNORE_CASE
        ).matchEntire(token) ?: return null
        val g1 = m.groupValues[1]
        val g2 = m.groupValues[2]
        val g3 = m.groupValues[3].lowercase()
        val g4 = m.groupValues[4].lowercase()
        if (g4 in setOf("utc", "gmt", "z")) return null
        val digits = g1.toIntOrNull() ?: return null
        var hour: Int
        val minute: Int
        when {
            g2.isNotEmpty() -> {
                if (g1.length > 2) return null
                hour = digits
                minute = g2.toIntOrNull() ?: return null
            }
            g1.length == 4 -> {
                hour = digits / 100
                minute = digits % 100
            }
            g1.length == 3 -> {
                // 735 → 7:35 (required fix vs iOS base that rejected count==3).
                hour = digits / 100
                minute = digits % 100
            }
            g1.length <= 2 -> {
                // R18-4: a bare hour digit is not a clock unless am/pm is present.
                // Minutes, HHMM, or surrounding ore/o'clock are required elsewhere.
                if (g3.isEmpty()) return null
                hour = digits
                minute = 0
            }
            else -> return null
        }
        if (g3.isNotEmpty()) {
            if (hour !in 1..12) return null
            hour = hour % 12 + if (g3 == "p") 12 else 0
        }
        return if (hour in 0..23 && minute in 0..59) hour * 60 + minute else null
    }

    private fun dutyQuantities(text: String): List<Pair<String, IntRange>> {
        return DUTY_QUANTITY.findAll(text).map { it.value to it.range }.toList()
    }

    fun parseDutyInput(text: String): DutyParsedInput {
        // R7.3: scheme colons / separator hyphens / airport pairs must not steal clocks or sectors.
        var low = normalizeDutySurface(text)
            .replace(Regex("""(?<!\w)\d{4}-\d{2}-\d{2}(?:t[0-9:.+\-]+z?)?(?!\w)"""), " DATE ")
        // R47-B6 / R48-C5: leading polite EN/IT calc verbs + greeting openers (optional ?)
        // must not block field extraction.
        low = Regex(
            """^(?:(?:hi|hey|hello|ciao|salve|buongiorno|buonasera|buon\s+pomeriggio)""" +
                """(?:\s+there)?|""" +
                """good\s+(?:morning|afternoon|evening)|""" +
                """(?:can|could|would)\s+you(?:\s+please)?(?:\s+calculate)?|""" +
                """can\s+you\s+calculate|could\s+you\s+calculate|would\s+you\s+calculate|""" +
                """kindly\s+calculate|puoi\s+calcolare|mi\s+calcoli|potresti\s+fare|""" +
                """per\s+favore|please)""" +
                """[\s,.:!?\u2026]*""",
            RegexOption.IGNORE_CASE
        ).replace(low, "")
        // R10-S3: only recognized airport pairs become ROUTE identifiers.
        low = AIRPORT_PAIR_CUE.replace(low) { m ->
            if (isRecognizedAirportPair(m.groupValues[1], m.groupValues[2])) " ROUTE "
            else m.value
        }
        // Detach clock suffixes so "11:15 pm 2" keeps sectors (R7.4).
        // R30-3: locali / loc / LT also detach as local-time qualifiers.
        low = Regex(
            """(?i)(\d{1,2}[:.]\d{2}|\d{3,4})\s*(am|pm|a\.m\.|p\.m\.|lt|loc|local(?:e|i)?|utc|gmt|z)\b"""
        ).replace(low) { m ->
            val clock = m.groupValues[1]
            val suf = m.groupValues[2].lowercase().replace(".", "")
            when {
                suf.startsWith("p") -> "$clock pm"
                suf.startsWith("a") && !suf.startsWith("at") -> "$clock am"
                suf == "lt" || suf == "loc" || suf.startsWith("local") -> clock
                else -> clock // utc/gmt/z → drop (non-local)
            }
        }
        val result = DutyParsedInput()
        val regulations = DUTY_REGULATIONS.filter { it.second.containsMatchIn(low) }.map { it.first }.toSet()
        when {
            regulations.size == 1 -> result.regulation = regulations.first()
            regulations.isNotEmpty() -> result.issues += "regulation"
        }
        val starts = mutableSetOf<Int>()
        val currents = mutableSetOf<Int>()
        // Number before the sector label ("4 sectors") vs after ("sectors 4" / trailing extra).
        val sectorsBefore = mutableSetOf<Int>()
        val sectorsAfter = mutableSetOf<Int>()
        val bare = mutableListOf<Pair<String, IntRange>>()
        val assignedRanges = mutableSetOf<Int>()
        val finishRanges = mutableSetOf<Int>()
        // After "report 5 06:00", the digit is unassigned and the next clock is the start.
        var stealNextClockAsStart = false

        for ((tokenRaw, range) in dutyQuantities(low)) {
            val token = tokenRaw.trim().replace(Regex("""\.+$"""), "")
            // "117" inside "FAR 117" / "Part 117" must never become a report clock.
            if (isRegulationNumberToken(token, regulations, low, range)) {
                assignedRanges += range.first
                continue
            }
            val beforeEarly = low.substring(0, range.first)
            val afterEarly = low.substring(range.last + 1)
            val numberEarly = token.toIntOrNull()
            val isSectorAfterEarly =
                Regex(
                    """\b$DUTY_SECTOR_LABEL\b\s*(?:(?:are|is|total|totali|totatl|to|a|ad)\s+)?[:=]?\s*$"""
                ).containsMatchIn(beforeEarly)
            val isSectorBeforeEarly =
                Regex("""^[ \t]*$DUTY_SECTOR_LABEL\b""").containsMatchIn(afterEarly)
            // R10-S4: sector-adjacent digits (including 0) are never flight identifiers.
            if ((isSectorAfterEarly || isSectorBeforeEarly) &&
                token.matches(Regex("""^[+\-]?\d+$"""))
            ) {
                val sectorValueEarly =
                    if (numberEarly != null && numberEarly in 1..12) numberEarly else -1
                if (sectorValueEarly > 0) {
                    if (isSectorAfterEarly) sectorsAfter += sectorValueEarly
                    else sectorsBefore += sectorValueEarly
                    assignedRanges += range.first
                } else {
                    bare += token to range
                    result.issues += "num_sectors"
                    if (token !in result.unassignedQuantities) {
                        result.unassignedQuantities += token
                    }
                }
                continue
            }
            if (isAviationIdentifierToken(token, low, range)) {
                result.unusedIdentifiers += token
                assignedRanges += range.first
                continue
            }
            if (stealNextClockAsStart && dutyClock(token) != null && looksLikeClockToken(token)) {
                starts += dutyClock(token)!!
                assignedRanges += range.first
                stealNextClockAsStart = false
                continue
            }
            stealNextClockAsStart = false
            val before = beforeEarly
            val after = afterEarly
            val number = numberEarly
            val sectorValue = if (token.matches(Regex("""^\d+$""")) && number != null && number in 1..12) {
                number
            } else {
                -1
            }
            val isSectorAfter = isSectorAfterEarly
            val isSectorBefore = isSectorBeforeEarly
            when {
                isSectorAfter || isSectorBefore -> {
                    if (sectorValue > 0) {
                        if (isSectorAfter) sectorsAfter += sectorValue else sectorsBefore += sectorValue
                        assignedRanges += range.first
                    } else {
                        // R10-S4: 0 / negative / out-of-range next to a sector label = unassigned digit.
                        bare += token to range
                        result.issues += "num_sectors"
                        if (token !in result.unassignedQuantities) {
                            result.unassignedQuantities += token
                        }
                    }
                }
                Regex("""\b$DUTY_FINISH_LABEL\b$DUTY_SEPARATOR$""").containsMatchIn(before) -> {
                    // Planned finish / end times are not duty starts — still "assigned" (ignored).
                    finishRanges += range.first
                    assignedRanges += range.first
                }
                // Explicit report/start beats "now" in the separator ("report time is now 15:00"
                // means the report time changed to 15:00 — not a separate current-time field).
                // "report 5 06:00": bare digit before a real clock is unassigned, not 05:00.
                Regex("""\b$DUTY_START_LABEL\b$DUTY_SEPARATOR$""").containsMatchIn(before) -> {
                    val followedByClock = Regex(
                        """^\s+\d{1,2}[:.]\d{2}\b|^\s+\d{3,4}\b"""
                    ).containsMatchIn(after)
                    // R18-4: «set report to 6» / bare hour after report — not a clock unless
                    // minutes, am/pm, or ore/o'clock are present.
                    val hasOreOrOclock = Regex(
                        """^\s*(?:ore|o'?clock|ora)\b""",
                        RegexOption.IGNORE_CASE
                    ).containsMatchIn(after)
                    if (token.matches(Regex("""^\d{1,2}$""")) && followedByClock) {
                        bare += token to range
                        stealNextClockAsStart = true
                    } else if (token.matches(Regex("""^\d{1,2}$""")) && hasOreOrOclock) {
                        val hour = token.toIntOrNull()
                        if (hour != null && hour in 0..23) {
                            starts += hour * 60
                            assignedRanges += range.first
                        } else {
                            bare += token to range
                            if (token !in result.unassignedQuantities) {
                                result.unassignedQuantities += token
                            }
                        }
                    } else {
                        val clock = dutyClock(token)
                        if (clock == null && token.matches(Regex("""^\d{1,2}$"""))) {
                            bare += token to range
                            if (token !in result.unassignedQuantities) {
                                result.unassignedQuantities += token
                            }
                        } else {
                            starts += clock ?: -1
                            assignedRanges += range.first
                        }
                    }
                }
                Regex("""\b$DUTY_NOW_LABEL\b$DUTY_SEPARATOR$""").containsMatchIn(before) -> {
                    currents += dutyClock(token) ?: -1
                    assignedRanges += range.first
                }
                Regex("""^[ \t]*(?:local|locale)?[ \t]*$DUTY_START_LABEL\b""").containsMatchIn(after) -> {
                    dutyClock(token)?.let {
                        starts += it
                        assignedRanges += range.first
                    } ?: run { bare += token to range }
                }
                // Include "735 am" / "07:35 am" even without a report/start label.
                dutyClock(token) != null ||
                    token.matches(Regex("""^(?:\d{1,2}[:.]\d{2}|\d{3,4})""")) ||
                    token.matches(Regex("""^\d+$""")) -> {
                    bare += token to range
                }
            }
        }

        val bareClocks = bare.mapNotNull { dutyClock(it.first) }
        val orAltBare = mutableSetOf<Int>()
        if (starts.isNotEmpty() || currents.isNotEmpty()) {
            // "09:00 or 07:00" alternatives attach to the preceding labelled field (start vs now).
            for ((token, range) in bare) {
                val before = low.substring(0, range.first)
                if (!Regex("""\b(?:or|o|oppure|/)\s*$""").containsMatchIn(before)) continue
                val clock = dutyClock(token) ?: -1
                val lastNow = Regex("""\b$DUTY_NOW_LABEL\b""").findAll(before).lastOrNull()
                val lastStart = Regex("""\b$DUTY_START_LABEL\b""").findAll(before).lastOrNull()
                when {
                    lastNow != null && (lastStart == null || lastNow.range.first >= lastStart.range.first) ->
                        currents += clock
                    lastStart != null -> starts += clock
                    starts.isNotEmpty() -> starts += clock
                }
                orAltBare += range.first
                assignedRanges += range.first
            }
            // Otherwise do not merge bare tokens (avoids FAR 117 → 01:17).
        }
        if (starts.isEmpty() && Regex("""\b$DUTY_EXPLICIT_START_LABEL\b""").containsMatchIn(low)) {
            // Recover only bare clocks that sit next to a start label (not a planned finish).
            val leftover = bare.mapNotNull { (token, range) ->
                if (range.first in orAltBare) return@mapNotNull null
                val before = low.substring(0, range.first)
                val after = low.substring(range.last + 1)
                val adjacentStart =
                    Regex("""\b$DUTY_START_LABEL\b$DUTY_SEPARATOR$""").containsMatchIn(before) ||
                        Regex("""^[ \t]*(?:local|locale)?[ \t]*$DUTY_START_LABEL\b""").containsMatchIn(after)
                if (!adjacentStart) return@mapNotNull null
                if (Regex("""\b$DUTY_FINISH_LABEL\b""").containsMatchIn(before.takeLast(48))) {
                    return@mapNotNull null
                }
                assignedRanges += range.first
                dutyClock(token)
            }
            if (leftover.size == 1) starts += leftover[0] else if (leftover.isNotEmpty()) starts += -1
        }
        // R18-8: when presentazione/report is present but the clock is separated by words
        // («Presentazione serale GACA 21:45»), adjacent recovery may find nothing — still
        // allow the single bare-clock + regulation + sectors assignment below.
        if (starts.isEmpty() && currents.isEmpty()) {
            var compact = low
            for ((_, pattern) in DUTY_REGULATIONS) {
                compact = pattern.replace(compact, " ")
            }
            compact = Regex("""\b$DUTY_SECTOR_LABEL\b|\blegality(?:\s+check)?\b""").replace(compact, " ")
            for ((token, _) in bare) {
                compact = compact.replaceFirst(token, " ")
            }
            // R30-3: only conversational openers (senti/listen/allora/…) — not the full
            // duty vocab («also consider» must still leave residue for which-time asks).
            // R47-B6: strip polite EN/IT calc openers so scheme/time/sectors still parse.
            compact = Regex(
                """\b(?:listen|senti|allora|ciao|hi|hey|hello|salve|please|pls|kindly|""" +
                    """grazie|thanks|scusa|sorry|""" +
                    """(?:can|could|would)\s+you(?:\s+please)?(?:\s+calculate)?|""" +
                    """can\s+you\s+calculate|could\s+you\s+calculate|would\s+you\s+calculate|""" +
                    """kindly\s+calculate|puoi\s+calcolare|mi\s+calcoli|potresti\s+fare)\b""",
                RegexOption.IGNORE_CASE
            ).replace(compact, " ")
            val hasSectors = sectorsBefore.isNotEmpty() || sectorsAfter.isNotEmpty()
            val hasRegAndSectors = result.regulation != null && hasSectors
            // Single bare clock: compact residue, scheme+sectors, or clock+sectors follow-up
            // after a prior bare scheme («GACA» then «05:00 and 4 sectors») (R27-5).
            if (bareClocks.size == 1 &&
                bare.count { dutyClock(it.first) != null } == 1 &&
                (compact.matches(Regex("""^[\s,;:=0-9]*$""")) || hasRegAndSectors || hasSectors)
            ) {
                val clockBare = bare.first { dutyClock(it.first) != null }
                starts.addAll(bareClocks)
                assignedRanges += clockBare.second.first
            } else if (bareClocks.size > 1 && compact.matches(Regex("""^[\s,;:=0-9]*$"""))) {
                starts += -1
                bare.forEach { assignedRanges += it.second.first }
            }
        }

        when {
            starts.size == 1 && -1 !in starts -> result.startMinutes = starts.first()
            starts.isNotEmpty() -> {
                result.issues += "start"
                // Or-alternatives («07:10 o 08:10» / «or» / «oppure») — surface every
                // competing clock so summaries cite them and rewrite-after-cite can unlock.
                starts.filter { it >= 0 }.forEach { m ->
                    val tok = "%02d:%02d".format(m / 60, m % 60)
                    if (tok !in result.unassignedQuantities) result.unassignedQuantities += tok
                }
            }
        }
        when {
            currents.size == 1 && -1 !in currents -> result.currentMinutes = currents.first()
            currents.isNotEmpty() -> {
                result.issues += "current"
                currents.filter { it >= 0 }.forEach { m ->
                    val tok = "%02d:%02d".format(m / 60, m % 60)
                    if (tok !in result.unassignedQuantities) result.unassignedQuantities += tok
                }
            }
        }
        // Prefer a single before-label count ("total 4 sectors"); a trailing extra after the
        // label ("… sectors 12") with a different before value is ambiguous — never silent.
        when {
            sectorsBefore.isNotEmpty() && sectorsAfter.isNotEmpty() -> {
                val beforeOk = sectorsBefore.size == 1 && -1 !in sectorsBefore
                val afterOk = sectorsAfter.size == 1 && -1 !in sectorsAfter
                if (beforeOk && afterOk && sectorsBefore.first() == sectorsAfter.first()) {
                    result.sectors = sectorsBefore.first()
                } else {
                    result.issues += "num_sectors"
                    // Surface competing values so the summary can list them.
                    (sectorsBefore + sectorsAfter).filter { it > 0 }.forEach {
                        result.unassignedQuantities += it.toString()
                    }
                }
            }
            sectorsBefore.size == 1 && -1 !in sectorsBefore -> result.sectors = sectorsBefore.first()
            sectorsAfter.size == 1 && -1 !in sectorsAfter -> result.sectors = sectorsAfter.first()
            sectorsBefore.isNotEmpty() || sectorsAfter.isNotEmpty() -> result.issues += "num_sectors"
        }

        // Every remaining digit/time must be listed as unassigned (never silently dropped).
        // Value-equality alone is not enough: a bare "5" before "06:00" must be reported.
        for ((token, range) in bare) {
            if (range.first in assignedRanges || range.first in orAltBare) continue
            if (token !in result.unassignedQuantities) {
                result.unassignedQuantities += token
            }
        }
        for ((tokenRaw, range) in dutyQuantities(low)) {
            if (range.first in assignedRanges || range.first in finishRanges) continue
            val token = tokenRaw.trim().replace(Regex("""\.+$"""), "")
            if (isRegulationNumberToken(token, regulations, low, range)) continue
            if (isAviationIdentifierToken(token, low, range)) {
                if (token !in result.unusedIdentifiers) result.unusedIdentifiers += token
                continue
            }
            if (bare.any { it.second.first == range.first }) continue
            if (token in result.unassignedQuantities) continue
            result.unassignedQuantities += token
        }
        // Letter+digit identifiers (A320, AZ123, FL350) are often outside DUTY_QUANTITY —
        // still collect them so they are unused, not "unassigned digits".
        collectAviationIdentifiers(low, result)
        return result
    }

    /** True for HH:MM / compact 3–4 digit clocks — not a bare sector digit. */
    private fun looksLikeClockToken(token: String): Boolean {
        val t = token.trim().lowercase().replace(Regex("""\s+(am|pm|a\.m\.|p\.m\.)$"""), "")
        return t.contains(':') || t.contains('.') || t.matches(Regex("""^\d{3,4}$"""))
    }

    /**
     * Aviation identifiers by shape (letters attached to digits), by a flight/aircraft
     * lead word, or by a spaced code ("AZ 608", "FL 350"). A bare number alone is never
     * an identifier.
     */
    private fun isAviationIdentifierToken(token: String, low: String, range: IntRange): Boolean {
        val t = token.trim()
        if (t.isEmpty()) return false
        if (t.all { it.isDigit() || it == ':' || it == '.' }) {
            // Bare digits / clocks: only an identifier when preceded by a lead word or code.
            if (t.contains(':') || t.contains('.')) return false
            val before = low.substring(0, range.first)
            if (IDENTIFIER_LEAD_WORD.containsMatchIn(before) && t.any { it.isDigit() }) return true
            val code = Regex("""\b([a-z]{2,3})\s+$""", RegexOption.IGNORE_CASE)
                .find(before)?.groupValues?.get(1)?.lowercase()
            return code != null &&
                code !in IDENTIFIER_CODE_STOPWORDS &&
                IDENTIFIER_CODE_LEAD.containsMatchIn(before) &&
                t.any { it.isDigit() }
        }
        if (IDENTIFIER_SHAPE.matches(t) && t.any { it.isLetter() } && t.any { it.isDigit() }) {
            return true
        }
        val before = low.substring(0, range.first)
        return IDENTIFIER_LEAD_WORD.containsMatchIn(before) && t.any { it.isDigit() }
    }

    private fun collectAviationIdentifiers(low: String, result: DutyParsedInput) {
        val shape = Regex("""(?i)\b(?:fl\d{2,3}|[a-z]{1,3}\d{1,4}[a-z]?)\b""")
        for (m in shape.findAll(low)) {
            val tok = m.value
            if (!tok.any { it.isLetter() } || !tok.any { it.isDigit() }) continue
            if (tok !in result.unusedIdentifiers) result.unusedIdentifiers += tok
        }
        // "flight 123" / "volo 123" — digit after lead word.
        val lead = Regex(
            """(?i)\b(?:flight|volo|aircraft|aeromobile|aereo|type|tipo)\s+(\d{1,4})\b"""
        )
        for (m in lead.findAll(low)) {
            val tok = m.groupValues[1]
            if (tok !in result.unusedIdentifiers) result.unusedIdentifiers += tok
            result.unassignedQuantities.removeAll { it == tok }
        }
        // Spaced identifiers: "AZ 608", "FL 350", "volo AZ 608" (B6) — never times.
        // Skip stopwords so "and 99" is never an identifier (A6).
        val spaced = Regex("""(?i)\b([a-z]{2,3})\s+(\d{2,4})\b""")
        for (m in spaced.findAll(low)) {
            val lead = m.groupValues[1].lowercase()
            if (lead in IDENTIFIER_CODE_STOPWORDS) continue
            val code = lead + m.groupValues[2]
            val digits = m.groupValues[2]
            if (code !in result.unusedIdentifiers) result.unusedIdentifiers += code
            result.unassignedQuantities.removeAll { it == digits }
        }
        val leadSpaced = Regex(
            """(?i)\b(?:flight|volo)\s+([a-z]{1,3})\s+(\d{1,4})\b"""
        )
        for (m in leadSpaced.findAll(low)) {
            val code = m.groupValues[1] + m.groupValues[2]
            if (code !in result.unusedIdentifiers) result.unusedIdentifiers += code
            result.unassignedQuantities.removeAll {
                it == m.groupValues[2] || it.equals(m.groupValues[1], ignoreCase = true)
            }
        }
    }

    // ---- FDP tables ----

    internal fun maxFdpHours(
        regulation: String,
        startHour: Int,
        startMinute: Int,
        sectors: Int
    ): Double? {
        val minute = startHour * 60 + startMinute
        if (regulation == "far117" || regulation == "gaca") {
            val index = (sectors.coerceIn(1, 7)) - 1
            val rows = listOf(
                Triple(0, 239, listOf(9.0, 9.0, 9.0, 9.0, 9.0, 9.0, 9.0)),
                Triple(240, 299, listOf(10.0, 10.0, 10.0, 10.0, 9.0, 9.0, 9.0)),
                Triple(300, 359, listOf(12.0, 12.0, 12.0, 12.0, 11.5, 11.0, 10.5)),
                Triple(360, 419, listOf(13.0, 13.0, 12.0, 12.0, 11.5, 11.0, 10.5)),
                Triple(420, 719, listOf(14.0, 14.0, 13.0, 13.0, 12.5, 12.0, 11.5)),
                Triple(720, 779, listOf(13.0, 13.0, 13.0, 13.0, 12.5, 12.0, 11.5)),
                Triple(780, 1019, listOf(12.0, 12.0, 12.0, 12.0, 11.5, 11.0, 10.5)),
                Triple(1020, 1319, listOf(12.0, 12.0, 11.0, 11.0, 10.0, 9.0, 9.0)),
                Triple(1320, 1379, listOf(11.0, 11.0, 10.0, 10.0, 9.0, 9.0, 9.0)),
                Triple(1380, 1439, listOf(10.0, 10.0, 10.0, 9.0, 9.0, 9.0, 9.0))
            )
            return rows.firstOrNull { minute in it.first..it.second }?.third?.get(index)
        }
        val index = (sectors.coerceIn(1, 10)) - 1
        val rows = listOf(
            Triple(0, 299, listOf(11.0, 11.0, 10.5, 10.0, 9.5, 9.0, 9.0, 9.0, 9.0, 9.0)),
            Triple(300, 314, listOf(12.0, 12.0, 11.5, 11.0, 10.5, 10.0, 9.5, 9.0, 9.0, 9.0)),
            Triple(315, 329, listOf(12.25, 12.25, 11.75, 11.25, 10.75, 10.25, 9.75, 9.25, 9.0, 9.0)),
            Triple(330, 344, listOf(12.5, 12.5, 12.0, 11.5, 11.0, 10.5, 10.0, 9.5, 9.0, 9.0)),
            Triple(345, 359, listOf(12.75, 12.75, 12.25, 11.75, 11.25, 10.75, 10.25, 9.75, 9.25, 9.0)),
            Triple(360, 809, listOf(13.0, 13.0, 12.5, 12.0, 11.5, 11.0, 10.5, 10.0, 9.5, 9.0)),
            Triple(810, 839, listOf(12.75, 12.75, 12.25, 11.75, 11.25, 10.75, 10.25, 9.75, 9.25, 9.0)),
            Triple(840, 869, listOf(12.5, 12.5, 12.0, 11.5, 11.0, 10.5, 10.0, 9.5, 9.0, 9.0)),
            Triple(870, 899, listOf(12.25, 12.25, 11.75, 11.25, 10.75, 10.25, 9.75, 9.25, 9.0, 9.0)),
            Triple(900, 929, listOf(12.0, 12.0, 11.5, 11.0, 10.5, 10.0, 9.5, 9.0, 9.0, 9.0)),
            Triple(930, 959, listOf(11.75, 11.75, 11.25, 10.75, 10.25, 9.75, 9.25, 9.0, 9.0, 9.0)),
            Triple(960, 989, listOf(11.5, 11.5, 11.0, 10.5, 10.0, 9.5, 9.0, 9.0, 9.0, 9.0)),
            Triple(990, 1019, listOf(11.25, 11.25, 10.75, 10.25, 9.75, 9.25, 9.0, 9.0, 9.0, 9.0)),
            Triple(1020, 1439, listOf(11.0, 11.0, 10.5, 10.0, 9.5, 9.0, 9.0, 9.0, 9.0, 9.0))
        )
        return rows.firstOrNull { minute in it.first..it.second }?.third?.get(index)
    }

    private fun formatHours(value: Double): String {
        val hours = value.toInt()
        val minutes = kotlin.math.round((value - hours) * 60.0).toInt()
        return if (minutes == 0) "${hours}h" else "%dh %02dm".format(hours, minutes)
    }

    private fun mostRecentUserPrompt(history: String): String {
        val userLines = history.lineSequence().mapNotNull { line ->
            val trimmed = line.trim()
            if (!trimmed.lowercase().startsWith("user:")) return@mapNotNull null
            trimmed.drop(5).trim()
        }.toList()
        return userLines.lastOrNull() ?: history
    }

    /**
     * Prefer the language of the question (and prior turns). Phone locale only when ambiguous.
     * R25-5: align with [AletheiaOfflineSafetyGuards.questionLang].
     */
    internal fun effectiveLang(
        prompt: String,
        locale: String,
        previousUserMessages: List<String> = emptyList()
    ): String =
        AletheiaOfflineSafetyGuards.questionLang(
            AletheiaOfflineSafetyGuards.normalize(prompt),
            locale,
            previousUserMessages
        )
}
