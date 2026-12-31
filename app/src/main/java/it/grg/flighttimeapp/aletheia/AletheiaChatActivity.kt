package it.grg.flighttimeapp.aletheia

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import it.grg.flighttimeapp.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.UUID

class AletheiaChatActivity : AppCompatActivity() {
    private lateinit var repo: AletheiaRepository
    private lateinit var adapter: AletheiaMessageAdapter
    private lateinit var recycler: RecyclerView
    private lateinit var input: EditText
    private lateinit var thinkingRow: LinearLayout
    private lateinit var thinkingIcon: ImageView
    private lateinit var subtitle: TextView
    private lateinit var modeOnline: MaterialButton
    private lateinit var modeOffline: MaterialButton

    private val messages = mutableListOf<AletheiaChatMessage>()
    private var conversationId = UUID.randomUUID().toString()
    private var sendJob: Job? = null
    private var thinkingAnimator: ObjectAnimator? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var thinkingDelayRunnable: Runnable? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!AletheiaFeature.isEnabled) {
            finish()
            return
        }
        // R36-5: keep the same conversation session across Activity recreate so Confirm
        // language follows the last user turn, not a fresh empty session / phone locale.
        savedInstanceState?.getString(STATE_CONVERSATION_ID)?.let { conversationId = it }
        setContentView(R.layout.activity_aletheia_chat)
        repo = AletheiaRepository.create(this)
        savedInstanceState?.getString(STATE_LAST_USER_LANG)?.let { savedLang ->
            dutySession().noteLastUserTurnLang(savedLang)
        }

        findViewById<ImageButton>(R.id.aletheiaChatBack).setOnClickListener { finish() }
        findViewById<ImageButton>(R.id.aletheiaChatSettings).setOnClickListener {
            startActivity(Intent(this, AletheiaSettingsActivity::class.java))
        }

        subtitle = findViewById(R.id.aletheiaChatSubtitle)
        modeOnline = findViewById(R.id.aletheiaModeOnline)
        modeOffline = findViewById(R.id.aletheiaModeOffline)
        thinkingRow = findViewById(R.id.aletheiaThinkingRow)
        thinkingIcon = findViewById(R.id.aletheiaThinkingIcon)
        input = findViewById(R.id.aletheiaInput)
        recycler = findViewById(R.id.aletheiaRecycler)

        adapter = AletheiaMessageAdapter(
            onFeedback = { msg, rating -> promptFeedback(msg, rating) },
            onDutyConfirm = { msg -> sendDutyConfirm(msg) },
            onDutyWordsAck = { msg -> sendDutyWordsAck(msg) },
            isDutyArmed = { dutySession().isArmedFingerprint(it) },
            isWordsAckArmed = { dutySession().isWordsAckArmed(it) }
        )
        adapter.feedbackRequired = repo.prefs.trainingConsentGranted
        recycler.layoutManager = LinearLayoutManager(this).apply { stackFromEnd = true }
        recycler.adapter = adapter

        modeOnline.setOnClickListener { setOnlineMode(true) }
        modeOffline.setOnClickListener {
            val wasOnline = repo.prefs.preferredModeOnline
            setOnlineMode(false)
            if (AletheiaUiRules.shouldShowLowPowerWarning(wasOnline, repo.prefs.lowPowerWarningDismissed)) {
                showLowPowerWarning()
            }
        }
        findViewById<ImageButton>(R.id.aletheiaSend).setOnClickListener { send() }

        setOnlineMode(repo.prefs.preferredModeOnline)
        updateSubtitle()
        maybeAskConsent()
        registerConnectivityFlush()

        lifecycleScope.launch {
            runCatching { repo.flushOutbox() }
        }
    }

    override fun onResume() {
        super.onResume()
        adapter.feedbackRequired = repo.prefs.trainingConsentGranted
        updateSubtitle()
        lifecycleScope.launch {
            // iOS: status on open / return to foreground (plan, usage, credits, consent).
            repo.refreshStatus()
            adapter.feedbackRequired = repo.prefs.trainingConsentGranted
            updateSubtitle()
            runCatching { repo.flushOutbox() }
        }
    }

    private fun dutySession() = AletheiaDutySessions.forConversation(conversationId)

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_CONVERSATION_ID, conversationId)
        dutySession().lastUserTurnLang?.let { outState.putString(STATE_LAST_USER_LANG, it) }
    }

    /**
     * R36-5: before Confirm / words-ack, refresh session language from the last user
     * message in the transcript so stale Confirm text follows conversation language
     * even after recreate / clear when in-memory session was empty.
     */
    private fun syncDutyLangFromTranscript() {
        val lastUser = messages.asReversed().firstOrNull {
            it.role == AletheiaChatMessage.Role.USER
        }?.text ?: return
        val lang = AletheiaOfflineSafetyGuards.questionLang(
            AletheiaOfflineSafetyGuards.normalize(lastUser),
            resources.configuration.locales[0]?.language ?: "en",
            emptyList()
        )
        dutySession().noteLastUserTurnLang(lang)
    }

    private fun setOnlineMode(online: Boolean) {
        repo.prefs.preferredModeOnline = online
        AletheiaOnlineDutyDisarm.onOnlinePath(conversationId)
        modeOnline.alpha = if (online) 1f else 0.55f
        modeOffline.alpha = if (online) 0.55f else 1f
        updateSubtitle()
    }

    private fun updateSubtitle() {
        val mode = if (repo.prefs.preferredModeOnline) {
            getString(R.string.aletheia_mode_online)
        } else {
            getString(R.string.aletheia_mode_offline)
        }
        val p = repo.prefs
        val meter = when (AletheiaUiRules.meter(p.cachedCreditsRemaining)) {
            AletheiaUiRules.Meter.FREE_TODAY ->
                getString(R.string.aletheia_meter_free_today, p.cachedDailyRemaining, p.cachedDailyLimit)
            AletheiaUiRules.Meter.WITH_CREDITS ->
                getString(R.string.aletheia_meter_with_credits, p.cachedDailyRemaining, p.cachedDailyLimit, p.cachedCreditsRemaining)
        }
        subtitle.text = getString(R.string.aletheia_chat_subtitle_format, AletheiaFeature.versionName, mode, meter)
    }

    private fun maybeAskConsent() {
        if (repo.prefs.consentAnswered) return
        AlertDialog.Builder(this)
            .setTitle(R.string.aletheia_rl_consent_title)
            .setMessage(R.string.aletheia_rl_consent_dialog)
            .setCancelable(false)
            .setPositiveButton(R.string.aletheia_yes) { _, _ ->
                lifecycleScope.launch {
                    runCatching { repo.setConsent(true, AletheiaRepository.SOURCE_FIRST_USE) }
                        .onSuccess { adapter.feedbackRequired = true }
                        .onFailure {
                            Toast.makeText(this@AletheiaChatActivity, it.message, Toast.LENGTH_LONG).show()
                        }
                }
            }
            .setNegativeButton(R.string.aletheia_no) { _, _ ->
                lifecycleScope.launch {
                    runCatching { repo.setConsent(false, AletheiaRepository.SOURCE_FIRST_USE) }
                        .onSuccess { adapter.feedbackRequired = false }
                        .onFailure {
                            Toast.makeText(this@AletheiaChatActivity, it.message, Toast.LENGTH_LONG).show()
                        }
                }
            }
            .show()
    }

    private fun showLowPowerWarning() {
        AlertDialog.Builder(this)
            .setTitle(R.string.aletheia_low_power_title)
            .setMessage(R.string.aletheia_low_power_body)
            .setPositiveButton(R.string.aletheia_got_it) { _, _ ->
                repo.prefs.lowPowerWarningDismissed = true
            }
            .setCancelable(true)
            .show()
    }

    /**
     * Words-ack button: local only, bound to this fingerprint / conversation / word list.
     * Never routes through Online; tap alone never shows limit numbers.
     */
    private fun sendDutyWordsAck(msg: AletheiaChatMessage) {
        if (sendJob?.isActive == true) return
        val fingerprint = msg.dutySummaryFingerprint ?: return
        syncDutyLangFromTranscript()
        val lang = dutySession().lastUserTurnLang
            ?: resources.configuration.locales[0]?.language
            ?: "en"
        val label = getString(R.string.aletheia_duty_words_ack)
        when (
            AletheiaUiRules.sendBlock(
                text = label,
                sending = sendJob?.isActive == true,
                consentAnswered = repo.prefs.consentAnswered,
                trainingConsent = repo.prefs.trainingConsentGranted,
                messages = messages
            )
        ) {
            AletheiaUiRules.SendBlock.EMPTY, AletheiaUiRules.SendBlock.BUSY -> return
            AletheiaUiRules.SendBlock.CONSENT_MISSING -> {
                maybeAskConsent()
                return
            }
            AletheiaUiRules.SendBlock.FEEDBACK_PENDING -> {
                Toast.makeText(this, R.string.aletheia_feedback_required_before_next, Toast.LENGTH_LONG).show()
                return
            }
            AletheiaUiRules.SendBlock.NONE -> Unit
        }

        val userMsg = AletheiaChatMessage(
            id = UUID.randomUUID().toString(),
            role = AletheiaChatMessage.Role.USER,
            text = label
        )
        messages.add(userMsg)
        refreshList()
        scheduleThinkingIndicator()
        sendJob = lifecycleScope.launch {
            try {
                // UI-free logic lives in NativeGuards; Repository is intentionally not extended.
                val hit = AletheiaOfflineNativeGuards.acknowledgeWordsDontChangeDuty(
                    lang = lang,
                    fingerprint = fingerprint,
                    session = dutySession()
                )
                messages.add(
                    AletheiaChatMessage(
                        id = UUID.randomUUID().toString(),
                        role = AletheiaChatMessage.Role.ASSISTANT,
                        text = hit.text,
                        source = AletheiaSource.OFFLINE,
                        engine = AletheiaEngine.DETERMINISTIC,
                        prompt = label,
                        awaitingDutyConfirm = hit.awaitingConfirm,
                        awaitingWordsAck = hit.awaitingWordsAck,
                        dutySummaryFingerprint = hit.fingerprint
                    )
                )
                updateSubtitle()
            } catch (e: Exception) {
                Toast.makeText(this@AletheiaChatActivity, e.message ?: "Error", Toast.LENGTH_LONG).show()
            } finally {
                hideThinking()
                refreshList()
            }
        }
    }

    /**
     * Confirm button: always local duty flow for THIS fingerprint. Never injects "confirm"
     * into Online chat even if the network returned. Double-tap is ignored while busy;
     * a late tap for a stale fingerprint gets the duty "no valid summary" reply.
     */
    private fun sendDutyConfirm(msg: AletheiaChatMessage) {
        if (sendJob?.isActive == true) return
        val fingerprint = msg.dutySummaryFingerprint ?: return
        syncDutyLangFromTranscript()
        val lang = dutySession().lastUserTurnLang
            ?: resources.configuration.locales[0]?.language
            ?: "en"
        val token = AletheiaOfflineNativeGuards.confirmToken(lang)
        when (
            AletheiaUiRules.sendBlock(
                text = token,
                sending = sendJob?.isActive == true,
                consentAnswered = repo.prefs.consentAnswered,
                trainingConsent = repo.prefs.trainingConsentGranted,
                messages = messages
            )
        ) {
            AletheiaUiRules.SendBlock.EMPTY, AletheiaUiRules.SendBlock.BUSY -> return
            AletheiaUiRules.SendBlock.CONSENT_MISSING -> {
                maybeAskConsent()
                return
            }
            AletheiaUiRules.SendBlock.FEEDBACK_PENDING -> {
                Toast.makeText(this, R.string.aletheia_feedback_required_before_next, Toast.LENGTH_LONG).show()
                return
            }
            AletheiaUiRules.SendBlock.NONE -> Unit
        }

        val userMsg = AletheiaChatMessage(
            id = UUID.randomUUID().toString(),
            role = AletheiaChatMessage.Role.USER,
            text = token
        )
        messages.add(userMsg)
        // Hide Confirm on older rows immediately (disarm happens inside confirmDutyOffline).
        refreshList()
        scheduleThinkingIndicator()
        sendJob = lifecycleScope.launch {
            try {
                val result = repo.confirmDutyOffline(fingerprint, conversationId)
                messages.add(
                    AletheiaChatMessage(
                        id = result.messageId,
                        role = AletheiaChatMessage.Role.ASSISTANT,
                        text = result.answer,
                        source = result.source,
                        engine = result.engine,
                        modelVerified = result.modelVerified,
                        prompt = token,
                        awaitingDutyConfirm = result.awaitingDutyConfirm,
                        dutySummaryFingerprint = result.dutySummaryFingerprint
                    )
                )
                updateSubtitle()
            } catch (e: AletheiaError.ConsentRequired) {
                maybeAskConsent()
            } catch (e: Exception) {
                Toast.makeText(this@AletheiaChatActivity, e.message ?: "Error", Toast.LENGTH_LONG).show()
            } finally {
                hideThinking()
                refreshList()
            }
        }
    }

    private fun send() {
        val text = input.text?.toString()?.trim().orEmpty()
        when (
            AletheiaUiRules.sendBlock(
                text = text,
                sending = sendJob?.isActive == true,
                consentAnswered = repo.prefs.consentAnswered,
                trainingConsent = repo.prefs.trainingConsentGranted,
                messages = messages
            )
        ) {
            AletheiaUiRules.SendBlock.EMPTY, AletheiaUiRules.SendBlock.BUSY -> return
            AletheiaUiRules.SendBlock.CONSENT_MISSING -> {
                maybeAskConsent()
                return
            }
            AletheiaUiRules.SendBlock.FEEDBACK_PENDING -> {
                // Consent Yes: block the next question until the last answer is rated.
                Toast.makeText(this, R.string.aletheia_feedback_required_before_next, Toast.LENGTH_LONG).show()
                return
            }
            AletheiaUiRules.SendBlock.NONE -> Unit
        }

        val history = AletheiaUiRules.historyFor(messages)
        val priorUserPrompts = messages
            .asReversed()
            .asSequence()
            .filter { it.role == AletheiaChatMessage.Role.USER }
            .map { it.text }
            .take(6)
            .toList()
            .asReversed()
        input.text = null
        val userMsg = AletheiaChatMessage(
            id = UUID.randomUUID().toString(),
            role = AletheiaChatMessage.Role.USER,
            text = text
        )
        messages.add(userMsg)
        refreshList()

        // Written pure confirm with an armed summary always stays in the local duty flow,
        // even if preferred mode is Online and the network returned.
        val forceLocalDutyConfirm =
            AletheiaOfflineNativeGuards.isPureConfirm(text) &&
                dutySession().phase == AletheiaDutySession.Phase.SUMMARY_PENDING &&
                dutySession().pending != null

        scheduleThinkingIndicator()
        sendJob = lifecycleScope.launch {
            try {
                val result = when {
                    forceLocalDutyConfirm -> {
                        val fp = dutySession().pending!!.fingerprint
                        repo.confirmDutyOffline(fp, conversationId)
                    }
                    repo.prefs.preferredModeOnline -> {
                        if (!repo.hasNetwork()) {
                            Toast.makeText(
                                this@AletheiaChatActivity,
                                R.string.aletheia_offline_fallback,
                                Toast.LENGTH_SHORT
                            ).show()
                            repo.sendOffline(text, priorUserPrompts, conversationId)
                        } else {
                            AletheiaOnlineDutyDisarm.onOnlinePath(conversationId)
                            repo.sendOnline(text, history)
                        }
                    }
                    else -> repo.sendOffline(text, priorUserPrompts, conversationId)
                }
                val fp = result.dutySummaryFingerprint
                messages.add(
                    AletheiaChatMessage(
                        id = result.messageId,
                        role = AletheiaChatMessage.Role.ASSISTANT,
                        text = result.answer,
                        source = result.source,
                        engine = result.engine,
                        modelVerified = result.modelVerified,
                        prompt = text,
                        awaitingDutyConfirm = result.awaitingDutyConfirm,
                        awaitingWordsAck = dutySession().isWordsAckArmed(fp),
                        dutySummaryFingerprint = fp
                    )
                )
                updateSubtitle()
            } catch (e: AletheiaError.DailyLimitReached) {
                // iOS: no answer body; drop the unsent question and give the text back.
                messages.remove(userMsg)
                if (input.text.isNullOrBlank()) input.setText(text)
                updateSubtitle()
                startActivity(Intent(this@AletheiaChatActivity, AletheiaPaywallActivity::class.java))
            } catch (e: AletheiaError.ConsentRequired) {
                maybeAskConsent()
            } catch (e: AletheiaError.ServiceProblem) {
                // Server error (e.g. HTTP 500) while the network works: never a connection hint.
                Toast.makeText(
                    this@AletheiaChatActivity,
                    R.string.aletheia_error_online_service_problem,
                    Toast.LENGTH_LONG
                ).show()
            } catch (e: Exception) {
                val msg = e.message.orEmpty()
                when {
                    msg.contains("limit", ignoreCase = true) || msg.contains("quota", ignoreCase = true) -> {
                        startActivity(Intent(this@AletheiaChatActivity, AletheiaPaywallActivity::class.java))
                    }
                    msg.contains("Consent", ignoreCase = true) -> {
                        Toast.makeText(
                            this@AletheiaChatActivity,
                            R.string.aletheia_consent_sync_retry,
                            Toast.LENGTH_LONG
                        ).show()
                        lifecycleScope.launch {
                            runCatching { repo.ensureConsentSyncedIfNeeded() }
                                .onFailure {
                                    Toast.makeText(
                                        this@AletheiaChatActivity,
                                        getString(
                                            R.string.aletheia_consent_sync_failed,
                                            it.message ?: getString(R.string.aletheia_error_generic)
                                        ),
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                        }
                    }
                    else -> {
                        Toast.makeText(
                            this@AletheiaChatActivity,
                            msg.ifBlank { getString(R.string.aletheia_error_generic) },
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            } finally {
                hideThinking()
                refreshList()
            }
        }
    }

    private fun scheduleThinkingIndicator() {
        thinkingDelayRunnable?.let { mainHandler.removeCallbacks(it) }
        // Show only when a turn takes longer than ~3–4s (product rule, iOS parity).
        val delayMs = AletheiaUiRules.THINKING_DELAY_MS
        thinkingDelayRunnable = Runnable { showThinking() }
        mainHandler.postDelayed(thinkingDelayRunnable!!, delayMs)
    }

    private fun showThinking() {
        thinkingRow.visibility = View.VISIBLE
        thinkingAnimator?.cancel()
        thinkingAnimator = ObjectAnimator.ofFloat(thinkingIcon, View.ALPHA, 0.25f, 1f).apply {
            duration = 700
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            start()
        }
    }

    private fun hideThinking() {
        thinkingDelayRunnable?.let { mainHandler.removeCallbacks(it) }
        thinkingAnimator?.cancel()
        thinkingRow.visibility = View.GONE
    }

    private fun promptFeedback(msg: AletheiaChatMessage, rating: AletheiaFeedbackRating) {
        val needsNote = AletheiaUiRules.noteRequired(repo.prefs.trainingConsentGranted, rating)
        if (!needsNote) {
            submitFeedback(msg, rating, null)
            return
        }
        val noteInput = EditText(this).apply {
            hint = getString(R.string.aletheia_feedback_note_hint)
            minLines = 2
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.aletheia_feedback_note_title)
            .setMessage(R.string.aletheia_feedback_note_compulsory_body)
            .setView(noteInput)
            .setPositiveButton(R.string.aletheia_send) { _, _ ->
                val note = noteInput.text?.toString()?.trim().orEmpty()
                if (note.isEmpty()) {
                    Toast.makeText(this, R.string.aletheia_feedback_note_required, Toast.LENGTH_SHORT).show()
                } else {
                    submitFeedback(msg, rating, note)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun submitFeedback(msg: AletheiaChatMessage, rating: AletheiaFeedbackRating, note: String?) {
        lifecycleScope.launch {
            try {
                val outcome = repo.feedback(msg, rating, note)
                msg.feedbackSent = true
                refreshList()
                Toast.makeText(
                    this@AletheiaChatActivity,
                    if (outcome == AletheiaRepository.FeedbackOutcome.SENT) R.string.aletheia_feedback_thanks
                    else R.string.aletheia_feedback_queued,
                    Toast.LENGTH_SHORT
                ).show()
            } catch (e: Exception) {
                if (e.message == AletheiaRepository.NOTE_REQUIRED) {
                    Toast.makeText(
                        this@AletheiaChatActivity,
                        R.string.aletheia_feedback_note_required,
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    Toast.makeText(this@AletheiaChatActivity, e.message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun refreshList() {
        adapter.submit(messages.toList())
        if (messages.isNotEmpty()) {
            recycler.scrollToPosition(messages.lastIndex)
        }
    }

    private fun registerConnectivityFlush() {
        val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                lifecycleScope.launch {
                    runCatching { repo.flushOutbox() }
                }
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                    lifecycleScope.launch {
                        runCatching { repo.flushOutbox() }
                    }
                }
            }
        }
        networkCallback = callback
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        runCatching { cm.registerNetworkCallback(request, callback) }
    }

    override fun onDestroy() {
        hideThinking()
        // R36-5: keep the duty session across configuration changes (rotation) so Confirm
        // stays armed and language follows the conversation; wipe only on real finish.
        if (!isChangingConfigurations) {
            AletheiaDutySessions.clearConversation(conversationId)
        }
        networkCallback?.let { callback ->
            val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
            runCatching { cm.unregisterNetworkCallback(callback) }
        }
        networkCallback = null
        super.onDestroy()
    }

    companion object {
        private const val STATE_CONVERSATION_ID = "aletheia_conversation_id"
        private const val STATE_LAST_USER_LANG = "aletheia_last_user_lang"
    }
}
