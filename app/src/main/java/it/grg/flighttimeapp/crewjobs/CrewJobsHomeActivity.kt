package it.grg.flighttimeapp.crewjobs

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.firebase.firestore.ListenerRegistration
import it.grg.flighttimeapp.BuildConfig
import it.grg.flighttimeapp.R
import it.grg.flighttimeapp.SubscriptionDetailsActivity
import it.grg.flighttimeapp.crewl.CrewAuthManager
import it.grg.flighttimeapp.salary.SalaryGate
import it.grg.flighttimeapp.salary.SalaryStorage

/**
 * Crew Jobs access (same as iOS CrewJobsAccess). Founder 18 Dec 2026: the weekly job search is
 * free on iPhone and Android for now. To put «I am actively looking» behind Pro again, set
 * [LOOKING_NEEDS_PRO] to true and restore the Pro wording in the strings.
 */
object CrewJobsAccess {
    const val LOOKING_NEEDS_PRO = false

    fun requiresProToLook(isPro: Boolean): Boolean = LOOKING_NEEDS_PRO && !isPro

    /** The app's Pro check (SalaryGate). Debug builds report Pro, like iOS Debug `hasProAccess()`. */
    fun isPro(activity: AppCompatActivity): Boolean =
        BuildConfig.DEBUG || SalaryGate.isProUser(SalaryStorage(activity).getPrefs())
}

/** Crew Jobs home: intro, Documents (archive, CV), Job search (looking, categories, Job matches). */
class CrewJobsHomeActivity : AppCompatActivity() {

    private lateinit var store: CrewJobsStore
    private lateinit var lookingSwitch: MaterialSwitch
    private lateinit var lookingBlock: LinearLayout
    private lateinit var matchesList: LinearLayout
    private lateinit var matchesStatus: TextView
    private var postingsListener: ListenerRegistration? = null
    private var postings: List<CrewJobPosting> = emptyList()
    private var signedInChecked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = CrewJobsStore.get(this)
        build()
        // Same pattern as Crew Layover: anonymous Firebase sign-in; offline everything stays local.
        CrewAuthManager.ensureSignedInDetailed(this) { result ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                signedInChecked = true
                if (result.isSuccess) {
                    store.restoreFromCloudIfNeeded { runOnUiThread { if (!isDestroyed) refresh() } }
                    store.syncProfile()
                }
                refresh()
                startPostingsListener()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (signedInChecked) startPostingsListener()
        refresh()
    }

    override fun onStop() {
        super.onStop()
        postingsListener?.remove()
        postingsListener = null
    }

    private fun build() {
        val col = CrewJobsUi.screen(this, getString(R.string.crew_jobs_title))
        col.addView(CrewJobsUi.caption(this, getString(R.string.crew_jobs_home_intro_v2), 14f))

        col.addView(CrewJobsUi.sectionTitle(this, getString(R.string.crew_jobs_section_tools)))
        val docs = CrewJobsUi.card(this)
        docs.addView(CrewJobsUi.navRow(this, getString(R.string.crew_jobs_archive)) {
            startActivity(Intent(this, CrewArchiveActivity::class.java))
        })
        docs.addView(CrewJobsUi.divider(this))
        docs.addView(CrewJobsUi.navRow(this, getString(R.string.crew_jobs_cv)) {
            startActivity(Intent(this, CrewCvFormActivity::class.java))
        })
        col.addView(docs)

        col.addView(CrewJobsUi.sectionTitle(this, getString(R.string.crew_jobs_section_looking)))
        val search = CrewJobsUi.card(this)
        val lookingRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, CrewJobsUi.dp(context, 8), 0, CrewJobsUi.dp(context, 8))
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(CrewJobsUi.body(this, getString(R.string.crew_jobs_actively_looking)))
        texts.addView(CrewJobsUi.caption(this, getString(R.string.crew_jobs_looking_caption_v2), 12f).apply { setPadding(0, 2, 0, 0) })
        lookingRow.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        lookingSwitch = MaterialSwitch(this)
        lookingRow.addView(lookingSwitch)
        search.addView(lookingRow)

        lookingBlock = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (cat in CrewJobCategory.values()) {
            lookingBlock.addView(CrewJobsUi.divider(this))
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = CrewJobsUi.dp(context, 44)
            }
            row.addView(CrewJobsUi.body(this, getString(categoryLabel(cat))), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val sw = MaterialSwitch(this)
            sw.tag = cat
            sw.setOnCheckedChangeListener { _, checked ->
                val now = store.categories
                val next = if (checked) now + cat else now - cat
                if (next != now) store.categories = next
            }
            row.addView(sw)
            lookingBlock.addView(row)
        }
        search.addView(lookingBlock)
        col.addView(search)

        lookingSwitch.setOnCheckedChangeListener { _, checked -> onLookingChanged(checked) }

        col.addView(CrewJobsUi.sectionTitle(this, getString(R.string.crew_jobs_matches_title)))
        matchesStatus = CrewJobsUi.caption(this, "")
        col.addView(matchesStatus)
        matchesList = CrewJobsUi.card(this)
        col.addView(matchesList)
    }

    private fun onLookingChanged(checked: Boolean) {
        if (checked == store.activelyLooking) return
        if (checked && CrewJobsAccess.requiresProToLook(CrewJobsAccess.isPro(this))) {
            // Keep looking off until Pro is active.
            lookingSwitch.isChecked = false
            AlertDialog.Builder(this)
                .setTitle(R.string.crew_jobs_locked_title_v2)
                .setMessage(R.string.crew_jobs_looking_pro_required)
                .setPositiveButton(R.string.crew_jobs_see_pro) { _, _ ->
                    startActivity(Intent(this, SubscriptionDetailsActivity::class.java))
                }
                .setNegativeButton(R.string.crew_jobs_cancel, null)
                .show()
            return
        }
        store.activelyLooking = checked
        refresh()
    }

    private fun refresh() {
        if (!::lookingSwitch.isInitialized) return
        val looking = store.activelyLooking
        if (lookingSwitch.isChecked != looking) lookingSwitch.isChecked = looking
        lookingBlock.visibility = if (looking) android.view.View.VISIBLE else android.view.View.GONE
        val cats = store.categories
        for (i in 0 until lookingBlock.childCount) {
            val row = lookingBlock.getChildAt(i) as? LinearLayout ?: continue
            val sw = (0 until row.childCount).map { row.getChildAt(it) }.filterIsInstance<MaterialSwitch>().firstOrNull() ?: continue
            val cat = sw.tag as? CrewJobCategory ?: continue
            if (sw.isChecked != (cat in cats)) sw.isChecked = cat in cats
        }
        renderMatches(looking)
    }

    private fun renderMatches(looking: Boolean) {
        matchesList.removeAllViews()
        when {
            !looking -> {
                matchesStatus.setText(R.string.crew_jobs_matches_off)
                matchesList.visibility = android.view.View.GONE
            }
            CrewJobsCloud.uid() == null -> {
                matchesStatus.setText(R.string.crew_jobs_matches_offline)
                matchesList.visibility = android.view.View.GONE
            }
            postings.isEmpty() -> {
                matchesStatus.setText(R.string.crew_jobs_search_pending_v2)
                matchesList.visibility = android.view.View.GONE
            }
            else -> {
                matchesStatus.setText(R.string.crew_jobs_matches_hint)
                matchesList.visibility = android.view.View.VISIBLE
                postings.forEachIndexed { i, p ->
                    if (i > 0) matchesList.addView(CrewJobsUi.divider(this))
                    val subtitle = listOf(p.company, p.location, p.aircraftTypes.joinToString(" "))
                        .filter { it.isNotBlank() }.joinToString(" · ")
                    val title = if (p.isNew) "${p.title.ifBlank { "—" }}  •  ${getString(R.string.crew_jobs_badge_new)}" else p.title.ifBlank { "—" }
                    matchesList.addView(CrewJobsUi.navRow(this, title, subtitle) {
                        startActivity(Intent(this, CrewJobMatchActivity::class.java).putExtra(CrewJobMatchActivity.EXTRA_ID, p.id))
                    })
                }
            }
        }
    }

    private fun startPostingsListener() {
        if (postingsListener != null) return
        postingsListener = CrewJobsCloud.listenPostings { list ->
            postings = list
            if (!isDestroyed) refresh()
        }
    }

    companion object {
        fun categoryLabel(cat: CrewJobCategory): Int = when (cat) {
            CrewJobCategory.CAPTAIN -> R.string.crew_jobs_cat_captain
            CrewJobCategory.FIRST_OFFICER -> R.string.crew_jobs_cat_fo
            CrewJobCategory.CABIN_ATTENDANT -> R.string.crew_jobs_cat_cabin
            CrewJobCategory.ENGINEER -> R.string.crew_jobs_cat_engineer
            CrewJobCategory.AVIATION_MANAGER -> R.string.crew_jobs_cat_manager
        }

        fun positionLabel(code: String): Int = when (CrewPosition.fromCode(code)) {
            CrewPosition.CPT -> R.string.crew_jobs_pos_cpt
            CrewPosition.FO -> R.string.crew_jobs_pos_fo
            CrewPosition.SO -> R.string.crew_jobs_pos_so
            CrewPosition.CC -> R.string.crew_jobs_pos_cc
            CrewPosition.OTHER -> R.string.crew_jobs_pos_other
        }

        /** Hours-row picker labels (spec §3): CPT / FO / SO / Cabin crew / Other. */
        fun positionShortLabel(ctx: android.content.Context, code: String): String = when (val p = CrewPosition.fromCode(code)) {
            CrewPosition.CPT, CrewPosition.FO, CrewPosition.SO -> p.code
            else -> ctx.getString(positionLabel(code))
        }

        fun kindLabel(kind: CrewArchiveKind): Int = when (kind) {
            CrewArchiveKind.CV -> R.string.crew_jobs_kind_cv
            CrewArchiveKind.LICENCE -> R.string.crew_jobs_kind_licence
            CrewArchiveKind.RATING -> R.string.crew_jobs_kind_rating
            CrewArchiveKind.LOGBOOK -> R.string.crew_jobs_kind_logbook
            CrewArchiveKind.MEDICAL -> R.string.crew_jobs_kind_medical
            CrewArchiveKind.CRIMINAL_RECORD -> R.string.crew_jobs_kind_criminal
            CrewArchiveKind.OTHER -> R.string.crew_jobs_kind_other
        }
    }
}
