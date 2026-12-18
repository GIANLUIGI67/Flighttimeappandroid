package it.grg.flighttimeapp.crewjobs

/**
 * Firestore `crew_jobs/{uid}` payload (spec §4), written with merge. Old app versions read the string
 * fields, so they are kept and filled from the lists. [serverTimestamp] is the Firestore
 * `FieldValue.serverTimestamp()` sentinel, injected so this stays plain Kotlin.
 */
object CrewJobsPayload {

    fun joinList(items: List<String>): String =
        items.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")

    /**
     * Legacy `cv.hours` string, same as iOS: "Total: {total} h" (only when there are entries or an
     * override above 0), one line per entry in merged order, then hoursNote.
     */
    fun legacyHoursString(cv: CrewCv): String {
        val merged = CrewHours.merge(cv.hoursEntries)
        val lines = mutableListOf<String>()
        if (merged.isNotEmpty() || (cv.hoursTotalOverride ?: 0.0) > 0) {
            lines += "Total: ${CrewHours.format1(CrewHours.totalTime(cv))} h"
        }
        for (e in merged) {
            lines += "${e.type} ${e.position}: ${CrewHours.format1(e.hours)} h"
        }
        val note = cv.hoursNote.trim()
        if (note.isNotEmpty()) lines += note
        return lines.joinToString("\n")
    }

    fun cvMap(cv: CrewCv): Map<String, Any?> {
        fun clean(list: List<String>) = list.map { it.trim() }.filter { it.isNotEmpty() }
        val merged = CrewHours.merge(cv.hoursEntries)
        return linkedMapOf(
            "fullName" to cv.fullName.trim(),
            "email" to cv.email.trim(),
            "phone" to cv.phone.trim(),
            "base" to cv.base.trim(),
            "roleTitle" to cv.roleTitle.trim(),
            "summary" to cv.summary.trim(),
            "licences" to joinList(cv.licences),
            "typeRatings" to joinList(cv.typeRatings),
            "employers" to joinList(cv.employers),
            "training" to joinList(cv.training),
            "languages" to joinList(cv.languages),
            "hours" to legacyHoursString(cv),
            "licencesList" to clean(cv.licences),
            "typeRatingsList" to clean(cv.typeRatings),
            "employersList" to clean(cv.employers),
            "trainingList" to clean(cv.training),
            "languagesList" to clean(cv.languages),
            "hoursEntries" to merged.map {
                linkedMapOf("type" to it.type, "position" to it.position, "hours" to it.hours)
            },
            "hoursTotalOverride" to cv.hoursTotalOverride,
            "hoursTotal" to CrewHours.totalTime(cv),
            "hoursNote" to cv.hoursNote.trim(),
            "photoStoragePath" to cv.photoStoragePath
        )
    }

    fun build(
        cv: CrewCv,
        activelyLooking: Boolean,
        categories: Collection<CrewJobCategory>,
        serverTimestamp: Any
    ): Map<String, Any?> = linkedMapOf(
        "cv" to cvMap(cv),
        "activelyLooking" to activelyLooking,
        "categories" to categories.map { it.raw }.distinct().sorted(),
        "cvUpdatedAt" to serverTimestamp,
        "updatedAt" to serverTimestamp
    )

    /**
     * Reads a `cv` map back (new device / reinstall). Prefers the lists; falls back to the legacy
     * strings through the migration rule when an older app wrote only strings.
     */
    @Suppress("UNCHECKED_CAST")
    fun parseCv(map: Map<String, Any?>?): CrewCv {
        if (map == null) return CrewCv()
        fun str(key: String) = map[key] as? String ?: ""
        fun list(listKey: String, legacyKey: String): List<String> {
            val l = map[listKey] as? List<*>
            return l?.mapNotNull { (it as? String)?.trim() }?.filter { it.isNotEmpty() }
                ?: CrewCvMigration.splitLines(str(legacyKey))
        }
        val rawEntries = map["hoursEntries"] as? List<*>
        val entries = rawEntries?.mapNotNull { item ->
            val m = item as? Map<String, Any?> ?: return@mapNotNull null
            HoursEntry(
                type = m["type"] as? String ?: "",
                position = m["position"] as? String ?: CrewPosition.OTHER.code,
                hours = (m["hours"] as? Number)?.toDouble() ?: 0.0
            )
        }
        val override: Double?
        val note: String
        if (rawEntries != null || map.containsKey("hoursTotalOverride") || map.containsKey("hoursNote")) {
            override = (map["hoursTotalOverride"] as? Number)?.toDouble()
            note = str("hoursNote")
        } else {
            override = CrewCvMigration.parseTotalOverride(str("hours"))
            note = if (override == null) str("hours").trim() else ""
        }
        return CrewCv(
            fullName = str("fullName"),
            email = str("email"),
            phone = str("phone"),
            base = str("base"),
            roleTitle = str("roleTitle"),
            summary = str("summary"),
            licences = list("licencesList", "licences"),
            typeRatings = list("typeRatingsList", "typeRatings"),
            employers = list("employersList", "employers"),
            training = list("trainingList", "training"),
            languages = list("languagesList", "languages"),
            hoursEntries = CrewHours.merge(entries.orEmpty()),
            hoursTotalOverride = override,
            hoursNote = note,
            photoStoragePath = str("photoStoragePath")
        )
    }
}

/**
 * What a first cloud read (`crew_jobs/{uid}`, new device or reinstall) may change locally. The CV is
 * taken only when nothing is stored locally; looking/categories only while the local ones are still at
 * their defaults (looking off, no categories), so a toggle made before the read returns is kept. A
 * missing document never resets anything. [pushLocal]: the local choices differ from the cloud and
 * must be written now that the read is done.
 */
object CrewProfileRestore {
    data class Decision(
        val cv: CrewCv?,
        val activelyLooking: Boolean?,
        val categories: Set<CrewJobCategory>?,
        val pushLocal: Boolean
    )

    fun decide(
        hasLocalCv: Boolean,
        localLooking: Boolean,
        localCategories: Set<CrewJobCategory>,
        remoteExists: Boolean,
        remoteCv: CrewCv,
        remoteLooking: Boolean,
        remoteCategories: Set<CrewJobCategory>
    ): Decision {
        val localIsDefault = !localLooking && localCategories.isEmpty()
        if (!remoteExists) return Decision(null, null, null, pushLocal = !localIsDefault)
        val cv = if (!hasLocalCv && !remoteCv.isEmpty) remoteCv else null
        return if (localIsDefault) {
            Decision(cv, remoteLooking, remoteCategories, pushLocal = false)
        } else {
            Decision(cv, null, null, pushLocal = localLooking != remoteLooking || localCategories != remoteCategories)
        }
    }
}
