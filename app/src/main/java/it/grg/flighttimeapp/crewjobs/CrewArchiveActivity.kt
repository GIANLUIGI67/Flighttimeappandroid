package it.grg.flighttimeapp.crewjobs

import android.app.DatePickerDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.google.android.material.materialswitch.MaterialSwitch
import it.grg.flighttimeapp.R
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

/** Document archive: PDFs and images with kind, title and expiry; medical needs an expiry date. */
class CrewArchiveActivity : AppCompatActivity() {

    private lateinit var store: CrewJobsStore
    private lateinit var list: LinearLayout
    private lateinit var empty: TextView
    private lateinit var itemsTitle: TextView

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) ingest(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = CrewJobsStore.get(this)
        val add = CrewJobsUi.headerAction(this, "+") { pick() }.apply {
            textSize = 24f
            contentDescription = getString(R.string.crew_jobs_archive_add)
        }
        val col = CrewJobsUi.screen(this, getString(R.string.crew_jobs_archive), add)
        col.addView(CrewJobsUi.caption(this, getString(R.string.crew_jobs_archive_intro)))
        empty = CrewJobsUi.caption(this, getString(R.string.crew_jobs_archive_empty), 15f)
        col.addView(empty)
        itemsTitle = CrewJobsUi.sectionTitle(this, getString(R.string.crew_jobs_archive_items))
        col.addView(itemsTitle)
        list = CrewJobsUi.card(this)
        col.addView(list)
        col.addView(CrewJobsUi.primaryButton(this, getString(R.string.crew_jobs_archive_add)) { pick() })
        render()
    }

    private fun pick() {
        picker.launch(arrayOf("application/pdf", "image/jpeg", "image/png", "image/*"))
    }

    private fun render() {
        list.removeAllViews()
        val items = store.archive
        empty.visibility = if (items.isEmpty()) android.view.View.VISIBLE else android.view.View.GONE
        list.visibility = if (items.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE
        itemsTitle.visibility = list.visibility
        val df = DateFormat.getDateInstance(DateFormat.MEDIUM)
        items.forEachIndexed { i, item ->
            if (i > 0) list.addView(CrewJobsUi.divider(this))
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, CrewJobsUi.dp(context, 8), 0, CrewJobsUi.dp(context, 8))
                setOnClickListener { open(item) }
            }
            val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(CrewJobsUi.body(this, item.title, bold = true))
            val meta = buildList {
                add(getString(CrewJobsHomeActivity.kindLabel(CrewArchiveKind.fromRaw(item.kind))))
                item.expiresAt?.let { add(getString(R.string.crew_jobs_archive_expires, df.format(Date(it)))) }
                if (item.storagePath != null) add(getString(R.string.crew_jobs_archive_synced))
            }.joinToString(" · ")
            texts.addView(CrewJobsUi.caption(this, meta, 12f).apply { setPadding(0, 2, 0, 0) })
            row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(CrewJobsUi.deleteButton(this) { confirmDelete(item) })
            list.addView(row)
        }
    }

    private fun open(item: CrewArchiveItem) {
        val file = store.fileFor(item)
        if (!file.exists()) return
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        try {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, item.contentType).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.crew_jobs_no_viewer, Toast.LENGTH_SHORT).show()
        }
    }

    private fun confirmDelete(item: CrewArchiveItem) {
        AlertDialog.Builder(this)
            .setTitle(item.title)
            .setMessage(R.string.crew_jobs_archive_delete_confirm)
            .setPositiveButton(R.string.delete) { _, _ ->
                store.deleteArchiveItem(item)
                render()
            }
            .setNegativeButton(R.string.crew_jobs_cancel, null)
            .show()
    }

    private fun ingest(uri: Uri) {
        val bytes = runCatching { contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
        if (bytes == null) {
            Toast.makeText(this, R.string.crew_jobs_file_read_failed, Toast.LENGTH_SHORT).show()
            return
        }
        val name = displayName(uri)
        val mime = contentResolver.getType(uri).orEmpty()
        val ext = name.substringAfterLast('.', "").lowercase()
        val type = when {
            mime == "application/pdf" || ext == "pdf" -> "application/pdf"
            mime == "image/png" || ext == "png" -> "image/png"
            else -> "image/jpeg"
        }
        showAddDialog(bytes, type, name.substringBeforeLast('.'))
    }

    private fun displayName(uri: Uri): String =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: "document"

    private fun showAddDialog(bytes: ByteArray, contentType: String, defaultTitle: String) {
        val kinds = CrewArchiveKind.values().filter { it != CrewArchiveKind.CV }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(CrewJobsUi.dp(context, 20), CrewJobsUi.dp(context, 8), CrewJobsUi.dp(context, 20), 0)
        }
        val title = CrewJobsUi.field(this, getString(R.string.crew_jobs_archive_title), defaultTitle)
        box.addView(CrewJobsUi.labelledField(this, getString(R.string.crew_jobs_archive_title), title))
        box.addView(CrewJobsUi.caption(this, getString(R.string.crew_jobs_archive_kind), 12f))
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, kinds.map { getString(CrewJobsHomeActivity.kindLabel(it)) })
            setSelection(kinds.indexOf(CrewArchiveKind.LICENCE))
        }
        box.addView(spinner)
        val expiryRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, CrewJobsUi.dp(context, 10), 0, 0)
        }
        expiryRow.addView(CrewJobsUi.body(this, getString(R.string.crew_jobs_archive_has_expiry)), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val hasExpiry = MaterialSwitch(this)
        expiryRow.addView(hasExpiry)
        box.addView(expiryRow)
        val cal = Calendar.getInstance().apply { add(Calendar.YEAR, 1) }
        val df = DateFormat.getDateInstance(DateFormat.MEDIUM)
        val dateView = CrewJobsUi.headerAction(this, "") {}.apply { setPadding(0, CrewJobsUi.dp(context, 8), 0, CrewJobsUi.dp(context, 8)) }
        fun updateDate() {
            dateView.text = getString(R.string.crew_jobs_archive_expiry) + ": " + df.format(cal.time)
        }
        updateDate()
        dateView.setOnClickListener {
            DatePickerDialog(this, { _, y, m, d -> cal.set(y, m, d); updateDate() },
                cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show()
        }
        box.addView(dateView)
        fun syncExpiry() {
            val kind = kinds[spinner.selectedItemPosition.coerceAtLeast(0)]
            if (kind.requiresExpiry && !hasExpiry.isChecked) hasExpiry.isChecked = true
            dateView.visibility = if (hasExpiry.isChecked || kind.requiresExpiry) android.view.View.VISIBLE else android.view.View.GONE
        }
        hasExpiry.setOnCheckedChangeListener { _, _ -> syncExpiry() }
        spinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: android.widget.AdapterView<*>?, v: android.view.View?, pos: Int, id: Long) = syncExpiry()
            override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
        }
        syncExpiry()

        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.crew_jobs_archive_add)
            .setView(box)
            .setPositiveButton(R.string.crew_jobs_archive_save, null)
            .setNegativeButton(R.string.crew_jobs_cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val kind = kinds[spinner.selectedItemPosition.coerceAtLeast(0)]
                val expiry = if (hasExpiry.isChecked || kind.requiresExpiry) {
                    cal.set(Calendar.HOUR_OF_DAY, 12); cal.timeInMillis
                } else null
                if (kind.requiresExpiry && expiry == null) {
                    Toast.makeText(this, R.string.crew_jobs_medical_expiry_required, Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                store.addArchiveFile(bytes, kind, title.text.toString(), contentType, expiry) {
                    runOnUiThread { if (!isDestroyed) render() }
                }
                dialog.dismiss()
                render()
            }
        }
        dialog.show()
    }
}
