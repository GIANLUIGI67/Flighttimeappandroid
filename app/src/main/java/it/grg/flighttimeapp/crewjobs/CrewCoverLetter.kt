package it.grg.flighttimeapp.crewjobs

/**
 * English cover letter built on the device from the CV (spec §6). Any sentence whose data is empty is
 * skipped. The «including …» part names the CV entries whose type is in the posting's aircraft types,
 * largest first, at most two.
 */
object CrewCoverLetter {

    fun subject(posting: CrewJobPosting, cv: CrewCv): String {
        val title = posting.title.trim()
        val name = cv.fullName.trim()
        return if (name.isEmpty()) "Application: $title" else "Application: $title – $name"
    }

    /** Rows grouped by family + position (hours added); `type` of each result is the family label (spec rule 5). */
    fun matchingEntries(cv: CrewCv, posting: CrewJobPosting): List<HoursEntry> {
        val families = posting.aircraftTypes.map { CrewHours.family(it) }.filter { it.isNotEmpty() }.toSet()
        return CrewHours.merge(cv.hoursEntries)
            .filter { CrewHours.family(it.type) in families && it.hours > 0 }
            .groupBy { CrewHours.family(it.type) to it.position }
            .map { (key, list) ->
                HoursEntry(CrewHours.familyLabel(key.first, list.map { it.type }), key.second, CrewHours.round1(list.sumOf { it.hours }))
            }
            .sortedWith(compareByDescending<HoursEntry> { it.hours }
                .thenBy { it.type }
                .thenBy { CrewPosition.order(it.position) })
            .take(2)
    }

    /** Position labels used in the letter (title case, as in the iOS reference output). */
    fun letterLabel(position: String): String = CrewPosition.fromCode(position).englishLabel

    private fun entryPhrase(e: HoursEntry): String =
        "${CrewHours.format1(e.hours)} hours on ${e.type} as ${letterLabel(e.position)}"

    /** «an» when the role starts with a vowel letter A, E, I, O, U (case-insensitive), else «a». */
    fun article(role: String): String =
        if (role.firstOrNull()?.uppercaseChar() in setOf('A', 'E', 'I', 'O', 'U')) "an" else "a"

    fun build(cv: CrewCv, posting: CrewJobPosting): String {
        val paragraphs = mutableListOf<String>()
        paragraphs += "Dear Hiring Team,"

        val title = posting.title.trim()
        val company = posting.company.trim()
        when {
            title.isNotEmpty() && company.isNotEmpty() ->
                paragraphs += "I would like to apply for the $title position at $company."
            title.isNotEmpty() -> paragraphs += "I would like to apply for the $title position."
            company.isNotEmpty() -> paragraphs += "I would like to apply for a position at $company."
        }

        val experience = mutableListOf<String>()
        val role = cv.roleTitle.trim()
        val total = CrewHours.totalTime(cv)
        val including = matchingEntries(cv, posting)
            .takeIf { it.isNotEmpty() }
            ?.joinToString(" and ", prefix = ", including ") { entryPhrase(it) }
            .orEmpty()
        val hoursPart = if (total > 0) "${CrewHours.format1(total)} hours total time$including" else ""
        when {
            role.isNotEmpty() && hoursPart.isNotEmpty() -> experience += "I am ${article(role)} $role with $hoursPart."
            role.isNotEmpty() -> experience += "I am ${article(role)} $role."
            hoursPart.isNotEmpty() -> experience += "I have $hoursPart."
        }
        val licences = cv.licences.map { it.trim() }.filter { it.isNotEmpty() }
        if (licences.isNotEmpty()) experience += "I hold ${licences.joinToString("; ")}."
        val ratings = cv.typeRatings.map { it.trim() }.filter { it.isNotEmpty() }
        if (ratings.isNotEmpty()) experience += "Type ratings: ${ratings.joinToString(", ")}."
        if (experience.isNotEmpty()) paragraphs += experience.joinToString("\n")

        paragraphs += "My CV is attached. I am available for interview at your convenience."

        val closing = mutableListOf("Kind regards,")
        val name = cv.fullName.trim()
        if (name.isNotEmpty()) closing += name
        val contact = listOf(cv.email.trim(), cv.phone.trim()).filter { it.isNotEmpty() }
        if (contact.isNotEmpty()) closing += contact.joinToString(" · ")
        paragraphs += closing.joinToString("\n")

        return paragraphs.joinToString("\n\n")
    }
}
