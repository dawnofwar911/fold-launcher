package app.lawnchair.origamitests

import app.lawnchair.folderstyle.FoldFolderStyle
import app.lawnchair.folderstyle.FoldFolderStyleValues
import app.lawnchair.preferences.ScreenEditState
import app.lawnchair.preferences.ScreenEditState.Store
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Settings' "differs" dots (rows, the entries that lead to them, the Cover | Inner pill and the
 * "N settings differ" caption): a setting differs only when what the two screens read is
 * different, not when the inner screen keeps a key of its own. Build 282: Dark status bar turned
 * on and off again on the cover kept its dot, because the cover now stored "off" while the inner
 * screen had nothing stored (its default, also off).
 */
class SettingsDiffersTest {

    private val perScreen = { key: String -> key != "shared" }
    private val defaults = mapOf<String, Any?>(
        "dark_status_bar" to false,
        "show_labels" to true,
        "icon_size" to 1f,
        "grid_cols" to -1,
        "hotseat_mode" to "lawnchair",
    )

    private fun differing(values: Map<String, Any?>, vararg keys: String): Set<String> =
        ScreenEditState.differing(keys.toList(), listOf(Store(values) { defaults[it] }), perScreen)

    @Test fun aToggleTurnedOnAndOffAgainNoLongerDiffers() {
        // Cover on, inner unset (default off): differs
        assertEquals(setOf("dark_status_bar"), differing(mapOf("dark_status_bar" to true), "dark_status_bar"))
        // Cover turned off again: it stores "off", the inner screen reads its default "off"
        assertTrue(differing(mapOf("dark_status_bar" to false), "dark_status_bar").isEmpty())
        // The same from the inner screen's side
        assertTrue(differing(mapOf("dark_status_bar__inner" to false), "dark_status_bar").isEmpty())
        assertTrue(differing(mapOf("show_labels__inner" to true), "show_labels").isEmpty())
        // Both stored and equal
        assertTrue(differing(mapOf("dark_status_bar" to true, "dark_status_bar__inner" to true), "dark_status_bar").isEmpty())
        // Inner set to the default while the cover isn't: still differs
        assertEquals(
            setOf("dark_status_bar"),
            differing(mapOf("dark_status_bar" to true, "dark_status_bar__inner" to false), "dark_status_bar"),
        )
    }

    @Test fun slidersCompareWithinAFloatTolerance() {
        assertTrue(differing(mapOf("icon_size" to 0.9f, "icon_size__inner" to 0.90000004f), "icon_size").isEmpty())
        // Slid away and back to 100%, the inner screen unset
        assertTrue(differing(mapOf("icon_size" to 1.0000001f), "icon_size").isEmpty())
        assertEquals(setOf("icon_size"), differing(mapOf("icon_size" to 0.9f, "icon_size__inner" to 1f), "icon_size"))
        // An int stored as a float by an older build is the same number
        assertTrue(ScreenEditState.sameValue(5, 5f))
        assertFalse(ScreenEditState.sameValue(5, 6))
    }

    @Test fun choicesCompareTheirStoredForm() {
        assertTrue(differing(mapOf("hotseat_mode__inner" to "lawnchair"), "hotseat_mode").isEmpty())
        assertEquals(setOf("hotseat_mode"), differing(mapOf("hotseat_mode__inner" to "google"), "hotseat_mode"))
        // The grid's own value (stored -1) set back
        assertTrue(differing(mapOf("grid_cols" to -1), "grid_cols").isEmpty())
    }

    @Test fun aDefaultThatCantBeToldKeepsTheOldRule() {
        // Set on one screen only, default unknown: differs (it may not be the default)
        assertEquals(setOf("unknown"), differing(mapOf("unknown__inner" to 3), "unknown"))
        assertTrue(differing(mapOf("unknown" to 3, "unknown__inner" to 3), "unknown").isEmpty())
        // Unset on both screens: the default on both
        assertTrue(differing(emptyMap(), "unknown", "dark_status_bar").isEmpty())
        // A shared key never counts
        assertTrue(differing(mapOf("shared" to 1, "shared__inner" to 2), "shared").isEmpty())
    }

    @Test fun theCountFollowsEachChange() {
        val values = mutableMapOf<String, Any?>("dark_status_bar" to true, "icon_size__inner" to 0.8f)
        assertEquals(2, differing(values, "dark_status_bar", "icon_size").size)
        values["dark_status_bar"] = false
        assertEquals(setOf("icon_size"), differing(values, "dark_status_bar", "icon_size"))
        values["icon_size__inner"] = 1f
        assertTrue(differing(values, "dark_status_bar", "icon_size").isEmpty())
    }

    // FoldFolderStyle's keys by their constants (its ALL_KEYS would start the object, which needs Android)
    private val folderKeys = listOf(
        FoldFolderStyle.KEY_PRESET, FoldFolderStyle.KEY_PLATE_COLOR, FoldFolderStyle.KEY_PREVIEW_GRID,
        FoldFolderStyle.KEY_MINI_ICON_SCALE, FoldFolderStyle.KEY_MINI_ICON_SPACING, FoldFolderStyle.KEY_PLATE_BLUR,
        FoldFolderStyle.KEY_SHOW_LABEL, FoldFolderStyle.KEY_PANEL_COLOR, FoldFolderStyle.KEY_PANEL_RADIUS_DP,
        FoldFolderStyle.KEY_PANEL_BLUR, FoldFolderStyle.KEY_TITLE_POSITION, FoldFolderStyle.KEY_TITLE_SCALE,
        FoldFolderStyle.KEY_ICON_SCALE, FoldFolderStyle.KEY_ADD_BUTTON, FoldFolderStyle.KEY_COLOR_BUTTON,
        FoldFolderStyle.KEY_OPEN_POSITION, FoldFolderStyle.KEY_PANEL_WIDTH, FoldFolderStyle.KEY_ICON_SPACING_H,
        FoldFolderStyle.KEY_ICON_SPACING_V, FoldFolderStyle.KEY_FIT_CONTENTS, FoldFolderStyle.KEY_BASE_PRESET,
        FoldFolderStyle.KEY_SOLID_PLATE, FoldFolderStyle.KEY_TITLE_SIZE_SP, FoldFolderStyle.KEY_TITLE_WEIGHT,
    )
    private val folderPerScreen = { key: String -> key != FoldFolderStyle.KEY_SHAPE_FOLLOWS_ICON }

    private fun folderDiffering(all: Map<String, Any?>) = FoldFolderStyleValues.differing(all, folderKeys, folderPerScreen)

    @Test fun folderStyleMadeCustomAndChangedBackDoesNotDiffer() {
        // The inner screen's title size changed and changed back: preset "Custom" there, same look
        val all = mapOf<String, Any?>(
            "title_scale__inner" to 1f,
            "preset__inner" to FoldFolderStyle.PRESET_CUSTOM,
            "base_preset__inner" to FoldFolderStyle.PRESET_LAWNCHAIR,
        )
        assertTrue(folderDiffering(all).isEmpty())
        // Still changed: the setting and the preset differ
        val changed = all + ("title_scale__inner" to 1.4f)
        assertEquals(setOf(FoldFolderStyle.KEY_TITLE_SCALE, FoldFolderStyle.KEY_PRESET), folderDiffering(changed))
    }

    @Test fun folderStyleComparesTheLooksDefaults() {
        // One UI on the cover (its solid plate unset: on for One UI), the inner screen a custom
        // style from One UI with the solid plate set on: the same
        val all = mapOf<String, Any?>(
            "preset" to FoldFolderStyle.PRESET_ONE_UI,
            "preset__inner" to FoldFolderStyle.PRESET_CUSTOM,
            "base_preset__inner" to FoldFolderStyle.PRESET_ONE_UI,
            "solid_plate__inner" to true,
        )
        assertTrue(FoldFolderStyle.KEY_SOLID_PLATE !in folderDiffering(all))
        // Lawnchair on the inner screen with the solid plate on: differs from Lawnchair's default
        val lawnchair = mapOf<String, Any?>("solid_plate__inner" to true)
        assertEquals(setOf(FoldFolderStyle.KEY_SOLID_PLATE), folderDiffering(lawnchair))
        // Two different named presets differ
        val presets = mapOf<String, Any?>("preset" to FoldFolderStyle.PRESET_PIXEL, "preset__inner" to FoldFolderStyle.PRESET_LAWNCHAIR)
        assertTrue(FoldFolderStyle.KEY_PRESET in folderDiffering(presets))
        // Values out of a getter's range read as its limit on both screens
        assertTrue(folderDiffering(mapOf("icon_scale" to 5f, "icon_scale__inner" to 1.2f)).isEmpty())
    }
}
