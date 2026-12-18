package it.grg.flighttimeapp.crewjobs

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.materialswitch.MaterialSwitch
import it.grg.flighttimeapp.R

/**
 * Logbook import (spec §5): pick a .csv/.txt/.tsv file, show the preview (format, flights, total,
 * entries, unit switch, position picker when there are no PIC/SIC columns, replace/add, add types to
 * ratings) and return the choice to the CV form. Nothing is saved until the user confirms.
 */
class CrewLogbookImportActivity : AppCompatActivity() {

    private var bytes: ByteArray? = null
    private var unit: LogbookImporter.ImportUnit? = null
    private var defaultPosition = CrewPosition.OTHER.code
    private var result: LogbookImporter.Result? = null

    private lateinit var col: LinearLayout
    private lateinit var details: LinearLayout
    private lateinit var replaceGroup: RadioGroup
    private lateinit var addTypes: MaterialSwitch

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            if (bytes == null) finish()
        } else {
            load(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        col = CrewJobsUi.screen(this, getString(R.string.crew_jobs_import_title))
        col.addView(CrewJobsUi.caption(this, getString(R.string.crew_jobs_import_help)))
        col.addView(CrewJobsUi.secondaryButton(this, getString(R.string.crew_jobs_import_choose_file)) { pick() })
        details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(details)
        if (savedInstanceState == null) pick()
    }

    private fun pick() {
        picker.launch(arrayOf("text/csv", "text/comma-separated-values", "text/tab-separated-values", "text/plain", "application/csv", "application/vnd.ms-excel", "application/octet-stream", "text/*"))
    }

    private fun load(uri: Uri) {
        val data = runCatching { contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
        if (data == null) {
            showError(getString(R.string.crew_jobs_file_read_failed))
            return
        }
        bytes = data
        unit = null
        defaultPosition = CrewPosition.OTHER.code
        run()
    }

    private fun run() {
        val data = bytes ?: return
        result = try {
            LogbookImporter.import(data, unit, defaultPosition)
        } catch (_: LogbookImporter.NoHeaderException) {
            null
        } catch (_: Exception) {
            null
        }
        render()
    }

    private fun showError(msg: String) {
        details.removeAllViews()
        details.addView(CrewJobsUi.body(this, msg).apply { setTextColor(CrewJobsUi.color(context, R.color.iosRed)); setPadding(0, CrewJobsUi.dp(context, 12), 0, 0) })
    }

    private fun render() {
        val r = result
        if (r == null) {
            showError(getString(R.string.crew_jobs_import_no_header))
            return
        }
        details.removeAllViews()
        details.addView(CrewJobsUi.sectionTitle(this, getString(R.string.crew_jobs_import_detected)))
        val info = CrewJobsUi.card(this)
        val delimLabel = getString(
            when (r.delimiter) {
                "tab" -> R.string.crew_jobs_import_delim_tab
                "semicolon" -> R.string.crew_jobs_import_delim_semicolon
                else -> R.string.crew_jobs_import_delim_comma
            }
        )
        info.addView(infoRow(getString(R.string.crew_jobs_import_format), delimLabel))
        info.addView(CrewJobsUi.divider(this))
        info.addView(infoRow(getString(R.string.crew_jobs_import_flights), r.flights.toString()))
        info.addView(CrewJobsUi.divider(this))
        info.addView(infoRow(getString(R.string.crew_jobs_import_total), "${CrewHours.format1(r.totalHours)} h"))
        info.addView(CrewJobsUi.divider(this))

        // Unit switch: decimal hours or minutes.
        val unitRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = CrewJobsUi.dp(context, 44) }
        unitRow.addView(CrewJobsUi.body(this, getString(R.string.crew_jobs_import_unit)), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val unitGroup = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        val dec = RadioButton(this).apply { id = android.view.View.generateViewId(); text = getString(R.string.crew_jobs_import_unit_decimal) }
        val min = RadioButton(this).apply { id = android.view.View.generateViewId(); text = getString(R.string.crew_jobs_import_unit_minutes) }
        unitGroup.addView(dec)
        unitGroup.addView(min)
        unitGroup.check(if (r.unit == LogbookImporter.ImportUnit.MINUTES.raw) min.id else dec.id)
        unitGroup.setOnCheckedChangeListener { _, id ->
            val chosen = if (id == min.id) LogbookImporter.ImportUnit.MINUTES else LogbookImporter.ImportUnit.DECIMAL
            if (chosen.raw != result?.unit) { unit = chosen; run() }
        }
        unitRow.addView(unitGroup)
        info.addView(unitRow)

        if (!r.hasRoles) {
            info.addView(CrewJobsUi.divider(this))
            val posRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = CrewJobsUi.dp(context, 44) }
            posRow.addView(CrewJobsUi.body(this, getString(R.string.crew_jobs_import_position)), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val positions = CrewPosition.values().toList()
            val spinner = Spinner(this).apply {
                adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, positions.map { getString(CrewJobsHomeActivity.positionLabel(it.code)) })
                setSelection(positions.indexOf(CrewPosition.fromCode(defaultPosition)), false)
                onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(p: AdapterView<*>?, v: android.view.View?, pos: Int, id: Long) {
                        val code = positions[pos].code
                        if (code != defaultPosition) { defaultPosition = code; run() }
                    }
                    override fun onNothingSelected(p: AdapterView<*>?) {}
                }
            }
            posRow.addView(spinner)
            info.addView(posRow)
        }
        details.addView(info)

        details.addView(CrewJobsUi.sectionTitle(this, getString(R.string.crew_jobs_import_entries)))
        val table = CrewJobsUi.card(this)
        if (r.entries.isEmpty()) {
            table.addView(CrewJobsUi.caption(this, getString(R.string.crew_jobs_import_empty)))
        }
        r.entries.forEachIndexed { i, e ->
            if (i > 0) table.addView(CrewJobsUi.divider(this))
            table.addView(infoRow("${e.type}  ·  ${getString(CrewJobsHomeActivity.positionLabel(e.position))}", "${CrewHours.format1(e.hours)} h"))
        }
        details.addView(table)

        details.addView(CrewJobsUi.sectionTitle(this, getString(R.string.crew_jobs_import_apply)))
        val opts = CrewJobsUi.card(this)
        val keepReplace = if (::replaceGroup.isInitialized) replaceGroup.checkedRadioButtonId == R.id.crew_jobs_import_replace || replaceGroup.checkedRadioButtonId == -1 else true
        replaceGroup = RadioGroup(this)
        replaceGroup.addView(RadioButton(this).apply { id = R.id.crew_jobs_import_replace; text = getString(R.string.crew_jobs_import_replace) })
        replaceGroup.addView(RadioButton(this).apply { id = R.id.crew_jobs_import_add; text = getString(R.string.crew_jobs_import_add) })
        replaceGroup.check(if (keepReplace) R.id.crew_jobs_import_replace else R.id.crew_jobs_import_add)
        opts.addView(replaceGroup)
        opts.addView(CrewJobsUi.divider(this))
        val typesRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = CrewJobsUi.dp(context, 44) }
        typesRow.addView(CrewJobsUi.body(this, getString(R.string.crew_jobs_import_add_types)), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val keepTypes = ::addTypes.isInitialized && addTypes.isChecked
        addTypes = MaterialSwitch(this).apply { isChecked = keepTypes }
        typesRow.addView(addTypes)
        opts.addView(typesRow)
        details.addView(opts)

        details.addView(CrewJobsUi.primaryButton(this, getString(R.string.crew_jobs_import_confirm)) { confirm() })
    }

    private fun infoRow(label: String, value: String): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = CrewJobsUi.dp(context, 40)
        addView(CrewJobsUi.body(context, label), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(TextView(context).apply {
            text = value
            setTextColor(CrewJobsUi.color(context, R.color.iosHint))
            textSize = 15f
        })
    }

    private fun confirm() {
        val r = result ?: return
        val data = Intent()
            .putExtra(RESULT_TYPES, r.entries.map { it.type }.toTypedArray())
            .putExtra(RESULT_POSITIONS, r.entries.map { it.position }.toTypedArray())
            .putExtra(RESULT_HOURS, r.entries.map { it.hours }.toDoubleArray())
            .putExtra(RESULT_REPLACE, replaceGroup.checkedRadioButtonId != R.id.crew_jobs_import_add)
            .putExtra(RESULT_ADD_TYPES, addTypes.isChecked)
        setResult(Activity.RESULT_OK, data)
        finish()
    }

    companion object {
        const val RESULT_TYPES = "crew_jobs_import_types"
        const val RESULT_POSITIONS = "crew_jobs_import_positions"
        const val RESULT_HOURS = "crew_jobs_import_hours"
        const val RESULT_REPLACE = "crew_jobs_import_replace"
        const val RESULT_ADD_TYPES = "crew_jobs_import_add_types"

        fun entriesFrom(data: Intent): List<HoursEntry> {
            val types = data.getStringArrayExtra(RESULT_TYPES) ?: return emptyList()
            val positions = data.getStringArrayExtra(RESULT_POSITIONS) ?: return emptyList()
            val hours = data.getDoubleArrayExtra(RESULT_HOURS) ?: return emptyList()
            return types.indices.filter { it < positions.size && it < hours.size }
                .map { HoursEntry(types[it], positions[it], hours[it]) }
        }
    }
}
