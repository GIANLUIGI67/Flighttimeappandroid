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
     * Entries with the same type and position are merged (hours added), keeping the order in which
     * each type+position first appears. Rows without a type and without hours are dropped.
     */
    fun merge(entries: List<HoursEntry>): List<HoursEntry> {
        val sums = LinkedHashMap<Pair<String, String>, Double>()
        for (raw in entries) {
            val e = normalize(raw)
            if (e.type.isEmpty() && e.hours <= 0.0) continue
            val key = e.type to e.position
            sums[key] = (sums[key] ?: 0.0) + e.hours
        }
        return sums.map { (k, h) -> HoursEntry(k.first, k.second, h) }
    }

    fun sumOfEntries(entries: List<HoursEntry>): Double = merge(entries).sumOf { it.hours }

    /** Total time = override if set, otherwise the sum of all entries. */
    fun totalTime(cv: CrewCv): Double = cv.hoursTotalOverride ?: sumOfEntries(cv.hoursEntries)

    /** Totals per position, in CPT, FO, SO, OTHER order, only positions with entries. */
    fun totalsByPosition(entries: List<HoursEntry>): List<Pair<String, Double>> {
        val merged = merge(entries)
        return CrewPosition.codes.mapNotNull { code ->
            val list = merged.filter { it.position == code }
            if (list.isEmpty()) null else code to list.sumOf { it.hours }
        }
    }

    /** Totals per aircraft type, sorted by type. */
    fun totalsByType(entries: List<HoursEntry>): List<Pair<String, Double>> =
        merge(entries).groupBy { it.type }
            .map { (type, list) -> type to list.sumOf { it.hours } }
            .sortedBy { it.first }

    /** Parses a typed hours value: digits with an optional comma or dot decimal. */
    fun parseHours(raw: String): Double? {
        val s = raw.trim()
        if (!Regex("""\d+([.,]\d+)?|[.,]\d+""").matches(s)) return null
        return s.replace(',', '.').toDoubleOrNull()
    }
}

/** Applies a logbook import to the CV (spec §5 preview choices). */
object CrewLogbookApply {
    fun apply(cv: CrewCv, imported: List<HoursEntry>, replace: Boolean, addTypesToRatings: Boolean): CrewCv {
        val hours = if (replace) CrewHours.merge(imported) else CrewHours.merge(cv.hoursEntries + imported)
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
        return cv.copy(hoursEntries = hours, typeRatings = ratings)
    }
}
