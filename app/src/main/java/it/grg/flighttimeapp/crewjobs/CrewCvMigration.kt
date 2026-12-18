package it.grg.flighttimeapp.crewjobs

/**
 * Migration from the old all-strings CV (spec §2): each old list field is split on new lines into
 * trimmed non-empty items; the old `totalHours` string becomes `hoursTotalOverride` when it is a plain
 * number (comma or dot decimal, no other text), otherwise it is kept in `hoursNote`.
 */
object CrewCvMigration {

    data class LegacyCv(
        val fullName: String = "",
        val email: String = "",
        val phone: String = "",
        val base: String = "",
        val roleTitle: String = "",
        val licences: String = "",
        val typeRatings: String = "",
        val totalHours: String = "",
        val employers: String = "",
        val training: String = "",
        val languages: String = "",
        val summary: String = ""
    )

    private val plainNumber = Regex("""\d+([.,]\d+)?""")

    fun splitLines(raw: String?): List<String> =
        raw.orEmpty().split("\n").map { it.trim() }.filter { it.isNotEmpty() }

    /** Returns the override if [raw] is a plain number, else null. */
    fun parseTotalOverride(raw: String?): Double? {
        val s = raw.orEmpty().trim()
        if (!plainNumber.matches(s)) return null
        return s.replace(',', '.').toDoubleOrNull()
    }

    fun migrate(old: LegacyCv): CrewCv {
        val override = parseTotalOverride(old.totalHours)
        return CrewCv(
            fullName = old.fullName,
            email = old.email,
            phone = old.phone,
            base = old.base,
            roleTitle = old.roleTitle,
            summary = old.summary,
            licences = splitLines(old.licences),
            typeRatings = splitLines(old.typeRatings),
            employers = splitLines(old.employers),
            training = splitLines(old.training),
            languages = splitLines(old.languages),
            hoursEntries = emptyList(),
            hoursTotalOverride = override,
            hoursNote = if (override == null) old.totalHours.trim() else ""
        )
    }
}
