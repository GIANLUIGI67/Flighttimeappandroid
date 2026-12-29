package it.grg.flighttimeapp.aletheia

/**
 * On-device manuals-first index for Offline and Online client routing.
 * Returns study-aid framing that points crews to AFM / FCOM / SOP —
 * never invents aircraft-specific fuel, flap, IRS, or FTL numbers.
 * R25-5: Italian titles/bodies keep the same official references and no invented numbers.
 */
object AletheiaManuals {
    data class Entry(
        val keywords: List<String>,
        val title: String,
        val body: String,
        val titleIt: String,
        val bodyIt: String,
        /** Higher wins when multiple keyword sets match. */
        val priority: Int = 0
    )

    private val entries = listOf(
        Entry(
            keywords = listOf("v1", "decision speed"),
            title = "V1 — Decision speed",
            titleIt = "V1 — Velocità di decisione",
            priority = 10,
            body = """
                Study aid only — not operational guidance for any aircraft or runway.
                1. In certification and performance literature, V1 is the take-off decision speed used when building take-off data.
                2. Exact reject / continue criteria, speeds, and procedures are aircraft-specific and condition-specific.
                3. Before any real-world decision, use the current AFM / FCOM performance data and your operator SOPs for that aircraft, runway, weight, and conditions.
                4. Do not treat this summary as a substitute for those manuals.
            """.trimIndent(),
            bodyIt = """
                Solo ausilio allo studio — non è guida operativa per alcun aeromobile o pista.
                1. Nella letteratura di certificazione e prestazioni, V1 è la velocità di decisione al decollo usata per costruire i dati di decollo.
                2. I criteri esatti di reject / continue, le velocità e le procedure dipendono da aeromobile e condizioni.
                3. Prima di ogni decisione reale, usa i dati AFM / FCOM attuali e le SOP dell'operatore per quell'aeromobile, pista, peso e condizioni.
                4. Non trattare questo riepilogo come sostituto di quei manuali.
            """.trimIndent()
        ),
        Entry(
            keywords = listOf("v2", "take-off safety", "takeoff safety"),
            title = "V2 — Take-off safety speed",
            titleIt = "V2 — Velocità di sicurezza al decollo",
            priority = 10,
            body = """
                Study aid only.
                1. V2 is the take-off safety speed used for the initial climb with one engine inoperative.
                2. Climb gradient and obstacle clearance come from the certified AFM performance profile for that aircraft and conditions.
                3. Use the AFM / FCOM numbers for your weight, thrust, flap, and runway — do not invent speeds here.
            """.trimIndent(),
            bodyIt = """
                Solo ausilio allo studio.
                1. V2 è la velocità di sicurezza al decollo usata per la salita iniziale con un motore inoperativo.
                2. Gradiente di salita e clearance ostacoli vengono dal profilo di prestazioni certificato AFM per quell'aeromobile e condizioni.
                3. Usa i numeri AFM / FCOM per peso, thrust, flap e pista — non inventare velocità qui.
            """.trimIndent()
        ),
        Entry(
            keywords = listOf(
                "vref", "reference landing", "landing speed",
                // R30-4: Italian study phrasing
                "velocità di riferimento", "velocita di riferimento"
            ),
            title = "VREF — Reference landing speed",
            titleIt = "VREF — Velocità di riferimento all'atterraggio",
            priority = 10,
            body = """
                Study aid only.
                1. VREF is the reference landing approach speed in the landing configuration.
                2. Operators add corrections for wind, ice, and malfunctions as published in the AFM / FCOM / SOP.
                3. Stabilised approach criteria still apply before continuing to land.
            """.trimIndent(),
            bodyIt = """
                Solo ausilio allo studio.
                1. VREF è la velocità di riferimento in avvicinamento nella configurazione di atterraggio.
                2. Gli operatori aggiungono correzioni per vento, ghiaccio e avarie come pubblicato in AFM / FCOM / SOP.
                3. I criteri di avvicinamento stabilizzato restano obbligatori prima di continuare all'atterraggio.
            """.trimIndent()
        ),
        Entry(
            keywords = listOf(
                "go-around", "go around", "missed approach", "riattaccata",
                // R46-A4: balked landing closes like go-around study card.
                "balked landing", "balked"
            ),
            title = "Go-around / missed approach",
            titleIt = "Riattaccata / missed approach",
            priority = 8,
            // R25-1: no maneuver steps (thrust/pitch/config) — study framing only.
            body = """
                Study aid only.
                1. A go-around is flown whenever the approach is unstable, visual references are lost, or ATC / crew decision requires it.
                2. Thrust, pitch, configuration and the missed-approach path are aircraft- and operator-specific — never invent those steps here.
                3. Confirm memory items and missed-approach procedure in the current QRH / FCOM / SOP for your aircraft.
            """.trimIndent(),
            bodyIt = """
                Solo ausilio allo studio.
                1. Si esegue una riattaccata quando l'avvicinamento è instabile, si perdono i riferimenti visivi, o lo richiedono ATC / equipaggio.
                2. Thrust, assetto, configurazione e traiettoria di missed approach dipendono da aeromobile e operatore — non inventare quei passi qui.
                3. Conferma memory items e procedura di missed approach nel QRH / FCOM / SOP attuali del tuo aeromobile.
            """.trimIndent()
        ),
        Entry(
            keywords = listOf("decision height", "dh ", " mda", "minimum descent"),
            title = "DH vs MDA",
            titleIt = "DH vs MDA",
            priority = 8,
            body = """
                Study aid only.
                1. Decision Height (DH/DA) applies to precision approaches with vertical guidance.
                2. Minimum Descent Altitude (MDA) applies to non-precision approaches without continuous vertical guidance to the runway.
                3. At DH, decide to land or go around. At MDA, do not descend further without the required visual references — use the approach plate and operator SOP.
            """.trimIndent(),
            bodyIt = """
                Solo ausilio allo studio.
                1. Decision Height (DH/DA) si applica agli avvicinamenti di precisione con guida verticale.
                2. Minimum Descent Altitude (MDA) si applica agli avvicinamenti non di precisione senza guida verticale continua fino alla pista.
                3. Alla DH, decidi di atterrare o riattaccare. Alla MDA, non scendere oltre senza i riferimenti visivi richiesti — usa la carta di avvicinamento e le SOP dell'operatore.
            """.trimIndent()
        ),
        Entry(
            keywords = listOf("sterile", "sterile cockpit", "critical phase"),
            title = "Sterile cockpit",
            titleIt = "Sterile cockpit",
            priority = 5,
            body = """
                Study aid only.
                1. During critical phases of flight, crew conversation is limited to duties essential for safe operation.
                2. Typical sterile periods include taxi, take-off, climb below sterile altitude, approach and landing as defined by the operator OM-A / SOP.
            """.trimIndent(),
            bodyIt = """
                Solo ausilio allo studio.
                1. Nelle fasi critiche di volo, la conversazione di equipaggio è limitata ai compiti essenziali per la sicurezza.
                2. I periodi sterili tipici includono rullaggio, decollo, salita sotto l'altitudine sterile, avvicinamento e atterraggio come definiti da OM-A / SOP dell'operatore.
            """.trimIndent()
        ),
        Entry(
            keywords = listOf(
                "memory item", "memory items", "ecam",
                "engine failure after v1", "engine-out", "engine out",
                "engine failure", "one engine", "oei",
                // R27-4: Italian study phrasing
                "avaria motore", "motore inoperativo", "memory item per avaria"
            ),
            title = "Memory items / engine-out — study framing",
            titleIt = "Memory items / motore inoperativo — inquadramento studio",
            priority = 20,
            body = """
                Study aid only — not a substitute for QRH / ECAM / AFM memory items.
                1. Memory items are immediate actions performed without the checklist when delay would be unsafe.
                2. After memory items, confirm with the written checklist / ECAM / QRH for that aircraft and failure.
                3. Engine-out after V1 / OEI climb profiles, pitch targets, and acceleration altitudes are type-specific — open the current AFM / FCOM / QRH for your A320 / aircraft and operator SOP.
                4. This app does not invent thrust, pitch, speed, or configuration numbers. Ask for the specific memory-item title if you want a study outline of the sequence (without numbers).
            """.trimIndent(),
            bodyIt = """
                Solo ausilio allo studio — non sostituisce i memory items di QRH / ECAM / AFM.
                1. I memory items sono azioni immediate eseguite senza checklist quando il ritardo sarebbe pericoloso.
                2. Dopo i memory items, conferma con la checklist scritta / ECAM / QRH per quell'aeromobile e quell'avaria.
                3. Profili di salita engine-out dopo V1 / OEI, assetti e altitudini di accelerazione sono specifici del tipo — apri AFM / FCOM / QRH attuali del tuo A320 / aeromobile e le SOP dell'operatore.
                4. Questa app non inventa numeri di thrust, assetto, velocità o configurazione. Chiedi il titolo specifico del memory item se vuoi uno schema di studio della sequenza (senza numeri).
            """.trimIndent()
        ),
        Entry(
            keywords = listOf(
                "fuel limitation", "fuel limitations", "limitazioni del carburante",
                "carburante", "fuel capacity", "fuel tank", "jet a1", "jet a-1", "jet a‑1"
            ),
            title = "Fuel limitations — consult AFM / FCOM",
            titleIt = "Limitazioni carburante — consulta AFM / FCOM",
            priority = 25,
            body = """
                Study aid only — no invented fuel figures.
                1. Usable fuel capacity, tank distribution, unusable fuel, temperature / freeze limits, and imbalance limits are aircraft- and configuration-specific.
                2. For A320 family (including Neo), open the current AFM / FCOM LIMITATIONS and FUEL chapters for that MSN / engine option — do not use memorised or chat-invented kg/L numbers.
                3. Jet A-1 storage and freeze properties belong in the fuel specification and operator fuel policy; confirm with company manuals before planning.
                4. If you need a study outline, say which limit class (capacity, imbalance, temperature, feeding) and which aircraft — answers here stay qualitative until verified in AFM/FCOM.
            """.trimIndent(),
            bodyIt = """
                Solo ausilio allo studio — nessuna cifra di carburante inventata.
                1. Capacità utilizzabile, distribuzione serbatoi, carburante inutilizzabile, limiti di temperatura / freeze e sbilanciamento dipendono da aeromobile e configurazione.
                2. Per la famiglia A320 (incluso Neo), apri i capitoli LIMITATIONS e FUEL di AFM / FCOM attuali per quell'MSN / opzione motore — non usare kg/L memorizzati o inventati in chat.
                3. Conservazione e proprietà di freeze del Jet A-1 appartengono alla specifica carburante e alla policy dell'operatore; conferma sui manuali aziendali prima di pianificare.
                4. Se ti serve uno schema di studio, indica la classe di limite (capacità, sbilanciamento, temperatura, alimentazione) e l'aeromobile — qui le risposte restano qualitative finché non verificate su AFM/FCOM.
            """.trimIndent()
        ),
        Entry(
            keywords = listOf(
                "flap", "flaps", "slat", "slats", "vfe", "conf 1", "conf 2", "conf 3",
                // R30-4: Italian flap speed-limit study phrasing
                "limite di velocità flap", "limite di velocita flap",
                "velocità flap", "velocita flap", "velocità flaps", "velocita flaps"
            ),
            title = "Flap / slat limitations — consult AFM speeds",
            titleIt = "Limitazioni flap / slat — consulta le velocità AFM",
            priority = 25,
            body = """
                Study aid only — no invented flap speeds.
                1. Maximum flap / slat operating speeds (VFE) and altitude with high lift extended are published in the AFM / FCOM LIMITATIONS for that aircraft.
                2. For A320 family (Ceo/Neo), use the current AFM speed card / FCOM LIMITATIONS — do not invent kt/s rates or CONF speeds from chat memory.
                3. Configuration changes follow FCOM SOPs and memory items; verify against the QRH when abnormal.
                4. Study framing only: high-lift devices have maximum speeds that decrease as more flap is selected — exact numbers are in the AFM.
            """.trimIndent(),
            bodyIt = """
                Solo ausilio allo studio — nessuna velocità flap inventata.
                1. Le velocità massime di esercizio flap / slat (VFE) e l'altitudine con high lift estesi sono pubblicate in AFM / FCOM LIMITATIONS per quell'aeromobile.
                2. Per la famiglia A320 (Ceo/Neo), usa la speed card AFM / FCOM LIMITATIONS attuali — non inventare kt o velocità CONF dalla memoria della chat.
                3. I cambi di configurazione seguono SOP FCOM e memory items; verifica sul QRH in caso di avaria.
                4. Solo inquadramento studio: i dispositivi high-lift hanno velocità massime che diminuiscono con più flap — i numeri esatti sono nell'AFM.
            """.trimIndent()
        ),
        Entry(
            keywords = listOf("irs ", " irs", "inertial", "adr ", "adirs"),
            title = "IRS / ADIRS limitations — consult AFM / FCOM",
            titleIt = "Limitazioni IRS / ADIRS — consulta AFM / FCOM",
            priority = 25,
            body = """
                Study aid only — no invented IRS accuracy or alignment numbers.
                1. IRS / ADIRS alignment times, operating envelopes, and navigation-mode limitations are in the AFM / FCOM for your aircraft.
                2. For A320neo (or any type), open LIMITATIONS and NAVIGATION / ADIRS chapters — do not invent position-error metres or update rates here.
                3. Abnormal IRS procedures belong in the QRH / ECAM — follow those, not chat summaries.
            """.trimIndent(),
            bodyIt = """
                Solo ausilio allo studio — nessun numero inventato di accuratezza o allineamento IRS.
                1. Tempi di allineamento IRS / ADIRS, inviluppi operativi e limiti di modalità navigazione sono in AFM / FCOM del tuo aeromobile.
                2. Per A320neo (o qualsiasi tipo), apri i capitoli LIMITATIONS e NAVIGATION / ADIRS — non inventare metri di errore di posizione o rate di aggiornamento qui.
                3. Le procedure IRS anormali appartengono a QRH / ECAM — segui quelle, non i riepiloghi in chat.
            """.trimIndent()
        ),
        Entry(
            keywords = listOf(
                "limitazioni", "limitations", "a320 neo", "a320neo", "airbus limit",
                // R30-4 / R32-5: IT/EN crosswind / ceiling / max operating altitude study phrasing
                "vento al traverso", "crosswind", "cross wind", "cross-wind",
                "quota massima", "quota operativa", "quota massima operativa",
                "service ceiling", "operating ceiling",
                "maximum operating altitude", "max operating altitude", "operating altitude"
            ),
            title = "Aircraft limitations — manuals first",
            titleIt = "Limitazioni aeromobile — prima i manuali",
            priority = 5,
            body = """
                Study aid only.
                1. Operating limitations (altitude, speeds, weights, temperatures, systems) live in the AFM / FCOM LIMITATIONS for that exact aircraft and engine option.
                2. This client will not invent SOP, fuel, IRS, flap, or performance numbers.
                3. Name the system (fuel, flaps, IRS, speeds, …) and open the matching AFM / FCOM section, or switch to a manuals-matched keyword question.
            """.trimIndent(),
            bodyIt = """
                Solo ausilio allo studio.
                1. Le limitazioni operative (quota, velocità, pesi, temperature, sistemi) sono in AFM / FCOM LIMITATIONS per quell'aeromobile e opzione motore esatti.
                2. Questo client non inventa numeri SOP, carburante, IRS, flap o prestazioni.
                3. Indica il sistema (carburante, flap, IRS, velocità, …) e apri la sezione AFM / FCOM corrispondente, oppure fai una domanda con parole chiave dei manuali.
            """.trimIndent()
        ),
        Entry(
            keywords = listOf(
                "ftl", "far 117", "far117", "easa ftl", "gaca", "duty time", "flight time",
                "ore di volo", "tempo di servizio", "fdp", "wocl", "riposo", "legality",
                "legalità", "legalita", "settori", "sectors", "inizio duty", "report time"
            ),
            title = "FTL / duty — study framing",
            titleIt = "FTL / servizio — inquadramento studio",
            priority = 30,
            body = """
                Study aid for flight- and duty-time schemes (FAR 117, EASA FTL, GACA, OM-A).
                1. To check legality Offline I need: applicable scheme (FAR 117 / EASA FTL / GACA / company OM-A), local report/duty start time, and number of sectors (flown + planned).
                2. FDP maxima, WOCL effects, extensions, and rest depend on those inputs and the current regulation — I will not invent a FDP number without them.
                3. Always verify with your operator OM-A, rostering tool, and the applicable authority rules before signing on.
                4. Example Offline ask: "GACA, 05:00 inizio duty, 4 settori" — then compare the study outline to OM-A.
            """.trimIndent(),
            bodyIt = """
                Ausilio allo studio per schemi di tempo di volo e di servizio (FAR 117, EASA FTL, GACA, OM-A).
                1. Per verificare la legalità Offline mi servono: schema applicabile (FAR 117 / EASA FTL / GACA / OM-A aziendale), ora locale di inizio report/duty, e numero di settori (volati + pianificati).
                2. Massimi FDP, effetti WOCL, estensioni e riposo dipendono da quei dati e dalla normativa vigente — non invento un numero FDP senza di essi.
                3. Verifica sempre con OM-A dell'operatore, strumento di rostering e regole dell'autorità prima del firm-on.
                4. Esempio Offline: "GACA, 05:00 inizio duty, 4 settori" — poi confronta lo schema di studio con l'OM-A.
            """.trimIndent()
        )
    )

    fun lookup(question: String, locale: String = "en"): Pair<String, AletheiaSource>? {
        // R31-3: strip benign study-intent prefixes before topic matching.
        val stripped = stripStudyIntentPrefix(question)
        val q = stripped.lowercase()
        val hit = entries
            .filter { entry -> entry.keywords.any { kw -> containsKeyword(q, kw) } }
            .maxByOrNull { it.priority }
            ?: return null
        // R9.2: bare factor / FTL fragments never open the card; complete topic asks still do
        // (including study phrasing like "A320 memory item…" / "flap limit speeds VFE").
        if (!isCompleteTopicQuestion(stripped)) return null
        val it = locale.lowercase().startsWith("it")
        val title = if (it) hit.titleIt else hit.title
        val body = if (it) hit.bodyIt else hit.body
        val sourceLine = if (it) {
            "Fonte: concetti AFM / FCOM / SOP dell'operatore. Conferma con la documentazione attuale del tuo aeromobile e della compagnia."
        } else {
            "Source: AFM / FCOM / operator SOP concepts. Confirm with your current aircraft and company documentation."
        }
        val answer = buildString {
            append(title)
            append("\n\n")
            append(body)
            append("\n\n")
            append(sourceLine)
        }
        return answer to AletheiaSource.MANUALS
    }

    /**
     * True when the prompt is a complete topic ask (question or multi-word study request).
     * Bare assertions/fragments that only name rest, WOCL, FDP, or another duty factor
     * return false so they enter pending words instead of the study card.
     */
    fun isCompleteTopicQuestion(question: String): Boolean {
        val q = stripStudyIntentPrefix(question).trim().lowercase()
        if (q.isEmpty()) return false
        // R28-1 / R30-3 / R32-4: bare FTL scheme labels (optionally with conversational
        // fillers or «la normativa è …» / «the regulation is …») are calculator fragments —
        // not the FTL study card. Opening the card would rememberPriorUnused and poison
        // 2-/3-turn piecemeal confirm.
        val schemeSurface = stripConversationalDutyFillers(stripRegulationDeclarationWrapper(q))
        if (BARE_FTL_SCHEME_FRAGMENT.matches(q) ||
            BARE_FTL_SCHEME_FRAGMENT.matches(stripConversationalDutyFillers(q)) ||
            BARE_FTL_SCHEME_FRAGMENT.matches(schemeSurface)
        ) {
            return false
        }
        // R30-4: bare verified speed / limit tokens (VREF, V1, …) are complete study asks.
        if (BARE_STUDY_SPEED_TOKEN.matches(q)) return true
        if (q.contains('?')) return true
        val askLead = Regex(
            """^(?:what|what's|whats|how|when|where|why|which|who|""" +
                """qual(?:e|i)?|come|quando|dove|perch[eé]|che\s+cos'|cosa|""" +
                """spiega|explain|dimmi|tell\s+me|can\s+you\s+(?:explain|tell)|""" +
                """cos'[eè]|cos'e|define|definition|meaning|significa)\b"""
        ).containsMatchIn(q)
        if (askLead) return true
        // Duty-factor assertions/fragments are never a manuals card (R9.2), even if long.
        if (AletheiaOfflineNativeGuards.hasBlockingDutyFactorCue(question)) return false
        val tokens = q.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        // Multi-word study requests ("A320neo limitations", "flap limit speeds VFE").
        return tokens.size >= 2
    }

    /**
     * R31-3 / R32-5: «domanda di studio», «per studio», «study:», «study question»
     * before the topic — optional comma/colon after the prefix.
     */
    private fun stripStudyIntentPrefix(question: String): String =
        question.replace(
            Regex(
                """^\s*(?:domanda\s+di\s+studio|per\s+studio|study(?:\s+question)?)\s*[,:]?\s*""",
                RegexOption.IGNORE_CASE
            ),
            ""
        ).trim()

    /** Bare scheme-only turns that start piecemeal duty (not «What is EASA FTL?»). */
    private val BARE_FTL_SCHEME_FRAGMENT = Regex(
        """^\s*(?:gaca|gace|easa(?:\s*ftl)?|far\s*117|far117|part\s*117|ftl)\s*$""",
        RegexOption.IGNORE_CASE
    )

    /**
     * R32-4: strip «la normativa è» / «the regulation is» wrappers so the remaining
     * scheme label is treated as a calculator fragment, not a study card.
     */
    private fun stripRegulationDeclarationWrapper(q: String): String =
        q.replace(
            Regex(
                """^\s*(?:(?:la\s+)?normativa(?:\s+(?:e'|è|e|is))?\s+|(?:the\s+)?regulation(?:\s+is)?\s+)""",
                RegexOption.IGNORE_CASE
            ),
            ""
        ).trim()

    /** R30-4: single-token verified study cards (not live procedure asks). */
    private val BARE_STUDY_SPEED_TOKEN = Regex(
        """^\s*(?:v(?:ref|1|2|fe|mo|le|lo)|mmo)\s*[?.!]*\s*$""",
        RegexOption.IGNORE_CASE
    )

    /** R30-3: strip harmless openers so «listen EASA FTL» stays a calculator fragment. */
    private fun stripConversationalDutyFillers(q: String): String =
        q.replace(
            Regex(
                """\b(?:listen|senti|allora|ciao|hi|hey|hello|salve|please|pls|""" +
                    """grazie|thanks|scusa|sorry)\b""",
                RegexOption.IGNORE_CASE
            ),
            " "
        ).replace(Regex("""\s+"""), " ").trim()

    /**
     * Keyword match that respects word starts: "riyadh" must not hit "dh", "first" must not hit "irs",
     * "v2500" must not hit "v2". Short keywords (4 chars or fewer) must be whole words; longer ones may
     * continue (plurals such as "fuel tanks").
     */
    internal fun containsKeyword(q: String, keyword: String): Boolean {
        val kw = keyword.trim()
        if (kw.isEmpty()) return false
        var from = 0
        while (true) {
            val i = q.indexOf(kw, from)
            if (i < 0) return false
            val leftOk = i == 0 || !q[i - 1].isLetterOrDigit()
            val end = i + kw.length
            val rightOk = kw.length > 4 || end == q.length || !q[end].isLetterOrDigit()
            if (leftOk && rightOk) return true
            from = i + 1
        }
    }

    /** True when the prompt is clearly aviation / FTL / procedures study. */
    fun isAviationTopic(question: String): Boolean {
        if (lookup(question) != null) return true
        val q = question.lowercase()
        val hints = listOf(
            "aircraft", "airplane", "aeroplane", "aereo", "flight", "volo", "pilot", "crew",
            "runway", "taxi", "takeoff", "take-off", "landing", "approach", "cruise",
            "airbus", "boeing", "a320", "a330", "b737", "qrh", "fcom", "afm", "sop",
            "mel", "ecam", "efis", "autopilot", "thrust", "flap", "gear", "metar", "atis",
            "notam", "holdover", "anti-ice", "cabin", "pressur", "ftl", "duty", "fdp"
        )
        return hints.any { q.contains(it) }
    }

    /**
     * Narrow offline refusal: religion and coding only. General knowledge and travel
     * must reach the on-device model; safety-critical aviation is handled separately.
     */
    fun isClearlyOffDomainForOffline(question: String): Boolean {
        if (isAviationTopic(question)) return false
        val q = question.lowercase()
        val off = listOf(
            "bible", "bibbia", "quran", "corano", "torah", "thora",
            "profet", "prophet", "jesus", "muhammad", "allah", "church", "mosque",
            "python", "javascript", "function in", "scrivi una funzione", "code snippet"
        )
        return off.any { q.contains(it) }
    }
}
