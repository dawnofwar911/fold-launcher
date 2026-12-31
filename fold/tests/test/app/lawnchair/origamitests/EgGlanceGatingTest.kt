package app.lawnchair.origamitests

import app.lawnchair.smartspace.glance.app.EgGlanceGating
import app.lawnchair.smartspace.glance.app.GlanceSourceMigration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Origami's Enhanced Glance hosting settings (placement, height, the 2-row plate): they apply only
 * while Enhanced Glance is the Glance source, otherwise the Glance is laid out as upstream
 * Lawnchair 16 (pinned to row 0 of the first page, 1 row, no plate), and the user's own values
 * come back unchanged when Enhanced Glance is the source again.
 */
class EgGlanceGatingTest {

    private val eg = GlanceSourceMigration.MODE_ENHANCED_GLANCE
    private val others = listOf(GlanceSourceMigration.MODE_BUILT_IN, "google", "google_search", "smartspacer", "disabled")

    @Test fun activeOnlyWithEnhancedGlanceChosenAndUsable() {
        assertTrue(EgGlanceGating.isActive(eg, appUsable = true))
        // Chosen but uninstalled, untrusted or too old: not the source
        assertFalse(EgGlanceGating.isActive(eg, appUsable = false))
        // Installed but another source chosen
        others.forEach { assertFalse(it, EgGlanceGating.isActive(it, appUsable = true)) }
        others.forEach { assertFalse(it, EgGlanceGating.isActive(it, appUsable = false)) }
    }

    @Test fun upstreamDefaultsMatchLawnchair() {
        // GlancePlacement.PINNED's key, Lawnchair's 1-row smartspace, no plate
        assertEquals("pinned", EgGlanceGating.UPSTREAM_PLACEMENT)
        assertEquals(1, EgGlanceGating.UPSTREAM_ROWS)
        assertFalse(EgGlanceGating.UPSTREAM_BOLD_PLATE)
    }

    @Test fun placementFollowsTheSource() {
        listOf("pinned", "free", "everyPage").forEach { stored ->
            assertEquals(stored, EgGlanceGating.placement(egActive = true, storedPlacement = stored))
            assertEquals("pinned", EgGlanceGating.placement(egActive = false, storedPlacement = stored))
        }
    }

    @Test fun rowsFollowTheSource() {
        assertEquals(2, EgGlanceGating.rows(egActive = true, storedRows = 2))
        assertEquals(1, EgGlanceGating.rows(egActive = true, storedRows = 1))
        assertEquals(1, EgGlanceGating.rows(egActive = false, storedRows = 2))
        assertEquals(1, EgGlanceGating.rows(egActive = false, storedRows = 1))
        // Out-of-range stored values are clamped as before
        assertEquals(3, EgGlanceGating.rows(egActive = true, storedRows = 3))
        assertEquals(1, EgGlanceGating.rows(egActive = false, storedRows = 3))
        assertEquals(3, EgGlanceGating.rows(egActive = true, storedRows = 5))
        assertEquals(1, EgGlanceGating.rows(egActive = true, storedRows = 0))
    }

    @Test fun plateOnlyWithEnhancedGlanceAtTwoRows() {
        assertTrue(EgGlanceGating.boldPlate(egActive = true, storedRows = 2, storedPlate = true))
        assertFalse(EgGlanceGating.boldPlate(egActive = true, storedRows = 2, storedPlate = false))
        assertFalse(EgGlanceGating.boldPlate(egActive = true, storedRows = 1, storedPlate = true))
        assertFalse(EgGlanceGating.boldPlate(egActive = false, storedRows = 2, storedPlate = true))
    }

    @Test fun userValuesComeBack() {
        // Inactive hides the values without changing them: active again gives them back as stored.
        val stored = "everyPage" to 2
        val off = EgGlanceGating.placement(false, stored.first) to EgGlanceGating.rows(false, stored.second)
        assertEquals("pinned" to 1, off)
        val on = EgGlanceGating.placement(true, stored.first) to EgGlanceGating.rows(true, stored.second)
        assertEquals(stored, on)
        assertEquals("mine", EgGlanceGating.hostValue(egActive = true, userValue = "mine", upstreamDefault = "up"))
        assertEquals("up", EgGlanceGating.hostValue(egActive = false, userValue = "mine", upstreamDefault = "up"))
    }

    @Test fun dropSettlesOnlyWhileEnhancedGlanceIsStillChosen() {
        // App mid-update (removed, then added): wait before moving the layout
        assertTrue(EgGlanceGating.needsSettle(wasActive = true, nowActive = false, storedMode = eg))
        // Switched to another provider: apply at once
        others.forEach { assertFalse(it, EgGlanceGating.needsSettle(wasActive = true, nowActive = false, storedMode = it)) }
        // Becoming active, or no change: at once
        assertFalse(EgGlanceGating.needsSettle(wasActive = false, nowActive = true, storedMode = eg))
        assertFalse(EgGlanceGating.needsSettle(wasActive = true, nowActive = true, storedMode = eg))
        assertFalse(EgGlanceGating.needsSettle(wasActive = false, nowActive = false, storedMode = eg))
    }

    @Test fun egOnlyKeysAndAnchors() {
        assertEquals(setOf("glance_placement", "glance_height_rows", "pref_foldGlanceBoldPlate", "pref_foldGlanceBoldPlateFrosted", "glance_wide_inner", "glance_width"), EgGlanceGating.EG_ONLY_KEYS)
        assertEquals(setOf("glance_placement", "glance_height", "glance_plate", "glance_wide", "glance_width"), EgGlanceGating.EG_ONLY_ANCHORS)
    }
}
