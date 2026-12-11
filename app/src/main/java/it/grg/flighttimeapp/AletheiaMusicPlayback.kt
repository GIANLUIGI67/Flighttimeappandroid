package it.grg.flighttimeapp

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import java.io.File

/**
 * Plays Aletheia Music on Android: bundled songs offline from assets, server-catalog songs
 * from their verified files in filesDir (see [AletheiaMusicRemoteSync]).
 */
class AletheiaMusicPlayback(context: Context) {
    val tracks: List<AletheiaMusicTrack> = AletheiaMusicRemoteSync.playlist(context)

    private val appContext = context.applicationContext
    private val cacheDirectory = File(appContext.cacheDir, "aletheia_music")
    private var player: MediaPlayer? = null
    private var prepared = false
    private var playWhenReady = true

    var currentIndex: Int? = null
        private set
    var isPlaying: Boolean = false
        private set
    var hasError: Boolean = false
        private set
    var onStateChanged: (() -> Unit)? = null

    fun play(index: Int) {
        if (index !in tracks.indices) return
        releasePlayer()
        currentIndex = index
        hasError = false
        prepared = false
        playWhenReady = true
        onStateChanged?.invoke()

        try {
            val track = tracks[index]
            cacheDirectory.mkdirs()
            cacheDirectory.listFiles()
                ?.filter { it.name != track.assetName }
                ?.forEach { it.delete() }

            val sourceFile = track.localPath?.let { File(it) }
                ?: File(cacheDirectory, track.assetName).also { cachedFile ->
                    if (!cachedFile.exists() || cachedFile.length() == 0L) {
                        appContext.assets.open("aletheia_music/${track.assetName}").use { input ->
                            cachedFile.outputStream().use { output -> input.copyTo(output) }
                        }
                    }
                }

            player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(sourceFile.absolutePath)
                setOnPreparedListener {
                    prepared = true
                    if (playWhenReady) {
                        it.start()
                        this@AletheiaMusicPlayback.isPlaying = true
                    }
                    onStateChanged?.invoke()
                }
                setOnCompletionListener {
                    val nextIndex = index + 1
                    if (nextIndex < tracks.size) play(nextIndex) else stop()
                }
                setOnErrorListener { _, _, _ ->
                    hasError = true
                    stop(releaseOnly = true)
                    onStateChanged?.invoke()
                    true
                }
                prepareAsync()
            }
        } catch (_: Exception) {
            hasError = true
            releasePlayer()
            onStateChanged?.invoke()
        }
    }

    fun toggle() {
        val activePlayer = player
        if (activePlayer == null || currentIndex == null) {
            play(0)
            return
        }

        if (prepared && activePlayer.isPlaying) {
            activePlayer.pause()
            playWhenReady = false
            isPlaying = false
        } else {
            playWhenReady = true
            if (prepared) {
                activePlayer.start()
                isPlaying = true
            }
        }
        onStateChanged?.invoke()
    }

    fun previous() {
        val index = currentIndex ?: 0
        play((index + tracks.size - 1) % tracks.size)
    }

    fun next() {
        val index = currentIndex ?: -1
        play((index + 1) % tracks.size)
    }

    fun stop() {
        stop(releaseOnly = false)
    }

    fun release() {
        releasePlayer()
        onStateChanged = null
    }

    private fun stop(releaseOnly: Boolean) {
        releasePlayer()
        if (!releaseOnly) currentIndex = null
        isPlaying = false
        if (!releaseOnly) hasError = false
        onStateChanged?.invoke()
    }

    private fun releasePlayer() {
        try {
            player?.setOnCompletionListener(null)
            player?.setOnPreparedListener(null)
            player?.setOnErrorListener(null)
            player?.release()
        } catch (_: Exception) {
        }
        player = null
        prepared = false
        isPlaying = false
    }
}
