package it.grg.flighttimeapp.crewjobs

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlin.math.min

/**
 * Local-first Crew Jobs data (CV, archive metadata, looking toggle, categories) on this device.
 * Everything here lives in `crew_jobs.xml` and `filesDir/CrewJobs/`, which the backup rules do not
 * include, so identity documents and the CV photo never go to Android backups.
 * Cloud copies go through [CrewJobsCloud] only when a Firebase user exists.
 */
class CrewJobsStore private constructor(context: Context) {

    private val app = context.applicationContext
    private val prefs: SharedPreferences = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val gson = Gson()

    val baseDir: File get() = File(app.filesDir, "CrewJobs").apply { mkdirs() }
    val archiveDir: File get() = File(baseDir, "archive").apply { mkdirs() }
    val photoFile: File get() = File(baseDir, "cv_photo.jpg")

    // ---- CV ----

    var cv: CrewCv
        get() {
            prefs.getString(KEY_CV, null)?.let { json ->
                runCatching { gson.fromJson(json, CrewCv::class.java) }.getOrNull()?.let { return sanitize(it) }
            }
            // Migration from the old all-strings format (spec §2).
            prefs.getString(KEY_CV_LEGACY, null)?.let { json ->
                runCatching { gson.fromJson(json, CrewCvMigration.LegacyCv::class.java) }.getOrNull()?.let { old ->
                    val migrated = CrewCvMigration.migrate(sanitizeLegacy(old))
                    prefs.edit().putString(KEY_CV, gson.toJson(migrated)).remove(KEY_CV_LEGACY).apply()
                    return migrated
                }
            }
            return CrewCv()
        }
        private set(value) {
            prefs.edit().putString(KEY_CV, gson.toJson(value)).apply()
        }

    /** Saves the CV (lists cleaned, hours merged) and syncs it when signed in. */
    fun saveCv(value: CrewCv, sync: Boolean = true) {
        val clean = value.copy(
            licences = value.licences.map { it.trim() }.filter { it.isNotEmpty() },
            typeRatings = value.typeRatings.map { it.trim() }.filter { it.isNotEmpty() },
            employers = value.employers.map { it.trim() }.filter { it.isNotEmpty() },
            training = value.training.map { it.trim() }.filter { it.isNotEmpty() },
            languages = value.languages.map { it.trim() }.filter { it.isNotEmpty() },
            hoursEntries = CrewHours.merge(value.hoursEntries)
        )
        cv = clean
        prefs.edit().putLong(KEY_CV_SAVED_AT, System.currentTimeMillis()).putBoolean(KEY_CV_DIRTY, true).apply()
        if (sync) syncProfile()
    }

    // Gson may leave nulls in non-null fields for JSON written by older builds.
    @Suppress("SENSELESS_COMPARISON", "USELESS_ELVIS")
    private fun sanitize(c: CrewCv): CrewCv = CrewCv(
        fullName = c.fullName ?: "", email = c.email ?: "", phone = c.phone ?: "", base = c.base ?: "",
        roleTitle = c.roleTitle ?: "", summary = c.summary ?: "",
        licences = c.licences ?: emptyList(), typeRatings = c.typeRatings ?: emptyList(),
        employers = c.employers ?: emptyList(), training = c.training ?: emptyList(),
        languages = c.languages ?: emptyList(),
        hoursEntries = (c.hoursEntries ?: emptyList()).filter { it != null && it.type != null && it.position != null },
        hoursTotalOverride = c.hoursTotalOverride,
        hoursNote = c.hoursNote ?: "",
        photoStoragePath = c.photoStoragePath ?: ""
    )

    @Suppress("SENSELESS_COMPARISON", "USELESS_ELVIS")
    private fun sanitizeLegacy(o: CrewCvMigration.LegacyCv) = CrewCvMigration.LegacyCv(
        o.fullName ?: "", o.email ?: "", o.phone ?: "", o.base ?: "", o.roleTitle ?: "", o.licences ?: "",
        o.typeRatings ?: "", o.totalHours ?: "", o.employers ?: "", o.training ?: "", o.languages ?: "", o.summary ?: ""
    )

    // ---- Job search ----

    var activelyLooking: Boolean
        get() = prefs.getBoolean(KEY_LOOKING, false)
        set(value) {
            prefs.edit().putBoolean(KEY_LOOKING, value).apply()
            syncProfile()
        }

    var categories: Set<CrewJobCategory>
        get() = prefs.getStringSet(KEY_CATEGORIES, emptySet()).orEmpty().mapNotNull { CrewJobCategory.fromRaw(it) }.toSet()
        set(value) {
            prefs.edit().putStringSet(KEY_CATEGORIES, value.map { it.raw }.toSet()).apply()
            syncProfile()
        }

    /** Uploads the profile, but only after the cloud one has been read on this device (spec §4). */
    fun syncProfile() {
        ensureCloudChecked { ok ->
            if (!ok) return@ensureCloudChecked
            // The CV goes up only when it was changed on this device since the last confirmed upload
            // (or the first cloud read found the local one newer), with the user's edit time. A toggle
            // never re-sends an old CV over a newer one.
            val dirty = prefs.getBoolean(KEY_CV_DIRTY, false)
            val savedAt = prefs.getLong(KEY_CV_SAVED_AT, 0L)
            CrewJobsCloud.syncProfile(
                if (dirty) cv else null, savedAt.takeIf { it > 0L }, activelyLooking, categories
            ) { done ->
                if (done && dirty && prefs.getLong(KEY_CV_SAVED_AT, 0L) == savedAt) {
                    prefs.edit().putBoolean(KEY_CV_DIRTY, false).apply()
                }
            }
        }
    }

    private var checking = false
    private val afterCheck = mutableListOf<(Boolean) -> Unit>()

    /**
     * Reads `crew_jobs/{uid}` once per account on this device (new install or new phone) and fills
     * whatever is still empty here: CV, «I am actively looking» and categories, each on its own.
     * [done] gets false when it could not be read (offline, not signed in): nothing is uploaded then,
     * so an empty or old local profile can never overwrite the cloud one. Same rule as iOS.
     */
    fun ensureCloudChecked(done: (Boolean) -> Unit) {
        val uid = CrewJobsCloud.uid() ?: return done(false)
        val key = KEY_CLOUD_CHECKED_PREFIX + uid
        if (prefs.getBoolean(key, false)) return done(true)
        synchronized(afterCheck) {
            afterCheck.add(done)
            if (checking) return
            checking = true
        }
        CrewJobsCloud.fetchProfile { remote ->
            if (remote != null) {
                if (remote.exists) {
                    val localSavedAt = prefs.getLong(KEY_CV_SAVED_AT, 0L).takeIf { it > 0L }
                    val d = CrewProfileRestore.decide(
                        cv, localSavedAt, activelyLooking, categories,
                        remote.cv, remote.cvEditedAt, remote.activelyLooking, remote.categories
                    )
                    val edit = prefs.edit()
                    d.cv?.let {
                        edit.putString(KEY_CV, gson.toJson(it)).remove(KEY_CV_LEGACY)
                            .putBoolean(KEY_CV_DIRTY, false)
                        // Keep the cloud's edit time; without one this copy stays undated, so it
                        // can never win against the cloud later.
                        if (remote.cvEditedAt != null) edit.putLong(KEY_CV_SAVED_AT, remote.cvEditedAt)
                        else edit.remove(KEY_CV_SAVED_AT)
                    }
                    // pushCv false: the local CV is not newer, so it must not go up.
                    edit.putBoolean(KEY_CV_DIRTY, d.pushCv)
                    d.activelyLooking?.let { edit.putBoolean(KEY_LOOKING, it) }
                    d.categories?.let { cats -> edit.putStringSet(KEY_CATEGORIES, cats.map { it.raw }.toSet()) }
                    edit.apply()
                } else if (!cv.isEmpty) {
                    // No cloud copy yet: the local CV is the only one, upload it.
                    prefs.edit().putBoolean(KEY_CV_DIRTY, true).apply()
                }
                prefs.edit().putBoolean(key, true).apply()
            }
            val callbacks = synchronized(afterCheck) {
                checking = false
                afterCheck.toList().also { afterCheck.clear() }
            }
            callbacks.forEach { it(remote != null) }
        }
    }

    /**
     * New device / reinstall: reads the cloud profile once (see [ensureCloudChecked]), then downloads
     * the CV photo if it is missing, or uploads one picked while offline.
     */
    fun restoreFromCloudIfNeeded(onChanged: () -> Unit) {
        ensureCloudChecked { ok ->
            if (ok) {
                downloadPhotoIfMissing(onChanged)
                if (photoFile.exists() && cv.photoStoragePath.isEmpty()) uploadPhoto(onChanged)
            }
            onChanged()
        }
    }

    private fun downloadPhotoIfMissing(onChanged: () -> Unit) {
        val path = cv.photoStoragePath
        if (path.isEmpty() || photoFile.exists()) return
        if (prefs.getString(KEY_PHOTO_DOWNLOADED, null) == path) return
        prefs.edit().putString(KEY_PHOTO_DOWNLOADED, path).apply()
        CrewJobsCloud.downloadFile(path, photoFile) { ok -> if (ok) onChanged() }
    }

    // ---- CV photo (spec §2b) ----

    /** Centre-crops [uri] to a square, scales it to 600 × 600, saves JPEG q 0.85 locally. */
    fun importPhoto(uri: Uri): Boolean {
        val bytes = app.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return false
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false
        var sample = 1
        while (min(bounds.outWidth, bounds.outHeight) / (sample * 2) >= PHOTO_SIZE) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return false
        val rotation = runCatching {
            ExifInterface(bytes.inputStream()).rotationDegrees
        }.getOrDefault(0)
        val oriented = if (rotation != 0) {
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, Matrix().apply { postRotate(rotation.toFloat()) }, true)
        } else decoded
        val side = min(oriented.width, oriented.height)
        val square = Bitmap.createBitmap(oriented, (oriented.width - side) / 2, (oriented.height - side) / 2, side, side)
        val scaled = Bitmap.createScaledBitmap(square, PHOTO_SIZE, PHOTO_SIZE, true)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
        photoFile.writeBytes(out.toByteArray())
        return true
    }

    fun photoBitmap(): Bitmap? = if (photoFile.exists()) BitmapFactory.decodeFile(photoFile.absolutePath) else null

    /** Uploads the local photo when signed in and records its Storage path in the CV. */
    fun uploadPhoto(onDone: () -> Unit) {
        if (!photoFile.exists()) { onDone(); return }
        CrewJobsCloud.uploadPhoto(photoFile.readBytes()) { path ->
            if (path != null) {
                prefs.edit().putString(KEY_PHOTO_DOWNLOADED, path).apply()
                saveCv(cv.copy(photoStoragePath = path))
            }
            onDone()
        }
    }

    fun removePhoto() {
        photoFile.delete()
        val old = cv.photoStoragePath
        saveCv(cv.copy(photoStoragePath = ""))
        CrewJobsCloud.deletePhoto(old)
    }

    // ---- Document archive (spec §4) ----

    val archive: List<CrewArchiveItem>
        get() {
            val json = prefs.getString(KEY_ARCHIVE, null) ?: return emptyList()
            val type = object : TypeToken<List<CrewArchiveItem>>() {}.type
            return runCatching { gson.fromJson<List<CrewArchiveItem>>(json, type) }.getOrNull().orEmpty()
                .sortedByDescending { it.updatedAt }
        }

    private fun saveArchive(items: List<CrewArchiveItem>) {
        prefs.edit().putString(KEY_ARCHIVE, gson.toJson(items)).apply()
    }

    fun fileFor(item: CrewArchiveItem): File = File(archiveDir, item.localFileName)

    /** Saves the file locally, then uploads it and its metadata when signed in. */
    fun addArchiveFile(
        bytes: ByteArray,
        kind: CrewArchiveKind,
        title: String,
        contentType: String,
        expiresAt: Long?,
        onCloudDone: () -> Unit
    ): CrewArchiveItem {
        require(!(kind.requiresExpiry && expiresAt == null)) { "medical_requires_expiry" }
        val id = UUID.randomUUID().toString().uppercase()
        val ext = when {
            contentType.contains("pdf") -> "pdf"
            contentType.contains("png") -> "png"
            contentType.contains("jpeg") || contentType.contains("jpg") -> "jpg"
            else -> "bin"
        }
        val fileName = "$id.$ext"
        File(archiveDir, fileName).writeBytes(bytes)
        val now = System.currentTimeMillis()
        val item = CrewArchiveItem(
            id = id,
            kind = kind.raw,
            title = title.trim().ifEmpty { kind.raw },
            localFileName = fileName,
            contentType = contentType,
            expiresAt = expiresAt,
            createdAt = now,
            updatedAt = now
        )
        saveArchive(listOf(item) + archive)
        CrewJobsCloud.uploadDocument(item, bytes) { storagePath ->
            if (storagePath != null) {
                saveArchive(archive.map { if (it.id == item.id) it.copy(storagePath = storagePath) else it })
            }
            onCloudDone()
        }
        return item
    }

    fun deleteArchiveItem(item: CrewArchiveItem) {
        fileFor(item).delete()
        saveArchive(archive.filter { it.id != item.id })
        CrewJobsCloud.deleteDocument(item)
    }

    companion object {
        private const val PREFS = "crew_jobs"
        private const val KEY_CV = "crew_jobs_cv_v2"
        private const val KEY_CV_LEGACY = "crew_jobs_cv_v1"
        private const val KEY_ARCHIVE = "crew_jobs_archive_meta_v1"
        private const val KEY_LOOKING = "crew_jobs_actively_looking_v1"
        private const val KEY_CATEGORIES = "crew_jobs_categories_v1"
        private const val KEY_CLOUD_CHECKED_PREFIX = "crew_jobs_cloud_checked_"
        private const val KEY_CV_SAVED_AT = "crew_jobs_cv_saved_at_ms"
        private const val KEY_CV_DIRTY = "crew_jobs_cv_dirty"
        private const val KEY_PHOTO_DOWNLOADED = "crew_jobs_photo_downloaded_path"
        const val PHOTO_SIZE = 600

        @Volatile private var instance: CrewJobsStore? = null

        fun get(context: Context): CrewJobsStore =
            instance ?: synchronized(this) { instance ?: CrewJobsStore(context).also { instance = it } }
    }
}
