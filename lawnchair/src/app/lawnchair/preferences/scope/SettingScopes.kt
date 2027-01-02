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

/**
 * Origami settings B+ (docs/PER_SCREEN_SETTINGS.md): the one place that says, for every setting,
 * which screens it belongs to. Pure Kotlin, no Android, so it is unit tested.
 *
 * - [Scope.SHARED]: one value for both screens.
 * - [Scope.PER_SCREEN]: one value while "Same settings on both screens" is on; a cover and an
 *   inner value (`key` and `key__inner`) while it is off.
 * - [Scope.INNER_ONLY] / [Scope.COVER_ONLY]: one value, only used (and only shown in Settings) on
 *   that screen.
 *
 * Every key a preference manager declares (PreferenceManager, PreferenceManager2, Folder style)
 * must be listed here: `SettingScopeRegistryTest` reads their sources and fails the build for a key
 * that has no scope, or has two. The family rules ([SHARED_PREFIXES], [SHARED_PARTS], ids with ':'
 * or '/') are only for keys made at run time (per-app gesture entries, Glance source accounts);
 * a literal key is always listed by name.
 *
 * The lists were generated from the rules before B+ (work/settings-bplus/gen_registry.py), so every
 * setting keeps the scope it had.
 */
object SettingScopes {

    enum class Scope { SHARED, PER_SCREEN, INNER_ONLY, COVER_ONLY }

    /** Suffix of the inner screen's value of a per-screen key (same as ScreenScope.INNER_SUFFIX). */
    const val INNER_SUFFIX = "__inner"

    /**
     * True until the per-screen trim migration has picked one value for each [PerScreenTrim.MOVED]
     * key (or after Restore settings put the backup from before it back): those keys still read per
     * screen meanwhile, so nothing changes before every value is carried over. Set by ScreenScope
     * from the stored marker ([PerScreenTrim.KEY_DONE]); false in unit tests.
     */
    @Volatile
    @JvmStatic
    var trimPending: Boolean = false

    /**
     * True until the Glance backdrop step has seeded the inner screen's copies from the one value
     * both screens read before ([GlancePlateSplit]): the backdrop keys still read shared meanwhile.
     * Set by ScreenScope from [GlancePlateSplit.KEY_DONE]; false in unit tests.
     */
    @Volatile
    @JvmStatic
    var plateSplitPending: Boolean = false

    /**
     * True until the Glance height step has seeded the inner screen's copy from the one value both
     * screens read before ([GlanceHeightSplit]): the height still reads shared meanwhile. Set by
     * ScreenScope from [GlanceHeightSplit.KEY_DONE]; false in unit tests.
     */
    @Volatile
    @JvmStatic
    var heightSplitPending: Boolean = false

    /** One value for both screens, by name. See docs/PER_SCREEN_SETTINGS.md for why each group is shared. */
    @JvmField
    val SHARED: Set<String> = setOf(
        "pref_foldPerScreenSettings",
        "version",
        // Layout database: grid, dock size and pages pick and fill the shared workspace database
        "pref_workspaceColumns", "pref_workspaceRows", "pref_hotseatColumns",
        "pref_hotseatColumnsUnfolded", "pref_hotseatRows", "pref_dockPages",
        "pref_workspace_increase_max_grid_size", "pref_foldFineGrid", "pref_foldFineGridLast",
        "drawer_columns_unfolded", "enable_lawn_deck",
        // Dock icons and drawer columns: a cover key and an inner key of their own, plus the one
        // value used on both screens while "Same settings on both screens" is on (ScreenPairs).
        // drawer_columns was per screen too, but the inner screen never read its inner copy
        // (it reads drawer_columns_unfolded): it is now the cover's key, like pref_hotseatColumns.
        "drawer_columns", "pref_foldDockIconsSame", "pref_foldDrawerColumnsSame", "show_deck_layout", "lock_home_screen",
        "allow_widget_overlap", "force_widget_resize", "widget_unlimited_size",
        // Glance height is per screen since 1 Jan 2027 (GlanceHeightSplit, in PER_SCREEN)
        "glance_placement", "pref_add_icon_to_home",
        // The Glance on/off switch adds or removes the Glance on the first page (workspace DB)
        "enable_smartspace",
        // Icons, shapes and theme: the icon cache is shared, rebuilding it on every fold is slow
        "icon_shape", "custom_icon_shape", "folder_shape", "custom_folder_shape",
        "always_reload_icons", "color_style", "accent_color",
        "pref_iconPackPackage", "pref_themedIconPackPackage", "themed_icons", "drawer_themed_icons",
        "prefs_wrapAdaptive", "prefs_transparentIconBackground", "pref_shadowBGIcons",
        "pref_forceIconMonochrome", "pref_prioritizeThemedIconSource",
        "pref_coloredBackgroundLightness", "pref_launcherTheme", "shape_follows_icon",
        // Fonts are cached for the whole app
        "enable_font_selection", "additional_fonts", "pref_workspaceFont", "pref_fontHeading",
        "pref_fontHeadingMedium", "pref_fontBody", "pref_fontBodyMedium",
        // Apps and search: app data and search engines, not looks
        "hidden_apps", "hidden_apps_in_search", "hide_private_space_in_search", "pref_appNameMap",
        "pref_hideFolderApps", "enable_global_prediction", "prediction_mode",
        "lawnchair_prediction_use_weighted_usage", "search_algorithm", "enable_fuzzy_search",
        "web_suggestion_provider", "web_suggestion_provider_url",
        "web_suggestions_provider_suggestions_url", "web_suggestion_provider_name",
        "max_search_result_count", "max_suggestion_result_count", "max_files_result_count",
        "max_people_result_count", "max_web_suggestion_delay", "max_settings_entry_result_count",
        "max_recent_result_count", "device_search",
        // Feed and Glance sources (data, accounts, polling)
        "enable_feed", "pref_feedProvider", "pref_ignoreFeedWhitelist", "smartspace_mode",
        // System-wide or read raw by Launcher3 (rotation, taskbar, two-line toggle, haptics)
        "pref_foldAnimations", "pref_allowRotation", "enable_taskbar_on_phone", "two_line_all_apps",
        "pref_enable_two_line_toggle", "pref_vibrationFeedbackLevel",
        "pref_glassLiveWallpaperCapture", "pref_glassLiveWallpaperFps", "pref_autoLaunchRoot",
        // Debug, updater, migrations and other state
        "show_component_names", "pref_enableDebugMenu", "enable_nightly_auto_updater", "pref_updateChannel",
        "legacy_popup_options_migrated", "fold_taskbar_off_migrated", "pref_hideVersionInfo", "pref_pseudonymVersion",
        "pref_enableGnc", "pref_hasOpenedSettings", "pref_lawnchairMajorVersion",
        "workspace_screen_order",
        // Look applies to both screens: its motion rows were per-screen by mistake (ScreenOnly.NOW_SHARED)
        "folder_animation_speed", "closing_app_overlay",
        // Settings search result types, Glance source switches and debug / log options
        "enable_smartspace_aag_widget", "enable_smartspace_battery_status",
        "enable_smartspace_now_playing", "enable_smartspace_onboarding", "enable_smartspace_torch",
        "pref_debugCrashNotification", "pref_debugFoldLogTagsOff", "pref_debugFoldLogVerbose",
        "pref_debugFrameStatsToast", "pref_debugActNotFoldable", "pref_searchResultAllFiles", "pref_searchResultApps",
        "pref_searchResultAudio", "pref_searchResultCalculator", "pref_searchResultFiles",
        "pref_searchResultPeople", "pref_searchResultPixelTips",
        "pref_searchResultRecentSuggestion", "pref_searchResultSettings",
        "pref_searchResultSettingsEntry", "pref_searchResultShortcuts",
        "pref_searchResultStartPageSuggestion", "pref_searchResultVisualMedia",
        // B+ migration marker and backup note (launcher SharedPreferences)
        "fold_settings_bplus_migrated", "fold_settings_bplus_backup",
        // Settings redesign migration marker and the Undo line of its dock / drawer join
        "fold_settings_redesign_migrated", "fold_redesign_pairs_undo", "fold_redesign_glance_wide_undo",
        // Per-screen trim migration marker and its Undo line (PerScreenTrim)
        PerScreenTrim.KEY_DONE, PerScreenTrim.KEY_UNDO,
        // Glance backdrop per screen: marker of the step that seeded the inner copies (GlancePlateSplit)
        GlancePlateSplit.KEY_DONE,
        // Glance height per screen: marker of the step that seeded the inner copy (GlanceHeightSplit)
        GlanceHeightSplit.KEY_DONE,
    ) + PerScreenTrim.MOVED // Per-screen trim (31 Dec 2026): look, behaviour and colour are one value

    /**
     * One value per screen while "Same settings on both screens" is off: what the screen's size or
     * shape needs (sizes, grids, paddings tied to width, the folder grid and panel, label sizes and
     * show-labels switches, the whole Dock page, the default page, the recents corner radius).
     * Everything else that used to be here is in [PerScreenTrim.MOVED].
     */
    @JvmField
    val PER_SCREEN: Set<String> = setOf(
        "default_home_page", "dock_search_above_dock", "drawer_cell_height_factor",
        "drawer_icon_label_size_factor", "drawer_icon_size_factor", "drawer_left_right_factor",
        "drawer_padding_top", "enable_label_dock", "fold_dock_search_width_factor",
        "fold_dock_width_factor", "folder_columns", "home_icon_label_folder_size_factor",
        "home_icon_label_size_factor", "home_icon_size_factor", "hotseat_bg_color",
        "hotseat_bg_corner_radius", "hotseat_bottom_factor", "hotseat_mode", "icon_scale",
        "icon_spacing_h_dp", "icon_spacing_v_dp", "panel_width", "pref_folderRows",
        "pref_hotseatBG", "pref_hotseatBGHRinsetLeft", "pref_hotseatBGHRinsetRight",
        "pref_hotseatBGTransparency", "pref_hotseatBGVRinsetBottom", "pref_hotseatBGVRinsetTop",
        "pref_overrideWindowCornerRadius", "pref_show_hotseat", "pref_windowCornerRadius",
        "show_icon_labels_in_drawer", "show_icon_labels_on_home_screen",
        "show_icon_labels_on_home_screen_folder", "title_scale", "title_size_sp",
        "workspace_padding_horizontal", "workspace_padding_vertical",
        // Glance & Feed › Glance size › Background plate and Frosted glass (Alex, 31 Dec 2026:
        // on for the inner screen, off for the cover; GlancePlateSplit)
        "pref_foldGlanceBoldPlate", "pref_foldGlanceBoldPlateFrosted",
        // Glance & Feed › Glance size › Height (Alex, 1 Jan 2027: each screen its own; each home
        // layout keeps its screen's height free, one shared layout the larger; GlanceHeightSplit)
        "glance_height_rows",
    )

    /**
     * Per-screen settings the inner screen's two-panel home doesn't use: Dock width
     * (DeviceProfile.isFoldDockWidthApplied is one panel only) and the search bar's position
     * (isQsbOnTop: always above the dock icons on two panels). They stay split (the whole Dock page
     * is, Alex 31 Dec 2026), but Settings shows them only for the cover and never counts their inner
     * copy as a difference between the screens (AI review item 2).
     */
    @JvmField
    val NO_EFFECT_ON_INNER: Set<String> = setOf("fold_dock_width_factor", "dock_search_above_dock")

    /** Used on the inner screen only. */
    @JvmField
    val INNER_ONLY: Set<String> = setOf(
        // Look › Unfold animation (Paper unfold plays as the inner screen comes on)
        "pref_foldUnfoldAnimation",
        // Developer options › Unfold motion: the slow unfold and the after-unfold rest check
        "pref_foldSlowUnfold",
        "pref_debugRestCheckToast",
        // Apps › Fold-aware layout: the drawer's two panes either side of the hinge
        "fold_drawer_fold_aware",
        // Glance & Feed › Wide layouts on the inner screen (glance-wide v1)
        "glance_wide_inner",
        // Glance & Feed › Glance width on the inner screen (Normal / Full width)
        "glance_width",
        // Home screen › Dock › Dock style (app.lawnchair.hotseat.HomeDockStyle)
        "pref_foldHomeDockStyle",
        // and each style's options (Search bar in the row, Rest at one row, the tray, Split dock's recents)
        "pref_foldHomeDockInlineSearch", "pref_foldHomeDockRestOneRow", "pref_foldHomeDockTrayApps",
        "pref_foldHomeDockTrayRecents", "pref_foldHomeDockTrayFolders", "pref_foldHomeDockSplitRecents",
        // Origami Dock, every setting (also matched by [INNER_ONLY_PREFIXES], listed by name too)
        "pref_origamiDockEnabled", "pref_origamiDockTrigger", "pref_origamiDockStripHeight",
        "pref_origamiDockStripWidth", "pref_origamiDockHandleHint", "pref_origamiDockPinned",
        "pref_origamiDockRecents", "pref_origamiDockDrawerButton", "pref_origamiDockAutoHide",
        "pref_origamiDockHideKeyboard", "pref_origamiDockHideFullscreen", "pref_origamiDockHaptics",
        "pref_origamiDockConsent", "pref_origamiDockHoldToOpen", "pref_origamiDockKeyboardMode",
        "pref_origamiDockShellSplit", "pref_origamiDockSplitCover", "pref_origamiDockDebugStrip",
        "pref_origamiDockCustomApps", "pref_origamiDockPairs",
    )

    /** Key prefixes (lower case) used on the inner screen only: the whole of Origami Dock. */
    @JvmField
    val INNER_ONLY_PREFIXES: List<String> = listOf("pref_origamidock")

    /** Used on the cover screen only. */
    @JvmField
    val COVER_ONLY: Set<String> = setOf(
        // Apps › Compact rows on the cover screen
        "fold_drawer_compact_cover",
    )

    /** Families of keys made at run time that are shared (lower case prefixes). */
    @JvmField
    val SHARED_PREFIXES: List<String> = listOf(
        "pref_searchresult",
        // Glance sources: which cards exist and their accounts / teams / regions
        "enable_smartspace_",
        "smartspace_house_", "smartspace_football_", "smartspace_octopus_",
        "smartspace_weather_warning", "smartspace_leave_by", "smartspace_alarm_app",
        "feed_", "fold_feed",
    )

    /** Families of keys made at run time that are shared (lower case parts). */
    @JvmField
    val SHARED_PARTS: List<String> = listOf(
        "token", "api_key", "apikey", "secret", "password", "home_assistant", "homeassistant",
        "backup", "debug", "migrat", "notification_access", "onboarding",
    )

    /** The one screen [key] is used on, or null when it is used on both (or shared). */
    @JvmStatic
    fun screenOnlyOf(key: String?): Only? {
        if (key.isNullOrEmpty()) return null
        val base = key.removeSuffix(INNER_SUFFIX)
        if (base in INNER_ONLY) return Only.INNER
        if (base in COVER_ONLY) return Only.COVER
        val lower = base.lowercase()
        if (INNER_ONLY_PREFIXES.any { lower.startsWith(it) }) return Only.INNER
        return null
    }

    /** The screen of a screen-only setting (kept apart from ScreenScope.Screen so this file stays pure). */
    enum class Only { COVER, INNER }

    /**
     * The scope of [key]. Same order as before B+: shared by name, screen-only, a run-time id
     * (':' or '/'), a shared family, then per-screen. A key ending in [INNER_SUFFIX] is a stored
     * copy, never a setting of its own: [Scope.SHARED].
     *
     * A key not declared anywhere ([isDeclared] false) is [Scope.PER_SCREEN], as before B+, so an
     * update never moves a value; the registry test makes sure no literal key gets there.
     */
    @JvmStatic
    fun scopeOf(key: String?): Scope {
        if (key.isNullOrEmpty() || key.endsWith(INNER_SUFFIX)) return Scope.SHARED
        if (trimPending && key in PerScreenTrim.MOVED) return Scope.PER_SCREEN
        if (plateSplitPending && key in GlancePlateSplit.KEYS) return Scope.SHARED
        if (heightSplitPending && key in GlanceHeightSplit.KEYS) return Scope.SHARED
        if (key in SHARED) return Scope.SHARED
        when (screenOnlyOf(key)) {
            Only.INNER -> return Scope.INNER_ONLY
            Only.COVER -> return Scope.COVER_ONLY
            null -> Unit
        }
        if (':' in key || '/' in key) return Scope.SHARED
        if (inSharedFamily(key)) return Scope.SHARED
        return Scope.PER_SCREEN
    }

    /** Whether [key] matches a shared family rule (prefix or part). */
    @JvmStatic
    fun inSharedFamily(key: String): Boolean {
        val lower = key.lowercase()
        return SHARED_PREFIXES.any { lower.startsWith(it) } || SHARED_PARTS.any { lower.contains(it) }
    }

    /** Whether [key] is listed by name in exactly one of the scope lists. */
    @JvmStatic
    fun isDeclared(key: String): Boolean = declarations(key).size == 1

    /** The lists that name [key] (more than one is a mistake the registry test reports). */
    @JvmStatic
    fun declarations(key: String): List<Scope> = buildList {
        if (key in SHARED) add(Scope.SHARED)
        if (key in PER_SCREEN) add(Scope.PER_SCREEN)
        if (key in INNER_ONLY) add(Scope.INNER_ONLY)
        if (key in COVER_ONLY) add(Scope.COVER_ONLY)
    }

    /** Whether [key] has a cover and an inner value while the screens are separate. */
    @JvmStatic
    fun isPerScreen(key: String?): Boolean = scopeOf(key) == Scope.PER_SCREEN
}
