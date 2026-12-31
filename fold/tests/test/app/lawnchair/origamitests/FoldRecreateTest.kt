package app.lawnchair.origamitests

import app.lawnchair.FoldFolderGrid
import app.lawnchair.preferences.scope.FoldRecreate
import app.lawnchair.preferences.scope.PerScreenTrim
import app.lawnchair.preferences.scope.SettingScopes
import app.lawnchair.preferences.scope.SettingScopes.Scope
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AI review of 31 Dec 2026 (work/ai-review-2026-12-31/TRIAGE.md): the hidden rebuild on a fold
 * (FoldRecreate: a fold back inside the 2 s cooldown is deferred, not dropped; the create-only
 * DataStore keys are all ones that can be per screen), the folder grid on every display size
 * (FoldFolderGrid) and the dock settings the inner screen doesn't use (SettingScopes.NO_EFFECT_ON_INNER).
 */
class FoldRecreateTest {

    private enum class S { COVER, INNER }

    @Test fun firstRebuildRunsNow() {
        assertEquals(FoldRecreate.Decision.Now, FoldRecreate.decide(now = 10_000, lastRecreateAt = 0, reapplyPending = false))
    }

    @Test fun rebuildAfterTheWindowRunsNow() {
        assertEquals(FoldRecreate.Decision.Now, FoldRecreate.decide(now = 12_000, lastRecreateAt = 10_000, reapplyPending = false))
        assertEquals(FoldRecreate.Decision.Now, FoldRecreate.decide(now = 20_000, lastRecreateAt = 10_000, reapplyPending = false))
    }

    @Test fun foldBackInsideTheWindowIsDeferredToItsEnd() {
        // Unfold rebuilt at 10 s, folded back 1 s later: checked again just after 12 s
        val d = FoldRecreate.decide(now = 11_000, lastRecreateAt = 10_000, reapplyPending = false)
        assertEquals(FoldRecreate.Decision.Defer(1_000 + FoldRecreate.DEFER_SLACK_MS), d)
        val d2 = FoldRecreate.decide(now = 10_400, lastRecreateAt = 10_000, reapplyPending = false)
        assertEquals(FoldRecreate.Decision.Defer(1_600 + FoldRecreate.DEFER_SLACK_MS), d2)
    }

    @Test fun aQueuedReapplyIsNeverDoubled() {
        assertEquals(FoldRecreate.Decision.AlreadyQueued, FoldRecreate.decide(now = 11_000, lastRecreateAt = 10_000, reapplyPending = true))
        assertEquals(FoldRecreate.Decision.AlreadyQueued, FoldRecreate.decide(now = 90_000, lastRecreateAt = 10_000, reapplyPending = true))
    }

    @Test fun clockGoingBackwardsDoesNotBlockForever() {
        assertEquals(FoldRecreate.Decision.Now, FoldRecreate.decide(now = 5_000, lastRecreateAt = 10_000, reapplyPending = false))
    }

    @Test fun catchUpOnlyWhenTheLauncherWasMadeForTheOtherScreen() {
        // Unfold -> rebuilt for INNER, fold back: the cover shows the inner screen's create-only settings
        assertTrue(FoldRecreate.needsCatchUp(S.INNER, S.COVER, createOnlyDiffers = true))
        // Unfold, fold, unfold again inside the window: already right
        assertFalse(FoldRecreate.needsCatchUp(S.INNER, S.INNER, createOnlyDiffers = true))
        // Nothing create-only differs (e.g. Same settings on both screens)
        assertFalse(FoldRecreate.needsCatchUp(S.INNER, S.COVER, createOnlyDiffers = false))
        // Unknown (no launcher created yet)
        assertFalse(FoldRecreate.needsCatchUp(null, S.COVER, createOnlyDiffers = true))
    }

    private fun source(path: String): String {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            val f = File(dir, path)
            if (f.isFile) return f.readText()
            dir = dir.parentFile
        }
        error("source not found: $path")
    }

    @Test fun createOnlyKeysCanAllBePerScreen() {
        val pm2 = source("lawnchair/src/app/lawnchair/preferences2/PreferenceManager2.kt")
        val declared = Regex("""PreferencesKey\(\s*(?:name\s*=\s*)?"([^"]+)"\s*\)""").findAll(pm2).map { it.groupValues[1] }.toSet()
        for (key in FoldRecreate.DATASTORE_KEYS) {
            assertTrue("$key is not a PreferenceManager2 key", key in declared)
            val canBePerScreen = key in SettingScopes.PER_SCREEN || key in PerScreenTrim.MOVED
            assertTrue("$key is shared: it never differs between the screens, remove it from FoldRecreate", canBePerScreen)
        }
        // The nine the review found are gone
        for (key in listOf(
            "color_style", "accent_color", "icon_shape", "folder_shape", "hidden_apps_in_search",
            "search_algorithm", "web_suggestion_provider", "smartspace_mode", "enable_lawn_deck",
        )) {
            assertFalse(key, key in FoldRecreate.DATASTORE_KEYS)
            assertEquals(key, Scope.SHARED, SettingScopes.scopeOf(key))
        }
        // The one still split today after the trim
        assertTrue("hotseat_bg_corner_radius" in FoldRecreate.DATASTORE_KEYS)
        assertEquals(Scope.PER_SCREEN, SettingScopes.scopeOf("hotseat_bg_corner_radius"))
    }

    @Test fun screenScopeSeedsFromTheList() {
        val scope = source("lawnchair/src/app/lawnchair/preferences/ScreenScope.kt")
        assertTrue(scope.contains("addAll(FoldRecreate.DATASTORE_KEYS)"))
        assertFalse("ScreenScope keeps its own list again", scope.contains("\"smartspace_mode\", \"enable_lawn_deck\""))
    }

    @Test fun dockSettingsTheInnerScreenDoesNotUseStaySplit() {
        assertEquals(setOf("fold_dock_width_factor", "dock_search_above_dock"), SettingScopes.NO_EFFECT_ON_INNER)
        for (key in SettingScopes.NO_EFFECT_ON_INNER) assertEquals(key, Scope.PER_SCREEN, SettingScopes.scopeOf(key))
        // Search bar width does apply on two panels (DeviceProfile.isFoldQsbWidthApplied)
        assertFalse("fold_dock_search_width_factor" in SettingScopes.NO_EFFECT_ON_INNER)
        // Drawer columns: the cover's key is shared, the inner screen reads drawer_columns_unfolded (item 1)
        assertEquals(Scope.SHARED, SettingScopes.scopeOf("drawer_columns"))
        assertEquals(Scope.SHARED, SettingScopes.scopeOf("drawer_columns_unfolded"))
    }

    // Launcher3 indices: default 0, landscape 1, two-panel portrait 2, two-panel landscape 3
    private fun grid(rows: IntArray, cols: IntArray, cover: IntArray, inner: IntArray) {
        FoldFolderGrid.apply(rows, cols, cover, inner, 0, 1, intArrayOf(2, 3))
    }

    @Test fun innerFolderValueEqualToThePhoneDefaultIsKept() {
        // A grid with 3 columns on phones and 4 on two panels; the inner screen set to 3
        val rows = intArrayOf(3, 3, 3, 3)
        val cols = intArrayOf(3, 3, 4, 4)
        grid(rows, cols, cover = intArrayOf(3, 4), inner = intArrayOf(3, 3))
        assertArrayEquals(intArrayOf(3, 3, 3, 3), rows)
        assertArrayEquals(intArrayOf(4, 4, 3, 3), cols)
    }

    @Test fun shippedGridsLookTheSame() {
        // Origami's grids: one folder size for every index; the old rule and the new one agree
        for (cover in listOf(intArrayOf(3, 3), intArrayOf(4, 4), intArrayOf(3, 4))) {
            for (inner in listOf(intArrayOf(3, 3), intArrayOf(5, 4), intArrayOf(3, 4))) {
                val rows = IntArray(4) { 3 }
                val cols = IntArray(4) { 3 }
                grid(rows, cols, cover, inner)
                val oldRows = IntArray(4) { 3 }
                val oldCols = IntArray(4) { 3 }
                oldRule(oldRows, oldCols, cover, inner)
                assertArrayEquals(oldRows, rows)
                assertArrayEquals(oldCols, cols)
            }
        }
    }

    @Test fun shortArraysAreSkipped() {
        val rows = intArrayOf(3, 3)
        val cols = intArrayOf(3, 3)
        grid(rows, cols, cover = intArrayOf(4, 4), inner = intArrayOf(5, 5))
        assertArrayEquals(intArrayOf(4, 4), rows)
        assertArrayEquals(intArrayOf(4, 4), cols)
    }

    /** DeviceProfileOverrides.applyUi before 31 Dec 2026. */
    private fun oldRule(rows: IntArray, cols: IntArray, cover: IntArray, inner: IntArray) {
        val defaultRows = rows[0]
        val defaultCols = cols[0]
        rows[0] = cover[0]
        cols[0] = cover[1]
        for (index in intArrayOf(1, 2, 3)) {
            val screen = if (index == 1) cover else inner
            if (screen[0] != defaultRows) rows[index] = screen[0]
            if (screen[1] != defaultCols) cols[index] = screen[1]
        }
    }
}
