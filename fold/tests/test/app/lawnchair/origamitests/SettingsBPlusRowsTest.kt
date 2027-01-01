package app.lawnchair.origamitests

import app.lawnchair.preferences.ScreenOnly
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.preferences.ScreenScope.Screen
import app.lawnchair.preferences.scope.SettingScopes
import app.lawnchair.preferences.scope.SplitRowRule
import app.lawnchair.preferences.scope.SplitRowRule.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Origami settings B+ rows (docs/PER_SCREEN_SETTINGS.md, "Rows"): with "Same settings on both
 * screens" on every row is the plain control; off, a per-screen row is split ("Cover x · Inner y"
 * and the two-value dialog) unless its control can't be drawn for the other screen; screen-only
 * rows are hidden on the other screen whatever the switch says.
 */
class SettingsBPlusRowsTest {

    private val pairs = setOf("pref_hotseatColumns", "drawer_columns")
    private val folderStyle = setOf("panel_width", "preset")

    private fun mode(keys: List<String>, separate: Boolean = true, splittable: Boolean = true, screenOnly: Boolean = false, hasLabel: Boolean = true) =
        SplitRowRule.mode(
            separate = separate,
            splittable = splittable,
            screenOnly = screenOnly,
            rowKeys = keys,
            isPerScreen = SettingScopes::isPerScreen,
            isPair = { it in pairs },
            ownControl = { it in folderStyle },
            hasLabel = hasLabel,
        )

    @Test fun sameOnBothScreensIsAlwaysThePlainControl() {
        for (keys in listOf(listOf("home_icon_size_factor"), listOf("panel_width"), listOf("icon_shape"), listOf("pref_origamiDockEnabled"))) {
            assertEquals(keys.toString(), Mode.PLAIN, mode(keys, separate = false))
        }
    }

    @Test fun separatePerScreenRowsSplit() {
        assertEquals(Mode.DIALOG, mode(listOf("home_icon_size_factor")))
        assertEquals(Mode.DIALOG, mode(listOf("show_icon_labels_on_home_screen", "home_icon_label_size_factor")))
    }

    @Test fun sharedScreenOnlyAndPairRowsNeverSplit() {
        assertEquals(Mode.PLAIN, mode(listOf("icon_shape")))
        assertEquals(Mode.PLAIN, mode(listOf("pref_origamiDockEnabled")))
        assertEquals(Mode.PLAIN, mode(listOf("pref_hotseatColumns")))
        assertEquals(Mode.PLAIN, mode(listOf("home_icon_size_factor"), screenOnly = true))
        // A row that only opens another page
        assertEquals(Mode.PLAIN, mode(listOf("home_icon_size_factor"), splittable = false))
    }

    @Test fun rowsThatCantBeDrawnForTheOtherScreenKeepTheirControl() {
        // Mixed with a shared setting (a shared control drawn twice would be confusing)
        assertEquals(Mode.OWN_CONTROL, mode(listOf("pref_foldFineGrid", "workspace_padding_horizontal")))
        // Folder style reads its own file
        assertEquals(Mode.OWN_CONTROL, mode(listOf("panel_width")))
        // No label to show
        assertEquals(Mode.OWN_CONTROL, mode(listOf("home_icon_size_factor"), hasLabel = false))
    }

    @Test fun folderStyleAndColourRowsOpenTheTwoValueDialog() {
        // P20: with the production rule, Folder style and colour rows split like any other row
        fun prod(keys: List<String>) = SplitRowRule.mode(
            separate = true, splittable = true, screenOnly = false, rowKeys = keys,
            isPerScreen = SettingScopes::isPerScreen, isPair = { it in pairs },
            ownControl = SplitRowRule.DRAWN_FOR_EITHER_SCREEN, hasLabel = true,
        )
        assertEquals(Mode.DIALOG, prod(listOf("panel_width")))
        assertEquals(Mode.DIALOG, prod(listOf("hotseat_bg_color", "pref_hotseatBGTransparency")))
        assertEquals(Mode.DIALOG, prod(listOf("folder_columns")))
        // Per-screen trim: folder colours and notification dots are one value now
        assertEquals(Mode.PLAIN, prod(listOf("plate_color", "folder_preview_background_opacity")))
        assertEquals(Mode.PLAIN, prod(listOf("panel_color", "folder_background_opacity")))
        assertEquals(Mode.PLAIN, prod(listOf("notification_dot_color")))
        // Mixed with a shared setting still keeps its control
        assertEquals(Mode.OWN_CONTROL, prod(listOf("pref_foldFineGrid", "workspace_padding_horizontal")))
    }

    @Test fun splitKeysLeavePairsOut() {
        assertEquals(listOf("home_icon_size_factor"), SplitRowRule.splitKeys(listOf("pref_hotseatColumns", "home_icon_size_factor", "icon_shape"), SettingScopes::isPerScreen) { it in pairs })
    }

    @Test fun screenOnlyRowsAreShownOnBothScreensWhateverTheSwitch() {
        // 1 Jan 2027: seen and edited on either screen, with a grey hint on the other one
        for (separate in listOf(false, true)) {
            val cover = ScreenScope.UiState(enabled = separate, editing = Screen.COVER, physical = Screen.COVER)
            val inner = ScreenScope.UiState(enabled = separate, editing = Screen.INNER, physical = Screen.INNER)
            assertTrue(ScreenOnly.shown("pref_origamiDockEnabled", cover))
            assertTrue(ScreenOnly.shown("pref_origamiDockEnabled", inner))
            assertTrue(ScreenOnly.shown("fold_drawer_compact_cover", cover))
            assertTrue(ScreenOnly.shown("fold_drawer_compact_cover", inner))
            assertTrue(ScreenOnly.shown("home_icon_size_factor", cover))
            assertTrue(ScreenOnly.shown("home_icon_size_factor", inner))
            assertEquals(Screen.INNER, ScreenOnly.hintFor("pref_origamiDockEnabled", cover))
            assertEquals(null, ScreenOnly.hintFor("pref_origamiDockEnabled", inner))
            assertEquals(Screen.COVER, ScreenOnly.hintFor("fold_drawer_compact_cover", inner))
        }
    }
}
