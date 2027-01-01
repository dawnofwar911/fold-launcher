package app.lawnchair.origamitests

import app.lawnchair.preferences.ScreenEditState
import app.lawnchair.preferences.ScreenOnly
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.preferences.ScreenScope.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Settings used on one screen only (docs/PER_SCREEN_SETTINGS.md, "Settings for one screen only"):
 * one value, never a differs dot or a place in the per-screen sheet, shown and editable on both
 * screens with a grey hint on the other one (1 Jan 2027), and per-screen copies from earlier
 * builds folded into the one value.
 */
class ScreenOnlyTest {

    private val inner = ScreenScope.INNER_SUFFIX

    @Test fun innerAndCoverOnlyKeys() {
        assertEquals(Screen.INNER, ScreenOnly.screenOf("pref_foldUnfoldAnimation"))
        assertEquals(Screen.INNER, ScreenOnly.screenOf("pref_foldSlowUnfold"))
        assertEquals(Screen.INNER, ScreenOnly.screenOf("pref_debugRestCheckToast"))
        assertEquals(Screen.INNER, ScreenOnly.screenOf("fold_drawer_fold_aware"))
        assertEquals(Screen.COVER, ScreenOnly.screenOf("fold_drawer_compact_cover"))
        // The whole of Origami Dock, by prefix, today's keys and any added later
        for (key in listOf("pref_origamiDockEnabled", "pref_origamiDockTrigger", "pref_origamiDockShellSplit", "pref_origamiDockDebugStrip", "pref_origamiDockSomethingNew")) {
            assertEquals(key, Screen.INNER, ScreenOnly.screenOf(key))
        }
        // An inner copy names the same setting
        assertEquals(Screen.INNER, ScreenOnly.screenOf("fold_drawer_fold_aware$inner"))
    }

    @Test fun settingsUsedOnBothScreensAreNotScreenOnly() {
        for (key in listOf(
            "pref_foldAnimations", "pref_debugFrameStatsToast", "fold_paper_page_dots", "drawer_columns",
            "pref_hotseatColumnsUnfolded", "drawer_columns_unfolded", "home_icon_size_factor", "folder_animation_speed",
            "pref_allowRotation", "enable_taskbar_on_phone", "", "glance_placement",
        )) {
            assertNull(key, ScreenOnly.screenOf(key))
            assertFalse(key, ScreenOnly.isScreenOnly(key))
        }
        assertNull(ScreenOnly.screenOf(null))
    }

    @Test fun screenOnlySettingsNeverDiffer() {
        // Different stored values on the two screens: a per-screen setting differs, a screen-only one never does
        val values = mapOf<String, Any?>(
            "fold_drawer_fold_aware" to true, "fold_drawer_fold_aware$inner" to false,
            "pref_origamiDockEnabled" to true, "pref_origamiDockEnabled$inner" to false,
            "drawer_cell_height_factor" to 1f, "drawer_cell_height_factor$inner" to 0.8f,
        )
        val isPerScreen = { key: String -> !ScreenOnly.isScreenOnly(key) }
        val differing = ScreenEditState.differing(values.keys.filterNot { it.endsWith(inner) }, listOf(ScreenEditState.Store(values)), isPerScreen)
        assertEquals(setOf("drawer_cell_height_factor"), differing)
    }

    @Test fun shownAndEditableOnBothScreens() {
        // Alex (1 Jan 2027): a screen-only row is seen and changed on either screen, whether or
        // not the screens share their settings (it has one value, so the edit is the same)
        for (enabled in listOf(false, true)) {
            for (editing in Screen.values()) {
                assertTrue(ScreenOnly.applies(Screen.INNER, enabled = enabled, editing = editing))
                assertTrue(ScreenOnly.applies(Screen.COVER, enabled = enabled, editing = editing))
                assertTrue(ScreenOnly.applies(null, enabled = enabled, editing = editing))
            }
        }
        // From Settings' state: peeking at the cover from the inner screen
        assertTrue(ScreenOnly.applies(Screen.INNER, ScreenScope.UiState(enabled = true, editing = Screen.COVER, physical = Screen.INNER)))
    }

    @Test fun greyHintOnlyOnTheOtherScreen() {
        // "Inner screen" on the cover, "Cover screen" on the inner one; nothing on its own screen
        assertEquals(Screen.INNER, ScreenOnly.hintOn(Screen.INNER, Screen.COVER))
        assertNull(ScreenOnly.hintOn(Screen.INNER, Screen.INNER))
        assertEquals(Screen.COVER, ScreenOnly.hintOn(Screen.COVER, Screen.INNER))
        assertNull(ScreenOnly.hintOn(Screen.COVER, Screen.COVER))
        // A row for both screens never has one
        assertNull(ScreenOnly.hintOn(null, Screen.COVER))
        assertNull(ScreenOnly.hintOn(null, Screen.INNER))
        // By key, with Settings' state (the screen being edited decides, not the switch)
        val cover = ScreenScope.UiState(enabled = false, editing = Screen.COVER, physical = Screen.COVER)
        val inner = ScreenScope.UiState(enabled = true, editing = Screen.INNER, physical = Screen.INNER)
        assertEquals(Screen.INNER, ScreenOnly.hintFor("pref_origamiDockTrigger", cover))
        assertNull(ScreenOnly.hintFor("pref_origamiDockTrigger", inner))
        assertEquals(Screen.INNER, ScreenOnly.hintFor("pref_foldHomeDockStyle", cover))
        assertEquals(Screen.COVER, ScreenOnly.hintFor("fold_drawer_compact_cover", inner))
        assertNull(ScreenOnly.hintFor("fold_drawer_compact_cover", cover))
        assertNull(ScreenOnly.hintFor("home_icon_size_factor", cover))
        assertNull(ScreenOnly.hintFor("home_icon_size_factor", inner))
    }

    @Test fun shownByKey() {
        val coverEditing = ScreenScope.UiState(enabled = true, editing = Screen.COVER, physical = Screen.COVER)
        val innerEditing = ScreenScope.UiState(enabled = true, editing = Screen.INNER, physical = Screen.INNER)
        val off = ScreenScope.UiState(enabled = false, editing = Screen.COVER, physical = Screen.COVER)
        for (state in listOf(coverEditing, innerEditing, off)) {
            for (key in listOf("pref_origamiDockTrigger", "pref_origamiDockEnabled", "fold_drawer_compact_cover", "fold_drawer_fold_aware", "pref_foldHomeDockStyle", "home_icon_size_factor")) {
                assertTrue(key, ScreenOnly.shown(key, state))
            }
        }
        assertTrue(ScreenOnly.shownWhileEditing("home_icon_size_factor", Screen.INNER))
        assertTrue(ScreenOnly.shownWhileEditing("fold_drawer_fold_aware", Screen.COVER))
        assertTrue(ScreenOnly.shownWhileEditing("fold_drawer_compact_cover", Screen.INNER))
    }

    @Test fun editingFromTheOtherScreenWritesTheOneValue() {
        // One value: never split, so a change on the cover is the value the inner screen reads
        for (key in listOf("pref_origamiDockTrigger", "pref_foldHomeDockStyle", "pref_foldHomeDockTrayApps", "fold_drawer_fold_aware", "fold_drawer_compact_cover", "pref_foldUnfoldAnimation")) {
            assertTrue(key, ScreenOnly.isScreenOnly(key))
            assertFalse(key, ScreenScope.isPerScreen(key))
        }
    }

    @Test fun promoteFromTheInnerCopyOfAnInnerOnlySetting() {
        assertEquals("fold_drawer_fold_aware$inner", ScreenOnly.promoteFrom("fold_drawer_fold_aware", hasInnerCopy = true))
        assertNull(ScreenOnly.promoteFrom("fold_drawer_fold_aware", hasInnerCopy = false))
        assertNull(ScreenOnly.promoteFrom("fold_drawer_compact_cover", hasInnerCopy = true))
        assertNull(ScreenOnly.promoteFrom("drawer_columns", hasInnerCopy = true))
    }

    @Test fun migrationTakesTheValueFromTheScreenItAppliesTo() {
        val values = mapOf<String, Any?>(
            // inner-only: the inner screen's value wins
            "fold_drawer_fold_aware" to false, "fold_drawer_fold_aware$inner" to true,
            "pref_origamiDockTrigger" to "bottom", "pref_origamiDockTrigger$inner" to "left",
            // cover-only: the cover's own value stays
            "fold_drawer_compact_cover" to true, "fold_drawer_compact_cover$inner" to false,
            // now shared (Look applies to both screens): the cover's stays
            "folder_animation_speed" to "fast", "folder_animation_speed$inner" to "slow",
            // per-screen: untouched
            "drawer_columns" to 4, "drawer_columns$inner" to 6,
        )
        val plan = ScreenOnly.migration(values, enabled = true)
        assertEquals(mapOf<String, Any>("fold_drawer_fold_aware" to true, "pref_origamiDockTrigger" to "left"), plan.put)
        assertEquals(
            setOf("fold_drawer_fold_aware$inner", "pref_origamiDockTrigger$inner", "fold_drawer_compact_cover$inner", "folder_animation_speed$inner"),
            plan.remove,
        )
    }

    @Test fun migrationWithSeparateSettingsOffKeepsTheSharedValue() {
        // With the switch off both screens read the key itself; the inner copy was never read
        val values = mapOf<String, Any?>("fold_drawer_fold_aware" to false, "fold_drawer_fold_aware$inner" to true)
        val plan = ScreenOnly.migration(values, enabled = false)
        assertTrue(plan.put.isEmpty())
        assertEquals(setOf("fold_drawer_fold_aware$inner"), plan.remove)
    }

    @Test fun migrationOfAnInnerValueOnlyAndAgainIsNothing() {
        // Set on the inner screen only: it becomes the one value
        val plan = ScreenOnly.migration(mapOf("pref_foldUnfoldAnimation$inner" to "off"), enabled = true)
        assertEquals(mapOf<String, Any>("pref_foldUnfoldAnimation" to "off"), plan.put)
        // Done: no inner copies left, so nothing to do
        assertTrue(ScreenOnly.migration(mapOf("pref_foldUnfoldAnimation" to "off", "drawer_columns$inner" to 5), enabled = true).isEmpty)
    }

    @Test fun compactCoverRowsStayAsTheyWere() {
        // Fold-aware was off on the cover, so compact rows didn't apply: they're turned off
        assertEquals(
            mapOf<String, Any>("fold_drawer_compact_cover" to false, ScreenOnly.KEY_COMPACT_COVER_MIGRATED to true),
            ScreenOnly.compactCoverDecoupling(mapOf("fold_drawer_fold_aware" to false), foldAwareDefault = true),
        )
        // Not set: its default decides (an older install's default is off)
        assertEquals(
            mapOf<String, Any>("fold_drawer_compact_cover" to false, ScreenOnly.KEY_COMPACT_COVER_MIGRATED to true),
            ScreenOnly.compactCoverDecoupling(emptyMap(), foldAwareDefault = false),
        )
        // On: compact rows keep their own setting
        assertEquals(
            mapOf<String, Any>(ScreenOnly.KEY_COMPACT_COVER_MIGRATED to true),
            ScreenOnly.compactCoverDecoupling(mapOf("fold_drawer_fold_aware" to true, "fold_drawer_compact_cover" to true), foldAwareDefault = false),
        )
        // Once only
        assertTrue(
            ScreenOnly.compactCoverDecoupling(mapOf("fold_drawer_fold_aware" to false, ScreenOnly.KEY_COMPACT_COVER_MIGRATED to true), foldAwareDefault = true).isEmpty(),
        )
    }

    @Test fun theMarkerIsNeverScreenOnly() {
        assertFalse(ScreenOnly.isScreenOnly(ScreenOnly.KEY_COMPACT_COVER_MIGRATED))
    }
}
