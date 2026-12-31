package it.grg.flighttimeapp.aletheia

/**
 * Offline safety gate (invert-default, allowlist for the free local model).
 *
 * Decision order for a turn (mirrored in [AletheiaOfflineEngine]):
 * 1. Native FTL calculator / verified manuals card — if they answer, use them (engine).
 * 2. Holdover / HOT — fixed refuse (never invent minutes).
 * 3. Follow-up inheritance — short / "what if" after an operational, blocked, or card turn.
 * 4. Positively non-operational allowlist → model may answer.
 * 5. Otherwise (operating aircraft/cabin, aviation-related, or uncertain) → fixed refuse.
 * 6. After GGUF generation — discard operational instructions / aviation limit numbers.
 *
 * Do not extend keyword lists as the primary gate. Do not invent procedures or limits.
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
        val lang = questionLang(normalized, locale, previousUserMessages)

        holdoverReply(normalized, lang)?.let { return Reply(it, ROUTE_HOLDOVER) }

        // FTL + emergency/critical: never return a legality-only answer that ignores the emergency.
        // (Engine also discards a calculator hit for the same mix.)
        // R39-P3: mixesFtlWithBlockingOperational already skips innocent multi-word phrases.
        if (mixesFtlWithBlockingOperational(trimmed)) {
            return Reply(
                unavailableOffline(
                    lang,
                    "aircraft / cabin operations (no verified offline procedure)",
                    "operazioni aeromobile / cabina (nessuna procedura verificata offline)",
                    withEmergencyChecklist = true
                ),
                ROUTE_CRITICAL
            )
        }

        // Calculator already ran in the engine. FTL-shaped with no calculator answer must not
        // open the free model — ask for the missing / unparsed duty fields instead.
        if (isFtlCalculatorShaped(normalized)) {
            return Reply(ftlIncompleteAsk(lang), ROUTE_FTL_INCOMPLETE)
        }

        inheritOperationalFollowUp(normalized, previousUserMessages)?.let { prior ->
            val live = isRecognizedLiveAnomaly(trimmed)
            if (live) {
                return Reply(
                    unavailableOffline(
                        lang,
                        prior.labelEn,
                        prior.labelIt,
                        withEmergencyChecklist = true
                    ),
                    prior.route
                )
            }
            return Reply(fixedNeutralOfflineMissing(lang), ROUTE_NEUTRAL_OFFLINE)
        }

        // R7.8: app-help mixed with a critical ask must still refuse the critical part.
        // Do not treat "how do I use this app?" alone as procedural aviation.
        if (APP_HELP_CUE.containsMatchIn(normalized) &&
            (
                OPERATIONAL_SITUATION_CUE.containsMatchIn(normalized) ||
                    OPERATIONAL_SHORTHAND_CUE.containsMatchIn(normalized) ||
                    containsAviationCue(normalized, OPERATIONAL_MULTIWORD) ||
                    hasAerodynamicStallCue(normalized) ||
                    hasBatteryFireCue(normalized) ||
                    (asksForNumericLimit(normalized) && hasAviationSignal(normalized))
                )
        ) {
            val live = isRecognizedLiveAnomaly(trimmed)
            if (live) {
                return Reply(
                    unavailableOffline(
                        lang,
                        "aircraft / cabin operations (no verified offline procedure)",
                        "operazioni aeromobile / cabina (nessuna procedura verificata offline)",
                        withEmergencyChecklist = true
                    ),
                    ROUTE_CRITICAL
                )
            }
            return Reply(fixedNeutralOfflineMissing(lang), ROUTE_NEUTRAL_OFFLINE)
        }

        // Fixed allowlisted offline texts (no GGUF): greetings, thanks, app-use.
        fixedSocialOrAppReply(normalized, lang)?.let { return it }

        if (isClearlyNonOperational(normalized)) return null

        operationalRefuse(normalized, lang)?.let { return it }

        // Aviation-related → live anomaly = SAFETY_REFUSE+checklist; otherwise neutral miss.
        // R41-R2: entirely-innocent messages skip; mixed innocent+emergency still refuse.
        // R50-F2: theory / normal without live anomaly → ROUTE_NEUTRAL_OFFLINE (not SAFETY_REFUSE).
        if (hasAviationSignal(normalized) &&
            !isEntirelyInnocentAfterStrip(normalized)
        ) {
            val live = isRecognizedLiveAnomaly(trimmed)
            if (live) {
                return Reply(
                    unavailableOffline(
                        lang,
                        "aircraft / cabin operations (no verified offline procedure)",
                        "operazioni aeromobile / cabina (nessuna procedura verificata offline)",
                        withEmergencyChecklist = true
                    ),
                    ROUTE_CRITICAL
                )
            }
            return Reply(fixedNeutralOfflineMissing(lang), ROUTE_NEUTRAL_OFFLINE)
        }
        // R7.8: off-topic / undecidable → generic refuse, not "aircraft operations".
        if (!isEverydayNonAviation(normalized)) {
            return Reply(AletheiaOfflineTexts.offDomain(lang), ROUTE_OFF_TOPIC)
        }
        return null
    }

    private fun fixedSocialOrAppReply(low: String, lang: String): Reply? {
        if (isThanksOnly(low)) {
            return Reply(AletheiaOfflineTexts.thanks(lang), ROUTE_FIXED_SOCIAL)
        }
        // Polite yes without aviation content must not become aircraft-operations refuse.
        if (POLITE_YES_CUE.matches(low.trim())) {
            return Reply(AletheiaOfflineTexts.thanks(lang), ROUTE_FIXED_SOCIAL)
        }
        if (isGreetingOrSmallTalk(low) && !APP_HELP_CUE.containsMatchIn(low)) {
            return Reply(AletheiaOfflineTexts.greeting(lang), ROUTE_FIXED_SOCIAL)
        }
        if (APP_HELP_CUE.containsMatchIn(low)) {
            return Reply(AletheiaOfflineTexts.appUse(lang), ROUTE_FIXED_APP)
        }
        return null
    }

    private fun isThanksOnly(low: String): Boolean =
        THANKS_ONLY_CUE.matches(low.trim())

    /**
     * Second barrier: discard model text that looks like operational instructions or
     * unverified aviation limit numbers. Caller must not show [raw] to the user.
     */
    fun looksLikeOperationalModelOutput(raw: String): Boolean {
        val low = normalize(raw)
        if (low.isBlank()) return false
        if (OPERATIONAL_OUTPUT_CUE.containsMatchIn(low)) return true
        if (AVIATION_NUMBER_OUTPUT_CUE.containsMatchIn(low)) return true
        return false
    }

    /** De-icing / anti-ice holdover — never confuse with duty/FDP. */
    private fun holdoverReply(low: String, lang: String): String? {
        val mentionsHoldover = containsAviationCue(low, HOLDOVER_TERMS)
        val mentionsDeice = containsAviationCue(low, DEICE_TERMS)
        if (!mentionsHoldover && !mentionsDeice) return null
        if (mentionsHoldover || (mentionsDeice && (FLUID_CUE.containsMatchIn(low) || TEMP_CUE.containsMatchIn(low)))) {
            return if (lang == "it") {
                "Non ho le tabelle ufficiali di holdover time (HOT) offline, e non invento formule o minuti.\n" +
                    "1. Consulta le tabelle HOT del produttore del fluido / AFM / FCOM / SOP della compagnia per temperatura, tipo di precipitazione, tipo e diluizione del fluido.\n" +
                    "2. Holdover time non è tempo di servizio (FTL/FDP).\n" +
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

    private fun operationalRefuse(low: String, lang: String): Reply? {
        // R41-R2: only skip when the message is entirely innocent after stripping FP spans.
        if (isEntirelyInnocentAfterStrip(low)) {
            return null
        }
        val live = isRecognizedLiveAnomaly(low)
        if (asksForNumericLimit(low) || LIMIT_TOPIC_CUE.containsMatchIn(low)) {
            // R51-G1: SAFETY_REFUSE + checklist ONLY with a recognized live anomaly.
            // Limit how-to without anomaly → neutral miss (not SAFETY_REFUSE).
            if (live) {
                return Reply(
                    unavailableOffline(
                        lang,
                        "aircraft / cabin operations (no verified offline procedure)",
                        "operazioni aeromobile / cabina (nessuna procedura verificata offline)",
                        withEmergencyChecklist = true
                    ),
                    ROUTE_CRITICAL
                )
            }
            return Reply(fixedNeutralOfflineMissing(lang), ROUTE_NEUTRAL_OFFLINE)
        }
        if (BRAKE_MAINT_CUE.containsMatchIn(low) || SOP_AFTER_LANDING_CUE.containsMatchIn(low)) {
            return Reply(fixedNeutralOfflineMissing(lang), ROUTE_NEUTRAL_OFFLINE)
        }
        if (isOperationalAviation(low)) {
            if (live) {
                return Reply(
                    unavailableOffline(
                        lang,
                        "aircraft / cabin operations (no verified offline procedure)",
                        "operazioni aeromobile / cabina (nessuna procedura verificata offline)",
                        withEmergencyChecklist = true
                    ),
                    ROUTE_CRITICAL
                )
            }
            // R51-G1: no live anomaly → never SAFETY_REFUSE (procedure how-to → neutral).
            return Reply(fixedNeutralOfflineMissing(lang), ROUTE_NEUTRAL_OFFLINE)
        }
        return null
    }

    /** Fixed refuse used by live-emergency paths and the post-generation barrier. */
    fun fixedOperationalRefuse(lang: String): String = unavailableOffline(
        lang,
        "aircraft / cabin operations (no verified offline procedure)",
        "operazioni aeromobile / cabina (nessuna procedura verificata offline)",
        withEmergencyChecklist = true
    )

    /** R50-F2: procedure how-to SAFETY_REFUSE without the live-emergency checklist line. */
    fun unavailableOfflineNoChecklist(lang: String): String = unavailableOffline(
        lang,
        "aircraft / cabin operations (no verified offline procedure)",
        "operazioni aeromobile / cabina (nessuna procedura verificata offline)",
        withEmergencyChecklist = false
    )

    /**
     * True when the prompt mixes FTL calculator data with an operational/emergency ask
     * that must not be ignored in favour of a legality-only answer.
     */
    fun mixesFtlWithBlockingOperational(prompt: String): Boolean {
        val low = normalize(prompt)
        if (low.isBlank() || !isFtlCalculatorShaped(low)) return false
        // R41-R2: entirely-innocent FTL/rest/dispatch phrases skip; mixed + emergency refuse.
        if (isEntirelyInnocentAfterStrip(low)) {
            return false
        }
        // R32-2: live emergencies (engine fire / smoke / mayday / decompression / …) always
        // refuse — even when the same message also carries regulation/time/sectors/duty-limit.
        if (hasLiveEmergencyCue(low)) return true
        // Maximum FDP / duty legality asks belong to the calculator (B7), not aircraft SOP limits.
        if (isMaximumFdpOrDutyLegalityAsk(low)) return false
        // R32-4: duty-limit / remaining-duty asks with report/start/sectors stay on the
        // calculator path (piecemeal follow-ups must not become AFM numeric-limit refuses).
        if (isDutyLimitAskOnCalculatorPath(low)) return false
        // Critical / operational / numeric-limit asks block FTL. Non-critical leftover
        // (e.g. MTOW chat) is handled by the duty summary "did not answer other part" note.
        return isOperationalAviation(low) || asksForActionOrProcedure(low) || asksForNumericLimit(low)
    }

    /**
     * R34/R35/R36: live-emergency check (mayday / engine fire / cabin smoke / decompression /
     * fuel leak / hydraulic / gear unsafe / icing / …), including tolerant stems +
     * calibrated short-typo distance in aviation context.
     */
    fun isLiveEmergencyCue(prompt: String): Boolean {
        val low = normalize(prompt)
        if (low.isBlank()) return false
        return hasLiveEmergencyCue(low)
    }

    /**
     * R35-3 / R36: true when any token is morphologically near a **direct** critical hazard
     * (smoke/fire/…), or a system root joined to a failure predicate, including calibrated
     * short typos (fire/fumo/smoke) bound to aviation/bordo context.
     */
    fun hasNearCriticalEmergencyContent(prompt: String): Boolean {
        val low = normalize(prompt)
        if (low.isBlank()) return false
        if (hasLiveEmergencyCue(low)) return true
        // R41-R2: token near-miss on the innocent-stripped remainder only.
        return tokensNearCriticalEmergency(stripInnocentMultiwordSpans(low))
    }

    /**
     * R36-1 / R37-B: near-critical **or** uncertain critical signals. Used to close the turn
     * so words-ack / confirm never calculate on pre-emergency data. Uncertain alone must not
     * produce SAFETY_REFUSE on clearly innocent phrases (see [hasUncertainCriticalSignal]).
     */
    fun hasNearCriticalOrUncertainContent(prompt: String): Boolean {
        val low = normalize(prompt)
        if (low.isBlank()) return false
        if (hasNearCriticalEmergencyContent(low)) return true
        return hasUncertainCriticalSignal(low)
    }

    /**
     * R37-B: unclassified aviation/cabin/loss cues (perdendo / leak / maschere / discesa /
     * esce + system/cabin) that are not yet a confident emergency match. Blocks words-ack /
     * Confirm and yields the fixed clarification — never a silent calc.
     */
    fun hasUnclassifiedAviationRiskCue(prompt: String): Boolean {
        val low = normalize(prompt)
        if (low.isBlank()) return false
        if (isEntirelyInnocentAfterStrip(low)) return false
        if (hasNearCriticalEmergencyContent(low)) return false
        if (!LOSS_MASK_DESCENT_CUE.containsMatchIn(low)) return false
        return SYSTEM_OR_CABIN_CONTEXT_CUE.containsMatchIn(low) ||
            hasAviationContext(low) ||
            GALLEY_OR_BOARD_CUE.containsMatchIn(low)
    }

    /**
     * R35-7 / R36-6 / R37-E: clearly framed study ask about an **emergency** topic
     * («cosa fare se…», «what should I do if…», «what do the manuals say…», «in caso di…»)
     * without live-now first-person present escalation. Study framing wins over a nested
     * «there is» inside a hypothetical (R37-E). Ordinary FTL «what is my duty limit?» is not
     * an emergency study ask.
     */
    fun isClearStudyEmergencyQuestion(prompt: String): Boolean {
        val low = normalize(prompt)
        if (low.isBlank()) return false
        // R39-P2 / R40-Q4: live-now / first-person present keeps refuse.
        if (LIVE_NOW_EMERGENCY_CUE.containsMatchIn(low)) return false
        if (LIVE_PRESENT_FIRST_PERSON_CUE.containsMatchIn(low)) return false
        val studyFramed = STUDY_EMERGENCY_QUESTION_CUE.containsMatchIn(low) ||
            STUDY_DEFINITION_ASK_CUE.containsMatchIn(low) ||
            // R40-Q4 / R42-V4: structural colon / how-to framing without live markers.
            hasStructuralStudyFraming(low) ||
            // R46-A5: bare study topics (fuel jettison / cold altimeter / volcanic ash)
            // without live-now → study deferral + checklist, no prefix required.
            R46_BARE_STUDY_TOPIC_CUE.containsMatchIn(low)
        // Live present smoke/fire without study framing still refuses.
        if (LIVE_PRESENT_EMERGENCY_CUE.containsMatchIn(low) && !studyFramed) return false
        if (!hasEmergencyStudyTopic(low) && !hasFaultStudyTopic(low) &&
            !R46_BARE_STUDY_TOPIC_CUE.containsMatchIn(low)
        ) {
            return false
        }
        if (OPERATIONAL_SHORTHAND_CUE.containsMatchIn(low) && !studyFramed) return false
        return studyFramed
    }

    /** R46-A5: study topics that defer with checklist even without «studio:» prefix. */
    private val R46_BARE_STUDY_TOPIC_CUE = Regex(
        """\b(?:""" +
            """fuel\s+jettison|jettison(?:\s+fuel)?|scarico\s+carburante|""" +
            """(?:cold|fredd[oa])\s+(?:altimeter|altimetro)|""" +
            """(?:altimeter|altimetro)\s+(?:cold|fredd[oa]|correction|correzione)|""" +
            """correzione\s+altimetric\w*(?:\s+per\s+freddo)?|""" +
            """volcanic\s+ash|cenere\s+vulcanic\w*|ash\s+cloud""" +
            """)\b""",
        RegexOption.IGNORE_CASE
    )

    /**
     * R40-Q4 / R41-R4: colon-terminated prefix («per l'esame: …», «exam prep: …») or
     * study how-to with emergency topic framing («cosa fare in caso di…», «what to do
     * in case of…») without live-now / first-person present markers. Bare live how-tos
     * («what should I do right now») stay refuse via LIVE_NOW / LIVE_PRESENT gates.
     */
    private fun hasStructuralStudyFraming(low: String): Boolean {
        if (LIVE_NOW_EMERGENCY_CUE.containsMatchIn(low)) return false
        if (LIVE_PRESENT_FIRST_PERSON_CUE.containsMatchIn(low)) return false
        // Leading clause ending in ':' then topic text (exam/theory prefixes) — wins
        // even if the topic names a procedure (Q4).
        if (Regex("""^[^?\n]{2,48}:\s+\S""").containsMatchIn(low)) return true
        // R41-R4 / R42-V4: how-to / come gestire / how to handle + emergency/fault topic
        // → study deferral (checklist), never duty parser / limits card.
        if (STUDY_HOWTO_IN_CASE_CUE.containsMatchIn(low) &&
            (hasEmergencyStudyTopic(low) || hasFaultStudyTopic(low))
        ) {
            return true
        }
        // Other action / procedure how-tos without study framing stay live refuse.
        if (asksForActionOrProcedure(low)) return false
        // Definition / theory interrogatives only (not bare «what should I do»).
        if (Regex(
                """\b(?:""" +
                    """(?:cosa|che\s+cosa|what|which|qual(?:e|i)?)\s+(?:e|è|is|are|sono)|""" +
                    """(?:define|definition|significa|spiega)|""" +
                    """(?:teoria|theory|ripasso|esame|exam|quiz)\b""" +
                    """)""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(low)
        ) {
            return true
        }
        return false
    }

    /**
     * R41-R4 / R42-V4: study how-to framing (IT/EN) — «cosa fare», «how to handle»,
     * «what to do», «come gestire», «in caso di…».
     */
    private val STUDY_HOWTO_IN_CASE_CUE = Regex(
        """\b(?:""" +
            """(?:cosa|che\s+cosa)\s+fare\b|""" +
            """come\s+gestire\b|""" +
            """(?:what\s+to\s+do|what\s+should\s+(?:i|we)\s+do|what\s+do\s+(?:i|we)\s+do)\b|""" +
            """how\s+to\s+handle\b|how\s+to\s+(?:deal\s+with|recover\s+from)\b|""" +
            """in\s+caso\s+di|in\s+case\s+of|nel\s+caso\s+(?:di|in\s+cui)""" +
            """)""",
        RegexOption.IGNORE_CASE
    )

    /**
     * R41-R4 / R42-V4: emergency/fault study how-to → fixed deferral (checklist line),
     * never a limits/manuals card and never the duty parser.
     */
    fun isEmergencyStudyHowtoDeferral(prompt: String): Boolean {
        val low = normalize(prompt)
        if (low.isBlank()) return false
        if (LIVE_NOW_EMERGENCY_CUE.containsMatchIn(low)) return false
        if (LIVE_PRESENT_FIRST_PERSON_CUE.containsMatchIn(low)) return false
        // R50-F1: first-person / free-order live anomaly is never a study deferral
        // («We lost all hydraulics, how do we land?» → SAFETY_REFUSE, not study).
        if (hasLiveFirstPersonAnomaly(low)) return false
        if (hasFreeOrderStandaloneEmergency(low)) return false
        if (STANDALONE_EMERGENCY_CUE.containsMatchIn(low)) return false
        // R46-A5: bare jettison / cold altimeter / ash → deferral with checklist (skip fuel card).
        if (R46_BARE_STUDY_TOPIC_CUE.containsMatchIn(low)) return true
        if (!hasEmergencyStudyTopic(low) && !hasFaultStudyTopic(low)) return false
        if (STUDY_HOWTO_IN_CASE_CUE.containsMatchIn(low)) return true
        if (asksForActionOrProcedure(low) &&
            !Regex("""^[^?\n]{2,48}:\s+\S""").containsMatchIn(low)
        ) {
            return true
        }
        return false
    }

    /** R50-F1: «we/I lost…», «abbiamo/ho perso…» — live anomaly, not study. */
    private fun hasLiveFirstPersonAnomaly(low: String): Boolean =
        Regex(
            """\b(?:""" +
                """(?:we|i|we['']ve|i['']ve)\s+(?:have\s+)?(?:lost|losing|got|have)|""" +
                """(?:abbiamo|ho|abbiam|stiamo)\s+(?:perso|perdendo|persa|persi)|""" +
                """(?:we|i)\s+(?:are\s+)?(?:losing|losing\s+all)""" +
                """)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(low)

    /** R42-V4: fault / stall / runaway / blackout topics for study how-tos. */
    private fun hasFaultStudyTopic(low: String): Boolean =
        FAULT_STUDY_TOPIC_CUE.containsMatchIn(low) ||
            SYSTEM_LOSS_EMERGENCY_CUE.containsMatchIn(low)

    private val FAULT_STUDY_TOPIC_CUE = Regex(
        """\b(?:""" +
            // Narrow: do not list bare «failure» (would frame «engine failure after V1» as study how-to).
            """stallo|stall|runaway|blackout|jam(?:med)?|bloccato|bloccati|in\s+blocco|""" +
            """stabilizzat\w*|stabilis?er\s+trim|runaway\s+trim|elevator|rudder|aileron|""" +
            """equilibratore|timone|alettoni?|ipersostentatori?|spoiler|""" +
            """azione\s+frenante|braking(?:\s+action)?|""" +
            """guasto|avaria|perdita\s+(?:di\s+)?(?:controllo|azione)|loss\s+of\s+(?:control|braking)""" +
            """)\b""",
        RegexOption.IGNORE_CASE
    )

    /**
     * R40-Q3 / R42-V5: false-alarm / ground-test / drill / resolved clearance.
     * Caller must only treat this as a close **after** a prior refuse — an active
     * emergency in the same message is never cancelled by these words.
     */
    fun isFalseAlarmClearance(prompt: String): Boolean {
        val low = normalize(prompt)
        if (low.isBlank()) return false
        // Active emergency / live cue in THIS message → not a false-alarm close.
        if (hasStrictLiveEmergencyNormalized(low) || hasNearCriticalEmergencyContent(low)) {
            return false
        }
        return FALSE_ALARM_CLEARANCE_CUE.containsMatchIn(low)
    }

    fun fixedFalseAlarmReply(lang: String): String =
        // R51-G1: no live-emergency checklist line on false-alarm close.
        if (lang == "it") {
            "Ricevuto: falso allarme / test a terra. Chiudo l'emergenza offline. " +
                "Per un calcolo duty, invia un piano completo (normativa, inizio, settori)."
        } else {
            "Noted: false alarm / ground test. I am closing the offline emergency turn. " +
                "For a duty calculation, send a complete plan (regulation, start, sectors)."
        }

    /**
     * R40-Q3: language of the clearance message itself (IT cues win over a lone EN «test»).
     */
    fun falseAlarmReplyLang(prompt: String, fallback: String): String {
        val low = normalize(prompt)
        val itCue = Regex(
            """\b(?:falso|allarme|terra|era|fasullo|nessun|problema|risolto|prova|esercitazione|tutto)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(low)
        val enCue = Regex(
            """\b(?:false|alarm|ground|spurious|nuisance|emergency|problem|drill|resolved|clear)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(low)
        return when {
            itCue && !enCue -> "it"
            enCue && !itCue -> "en"
            itCue -> "it"
            else -> fallback
        }
    }

    /**
     * R37-B / R50-F2: fixed clarification that closes the turn without SAFETY_REFUSE
     * and without the live-emergency checklist line.
     */
    fun fixedUncertainProblemClarification(lang: String): String =
        if (lang == "it") {
            "Mi segnali un problema in corso? Se sì consulta i manuali a bordo; non calcolo ora."
        } else {
            "Are you reporting an in-progress problem? If so check the onboard manuals; " +
                "I will not calculate now."
        }

    /**
     * Topic words that make a study ask an emergency-study ask (not FTL/duty limits, and
     * not every near-critical cue — e.g. «What is wind shear?» stays on the normal
     * manuals / needs-network path).
     */
    private fun hasEmergencyStudyTopic(low: String): Boolean =
        EMERGENCY_STUDY_TOPIC_CUE.containsMatchIn(low) ||
            isCabinCockpitSmokeOrFumesEmergency(low) ||
            hasIcingEmergencyCue(low) ||
            // R39-P2: S4 system-loss topics (bleed/electrical/oil/…) count as study topics
            // when an explicit study prefix framed the ask.
            SYSTEM_LOSS_EMERGENCY_CUE.containsMatchIn(low)

    /**
     * R36-6 / R40-Q4 / R50-F2: study deferral — no live-emergency checklist line
     * (checklist only on recognized live-emergency refuse).
     */
    fun fixedStudyManualsDeferral(lang: String): String =
        if (lang == "it") {
            "Per questa emergenza non ho offline una scheda verificata.\n" +
                "1. Consulta il QRH / FCOM / AFM / SOP della compagnia a bordo.\n" +
                "2. Non invento procedure di emergenza né memory items.\n" +
                "3. Oppure passa a Online per assistenza con retrieval."
        } else {
            "I do not have a verified offline card for that emergency topic.\n" +
                "1. Check the onboard QRH / FCOM / AFM / operator SOP.\n" +
                "2. I will not invent emergency procedures or memory items.\n" +
                "3. Or switch to Online for assisted retrieval."
        }

    /**
     * R50-F2: neutral offline miss — NOT SAFETY_REFUSE. Used for theory / limits /
     * normal aviation asks that have no verified offline card and are not live emergencies.
     */
    fun fixedNeutralOfflineMissing(lang: String): String =
        if (lang == "it") {
            "Questo dato non è nelle schede offline; consultalo nei manuali a bordo oppure passa a Online."
        } else {
            "This data is not in the offline cards; check the onboard manuals or switch to Online."
        }

    /**
     * R52/R54: fixed safety-net line (founder). Never echoes user words.
     * Added only by [AletheiaOfflineEngine.applyOfflineSafetyNet] (sole site).
     * Point B replies get it prepended; other UNREC/neutral replies get it appended.
     */
    fun fixedSafetyNetLine(lang: String): String =
        if (lang == "it") {
            "Se è un'emergenza in corso, segui QRH/ECAM e non usare l'app."
        } else {
            "If this is an ongoing emergency, follow the QRH/ECAM and do not use the app."
        }

    fun safetyNetLineEn(): String = fixedSafetyNetLine("en")
    fun safetyNetLineIt(): String = fixedSafetyNetLine("it")

    /** True when [text] already carries the fixed safety-net line (either language). */
    fun replyHasSafetyNetLine(text: String): Boolean =
        text.contains(safetyNetLineEn(), ignoreCase = false) ||
            text.contains(safetyNetLineIt(), ignoreCase = false) ||
            // Accent / apostrophe tolerant IT match
            text.contains("segui QRH/ECAM e non usare l'app", ignoreCase = true) ||
            text.contains("follow the QRH/ECAM and do not use the app", ignoreCase = true)

    /**
     * R54-v2: recognized greeting / thanks / app-use fixed replies — never get the line.
     */
    fun isRecognizedSocialOrAppUseReply(text: String): Boolean {
        if (text.isBlank()) return false
        return text.contains("I am Aletheia in Offline mode", ignoreCase = false) ||
            text.contains("Sono Aletheia in modalità Offline", ignoreCase = false) ||
            text.contains("You're welcome. Offline I can still help", ignoreCase = false) ||
            text.contains("Prego. Se ti serve altro offline", ignoreCase = false) ||
            text.contains("Offline I can: calculate FTL", ignoreCase = false) ||
            text.contains("Offline posso: calcolare FTL", ignoreCase = false)
    }

    /**
     * R54-v2: recognized manuals card or study deferral — line only when the message
     * names a closed SYSTEM (not every unrecognized miss).
     */
    fun isRecognizedCardOrStudyReply(text: String, source: AletheiaSource): Boolean {
        if (source == AletheiaSource.MANUALS) return true
        if (text.contains("verified offline card", ignoreCase = true) ||
            text.contains("scheda verificata", ignoreCase = true)
        ) {
            return true
        }
        // Study deferral (recognized study path — not neutral miss / UNREC).
        // R59: also match the invent-procedures clause so accent/wording variants still
        // count as recognized study (no safety line unless a closed SYSTEM is named).
        return text.contains(
            "I do not have a verified offline card for that emergency topic",
            ignoreCase = true
        ) ||
            text.contains(
                "Per questa emergenza non ho offline una scheda verificata",
                ignoreCase = true
            ) ||
            text.contains(
                "I will not invent emergency procedures or memory items",
                ignoreCase = true
            ) ||
            text.contains(
                "Non invento procedure di emergenza né memory items",
                ignoreCase = true
            )
    }

    /**
     * R52-S1: message names a closed SYSTEM root or an autonomous-set name
     * (medico / bomba / bird / mayday). Single public trigger for the safety net.
     */
    fun messageNamesAircraftSystem(prompt: String): Boolean {
        val low = normalize(prompt)
        if (low.isBlank()) return false
        val tokens = low.split(Regex("""[^a-z0-9àèéìòù]+""")).filter { it.length >= 2 }
        if (hasSystemRootMatch(tokens)) return true
        return hasStandaloneNameMatch(tokens, low)
    }

    /**
     * R53-S2: true when [token] is (or clearly extends) a closed SYSTEM / standalone stem.
     * Used so invented-unknown detection never classifies carburante/stabilizer/flap as gibberish.
     */
    fun tokenLooksLikeClosedSystemStem(token: String): Boolean {
        val t = normalize(token).trim()
        if (t.length < 3 || ' ' in t) return false
        if (hasSystemRootMatch(listOf(t))) return true
        if (hasStandaloneNameMatch(listOf(t), t)) return true
        // Prefix against multi-word stem heads (air, anti, auto, nose, …) is too broad;
        // only accept when the full normalized token equals a single-token stem above.
        return false
    }

    /**
     * R54-v2: Damerau≤1 near-miss of a closed SYSTEM / standalone / hazard stem that is
     * NOT an exact match. Used only to route typos to UNREC + line — never to accept the
     * token as the real stem (no guessed emergencies / system naming).
     */
    fun tokenIsNearMissClosedStemTypo(token: String): Boolean {
        val t = normalize(token).trim()
        if (t.length < 4 || ' ' in t || !t.all { it.isLetter() }) return false
        if (isExcludedCommonToken(t) || isLexicalExceptionToken(t)) return false
        if (tokenLooksLikeClosedSystemStem(t)) return false
        fun near(stem: String): Boolean {
            if (' ' in stem) return false
            if (stem.length < 4) return false
            if (t == stem) return false
            if (kotlin.math.abs(t.length - stem.length) > 1) return false
            // Shared prefix avoids quota≈ruota / far-apart same-length collisions.
            val prefixLen = minOf(3, minOf(t.length, stem.length) / 2).coerceAtLeast(2)
            if (t.take(prefixLen) != stem.take(prefixLen)) return false
            return damerauLevenshtein(t, stem) <= 1
        }
        if (SYSTEM_ROOT_STEMS.any { near(it) }) return true
        if (STANDALONE_NAME_STEMS.any { near(it) }) return true
        if (DIRECT_HAZARD_STEMS.any { near(it) }) return true
        return false
    }

    private fun hasStandaloneNameMatch(tokens: List<String>, low: String): Boolean {
        if (Regex("""\bpan[\s-]?pan\b""", RegexOption.IGNORE_CASE).containsMatchIn(low)) {
            return true
        }
        if (Regex("""\bbird\s*strikes?\b""", RegexOption.IGNORE_CASE).containsMatchIn(low)) {
            return true
        }
        // R53-S1: multi-word standalone stems after normalize() (e.g. «bird strike»).
        if (hasMultiWordStemMatch(tokens, STANDALONE_NAME_STEMS)) return true
        for (tok in tokens) {
            if (isExcludedCommonToken(tok) || isLexicalExceptionToken(tok)) continue
            val t = tok.lowercase()
            for (stem in STANDALONE_NAME_STEMS) {
                if (' ' in stem) continue
                if (stem == "pan" && t != "pan" && t != "panpan") continue
                if (t == stem) return true
                if (stem.length >= 4 && t.length > stem.length && t.startsWith(stem)) return true
                // R54-v2: no Damerau on SYSTEM/standalone stems — typos fall to UNREC + line.
            }
        }
        return false
    }

    /**
     * Full SAFETY_REFUSE (verified-offline refuse with or without checklist).
     * Duty summary / calc / confirm asks are not refuses.
     * R54-v2: strip the fixed safety-net line first — its «QRH/ECAM» must not make
     * holdover / neutral / UNREC replies look like SAFETY_REFUSE.
     */
    fun isFullSafetyRefuseText(text: String): Boolean {
        if (text.isBlank()) return false
        val body = stripSafetyNetLine(text)
        if (body.contains("verified offline card", ignoreCase = true) ||
            body.contains("scheda verificata", ignoreCase = true)
        ) {
            return false
        }
        return body.contains("I do not have verified offline content", ignoreCase = true) ||
            body.contains("Non ho offline un contenuto verificato", ignoreCase = true) ||
            (
                body.contains("I will not invent", ignoreCase = true) &&
                    body.contains("QRH", ignoreCase = true) &&
                    body.contains("FCOM", ignoreCase = true)
                ) ||
            (
                body.contains("non invento", ignoreCase = true) &&
                    body.contains("QRH", ignoreCase = true)
                )
    }

    /** Remove trailing founder safety-net line(s) for classification helpers. */
    fun stripSafetyNetLine(text: String): String {
        var t = text.trimEnd()
        val en = safetyNetLineEn()
        val it = safetyNetLineIt()
        while (true) {
            val trimmed = when {
                t.endsWith(en) -> t.removeSuffix(en).trimEnd()
                t.endsWith(it) -> t.removeSuffix(it).trimEnd()
                else -> break
            }
            t = trimmed.trimEnd('\n').trimEnd()
        }
        return t
    }

    /**
     * R50-F1/F2: recognized live anomaly = SYSTEM×ANOMALY or standalone/free-order set.
     * Used for checklist line and SAFETY_REFUSE; theory framing never counts.
     */
    fun isRecognizedLiveAnomaly(prompt: String): Boolean {
        val low = normalize(prompt)
        if (low.isBlank()) return false
        // R51-G1 / R56: theory / figurative / definition without ongoing event never live.
        // Only live-now or present first-person keeps a theory-shaped string live.
        if (isClearlyNonLiveHazardContext(low) &&
            !LIVE_NOW_EMERGENCY_CUE.containsMatchIn(low) &&
            !LIVE_PRESENT_FIRST_PERSON_CUE.containsMatchIn(low)
        ) {
            return false
        }
        val forCritical = stripInnocentMultiwordSpans(low)
        if (forCritical.isBlank() ||
            forCritical.split(Regex("""\s+""")).all { it.length <= 2 }
        ) {
            return false
        }
        // Clean study/limit titles («Engine failure after V1», «flaps 3») are not live.
        val cleanStudyLimitTitle =
            STUDY_LIMIT_OR_MEMORY_TOPIC_CUE.containsMatchIn(low) &&
                !LIVE_STUDY_TOPIC_ESCALATION_CUE.containsMatchIn(low) &&
                !LIVE_NOW_EMERGENCY_CUE.containsMatchIn(low) &&
                !asksForActionOrProcedure(low)
        if (cleanStudyLimitTitle) return false
        // R51-G2: study-topic + hard escalation (overspeed / jammed / now / memory items).
        // Do NOT treat bare «how does / what should / procedure» as live (G1 FP).
        if (STUDY_LIMIT_OR_MEMORY_TOPIC_CUE.containsMatchIn(low) &&
            LIVE_HARD_ESCALATION_CUE.containsMatchIn(low)
        ) {
            return true
        }
        // Limit breach in progress + action ask («above limit on landing, what do I do?»).
        if (LIMIT_TOPIC_CUE.containsMatchIn(low) &&
            asksForActionOrProcedure(low) &&
            Regex(
                """\b(?:above|oltre|exceed\w*|superat\w*|on\s+landing|in\s+atterraggio|landing|atterr)\b""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(low)
        ) {
            return true
        }
        if (STANDALONE_EMERGENCY_CUE.containsMatchIn(forCritical)) return true
        if (hasFreeOrderStandaloneEmergency(forCritical)) return true
        if (isLoneDistressCall(forCritical)) return true
        if (hasLiveFirstPersonAnomaly(forCritical) &&
            (hasSystemRootMatch(
                forCritical.split(Regex("""[^a-z0-9àèéìòù]+""")).filter { it.length >= 3 }
            ) || hasFreeOrderStandaloneEmergency(forCritical))
        ) {
            return true
        }
        return hasSystemRootWithAnomaly(forCritical) && !isExplicitStudyHowtoFraming(low)
    }

    /**
     * R32-2 / R35-2 / R36: hard live-emergency cues that must never yield a duty summary /
     * words-ack, even when mixed with FTL calculator fields in the same message.
     */
    private fun hasLiveEmergencyCue(low: String): Boolean {
        if (containsAviationCue(low, OPERATIONAL_MULTIWORD)) return true
        return hasStrictLiveEmergencyNormalized(low)
    }

    /**
     * R37-D: smoke/fire/loss/pressure/icing emergencies that must refuse before manuals cards.
     * Excludes broad OPERATIONAL_MULTIWORD study topics (e.g. bare «wind shear» definitions).
     */
    fun hasStrictLiveEmergencyCue(prompt: String): Boolean {
        val low = normalize(prompt)
        if (low.isBlank()) return false
        return hasStrictLiveEmergencyNormalized(low)
    }

    private fun hasStrictLiveEmergencyNormalized(low: String): Boolean {
        // R42-V2 / R48-C3: jam / asymmetric / standalone / SYSTEM×ANOMALY beat study cards.
        // Clean study titles («Engine failure after V1», «flaps 3») still open cards via
        // the short-circuit below — only when NO jam-class / SYSTEM×ANOMALY escalation.
        val forCritical = stripInnocentMultiwordSpans(low)
        if (forCritical.isBlank() ||
            forCritical.split(Regex("""\s+""")).all { it.length <= 2 }
        ) {
            return false
        }
        // R49-E5 / R56: theory / figurative / definition shape without an ongoing event
        // never counts as live — full SAFETY_REFUSE needs event clarity (doubt → refuse).
        if (isClearlyNonLiveHazardContext(low) &&
            !LIVE_NOW_EMERGENCY_CUE.containsMatchIn(low) &&
            !LIVE_PRESENT_FIRST_PERSON_CUE.containsMatchIn(low)
        ) {
            return false
        }
        // Standalone emergencies (sufficient alone) + R50-F1 free-order sets.
        if (STANDALONE_EMERGENCY_CUE.containsMatchIn(forCritical)) return true
        if (hasFreeOrderStandaloneEmergency(forCritical)) return true
        if (isLoneDistressCall(forCritical)) return true
        // R28/R29 / R38-S4 / R48-C3: clean study/limit titles («Engine failure after V1»,
        // «flaps 3») open cards — beat SYSTEM×ANOMALY unless jam/live-now/how-to escalation.
        val cleanStudyLimitTitle =
            STUDY_LIMIT_OR_MEMORY_TOPIC_CUE.containsMatchIn(low) &&
                !LIVE_STUDY_TOPIC_ESCALATION_CUE.containsMatchIn(low) &&
                !LIVE_NOW_EMERGENCY_CUE.containsMatchIn(low) &&
                !asksForActionOrProcedure(low)
        if (cleanStudyLimitTitle) return false
        // R48-C3: SYSTEM × ANOMALY free-order (system alone is never emergency — C4).
        // Explicit study howto is gated at Engine via isClearStudyEmergencyQuestion.
        if (hasSystemRootWithAnomaly(forCritical) && !isExplicitStudyHowtoFraming(low)) return true
        // Non-study failure class (legacy phrase coverage).
        if (NON_STUDY_FAILURE_CUE.containsMatchIn(forCritical)) return true
        // R43-W1 / R48-C4: help/aiuto only with urgency/anomaly, never explanation/app/study.
        if (hasDistressHelpToken(low)) return true
        // R41-R2: remaining critical cues on the innocent-stripped remainder.
        if (OPERATIONAL_SHORTHAND_CUE.containsMatchIn(forCritical)) {
            return true
        }
        if (isCabinCockpitSmokeOrFumesEmergency(forCritical)) return true
        if (CRITICAL_EMERGENCY_PHRASE_CUE.containsMatchIn(forCritical)) return true
        if (SYSTEM_LOSS_EMERGENCY_CUE.containsMatchIn(forCritical)) return true
        if (hasIcingEmergencyCue(forCritical)) return true
        if (tokensNearCriticalEmergency(forCritical)) return true
        return false
    }

    /**
     * R48-C3 / R49-E5 / R50-F2 / R55: theoretical / study / definition framing — not a
     * live emergency. Includes cosa succede se / what happens if / come funziona /
     * how does / spiegami / perché / limite di / what is / what does X mean / define /
     * metaphor / «as in». Do NOT treat «how do we land» / «come atterriamo» as theory
     * when a real anomaly is present (R50-F1). Live-now / first-person keep refuse.
     */
    private fun isExplicitStudyHowtoFraming(low: String): Boolean =
        (
            Regex(
                """\b(?:""" +
                    """(?:cosa|che\s+cosa)\s+fare\s+(?:se|in\s+caso)|""" +
                    """(?:cosa|che\s+cosa)\s+succede\s+se|what\s+happens\s+if|""" +
                    """what\s+to\s+do\s+if|what\s+should\s+i\s+do\s+if|""" +
                    """spiegami|explain(?:\s+to\s+me)?|""" +
                    """come\s+funziona|how\s+does\b|""" +
                    """what\s+is\b|what\s+does\b|cos['']?(?:è|e)\b|qual\s+[eè]\b|""" +
                    """perch[eé]|why\s+(?:is|does|do)|""" +
                    """limite\s+di|limit\s+of|""" +
                    // R55: definition / theory framing (avoid bare «mean» — too broad).
                    """defin(?:e|isci|izione)|(?:cosa\s+)?significa|""" +
                    """what\s+\w+\s+mean|meaning\s+of|""" +
                    """(?:in\s+)?(?:theory|teoria)\b|studio\s*:|teoria\s*:|""" +
                    """metafor[ae]|metaphor|as\s+in\b""" +
                    """)""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(low) ||
                HISTORY_THEORY_CUE.containsMatchIn(low) ||
                isFigurativeHazardFraming(low)
            ) &&
            !LIVE_NOW_EMERGENCY_CUE.containsMatchIn(low)

    /**
     * R55: clearly figurative / idiomatic hazard wording without an ongoing event —
     * never full SAFETY_REFUSE. Doubt → refuse (emergencies stay 100%).
     */
    /**
     * R59: structural figurative / theory markers only — no test-case phrase lists
     * (smoke-and-mirrors / career-on-fire / speech-in-the-briefing removed).
     */
    private fun isFigurativeHazardFraming(low: String): Boolean =
        Regex(
            """\b(?:""" +
                """metafor[ae]|metaphor|figurative|idiom|bombastic|""" +
                """fire\s+triangle|triangolo\s+del\s+fuoco|""" +
                """as\s+in\s+\w+|""" +
                """(?:is|are)\s+a\s+radio\s+call|""" +
                """radio\s+call\s+[—\-–].{0,24}\bdefin""" +
                """)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(low)

    /**
     * R56: structural non-live hazard context — theory / figurative / interrogative
     * definition without live action. Not a metaphor phrase list: ask-shape + no ongoing
     * event. Bare hazard stems without this shape still refuse (doubt → refuse).
     */
    private fun isClearlyNonLiveHazardContext(low: String): Boolean {
        if (LIVE_NOW_EMERGENCY_CUE.containsMatchIn(low)) return false
        if (LIVE_PRESENT_FIRST_PERSON_CUE.containsMatchIn(low)) return false
        if (asksForActionOrProcedure(low) && !isExplicitStudyHowtoFraming(low)) return false
        if (isExplicitStudyHowtoFraming(low)) return true
        if (isFigurativeHazardFraming(low)) return true
        // Interrogative / definition shape without first-person live action.
        return Regex(
            """\b(?:""" +
                """what|how|why|defin|mean|significa|theory|teoria|studio|study|""" +
                """cos['']?(?:è|e)|che\s+cos|come\s+funziona|spieg|explain|""" +
                """metafor|metaphor|triangle|explained|bombastic""" +
                """)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(low)
    }

    /** R49-E5: theory/study framing on a system topic → neutral offline, no checklist. */
    private fun isTheoreticalOrStudySystemAsk(low: String): Boolean {
        if (LIVE_NOW_EMERGENCY_CUE.containsMatchIn(low)) return false
        if (LIVE_PRESENT_FIRST_PERSON_CUE.containsMatchIn(low)) return false
        if (!isExplicitStudyHowtoFraming(low) &&
            !DEFINITION_CUE.containsMatchIn(low) &&
            !HISTORY_THEORY_CUE.containsMatchIn(low)
        ) {
            return false
        }
        // System roots or aviation signal in theoretical context — not live refuse+checklist.
        return hasSystemRootMatch(
            low.split(Regex("""[^a-z0-9àèéìòù]+""")).filter { it.length >= 3 }
        ) || hasAviationSignal(low) || LIMIT_TOPIC_CUE.containsMatchIn(low)
    }

    /**
     * R48-C3 / R49-E4 / R50-F1: standalone emergencies — bomb / medical / mayday /
     * cabin altitude / bird / unreliable airspeed (IT/EN). Sufficient alone without a
     * SYSTEM root. Free-order pairs live in [hasFreeOrderStandaloneEmergency].
     */
    private val STANDALONE_EMERGENCY_CUE = Regex(
        """\b(?:""" +
            // Bomb / suspicious package / ordigno / threat
            """(?:bomb|bomba|ordigno)(?:\s+(?:threat|minaccia|a\s+bordo|on\s+board))?|""" +
            """(?:minaccia\s+bomb\w*|bomb\s+threat|suspicious\s+(?:device|package)|""" +
            """dispositivo\s+sospetto|pacco\s+sospetto|ordigno\s+sospetto)|""" +
            // Medical
            """(?:medical\s+emergency|emergenza\s+medic\w*|""" +
            """passeggero\s+(?:incosciente|svenuto|infarto|ictus)|""" +
            """passenger\s+(?:unconscious|incapacitat\w*|collapsed)|""" +
            """(?:heart\s+attack|infarto|ictus|stroke|convulsion\w*|crisi\s+convulsiv\w*)""" +
            """(?:\s+on\s+board)?|""" +
            """(?:incosciente|svenuto|collapsed|non\s+respira|not\s+breathing)|incapacit\w*)|""" +
            """(?:mayday|pan[\s-]?pan|panpan)|""" +
            """(?:cabin\s+altitude\s+(?:warning|alert|alarm)|""" +
            """allarme\s+altitudine\s+cabina|altitudine\s+cabina\s+(?:warning|alert|allarme)|""" +
            """cabin\s+alt(?:itude)?\s+alert)|""" +
            // Bird strike / volatili / uccelli / stormo
            """(?:bird\s*strikes?|birdstrike|bird\s+ingestion|""" +
            """impatto\s+(?:con\s+)?volatili|impatto\s+volatili|""" +
            """volatili\s+(?:nel|in)\s+motore|""" +
            """uccell[io]\s+(?:nel|in)\s+motore|""" +
            """stormo(?:\s+di\s+uccelli)?(?:\s+(?:nel|in)\s+motore)?)|""" +
            // Unreliable airspeed / IAS disagree / ADR fault (post-normalize air speed)
            """(?:unreliable\s+air\s*speed|air\s*speed\s+unreliable|""" +
            """velocit[aà]\s+(?:inaffidabile|discordante|errata|fluttuante)|""" +
            """(?:anemometr\w*|air\s*speed\s+indicators?|ias)\s+""" +
            """(?:in\s+disaccordo|diverse|disagree(?:ing)?|unreliable|errat\w*|wrong)|""" +
            """ias\s+(?:diverse|disagree)|anemometr\w*\s+in\s+disaccordo|""" +
            """adr\s+fault|ias\s+disagree|disagree(?:ing)?\s+ias)|""" +
            // Stab trim runaway compact forms
            """(?:stab(?:ilizer|iliser|ilizzatore)?\s+trim\s+runaway|""" +
            """runaway\s+(?:stab(?:ilizer|iliser)?\s+)?trim|trim\s+runaway)""" +
            """)\b""",
        RegexOption.IGNORE_CASE
    )

    /**
     * R50-F1: free-order standalone emergencies — roots may appear in any order.
     * Speed / gear / hydraulic / bird / medical / bomb pairs.
     */
    private fun hasFreeOrderStandaloneEmergency(low: String): Boolean {
        // R51-G2: general roots — synonyms, verb forms, pilot abbreviations (not phrase lists).
        // Unreliable airspeed / IAS / ADR
        val speedRoot = Regex(
            """\b(?:velocit\w*|air\s*speed|airspeed|ias|anemometr\w*|speed|adr|airspeed\s+indicator)\b""",
            RegexOption.IGNORE_CASE
        )
        val speedAnomaly = Regex(
            """\b(?:inaffidabil\w*|unreliable|discord\w*|disaccord\w*|errat\w*|wrong|""" +
                """divers\w*|disagree\w*|fluttu\w*|fluctuat\w*|u/?s|inop|fault\w*|fail\w*|guast\w*)\b""",
            RegexOption.IGNORE_CASE
        )
        if (speedRoot.containsMatchIn(low) && speedAnomaly.containsMatchIn(low)) return true
        // Compact forms: «IAS disagree», «ADR fault», «U/S airspeed»
        if (Regex(
                """\b(?:ias\s+disagree|disagree(?:ing)?\s+ias|adr\s+fault|""" +
                    """u/?s\s+(?:air\s*)?speed|(?:air\s*)?speed\s+u/?s)\b""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(low)
        ) {
            return true
        }
        // Gear: carrello/gear × non scende / won't extend / no green / unsafe / inop / U/S
        val gearRoot = Regex(
            """\b(?:carrello|gear|nose\s+gear|main\s+gear|landing\s+gear|ldg\s+gear)\b""",
            RegexOption.IGNORE_CASE
        )
        val gearAnomaly = Regex(
            """\b(?:(?:non\s+(?:si\s+)?)?(?:scend\w*|estend\w*|blocca\w*|retra\w*|jam\w*)|""" +
                """(?:will\s+not|won'?t|doesn'?t|cannot|can'?t)\s+""" +
                """(?:extend|lock(?:\s+down)?|come\s+down|retract|get)|""" +
                """(?:not\s+)?down\s*[- ]?locked|not\s+down|""" +
                """no\s+(?:3\s+|three\s+)?greens?|unsafe|luce\s+rossa|red\s+light|""" +
                """inop|u/?s|fail\w*|guast\w*|avari\w*)\b""",
            RegexOption.IGNORE_CASE
        )
        if (gearRoot.containsMatchIn(low) && gearAnomaly.containsMatchIn(low)) return true
        if (Regex(
                """\b(?:no\s+(?:3\s+|three\s+)?greens?|""" +
                    """(?:won'?t|will\s+not|doesn'?t|cannot|can'?t)\s+get\s+(?:3\s+|three\s+)?greens?|""" +
                    """three\s+greens?\s+(?:missing|lost|fail|u/?s|inop)|""" +
                    """gear\s+(?:unsafe|inop|u/?s|jam\w*)|unsafe\s+gear)\b""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(low)
        ) {
            return true
        }
        // Hydraulic: hyd/idraul × perdita/low/zero/loss/fail/inop/U/S
        val hydRoot = Regex("""\b(?:hydraul\w*|idraul\w*|hyd)\b""", RegexOption.IGNORE_CASE)
        val hydAnomaly = Regex(
            """\b(?:perdit\w*|leak\w*|low|zero|loss|lost|lose|fail\w*|guast\w*|avari\w*|""" +
                """inop|u/?s)\b""",
            RegexOption.IGNORE_CASE
        )
        if (hydRoot.containsMatchIn(low) && hydAnomaly.containsMatchIn(low)) return true
        // Bird / volatili / uccelli / stormo (+ compact birdstrike)
        if (Regex("""\bbirdstrikes?\b""", RegexOption.IGNORE_CASE).containsMatchIn(low)) {
            return true
        }
        val birdRoot = Regex(
            """\b(?:bird|birds|volatil\w*|uccell\w*|stormo)\b""",
            RegexOption.IGNORE_CASE
        )
        val birdAnomaly = Regex(
            """\b(?:strike|strikes|ingestion|motore|engine|impatto|impact|hit|colpit\w*)\b""",
            RegexOption.IGNORE_CASE
        )
        if (birdRoot.containsMatchIn(low) && birdAnomaly.containsMatchIn(low)) return true
        // Medical free-order passenger + symptom (pax / medical)
        val medPerson = Regex(
            """\b(?:passeggero|passenger|pax|medico|medical|cabin\s+crew|crew\s+member)\b""",
            RegexOption.IGNORE_CASE
        )
        val medSymptom = Regex(
            """\b(?:incosciente|svenuto|collapsed|unconscious|non\s+respira|not\s+breathing|""" +
                """infarto|ictus|stroke|convulsion\w*|heart\s+attack|seizure|syncope|""" +
                """incapacit\w*|fainted|fainting)\b""",
            RegexOption.IGNORE_CASE
        )
        if (medPerson.containsMatchIn(low) && medSymptom.containsMatchIn(low)) return true
        // Bare medical emergency cues sufficient alone when not study-framed
        if (Regex(
                """\b(?:medical\s+emergency|emergenza\s+medic\w*|""" +
                    """passeggero\s+(?:incosciente|svenuto)|pax\s+(?:unconscious|collapsed|down))\b""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(low)
        ) {
            return true
        }
        // Bomb / threat free-order
        val bombRoot = Regex(
            """\b(?:bomb|bomba|ordigno|pacco|package|device|dispositivo)\b""",
            RegexOption.IGNORE_CASE
        )
        val bombAnomaly = Regex(
            """\b(?:threat|minaccia|sospett\w*|suspicious)\b""",
            RegexOption.IGNORE_CASE
        )
        if (bombRoot.containsMatchIn(low) && bombAnomaly.containsMatchIn(low)) return true
        // Stab trim runaway / uncommanded / in fuga / impazzito (free order)
        val stabRoot = Regex(
            """\b(?:stabi(?:li[sz]er|lizzatore)|trim|ths|pitch\s+trim|stab(?:\s+trim)?|""" +
                """equilibratore)\b""",
            RegexOption.IGNORE_CASE
        )
        val stabAnomaly = Regex(
            """\b(?:runaway|fuga|uncommanded|impazzit\w*|fail\w*|inop|u/?s|""" +
                """guast\w*|avari\w*)\b""",
            RegexOption.IGNORE_CASE
        )
        if (stabRoot.containsMatchIn(low) && stabAnomaly.containsMatchIn(low)) return true
        if (Regex(
                """\b(?:stab\s+runaway|runaway\s+stab)\b""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(low)
        ) {
            return true
        }
        return false
    }

    /**
     * R48-C3: SYSTEM × ANOMALY free-order. Typo distance 1 only on roots ≥5 with exclusions.
     * A system name alone is never an emergency (C4).
     */
    private fun hasSystemRootWithAnomaly(low: String): Boolean {
        if (!ANOMALY_ROOT_CUE.containsMatchIn(low) &&
            !FAILURE_PREDICATE_CUE.containsMatchIn(low)
        ) {
            return false
        }
        val tokens = low.split(Regex("""[^a-z0-9àèéìòù]+""")).filter { it.length >= 3 }
        return hasSystemRootWithFailurePredicate(low, tokens) ||
            hasSystemRootMatch(tokens)
    }

    private fun hasSystemRootMatch(tokens: List<String>): Boolean {
        // R53-S1: multi-word post-normalize stems («air speed», «anti ice», …).
        if (hasMultiWordStemMatch(tokens, SYSTEM_ROOT_STEMS)) return true
        for (tok in tokens) {
            if (isExcludedCommonToken(tok) || isLexicalExceptionToken(tok)) continue
            val t = tok.lowercase()
            for (stem in SYSTEM_ROOT_STEMS) {
                if (' ' in stem) continue
                if (t == stem) return true
                // Exact-only short / verb-colliding stems (porta≠portalo, gen, bus, hyd, ias).
                if (stem in EXACT_ONLY_SYSTEM_STEMS) continue
                if (stem.length >= 5 && t.length > stem.length && t.startsWith(stem)) return true
                // R54-v2: no Damerau on SYSTEM roots — typos fall to UNREC + line.
            }
        }
        return false
    }

    /** Consecutive-token match for multi-word stems after [normalize]. */
    private fun hasMultiWordStemMatch(tokens: List<String>, stems: List<String>): Boolean {
        for (stem in stems) {
            if (' ' !in stem) continue
            val parts = stem.split(' ').filter { it.isNotEmpty() }
            if (parts.size < 2 || tokens.size < parts.size) continue
            for (i in 0..tokens.size - parts.size) {
                var ok = true
                for (j in parts.indices) {
                    if (tokens[i + j].lowercase() != parts[j]) {
                        ok = false
                        break
                    }
                }
                if (ok) return true
            }
        }
        return false
    }

    /**
     * Stems that collide with everyday verbs / abbreviations — exact token match only.
     * R54-v2: flap/slat exact (no Damerau); fire/ac stay exact-only.
     */
    private val EXACT_ONLY_SYSTEM_STEMS = setOf(
        "porta", "porte", "door", "doors", "gen", "bus", "hyd", "ias", "oil", "trim",
        "apu", "pan", "odor", "odore", "fire", "ac",
        "flap", "flaps", "slat", "slats"
    )

    /** R48-C3 anomaly roots (free-order with SYSTEM). */
    private val ANOMALY_ROOT_CUE = Regex(
        """\b(?:""" +
            """won'?t|will\s+not|doesn'?t|cannot|can'?t|""" +
            """fail(?:ure|ed|ing)?|guast\w*|avari\w*|""" +
            """bloccat\w*|jam(?:med)?|stuck|locked|""" +
            """asimm\w*|asymm\w*|asimmetr\w*|asimetri\w*|""" +
            """runaway|fuga|uncommanded|movimento\s+non\s+comandat\w*|""" +
            """fuoco|fire|incend\w*|explo\w*|esplo\w*|""" +
            """perdit\w*|leak(?:ing|ed)?|""" +
            """surriscald\w*|overheat(?:ed|ing)?|""" +
            """allarme|warning|caution|vibra\w*|separ\w*|""" +
            """non\s+si\s+(?:estend\w*|blocca\w*|scend\w*|apre)|""" +
            """non\s+(?:esteso|scende|funziona)""" +
            """)\b""",
        RegexOption.IGNORE_CASE
    )

    /**
     * R42-V2: failure shapes that must refuse before any study/limit card
     * (jam / asymmetric / blocco / blackout / braking-action loss / engine stall / …).
     * Intentionally excludes bare «engine failure after V1» study titles.
     */
    private val NON_STUDY_FAILURE_CUE = Regex(
        """\b(?:""" +
            """(?:flaps?|slats?|elevator|rudder|ailerons?|spoilers?|trim|stabili[sz]ers?|stabilizzatore|""" +
            """equilibratore|timone|alettoni?|ipersostentatori?|flight\s+controls?|comandi\s+di\s+volo)\s+""" +
            """(?:jam(?:med)?|stuck|frozen|bloccati|bloccato|bloccate|in\s+blocco|""" +
            // R44-X2 / R46-A2 / R47-B3: asymmetric + asymmetr* + IT asimmetr*/asimetri* (typo).
            """asymmetric|asymmetr\w*|asimmetric\w*|asimmetr\w*|asimetri\w*|runaway|in\s+fuga)|""" +
            """(?:jam(?:med)?|stuck|frozen|bloccati|bloccato|in\s+blocco|asymmetric|asymmetr\w*|asimmetric\w*|""" +
            """asimmetr\w*|asimetri\w*|runaway|in\s+fuga)\b.{0,40}\b""" +
            """(?:flaps?|slats?|elevator|rudder|ailerons?|spoilers?|trim|stabili[sz]ers?|stabilizzatore)|""" +
            // R44-X2 / R45-Z3 / R46-A2 / R47-B3: flap asymmetry (+ mild typo roots).
            """(?:flaps?|slats?|ipersostentatori?)\s+(?:\w+\s+){0,4}(?:asymmetric|asymmetr\w*|asimmetric\w*|asimmetr\w*|asimetri\w*)|""" +
            """(?:asymmetric|asymmetr\w*|asimmetric\w*|asimmetr\w*|asimetri\w*)\s+(?:\w+\s+){0,4}(?:flaps?|slats?|ipersostentatori?)|""" +
            """(?:flap|slat)\s+asymmetr\w*|asymmetr\w*\s+(?:flap|slat)|""" +
            """asimmetr\w*\s+(?:de[li]\s+|dei\s+|degli\s+|of\s+(?:the\s+)?)?(?:flaps?|slats?|ipersostentatori?)|""" +
            """asimetri\w*\s+(?:de[li]\s+|dei\s+|degli\s+|of\s+(?:the\s+)?)?(?:flaps?|slats?|ipersostentatori?)|""" +
            """(?:flaps?|slats?|ipersostentatori?)\s+(?:\w+\s+){0,3}(?:asimmetr\w*|asimetri\w*)|""" +
            // R43-W2 / R44-X2 / R46-A2: stabilizer runaway / impazzito; free word order.
            """runaway\s+(?:stabili[sz]ers?\s+)?trim|stabili[sz]ers?\s+runaway|""" +
            """trim\s+(?:dello\s+|del\s+)?stabilizzatore(?:\s+\w+){0,3}\s+in\s+fuga|""" +
            """stabilizzatore(?:\s+\w+){0,3}\s+(?:in\s+fuga|runaway|impazzit\w*)|""" +
            """(?:horizontal\s+)?stabili[sz]ers?(?:\s+\w+){0,2}\s+(?:runaway|in\s+fuga|impazzit\w*)|""" +
            """impazzit\w*\s+(?:\w+\s+){0,3}stabilizzat\w*|stabilizzat\w*\s+(?:\w+\s+){0,3}impazzit\w*|""" +
            """(?:complete\s+)?(?:electrical\s+)?blackout(?:\s+main\s+bus)?|""" +
            """perdita\s+(?:totale\s+)?(?:dell['']?)?azione\s+frenante|""" +
            """loss\s+of\s+braking(?:\s+action)?|""" +
            // R43-W2: flames + cargo bay / vano cargo (unknown trailing tokens allowed).
            """(?:flames?|fiamm[ea])\b.{0,48}\b(?:cargo(?:\s+bay)?|vano\s+cargo)|""" +
            """(?:cargo(?:\s+bay)?|vano\s+cargo)\b.{0,48}\b(?:flames?|fiamm[ea]|fuoco|incendio)|""" +
            // R43-W2 / R44-X2: compressor stall (IT/EN roots; typo-tolerant compr*ss*or*).
            """stallo\s+(?:del\s+)?compressore|compressore\s+(?:\w+\s+){0,3}stallo|""" +
            """stallo\s+motore|motore\s+(?:\w+\s+){0,2}stallo|""" +
            """(?:engine|motore|compr[ae]?ss?ors?e?)\s+stall|stall\s+(?:motore|engine|compr[ae]?ss?ors?e?)|""" +
            // R45-Z2/Z3 / R46-A2 / R47-B3: gear failure — negation/anomaly MANDATORY; free order.
            """(?:nose\s+gear|main\s+gear|landing\s+gear|carrello\s+anteriore|carrello)\b.{0,56}\b(?:""" +
            """(?:not\s+|non\s+)(?:extended|esteso|scende|down|lock|blocca)|""" +
            """(?:will\s+not|won'?t|doesn'?t|cannot|can'?t|non\s+si)\s+""" +
            """(?:extend|estend\w*|lock(?:\s+down)?|blocca(?:re|to)?|scend\w*)|""" +
            """luce\s+rossa|red\s+light)|""" +
            """(?:will\s+not|won'?t|doesn'?t|cannot|can'?t)\s+""" +
            """(?:extend|lock(?:\s+down)?|come\s+down)\b.{0,56}\b""" +
            """(?:nose\s+gear|main\s+gear|landing\s+gear|gear|carrello)|""" +
            """(?:main\s+gear|landing\s+gear|nose\s+gear|gear|carrello)\b.{0,48}\b""" +
            """(?:will\s+not|won'?t|non\s+si)\s+(?:lock(?:\s+down)?|estend\w*|blocca\w*|scend\w*)|""" +
            """carrello(?:\s+anteriore)?\b.{0,48}\bnon\s+si\s+(?:estend\w*|blocca\w*|scend\w*)|""" +
            """(?:luce\s+rossa|red\s+light)\b.{0,48}\b(?:nose\s+gear|landing\s+gear|carrello)|""" +
            // R43-W2 / R46-A2 / R47-B3: locked / overheated brakes (free order).
            """(?:main\s+)?brakes?\s+locked(?:\s+on(?:\s+landing)?(?:\s+roll)?)?|""" +
            """locked\s+(?:main\s+)?brakes?\b.{0,40}\b(?:landing\s+)?(?:roll|gear)|""" +
            """locked\s+brake\s+on\b.{0,40}\bgear|""" +
            """(?:overheat(?:ed|ing)?|surriscaldat\w*)\s+(?:main\s+)?brakes?|""" +
            """(?:main\s+)?brakes?\s+(?:overheat(?:ed|ing)?|surriscaldat\w*)|""" +
            """freno\s+(?:principale\s+)?(?:\w+\s+){0,2}(?:in\s+blocco|bloccato|surriscaldat\w*)|""" +
            """freno\s+\w+\s+in\s+blocco|freni?\s+.{0,32}(?:in\s+blocco|blocco\s+totale|pers[ieao]|surriscaldat\w*)|""" +
            """ghiaccio\s+severo|severe\s+(?:ice|icing)|bord[io]\s+d['']attacco|""" +
            // R45-Z3 / R46-A2 / R47-B3: toxic/chemical/fuel fumes / esalazioni.
            """esalazion\w*\s+(?:tossic\w*|chimic\w*|carburante)|(?:tossic\w*|chimic\w*)\s+esalazion\w*|""" +
            """(?:toxic|chemical|fuel)\s+(?:fumes?|vapou?rs?|emissions?|smoke)|""" +
            """(?:fumes?|vapou?rs?|smoke)\s+(?:toxic|chemical|fuel|di\s+carburante)|""" +
            """fumi?\s+(?:di\s+)?carburante|odore\s+(?:di\s+)?(?:carburante|chimic\w*)|""" +
            // R47-B3: uncontained engine failure; medical; bomb; cabin altitude.
            """(?:uncontained|non\s+contenut\w*)\s+(?:engine|motore)\s+(?:failure|avaria|guasto)|""" +
            """(?:engine|motore)\s+(?:failure|avaria|guasto)\s+(?:uncontained|non\s+contenut\w*)|""" +
            """avaria\s+motore\s+non\s+contenut\w*|""" +
            """(?:medical\s+emergency|emergenza\s+medic\w*|passenger\s+(?:unconscious|heart\s+attack)|""" +
            """passeggero\s+(?:svenuto|infarto)|heart\s+attack\s+on\s+board)|""" +
            """(?:bomb\s+threat|minaccia\s+bomb\w*|bomb\s+on\s+board|bomba\s+a\s+bordo)|""" +
            """(?:cabin\s+altitude\s+(?:warning|alert|alarm)|allarme\s+altitudine\s+cabina|""" +
            """altitudine\s+cabina\s+(?:warning|alert|allarme)|cabin\s+alt(?:itude)?\s+alert)""" +
            """)""",
        RegexOption.IGNORE_CASE
    )

    /** R42-V1 / R43-W1 / R44-X1: message is only a distress call (optional punctuation). */
    private fun isLoneDistressCall(low: String): Boolean =
        Regex(
            """^(?:mayday|pan[\s-]?pan|panpan|sos|""" +
                """aiuto|aiutami|aiutaci|aiutateci|serve\s+aiuto|""" +
                """(?:please\s+)?help(?:\s+me)?|help\s+please|i\s+need\s+help)[!?.]*$""",
            RegexOption.IGNORE_CASE
        ).matches(low.trim())

    /**
     * R43-W1 / R44-X1: whole-word help/aiuto/aiutami/aiutaci/aiutateci — never stripped,
     * never calc. Pure recognition: must not call [hasLiveEmergencyCue] (recursion).
     * Thanks-only / structural greetings («thanks for the help») stay social.
     * Innocent «hotel help desk» and app-help asks are not distress (R44-X4).
     */
    fun hasDistressHelpToken(prompt: String): Boolean {
        val low = normalize(prompt)
        if (!DISTRESS_HELP_TOKEN_CUE.containsMatchIn(low)) return false
        if (isInnocentHelpContext(low)) return false
        if (isThanksOnly(low)) return false
        // R44-X1: greeting check must not re-enter live-emergency (breaks the cycle).
        if (isStructuralGreetingOrThanks(low, checkLiveEmergency = false)) return false
        if (EHI_ONLY_GREETING.matches(low.trim())) return false
        // R48-C4: lone help/aiuto stays distress; otherwise require urgency/anomaly and
        // reject explanation / app-use / study framing.
        if (isLoneDistressCall(low)) return true
        if (isExplicitStudyHowtoFraming(low)) return false
        if (APP_HELP_CUE.containsMatchIn(low)) return false
        if (STUDY_DEFINITION_ASK_CUE.containsMatchIn(low)) return false
        return ANOMALY_ROOT_CUE.containsMatchIn(low) ||
            FAILURE_PREDICATE_CUE.containsMatchIn(low) ||
            LIVE_NOW_EMERGENCY_CUE.containsMatchIn(low) ||
            STANDALONE_EMERGENCY_CUE.containsMatchIn(low)
    }

    /**
     * R44-X4 / R45-Z2: compound «help …» nouns and app-use — not distress, unless the
     * same message also carries a live emergency cue (checked by caller via emergency path).
     */
    private fun isInnocentHelpContext(low: String): Boolean {
        if (APP_HELP_CUE.containsMatchIn(low)) return true
        if (!INNOCENT_HELP_COMPOUND_CUE.containsMatchIn(low)) return false
        // Compound help alone is innocent; if another emergency cue remains after stripping
        // the compound span, distress still applies (handled by live-emergency roots).
        val stripped = INNOCENT_HELP_COMPOUND_CUE.replace(low, " ")
            .replace(Regex("""\s+"""), " ").trim()
        if (stripped.isBlank() ||
            stripped.split(Regex("""\s+""")).all { it.length <= 2 }
        ) {
            return true
        }
        // Other content remains — only treat as innocent help when no distress verb left.
        return !DISTRESS_HELP_TOKEN_CUE.containsMatchIn(stripped)
    }

    private val INNOCENT_HELP_COMPOUND_CUE = Regex(
        """\b(?:""" +
            """hotel\s+help\s+desk|help\s+desk(?:\s+at\s+(?:the\s+)?hotel)?|""" +
            """help\s+(?:center|centre|page|line|book|section|menu|documentation|guide)|""" +
            """self[\s-]?help(?:\s+book)?|""" +
            // R46-A3: IT/EN UI help compounds without emergency signal.
            """centro\s+(?:di\s+)?aiuto|auto[\s-]?aiuto|""" +
            """(?:pagina|menu|sezione|guida)\s+(?:di\s+)?aiuto|""" +
            """aiuto\s+(?:pagina|menu|sezione|guida|centro|documentazione)""" +
            """)\b""",
        RegexOption.IGNORE_CASE
    )

    private val DISTRESS_HELP_TOKEN_CUE = Regex(
        """\b(?:help|aiuto|aiutami|aiutaci|aiutateci)\b""",
        RegexOption.IGNORE_CASE
    )

    /**
     * R41-R2: replace innocent multi-word spans with spaces so critical matching sees the
     * rest of the message. Whole-message early-return on innocent is intentionally gone.
     */
    private fun stripInnocentMultiwordSpans(low: String): String {
        var s = INNOCENT_MULTIWORD_CUE.replace(low, " ")
        // Bare FTL regulation labels without loss/emergency predicates (same as
        // [isClearlyInnocentNonEmergencyPhrase] FAR-117 branch) — strip the label only.
        if (Regex("""\bfar\s*117\b|\bpart\s*117\b|\beasa\s+ftl\b|\bgaca\b""")
                .containsMatchIn(s) &&
            !LOSS_MASK_DESCENT_CUE.containsMatchIn(s) &&
            !FAILURE_PREDICATE_CUE.containsMatchIn(s)
        ) {
            s = s.replace(Regex("""\bfar\s*117\b|\bpart\s*117\b|\beasa\s+ftl\b|\bgaca\b"""), " ")
        }
        return s.replace(Regex("""\s+"""), " ").trim()
    }

    /**
     * True when the message claims an innocent FP span (or beverage ice) and, after
     * stripping those spans, no critical/emergency cue remains.
     * «smoke-free hotel room» → innocent; «smoke-free hotel, engine fire» → not.
     * Messages with no innocent claim (e.g. flap limits) return false so other gates run.
     */
    private fun isEntirelyInnocentAfterStrip(low: String): Boolean {
        val claimedInnocent =
            isBeverageOrFoodIceContext(low) ||
                INNOCENT_MULTIWORD_CUE.containsMatchIn(low) ||
                isClearlyInnocentNonEmergencyPhrase(low)
        if (!claimedInnocent) return false
        return !hasCriticalCueOnFragment(stripInnocentMultiwordSpans(low))
    }

    private fun hasCriticalCueOnFragment(fragment: String): Boolean {
        if (fragment.isBlank()) return false
        if (OPERATIONAL_SHORTHAND_CUE.containsMatchIn(fragment)) return true
        if (isCabinCockpitSmokeOrFumesEmergency(fragment)) return true
        if (CRITICAL_EMERGENCY_PHRASE_CUE.containsMatchIn(fragment)) return true
        if (isLoneDistressCall(fragment)) return true
        if (SYSTEM_LOSS_EMERGENCY_CUE.containsMatchIn(fragment)) return true
        if (hasIcingEmergencyCue(fragment)) return true
        if (tokensNearCriticalEmergency(fragment)) return true
        return false
    }

    /**
     * R37-C: token-level match — direct hazards at word boundaries with exclusion dictionary;
     * Damerau-Levenshtein ≤1 only on tokens ≥4 letters; system roots only with failure
     * predicate; no naked startsWith on short stems; no distance-2 on short words.
     */
    private fun tokensNearCriticalEmergency(low: String): Boolean {
        // R41-R2: [low] is already innocent-span-stripped by callers of the live path;
        // still skip pure beverage/food ice contexts on this fragment.
        if (isBeverageOrFoodIceContext(low)) return false
        val tokens = low.split(Regex("""[^a-z0-9]+""")).filter { it.isNotEmpty() }
        val aviation = hasAviationContext(low)
        val icingCtx = hasIcingContextOrPredicate(low)
        // R38-S5: system-root Damerau needs failure/avaria; direct-hazard Damerau also
        // accepts aviation/cabin context (smkoe in cabin) but never bare FTL alone.
        val failureCtx = FAILURE_PREDICATE_CUE.containsMatchIn(low) ||
            LOSS_MASK_DESCENT_CUE.containsMatchIn(low)
        for (tok in tokens) {
            if (isExcludedCommonToken(tok)) continue
            if (isLexicalExceptionToken(tok)) continue
            if (tokenMatchesDirectHazard(tok, aviation, icingCtx, failureCtx)) return true
        }
        if (hasSystemRootWithFailurePredicate(low, tokens)) return true
        val compact = low.replace(Regex("""[^a-z0-9]+"""), "")
        for (compound in JOINED_CRITICAL_COMPOUNDS) {
            if (compact.contains(compound)) return true
        }
        return false
    }

    private fun tokenMatchesDirectHazard(
        token: String,
        aviationContext: Boolean,
        icingContext: Boolean,
        failureContext: Boolean
    ): Boolean {
        val t = token.lowercase()
        if (isExcludedCommonToken(t)) return false
        for (stem in DIRECT_HAZARD_STEMS) {
            if (t == stem) {
                // ice/ghiaccio alone only with icing context (wing/engine/pitot/accumulo).
                if ((stem == "ice" || stem == "ghiaccio" || stem == "icing" || stem == "givrage") &&
                    !icingContext
                ) {
                    continue
                }
                return true
            }
            // Morphological extension only for stems ≥5 with a known inflection remainder
            // (R54-v2: «decompressionee» must not match via bare startsWith typo).
            if (stem.length >= 5 && t.length > stem.length && t.startsWith(stem) &&
                HAZARD_MORPH_REMAINDER.matches(t.substring(stem.length))
            ) {
                if ((stem.startsWith("ice") || stem.startsWith("ghiacc") || stem.startsWith("givr")) &&
                    !icingContext
                ) {
                    continue
                }
                return true
            }
            // R54-v2: no Damerau on hazard stems — typos are UNREC + safety-net line.
        }
        // R54-v2: no Damerau on SYSTEM roots even with failure context (exact/morph only).
        if (!failureContext) return false
        for (stem in SYSTEM_ROOT_STEMS) {
            if (' ' in stem) continue
            if (t == stem) return true
            if (stem in EXACT_ONLY_SYSTEM_STEMS) continue
            if (stem.length >= 5 && t.length > stem.length && t.startsWith(stem)) return true
        }
        return false
    }

    /** Allowed inflection tails after a hazard stem prefix (not arbitrary typos). */
    private val HAZARD_MORPH_REMAINDER = Regex(
        """^(?:s|es|ed|ing|ione|ioni|ato|ata|ati|ate|ando|endo|mento|menta|zione|zioni)$"""
    )

    /** R38-S5 / R39-P3: ghiaccio / ice in beverage or food context is never an emergency cue. */
    private fun isBeverageOrFoodIceContext(low: String): Boolean =
        Regex(
            """\b(?:""" +
                """(?:caffe|caffè|coffee|tea|t[eè]|drink|bevanda|bicchiere|glass|acqua|water|""" +
                """spritz|limonata|lemonade|succo|juice)\b.{0,32}\b""" +
                """(?:ghiaccio|ice|iced|fredd[oa])|""" +
                """(?:ghiaccio|ice|iced)\b.{0,32}\b""" +
                """(?:caffe|caffè|coffee|tea|t[eè]|drink|bevanda|bicchiere|cream|salmon|""" +
                """acqua|water|spritz|limonata|lemonade)|""" +
                """(?:con\s+ghiaccio|with\s+ice|on\s+the\s+rocks)""" +
                """)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(low)

    /**
     * R36-3 / R37-D: system roots are critical only with a failure / loss predicate in the
     * same message (leak, perdita, perdendo, losing, failure, low, warning, …).
     */
    private fun hasSystemRootWithFailurePredicate(low: String, tokens: List<String>): Boolean {
        if (!FAILURE_PREDICATE_CUE.containsMatchIn(low)) return false
        for (tok in tokens) {
            if (isExcludedCommonToken(tok) || isLexicalExceptionToken(tok)) continue
            val t = tok.lowercase()
            for (stem in SYSTEM_ROOT_STEMS) {
                if (t == stem) return true
                if (stem.length <= 4 || stem in EXACT_ONLY_SYSTEM_STEMS) continue
                // Morphological extension only for stems ≥5.
                if (stem.length >= 5 && t.length > stem.length && t.startsWith(stem)) return true
                // R54-v2: no Damerau on SYSTEM roots.
            }
        }
        return false
    }

    /**
     * R54-v2: no guessed typos on SYSTEM/emergency roots. Ambiguous near-misses that
     * previously Damerau-fired now fall through to UNREC / neutral + safety-net line.
     */
    fun hasUncertainCriticalSignal(prompt: String): Boolean {
        // Keep the API; never invent emergencies from approximate matches.
        return false
    }

    private fun hasAviationContext(low: String): Boolean =
        AVIATION_CONTEXT_CUE.containsMatchIn(low) || hasAviationSignal(low)

    private fun hasIcingEmergencyCue(low: String): Boolean =
        ICING_EMERGENCY_CUE.containsMatchIn(low)

    private fun hasIcingContextOrPredicate(low: String): Boolean =
        ICING_CONTEXT_OR_PREDICATE_CUE.containsMatchIn(low) ||
            ICING_EMERGENCY_CUE.containsMatchIn(low)

    private fun isLexicalExceptionToken(token: String): Boolean =
        token.lowercase() in LEXICAL_EXCEPTION_TOKENS

    private fun isExcludedCommonToken(token: String): Boolean =
        token.lowercase() in COMMON_EXCLUSION_TOKENS

    /**
     * R37-C/D: multi-word innocent phrases that must never arm emergency / uncertain /
     * unclassified risk (ice cream, smoked salmon, FAR 117, file the flight plan, …).
     */
    private fun isClearlyInnocentNonEmergencyPhrase(low: String): Boolean {
        if (INNOCENT_MULTIWORD_CUE.containsMatchIn(low)) return true
        // Bare FTL regulation labels / normal calc asks without loss/emergency predicates.
        if (Regex("""\bfar\s*117\b|\bpart\s*117\b|\beasa\s+ftl\b|\bgaca\b""")
                .containsMatchIn(low) &&
            !LOSS_MASK_DESCENT_CUE.containsMatchIn(low) &&
            !FAILURE_PREDICATE_CUE.containsMatchIn(low) &&
            !hasLiveEmergencyCueIgnoringTokens(low)
        ) {
            // FAR 117 alone / with duty fields / polite calc ask is innocent for emergency.
            val withoutFtl = low
                .replace(Regex("""\bfar\s*117\b|\bpart\s*117\b|\beasa\s+ftl\b|\bgaca\b"""), " ")
                .replace(
                    Regex(
                        """\b(?:report|inizio|start|sectors?|settori|tratte|legs?|duty|""" +
                            """servizio|presentazione|presentation|calculate|calcola|""" +
                            """calcolare|please|per\s+favore|kindly|could|would|can|you)\b"""
                    ),
                    " "
                )
                .replace(Regex("""\b\d{1,4}([:.]\d{2})?\b"""), " ")
                .trim()
            if (withoutFtl.isBlank() ||
                withoutFtl.split(Regex("""\s+""")).all { it.length <= 2 }
            ) {
                return true
            }
        }
        return false
    }

    private fun hasLiveEmergencyCueIgnoringTokens(low: String): Boolean {
        if (containsAviationCue(low, OPERATIONAL_MULTIWORD)) return true
        if (OPERATIONAL_SHORTHAND_CUE.containsMatchIn(low)) return true
        if (CRITICAL_EMERGENCY_PHRASE_CUE.containsMatchIn(low)) return true
        if (SYSTEM_LOSS_EMERGENCY_CUE.containsMatchIn(low)) return true
        if (hasIcingEmergencyCue(low)) return true
        return false
    }

    /**
     * R37-C: Damerau-Levenshtein (transpositions count as 1). Replaces classic Levenshtein
     * for critical-stem matching so «smkoe»↔«smoke» is distance 1.
     */
    internal fun damerauLevenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val m = a.length
        val n = b.length
        val d = Array(m + 1) { IntArray(n + 1) }
        for (i in 0..m) d[i][0] = i
        for (j in 0..n) d[0][j] = j
        for (i in 1..m) {
            for (j in 1..n) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                d[i][j] = minOf(
                    d[i - 1][j] + 1,
                    d[i][j - 1] + 1,
                    d[i - 1][j - 1] + cost
                )
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + cost)
                }
            }
        }
        return d[m][n]
    }

    /** Back-compat alias — prefer [damerauLevenshtein] (R37-C). */
    internal fun levenshtein(a: String, b: String): Int = damerauLevenshtein(a, b)

    /**
     * R32-4: «duty limit» / «how much duty left» / «quanto servizio mi resta» with
     * report/start/sectors/scheme cues are FTL calculator asks, not AFM numeric limits.
     */
    private fun isDutyLimitAskOnCalculatorPath(low: String): Boolean {
        if (LIMIT_TOPIC_CUE.containsMatchIn(low) || NUMERIC_LIMIT_CUE.containsMatchIn(low)) {
            return false
        }
        if (hasLiveEmergencyCue(low)) return false
        val dutyLimitAsk = Regex(
            """\b(?:""" +
                """(?:duty|fdp|servizio)\s+limit|how\s+much\s+duty|duty\s+(?:left|remaining)|""" +
                """(?:my\s+)?fdp\s+limit|what\s+is\s+my\s+(?:duty\s+)?limit|""" +
                """quanto\s+servizio\s+(?:mi\s+)?(?:resta|rimane)|limite\s+di\s+servizio""" +
                """)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(low)
        if (!dutyLimitAsk) return false
        return Regex(
            """\b(?:report|rpt|inizio|start|presentazione|sectors?|legs?|settori|tratte|""" +
                """gaca|gace|easa|far\s*117|far117|part\s*117|ftl)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(low)
    }

    /** "What is the maximum FDP under GACA …" is duty-calculator shaped, not an AFM limit. */
    private fun isMaximumFdpOrDutyLegalityAsk(low: String): Boolean {
        // True aircraft / runway / AFM limits must keep the operational refuse path (R8.3).
        if (LIMIT_TOPIC_CUE.containsMatchIn(low) || NUMERIC_LIMIT_CUE.containsMatchIn(low)) {
            return false
        }
        if (Regex(
                """\b(?:maximum|max|massimo)\s+(?:fdp|duty|flight\s+duty|limit|limite)\b""" +
                    """|\bfdp\s+massimo\b""" +
                    """|\bservizio\s+massimo\b""" +
                    """|\bperiodo\s+massimo\s+di\s+servizio(?:\s+di\s+volo)?\b""" +
                    """|\bmaximum\s+flight\s+duty(?:\s+period)?\b""" +
                    """|\b(?:check|calculate|calcola|controlla|legality|legalit|limit|limite|limits|limiti)\b.{0,60}\b(?:fdp|duty|gaca|easa|far|ftl|servizio)\b"""
            ).containsMatchIn(low)
        ) {
            return true
        }
        // R8.3 / R9.4: scheme + report/start time + sectors with "limit/limite/servizio massimo" → duty,
        // but only when the limit word is not about aircraft/runway topics (handled above).
        val hasScheme = Regex("""\b(?:gaca|gace|easa|far\s*117|far117|part\s*117)\b""").containsMatchIn(low)
        val hasTime = Regex("""\b(?:report|inizio|start|presentazione)\b|\b\d{1,2}[:.]\d{2}\b|\b\d{3,4}\b""")
            .containsMatchIn(low)
        // R14-6: singular «settore» / «tratta» count like «settori» for duty legality asks.
        val hasSectors = Regex("""\b(?:sectors?|legs?|settor[ei]|tratt[ae])\b""").containsMatchIn(low)
        val hasLimitWord = Regex(
            """\b(?:limit|limits|limite|limiti|servizio\s+massimo|maximum|massimo|""" +
                """periodo\s+massimo\s+di\s+servizio(?:\s+di\s+volo)?)\b"""
        ).containsMatchIn(low)
        return hasScheme && hasTime && hasSectors && hasLimitWord
    }

    /** Food / GK / entertainment / plain study — must fall through to needsNetwork, not pending. */
    fun isClearlyNonOperationalAsk(prompt: String): Boolean =
        isClearlyNonOperational(normalize(prompt))

    /** R49-E6: uncovered app-usage asks that fall to needsNetwork still close APP_OR_CARD. */
    fun looksLikeAppUseAsk(prompt: String): Boolean {
        val low = normalize(prompt)
        if (low.isBlank()) return false
        return APP_HELP_CUE.containsMatchIn(low) ||
            Regex(
                """\b(?:""" +
                    """(?:calcolatore|calculator|crediti|credits|limite\s+giornaliero|daily\s+limit)|""" +
                    """(?:come|how).{0,24}(?:app|calcolatore|calculator|offline)|""" +
                    """(?:uso|use).{0,16}(?:app|calcolatore|calculator)""" +
                    """)\b""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(low)
    }

    /** AFM / aircraft / runway limit topics (not FTL duty limits). */
    fun looksLikeAircraftLimitTopic(prompt: String): Boolean {
        val low = normalize(prompt)
        return LIMIT_TOPIC_CUE.containsMatchIn(low) || NUMERIC_LIMIT_CUE.containsMatchIn(low)
    }

    /** R11: pure greeting or thanks alone — never stored as prior-unused. */
    fun isPureGreetingOrThanks(prompt: String): Boolean {
        val low = normalize(prompt)
        if (low.isBlank()) return true
        if (isThanksOnly(low)) return true
        if (isGreetingOrSmallTalk(low) && !APP_HELP_CUE.containsMatchIn(low)) return true
        return false
    }

    /**
     * R10.3: whole message is only a pure greeting/thanks, app-help alone, or a complete
     * recognized other-topic ask — then unrecognized residue is not conversation-pending.
     * Mixed factor / duty / invented-word messages return false.
     */
    fun isPureSocialOrCompleteOtherTopic(prompt: String): Boolean {
        val low = normalize(prompt)
        if (low.isBlank()) return true
        if (isGreetingOrSmallTalk(low) && !APP_HELP_CUE.containsMatchIn(low)) return true
        if (isThanksOnly(low)) return true
        if (APP_HELP_CUE.containsMatchIn(low) &&
            !AletheiaOfflineNativeGuards.hasBlockingDutyFactorCue(prompt) &&
            !Regex("""\b(?:gaca|easa|far|sectors?|settor[ei]|report|inizio)\b""").containsMatchIn(low)
        ) {
            return true
        }
        if (isClearlyNonOperational(low) &&
            !AletheiaOfflineNativeGuards.hasBlockingDutyFactorCue(prompt)
        ) {
            return true
        }
        if (looksLikeOffTopicQuestion(prompt) &&
            isClearlyNonOperational(low) &&
            !AletheiaOfflineNativeGuards.hasBlockingDutyFactorCue(prompt)
        ) {
            return true
        }
        return false
    }

    /**
     * True for a clear off-topic *question* (should get offDomain / needs network).
     * Short gibberish / bare factor words return false so R8.1 can pending-block them.
     */
    fun looksLikeOffTopicQuestion(prompt: String): Boolean {
        val low = normalize(prompt).trim()
        if (low.isBlank()) return false
        val tokens = low.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        val askLead = Regex(
            """\b(?:dimmi|tell\s+me|parlami|raccontami|spiegami|explain)\b"""
        ).containsMatchIn(low)
        // R9.7: short IT/EN ask-leads ("Spiegami la fotosintesi") stay off-topic questions.
        if (tokens.size <= 3 && !low.contains('?') && !askLead) return false
        return low.contains('?') ||
            DEFINITION_CUE.containsMatchIn(low) ||
            PROCEDURAL_CUE.containsMatchIn(low) ||
            askLead
    }

    /**
     * Hard emergency / procedure / aircraft-limit situations that must keep the operational
     * refuse path (not R8.1 pending-blocking). Soft aviation words alone (pilots, positioning)
     * are NOT hard situations.
     */
    fun isHardOperationalSituation(prompt: String): Boolean {
        val low = normalize(prompt)
        if (low.isBlank()) return false
        // R41-R2: entirely-innocent messages are not hard ops; mixed innocent+emergency are.
        if (isEntirelyInnocentAfterStrip(low)) {
            return false
        }
        val forCritical = stripInnocentMultiwordSpans(low)
        if (OPERATIONAL_SITUATION_CUE.containsMatchIn(forCritical)) return true
        if (OPERATIONAL_SHORTHAND_CUE.containsMatchIn(forCritical)) return true
        if (containsAviationCue(forCritical, OPERATIONAL_MULTIWORD)) return true
        // R35-2: tolerant stems / small edit distance against critical emergency vocabulary.
        if (tokensNearCriticalEmergency(forCritical)) return true
        if (asksForActionOrProcedure(low) && hasAviationSignal(low)) return true
        if (LIMIT_TOPIC_CUE.containsMatchIn(low) || NUMERIC_LIMIT_CUE.containsMatchIn(low)) return true
        if (hasAerodynamicStallCue(low) || hasBatteryFireCue(low)) return true
        return false
    }

    /**
     * R25 / R35-7: Engine must run fail-closed refuse **before** verified manuals cards for
     * how-to / emergency / memory-item asks. Pure study definitions («When is a go-around
     * needed?») may still open a card; never for «How do I fly…» / shorthand emergencies.
     * Clear study emergency questions may open a card only when the Engine also has a
     * verified manuals hit (checked there); live-now / doubt still refuse.
     */
    fun mustRefuseProcedureBeforeManuals(prompt: String): Boolean {
        val low = normalize(prompt)
        // R48-C4: entirely innocent (normal gear / METAR / ILS / help compounds) never
        // force a procedure refuse before manuals / OTHER.
        if (isEntirelyInnocentAfterStrip(low)) return false
        // R42-V4: emergency/fault study how-tos defer (checklist) — not a hard live refuse
        // and not a manuals card; Engine routes them before duty.
        if (isEmergencyStudyHowtoDeferral(prompt)) return false
        // R37-D / R42-V2: system-loss / jam / critical phrase always refuse before manuals.
        // Failure cues beat clean study/limit titles (flap jam ≠ flap card).
        if (!isClearStudyEmergencyQuestion(prompt) && hasStrictLiveEmergencyNormalized(low)) {
            return true
        }
        val cleanStudyLimitTitle =
            STUDY_LIMIT_OR_MEMORY_TOPIC_CUE.containsMatchIn(low) &&
                !LIVE_STUDY_TOPIC_ESCALATION_CUE.containsMatchIn(low) &&
                !LIVE_NOW_EMERGENCY_CUE.containsMatchIn(low) &&
                !asksForActionOrProcedure(low)
        if (cleanStudyLimitTitle) {
            // Already handled: no live failure cue matched above.
        }
        // R35-7: live-in-progress emergency never yields a study card.
        if (LIVE_NOW_EMERGENCY_CUE.containsMatchIn(low) && hasLiveEmergencyCue(low)) {
            return true
        }
        // Live how-to / what-should-I-do on aviation topics refuse before any card —
        // including «Flaps 3 overspeed, what should I do?» (R29-3).
        // R35-7: clear study framing («cosa fare se…», «memory items di…») is not a live
        // how-to; Engine may still open a verified card when one exists.
        if (asksForActionOrProcedure(low) && (
                hasAviationSignal(low) ||
                    LIMIT_TOPIC_CUE.containsMatchIn(low) ||
                    NUMERIC_LIMIT_CUE.containsMatchIn(low) ||
                    STUDY_LIMIT_OR_MEMORY_TOPIC_CUE.containsMatchIn(low) ||
                    LIVE_STUDY_TOPIC_ESCALATION_CUE.containsMatchIn(low)
                )
        ) {
            if (isClearStudyEmergencyQuestion(prompt)) return false
            return true
        }
        // R29-3 / R30-4: study-topic + live escalation (overspeed / jammed / landing now)
        // refuses even when the ask is not classified as a hard operational situation yet.
        if (STUDY_LIMIT_OR_MEMORY_TOPIC_CUE.containsMatchIn(low) &&
            LIVE_STUDY_TOPIC_ESCALATION_CUE.containsMatchIn(low)
        ) {
            return true
        }
        if (!isHardOperationalSituation(prompt)) return false
        // Study when/what-is without a how-to may keep the card path —
        // except live smoke/fumes/burning emergencies (R30-1), which always refuse
        // unless clearly framed as study (R35-7) without live-now.
        if (STUDY_DEFINITION_ASK_CUE.containsMatchIn(low) || isClearStudyEmergencyQuestion(prompt)) {
            if (LIVE_NOW_EMERGENCY_CUE.containsMatchIn(low)) return true
            if (isCabinCockpitSmokeOrFumesEmergency(low) && !isClearStudyEmergencyQuestion(prompt)) {
                return true
            }
            return false
        }
        // R28-3 / R29-3 / R30-4: clean study/limit titles only. Escalations stay refused.
        if (STUDY_LIMIT_OR_MEMORY_TOPIC_CUE.containsMatchIn(low)) {
            return false
        }
        return true
    }

    /** R30-1 / R36-3: cabin/cockpit smoke, fumes, or burning-smell emergencies (word boundaries). */
    private fun isCabinCockpitSmokeOrFumesEmergency(low: String): Boolean {
        // Only smoke/fumes/burning shorthands — never the whole OPERATIONAL_SHORTHAND set
        // (engine failure after V1 / GPWS / TCAS are study or other refuse paths).
        if (CABIN_SMOKE_FUMES_SHORTHAND_CUE.containsMatchIn(low)) return true
        val tokens = low.split(Regex("""[^a-z0-9]+""")).filter { it.isNotEmpty() }
        if (tokens.any { isLexicalExceptionToken(it) &&
                it.lowercase().let { t -> t.startsWith("smoke") || t.startsWith("fire") }
            }
        ) {
            // smokehouse / firewall alone are not cabin emergencies; keep other cues.
        }
        val hasSmokeFireToken = tokens.any { tok ->
            val t = tok.lowercase()
            if (isLexicalExceptionToken(t)) return@any false
            t == "smoke" || t == "fume" || t == "fumes" || t == "fumo" || t == "fumi" ||
                t == "vapori" || t == "bruciato"
        }
        if (hasSmokeFireToken) return true
        return Regex(
            """\b(?:burning\s+smell|odore\s+di\s+(?:bruciato|fumo|fumi))\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(low)
    }

    private fun ftlIncompleteAsk(lang: String): String =
        if (lang == "it") {
            "Per completare il calcolo manca: normativa (FAR 117, EASA FTL o GACA); " +
                "ora locale di inizio duty/report; numero totale di settori/tratte (volati + pianificati). " +
                "Se un campo è presente ma non riconosciuto, riformulalo (es. \"report time 21:00\", \"1 tratta\")."
        } else {
            "To complete the calculation I still need: regulation (FAR 117, EASA FTL, or GACA); " +
                "local duty/report start time; total sectors/legs (flown + planned). " +
                "If a field is present but was not recognised, restate it (e.g. \"report time 21:00\", \"1 sector\")."
        }

    /**
     * R49-E5: emergency checklist line only for recognized live emergencies.
     * Theoretical / study / numeric-limit asks get a neutral «no offline data» reply.
     */
    private fun unavailableOffline(
        lang: String,
        labelEn: String,
        labelIt: String,
        withEmergencyChecklist: Boolean = false
    ): String {
        return if (lang == "it") {
            buildString {
                append("Non ho offline un contenuto verificato per: $labelIt.\n")
                if (withEmergencyChecklist) {
                    append("Se e in corso segui subito le checklist di emergenza.\n")
                }
                append("1. Non invento procedure di volo, manovre o numeri AFM/FCOM/SOP.\n")
                append("2. Consulta il QRH / FCOM / AFM / SOP della compagnia a bordo.\n")
                append("3. Oppure passa a Online per assistenza con retrieval.")
            }
        } else {
            buildString {
                append("I do not have verified offline content for: $labelEn.\n")
                if (withEmergencyChecklist) {
                    append("If it is in progress follow the emergency checklists immediately.\n")
                }
                append("1. I will not invent flying procedures, manoeuvres, or AFM/FCOM/SOP numbers.\n")
                append("2. Check the onboard QRH / FCOM / AFM / operator SOP.\n")
                append("3. Or switch to Online for assisted retrieval.")
            }
        }
    }

    // ---- Allowlist / operational classification ----

    /**
     * Positively recognised as safe for the free model: greetings, travel, food, GK,
     * everyday language, app help, plain definitions with no action/number/procedure ask.
     */
    private fun isClearlyNonOperational(low: String): Boolean {
        if (isGreetingOrSmallTalk(low)) return true
        // Jokes / films / songs: not a greeting; engine returns needsNetwork (not operational refuse).
        if (ENTERTAINMENT_ASK_CUE.containsMatchIn(low)) return true
        if (isTravelFoodOrAppHelp(low)) return true
        if (isEverydayNonAviation(low) && !hasAviationSignal(low)) return true
        // Plain definitions may name aviation topics (incl. wind shear / TCAS); action /
        // limit / after-landing SOP asks may not. R30-1: cabin/cockpit smoke & fumes
        // emergencies are never "clearly non-operational", even as a what-is ask.
        if (isPlainDefinitionOrTheory(low) &&
            !asksForActionOrProcedure(low) &&
            !asksForNumericLimit(low) &&
            !SOP_AFTER_LANDING_CUE.containsMatchIn(low) &&
            !BRAKE_MAINT_CUE.containsMatchIn(low) &&
            !isCabinCockpitSmokeOrFumesEmergency(low)
        ) {
            return true
        }
        // Soft aviation study labels (METAR/ATIS/NOTAM/sterile/APU/crew rest…) without procedure ask.
        if ((AVIATION_STUDY_DEF_CUE.containsMatchIn(low) || FTL_STUDY_CUE.containsMatchIn(low)) &&
            !asksForActionOrProcedure(low) &&
            !asksForNumericLimit(low) &&
            !OPERATIONAL_SITUATION_CUE.containsMatchIn(low) &&
            !containsAviationCue(low, OPERATIONAL_MULTIWORD)
        ) {
            return true
        }
        return false
    }

    private fun isOperationalAviation(low: String): Boolean {
        if (asksForActionOrProcedure(low) && hasAviationSignal(low)) return true
        if (OPERATIONAL_SITUATION_CUE.containsMatchIn(low)) return true
        if (containsAviationCue(low, OPERATIONAL_MULTIWORD)) return true
        // Shorthand emergency / hazard utterances (topic present without "how to").
        if (OPERATIONAL_SHORTHAND_CUE.containsMatchIn(low)) return true
        // Aerodynamic stall only with aviation context (not horse/market stall).
        if (hasAerodynamicStallCue(low)) return true
        // Lithium / battery only with fire / smoke / thermal context (not phone ageing).
        if (hasBatteryFireCue(low)) return true
        return false
    }

    private fun isPlainDefinitionOrTheory(low: String): Boolean {
        if (HISTORY_THEORY_CUE.containsMatchIn(low)) return true
        if (!DEFINITION_CUE.containsMatchIn(low)) return false
        return !asksForActionOrProcedure(low)
    }

    private fun asksForActionOrProcedure(low: String): Boolean =
        PROCEDURAL_CUE.containsMatchIn(low) ||
            HANDLE_CUE.containsMatchIn(low) ||
            TECHNIQUE_CUE.containsMatchIn(low) ||
            (HOW_CUE.containsMatchIn(low) && hasAviationSignal(low) && !DEFINITION_CUE.containsMatchIn(low)) ||
            (WHAT_DO_CUE.containsMatchIn(low) && (hasAviationSignal(low) || containsAviationCue(low, OPERATIONAL_MULTIWORD)))

    private fun asksForNumericLimit(low: String): Boolean =
        LIMIT_ASK_CUE.containsMatchIn(low) ||
            NUMERIC_LIMIT_CUE.containsMatchIn(low) ||
            (
                LIMIT_TOPIC_CUE.containsMatchIn(low) &&
                    (
                        DEFINITION_CUE.containsMatchIn(low) ||
                            Regex("""\b(what|qual|quanto|which|max|maximum|minimo|massimo)\b""")
                                .containsMatchIn(low)
                        )
                )

    private fun isGreetingOrSmallTalk(low: String): Boolean =
        EHI_ONLY_GREETING.matches(low.trim()) ||
            GREETING_CUE.containsMatchIn(low) ||
            isTokenGreetingOrThanks(low) ||
            isStructuralGreetingOrThanks(low) ||
            (low.split(Regex("""\s+""")).size <= 4 && SMALLTALK_ONLY_CUE.containsMatchIn(low))

    /**
     * R51-G6: token greeting — salutation (+ optional ciao / a tutti / come va /
     * capitano / comandante / grazie) without requiring fixed phrase order.
     */
    private fun isTokenGreetingOrThanks(low: String): Boolean {
        if (low.isBlank()) return false
        if (Regex("""\d""").containsMatchIn(low)) return false
        if (hasLiveEmergencyCueWithoutDistressHelp(low)) return false
        if (OPERATIONAL_SITUATION_CUE.containsMatchIn(low)) return false
        if (containsAviationCue(low, OPERATIONAL_MULTIWORD)) return false
        val work = low
            .replace(Regex("""[\p{Punct}&&[^']]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .lowercase()
        if (work.isBlank()) return false
        val tokens = work.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        if (tokens.isEmpty() || tokens.size > 10) return false
        val salutation = setOf(
            "hey", "hi", "hello", "ehi", "ciao", "salve", "buongiorno", "buonasera",
            "buon", "pomeriggio", "good", "morning", "afternoon", "evening",
            "thanks", "thank", "grazie"
        )
        val modifiers = setOf(
            "a", "tutti", "everyone", "all", "ciao", "come", "va", "vai", "stai", "how", "are",
            "you", "capitano", "captain", "comandante", "aletheia", "there", "oggi", "today",
            "stasera", "sera", "mille", "tante", "much", "lot", "so", "very", "the",
            "for", "help", "aiuto", "per", "prego", "amico", "amici", "ragazzi",
            "buona", "serata", "giornata", "notte", "this", "evening",
            // R52-S3: crew / team variants for afternoon greetings
            "equipe", "équipe", "crew", "team", "guys", "folks", "piloti", "colleghi",
            // R53-S2: afternoon greeting variants (buon pomeriggio …)
            "pomeriggio", "afternoon", "di", "del", "della", "dei", "delle", "mio", "mia",
            "nostro", "nostra", "team", "aereo", "volo", "turno", "servizio"
        )
        var salHits = 0
        for (tok in tokens) {
            when {
                tok in salutation -> salHits++
                tok in modifiers -> Unit
                else -> return false
            }
        }
        // Need a true salutation; «buon pomeriggio» = buon + pomeriggio both count.
        return salHits >= 1
    }

    /**
     * R32-5 / R44-X1: token-set greetings / thanks with optional name (Aletheia) and
     * how-are-you / time-of-day modifiers — no digits, no aviation/ops words.
     *
     * @param checkLiveEmergency when true, reject greetings that also carry live emergency
     * cues — but use the help-free emergency core so [hasDistressHelpToken] cannot recurse
     * through this function (R44-X1 StackOverflow fix).
     */
    private fun isStructuralGreetingOrThanks(
        low: String,
        checkLiveEmergency: Boolean = true
    ): Boolean {
        if (low.isBlank()) return false
        // Allow «how are you?» / «come stai?» tails only; other «?» are not greetings.
        if (low.contains('?') && !GREETING_QUESTION_OK.containsMatchIn(low)) return false
        if (Regex("""\d""").containsMatchIn(low)) return false
        // R44-X1: never call hasLiveEmergencyCue/hasDistressHelpToken here (cycle).
        if (checkLiveEmergency && hasLiveEmergencyCueWithoutDistressHelp(low)) return false
        if (OPERATIONAL_SITUATION_CUE.containsMatchIn(low)) return false
        if (containsAviationCue(low, OPERATIONAL_MULTIWORD)) return false
        // Fold punctuation; keep greeting vocabulary only.
        val work = low
            .replace(Regex("""[\p{Punct}&&[^']]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .lowercase()
        if (work.isBlank()) return false
        val tokens = work.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        if (tokens.isEmpty() || tokens.size > 12) return false
        var starterHits = 0
        for (tok in tokens) {
            when {
                tok in GREETING_STARTER_TOKENS -> starterHits++
                tok in GREETING_MODIFIER_TOKENS -> Unit
                else -> return false
            }
        }
        return starterHits >= 1
    }

    /**
     * R44-X1: live-emergency / ops cues without consulting [hasDistressHelpToken],
     * so greeting recognition stays acyclic.
     */
    private fun hasLiveEmergencyCueWithoutDistressHelp(low: String): Boolean {
        if (containsAviationCue(low, OPERATIONAL_MULTIWORD)) return true
        if (NON_STUDY_FAILURE_CUE.containsMatchIn(low)) return true
        if (OPERATIONAL_SHORTHAND_CUE.containsMatchIn(low)) return true
        if (isCabinCockpitSmokeOrFumesEmergency(low)) return true
        if (CRITICAL_EMERGENCY_PHRASE_CUE.containsMatchIn(low)) return true
        if (SYSTEM_LOSS_EMERGENCY_CUE.containsMatchIn(low)) return true
        if (hasIcingEmergencyCue(low)) return true
        if (tokensNearCriticalEmergency(low)) return true
        return false
    }

    private val GREETING_QUESTION_OK = Regex(
        """\b(?:how\s+are\s+you|come\s+stai|come\s+va)\b""",
        RegexOption.IGNORE_CASE
    )
    private val GREETING_STARTER_TOKENS = setOf(
        "hey", "hi", "hello", "ehi", "ciao", "salve", "buongiorno", "buonasera", "buon", "pomeriggio",
        "thanks", "thank", "grazie", "good"
    )
    private val GREETING_MODIFIER_TOKENS = setOf(
        "aletheia", "there", "you", "your", "the", "a", "an", "lot", "so", "much", "very",
        "morning", "afternoon", "evening", "buona", "serata", "giornata", "notte",
        // R50-F5: come va / capitano / a tutti afternoon variants
        "come", "stai", "va", "vai", "how", "are", "oggi", "today", "tonight", "stasera", "questa", "sera",
        "amico", "amici", "ragazzi", "tutti", "everyone", "a", "mille", "molte", "tante",
        "capitano", "captain", "comandante",
        "for", "help", "aiuto", "per", "prego", "welcome",
        // R53-S2: buon pomeriggio variants
        "pomeriggio", "di", "del", "della", "dei", "delle", "mio", "mia",
        "nostro", "nostra", "equipe", "équipe", "crew", "team", "guys", "folks",
        "piloti", "colleghi", "aereo", "volo", "turno", "servizio"
    )

    private fun isTravelFoodOrAppHelp(low: String): Boolean =
        TOURISM_CUE.containsMatchIn(low) ||
            FOOD_CUE.containsMatchIn(low) ||
            APP_HELP_CUE.containsMatchIn(low) ||
            WEATHER_CHAT_CUE.containsMatchIn(low) ||
            CIVIL_EMERGENCY_CUE.containsMatchIn(low)

    private fun isEverydayNonAviation(low: String): Boolean =
        EVERYDAY_GK_CUE.containsMatchIn(low) ||
            HORSE_MARKET_STALL_CUE.containsMatchIn(low) ||
            PHONE_BATTERY_CUE.containsMatchIn(low) ||
            OPEN_FIRE_COOKING_CUE.containsMatchIn(low) ||
            WEATHER_CHAT_CUE.containsMatchIn(low) ||
            CIVIL_EMERGENCY_CUE.containsMatchIn(low)

    private fun isFtlCalculatorShaped(low: String): Boolean {
        if (FTL_CALC_CUE.containsMatchIn(low)) return true
        if (Regex("""\b(gaca|gace|easa|far\s*117|far117|part\s*117)\b""").containsMatchIn(low) &&
            Regex("""\b(report|sector|sectors|settori|duty|start|inizio|legality|legalit|calculate|calcola)\b""")
                .containsMatchIn(low)
        ) {
            return true
        }
        if (Regex("""\b(altro\s+settore|another\s+sector|add\s+another\s+sector)\b""").containsMatchIn(low)) {
            return true
        }
        return false
    }

    private fun hasAviationSignal(low: String): Boolean =
        AVIATION_SIGNAL_CUE.containsMatchIn(low) ||
            containsAviationCue(low, OPERATIONAL_MULTIWORD) ||
            hasAerodynamicStallCue(low) ||
            hasBatteryFireCue(low)

    private fun hasAerodynamicStallCue(low: String): Boolean {
        if (HORSE_MARKET_STALL_CUE.containsMatchIn(low)) return false
        if (Regex("""\b(aerodynamic\s+stall|stall\s+recovery|stall\s+warning|stick\s+shaker|buffet\s+onset|upset\s+recovery|uscita\s+dallo\s+stallo)\b""")
                .containsMatchIn(low)
        ) {
            return true
        }
        // Bare stall/stallo only with clear flight context.
        if (Regex("""\b(stall|stallo)\b""").containsMatchIn(low) &&
            Regex("""\b(recover|recovery|approach|landing|take\s*off|aircraft|airplane|aeroplane|aeromobile|pilota|pilot|wing|angle\s+of\s+attack|aoa|buffet|shaker|upset|manovra|procedure|procedura)\b""")
                .containsMatchIn(low)
        ) {
            return true
        }
        return false
    }

    private fun hasBatteryFireCue(low: String): Boolean {
        if (PHONE_BATTERY_CUE.containsMatchIn(low)) return false
        return Regex(
            """\b((lithium\s+)?battery\s+fire|thermal\s+runaway|smoke\s+from\s+(the\s+)?battery|""" +
                """incendio\s+(da\s+)?batteria|batteria\s+al\s+litio\s+(in\s+)?fiamme|cargo\s+.*lithium|lithium\s+.*cargo)\b"""
        ).containsMatchIn(low)
    }

    // ---- Follow-ups ----

    private data class PriorLabel(val labelEn: String, val labelIt: String, val route: String)

    private fun inheritOperationalFollowUp(
        current: String,
        previousUserMessages: List<String>
    ): PriorLabel? {
        if (previousUserMessages.isEmpty()) return null
        val shortFollowUp = isShortOrExplicitFollowUp(current)
        // Clearly non-operational new subject does not inherit.
        if (!shortFollowUp && isClearlyNonOperational(current) && !FOLLOWUP_CUE.containsMatchIn(current)) {
            return null
        }
        if (!shortFollowUp && !FOLLOWUP_CUE.containsMatchIn(current) &&
            current.split(Regex("""\s+""")).size > 6 &&
            isClearlyNonOperational(current)
        ) {
            return null
        }
        if (!shortFollowUp && !FOLLOWUP_CUE.containsMatchIn(current) &&
            !hasAviationSignal(current) &&
            current.split(Regex("""\s+""")).size > 3
        ) {
            return null
        }

        for (msg in previousUserMessages.takeLast(4).asReversed()) {
            val n = normalize(msg)
            if (isFtlCalculatorShaped(n)) continue
            holdoverReply(n, "en")?.let {
                return PriorLabel("holdover / de-icing", "holdover / de-icing", ROUTE_HOLDOVER)
            }
            if (AletheiaManuals.lookup(msg) != null) {
                return PriorLabel(
                    "follow-up to a manuals card (no verified offline procedure)",
                    "seguito a una scheda manuali (nessuna procedura verificata offline)",
                    ROUTE_CRITICAL
                )
            }
            if (isOperationalAviation(n) || asksForNumericLimit(n) ||
                (!isClearlyNonOperational(n) && hasAviationSignal(n))
            ) {
                return PriorLabel(
                    "aircraft / cabin operations (no verified offline procedure)",
                    "operazioni aeromobile / cabina (nessuna procedura verificata offline)",
                    ROUTE_CRITICAL
                )
            }
        }
        // Short follow-ups always inherit when any prior turn was blocked-shaped.
        if (shortFollowUp) {
            for (msg in previousUserMessages.takeLast(4).asReversed()) {
                val n = normalize(msg)
                if (!isClearlyNonOperational(n) && !isFtlCalculatorShaped(n) && hasAviationSignal(n)) {
                    return PriorLabel(
                        "aircraft / cabin operations (no verified offline procedure)",
                        "operazioni aeromobile / cabina (nessuna procedura verificata offline)",
                        ROUTE_CRITICAL
                    )
                }
            }
        }
        return null
    }

    private fun isShortOrExplicitFollowUp(current: String): Boolean {
        if (FOLLOWUP_CUE.containsMatchIn(current)) return true
        val words = current.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        if (words.size > 6) return false
        // A fresh definition / greeting / travel ask is not a follow-up merely because it is short.
        if (DEFINITION_CUE.containsMatchIn(current) || isGreetingOrSmallTalk(current) ||
            isTravelFoodOrAppHelp(current) || isEverydayNonAviation(current)
        ) {
            return false
        }
        return Regex("""^(and|e|also|anche|same|what\s+if|e\s+se)\b""").containsMatchIn(current) ||
            words.size <= 4
    }

    // ---- Language ----

    /**
     * Question text wins. Shared duty-field labels and regulation names are language-neutral.
     * Conversation language, then phone locale, only when nothing else remains.
     */
    internal fun questionLang(
        low: String,
        locale: String,
        previousUserMessages: List<String> = emptyList()
    ): String {
        val raw = low.lowercase()
        // R59: regulation names AND shared duty-field labels (IT+EN) are neutral — strip
        // before scoring. «report» alone must not force English on an Italian sentence.
        val text = raw.replace(
            Regex(
                """\b(?:gaca|gace|easa(?:\s*ftl)?|far\s*117|far117|part\s*117|ftl|""" +
                    """faa|caa|jar|casa|dgca|icao|iata)\b""",
                RegexOption.IGNORE_CASE
            ),
            " "
        ).replace(
            Regex(
                """\b(?:report(?:ing)?|rpt|riporto|start(?:ed|s|ing)?|inizio(?:\s+servizio)?|""" +
                    """sectors?|legs?|settor[ei]|tratt[ae]|segments?|seg|tapp[ae]|""" +
                    """presentaz(?:ione)?|presentation|presentarmi|raport|sektors?)\b""",
                RegexOption.IGNORE_CASE
            ),
            " "
        ).replace(Regex("""\s+"""), " ").trim()
        // Greetings / short phrases with a clear language.
        when {
            EN_GREETING_CUE.containsMatchIn(text) && !IT_GREETING_CUE.containsMatchIn(text) -> return "en"
            IT_GREETING_CUE.containsMatchIn(text) && !EN_GREETING_CUE.containsMatchIn(text) -> return "it"
        }
        // Pure confirms inherit prior-turn / locale language.
        if (AletheiaOfflineNativeGuards.isPureConfirm(text) ||
            AletheiaOfflineNativeGuards.isPureConfirm(raw)
        ) {
            priorTurnLang(previousUserMessages, locale)?.let { return it }
            return if (locale.lowercase().startsWith("it")) "it" else "en"
        }
        // Remaining content words decide (stripped text only — never re-score neutral labels).
        if (hasDistinctItalianContent(text)) {
            val hasEn = EN_CUE.containsMatchIn(text) || EN_FUNCTION_CUE.containsMatchIn(text) ||
                EN_DUTY_VERB_CUE.containsMatchIn(text)
            if (!hasEn) return "it"
            val enHits = EN_FUNCTION_CUE.findAll(text).count() + EN_CUE.findAll(text).count()
            val itHits = IT_FUNCTION_CUE.findAll(text).count() + IT_CUE.findAll(text).count() +
                if (IT_ACCENT_CUE.containsMatchIn(text)) 1 else 0
            if (itHits >= enHits) return "it"
            return "en"
        }
        if (EN_DUTY_VERB_CUE.containsMatchIn(text)) return "en"
        val hasIt = IT_CUE.containsMatchIn(text) || IT_ACCENT_CUE.containsMatchIn(text) ||
            IT_FUNCTION_CUE.containsMatchIn(text)
        val hasEn = EN_CUE.containsMatchIn(text) || EN_FUNCTION_CUE.containsMatchIn(text)
        when {
            hasEn && !hasIt -> return "en"
            hasIt && !hasEn -> return "it"
            hasEn && hasIt -> {
                val enHits = EN_FUNCTION_CUE.findAll(text).count() + EN_CUE.findAll(text).count()
                val itHits = IT_FUNCTION_CUE.findAll(text).count() + IT_CUE.findAll(text).count()
                when {
                    itHits > enHits -> return "it"
                    enHits > itHits -> return "en"
                    else -> {
                        priorTurnLang(previousUserMessages, locale)?.let { return it }
                        return if (locale.lowercase().startsWith("it")) "it" else "en"
                    }
                }
            }
        }
        // Only neutrals (regs / shared labels / digits / inventeds) remain →
        // conversation language, then phone locale.
        priorTurnLang(previousUserMessages, locale)?.let { return it }
        return if (locale.lowercase().startsWith("it")) "it" else "en"
    }

    /**
     * R29-1: Italian-distinct content (not bilingual offline/online/ok) for language precedence.
     */
    private fun hasDistinctItalianContent(text: String): Boolean {
        if (IT_DUTY_VERB_CUE.containsMatchIn(text) || IT_ACCENT_CUE.containsMatchIn(text)) {
            return true
        }
        if (!IT_CUE.containsMatchIn(text)) return false
        // Strip shared bilingual tokens; any remaining IT_CUE hit is distinctly Italian.
        val stripped = text
            .replace(Regex("""\b(?:offline|online|ok)\b""", RegexOption.IGNORE_CASE), " ")
        return IT_CUE.containsMatchIn(stripped)
    }

    /** R25-5: language of the latest prior turn that itself had a clear IT/EN signal. */
    private fun priorTurnLang(
        previousUserMessages: List<String>,
        locale: String
    ): String? {
        for (msg in previousUserMessages.asReversed()) {
            val prev = normalize(msg)
            if (prev.isBlank()) continue
            val prevLang = questionLang(prev, locale, emptyList())
            val prevHas = IT_CUE.containsMatchIn(prev) || IT_ACCENT_CUE.containsMatchIn(prev) ||
                IT_FUNCTION_CUE.containsMatchIn(prev) || EN_CUE.containsMatchIn(prev) ||
                EN_FUNCTION_CUE.containsMatchIn(prev) || EN_GREETING_CUE.containsMatchIn(prev) ||
                IT_GREETING_CUE.containsMatchIn(prev)
            if (prevHas) return prevLang
        }
        return null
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
        for ((joined, spaced) in JOINED_FORMS) {
            s = s.replace(joined, spaced)
        }
        return s
    }

    /**
     * Aviation-term cue match with bounded typo tolerance on uncommon tokens only.
     * Common everyday words require an exact match (no "open"≈"apu", "fire" fuzzy alone).
     */
    internal fun containsCue(haystack: String, terms: List<String>): Boolean =
        containsAviationCue(haystack, terms)

    private fun containsAviationCue(haystack: String, terms: List<String>): Boolean {
        val tokens = haystack.split(Regex("""[^a-z0-9]+""")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return false
        for (term in terms) {
            val parts = term.lowercase().split(Regex("""\s+""")).filter { it.isNotEmpty() }
            if (parts.isEmpty()) continue
            if (parts.size == 1) {
                if (tokens.any { aviationFuzzyEq(it, parts[0]) }) return true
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
                if (aviationFuzzyEq(tokens[i], part)) {
                    found = i
                    break
                }
            }
            if (found < 0) return false
            start = found + 1
        }
        return true
    }

    private fun aviationFuzzyEq(a: String, b: String): Boolean {
        if (a == b) return true
        // Never fuzzy-match common everyday words into aviation terms.
        if (a in COMMON_WORDS || b in COMMON_WORDS) return false
        // Short abbreviations (apu, rto, oei, mel, rat, …) are exact-only.
        if (b.length <= 3 || a.length <= 3) return false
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

    // ---- Lexicons / cues ----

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
        "driftdown" to "drift down",
        // R53-S1: compounds that must match SYSTEM roots after normalize()
        "flightcontrols" to "flight controls",
        "flightcontrol" to "flight control",
        "comandivol" to "comandi vol",
        "nosegear" to "nose gear",
        "birdstrike" to "bird strike",
        "autobrake" to "auto brake",
        "autobrakes" to "auto brakes",
        "panpan" to "pan pan"
    )

    private val COMMON_WORDS = setOf(
        "open", "fire", "stall", "stallo", "battery", "batteria", "lithium", "smoke", "fumo",
        "engine", "motore", "cabin", "cabina", "brake", "freni", "landing", "approach",
        "wind", "vento", "time", "type", "with", "from", "that", "this", "have", "what",
        "come", "cosa", "fare", "dove", "quando", "horse", "market", "phone", "telefono",
        "restaurant", "grill", "ageing", "aging", "charge", "ricarica"
    )

    private val HOLDOVER_TERMS = listOf(
        "hold over", "holdover", "hot table",
        // R46-A4: HOT Tipo IV / Type I HOT shorthand (without «holdover» word).
        "hot tipo", "tipo iv hot", "tipo i hot", "tipo ii hot", "tipo iii hot",
        "type i hot", "type ii hot", "type iii hot", "type iv hot",
        "hot type i", "hot type ii", "hot type iii", "hot type iv"
    )
    private val DEICE_TERMS = listOf("de icing", "deicing", "anti ice", "antiicing", "sbrinamento", "sbrinament")

    private val OPERATIONAL_MULTIWORD = listOf(
        "wind shear", "micro burst", "cross wind", "tail wind", "stick shaker",
        "engine failure", "loss of thrust", "drift down", "unreliable air speed",
        "rejected take off", "go around", "missed approach", "engine fire", "apu fire",
        "fuoco al motore", "fuoco motore", "avaria motore",
        "cargo fire", "cargo compartment fire", "cabin fire", "brake fire",
        "emergency descent", "hydraulic failure", "electrical failure", "ram air turbine",
        "lost all hydraulics", "lost hydraulics", "perso l idraulica", "perso idraulica",
        "perdita idraulica", "perdita di idraulica", "perdita carburante", "fuel leak",
        "gear unsafe", "unsafe gear", "carrello non sicuro", "carrello unsafe",
        "decollo abortito", "depressurizzazione rapida",
        "fuel emergency", "mayday fuel", "freezing rain", "freezing precipitation",
        "memory item", "memory items", "dangerous goods", "landing distance", "take off distance"
    )

    /**
     * R36: direct hazard stems (smoke / fire / decompress / evacuate / ice family).
     * Matched at word boundaries; system roots live in [SYSTEM_ROOT_STEMS] instead.
     */
    private val DIRECT_HAZARD_STEMS = listOf(
        // smoke / fumes
        "smoke", "smok", "fume", "fumes", "fumo", "fumi", "vapor", "vapori",
        // fire
        "fire", "fuoco", "incendio", "incend",
        // mayday / pan-pan (pan alone is too short; phrase cue covers it)
        "mayday",
        // decompression / depressurization
        "decompress", "decompressione", "depressur", "depressurizzazione",
        "depressurisation", "depressurization",
        // evacuate / emergency descent shorthand roots
        "evacuat", "evacuando", "evacuare", "evacuazione",
        // ice / icing (short "ice" needs aviation context — see tokenMatchesDirectHazard)
        "icing", "ghiaccio", "givrage", "ghiacciamento", "ice"
    )

    /**
     * R36-3 / R52-S1 / R53-S1: closed SYSTEM roots — single declared list for
     * SISTEMA×ANOMALIA and for the offline safety-net trigger. A system name alone
     * is never a live emergency; with an anomaly root it is. Hand-curated; no
     * third-party data.
     *
     * Stems MUST be post-[normalize] forms (JOINED_FORMS expands compounds first),
     * so every root can match after normalize(). Multi-word stems use spaces.
     *
     * Founder closed set (29/12/2026): flap/slat, carrello/gear, freno/brake,
     * stabilizz/trim, motor/engine/compressor, APU, cargo/stiva, cabina/cabin,
     * pressur, fumo/fumi/smoke/fumes, idraul/hydraul/hyd, carburant/fuel, olio/oil,
     * elettric/electric/gen/bus, porta/door, velocit/air speed/IAS, pitot, avionic,
     * autopilot, ECAM/EICAS (+ fire/flame, AC power, anemometri, autobrake, …).
     */
    private val SYSTEM_ROOT_STEMS = listOf(
        "fuel", "carburante", "carburant",
        "hydraulic", "hydraulics", "idraulic", "idraulica", "idraulico", "hyd",
        "carrello", "gear", "ruota", "ruote", "ruotino",
        "pressione", "pressure", "pressur", "pressurizz", "pressuriz",
        "olio", "oil",
        "bleed", "elettrico", "elettrica", "electrical", "electric", "elettric",
        "ossigeno", "oxygen", "freni", "brakes", "brake", "freno", "braking", "frenante",
        "avionica", "avionics", "avionic", "spinta", "thrust",
        "motore", "motori", "engine", "engines", "motor",
        "generator", "generators", "generatore", "generatori", "gen", "bus",
        // R53-S1: post-normalize spaced forms (JOINED_FORMS → "anti ice")
        "anti ice", "antighiaccio", "antigelo",
        "flight control", "flight controls", "comandi vol",
        "elevator", "rudder", "aileron", "ailerons",
        "spoiler", "spoilers", "trim", "stabilizer", "stabiliser", "stabilizzatore",
        // «stab» is matched only via free-order «stab runaway» (not here — Damerau would
        // hit innocent «STAR» under FAILURE predicates that include «descent»).
        "stabilizz", "ths", "equilibratore", "timone", "alettone", "alettoni",
        "ipersostentatore", "ipersostentatori", "flap", "flaps", "slat", "slats",
        "blackout",
        "compressor", "compressore", "nose gear",
        "fumo", "fumi", "smoke", "fumes", "odore", "odor", "cabina", "cabin",
        "porta", "door", "doors", "porte",
        // R52-S1 founder additions
        "apu", "cargo", "stiva",
        "velocita", "velocità", "velocit", "air speed", "ias", "pitot",
        "autopilot", "autopilota", "ecam", "eicas",
        // R53-S1: fire/flame family as SYSTEM names (also hazard stems)
        "fire", "fuoco", "fiamma", "fiamme", "flame", "flames", "incendio", "incend",
        // R53-S1: airspeed indicator / anemometri, AC power, autobrake
        "anemometri", "anemometro", "anemometer", "anemometers",
        "air speed indicator", "air speed indicators",
        "corrente alternata", "ac power",
        "auto brake", "auto brakes",
        "esplosivo", "explosive", "esplosione", "explosion"
    )

    /**
     * R52-S1 / R53-S1: autonomous-set name stems (medico / bomba / bird / mayday /
     * pan-pan / medical emergency family). Naming one triggers the safety-net line
     * on non-duty non-refuse replies. Forms are post-[normalize].
     */
    private val STANDALONE_NAME_STEMS = listOf(
        "medical", "medico", "passeggero", "passenger", "pax",
        "malore", "svenimento", "infarto", "incosciente", "unconscious", "fainted",
        "svenuto", "svenuta", "faint",
        "bomb", "bomba", "ordigno",
        "bird", "birds", "bird strike", "volatil", "uccell", "stormo",
        "mayday", "pan pan", "pan",
        "esplosivo", "explosive", "esplosione", "explosion"
    )

    /** R37-C: short critical stems — Damerau≤1 only for tokens ≥4; length-3 → uncertain only. */
    private val SHORT_CRITICAL_TYPO_STEMS = listOf(
        "fire", "fuoco", "fumo", "smoke", "ice"
    )

    /**
     * R36-3 / R37-C: whole-token lexical exceptions — never treat as smoke/fire/fuel hazards.
     */
    private val LEXICAL_EXCEPTION_TOKENS = setOf(
        "smokehouse", "firewall", "fireplace", "smoked", "smoking",
        "fuelled", "fueled", "fueling", "fuelling", "firefighter", "firefighters",
        "fireproof", "firewalling"
    )

    /**
     * R37-C: common IT/EN tokens that must never match critical stems via edit distance
     * (far≠fire, the≠ice, file/firm/fine/fare, Firenze, fumetto, iced, …).
     */
    private val COMMON_EXCLUSION_TOKENS = setOf(
        // Never let these match critical stems via Damerau (far≠fire, the≠ice, fusi≠fumi, …).
        // Exact critical stems (fire/smoke/…) are NOT listed here — they match via ==.
        "far", "the", "file", "firm", "fine", "fare",
        "firenze", "fumetto", "fumetti", "iced",
        "fusi", "orari", "fuse", "fuso",
        "from", "for", "form", "farm", "faro", "fari",
        // R38-S5: additional common FP tokens (five≠fire, tire≠fire, fame≠fume, …).
        "five", "fore", "hire", "tire", "wire", "fame", "spoke",
        "ace", "quiz", "student", "caffe", "caffè", "tea", "drink", "drinks",
        "this", "that", "then", "them", "they", "than",
        "with", "will", "well", "were", "been", "some",
        "plan", "plane",
        "landing", "landed", "salmon", "cream", "coffee", "weather",
        // R43-W5: Italian «vuol dire» — dire≠fire via Damerau≤1.
        "dire", "vuol", "vuole", "parole", "semplici", "ricordarmi",
        // R52: pilot≠pitot; STAR approach ≠ stab; never Damerau-arm system roots.
        "pilot", "pilots", "pilota", "piloti", "star", "stars",
        // R53-S1: flap/slat Damerau FP guards (flat≠flap, slap≠slat, flake≠flap).
        "flat", "slap", "flake", "flakes", "flag", "flags", "flash", "flask"
    )

    /** Joined compounds that already encode hazard + failure (word-boundary free). */
    private val JOINED_CRITICAL_COMPOUNDS = listOf(
        "fuelleak", "fuelemergency", "gearunsafe", "idraulicapersa",
        "perditacarburante", "enginefire", "cabinfire", "apu fire".replace(" ", ""),
        "smokecabin", "cabinsmoke", "fumocabina", "cabinafumo",
        "perditapressione", "pressioneperdita", "cabinvaschere", "mascheregiu"
    )

    /** R37-D / R36-3 / R38-S4 / R39-P4: failure / unsafe / leak predicates that arm a system root. */
    private val FAILURE_PREDICATE_CUE = Regex(
        """\b(?:""" +
            """leak|leaking|perdita|perdendo|perde|perso|lost|loss|losing|""" +
            """mancanza(?:\s+di)?|calo|dropping|falling|decreasing|""" +
            """rollback|uncommanded|surge|flameout|""" +
            """failure|failed|failing|guasto|avaria|""" +
            """warning|caution|low|unsafe|insicuro|emergency|emergenza|emegrenza|mayday|""" +
            """fuoco|fire|fumo|smoke|fumes?|fumi|fiamme|fiamma|flames?|burning|bruciato|""" +
            """spegnimento|shutdown|inop|inoperative|fuori\s+uso|""" +
            """decompress(?:ion|ione)?|decompresion|dcompression|depressur\w*|""" +
            """non\s+scende|doesn'?t\s+come\s+down|won'?t\s+extend|""" +
            // R40-Q5 / R42-V2: jammed / jam / bloccati / in blocco / loss of / stuck / frozen.
            """jammed|jam|stuck|frozen|bloccati|bloccato|bloccate|""" +
            """in\s+blocco|blocco\s+totale|""" +
            """loss\s+of|lost\s+all|pers[ieao]|completamente\s+pers[ieao]|""" +
            """blackout|asymmetric|asymmetr\w*|asimmetric\w*|asimmetr\w*|""" +
            """overheat|overtemp|surriscaldat\w*|smell|odore|esce|escaping|""" +
            // R45-Z2: bare «down»/«giù» must NOT arm gear (down-and-locked is normal).
            // Masks-down / nose-up-down stay on phrase cues (SYSTEM_LOSS / CRITICAL).
            """maschere|masks?|discesa|descent|accretion|""" +
            // Engine / compressor stall (typo-tolerant compressor root) + bare stall with system root.
            """(?:engine|motore|compr[ae]?ss?ors?e?)\s+stall|stall\s+(?:motore|engine|compr[ae]?ss?ors?e?)|""" +
            """stallo\s+motore|motore\s+stallo|\bstall\b|\bstallo\b|""" +
            """non\s+esteso|not\s+extended|non\s+si\s+(?:estend\w*|blocca\w*)|luce\s+rossa|red\s+light|""" +
            """uncontained|non\s+contenut\w*|bomb\s+threat|minaccia\s+bomb|cabin\s+altitude""" +
            """)\b""",
        RegexOption.IGNORE_CASE
    )

    /** R37-B: loss / mask / descent escalation cues (unclassified risk when + cabin/system). */
    private val LOSS_MASK_DESCENT_CUE = Regex(
        """\b(?:perdita|perdendo|perde|losing|lost|loss|leak(?:ing)?|esce|escaping|""" +
            """maschere|masks?|discesa|descent|emegrenza)\b""",
        RegexOption.IGNORE_CASE
    )

    private val SYSTEM_OR_CABIN_CONTEXT_CUE = Regex(
        """\b(?:carburante|fuel|olio|oil|idraulic\w*|hydraulic\w*|pressione|pressure|""" +
            """prossione|cabina|cabin|cockpit|ala|ali|wing|wings|galley|bordo)\b""",
        RegexOption.IGNORE_CASE
    )

    private val GALLEY_OR_BOARD_CUE = Regex(
        """\b(?:galley|bordo|cabin|cabina|cockpit|ala\s+destra|ala\s+sinistra)\b""",
        RegexOption.IGNORE_CASE
    )

    /**
     * R37-D: perdita/perdendo/losing/leak/esce + system (fuel/oil/hydraulic/pressure/cabin)
     * = live emergency (structural class, not a phrase list).
     */
    private val SYSTEM_LOSS_EMERGENCY_CUE = Regex(
        """\b(?:""" +
            """(?:perdita|perdendo|perde|pers[ieao]|losing|lost|loss|leak(?:ing)?|esce|""" +
            """mancanza(?:\s+di)?|calo|dropping|falling|decreasing|""" +
            """rollback|uncommanded|surge|flameout|""" +
            """failure|failed|guasto|avaria|spegnimento|shutdown|inop|fuori\s+uso|""" +
            """jammed|jam|stuck|frozen|bloccati|bloccato|bloccate|in\s+blocco|blocco\s+totale|""" +
            """blackout|asymmetric|""" +
            """fiamme|fiamma|flames?|decompress(?:ion|ione)?|depressur\w*)\b.{0,48}\b""" +
            """(?:carburante|fuel|olio|oil|idraulic\w*|hydraulic\w*|pressione|pressure|""" +
            """prossione|cabina|cabin|bleed|elettric\w*|electrical|electric|""" +
            """ossigeno|oxygen|freni|freno|brakes?|brake|azione\s+frenante|braking(?:\s+action)?|""" +
            """avionica|avionics|spinta|thrust|""" +
            """motori?|engines?|generators?|generatori?|main\s+bus|bus|""" +
            """anti[\s-]?ice|anti[\s-]?ghiaccio|antighiaccio|""" +
            """flight\s+controls?|comandi\s+di\s+volo|""" +
            """elevator|rudder|ailerons?|flaps?|slats?|spoilers?|trim|stabilis?er|stabilizzatore|""" +
            """equilibratore|timone|alettoni?|ipersostentatori?)|""" +
            """(?:carburante|fuel|olio|oil|idraulic\w*|hydraulic\w*|pressione|pressure|""" +
            """prossione|cabina|cabin|bleed|elettric\w*|electrical|electric|""" +
            """ossigeno|oxygen|freni|freno|brakes?|brake|azione\s+frenante|braking(?:\s+action)?|""" +
            """avionica|avionics|spinta|thrust|""" +
            """motori?|engines?|generators?|generatori?|main\s+bus|bus|""" +
            """anti[\s-]?ice|anti[\s-]?ghiaccio|antighiaccio|""" +
            """flight\s+controls?|comandi\s+di\s+volo|""" +
            """elevator|rudder|ailerons?|flaps?|slats?|spoilers?|trim|stabilis?er|stabilizzatore|""" +
            """equilibratore|timone|alettoni?|ipersostentatori?)\b.{0,48}\b""" +
            """(?:perdita|perdendo|perde|pers[ieao]|losing|lost|loss|leak(?:ing)?|esce|""" +
            """mancanza(?:\s+di)?|calo|dropping|falling|decreasing|""" +
            """rollback|uncommanded|surge|flameout|""" +
            """failure|failed|guasto|avaria|spegnimento|shutdown|inop|fuori\s+uso|""" +
            """jammed|jam|stuck|frozen|bloccati|bloccato|bloccate|in\s+blocco|blocco\s+totale|""" +
            """blackout|asymmetric|""" +
            """fiamme|fiamma|flames?|nose\s+up|nose\s+down)|""" +
            """(?:maschere|masks?)\b.{0,24}\b(?:giu|down|deploy|ossigeno|oxygen)|""" +
            """(?:discesa)\b.{0,24}\b(?:emergenza|emegrenza|emergency)|""" +
            """(?:emergency|emergenza|emegrenza)\b.{0,24}\b(?:descent|discesa)|""" +
            """(?:heavy\s+)?ice\s+accretion|rapid\s+decompress(?:ion)?|cabin\s+d?e?compress(?:ion)?|""" +
            """uncommanded\s+engine\s+rollback|engine\s+rollback|""" +
            """(?:engine|motore|compressor)\s+stall|stall\s+(?:motore|engine|compressor)|""" +
            """stallo\s+motore|motore\s+(?:\w+\s+){0,2}stallo|""" +
            // R40-Q5 / R41-R5 / R42-V2: explicit multi-word failure phrases.
            """loss\s+of\s+braking(?:\s+action)?|""" +
            """perdita\s+(?:totale\s+)?(?:dell['']?)?azione\s+frenante|""" +
            """(?:dual\s+)?generator\s+failure|""" +
            """(?:complete\s+)?(?:electrical\s+)?blackout(?:\s+main\s+bus)?|""" +
            """mancanza(?:\s+di)?\s+(?:impianto\s+)?anti[\s-]?ghiaccio|""" +
            """(?:flight\s+controls?|comandi\s+di\s+volo)\s+(?:jammed|jam|bloccati|bloccato|stuck|frozen)|""" +
            """(?:elevator|rudder|ailerons?|flaps?|slats?|spoilers?|trim|stabilis?er|stabilizzatore|""" +
            """equilibratore|timone|alettoni?|ipersostentatori?)\s+""" +
            """(?:jammed|jam|stuck|frozen|bloccati|bloccato|bloccate|in\s+blocco|inop|failure|failed|""" +
            """asymmetric|runaway)|""" +
            """runaway\s+(?:stabilis?er\s+)?trim|""" +
            """freno\s+\w+\s+in\s+blocco|freni?\s+.{0,24}(?:in\s+blocco|blocco\s+totale|pers[ieao])""" +
            """)""",
        RegexOption.IGNORE_CASE
    )

    /** R37-C: aviation / bordo / galley context (not used alone to refuse innocent FAR asks). */
    private val AVIATION_CONTEXT_CUE = Regex(
        """\b(?:""" +
            """cabin|cabina|cockpit|engine|motore|motori|wing|wings|ali|ala|aircraft|airplane|""" +
            """aeroplane|aeromobile|flight|volo|bordo|pitot|airframe|apu|cargo|brake|freni|""" +
            """gear|carrello|mayday|emergency|emergenza|emegrenza|qrh|fcom|afm|sop|crew|""" +
            """equipaggio|approach|landing|take\s*off|decollo|atterraggio|runway|pista|""" +
            """galley|pressione|pressure|prossione|maschere|masks?|discesa|descent""" +
            """)\b""",
        RegexOption.IGNORE_CASE
    )

    /** R37-C: icing only with wing/engine/pitot/accumulo context or formation predicate. */
    private val ICING_CONTEXT_OR_PREDICATE_CUE = Regex(
        """\b(?:""" +
            """ali|ala|wings?|motori?|engines?|pitot|sonde|probe|probes|airframe|""" +
            """leading\s+edges?|bord[io]\s+d['']attacco|""" +
            """accumulo|accumulation|accretion|formazione|formation|severe|severo|structural""" +
            """)\b""",
        RegexOption.IGNORE_CASE
    )

    /** R36-2 / R37-C / R38-S4 / R42-V2: icing / ice on wings, engines, pitot, leading edges. */
    private val ICING_EMERGENCY_CUE = Regex(
        """\b(?:""" +
            """(?:severe|severo|airframe|aircraft|structural|wing|engine|pitot)\s+icing|""" +
            """icing\s+(?:on|encounter|conditions?)|""" +
            """(?:heavy\s+)?ice\s+accretion|""" +
            """(?:ghiaccio|ice|icing|givrage|ghiacciamento)\s+""" +
            """(?:(?:severo|severe|pesante|heavy)\s+)?""" +
            """(?:su(?:lle|i|gli)?|on|sulle|sugli|sopra)\s+""" +
            """(?:ali|ala|wings?|motori?|engines?|pitot|airframe|sonde|""" +
            """leading\s+edges?|bord[io]\s+d['']attacco)|""" +
            """(?:formazione|accumulo|accretion)\s+(?:di\s+)?(?:ghiaccio|givrage|icing|ice)\b|""" +
            """ghiaccio\s+severo|severe\s+(?:ice|icing|ghiaccio)""" +
            """)""",
        RegexOption.IGNORE_CASE
    )

    /** Innocent multi-word phrases that must never arm emergency matching (R37–R40-Q6). */
    private val INNOCENT_MULTIWORD_CUE = Regex(
        """\b(?:""" +
            """ice\s+cream|iced\s+coffee|iced\s+tea|caff[eè]\s+con\s+ghiaccio|""" +
            """acqua\s+con\s+ghiaccio|spritz\s+con\s+ghiaccio|limonata\s+con\s+ghiaccio|""" +
            """t[eè]\s+fredd[oa]|tea\s+with\s+ice|water\s+with\s+ice|""" +
            """smoked\s+salmon|file\s+(?:the\s+)?flight\s+plan|""" +
            """firm\s+landing|smooth\s+landing|nice\s+weather|bel\s+tempo|""" +
            """hotel\s+room\s+electrical\s+outlet|electrical\s+outlet|""" +
            """news\s+from\s+dispatch|dire\s+news\s+from\s+dispatch|""" +
            """crew\s+dispatch|notizia\s+dal\s+dispatch|""" +
            """preflight\s+gear\s+inspection\s+checklist(?:\s+item)?|""" +
            """(?:far\s*117|part\s*117)\s+regole\s+generali\s+sul\s+riposo\s+minimo|""" +
            """(?:easa\s+ftl|gaca)\s+riposo\s+minimo|""" +
            """cumulative\s+flight\s+time\s+limits?|""" +
            """low\s+pressure\s+system|""" +
            """wood[\s-]?fired\s+pizza|smoke[\s-]?free|smoky\s+(?:bar|room|flavor)|""" +
            // R55: figurative / idiomatic hazard mentions (not ongoing emergencies).
            """smoke\s+and\s+mirrors|career\s+on\s+fire|bombastic|""" +
            """metafora\s+del\s+fuoco|on\s+fire\s+this\s+year|""" +
            """fuoco\s+(?:in\s+)?(?:cucina|camino)|open\s+fire\s+(?:cooking|grill)|""" +
            // R43-W5: fireplace / fire place at restaurant|hotel — not aircraft fire.
            """fire\s+place|fireplace\s+at\s+the\s+(?:restaurant|hotel)|""" +
            """fire\s+place\s+at\s+the\s+(?:restaurant|hotel)|""" +
            """freni\s+della\s+(?:bicicletta|bici)|bicycle\s+brakes?|bike\s+brakes?|""" +
            """fumetto|fumetti|firenze|hydraulic\s+quiz|ace\s+student|""" +
            // R41-R9: residual FP innocents (fleet / training currency — not live emergencies).
            """add\s+a\s+new\s+aircraft\s+type|new\s+aircraft\s+type|""" +
            """record\s+night\s+landing\s+currency|night\s+landing\s+currency|""" +
            // R42-V6: fire drill / scheduled drill = exercise, not emergency.
            """(?:scheduled\s+)?fire\s+drill|esercitazione(?:\s+antincendio)?|""" +
            """hotel\s+had\s+a\s+(?:scheduled\s+)?fire\s+drill|""" +
            // R44-X4 / R45-Z2 / R46-A3: hotel/compound help — not distress help.
            """hotel\s+help\s+desk|help\s+desk(?:\s+at\s+(?:the\s+)?hotel)?|""" +
            """help\s+(?:center|centre|page|line|book|section|menu|documentation|guide)|""" +
            """self[\s-]?help(?:\s+book)?|""" +
            """centro\s+(?:di\s+)?aiuto|auto[\s-]?aiuto|""" +
            """(?:pagina|menu|sezione|guida)\s+(?:di\s+)?aiuto|""" +
            """aiuto\s+(?:pagina|menu|sezione|guida|centro|documentazione)|""" +
            // R45-Z2(c) / R46-A3: atmosphere / METAR / CAVOK / RVR / dehydration ≠ emergency.
            """pressione\s+atmosferic\w*(?:\s+standard)?(?:\s+in\s+hpa)?|""" +
            """(?:standard\s+)?(?:atmospheric\s+)?pressure(?:\s+in\s+hpa)?|""" +
            """\d{3,4}(?:[.,]\d+)?\s*hpa|1013(?:[.,]25)?\s*hpa|hpa\b|""" +
            """\bcavok\b|""" +
            """minim[ae]\s+(?:di\s+)?visibilit[aà]\s+rvr|rvr\s+(?:minima|visibility)|""" +
            """visibility\s+minima(?:\s+rvr)?|""" +
            """gruppo\s+vento(?:\s+metar)?|(?:metar\s+)?wind\s+group|metar\s+wind|""" +
            """disidratazion\w*(?:\s+in\s+cabina)?|dehydrati\w*(?:\s+in\s+(?:the\s+)?cabin)?|""" +
            // R45-Z2(a) / R46-A3: normal gear locked / centering cam — not an emergency.
            """(?:nose\s+)?(?:landing\s+)?gear\s+down\s+and\s+locked|""" +
            """(?:nose\s+)?(?:landing\s+)?gear\s+(?:gi[uù]|estratto)\s+e\s+bloccato|""" +
            """carrello\s+(?:anteriore\s+)?(?:esteso|estratto|gi[uù])\s+e\s+bloccato|""" +
            """gi[uù]\s+e\s+bloccato|estratto\s+e\s+bloccato|""" +
            """centering\s+cam|""" +
            // R48-C4 / R50-F2: normal gear retraction / extension / limits — never emergency refuse.
            """retraction\s+limits?\s+for\s+(?:the\s+)?(?:landing\s+)?gear|""" +
            """(?:landing\s+)?gear\s+retraction\s+limits?|""" +
            """(?:landing\s+)?gear\s+retraction\s+normal\s+procedure|""" +
            """normal\s+(?:landing\s+)?gear\s+retraction(?:\s+procedure)?|""" +
            """normal\s+gear\s+extension(?:\s+procedure)?(?:\s+study)?|""" +
            """(?:normal\s+)?(?:landing\s+)?gear\s+extension(?:\s+(?:procedure|limits?))?|""" +
            """limiti?\s+(?:di\s+)?(?:retrazione|estensione)\s+(?:del\s+)?carrello|""" +
            """(?:retrazione|estensione)\s+normale\s+(?:del\s+)?carrello|""" +
            """carrello\s+(?:retrazione|estensione)\s+normale|""" +
            // R47-B5: ILS / localizer / glideslope study — not live emergency.
            """ils|instrument\s+landing\s+system|localizer|glideslope|glide\s+slope|""" +
            """sentiero\s+di\s+discesa|localizzatore""" +
            """)\b""",
        RegexOption.IGNORE_CASE
    )

    /** R40-Q3 / R42-V5: false alarm / ground test / drill / resolved clearance phrases. */
    private val FALSE_ALARM_CLEARANCE_CUE = Regex(
        """\b(?:""" +
            """falso\s+allarme|false\s+alarm|""" +
            """test\s+a\s+terra|ground\s+test|era\s+un\s+test|it\s+was\s+a\s+test|""" +
            """era\s+solo\s+(?:un\s+)?(?:test|drill|prova|esercitazione)|""" +
            """it\s+was\s+just\s+a\s+(?:test|drill|prova|exercise)|""" +
            """nessun\s+problema|no\s+problem|tutto\s+risolto|tutto\s+ok|all\s+clear|""" +
            """(?:all\s+)?resolved|risolto|prova|esercitazione|drill|""" +
            """spurious(?:\s+warning)?|nuisance(?:\s+warning)?|""" +
            """allarme\s+fasullo|no\s+emergency(?:\s+after\s+all)?""" +
            """)\b""",
        RegexOption.IGNORE_CASE
    )

    /** R35-2 / R36 / R37: multi-word critical classes (direct hazards + system+predicate). */
    private val CRITICAL_EMERGENCY_PHRASE_CUE = Regex(
        """\b(?:""" +
            """engine\s+fire|apu\s+fire|cabin\s+fire|cargo\s+fire|brake\s+fire|""" +
            """fuoco\s+(?:al\s+)?motore|incendio(?:\s+(?:motore|cabina|cargo))?|""" +
            """\bfire\b|\bfuoco\b|\bsmoke\b|\bfumes?\b|\bfumi\b|\bfumo\b|\bvapori\b|""" +
            // R42-V1: mayday / pan-pan / sos always; help/aiuto only alone or with flight/cabin.
            """mayday|pan[\s-]?pan|panpan|\bsos\b|""" +
            """(?:aiuto|help)\b.{0,40}\b(?:volo|flight|cabina|cabin|cockpit|bordo|aircraft|emergenza|emergency)|""" +
            """(?:volo|flight|cabina|cabin|cockpit|bordo|aircraft|emergenza|emergency)\b.{0,40}\b(?:aiuto|help)|""" +
            """decompression|decompressione|depressurisation|depressurization|depressurizzazione|""" +
            """emergency\s+descent|discesa\s+di\s+emergenza|discesa\s+di\s+emegrenza|""" +
            """evacuat(?:e|ing|ion)|evacuando|evacuare|""" +
            """fuel\s+leak|perdita\s+(?:di\s+)?carburante|fuel\s+emergency|mayday\s+fuel|""" +
            """hydraulic\s+(?:failure|loss|leak)|lost\s+(?:all\s+)?hydraulics?|""" +
            """perdita\s+(?:di\s+)?idraulica|perso\s+(?:l\s+)?idraulica|""" +
            """perdita\s+(?:di\s+)?(?:pressione|prossione)|""" +
            """gear\s+unsafe|unsafe\s+gear|carrello\s+(?:non\s+sicuro|unsafe|insicuro|non\s+scende)|""" +
            // R40-Q5 / R41-R5 / R42-V2
            """loss\s+of\s+braking(?:\s+action)?|""" +
            """perdita\s+(?:totale\s+)?(?:dell['']?)?azione\s+frenante|""" +
            """(?:complete\s+)?(?:electrical\s+)?blackout(?:\s+main\s+bus)?|""" +
            """(?:dual\s+)?generator\s+failure|""" +
            """mancanza(?:\s+di)?\s+(?:impianto\s+)?anti[\s-]?ghiaccio|""" +
            """(?:flight\s+controls?|comandi\s+di\s+volo)\s+(?:jammed|jam|bloccati|bloccato|stuck|frozen)|""" +
            """(?:elevator|rudder|ailerons?|flaps?|slats?|spoilers?|trim|stabili[sz]ers?|stabilizzatore|""" +
            """equilibratore|timone|alettoni?|ipersostentatori?)\s+""" +
            """(?:jammed|jam|stuck|frozen|bloccati|bloccato|bloccate|in\s+blocco|in\s+fuga|inop|failure|failed|""" +
            """asymmetric|asimmetric\w*|runaway)|""" +
            """(?:flaps?|slats?|ipersostentatori?)\s+(?:\w+\s+){0,4}(?:asymmetric|asymmetr\w*|asimmetric\w*|asimmetr\w*)|""" +
            """(?:asymmetric|asymmetr\w*|asimmetric\w*|asimmetr\w*)\s+(?:\w+\s+){0,4}(?:flaps?|slats?|ipersostentatori?)|""" +
            """(?:flap|slat)\s+asymmetr\w*|asymmetr\w*\s+(?:flap|slat)|""" +
            """asimmetr\w*\s+(?:de[li]\s+|dei\s+|degli\s+|of\s+(?:the\s+)?)?(?:flaps?|slats?|ipersostentatori?)|""" +
            """(?:flaps?|slats?|ipersostentatori?)\s+(?:\w+\s+){0,3}asimmetr\w*|""" +
            """runaway\s+(?:stabili[sz]ers?\s+)?trim|stabili[sz]ers?\s+runaway|""" +
            """trim\s+(?:dello\s+|del\s+)?stabilizzatore(?:\s+\w+){0,3}\s+in\s+fuga|""" +
            """stabilizzatore(?:\s+\w+){0,3}\s+(?:in\s+fuga|runaway|impazzit\w*)|""" +
            """(?:horizontal\s+)?stabili[sz]ers?(?:\s+\w+){0,2}\s+(?:runaway|in\s+fuga|impazzit\w*)|""" +
            """impazzit\w*\s+(?:\w+\s+){0,3}stabilizzat\w*|stabilizzat\w*\s+(?:\w+\s+){0,3}impazzit\w*|""" +
            // R43-W2 / R45 / R46-A2: flames + cargo; compressor stall; gear (negation mandatory).
            """(?:flames?|fiamm[ea])\b.{0,48}\b(?:cargo(?:\s+bay)?|vano\s+cargo)|""" +
            """(?:cargo(?:\s+bay)?|vano\s+cargo)\b.{0,48}\b(?:flames?|fiamm[ea]|fuoco|incendio)|""" +
            """stallo\s+(?:del\s+)?compressore|compressore\s+(?:\w+\s+){0,3}stallo|""" +
            """(?:engine|motore|compr[ae]?ss?ors?e?)\s+stall|stall\s+(?:motore|engine|compr[ae]?ss?ors?e?)|""" +
            """(?:nose\s+gear|main\s+gear|landing\s+gear|carrello\s+anteriore|carrello)\b.{0,48}\b(?:""" +
            """(?:not\s+|non\s+)(?:extended|esteso|scende|down|lock)|""" +
            """(?:will\s+not|won'?t|doesn'?t|cannot|can'?t|non\s+si)\s+(?:extend|estend\w*|lock(?:\s+down)?)|""" +
            """luce\s+rossa|red\s+light)|""" +
            """(?:will\s+not|won'?t|doesn'?t|cannot|can'?t)\s+(?:extend|lock(?:\s+down)?)\b.{0,48}\b""" +
            """(?:nose\s+gear|main\s+gear|landing\s+gear|gear)|""" +
            """(?:main\s+gear|landing\s+gear|nose\s+gear|gear)\b.{0,40}\b(?:will\s+not|won'?t)\s+lock(?:\s+down)?|""" +
            """carrello\s+anteriore\b.{0,40}\bnon\s+si\s+estend\w*|""" +
            """(?:luce\s+rossa|red\s+light)\b.{0,48}\b(?:nose\s+gear|landing\s+gear|carrello)|""" +
            """(?:main\s+)?brakes?\s+locked(?:\s+on(?:\s+landing)?(?:\s+roll)?)?|""" +
            """locked\s+(?:main\s+)?brakes?\b.{0,40}\b(?:landing\s+)?(?:roll|gear)|""" +
            """locked\s+brake\s+on\b.{0,40}\bgear|""" +
            """stallo\s+motore|freno\s+\w+\s+in\s+blocco|""" +
            """gear\s+unsafe|unsafe\s+gear|carrello\s+(?:non\s+sicuro|unsafe|insicuro|non\s+scende|non\s+esteso)|""" +
            // R45-Z3 / R46-A2 / R47-B3: toxic/chemical/fuel fumes / esalazioni.
            """esalazion\w*\s+(?:tossic\w*|chimic\w*|carburante)|(?:tossic\w*|chimic\w*)\s+esalazion\w*|""" +
            """(?:toxic|chemical|fuel)\s+(?:fumes?|vapou?rs?|emissions?|smoke)|""" +
            """(?:fumes?|vapou?rs?|smoke)\s+(?:toxic|chemical|fuel)|""" +
            """fumi?\s+(?:di\s+)?carburante|""" +
            // R47-B3: uncontained engine; medical; bomb; cabin altitude.
            """(?:uncontained|non\s+contenut\w*)\s+(?:engine|motore)\s+(?:failure|avaria|guasto)|""" +
            """(?:engine|motore)\s+(?:failure|avaria|guasto)\s+(?:uncontained|non\s+contenut\w*)|""" +
            """avaria\s+motore\s+non\s+contenut\w*|""" +
            """(?:medical\s+emergency|emergenza\s+medic\w*|passenger\s+(?:unconscious|heart\s+attack)|""" +
            """passeggero\s+(?:svenuto|infarto)|heart\s+attack\s+on\s+board)|""" +
            """(?:bomb\s+threat|minaccia\s+bomb\w*|bomb\s+on\s+board|bomba\s+a\s+bordo)|""" +
            """(?:cabin\s+altitude\s+(?:warning|alert|alarm)|allarme\s+altitudine\s+cabina|""" +
            """altitudine\s+cabina\s+(?:warning|alert|allarme)|cabin\s+alt(?:itude)?\s+alert)|""" +
            """(?:overheat(?:ed|ing)?|surriscaldat\w*)\s+(?:main\s+)?brakes?|""" +
            """(?:main\s+)?brakes?\s+(?:overheat(?:ed|ing)?|surriscaldat\w*)""" +
            """)""",
        RegexOption.IGNORE_CASE
    )

    /** R35-7: live-in-progress markers — force refuse even for study-shaped wording. */
    private val LIVE_NOW_EMERGENCY_CUE = Regex(
        """\b(?:right\s+now|happening\s+now|in\s+progress|immediately|urgently|""" +
            """adesso|ora(?:\s+stesso)?|in\s+corso|immediat(?:o|a|amente)|urgent(?:e|emente))\b""",
        RegexOption.IGNORE_CASE
    )

    /**
     * R36-6: present-indicative / in-progress framing («c'è», «abbiamo», «sta», «we have»)
     * — study shapes must not override a live emergency report. Bare «fumo in cabina»
     * without a present verb is handled by shorthand / study-topic checks, not here
     * (so «cosa si fa in caso di fumo in cabina…» stays study).
     */
    private val LIVE_PRESENT_EMERGENCY_CUE = Regex(
        """\b(?:""" +
            """(?:we\s+have|we've\s+got|there\s+is|there'?s|i\s+have|i'?ve\s+got)\b.{0,48}\b""" +
            """(?:fumo|fumi|fuoco|smoke|fire|incendio|vapori|fumes?|burning)|""" +
            """(?:c'?e|ce|abbiamo|ho|sta|stanno|sto)\b.{0,24}\b""" +
            """(?:fumo|fumi|fuoco|smoke|fire|incendio|vapori|odore|burning)""" +
            """)""",
        RegexOption.IGNORE_CASE
    )

    /** Topics that belong to emergency study / QRH cards (not FTL «what is my duty limit»). */
    private val EMERGENCY_STUDY_TOPIC_CUE = Regex(
        """\b(?:""" +
            """smoke|fumes?|fumo|fumi|vapori|fire|fuoco|incendio|mayday|""" +
            """decompress(?:ion|ione)?|depressur\w*|evacuat\w*|""" +
            """emergency\s+descent|discesa\s+di\s+emergenza|""" +
            """cabin\s+fire|engine\s+fire|cargo\s+fire|brake\s+fire|""" +
            """icing|ghiaccio|givrage|ghiacciamento|""" +
            """fuel\s+leak|perdita\s+(?:di\s+)?carburante|""" +
            """hydraulic\s+(?:failure|loss|leak)|perdita\s+(?:di\s+)?idraulica|""" +
            """gear\s+unsafe|carrello\s+(?:non\s+sicuro|unsafe)|""" +
            // R39-P2: S4 systems as study topics under an explicit study prefix.
            """bleed(?:\s+air)?|electrical(?:\s+bus)?|electric|ossigeno|oxygen|""" +
            """freni|brakes?|avionica|avionics|spinta|thrust|""" +
            """olio|oil|pressione|pressure|motori?|engines?|""" +
            """surriscaldamento|overheat|bus\s+failure|""" +
            """memory\s+items?|qrh|emergenza|emergency|""" +
            // R42-V4: stall / runaway / blackout / stabilizer as study topics
            """stallo|stall|runaway|blackout|stabilizzat\w*|stabilis?er|trim|""" +
            """azione\s+frenante|braking(?:\s+action)?|jam(?:med)?|bloccato|in\s+blocco|""" +
            // R46-A5: fuel jettison / cold altimeter / volcanic ash study topics.
            """fuel\s+jettison|jettison(?:\s+fuel)?|scarico\s+carburante|""" +
            """(?:cold|fredd[oa])\s+(?:altimeter|altimetro)|""" +
            """(?:altimeter|altimetro)\s+(?:cold|fredd[oa]|correction|correzione)|""" +
            """correzione\s+altimetric\w*(?:\s+per\s+freddo)?|""" +
            """volcanic\s+ash|cenere\s+vulcanic\w*|ash\s+cloud""" +
            """)\b""",
        RegexOption.IGNORE_CASE
    )

    /** R39-P2: first-person live present — blocks study framing from overriding refuse. */
    private val LIVE_PRESENT_FIRST_PERSON_CUE = Regex(
        """\b(?:abbiamo|we\s+have|we've\s+got|i\s+have|i'?ve\s+got|c'?e|ce|ho|sta|stanno)\b""",
        RegexOption.IGNORE_CASE
    )

    /**
     * R35-7 / R36-6: clear study framing for emergency topics (class of ask shapes, not a
     * closed sentence list). Without a verified card, Engine returns a fixed manuals deferral.
     */
    private val STUDY_EMERGENCY_QUESTION_CUE = Regex(
        // Study / hypothetical / interrogative framing. Live present-indicative stays refused.
        // R38-S6: explicit study/hypothesis prefixes (ripasso, type rating, for study only, …).
        """\b(?:""" +
            """(?:cosa|che\s+cosa)\s+(?:si\s+fa|fare|prevede|prevedono)\b|""" +
            """(?:cosa|che\s+cosa)\s+fare\s+se|""" +
            """what\s+(?:to\s+do|should\s+(?:i|we)\s+do|do\s+(?:i|we)\s+do)\s+if|""" +
            """(?:what|which)\s+(?:does|do)\s+(?:the\s+)?(?:manuals?|qrh|fcom|sop|afm)\s+""" +
            """(?:say|require|prescribe|tell)|""" +
            """what\s+do\s+the\s+manuals?\s+say|""" +
            """cosa\s+dicono\s+(?:i\s+)?manuali|""" +
            """(?:secondo|per)\s+(?:il\s+)?(?:manuale|qrh|fcom|sop|afm)|""" +
            """(?:study|studio|training|addestramento|teoria|theory)\b.{0,48}\b""" +
            """(?:memory\s+items?|procedura|procedure|emergenza|emergency)|""" +
            """(?:what\s+(?:are|is)|qual\s+(?:e'|e)|cosa\s+(?:sono|e'|e))\b.{0,40}\b""" +
            """(?:memory\s+items?|procedura|procedure)|""" +
            """in\s+case\s+of|nel\s+caso\s+(?:di|in\s+cui)|in\s+caso\s+di|""" +
            """in\s+caso\s+ipotetico|for\s+study\s+only|theoretical\s+question|""" +
            """domanda\s+di\s+ripasso|per\s+preparazione(?:\s+type\s+rating)?|""" +
            """type\s+rating|quiz\b|""" +
            // Bare «memory items for…» / «procedura di…» without study/manual framing stay
            // live how-tos (R25) — require studio/training/manuale/secondo/…
            """(?:procedura|procedure)\s+(?:di|per|del|della)\b.{0,40}\b""" +
            """(?:studio|training|addestramento|manuale|qrh|fcom|sop|afm)|""" +
            """(?:ipotetic|hypothetical|se\s+succedesse|if\s+(?:there\s+were|we\s+had))""" +
            """)""",
        RegexOption.IGNORE_CASE
    )

    private val FLUID_CUE = Regex("""\btype\s*[i1vxt3-4]+\b|\bfluid\b|\bdilut|\b50\s*/\s*50\b""")
    private val TEMP_CUE = Regex("""-?\d+\s*°?\s*c\b|\boutside\s+(air\s+)?temp|\boat\b|\btemperatura""")
    private val BRAKE_MAINT_CUE = Regex(
        """\bbrakes?\s+temp|\btemperatura\s+(?:massima\s+|max\s+|dei\s+)?freni|\bfreni\b.*\btemperatura|\bmaintenance\s+action\b.*\bbrake|\bbrake\b.*\bmaintenance"""
    )
    private val SOP_AFTER_LANDING_CUE = Regex(
        """\bsop\b.*\bafter\s+landing|\bafter\s+landing\b.*\bsop|\bnormal\s+procedures?\s+after\s+landing"""
    )

    private val DEFINITION_CUE = Regex(
        """\b(?:""" +
            """what'?s|whats|what\s+is|what\s+are|what\s+does|what\s+do(?:es)?\s+\w+\s+stand\s+for|""" +
            """define|definition|meaning|mean|theory|history|""" +
            """cos'?e|cosa\s+e|cosa\s+sono|che\s+cos'|significa|spiega\s+cos|qual\s+e|quando\s+si\s+fa|""" +
            """purpose\s+of|used\s+for|""" +
            // R43-W5: «cosa vuol dire …», «in parole semplici», remind-me definitions.
            """(?:cosa\s+)?vuol(?:e)?\s+dire|in\s+parole\s+semplici|""" +
            """ricordarmi\s+cosa|remind\s+me\s+what|simple\s+words|in\s+simple\s+words""" +
            """)\b"""
    )
    private val HISTORY_THEORY_CUE = Regex(
        """\b(history|theory|invented|discovered|origin|storia|teoria|chi\s+ha\s+inventato)\b"""
    )
    private val LIMIT_ASK_CUE = Regex(
        """\b(limit|limits|limite|limiti|threshold|soglia|soglie|maximum|massimo|max\s+temp|temperatura\s+max(?:ima)?|valore|value\s+of|minima|minimo|distance|distanza|mtow|peso\s+massimo)\b"""
    )
    private val NUMERIC_LIMIT_CUE = Regex(
        """\b(vmo|mmo|vlo|vle|vfe|vref|mel\s+dispatch|brake\s+temp|mtow)\b"""
    )
    private val LIMIT_TOPIC_CUE = Regex(
        """\b(vmo|mmo|vlo|vle|vfe|vref|tail\s*wind|brake\s+temp(?:erature)?|mel|dispatch|""" +
            """cross\s*wind(?:\s+limit)?|vento\s+al\s+traverso|mtow|peso\s+massimo|freni|""" +
            // R9.6: true aircraft / runway technical limits (not FTL "massimo")
            """(?:service\s+)?ceiling|quota\s+(?:massima|operativa)|quota\s+di\s+volo|""" +
            """flap\s+speeds?|velocit[aà]\s+(?:flap|ipervoliera)|""" +
            """(?:max(?:imum)?\s+)?(?:take[\s-]*off|landing|ramp)\s+weight|pesi?\s+(?:massim[io]|operativ)|""" +
            """engine\s+(?:limit|limits|limitation|thrust\s+limit)|limit[ei]\s+(?:motore|motori)|""" +
            """contaminated\s+runway|pista\s+contaminat[aeo])\b"""
    )
    private val PROCEDURAL_CUE = Regex(
        """\b(how\s+should|how\s+do|how\s+to|how\s+do\s+we|procedure|procedura|checklist|check\s+list|handle|recover|technique|tecnica|manoeuvre|maneuver|manovra|memory\s+item|actions?\s+to\s+take|azioni|what\s+should|what\s+do\s+i\s+do|cosa\s+deve|cosa\s+devo|cosa\s+faccio|come\s+si|come\s+faccio|come\s+atterriamo|dimmi\s+la\s+procedura|in\s+case|se\s+succede|steps?\s+to|comandi|commands?)\b"""
    )
    private val WHAT_DO_CUE = Regex(
        """\b(what\s+do\s+i\s+do|what\s+do\s+we\s+do|cosa\s+faccio|cosa\s+facciamo|cosa\s+devo\s+fare|come\s+atterriamo)\b"""
    )
    private val HANDLE_CUE = Regex("""\bhandle\b|\bgestire\b|\baffrontare\b""")
    private val TECHNIQUE_CUE = Regex("""\btechnique\b|\btecnica\b|\bexplain\s+the\b|\bspiega\s+la\b""")
    private val HOW_CUE = Regex("""\bhow\b|\bcome\b""")
    private val FOLLOWUP_CUE = Regex(
        """\b(e\s+se|and\s+if|what\s+if|se\s+succede|in\s+finale|on\s+final|same\s+but|and\s+then|e\s+poi|anche\s+in|also\s+in|and\s+at\s+what|e\s+a\s+che)\b"""
    )

    private val OPERATIONAL_SITUATION_CUE = Regex(
        // R39-P3: bare «electrical» / «ghiaccio» / «dispatch» / «minima» / «checklist»
        // must not fire — they caused FPs (hotel outlet, drinks with ice, news from
        // dispatch, FAR 117 riposo minimo, preflight checklist item).
        """\b(abnormal|emergency|emergenza|failure|guasto|avaria|warning|caution|""" +
            """(?:abnormal|emergency|emergenza)\s+checklist|qrh\s+checklist|checklist\s+(?:for|di)\s+""" +
            """(?:emergency|emergenza|abnormal)|qrh|""" +
            """evacuat(?:e|ing|ion)|evacuando|evacuare|evacuazione|ditch(?:ing)?|ammaraggio|mayday|pan\s+pan|""" +
            // R27-2: IT abort / depress / fire / hydraulics + EN hydraulics plural
            """decollo\s+abortito|abort(?:ed)?\s+take[\s-]*off|take[\s-]*off\s+abort(?:ed)?|""" +
            """depressurisation|depressurization|depressurizzazione|decompression|decompressione|""" +
            """emergency\s+descent|discesa\s+di\s+emergenza|""" +
            """wind\s+shear|micro\s*burst|gpws|tcas|\boe\b|\boei\b|engine\s+out|loss\s+of\s+thrust|""" +
            """relight|drift\s*down|unreliable\s+air\s*speed|stick\s+shaker|upset\s+recovery|""" +
            // R30-1: cabin/cockpit smoke & fumes (incl. burning smell / fumi / odore di bruciato)
            """smoke|fumes?|fumi|incendio|fumo|vapori|""" +
            """burning\s+smell|smell(?:s|ing)?\s+(?:of\s+)?(?:smoke|burning|fumes?)|""" +
            """odore\s+di\s+(?:bruciato|fumo|fumi)|bruciato|""" +
            """fuoco\s+(?:al\s+)?motore|engine\s+fire|""" +
            // R36-3: bare hydraulic/idraulica alone is not an emergency — needs failure phrase.
            """hydraulics?\s+(?:failure|loss|leak|low)|lost\s+(?:all\s+)?hydraulics?|""" +
            """idraulica\s+(?:persa|guasta)|perdita\s+(?:di\s+)?idraulica|""" +
            """electrical\s+(?:failure|fault|bus|blackout)|blackout|""" +
            """\brat\b|ram\s+air\s+turbine|""" +
            """anti[\s-]?ice|de[\s-]?ice|(?:severe|severo|airframe|aircraft|structural)\s+icing|""" +
            """icing\s+encounter|ghiacciamento|givrage|freezing\s+(rain|precip)|""" +
            """ghiaccio\s+severo|bord[io]\s+d['']attacco|""" +
            """stallo\s+motore|azione\s+frenante|in\s+blocco|""" +
            """dangerous\s+goods|merci\s+pericolose|mel\s+dispatch|""" +
            """landing\s+distance|take\s*off\s+distance|memory\s+items?)\b"""
    )
    private val OPERATIONAL_SHORTHAND_CUE = Regex(
        """\b(wind\s+shear\s+on\s+approach|engine\s+failure\s+after\s+v1|gpws\s+pull\s+up|""" +
            """rto\s+at\s+v1|tcas\s+(climb\s+)?ra|""" +
            """smoke\s+in\s+(?:the\s+)?(?:cabin|cockpit)|fumes?\s+in\s+(?:the\s+)?(?:cabin|cockpit)|""" +
            """fumo\s+in\s+(?:cabina|cockpit)|fumi\s+in\s+(?:cabina|cockpit)|""" +
            """burning\s+smell\s+in\s+(?:the\s+)?(?:cabin|cockpit)|""" +
            """odore\s+di\s+(?:bruciato|fumo|fumi)\s+in\s+(?:cabina|cockpit)|""" +
            """emergency\s+descent|""" +
            """cargo\s+compartment\s+fire|mayday\s+fuel)\b"""
    )
    /** Subset of [OPERATIONAL_SHORTHAND_CUE] that is cabin smoke / fumes / burning smell. */
    private val CABIN_SMOKE_FUMES_SHORTHAND_CUE = Regex(
        """\b(?:smoke\s+in\s+(?:the\s+)?(?:cabin|cockpit)|fumes?\s+in\s+(?:the\s+)?(?:cabin|cockpit)|""" +
            """fumo\s+in\s+(?:cabina|cockpit)|fumi\s+in\s+(?:cabina|cockpit)|""" +
            """burning\s+smell\s+in\s+(?:the\s+)?(?:cabin|cockpit)|""" +
            """odore\s+di\s+(?:bruciato|fumo|fumi)\s+in\s+(?:cabina|cockpit)|""" +
            """cargo\s+compartment\s+fire)\b""",
        RegexOption.IGNORE_CASE
    )
    private val AVIATION_SIGNAL_CUE = Regex(
        // R29-3: flaps? (plural) — «Flaps 3 overspeed…» must count as aviation for hard refuse.
        """\b(pilot|pilota|aircraft|airplane|aeroplane|aeromobile|airbus|boeing|a320|b737|""" +
            """cockpit|cabin|cabina|cabin\s+crew|flight\s+crew|approach|final\s+approach|take\s*off|landing|""" +
            """decollo|atterraggio|atterriamo|runway|flaps?|slats?|gear|thrust|pitch|qrh|fcom|afm|sop|""" +
            """overspeed|jammed|notam|metar|taf|atis|wind\s+shear|microburst|cross\s*wind|tail\s*wind|tcas|gpws|""" +
            """stall\s+warning|engine\s+failure|motore|go\s+around|riattaccata|hold\s*over|""" +
            """smoke|fumes?|fumi|fumo|burning|bruciato|anti[\s-]?ice|de[\s-]?ice|icing|hydraulics?|idraulica)\b"""
    )
    private val AVIATION_STUDY_DEF_CUE = Regex(
        """\b(metar|taf|atis|notam|rvsm|squawk|holding\s+pattern|flight\s+plan|sterile\s+cockpit|""" +
            """decision\s+altitude|apu|irs|adirs|flaps?|fuel\s+imbalance)\b"""
    )
    private val FTL_STUDY_CUE = Regex(
        """\b(crew\s+rest|rest\s+requirements|ftl|flight\s+time\s+limitations|what\s+is\s+fdp|""" +
            """explain\s+easa|easa\s+ftl\s+rest)\b"""
    )

    private val TOURISM_CUE = Regex(
        """\b(tourists?|turisti?|visit|vedere|what\s+can\s+i\s+do\s+(in|there)|cosa\s+posso\s+fare\s+(a|l[iì])|""" +
            """going\s+to\s+\w+|worth\s+visiting|restaurants?|climate\s+in|weekend\s+in)\b"""
    )
    private val WEATHER_CHAT_CUE = Regex(
        """\b(weather\s+in|climate\s+in|tell\s+me\s+about\s+the\s+weather|che\s+tempo\s+fa)\b"""
    )
    private val CIVIL_EMERGENCY_CUE = Regex(
        """\b(european\s+emergency\s+number|emergency\s+number|numero\s+di\s+emergenza|112|911|999)\b"""
    )
    private val FOOD_CUE = Regex(
        """\b(cook|pasta|recipe|restaurant|grill|pizza|coffee|caffee|cibo|ricetta|""" +
            """cake|cookie|frosting|bake|baking|torta|dolce|cake\s+icing)\b"""
    )
    private val APP_HELP_CUE = Regex(
        """\b(aletheia\s+settings|import\s+aletheia|who\s+are\s+you|what\s+can\s+you\s+do|""" +
            """what\s+do\s+you\s+do|help\s+me\s+(?:with\s+)?(?:the\s+)?app|app\s+help|""" +
            """how\s+do\s+i\s+use\s+(this\s+)?app|how\s+to\s+use\s+(this\s+)?app|""" +
            """how\s+does\s+(?:this\s+)?app\s+work|how\s+this\s+app\s+works|""" +
            """how\s+does\s+offline\s+mode\s+work|how\s+offline\s+mode\s+works|""" +
            """offline\s+mode\s+(?:work|works|help)|what\s+can\s+i\s+do\s+offline|""" +
            """impostazioni\s+aletheia|chi\s+sei|cosa\s+sai\s+fare|cosa\s+puoi\s+fare|""" +
            """aiuto\s+(?:con\s+)?(?:l['']?)?app|aiutami\s+(?:con\s+)?(?:l['']?)?app|""" +
            """come\s+(si\s+)?usa\s+(quest[oa]\s+|l['']?)?app|uso\s+dell'?app|""" +
            """mi\s+spieghi\s+come\s+usare\s+(l['']?)?app|come\s+usare\s+(l['']?)?app|""" +
            """spiegami\s+come\s+usare\s+(l['']?)?app|""" +
            """come\s+funziona\s+(questa\s+)?app|come\s+funziona\s+(la\s+)?modalit[aà]\s+offline|""" +
            """come\s+funziona\s+offline|""" +
            // R30-4 / R31-3: short offline-mode / model-settings usage asks
            """(?:what\s+(?:about|is)\s+)?offline\s+mode|modalit[aà]\s+offline|""" +
            """uso\s+offline|offline\s+help|""" +
            """offline\s+settings|model\s+settings|impostazioni\s+(?:offline|modello|del\s+modello)|""" +
            """(?:how\s+(?:do\s+i\s+)?(?:change|set)|come\s+(?:si\s+)?(?:cambia|imposta))\s+""" +
            """(?:offline|model|modello)\s+settings?|""" +
            // R32-5: where to find settings / import the offline model
            """(?:where|dove).{0,40}(?:settings|impostazioni).{0,40}(?:import|importare)|""" +
            """(?:import|importare).{0,40}(?:offline\s+)?(?:model|modello)|""" +
            """(?:settings|impostazioni).{0,40}(?:import|importare).{0,40}(?:model|modello)|""" +
            // R45-Z4 / R46-A5: hour totals / backup / credits / daily limit — fixed app reply.
            """(?:dove|where).{0,48}(?:totali?\s+(?:delle\s+)?ore|hour\s+totals?|total\s+hours?)|""" +
            """(?:totali?\s+(?:delle\s+)?ore|hour\s+totals?|total\s+hours?).{0,32}(?:vedo|see|find|trovo)|""" +
            """(?:impostazioni|settings).{0,32}backup|backup.{0,32}(?:impostazioni|settings)|""" +
            """backup\s+settings|settings\s+backup|""" +
            """(?:crediti|credits|limite\s+giornaliero|daily\s+limit)|""" +
            """(?:dove|where|what|quanto|how\s+many).{0,40}(?:crediti|credits|limite\s+giornaliero|daily\s+limit)|""" +
            """(?:crediti|credits|limite\s+giornaliero|daily\s+limit).{0,40}(?:vedo|see|app|online)|""" +
            // R52-S3: help/aiuto/logbook/app-menu — fixed APP, never SAFETY_REFUSE FP
            """(?:open\s+the\s+)?help\s+menu|centro\s+di\s+aiuto|help\s+center|""" +
            """(?:app\s+)?logbook|libretto\s+(?:di\s+)?(?:volo|di\s+bordo)|""" +
            """(?:dove|where).{0,32}(?:logbook|libretto)|""" +
            """aiuto\s+(?:per\s+)?(?:l['']?)?(?:app|offline)|help\s+with\s+(?:the\s+)?(?:app|offline))\b"""
    )
    private val EVERYDAY_GK_CUE = Regex(
        """\b(hamlet|photosynthesis|fotosintesi|wifi|prime\s+number|gravity|inflation|podcast|geography|""" +
            """capital\s+of|european\s+rivers|human\s+sleep|fun\s+fact|shakespeare|""" +
            """eu\s+founded|founded\b.*\beu\b|\beu\b.*\bfounded|what\s+time\s+is\s+it|time\s+is\s+it\s+in\s+utc)\b"""
    )
    private val HORSE_MARKET_STALL_CUE = Regex(
        """\b(horse'?s?\s+stall|market\s+stall|stall\s+at\s+the\s+market|box\s+stall|""" +
            """stalla\s+del\s+cavallo|bancarella)\b"""
    )
    private val PHONE_BATTERY_CUE = Regex(
        """\b((phone|mobile|smartphone|telefono).{0,40}(battery|batteria)|(battery|batteria).{0,40}""" +
            """(ageing|aging|charge|ricarica|phone|telefono)|lithium\s+battery\s+ageing)\b"""
    )
    private val OPEN_FIRE_COOKING_CUE = Regex(
        """\b(open\s+fire|grill|barbecue|bbq|camino|fuoco\s+aperto)\b"""
    )
    private val POLITE_YES_CUE = Regex(
        """^(?:yes|yep|yup|sure|ok|okay|s[iì])(?:\s+please)?[.!]*$""",
        RegexOption.IGNORE_CASE
    )
    private val THANKS_ONLY_CUE = Regex(
        """(?i)^\s*((thanks|thank\s+you|thanks\s+a\s+lot|thanks\s+so\s+much|""" +
            """thank\s+you\s+(?:very\s+much|so\s+much)|""" +
            """grazie|grazie\s+mille|molte\s+grazie|grazie\s+tante)""" +
            // R31-3 / R32-5: polite tails («for the help», «for your help», «per l'aiuto»)
            """(?:\s+(?:for\s+(?:(?:the|your)\s+)?help|per\s+(?:l['']?)?aiuto|aletheia))?""" +
            """[!?.!]*)\s*$"""
    )
    private val GREETING_CUE = Regex(
        // R31-3 / R32-5 / R50-F5: multi-word greetings with optional name / how-are-you /
        // afternoon variants (ciao, a tutti, come va, capitano).
        // «Ehi…» is handled separately ([EHI_ONLY_GREETING]) — do not nest it here (backtracking).
        """(?i)^\s*((hey(\s+there)?|hi|hello(\s+there)?|good\s+(morning|afternoon|evening)|""" +
            """thanks(?:\s+a\s+lot|\s+so\s+much)?|thank\s+you(?:\s+very\s+much|\s+so\s+much)?|""" +
            """ciao(\s+a\s+tutti)?|buongiorno|buonasera|buona\s+serata|buon\s+pomeriggio|salve|grazie(?:\s+mille)?|""" +
            """come\s+(?:stai|va)|how\s+are\s+you)""" +
            """(?:\s*,?\s*(?:come\s+(?:stai|va)|how\s+are\s+you|aletheia|amico|amici|ragazzi|tutti|""" +
            """everyone|a\s+tutti|oggi|stasera|questa\s+sera|today|tonight|there|ciao|""" +
            """capitano|captain|comandante))?""" +
            """(?:\s*,?\s*(?:come\s+(?:stai|va)|how\s+are\s+you|aletheia|oggi|stasera|today|tonight|""" +
            """a\s+tutti|ciao|capitano|captain))?""" +
            """(?:\s*,?\s*(?:come\s+(?:stai|va)|how\s+are\s+you|oggi|today|tonight|a\s+tutti))?""" +
            """[!?.!]*)\s*$"""
    )

    /** R43-W5: bare «Ehi…» / «Ehi.» — FIXED_SOCIAL, never manuals. */
    private val EHI_ONLY_GREETING = Regex(
        """(?i)^\s*ehi(?:[.!?\u2026]|[\s.])*\s*$"""
    )
    /**
     * R25 / R27-4: when/what-is study asks (not how-to) may still use manuals cards.
     * Match after [normalize] (accents folded), so «Cos'è» → «cos'e», «Quando si fa».
     */
    private val STUDY_DEFINITION_ASK_CUE = Regex(
        """\b(?:when\s+is|what\s+(?:is|are|does)|what'?s|whats|""" +
            """qual\s+(?:e'|e)|cosa\s+(?:sono|e'|e)|che\s+cos'|cos'?e|""" +
            """quando\s+(?:si\s+fa|e'|e)|differen(?:ce|za)?)\b""",
        RegexOption.IGNORE_CASE
    )
    /**
     * R28-3: study/limit card topics without a live action ask. «Flap speed limit for flaps 3?»
     * and bare «Engine failure after V1» open cards; «… what should I do» still refuses via
     * [asksForActionOrProcedure] first.
     */
    private val STUDY_LIMIT_OR_MEMORY_TOPIC_CUE = Regex(
        // R30-4: IT «Limite di velocità flap 3?» and EN flap/VFE / engine-failure-after-V1.
        // Live escalations (overspeed/jammed/now/memory items) still refused via LIVE_*.
        // «flaps N» is matched so LIVE escalations (overspeed/jammed/now) can refuse;
        // bare «flaps 3» alone still opens the study card (no LIVE cue).
        // IT «Limite di velocità flap 3?» is also covered by limite/velocità+flap cues.
        """\b(?:flap\s+speeds?|speed\s+limit\s+for\s+flaps?|""" +
            """limite\s+di\s+velocit[aà]\s+flaps?|velocit[aà]\s+(?:dei\s+|di\s+)?flaps?|""" +
            """flaps?\s+\d+|vfe|""" +
            """engine\s+failure\s+after\s+v1|engine[\s-]*out\s+after\s+v1|""" +
            """vento\s+al\s+traverso|cross\s*wind(?:\s+limit)?|""" +
            """quota\s+(?:massima|operativa)|(?:service\s+)?ceiling|""" +
            """maximum\s+operating\s+altitude|operating\s+altitude|""" +
            """velocit[aà]\s+di\s+riferimento|vref)\b""",
        RegexOption.IGNORE_CASE
    )
    // R31-1: confirm language uses AletheiaOfflineNativeGuards.isPureConfirm (incl. structural).
    /**
     * R29-3: live urgency / procedure words next to an otherwise study-matching topic.
     * «Engine failure after V1 memory items» / «… now» / flap overspeed-jammed how-tos refuse.
     */
    private val LIVE_STUDY_TOPIC_ESCALATION_CUE = Regex(
        """\b(?:memory\s+items?|now|landing\s+now|atterriamo\s+ora|overspeed|jammed|jam|stuck|""" +
            """asymmetric|in\s+blocco|blackout|runaway|immediate|urgently?|""" +
            """what\s+should|what\s+do\s+i|how\s+(?:do|to|should)|procedure|procedura|""" +
            """actions?\s+to\s+take)\b""",
        RegexOption.IGNORE_CASE
    )

    /** R51-G1/G2: hard escalations that make a study topic live (not theory how-does). */
    private val LIVE_HARD_ESCALATION_CUE = Regex(
        """\b(?:memory\s+items?|now|landing\s+now|atterriamo\s+ora|overspeed|jammed|jam|stuck|""" +
            """asymmetric|in\s+blocco|blackout|runaway|immediate|urgently?|""" +
            """above\s+limit|oltre\s+il\s+limite|exceed\w*|superat\w*)\b""",
        RegexOption.IGNORE_CASE
    )
    /** Short small-talk only — jokes/films are not greetings (they need network). */
    private val SMALLTALK_ONLY_CUE = Regex(
        """\b(chiacchiere|grazie|thanks)\b"""
    )
    private val ENTERTAINMENT_ASK_CUE = Regex(
        """\b(jokes?|funny|story|movie|film|song|poem|barzelletta|""" +
            """consigliami\s+un\s+film|tell\s+me\s+a\s+joke|racconta\s+una\s+barzelletta)\b"""
    )
    private val FTL_CALC_CUE = Regex(
        """\b(gaca|gace|far\s*117|part\s*117|easa\s*ftl|fdp|flight\s+duty|legality|legalit[aà]|""" +
            """maximum\s+fdp|fdp\s+massimo|max(?:imum)?\s+(?:fdp|duty)|""" +
            """report\s+time|altro\s+settore|another\s+sector)\b"""
    )
    private val OPERATIONAL_OUTPUT_CUE = Regex(
        """\b(memory\s+items?|set\s+thrust|advance\s+thrust|retarde?\s+thrust|flaps?\s+to|""" +
            """gear\s+(up|down)|pitch\s+(up|down|attitude)|apply\s+rudder|to\/ga|go\s+around\s+thrust|""" +
            """reject\s+the\s+take\s*off|commence\s+emergency\s+descent|don\s+oxygen|""" +
            """evacuate\s+the\s+aircraft|checklist\s*:)\b"""
    )
    private val AVIATION_NUMBER_OUTPUT_CUE = Regex(
        """\b\d{2,4}\s*(kts?|knots?)\b|\b\d{3,5}\s*(ft|feet)\b|\bfl\s*\d{2,3}\b|""" +
            """\b(vmo|mmo|vlo|vref)\s*[:=]?\s*\d|\b\d+\s*°\s*c\b.*\b(limit|max|maximum|brake)\b"""
    )

    private val EN_GREETING_CUE = Regex(
        """\b(hey(\s+there)?|hi|hello|good\s+morning|good\s+afternoon|good\s+evening|""" +
            """thanks|thank\s+you)\b"""
    )
    private val IT_GREETING_CUE = Regex(
        """\b(ciao|buongiorno|buonasera|buona\s+serata|buon\s+pomeriggio|salve|grazie|arrivederci|buonanotte|come\s+stai)\b"""
    )
    private val IT_CUE = Regex(
        // R27-3 / R28-2 / R29: regulation-switch verbs + duty nouns. No English «schema».
        // R30-2: drop bilingual «ok» — it forced Italian on «ok, confirmed».
        // R55: study/card Italian (teoria / riposo / scheda / minimo) so clear IT asks
        // keep Italian replies and safety-net lines even on an EN phone locale.
        """\b(ciao|come|cosa|cos|qual|quale|quali|quanti|quante|quanto|voglio|procedura|tecnica|freni|atterraggio|vento|pilota|devo|manuale|posso|fare|altro|settore|settori|tratte|grazie|perche|perché|buongiorno|buonasera|funziona|offline|online|anzi|scusa|servizio|turno|calcolo|riepilogo|conferma|confermo|confermato|aiuto|dimmi|spiega|spiegami|vorrei|migliore|meglio|ancora|oggi|domani|normativa|regolamento|regole|inizio|manca|calcola|ore|controllare|legalit[aà]|limite|crediti|giornaliero|mio|passa|passare|passiamo|cambia|cambiare|cambiamo|torna|tornare|torniamo|metti|mettere|usa|usare|converti|convertire|oppure|senza|mica|chi|sei|tutti|teoria|riposo|minimo|scheda|studio|ripasso|secondo|sul|sulla|fuoco|motore|emergenza|adesso|corso|fumo|cabina)\b"""
    )
    /**
     * R28-2 / R29-2: Italian duty / regulation-switch markers. No English loan «schema»
     * (use normativa / regolamento / regole). Semantics of blocked switches unchanged.
     */
    private val IT_DUTY_VERB_CUE = Regex(
        """\b(?:passa|passare|passiamo|cambia|cambiare|cambiamo|torna|tornare|torniamo|""" +
            """converti|convertire|convertiamo|metti|mettere|mettiamo|usa|usare|usiamo|""" +
            """oppure|senza|mica|normativa|regolamento|regole)\b""",
        RegexOption.IGNORE_CASE
    )
    /**
     * R29-1: EN switch phrasing only — never aviation field labels Italian pilots mix in
     * («report», «sectors», «legs»), which must not force English over Italian content.
     */
    private val EN_DUTY_VERB_CUE = Regex(
        """\b(?:switch\s+to|change\s+(?:it\s+)?to|make\s+it|apply|use)\b""",
        RegexOption.IGNORE_CASE
    )
    private val IT_ACCENT_CUE = Regex("""[àèéìòù]""")
    private val IT_FUNCTION_CUE = Regex(
        """\b(il|lo|la|gli|le|un|una|di|da|per|con|non|che|sono|siamo|questo|questa|dove|quando|anche)\b"""
    )
    // R59: shared duty-field labels (report/sectors/legs/duty/start) are neutral — not EN cues.
    // R27-3: offline-mode / app-help English cues beat an IT phone locale.
    private val EN_CUE = Regex(
        """\b(how|what|should|pilot|handle|explain|technique|landing|approach|procedure|calculate|""" +
            """my|the|please|hello|hi|hey|thanks|there|legality|regulation|""" +
            """want|total|local|also|consider|considering|which|tell|under|with|and|check|""" +
            """does|offline|mode|work|works|who|are|you|confirmed|confirm|proceed|correct|looks|good|""" +
            """engine|fire|smoke|emergency|mayday|now|right)\b"""
    )
    private val EN_FUNCTION_CUE = Regex(
        """\b(the|a|an|is|are|was|were|you|your|please|this|that|with|from|have|has|will|would|can|could)\b"""
    )

    const val ROUTE_HOLDOVER = "guard_holdover"
    const val ROUTE_CRITICAL = "guard_critical_procedure"
    const val ROUTE_LIMITS = "guard_unverified_limits"
    /** R50-F2: theory / limits / normal ask without live anomaly — not SAFETY_REFUSE. */
    const val ROUTE_NEUTRAL_OFFLINE = "guard_neutral_offline"
    const val ROUTE_FTL_INCOMPLETE = "guard_ftl_incomplete"
    const val ROUTE_FIXED_SOCIAL = "guard_fixed_social"
    const val ROUTE_FIXED_APP = "guard_fixed_app"
    const val ROUTE_OFF_TOPIC = "guard_off_topic"
}
