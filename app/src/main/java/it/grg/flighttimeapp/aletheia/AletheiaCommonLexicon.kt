package it.grg.flighttimeapp.aletheia

import java.text.Normalizer

/**
 * R40-Q2: frequency lexicon of common IT/EN everyday words (HermitDave FrequencyWords 2018,
 * MIT — see `resources/aletheia/COMMON_WORDS_LICENSE.txt`) plus a closed hazard stem set.
 *
 * A leftover token is accepted for Confirm when it is a common everyday word and **not**
 * within Damerau-Levenshtein distance ≤2 of any hazard stem (so emergency typos stay UNREC).
 */
object AletheiaCommonLexicon {

    private val commonWords: Set<String> by lazy {
        loadResource("aletheia/common_words_en.txt") +
            loadResource("aletheia/common_words_it.txt")
    }

    /** Closed hazard / system / failure stems for near-miss gating (not the full SafetyGuards set). */
    private val HAZARD_STEMS = listOf(
        "smoke", "smok", "fumo", "fumi", "fume", "fumes", "vapor", "vapori",
        "fire", "fuoco", "incendio", "incend", "mayday",
        "decompress", "decompressione", "depressur", "depressurizzazione",
        "evacuat", "evacuando", "evacuare", "evacuazione",
        "icing", "ghiaccio", "givrage", "ghiacciamento", "ice",
        "fuel", "carburante", "hydraulic", "hydraulics", "idraulic", "idraulica",
        "carrello", "gear", "pressione", "pressure", "olio", "oil",
        "bleed", "elettrico", "elettrica", "electrical", "electric",
        "ossigeno", "oxygen", "freni", "brakes", "brake",
        "avionica", "avionics", "spinta", "thrust",
        "motore", "motori", "engine", "engines",
        "generator", "generators", "generatore", "generatori",
        "antiice", "antighiaccio", "antigelo",
        "jammed", "stuck", "frozen", "bloccati", "bloccato",
        "failure", "failed", "guasto", "avaria", "leak", "perdita", "perdendo",
        "flameout", "rollback", "surge", "stall", "stallo",
        "mancanza", "calo", "dropping", "falling", "decreasing",
        "enginefire", "cabinfire", "fuelleak", "gearunsafe", "lossofbraking",
        "flightcontrol", "flightcontrols", "comandivol"
    )

    fun isCommonEverydayWord(token: String): Boolean {
        val t = fold(token)
        if (t.length !in 3..15) return false
        if (!t.all { it in 'a'..'z' }) return false
        return t in commonWords
    }

    fun isNearHazardLexicon(token: String, maxDistance: Int = 2): Boolean {
        val t = fold(token)
        if (t.length < 3) return false
        for (stem in HAZARD_STEMS) {
            if (t == stem) return true
            if (kotlin.math.abs(t.length - stem.length) > maxDistance) continue
            if (damerauLevenshtein(t, stem) <= maxDistance) return true
        }
        return false
    }

    /** Accepted leftover for S1 Confirm: common word and not near a hazard stem. */
    fun isAcceptableNonDutyLeftover(token: String): Boolean =
        isCommonEverydayWord(token) && !isNearHazardLexicon(token, 2)

    private fun fold(token: String): String {
        val nfd = Normalizer.normalize(token.trim().lowercase(), Normalizer.Form.NFD)
        return buildString(nfd.length) {
            for (ch in nfd) {
                if (Character.getType(ch) != Character.NON_SPACING_MARK.toInt()) append(ch)
            }
        }
    }

    private fun loadResource(path: String): Set<String> {
        val stream = AletheiaCommonLexicon::class.java.classLoader?.getResourceAsStream(path)
            ?: return emptySet()
        return stream.bufferedReader().useLines { lines ->
            lines
                .map { it.trim().lowercase() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .map { fold(it) }
                .filter { it.length in 3..15 && it.all { ch -> ch in 'a'..'z' } }
                .toSet()
        }
    }

    /** Classic Damerau–Levenshtein (insert/delete/substitute/transpose). */
    internal fun damerauLevenshtein(a: String, b: String): Int {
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
}
