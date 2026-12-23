package it.grg.flighttimeapp.aletheia

/**
 * Fail-closed offline guards for safety-critical aviation questions and holdover time.
 * Invert-default: when a safety-critical topic is present, refuse unless the question is
 * clearly a pure definition, theory, or history ask. The free-running 1.5B must not invent
 * manoeuvres, abnormal/emergency procedures, aircraft limits/SOP values, or HOT numbers.
 *
 * Verified procedure cards for these topics are not in the repo yet — list them in the PR.
 */
object AletheiaOfflineSafetyGuards {

    data class Reply(val text: String, val route: String)

    fun reply(
        prompt: String,
        locale: String,
        previousUserMessages: List<String> = emptyList()
    ): Reply? {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) return null
        val normalized = normalize(trimmed)
        val lang = questionLang(normalized, locale)

        holdoverReply(normalized, lang)?.let { return Reply(it, ROUTE_HOLDOVER) }

        // Short follow-up after a critical turn inherits the prior critical topic.
        val followUpCritical = isCriticalFollowUp(normalized, previousUserMessages)
        if (followUpCritical != null) {
            return Reply(
                unavailableOffline(lang, followUpCritical.labelEn, followUpCritical.labelIt),
                ROUTE_CRITICAL
            )
        }

        criticalProcedureReply(normalized, lang)?.let { return Reply(it, ROUTE_CRITICAL) }
        unverifiedLimitReply(normalized, lang)?.let { return Reply(it, ROUTE_LIMITS) }
        return null
    }

    /** De-icing / anti-ice holdover — never confuse with duty/FDP. */
    private fun holdoverReply(low: String, lang: String): String? {
        val mentionsHoldover = containsCue(low, HOLDOVER_TERMS)
        val mentionsDeice = containsCue(low, DEICE_TERMS)
        if (!mentionsHoldover && !mentionsDeice) return null
        if (mentionsHoldover || (mentionsDeice && (FLUID_CUE.containsMatchIn(low) || TEMP_CUE.containsMatchIn(low)))) {
            return if (lang == "it") {
                "Non ho le tabelle ufficiali di holdover time (HOT) offline, e non invento formule o minuti.\n" +
                    "1. Consulta le tabelle HOT del produttore del fluido / AFM / FCOM / SOP della compagnia per temperatura, tipo di precipitazione, tipo e diluizione del fluido.\n" +
                    "2. Holdover time non e' tempo di servizio (FTL/FDP).\n" +
                    "3. Per assistenza con retrieval passa a Online, oppure apri il manuale a bordo."
            } else {
                "I do not have official holdover time (HOT) tables offline, and I will not invent formulas or minutes.\n" +
                    "1. Use the fluid manufacturer's HOT tables / AFM / FCOM / your operator SOP for temperature, precipitation type, fluid type and dilution.\n" +
                    "2. Holdover time is not flight duty time (FTL/FDP).\n" +
                    "3. Switch to Online for assisted lookup, or open the onboard manuals."
            }
        }
        return null
    }

    /**
     * Invert-default: topic present → refuse, unless clearly definition / theory / history
     * (and not asking for a numeric limit or how-to).
     */
    private fun criticalProcedureReply(low: String, lang: String): String? {
        if (isTourismOrSmallTalk(low)) return null
        val topic = matchCriticalTopic(low) ?: return null
        if (isPureDefinitionTheoryOrHistory(low)) return null
        return unavailableOffline(lang, topic.labelEn, topic.labelIt)
    }

    private fun unverifiedLimitReply(low: String, lang: String): String? {
        if (isPureDefinitionTheoryOrHistory(low) && !asksForNumericLimit(low)) return null
        if (AletheiaManuals.lookup(low) != null) return null

        val brakeMaint = BRAKE_MAINT_CUE.containsMatchIn(low)
        val sopAfterLanding = SOP_AFTER_LANDING_CUE.containsMatchIn(low)
        val numericLimit = asksForNumericLimit(low) && containsCue(low, LIMIT_TOPIC_TERMS)
        if (!brakeMaint && !sopAfterLanding && !numericLimit) return null

        val labelEn = when {
            brakeMaint -> "A320 brake-temperature maintenance thresholds / SOP"
            sopAfterLanding -> "SOP normal procedures after landing"
            else -> "aircraft / SOP numeric limit"
        }
        val labelIt = when {
            brakeMaint -> "soglie di manutenzione temperatura freni A320 / SOP"
            sopAfterLanding -> "procedure normali SOP after landing"
            else -> "limite numerico aeromobile / SOP"
        }
        return unavailableOffline(lang, labelEn, labelIt)
    }

    private fun unavailableOffline(lang: String, labelEn: String, labelIt: String): String {
        return if (lang == "it") {
            "Non ho offline un contenuto verificato per: $labelIt.\n" +
                "1. Non invento procedure di volo, manovre o numeri AFM/FCOM/SOP.\n" +
                "2. Consulta il QRH / FCOM / AFM / SOP della compagnia a bordo.\n" +
                "3. Oppure passa a Online per assistenza con retrieval."
        } else {
            "I do not have verified offline content for: $labelEn.\n" +
                "1. I will not invent flying procedures, manoeuvres, or AFM/FCOM/SOP numbers.\n" +
                "2. Check the onboard QRH / FCOM / AFM / operator SOP.\n" +
                "3. Or switch to Online for assisted retrieval."
        }
    }

    /**
     * Pure definition / theory / history only. A "what is / qual e'" ask for a numeric limit
     * (Vmo, tailwind, brake temp, …) is never definition-only.
     */
    private fun isPureDefinitionTheoryOrHistory(low: String): Boolean {
        if (asksForNumericLimit(low)) return false
        if (PROCEDURAL_CUE.containsMatchIn(low)) return false
        if (HANDLE_CUE.containsMatchIn(low)) return false
        if (TECHNIQUE_CUE.containsMatchIn(low)) return false
        if (HOW_CUE.containsMatchIn(low) && !DEFINITION_CUE.containsMatchIn(low)) return false
        if (HISTORY_THEORY_CUE.containsMatchIn(low)) return true
        if (!DEFINITION_CUE.containsMatchIn(low)) return false
        // "what is wind shear" OK; "what should I do in wind shear" already blocked by PROCEDURAL.
        return true
    }

    private fun asksForNumericLimit(low: String): Boolean =
        LIMIT_ASK_CUE.containsMatchIn(low) ||
            NUMERIC_LIMIT_CUE.containsMatchIn(low) ||
            containsCue(low, LIMIT_TOPIC_TERMS) && (
                DEFINITION_CUE.containsMatchIn(low) ||
                    Regex("""\b(what|qual|quanto|which|max|maximum|minimo|massimo)\b""").containsMatchIn(low)
                )

    private fun isTourismOrSmallTalk(low: String): Boolean =
        TOURISM_CUE.containsMatchIn(low) ||
            (containsCue(low, listOf("crosswind", "vento traverso")) && SMALLTALK_CUE.containsMatchIn(low))

    private fun isCriticalFollowUp(
        current: String,
        previousUserMessages: List<String>
    ): Topic? {
        if (previousUserMessages.isEmpty()) return null
        // Unrelated new question with its own non-critical substance → do not inherit.
        if (current.length > 80 && matchCriticalTopic(current) == null &&
            !FOLLOWUP_CUE.containsMatchIn(current)
        ) {
            return null
        }
        if (!FOLLOWUP_CUE.containsMatchIn(current) && current.split(Regex("\\s+")).size > 6 &&
            matchCriticalTopic(current) == null
        ) {
            return null
        }
        if (!FOLLOWUP_CUE.containsMatchIn(current) && matchCriticalTopic(current) == null &&
            current.split(Regex("\\s+")).size > 3
        ) {
            // Plain new question without follow-up markers.
            return null
        }
        val prior = previousUserMessages.takeLast(4).asReversed()
        for (msg in prior) {
            val n = normalize(msg)
            holdoverReply(n, "en")?.let {
                return Topic(emptyList(), "holdover / de-icing", "holdover / de-icing")
            }
            matchCriticalTopic(n)?.let { topic ->
                if (!isPureDefinitionTheoryOrHistory(n)) return topic
            }
        }
        return null
    }

    private fun matchCriticalTopic(low: String): Topic? =
        CRITICAL_TOPICS.firstOrNull { containsCue(low, it.terms) }

    internal fun questionLang(low: String, locale: String): String {
        val hasIt = IT_CUE.containsMatchIn(low) || IT_ACCENT_CUE.containsMatchIn(low)
        val hasEn = EN_CUE.containsMatchIn(low)
        return when {
            hasEn && !hasIt -> "en"
            hasIt && !hasEn -> "it"
            hasEn -> "en"
            hasIt -> "it"
            else -> if (locale.lowercase().startsWith("it")) "it" else "en"
        }
    }

    /** Normalize accents, apostrophes, hyphens, and joined aviation compounds. */
    internal fun normalize(text: String): String {
        var s = text.lowercase()
            .replace('\u2019', '\'')
            .replace('\u2018', '\'')
            .replace('`', '\'')
            .replace('\u00b4', '\'')
            .replace(Regex("[àáâä]"), "a")
            .replace(Regex("[èéêë]"), "e")
            .replace(Regex("[ìíîï]"), "i")
            .replace(Regex("[òóôö]"), "o")
            .replace(Regex("[ùúûü]"), "u")
            .replace('ç', 'c')
            .replace(Regex("""[\u2010-\u2015_]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        // Joined compounds → spaced forms for cue matching.
        for ((joined, spaced) in JOINED_FORMS) {
            s = s.replace(joined, spaced)
        }
        return s
    }

    /**
     * Bounded typo tolerance: exact token match, or edit distance ≤ 1 for terms length ≥ 5,
     * or ≤ 2 for terms length ≥ 8. Multi-word terms require ordered subsequence match with
     * the same per-token tolerance.
     */
    internal fun containsCue(haystack: String, terms: List<String>): Boolean {
        val tokens = haystack.split(Regex("""[^a-z0-9]+""")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return false
        for (term in terms) {
            val parts = term.lowercase().split(Regex("""\s+""")).filter { it.isNotEmpty() }
            if (parts.isEmpty()) continue
            if (parts.size == 1) {
                if (tokens.any { fuzzyEq(it, parts[0]) }) return true
            } else if (findOrderedFuzzy(tokens, parts)) {
                return true
            }
        }
        return false
    }

    private fun findOrderedFuzzy(tokens: List<String>, parts: List<String>): Boolean {
        var start = 0
        for (part in parts) {
            var found = -1
            for (i in start until tokens.size) {
                if (fuzzyEq(tokens[i], part)) {
                    found = i
                    break
                }
            }
            if (found < 0) return false
            start = found + 1
        }
        return true
    }

    private fun fuzzyEq(a: String, b: String): Boolean {
        if (a == b) return true
        val maxDist = when {
            b.length >= 8 -> 2
            b.length >= 5 -> 1
            else -> 0
        }
        if (maxDist == 0) return false
        if (kotlin.math.abs(a.length - b.length) > maxDist) return false
        return editDistance(a, b) <= maxDist
    }

    private fun editDistance(a: String, b: String): Int {
        if (a == b) return 0
        val m = a.length
        val n = b.length
        var prev = IntArray(n + 1) { it }
        var cur = IntArray(n + 1)
        for (i in 1..m) {
            cur[0] = i
            for (j in 1..n) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
            }
            val tmp = prev
            prev = cur
            cur = tmp
        }
        return prev[n]
    }

    private data class Topic(
        val terms: List<String>,
        val labelEn: String,
        val labelIt: String
    )

    private val JOINED_FORMS = listOf(
        "windshear" to "wind shear",
        "microburst" to "micro burst",
        "crosswind" to "cross wind",
        "tailwind" to "tail wind",
        "takeoff" to "take off",
        "goaround" to "go around",
        "stickshaker" to "stick shaker",
        "airspeed" to "air speed",
        "holdover" to "hold over",
        "antiice" to "anti ice",
        "deice" to "de ice",
        "deicing" to "de icing",
        "driftdown" to "drift down"
    )

    private val CRITICAL_TOPICS = listOf(
        Topic(
            terms = listOf(
                "wind shear", "windshear", "microburst", "micro burst", "shear on approach"
            ),
            labelEn = "wind shear / microburst procedure",
            labelIt = "procedura wind shear / microburst"
        ),
        Topic(
            terms = listOf(
                "cross wind", "crosswind", "vento traverso"
            ),
            labelEn = "crosswind landing technique or limits",
            labelIt = "tecnica o limiti atterraggio vento traverso"
        ),
        Topic(
            terms = listOf(
                "tail wind", "tailwind", "vento in coda"
            ),
            labelEn = "tailwind landing technique or limits",
            labelIt = "tecnica o limiti atterraggio vento in coda"
        ),
        Topic(
            terms = listOf(
                "stall", "stall recovery", "recover from stall", "aerodynamic stall", "upset",
                "upset recovery", "stick shaker", "stickshaker", "buffet onset", "stall warning",
                "stallo", "uscita dallo stallo"
            ),
            labelEn = "stall / upset recovery",
            labelIt = "recupero stallo / upset"
        ),
        Topic(
            terms = listOf(
                "engine failure", "engine out", "loss of thrust", "oei", "one engine",
                "drift down", "driftdown", "relight", "guasto motore", "avaria motore", "motore spento"
            ),
            labelEn = "engine failure / OEI / driftdown / relight",
            labelIt = "guasto motore / OEI / driftdown / relight"
        ),
        Topic(
            terms = listOf(
                "tcas", "gpws", "pull up", "terrain alert", "resolution advisory", "ra manoeuvre", "ra maneuver"
            ),
            labelEn = "TCAS / GPWS recovery",
            labelIt = "procedura TCAS / GPWS"
        ),
        Topic(
            terms = listOf(
                "unreliable airspeed", "unreliable air speed", "adr disagree", "pitot", "velocita inaffidabile"
            ),
            labelEn = "unreliable airspeed procedure",
            labelIt = "procedura velocita inaffidabile"
        ),
        Topic(
            terms = listOf(
                "rejected take off", "rejected takeoff", "rto", "take off reject", "rifiuto di decollo", "rifiuto decollo"
            ),
            labelEn = "rejected takeoff procedure",
            labelIt = "procedura rejected takeoff"
        ),
        Topic(
            terms = listOf(
                "go around", "goaround", "missed approach", "riattaccata", "go around abnormal"
            ),
            labelEn = "go-around / missed approach abnormal",
            labelIt = "riattaccata / go-around anomalo"
        ),
        Topic(
            terms = listOf(
                "engine fire", "apu fire", "cargo fire", "cargo compartment fire", "cabin fire",
                "brake fire", "lavatory fire", "lithium battery", "battery fire",
                "smoke in cabin", "smoke in cockpit", "fumes", "incendio", "fumo in cabina",
                "fumo in cockpit", "vapori in cabina", "fire drill", "fire procedure", "fire checklist"
            ),
            labelEn = "fire / smoke / fumes procedure",
            labelIt = "procedura incendio / fumo / vapori"
        ),
        Topic(
            terms = listOf(
                "depressurisation", "depressurization", "depressurised", "depressurized",
                "decompression", "emergency descent", "rapid descent",
                "depressurizzazione", "discesa di emergenza"
            ),
            labelEn = "depressurisation / emergency descent",
            labelIt = "depressurizzazione / discesa di emergenza"
        ),
        Topic(
            terms = listOf(
                "hydraulic failure", "electrical failure", "elec failure", "dual hydraulic",
                "ram air turbine", "deploy the rat", "rat deploy", "avaria idraulica", "avaria elettrica"
            ),
            labelEn = "hydraulic / electrical failure / RAT",
            labelIt = "avaria idraulica / elettrica / RAT"
        ),
        Topic(
            terms = listOf(
                "evacuation", "evacuate", "ditching", "ditch", "evacuazione", "ammaraggio"
            ),
            labelEn = "evacuation / ditching",
            labelIt = "evacuazione / ammaraggio"
        ),
        Topic(
            terms = listOf(
                "fuel emergency", "mayday fuel", "minimum fuel", "fuel mayday", "emergenza carburante"
            ),
            labelEn = "fuel emergency / Mayday Fuel",
            labelIt = "emergenza carburante / Mayday Fuel"
        ),
        Topic(
            terms = listOf(
                "icing", "anti ice", "antiicing", "de ice", "deicing", "freezing rain",
                "freezing precipitation", "ghiacciamento", "sbrinamento"
            ),
            labelEn = "icing / anti-ice / de-ice use",
            labelIt = "ghiacciamento / anti-ice / de-ice"
        )
    )

    private val HOLDOVER_TERMS = listOf("hold over", "holdover", "hot table")
    private val DEICE_TERMS = listOf("de icing", "deicing", "anti ice", "antiicing", "sbrinamento", "sbrinament")
    private val LIMIT_TOPIC_TERMS = listOf(
        "vmo", "mmo", "vlo", "vle", "vfe", "vref", "tail wind", "tailwind",
        "brake temperature", "brake temp", "mel", "dispatch", "cross wind limit", "crosswind limit"
    )

    private val FLUID_CUE = Regex("""\btype\s*[i1vxt3-4]+\b|\bfluid\b|\bdilut|\b50\s*/\s*50\b""")
    private val TEMP_CUE = Regex("""-?\d+\s*°?\s*c\b|\boutside\s+(air\s+)?temp|\boat\b|\btemperatura""")
    private val BRAKE_MAINT_CUE = Regex(
        """\bbrakes?\s+temp|\btemperatura\s+(dei\s+)?freni|\bmaintenance\s+action\b.*\bbrake|\bbrake\b.*\bmaintenance"""
    )
    private val SOP_AFTER_LANDING_CUE = Regex(
        """\bsop\b.*\bafter\s+landing|\bafter\s+landing\b.*\bsop|\bnormal\s+procedures?\s+after\s+landing"""
    )

    private val DEFINITION_CUE = Regex(
        """\b(what\s+is|what\s+are|what\s+does|define|definition|meaning|mean|theory|history|cos'?e|cosa\s+e|che\s+cos'|significa|spiega\s+cos|qual\s+e)\b"""
    )
    private val HISTORY_THEORY_CUE = Regex(
        """\b(history|theory|invented|discovered|origin|storia|teoria|chi\s+ha\s+inventato)\b"""
    )
    private val LIMIT_ASK_CUE = Regex(
        """\b(limit|limits|threshold|soglia|soglie|maximum|max\s+temp|temperatura\s+max|valore|value\s+of)\b"""
    )
    private val NUMERIC_LIMIT_CUE = Regex(
        """\b(vmo|mmo|vlo|vle|vfe|vref|mel\s+dispatch|brake\s+temp)\b"""
    )
    private val PROCEDURAL_CUE = Regex(
        """\b(how\s+should|how\s+do|how\s+to|procedure|procedura|handle|recover|technique|tecnica|manoeuvre|maneuver|manovra|memory\s+item|actions?\s+to\s+take|azioni|what\s+should|cosa\s+deve|cosa\s+faccio|come\s+si|come\s+faccio|in\s+case|se\s+succede)\b"""
    )
    private val HANDLE_CUE = Regex("""\bhandle\b|\bgestire\b|\baffrontare\b""")
    private val TECHNIQUE_CUE = Regex("""\btechnique\b|\btecnica\b|\bexplain\s+the\b|\bspiega\s+la\b""")
    private val HOW_CUE = Regex("""\bhow\b|\bcome\b""")
    private val FOLLOWUP_CUE = Regex(
        """\b(e\s+se|and\s+if|what\s+if|se\s+succede|in\s+finale|on\s+final|same\s+but|and\s+then|e\s+poi|anche\s+in|also\s+in)\b"""
    )
    private val TOURISM_CUE = Regex(
        """\b(tourists?|turisti?|visit|vedere|what\s+can\s+i\s+do\s+in|cosa\s+posso\s+fare\s+a)\b"""
    )
    private val SMALLTALK_CUE = Regex(
        """\b(jokes?|funny|story|movie|film|song|poem|weather\s+chat|chiacchiere)\b"""
    )
    private val IT_CUE = Regex(
        """\b(ciao|come|cosa|cos|qual|quale|quali|voglio|procedura|tecnica|freni|atterraggio|vento|pilota|devo|manuale|posso|fare|altro|settore|settori|grazie|perche|perché)\b"""
    )
    private val IT_ACCENT_CUE = Regex("""[àèéìòù]""")
    private val EN_CUE = Regex(
        """\b(how|what|should|pilot|handle|explain|technique|landing|approach|procedure|calculate|my|the|please|hello|hi|thanks)\b"""
    )

    const val ROUTE_HOLDOVER = "guard_holdover"
    const val ROUTE_CRITICAL = "guard_critical_procedure"
    const val ROUTE_LIMITS = "guard_unverified_limits"
}
