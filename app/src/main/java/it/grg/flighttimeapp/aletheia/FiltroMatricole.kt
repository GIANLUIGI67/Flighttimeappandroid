package it.grg.flighttimeapp.aletheia

/** Filtro d'uscita PR-4: toglie matricole d'aereo (HZ-xxx, VP-xxx) e numeri MSN dalle risposte del modello.
 *  Porting fedele di filtro_matricole.py (stesse espressioni, stesso ordine, conteggio passo per passo). */
object FiltroMatricole {
    private const val R1 = """(?<![A-Za-z0-9])(?:HZ|VP)-(?:[A-Z]{2,3}\d{0,3}(?![A-Za-z0-9])|(?![A-Za-z0-9]))"""
    // Android usa ICU, gia Unicode per \s \d \b; il flag (?U) li e rifiutato (PatternSyntaxException, provato sul Samsung A07 20/12)
    private const val U = ""
    private val REG = Regex(U + """\s*\(?""" + R1 + """\)?(?:\s*(?:,|/|and|-)\s*\(?""" + R1 + """\)?)*""", RegexOption.IGNORE_CASE)
    private val UNO = Regex(U + R1, RegexOption.IGNORE_CASE)
    private val NUDO = Regex(U + """(Applicable\s+to:?\s*,?)\s*(?<![A-Za-z0-9])(?:HZ|VP)(?![A-Za-z0-9])(?!-)""")
    private val CODA = Regex(U + """,\s*(?<![A-Za-z0-9])(?:HZ|VP)(?![A-Za-z0-9])(?!-)\s*([.;]?)\s*$""")
    private val MSN = Regex(U + """\s*\(?(?<![A-Za-z0-9])MSNs?\s*:?\s*\d{3,6}(?:\s*(?:,|/|-|and|to)\s*\d{3,6})*\)?""", RegexOption.IGNORE_CASE)
    // caratteri invisibili (zero-width, BOM, trattino morbido): tolti prima del confronto (R1 DeepSeek 20/12)
    private val INVIS = Regex("""[\u200B-\u200D\uFEFF\u00AD\u2060]""")
    private val SPAZI = Regex("""[ \t]{2,}""")
    private val PRIMA_PUNT = Regex(U + """\s+([.,;:])""")

    /** Restituisce il testo pulito e il numero di sigle tolte (0 = testo invariato). */
    fun pulisci(t: String?): Pair<String?, Int> {
        if (t.isNullOrEmpty()) return Pair(t, 0)
        var n = 0
        var t2: String = INVIS.replace(t, "")
        val passi = listOf(Triple(UNO, REG, ""), Triple(MSN, MSN, ""), Triple(NUDO, NUDO, "$1"), Triple(CODA, CODA, "$1"))
        for ((contatore, sostituto, tmpl) in passi) {
            val k = contatore.findAll(t2).count()
            n += k
            if (k > 0) t2 = sostituto.replace(t2, tmpl)
        }
        if (n == 0) return Pair(t, 0)
        t2 = SPAZI.replace(t2, " ")
        t2 = PRIMA_PUNT.replace(t2, "$1")
        return Pair(t2.trim(), n)
    }
}
