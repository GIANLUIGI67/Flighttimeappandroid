package it.grg.flighttimeapp.aletheia

import android.content.Intent
import android.os.Bundle
import android.widget.ImageButton
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.launch
import it.grg.flighttimeapp.CrewToolsMusicDialog
import it.grg.flighttimeapp.R

class AletheiaHubActivity : AppCompatActivity() {
    private lateinit var repo: AletheiaRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!AletheiaFeature.isEnabled) {
            finish()
            return
        }
        setContentView(R.layout.activity_aletheia_hub)

        findViewById<ImageButton>(R.id.aletheiaHubBack).setOnClickListener { finish() }
        findViewById<ImageButton>(R.id.aletheiaHubSettings).setOnClickListener {
            startActivity(Intent(this, AletheiaSettingsActivity::class.java))
        }
        findViewById<TextView>(R.id.aletheiaVersionLabel).text =
            getString(R.string.aletheia_version_format, AletheiaFeature.versionName)

        repo = AletheiaRepository.create(this)
        showQuota()

        findViewById<MaterialCardView>(R.id.aletheiaOpenChatCard).setOnClickListener {
            startActivity(Intent(this, AletheiaChatActivity::class.java))
        }
        findViewById<MaterialCardView>(R.id.aletheiaMusicCard).setOnClickListener {
            CrewToolsMusicDialog.showMusic(this)
        }
        findViewById<MaterialCardView>(R.id.aletheiaPlansCard).setOnClickListener {
            startActivity(Intent(this, AletheiaPaywallActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        showQuota()
        lifecycleScope.launch {
            // Same server status as iOS (aletheiaGetStatus): plan limit, usage, credits.
            if (repo.refreshStatus() != null) showQuota()
            // Also flush pending turns/votes from the hub (chat need not be open).
            runCatching { repo.flushOutbox() }
        }
    }

    private fun showQuota() {
        val prefs = repo.prefs
        findViewById<TextView>(R.id.aletheiaQuotaLabel).text = getString(
            R.string.aletheia_quota_format,
            prefs.cachedDailyRemaining,
            prefs.cachedDailyLimit,
            prefs.cachedCreditsRemaining
        )
    }
}
