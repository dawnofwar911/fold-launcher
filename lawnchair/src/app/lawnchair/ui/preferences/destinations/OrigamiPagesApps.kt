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

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BorderColor
import androidx.compose.material.icons.outlined.Calculate
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.CallToAction
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material.icons.outlined.DynamicFeed
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FormatColorFill
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.ManageSearch
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Newspaper
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.SettingsEthernet
import androidx.compose.material.icons.outlined.Reorder
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Spellcheck
import androidx.compose.material.icons.outlined.Splitscreen
import androidx.compose.material.icons.outlined.Tab
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.VerticalAlignTop
import androidx.compose.material.icons.outlined.Vibration
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.lawnchair.hotseat.LawnchairHotseat
import app.lawnchair.nexuslauncher.OverlayCallbackImpl
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences.not
import app.lawnchair.preferences.preferenceManager
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.search.algorithms.LawnchairSearchAlgorithm
import app.lawnchair.smartspace.glance.app.EnhancedGlanceAppClient
import app.lawnchair.smartspace.glance.app.GlanceSourceMigration
import app.lawnchair.smartspace.glance.app.rememberEgGlanceActive
import app.lawnchair.smartspace.model.EnhancedGlanceAppSmartspace
import app.lawnchair.smartspace.model.LawnchairSmartspace
import app.lawnchair.smartspace.model.Smartspacer
import app.lawnchair.smartspace.provider.OnboardingProvider
import app.lawnchair.smartspace.provider.SmartspaceProvider
import app.lawnchair.ui.preferences.components.AppDrawerHapticFeedbackPreference
import app.lawnchair.ui.preferences.components.FeedPreference
import app.lawnchair.ui.preferences.components.HiddenAppsInSearchPreference
import app.lawnchair.ui.preferences.components.HomeLayoutSettings
import app.lawnchair.ui.preferences.components.colorpreference.ColorPreference
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.components.controls.MainSwitchPreference
import app.lawnchair.ui.preferences.components.controls.SliderPreference
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.layout.ExpandAndShrink
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.components.search.AppsSearchResultPreference
import app.lawnchair.ui.preferences.components.search.AsiSearchResultPreferences
import app.lawnchair.ui.preferences.components.search.CalculatorSearchResultPreference
import app.lawnchair.ui.preferences.components.search.DockSearchBarPreview
import app.lawnchair.ui.preferences.components.search.FilesSearchResultPreference
import app.lawnchair.ui.preferences.components.search.PeopleSearchResultPreference
import app.lawnchair.ui.preferences.components.search.RecentSearchesResultPreference
import app.lawnchair.ui.preferences.components.search.SearchAlgorithmPreference
import app.lawnchair.ui.preferences.components.search.SettingsSearchResultPreference
import app.lawnchair.ui.preferences.components.search.WebSuggestionsResultPreference
import app.lawnchair.ui.preferences.components.search.rememberHasPrivateSpace
import app.lawnchair.ui.preferences.navigation.AppDrawerFolder
import app.lawnchair.ui.preferences.navigation.AppDrawerHiddenApps
import app.lawnchair.ui.preferences.navigation.DockSearchProvider
import app.lawnchair.ui.preferences.navigation.Predictions
import app.lawnchair.util.EnhancedAppLinks
import com.android.launcher3.R

// ---- App drawer ----

@Composable
internal fun OrigamiAppsPage() {
    val prefs = preferenceManager()
    val prefs2 = preferenceManager2()
    val context = LocalContext.current
    val deck = prefs2.deckLayout.getAdapter().state.value
    val drawerList = prefs.drawerList.getAdapter()
    PreferenceGroup(heading = stringResource(R.string.layout)) {
        // App drawer, or apps on the home screen (Lawnchair's Deck layout, beta)
        OrigamiAnchor("apps_screen", segmented = true) {
            HomeLayoutSettings(
                label = stringResource(R.string.origami_apps_screen),
                drawerLabel = stringResource(R.string.origami_card_app_drawer),
                deckLabel = stringResource(R.string.origami_apps_on_home_beta),
            )
        }
        if (!deck) {
            OrigamiAnchor("drawer_style", segmented = true) {
                DrawerLayoutPreference(
                    drawerList,
                    label = stringResource(R.string.origami_drawer_style),
                    listLabel = stringResource(R.string.origami_drawer_style_list),
                    foldersLabel = stringResource(R.string.origami_drawer_style_folders),
                )
            }
            if (!drawerList.state.value) {
                OrigamiRouteRow(label = R.string.app_drawer_folder, destination = AppDrawerFolder, anchor = "drawer_folders", icon = Icons.Outlined.Folder)
            }
            if (isFoldableDevice) {
                // Each used on one screen only (ScreenOnly): two panes on the inner screen,
                // compact rows on the cover
                OrigamiAnchor("fold_aware", icon = Icons.Outlined.Splitscreen, screenOnly = ScreenScope.Screen.INNER) {
                    SwitchPreference(
                        adapter = prefs2.foldAwareDrawer.getAdapter(),
                        label = stringResource(id = R.string.fold_drawer_fold_aware_label),
                        description = stringResource(id = R.string.fold_drawer_fold_aware_description),
                    )
                }
                OrigamiAnchor("compact_cover", screenOnly = ScreenScope.Screen.COVER) {
                    SwitchPreference(
                        adapter = prefs2.foldDrawerCompactCover.getAdapter(),
                        label = stringResource(id = R.string.fold_drawer_compact_cover_label),
                        description = stringResource(id = R.string.fold_drawer_compact_cover_description),
                    )
                }
            }
        }
    }
    // The rest of the page is the drawer's: hidden while apps live on the home screen
    ExpandAndShrink(visible = !deck) {
        Column {
            val labels = prefs2.showIconLabelsInDrawer.getAdapter()
            PreferenceGroup(heading = stringResource(R.string.origami_section_grid_icons)) {
                OrigamiAnchor("drawer_columns") {
                    // Same settings on: one count for both screens; off: "Cover x · Inner y" (ScreenPairs)
                    ScreenPairRow(
                        label = stringResource(id = R.string.app_drawer_columns),
                        valueRange = 3..10,
                        cover = prefs2.drawerColumns.getAdapter(),
                        inner = prefs2.drawerColumnsUnfolded.getAdapter(),
                        same = prefs.foldDrawerColumnsSame.getAdapter(),
                    )
                }
                OrigamiAnchor("drawer_row_height") {
                    SliderPreference(
                        adapter = prefs2.drawerCellHeightFactor.getAdapter(),
                        label = stringResource(id = R.string.row_height_label),
                        valueRange = 0.3F..1.5F,
                        step = 0.1F,
                        showAsPercentage = true,
                    )
                }
                OrigamiAnchor("drawer_icon_size") {
                    SliderPreference(
                        label = stringResource(id = R.string.icon_sizes),
                        adapter = prefs2.drawerIconSizeFactor.getAdapter(),
                        step = 0.1f,
                        valueRange = 0.5F..1.5F,
                        showAsPercentage = true,
                    )
                }
                OrigamiAnchor("drawer_labels", icon = Icons.AutoMirrored.Outlined.Label) {
                    Column {
                        SwitchPreference(adapter = labels, label = stringResource(id = R.string.show_labels))
                        ExpandAndShrink(visible = labels.state.value) {
                            Column {
                                SliderPreference(
                                    label = stringResource(id = R.string.label_size),
                                    adapter = prefs2.drawerIconLabelSizeFactor.getAdapter(),
                                    step = 0.1F,
                                    valueRange = 0.5F..1.5F,
                                    showAsPercentage = true,
                                )
                                SwitchPreference(adapter = prefs2.twoLineAllApps.getAdapter(), label = stringResource(R.string.twoline_label))
                            }
                        }
                    }
                }
            }
            val hiddenApps = prefs2.hiddenApps.getAdapter().state.value
            PreferenceGroup(heading = stringResource(R.string.origami_section_your_apps)) {
                OrigamiRouteRow(
                    label = R.string.hidden_apps_label,
                    destination = AppDrawerHiddenApps,
                    anchor = "hidden_apps",
                    subtitle = context.resources.getQuantityString(R.plurals.apps_count, hiddenApps.size, hiddenApps.size),
                    icon = Icons.Outlined.VisibilityOff,
                )
                OrigamiRouteRow(label = R.string.suggestion_pref_screen_title, destination = Predictions, anchor = "suggestions", icon = Icons.Outlined.Lightbulb)
            }
            PreferenceGroup {
                OrigamiNavRow(OrigamiPageId.APPS_ADVANCED, subtitle = stringResource(R.string.origami_apps_advanced_summary), icon = Icons.Outlined.Tune)
            }
        }
    }
}

@Composable
internal fun OrigamiAppsAdvancedPage() {
    val prefs = preferenceManager()
    val prefs2 = preferenceManager2()
    val opacity = prefs.drawerOpacity.getAdapter()
    PreferenceGroup(heading = stringResource(R.string.origami_section_look)) {
        OrigamiAnchor("drawer_bg", icon = Icons.Outlined.FormatColorFill) {
            OrigamiColorOpacityRow(
                label = stringResource(R.string.origami_background),
                colorPref = prefs2.appDrawerBackgroundColor,
                opacitySummary = "${(opacity.state.value * 100).toInt()}%",
            ) {
                SliderPreference(
                    label = stringResource(id = R.string.background_opacity),
                    adapter = prefs.drawerOpacity.getAdapter(),
                    step = 0.1f,
                    valueRange = 0F..1F,
                    showAsPercentage = true,
                )
            }
        }
        val tabBg = prefs2.workProfileTabContainerBackground.getAdapter()
        OrigamiAnchor("tab_bg", icon = Icons.Outlined.Tab) {
            Column {
                SwitchPreference(
                    label = stringResource(id = R.string.work_profile_tab_container_background_label),
                    adapter = tabBg,
                )
                ColorPreference(preference = prefs2.workProfileTabBackgroundColor)
            }
        }
        OrigamiAnchor("drawer_search_bg", icon = Icons.Outlined.Search) {
            SwitchPreference(
                label = stringResource(id = R.string.pref_all_apps_search_bar_background),
                adapter = prefs2.appDrawerSearchBarBackground.getAdapter(),
            )
        }
    }
    PreferenceGroup(heading = stringResource(R.string.origami_section_spacing)) {
        OrigamiAnchor("drawer_side_padding") {
            SliderPreference(
                adapter = prefs2.drawerLeftRightMarginFactor.getAdapter(),
                label = stringResource(id = R.string.app_drawer_indent_label),
                valueRange = 0.0F..1.5F,
                step = 0.05F,
                showAsPercentage = true,
            )
        }
        OrigamiAnchor("drawer_top_padding") {
            SliderPreference(
                adapter = prefs2.drawerPaddingTopFactor.getAdapter(),
                label = stringResource(id = R.string.top_padding_label),
                valueRange = 1.0F..2.0F,
                step = 0.05F,
                showAsPercentage = true,
            )
        }
    }
    PreferenceGroup(heading = stringResource(R.string.origami_section_behaviour)) {
        OrigamiAnchor("remember_position", icon = Icons.Outlined.History) {
            SwitchPreference(
                label = stringResource(id = R.string.pref_all_apps_remember_position_title),
                description = stringResource(id = R.string.pref_all_apps_remember_position_description),
                adapter = prefs2.rememberPosition.getAdapter(),
            )
        }
        OrigamiAnchor("scrollbar", icon = Icons.Outlined.DragHandle) {
            SwitchPreference(label = stringResource(id = R.string.pref_all_apps_show_scrollbar_title), adapter = prefs2.showScrollbar.getAdapter())
        }
        OrigamiAnchor("drawer_haptics", icon = Icons.Outlined.Vibration) { AppDrawerHapticFeedbackPreference() }
    }
}

// ---- Search ----

@Composable
internal fun OrigamiSearchPage() {
    val prefs2 = preferenceManager2()
    val mode = prefs2.hotseatMode.getAdapter().state.value
    val provider = prefs2.hotseatQsbProvider.getAdapter().state.value
    PreferenceGroup {
        OrigamiNavRow(
            OrigamiPageId.SEARCH_DOCK_BAR,
            label = R.string.search_bar_label,
            anchor = "dock_search_bar",
            subtitle = stringResource(mode.nameResourceId) + if (mode == LawnchairHotseat) " · " + stringResource(provider.name) else "",
            icon = Icons.Outlined.Search,
        )
    }
    PreferenceGroup(heading = stringResource(R.string.origami_section_app_search)) {
        OrigamiAnchor("drawer_search_bar", icon = Icons.Outlined.ManageSearch) {
            SwitchPreference(adapter = !prefs2.hideAppDrawerSearchBar.getAdapter(), label = stringResource(id = R.string.show_app_search_bar))
        }
        OrigamiAnchor("auto_keyboard", icon = Icons.Outlined.Keyboard) {
            SwitchPreference(
                adapter = prefs2.autoShowKeyboardInDrawer.getAdapter(),
                label = stringResource(id = R.string.pref_search_auto_show_keyboard),
                description = stringResource(id = R.string.fold_search_auto_keyboard_description),
            )
        }
        OrigamiAnchor("pixel_search", icon = Icons.Outlined.ViewAgenda) {
            SwitchPreference(
                adapter = prefs2.foldPixelSearch.getAdapter(),
                label = stringResource(id = R.string.fold_search_pixel_label),
                description = stringResource(id = R.string.fold_search_pixel_description),
            )
        }
    }
    PreferenceGroup(heading = stringResource(R.string.origami_section_results)) {
        OrigamiNavRow(OrigamiPageId.SEARCH_RESULTS, subtitle = stringResource(R.string.origami_what_to_search_summary), icon = Icons.Outlined.Checklist)
        OrigamiAnchor("search_algorithm", icon = Icons.Outlined.ManageSearch) { SearchAlgorithmPreference() }
        OrigamiAnchor("fuzzy_search", icon = Icons.Outlined.Spellcheck) {
            SwitchPreference(
                adapter = prefs2.enableFuzzySearch.getAdapter(),
                label = stringResource(id = R.string.fuzzy_search_title),
                description = stringResource(id = R.string.fuzzy_search_desc),
            )
        }
    }
    val hasPrivateSpace = rememberHasPrivateSpace()
    val hiddenApps = prefs2.hiddenApps.getAdapter().state.value
    if (hasPrivateSpace || hiddenApps.isNotEmpty()) {
        PreferenceGroup(heading = stringResource(R.string.origami_section_privacy)) {
            if (hasPrivateSpace) {
                OrigamiAnchor("hide_private_space", icon = Icons.Outlined.Security) {
                    SwitchPreference(
                        adapter = prefs2.hidePrivateSpaceInSearch.getAdapter(),
                        label = stringResource(id = R.string.hide_private_space_in_search_results),
                    )
                }
            }
            if (hiddenApps.isNotEmpty()) {
                OrigamiAnchor("hidden_in_search", icon = Icons.Outlined.VisibilityOff) { HiddenAppsInSearchPreference() }
            }
        }
    }
}

@Composable
internal fun OrigamiSearchDockBarPage() {
    val prefs = preferenceManager()
    val prefs2 = preferenceManager2()
    val dockShown = prefs2.isHotseatEnabled.getAdapter().state.value
    val mode = prefs2.hotseatMode.getAdapter().state.value
    if (!dockShown || mode != LawnchairHotseat) {
        PreferenceGroup {
            ClickablePreference(
                label = stringResource(R.string.origami_dock_search_unavailable),
                subtitle = stringResource(R.string.origami_dock_search_unavailable_summary),
                onClick = { },
            )
        }
        return
    }
    val provider = prefs2.hotseatQsbProvider.getAdapter().state.value
    val themed = prefs2.themedHotseatQsb.getAdapter()
    val corner = prefs.hotseatQsbCornerRadius.getAdapter()
    val alpha = prefs.hotseatQsbAlpha.getAdapter()
    val stroke = prefs.hotseatQsbStrokeWidth.getAdapter()
    val strokeColor = prefs2.strokeColorStyle.getAdapter()
    DockSearchBarPreview(
        provider = provider,
        themed = themed.state.value,
        cornerRadiusFactor = corner.state.value,
        transparency = alpha.state.value,
        strokeWidth = stroke.state.value,
        strokeColor = strokeColor.state.value,
    )
    // Where the bar sits is on the Dock page; this page is what it does and how it looks (P10)
    val above = prefs2.dockSearchAboveDock.getAdapter().state.value
    PreferenceGroup {
        OrigamiNavRow(
            OrigamiPageId.HOME_DOCK,
            label = R.string.origami_search_bar_in_dock,
            anchor = "search_bar_in_dock",
            subtitle = stringResource(if (above) R.string.dock_search_position_above else R.string.dock_search_position_below),
            icon = Icons.Outlined.CallToAction,
        )
    }
    PreferenceGroup(heading = stringResource(R.string.origami_section_what_it_does)) {
        OrigamiRouteRow(
            label = R.string.search_provider,
            destination = DockSearchProvider,
            anchor = "search_provider",
            subtitle = stringResource(provider.name),
            icon = Icons.Outlined.TravelExplore,
        )
        OrigamiAnchor("dock_opens_drawer", icon = Icons.Outlined.Search) {
            SwitchPreference(
                adapter = prefs2.dockSearchOpensDrawer.getAdapter(),
                label = stringResource(id = R.string.origami_search_tap_opens_app_search),
                description = stringResource(id = R.string.fold_search_dock_opens_drawer_description),
            )
        }
        OrigamiAnchor("match_dock_bar", icon = Icons.Outlined.Mic) {
            SwitchPreference(
                label = stringResource(R.string.origami_search_same_buttons),
                description = stringResource(R.string.allapps_match_qsb_style_description),
                adapter = prefs2.matchHotseatQsbStyle.getAdapter(),
            )
        }
    }
    PreferenceGroup(heading = stringResource(R.string.origami_section_look_short)) {
        OrigamiAnchor("qsb_accent", icon = Icons.Outlined.Palette) {
            SwitchPreference(adapter = themed, label = stringResource(id = R.string.apply_accent_color_label))
        }
        OrigamiAnchor("qsb_radius") {
            SliderPreference(
                label = stringResource(id = R.string.corner_radius_label),
                adapter = corner,
                step = 0.05F,
                valueRange = 0F..1F,
                showAsPercentage = true,
            )
        }
        OrigamiAnchor("qsb_opacity") {
            SliderPreference(
                label = stringResource(id = R.string.qsb_hotseat_background_transparency),
                adapter = alpha,
                step = 5,
                valueRange = 0..100,
                showUnit = "%",
            )
        }
        OrigamiAnchor("qsb_outline") {
            SliderPreference(
                label = stringResource(id = R.string.qsb_hotseat_stroke_width),
                adapter = stroke,
                step = 1f,
                valueRange = 0f..10f,
                showUnit = "vw",
            )
        }
        if (stroke.state.value > 0f) {
            OrigamiAnchor("qsb_outline_color", icon = Icons.Outlined.BorderColor) { ColorPreference(preference = prefs2.strokeColorStyle) }
        }
    }
}

@Composable
internal fun OrigamiSearchResultsPage() {
    val algorithm = preferenceManager2().searchAlgorithm.getAdapter().state.value
    PreferenceGroup(heading = stringResource(R.string.origami_section_on_this_phone)) {
        OrigamiAnchor("result_apps", icon = Icons.Outlined.Apps) { AppsSearchResultPreference() }
        when (algorithm) {
            LawnchairSearchAlgorithm.ASI_SEARCH -> OrigamiAnchor("result_asi", icon = Icons.Outlined.Apps) { Column { AsiSearchResultPreferences() } }
            LawnchairSearchAlgorithm.LOCAL_SEARCH -> {
                OrigamiAnchor("result_people", icon = Icons.Outlined.Person) { PeopleSearchResultPreference() }
                OrigamiAnchor("result_files", icon = Icons.Outlined.InsertDriveFile) { FilesSearchResultPreference() }
                OrigamiAnchor("result_settings", icon = Icons.Outlined.Settings) { SettingsSearchResultPreference() }
                OrigamiAnchor("result_calculator", icon = Icons.Outlined.Calculate) { CalculatorSearchResultPreference() }
            }
            else -> Unit
        }
    }
    if (algorithm == LawnchairSearchAlgorithm.LOCAL_SEARCH) {
        PreferenceGroup(heading = stringResource(R.string.origami_section_history_web)) {
            OrigamiAnchor("result_recent", icon = Icons.Outlined.History) { RecentSearchesResultPreference() }
            OrigamiAnchor("result_web", icon = Icons.Outlined.Public) { WebSuggestionsResultPreference() }
        }
    }
}

// ---- Glance & Feed ----

@Composable
internal fun OrigamiGlancePage() {
    val prefs2 = preferenceManager2()
    val context = LocalContext.current
    val modeAdapter = prefs2.smartspaceMode.getAdapter()
    val mode = modeAdapter.state.value
    val modeIsLawnchair = mode == LawnchairSmartspace || mode == EnhancedGlanceAppSmartspace
    // What to show and Date & time set up the built-in Glance; while Enhanced Glance supplies the
    // cards its own settings decide them, so they are hidden (and left out of search) until the
    // built-in Glance is in use again, including Enhanced Glance's fallback to the built-in cards.
    val builtInContent = rememberBuiltInGlanceContentShown()
    val appSupplying = mode == EnhancedGlanceAppSmartspace && !builtInContent
    val egGlance = rememberEgGlanceActive()
    MainSwitchPreference(
        adapter = prefs2.enableSmartspace.getAdapter(),
        label = stringResource(R.string.smartspace_widget_toggle_label),
        description = stringResource(id = R.string.smartspace_widget_toggle_description).takeIf { modeIsLawnchair },
    ) {
        Column {
            if (modeIsLawnchair) SmartspacePreview()
            PreferenceGroup(heading = stringResource(R.string.origami_section_glance)) {
                OrigamiAnchor("glance_provider", icon = Icons.Outlined.AutoAwesome) { SmartspaceProviderPreference(adapter = modeAdapter) }
                // Origami set up but not the home app: Enhanced Glance uses its own settings until it is
                if (egGlance) OrigamiGlanceNotHomeNote()
                // Where and how big the Glance is: Enhanced Glance hosting settings, only while it is
                // the Glance source; otherwise the Glance is laid out as upstream Lawnchair (EgGlanceState)
                if (egGlance) OrigamiAnchor("glance_placement", icon = Icons.Outlined.VerticalAlignTop) { GlancePlacementPreference() }
                // glance-settings v1: one row for the size and look of the Glance on both screens
                // (inner: width + height, cover: height, look: plate), tagged, no differs dots
                if (egGlance) OrigamiAnchor("glance_size", icon = Icons.Outlined.SettingsEthernet, keys = emptyList()) { OrigamiGlanceSizeRow() }
                // While the last resize can be undone: the fallback to home's Undo snackbar
                if (egGlance) GlanceResizeUndoRow()
            }
            // glance-settings v1: Origami's wide switch + Enhanced Glance's layout options, together
            if (egGlance) OrigamiEgLayoutGroup()
            EnhancedGlanceAppOffer(adapter = modeAdapter)
            if (builtInContent || appSupplying || mode == Smartspacer) {
                PreferenceGroup(heading = stringResource(R.string.origami_section_content)) {
                    if (builtInContent) OrigamiNavRow(OrigamiPageId.GLANCE_CARDS, icon = Icons.Outlined.Checklist)
                    if (builtInContent) OrigamiNavRow(OrigamiPageId.GLANCE_DATE_TIME, icon = Icons.Outlined.Schedule)
                    // Enhanced Glance's cards: what they show and their order are set in its own settings
                    if (appSupplying) OrigamiAnchor("card_order", icon = Icons.Outlined.Reorder) { EnhancedGlanceAppOrderLink() }
                    if (mode == Smartspacer) {
                        OrigamiAnchor("smartspacer", icon = Icons.Outlined.Widgets) {
                            Column {
                                SliderPreference(
                                    label = stringResource(R.string.maximum_number_of_targets),
                                    adapter = prefs2.smartspacerMaxCount.getAdapter(),
                                    valueRange = 5..15,
                                    step = 1,
                                )
                                ClickablePreference(label = stringResource(R.string.open_smartspacer_settings)) {
                                    context.packageManager
                                        .getLaunchIntentForPackage(com.kieronquinn.app.smartspacer.sdk.SmartspacerConstants.SMARTSPACER_PACKAGE_NAME)
                                        ?.let { context.startActivity(it) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    val feedAvailable = OverlayCallbackImpl.minusOneAvailable(context)
    val feed = prefs2.enableFeed.getAdapter()
    PreferenceGroup(heading = stringResource(R.string.minus_one)) {
        OrigamiAnchor("feed", icon = Icons.Outlined.Newspaper) {
            SwitchPreference(
                adapter = feed,
                label = stringResource(id = R.string.minus_one_enable),
                description = if (feedAvailable) null else stringResource(id = R.string.minus_one_unavailable),
                enabled = feedAvailable,
            )
        }
        if (feedAvailable && feed.state.value) {
            OrigamiAnchor("feed_provider", icon = Icons.Outlined.DynamicFeed) { FeedPreference() }
        }
    }
    OrigamiEnhancedAppsGroup()
}

/** Enhanced Glance (status · Open / Allow / Get) and Enhanced Feed (Open settings / Get). */
@Composable
private fun OrigamiEnhancedAppsGroup() {
    val context = LocalContext.current
    val client = remember { EnhancedGlanceAppClient.get(context) }
    val status by client.status.collectAsState()
    val installed by client.installed.collectAsState()
    var permitted by remember { mutableStateOf(client.hasPermission()) }
    val permissionLauncher = rememberEnhancedGlancePermissionLauncher { permitted = client.hasPermission() }
    var glance by remember { mutableStateOf(EnhancedAppLinks.installedVersion(context, EnhancedAppLinks.GLANCE_PACKAGE)) }
    var feed by remember { mutableStateOf(EnhancedAppLinks.installedVersion(context, EnhancedAppLinks.FEED_PACKAGE)) }
    LaunchedEffect(Unit) { client.refresh() }
    LifecycleResumeEffect(Unit) {
        glance = EnhancedAppLinks.installedVersion(context, EnhancedAppLinks.GLANCE_PACKAGE)
        feed = EnhancedAppLinks.installedVersion(context, EnhancedAppLinks.FEED_PACKAGE)
        permitted = client.hasPermission()
        onPauseOrDispose { }
    }
    val feedOn = preferenceManager2().enableFeed.getAdapter().state.value
    val needsAllow = glance != null && (!permitted || status == EnhancedGlanceAppClient.Status.NO_PERMISSION)
    PreferenceGroup(heading = stringResource(R.string.origami_section_enhanced_apps)) {
        OrigamiAnchor("enhanced_glance", icon = Icons.Outlined.AutoAwesome) {
            ClickablePreference(
                label = stringResource(R.string.origami_enhanced_glance_app),
                subtitle = if (glance != null) {
                    stringResource(R.string.origami_setup_installed, glance!!) + " · " +
                        stringResource(statusRes(status, installed, permitted)) + " · " +
                        stringResource(if (needsAllow) R.string.enhanced_glance_app_allow else R.string.origami_card_app_open)
                } else {
                    stringResource(R.string.origami_card_app_get)
                },
            ) {
                if (needsAllow) {
                    runCatching { permissionLauncher.launch(client.permissionIntent(context)) }
                } else {
                    EnhancedAppLinks.openSettingsOrDownload(context, EnhancedAppLinks.GLANCE_PACKAGE, EnhancedAppLinks.GLANCE_DOWNLOAD)
                }
            }
        }
        OrigamiAnchor("enhanced_feed", icon = Icons.Outlined.Newspaper) {
            ClickablePreference(
                label = stringResource(R.string.origami_enhanced_feed_app),
                subtitle = if (feed != null) {
                    stringResource(R.string.origami_setup_installed, feed!!) + " · " +
                        (if (feedOn) "" else stringResource(R.string.origami_enhanced_feed_off) + " · ") +
                        stringResource(R.string.origami_card_app_open)
                } else {
                    stringResource(R.string.origami_card_app_get)
                },
            ) {
                EnhancedAppLinks.openSettingsOrDownload(context, EnhancedAppLinks.FEED_PACKAGE, EnhancedAppLinks.FEED_DOWNLOAD)
            }
        }
    }
}

/**
 * Whether the built-in Glance's content settings apply now ([GlanceSourceMigration.builtInContentApplies]):
 * the built-in provider, or Enhanced Glance while its cards aren't there (the built-in cards are drawn).
 */
@Composable
private fun rememberBuiltInGlanceContentShown(): Boolean {
    val context = LocalContext.current
    val mode = preferenceManager2().smartspaceMode.getAdapter().state.value
    val client = remember { EnhancedGlanceAppClient.get(context) }
    val cards by client.targets.collectAsState()
    return GlanceSourceMigration.builtInContentApplies(mode.toString(), appSupplyingCards = cards != null)
}

/**
 * In place of What to show / Date & time when they don't apply (a link or an old search result
 * opened the page while Enhanced Glance supplies the cards, or another provider is chosen).
 */
@Composable
private fun OrigamiGlanceBuiltInOnlyNote() {
    val context = LocalContext.current
    val appIsProvider = preferenceManager2().smartspaceMode.getAdapter().state.value == EnhancedGlanceAppSmartspace
    PreferenceGroup {
        OrigamiAnchor("built_in_only", icon = Icons.Outlined.AutoAwesome) {
            if (appIsProvider) {
                ClickablePreference(
                    label = stringResource(R.string.origami_glance_built_in_only_title),
                    subtitle = stringResource(R.string.origami_glance_built_in_only_eg),
                ) {
                    EnhancedAppLinks.openSettings(context, EnhancedGlanceAppClient.get(context).appPackage())
                }
            } else {
                ClickablePreference(
                    label = stringResource(R.string.origami_glance_built_in_only_title),
                    subtitle = stringResource(R.string.origami_glance_built_in_only_other),
                    onClick = {},
                )
            }
        }
    }
}

@Composable
internal fun OrigamiGlanceCardsPage() {
    if (!rememberBuiltInGlanceContentShown()) return OrigamiGlanceBuiltInOnlyNote()
    val context = LocalContext.current
    val provider = SmartspaceProvider.INSTANCE.get(context)
    val appIsProvider = preferenceManager2().smartspaceMode.getAdapter().state.value == EnhancedGlanceAppSmartspace
    PreferenceGroup(heading = stringResource(R.string.origami_section_cards)) {
        provider.dataSources
            .asSequence()
            // Origami: Lawnchair's welcome card is left out (Origami has its own first-run setup)
            .filter { it.isAvailable && it !is OnboardingProvider }
            .forEach {
                key(it.providerName) {
                    OrigamiAnchor("source_${it.providerName}") {
                        SwitchPreference(adapter = it.enabledPref.getAdapter(), label = stringResource(id = it.providerName))
                    }
                }
            }
        if (appIsProvider) OrigamiAnchor("card_order", icon = Icons.Outlined.Reorder) { EnhancedGlanceAppOrderLink() }
    }
}

@Composable
internal fun OrigamiGlanceDateTimePage() {
    if (!rememberBuiltInGlanceContentShown()) return OrigamiGlanceBuiltInOnlyNote()
    val prefs2 = preferenceManager2()
    val calendar = prefs2.smartspaceCalendar.getAdapter().state.value
    val showDate = prefs2.smartspaceShowDate.getAdapter()
    val showTime = prefs2.smartspaceShowTime.getAdapter()
    // Date or time must stay on
    val minimum = !showDate.state.value || !showTime.state.value
    val custom = calendar.formatCustomizationSupport
    PreferenceGroup(heading = stringResource(R.string.origami_section_date)) {
        if (custom) {
            OrigamiAnchor("show_date", icon = Icons.Outlined.CalendarToday) {
                SwitchPreference(
                    adapter = showDate,
                    label = stringResource(id = R.string.smartspace_date),
                    enabled = if (showDate.state.value) !minimum else true,
                )
            }
        }
        if (!custom || showDate.state.value) OrigamiAnchor("calendar", icon = Icons.Outlined.Event) { SmartspaceCalendarPreference() }
    }
    if (custom) {
        PreferenceGroup(heading = stringResource(R.string.origami_section_time)) {
            OrigamiAnchor("show_time", icon = Icons.Outlined.Schedule) {
                SwitchPreference(
                    adapter = showTime,
                    label = stringResource(id = R.string.smartspace_time),
                    enabled = if (showTime.state.value) !minimum else true,
                )
            }
            if (showTime.state.value) OrigamiAnchor("time_format", segmented = true) { SmartspaceTimeFormatPreference() }
        }
    }
}
