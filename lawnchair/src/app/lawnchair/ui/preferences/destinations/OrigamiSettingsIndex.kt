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

package app.lawnchair.ui.preferences.destinations

import android.content.Context
import androidx.annotation.StringRes
import app.lawnchair.nexuslauncher.OverlayCallbackImpl
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences.ScreenOnly
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.smartspace.glance.app.EgGlanceState
import app.lawnchair.smartspace.glance.app.EnhancedGlanceAppClient
import app.lawnchair.smartspace.glance.app.GlanceSourceMigration
import app.lawnchair.ui.preferences.navigation.About
import app.lawnchair.ui.preferences.navigation.AppDrawerFolder
import app.lawnchair.ui.preferences.navigation.AppDrawerHiddenApps
import app.lawnchair.ui.preferences.navigation.DockSearchProvider
import app.lawnchair.ui.preferences.navigation.GeneralIconPack
import app.lawnchair.ui.preferences.navigation.GeneralThemedIcons
import app.lawnchair.ui.preferences.navigation.GlassBlur
import app.lawnchair.ui.preferences.navigation.HomeScreenGrid
import app.lawnchair.ui.preferences.navigation.HomeScreenPopupEditor
import app.lawnchair.ui.preferences.navigation.OrigamiPage
import app.lawnchair.ui.preferences.navigation.Predictions
import app.lawnchair.ui.preferences.navigation.PreferenceRoute
import com.android.launcher3.BuildConfig
import com.android.launcher3.R
import com.patrykmichalik.opto.core.firstBlocking

/**
 * Origami: every row of the Settings pages, for the search on the Settings home and the
 * launcher's own settings search. A result opens [page] scrolled to [anchor] (the row's
 * [OrigamiAnchor] key) and pulses it; rows on a picker page open that page ([route]).
 */
class OrigamiSearchEntry(
    @StringRes val label: Int,
    /** The page the row is on; null for an entry on the Settings home itself (About & troubleshooting). */
    val page: OrigamiPageId?,
    val anchor: String,
    /** Extra words it is found by (English). */
    val keywords: String = "",
    /** Its own page (a picker that is a whole sub-page), instead of [page] + [anchor]. */
    val route: PreferenceRoute? = null,
    /** When the row is on its page at all; search leaves it out otherwise. */
    val shownWhen: OrigamiRowCondition = OrigamiRowCondition.ALWAYS,
    /** Only on a phone that folds (FoldDevice.FOLD_ONLY_KEYS, the row's `foldOnly`), as well as [shownWhen]. */
    val foldOnly: Boolean = false,
) {
    fun destination(): PreferenceRoute = route ?: OrigamiPage(page?.id ?: "", anchor)

    /** "Home screen › Dock", the page path the result shows ("Settings" for a home entry). */
    fun path(context: Context): String {
        if (page == null) return context.getString(R.string.origami_search_path_settings)
        val names = generateSequence(page) { it.parent }.toList().asReversed().map { context.getString(it.title) }
        return names.joinToString(" › ")
    }
}

/**
 * Origami: rows a page only shows in some states, so search never lands on a row that isn't there.
 * [GLANCE_BUILT_IN] is What to show and Date & time: they set up Origami's built-in Glance, so
 * they are hidden while Enhanced Glance supplies the cards (its own settings decide them) or
 * another provider (Google, Smartspacer) draws its own. [FEED_ON] is a feed row that only shows
 * while Show feed is on (and a feed is available). [DEVELOPER] is Developer options' rows, there
 * only while its main switch is on; [DEBUG_BUILD] is a row only debug builds show. [DOCK_ON] is
 * Origami Dock's rows, there only while Use Origami Dock is on. [EG_GLANCE] is Origami's Enhanced
 * Glance hosting rows (placement, height, plate, and the wide-Glance ones): there only while
 * Enhanced Glance is the Glance source ([EgGlanceState]); otherwise upstream's layout is used.
 * [INNER_SCREEN] / [COVER_SCREEN] is a row used on one screen only (ScreenOnly): since 1 Jan 2027
 * it is found on both screens (its row is shown there with a grey hint). [COVER_HELD] is a row
 * that only does something on one panel (Dock width, search bar position: the inner screen's
 * Dock style and two panels decide them), so its page shows it only while the cover is held.
 */
enum class OrigamiRowCondition {
    ALWAYS,
    GLANCE_BUILT_IN,
    FEED_ON,
    DEVELOPER,
    DEBUG_BUILD,
    DOCK_ON,

    /** Origami Dock is on and opens from the bottom strip (Strip height / width; hidden for an edge handle). */
    DOCK_BOTTOM,

    /** Origami Dock is on with Hide over the keyboard on (Over the keyboard mode; hidden while it's off). */
    DOCK_HIDE_KEYBOARD,

    /** The home layout isn't locked (Add new apps to Home; hidden while Lock layout is on). */
    HOME_UNLOCKED,
    EG_GLANCE,
    /** Enhanced Glance is the source and the row's screen (the inner one) is being edited. */
    EG_GLANCE_INNER,
    INNER_SCREEN,
    COVER_SCREEN,
    /** Settings is on the cover (a row the inner screen's layout decides). */
    COVER_HELD,
    /** Home screen › Dock › Show background is on (Margins). */
    DOCK_BACKGROUND,
    /** Dock rows / pages: hidden on the inner screen when its Dock style sets them. */
    DOCK_ROWS_SHOWN,
    DOCK_PAGES_SHOWN,
    /** A foldable (FoldDevice.isFoldable): Same settings on both screens and every fold-only row. */
    FOLDABLE,

    /** The hardware folds, whatever Developer options › Act as a phone that doesn't fold says (that row). */
    HARDWARE_FOLDS,

    /** Origami's in-app updater works (the Origami build): About & troubleshooting › Updates. */
    UPDATER,
    ;

    fun holds(context: Context): Boolean = when (this) {
        ALWAYS -> true
        UPDATER -> app.lawnchair.ui.preferences.about.OrigamiUpdater.isSupported
        DEVELOPER -> runCatching { PreferenceManager.getInstance(context).enableDebugMenu.get() }.getOrDefault(false)
        DEBUG_BUILD -> BuildConfig.DEBUG
        DOCK_ON -> runCatching { PreferenceManager.getInstance(context).origamiDockEnabled.get() }.getOrDefault(false)
        DOCK_BOTTOM -> runCatching {
            val prefs = PreferenceManager.getInstance(context)
            prefs.origamiDockEnabled.get() && app.lawnchair.dock.DockTrigger.of(prefs.origamiDockTrigger.get()) == app.lawnchair.dock.DockTrigger.BOTTOM
        }.getOrDefault(false)
        DOCK_HIDE_KEYBOARD -> runCatching {
            val prefs = PreferenceManager.getInstance(context)
            prefs.origamiDockEnabled.get() && prefs.origamiDockHideKeyboard.get()
        }.getOrDefault(false)
        HOME_UNLOCKED -> runCatching {
            val prefs2 = PreferenceManager2.getInstance(context)
            !prefs2.lockHomeScreen.firstBlocking() && !prefs2.deckLayout.firstBlocking()
        }.getOrDefault(true)
        GLANCE_BUILT_IN -> builtInGlanceContentShown(context)
        EG_GLANCE -> runCatching { EgGlanceState.isActive(context) }.getOrDefault(false)
        // Shown on both screens since 1 Jan 2027 (ScreenOnly.applies)
        EG_GLANCE_INNER -> runCatching { EgGlanceState.isActive(context) }.getOrDefault(false) &&
            ScreenOnly.applies(ScreenScope.Screen.INNER, ScreenScope.uiState.value)
        INNER_SCREEN -> ScreenOnly.applies(ScreenScope.Screen.INNER, ScreenScope.uiState.value)
        COVER_SCREEN -> ScreenOnly.applies(ScreenScope.Screen.COVER, ScreenScope.uiState.value)
        COVER_HELD -> ScreenScope.uiState.value.editing == ScreenScope.Screen.COVER
        FOLDABLE -> app.lawnchair.preferences.FoldDevice.isFoldable
        HARDWARE_FOLDS -> app.lawnchair.preferences.FoldDevice.hardwareFolds
        DOCK_BACKGROUND -> runCatching { PreferenceManager.getInstance(context).hotseatBG.get() }.getOrDefault(true)
        DOCK_ROWS_SHOWN, DOCK_PAGES_SHOWN -> runCatching {
            val innerHeld = ScreenScope.uiState.value.editing == ScreenScope.Screen.INNER
            val style = app.lawnchair.hotseat.HomeDockStyle.Style.of(PreferenceManager.getInstance(context).foldHomeDockStyle.get())
            when {
                !innerHeld -> true
                this == DOCK_ROWS_SHOWN -> !app.lawnchair.hotseat.HomeDockStyle.fixes(style, app.lawnchair.hotseat.HomeDockStyle.Setting.ROWS)
                else -> style != app.lawnchair.hotseat.HomeDockStyle.Style.EXTENDED &&
                    !app.lawnchair.hotseat.HomeDockStyle.fixes(style, app.lawnchair.hotseat.HomeDockStyle.Setting.PAGES)
            }
        }.getOrDefault(true)
        FEED_ON -> runCatching {
            OverlayCallbackImpl.minusOneAvailable(context) && PreferenceManager2.getInstance(context).enableFeed.firstBlocking()
        }.getOrDefault(true)
    }

    companion object {
        /** [GlanceSourceMigration.builtInContentApplies] for the stored provider and Enhanced Glance's cards now. */
        fun builtInGlanceContentShown(context: Context): Boolean = runCatching {
            val mode = PreferenceManager2.getInstance(context).smartspaceMode.firstBlocking().toString()
            val supplying = EnhancedGlanceAppClient.get(context).targets.value != null
            GlanceSourceMigration.builtInContentApplies(mode, supplying)
        }.getOrDefault(true)
    }
}

object OrigamiSettingsIndex {
    private fun e(
        label: Int,
        page: OrigamiPageId,
        anchor: String,
        keywords: String = "",
        route: PreferenceRoute? = null,
        shownWhen: OrigamiRowCondition = OrigamiRowCondition.ALWAYS,
        foldOnly: Boolean = false,
    ) = OrigamiSearchEntry(label, page, anchor, keywords, route, shownWhen, foldOnly)

    /** The condition a whole page needs (its row on the parent page has it too). */
    private fun pageCondition(page: OrigamiPageId): OrigamiRowCondition = when (page) {
        OrigamiPageId.GLANCE_CARDS, OrigamiPageId.GLANCE_DATE_TIME -> OrigamiRowCondition.GLANCE_BUILT_IN
        OrigamiPageId.ABOUT_DEVELOPER, OrigamiPageId.ABOUT_DEVELOPER_TOOLS -> OrigamiRowCondition.DEVELOPER
        OrigamiPageId.DOCK_PINNED -> OrigamiRowCondition.DOCK_ON
        OrigamiPageId.ABOUT_UPDATES -> OrigamiRowCondition.UPDATER
        else -> OrigamiRowCondition.ALWAYS
    }

    /** The rows that are on their pages right now (for the launcher's own settings search too). */
    fun shownEntries(context: Context): List<OrigamiSearchEntry> = visible(entries, holds(context))

    private fun holds(context: Context): Map<OrigamiRowCondition, Boolean> =
        OrigamiRowCondition.entries.associateWith { it == OrigamiRowCondition.ALWAYS || it.holds(context) }

    /** The condition a page for one screen only needs (ScreenOnly: on a phone that doesn't fold, only its own size). */
    private fun screenCondition(page: OrigamiPageId): OrigamiRowCondition? = when (page.screenOnly) {
        ScreenScope.Screen.INNER -> OrigamiRowCondition.INNER_SCREEN
        ScreenScope.Screen.COVER -> OrigamiRowCondition.COVER_SCREEN
        null -> null
    }

    /**
     * The entries of [all] that are on their pages with [holds]: the row's own condition, and its
     * page's and every page above it, so Developer options' page and rows are left out while it
     * is hidden, and a fold-only row or page (or Origami Dock on a phone that doesn't fold) on a
     * device that doesn't fold (pure, tested).
     */
    fun visible(all: List<OrigamiSearchEntry>, holds: Map<OrigamiRowCondition, Boolean>): List<OrigamiSearchEntry> {
        val foldable = holds[OrigamiRowCondition.FOLDABLE] != false
        return all.filter { entry ->
            holds.getValue(entry.shownWhen) && (!entry.foldOnly || foldable) &&
                generateSequence(entry.page) { it.parent }.all { page ->
                    holds.getValue(pageCondition(page)) && (!page.foldOnly || foldable) &&
                        screenCondition(page)?.let { holds[it] } != false
                }
        }
    }

    /** Every entry the Settings search can find: the pages and their rows. */
    val all: List<OrigamiSearchEntry> get() = pages + entries

    val entries: List<OrigamiSearchEntry> = listOf(
        // Home screen
        e(R.string.grid, OrigamiPageId.HOME, "home/grid", "grid, columns, rows, layout"),
        e(R.string.dock_label, OrigamiPageId.HOME, "home/dock", "dock, hotseat"),
        e(R.string.folders_label, OrigamiPageId.HOME, "home/folders", "folder, folders"),
        e(R.string.widget_button_text, OrigamiPageId.HOME, "home/widgets", "widget, widgets"),
        e(R.string.icon_sizes, OrigamiPageId.HOME, "home_icon_size", "icon size, home icons"),
        e(R.string.show_labels, OrigamiPageId.HOME, "home_labels", "labels, label size, app names"),
        e(R.string.notification_dots, OrigamiPageId.HOME, "home/dots", "notification dots, badges, count"),
        e(R.string.auto_add_shortcuts_label, OrigamiPageId.HOME, "add_to_home", "new apps, add icons", shownWhen = OrigamiRowCondition.HOME_UNLOCKED),
        e(R.string.origami_lock_layout, OrigamiPageId.HOME, "lock_layout", "lock home screen, lock layout"),
        e(R.string.infinite_scrolling_label, OrigamiPageId.HOME, "infinite_scrolling", "infinite scroll, loop pages"),
        e(R.string.pan_to_move_icon_label, OrigamiPageId.HOME, "tilt", "tilt, gyroscope, pan, sensitivity"),
        e(R.string.origami_grid_size, OrigamiPageId.HOME_GRID, "grid_size", "grid size, columns, rows", route = HomeScreenGrid),
        e(R.string.horizontal_padding_label, OrigamiPageId.HOME_GRID, "padding_h", "padding, margins"),
        e(R.string.vertical_padding_label, OrigamiPageId.HOME_GRID, "padding_v", "padding, margins"),
        e(R.string.fold_fine_grid, OrigamiPageId.HOME_GRID, "fine_grid", "diy, fine grid, free placement, precision, home up, good lock, overlap, restore layout"),
        e(R.string.fold_paper_page_dots_label, OrigamiPageId.HOME_GRID, "paper_dots", "page dots, page indicator"),
        e(R.string.page_indicator_height, OrigamiPageId.HOME_GRID, "page_indicator_height", "page dots, indicator height"),
        e(R.string.show_hotseat_title, OrigamiPageId.HOME_DOCK, "", "show dock, hotseat"),
        e(R.string.fold_home_dock_style, OrigamiPageId.HOME_DOCK, "dock_style", "dock style, extended row, swipe-up tray, split dock, recents, two rows, pages, full width dock, inner screen", shownWhen = OrigamiRowCondition.INNER_SCREEN, foldOnly = true),
        e(R.string.dock_icons, OrigamiPageId.HOME_DOCK, "dock_icons", "dock icons, dock columns"),
        e(R.string.dock_rows, OrigamiPageId.HOME_DOCK, "dock_rows", "dock rows", shownWhen = OrigamiRowCondition.DOCK_ROWS_SHOWN),
        e(R.string.dock_pages, OrigamiPageId.HOME_DOCK, "dock_pages", "dock pages", shownWhen = OrigamiRowCondition.DOCK_PAGES_SHOWN),
        e(R.string.fold_dock_width, OrigamiPageId.HOME_DOCK, "dock_width", "dock width", shownWhen = OrigamiRowCondition.COVER_HELD),
        e(R.string.hotseat_mode_label, OrigamiPageId.HOME_DOCK, "dock_search_mode", "search bar, dock search, google bar"),
        e(R.string.dock_search_position, OrigamiPageId.HOME_DOCK, "dock_search_position", "search bar position, above, below", shownWhen = OrigamiRowCondition.COVER_HELD),
        e(R.string.fold_dock_search_width, OrigamiPageId.HOME_DOCK, "dock_search_width", "search bar width"),
        e(R.string.hotseat_background, OrigamiPageId.HOME_DOCK, "dock_bg", "dock background, colour, opacity, corner radius"),
        e(R.string.origami_page_dock_spacing, OrigamiPageId.HOME_DOCK, "home/dock/spacing", "dock margins, insets", shownWhen = OrigamiRowCondition.DOCK_BACKGROUND),
        e(R.string.hotseat_bottom_space_label, OrigamiPageId.HOME_DOCK, "dock_bottom_space", "space below dock, bottom padding"),
        e(R.string.fold_folder_preset, OrigamiPageId.HOME_FOLDERS, "folder_style", "folder style, pixel, one ui, lawnchair, preset"),
        e(R.string.fold_folder_open_position, OrigamiPageId.HOME_FOLDERS, "folder_opens", "folder opens, centred, anchored"),
        e(R.string.fold_folder_shape, OrigamiPageId.HOME_FOLDERS, "folder_shape", "folder shape, circle, squircle"),
        e(R.string.fold_folder_plate_color, OrigamiPageId.HOME_FOLDERS, "folder_plate_color", "folder colour, folder color, opacity"),
        e(R.string.fold_folder_preview_layout, OrigamiPageId.HOME_FOLDERS, "folder_preview", "folder preview, 2x2, 3x3"),
        e(R.string.fold_folder_show_label, OrigamiPageId.HOME_FOLDERS, "folder_name", "folder name, folder label"),
        e(R.string.fold_folder_panel_color, OrigamiPageId.HOME_FOLDERS, "folder_panel_color", "open folder colour, panel"),
        e(R.string.origami_columns_by_rows, OrigamiPageId.HOME_FOLDERS, "folder_grid", "folder columns, folder rows"),
        e(R.string.origami_app_labels, OrigamiPageId.HOME_FOLDERS, "folder_labels", "folder labels"),
        e(R.string.fold_folder_mini_icon_size, OrigamiPageId.HOME_FOLDERS_CLOSED, "folder_mini_size", "preview icons"),
        e(R.string.fold_folder_mini_icon_spacing, OrigamiPageId.HOME_FOLDERS_CLOSED, "folder_mini_spacing", "preview icons spacing"),
        e(R.string.fold_folder_plate_blur, OrigamiPageId.HOME_FOLDERS_CLOSED, "folder_plate_blur", "folder blur"),
        e(R.string.fold_folder_radius, OrigamiPageId.HOME_FOLDERS_OPEN, "folder_radius", "folder corner radius"),
        e(R.string.fold_folder_panel_blur, OrigamiPageId.HOME_FOLDERS_OPEN, "folder_panel_blur", "open folder blur"),
        e(R.string.fold_folder_solid_plate, OrigamiPageId.HOME_FOLDERS_OPEN, "folder_solid", "solid plate"),
        e(R.string.fold_folder_panel_width, OrigamiPageId.HOME_FOLDERS_OPEN, "folder_width", "folder width"),
        e(R.string.fold_folder_fit_contents, OrigamiPageId.HOME_FOLDERS_OPEN, "folder_fit", "fit to contents"),
        e(R.string.fold_folder_title_position, OrigamiPageId.HOME_FOLDERS_OPEN, "folder_title_position", "folder title"),
        e(R.string.fold_folder_title_size, OrigamiPageId.HOME_FOLDERS_OPEN, "folder_title_size", "folder title size"),
        e(R.string.fold_folder_icon_size, OrigamiPageId.HOME_FOLDERS_OPEN, "folder_icon_size", "folder icon size"),
        e(R.string.fold_folder_spacing_default, OrigamiPageId.HOME_FOLDERS_OPEN, "folder_spacing", "folder spacing"),
        e(R.string.fold_folder_add_button_pref, OrigamiPageId.HOME_FOLDERS_OPEN, "folder_add_button", "add apps button"),
        e(R.string.fold_folder_color_button_pref, OrigamiPageId.HOME_FOLDERS_OPEN, "folder_color_button", "colour button"),
        e(R.string.force_rounded_widgets, OrigamiPageId.HOME_WIDGETS, "widgets_rounded", "rounded widgets"),
        e(R.string.widget_padding_label, OrigamiPageId.HOME_WIDGETS, "widgets_padding", "widget padding"),
        e(R.string.allow_widget_overlap, OrigamiPageId.HOME_WIDGETS, "widgets_overlap", "widget overlap"),
        e(R.string.widget_unlimited_size_label, OrigamiPageId.HOME_WIDGETS, "widgets_unlimited", "widget size limits"),
        e(R.string.force_widget_resize_label, OrigamiPageId.HOME_WIDGETS, "widgets_resize", "widget resizing"),
        e(R.string.show_notification_count, OrigamiPageId.HOME_DOTS, "dot_count", "notification count"),
        e(R.string.wallpaper_scrolling_label, OrigamiPageId.HOME_ADVANCED, "wallpaper_scrolling", "wallpaper scrolling, parallax"),
        e(R.string.wallpaper_depth_effect_label, OrigamiPageId.HOME_ADVANCED, "wallpaper_depth", "depth effect, zoom"),
        e(R.string.show_sys_ui_scrim, OrigamiPageId.HOME_ADVANCED, "top_shadow", "top shadow, scrim"),
        e(R.string.show_status_bar, OrigamiPageId.HOME_ADVANCED, "status_bar", "status bar, dark icons, clock"),
        e(R.string.home_screen_text_color, OrigamiPageId.HOME, "text_color", "text colour, label colour"),
        e(R.string.popup_menu, OrigamiPageId.HOME_ADVANCED, "popup_menu", "pop-up menu, long press menu", route = HomeScreenPopupEditor),
        e(R.string.home_screen_rotation_label, OrigamiPageId.HOME_ADVANCED, "rotation", "rotation, landscape"),
        e(R.string.always_use_default_home_page_label, OrigamiPageId.HOME_ADVANCED, "default_page", "default page"),
        e(R.string.origami_allow_larger_grids, OrigamiPageId.HOME_GRID, "larger_grids", "larger grids, max grid, increase maximum grid size"),
        e(R.string.remove_all_views_from_home_screen, OrigamiPageId.HOME_ADVANCED, "clear_home", "clear home screen, reset"),
        e(R.string.reset_custom_icons, OrigamiPageId.HOME_ADVANCED, "reset_icons", "reset custom icons"),
        // App drawer
        e(R.string.origami_apps_screen, OrigamiPageId.APPS, "apps_screen", "deck, apps on home, app drawer, lawn deck"),
        e(R.string.layout, OrigamiPageId.APPS, "drawer_style", "drawer style, list, folders, caddy"),
        e(R.string.app_drawer_folder, OrigamiPageId.APPS, "drawer_folders", "drawer folders", route = AppDrawerFolder),
        e(R.string.fold_drawer_fold_aware_label, OrigamiPageId.APPS, "fold_aware", "fold-aware, two panes, inner screen", shownWhen = OrigamiRowCondition.INNER_SCREEN, foldOnly = true),
        e(R.string.fold_drawer_compact_cover_label, OrigamiPageId.APPS, "compact_cover", "compact rows, cover screen, row height", shownWhen = OrigamiRowCondition.COVER_SCREEN, foldOnly = true),
        e(R.string.app_drawer_columns, OrigamiPageId.APPS, "drawer_columns", "drawer columns"),
        e(R.string.row_height_label, OrigamiPageId.APPS, "drawer_row_height", "row height"),
        e(R.string.icon_sizes, OrigamiPageId.APPS, "drawer_icon_size", "drawer icon size"),
        e(R.string.twoline_label, OrigamiPageId.APPS, "drawer_labels", "drawer labels, two-line labels"),
        e(R.string.hidden_apps_label, OrigamiPageId.APPS, "hidden_apps", "hidden apps, hide apps", route = AppDrawerHiddenApps),
        e(R.string.suggestion_pref_screen_title, OrigamiPageId.APPS, "suggestions", "suggestions, predictions", route = Predictions),
        e(R.string.background_opacity, OrigamiPageId.APPS_ADVANCED, "drawer_bg", "drawer background, opacity"),
        e(R.string.work_profile_tab_container_background_label, OrigamiPageId.APPS_ADVANCED, "tab_bg", "tab background, work profile"),
        e(R.string.pref_all_apps_search_bar_background, OrigamiPageId.APPS_ADVANCED, "drawer_search_bg", "search bar background"),
        e(R.string.app_drawer_indent_label, OrigamiPageId.APPS_ADVANCED, "drawer_side_padding", "side padding"),
        e(R.string.top_padding_label, OrigamiPageId.APPS_ADVANCED, "drawer_top_padding", "top padding"),
        e(R.string.pref_all_apps_remember_position_title, OrigamiPageId.APPS_ADVANCED, "remember_position", "remember scroll"),
        e(R.string.pref_all_apps_show_scrollbar_title, OrigamiPageId.APPS_ADVANCED, "scrollbar", "scrollbar"),
        // Search
        e(R.string.search_bar_label, OrigamiPageId.SEARCH, "dock_search_bar", "dock search bar"),
        e(R.string.show_app_search_bar, OrigamiPageId.SEARCH, "drawer_search_bar", "drawer search bar"),
        e(R.string.pref_search_auto_show_keyboard, OrigamiPageId.SEARCH, "auto_keyboard", "keyboard"),
        e(R.string.fold_search_pixel_label, OrigamiPageId.SEARCH, "pixel_search", "pixel search"),
        e(R.string.origami_search_tap_opens_app_search, OrigamiPageId.SEARCH_DOCK_BAR, "dock_opens_drawer", "dock bar opens app search, tapping the search bar"),
        e(R.string.origami_search_same_buttons, OrigamiPageId.SEARCH_DOCK_BAR, "match_dock_bar", "match dock bar, same buttons"),
        e(R.string.app_search_algorithm, OrigamiPageId.SEARCH, "search_algorithm", "search algorithm, on device, asi"),
        e(R.string.fuzzy_search_title, OrigamiPageId.SEARCH, "fuzzy_search", "fuzzy"),
        e(R.string.hide_private_space_in_search_results, OrigamiPageId.SEARCH, "hide_private_space", "private space"),
        e(R.string.show_hidden_apps_in_search_results, OrigamiPageId.SEARCH, "hidden_in_search", "hidden apps in search"),
        e(R.string.search_provider, OrigamiPageId.SEARCH_DOCK_BAR, "search_provider", "search provider, google, duckduckgo", route = DockSearchProvider),
        e(R.string.apply_accent_color_label, OrigamiPageId.SEARCH_DOCK_BAR, "qsb_accent", "search bar accent"),
        e(R.string.corner_radius_label, OrigamiPageId.SEARCH_DOCK_BAR, "qsb_radius", "search bar corner radius"),
        e(R.string.qsb_hotseat_background_transparency, OrigamiPageId.SEARCH_DOCK_BAR, "qsb_opacity", "search bar opacity"),
        e(R.string.qsb_hotseat_stroke_width, OrigamiPageId.SEARCH_DOCK_BAR, "qsb_outline", "outline, stroke"),
        e(R.string.search_pref_result_apps_and_shortcuts_title, OrigamiPageId.SEARCH_RESULTS, "result_apps", "apps and shortcuts"),
        e(R.string.search_pref_result_people_title, OrigamiPageId.SEARCH_RESULTS, "result_people", "contacts, people"),
        e(R.string.search_pref_result_files_title, OrigamiPageId.SEARCH_RESULTS, "result_files", "files"),
        e(R.string.search_pref_result_settings_title, OrigamiPageId.SEARCH_RESULTS, "result_settings", "settings results"),
        e(R.string.all_apps_search_result_calculator, OrigamiPageId.SEARCH_RESULTS, "result_calculator", "calculator"),
        e(R.string.search_pref_result_history_title, OrigamiPageId.SEARCH_RESULTS, "result_recent", "recent searches, history"),
        e(R.string.search_pref_result_web_title, OrigamiPageId.SEARCH_RESULTS, "result_web", "web suggestions"),
        // Glance & Feed
        e(R.string.smartspace_widget_toggle_label, OrigamiPageId.GLANCE, "", "at a glance, smartspace"),
        e(R.string.smartspace_mode_label, OrigamiPageId.GLANCE, "glance_provider", "glance provider, enhanced glance, smartspacer, google"),
        e(R.string.glance_placement, OrigamiPageId.GLANCE_SIZE, "glance_placement", "glance placement, position, top of first page, every page, move anywhere", shownWhen = OrigamiRowCondition.EG_GLANCE),
        e(R.string.origami_glance_size_and_position, OrigamiPageId.GLANCE, "glance_size", "glance size and position, glance height, two rows, three rows, dashboard, glance width, full width, wide, inner screen, cover screen, unfolded, both panels, glance plate, frosted glass", shownWhen = OrigamiRowCondition.EG_GLANCE),
        e(R.string.glance_size_width, OrigamiPageId.GLANCE_SIZE, "glance_width", "glance width full width wide layouts inner screen unfolded tiles dashboard 600 dp, wide card, card and tiles, layout", shownWhen = OrigamiRowCondition.EG_GLANCE, foldOnly = true),
        e(R.string.what_to_show, OrigamiPageId.GLANCE, "glance/cards", "glance cards, weather, battery, now playing, torch", shownWhen = OrigamiRowCondition.GLANCE_BUILT_IN),
        e(R.string.smartspace_date_and_time, OrigamiPageId.GLANCE, "glance/date-time", "date, time, calendar, time format", shownWhen = OrigamiRowCondition.GLANCE_BUILT_IN),
        e(R.string.minus_one_enable, OrigamiPageId.GLANCE, "feed", "feed, discover, minus one, enhanced feed"),
        e(R.string.feed_provider, OrigamiPageId.GLANCE, "feed_provider", "feed provider, enhanced feed, google discover", shownWhen = OrigamiRowCondition.FEED_ON),
        e(R.string.origami_eg_cards_layout_order, OrigamiPageId.GLANCE, "enhanced_glance", "enhanced glance, cards, layout, order, priorities, card order"),
        e(R.string.origami_ef_feed_cards, OrigamiPageId.GLANCE, "enhanced_feed", "enhanced feed, feed cards"),
        // Look
        e(R.string.theme_label, OrigamiPageId.LOOK, "theme", "theme, dark mode, light"),
        e(R.string.accent_color, OrigamiPageId.LOOK, "accent", "accent colour, accent color, origami"),
        e(R.string.color_style_label, OrigamiPageId.LOOK, "color_style", "colour style"),
        e(R.string.icon_pack, OrigamiPageId.LOOK, "icon_pack", "icon pack", route = GeneralIconPack),
        e(R.string.themed_icon_title, OrigamiPageId.LOOK, "themed_icons", "themed icons, monochrome", route = GeneralThemedIcons),
        e(R.string.icon_shape_label, OrigamiPageId.LOOK, "icon_shape", "icon shape"),
        e(R.string.origami_page_icon_details, OrigamiPageId.LOOK, "look/icon-details", "reshape icons, shadow, reload icons"),
        e(R.string.glass_blur_label, OrigamiPageId.LOOK, "glass", "glass, blur, liquid glass, transparency, texture, live wallpaper"),
        // Look › Glass and blur is an Origami page (settings review P21): search lands on its rows
        e(R.string.glass_blur_style_label, OrigamiPageId.LOOK_GLASS, "glass_style", "glass style, frosted, liquid glass"),
        e(R.string.glass_blur_radius, OrigamiPageId.LOOK_GLASS, "glass_radius", "blur radius, blur amount"),
        e(R.string.glass_blur_max_opacity, OrigamiPageId.LOOK_GLASS, "glass_opacity", "most opaque, glass opacity, transparency"),
        e(R.string.glass_texture_enable, OrigamiPageId.LOOK_GLASS, "glass_texture", "glass texture, grain, paper"),
        e(R.string.glass_surface_wallpaper, OrigamiPageId.LOOK_GLASS, "glass_wallpaper", "glass wallpaper, blur wallpaper"),
        e(R.string.glass_surface_dock, OrigamiPageId.LOOK_GLASS, "glass_dock", "glass dock, blur dock"),
        e(R.string.glass_surface_search, OrigamiPageId.LOOK_GLASS, "glass_search", "glass search bars"),
        e(R.string.glass_surface_folders, OrigamiPageId.LOOK_GLASS, "glass_folders", "glass folders"),
        e(R.string.glass_surface_popups, OrigamiPageId.LOOK_GLASS, "glass_popups", "glass pop-up menus"),
        e(R.string.glass_surface_widgets, OrigamiPageId.LOOK_GLASS, "glass_widgets", "glass widget picker"),
        e(R.string.glass_surface_drawer, OrigamiPageId.LOOK_GLASS, "glass_drawer", "glass app drawer"),
        e(R.string.glass_surface_sheets, OrigamiPageId.LOOK_GLASS, "glass_sheets", "glass sheets and dialogs"),
        e(R.string.font_label, OrigamiPageId.LOOK, "look/fonts", "fonts, origami sans"),
        e(R.string.fold_animations_label, OrigamiPageId.LOOK, "fold_animations", "fold animations, unfold animation, paper unfold, motion"),
        e(R.string.fold_unfold_animation_label, OrigamiPageId.LOOK, "unfold_animation", "unfold animation, paper unfold", shownWhen = OrigamiRowCondition.INNER_SCREEN, foldOnly = true),
        e(R.string.origami_folder_opening_speed, OrigamiPageId.HOME_FOLDERS, "folder_animation_speed", "folder animation speed, opening speed"),
        e(R.string.app_closing_animation, OrigamiPageId.LOOK, "closing_animation", "app closing animation"),
        // Gestures
        e(R.string.gesture_double_tap, OrigamiPageId.GESTURES, "double_tap", "double tap, sleep"),
        e(R.string.gesture_swipe_up, OrigamiPageId.GESTURES, "swipe_up", "swipe up"),
        e(R.string.gesture_swipe_down, OrigamiPageId.GESTURES, "swipe_down", "swipe down, notifications"),
        e(R.string.gesture_two_finger_swipe_up, OrigamiPageId.GESTURES, "two_finger_up", "two finger"),
        e(R.string.gesture_two_finger_swipe_down, OrigamiPageId.GESTURES, "two_finger_down", "two finger"),
        e(R.string.gesture_home_tap, OrigamiPageId.GESTURES, "home_button", "home button"),
        e(R.string.gesture_back_tap, OrigamiPageId.GESTURES, "back_button", "back button"),
        e(R.string.origami_lock_method, OrigamiPageId.GESTURES, "sleep", "lock method, sleep mode, sleep method, lock screen"),
        e(R.string.vibration_feedback_level_label, OrigamiPageId.GESTURES, "vibration", "vibration, haptics"),
        e(R.string.quickstep_label, OrigamiPageId.GESTURES, "gestures/recents", "recents, overview"),
        // Origami Dock
        e(R.string.origami_dock_main_switch, OrigamiPageId.DOCK, "", "dock, taskbar, origami dock, over apps, one ui taskbar, swipe up"),
        e(R.string.origami_dock_trigger, OrigamiPageId.DOCK, "dock_trigger", "dock trigger, strip, edge handle, bottom, left edge, right edge", shownWhen = OrigamiRowCondition.DOCK_ON),
        e(R.string.origami_dock_strip_height, OrigamiPageId.DOCK, "dock_strip_height", "strip height, taskbar strip", shownWhen = OrigamiRowCondition.DOCK_BOTTOM),
        e(R.string.origami_dock_strip_width, OrigamiPageId.DOCK, "dock_strip_width", "strip width, taskbar strip", shownWhen = OrigamiRowCondition.DOCK_BOTTOM),
        e(R.string.origami_dock_handle_hint, OrigamiPageId.DOCK, "dock_handle_hint", "handle hint, pill", shownWhen = OrigamiRowCondition.DOCK_ON),
        e(R.string.origami_dock_hold_to_open, OrigamiPageId.DOCK, "dock_hold_to_open", "hold, long press, touch and hold, open dock", shownWhen = OrigamiRowCondition.DOCK_ON),
        e(R.string.origami_dock_pinned, OrigamiPageId.DOCK, "dock_pinned", "pinned apps, taskbar apps, custom", shownWhen = OrigamiRowCondition.DOCK_ON),
        e(R.string.origami_dock_pairs, OrigamiPageId.DOCK, "dock_pairs", "app pairs, pair, split, two apps", shownWhen = OrigamiRowCondition.DOCK_ON),
        e(R.string.origami_dock_recents, OrigamiPageId.DOCK, "dock_recents", "recent apps, recents, taskbar recents", shownWhen = OrigamiRowCondition.DOCK_ON),
        e(R.string.origami_dock_drawer_button_pref, OrigamiPageId.DOCK, "dock_drawer_button", "app drawer button, all apps", shownWhen = OrigamiRowCondition.DOCK_ON),
        e(R.string.origami_dock_auto_hide, OrigamiPageId.DOCK, "dock_auto_hide", "auto-hide, auto hide, timeout", shownWhen = OrigamiRowCondition.DOCK_ON),
        e(R.string.origami_dock_keyboard_mode, OrigamiPageId.DOCK, "dock_keyboard_mode", "keyboard, side handle, chat, typing", shownWhen = OrigamiRowCondition.DOCK_HIDE_KEYBOARD),
        e(R.string.origami_dock_hide_keyboard, OrigamiPageId.DOCK, "dock_hide_keyboard", "keyboard, window list, picture-in-picture, pip", shownWhen = OrigamiRowCondition.DOCK_ON),
        e(R.string.origami_dock_hide_fullscreen, OrigamiPageId.DOCK, "dock_hide_fullscreen", "full screen, fullscreen, games, video", shownWhen = OrigamiRowCondition.DOCK_ON),
        e(R.string.origami_dock_haptics, OrigamiPageId.DOCK, "dock_haptics", "haptics, vibration, dock", shownWhen = OrigamiRowCondition.DOCK_ON),
        e(R.string.origami_dock_shell_split, OrigamiPageId.DOCK, "dock_shell_split", "dock, split, split view, split screen, wmshell, shizuku, systemui, left, right", shownWhen = OrigamiRowCondition.DOCK_ON),
        e(R.string.origami_dock_split_cover, OrigamiPageId.DOCK, "dock_split_cover", "dock, split, flash, full screen, cover, preview, animation", shownWhen = OrigamiRowCondition.DOCK_ON),
        e(R.string.origami_dock_service, OrigamiPageId.DOCK, "dock_service", "accessibility, accessibility service, permission, restricted settings", shownWhen = OrigamiRowCondition.DOCK_ON),
        e(R.string.origami_dock_usage, OrigamiPageId.DOCK, "dock_usage", "usage access, usage stats, recents", shownWhen = OrigamiRowCondition.DOCK_ON),
        e(R.string.origami_dock_what_it_uses, OrigamiPageId.DOCK, "dock_what_it_uses", "privacy, disclosure, what it uses, permissions", shownWhen = OrigamiRowCondition.DOCK_ON),
        // Backup & import
        e(R.string.create_backup, OrigamiPageId.BACKUP, "create_backup", "backup, export, save settings"),
        e(R.string.restore_backup, OrigamiPageId.BACKUP, "restore_backup", "restore, restore backup, import backup"),
        e(R.string.origami_section_from_launcher, OrigamiPageId.BACKUP, "restore_nova", "import, another launcher, other launcher, switch launcher"),
        e(R.string.origami_nova_backup, OrigamiPageId.BACKUP, "restore_nova", "nova, nova launcher, novabackup, restore nova backup, import"),
        e(R.string.origami_layout_file, OrigamiPageId.BACKUP, "import_layout", "import layout, layout file, one ui, lawnchair, json, re-run layout import"),
        e(R.string.origami_undo_import, OrigamiPageId.BACKUP, "undo_import", "undo, undo import, undo restore, safety backup, put back"),
        e(R.string.origami_older_safety_backups, OrigamiPageId.BACKUP, "older_backups", "safety backups, older, undo, previous"),
        // About & troubleshooting
        e(R.string.origami_updates_title, OrigamiPageId.ABOUT, "updates", "updates, update, software update, new version, upgrade", shownWhen = OrigamiRowCondition.UPDATER),
        e(R.string.fold_debug_share_logs, OrigamiPageId.ABOUT, "share_logs", "logs, debug, debug logs, bug report, zip, troubleshooting"),
        e(R.string.origami_run_setup_again, OrigamiPageId.ABOUT, "setup_again", "setup, set up, welcome, run origami setup again, onboarding, troubleshooting"),
        e(R.string.origami_debug_menu, OrigamiPageId.ABOUT, "developer", "debug, debug menu, developer, developer options, logs", shownWhen = OrigamiRowCondition.DEVELOPER),
        e(R.string.origami_sister_apps, OrigamiPageId.ABOUT, "sister_glance", "sister apps, enhanced glance, enhanced feed, enhanced apps"),
        e(R.string.origami_credits, OrigamiPageId.ABOUT, "credits", "credits, lawnchair, launcher3, aosp, licence, license"),
        e(R.string.acknowledgements, OrigamiPageId.ABOUT, "acknowledgements", "acknowledgements, licences, licenses, open source"),
        e(R.string.origami_privacy_policy, OrigamiPageId.ABOUT, "privacy", "privacy, privacy policy, data"),
        e(R.string.origami_source_code, OrigamiPageId.ABOUT, "source_code", "source code, github, repository"),
        // About & troubleshooting › Updates
        e(R.string.origami_update_channel_label, OrigamiPageId.ABOUT_UPDATES, "update_channel", "update channel, updates, update, stable, nightly, beta, release, version"),
        e(R.string.origami_check_updates, OrigamiPageId.ABOUT_UPDATES, "check_updates", "check for updates, update, new build, up to date, download, install"),
        e(R.string.origami_update_latest_release, OrigamiPageId.ABOUT_UPDATES, "latest_build", "latest build, latest release, nightly, github, release notes, apk"),
        e(R.string.origami_auto_update_label, OrigamiPageId.ABOUT_UPDATES, "auto_update", "updates, update, automatic, daily, notification, nightly"),
        // Settings home
        // The first row of Settings itself: the result clears the search, showing it on top
        // Origami (1 Jan): both switches are at the top of Home screen ("Foldable screens"; foldables only)
        e(R.string.bplus_same_label, OrigamiPageId.HOME, "same_on_both", "same settings, both screens, cover screen mirroring, mirror, separate settings, inner screen, cover screen, per screen, split, undo", shownWhen = OrigamiRowCondition.FOLDABLE),
        e(R.string.sl_same_home_label, OrigamiPageId.HOME, "same_home", "same home screen, both screens, separate home screens, own home screen, cover screen mirroring, mirror, layout, apps and widgets, inner screen, cover screen, wide page", shownWhen = OrigamiRowCondition.FOLDABLE),
        OrigamiSearchEntry(R.string.origami_about_title, null, "about", "about, about origami, troubleshooting, version, build, build number, credits, licences, licenses, sister apps", route = About),
        // Developer options (searched only while its main switch is on)
        e(R.string.origami_dev_log_tags, OrigamiPageId.ABOUT_DEVELOPER, "log_tags", "fold log, tags, verbose, logcat"),
        e(R.string.origami_dev_crash_notification, OrigamiPageId.ABOUT_DEVELOPER, "crash_notification", "crash, bug report, notification"),
        e(R.string.origami_dev_test_crash, OrigamiPageId.ABOUT_DEVELOPER, "test_crash", "crash, test"),
        e(R.string.origami_slow_unfold, OrigamiPageId.ABOUT_DEVELOPER, "slow_unfold", "slow, unfold, animation, debug, screenshot, slow motion", shownWhen = OrigamiRowCondition.INNER_SCREEN, foldOnly = true),
        e(R.string.origami_dev_rest_toast, OrigamiPageId.ABOUT_DEVELOPER, "rest_toast", "rest, unfold, landing, toast", shownWhen = OrigamiRowCondition.INNER_SCREEN, foldOnly = true),
        e(R.string.origami_dev_frames_toast, OrigamiPageId.ABOUT_DEVELOPER, "frames_toast", "frames, jank, fps, frame rate, toast"),
        e(R.string.gesturenavcontract_label, OrigamiPageId.ABOUT_DEVELOPER, "gnc", "gesture nav contract, gesturenavcontract, experimental, animation, app to home, motion"),
        e(R.string.origami_dev_force_profile, OrigamiPageId.ABOUT_DEVELOPER, "force_profile", "screen profile, cover, inner, per screen", foldOnly = true),
        e(R.string.origami_dev_act_not_foldable, OrigamiPageId.ABOUT_DEVELOPER, "act_not_foldable", "not foldable, non-foldable, phone, other phones, simulate, hide fold options", shownWhen = OrigamiRowCondition.HARDWARE_FOLDS),
        e(R.string.origami_dev_dock_strip, OrigamiPageId.ABOUT_DEVELOPER, "dock_debug_strip", "dock, trigger strip, debug, touch, show strip", shownWhen = OrigamiRowCondition.INNER_SCREEN),
        e(R.string.origami_dev_feed_status, OrigamiPageId.ABOUT_DEVELOPER_TOOLS, "feed_status", "feed, overlay, enhanced feed, bound, trusted"),
        e(R.string.fold_debug_copy_feed, OrigamiPageId.ABOUT_DEVELOPER_TOOLS, "copy_feed", "feed, diagnostics, glass keys"),
        e(R.string.origami_dev_colours, OrigamiPageId.ABOUT_DEVELOPER_TOOLS, "colours_provider", "colours, colors, launcher colours, provider"),
        e(R.string.origami_dev_capabilities, OrigamiPageId.ABOUT_DEVELOPER_TOOLS, "capabilities", "blur, suggestions, recents, shizuku"),
        e(R.string.origami_dev_component_names, OrigamiPageId.ABOUT_DEVELOPER_TOOLS, "component_names", "component, package, activity, icon pack"),
        e(R.string.origami_dev_safety_backups, OrigamiPageId.ABOUT_DEVELOPER_TOOLS, "safety_backups", "safety backup, undo"),
        e(R.string.origami_dev_reset_tips, OrigamiPageId.ABOUT_DEVELOPER_TOOLS, "reset_tips", "tips, onboarding, bounce"),
        e(R.string.origami_dev_trust_feed, OrigamiPageId.ABOUT_DEVELOPER_TOOLS, "trust_feed", "feed, whitelist, signature", shownWhen = OrigamiRowCondition.DEBUG_BUILD),
    )

    /** The page titles themselves (a search for "Dock" opens the Dock page). */
    private val pages: List<OrigamiSearchEntry> = OrigamiPageId.entries
        // About & troubleshooting is found by the Settings home's own entry (route About)
        .filter { it != OrigamiPageId.ABOUT }
        .map { OrigamiSearchEntry(it.title, it, "", shownWhen = pageCondition(it), foldOnly = it.foldOnly) }

    fun search(context: Context, query: String, max: Int = 30): List<OrigamiSearchEntry> {
        val q = query.trim().lowercase()
        if (q.length < 2) return emptyList()
        // Rows (and pages) that aren't shown right now, e.g. What to show while Enhanced Glance supplies the cards
        return visible(pages + entries, holds(context))
            .mapNotNull { entry ->
                val label = context.getString(entry.label).lowercase()
                val words = entry.keywords.lowercase()
                val score = when {
                    label == q -> 0
                    label.startsWith(q) -> 1
                    label.split(' ', '-', '&').any { it.startsWith(q) } -> 2
                    words.split(',').any { it.trim().startsWith(q) } -> 3
                    label.contains(q) || words.contains(q) -> 4
                    else -> null
                } ?: return@mapNotNull null
                score to entry
            }
            .sortedBy { it.first }
            .map { it.second }
            .distinctBy { it.label to it.page }
            .take(max)
    }
}
