package it.grg.flighttimeapp

import android.content.Context
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog

/** Crew Tools entry point and Alethe IA YouTube channel link. */
object CrewToolsMusicDialog {
    private const val PREFERENCES_NAME = "aletheia_music_preferences"
    private const val OFFLINE_INTEREST_KEY = "offline_interest"
    // The Alethe IA channel, not a single playlist: every song and video is there.
    private const val CHANNEL_URL = "https://www.youtube.com/@alethe.ia.official"

    fun showMusic(context: Context) {
        val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
        // New catalog songs appear the next time the dialog opens.
        AletheiaMusicRemoteSync.refreshInBackground(context)
        val playback = AletheiaMusicPlayback(context)
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 24), dp(context, 8), dp(context, 24), 0)
        }

        val intro = TextView(context).apply {
            text = context.getString(R.string.aletheia_music_intro)
            textSize = 16f
        }
        val playlistButton = Button(context).apply {
            text = context.getString(R.string.aletheia_music_playlist)
            setOnClickListener {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(CHANNEL_URL))
                try {
                    context.startActivity(intent)
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(context, R.string.coming_soon, Toast.LENGTH_SHORT).show()
                }
            }
        }
        val offlineQuestion = CheckBox(context).apply {
            text = context.getString(R.string.aletheia_music_offline_question)
            isChecked = preferences.getBoolean(OFFLINE_INTEREST_KEY, false)
            setOnCheckedChangeListener { _, checked ->
                preferences.edit().putBoolean(OFFLINE_INTEREST_KEY, checked).apply()
            }
        }
        val offlineStatus = TextView(context).apply {
            text = context.getString(R.string.aletheia_music_offline_status)
            textSize = 14f
        }
        val tracksHeader = TextView(context).apply {
            text = context.getString(R.string.aletheia_music_tracks)
            textSize = 18f
        }
        val nowPlaying = TextView(context).apply {
            textSize = 14f
        }
        val playbackError = TextView(context).apply {
            text = context.getString(R.string.aletheia_music_play_error)
            textSize = 14f
            visibility = TextView.GONE
        }
        val previousButton = mediaButton(context, android.R.drawable.ic_media_previous, R.string.aletheia_music_previous) {
            playback.previous()
        }
        val playPauseButton = Button(context).apply {
            text = context.getString(R.string.aletheia_music_play)
            setOnClickListener { playback.toggle() }
        }
        val nextButton = mediaButton(context, android.R.drawable.ic_media_next, R.string.aletheia_music_next) {
            playback.next()
        }
        val stopButton = Button(context).apply {
            text = context.getString(R.string.aletheia_music_stop)
            setOnClickListener { playback.stop() }
        }

        val controls = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(previousButton, LinearLayout.LayoutParams(0, dp(context, 48), 1f))
            addView(playPauseButton, LinearLayout.LayoutParams(0, dp(context, 48), 2f))
            addView(nextButton, LinearLayout.LayoutParams(0, dp(context, 48), 1f))
        }
        val stopControls = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER
            addView(stopButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(context, 48)))
        }
        val trackButtons = playback.tracks.mapIndexed { index, track ->
            Button(context).apply {
                text = track.title
                setOnClickListener { playback.play(index) }
            }
        }
        val trackList = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            trackButtons.forEach { addView(it, marginParams(context, top = 4)) }
        }

        playback.onStateChanged = {
            nowPlaying.text = playback.currentIndex?.let { index ->
                "${context.getString(R.string.aletheia_music_now_playing)}: ${playback.tracks[index].title}"
            }.orEmpty()
            playPauseButton.text = context.getString(
                if (playback.isPlaying) R.string.aletheia_music_pause else R.string.aletheia_music_play
            )
            trackButtons.forEachIndexed { index, button ->
                val prefix = if (index == playback.currentIndex) "▶ " else ""
                button.text = prefix + playback.tracks[index].title
            }
            playbackError.visibility = if (playback.hasError) TextView.VISIBLE else TextView.GONE
        }

        content.addView(
            intro,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        content.addView(playlistButton, marginParams(context, top = 12))
        content.addView(tracksHeader, marginParams(context, top = 16))
        content.addView(nowPlaying, marginParams(context, top = 4))
        content.addView(playbackError, marginParams(context, top = 4))
        content.addView(controls, marginParams(context, top = 8))
        content.addView(stopControls, marginParams(context, top = 2))
        content.addView(trackList, marginParams(context, top = 4))
        content.addView(offlineQuestion, marginParams(context, top = 12))
        content.addView(offlineStatus, marginParams(context, top = 4))

        val scrollView = ScrollView(context).apply {
            addView(content)
        }
        val dialog = AlertDialog.Builder(context)
            .setTitle(R.string.aletheia_music_title)
            .setView(scrollView)
            .setPositiveButton(android.R.string.ok, null)
            .create()
        dialog.setOnDismissListener { playback.release() }
        dialog.show()
    }

    private fun mediaButton(context: Context, icon: Int, label: Int, action: () -> Unit) =
        ImageButton(context).apply {
            setImageResource(icon)
            contentDescription = context.getString(label)
            setOnClickListener { action() }
        }

    private fun marginParams(context: Context, top: Int) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply {
        topMargin = dp(context, top)
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()
}
