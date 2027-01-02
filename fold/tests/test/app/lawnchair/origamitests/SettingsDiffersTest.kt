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

    private class Case(val why: String, val stored: Map<String, Any?>, val keys: List<String>, val differs: Set<String>)

    @Test fun whatEachScreenReadsDecides() {
        val dark = listOf("dark_status_bar")
        val cases = listOf(
            // a toggle turned on and off again
            Case("cover on, inner unset (default off)", mapOf("dark_status_bar" to true), dark, setOf("dark_status_bar")),
            Case("build 282: cover turned off again stores off, inner reads its default off", mapOf("dark_status_bar" to false), dark, emptySet()),
            Case("the same from the inner screen's side", mapOf("dark_status_bar__inner" to false), dark, emptySet()),
            Case("inner set to a default of true", mapOf("show_labels__inner" to true), listOf("show_labels"), emptySet()),
            Case("both stored and equal", mapOf("dark_status_bar" to true, "dark_status_bar__inner" to true), dark, emptySet()),
            Case("inner set to the default while the cover isn't", mapOf("dark_status_bar" to true, "dark_status_bar__inner" to false), dark, setOf("dark_status_bar")),
            // sliders compare within 0.0001
            Case("float noise", mapOf("icon_size" to 0.9f, "icon_size__inner" to 0.90000004f), listOf("icon_size"), emptySet()),
            Case("slid away and back to 100%, inner unset", mapOf("icon_size" to 1.0000001f), listOf("icon_size"), emptySet()),
            Case("a real slider difference", mapOf("icon_size" to 0.9f, "icon_size__inner" to 1f), listOf("icon_size"), setOf("icon_size")),
            // choices compare their stored form
            Case("a choice set to its default", mapOf("hotseat_mode__inner" to "lawnchair"), listOf("hotseat_mode"), emptySet()),
            Case("a different choice", mapOf("hotseat_mode__inner" to "google"), listOf("hotseat_mode"), setOf("hotseat_mode")),
            Case("the grid's own value (stored -1) set back", mapOf("grid_cols" to -1), listOf("grid_cols"), emptySet()),
            // a default that can't be told keeps the old rule
            Case("set on one screen only, default unknown", mapOf("unknown__inner" to 3), listOf("unknown"), setOf("unknown")),
            Case("unknown default, equal on both", mapOf("unknown" to 3, "unknown__inner" to 3), listOf("unknown"), emptySet()),
            Case("unset on both screens", emptyMap(), listOf("unknown", "dark_status_bar"), emptySet()),
            Case("a shared key never counts", mapOf("shared" to 1, "shared__inner" to 2), listOf("shared"), emptySet()),
            // the count follows each change
            Case("two differ", mapOf("dark_status_bar" to true, "icon_size__inner" to 0.8f), listOf("dark_status_bar", "icon_size"), setOf("dark_status_bar", "icon_size")),
            Case("one set back", mapOf("dark_status_bar" to false, "icon_size__inner" to 0.8f), listOf("dark_status_bar", "icon_size"), setOf("icon_size")),
            Case("both set back", mapOf("dark_status_bar" to false, "icon_size__inner" to 1f), listOf("dark_status_bar", "icon_size"), emptySet()),
        )
        for (c in cases) assertEquals(c.why, c.differs, differing(c.stored, *c.keys.toTypedArray()))
        // An int stored as a float by an older build is the same number
        assertTrue(ScreenEditState.sameValue(5, 5f))
        assertFalse(ScreenEditState.sameValue(5, 6))
    }

    @Test fun anyStoreCounts() {
        // Stores without defaults (launcher prefs, Folder style, DataStore): any of them counts
        val main = mapOf<String, Any?>(
            "dock_width" to 100, "dock_width__inner" to 90,
            "labels" to true, "labels__inner" to true,
            "shared" to 1, "shared__inner" to 2,
        )
        val stores = listOf(main)
        assertTrue(ScreenEditState.anyDiffers(listOf("labels", "dock_width"), stores, perScreen))
        assertFalse(ScreenEditState.anyDiffers(listOf("labels"), stores, perScreen))
        // A shared key never counts, whatever is stored under its inner name
        assertFalse(ScreenEditState.anyDiffers(listOf("shared"), stores, perScreen))
        // Unset on both screens: the default on both
        assertFalse(ScreenEditState.anyDiffers(listOf("missing"), stores, perScreen))
        // Set on one screen only: differs
        assertTrue(ScreenEditState.anyDiffers(listOf("x"), listOf(mapOf("x__inner" to 3)), perScreen))
        assertTrue(ScreenEditState.anyDiffers(listOf("folder_cols"), listOf(main, mapOf("folder_cols" to 4)), perScreen))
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

    @Test fun folderStyleComparesTheLook() {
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
        // One UI on the cover (its solid plate unset: on for One UI), the inner screen a custom
        // style from One UI with the solid plate set on: the same
        val oneUi = mapOf<String, Any?>(
            "preset" to FoldFolderStyle.PRESET_ONE_UI,
            "preset__inner" to FoldFolderStyle.PRESET_CUSTOM,
            "base_preset__inner" to FoldFolderStyle.PRESET_ONE_UI,
            "solid_plate__inner" to true,
        )
        assertTrue(FoldFolderStyle.KEY_SOLID_PLATE !in folderDiffering(oneUi))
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
