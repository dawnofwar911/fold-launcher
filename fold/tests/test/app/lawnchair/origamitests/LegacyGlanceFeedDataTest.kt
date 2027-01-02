package app.lawnchair.origamitests

import app.lawnchair.util.EnhancedAppPins
import app.lawnchair.util.LegacyGlanceFeedData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The old built-in Glance / feed data (`LegacyGlanceFeedData`, #38): a feed provider still saved
 * as the removed built-in feed, and what the one-time cleanup leaves alone. Delete these tests
 * with that code.
 */
class LegacyGlanceFeedDataTest {

    private val ef = EnhancedAppPins.ENHANCED_FEED_PACKAGE
    private val legacyFeed = LegacyGlanceFeedData.LEGACY_BUILT_IN_FEED_ID

    @Test fun feedProviderLeftOnTheBuiltInFeed() {
        fun m(stored: String?, usable: Boolean) = LegacyGlanceFeedData.feedProviderFor(stored, usable)
        // The built-in feed's id: Enhanced Feed when usable, else upstream's default (blank).
        assertEquals(ef, m(legacyFeed, usable = true))
        assertEquals("", m(legacyFeed, usable = false))
        assertEquals(ef, m(" $legacyFeed ", usable = true))
        // Anything else is left alone: blank, null, Enhanced Feed, other providers.
        listOf("", null, ef, "com.google.android.googlequicksearchbox", "app.lawnchair.lawnfeed", "com.saulhdev.neofeed").forEach { p ->
            assertNull(p, m(p, usable = true))
            assertNull(p, m(p, usable = false))
        }
        println("tests: feed provider 15 cases")
    }

    @Test fun cleanupLeavesWhatOrigamiStillUses() {
        // Stock Lawnchair Glance keys and the Glance plate stay.
        val kept = listOf(
            "enable_smartspace_battery_status", "enable_smartspace_torch", "enable_smartspace_now_playing",
            "enable_smartspace_onboarding", "smartspace_show_date", "smartspace_show_time",
            "smartspace_time_format", "smartspace_calendar", "pref_foldGlanceBoldPlate", "glance_placement",
        )
        kept.forEach { assertFalse(it, it in LegacyGlanceFeedData.PREF_KEYS) }
        assertFalse("origami_eg_cards_v1.json" in LegacyGlanceFeedData.NO_BACKUP_FILES)
        assertFalse("origami_enhanced_glance_app" in LegacyGlanceFeedData.PREFS_FILES)
        assertTrue("enable_smartspace_f1" in LegacyGlanceFeedData.PREF_KEYS)
        // The old Glance API's prefs file (key, allow_open, trusted_packages, posted cards) goes whole:
        // Origami sends Enhanced Glance no key any more.
        assertEquals("fold_glance_api", LegacyGlanceFeedData.GLANCE_API_PREFS)
        assertTrue(LegacyGlanceFeedData.GLANCE_API_PREFS in LegacyGlanceFeedData.PREFS_FILES)
        assertEquals(LegacyGlanceFeedData.PREFS_FILES.size, LegacyGlanceFeedData.PREFS_FILES.toSet().size)
        assertEquals(LegacyGlanceFeedData.PREF_KEYS.size, LegacyGlanceFeedData.PREF_KEYS.toSet().size)
    }
}
