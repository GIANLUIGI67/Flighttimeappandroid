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

    /** [cv] null = the CV was not changed on this device: only looking/categories are written. */
    fun build(
        cv: CrewCv?,
        activelyLooking: Boolean,
        categories: Collection<CrewJobCategory>,
        serverTimestamp: Any
    ): Map<String, Any?> = linkedMapOf<String, Any?>().apply {
        if (cv != null) put("cv", cvMap(cv))
        put("activelyLooking", activelyLooking)
        put("categories", categories.map { it.raw }.distinct().sorted())
        if (cv != null) put("cvUpdatedAt", serverTimestamp)
        put("updatedAt", serverTimestamp)
    }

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
 * What the first cloud read on this device (`crew_jobs/{uid}`, new install, new phone or update)
 * changes locally (spec §4, «Cloud first»). Same rule as iOS `CrewCvLogic.restoreDecision`.
 * CV: the newer one wins. The cloud one is taken when the local one is empty, when the local one has
 * no save time (saved by a version before 1.12.27 / 2.4.12) or when the cloud `cvUpdatedAt` is later
 * than the local save. Otherwise the local one is kept and, if it differs, [pushCv] asks to upload it.
 * «Actively looking» is taken only when it is still off here, categories only when none are chosen
 * here. null = keep the local value. Times are epoch milliseconds.
 */
object CrewProfileRestore {
    data class Decision(
        val cv: CrewCv?,
        val activelyLooking: Boolean?,
        val categories: Set<CrewJobCategory>?,
        val pushCv: Boolean = false
    )

    fun decide(
        localCv: CrewCv,
        localCvSavedAt: Long?,
        localLooking: Boolean,
        localCategories: Set<CrewJobCategory>,
        remoteCv: CrewCv,
        remoteCvUpdatedAt: Long?,
        remoteLooking: Boolean,
        remoteCategories: Set<CrewJobCategory>
    ): Decision {
        val takeRemote = !remoteCv.isEmpty && remoteCv != localCv && (
            localCv.isEmpty || localCvSavedAt == null ||
                (remoteCvUpdatedAt != null && remoteCvUpdatedAt > localCvSavedAt)
            )
        return Decision(
            cv = if (takeRemote) remoteCv else null,
            activelyLooking = if (!localLooking && remoteLooking) true else null,
            categories = if (localCategories.isEmpty() && remoteCategories.isNotEmpty()) remoteCategories else null,
            pushCv = !takeRemote && !localCv.isEmpty && localCv != remoteCv
        )
    }
}
