package it.grg.flighttimeapp.crewjobs

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import it.grg.flighttimeapp.R
import java.io.File

/**
 * CV form (spec §2, §2b, §3): photo, identity, summary, list fields with «+», flight hours by aircraft
 * type and position with totals, total-time override, logbook import, preview & PDF.
 * Saved when leaving the screen; the save syncs `crew_jobs/{uid}` when signed in.
 */
class CrewCvFormActivity : AppCompatActivity() {

    private lateinit var store: CrewJobsStore
    private lateinit var photoView: ImageView
    private lateinit var photoAdd: TextView
    private lateinit var photoRemove: TextView
    private lateinit var name: EditText
    private lateinit var role: EditText
    private lateinit var email: EditText
    private lateinit var phone: EditText
    private lateinit var base: EditText
    private lateinit var summary: EditText
    private lateinit var licences: ListEditor
    private lateinit var ratings: ListEditor
    private lateinit var employers: ListEditor
    private lateinit var training: ListEditor
    private lateinit var languages: ListEditor
    private lateinit var hoursRows: LinearLayout
    private lateinit var totalsView: TextView
    private lateinit var overrideField: EditText
    private lateinit var noteField: EditText

    private val pickPhoto = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) processPhoto(uri)
    }
    private var cameraUri: Uri? = null
    private val takePhoto = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = cameraUri
        if (ok && uri != null) processPhoto(uri)
    }
    private val importLogbook = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) res.data?.let { applyImport(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = CrewJobsStore.get(this)
        build()
        fill(store.cv)
    }

    override fun onPause() {
        super.onPause()
        save()
    }

    private fun save() {
        if (!::name.isInitialized) return
        val next = collect()
        if (next != store.cv) store.saveCv(next)
    }

    // ---- Building ----

    private fun build() {
        val col = CrewJobsUi.screen(this, getString(R.string.crew_jobs_cv))
        col.addView(CrewJobsUi.caption(this, getString(R.string.crew_jobs_cv_english_note)))

        col.addView(CrewJobsUi.sectionTitle(this, getString(R.string.crew_jobs_cv_identity)))
        val identity = CrewJobsUi.card(this).apply { setPadding(CrewJobsUi.dp(context, 14), CrewJobsUi.dp(context, 10), CrewJobsUi.dp(context, 14), CrewJobsUi.dp(context, 10)) }
        identity.addView(buildPhotoRow())
        name = CrewJobsUi.field(this, getString(R.string.crew_jobs_field_name), inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PERSON_NAME or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        role = CrewJobsUi.field(this, getString(R.string.crew_jobs_field_role), inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        email = CrewJobsUi.field(this, getString(R.string.crew_jobs_field_email), inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        phone = CrewJobsUi.field(this, getString(R.string.crew_jobs_field_phone), inputType = InputType.TYPE_CLASS_PHONE)
        base = CrewJobsUi.field(this, getString(R.string.crew_jobs_field_base), inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)
        identity.addView(CrewJobsUi.labelledField(this, getString(R.string.crew_jobs_field_name), name))
        identity.addView(CrewJobsUi.labelledField(this, getString(R.string.crew_jobs_field_role), role))
        identity.addView(CrewJobsUi.labelledField(this, getString(R.string.crew_jobs_field_email), email))
        identity.addView(CrewJobsUi.labelledField(this, getString(R.string.crew_jobs_field_phone), phone))
        identity.addView(CrewJobsUi.labelledField(this, getString(R.string.crew_jobs_field_base), base))
        col.addView(identity)

        col.addView(CrewJobsUi.sectionTitle(this, getString(R.string.crew_jobs_cv_experience)))
        val exp = CrewJobsUi.card(this).apply { setPadding(CrewJobsUi.dp(context, 14), CrewJobsUi.dp(context, 10), CrewJobsUi.dp(context, 14), CrewJobsUi.dp(context, 10)) }
        summary = CrewJobsUi.field(this, getString(R.string.crew_jobs_field_summary), inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES).apply {
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
        }
        exp.addView(CrewJobsUi.labelledField(this, getString(R.string.crew_jobs_field_summary), summary))
        col.addView(exp)

        licences = ListEditor(getString(R.string.crew_jobs_field_licences), getString(R.string.crew_jobs_add_licence))
        ratings = ListEditor(getString(R.string.crew_jobs_field_ratings), getString(R.string.crew_jobs_add_rating), caps = true)
        employers = ListEditor(getString(R.string.crew_jobs_field_employers), getString(R.string.crew_jobs_add_employer))
        training = ListEditor(getString(R.string.crew_jobs_field_training), getString(R.string.crew_jobs_add_training))
        languages = ListEditor(getString(R.string.crew_jobs_field_languages), getString(R.string.crew_jobs_add_language))
        for (editor in listOf(licences, ratings, employers, training, languages)) {
            col.addView(CrewJobsUi.sectionTitle(this, editor.title))
            col.addView(editor.view)
        }

        col.addView(CrewJobsUi.sectionTitle(this, getString(R.string.crew_jobs_field_hours)))
        val hoursCard = CrewJobsUi.card(this)
        hoursRows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        hoursCard.addView(hoursRows)
        hoursCard.addView(CrewJobsUi.plusButton(this, getString(R.string.crew_jobs_add_hours)) {
            addHoursRow(HoursEntry("", CrewPosition.CPT.code, 0.0), focus = true)
        })
        col.addView(hoursCard)

        totalsView = CrewJobsUi.caption(this, "", 13f)
        col.addView(totalsView)

        overrideField = CrewJobsUi.field(this, getString(R.string.crew_jobs_total_override_hint), inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        overrideField.keyListener = android.text.method.DigitsKeyListener.getInstance("0123456789.,")
        overrideField.addTextChangedListener(watcher { updateTotals() })
        col.addView(CrewJobsUi.labelledField(this, getString(R.string.crew_jobs_total_override), overrideField))

        noteField = CrewJobsUi.field(this, getString(R.string.crew_jobs_hours_note), inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        col.addView(CrewJobsUi.labelledField(this, getString(R.string.crew_jobs_hours_note), noteField).also { it.tag = "note" })

        col.addView(CrewJobsUi.secondaryButton(this, getString(R.string.crew_jobs_import_logbook)) {
            importLogbook.launch(Intent(this, CrewLogbookImportActivity::class.java))
        })
        col.addView(CrewJobsUi.primaryButton(this, getString(R.string.crew_jobs_preview_cv)) {
            if (name.text.isBlank()) {
                Toast.makeText(this, R.string.crew_jobs_name_required, Toast.LENGTH_SHORT).show()
                name.requestFocus()
                return@primaryButton
            }
            save()
            startActivity(Intent(this, CrewCvPreviewActivity::class.java))
        })
    }

    private fun buildPhotoRow(): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, CrewJobsUi.dp(context, 8))
        }
        photoView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            contentDescription = getString(R.string.crew_jobs_photo)
            setOnClickListener { choosePhotoSource() }
        }
        row.addView(photoView, LinearLayout.LayoutParams(CrewJobsUi.dp(this, 72), CrewJobsUi.dp(this, 72)))
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(CrewJobsUi.dp(context, 14), 0, 0, 0)
        }
        photoAdd = CrewJobsUi.headerAction(this, "") { choosePhotoSource() }.apply { setPadding(0, CrewJobsUi.dp(context, 6), 0, CrewJobsUi.dp(context, 6)) }
        photoRemove = CrewJobsUi.headerAction(this, getString(R.string.crew_jobs_photo_remove)) { confirmRemovePhoto() }.apply {
            setTextColor(CrewJobsUi.color(context, R.color.iosRed))
            setPadding(0, CrewJobsUi.dp(context, 6), 0, CrewJobsUi.dp(context, 6))
        }
        buttons.addView(photoAdd)
        buttons.addView(photoRemove)
        row.addView(buttons)
        return row
    }

    // ---- Data in/out ----

    private fun fill(cv: CrewCv) {
        name.setText(cv.fullName)
        role.setText(cv.roleTitle)
        email.setText(cv.email)
        phone.setText(cv.phone)
        base.setText(cv.base)
        summary.setText(cv.summary)
        licences.setItems(cv.licences)
        ratings.setItems(cv.typeRatings)
        employers.setItems(cv.employers)
        training.setItems(cv.training)
        languages.setItems(cv.languages)
        setHours(cv.hoursEntries)
        overrideField.setText(cv.hoursTotalOverride?.takeIf { it > 0 }?.let { CrewHours.format1(it) } ?: "")
        noteField.setText(cv.hoursNote)
        (noteField.parent as? ViewGroup)?.visibility = if (cv.hoursNote.isBlank()) android.view.View.GONE else android.view.View.VISIBLE
        renderPhoto()
        updateTotals()
    }

    private fun collect(): CrewCv = CrewCv(
        fullName = name.text.toString().trim(),
        email = email.text.toString().trim(),
        phone = phone.text.toString().trim(),
        base = base.text.toString().trim(),
        roleTitle = role.text.toString().trim(),
        summary = summary.text.toString().trim(),
        licences = licences.items(),
        typeRatings = ratings.items(),
        employers = employers.items(),
        training = training.items(),
        languages = languages.items(),
        hoursEntries = CrewHours.merge(hoursFromRows()),
        hoursTotalOverride = CrewHours.parseHours(overrideField.text.toString()),
        hoursNote = noteField.text.toString().trim(),
        photoStoragePath = store.cv.photoStoragePath
    )

    // ---- Hours ----

    private fun setHours(entries: List<HoursEntry>) {
        hoursRows.removeAllViews()
        CrewHours.merge(entries).forEach { addHoursRow(it, focus = false) }
    }

    private fun addHoursRow(entry: HoursEntry, focus: Boolean) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, CrewJobsUi.dp(context, 4), 0, CrewJobsUi.dp(context, 4))
        }
        val type = CrewJobsUi.field(this, getString(R.string.crew_jobs_hours_type), entry.type, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS).apply {
            filters = arrayOf(InputFilter.AllCaps(), InputFilter.LengthFilter(12))
            tag = "type"
        }
        val positions = CrewPosition.values().toList()
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, positions.map { CrewJobsHomeActivity.positionShortLabel(context, it.code) })
            setSelection(positions.indexOf(CrewPosition.fromCode(entry.position)))
            tag = "position"
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: android.view.View?, pos: Int, id: Long) = updateTotals()
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
        val hours = CrewJobsUi.field(this, getString(R.string.crew_jobs_hours_hours), if (entry.hours > 0) CrewHours.format1(entry.hours) else "", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL).apply {
            keyListener = android.text.method.DigitsKeyListener.getInstance("0123456789.,")
            tag = "hours"
        }
        type.addTextChangedListener(watcher { updateTotals() })
        hours.addTextChangedListener(watcher { updateTotals() })
        row.addView(type, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(spinner, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f))
        row.addView(hours, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f))
        row.addView(CrewJobsUi.deleteButton(this) {
            hoursRows.removeView(row)
            updateTotals()
        })
        hoursRows.addView(row)
        if (focus) showKeyboard(type)
    }

    private fun hoursFromRows(): List<HoursEntry> = (0 until hoursRows.childCount).mapNotNull { i ->
        val row = hoursRows.getChildAt(i) as? ViewGroup ?: return@mapNotNull null
        val type = row.findViewWithTag<EditText>("type")?.text?.toString().orEmpty()
        val pos = row.findViewWithTag<Spinner>("position")?.selectedItemPosition ?: 0
        val hours = CrewHours.parseHours(row.findViewWithTag<EditText>("hours")?.text?.toString().orEmpty()) ?: 0.0
        if (type.isBlank() && hours <= 0.0) null
        else HoursEntry(type, CrewPosition.values()[pos.coerceIn(0, CrewPosition.values().size - 1)].code, hours)
    }

    private fun updateTotals() {
        if (!::totalsView.isInitialized || !::overrideField.isInitialized) return
        val entries = hoursFromRows()
        val override = CrewHours.parseHours(overrideField.text.toString())
        val total = CrewHours.totalTime(CrewCv(hoursEntries = entries, hoursTotalOverride = override))
        val lines = mutableListOf<String>()
        val byPos = CrewHours.totalsByPosition(entries)
        if (byPos.isNotEmpty()) {
            lines += getString(R.string.crew_jobs_totals_by_position) + ": " +
                byPos.joinToString(" · ") { (p, h) -> "${getString(CrewJobsHomeActivity.positionLabel(p))} ${CrewHours.format1(h)}" }
        }
        val byFamily = CrewHours.totalsByFamily(entries)
        if (byFamily.isNotEmpty()) {
            lines += getString(R.string.crew_jobs_totals_by_type) + ": " +
                byFamily.joinToString(" · ") { f ->
                    val split = if (f.byPosition.size > 1) {
                        " (" + f.byPosition.joinToString(" · ") { (p, h) ->
                            "${getString(CrewJobsHomeActivity.positionLabel(p))} ${CrewHours.format1(h)}"
                        } + ")"
                    } else ""
                    "${f.label.ifEmpty { "—" }} ${CrewHours.format1(f.hours)}$split"
                }
        }
        lines += getString(R.string.crew_jobs_total_time, CrewHours.format1(total))
        totalsView.text = lines.joinToString("\n")
    }

    // ---- Logbook import ----

    private fun applyImport(data: Intent) {
        val entries = CrewLogbookImportActivity.entriesFrom(data)
        val replace = data.getBooleanExtra(CrewLogbookImportActivity.RESULT_REPLACE, true)
        val addTypes = data.getBooleanExtra(CrewLogbookImportActivity.RESULT_ADD_TYPES, false)
        val updated = CrewLogbookApply.apply(collect(), entries, replace, addTypes)
        ratings.setItems(updated.typeRatings)
        setHours(updated.hoursEntries)
        if (updated.hoursTotalOverride == null) overrideField.setText("")
        updateTotals()
        save()
        Toast.makeText(this, R.string.crew_jobs_import_applied, Toast.LENGTH_SHORT).show()
    }

    // ---- Photo (spec §2b) ----

    private fun renderPhoto() {
        val bmp = store.photoBitmap()
        if (bmp != null) {
            photoView.setImageBitmap(round(bmp))
            photoView.background = null
            photoAdd.setText(R.string.crew_jobs_photo_change)
            photoRemove.visibility = android.view.View.VISIBLE
        } else {
            photoView.setImageResource(R.drawable.ic_people)
            photoView.setBackgroundResource(R.drawable.bg_ios_circle)
            photoView.setPadding(CrewJobsUi.dp(this, 16), CrewJobsUi.dp(this, 16), CrewJobsUi.dp(this, 16), CrewJobsUi.dp(this, 16))
            photoAdd.setText(R.string.crew_jobs_photo_add)
            photoRemove.visibility = android.view.View.GONE
            return
        }
        photoView.setPadding(0, 0, 0, 0)
    }

    private fun choosePhotoSource() {
        AlertDialog.Builder(this)
            .setTitle(R.string.crew_jobs_photo)
            .setItems(arrayOf(getString(R.string.crew_jobs_photo_library), getString(R.string.crew_jobs_photo_camera))) { _, which ->
                if (which == 0) {
                    pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                } else {
                    val dir = File(cacheDir, "crew_jobs").apply { mkdirs() }
                    val file = File(dir, "camera_photo.jpg")
                    val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
                    cameraUri = uri
                    try {
                        takePhoto.launch(uri)
                    } catch (_: android.content.ActivityNotFoundException) {
                        Toast.makeText(this, R.string.crew_jobs_no_camera, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .show()
    }

    private fun processPhoto(uri: Uri) {
        Thread {
            val ok = runCatching { store.importPhoto(uri) }.getOrDefault(false)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (!ok) {
                    Toast.makeText(this, R.string.crew_jobs_photo_failed, Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                save()
                renderPhoto()
                store.uploadPhoto {}
            }
        }.start()
    }

    private fun confirmRemovePhoto() {
        AlertDialog.Builder(this)
            .setMessage(R.string.crew_jobs_photo_remove_confirm)
            .setPositiveButton(R.string.crew_jobs_photo_remove) { _, _ ->
                save()
                store.removePhoto()
                renderPhoto()
            }
            .setNegativeButton(R.string.crew_jobs_cancel, null)
            .show()
    }

    // ---- Helpers ----

    private fun watcher(onChange: () -> Unit) = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) = onChange()
    }

    private fun showKeyboard(field: EditText) {
        field.requestFocus()
        field.post {
            (getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)?.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    /** One editable list: a text field per row with delete, and «+» that adds an empty row and focuses it. */
    private inner class ListEditor(val title: String, addLabel: String, private val caps: Boolean = false) {
        private val rows = LinearLayout(this@CrewCvFormActivity).apply { orientation = LinearLayout.VERTICAL }
        val view: LinearLayout = CrewJobsUi.card(this@CrewCvFormActivity).apply {
            addView(rows)
            addView(CrewJobsUi.plusButton(context, addLabel) { addRow("", focus = true) })
        }

        fun setItems(items: List<String>) {
            rows.removeAllViews()
            items.forEach { addRow(it, focus = false) }
        }

        fun items(): List<String> = (0 until rows.childCount).mapNotNull { i ->
            ((rows.getChildAt(i) as? ViewGroup)?.getChildAt(0) as? EditText)?.text?.toString()?.trim()
        }.filter { it.isNotEmpty() }

        private fun addRow(value: String, focus: Boolean) {
            val ctx = this@CrewCvFormActivity
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, CrewJobsUi.dp(ctx, 4), 0, CrewJobsUi.dp(ctx, 4))
            }
            val type = if (caps) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            val field = CrewJobsUi.field(ctx, title, value, type)
            row.addView(field, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(CrewJobsUi.deleteButton(ctx) { rows.removeView(row) })
            rows.addView(row)
            if (focus) showKeyboard(field)
        }
    }

    companion object {
        /** Circular crop for the thumbnail. */
        fun round(src: Bitmap): Bitmap {
            val size = minOf(src.width, src.height)
            val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val path = Path().apply { addCircle(size / 2f, size / 2f, size / 2f, Path.Direction.CW) }
            canvas.clipPath(path)
            canvas.drawBitmap(src, ((size - src.width) / 2f), ((size - src.height) / 2f), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            return out
        }
    }
}
