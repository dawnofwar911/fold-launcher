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
import android.content.Intent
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
import androidx.compose.runtime.rememberCoroutineScope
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
import app.lawnchair.smartspace.glance.app.EnhancedGlanceAppClient
import app.lawnchair.smartspace.glance.googlehome.GoogleHomeCredentials
import app.lawnchair.smartspace.glance.googlehome.GoogleHomeSignInActivity
import app.lawnchair.smartspace.glance.googlehome.GoogleHomeTimers
import app.lawnchair.smartspace.model.EnhancedGlanceAppSmartspace
import app.lawnchair.smartspace.model.LawnchairSmartspace
import app.lawnchair.smartspace.model.SmartspaceCalendar
import app.lawnchair.smartspace.model.SmartspaceMode
import app.lawnchair.smartspace.model.SmartspaceTimeFormat
import app.lawnchair.smartspace.model.Smartspacer
import app.lawnchair.smartspace.provider.NowPlayingProvider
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
import kotlinx.coroutines.launch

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
                    GlancePlacementPreference()
                    GlanceHeightPreference() // Fold
                    GlanceBoldPlatePreference() // Fold
                    GlanceAlarmAppPreference() // Fold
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

                        // Origami: the app's status and access, then the built-in settings it falls back to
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
    // Origami: the Enhanced Glance app decides the card order while it is the provider (its API,
    // section 6), so Origami's own ranking settings are hidden and link to the app's instead.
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
                        // Fold: house-wide Now Playing (Google Cast, Home Assistant), under the Now Playing switch
                        if (it is NowPlayingProvider) HouseNowPlayingPreferences()
                    }
                }
            if (appIsProvider) {
                EnhancedGlanceAppOrderLink()
            } else {
                SwitchPreference(
                    adapter = preferenceManager2().smartspaceSingleLine.getAdapter(),
                    label = stringResource(id = R.string.smartspace_single_line),
                    description = stringResource(id = R.string.smartspace_single_line_description),
                )
            }
        }
        GoogleHomeSpeakerPreferences()
        GlanceHomeAssistantPreferences() // Fold: Home Assistant URL + token (house Now Playing)
        GlancePreviewPreferences() // Fold: sample of every source for two minutes
        GlanceSources2Preferences() // Fold: football team, Octopus Energy key, Met Office region
        GlanceLeaveByPreferences() // Fold: leave-by buffer and travel mode
        GlanceApiPreferences() // Fold: cards other apps post (docs/GLANCE_API.md)
        SmartspaceDateAndTimePreferences()
    }
}

/** Fold Launcher: sign in or out of Google Home for speaker timers. */
@Composable
fun GoogleHomeSpeakerPreferences(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val credentials = remember { GoogleHomeCredentials.get(context) }
    val signedIn by credentials.signedIn.collectAsState()
    val speakerPref = preferenceManager2().smartspaceGoogleHomeTimers
    val scope = rememberCoroutineScope()

    PreferenceGroup(
        heading = stringResource(id = R.string.google_home_speakers),
        modifier = modifier.padding(top = 8.dp),
    ) {
        if (signedIn) {
            ClickablePreference(
                label = stringResource(id = R.string.google_home_sign_out),
                subtitle = stringResource(id = R.string.google_home_sign_out_description),
                confirmationText = stringResource(id = R.string.google_home_sign_out_confirm),
            ) {
                scope.launch {
                    speakerPref.set(false)
                    GoogleHomeTimers.get(context).reset()
                    credentials.signOut()
                }
            }
        } else {
            ClickablePreference(
                label = stringResource(id = R.string.google_home_sign_in),
                subtitle = stringResource(id = R.string.google_home_sign_in_description),
            ) {
                context.startActivity(Intent(context, GoogleHomeSignInActivity::class.java))
            }
        }
    }
}

@Composable
fun SmartspaceProviderPreference(
    adapter: PreferenceAdapter<SmartspaceMode>,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    // Origami: the Enhanced Glance app is offered only while it's installed (or already chosen),
    // and the built-in Glance is called "Built-in" beside it.
    val appClient = remember { EnhancedGlanceAppClient.get(context) }
    val appInstalled by appClient.installed.collectAsState()
    val selected = adapter.state.value
    val permissionLauncher = rememberEnhancedGlancePermissionLauncher()

    val entries = remember(appInstalled, selected) {
        SmartspaceMode.values()
            .filter { mode -> mode != EnhancedGlanceAppSmartspace || appInstalled || selected == EnhancedGlanceAppSmartspace }
            .map { mode ->
                val nameRes = if (mode == LawnchairSmartspace && appInstalled) R.string.smartspace_mode_built_in else mode.nameResourceId
                ListPreferenceEntry(
                    value = mode,
                    label = { stringResource(id = nameRes) },
                    enabled = mode.isAvailable(context = context),
                )
            }.toList()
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
        modifier = modifier,
    )
}

/** Fold Launcher: which app's alarms the next-alarm card shows. */
@Composable
fun GlanceAlarmAppPreference(
    modifier: Modifier = Modifier,
) {
    val entries = remember {
        app.lawnchair.smartspace.provider.NextAlarmProvider.APPS.map { (pkg, labelRes) ->
            ListPreferenceEntry(value = pkg, label = { stringResource(id = labelRes) })
        }
    }
    ListPreference(
        adapter = preferenceManager2().smartspaceAlarmApp.getAdapter(),
        entries = entries,
        label = stringResource(id = R.string.glance_alarm_app),
        modifier = modifier,
    )
}

/** Fold Launcher: top of the first page, a movable widget, or fixed on every page. */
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

/** Fold Launcher: At a Glance 1 or 2 grid rows tall. */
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
        )
    }

    ListPreference(
        adapter = preferenceManager2().glanceHeight.getAdapter(),
        entries = entries,
        label = stringResource(id = R.string.glance_height),
        modifier = modifier,
    )
}

/** Fold Launcher: opt-in soft plate behind the 2-row At a Glance (off by default). */
@Composable
fun GlanceBoldPlatePreference(
    modifier: Modifier = Modifier,
) {
    val twoRows = preferenceManager2().glanceHeight.getAdapter().state.value >= 2
    ExpandAndShrink(visible = twoRows) {
        SwitchPreference(
            adapter = preferenceManager().glanceBoldPlate.getAdapter(),
            label = stringResource(id = R.string.glance_bold_plate),
            description = stringResource(id = R.string.glance_bold_plate_description),
            modifier = modifier,
        )
    }
}

/** Fold Launcher: the dock's search bar below the dock icons (Pixel) or above them (One UI). */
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
