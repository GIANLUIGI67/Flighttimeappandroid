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

    /** Totals per aircraft type, sorted by type. */
    fun totalsByType(entries: List<HoursEntry>): List<Pair<String, Double>> =
        merge(entries).groupBy { it.type }
            .map { (type, list) -> type to round1(list.sumOf { it.hours }) }
            .sortedBy { it.first }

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
