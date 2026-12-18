package it.grg.flighttimeapp.crewjobs

import java.util.Locale
import kotlin.math.floor

/** Hours rules (spec §2): merge, totals, formatting. */
object CrewHours {

    /** Spec §5.7 rounding, used everywhere a total is shown: floor(x*10 + 0.5) / 10. */
    fun round1(x: Double): Double = floor(x * 10 + 0.5) / 10

    /** One decimal, dot, no thousands separator (e.g. "1234.5"). */
    fun format1(x: Double): String = String.format(Locale.US, "%.1f", round1(x))

    fun normalizeType(raw: String): String = raw.trim().uppercase()

    /** Normalised entry: trimmed upper-case type, known position code, hours ≥ 0. */
    fun normalize(entry: HoursEntry): HoursEntry = HoursEntry(
        type = normalizeType(entry.type),
        position = CrewPosition.fromCode(entry.position).code,
        hours = if (entry.hours.isNaN() || entry.hours < 0) 0.0 else entry.hours
    )

    /**
     * Same as iOS `CrewCvLogic.merged`: rows with a blank type or hours <= 0 are dropped, types are
     * upper-cased, the same type+position is merged (hours added, rounded to one decimal), and the
     * result is sorted by type, then position (CPT, FO, SO, CC, OTHER).
     */
    fun merge(entries: List<HoursEntry>): List<HoursEntry> {
        val sums = LinkedHashMap<Pair<String, String>, Double>()
        for (raw in entries) {
            val e = normalize(raw)
            if (e.type.isEmpty() || e.hours <= 0.0) continue
            val key = e.type to e.position
            sums[key] = (sums[key] ?: 0.0) + e.hours
        }
        return sums.map { (k, h) -> HoursEntry(k.first, k.second, round1(h)) }
            .sortedWith(compareBy<HoursEntry> { it.type }.thenBy { CrewPosition.order(it.position) })
    }

    fun sumOfEntries(entries: List<HoursEntry>): Double = round1(merge(entries).sumOf { it.hours })

    /** Total time = override when it is above 0, otherwise the sum of all entries (0 means no override). */
    fun totalTime(cv: CrewCv): Double =
        cv.hoursTotalOverride?.takeIf { it > 0 }?.let { round1(it) } ?: sumOfEntries(cv.hoursEntries)

    /** Totals per position, in CPT, FO, SO, CC, OTHER order, only positions with entries. */
    fun totalsByPosition(entries: List<HoursEntry>): List<Pair<String, Double>> {
        val merged = merge(entries)
        return CrewPosition.codes.mapNotNull { code ->
            val list = merged.filter { it.position == code }
            if (list.isEmpty()) null else code to round1(list.sumOf { it.hours })
        }
    }

    // ---- Aircraft families (spec "Aircraft families"): port of normalizeType/extractTypes in functions/crew_jobs.js ----

    /** Family of a matched text: a fixed code, a function of the match, or null = matched text compacted. */
    private val typePatterns: List<Pair<Regex, Any?>> = listOf(
        Regex("""(?<![A-Z0-9])A ?3(?:18|19|20|21)(?:NEO|CEO)?(?![0-9])|(?<![A-Z0-9])A2[01]N(?![A-Z0-9])|(?<![A-Z0-9])A32[01]N(?![A-Z0-9])""", RegexOption.IGNORE_CASE) to "A320",
        Regex("""(?<![A-Z0-9])A ?220(?![0-9])|(?<![A-Z0-9])BCS[13](?![A-Z0-9])|(?<![A-Z0-9])CS ?(?:100|300)(?![0-9])""", RegexOption.IGNORE_CASE) to "A220",
        Regex("""(?<![A-Z0-9])A ?30\d(?![0-9])""", RegexOption.IGNORE_CASE) to "A300",
        Regex("""(?<![A-Z0-9])A ?33\d(?:NEO)?(?![0-9])""", RegexOption.IGNORE_CASE) to "A330",
        Regex("""(?<![A-Z0-9])A ?34\d(?![0-9])""", RegexOption.IGNORE_CASE) to "A340",
        Regex("""(?<![A-Z0-9])A ?35(?:\d|K)(?![0-9])""", RegexOption.IGNORE_CASE) to "A350",
        Regex("""(?<![A-Z0-9])A ?38\d(?![0-9])""", RegexOption.IGNORE_CASE) to "A380",
        Regex("""(?<![A-Z0-9])B3[89]M(?![A-Z0-9])""", RegexOption.IGNORE_CASE) to "B737",
        Regex("""(?<![A-Z0-9])B?7([3-8])7(?![0-9])""", RegexOption.IGNORE_CASE) to { m: MatchResult -> "B7" + m.groupValues[1] + "7" },
        Regex("""(?<![A-Z0-9])B7([3-8])[0-9A-Z]F?(?![A-Z0-9])""", RegexOption.IGNORE_CASE) to { m: MatchResult -> "B7" + m.groupValues[1] + "7" },
        Regex("""(?<![A-Z0-9])E ?(?:170|175|190|195|290|295)(?![0-9])|(?<![A-Z0-9])E75[LS](?![A-Z0-9])|(?<![A-Z0-9])ERJ ?1[79]\d(?![0-9])|E-?JETS?(?![A-Z])""", RegexOption.IGNORE_CASE) to "E-JET",
        Regex("""(?<![A-Z0-9])ERJ ?1[34]5(?![0-9])|(?<![A-Z0-9])E1[34]5(?![0-9])""", RegexOption.IGNORE_CASE) to "ERJ145",
        Regex("""(?<![A-Z0-9])ATR(?: ?(?:42|72))?(?![0-9])|(?<![A-Z0-9])AT[47][2-6](?![A-Z0-9])""", RegexOption.IGNORE_CASE) to "ATR",
        Regex("""Q ?400|DHC-?8|DASH ?8|(?<![A-Z0-9])DH8[A-D](?![A-Z0-9])""", RegexOption.IGNORE_CASE) to "DASH8",
        Regex("""(?<![A-Z0-9])CRJ ?(?:\d{3,4}|[279X])?(?![0-9])""", RegexOption.IGNORE_CASE) to "CRJ",
        Regex("""(?<![A-Z0-9])MD-?11(?![0-9])""", RegexOption.IGNORE_CASE) to "MD11",
        Regex("""GULFSTREAM|(?<![A-Z0-9])G-?(?:IV|V|[2-7]\d0)(?:ER|SP)?(?![A-Z0-9])|(?<![A-Z0-9])GLF\d(?![A-Z0-9])""", RegexOption.IGNORE_CASE) to "GULFSTREAM",
        Regex("""GLOBAL ?(?:5000|5500|6000|6500|7500|8000|EXPRESS)|(?<![A-Z0-9])GLEX(?![A-Z0-9])""", RegexOption.IGNORE_CASE) to "GLOBAL",
        Regex("""CHALLENGER|(?<![A-Z0-9])CL-?[36]\d\d(?![0-9])""", RegexOption.IGNORE_CASE) to "CHALLENGER",
        Regex("""CITATION|(?<![A-Z0-9])CJ[1-4]?\+?(?![A-Z0-9])""", RegexOption.IGNORE_CASE) to "CITATION",
        Regex("""FALCON ?\d""", RegexOption.IGNORE_CASE) to "FALCON",
        Regex("""LEARJET""", RegexOption.IGNORE_CASE) to "LEARJET",
        Regex("""PHENOM""", RegexOption.IGNORE_CASE) to "PHENOM",
        Regex("""PRAETOR""", RegexOption.IGNORE_CASE) to "PRAETOR",
        Regex("""(?<![A-Z0-9])PC-?12(?![0-9])""", RegexOption.IGNORE_CASE) to "PC12",
        Regex("""(?<![A-Z0-9])PC-?24(?![0-9])""", RegexOption.IGNORE_CASE) to "PC24",
        Regex("""KING ?AIR|(?<![A-Z0-9])B350(?![0-9])""", RegexOption.IGNORE_CASE) to "KINGAIR",
        Regex("""(?<![A-Z0-9])(?:AW1\d\d|H1[3-7]\d|EC1[3-7]5|S-?92|S-?76)(?![0-9])""", RegexOption.IGNORE_CASE) to null,
    )

    private fun extractFamilies(text: String): List<String> {
        val found = sortedSetOf<String>()
        for ((re, fam) in typePatterns) {
            for (m in re.findAll(text)) {
                @Suppress("UNCHECKED_CAST")
                when (fam) {
                    null -> found += m.value.uppercase().replace(Regex("""[\s-]"""), "")
                    is String -> found += fam
                    else -> found += (fam as (MatchResult) -> String)(m)
                }
            }
        }
        return found.toList()
    }

    /** One typed aircraft type to its family; unknown types stay as typed (trimmed, upper-case); blank/UNKNOWN is "". */
    fun family(type: String): String {
        val t = type.trim().uppercase()
        if (t.isEmpty() || t == "UNKNOWN") return ""
        return extractFamilies(t).firstOrNull() ?: t
    }

    /** Label of a group of typed types in one family (spec rule 3). */
    fun familyLabel(family: String, types: Collection<String>): String {
        val distinct = types.map { it.trim().uppercase() }.filter { it.isNotEmpty() }.toSortedSet()
        return if (distinct.isEmpty() || distinct == setOf(family)) family
        else "$family (${distinct.joinToString(", ")})"
    }

    data class FamilyTotal(
        val family: String,
        val label: String,
        val hours: Double,
        val byPosition: List<Pair<String, Double>>
    )

    /** Totals per aircraft family, sorted by family code; rows still merge by exact type + position. */
    /** Grouping key for totals: the family, or the type itself when it has none (e.g. "UNKNOWN"), as on iOS. */
    fun familyKey(type: String): String = family(type).ifEmpty { normalizeType(type) }

    fun totalsByFamily(entries: List<HoursEntry>): List<FamilyTotal> =
        merge(entries).groupBy { familyKey(it.type) }
            .map { (fam, list) ->
                FamilyTotal(
                    family = fam,
                    label = familyLabel(fam, list.map { it.type }),
                    hours = round1(list.sumOf { it.hours }),
                    byPosition = CrewPosition.codes.mapNotNull { code ->
                        val l = list.filter { it.position == code }
                        if (l.isEmpty()) null else code to round1(l.sumOf { it.hours })
                    }
                )
            }
            .sortedBy { it.family }

    private val commaThousands = Regex("""\d{1,3}(,\d{3})+(\.\d+)?""")
    private val dotThousands = Regex("""\d{1,3}(\.\d{3})+(,\d+)?""")
    private val plainDecimal = Regex("""\d+([.,]\d+)?""")
    private val leadingDecimal = Regex("""[.,]\d+""")

    /**
     * A number typed by a person, same rule as iOS `CrewCvLogic.parseNumber`: groups of exactly three
     * digits are thousands ("12,500", "12.500", "1,234.5", "1.234,5"); otherwise a comma or dot is the
     * decimal mark ("1,5", "12,50", "1500.5"). A leading decimal mark (".5") is also accepted.
     * Anything else (text, "1,2,3", blank) is null.
     */
    fun parseNumber(raw: String?): Double? {
        val s = raw.orEmpty().trim()
        return when {
            s.isEmpty() -> null
            commaThousands.matches(s) -> s.replace(",", "").toDoubleOrNull()
            dotThousands.matches(s) -> s.replace(".", "").replace(',', '.').toDoubleOrNull()
            plainDecimal.matches(s) || leadingDecimal.matches(s) -> s.replace(',', '.').toDoubleOrNull()
            else -> null
        }
    }

    /** Parses a typed hours value (see [parseNumber]). */
    fun parseHours(raw: String): Double? = parseNumber(raw)
}

/** Applies a logbook import to the CV (spec §5 preview choices). */
object CrewLogbookApply {
    fun apply(cv: CrewCv, imported: List<HoursEntry>, replace: Boolean, addTypesToRatings: Boolean): CrewCv {
        val hours = if (replace) CrewHours.merge(imported) else CrewHours.merge(cv.hoursEntries + imported)
        // «Replace my hours» also clears the total override, so the total becomes the imported sum.
        val override = if (replace) null else cv.hoursTotalOverride
        var ratings = cv.typeRatings
        if (addTypesToRatings) {
            val have = ratings.map { it.trim().uppercase() }.toMutableSet()
            val added = mutableListOf<String>()
            for (e in imported) {
                val t = CrewHours.normalizeType(e.type)
                if (t.isEmpty() || t == LogbookImporter.UNKNOWN_TYPE || t in have) continue
                have += t
                added += t
            }
            ratings = ratings + added
        }
        return cv.copy(hoursEntries = hours, hoursTotalOverride = override, typeRatings = ratings)
    }
}
