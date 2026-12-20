package it.grg.flighttimeapp.aletheia

/** Filtro d'uscita PR-4: toglie matricole d'aereo (HZ-xxx, VP-xxx) e numeri MSN dalle risposte del modello.
 *  Porting fedele di filtro_matricole.py v6 (stesse espressioni, stesso ordine, conteggio passo per passo).
 *  v6: gli invisibili non si cancellano prima del confronto; '~' = invisibili ammessi dentro la sigla, '\s' li comprende. */
object FiltroMatricole {
    private const val IV = """​-‍﻿­⁠"""
    private fun p(s: String): String = s.replace("""\s""", """[\s""" + IV + "]").replace("~", "[" + IV + "]*")
    private const val R1 = """(?<![A-Za-z0-9])(?:H~Z|V~P)~-~(?:[A-Z](?:~[A-Z]){1,2}(?:~\d){0,3}(?![A-Za-z0-9])|(?![A-Za-z0-9]))"""
    // Android usa ICU, gia Unicode per \s \d \b; il flag (?U) li e rifiutato (PatternSyntaxException, provato sul Samsung A07 20/12)
    private val REG = Regex(p("""\s*\(?""" + R1 + """\)?(?:\s*(?:,|/|and|-)\s*\(?""" + R1 + """\)?)*"""), RegexOption.IGNORE_CASE)
    private val UNO = Regex(p(R1), RegexOption.IGNORE_CASE)
    private val NUDO = Regex(p("""(Applicable\s+to:?\s*,?)\s*(?<![A-Za-z0-9])(?:H~Z|V~P)(?![A-Za-z0-9])(?!~-)"""))
    private val CODA = Regex(p(""",\s*(?<![A-Za-z0-9])(?:H~Z|V~P)(?![A-Za-z0-9])(?!~-)\s*([.;]?)\s*$"""))
    private val MSN = Regex(p("""\s*\(?(?<![A-Za-z0-9])M~S~N(?:~s)?\s*:?\s*\d(?:~\d){2,5}(?:\s*(?:,|/|-|and|to)\s*\d(?:~\d){2,5})*\)?"""), RegexOption.IGNORE_CASE)
    private val INVIS = Regex("[" + IV + "]")
    private val SPAZI = Regex("""[ \t]{2,}""")
    private val PRIMA_PUNT = Regex("""\s+([.,;:])""")

    /** Restituisce il testo pulito e il numero di sigle tolte (0 = testo invariato). */
    fun pulisci(t: String?): Pair<String?, Int> {
        if (t.isNullOrEmpty()) return Pair(t, 0)
        var n = 0
        var t2: String = t
        val passi = listOf(Triple(UNO, REG, ""), Triple(MSN, MSN, ""), Triple(NUDO, NUDO, "$1"), Triple(CODA, CODA, "$1"))
        for ((contatore, sostituto, tmpl) in passi) {
            val k = contatore.findAll(t2).count()
            n += k
            if (k > 0) t2 = sostituto.replace(t2, tmpl)
        }
        if (n == 0) return Pair(t, 0)
        t2 = INVIS.replace(t2, " ")
        t2 = SPAZI.replace(t2, " ")
        t2 = PRIMA_PUNT.replace(t2, "$1")
        return Pair(t2.trim(), n)
    }
}
