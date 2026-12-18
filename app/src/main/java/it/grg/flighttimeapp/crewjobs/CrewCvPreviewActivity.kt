package it.grg.flighttimeapp.crewjobs

import android.content.Intent
import android.os.Bundle
import android.print.PrintAttributes
import android.print.PrintManager
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import it.grg.flighttimeapp.R
import java.io.File

/** English CV preview with the photo, then Share PDF and Print. */
class CrewCvPreviewActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = CrewJobsStore.get(this)
        val cv = store.cv
        val photo = store.photoBitmap()
        val col = CrewJobsUi.screen(this, getString(R.string.crew_jobs_cv_preview))
        col.addView(CrewJobsUi.caption(this, getString(R.string.crew_jobs_cv_preview_hint)))

        val card = CrewJobsUi.card(this).apply {
            setPadding(CrewJobsUi.dp(context, 16), CrewJobsUi.dp(context, 14), CrewJobsUi.dp(context, 16), CrewJobsUi.dp(context, 14))
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(CrewJobsUi.body(this, cv.fullName.ifBlank { "—" }, 20f, bold = true))
        if (cv.roleTitle.isNotBlank()) texts.addView(CrewJobsUi.caption(this, cv.roleTitle, 15f).apply { setPadding(0, 2, 0, 0) })
        val contact = CrewCvPdf.contactLine(cv)
        if (contact.isNotEmpty()) texts.addView(CrewJobsUi.caption(this, contact, 12f).apply { setPadding(0, 4, 0, 0) })
        header.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (photo != null) {
            header.addView(ImageView(this).apply {
                setImageBitmap(CrewCvFormActivity.round(photo))
                contentDescription = getString(R.string.crew_jobs_photo)
            }, LinearLayout.LayoutParams(CrewJobsUi.dp(this, 80), CrewJobsUi.dp(this, 80)))
        }
        card.addView(header)
        card.addView(CrewJobsUi.spacer(this, 10))
        card.addView(CrewJobsUi.divider(this))
        for ((title, body) in CrewCvPdf.sections(cv)) {
            card.addView(CrewJobsUi.caption(this, title, 12f).apply { setPadding(0, CrewJobsUi.dp(context, 12), 0, 2) })
            card.addView(CrewJobsUi.body(this, body, 14f))
        }
        col.addView(card)

        col.addView(CrewJobsUi.primaryButton(this, getString(R.string.crew_jobs_share_pdf)) { share() })
        col.addView(CrewJobsUi.secondaryButton(this, getString(R.string.crew_jobs_print_pdf)) { print() })
    }

    private fun generate(): File? {
        val store = CrewJobsStore.get(this)
        return runCatching { CrewCvPdf.generate(this, store.cv, store.photoBitmap()) }.getOrNull().also {
            if (it == null) Toast.makeText(this, R.string.crew_jobs_pdf_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun share() {
        val file = generate() ?: return
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send, getString(R.string.crew_jobs_share_pdf)))
    }

    private fun print() {
        val file = generate() ?: return
        val pm = getSystemService(PRINT_SERVICE) as? PrintManager ?: return
        pm.print(file.name, CrewCvPdf.PrintAdapter(file), PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4).build())
    }
}
