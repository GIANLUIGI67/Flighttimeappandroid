package it.grg.flighttimeapp

import android.content.Context
import android.util.Log
import com.google.firebase.analytics.FirebaseAnalytics

/**
 * Persists the user's Analytics collection preference and applies it to the Firebase SDK.
 *
 * Collection starts disabled in AndroidManifest until [applyToSdk] succeeds, so a failed
 * apply cannot leave an opted-out user collecting. When no preference is stored, collection
 * defaults to allowed (opt-out model) so GA4 is not silently left empty.
 */
object AnalyticsConsent {
    const val PREFS_NAME = "analytics_consent"
    const val KEY_COLLECTION_ALLOWED = "analytics_collection_allowed"

    /**
     * Resolves whether collection is allowed.
     * @param storedPreference null when the user has never set a choice (defaults to allowed).
     */
    fun resolveCollectionAllowed(storedPreference: Boolean?): Boolean = storedPreference ?: true

    fun isCollectionAllowed(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val stored = if (prefs.contains(KEY_COLLECTION_ALLOWED)) {
            prefs.getBoolean(KEY_COLLECTION_ALLOWED, true)
        } else {
            null
        }
        return resolveCollectionAllowed(stored)
    }

    fun setCollectionAllowed(context: Context, allowed: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_COLLECTION_ALLOWED, allowed)
            .apply()
        applyToSdk(context)
    }

    /**
     * Reads the stored preference and enables the SDK only after a successful apply.
     * Manifest keeps collection off until this call succeeds with allowed=true.
     */
    fun applyToSdk(context: Context) {
        val allowed = isCollectionAllowed(context)
        try {
            FirebaseAnalytics.getInstance(context).setAnalyticsCollectionEnabled(allowed)
            Log.d(TAG, "Analytics collection enabled=$allowed")
        } catch (e: Exception) {
            // Fail closed: leave manifest default (disabled) so opt-outs stay off.
            Log.w(TAG, "Analytics configuration failed; collection left disabled: ${e.message}")
        }
    }

    private const val TAG = "AnalyticsConsent"
}
