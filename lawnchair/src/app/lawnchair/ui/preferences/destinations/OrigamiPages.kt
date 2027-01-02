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

import android.hardware.Sensor
import android.hardware.SensorManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.AllInclusive
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.BlurOn
import androidx.compose.material.icons.outlined.CallToAction
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FilterNone
import androidx.compose.material.icons.outlined.FitScreen
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FormatColorFill
import androidx.compose.material.icons.outlined.FormatColorText
import androidx.compose.material.icons.outlined.Gradient
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Interests
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LooksOne
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Opacity
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.Padding
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.RoundedCorner
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material.icons.outlined.ScreenRotationAlt
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SignalCellularAlt
import androidx.compose.material.icons.outlined.SpaceBar
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.ViewColumn
import androidx.compose.material.icons.outlined.ViewWeek
import androidx.compose.material.icons.outlined.Wallpaper
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material.icons.outlined.WidthNormal
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lawnchair.LawnchairApp
import app.lawnchair.data.iconoverride.IconOverrideRepository
import app.lawnchair.folderstyle.FoldFolderStyle
import app.lawnchair.hotseat.HomeDockStyle
import app.lawnchair.preferences.RegisterPerScreenKeys
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences.preferenceManager
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.theme.color.ColorOption
import app.lawnchair.ui.ModalBottomSheetContent
import app.lawnchair.ui.preferences.LocalNavController
import app.lawnchair.ui.preferences.components.NotificationDotsPreference
import app.lawnchair.ui.preferences.components.ScreenOnlyNote
import app.lawnchair.ui.preferences.components.colorpreference.ColorPreference
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.components.controls.MainSwitchPreference
import app.lawnchair.ui.preferences.components.controls.SliderPreference
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.layout.ExpandAndShrink
import app.lawnchair.ui.preferences.components.layout.OrigamiRowDecor
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.components.layout.PreferenceTemplate
import app.lawnchair.ui.preferences.components.notificationDotsEnabled
import app.lawnchair.ui.preferences.components.notificationServiceEnabled
import app.lawnchair.ui.preferences.navigation.ColorSelection
import app.lawnchair.ui.preferences.navigation.HomeScreenGrid
import app.lawnchair.ui.preferences.navigation.HomeScreenPopupEditor
import app.lawnchair.ui.util.bottomSheetHandler
import app.lawnchair.util.collectAsStateBlocking
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.LauncherSettings
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.patrykmichalik.opto.domain.Preference
import kotlinx.coroutines.launch

/**
 * Origami: what each Settings page holds (PLAN.md §5). One control per row, sections of at most
 * six rows; each row is wrapped in an [OrigamiAnchor] whose key the settings search lands on.
 */
@Composable
fun OrigamiPageContent(page: OrigamiPageId) {
    when (page) {
        OrigamiPageId.HOME -> OrigamiHomePage()
        OrigamiPageId.HOME_GRID -> OrigamiHomeGridPage()
        OrigamiPageId.HOME_DOCK -> OrigamiHomeDockPage()
        OrigamiPageId.HOME_DOCK_SPACING -> OrigamiHomeDockSpacingPage()
        OrigamiPageId.HOME_FOLDERS -> OrigamiHomeFoldersPage()
        OrigamiPageId.HOME_FOLDERS_CLOSED -> OrigamiHomeFoldersClosedPage()
        OrigamiPageId.HOME_FOLDERS_OPEN -> OrigamiHomeFoldersOpenPage()
        OrigamiPageId.HOME_WIDGETS -> OrigamiHomeWidgetsPage()
        OrigamiPageId.HOME_DOTS -> OrigamiHomeDotsPage()
        OrigamiPageId.HOME_ADVANCED -> OrigamiHomeAdvancedPage()
        OrigamiPageId.APPS -> OrigamiAppsPage()
        OrigamiPageId.APPS_ADVANCED -> OrigamiAppsAdvancedPage()
        OrigamiPageId.SEARCH -> OrigamiSearchPage()
        OrigamiPageId.SEARCH_DOCK_BAR -> OrigamiSearchDockBarPage()
        OrigamiPageId.SEARCH_RESULTS -> OrigamiSearchResultsPage()
        OrigamiPageId.GLANCE -> OrigamiGlancePage()
        OrigamiPageId.GLANCE_CARDS -> OrigamiGlanceCardsPage()
        OrigamiPageId.GLANCE_DATE_TIME -> OrigamiGlanceDateTimePage()
        OrigamiPageId.GLANCE_SIZE -> OrigamiGlanceSizePage()
        OrigamiPageId.LOOK -> OrigamiLookPage()
        OrigamiPageId.LOOK_ICON_DETAILS -> OrigamiLookIconDetailsPage()
        OrigamiPageId.LOOK_FONTS -> OrigamiLookFontsPage()
        OrigamiPageId.LOOK_GLASS -> GlassBlurContent()
        OrigamiPageId.LOOK_UNFOLD -> OrigamiLookUnfoldPage()
        OrigamiPageId.GESTURES -> OrigamiGesturesPage()
        OrigamiPageId.GESTURES_RECENTS -> OrigamiGesturesRecentsPage()
        OrigamiPageId.DOCK -> OrigamiDockPage()
        OrigamiPageId.DOCK_PINNED -> OrigamiDockPinnedPage()
        OrigamiPageId.BACKUP -> OrigamiBackupPage()
        OrigamiPageId.BACKUP_OLDER -> app.lawnchair.backup.ui.OlderSafetyBackupsContent()
        OrigamiPageId.ABOUT -> app.lawnchair.ui.preferences.about.OrigamiAboutPage()
        OrigamiPageId.ABOUT_UPDATES -> app.lawnchair.ui.preferences.about.OrigamiUpdatesPage()
        OrigamiPageId.ABOUT_DEVELOPER -> OrigamiDeveloperPage()
        OrigamiPageId.ABOUT_DEVELOPER_TOOLS -> OrigamiDeveloperToolsPage()
    }
}

// ---- Shared helpers ----

/** Whether the pill is on the inner screen (rows kept per fold state follow it). */
@Composable
internal fun editingInner(): Boolean {
    val ui by ScreenScope.uiState.collectAsState()
    return ui.editing == ScreenScope.Screen.INNER
}

/** Whether this device folds: [app.lawnchair.preferences.FoldDevice], the one check. */
internal val isFoldableDevice: Boolean
    get() = app.lawnchair.preferences.FoldDevice.isFoldable

/**
 * One row for a colour and its opacity: shows both, and opens a sheet with the colour (its picker)
 * and an opacity slider ([opacity]).
 */
@Composable
internal fun OrigamiColorOpacityRow(
    label: String,
    colorPref: Preference<ColorOption, String, Preferences.Key<String>>,
    opacitySummary: String,
    opacity: @Composable () -> Unit,
) {
    val sheet = bottomSheetHandler
    val navController = LocalNavController.current
    val color = colorPref.getAdapter().state.value
    // B+ (P20): inside a split row's dialog (one half per screen) the colour and opacity are drawn
    // in place, and the colour page opens for that half's screen; a sheet would open behind the dialog
    val pinned = app.lawnchair.preferences.LocalSettingsScreen.current
    if (pinned != null) {
        Column {
            ColorPreference(
                label = label,
                selectedColor = color,
                onClick = { navController.navigate(ColorSelection(colorPref.key.name, pinned.name)) },
            )
            opacity()
        }
        return
    }
    PreferenceTemplate(
        title = { Text(text = label) },
        description = { Text(text = color.colorPreferenceEntry.label() + " · " + opacitySummary) },
        endWidget = { app.lawnchair.ui.preferences.components.colorpreference.ColorDot(color.colorPreferenceEntry) },
        onClick = {
            sheet.show {
                ModalBottomSheetContent(
                    title = { Text(label) },
                    buttons = {
                        OutlinedButton(onClick = { sheet.hide() }, shapes = ButtonDefaults.shapes()) {
                            Text(text = stringResource(id = android.R.string.ok))
                        }
                    },
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        ColorPreference(
                            label = stringResource(R.string.origami_colour),
                            selectedColor = colorPref.getAdapter().state.value,
                            onClick = {
                                sheet.hide()
                                navController.navigate(ColorSelection(colorPref.key.name))
                            },
                        )
                        opacity()
                    }
                }
            }
        },
    )
}

/** A compact − value + stepper. */
@Composable
private fun Stepper(value: Int, range: IntRange, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { if (value > range.first) onChange(value - 1) }, enabled = value > range.first) {
            Icon(Icons.Rounded.Remove, contentDescription = null, modifier = Modifier.size(18.dp))
        }
        Text(text = value.toString())
        IconButton(onClick = { if (value < range.last) onChange(value + 1) }, enabled = value < range.last) {
            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
        }
    }
}

// ---- Home screen ----

@Composable
private fun OrigamiHomePage() {
    val prefs = preferenceManager()
    val prefs2 = preferenceManager2()
    val context = LocalContext.current
    val columns by prefs.workspaceColumns.getAdapter()
    val rows by prefs.workspaceRows.getAdapter()
    val inner = editingInner()
    val dockCounts = app.lawnchair.preferences.scope.ScreenPairs.dockIcons(
        separate = ScreenScope.uiState.collectAsState().value.enabled,
        cover = prefs.hotseatColumns.getAdapter().state.value,
        inner = prefs.hotseatColumnsUnfolded.getAdapter().state.value,
        same = prefs.foldDockIconsSame.getAdapter().state.value,
    )
    val dockIcons = if (isFoldableDevice && inner) dockCounts.inner else dockCounts.cover
    val dockShown = prefs2.isHotseatEnabled.getAdapter().state.value
    val searchAbove = prefs2.dockSearchAboveDock.getAdapter().state.value
    rememberFolderStyleVersion()
    // Origami: "Same settings on both screens" and "Same home screen on both screens", at the top
    // of Home screen where One UI keeps Cover screen mirroring (moved off the Settings home, 1 Jan)
    if (isFoldableDevice) {
        PreferenceGroup(heading = stringResource(R.string.sl_both_screens_header)) {
            // Settings audit v3 (2 Jan 2027): "Inner screen uses cover home" first, its two
            // actions right under it while it's off, then the grid and icons switch
            OrigamiAnchor("same_home", splittable = false) { SameHomeScreenSwitch() }
            // Only while each screen has its own home (1 Jan 16:15, like One UI)
            if (InnerHomeOps.separate(context).collectAsState().value) {
                OrigamiAnchor("inner_copy", splittable = false) { InnerHomeCopyRow() }
                OrigamiAnchor("inner_fresh", splittable = false) { InnerHomeFreshRow() }
            }
            OrigamiAnchor("same_on_both", splittable = false) { SameOnBothScreensSwitch() }
        }
    }
    PreferenceGroup(heading = stringResource(R.string.layout)) {
        OrigamiRouteRow(
            label = R.string.grid,
            destination = OrigamiPageId.HOME_GRID.route,
            anchor = OrigamiPageId.HOME_GRID.id,
            subtitle = stringResource(R.string.x_by_y, columns, rows),
            icon = Icons.Outlined.GridView,
        )
        OrigamiNavRow(
            OrigamiPageId.HOME_DOCK,
            subtitle = if (!dockShown) {
                stringResource(R.string.origami_off)
            } else {
                stringResource(
                    if (searchAbove) R.string.origami_dock_summary_above else R.string.origami_dock_summary_below,
                    dockIcons,
                )
            },
            icon = Icons.Outlined.CallToAction,
        )
        OrigamiNavRow(OrigamiPageId.HOME_FOLDERS, subtitle = folderPresetName(FoldFolderStyle.preset()), icon = Icons.Outlined.Folder)
        OrigamiNavRow(OrigamiPageId.HOME_WIDGETS, icon = Icons.Outlined.Widgets)
    }
    val labels = prefs2.showIconLabelsOnHomeScreen.getAdapter()
    PreferenceGroup(heading = stringResource(R.string.icons)) {
        OrigamiAnchor("home_icon_size") {
            SliderPreference(
                label = stringResource(id = R.string.icon_sizes),
                adapter = prefs2.homeIconSizeFactor.getAdapter(),
                step = 0.1f,
                valueRange = 0.5F..1.5F,
                showAsPercentage = true,
            )
        }
        OrigamiAnchor("home_labels", icon = Icons.AutoMirrored.Outlined.Label) {
            Column {
                SwitchPreference(adapter = labels, label = stringResource(id = R.string.show_labels))
                ExpandAndShrink(visible = labels.state.value) {
                    SliderPreference(
                        label = stringResource(id = R.string.label_size),
                        adapter = prefs2.homeIconLabelSizeFactor.getAdapter(),
                        step = 0.1f,
                        valueRange = 0.5F..1.5F,
                        showAsPercentage = true,
                    )
                }
            }
        }
        // Moved from Home › Advanced (settings review P16): the label colour sits with the labels
        if (labels.state.value) OrigamiAnchor("text_color", icon = Icons.Outlined.FormatColorText) { HomeScreenTextColorPreference() }
        // P19: the value ("On · count shown")
        val dotsCount = prefs2.showNotificationCount.getAdapter().state.value
        OrigamiNavRow(
            OrigamiPageId.HOME_DOTS,
            subtitle = stringResource(if (dotsCount) R.string.origami_dots_summary_count else R.string.origami_dots_summary),
            icon = Icons.Outlined.Notifications,
        )
    }
    val lock = prefs2.lockHomeScreen.getAdapter()
    val deck = prefs2.deckLayout.getAdapter().state.value
    val hasMotionSensor = remember {
        context.getSystemService(SensorManager::class.java)?.let { manager ->
            manager.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null ||
                manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null
        } == true
    }
    val tilt = prefs.panToMoveEnabled.getAdapter()
    PreferenceGroup(heading = stringResource(R.string.origami_section_behaviour)) {
        OrigamiAnchor("lock_layout", icon = Icons.Outlined.Lock) {
            SwitchPreference(
                adapter = lock,
                label = stringResource(id = R.string.origami_lock_layout),
                description = stringResource(id = R.string.home_screen_lock_description),
            )
        }
        // Under Lock layout: hidden (not greyed) while the layout is locked, keeping its stored value (DESIGN.md 4.7)
        ExpandAndShrink(visible = !deck && !lock.state.value) {
            OrigamiAnchor("add_to_home", icon = Icons.Outlined.AddCircleOutline) {
                SwitchPreference(
                    adapter = prefs.addIconToHome.getAdapter(),
                    label = stringResource(id = R.string.auto_add_shortcuts_label),
                )
            }
        }
        OrigamiAnchor("infinite_scrolling", icon = Icons.Outlined.AllInclusive) {
            SwitchPreference(
                prefs.infiniteScrolling.getAdapter(),
                label = stringResource(id = R.string.infinite_scrolling_label),
                description = stringResource(id = R.string.infinite_scrolling_description),
            )
        }
        if (hasMotionSensor) {
            OrigamiAnchor("tilt", icon = Icons.Outlined.ScreenRotationAlt) {
                Column {
                    SwitchPreference(
                        adapter = tilt,
                        label = stringResource(id = R.string.pan_to_move_icon_label),
                        description = stringResource(id = R.string.pan_to_move_icon_description),
                    )
                    ExpandAndShrink(visible = tilt.state.value) {
                        SliderPreference(
                            adapter = prefs.panToMoveSensitivity.getAdapter(),
                            label = stringResource(id = R.string.pan_to_move_sensitivity_label),
                            valueRange = 0f..1f,
                            step = 0.05f,
                            showAsPercentage = true,
                        )
                    }
                }
            }
        }
    }
    PreferenceGroup {
        OrigamiNavRow(OrigamiPageId.HOME_ADVANCED, subtitle = stringResource(R.string.origami_home_advanced_summary), icon = Icons.Outlined.Tune)
    }
}

@Composable
internal fun folderPresetName(preset: String): String = stringResource(
    when (preset) {
        FoldFolderStyle.PRESET_PIXEL -> R.string.fold_folder_preset_pixel
        FoldFolderStyle.PRESET_ONE_UI -> R.string.fold_folder_preset_oneui
        FoldFolderStyle.PRESET_LAWNCHAIR -> R.string.fold_folder_preset_lawnchair
        else -> R.string.fold_folder_preset_custom
    },
)

@Composable
private fun OrigamiHomeGridPage() {
    val prefs = preferenceManager()
    val prefs2 = preferenceManager2()
    val columns by prefs.workspaceColumns.getAdapter()
    val rows by prefs.workspaceRows.getAdapter()
    PreferenceGroup(heading = stringResource(R.string.grid)) {
        OrigamiRouteRow(
            label = R.string.origami_grid_size,
            destination = HomeScreenGrid,
            anchor = "grid_size",
            subtitle = stringResource(R.string.x_by_y, columns, rows),
            icon = Icons.Outlined.GridView,
        )
        // Moved from Home › Advanced (settings review P16)
        OrigamiAnchor("larger_grids", icon = Icons.Outlined.GridOn) {
            SwitchPreference(
                adapter = prefs.workspaceIncreaseMaxGridSize.getAdapter(),
                label = stringResource(id = R.string.origami_allow_larger_grids),
                description = stringResource(id = R.string.workspace_increase_max_grid_size_description),
            )
        }
        OrigamiAnchor("padding_h") {
            SliderPreference(
                label = stringResource(id = R.string.horizontal_padding_label),
                adapter = prefs2.workspacePaddingHorizontalFactor.getAdapter(),
                step = 0.05f,
                valueRange = 0F..2F,
                showAsPercentage = true,
            )
        }
        OrigamiAnchor("padding_v") {
            SliderPreference(
                label = stringResource(id = R.string.vertical_padding_label),
                adapter = prefs2.workspacePaddingVerticalFactor.getAdapter(),
                step = 0.05f,
                valueRange = 0F..2F,
                showAsPercentage = true,
            )
        }
    }
    PreferenceGroup(heading = stringResource(R.string.origami_section_fine_grid)) {
        // Fine grid (with its precision), Animate overlapping items, Restore layout from before DIY
        OrigamiAnchor("fine_grid", icon = Icons.Outlined.GridOn) { Column { FineGridPreference() } }
    }
    PreferenceGroup(heading = stringResource(R.string.origami_section_page_dots)) {
        OrigamiAnchor("paper_dots", icon = Icons.Outlined.MoreHoriz) {
            SwitchPreference(
                adapter = prefs2.foldPaperPageDots.getAdapter(),
                label = stringResource(id = R.string.fold_paper_page_dots_label),
            )
        }
        OrigamiAnchor("page_indicator_height") {
            SliderPreference(
                adapter = prefs2.pageIndicatorHeightFactor.getAdapter(),
                label = stringResource(id = R.string.page_indicator_height),
                valueRange = 0.0F..1.0F,
                step = 0.1F,
                showAsPercentage = true,
            )
        }
    }
}

@Composable
private fun OrigamiHomeDockPage() {
    val prefs = preferenceManager()
    val prefs2 = preferenceManager2()
    MainSwitchPreference(adapter = prefs2.isHotseatEnabled.getAdapter(), label = stringResource(id = R.string.show_hotseat_title)) {
        Column {
            // The preview draws the dock as stored for the screen you're holding (DockPreferences.kt)
            DockPreferencesPreview()
            val inner = isFoldableDevice && editingInner()
            // Inner screen's Dock style: what it sets on the rows below is derived, never stored
            // (HomeDockStyle). Rows the style decides are hidden, not greyed out; the style's own
            // summary says what it decided (work/settings-full-review/REVIEW.md P4, P5).
            val dockStyle = editedDockStyle(inner)
            val rowsShown = !HomeDockStyle.fixes(dockStyle, HomeDockStyle.Setting.ROWS)
            val pagesShown = dockStyle != HomeDockStyle.Style.EXTENDED &&
                !HomeDockStyle.fixes(dockStyle, HomeDockStyle.Setting.PAGES)
            PreferenceGroup(heading = stringResource(R.string.layout)) {
                if (isFoldableDevice) {
                    OrigamiAnchor("dock_style", icon = Icons.Outlined.ViewWeek, screenOnly = ScreenScope.Screen.INNER, foldOnly = true) { HomeDockStylePreference() }
                    // Each style's own options, under it (inner screen only, HomeDockStyle.Options);
                    // their defaults are what the style did before, so nothing changes by itself.
                    // Shown on the cover too, for the inner screen's style, with a grey "Inner
                    // screen" hint (Alex, 1 Jan 2027: see and edit inner-only settings from the cover)
                    val optionsStyle = editedDockStyle(true)
                    if (optionsStyle == HomeDockStyle.Style.EXTENDED) {
                        OrigamiAnchor("dock_style_inline_search", screenOnly = ScreenScope.Screen.INNER, foldOnly = true) {
                            SwitchPreference(
                                adapter = prefs.foldHomeDockInlineSearch.getAdapter(),
                                label = stringResource(id = R.string.fold_home_dock_inline_search),
                            )
                        }
                    }
                    if (optionsStyle == HomeDockStyle.Style.TWO_ROWS) {
                        OrigamiAnchor("dock_style_rest_one_row", screenOnly = ScreenScope.Screen.INNER, foldOnly = true) {
                            SwitchPreference(
                                adapter = prefs.foldHomeDockRestOneRow.getAdapter(),
                                label = stringResource(id = R.string.fold_home_dock_rest_one_row),
                            )
                        }
                    }
                    if (optionsStyle == HomeDockStyle.Style.TRAY) {
                        OrigamiAnchor("dock_style_tray_apps", screenOnly = ScreenScope.Screen.INNER, foldOnly = true) {
                            SliderPreference(
                                label = stringResource(id = R.string.fold_home_dock_tray_apps),
                                adapter = prefs.foldHomeDockTrayApps.getAdapter(),
                                step = 1,
                                valueRange = 0..HomeDockStyle.TRAY_MAX_APPS,
                            )
                        }
                        OrigamiAnchor("dock_style_tray_recent", screenOnly = ScreenScope.Screen.INNER, foldOnly = true) {
                            SwitchPreference(
                                adapter = prefs.foldHomeDockTrayRecents.getAdapter(),
                                label = stringResource(id = R.string.fold_home_dock_tray_recent_label),
                            )
                        }
                        OrigamiAnchor("dock_style_tray_folders", screenOnly = ScreenScope.Screen.INNER, foldOnly = true) {
                            SwitchPreference(
                                adapter = prefs.foldHomeDockTrayFolders.getAdapter(),
                                label = stringResource(id = R.string.fold_home_dock_tray_folders_label),
                            )
                        }
                    }
                    if (optionsStyle == HomeDockStyle.Style.SPLIT) {
                        OrigamiAnchor("dock_style_split_recents", screenOnly = ScreenScope.Screen.INNER, foldOnly = true) {
                            val context = androidx.compose.ui.platform.LocalContext.current
                            SliderPreference(
                                label = stringResource(id = R.string.fold_home_dock_split_recents),
                                adapter = prefs.foldHomeDockSplitRecents.getAdapter(),
                                step = 1,
                                valueRange = 0..HomeDockStyle.SPLIT_MAX_RECENTS,
                                // One grey line, only while Usage access is off
                                description = if (app.lawnchair.hotseat.HomeDockRecents.hasUsageAccess(context)) {
                                    null
                                } else {
                                    stringResource(id = R.string.fold_home_dock_recents_usage_access)
                                },
                            )
                        }
                    }
                }
                OrigamiAnchor("dock_icons") {
                    // Same settings on: one count for both screens; off: "Cover x · Inner y" (ScreenPairs)
                    val innerStyle = editedDockStyle(isFoldableDevice)
                    ScreenPairRow(
                        label = stringResource(id = R.string.origami_dock_icons),
                        valueRange = 3..10,
                        cover = prefs.hotseatColumns.getAdapter(),
                        inner = styledDockAdapter(prefs.hotseatColumnsUnfolded.getAdapter(), innerStyle, HomeDockStyle.Setting.ICONS),
                        same = prefs.foldDockIconsSame.getAdapter(),
                        innerMin = HomeDockStyle.minimum(innerStyle, HomeDockStyle.Setting.ICONS),
                        description = if (inner) dockStyleReason(dockStyle, HomeDockStyle.Setting.ICONS) else null,
                        innerView = { styledDockAdapter(it, dockStyle, HomeDockStyle.Setting.ICONS) },
                    )
                }
                if (rowsShown) {
                    OrigamiAnchor("dock_rows") {
                        SliderPreference(
                            label = stringResource(id = R.string.origami_dock_rows),
                            adapter = styledDockAdapter(prefs.hotseatRows.getAdapter(), dockStyle, HomeDockStyle.Setting.ROWS),
                            step = 1,
                            valueRange = 1..2,
                        )
                    }
                }
                if (pagesShown) {
                    OrigamiAnchor("dock_pages") {
                        SliderPreference(
                            label = stringResource(id = R.string.origami_dock_pages),
                            adapter = styledDockAdapter(prefs.dockPages.getAdapter(), dockStyle, HomeDockStyle.Setting.PAGES),
                            step = 1,
                            valueRange = HomeDockStyle.minimum(dockStyle, HomeDockStyle.Setting.PAGES)..5,
                            description = dockStyleReason(dockStyle, HomeDockStyle.Setting.PAGES),
                        )
                    }
                }
                // Dock width only does something on one panel (DeviceProfile.isFoldDockWidthApplied):
                // the cover screen, or a phone (REVIEW.md P6)
                if (!inner) {
                    OrigamiAnchor("dock_width") { DockWidthPreference() }
                }
                OrigamiAnchor("dock_labels", icon = Icons.AutoMirrored.Outlined.Label) {
                    SwitchPreference(
                        adapter = prefs2.enableLabelInDock.getAdapter(),
                        label = stringResource(id = R.string.show_labels),
                    )
                }
            }
            dockStyleDecidesNote(dockStyle)?.let { ScreenOnlyNote(it) }
            PreferenceGroup(heading = stringResource(R.string.search_bar_label)) {
                OrigamiAnchor("dock_search_mode", segmented = true) {
                    app.lawnchair.ui.preferences.components.search.HotseatModePreference(
                        adapter = prefs2.hotseatMode.getAdapter(),
                        label = stringResource(R.string.search_bar_label),
                    )
                }
                // On two panels the bar is always above the dock icons (DeviceProfile.isQsbOnTop):
                // the choice is the cover's (SettingScopes.NO_EFFECT_ON_INNER)
                if (!inner) {
                    OrigamiAnchor("dock_search_position", segmented = true) { DockSearchPositionPreference() }
                }
                OrigamiAnchor("dock_search_width", segmented = true) { DockSearchWidthPreference(inner = inner) }
                // What the bar does and how it looks: Search › Search bar (settings review P10)
                val qsbProvider = prefs2.hotseatQsbProvider.getAdapter().state.value
                OrigamiNavRow(
                    OrigamiPageId.SEARCH_DOCK_BAR,
                    label = R.string.origami_search_engine_and_look,
                    anchor = "dock_search_look",
                    subtitle = stringResource(qsbProvider.name),
                    icon = Icons.Outlined.Search,
                )
            }
            val bg = prefs.hotseatBG.getAdapter()
            PreferenceGroup(heading = stringResource(R.string.origami_section_background)) {
                OrigamiAnchor("dock_bg", icon = Icons.Outlined.FormatColorFill) {
                    SwitchPreference(adapter = bg, label = stringResource(id = R.string.hotseat_background))
                }
                if (bg.state.value) {
                    val alpha = prefs.hotseatBGAlpha.getAdapter()
                    // Look › Glass and blur › Dock replaces this colour (BlurTokens.DockBackground):
                    // the row says so and opens Glass and blur instead (P9)
                    val glassDock = prefs.glassBlurEnabled.getAdapter().state.value && prefs.glassSurfaceDock.getAdapter().state.value
                    if (glassDock) {
                        OrigamiRouteRow(
                            label = R.string.origami_colour_and_opacity,
                            destination = app.lawnchair.ui.preferences.navigation.GlassBlur,
                            anchor = "dock_bg_color",
                            subtitle = stringResource(R.string.origami_value_glass),
                            icon = Icons.Outlined.Opacity,
                        )
                    } else OrigamiAnchor("dock_bg_color", icon = Icons.Outlined.Opacity) {
                        OrigamiColorOpacityRow(
                            label = stringResource(R.string.origami_colour_and_opacity),
                            colorPref = prefs2.hotseatBackgroundColor,
                            opacitySummary = "${alpha.state.value}%",
                        ) {
                            SliderPreference(
                                label = stringResource(id = R.string.hotseat_bg_alpha),
                                adapter = prefs.hotseatBGAlpha.getAdapter(),
                                step = 5,
                                valueRange = 5..100,
                                showUnit = "%",
                            )
                        }
                    }
                    OrigamiAnchor("dock_bg_radius") {
                        SliderPreference(
                            label = stringResource(id = R.string.hotseat_bg_corner_radius),
                            adapter = prefs2.hotseatBackgroundCornerRadius.getAdapter(),
                            step = 1f,
                            valueRange = 0f..100f,
                            showUnit = "dp",
                        )
                    }
                    // The margins are insets of the background (Hotseat.setUpBackground): only with it on (P8)
                    OrigamiNavRow(OrigamiPageId.HOME_DOCK_SPACING, icon = Icons.Outlined.Padding)
                }
            }
            if (!bg.state.value) ScreenOnlyNote(stringResource(R.string.origami_dock_background_note))
            // Space below the dock works with or without the background, so it is on this page (P8)
            PreferenceGroup(heading = stringResource(R.string.origami_section_position)) {
                OrigamiAnchor("dock_bottom_space") {
                    SliderPreference(
                        adapter = prefs2.hotseatBottomFactor.getAdapter(),
                        label = stringResource(id = R.string.hotseat_bottom_space_label),
                        valueRange = 0.0F..1.7F,
                        step = 0.1F,
                        showAsPercentage = true,
                    )
                }
            }
        }
    }
}

/** The grey line under Layout naming the rows the inner screen's Dock style decides (hidden), or null. */
@Composable
private fun dockStyleDecidesNote(style: HomeDockStyle.Style): String? = when (style) {
    HomeDockStyle.Style.EXTENDED -> stringResource(R.string.fold_home_dock_style_decides_extended)
    HomeDockStyle.Style.TWO_ROWS -> if (preferenceManager().foldHomeDockRestOneRow.getAdapter().state.value) {
        stringResource(R.string.fold_home_dock_style_decides_two_rows_rest)
    } else {
        stringResource(R.string.fold_home_dock_style_decides_two_rows)
    }
    HomeDockStyle.Style.TRAY -> stringResource(R.string.fold_home_dock_style_decides_tray)
    HomeDockStyle.Style.SPLIT -> stringResource(R.string.fold_home_dock_style_decides_split)
    HomeDockStyle.Style.STANDARD -> null
}

@Composable
private fun OrigamiHomeDockSpacingPage() {
    val prefs = preferenceManager()
    PreferenceGroup(heading = stringResource(R.string.origami_section_margins)) {
        OrigamiAnchor("dock_margin_left") {
            SliderPreference(
                label = stringResource(id = R.string.hotseat_bg_horizontal_inset_left),
                adapter = prefs.hotseatBGHorizontalInsetLeft.getAdapter(),
                step = 5,
                valueRange = 0..100,
                showUnit = "px",
            )
        }
        OrigamiAnchor("dock_margin_right") {
            SliderPreference(
                label = stringResource(id = R.string.hotseat_bg_horizontal_inset_right),
                adapter = prefs.hotseatBGHorizontalInsetRight.getAdapter(),
                step = 5,
                valueRange = 0..100,
                showUnit = "px",
            )
        }
        OrigamiAnchor("dock_margin_top") {
            SliderPreference(
                label = stringResource(id = R.string.hotseat_bg_vertical_inset_top),
                adapter = prefs.hotseatBGVerticalInsetTop.getAdapter(),
                step = 5,
                valueRange = 0..100,
                showUnit = "px",
            )
        }
        OrigamiAnchor("dock_margin_bottom") {
            SliderPreference(
                label = stringResource(id = R.string.hotseat_bg_vertical_inset_bottom),
                adapter = prefs.hotseatBGVerticalInsetBottom.getAdapter(),
                step = 5,
                valueRange = 0..100,
                showUnit = "px",
            )
        }
    }
}

@Composable
private fun OrigamiHomeFoldersPage() {
    val context = LocalContext.current
    val prefs = preferenceManager()
    val prefs2 = preferenceManager2()
    // Folder style's values aren't read through adapters; count them for the pill's dot
    RegisterPerScreenKeys(FoldFolderStyle.ALL_KEYS)
    val folderColumns = prefs2.folderColumns.getAdapter()
    val folderRows = prefs.folderRows.getAdapter()
    PreferenceGroup(heading = stringResource(R.string.style)) {
        OrigamiAnchor("folder_style") {
            Column {
                // Read here, so in a split row's dialog each half writes its own screen's grid (P20)
                val folderColumns = prefs2.folderColumns.getAdapter()
                val folderRows = prefs.folderRows.getAdapter()
                val presetScope = rememberCoroutineScope()
                FolderStylePresetPreference { preset ->
                    val grid = InvariantDeviceProfile.INSTANCE.get(context).closestProfile
                    val columns = preset.columns ?: grid.numFolderColumns[InvariantDeviceProfile.INDEX_DEFAULT]
                    val rows = preset.rows ?: grid.numFolderRows[InvariantDeviceProfile.INDEX_DEFAULT]
                    folderColumns.onChange(columns)
                    folderRows.onChange(rows)
                    // Per-screen trim: the style is shared, its grid is set on the other screen too
                    otherScreenForPreset()?.let { other ->
                        val rowsKey = ScreenScope.keyFor("pref_folderRows", other)
                        com.android.launcher3.LauncherPrefs.getPrefs(context).edit().putInt(rowsKey, rows).apply()
                        presetScope.launch {
                            prefs2.writeRawValue(ScreenScope.keyFor("folder_columns", other), columns)
                        }
                    }
                }
            }
        }
        OrigamiAnchor("folder_opens", segmented = true) { FolderOpenPositionRow() }
        // Moved from Look › Motion (settings review P16)
        OrigamiAnchor("folder_animation_speed", icon = Icons.Outlined.Speed) {
            app.lawnchair.ui.preferences.components.controls.ListPreference(
                adapter = prefs2.folderAnimationSpeed.getAdapter(),
                entries = app.lawnchair.animation.FolderAnimationSpeed.entries(),
                label = stringResource(R.string.origami_folder_opening_speed),
            )
        }
    }
    PreferenceGroup(heading = stringResource(R.string.fold_folder_closed_heading)) {
        OrigamiAnchor("folder_shape", icon = Icons.Outlined.Interests) { FolderShapeChoice() }
        OrigamiAnchor("folder_plate_color", icon = Icons.Outlined.FormatColorFill) { FolderPlateColorRow() }
        OrigamiAnchor("folder_preview", segmented = true) { FolderPreviewGridRow() }
        OrigamiAnchor("folder_name", icon = Icons.AutoMirrored.Outlined.Label) { FolderShowLabelRow() }
        OrigamiNavRow(OrigamiPageId.HOME_FOLDERS_CLOSED, label = R.string.origami_more, icon = Icons.Outlined.Tune)
    }
    val folderLabels = prefs2.showIconLabelsOnHomeScreenFolder.getAdapter()
    PreferenceGroup(heading = stringResource(R.string.fold_folder_open_heading)) {
        OrigamiAnchor("folder_panel_color", icon = Icons.Outlined.FormatColorFill) { FolderPanelColorRow() }
        OrigamiAnchor("folder_grid", icon = Icons.Outlined.ViewColumn) {
            PreferenceTemplate(
                title = { Text(stringResource(R.string.origami_columns_by_rows)) },
                description = { Text(stringResource(R.string.x_by_y, folderColumns.state.value, folderRows.state.value)) },
                endWidget = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Stepper(folderColumns.state.value, 2..5) { folderColumns.onChange(it) }
                        Text("×")
                        Stepper(folderRows.state.value, 2..5) { folderRows.onChange(it) }
                    }
                },
            )
        }
        OrigamiAnchor("folder_labels", icon = Icons.AutoMirrored.Outlined.Label) {
            Column {
                SwitchPreference(adapter = folderLabels, label = stringResource(id = R.string.origami_app_labels))
                ExpandAndShrink(visible = folderLabels.state.value) {
                    SliderPreference(
                        label = stringResource(id = R.string.label_size),
                        adapter = prefs2.homeIconLabelFolderSizeFactor.getAdapter(),
                        step = 0.1f,
                        valueRange = 0.5F..1.5F,
                        showAsPercentage = true,
                    )
                }
            }
        }
        OrigamiNavRow(OrigamiPageId.HOME_FOLDERS_OPEN, label = R.string.origami_more, icon = Icons.Outlined.Tune)
    }
}

@Composable
private fun OrigamiHomeFoldersClosedPage() {
    RegisterPerScreenKeys(FoldFolderStyle.ALL_KEYS)
    PreferenceGroup(heading = stringResource(R.string.origami_section_preview_icons)) {
        OrigamiAnchor("folder_mini_size") { FolderMiniIconSizeRow() }
        OrigamiAnchor("folder_mini_spacing") { FolderMiniIconSpacingRow() }
    }
    PreferenceGroup(heading = stringResource(R.string.origami_section_plate)) {
        OrigamiAnchor("folder_plate_blur", icon = Icons.Outlined.BlurOn) { FolderPlateBlurRow() }
    }
}

@Composable
private fun OrigamiHomeFoldersOpenPage() {
    RegisterPerScreenKeys(FoldFolderStyle.ALL_KEYS)
    PreferenceGroup(heading = stringResource(R.string.origami_section_panel)) {
        OrigamiAnchor("folder_radius", icon = Icons.Outlined.RoundedCorner) { FolderPanelRadiusRow() }
        OrigamiAnchor("folder_panel_blur", icon = Icons.Outlined.BlurOn) { FolderPanelBlurRow() }
        OrigamiAnchor("folder_solid", icon = Icons.Outlined.Layers) { FolderSolidPlateRow() }
        OrigamiAnchor("folder_width", icon = Icons.Outlined.WidthNormal) { FolderPanelWidthRow() }
        OrigamiAnchor("folder_fit", icon = Icons.Outlined.FitScreen) { FolderFitContentsRow() }
    }
    PreferenceGroup(heading = stringResource(R.string.origami_section_title)) {
        OrigamiAnchor("folder_title_position", segmented = true) { FolderTitlePositionRow() }
        OrigamiAnchor("folder_title_size") { FolderTitleSizeRow() }
    }
    PreferenceGroup(heading = stringResource(R.string.origami_section_apps)) {
        OrigamiAnchor("folder_icon_size") { FolderIconSizeRow() }
        OrigamiAnchor("folder_spacing", icon = Icons.Outlined.SpaceBar) { FolderIconSpacingRow() }
    }
    PreferenceGroup(heading = stringResource(R.string.origami_section_header_buttons)) {
        OrigamiAnchor("folder_add_button", icon = Icons.Outlined.Add) { FolderAddButtonRow() }
        OrigamiAnchor("folder_color_button", icon = Icons.Outlined.Palette) { FolderColorButtonRow() }
    }
}

@Composable
private fun OrigamiHomeWidgetsPage() {
    val prefs2 = preferenceManager2()
    PreferenceGroup(heading = stringResource(R.string.widget_button_text)) {
        OrigamiAnchor("widgets_rounded", icon = Icons.Outlined.RoundedCorner) {
            SwitchPreference(adapter = prefs2.roundedWidgets.getAdapter(), label = stringResource(id = R.string.force_rounded_widgets))
        }
        OrigamiAnchor("widgets_padding") {
            SliderPreference(
                label = stringResource(id = R.string.widget_padding_label),
                adapter = prefs2.widgetPaddingFactor.getAdapter(),
                step = 0.05f,
                valueRange = 0F..2F,
                showAsPercentage = true,
            )
        }
        OrigamiAnchor("widgets_overlap", icon = Icons.Outlined.FilterNone) {
            SwitchPreference(adapter = prefs2.allowWidgetOverlap.getAdapter(), label = stringResource(id = R.string.allow_widget_overlap))
        }
        OrigamiAnchor("widgets_unlimited", icon = Icons.Outlined.OpenInFull) {
            SwitchPreference(
                adapter = prefs2.widgetUnlimitedSize.getAdapter(),
                label = stringResource(id = R.string.widget_unlimited_size_label),
                description = stringResource(id = R.string.widget_unlimited_size_description),
            )
        }
        OrigamiAnchor("widgets_resize", icon = Icons.Outlined.AspectRatio) {
            SwitchPreference(
                adapter = prefs2.forceWidgetResize.getAdapter(),
                label = stringResource(id = R.string.force_widget_resize_label),
                description = stringResource(id = R.string.force_widget_resize_description),
            )
        }
    }
}

@Composable
private fun OrigamiHomeDotsPage() {
    val context = LocalContext.current
    val prefs2 = preferenceManager2()
    val notificationEnabled by remember { notificationDotsEnabled(context) }.collectAsStateWithLifecycle(initialValue = false)
    val serviceEnabled = notificationServiceEnabled()
    val showCount = prefs2.showNotificationCount.getAdapter()
    val canDisplay = notificationEnabled && serviceEnabled
    PreferenceGroup {
        OrigamiAnchor("dots_system", icon = Icons.Outlined.Notifications) { NotificationDotsPreference(enabled = notificationEnabled, serviceEnabled = serviceEnabled) }
    }
    ExpandAndShrink(visible = canDisplay) {
        PreferenceGroup(heading = stringResource(R.string.origami_section_dot)) {
            OrigamiAnchor("dot_color", icon = Icons.Outlined.Circle) { ColorPreference(preference = prefs2.notificationDotColor) }
            OrigamiAnchor("dot_count", icon = Icons.Outlined.LooksOne) {
                SwitchPreference(adapter = showCount, label = stringResource(id = R.string.show_notification_count))
            }
            if (showCount.state.value) {
                OrigamiAnchor("dot_count_color", icon = Icons.Outlined.FormatColorText) {
                    Column {
                        ColorPreference(preference = prefs2.notificationDotTextColor)
                        NotificationDotColorContrastWarnings(
                            dotColor = prefs2.notificationDotColor.getAdapter().state.value,
                            dotTextColor = prefs2.notificationDotTextColor.getAdapter().state.value,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OrigamiHomeAdvancedPage() {
    val prefs = preferenceManager()
    val prefs2 = preferenceManager2()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    PreferenceGroup(heading = stringResource(R.string.wallpaper)) {
        OrigamiAnchor("wallpaper_scrolling", icon = Icons.Outlined.Wallpaper) {
            SwitchPreference(prefs.wallpaperScrolling.getAdapter(), label = stringResource(id = R.string.wallpaper_scrolling_label))
        }
        if (Utilities.ATLEAST_R) {
            OrigamiAnchor("wallpaper_depth", icon = Icons.Outlined.Layers) {
                SwitchPreference(
                    prefs2.wallpaperDepthEffect.getAdapter(),
                    label = stringResource(id = R.string.wallpaper_depth_effect_label),
                    description = stringResource(id = R.string.wallpaper_depth_effect_description),
                )
            }
        }
        OrigamiAnchor("top_shadow", icon = Icons.Outlined.Gradient) {
            SwitchPreference(adapter = prefs2.showTopShadow.getAdapter(), label = stringResource(id = R.string.show_sys_ui_scrim))
        }
    }
    val statusBar = prefs2.showStatusBar.getAdapter()
    PreferenceGroup(heading = stringResource(R.string.status_bar_label)) {
        OrigamiAnchor("status_bar", icon = Icons.Outlined.SignalCellularAlt) {
            SwitchPreference(adapter = statusBar, label = stringResource(id = R.string.show_status_bar))
        }
        if (statusBar.state.value) {
            OrigamiAnchor("status_bar_dark", icon = Icons.Outlined.Contrast) {
                SwitchPreference(adapter = prefs2.darkStatusBar.getAdapter(), label = stringResource(id = R.string.dark_status_bar_label))
            }
            if (LawnchairApp.isRecentsEnabled) {
                OrigamiAnchor("status_bar_clock", icon = Icons.Outlined.Schedule) {
                    SwitchPreference(
                        adapter = prefs2.statusBarClock.getAdapter(),
                        label = stringResource(id = R.string.status_bar_clock_label),
                        description = stringResource(id = R.string.status_bar_clock_description),
                    )
                }
            }
        }
    }
    PreferenceGroup(heading = stringResource(R.string.home_screen_label)) {
        OrigamiRouteRow(label = R.string.popup_menu, destination = HomeScreenPopupEditor, anchor = "popup_menu", icon = Icons.Outlined.Menu)
        OrigamiAnchor("rotation", icon = Icons.Outlined.ScreenRotation) {
            SwitchPreference(
                adapter = prefs.allowRotation.getAdapter(),
                label = stringResource(id = R.string.home_screen_rotation_label),
                description = stringResource(id = R.string.home_screen_rotation_description),
            )
        }
        OrigamiAnchor("default_page", icon = Icons.Outlined.Home) {
            SwitchPreference(
                adapter = prefs2.alwaysUseDefaultHomePage.getAdapter(),
                label = stringResource(id = R.string.always_use_default_home_page_label),
                description = stringResource(id = R.string.always_use_default_home_page_description),
            )
        }
    }
    val overrideRepo = IconOverrideRepository.INSTANCE.get(context)
    val customIconsCount by remember { overrideRepo.observeCount() }.collectAsStateBlocking()
    PreferenceGroup(heading = stringResource(R.string.origami_section_reset)) {
        OrigamiAnchor("clear_home", icon = Icons.Outlined.DeleteOutline, tone = OrigamiRowDecor.Tone.DANGER) {
            ClickablePreference(
                label = stringResource(id = R.string.remove_all_views_from_home_screen),
                confirmationText = stringResource(id = R.string.remove_all_views_from_home_screen_desc),
                onClick = {
                    scope.launch { clearAllViewsFromHomeScreen(context, LauncherSettings.Favorites.CONTAINER_DESKTOP) }
                },
            )
        }
        if (customIconsCount > 0) {
            OrigamiAnchor("reset_icons", icon = Icons.Outlined.RestartAlt, tone = OrigamiRowDecor.Tone.ACTION) {
                ClickablePreference(
                    label = stringResource(id = R.string.reset_custom_icons),
                    confirmationText = stringResource(id = R.string.reset_custom_icons_confirmation),
                    onClick = { scope.launch { overrideRepo.deleteAll() } },
                )
            }
        }
    }
}
