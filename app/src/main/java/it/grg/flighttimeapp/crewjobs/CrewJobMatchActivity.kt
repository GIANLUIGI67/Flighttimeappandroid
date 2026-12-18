package it.grg.flighttimeapp.crewjobs

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import it.grg.flighttimeapp.R
import java.text.DateFormat
import java.util.Date

/**
 * Job match detail and Apply flow (spec §6). Nothing is sent automatically: the user sends the mail or
 * applies on the site, then confirms here. The app writes only `status` and `statusUpdatedAt`.
 */
class CrewJobMatchActivity : AppCompatActivity() {

    private lateinit var col: LinearLayout
    private var posting: CrewJobPosting? = null
    /** Set when we left for the mail app or the browser; on return we ask whether it was sent. */
    private var pendingAsk: Int = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingAsk = savedInstanceState?.getInt(STATE_ASK) ?: 0
        col = CrewJobsUi.screen(this, getString(R.string.crew_jobs_match_title))
        col.addView(CrewJobsUi.caption(this, getString(R.string.crew_jobs_loading)))
        val id = intent.getStringExtra(EXTRA_ID)
        if (id == null) { finish(); return }
        CrewJobsCloud.fetchPosting(id) { p ->
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (p == null) {
                    col.removeAllViews()
                    col.addView(CrewJobsUi.caption(this, getString(R.string.crew_jobs_match_unavailable)))
                } else {
                    posting = p
                    render(p)
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_ASK, pendingAsk)
    }

    override fun onResume() {
        super.onResume()
        val ask = pendingAsk
        if (ask == 0) return
        pendingAsk = 0
        col.post {
            AlertDialog.Builder(this)
                .setMessage(ask)
                .setPositiveButton(R.string.crew_jobs_yes) { _, _ -> setStatus(CrewJobPosting.STATUS_APPLIED) }
                .setNegativeButton(R.string.crew_jobs_no, null)
                .show()
        }
    }

    private fun render(p: CrewJobPosting) {
        col.removeAllViews()
        col.addView(CrewJobsUi.body(this, p.title.ifBlank { "—" }, 20f, bold = true))
        val sub = listOf(p.company, p.location).filter { it.isNotBlank() }.joinToString(" · ")
        if (sub.isNotEmpty()) col.addView(CrewJobsUi.caption(this, sub, 15f))
        if (p.status == CrewJobPosting.STATUS_APPLIED) {
            col.addView(CrewJobsUi.caption(this, getString(R.string.crew_jobs_status_applied), 13f).apply {
                setTextColor(CrewJobsUi.color(context, R.color.iosGreen))
            })
        } else if (p.isNew) {
            col.addView(CrewJobsUi.caption(this, getString(R.string.crew_jobs_badge_new), 13f).apply {
                setTextColor(CrewJobsUi.color(context, R.color.homeOrange))
            })
        }

        val df = DateFormat.getDateInstance(DateFormat.MEDIUM)
        val card = CrewJobsUi.card(this).apply {
            setPadding(CrewJobsUi.dp(context, 14), CrewJobsUi.dp(context, 8), CrewJobsUi.dp(context, 14), CrewJobsUi.dp(context, 10))
        }
        fun field(label: Int, value: String) {
            if (value.isBlank()) return
            card.addView(CrewJobsUi.caption(this, getString(label), 12f).apply { setPadding(0, CrewJobsUi.dp(context, 8), 0, 0) })
            card.addView(CrewJobsUi.body(this, value, 14f))
        }
        field(R.string.crew_jobs_match_positions, p.positions.joinToString(", "))
        field(R.string.crew_jobs_match_aircraft, p.aircraftTypes.joinToString(", "))
        field(R.string.crew_jobs_match_reasons, p.matchReasons.joinToString("\n"))
        field(R.string.crew_jobs_match_description, p.descriptionSnippet)
        field(R.string.crew_jobs_match_source, p.source)
        field(R.string.crew_jobs_match_posted, p.postedAt?.let { df.format(Date(it)) }.orEmpty())
        field(R.string.crew_jobs_match_found, p.foundAt?.let { df.format(Date(it)) }.orEmpty())
        field(R.string.crew_jobs_match_apply_email, p.applyEmail.orEmpty())
        field(R.string.crew_jobs_match_url, p.applyUrl.ifBlank { p.url })
        col.addView(card)

        col.addView(CrewJobsUi.caption(this, getString(R.string.crew_jobs_apply_note), 12f))
        col.addView(CrewJobsUi.primaryButton(this, getString(R.string.crew_jobs_apply)) { apply(p) })
        if (p.url.isNotBlank()) {
            col.addView(CrewJobsUi.secondaryButton(this, getString(R.string.crew_jobs_open_ad)) { openUrl(p.url) })
        }
        if (p.status != CrewJobPosting.STATUS_DISMISSED) {
            col.addView(CrewJobsUi.secondaryButton(this, getString(R.string.crew_jobs_not_interested)) {
                setStatus(CrewJobPosting.STATUS_DISMISSED) { finish() }
            }.apply { setTextColor(CrewJobsUi.color(context, R.color.iosRed)) })
        }
    }

    private fun apply(p: CrewJobPosting) {
        val store = CrewJobsStore.get(this)
        val cv = store.cv
        val letter = CrewCoverLetter.build(cv, p)
        val email = p.applyEmail?.trim().orEmpty()
        if (email.isNotEmpty()) {
            val pdf = runCatching { CrewCvPdf.generate(this, cv, store.photoBitmap()) }.getOrNull()
            val send = Intent(Intent.ACTION_SEND).apply {
                type = if (pdf != null) "application/pdf" else "text/plain"
                putExtra(Intent.EXTRA_EMAIL, arrayOf(email))
                putExtra(Intent.EXTRA_SUBJECT, CrewCoverLetter.subject(p, cv))
                putExtra(Intent.EXTRA_TEXT, letter)
                if (pdf != null) {
                    val uri = FileProvider.getUriForFile(this@CrewJobMatchActivity, "$packageName.fileprovider", pdf)
                    putExtra(Intent.EXTRA_STREAM, uri)
                    clipData = ClipData.newRawUri("", uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                // Offer only mail apps.
                selector = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
            }
            try {
                pendingAsk = R.string.crew_jobs_ask_sent
                startActivity(send)
            } catch (_: ActivityNotFoundException) {
                pendingAsk = 0
                // Some devices do not resolve the selector: fall back to a plain chooser.
                try {
                    pendingAsk = R.string.crew_jobs_ask_sent
                    startActivity(Intent.createChooser(send.apply { selector = null }, getString(R.string.crew_jobs_apply)))
                } catch (_: ActivityNotFoundException) {
                    pendingAsk = 0
                    Toast.makeText(this, R.string.no_email_app, Toast.LENGTH_SHORT).show()
                }
            }
        } else {
            val url = p.applyUrl.ifBlank { p.url }
            (getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager)
                ?.setPrimaryClip(ClipData.newPlainText(getString(R.string.crew_jobs_cover_letter), letter))
            Toast.makeText(this, R.string.crew_jobs_letter_copied, Toast.LENGTH_LONG).show()
            if (url.isBlank()) return
            if (openUrl(url)) pendingAsk = R.string.crew_jobs_ask_applied
        }
    }

    private fun openUrl(url: String): Boolean = try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        true
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, R.string.no_browser_app, Toast.LENGTH_SHORT).show()
        false
    }

    private fun setStatus(status: String, then: () -> Unit = {}) {
        val p = posting ?: return
        CrewJobsCloud.setPostingStatus(p.id, status) { ok ->
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (!ok) {
                    Toast.makeText(this, R.string.crew_jobs_status_failed, Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                posting = p.copy(status = status)
                render(posting!!)
                then()
            }
        }
    }

    companion object {
        const val EXTRA_ID = "crew_jobs_posting_id"
        private const val STATE_ASK = "pending_ask"
    }
}
