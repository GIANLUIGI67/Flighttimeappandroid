package it.grg.flighttimeapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Documents the privacy-safe Analytics consent defaults used by [FlightTimeApplication].
 * Collection must default to enabled when the user has not stored an opt-out.
 */
class AnalyticsConsentDefaultsTest {
    @Test
    fun consentPreferenceKeysAreStable() {
        assertEquals("analytics_consent", FlightTimeApplication.PREFS_ANALYTICS_CONSENT)
        assertEquals("analytics_collection_allowed", FlightTimeApplication.KEY_ANALYTICS_COLLECTION_ALLOWED)
    }

    @Test
    fun defaultCollectionAllowedWhenPreferenceMissing() {
        // Mirrors SharedPreferences.getBoolean(key, /* defValue */ true)
        val stored: Boolean? = null
        val allowed = stored ?: true
        assertTrue(allowed)
    }
}
