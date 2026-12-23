package it.grg.flighttimeapp.aletheia

/**
 * Offline FTL/legality deterministic calculator ported from iOS
 * `AletheiaOfflineNativeGuards.swift` (branch aletheia/offline-base-ios-20261223),
 * with Android-required fixes: 3-digit clocks (`735 am`), light GACA typos (`Gace`),
 * question-language replies, and `another sector` follow-ups after a complete calc.
 */
object AletheiaOfflineNativeGuards {

    fun reply(
        prompt: String,
        locale: String,
        previousUserMessages: List<String> = emptyList()
    ): String? {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) return null

        val lang = effectiveLang(trimmed, locale)
        val historyBlob = previousUserMessages
            .takeLast(6)
            .joinToString("\n") { "User: $it" }

        // Another duty/shift is a new duty — never bump today's sector count.
        resolveAnotherDutyAsk(trimmed, lang)?.let { return it }

        // Prefer the current turn alone when it already carries a complete FTL calc.
        val alone = dutyLegalityResponse(trimmed, historyBlob, lang)
        if (alone != null && isCompleteDutyCalculation(alone)) return alone

        val sectorBump = resolveSectorBumpFollowup(trimmed, previousUserMessages)
        if (sectorBump != null) {
            // Language follows the user's question, not the English synthetic prompt.
            val bumpLang = effectiveLang(trimmed, locale)
            dutyLegalityResponse(sectorBump, historyBlob, bumpLang)?.let { return it }
        }

        // A lone clarifying clock must replace an ambiguous prior start/current, not merge or-alts.
        val fieldClarify = resolveAmbiguousFieldClarification(trimmed, previousUserMessages)
        if (fieldClarify != null) {
            val clarifyLang = effectiveLang(fieldClarify, locale)
            dutyLegalityResponse(fieldClarify, historyBlob, clarifyLang)?.let { return it }
        }

        val followup = resolveCalculatorFollowup(trimmed, previousUserMessages)
        if (followup != trimmed) {
            val mergedLang = effectiveLang(followup, locale)
            val merged = dutyLegalityResponse(followup, historyBlob, mergedLang)
            if (merged != null) {
                if (isCompleteDutyCalculation(merged)) return merged
                return alone ?: merged
            }
        }
        return alone
    }

    internal fun isCompleteDutyCalculation(answer: String): Boolean {
        val low = answer.lowercase()
        val hasFdp = low.contains("fdp") || low.contains("maximum fdp") || low.contains("fdp massimo")
        val hasEnd = low.contains("legality ends") || low.contains("legalita") ||
            low.contains("termina alle") || low.contains("ends at")
        return hasFdp && hasEnd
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
                append("La legalita' termina alle: $endText locale.")
                if (wocl) append("\nAttenzione: il duty inizia nella WOCL 02:00-05:59 locale.")
                append("\n\nVerifica sempre con OM-A di compagnia, normativa applicabile, estensioni, riposi, acclimatazione, augmentation e discrezione comandante. Questo e' un calcolo di riferimento.")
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

    // ---- Multi-turn follow-up ----

    /**
     * After a complete prior calc, "another sector" / "can I do another sector" bumps sector count by 1
     * (or uses an explicit new total) while keeping regulation + start.
     * Explicit "total N sectors" turns after the base plan update the running count before any bump.
     */
    private fun resolveSectorBumpFollowup(
        current: String,
        previousUserQuestions: List<String>
    ): String? {
        val low = current.lowercase()
        if (ANOTHER_DUTY.containsMatchIn(low)) return null
        val isAnotherSector = ANOTHER_SECTOR.containsMatchIn(low)
        // Strict sector-only / total asks — not full clarifications that also change report/now.
        val isSectorOnly = SECTOR_ONLY_ASK.containsMatchIn(low) || TOTAL_SECTORS_ASK.containsMatchIn(low)
        if (!isAnotherSector && !isSectorOnly) return null
        val prior = previousUserQuestions.takeLast(6)
        if (prior.isEmpty()) return null

        // Use the most recent complete duty plan only — joining older calcs mixed starts/sectors.
        val baseIdx = prior.indexOfLast { msg ->
            val p = parseDutyInput(msg.lowercase())
            p.regulation != null && p.startMinutes != null && p.sectors != null &&
                "regulation" !in p.issues && "start" !in p.issues && "num_sectors" !in p.issues
        }
        if (baseIdx < 0) return null
        val base = parseDutyInput(prior[baseIdx].lowercase())
        if (base.regulation == null || base.startMinutes == null || base.sectors == null) return null

        // Walk messages after the base plan: totals replace the count; another-sector asks stack +1.
        var running = base.sectors!!
        for (msg in prior.drop(baseIdx + 1)) {
            val mLow = msg.lowercase()
            when {
                ANOTHER_DUTY.containsMatchIn(mLow) -> { /* ignore — different duty */ }
                ANOTHER_SECTOR.containsMatchIn(mLow) -> running += 1
                else -> {
                    val p = parseDutyInput(mLow)
                    if (p.sectors != null && "num_sectors" !in p.issues) {
                        running = p.sectors!!
                    }
                }
            }
        }

        val newSectors = when {
            isAnotherSector -> running + 1
            else -> {
                // Explicit "total N sectors" replaces the plan even if history has several totals.
                parseDutyInput(low).sectors ?: return null
            }
        }
        val start = base.start ?: return null
        val regLabel = when (base.regulation) {
            "gaca" -> "GACA"
            "easa" -> "EASA FTL"
            "far117" -> "FAR 117"
            else -> return null
        }
        return "$regLabel, report time %02d:%02d local, total $newSectors sectors"
            .format(start.first, start.second)
    }

    /** "Another duty/shift/turno" is a new duty — ask for its fields; never invent or bump sectors. */
    private fun resolveAnotherDutyAsk(current: String, lang: String): String? {
        val low = current.lowercase()
        if (!ANOTHER_DUTY.containsMatchIn(low)) return null
        // Sector/leg wording wins over duty/shift ("another sector" / "altro settore").
        if (ANOTHER_SECTOR.containsMatchIn(low)) return null
        return if (lang == "it") {
            "Un altro turno/servizio e' un duty diverso: non aggiungo un settore al duty di oggi.\n" +
                "Per calcolare il nuovo duty mi servono (senza inventare valori): normativa (FAR 117, EASA FTL o GACA); " +
                "ora locale di inizio duty/report; numero totale di settori/tratte; riposo precedente."
        } else {
            "Another duty or shift is a different duty: I will not add a sector to today's duty.\n" +
                "To calculate the new duty I need (without inventing any value): regulation (FAR 117, EASA FTL, or GACA); " +
                "local duty/report start time; total sectors/legs; preceding rest."
        }
    }

    /**
     * Rebuild a clean duty prompt from the most recent duty request plus later field
     * corrections, so multi-turn clarifications do not reuse an older plan or or-alts.
     */
    private fun resolveAmbiguousFieldClarification(
        current: String,
        previousUserQuestions: List<String>
    ): String? {
        if (!calculatorFieldFragment(current)) return null
        val history = previousUserQuestions.takeLast(6)
        if (history.isEmpty()) return null

        // Most recent duty *request*, even if incomplete. Complete plans such as
        // "GACA, report time 16:40, 2 sectors" strip to a field-fragment shape after
        // quantity/filler removal, so also accept a fully parsed reg+sectors turn.
        val initIdx = history.indexOfLast { msg ->
            val p = parseDutyInput(msg.lowercase())
            val completePlan = p.regulation != null &&
                p.sectors != null &&
                "regulation" !in p.issues &&
                "num_sectors" !in p.issues
            val dutyAsk = !calculatorFieldFragment(msg) && (
                calculatorRequestDomain(msg) == "duty" ||
                    DUTY_INTENT.containsMatchIn(msg.lowercase())
                )
            dutyAsk || completePlan
        }
        if (initIdx < 0) return null

        var regulation: String? = null
        var sectors: Int? = null
        var startMinutes: Int? = null
        var currentMinutes: Int? = null
        var startIssue = false
        var currentIssue = false
        var sectorIssue = false
        var bareBothAmbiguous = false

        fun apply(msg: String, clarification: Boolean, recordBareBoth: Boolean = false) {
            val p = parseDutyInput(msg.lowercase())
            val labeledStart = Regex("""\b(?:$REPORT_CLOCK_CUE|start|inizio|duty\s+start)\b""")
                .containsMatchIn(msg.lowercase())
            val labeledCurrent = Regex(
                """\b(?:now|current(?:\s*time)?|adesso|ora\s+attuale|ora(?=\s*[:=]?\s*\d))\b"""
            ).containsMatchIn(msg.lowercase())
            val startOpen = startIssue
            val currentOpen = currentIssue

            if (!clarification) {
                regulation = p.regulation
                when {
                    p.sectors != null && "num_sectors" !in p.issues -> {
                        sectors = p.sectors
                        sectorIssue = false
                    }
                    "num_sectors" in p.issues -> {
                        sectors = null
                        sectorIssue = true
                    }
                    else -> {
                        sectors = null
                        sectorIssue = p.regulation != null // duty named but sectors missing
                    }
                }
                when {
                    p.startMinutes != null && "start" !in p.issues -> {
                        startMinutes = p.startMinutes
                        startIssue = false
                    }
                    "start" in p.issues -> {
                        startMinutes = null
                        startIssue = true
                    }
                    else -> {
                        startMinutes = null
                        startIssue = false
                    }
                }
                when {
                    p.currentMinutes != null && "current" !in p.issues -> {
                        currentMinutes = p.currentMinutes
                        currentIssue = false
                    }
                    "current" in p.issues -> {
                        currentMinutes = null
                        currentIssue = true
                    }
                    else -> {
                        currentMinutes = null
                        currentIssue = false
                    }
                }
                return
            }

            // Skip definition / theory asides so "What is EASA?" does not rewrite the plan.
            if (isDefinitionOnlyRegulationAsk(msg.lowercase())) return

            // Regulation/sector updates only from duty-shaped clarifications, not chatter.
            val dutyShaped = calculatorFieldFragment(msg) ||
                DUTY_INTENT.containsMatchIn(msg.lowercase()) ||
                labeledStart ||
                labeledCurrent
            if (dutyShaped) {
                if (p.regulation != null && "regulation" !in p.issues) regulation = p.regulation
                if (p.sectors != null && "num_sectors" !in p.issues) {
                    sectors = p.sectors
                    sectorIssue = false
                } else if ("num_sectors" in p.issues) {
                    sectors = null
                    sectorIssue = true
                }
            }

            if (labeledStart && "start" in p.issues) {
                startMinutes = null
                startIssue = true
            } else if (p.startMinutes != null && "start" !in p.issues && labeledStart) {
                startMinutes = p.startMinutes
                startIssue = false
            }

            if (labeledCurrent && "current" in p.issues) {
                currentMinutes = null
                currentIssue = true
            } else if (p.currentMinutes != null && "current" !in p.issues && labeledCurrent) {
                currentMinutes = p.currentMinutes
                currentIssue = false
            }

            val bareClock = !labeledStart &&
                !labeledCurrent &&
                p.startMinutes != null &&
                "start" !in p.issues &&
                p.currentMinutes == null &&
                p.sectors == null &&
                p.regulation == null

            if (bareClock) {
                when {
                    // Do not guess when both clocks still need clarification.
                    startOpen && currentOpen -> {
                        if (recordBareBoth) bareBothAmbiguous = true
                    }
                    startOpen -> {
                        startMinutes = p.startMinutes
                        startIssue = false
                    }
                    currentOpen && startMinutes != null && !startIssue -> {
                        currentMinutes = p.startMinutes
                        currentIssue = false
                    }
                }
            }
        }

        apply(history[initIdx], clarification = false)
        for (i in initIdx + 1 until history.size) apply(history[i], clarification = true)
        val beforeStart = startMinutes
        val beforeCurrent = currentMinutes
        val beforeSectors = sectors
        val beforeStartIssue = startIssue
        val beforeCurrentIssue = currentIssue
        val beforeSectorIssue = sectorIssue
        // bareBothAmbiguous only for the *current* turn — never sticky from history.
        apply(current, clarification = true, recordBareBoth = true)

        val reg = regulation ?: return null
        val label = when (reg) {
            "gaca" -> "GACA"
            "easa" -> "EASA FTL"
            "far117" -> "FAR 117"
            else -> return null
        }

        val unresolvedStart = bareBothAmbiguous || startIssue
        val unresolvedCurrent = bareBothAmbiguous || currentIssue
        val changed = bareBothAmbiguous ||
            startMinutes != beforeStart ||
            currentMinutes != beforeCurrent ||
            sectors != beforeSectors ||
            startIssue != beforeStartIssue ||
            currentIssue != beforeCurrentIssue ||
            sectorIssue != beforeSectorIssue
        if (!changed) return null

        val parts = mutableListOf(label)
        when {
            // Always force a dual-alt placeholder so a truncated excerpt cannot parse as one clock.
            unresolvedStart -> parts += "report time 00:00 or 00:01"
            startMinutes == null -> { /* leave start out so legality asks */ }
            else -> parts += "report time %02d:%02d local".format(startMinutes!! / 60, startMinutes!! % 60)
        }
        when {
            sectorIssue || sectors == null -> { /* leave sectors out */ }
            else -> parts += "total $sectors sectors"
        }
        when {
            unresolvedCurrent -> parts += "current time 00:00 or 00:01"
            currentMinutes != null ->
                parts += "current time %02d:%02d".format(currentMinutes!! / 60, currentMinutes!! % 60)
        }
        return parts.joinToString(", ")
    }

    private fun resolveCalculatorFollowup(
        current: String,
        previousUserQuestions: List<String>
    ): String {
        if (current.toByteArray(Charsets.UTF_8).size > 512) return current
        if (!calculatorFieldFragment(current)) return current

        val fragments = mutableListOf<String>()
        for (previous in previousUserQuestions.takeLast(6).asReversed()) {
            if (previous.toByteArray(Charsets.UTF_8).size > 1024) break
            if (calculatorFieldFragment(previous)) {
                fragments.add(0, previous)
                continue
            }
            if (calculatorRequestDomain(previous) != "duty") break
            // Include the initiating duty request so clarification turns keep regulation/sectors.
            val merged = (listOf(previous) + fragments + listOf(current)).joinToString("\n")
            if (merged.toByteArray(Charsets.UTF_8).size > 4096) return current
            val pendingScope = (listOf(previous) + fragments).joinToString("\n")
            val parsed = parseDutyInput(pendingScope.lowercase())
            val missingFields = parsed.regulation == null ||
                parsed.startMinutes == null ||
                parsed.sectors == null
            // Ambiguous start/sectors/regulation still merge so a clarifying fragment can resolve them.
            val needsClarificationMerge = missingFields ||
                parsed.issues.any { it in setOf("start", "current", "num_sectors", "regulation") }
            return if (needsClarificationMerge) merged else current
        }
        if (fragments.isNotEmpty()) {
            val fieldPrompt = (fragments + current).joinToString("\n")
            if (fieldPrompt.toByteArray(Charsets.UTF_8).size > 4096) return current
            val parsed = parseDutyInput(fragments.joinToString("\n").lowercase())
            val pending = parsed.issues.isEmpty() &&
                (parsed.regulation == null || parsed.startMinutes == null || parsed.sectors == null)
            if (pending) return fieldPrompt
        }
        return current
    }

    private fun calculatorFieldFragment(text: String): Boolean {
        val low = normalizedParameterText(text)
        if (low.isBlank() || low.toByteArray(Charsets.UTF_8).size > 512) return false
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
            """\b(?:my|mio|mia|check|calculate|compute|calcola(?:re)?|controlla(?:re)?|voglio|want|how\s+long|quanto\s+tempo)\b"""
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
        val without = Regex(
            """\b(gaca|gace|far\s*117|far117|easa\s*ftl|easa|eu\s*ftl|faa|om[\s-]*a|oma|flight\s+duty|duty|fdp|rest|requirements?)\b"""
        ).replace(low, " ")
        return !Regex(
            """\b(legality|legal|sector|sectors|leg|legs|legalit[aà]|servizio|settori|tratte|report|start)\b"""
        ).containsMatchIn(without)
    }

    private fun containsReligionCue(low: String): Boolean =
        Regex(
            """\b(islam|islamic|muslim|christian|christianity|jewish|judaism|hindu|buddhist|religion|religious|pray|prayer|quran|bible|torah)\b"""
        ).containsMatchIn(low)

    private fun isHoldoverAsk(low: String): Boolean =
        Regex("""\bhold\s*-?\s*over\b|\bholdover\b|\bde[\s-]?icing\b|\banti[\s-]?ice\b""").containsMatchIn(low)

    // ---- parseDutyInput ----

    data class DutyParsedInput(
        var regulation: String? = null,
        var startMinutes: Int? = null,
        var currentMinutes: Int? = null,
        var sectors: Int? = null,
        var issues: MutableSet<String> = mutableSetOf()
    ) {
        val start: Pair<Int, Int>?
            get() = startMinutes?.let { it / 60 to it % 60 }
        val current: Pair<Int, Int>?
            get() = currentMinutes?.let { it / 60 to it % 60 }
    }

    private val DUTY_START_LABEL =
        """(?:duty(?:\s+(?:start|starts|started))?|report(?:ing)?|start(?:ed|s)?|inizio(?:\s+servizio)?|iniziat[oa]|servizio)"""
    private val DUTY_EXPLICIT_START_LABEL =
        """(?:report(?:ing)?|start(?:ed|s)?|inizio(?:\s+servizio)?|iniziat[oa])"""
    // Italian: "ora 11:00" = current time; "ora locale" after a clock is only a timezone filler.
    // No digit lookahead — matching runs on the text *before* the clock token.
    private val DUTY_NOW_LABEL =
        """(?:now|current(?:\s*time)?|adesso|ora\s+attuale|ora(?!\s+locale))"""
    private val DUTY_FINISH_LABEL =
        """(?:(?:planned\s+)?(?:finish|end)|landing|arrival|arrivo|fine|termine)"""
    private val DUTY_SECTOR_LABEL =
        """(?:sectors?|segments?|seg|legs?|flights?|tratt[ae]|tapp[ae]|settor[ei])"""
    // Allow compounds such as "time was" / "time will be" / "time at".
    private val DUTY_SEPARATOR = """\s*(?:(?:time|at|alle|is|was|ore|will|be)\s+)*[:=]?\s*"""
    /** Report-clock cue for intent/routing: "report time" / "report at", not "report on …". */
    private val REPORT_CLOCK_CUE = """report(?:ing)?\s*(?:time|at)"""
    private val DUTY_QUANTITY = Regex(
        """(?<![\w./+%\-])(?<!\d:)[+\-]?\s*\d[\w.:/+%\-]*(?:,\d+)?(?:\s*(?:[/+:\-]|\bto(?=\s*\d)|\ba(?=\s*\d))\s*[+\-]?\d[\w.:/+%\-]*)*(?:\s+(?:[ap]\.?m\.?(?:/[ap]\.?m\.?)?|(?:utc|gmt)(?:[+\-]\d+(?::\d+)?)?|local[e]?|z|cet|cest|est|edt|pst|pdt|hours?|hrs?|ore|minutes?|minuti|h)\b\.?|\s*\([^()]*\))*"""
    )
    private val DUTY_REGULATIONS = listOf(
        // Do not map bare "FAA" to Part 117 — ask the pilot to name the scheme.
        "far117" to Regex("""\b(far\s*117|far117|part\s*117)\b"""),
        "easa" to Regex("""\b(easa\s*ftl|eu\s*ftl|easa)\b"""),
        // Gace = light typo for GACA (required Android fix vs iOS base).
        "gaca" to Regex("""\b(gaca|gace)\b""")
    )
    private val DUTY_FILLER = Regex(
        """\b(?:$DUTY_START_LABEL|$DUTY_NOW_LABEL|$DUTY_SECTOR_LABEL|time|at|alle|is|was|are|ore|total|totali|totatl|and|e|or|oppure|local|locale|duty)\b"""
    )
    /**
     * Strong FTL/legality intent only. Bare "duty" in "long duty" / crew-rest prose must not
     * steal the turn from the model or manuals.
     */
    private val DUTY_INTENT = Regex(
        """\b(legality|legalit[aà]|fdp|flight\s+duty|gaca|gace|far\s*117|far117|part\s*117|om-a|oma|settori|tratte)\b""" +
            """|\b(check|calculate|calcola|controlla|ck|want|voglio|my|mio|mia)\b.{0,40}\b(legality|legalit[aà]|duty|servizio|fdp)\b""" +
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
    /** Requires sector/leg/settore/tratta — not bare "another" / "un altro" (duty/shift). */
    private val ANOTHER_SECTOR = Regex(
        """\b(?:another|one\s+more)\s+(?:sector|leg)s?\b""" +
            """|\b(?:add|do)\s+(?:an?\s+)?(?:another\s+)?(?:extra\s+)?(?:sector|leg)s?\b""" +
            """|\b(?:can\s+i\s+(?:do|add)|what\s+if\s+i\s+add)\s+(?:an?\s+)?(?:another\s+)?(?:sector|leg)s?\b""" +
            """|\b(?:un\s+altro|un'?altra)\s+(?:settore|settori|tratta|tratte)\b""" +
            """|\bposso\s+fare\s+un\s+altro\s+(?:settore|settori|tratta|tratte)\b"""
    )
    /** Different duty/shift/turno — never treat as +1 sector on the current plan. */
    private val ANOTHER_DUTY = Regex(
        """\b(?:another|new|different)\s+(?:duty|shift|turn)\b""" +
            """|\b(?:un\s+altro|un'?altra|nuovo|nuova)\s+(?:turno|servizio|duty)\b""" +
            """|\b(?:can\s+i\s+do|posso\s+fare)\s+(?:another\s+(?:duty|shift)|un\s+altro\s+turno)\b"""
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

    private fun normalizedParameterText(text: String): String =
        text.lowercase().replace('−', '-')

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
            """^(\d{1,4})(?:[:.](\d{2}))?(?:\s*([ap])\.?m\.?)?(?:\s*(local|locale|utc|gmt|z))?$""",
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
        val low = normalizedParameterText(text)
            .replace("\"", " ")
            .replace(Regex("""(?<!\w)\d{4}-\d{2}-\d{2}(?:t[0-9:.+\-]+z?)?(?!\w)"""), " DATE ")
        val result = DutyParsedInput()
        val regulations = DUTY_REGULATIONS.filter { it.second.containsMatchIn(low) }.map { it.first }.toSet()
        when {
            regulations.size == 1 -> result.regulation = regulations.first()
            regulations.isNotEmpty() -> result.issues += "regulation"
        }
        val starts = mutableSetOf<Int>()
        val currents = mutableSetOf<Int>()
        val sectors = mutableSetOf<Int>()
        val bare = mutableListOf<Pair<String, IntRange>>()

        for ((tokenRaw, range) in dutyQuantities(low)) {
            val token = tokenRaw.trim().replace(Regex("""\.+$"""), "")
            // "117" inside "FAR 117" / "Part 117" must never become a report clock.
            if (isRegulationNumberToken(token, regulations, low, range)) continue
            val before = low.substring(0, range.first)
            val after = low.substring(range.last + 1)
            when {
                Regex("""\b$DUTY_SECTOR_LABEL\b\s*(?:(?:are|is|total|totali|totatl)\s+)?[:=]?\s*$""")
                    .containsMatchIn(before) ||
                    Regex("""^[ \t]*$DUTY_SECTOR_LABEL\b(?!\s*[:=]?\s*[+\-]?\d)""").containsMatchIn(after) -> {
                    val number = token.toIntOrNull()
                    sectors += if (token.matches(Regex("""^\d+$""")) && number != null && number in 1..12) {
                        number
                    } else {
                        -1
                    }
                }
                Regex("""\b$DUTY_FINISH_LABEL\b$DUTY_SEPARATOR$""").containsMatchIn(before) -> {
                    // Planned finish / end times are not duty starts.
                }
                Regex("""\b$DUTY_NOW_LABEL\b$DUTY_SEPARATOR$""").containsMatchIn(before) -> {
                    currents += dutyClock(token) ?: -1
                }
                Regex("""\b$DUTY_START_LABEL\b$DUTY_SEPARATOR$""").containsMatchIn(before) -> {
                    starts += dutyClock(token) ?: -1
                }
                Regex("""^[ \t]*(?:local|locale)?[ \t]*$DUTY_START_LABEL\b""").containsMatchIn(after) -> {
                    dutyClock(token)?.let { starts += it }
                }
                // Include "735 am" / "07:35 am" even without a report/start label.
                dutyClock(token) != null ||
                    token.matches(Regex("""^(?:\d{1,2}[:.]\d{2}|\d{3,4})""")) -> {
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
                if (!Regex("""\b(?:or|oppure|/)\s*$""").containsMatchIn(before)) continue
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
                dutyClock(token)
            }
            if (leftover.size == 1) starts += leftover[0] else if (leftover.isNotEmpty()) starts += -1
        } else if (starts.isEmpty() && currents.isEmpty()) {
            var compact = low
            for ((_, pattern) in DUTY_REGULATIONS) {
                compact = pattern.replace(compact, " ")
            }
            compact = Regex("""\b$DUTY_SECTOR_LABEL\b|\blegality(?:\s+check)?\b""").replace(compact, " ")
            for ((token, _) in bare) {
                compact = compact.replaceFirst(token, " ")
            }
            if (bare.isNotEmpty() && compact.matches(Regex("""^[\s,;:=0-9]*$"""))) {
                starts.addAll(bareClocks)
            }
        }

        when {
            starts.size == 1 && -1 !in starts -> result.startMinutes = starts.first()
            starts.isNotEmpty() -> result.issues += "start"
        }
        when {
            currents.size == 1 && -1 !in currents -> result.currentMinutes = currents.first()
            currents.isNotEmpty() -> result.issues += "current"
        }
        when {
            sectors.size == 1 && -1 !in sectors -> result.sectors = sectors.first()
            sectors.isNotEmpty() -> result.issues += "num_sectors"
        }
        return result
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
     * Prefer the language of the question. English cues on an Italian phone → English.
     */
    internal fun effectiveLang(prompt: String, locale: String): String {
        val low = prompt.lowercase()
        val hasIt = Regex(
            """\b(voglio|controllare|legalit[aà]|settori|tratte|normativa|servizio|inizio|manca|calcola|ore)\b"""
        ).containsMatchIn(low)
        val hasEn = Regex(
            """\b(what|my|legality|sectors?|legs?|report|regulation|check|calculate|duty|want|total|local)\b"""
        ).containsMatchIn(low)
        return when {
            hasEn && !hasIt -> "en"
            hasIt && !hasEn -> "it"
            hasEn -> "en"
            hasIt -> "it"
            else -> if (locale.lowercase().startsWith("it")) "it" else "en"
        }
    }
}
