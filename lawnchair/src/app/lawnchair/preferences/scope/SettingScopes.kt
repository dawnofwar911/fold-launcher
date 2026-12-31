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
        "glance_placement", "glance_height_rows", "pref_add_icon_to_home",
        // The Glance's plate is one value for both screens (Glance size sheet, "Both screens")
        "pref_foldGlanceBoldPlate", "pref_foldGlanceBoldPlateFrosted",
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
        "legacy_popup_options_migrated", "pref_hideVersionInfo", "pref_pseudonymVersion",
        "pref_enableGnc", "pref_hasOpenedSettings", "pref_lawnchairMajorVersion",
        "workspace_screen_order",
        // Look applies to both screens: its motion rows were per-screen by mistake (ScreenOnly.NOW_SHARED)
        "folder_animation_speed", "closing_app_overlay",
        // Settings search result types, Glance source switches and debug / log options
        "enable_smartspace_aag_widget", "enable_smartspace_battery_status",
        "enable_smartspace_now_playing", "enable_smartspace_onboarding", "enable_smartspace_torch",
        "pref_debugCrashNotification", "pref_debugFoldLogTagsOff", "pref_debugFoldLogVerbose",
        "pref_debugFrameStatsToast", "pref_searchResultAllFiles", "pref_searchResultApps",
        "pref_searchResultAudio", "pref_searchResultCalculator", "pref_searchResultFiles",
        "pref_searchResultPeople", "pref_searchResultPixelTips",
        "pref_searchResultRecentSuggestion", "pref_searchResultSettings",
        "pref_searchResultSettingsEntry", "pref_searchResultShortcuts",
        "pref_searchResultStartPageSuggestion", "pref_searchResultVisualMedia",
        // B+ migration marker and backup note (launcher SharedPreferences)
        "fold_settings_bplus_migrated", "fold_settings_bplus_backup",
        // Settings redesign migration marker and the Undo line of its dock / drawer join
        "fold_settings_redesign_migrated", "fold_redesign_pairs_undo", "fold_redesign_glance_wide_undo",
    )

    /** One value per screen while "Same settings on both screens" is off. */
    @JvmField
    val PER_SCREEN: Set<String> = setOf(
        "all_apps_remember_position", "all_apps_search_bar_background", "all_apps_show_scrollbar",
        "always_use_default_home_page", "app_drawer_bg_color", "app_drawer_haptic_feedback",
        "auto_show_keyboard_in_drawer", "back_press_gesture_handler", "base_preset",
        "dark_status_bar", "default_home_page", "dock_search_above_dock",
        "dock_search_bar_force_website", "dock_search_bar_provider", "double_tap_gesture_handler",
        "drawer_cell_height_factor", "drawer_icon_label_size_factor",
        "drawer_icon_size_factor", "drawer_left_right_factor", "drawer_padding_top",
        "edit_home_screen_on_popup", "enable_label_dock", "enable_wallpaper_depth_effect",
        "fit_to_contents", "fold_dock_search_opens_drawer", "fold_dock_search_width_factor",
        "fold_dock_width_factor", "fold_paper_page_dots", "fold_pixel_search",
        "folder_background_opacity", "folder_color", "folder_columns",
        "folder_preview_background_opacity", "header_add_button", "header_color_button",
        "hide_app_drawer_search_bar", "home_icon_label_folder_size_factor",
        "home_icon_label_size_factor", "home_icon_size_factor", "home_press_gesture_handler",
        "hotseat_bg_color", "hotseat_bg_corner_radius", "hotseat_bottom_factor", "hotseat_mode",
        "icon_scale", "icon_spacing_h_dp", "icon_spacing_v_dp", "launcher_popup_order",
        "lock_home_screen_on_popup", "mini_icon_scale", "mini_icon_spacing",
        "notification_dot_color", "notification_dot_text_color", "open_position",
        "page_indicator_height_factor", "panel_blur", "panel_color", "panel_radius_dp",
        "panel_width", "plate_blur", "plate_color", "pref_clearAllAsAction", "pref_drawerList",
        "pref_drawerOpacity", "pref_enableWallpaperBlur", "pref_foldDiyOverlapAnimation",
        "pref_folderRows", "pref_glassBlurEnabled", "pref_glassBlurRadius", "pref_glassBlurStyle",
        "pref_glassMaxOpacity", "pref_glassSurfaceDock", "pref_glassSurfaceDrawer",
        "pref_glassSurfaceFolders", "pref_glassSurfacePopups", "pref_glassSurfaceSearch",
        "pref_glassSurfaceSheets", "pref_glassSurfaceWallpaper", "pref_glassSurfaceWidgets",
        "pref_glassTextureEnabled", "pref_glassTextureIntensity", "pref_glassTextureStyle",
        "pref_hideSingleAppFolders", "pref_hotseatBG", "pref_hotseatBGHRinsetLeft",
        "pref_hotseatBGHRinsetRight", "pref_hotseatBGTransparency", "pref_hotseatBGVRinsetBottom",
        "pref_hotseatBGVRinsetTop", "pref_hotseatQsbCornerRadius", "pref_infiniteScrolling",
        "pref_lockedAsAction", "pref_motionEnabled", "pref_overrideWindowCornerRadius",
        "pref_panToMoveEnabled", "pref_panToMoveSensitivity", "pref_recentActionOrder",
        "pref_recentTranslucentBackgroundAlpha", "pref_recentsActionLens",
        "pref_recentsActionScreenshot", "pref_recentsActionShare",
        "pref_recentsTranslucentBackground", "pref_searchHotseatTranparency",
        "pref_searchStrokeWidth", "pref_show_hotseat", "pref_wallpaperBlur",
        "pref_wallpaperBlurFactor", "pref_wallpaperScrolling", "pref_windowCornerRadius", "preset",
        "preview_grid", "rounded_widgets", "show_icon_labels_in_drawer",
        "show_icon_labels_on_home_screen", "show_icon_labels_on_home_screen_folder", "show_label",
        "show_notification_count", "show_status_bar", "show_suggested_apps_at_drawer_top",
        "show_system_settings_entry_on_popup", "show_top_shadow", "sleep_mode",
        "smartspace_calendar", "smartspace_max_count", "smartspace_show_date",
        "smartspace_show_time", "smartspace_time_format", "solid_plate", "status_bar_clock",
        "stroke_color", "swipe_down_gesture_handler", "swipe_up_gesture_handler",
        "themed_hotseat_qsb", "title_position", "title_scale", "title_size_sp", "title_weight",
        "two_finger_swipe_down_gesture_handler", "two_finger_swipe_up_gesture_handler",
        "use_drawer_search_icon", "widget_padding_factor", "work_profile_tab_background_color",
        "work_profile_tab_container_background", "workspace_padding_horizontal",
        "workspace_padding_vertical", "workspace_text_color",
    )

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
        // Origami Dock, every setting (also matched by [INNER_ONLY_PREFIXES], listed by name too)
        "pref_origamiDockEnabled", "pref_origamiDockTrigger", "pref_origamiDockStripHeight",
        "pref_origamiDockStripWidth", "pref_origamiDockHandleHint", "pref_origamiDockPinned",
        "pref_origamiDockRecents", "pref_origamiDockDrawerButton", "pref_origamiDockAutoHide",
        "pref_origamiDockHideKeyboard", "pref_origamiDockHideFullscreen", "pref_origamiDockHaptics",
        "pref_origamiDockConsent", "pref_origamiDockHoldToOpen", "pref_origamiDockKeyboardMode",
        "pref_origamiDockShellSplit", "pref_origamiDockSplitCover", "pref_origamiDockDebugStrip",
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
