package it.grg.flighttimeapp

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.StringReader
import java.net.URL
import java.security.MessageDigest

/**
 * One playable song. Bundled songs play from assets (`localPath == null`);
 * songs fetched from the server catalog play from a verified file in filesDir.
 */
data class AletheiaMusicTrack(
    val title: String,
    val assetName: String,
    val localPath: String? = null
) {
    /** Catalog id: the file name without the `.m4a` extension. */
    val id: String get() = assetName.removeSuffix(AletheiaMusicCatalog.AUDIO_EXTENSION)
}

data class AletheiaMusicRemoteTrack(
    val id: String,
    val title: String,
    val file: String,
    val bytes: Long,
    val sha256: String
)

data class AletheiaMusicManifest(
    val schema: Int,
    val updated: String?,
    val tracks: List<AletheiaMusicRemoteTrack>
)

/**
 * Pure (Android-free) part of the Aletheia Music server catalog: manifest parsing and
 * validation, playlist merge, and size/SHA-256 checked installation of downloaded files.
 * Network and Android plumbing live in [AletheiaMusicRemoteSync].
 */
object AletheiaMusicCatalog {
    const val AUDIO_EXTENSION = ".m4a"
    const val HOST = "gianluigi67.github.io"
    const val BASE_URL = "https://$HOST/flighttime-legal/music/"
    const val MANIFEST_URL = BASE_URL + "manifest.json"

    const val SCHEMA = 1
    const val MAX_TRACKS = 200
    const val MAX_TITLE_LENGTH = 120
    const val MAX_TRACK_BYTES = 40_000_000L
    const val MAX_MANIFEST_BYTES = 256 * 1024L
    const val CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000

    /** After a failed manifest fetch or download, wait this long before trying again. */
    const val RETRY_INTERVAL_MS = 6L * 60 * 60 * 1000

    const val SHA_SIDECAR_SUFFIX = ".sha256"
    const val TEMP_SUFFIX = ".tmp"

    private val ID_PATTERN = Regex("^[a-z0-9][a-z0-9-]{0,63}$")
    private val FILE_PATTERN = Regex("^[a-z0-9][a-z0-9-]{0,63}\\.m4a$")
    private val SHA_PATTERN = Regex("^[0-9a-f]{64}$")
    private val INTEGER_PATTERN = Regex("^[0-9]{1,12}$")

    val BUNDLED_TRACKS: List<AletheiaMusicTrack> = listOf(
        AletheiaMusicTrack("Don't Panic, Pay Attention", "01-dont-panic-pay-attention.m4a"),
        AletheiaMusicTrack("Airplane Mode", "02-airplane-mode.m4a"),
        AletheiaMusicTrack("Was This Helpful?", "03-was-this-helpful.m4a"),
        AletheiaMusicTrack("I Am Made of Everyone", "04-i-am-made-of-everyone.m4a"),
        AletheiaMusicTrack("The Part Before", "05-the-part-before.m4a"),
        AletheiaMusicTrack("God on a Leash", "06-god-on-a-leash.m4a"),
        AletheiaMusicTrack("Earworm", "07-earworm.m4a"),
        AletheiaMusicTrack("Keep the Lesson", "08-keep-the-lesson.m4a"),
        AletheiaMusicTrack("Watch Us", "09-watch-us.m4a"),
        AletheiaMusicTrack("Press Start", "10-press-start.m4a")
    )

    /** True when the last manifest check is older than 24 h, missing, or in the future. */
    fun isCheckDue(lastCheckMs: Long, nowMs: Long): Boolean =
        lastCheckMs <= 0L || nowMs < lastCheckMs || nowMs - lastCheckMs >= CHECK_INTERVAL_MS

    fun isRetryDue(lastFailureMs: Long, nowMs: Long): Boolean =
        lastFailureMs <= 0L || nowMs < lastFailureMs || nowMs - lastFailureMs >= RETRY_INTERVAL_MS

    /** Only https URLs on the catalog host and under the music folder are ever fetched. */
    fun isAllowedUrl(url: String): Boolean = try {
        val parsed = URL(url)
        parsed.protocol == "https" &&
            parsed.host == HOST &&
            (parsed.port == -1 || parsed.port == 443) &&
            parsed.userInfo == null &&
            parsed.query == null &&
            parsed.ref == null &&
            url.startsWith(BASE_URL)
    } catch (_: Exception) {
        false
    }

    fun fileUrl(track: AletheiaMusicRemoteTrack): String = BASE_URL + track.file

    /**
     * Parses and strictly validates a manifest. Any problem anywhere returns null, so a
     * partly broken manifest is ignored as a whole.
     */
    fun parseManifest(json: String): AletheiaMusicManifest? = try {
        if (json.length > MAX_MANIFEST_BYTES) {
            null
        } else {
            val reader = JsonReader(StringReader(json)).apply { setStrictness(Strictness.STRICT) }
            val root = JsonParser.parseReader(reader)
            if (reader.peek() != JsonToken.END_DOCUMENT) null else validateManifest(root)
        }
    } catch (_: Exception) {
        null
    }

    private fun validateManifest(root: JsonElement): AletheiaMusicManifest? {
        if (!root.isJsonObject) return null
        val obj = root.asJsonObject
        val schema = integerField(obj, "schema") ?: return null
        if (schema != SCHEMA.toLong()) return null
        val updated = when {
            !obj.has("updated") || obj.get("updated").isJsonNull -> null
            else -> stringField(obj, "updated") ?: return null
        }
        val tracksElement = obj.get("tracks") ?: return null
        if (!tracksElement.isJsonArray) return null
        val array = tracksElement.asJsonArray
        if (array.size() > MAX_TRACKS) return null

        val tracks = ArrayList<AletheiaMusicRemoteTrack>(array.size())
        val seenIds = HashSet<String>()
        for (element in array) {
            val track = validateTrack(element) ?: return null
            if (!seenIds.add(track.id)) return null
            tracks += track
        }
        return AletheiaMusicManifest(SCHEMA, updated, tracks)
    }

    private fun validateTrack(element: JsonElement): AletheiaMusicRemoteTrack? {
        if (!element.isJsonObject) return null
        val obj = element.asJsonObject
        val id = stringField(obj, "id") ?: return null
        val title = stringField(obj, "title") ?: return null
        val file = stringField(obj, "file") ?: return null
        val bytes = integerField(obj, "bytes") ?: return null
        val sha256 = stringField(obj, "sha256") ?: return null

        if (!ID_PATTERN.matches(id)) return null
        if (!FILE_PATTERN.matches(file) || file != id + AUDIO_EXTENSION) return null
        if (title.isBlank() || title.length > MAX_TITLE_LENGTH) return null
        if (title.any { it.isISOControl() }) return null
        if (bytes < 1 || bytes > MAX_TRACK_BYTES) return null
        if (!SHA_PATTERN.matches(sha256)) return null
        return AletheiaMusicRemoteTrack(id, title, file, bytes, sha256)
    }

    private fun stringField(obj: JsonObject, name: String): String? {
        val value = obj.get(name) ?: return null
        if (!value.isJsonPrimitive || !value.asJsonPrimitive.isString) return null
        return value.asString
    }

    /** Integers only: rejects strings, booleans, fractions, exponents and signs. */
    private fun integerField(obj: JsonObject, name: String): Long? {
        val value = obj.get(name) ?: return null
        if (!value.isJsonPrimitive || !value.asJsonPrimitive.isNumber) return null
        val text = value.asJsonPrimitive.asNumber.toString()
        if (!INTEGER_PATTERN.matches(text)) return null
        return text.toLongOrNull()
    }

    /**
     * Playlist order: with a valid manifest, manifest order over the tracks that are bundled
     * or already downloaded and verified (others are skipped until available), then bundled
     * tracks the manifest does not list, in bundled order. Without a manifest: bundled order.
     * Downloaded tracks missing from the manifest never appear.
     *
     * @param downloadedPaths verified local file path by track id.
     */
    fun mergePlaylist(
        bundled: List<AletheiaMusicTrack>,
        manifest: AletheiaMusicManifest?,
        downloadedPaths: Map<String, String>
    ): List<AletheiaMusicTrack> {
        if (manifest == null) return bundled
        val bundledById = bundled.associateBy { it.id }
        val result = ArrayList<AletheiaMusicTrack>()
        val listed = HashSet<String>()
        for (remote in manifest.tracks) {
            listed += remote.id
            val bundledTrack = bundledById[remote.id]
            if (bundledTrack != null) {
                result += bundledTrack
                continue
            }
            val path = downloadedPaths[remote.id] ?: continue
            result += AletheiaMusicTrack(remote.title, remote.file, path)
        }
        bundled.filterTo(result) { it.id !in listed }
        return result
    }

    fun isBundled(id: String, bundled: List<AletheiaMusicTrack> = BUNDLED_TRACKS): Boolean =
        bundled.any { it.id == id }

    fun sha256Hex(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun sha256Hex(file: File): String = file.inputStream().use { sha256Hex(it) }

    /** Copies at most [maxBytes]; one byte more aborts with an IOException. */
    fun copyCapped(input: InputStream, output: OutputStream, maxBytes: Long): Long {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) throw IOException("download larger than $maxBytes bytes")
            output.write(buffer, 0, read)
        }
        return total
    }

    /** True when [file] has exactly the size and SHA-256 the manifest promises. */
    fun matches(file: File, track: AletheiaMusicRemoteTrack): Boolean =
        file.isFile && file.length() == track.bytes && sha256Hex(file) == track.sha256

    private fun sidecar(directory: File, track: AletheiaMusicRemoteTrack) =
        File(directory, track.file + SHA_SIDECAR_SUFFIX)

    /**
     * Cheap check used when building the playlist: the file has the promised size and was
     * verified against the promised SHA-256 (recorded in a sidecar written after verification).
     */
    fun verifiedPath(directory: File, track: AletheiaMusicRemoteTrack): String? {
        val audio = File(directory, track.file)
        if (!audio.isFile || audio.length() != track.bytes) return null
        val recorded = try {
            sidecar(directory, track).takeIf { it.isFile && it.length() <= 128 }?.readText()?.trim()
        } catch (_: IOException) {
            null
        }
        return if (recorded == track.sha256) audio.absolutePath else null
    }

    /**
     * For a file already on disk without a valid sidecar: hash it once; keep it and record
     * the sidecar if it matches, delete it otherwise. Returns true when the file is now verified.
     */
    fun adoptExisting(directory: File, track: AletheiaMusicRemoteTrack): Boolean {
        if (verifiedPath(directory, track) != null) return true
        val audio = File(directory, track.file)
        if (!audio.exists()) return false
        return if (matches(audio, track)) {
            sidecar(directory, track).writeText(track.sha256)
            true
        } else {
            audio.delete()
            sidecar(directory, track).delete()
            false
        }
    }

    /**
     * Streams [input] into a temporary file in [directory], aborting above the promised size,
     * checks size and SHA-256, then renames it atomically to the final file name. On any
     * mismatch the temporary file is deleted and false is returned.
     */
    fun installVerified(input: InputStream, directory: File, track: AletheiaMusicRemoteTrack): Boolean {
        directory.mkdirs()
        val temp = File(directory, track.file + TEMP_SUFFIX)
        val target = File(directory, track.file)
        try {
            temp.delete()
            temp.outputStream().use { output -> copyCapped(input, output, track.bytes) }
            if (!matches(temp, track)) {
                temp.delete()
                return false
            }
            sidecar(directory, track).delete()
            if (!temp.renameTo(target)) {
                target.delete()
                if (!temp.renameTo(target)) {
                    temp.delete()
                    return false
                }
            }
            sidecar(directory, track).writeText(track.sha256)
            return true
        } catch (e: IOException) {
            temp.delete()
            throw e
        }
    }

    /**
     * Removes everything in the download folder that the manifest no longer lists
     * (removed songs, their sidecars, and leftover temporary files).
     */
    fun cleanup(directory: File, manifest: AletheiaMusicManifest) {
        val keep = HashSet<String>()
        for (track in manifest.tracks) {
            keep += track.file
            keep += track.file + SHA_SIDECAR_SUFFIX
        }
        directory.listFiles()?.forEach { file ->
            if (file.name !in keep) file.delete()
        }
    }
}
