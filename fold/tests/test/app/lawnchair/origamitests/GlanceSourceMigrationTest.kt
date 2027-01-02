package app.lawnchair.origamitests

import app.lawnchair.smartspace.glance.app.GlanceSourceMigration
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The At a Glance provider rules (`GlanceSourceMigration`): auto-select Enhanced Glance from the
 * built-in provider, fall back to the built-in cards while Enhanced Glance can't supply them, and
 * when the built-in content rows apply. One-time upgrade from Origami's old built-in Glance (#38):
 * delete these tests with that code.
 */
class GlanceSourceMigrationTest {

    private val builtIn = GlanceSourceMigration.MODE_BUILT_IN
    private val enhanced = GlanceSourceMigration.MODE_ENHANCED_GLANCE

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
}
