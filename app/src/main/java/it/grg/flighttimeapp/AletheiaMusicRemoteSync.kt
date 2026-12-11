package it.grg.flighttimeapp

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Android side of the Aletheia Music server catalog. At most once every 24 h it fetches the
 * manifest (plain GET, no user data); songs that are not bundled are downloaded only on an
 * unmetered network, verified by size and SHA-256, and played from filesDir. Every failure is
 * logged and swallowed: the bundled songs always keep working offline.
 */
object AletheiaMusicRemoteSync {
    private const val TAG = "AletheiaMusic"
    private const val PREFERENCES_NAME = "aletheia_music_preferences"
    private const val LAST_CHECK_KEY = "catalog_last_check_ms"
    private const val LAST_DOWNLOAD_FAILURE_KEY = "catalog_last_download_failure_ms"
    private const val LAST_MANIFEST_FAILURE_KEY = "catalog_last_manifest_failure_ms"
    private const val REMOTE_DIRECTORY = "aletheia_music_remote"
    private const val MANIFEST_FILE = "aletheia_music_manifest.json"
    private const val TIMEOUT_MS = 15_000
    private const val USER_AGENT = "FlightTimeApp-AletheiaMusic"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = AtomicBoolean(false)

    fun remoteDirectory(context: Context) = File(context.applicationContext.filesDir, REMOTE_DIRECTORY)

    private fun manifestFile(context: Context) = File(context.applicationContext.filesDir, MANIFEST_FILE)

    /** Last valid manifest saved on disk, re-validated on every read. */
    fun cachedManifest(context: Context): AletheiaMusicManifest? = try {
        val file = manifestFile(context)
        if (file.isFile && file.length() <= AletheiaMusicCatalog.MAX_MANIFEST_BYTES) {
            AletheiaMusicCatalog.parseManifest(file.readText())
        } else {
            null
        }
    } catch (e: Exception) {
        Log.w(TAG, "cached manifest unreadable", e)
        null
    }

    /** Playlist shown by the music dialog. Falls back to the bundled songs on any problem. */
    fun playlist(context: Context): List<AletheiaMusicTrack> = try {
        val manifest = cachedManifest(context)
        val directory = remoteDirectory(context)
        val downloaded = manifest?.tracks
            ?.filterNot { AletheiaMusicCatalog.isBundled(it.id) }
            ?.mapNotNull { track -> AletheiaMusicCatalog.verifiedPath(directory, track)?.let { track.id to it } }
            ?.toMap()
            .orEmpty()
        AletheiaMusicCatalog.mergePlaylist(AletheiaMusicCatalog.BUNDLED_TRACKS, manifest, downloaded)
    } catch (e: Exception) {
        Log.w(TAG, "playlist fallback to bundled songs", e)
        AletheiaMusicCatalog.BUNDLED_TRACKS
    }

    /** Called at app start and when the music dialog opens; never blocks the caller. */
    fun refreshInBackground(context: Context) {
        val appContext = context.applicationContext
        if (!running.compareAndSet(false, true)) return
        scope.launch {
            try {
                sync(appContext)
            } catch (e: Throwable) {
                Log.w(TAG, "catalog sync failed", e)
            } finally {
                running.set(false)
            }
        }
    }

    private fun sync(context: Context) {
        val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        var manifestChecked = false
        if (AletheiaMusicCatalog.isCheckDue(preferences.getLong(LAST_CHECK_KEY, 0L), now) &&
            AletheiaMusicCatalog.isRetryDue(preferences.getLong(LAST_MANIFEST_FAILURE_KEY, 0L), now)
        ) {
            val fetched = fetchManifest()
            if (fetched != null) {
                saveManifest(context, fetched.first)
                // The day's check counts only once the list has really arrived.
                preferences.edit()
                    .putLong(LAST_CHECK_KEY, now)
                    .remove(LAST_MANIFEST_FAILURE_KEY)
                    .apply()
                manifestChecked = true
            } else {
                preferences.edit().putLong(LAST_MANIFEST_FAILURE_KEY, now).apply()
            }
        }

        val manifest = cachedManifest(context) ?: return
        val directory = remoteDirectory(context)
        directory.mkdirs()
        AletheiaMusicCatalog.cleanup(directory, manifest)

        val missing = manifest.tracks
            .filterNot { AletheiaMusicCatalog.isBundled(it.id) }
            .filterNot { AletheiaMusicCatalog.adoptExisting(directory, it) }
        if (missing.isEmpty()) return

        // After a failed download, wait for the retry interval or a fresh list before trying again.
        val lastFailure = preferences.getLong(LAST_DOWNLOAD_FAILURE_KEY, 0L)
        if (!manifestChecked && !AletheiaMusicCatalog.isRetryDue(lastFailure, now)) return
        if (!isUnmetered(context)) {
            Log.i(TAG, "${missing.size} new song(s) waiting for an unmetered network")
            return
        }

        var failed = false
        for (track in missing) {
            if (!isUnmetered(context)) break
            if (!download(directory, track)) failed = true
        }
        preferences.edit().putLong(LAST_DOWNLOAD_FAILURE_KEY, if (failed) now else 0L).apply()
    }

    private fun saveManifest(context: Context, text: String) {
        val target = manifestFile(context)
        val temp = File(target.parentFile, MANIFEST_FILE + AletheiaMusicCatalog.TEMP_SUFFIX)
        temp.writeText(text)
        if (!temp.renameTo(target)) {
            target.delete()
            if (!temp.renameTo(target)) temp.delete()
        }
    }

    private fun isUnmetered(context: Context): Boolean = try {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val network = manager?.activeNetwork
        val capabilities = network?.let { manager.getNetworkCapabilities(it) }
        capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
    } catch (e: Exception) {
        Log.w(TAG, "network state unavailable", e)
        false
    }

    /** Returns the validated manifest text, or null on any network or validation problem. */
    private fun fetchManifest(): Pair<String, AletheiaMusicManifest>? {
        val connection = open(AletheiaMusicCatalog.MANIFEST_URL) ?: return null
        return try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                Log.i(TAG, "manifest HTTP ${connection.responseCode}")
                return null
            }
            val buffer = ByteArrayOutputStream()
            connection.inputStream.use {
                AletheiaMusicCatalog.copyCapped(it, buffer, AletheiaMusicCatalog.MAX_MANIFEST_BYTES)
            }
            val text = buffer.toString("UTF-8")
            val manifest = AletheiaMusicCatalog.parseManifest(text)
            if (manifest == null) {
                Log.w(TAG, "manifest rejected by validation")
                null
            } else {
                text to manifest
            }
        } catch (e: IOException) {
            Log.i(TAG, "manifest fetch failed: ${e.javaClass.simpleName}")
            null
        } finally {
            connection.disconnect()
        }
    }

    private fun download(directory: File, track: AletheiaMusicRemoteTrack): Boolean {
        val connection = open(AletheiaMusicCatalog.fileUrl(track)) ?: return false
        return try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                Log.i(TAG, "${track.id}: HTTP ${connection.responseCode}")
                return false
            }
            val declared = connection.contentLengthLong
            if (declared > track.bytes) {
                Log.w(TAG, "${track.id}: server size $declared above manifest ${track.bytes}")
                return false
            }
            val ok = connection.inputStream.use { AletheiaMusicCatalog.installVerified(it, directory, track) }
            if (!ok) Log.w(TAG, "${track.id}: size or SHA-256 mismatch, discarded")
            ok
        } catch (e: IOException) {
            Log.i(TAG, "${track.id}: download failed: ${e.javaClass.simpleName}")
            false
        } finally {
            connection.disconnect()
        }
    }

    private fun open(url: String): HttpURLConnection? {
        if (!AletheiaMusicCatalog.isAllowedUrl(url)) {
            Log.w(TAG, "refused URL outside the catalog host")
            return null
        }
        return try {
            (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                instanceFollowRedirects = false
                useCaches = false
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept-Encoding", "identity")
            }
        } catch (e: IOException) {
            Log.i(TAG, "connection failed: ${e.javaClass.simpleName}")
            null
        }
    }
}
