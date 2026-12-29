package it.grg.flighttimeapp.aletheia

/**
 * R40-Q1: offline replies never echo free user substrings. Tests assert citation via
 * fixed count / leftover / identifier / canonical-factor phrases instead of raw text.
 */
object AletheiaR40PrivacyAsserts {

    fun citesPriorUnusedCount(summary: String): Boolean =
        Regex(
            """\d+\s+earlier\s+messages?\s+not\s+used""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(summary) ||
            Regex(
                """\d+\s+(?:messaggio|messaggi)\s+precedent\w*\s+non\s+usat""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(summary)

    fun citesLeftoverWords(summary: String): Boolean =
        summary.contains("Not considered", ignoreCase = true) ||
            summary.contains("Non considerato", ignoreCase = true) ||
            summary.contains("unrecognized words", ignoreCase = true) ||
            summary.contains("parole non riconosciute", ignoreCase = true)

    fun citesNonCanonicalIds(summary: String): Boolean =
        summary.contains("Non-canonical identifiers", ignoreCase = true) ||
            summary.contains("Identificativi non canonici", ignoreCase = true)

    fun citesCanonicalFactor(summary: String): Boolean =
        summary.contains("augmented crew", ignoreCase = true) ||
            summary.contains("standby/reserve", ignoreCase = true) ||
            summary.contains("standby/riserva", ignoreCase = true) ||
            summary.contains("split duty/rest", ignoreCase = true) ||
            summary.contains("WOCL", ignoreCase = true) ||
            summary.contains("acclimatization", ignoreCase = true) ||
            summary.contains("commander extension", ignoreCase = true) ||
            summary.contains("recognized duty factor", ignoreCase = true) ||
            summary.contains("not covered", ignoreCase = true) ||
            summary.contains("non è coperto", ignoreCase = true)

    /** True when a prior-unused / leftover / factor cite is present (no raw echo required). */
    fun citesBlockedContent(summary: String): Boolean =
        citesPriorUnusedCount(summary) ||
            citesLeftoverWords(summary) ||
            citesNonCanonicalIds(summary) ||
            citesCanonicalFactor(summary) ||
            summary.contains("I noted", ignoreCase = true) ||
            summary.contains("preso nota", ignoreCase = true) ||
            summary.contains("rewrite", ignoreCase = true) ||
            summary.contains("riscrivi", ignoreCase = true)
}
