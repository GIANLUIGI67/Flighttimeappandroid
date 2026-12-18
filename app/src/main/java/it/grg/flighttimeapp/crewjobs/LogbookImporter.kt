package it.grg.flighttimeapp.crewjobs

import java.math.BigInteger
import kotlin.math.max

/**
 * Logbook importer (spec §5). A line-by-line port of docs/crew-jobs/logbook_import_reference.py:
 * every file in docs/crew-jobs/fixtures must give exactly its `.expected.json`.
 * Supports mccPILOTLOG, LogTen, ForeFlight and any CSV/TSV with a type and a total-time column.
 */
object LogbookImporter {

    const val UNKNOWN_TYPE = "UNKNOWN"

    enum class ImportUnit(val raw: String) { DECIMAL("decimal"), MINUTES("minutes") }

    data class Result(
        /** "tab", "semicolon" or "comma". */
        val delimiter: String,
        /** "decimal" or "minutes" (the unit actually used). */
        val unit: String,
        val flights: Int,
        val totalHours: Double,
        val entries: List<HoursEntry>,
        /** True when the file has PIC/SIC/PICUS columns (no position picker in the preview). */
        val hasRoles: Boolean
    )

    class NoHeaderException : Exception("no_header")

    private val TYPE = listOf("typecode", "aircrafttype", "actype", "acmodel", "aircraftmodel", "icaotype", "model", "type")
    private val REG = listOf("aircraftid", "registration", "reg", "tailnumber", "acreg", "aircraftreg", "aircraftregistration")
    private val TOTAL = listOf(
        "totaltime", "timetotal", "totalflighttime", "totalhours", "total", "flighttime",
        "blocktime", "totalduration", "duration", "hours"
    )
    private val PIC = listOf("pic", "timepic", "pictime", "p1", "pilotincommand", "timep1")
    private val SIC = listOf("sic", "timesic", "sictime", "p2", "copilot", "timecopilot", "secondincommand", "timep2")
    private val PICUS = listOf("picus", "timepicus", "p1us", "timep1us")

    private val nonAlnum = Regex("[^a-z0-9]")
    private val digitsOnly = Regex("""\d+""")
    private val decimalNumber = Regex("""[+-]?(\d+(\.\d*)?|\.\d+)([eE][+-]?\d+)?""")

    fun normHeader(cell: String): String = nonAlnum.replace(cell.lowercase(), "")

    fun decode(raw: ByteArray): String {
        val isUtf16 = raw.size >= 2 &&
            ((raw[0] == 0xFF.toByte() && raw[1] == 0xFE.toByte()) || (raw[0] == 0xFE.toByte() && raw[1] == 0xFF.toByte()))
        val text = if (isUtf16) String(raw, Charsets.UTF_16) else String(raw, Charsets.UTF_8)
        return text.trimStart('\uFEFF')
    }

    fun detectDelimiter(text: String): Char {
        val counts = linkedMapOf('\t' to 0, ';' to 0, ',' to 0)
        val lines = text.split("\n").filter { it.isNotBlank() }.take(20)
        for (line in lines) {
            var quoted = false
            for (ch in line) {
                if (ch == '"') quoted = !quoted
                else if (!quoted && ch in counts) counts[ch] = counts.getValue(ch) + 1
            }
        }
        var best = '\t'
        for (d in listOf('\t', ';', ',')) {
            if (counts.getValue(d) > counts.getValue(best)) best = d
        }
        return best
    }

    fun parseRows(text: String, delim: Char): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (quoted) {
                if (ch == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        cell.append('"')
                        i++
                    } else {
                        quoted = false
                    }
                } else {
                    cell.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> quoted = true
                    delim -> { row.add(cell.toString()); cell.setLength(0) }
                    '\n' -> {
                        row.add(cell.toString()); cell.setLength(0)
                        rows.add(row); row = mutableListOf()
                    }
                    '\r' -> {}
                    else -> cell.append(ch)
                }
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) {
            row.add(cell.toString())
            rows.add(row)
        }
        return rows
    }

    private fun findCol(header: List<String>, synonyms: List<String>): Int? {
        for (s in synonyms) {
            for ((j, h) in header.withIndex()) if (h == s) return j
        }
        return null
    }

    private fun cellAt(row: List<String>, j: Int?): String =
        if (j == null || j >= row.size) "" else row[j].trim()

    private fun isBlank(row: List<String>): Boolean = row.all { it.isBlank() }

    fun parseTime(cell: String, minutes: Boolean): Double {
        var s = cell.trim()
        if (s.isEmpty()) return 0.0
        if (':' in s) {
            val parts = s.split(":")
            val h = if (parts[0].isNotBlank()) parts[0].trim().toIntOrNull() ?: return 0.0 else 0
            val m = if (parts.size > 1 && parts[1].isNotBlank()) parts[1].trim().toIntOrNull() ?: return 0.0 else 0
            return max(0.0, h + m / 60.0)
        }
        s = s.replace(" ", "")
        if (',' in s && '.' !in s) s = s.replace(',', '.')
        else if (',' in s) s = s.replace(",", "")
        if (!decimalNumber.matches(s)) return 0.0
        val v = s.toDoubleOrNull() ?: return 0.0
        if (v.isNaN() || v.isInfinite() || v < 0) return 0.0
        return if (minutes) v / 60.0 else v
    }

    /**
     * @param unit null = auto-detect; otherwise the unit chosen in the preview.
     * @param defaultPosition position for the whole total when the file has no PIC/SIC/PICUS columns.
     */
    fun import(raw: ByteArray, unit: ImportUnit? = null, defaultPosition: String = CrewPosition.OTHER.code): Result {
        val text = decode(raw)
        val delim = detectDelimiter(text)
        val rows = parseRows(text, delim)
        val norm = rows.map { r -> r.map { normHeader(it) } }

        val hi = norm.indexOfFirst { h ->
            findCol(h, TOTAL) != null && (findCol(h, TYPE) != null || findCol(h, REG) != null)
        }
        if (hi < 0) throw NoHeaderException()
        val header = norm[hi]
        val cType = findCol(header, TYPE)
        val cReg = findCol(header, REG)
        val cTotal = findCol(header, TOTAL)!!
        val cPic = findCol(header, PIC)
        val cSic = findCol(header, SIC)
        val cPicus = findCol(header, PICUS)

        // ForeFlight: registration → type from the Aircraft table.
        val regMap = HashMap<String, String>()
        if (cType == null && cReg != null) {
            for ((i, h) in norm.withIndex()) {
                if (i == hi) continue
                val mr = findCol(h, REG)
                val mt = findCol(h, TYPE)
                if (mr != null && mt != null) {
                    for (r in rows.subList(i + 1, rows.size)) {
                        if (isBlank(r)) break
                        val reg = cellAt(r, mr).uppercase()
                        if (reg.isNotEmpty()) regMap[reg] = cellAt(r, mt).uppercase()
                    }
                    break
                }
            }
        }

        val data = rows.subList(hi + 1, rows.size)
            .filter { !isBlank(it) }
            .filter { r -> !normHeader(r.firstOrNull { it.isNotBlank() } ?: "").startsWith("total") }

        val minutes = when (unit) {
            ImportUnit.MINUTES -> true
            ImportUnit.DECIMAL -> false
            null -> {
                var m = "min" in header[cTotal]
                if (!m) {
                    val vals = data.map { cellAt(it, cTotal) }.filter { it.isNotEmpty() && ':' !in it }
                    if (vals.isNotEmpty() && vals.all { digitsOnly.matches(it) }) {
                        val nums = vals.map { BigInteger(it) }.sorted()
                        m = nums[nums.size / 2] > BigInteger.valueOf(24)
                    }
                }
                m
            }
        }

        val hasRoles = cPic != null || cSic != null || cPicus != null
        val sums = LinkedHashMap<Pair<String, String>, Double>()
        var total = 0.0
        var flights = 0

        fun add(t: String, pos: String, h: Double) {
            if (h > 0) sums[t to pos] = (sums[t to pos] ?: 0.0) + h
        }

        for (r in data) {
            var t = if (cType != null) cellAt(r, cType).uppercase() else regMap[cellAt(r, cReg).uppercase()] ?: ""
            if (t.isEmpty()) t = UNKNOWN_TYPE
            var tt = parseTime(cellAt(r, cTotal), minutes)
            val p = if (cPic != null) parseTime(cellAt(r, cPic), minutes) else 0.0
            val s = if (cSic != null) parseTime(cellAt(r, cSic), minutes) else 0.0
            val u = if (cPicus != null) parseTime(cellAt(r, cPicus), minutes) else 0.0
            if (hasRoles) {
                add(t, CrewPosition.CPT.code, p)
                add(t, CrewPosition.FO.code, s + u)
                add(t, CrewPosition.OTHER.code, if (tt - p - s - u > 0.0001) tt - p - s - u else 0.0)
                tt = max(tt, p + s + u)
            } else {
                add(t, defaultPosition, tt)
            }
            if (tt > 0) flights++
            total += tt
        }

        val entries = sums.map { (k, h) -> HoursEntry(k.first, k.second, CrewHours.round1(h)) }
            .filter { it.hours > 0 }
            .sortedWith(compareBy<HoursEntry> { it.type }.thenBy { CrewPosition.order(it.position) })

        return Result(
            delimiter = when (delim) { '\t' -> "tab"; ';' -> "semicolon"; else -> "comma" },
            unit = if (minutes) ImportUnit.MINUTES.raw else ImportUnit.DECIMAL.raw,
            flights = flights,
            totalHours = CrewHours.round1(total),
            entries = entries,
            hasRoles = hasRoles
        )
    }
}
