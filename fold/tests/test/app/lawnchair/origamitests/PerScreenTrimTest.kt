package app.lawnchair.origamitests

import app.lawnchair.preferences.scope.GlancePlateSplit
import app.lawnchair.preferences.scope.PerScreenTrim
import app.lawnchair.preferences.scope.PerScreenTrim.Reason
import app.lawnchair.preferences.scope.SettingScopes
import app.lawnchair.preferences.scope.SettingScopes.Scope
import app.lawnchair.preferences.scope.SettingsBackupCodec
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Per-screen trim (docs/PER_SCREEN_SETTINGS.md, "Per-screen trim"): only size and shape stay split,
 * look and behaviour are one value. The one-time migration keeps every value (the one not kept is
 * in the Undo line, and the backup holds both), picks by the agreed rules, and Undo puts the other
 * screen's value in place.
 */
class PerScreenTrimTest {

    private val inner = SettingScopes.INNER_SUFFIX
    private val L = SettingsBackupCodec.STORE_LAUNCHER
    private val F = SettingsBackupCodec.STORE_FOLDER_STYLE
    private val D = SettingsBackupCodec.STORE_DATASTORE

    @After fun gateOff() {
        SettingScopes.trimPending = false
        SettingScopes.plateSplitPending = false
    }

    /** What stays split (Alex, 31 Dec 12:32: sizes and grids, the whole Dock page, the show-labels switches). */
    private val kept = setOf(
        "home_icon_size_factor", "home_icon_label_size_factor", "workspace_padding_horizontal",
        "workspace_padding_vertical", "pref_show_hotseat", "fold_dock_width_factor",
        "fold_dock_search_width_factor", "hotseat_bottom_factor", "pref_hotseatBGHRinsetLeft",
        "pref_hotseatBGHRinsetRight", "folder_columns", "pref_folderRows",
        "home_icon_label_folder_size_factor", "panel_width", "title_scale", "title_size_sp", "icon_scale",
        "icon_spacing_h_dp", "icon_spacing_v_dp", "drawer_cell_height_factor", "drawer_icon_size_factor",
        "drawer_icon_label_size_factor", "drawer_left_right_factor", "drawer_padding_top",
        "pref_overrideWindowCornerRadius", "pref_windowCornerRadius", "default_home_page",
        "show_icon_labels_on_home_screen", "enable_label_dock", "hotseat_mode", "dock_search_above_dock",
        "pref_hotseatBG", "hotseat_bg_color", "pref_hotseatBGTransparency", "hotseat_bg_corner_radius",
        "pref_hotseatBGVRinsetTop", "pref_hotseatBGVRinsetBottom", "show_icon_labels_on_home_screen_folder",
        "show_icon_labels_in_drawer",
        // Glance backdrop (Alex, 31 Dec 2026, after the trim: on for the inner screen, off for the cover)
        "pref_foldGlanceBoldPlate", "pref_foldGlanceBoldPlateFrosted",
        // Glance height (Alex, 1 Jan 2027: each screen its own; GlanceHeightSplit)
        "glance_height_rows",
    )

    /**
     * A snapshot shaped like Alex's settings (build 372, Same settings on both screens off since
     * 29 Dec): split sizes and dock, and moved rows that are equal, changed on one screen since the
     * last backup, default on the inner screen only, or different on both.
     */
    private val launcher: Map<String, Any?> = linkedMapOf(
        "pref_foldPerScreenSettings" to true,
        "fold_settings_bplus_migrated" to 1,
        "fold_settings_redesign_migrated" to 3,
        "pref_hotseatColumns" to 5,
        "pref_hotseatColumnsUnfolded" to 10,
        // Split, untouched
        "home_icon_size_factor" to 1.1f,
        "home_icon_size_factor$inner" to 0.9f,
        "pref_hotseatBG" to true,
        "pref_hotseatBG$inner" to false,
        "pref_hotseatBGTransparency" to 40,
        "pref_hotseatBGTransparency$inner" to 70,
        // Moved: equal on both screens
        "show_notification_count" to true,
        "show_notification_count$inner" to true,
        // Moved: notification dot colour, only the inner screen's changed since the last backup
        "notification_dot_color" to 0,
        "notification_dot_color$inner" to -16776961,
        // Moved: Glass maximum opacity (29 Dec: differed), different on both, neither changed since the backup
        "pref_glassMaxOpacity" to 0.6f,
        "pref_glassMaxOpacity$inner" to 0.85f,
        // Moved: label colour, only the cover's changed since the last backup
        "workspace_text_color" to "white",
        "workspace_text_color$inner" to "system",
        // Moved: set on the cover only (the inner screen reads its default)
        "pref_infiniteScrolling" to true,
        // Moved: different on both, both changed since the backup
        "pref_recentActionOrder" to "0,1,2,3,4",
        "pref_recentActionOrder$inner" to "4,3,2,1,0",
        // Moved: tilt row, two keys, one screen's for both
        "pref_panToMoveEnabled" to true,
        "pref_panToMoveEnabled$inner" to false,
        "pref_panToMoveSensitivity" to 0.5f,
        "pref_panToMoveSensitivity$inner" to 0.8f,
        // Moved: an inner copy of a value the cover never set
        "pref_wallpaperScrolling$inner" to false,
    )

    private val folder: Map<String, Any?> = linkedMapOf(
        "preset" to "custom",
        "preset$inner" to "one_ui",
        "base_preset" to "one_ui",
        "base_preset$inner" to "one_ui",
        "panel_width" to 0.8f,
        "panel_width$inner" to 0.6f,
        "plate_blur" to false,
        "plate_blur$inner" to false,
    )

    private val ds: Map<String, Any?> = linkedMapOf(
        "folder_columns" to 3,
        "folder_columns$inner" to 4,
        "folder_color" to 1,
        "folder_color$inner" to 2,
        "smartspace_show_date" to true,
        "smartspace_show_date$inner" to false,
        "hotseat_mode" to "origami",
        "hotseat_mode$inner" to "off",
    )

    private val stores = mapOf(L to launcher, F to folder, D to ds)

    /** The newest earlier backup ("before Glance wide layouts follow Width"). */
    private val backup: Map<String, Map<String, Any?>> = mapOf(
        L to launcher + mapOf(
            "notification_dot_color$inner" to 0, // inner changed since
            "workspace_text_color" to "system", // cover changed since
            "pref_recentActionOrder" to "1,2,3", "pref_recentActionOrder$inner" to "3,2,1",
        ),
        F to folder,
        D to ds,
    )

    private val defaults: (String, String) -> Any? = { _, key ->
        when (key) {
            "pref_infiniteScrolling" -> false
            "pref_wallpaperScrolling" -> true
            "smartspace_show_date" -> true
            "workspace_text_color" -> "system"
            else -> null
        }
    }

    private fun plan(separate: Boolean = true, b: Map<String, Map<String, Any?>>? = backup) =
        PerScreenTrim.plan(separate, stores, b, defaults)

    private fun after(plan: PerScreenTrim.Plan): Map<String, Map<String, Any?>> =
        stores.mapValues { (s, v) -> PerScreenTrim.applied(v, plan.edits[s]) }

    private fun choice(plan: PerScreenTrim.Plan, key: String) = plan.choices.single { it.key == key }

    @Test fun keyLists() {
        assertEquals("rows that stay split", emptySet<String>(), kept - SettingScopes.PER_SCREEN)
        assertEquals("a moved key still per screen", emptySet<String>(), PerScreenTrim.MOVED intersect SettingScopes.PER_SCREEN)
        assertTrue(SettingScopes.SHARED.containsAll(PerScreenTrim.MOVED))
        assertTrue(PerScreenTrim.MOVED.none { it in kept })
        for (g in PerScreenTrim.GROUPS) assertTrue(g.toString(), PerScreenTrim.MOVED.containsAll(g))
        assertEquals(89, PerScreenTrim.MOVED_MAIN.size)
        assertEquals(18, PerScreenTrim.MOVED_GLASS.size)
        assertEquals(107, PerScreenTrim.MOVED.size)
        // 42 per-screen keys left: exactly the rows that stay split (39 + the Glance backdrop's 2 + its height)
        assertEquals(42, SettingScopes.PER_SCREEN.size)
        assertEquals(kept, SettingScopes.PER_SCREEN)
    }

    @Test fun movedKeysReadPerScreenUntilTheMigrationRan() {
        SettingScopes.trimPending = true
        assertEquals(Scope.PER_SCREEN, SettingScopes.scopeOf("show_notification_count"))
        assertEquals(Scope.PER_SCREEN, SettingScopes.scopeOf("home_icon_size_factor"))
        SettingScopes.trimPending = false
        assertEquals(Scope.SHARED, SettingScopes.scopeOf("show_notification_count"))
        assertEquals(Scope.SHARED, SettingScopes.scopeOf("workspace_text_color"))
        assertEquals(Scope.PER_SCREEN, SettingScopes.scopeOf("home_icon_size_factor"))
        assertEquals(Scope.PER_SCREEN, SettingScopes.scopeOf("hotseat_mode"))
        assertEquals(Scope.PER_SCREEN, SettingScopes.scopeOf("show_icon_labels_in_drawer"))
        assertEquals(Scope.SHARED, SettingScopes.scopeOf(PerScreenTrim.KEY_UNDO))
        assertEquals(Scope.SHARED, SettingScopes.scopeOf(PerScreenTrim.KEY_DONE))
    }

    @Test fun theRules() {
        val p = plan()
        // Only the inner screen's changed since the backup
        assertEquals(Reason.ONLY_INNER_CHANGED, choice(p, "notification_dot_color").reason)
        assertTrue(choice(p, "notification_dot_color").keptInner)
        // Glass: the inner screen's (neither changed, neither default)
        assertEquals(Reason.INNER, choice(p, "pref_glassMaxOpacity").reason)
        assertEquals(0.85f, after(p)[L]!!["pref_glassMaxOpacity"])
        // Only the cover's changed since the backup
        assertEquals(Reason.ONLY_COVER_CHANGED, choice(p, "workspace_text_color").reason)
        assertFalse(choice(p, "workspace_text_color").keptInner)
        // Inner default, cover not
        assertEquals(Reason.INNER_DEFAULT, choice(p, "pref_infiniteScrolling").reason)
        assertFalse(choice(p, "pref_infiniteScrolling").keptInner)
        // Both changed: the inner screen's
        assertEquals(Reason.INNER, choice(p, "pref_recentActionOrder").reason)
        assertTrue(choice(p, "pref_recentActionOrder").keptInner)
        // Equal: no choice, the inner copy dropped
        assertTrue(p.choices.none { it.key == "show_notification_count" || it.key == "plate_blur" })
        val a = after(p)
        assertEquals(true, a[L]!!["show_notification_count"])
        assertFalse(a[L]!!.containsKey("show_notification_count$inner"))
        assertFalse(a[F]!!.containsKey("plate_blur$inner"))
        // Cover never set, inner false (default true): inner kept as the one value
        assertTrue(choice(p, "pref_wallpaperScrolling").keptInner)
        assertEquals(false, a[L]!!["pref_wallpaperScrolling"])
        assertEquals("4,3,2,1,0", a[L]!!["pref_recentActionOrder"])
        assertEquals("white", a[L]!!["workspace_text_color"])
        assertEquals(true, a[L]!!["pref_infiniteScrolling"])
    }

    @Test fun aRowTakesOneScreenForAllItsKeys() {
        val p = plan()
        val tilt = p.choices.filter { it.key.startsWith("pref_panToMove") }
        assertEquals(2, tilt.size)
        assertEquals(1, tilt.map { it.keptInner }.distinct().size)
        val style = p.choices.filter { it.key == "preset" || it.key == "base_preset" || it.key == "title_weight" }
        assertEquals(listOf("preset"), style.map { it.key }) // base_preset was equal
        val a = after(p)
        assertEquals("one_ui", a[F]!!["preset"])
        assertEquals("one_ui", a[F]!!["base_preset"])
    }

    @Test fun splitRowsAndOtherStateAreUntouched() {
        val a = after(plan())
        for ((s, values) in stores) {
            for ((k, v) in values) {
                val base = k.removeSuffix(inner)
                if (base in PerScreenTrim.MOVED) continue
                assertEquals("$s $k", v, a[s]!![k])
            }
            // No moved key keeps an inner copy, and nothing new appears but moved base keys
            assertTrue(a[s]!!.keys.none { it.endsWith(inner) && it.removeSuffix(inner) in PerScreenTrim.MOVED })
            assertTrue((a[s]!!.keys - values.keys).all { it in PerScreenTrim.MOVED })
        }
        assertEquals(0.9f, a[L]!!["home_icon_size_factor$inner"])
        assertEquals("off", a[D]!!["hotseat_mode$inner"])
        assertEquals(4, a[D]!!["folder_columns$inner"])
        assertEquals(0.6f, a[F]!!["panel_width$inner"])
    }

    @Test fun noValueIsLost() {
        val p = plan()
        val a = after(p)
        val undo = PerScreenTrim.undoEdits(PerScreenTrim.undoLine(p, 1L))
        for ((s, values) in stores) {
            for (base in values.keys.map { it.removeSuffix(inner) }.filter { it in PerScreenTrim.MOVED }.toSet()) {
                val cover = values[base]
                val innerValue = values[base + inner]
                val now = a[s]!![base]
                val c = p.choices.singleOrNull { it.store == s && it.key == base }
                if (c == null) {
                    // Equal (or the inner copy was the cover's value)
                    assertTrue("$s $base", PerScreenTrim.same(now, cover) || PerScreenTrim.same(now, innerValue))
                    continue
                }
                // One value is the one in use, the other is in the Undo line
                assertTrue(PerScreenTrim.same(now, c.kept))
                val other = c.other
                val u = undo[s]!!
                if (other != null) assertEquals("$s $base", other, u.put[base]) else assertTrue("$s $base", base in u.remove)
                assertEquals(setOf(cover, innerValue), setOf(c.kept, c.other))
            }
        }
    }

    @Test fun undoPutsTheOtherScreensValueInPlace() {
        val p = plan()
        val line = PerScreenTrim.undoLine(p, 1L)!!
        assertEquals(p.rows, PerScreenTrim.undoRows(line))
        assertTrue(p.rows in 1 until p.choices.size + 1)
        val undone = after(p).mapValues { (s, v) -> PerScreenTrim.applied(v, PerScreenTrim.undoEdits(line)[s]) }
        for (c in p.choices) {
            assertEquals("${c.store} ${c.key}", c.other, undone[c.store]!![c.key])
        }
        // Nothing but the chosen keys changes
        val chosen = p.choices.map { it.store to it.key }.toSet()
        for ((s, v) in after(p)) for ((k, value) in v) if ((s to k) !in chosen) assertEquals("$s $k", value, undone[s]!![k])
        assertEquals("white", after(p)[L]!!["workspace_text_color"])
        assertEquals("system", undone[L]!!["workspace_text_color"])
        assertFalse(undone[L]!!.containsKey("pref_infiniteScrolling")) // the inner screen read the default
    }

    @Test fun noBackupFallsBackToDefaultThenInner() {
        val p = plan(b = null)
        // Label colour: the inner screen's is the default ("system"), so the cover's
        assertEquals(Reason.INNER_DEFAULT, choice(p, "workspace_text_color").reason)
        assertEquals(Reason.INNER_DEFAULT, choice(p, "pref_infiniteScrolling").reason)
        assertEquals(Reason.INNER, choice(p, "notification_dot_color").reason)
        assertEquals(Reason.INNER, choice(p, "pref_recentActionOrder").reason)
    }

    @Test fun sameSettingsOnKeepsTheOneValue() {
        val p = plan(separate = false)
        assertTrue(p.choices.isEmpty())
        assertNull(PerScreenTrim.undoLine(p, 1L))
        val a = after(p)
        for ((s, values) in stores) for ((k, v) in values) {
            if (k.endsWith(inner) && k.removeSuffix(inner) in PerScreenTrim.MOVED) {
                assertFalse("$s $k", a[s]!!.containsKey(k))
            } else {
                assertEquals("$s $k", v, a[s]!![k])
            }
        }
    }

    @Test fun planningAgainFromTheSameBackupWritesTheSame() {
        val first = plan()
        val second = plan()
        assertEquals(first.edits, second.edits)
        // Applying the edits twice (a resumed run) is the same as once
        val once = after(first)
        val twice = once.mapValues { (s, v) -> PerScreenTrim.applied(v, first.edits[s]) }
        assertEquals(once, twice)
    }

    @Test fun badUndoLines() {
        assertTrue(PerScreenTrim.undoEdits(null).isEmpty())
        assertTrue(PerScreenTrim.undoEdits("not json").isEmpty())
        assertEquals(0, PerScreenTrim.undoRows("not json"))
        assertEquals(0, PerScreenTrim.undoRows(null))
        // A key that isn't moved is never written by Undo
        val line = SettingsBackupCodec.encode(mapOf(L to mapOf("home_icon_size_factor" to 2f, "show_top_shadow" to false)), 1L, "per-screen trim undo, 1 rows")
        assertEquals(mapOf("show_top_shadow" to false), PerScreenTrim.undoEdits(line)[L]!!.put)
    }

    @Test fun theTrimBackupIsKnownByItsNote() {
        assertTrue(PerScreenTrim.isTrimBackup(PerScreenTrim.BACKUP_NOTE))
        assertFalse(PerScreenTrim.isTrimBackup("before settings redesign"))
    }

    // ---- Glance backdrop per screen (GlancePlateSplit, 31 Dec 2026) ----

    private val plate = "pref_foldGlanceBoldPlate"
    private val frosted = "pref_foldGlanceBoldPlateFrosted"

    @Test fun glanceBackdropIsSplitNotShared() {
        assertEquals(GlancePlateSplit.KEYS, setOf(plate, frosted))
        for (key in GlancePlateSplit.KEYS) {
            assertTrue(key, key in SettingScopes.PER_SCREEN)
            assertFalse(key, key in SettingScopes.SHARED)
            assertFalse(key, key in PerScreenTrim.MOVED)
            assertEquals(key, Scope.PER_SCREEN, SettingScopes.scopeOf(key))
        }
        assertEquals(Scope.SHARED, SettingScopes.scopeOf(GlancePlateSplit.KEY_DONE))
    }

    @Test fun glanceBackdropReadsSharedUntilSeeded() {
        SettingScopes.plateSplitPending = true
        assertEquals(Scope.SHARED, SettingScopes.scopeOf(plate))
        assertEquals(Scope.SHARED, SettingScopes.scopeOf(frosted))
        // nothing else is gated by it
        assertEquals(Scope.PER_SCREEN, SettingScopes.scopeOf("home_icon_size_factor"))
        SettingScopes.plateSplitPending = false
        assertEquals(Scope.PER_SCREEN, SettingScopes.scopeOf(plate))
    }

    @Test fun glanceBackdropSeedsBothScreensFromTheSharedValue() {
        // Plate on, frosted on (one value until now): the inner screen gets the same, nothing flips
        val values = mapOf<String, Any?>(plate to true, frosted to true, "home_icon_size_factor" to 1.1f)
        val edit = GlancePlateSplit.plan(values)
        assertEquals(mapOf(plate + inner to true, frosted + inner to true), edit.put)
        assertTrue(edit.remove.isEmpty())
        val after = PerScreenTrim.applied(values, edit)
        assertEquals(true, after[plate])
        assertEquals(true, after[frosted])
        assertEquals(1.1f, after["home_icon_size_factor"])
        // Running it again changes nothing
        assertTrue(GlancePlateSplit.plan(after).isEmpty)
    }

    @Test fun glanceBackdropUnsetStaysDefaultOnBothScreens() {
        // Never set: both screens read the default; a stale inner copy is removed
        val edit = GlancePlateSplit.plan(mapOf(frosted + inner to true, plate to false))
        assertEquals(mapOf<String, Any>(plate + inner to false), edit.put)
        assertEquals(setOf(frosted + inner), edit.remove)
        assertTrue(GlancePlateSplit.plan(emptyMap()).isEmpty)
    }

    @Test fun glanceBackdropBackupNote() {
        assertTrue(GlancePlateSplit.isSplitBackup(GlancePlateSplit.BACKUP_NOTE))
        assertFalse(GlancePlateSplit.isSplitBackup(PerScreenTrim.BACKUP_NOTE))
        assertFalse(PerScreenTrim.isTrimBackup(GlancePlateSplit.BACKUP_NOTE))
    }
}
