package it.grg.flighttimeapp.aletheia

import java.text.Normalizer

/**
 * R41/R42: closed non-duty leftover allowlist (hand-curated, no third-party frequency lists).
 *
 * HermitDave FrequencyWords / OpenSubtitles content was removed: upstream content is
 * CC-BY-SA-4.0 (not suitable for a commercial app), the prior MIT-only notice was wrong,
 * and Damerau≤2 against short hazard stems both passed critical/anomaly terms and
 * rejected ordinary duty friction words (volo~olio, flying~falling, …).
 *
 * Acceptance is exact membership in [CLOSED_ALLOWLIST_TOKENS] / phrases only.
 * [CRITICAL_DISTANCE_STEMS] and [ANOMALY_WORDS_NEVER_ALLOWLIST] back the property test:
 * every allowlist token must be Damerau ≥2 from every critical stem/inflection, and no
 * anomaly word may appear in the allowlist.
 *
 * R42-V1: removed help/aiuto/aiuti (distress words are never courtesy); added lot +
 * polite calculator request phrases; mayday/sos/help-alone are critical cues elsewhere.
 */
object AletheiaCommonLexicon {

    /**
     * Everyday / functional leftovers accepted for Confirm / words-ack (R39 closed set,
     * extended by hand in R41/R42). Never includes anomaly, emergency, or distress words.
     */
    val CLOSED_ALLOWLIST_TOKENS: Set<String> = setOf(
        // Greetings / soft social
        // R49-E7 / R50-F5: «tutti» / «capitano» / «come» / «va» for afternoon variants.
        "buongiorno", "buonasera", "buonanotte", "buon", "pomeriggio", "tutti", "salve", "ciao", "saluti",
        "capitano", "captain", "comandante", "come", "va", "vai",
        "hi", "hey", "hello", "ehi", "morning", "afternoon", "evening",
        "grazie", "thanks", "thank", "thx", "prego", "mille", "tante", "much", "lot",
        "scusa", "scusi", "scusami", "sorry", "excuse", "eccomi", "cortesia",
        "please", "pls", "kindly",
        "ok", "okay", "va", "bene", "okey", "perfetto",
        "favore", "per", "un", "una", "attimo", "momento", "sec", "second", "moment",
        "just", "one", "a", "the", "di", "del",
        "good", "giorno", "sera", "stasera", "tonight", "oggi", "domani",
        "tomorrow", "today", "mattina",
        // Functional (no distress: help/aiuto/aiuti removed in R42-V1)
        "schema", "scheme", "veloce", "quick", "question", "domanda", "dunque",
        "mi", "me", "you", "can", "could", "would",
        // R41: «ask»/«asking» excluded — Damerau 1 from critical «mask».
        "vorrei", "dimmi", "dici", "tell", "breve", "briefly",
        "simply", "semplice", "rapidamente", "quickly", "qui", "here", "there",
        "ancora", "again", "quindi", "allora", "anyway",
        // R44-X4: magari/forse/perhaps stay OUT of the allowlist — R14 uncertainty when
        // tied to a duty value must keep blocking (not courtesy strip → silent calc).
        "gentilmente",
        // Calculator / duty friction words that are NOT hazards
        // «fare» alone is Damerau 1 from critical «fire» — only via phrase «potresti fare».
        "calcolo", "calculate", "calcola", "calcolare", "calcoli", "previsti",
        "puoi", "potresti",
        "serve", "volo", "voli", "flying", "fly",
        // Wait / hold-on / acknowledgement fillers («hold on» is a phrase below)
        "aspetta", "wait", "hold"
    )

    /** Multi-word leftovers matched as a whole residue / soft-aside phrase. */
    val CLOSED_ALLOWLIST_PHRASES: List<Regex> = listOf(
        Regex("""^good\s+(?:morning|afternoon|evening)$"""),
        // R48-C6 / R50-F5: Italian afternoon / evening greetings (declared; FIXED_SOCIAL).
        Regex(
            """^buon\s+pomeriggio(?:\s+(?:a\s+tutti|ciao|capitano|come\s+va))?\??$"""
        ),
        Regex(
            """^buonasera(?:\s+(?:a\s+tutti|ciao|capitano|come\s+va))?\??$"""
        ),
        Regex(
            """^salve(?:\s+(?:a\s+tutti|ciao|capitano|come\s+va))?\??$"""
        ),
        Regex("""^ciao(?:\s+(?:a\s+tutti|buon\s+pomeriggio|buonasera))?\??$"""),
        Regex("""^come\s+va\??$"""),
        // R48-C5: polite openers with optional trailing ? (declared; parse-gate only).
        Regex("""^(?:hi|hey|hello|ciao|salve|buongiorno|buonasera)\??$"""),
        Regex("""^(?:can|could|would)\s+you(?:\s+please)?(?:\s+calculate)?\??$"""),
        Regex("""^per\s+favore(?:\s+calcola)?\??$"""),
        Regex("""^calcola(?:\s+per\s+favore)?\??$"""),
        Regex("""^ok\s+un\s+attimo$"""),
        Regex("""^va\s+bene$"""),
        Regex("""^per\s+favore$"""),
        Regex("""^thank\s+you$"""),
        Regex("""^grazie\s+mille$"""),
        Regex("""^grazie\s+tante$"""),
        Regex("""^thanks\s+a\s+lot$"""),
        Regex("""^mi\s+dici\??$"""),
        Regex("""^quick\s+one\??$"""),
        Regex("""^scusa(?:mi)?\??$"""),
        Regex("""^hold\s+on$"""),
        Regex("""^wait\s+(?:a\s+)?(?:sec|second|moment|please)?$"""),
        Regex("""^perfetto(?:\s+grazie)?$"""),
        Regex("""^ok\s+grazie$"""),
        Regex("""^va\s+bene(?:\s+grazie)?$"""),
        // R42-V1: polite calculator / ask phrases (no help/aiuto distress)
        Regex("""^puoi\s+calcolare\??$"""),
        Regex("""^potresti\s+fare\??$"""),
        Regex("""^mi\s+calcoli\??$"""),
        Regex("""^could\s+you\s+tell\s+me\??$"""),
        Regex("""^would\s+you\s+calculate\??$"""),
        // R43-W5: hand-written polite calc ask (tokens already allowlisted; phrase for residue).
        Regex("""^can\s+you\s+calculate\??$"""),
        // R47-B6: additional polite EN openers (closed lexicon; declared reason — parse gate).
        Regex("""^could\s+you\s+calculate\??$"""),
        Regex("""^kindly\s+calculate\??$"""),
        Regex("""^(?:can|could|would)\s+you(?:\s+please)?\??$""")
    )

    /**
     * Critical emergency stems + inflections for the distance property test.
     * Allowlist tokens (length ≥3) must stay Damerau ≥2 from every entry.
     *
     * Excludes short failure predicates that collide with everyday duty words
     * (surge↔serve, falling↔flying, calo↔can/ciao) — those are never allowlisted
     * by exact match anyway, and the closed allowlist does not use Damerau acceptance.
     */
    val CRITICAL_DISTANCE_STEMS: List<String> = listOf(
        "smoke", "smok", "fumo", "fumi", "fume", "fumes", "vapor", "vapori",
        "fire", "fuoco", "incendio", "incend", "mayday", "fiamme", "fiamma", "flames",
        "burning", "burnt", "brucia", "bruciato",
        "decompress", "decompressione", "depressur", "depressurizzazione",
        "evacuat", "evacuando", "evacuare", "evacuazione",
        "icing", "ghiaccio", "givrage", "ghiacciamento",
        "fuel", "carburante", "hydraulic", "hydraulics", "idraulic", "idraulica",
        "carrello", "pressione", "pressure",
        "bleed", "elettrico", "elettrica", "electrical", "electric",
        "ossigeno", "oxygen", "freni", "brakes", "brake",
        "avionica", "avionics", "spinta", "thrust",
        "motore", "motori", "engine", "engines",
        "generator", "generators", "generatore", "generatori",
        "antiice", "antighiaccio", "antigelo",
        "jammed", "stuck", "frozen", "bloccati", "bloccato", "jam", "freeze",
        "failure", "failed", "guasto", "avaria", "leak", "perdita", "perdendo",
        "flameout", "rollback",
        "enginefire", "cabinfire", "fuelleak", "gearunsafe", "lossofbraking",
        "flightcontrol", "flightcontrols", "comandivol",
        "emergenza", "emergency", "explosion", "crash", "panic", "mask",
        "elevator", "rudder", "aileron", "flap", "slat", "spoiler", "trim", "stabilizer",
        "equilibratore", "timone", "alettori", "alettone", "ipersostentatori",
        // R42-V1: distress / pan-pan / sos never allowlisted
        "aiuto", "aiuti", "help", "sos", "panpan", "blackout", "stabilizzatore"
    )

    /**
     * Anomaly / warning descriptors that must never enter the closed allowlist
     * (exact membership property test).
     */
    val ANOMALY_WORDS_NEVER_ALLOWLIST: Set<String> = setOf(
        "strano", "rumore", "odore", "puzza", "allarme", "warning", "alert", "spia",
        "light", "hot", "caldo", "noise", "smell", "smells", "burning", "burnt",
        "sparks", "shaking", "weird", "problem", "fault", "error", "wrong",
        "emergenza", "emergency", "fiamme", "brucia", "explosion", "crash", "panic",
        "mask", "jam", "freeze", "smoke", "fire", "fumo", "fuoco",
        "aiuto", "aiuti", "help", "sos", "mayday"
    )

    fun isClosedAllowlistToken(token: String): Boolean {
        val t = fold(token)
        if (t.isEmpty()) return false
        if (t in CLOSED_ALLOWLIST_TOKENS) return true
        return CLOSED_ALLOWLIST_PHRASES.any { it.matches(t) }
    }

    /** Accepted leftover for S1 Confirm: closed allowlist only (R41/R42). */
    fun isAcceptableNonDutyLeftover(token: String): Boolean = isClosedAllowlistToken(token)

    fun fold(token: String): String {
        val nfd = Normalizer.normalize(token.trim().lowercase(), Normalizer.Form.NFD)
        return buildString(nfd.length) {
            for (ch in nfd) {
                if (Character.getType(ch) != Character.NON_SPACING_MARK.toInt()) append(ch)
            }
        }
    }

    /** Classic Damerau–Levenshtein (insert/delete/substitute/transpose). */
    fun damerauLevenshtein(a: String, b: String): Int {
        val n = a.length
        val m = b.length
        if (n == 0) return m
        if (m == 0) return n
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in 0..n) dp[i][0] = i
        for (j in 0..m) dp[0][j] = j
        for (i in 1..n) {
            for (j in 1..m) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                dp[i][j] = minOf(
                    dp[i - 1][j] + 1,
                    dp[i][j - 1] + 1,
                    dp[i - 1][j - 1] + cost
                )
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    dp[i][j] = minOf(dp[i][j], dp[i - 2][j - 2] + cost)
                }
            }
        }
        return dp[n][m]
    }

    /** True when [token] is within [maxDistance] of any critical stem (property helper). */
    fun isNearCriticalStem(token: String, maxDistance: Int = 1): Boolean {
        val t = fold(token)
        if (t.length < 3) return false
        for (stem in CRITICAL_DISTANCE_STEMS) {
            if (t == stem) return true
            if (kotlin.math.abs(t.length - stem.length) > maxDistance) continue
            if (damerauLevenshtein(t, stem) <= maxDistance) return true
        }
        return false
    }
}
