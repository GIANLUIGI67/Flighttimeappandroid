package it.grg.flighttimeapp.crewjobs

/**
 * Crew Jobs data model (CREW_JOBS_SPEC.md §2, §4, §6). Plain Kotlin, no Android types,
 * so it can be unit-tested on the JVM. The CV itself is always English.
 */

/**
 * Positions, always in this order (spec §2). CC = cabin crew (founder 18/12/2026: «also cabin crew jobs»).
 * [englishLabel] is the label used in the English CV and cover letter.
 */
enum class CrewPosition(val code: String, val englishLabel: String) {
    CPT("CPT", "Captain"),
    FO("FO", "First Officer"),
    SO("SO", "Second Officer"),
    CC("CC", "Cabin Crew"),
    OTHER("OTHER", "Other");

    companion object {
        val codes: List<String> = values().map { it.code }

        fun fromCode(code: String?): CrewPosition =
            values().firstOrNull { it.code == code?.trim()?.uppercase() } ?: OTHER

        /** Index used for sorting; unknown codes sort last. */
        fun order(code: String): Int = codes.indexOf(code).let { if (it < 0) codes.size else it }
    }
}

data class HoursEntry(
    val type: String,
    val position: String,
    val hours: Double
)

data class CrewCv(
    val fullName: String = "",
    val email: String = "",
    val phone: String = "",
    val base: String = "",
    val roleTitle: String = "",
    val summary: String = "",
    val licences: List<String> = emptyList(),
    val typeRatings: List<String> = emptyList(),
    val employers: List<String> = emptyList(),
    val training: List<String> = emptyList(),
    val languages: List<String> = emptyList(),
    val hoursEntries: List<HoursEntry> = emptyList(),
    val hoursTotalOverride: Double? = null,
    val hoursNote: String = "",
    /** Storage path of the CV photo (`crew_job_docs/{uid}/cv_photo`), empty = no photo (spec §2b). */
    val photoStoragePath: String = ""
) {
    val isEmpty: Boolean
        get() = this == CrewCv()
}

/** Firestore `categories` values (spec §4). */
enum class CrewJobCategory(val raw: String) {
    CAPTAIN("captain"),
    FIRST_OFFICER("firstOfficer"),
    CABIN_ATTENDANT("cabinAttendant"),
    ENGINEER("engineer"),
    AVIATION_MANAGER("aviationManager");

    companion object {
        fun fromRaw(raw: String?): CrewJobCategory? = values().firstOrNull { it.raw == raw }
    }
}

/** Document archive kinds (spec §4). Medical needs an expiry date. */
enum class CrewArchiveKind(val raw: String) {
    CV("cv"),
    LICENCE("licence"),
    RATING("rating"),
    LOGBOOK("logbook"),
    MEDICAL("medical"),
    CRIMINAL_RECORD("criminalRecord"),
    OTHER("other");

    val requiresExpiry: Boolean get() = this == MEDICAL
    val isSensitive: Boolean get() = this == MEDICAL || this == CRIMINAL_RECORD

    companion object {
        fun fromRaw(raw: String?): CrewArchiveKind = values().firstOrNull { it.raw == raw } ?: OTHER
    }
}

data class CrewArchiveItem(
    val id: String,
    val kind: String,
    val title: String,
    /** File name under filesDir/CrewJobs/archive/. */
    val localFileName: String,
    val contentType: String,
    /** Epoch millis, null = no expiry. */
    val expiresAt: Long? = null,
    /** `crew_job_docs/{uid}/{docId}` once uploaded. */
    val storagePath: String? = null,
    val createdAt: Long,
    val updatedAt: Long
)

/** A job ad written by the weekly Cloud Function into `crew_jobs/{uid}/postings/{id}` (spec §6). */
data class CrewJobPosting(
    val id: String,
    val title: String = "",
    val company: String = "",
    val location: String = "",
    val url: String = "",
    val applyUrl: String = "",
    val applyEmail: String? = null,
    val source: String = "",
    val descriptionSnippet: String = "",
    val positions: List<String> = emptyList(),
    val aircraftTypes: List<String> = emptyList(),
    val matchReasons: List<String> = emptyList(),
    val postedAt: Long? = null,
    val foundAt: Long? = null,
    val status: String = STATUS_NEW,
    val statusUpdatedAt: Long? = null
) {
    val isNew: Boolean get() = status == STATUS_NEW

    companion object {
        const val STATUS_NEW = "new"
        const val STATUS_APPLIED = "applied"
        const val STATUS_DISMISSED = "dismissed"

        /** List shown in «Job matches»: dismissed hidden, newest first. */
        fun visibleNewestFirst(all: List<CrewJobPosting>): List<CrewJobPosting> =
            all.filter { it.status != STATUS_DISMISSED }
                .sortedWith(
                    compareByDescending<CrewJobPosting> { it.foundAt ?: it.postedAt ?: 0L }
                        .thenByDescending { it.postedAt ?: 0L }
                        .thenBy { it.id }
                )
    }
}
