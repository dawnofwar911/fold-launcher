/*
 * Copyright 2022, Lawnchair
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.ui.preferences.destinations

import android.app.Activity
import android.view.ContextThemeWrapper
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.lawnchair.preferences.PreferenceAdapter
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences.preferenceManager
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.smartspace.SmartspaceViewContainer
import app.lawnchair.smartspace.glance.GlancePlacement
import app.lawnchair.smartspace.glance.app.EgGlanceGating
import app.lawnchair.smartspace.glance.app.EnhancedGlanceAppClient
import app.lawnchair.smartspace.glance.app.GlanceSourceMigration
import app.lawnchair.smartspace.glance.app.rememberEgGlanceActive
import app.lawnchair.smartspace.model.EnhancedGlanceAppSmartspace
import app.lawnchair.smartspace.model.LawnchairSmartspace
import app.lawnchair.smartspace.model.SmartspaceCalendar
import app.lawnchair.smartspace.model.SmartspaceMode
import app.lawnchair.smartspace.model.SmartspaceTimeFormat
import app.lawnchair.smartspace.model.Smartspacer
import app.lawnchair.smartspace.provider.SmartspaceProvider
import app.lawnchair.ui.preferences.LocalIsExpandedScreen
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.components.controls.ListPreference
import app.lawnchair.ui.preferences.components.controls.ListPreferenceEntry
import app.lawnchair.ui.preferences.components.controls.MainSwitchPreference
import app.lawnchair.ui.preferences.components.controls.SliderPreference
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.layout.ExpandAndShrink
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.components.layout.PreferenceLayout
import app.lawnchair.ui.theme.isSelectedThemeDark
import app.lawnchair.ui.theme.preferenceGroupColor
import com.android.launcher3.R
import com.kieronquinn.app.smartspacer.sdk.SmartspacerConstants

@Composable
fun SmartspacePreferences(
    fromWidget: Boolean,
    modifier: Modifier = Modifier,
) {
    val preferenceManager2 = preferenceManager2()
    val smartspaceProvider = SmartspaceProvider.INSTANCE.get(LocalContext.current)
    val smartspaceAdapter = preferenceManager2.enableSmartspace.getAdapter()
    val smartspaceModeAdapter = preferenceManager2.smartspaceMode.getAdapter()
    val selectedMode = smartspaceModeAdapter.state.value
    // Origami: the Enhanced Glance app's cards draw in the same Glance view (and fall back to it)
    val modeIsLawnchair = selectedMode == LawnchairSmartspace || selectedMode == EnhancedGlanceAppSmartspace

    PreferenceLayout(
        label = stringResource(id = R.string.smartspace_widget),
        perScreen = true,
        backArrowVisible = !LocalIsExpandedScreen.current && !fromWidget,
        modifier = modifier,
    ) {
        if (fromWidget) {
            SmartspacePreview()
            LawnchairSmartspaceSettings(smartspaceProvider)
        } else {
            MainSwitchPreference(
                adapter = smartspaceAdapter,
                label = stringResource(R.string.smartspace_widget_toggle_label),
                description = stringResource(id = R.string.smartspace_widget_toggle_description).takeIf { modeIsLawnchair },
            ) {
                if (modeIsLawnchair) {
                    SmartspacePreview()
                }
                PreferenceGroup {
                    SmartspaceProviderPreference(
                        adapter = smartspaceModeAdapter,
                    )
                    // Origami: where and how big the Glance is are Enhanced Glance hosting settings;
                    // with another source the Glance is laid out as upstream Lawnchair (EgGlanceState)
                    val egGlance = rememberEgGlanceActive()
                    if (egGlance) GlancePlacementPreference()
                    if (egGlance) GlanceHeightPreference() // Fold
                    if (egGlance) GlanceWidthPreference() // Origami: inner screen only
                    if (egGlance) GlanceBoldPlatePreference() // Fold
                }
                EnhancedGlanceAppOffer(adapter = smartspaceModeAdapter) // Origami: once, while the app is installed

                Crossfade(
                    targetState = selectedMode,
                    label = "Smartspace setting transition",
                ) { targetState ->
                    when (targetState) {
                        LawnchairSmartspace -> {
                            LawnchairSmartspaceSettings(smartspaceProvider)
                        }

                        Smartspacer -> {
                            SmartspacerSettings()
                        }

                        // Origami: the app's status and access, then the built-in (stock) settings it falls back to
                        EnhancedGlanceAppSmartspace -> {
                            Column {
                                EnhancedGlanceAppPreferences()
                                LawnchairSmartspaceSettings(smartspaceProvider, appIsProvider = true)
                            }
                        }

                        else -> {}
                    }
                }
            }
        }
    }
}

@Composable
private fun LawnchairSmartspaceSettings(
    smartspaceProvider: SmartspaceProvider,
    modifier: Modifier = Modifier,
    // Origami: while Enhanced Glance is the provider, these are the built-in (stock) sources it
    // falls back to; its own card order is set in the app, linked here.
    appIsProvider: Boolean = false,
) {
    Column(
        modifier = modifier,
    ) {
        PreferenceGroup(
            heading = stringResource(id = R.string.what_to_show),
            modifier = Modifier.padding(top = 8.dp),
        ) {
            smartspaceProvider.dataSources
                .asSequence()
                .filter { it.isAvailable }
                .forEach {
                    key(it.providerName) {
                        SwitchPreference(
                            adapter = it.enabledPref.getAdapter(),
                            label = stringResource(id = it.providerName),
                        )
                    }
                }
            if (appIsProvider) {
                EnhancedGlanceAppOrderLink()
            }
        }
        SmartspaceDateAndTimePreferences()
    }
}

@Composable
fun SmartspaceProviderPreference(
    adapter: PreferenceAdapter<SmartspaceMode>,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    // Origami: upstream's picker (Built-in, Google, Google Search, Smartspacer, with their own
    // availability) plus "Enhanced Glance", enabled while it is installed, signed by a pinned key
    // and speaks API v1+ (or already chosen, so it can be seen). While it is chosen but its cards
    // can't be drawn, the built-in cards are shown and the summary says so.
    val appClient = remember { EnhancedGlanceAppClient.get(context) }
    val appInstalled by appClient.installed.collectAsState()
    val appStatus by appClient.status.collectAsState()
    val appCards by appClient.targets.collectAsState()
    val appUsable = remember(appInstalled, appStatus) { appInstalled || appClient.isUsableNow() }
    val selected = adapter.state.value
    val permissionLauncher = rememberEnhancedGlancePermissionLauncher()

    val entries = remember(appUsable, selected) {
        SmartspaceMode.values().map { mode ->
            ListPreferenceEntry(
                value = mode,
                label = { stringResource(id = mode.nameResourceId) },
                enabled = if (mode == EnhancedGlanceAppSmartspace) {
                    appUsable || selected == EnhancedGlanceAppSmartspace
                } else {
                    mode.isAvailable(context = context)
                },
            )
        }.toList()
    }

    val supplying = appCards != null || appStatus == EnhancedGlanceAppClient.Status.CONNECTING
    val summary = when {
        selected != EnhancedGlanceAppSmartspace -> null
        !GlanceSourceMigration.fallsBackToBuiltIn(selected.toString(), appUsable, supplying) -> null
        !appUsable -> stringResource(id = R.string.smartspace_mode_enhanced_glance_unavailable)
        else -> stringResource(id = R.string.smartspace_mode_enhanced_glance_fallback)
    }

    ListPreference(
        entries = entries,
        value = selected,
        onValueChange = { mode ->
            if (mode == EnhancedGlanceAppSmartspace) {
                chooseEnhancedGlanceApp(context, adapter, permissionLauncher)
            } else {
                adapter.onChange(mode)
            }
        },
        label = stringResource(id = R.string.smartspace_mode_label),
        description = summary,
        modifier = modifier,
    )
}

/** Origami: top of the first page, a movable widget, or fixed on every page (Enhanced Glance only). */
@Composable
fun GlancePlacementPreference(
    modifier: Modifier = Modifier,
) {
    val entries = remember {
        GlancePlacement.values().map { placement ->
            ListPreferenceEntry(
                value = placement,
                description = placement.descriptionResId?.let { id -> { stringResource(id = id) } },
                label = { stringResource(id = placement.labelResId) },
            )
        }
    }

    ListPreference(
        adapter = preferenceManager2().glancePlacement.getAdapter(),
        entries = entries,
        label = stringResource(id = R.string.glance_placement),
        modifier = modifier,
    )
}

/** Origami: Enhanced Glance 1 or 2 grid rows tall. */
@Composable
fun GlanceHeightPreference(
    modifier: Modifier = Modifier,
) {
    val entries = remember {
        listOf(
            ListPreferenceEntry(value = 1, label = { stringResource(id = R.string.glance_height_one_row) }),
            ListPreferenceEntry(
                value = 2,
                description = { stringResource(id = R.string.glance_height_two_rows_description) },
                label = { stringResource(id = R.string.glance_height_two_rows) },
            ),
            // Origami: room for Enhanced Glance's Dashboard on the inner screen
            ListPreferenceEntry(
                value = 3,
                description = { stringResource(id = R.string.glance_height_three_rows_description) },
                label = { stringResource(id = R.string.glance_height_three_rows) },
            ),
        )
    }

    ListPreference(
        adapter = preferenceManager2().glanceHeight.getAdapter(),
        entries = entries,
        label = stringResource(id = R.string.glance_height),
        modifier = modifier,
    )
}

/**
 * Origami: the built-in Glance's width on the unfolded inner screen (top of the first page or every
 * page; "Move anywhere" is sized with its handles). Inner screen only (ScreenOnly): one value,
 * shown and editable on both screens (grey "Inner screen" hint on the cover). Full width moves the second page's top items out of the way (Undo).
 */
@Composable
fun GlanceWidthPreference(
    modifier: Modifier = Modifier,
) {
    val placement = preferenceManager2().glancePlacement.getAdapter().state.value
    val screen by app.lawnchair.preferences.ScreenScope.uiState.collectAsState()
    val shown = placement != GlancePlacement.FREE &&
        app.lawnchair.preferences.ScreenOnly.shown("glance_width", screen)
    val entries = remember {
        listOf(
            ListPreferenceEntry(
                value = GlancePlacement.WIDTH_NORMAL,
                description = { stringResource(id = R.string.glance_width_normal_description) },
                label = { stringResource(id = R.string.glance_width_normal) },
            ),
            ListPreferenceEntry(
                value = GlancePlacement.WIDTH_FULL,
                description = { stringResource(id = R.string.glance_width_full_description) },
                label = { stringResource(id = R.string.glance_width_full) },
            ),
        )
    }
    ExpandAndShrink(visible = shown) {
        // Inner screen only: shown on the cover too, with a grey "Inner screen" hint
        app.lawnchair.ui.preferences.components.ScreenOnlyGate(app.lawnchair.preferences.ScreenScope.Screen.INNER) {
            ListPreference(
                adapter = preferenceManager2().glanceWidth.getAdapter(),
                entries = entries,
                label = stringResource(id = R.string.glance_width),
                modifier = modifier,
            )
        }
    }
}

/** Origami: opt-in soft plate behind the 2-row At a Glance (off by default). */
@Composable
fun GlanceBoldPlatePreference(
    modifier: Modifier = Modifier,
) {
    val twoRows = EgGlanceGating.rows(rememberEgGlanceActive(), preferenceManager2().glanceHeight.getAdapter().state.value) >= 2
    val plateAdapter = preferenceManager().glanceBoldPlate.getAdapter()
    ExpandAndShrink(visible = twoRows) {
        Column {
            SwitchPreference(
                adapter = plateAdapter,
                label = stringResource(id = R.string.glance_bold_plate),
                description = stringResource(id = R.string.glance_bold_plate_description),
                modifier = modifier,
            )
            // Origami: the plate's look, soft or frosted glass like the wide layouts' small cards
            ExpandAndShrink(visible = plateAdapter.state.value) {
                SwitchPreference(
                    adapter = preferenceManager().glanceBoldPlateFrosted.getAdapter(),
                    label = stringResource(id = R.string.glance_bold_plate_frosted),
                    description = stringResource(id = R.string.glance_bold_plate_frosted_description),
                )
            }
        }
    }
}

/** Origami: the dock's search bar below the dock icons (Pixel) or above them (One UI). */
@Composable
fun DockSearchPositionPreference(
    modifier: Modifier = Modifier,
) {
    val entries = remember {
        listOf(
            ListPreferenceEntry(value = false, label = { stringResource(id = R.string.dock_search_position_below) }),
            ListPreferenceEntry(value = true, label = { stringResource(id = R.string.dock_search_position_above) }),
        )
    }

    ListPreference(
        adapter = preferenceManager2().dockSearchAboveDock.getAdapter(),
        entries = entries,
        label = stringResource(id = R.string.dock_search_position),
        modifier = modifier,
    )
}

@Composable
fun SmartspacePreview(
    modifier: Modifier = Modifier,
) {
    val themeRes = if (isSelectedThemeDark) R.style.AppTheme_Dark else R.style.AppTheme_DarkText
    val context = LocalContext.current
    val themedContext = remember(themeRes) { ContextThemeWrapper(context, themeRes) }

    PreferenceGroup(
        heading = stringResource(id = R.string.preview_label),
        modifier = modifier,
    ) {
        Surface(
            color = preferenceGroupColor(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            CompositionLocalProvider(LocalContext provides themedContext) {
                AndroidView(
                    factory = {
                        val view = SmartspaceViewContainer(it, previewMode = true)
                        val height = it.resources
                            .getDimensionPixelSize(R.dimen.enhanced_smartspace_height)
                        view.layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, height)
                        view
                    },
                    modifier = Modifier.padding(
                        start = 8.dp,
                        end = 8.dp,
                        top = 8.dp,
                        bottom = 8.dp,
                    ),
                )
            }
        }
        LaunchedEffect(key1 = null) {
            SmartspaceProvider.INSTANCE.get(context).startSetup(context as Activity)
        }
    }
}

@Composable
fun SmartspaceDateAndTimePreferences(
    modifier: Modifier = Modifier,
) {
    val preferenceManager2 = preferenceManager2()

    val calendarAdapter = preferenceManager2.smartspaceCalendar.getAdapter()
    val showDateAdapter = preferenceManager2.smartspaceShowDate.getAdapter()
    val showTimeAdapter = preferenceManager2.smartspaceShowTime.getAdapter()

    val calendarHasMinimumContent = !showDateAdapter.state.value || !showTimeAdapter.state.value
    val calendar = calendarAdapter.state.value

    PreferenceGroup(
        heading = stringResource(id = R.string.smartspace_date_and_time),
        modifier = modifier.padding(top = 8.dp),
    ) {
        val supportCustomizationFormat = calendar.formatCustomizationSupport
        ExpandAndShrink(visible = supportCustomizationFormat) {
            SwitchPreference(
                adapter = showDateAdapter,
                label = stringResource(id = R.string.smartspace_date),
                enabled = if (showDateAdapter.state.value) !calendarHasMinimumContent else true,
            )
        }
        ExpandAndShrink(visible = supportCustomizationFormat && showDateAdapter.state.value) {
            SmartspaceCalendarPreference()
        }
        ExpandAndShrink(visible = supportCustomizationFormat) {
            SwitchPreference(
                adapter = showTimeAdapter,
                label = stringResource(id = R.string.smartspace_time),
                enabled = if (showTimeAdapter.state.value) !calendarHasMinimumContent else true,
            )
        }
        ExpandAndShrink(visible = supportCustomizationFormat && showTimeAdapter.state.value) {
            SmartspaceTimeFormatPreference()
        }
    }
}

@Composable
fun SmartspaceTimeFormatPreference(
    modifier: Modifier = Modifier,
) {
    val entries = remember {
        SmartspaceTimeFormat.values().map { format ->
            ListPreferenceEntry(format) { stringResource(id = format.nameResourceId) }
        }
    }

    val adapter = preferenceManager2().smartspaceTimeFormat.getAdapter()

    ListPreference(
        adapter = adapter,
        entries = entries,
        label = stringResource(id = R.string.smartspace_time_format),
        modifier = modifier,
    )
}

@Composable
fun SmartspaceCalendarPreference(
    modifier: Modifier = Modifier,
) {
    val entries = remember {
        SmartspaceCalendar.values().map { calendar ->
            ListPreferenceEntry(calendar) { stringResource(id = calendar.nameResourceId) }
        }
    }

    val adapter = preferenceManager2().smartspaceCalendar.getAdapter()

    ListPreference(
        adapter = adapter,
        entries = entries,
        label = stringResource(id = R.string.smartspace_calendar),
        modifier = modifier,
    )
}

@Composable
fun SmartspacerSettings(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val prefs2 = preferenceManager2()

    Column(modifier) {
        PreferenceGroup(
            heading = stringResource(id = R.string.smartspacer_settings),
        ) {
            SliderPreference(
                label = stringResource(R.string.maximum_number_of_targets),
                adapter = prefs2.smartspacerMaxCount.getAdapter(),
                valueRange = 5..15,
                step = 1,
            )
            ClickablePreference(label = stringResource(R.string.open_smartspacer_settings)) {
                val intent = context.packageManager.getLaunchIntentForPackage(
                    SmartspacerConstants.SMARTSPACER_PACKAGE_NAME,
                )
                context.startActivity(intent)
            }
        }
    }
}
