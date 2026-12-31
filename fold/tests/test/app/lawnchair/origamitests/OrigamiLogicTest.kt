package app.lawnchair.origamitests

import app.lawnchair.smartspace.glance.GlanceCountdown
import app.lawnchair.smartspace.glance.app.GlanceSourceMigration
import app.lawnchair.util.EnhancedAppPins
import app.lawnchair.util.LegacyGlanceFeedData
import dev.dawnofwar911.core.protocol.SigningPins
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Origami's own pure logic, now that the Glance and feed logic lives only in Enhanced Glance /
 * Enhanced Feed (shared through origami-core, whose fixtures they check): the At a Glance provider
 * fallback and auto-select, a feed provider still saved as the removed built-in feed, what the
 * one-time cleanup deletes, and the Enhanced Feed / Enhanced Glance signing pins (current and retired release keys, never the CI key).
 */
class OrigamiLogicTest {

    private val builtIn = GlanceSourceMigration.MODE_BUILT_IN
    private val enhanced = GlanceSourceMigration.MODE_ENHANCED_GLANCE
    private val ef = EnhancedAppPins.ENHANCED_FEED_PACKAGE
    private val legacyFeed = LegacyGlanceFeedData.LEGACY_BUILT_IN_FEED_ID

    @Test fun glanceModeNamesMatchSmartspaceMode() {
        // SmartspaceMode.toString() values (upstream "lawnchair", Origami "enhanced_glance_app").
        assertEquals("lawnchair", builtIn)
        assertEquals("enhanced_glance_app", enhanced)
    }

    @Test fun glanceAutoSelect() {
        // Only from the built-in provider (Origami's old Glance), only when the app is usable.
        assertTrue(GlanceSourceMigration.shouldAutoSelect(builtIn, appUsable = true))
        assertFalse(GlanceSourceMigration.shouldAutoSelect(builtIn, appUsable = false))
        listOf("google", "google_search", "smartspacer", enhanced).forEach { other ->
            assertFalse(other, GlanceSourceMigration.shouldAutoSelect(other, appUsable = true))
        }
        println("tests: glance auto-select 6 cases")
    }

    @Test fun glanceFallsBackToBuiltIn() {
        // Enhanced Glance chosen: stock cards when it is unusable or not supplying cards.
        assertFalse(GlanceSourceMigration.fallsBackToBuiltIn(enhanced, appUsable = true, appSupplyingCards = true))
        assertTrue(GlanceSourceMigration.fallsBackToBuiltIn(enhanced, appUsable = false, appSupplyingCards = false))
        assertTrue(GlanceSourceMigration.fallsBackToBuiltIn(enhanced, appUsable = false, appSupplyingCards = true))
        assertTrue(GlanceSourceMigration.fallsBackToBuiltIn(enhanced, appUsable = true, appSupplyingCards = false))
        // Any other provider is never "falling back".
        listOf(builtIn, "google", "google_search", "smartspacer").forEach { other ->
            assertFalse(other, GlanceSourceMigration.fallsBackToBuiltIn(other, appUsable = false, appSupplyingCards = false))
        }
        println("tests: glance fallback 8 cases")
    }

    @Test fun glanceBuiltInContentRowsShown() {
        // What to show / Date & time: the built-in provider, or Enhanced Glance while its cards aren't there.
        assertTrue(GlanceSourceMigration.builtInContentApplies(builtIn, appSupplyingCards = false))
        assertTrue(GlanceSourceMigration.builtInContentApplies(builtIn, appSupplyingCards = true))
        assertTrue(GlanceSourceMigration.builtInContentApplies(enhanced, appSupplyingCards = false))
        assertFalse(GlanceSourceMigration.builtInContentApplies(enhanced, appSupplyingCards = true))
        listOf("google", "google_search", "smartspacer").forEach { other ->
            assertFalse(other, GlanceSourceMigration.builtInContentApplies(other, appSupplyingCards = false))
        }
        println("tests: glance built-in content rows 7 cases")
    }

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

    @Test fun signingPinsParse() {
        val pins = listOf(
            EnhancedAppPins.ENHANCED_FEED_CERT_SHA256,
            EnhancedAppPins.ENHANCED_GLANCE_CERT_SHA256,
        ).map { EnhancedAppPins.sha256Bytes(it) }
        pins.forEach { assertEquals(32, it.size) }
        assertEquals("pins must differ", 2, pins.map { it.toList() }.toSet().size)
        val feed = EnhancedAppPins.sha256Bytes(EnhancedAppPins.ENHANCED_FEED_CERT_SHA256)
        assertEquals(0xE0.toByte(), feed[0])
        assertEquals(0xC7.toByte(), feed[31])
        val glance = EnhancedAppPins.sha256Bytes(EnhancedAppPins.ENHANCED_GLANCE_CERT_SHA256)
        assertEquals(0x1D.toByte(), glance[0])
        assertEquals(0x40.toByte(), glance[31])
        // case and separators don't matter
        assertTrue(feed.contentEquals(EnhancedAppPins.sha256Bytes(EnhancedAppPins.ENHANCED_FEED_CERT_SHA256.lowercase().replace(":", ""))))
        assertFalse(runCatching { EnhancedAppPins.sha256Bytes("E0:F1") }.isSuccess)
    }

    @Test fun onlyReleaseKeysAreTrusted() {
        // Current release-2 key first, retired release-1 key accepted; the retired public CI key is not.
        assertEquals(EnhancedAppPins.ENHANCED_FEED_CERT_SHA256, EnhancedAppPins.ENHANCED_FEED.sha256)
        assertEquals(EnhancedAppPins.ENHANCED_GLANCE_CERT_SHA256, EnhancedAppPins.ENHANCED_GLANCE.sha256)
        val trusted = EnhancedAppPins.ENHANCED_FEED.accepted + EnhancedAppPins.ENHANCED_GLANCE.accepted
        assertTrue(SigningPins.ENHANCED_FEED_RELEASE1_CERT_SHA256 in trusted)
        assertTrue(SigningPins.ENHANCED_GLANCE_RELEASE1_CERT_SHA256 in trusted)
        assertFalse(SigningPins.ENHANCED_FEED_LEGACY_CERT_SHA256 in trusted)
        assertFalse(SigningPins.ENHANCED_GLANCE_LEGACY_CERT_SHA256 in trusted)
    }
    @Test fun countdownRoundsDownLikeChronometer() {
        // Enhanced Glance docs/LAUNCHER_API.md: remaining time rounds down (android.widget.Chronometer, Samsung's Now Bar).
        assertEquals("0:00", GlanceCountdown.formatRemaining(1))
        assertEquals("0:00", GlanceCountdown.formatRemaining(999))
        assertEquals("0:01", GlanceCountdown.formatRemaining(1000))
        assertEquals("0:01", GlanceCountdown.formatRemaining(1999))
        assertEquals("0:00", GlanceCountdown.formatRemaining(0))
        assertEquals("0:00", GlanceCountdown.formatRemaining(-500))
        assertEquals("4:32", GlanceCountdown.formatRemaining(272_999))
        assertEquals("59:59", GlanceCountdown.formatRemaining(3_599_999))
        assertEquals("1:00:00", GlanceCountdown.formatRemaining(3_600_000))
        assertEquals("1:02:03", GlanceCountdown.formatRemaining(3_723_400))
        assertEquals("Timer 0:00", GlanceCountdown.title("Timer %s", endsAt = 1_000L, now = 1L))
        assertNull(GlanceCountdown.title("Timer %s", endsAt = 1_000L, now = 1_000L))
    }

    @Test fun oneRowTickLandsJustPastTheSecond() {
        // 5300 ms left reads 0:05 and turns 0:04 once under 5000 ms: 301 ms away.
        assertEquals(301L, GlanceCountdown.nextTickDelay(endsAt = 5_300L, now = 0L))
        assertEquals(1000L, GlanceCountdown.nextTickDelay(endsAt = 5_999L, now = 0L))
        assertEquals(16L, GlanceCountdown.nextTickDelay(endsAt = 5_000L, now = 0L))
        assertEquals(0L, GlanceCountdown.nextTickDelay(endsAt = 5_000L, now = 5_000L))
    }

    @Test fun boldCountdownRollIsHalfDoneOnTheSecond() {
        val roll = 240L
        val late = 8L
        // Shown half a roll ahead.
        assertEquals(4_880L, GlanceCountdown.rollingRemaining(endsAt = 5_000L, now = 0L, rollMs = roll))
        // 5500 ms left: ticks at 5119 left (120 ms before 0:05 -> 0:04), which already reads 0:04.
        val d = GlanceCountdown.rollingTickDelay(endsAt = 5_500L, now = 0L, rollMs = roll, lateMs = late)
        assertEquals(381L, d)
        assertEquals("0:04", GlanceCountdown.formatRemaining(GlanceCountdown.rollingRemaining(5_500L, d, roll)))
        assertEquals("0:05", GlanceCountdown.formatRemaining(GlanceCountdown.rollingRemaining(5_500L, d - 1, roll)))
        // Just after a roll started (5119 left): the next one is a whole second later.
        assertEquals(1000L, GlanceCountdown.rollingTickDelay(endsAt = 5_119L, now = 0L, rollMs = roll, lateMs = late))
        // Under 16 ms to the shifted second: fall back to the old tick, 8 ms past the real second.
        assertEquals(128L, GlanceCountdown.rollingTickDelay(endsAt = 5_120L, now = 0L, rollMs = roll, lateMs = late))
        assertEquals(141L, GlanceCountdown.rollingTickDelay(endsAt = 5_133L, now = 0L, rollMs = roll, lateMs = late))
        assertEquals(16L, GlanceCountdown.rollingTickDelay(endsAt = 5_135L, now = 0L, rollMs = roll, lateMs = late))
        // Last 120 ms (already 0:00): only the fallback tick, then nothing.
        assertEquals(108L, GlanceCountdown.rollingTickDelay(endsAt = 100L, now = 0L, rollMs = roll, lateMs = late))
        assertEquals(0L, GlanceCountdown.rollingTickDelay(endsAt = 100L, now = 100L, rollMs = roll, lateMs = late))
        // Ticking through 20 s (with late ticks): every second shown once, each change 1-120 ms before the real second.
        var now = 0L
        val endsAt = 20_350L
        var shown = GlanceCountdown.formatRemaining(GlanceCountdown.rollingRemaining(endsAt, now, roll))
        val seen = mutableListOf(shown)
        var i = 0
        while (endsAt - now > 0) {
            now += GlanceCountdown.rollingTickDelay(endsAt, now, roll, late) + (i++ % 3)
            val text = GlanceCountdown.formatRemaining(GlanceCountdown.rollingRemaining(endsAt, now, roll))
            if (text != shown) {
                val leftAfterChange = endsAt - now
                val secondsShown = text.substringAfter(':').toLong()
                assertTrue("changed at $leftAfterChange to $text", leftAfterChange - (secondsShown + 1) * 1000 in 1..120)
                seen += text
                shown = text
            }
        }
        assertEquals((20 downTo 0).map { GlanceCountdown.formatRemaining(it * 1000L) }, seen)
    }
}
