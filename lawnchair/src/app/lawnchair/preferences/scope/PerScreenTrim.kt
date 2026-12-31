/*
 * Copyright (C) 2026 dawnofwar911
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.preferences.scope

import kotlin.math.abs

/**
 * Origami per-screen trim (docs/PER_SCREEN_SETTINGS.md, "Per-screen trim"; Alex, 31 Dec 2026):
 * only what the screen's size or shape needs stays split between the cover and the inner screen
 * (sizes, grids, paddings tied to width, the folder grid and panel, label sizes and show-labels
 * switches, the whole Dock page, the default page, the recents corner radius). Everything else
 * that was per screen ([MOVED]) is one shared value now. Pure Kotlin, unit tested
 * (PerScreenTrimTest).
 *
 * The keys are listed in [SettingScopes.SHARED]; until the one-time migration has picked one
 * value for each of them ([plan]) they still read per screen ([SettingScopes.trimPending]), so
 * nothing changes on screen before the backup is written and every value has been carried over.
 *
 * Which value is kept (separate screens; with Same settings on both screens on the inner copies
 * were never read, so the key's own value stays):
 * 1. equal on both screens: that value;
 * 2. only one screen's value changed since the newest earlier backup: that screen's;
 * 3. the inner screen's value is its default and the cover's isn't: the cover's;
 * 4. otherwise the inner screen's.
 * A row with more than one key (Folder style, colour and opacity, ...) takes one screen for all
 * of them ([GROUPS]). The value not kept is written to an Undo line ([KEY_UNDO]); Undo puts it
 * in place. Developer options › Restore settings (the backup) puts everything back, split again.
 */
object PerScreenTrim {

    /** Launcher SharedPreferences: [PENDING] until the migration ran, then [DONE] (or [REVERTED]). */
    const val KEY_DONE = "fold_settings_trim_migrated"

    /** The values the migration did not keep (one per row where the screens differed), for Undo. */
    const val KEY_UNDO = "fold_trim_undo"

    const val PENDING = 0
    const val DONE = 1

    /**
     * The backup is written and the values are being carried over. If the launcher stops here the
     * next start plans again from that backup (the same choices) and writes the same values.
     */
    const val IN_PROGRESS = 2

    /** Restore settings put back the backup from before the trim: the moved keys are split again. */
    const val REVERTED = -1

    /** The note of the backup written first (Restore settings finds it by this). */
    const val BACKUP_NOTE = "before per-screen trim"

    private const val INNER = SettingScopes.INNER_SUFFIX
    private const val ABSENT = "!absent"

    /** Moved from per-screen to shared, everything but Look › Glass and blur. */
    @JvmField
    val MOVED_MAIN: Set<String> = setOf(
        // Home
        "workspace_text_color", "pref_infiniteScrolling", "pref_panToMoveSensitivity", "pref_panToMoveEnabled",
        // Home › Grid
        "pref_foldDiyOverlapAnimation", "fold_paper_page_dots", "page_indicator_height_factor",
        // Search › Search bar (the bar's look and behaviour; its width and the dock's search bar mode stay on the Dock page, split)
        "dock_search_bar_provider", "dock_search_bar_force_website", "fold_dock_search_opens_drawer",
        "use_drawer_search_icon", "themed_hotseat_qsb", "pref_hotseatQsbCornerRadius",
        "pref_searchHotseatTranparency", "pref_searchStrokeWidth", "stroke_color",
        // Home › Folders (look and behaviour; columns × rows, panel width, title and icon size, spacing and label size stay split)
        "preset", "base_preset", "open_position", "plate_color", "folder_preview_background_opacity", "folder_color",
        "preview_grid", "show_label", "panel_color", "folder_background_opacity", "mini_icon_scale",
        "mini_icon_spacing", "plate_blur", "panel_radius_dp", "panel_blur", "solid_plate", "fit_to_contents",
        "title_position", "title_weight", "header_add_button", "header_color_button",
        // Home › Widgets
        "rounded_widgets", "widget_padding_factor",
        // Home › Notification dots
        "show_notification_count", "notification_dot_color", "notification_dot_text_color",
        // Home › Advanced and Pop-up menu
        "pref_wallpaperScrolling", "enable_wallpaper_depth_effect", "show_top_shadow", "show_status_bar",
        "dark_status_bar", "status_bar_clock", "always_use_default_home_page", "launcher_popup_order",
        "edit_home_screen_on_popup", "lock_home_screen_on_popup", "show_system_settings_entry_on_popup",
        // Apps (drawer look and behaviour; columns, row height, icon and label size, paddings and show labels stay split)
        "swipe_up_gesture_handler", "pref_drawerList", "pref_hideSingleAppFolders",
        "show_suggested_apps_at_drawer_top", "app_drawer_bg_color", "pref_drawerOpacity",
        "work_profile_tab_background_color", "work_profile_tab_container_background",
        "all_apps_search_bar_background", "all_apps_remember_position", "all_apps_show_scrollbar",
        "app_drawer_haptic_feedback",
        // Search
        "hide_app_drawer_search_bar", "auto_show_keyboard_in_drawer", "fold_pixel_search",
        // Glance & Feed (content, not size)
        "smartspace_max_count", "smartspace_show_date", "smartspace_calendar", "smartspace_show_time",
        "smartspace_time_format",
        // Gestures and the recents screen (its corner radius stays split)
        "double_tap_gesture_handler", "swipe_down_gesture_handler", "two_finger_swipe_up_gesture_handler",
        "two_finger_swipe_down_gesture_handler", "home_press_gesture_handler", "back_press_gesture_handler",
        "sleep_mode", "pref_motionEnabled", "pref_recentsActionScreenshot", "pref_recentsActionShare",
        "pref_recentsActionLens", "pref_lockedAsAction", "pref_clearAllAsAction", "pref_recentActionOrder",
        "pref_recentsTranslucentBackground", "pref_recentTranslucentBackgroundAlpha",
    )

    /** Moved from per-screen to shared: Look › Glass and blur (and the old wallpaper blur keys). */
    @JvmField
    val MOVED_GLASS: Set<String> = setOf(
        "pref_enableWallpaperBlur", "pref_glassBlurEnabled", "pref_glassBlurRadius",
        "pref_glassBlurStyle", "pref_glassMaxOpacity", "pref_glassSurfaceDock",
        "pref_glassSurfaceDrawer", "pref_glassSurfaceFolders", "pref_glassSurfacePopups",
        "pref_glassSurfaceSearch", "pref_glassSurfaceSheets", "pref_glassSurfaceWallpaper",
        "pref_glassSurfaceWidgets", "pref_glassTextureEnabled", "pref_glassTextureIntensity",
        "pref_glassTextureStyle", "pref_wallpaperBlur", "pref_wallpaperBlurFactor",
    )

    /** Every key that was per screen before the trim and is shared now. */
    @JvmField
    val MOVED: Set<String> = MOVED_MAIN + MOVED_GLASS

    /** Rows with more than one key: one screen's values for the whole row. */
    @JvmField
    val GROUPS: List<Set<String>> = listOf(
        setOf("preset", "base_preset", "title_weight"),
        setOf("plate_color", "folder_preview_background_opacity", "folder_color"),
        setOf("panel_color", "folder_background_opacity"),
        setOf("pref_panToMoveSensitivity", "pref_panToMoveEnabled"),
        setOf("dock_search_bar_provider", "dock_search_bar_force_website"),
        setOf("app_drawer_bg_color", "pref_drawerOpacity"),
        setOf("work_profile_tab_background_color", "work_profile_tab_container_background"),
        setOf("pref_recentsTranslucentBackground", "pref_recentTranslucentBackgroundAlpha"),
        setOf("pref_enableWallpaperBlur", "pref_wallpaperBlur", "pref_wallpaperBlurFactor"),
    )

    private fun groupOf(key: String): String = GROUPS.firstOrNull { key in it }?.first() ?: key

    enum class Reason(val text: String) {
        ONLY_COVER_CHANGED("only the cover's changed since the last backup"),
        ONLY_INNER_CHANGED("only the inner screen's changed since the last backup"),
        INNER_DEFAULT("the inner screen's is the default"),
        INNER("kept the inner screen's"),
    }

    /** What the migration changes in one store. */
    data class StoreEdit(val put: Map<String, Any>, val remove: Set<String>) {
        val isEmpty: Boolean get() = put.isEmpty() && remove.isEmpty()
    }

    /** One key where the screens read different values, and the one kept. */
    data class Choice(
        val store: String,
        val key: String,
        val cover: Any?,
        val inner: Any?,
        val keptInner: Boolean,
        val reason: Reason,
    ) {
        val kept: Any? get() = if (keptInner) inner else cover
        val other: Any? get() = if (keptInner) cover else inner
    }

    data class Plan(
        val separate: Boolean,
        val edits: Map<String, StoreEdit>,
        val choices: List<Choice>,
        /** Inner copies dropped because they were equal (or never read). */
        val dropped: Int,
    ) {
        /** Rows (groups) where a choice was made, as Settings counts them for the Undo line. */
        val rows: Int get() = choices.map { groupOf(it.key) }.distinct().size
    }

    /** Equal stored values (floats within 0.0001). */
    @JvmStatic
    fun same(a: Any?, b: Any?): Boolean = when {
        a is Float && b is Float -> abs(a - b) < 0.0001f
        a is Double && b is Double -> abs(a - b) < 0.0001
        a is Number && b is Number && (a is Float || a is Double || b is Float || b is Double) ->
            abs(a.toDouble() - b.toDouble()) < 0.0001
        else -> a == b
    }

    /** The same read value, an unset key read as [default] when it is known. */
    private fun sameRead(a: Any?, b: Any?, default: Any?): Boolean =
        if (default != null) same(a ?: default, b ?: default) else same(a, b)

    private fun isDefault(v: Any?, default: Any?): Boolean = v == null || (default != null && same(v, default))

    private class Entry(
        val store: String,
        val key: String,
        val cover: Any?,
        val inner: Any?,
        val hasInner: Boolean,
        val default: Any?,
        val backup: Map<String, Any?>?,
    ) {
        val differs: Boolean get() = !sameRead(cover, inner, default)
        val coverChanged: Boolean get() = backup != null && !sameRead(cover, backup[key], default)
        val innerChanged: Boolean get() = backup != null && !sameRead(inner, backup[key + INNER], default)
    }

    /**
     * The migration of [stores] (store name -> every stored value, both screens' keys). [separate]:
     * "Same settings on both screens" is off. [backup]: the newest earlier backup's stores (null
     * when there is none). [default]: a key's default in a store, null when it isn't known.
     */
    @JvmStatic
    fun plan(
        separate: Boolean,
        stores: Map<String, Map<String, Any?>>,
        backup: Map<String, Map<String, Any?>>?,
        default: (store: String, key: String) -> Any?,
        moved: Set<String> = MOVED,
    ): Plan {
        val puts = LinkedHashMap<String, LinkedHashMap<String, Any>>()
        val removes = LinkedHashMap<String, LinkedHashSet<String>>()
        fun put(store: String, key: String, value: Any) { puts.getOrPut(store) { LinkedHashMap() }[key] = value }
        fun remove(store: String, key: String) { removes.getOrPut(store) { LinkedHashSet() } += key }

        val entries = ArrayList<Entry>()
        for ((store, values) in stores) {
            val keys = values.keys.map { it.removeSuffix(INNER) }.filter { it in moved }.toSortedSet()
            for (key in keys) {
                entries += Entry(
                    store, key, values[key], values[key + INNER], values.containsKey(key + INNER),
                    runCatching { default(store, key) }.getOrNull(), backup?.get(store),
                )
            }
        }
        var dropped = 0
        val choices = ArrayList<Choice>()
        if (!separate) {
            // The inner copies were never read: the key's own value is what both screens show
            for (e in entries) if (e.hasInner) { remove(e.store, e.key + INNER); dropped++ }
            return Plan(false, edits(stores.keys, puts, removes), choices, dropped)
        }
        for ((_, group) in entries.groupBy { groupOf(it.key) }) {
            val differing = group.filter { it.differs }
            for (e in group) if (!e.differs && e.hasInner) { remove(e.store, e.key + INNER); dropped++ }
            if (differing.isEmpty()) continue
            val coverChanged = differing.any { it.coverChanged }
            val innerChanged = differing.any { it.innerChanged }
            val (keptInner, reason) = when {
                coverChanged && !innerChanged -> false to Reason.ONLY_COVER_CHANGED
                innerChanged && !coverChanged -> true to Reason.ONLY_INNER_CHANGED
                differing.all { isDefault(it.inner, it.default) } && differing.any { !isDefault(it.cover, it.default) } ->
                    false to Reason.INNER_DEFAULT
                else -> true to Reason.INNER
            }
            for (e in differing) {
                if (e.hasInner) remove(e.store, e.key + INNER)
                if (keptInner) {
                    if (e.inner != null) put(e.store, e.key, e.inner) else remove(e.store, e.key)
                }
                choices += Choice(e.store, e.key, e.cover, e.inner, keptInner, reason)
            }
        }
        return Plan(true, edits(stores.keys, puts, removes), choices, dropped)
    }

    private fun edits(
        stores: Collection<String>,
        puts: Map<String, Map<String, Any>>,
        removes: Map<String, Set<String>>,
    ): Map<String, StoreEdit> = stores.associateWith { s ->
        val put = puts[s].orEmpty()
        StoreEdit(put, removes[s].orEmpty() - put.keys)
    }.filterValues { !it.isEmpty }

    /** The stores after [edit] (for tests and the read-back check). */
    @JvmStatic
    fun applied(values: Map<String, Any?>, edit: StoreEdit?): Map<String, Any?> {
        if (edit == null) return values
        val out = LinkedHashMap(values)
        edit.remove.forEach { out.remove(it) }
        out.putAll(edit.put)
        return out
    }

    /** The Undo line for [plan]'s choices (the value each did not keep), or null when none was made. */
    @JvmStatic
    fun undoLine(plan: Plan, createdAt: Long): String? {
        if (plan.choices.isEmpty()) return null
        val stores = LinkedHashMap<String, LinkedHashMap<String, Any?>>()
        for (c in plan.choices) {
            val other = c.other
            if (other != null) {
                stores.getOrPut(c.store) { LinkedHashMap() }[c.key] = other
            } else {
                stores.getOrPut(c.store + ABSENT) { LinkedHashMap() }[c.key] = true
            }
        }
        return SettingsBackupCodec.encode(stores, createdAt, "per-screen trim undo, ${plan.rows} rows")
    }

    /** How many rows [line] puts back (0 for a missing or bad line). */
    @JvmStatic
    fun undoRows(line: String?): Int = runCatching {
        val note = SettingsBackupCodec.decode(line!!).note
        Regex("""(\d+) rows""").find(note)!!.groupValues[1].toInt()
    }.getOrDefault(0)

    /** What Undo writes in each store: the values the migration did not keep (only [MOVED] keys). */
    @JvmStatic
    fun undoEdits(line: String?, moved: Set<String> = MOVED): Map<String, StoreEdit> {
        if (line.isNullOrBlank()) return emptyMap()
        val backup = runCatching { SettingsBackupCodec.decode(line) }.getOrNull() ?: return emptyMap()
        val put = LinkedHashMap<String, LinkedHashMap<String, Any>>()
        val remove = LinkedHashMap<String, LinkedHashSet<String>>()
        for ((name, values) in backup.stores) {
            val absent = name.endsWith(ABSENT)
            val store = name.removeSuffix(ABSENT)
            for ((key, value) in values) {
                if (key !in moved) continue
                if (absent) remove.getOrPut(store) { LinkedHashSet() } += key
                else put.getOrPut(store) { LinkedHashMap() }[key] = value
            }
        }
        return (put.keys + remove.keys).associateWith { StoreEdit(put[it].orEmpty(), remove[it].orEmpty()) }
    }

    /** Whether a backup with [note] is the one written before the trim (restoring it splits the rows again). */
    @JvmStatic
    fun isTrimBackup(note: String?): Boolean = note == BACKUP_NOTE
}
