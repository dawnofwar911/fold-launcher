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
import app.lawnchair.preferences.RegisterPerScreenKeys
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences.preferenceManager
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.theme.color.ColorOption
import app.lawnchair.ui.ModalBottomSheetContent
import app.lawnchair.ui.preferences.LocalNavController
import app.lawnchair.ui.preferences.components.NotificationDotsPreference
import app.lawnchair.ui.preferences.components.colorpreference.ColorPreference
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.components.controls.MainSwitchPreference
import app.lawnchair.ui.preferences.components.controls.SliderPreference
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.layout.ExpandAndShrink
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
        OrigamiPageId.LOOK -> OrigamiLookPage()
        OrigamiPageId.LOOK_ICON_DETAILS -> OrigamiLookIconDetailsPage()
        OrigamiPageId.LOOK_FONTS -> OrigamiLookFontsPage()
        OrigamiPageId.GESTURES -> OrigamiGesturesPage()
        OrigamiPageId.GESTURES_RECENTS -> OrigamiGesturesRecentsPage()
        OrigamiPageId.SYSTEM -> OrigamiSystemPage()
        OrigamiPageId.SYSTEM_ADVANCED -> OrigamiSystemAdvancedPage()
    }
}

// ---- Shared helpers ----

/** Whether the pill is on the inner screen (rows kept per fold state follow it). */
@Composable
internal fun editingInner(): Boolean {
    val ui by ScreenScope.uiState.collectAsState()
    return ui.editing == ScreenScope.Screen.INNER
}

internal val isFoldableDevice: Boolean
    get() = InvariantDeviceProfile.deviceType == InvariantDeviceProfile.TYPE_MULTI_DISPLAY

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
    val dockIcons = if (isFoldableDevice && inner) prefs.hotseatColumnsUnfolded.getAdapter().state.value else prefs.hotseatColumns.getAdapter().state.value
    val dockShown = prefs2.isHotseatEnabled.getAdapter().state.value
    val searchAbove = prefs2.dockSearchAboveDock.getAdapter().state.value
    rememberFolderStyleVersion()
    PreferenceGroup(heading = stringResource(R.string.layout)) {
        OrigamiRouteRow(
            label = R.string.grid,
            destination = OrigamiPageId.HOME_GRID.route,
            anchor = OrigamiPageId.HOME_GRID.id,
            subtitle = stringResource(R.string.x_by_y, columns, rows),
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
        )
        OrigamiNavRow(OrigamiPageId.HOME_FOLDERS, subtitle = folderPresetName(FoldFolderStyle.preset()))
        OrigamiNavRow(OrigamiPageId.HOME_WIDGETS)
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
        OrigamiAnchor("home_labels") {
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
        OrigamiNavRow(OrigamiPageId.HOME_DOTS)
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
        if (!deck) {
            OrigamiAnchor("add_to_home") {
                val addIconToHome = prefs.addIconToHome.getAdapter()
                SwitchPreference(
                    checked = !lock.state.value && addIconToHome.state.value,
                    onCheckedChange = addIconToHome::onChange,
                    label = stringResource(id = R.string.auto_add_shortcuts_label),
                    description = if (lock.state.value) stringResource(id = R.string.home_screen_locked) else null,
                    enabled = !lock.state.value,
                )
            }
        }
        OrigamiAnchor("lock_layout") {
            SwitchPreference(
                adapter = lock,
                label = stringResource(id = R.string.origami_lock_layout),
                description = stringResource(id = R.string.home_screen_lock_description),
            )
        }
        OrigamiAnchor("infinite_scrolling") {
            SwitchPreference(
                prefs.infiniteScrolling.getAdapter(),
                label = stringResource(id = R.string.infinite_scrolling_label),
                description = stringResource(id = R.string.infinite_scrolling_description),
            )
        }
        if (hasMotionSensor) {
            OrigamiAnchor("tilt") {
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
        OrigamiNavRow(OrigamiPageId.HOME_ADVANCED, subtitle = stringResource(R.string.origami_home_advanced_summary))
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
        )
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
        OrigamiAnchor("fine_grid") { Column { FineGridPreference() } }
    }
    PreferenceGroup(heading = stringResource(R.string.origami_section_page_dots)) {
        OrigamiAnchor("paper_dots") {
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
            DockPreferencesPreview()
            val inner = isFoldableDevice && editingInner()
            PreferenceGroup(heading = stringResource(R.string.icons)) {
                OrigamiAnchor("dock_icons") {
                    // Follows the pill: the cover's or the inner screen's count
                    SliderPreference(
                        label = stringResource(id = R.string.dock_icons),
                        adapter = if (inner) prefs.hotseatColumnsUnfolded.getAdapter() else prefs.hotseatColumns.getAdapter(),
                        step = 1,
                        valueRange = 3..10,
                        description = if (isFoldableDevice) {
                            stringResource(if (inner) R.string.fold_per_screen_row_inner else R.string.fold_per_screen_row_cover)
                        } else {
                            null
                        },
                    )
                }
                OrigamiAnchor("dock_rows") {
                    SliderPreference(
                        label = stringResource(id = R.string.dock_rows),
                        adapter = prefs.hotseatRows.getAdapter(),
                        step = 1,
                        valueRange = 1..2,
                    )
                }
                OrigamiAnchor("dock_pages") {
                    SliderPreference(
                        label = stringResource(id = R.string.dock_pages),
                        adapter = prefs.dockPages.getAdapter(),
                        step = 1,
                        valueRange = 1..5,
                    )
                }
                OrigamiAnchor("dock_labels") {
                    SwitchPreference(
                        adapter = prefs2.enableLabelInDock.getAdapter(),
                        label = stringResource(id = R.string.show_labels),
                    )
                }
                OrigamiAnchor("dock_width") { DockWidthPreference() }
            }
            PreferenceGroup(heading = stringResource(R.string.search_bar_label)) {
                OrigamiAnchor("dock_search_mode") {
                    app.lawnchair.ui.preferences.components.search.HotseatModePreference(adapter = prefs2.hotseatMode.getAdapter())
                }
                OrigamiAnchor("dock_search_position") { DockSearchPositionPreference() }
                OrigamiAnchor("dock_search_width") { DockSearchWidthPreference() }
                OrigamiNavRow(OrigamiPageId.SEARCH_DOCK_BAR, label = R.string.origami_look_and_provider, anchor = "dock_search_look")
            }
            val bg = prefs.hotseatBG.getAdapter()
            PreferenceGroup(heading = stringResource(R.string.origami_section_background)) {
                OrigamiAnchor("dock_bg") {
                    SwitchPreference(adapter = bg, label = stringResource(id = R.string.hotseat_background))
                }
                if (bg.state.value) {
                    val alpha = prefs.hotseatBGAlpha.getAdapter()
                    OrigamiAnchor("dock_bg_color") {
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
                }
                OrigamiNavRow(OrigamiPageId.HOME_DOCK_SPACING)
            }
        }
    }
}

@Composable
private fun OrigamiHomeDockSpacingPage() {
    val prefs = preferenceManager()
    val prefs2 = preferenceManager2()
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
                FolderStylePresetPreference { preset ->
                    val grid = InvariantDeviceProfile.INSTANCE.get(context).closestProfile
                    folderColumns.onChange(preset.columns ?: grid.numFolderColumns[InvariantDeviceProfile.INDEX_DEFAULT])
                    folderRows.onChange(preset.rows ?: grid.numFolderRows[InvariantDeviceProfile.INDEX_DEFAULT])
                }
            }
        }
        OrigamiAnchor("folder_opens") { FolderOpenPositionRow() }
    }
    PreferenceGroup(heading = stringResource(R.string.fold_folder_closed_heading)) {
        OrigamiAnchor("folder_shape") { FolderShapeChoice() }
        OrigamiAnchor("folder_plate_color") { FolderPlateColorRow() }
        OrigamiAnchor("folder_preview") { FolderPreviewGridRow() }
        OrigamiAnchor("folder_name") { FolderShowLabelRow() }
        OrigamiNavRow(OrigamiPageId.HOME_FOLDERS_CLOSED, label = R.string.origami_more)
    }
    val folderLabels = prefs2.showIconLabelsOnHomeScreenFolder.getAdapter()
    PreferenceGroup(heading = stringResource(R.string.fold_folder_open_heading)) {
        OrigamiAnchor("folder_panel_color") { FolderPanelColorRow() }
        OrigamiAnchor("folder_grid") {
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
        OrigamiAnchor("folder_labels") {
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
        OrigamiNavRow(OrigamiPageId.HOME_FOLDERS_OPEN, label = R.string.origami_more)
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
        OrigamiAnchor("folder_plate_blur") { FolderPlateBlurRow() }
    }
}

@Composable
private fun OrigamiHomeFoldersOpenPage() {
    RegisterPerScreenKeys(FoldFolderStyle.ALL_KEYS)
    PreferenceGroup(heading = stringResource(R.string.origami_section_panel)) {
        OrigamiAnchor("folder_radius") { FolderPanelRadiusRow() }
        OrigamiAnchor("folder_panel_blur") { FolderPanelBlurRow() }
        OrigamiAnchor("folder_solid") { FolderSolidPlateRow() }
        OrigamiAnchor("folder_width") { FolderPanelWidthRow() }
        OrigamiAnchor("folder_fit") { FolderFitContentsRow() }
    }
    PreferenceGroup(heading = stringResource(R.string.origami_section_title)) {
        OrigamiAnchor("folder_title_position") { FolderTitlePositionRow() }
        OrigamiAnchor("folder_title_size") { FolderTitleSizeRow() }
    }
    PreferenceGroup(heading = stringResource(R.string.origami_section_apps)) {
        OrigamiAnchor("folder_icon_size") { FolderIconSizeRow() }
        OrigamiAnchor("folder_spacing") { FolderIconSpacingRow() }
    }
    PreferenceGroup(heading = stringResource(R.string.origami_section_header_buttons)) {
        OrigamiAnchor("folder_add_button") { FolderAddButtonRow() }
        OrigamiAnchor("folder_color_button") { FolderColorButtonRow() }
    }
}

@Composable
private fun OrigamiHomeWidgetsPage() {
    val prefs2 = preferenceManager2()
    PreferenceGroup(heading = stringResource(R.string.widget_button_text)) {
        OrigamiAnchor("widgets_rounded") {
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
        OrigamiAnchor("widgets_overlap") {
            SwitchPreference(adapter = prefs2.allowWidgetOverlap.getAdapter(), label = stringResource(id = R.string.allow_widget_overlap))
        }
        OrigamiAnchor("widgets_unlimited") {
            SwitchPreference(
                adapter = prefs2.widgetUnlimitedSize.getAdapter(),
                label = stringResource(id = R.string.widget_unlimited_size_label),
                description = stringResource(id = R.string.widget_unlimited_size_description),
            )
        }
        OrigamiAnchor("widgets_resize") {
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
        OrigamiAnchor("dots_system") { NotificationDotsPreference(enabled = notificationEnabled, serviceEnabled = serviceEnabled) }
    }
    ExpandAndShrink(visible = canDisplay) {
        PreferenceGroup(heading = stringResource(R.string.origami_section_dot)) {
            OrigamiAnchor("dot_color") { ColorPreference(preference = prefs2.notificationDotColor) }
            OrigamiAnchor("dot_count") {
                SwitchPreference(adapter = showCount, label = stringResource(id = R.string.show_notification_count))
            }
            if (showCount.state.value) {
                OrigamiAnchor("dot_count_color") {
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
        OrigamiAnchor("wallpaper_scrolling") {
            SwitchPreference(prefs.wallpaperScrolling.getAdapter(), label = stringResource(id = R.string.wallpaper_scrolling_label))
        }
        if (Utilities.ATLEAST_R) {
            OrigamiAnchor("wallpaper_depth") {
                SwitchPreference(
                    prefs2.wallpaperDepthEffect.getAdapter(),
                    label = stringResource(id = R.string.wallpaper_depth_effect_label),
                    description = stringResource(id = R.string.wallpaper_depth_effect_description),
                )
            }
        }
        OrigamiAnchor("top_shadow") {
            SwitchPreference(adapter = prefs2.showTopShadow.getAdapter(), label = stringResource(id = R.string.show_sys_ui_scrim))
        }
    }
    val statusBar = prefs2.showStatusBar.getAdapter()
    PreferenceGroup(heading = stringResource(R.string.status_bar_label)) {
        OrigamiAnchor("status_bar") {
            SwitchPreference(adapter = statusBar, label = stringResource(id = R.string.show_status_bar))
        }
        if (statusBar.state.value) {
            OrigamiAnchor("status_bar_dark") {
                SwitchPreference(adapter = prefs2.darkStatusBar.getAdapter(), label = stringResource(id = R.string.dark_status_bar_label))
            }
            if (LawnchairApp.isRecentsEnabled) {
                OrigamiAnchor("status_bar_clock") {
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
        OrigamiAnchor("text_color") { HomeScreenTextColorPreference() }
        OrigamiRouteRow(label = R.string.popup_menu, destination = HomeScreenPopupEditor, anchor = "popup_menu")
        OrigamiAnchor("rotation") {
            SwitchPreference(
                adapter = prefs.allowRotation.getAdapter(),
                label = stringResource(id = R.string.home_screen_rotation_label),
                description = stringResource(id = R.string.home_screen_rotation_description),
            )
        }
        OrigamiAnchor("default_page") {
            SwitchPreference(
                adapter = prefs2.alwaysUseDefaultHomePage.getAdapter(),
                label = stringResource(id = R.string.always_use_default_home_page_label),
                description = stringResource(id = R.string.always_use_default_home_page_description),
            )
        }
        OrigamiAnchor("larger_grids") {
            SwitchPreference(
                adapter = prefs.workspaceIncreaseMaxGridSize.getAdapter(),
                label = stringResource(id = R.string.workspace_increase_max_grid_size_label),
                description = stringResource(id = R.string.workspace_increase_max_grid_size_description),
            )
        }
    }
    val overrideRepo = IconOverrideRepository.INSTANCE.get(context)
    val customIconsCount by remember { overrideRepo.observeCount() }.collectAsStateBlocking()
    PreferenceGroup(heading = stringResource(R.string.origami_section_reset)) {
        OrigamiAnchor("clear_home") {
            ClickablePreference(
                label = stringResource(id = R.string.remove_all_views_from_home_screen),
                confirmationText = stringResource(id = R.string.remove_all_views_from_home_screen_desc),
                onClick = {
                    scope.launch { clearAllViewsFromHomeScreen(context, LauncherSettings.Favorites.CONTAINER_DESKTOP) }
                },
            )
        }
        if (customIconsCount > 0) {
            OrigamiAnchor("reset_icons") {
                ClickablePreference(
                    label = stringResource(id = R.string.reset_custom_icons),
                    confirmationText = stringResource(id = R.string.reset_custom_icons_confirmation),
                    onClick = { scope.launch { overrideRepo.deleteAll() } },
                )
            }
        }
    }
}
