package app.lawnchair.parity

import app.lawnchair.feed.FeedProviderMigration
import app.lawnchair.smartspace.glance.app.GlanceSourceMigration
import app.lawnchair.util.EnhancedAppPins
import app.lawnchair.util.EnhancedAppPins.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Origami's own pure logic, now that the Glance and feed logic lives only in Enhanced Glance /
 * Enhanced Feed (shared through origami-core, whose fixtures they check): the At a Glance provider
 * fallback and auto-select, the saved feed provider migration off the removed built-in feed, and
 * the Enhanced Feed / Enhanced Glance signing pins.
 */
class OrigamiLogicTest {

    private val builtIn = GlanceSourceMigration.MODE_BUILT_IN
    private val enhanced = GlanceSourceMigration.MODE_ENHANCED_GLANCE
    private val ef = EnhancedAppPins.ENHANCED_FEED_PACKAGE
    private val legacyFeed = FeedProviderMigration.LEGACY_BUILT_IN_FEED_ID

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
        println("parity: glance auto-select 6 cases")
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
        println("parity: glance fallback 8 cases")
    }

    @Test fun feedProviderMigration() {
        fun r(stored: String?, origami: Boolean = true, done: Boolean = false, pending: Boolean = false, usable: Boolean) =
            FeedProviderMigration.migrate(stored, origami, done, pending, usable)
        fun m(stored: String?, origami: Boolean = true, done: Boolean = false, pending: Boolean = false, usable: Boolean) =
            r(stored, origami, done, pending, usable).value

        // The built-in feed's id: Enhanced Feed when usable, else upstream's default (blank), switch pending.
        assertEquals(ef, m(legacyFeed, usable = true))
        assertEquals("", m(legacyFeed, usable = false))
        assertTrue(r(legacyFeed, usable = false).pending)
        assertFalse(r(legacyFeed, usable = true).pending)
        assertEquals(ef, m(" $legacyFeed ", done = true, usable = true))
        assertEquals("", m(legacyFeed, done = true, usable = false))
        // Blank on Origami meant the built-in feed, but only before the first migration.
        assertEquals(ef, m("", usable = true))
        assertNull(m("", usable = false))
        assertTrue(r("", usable = false).pending)
        assertNull(m(null, usable = false))
        assertEquals(ef, m(null, usable = true))
        assertNull(m("", done = true, usable = true))
        // Pending: the first time Enhanced Feed is usable, a still-blank provider moves to it, once.
        assertEquals(ef, m("", done = true, pending = true, usable = true))
        assertFalse(r("", done = true, pending = true, usable = true).pending)
        assertNull(m("", done = true, pending = true, usable = false))
        assertTrue(r("", done = true, pending = true, usable = false).pending)
        // A provider chosen meanwhile ends the pending switch and stays.
        assertNull(m("com.google.android.googlequicksearchbox", done = true, pending = true, usable = true))
        assertFalse(r("com.google.android.googlequicksearchbox", done = true, pending = true, usable = true).pending)
        // Blank on a non-Origami build is upstream's default: left alone.
        assertNull(m("", origami = false, usable = true))
        // Any real provider is left alone, Enhanced Feed included.
        listOf(ef, "com.google.android.googlequicksearchbox", "app.lawnchair.lawnfeed", "com.saulhdev.neofeed").forEach { p ->
            assertNull(p, m(p, usable = true))
            assertNull(p, m(p, usable = false))
        }
        println("parity: feed provider migration 28 cases")
    }

    @Test fun signingPinsParse() {
        val pins = listOf(
            EnhancedAppPins.ENHANCED_FEED_CERT_SHA256,
            EnhancedAppPins.ENHANCED_FEED_LEGACY_CERT_SHA256,
            EnhancedAppPins.ENHANCED_GLANCE_CERT_SHA256,
            EnhancedAppPins.ENHANCED_GLANCE_LEGACY_CERT_SHA256,
        ).map { EnhancedAppPins.sha256Bytes(it) }
        pins.forEach { assertEquals(32, it.size) }
        assertEquals("pins must all differ", 4, pins.map { it.toList() }.toSet().size)
        val feed = EnhancedAppPins.sha256Bytes(EnhancedAppPins.ENHANCED_FEED_CERT_SHA256)
        assertEquals(0x51.toByte(), feed[0])
        assertEquals(0x8C.toByte(), feed[31])
        // case and separators don't matter
        assertTrue(feed.contentEquals(EnhancedAppPins.sha256Bytes(EnhancedAppPins.ENHANCED_FEED_CERT_SHA256.lowercase().replace(":", ""))))
        assertFalse(runCatching { EnhancedAppPins.sha256Bytes("51:D5") }.isSuccess)
    }

    @Test fun signingVerdict() {
        assertEquals(Verdict.CURRENT, EnhancedAppPins.verdict(matchesCurrent = true, matchesLegacy = true, acceptLegacy = false))
        assertEquals(Verdict.CURRENT, EnhancedAppPins.verdict(matchesCurrent = true, matchesLegacy = false, acceptLegacy = false))
        assertEquals(Verdict.LEGACY, EnhancedAppPins.verdict(matchesCurrent = false, matchesLegacy = true, acceptLegacy = true))
        assertEquals(Verdict.REJECTED, EnhancedAppPins.verdict(matchesCurrent = false, matchesLegacy = true, acceptLegacy = false))
        assertEquals(Verdict.REJECTED, EnhancedAppPins.verdict(matchesCurrent = false, matchesLegacy = false, acceptLegacy = true))
        // Until the rotated builds have shipped, today's unrotated builds must keep working.
        assertTrue(EnhancedAppPins.ENHANCED_FEED.acceptLegacy)
        assertTrue(EnhancedAppPins.ENHANCED_GLANCE.acceptLegacy)
    }
}
