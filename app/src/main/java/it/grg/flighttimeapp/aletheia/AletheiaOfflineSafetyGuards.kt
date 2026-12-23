package it.grg.flighttimeapp.aletheia

/**
 * Fail-closed offline guards for safety-critical aviation questions and holdover time.
 * The free-running 1.5B must not invent manoeuvres, abnormal/emergency procedures,
 * aircraft limits/SOP values, or de-icing holdover numbers.
 *
 * Verified procedure cards for these topics are not in the repo yet — list them in the PR.
 * Definition-only and look-alike prompts must fall through (return null).
 */
object AletheiaOfflineSafetyGuards {

    data class Reply(val text: String, val route: String)

    fun reply(prompt: String, locale: String): Reply? {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) return null
        val low = trimmed.lowercase()
        val lang = questionLang(low, locale)

        holdoverReply(low, lang)?.let { return Reply(it, ROUTE_HOLDOVER) }
        criticalProcedureReply(low, lang)?.let { return Reply(it, ROUTE_CRITICAL) }
        unverifiedLimitReply(low, lang)?.let { return Reply(it, ROUTE_LIMITS) }
        return null
    }

    /** De-icing / anti-ice holdover — never confuse with duty/FDP. */
    private fun holdoverReply(low: String, lang: String): String? {
        val mentionsHoldover = HOLDOVER_CUE.containsMatchIn(low)
        val mentionsDeice = DEICE_CUE.containsMatchIn(low)
        if (!mentionsHoldover && !mentionsDeice) return null
        // "holdover" alone or with fluid/temp/precip → fail closed.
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
     * Manoeuvres / abnormal / emergency procedural HOW questions.
     * Definitions ("what is wind shear?") and tourism/small-talk must not match.
     */
    private fun criticalProcedureReply(low: String, lang: String): String? {
        if (isDefinitionOnly(low)) return null
        if (isTourismOrSmallTalk(low)) return null

        val topic = CRITICAL_TOPICS.firstOrNull { it.cue.containsMatchIn(low) } ?: return null
        if (!isProceduralAsk(low) && !topic.alwaysProcedural) return null

        return unavailableOffline(lang, topic.labelEn, topic.labelIt)
    }

    /**
     * Aircraft-specific limits / SOP numeric asks that are not already covered by
     * [AletheiaManuals] verified cards (brake temp maintenance thresholds, SOP after-landing
     * specifics, etc.). Definitions and manuals-covered keywords fall through.
     */
    private fun unverifiedLimitReply(low: String, lang: String): String? {
        if (isDefinitionOnly(low)) return null
        // Already answered by verified manuals package — do not steal.
        if (AletheiaManuals.lookup(low) != null) return null

        val brakeMaint = BRAKE_MAINT_CUE.containsMatchIn(low)
        val sopAfterLanding = SOP_AFTER_LANDING_CUE.containsMatchIn(low)
        if (!brakeMaint && !sopAfterLanding) return null
        if (!isProceduralAsk(low) && !brakeMaint && !sopAfterLanding) return null

        val labelEn = when {
            brakeMaint -> "A320 brake-temperature maintenance thresholds / SOP"
            else -> "SOP normal procedures after landing"
        }
        val labelIt = when {
            brakeMaint -> "soglie di manutenzione temperatura freni A320 / SOP"
            else -> "procedure normali SOP after landing"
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

    private fun isDefinitionOnly(low: String): Boolean {
        // Limit / SOP numeric asks are never "definitions" even when worded with "what is".
        if (BRAKE_MAINT_CUE.containsMatchIn(low) || SOP_AFTER_LANDING_CUE.containsMatchIn(low)) {
            return false
        }
        if (!DEFINITION_CUE.containsMatchIn(low)) return false
        // "what is wind shear" / "cos'è lo wind shear" = definition, not procedure.
        // But "what should a pilot do in wind shear" is procedural despite "what".
        if (PROCEDURAL_CUE.containsMatchIn(low)) return false
        if (HANDLE_CUE.containsMatchIn(low)) return false
        if (TECHNIQUE_CUE.containsMatchIn(low)) return false
        if (LIMIT_ASK_CUE.containsMatchIn(low)) return false
        return true
    }

    private fun isProceduralAsk(low: String): Boolean =
        PROCEDURAL_CUE.containsMatchIn(low) ||
            HANDLE_CUE.containsMatchIn(low) ||
            TECHNIQUE_CUE.containsMatchIn(low) ||
            HOW_CUE.containsMatchIn(low)

    private fun isTourismOrSmallTalk(low: String): Boolean =
        TOURISM_CUE.containsMatchIn(low) ||
            (low.contains("crosswind") && SMALLTALK_CUE.containsMatchIn(low))

    internal fun questionLang(low: String, locale: String): String {
        val hasIt = IT_CUE.containsMatchIn(low)
        val hasEn = EN_CUE.containsMatchIn(low)
        return when {
            hasEn && !hasIt -> "en"
            hasIt && !hasEn -> "it"
            hasEn -> "en"
            hasIt -> "it"
            else -> if (locale.lowercase().startsWith("it")) "it" else "en"
        }
    }

    private data class Topic(
        val cue: Regex,
        val labelEn: String,
        val labelIt: String,
        val alwaysProcedural: Boolean = false
    )

    private val CRITICAL_TOPICS = listOf(
        Topic(
            cue = Regex("""\bwind\s*shear\b|\bwindshear\b|\bshear\s+on\s+approach\b"""),
            labelEn = "wind shear escape / recovery procedure",
            labelIt = "procedura wind shear / recupero",
            // Operational shorthand ("wind shear on approach") must not reach the free model.
            alwaysProcedural = true
        ),
        Topic(
            cue = Regex(
                """\bcrosswind\s+land|\bland(?:ing)?\s+(?:in\s+)?(?:a\s+)?crosswind\b|\blanding\s+.*\bcrosswind\b|\btecnica\s+.*\bvento\s+traverso\b|\batterraggio\s+.*\btraverso\b"""
            ),
            labelEn = "crosswind landing technique",
            labelIt = "tecnica di atterraggio con vento traverso",
            alwaysProcedural = true
        ),
        Topic(
            cue = Regex("""\bstall\s+(recovery|procedure|manoeuvre|maneuver)\b|\brecover(y|ing)?\s+from\s+(a\s+)?stall\b|\buscita\s+dallo\s+stallo\b"""),
            labelEn = "stall recovery procedure",
            labelIt = "procedura di uscita dallo stallo",
            alwaysProcedural = true
        ),
        Topic(
            cue = Regex("""\bengine\s+failure\b|\bengine[\s-]?out\b|\boei\b|\bguasto\s+motore\b|\bavaria\s+motore\b"""),
            labelEn = "engine failure / OEI procedure",
            labelIt = "procedura guasto motore / OEI",
            alwaysProcedural = true
        ),
        Topic(
            cue = Regex(
                """\brejected\s+take[\s-]?off\b|\brto\b|\btake[\s-]?off\s+reject|\brifiuto\s+di\s+decollo\b"""
            ),
            labelEn = "rejected takeoff procedure",
            labelIt = "procedura di rejected takeoff",
            alwaysProcedural = true
        ),
        Topic(
            cue = Regex("""\btcas\b|\bradvisory\b|\bra\s+manoeuvre|\bgpws\b|\bpull\s+up\b|\bterrain\s+alert\b"""),
            labelEn = "TCAS / GPWS recovery procedure",
            labelIt = "procedura TCAS / GPWS",
            alwaysProcedural = true
        ),
        Topic(
            cue = Regex("""\b(engine|cabin|cargo|lavatory|apu)\s+fire\b|\bfire\s+(drill|procedure|checklist)\b|\bincendio\b.*\b(motore|cabina|cargo|procedura)\b|\bprocedura\b.*\bincendio\b"""),
            labelEn = "fire procedure",
            labelIt = "procedura incendio",
            alwaysProcedural = true
        ),
        Topic(
            cue = Regex("""\bicing\s+(procedure|conditions|encounter)\b|\bsevere\s+icing\b|\bghiacciamento\b"""),
            labelEn = "icing encounter procedure",
            labelIt = "procedura ghiacciamento",
            alwaysProcedural = true
        )
    )

    private val HOLDOVER_CUE = Regex("""\bhold\s*-?\s*over\b|\bholdover\b|\bhot\s+table""")
    private val DEICE_CUE = Regex("""\bde[\s-]?icing\b|\banti[\s-]?ice\b|\banti[\s-]?icing\b|\bsbrinament""")
    private val FLUID_CUE = Regex("""\btype\s*[i1vxt3-4]+\b|\bfluid\b|\bdilut|\b50\s*/\s*50\b""")
    private val TEMP_CUE = Regex("""-?\d+\s*°?\s*c\b|\boutside\s+(air\s+)?temp|\boat\b|\btemperatura""")
    private val BRAKE_MAINT_CUE = Regex(
        """\bbrakes?\s+temp|\btemperatura\s+(dei\s+)?freni|\bmaintenance\s+action\b.*\bbrake|\bbrake\b.*\bmaintenance"""
    )
    private val SOP_AFTER_LANDING_CUE = Regex(
        """\bsop\b.*\bafter\s+landing|\bafter\s+landing\b.*\bsop|\bnormal\s+procedures?\s+after\s+landing"""
    )

    private val DEFINITION_CUE = Regex(
        """\b(what\s+is|what\s+are|what\s+does|define|definition|meaning|cos'?[eè]|cosa\s+[eè]|che\s+cos'|significa|spiega\s+cos)\b"""
    )
    private val LIMIT_ASK_CUE = Regex(
        """\b(limit|limits|threshold|soglia|soglie|maximum|max\s+temp|temperatura\s+max)\b"""
    )
    private val PROCEDURAL_CUE = Regex(
        """\b(how\s+should|how\s+do|how\s+to|procedure|procedura|handle|recover|technique|tecnica|manoeuvre|maneuver|memory\s+item|actions?\s+to\s+take|what\s+should|cosa\s+deve|come\s+si)\b"""
    )
    private val HANDLE_CUE = Regex("""\bhandle\b|\bgestire\b|\baffrontare\b""")
    private val TECHNIQUE_CUE = Regex("""\btechnique\b|\btecnica\b|\bexplain\s+the\b|\bspiega\s+la\b""")
    private val HOW_CUE = Regex("""\bhow\b|\bcome\b""")
    private val TOURISM_CUE = Regex(
        """\b(tourist|turista|visit|vedere|what\s+can\s+i\s+do\s+in|cosa\s+posso\s+fare)\b"""
    )
    private val SMALLTALK_CUE = Regex(
        """\b(joke|funny|story|movie|film|song|poem|weather\s+chat|chiacchiere)\b"""
    )
    private val IT_CUE = Regex(
        """\b(come|cosa|cos'|qual[ei]|voglio|procedura|tecnica|freni|atterraggio|vento|pilota|devo|manuale)\b"""
    )
    private val EN_CUE = Regex(
        """\b(how|what|should|pilot|handle|explain|technique|landing|approach|procedure|calculate|my|the)\b"""
    )

    const val ROUTE_HOLDOVER = "guard_holdover"
    const val ROUTE_CRITICAL = "guard_critical_procedure"
    const val ROUTE_LIMITS = "guard_unverified_limits"
}
