package it.grg.flighttimeapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exercises production consent resolution in [AnalyticsConsent].
 */
class AnalyticsConsentDefaultsTest {
    @Test
    fun preferenceKeysAreStable() {
        assertEquals("analytics_consent", AnalyticsConsent.PREFS_NAME)
        assertEquals("analytics_collection_allowed", AnalyticsConsent.KEY_COLLECTION_ALLOWED)
    }

    @Test
    fun missingPreferenceDefaultsToAllowed() {
        assertTrue(AnalyticsConsent.resolveCollectionAllowed(null))
    }

    @Test
    fun storedOptInIsAllowed() {
        assertTrue(AnalyticsConsent.resolveCollectionAllowed(true))
    }

    @Test
    fun storedOptOutIsDisallowed() {
        assertFalse(AnalyticsConsent.resolveCollectionAllowed(false))
    }
}
