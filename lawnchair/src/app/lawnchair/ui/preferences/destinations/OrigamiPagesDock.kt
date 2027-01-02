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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccessibilityNew
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.CallToAction
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.QueryStats
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.VerticalSplit
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Vibration
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.lawnchair.dock.DockAutoHide
import app.lawnchair.dock.DockGeometry
import app.lawnchair.dock.DockKeyboardMode
import app.lawnchair.dock.DockTrigger
import app.lawnchair.dock.OrigamiDock
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences.preferenceManager
import app.lawnchair.shizuku.ShizukuHint
import app.lawnchair.ui.ModalBottomSheetContent
import app.lawnchair.ui.preferences.components.controls.MainSwitchPreference
import app.lawnchair.ui.preferences.components.controls.OrigamiSegmentedRow
import app.lawnchair.ui.preferences.components.controls.ShizukuHintRow
import app.lawnchair.ui.preferences.components.controls.SliderPreference
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.controls.rememberShizukuStatus
import app.lawnchair.ui.preferences.components.layout.ExpandAndShrink
import app.lawnchair.ui.preferences.components.layout.OrigamiRowDecor
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.components.layout.PreferenceTemplate
import app.lawnchair.ui.util.BottomSheetHandler
import app.lawnchair.ui.util.bottomSheetHandler
import com.android.launcher3.R

// ---- Settings › Origami Dock (work/dock-design/DESIGN.md §9, boards 08a–c) ----

/**
 * Origami Dock: its main switch (the first switch-on shows the disclosure, board 07, then opens
 * Android's accessibility screen), then Show the dock, Apps, Behaviour and Permissions. Inner
 * screen only, so no Cover | Inner pill. Stage 1 (31 Dec): Custom pinned list and App pairs.
 */
@Composable
internal fun OrigamiDockPage() {
    val context = LocalContext.current
    val prefs = preferenceManager()
    val enabled = prefs.origamiDockEnabled.getAdapter()
    val sheet = bottomSheetHandler
    var serviceOn by remember { mutableStateOf(OrigamiDock.isServiceEnabled(context)) }
    var usage by remember { mutableStateOf(OrigamiDock.hasUsageAccess(context)) }
    var talkBack by remember { mutableStateOf(OrigamiDock.isTouchExploration(context)) }
    LifecycleResumeEffect(Unit) {
        serviceOn = OrigamiDock.isServiceEnabled(context)
        usage = OrigamiDock.hasUsageAccess(context)
        talkBack = OrigamiDock.isTouchExploration(context)
        onPauseOrDispose { }
    }
    MainSwitchPreference(
        checked = enabled.state.value,
        onCheckedChange = { on ->
            if (!on) {
                enabled.onChange(false)
            } else if (!OrigamiDock.hasConsent(context)) {
                showOrigamiDockDisclosure(sheet, agreeing = true) {
                    prefs.origamiDockConsent.set(OrigamiDock.consentValue())
                    enabled.onChange(true)
                    if (!OrigamiDock.isServiceEnabled(context)) OrigamiDock.openAccessibilitySettings(context)
                }
            } else {
                enabled.onChange(true)
                if (!OrigamiDock.isServiceEnabled(context)) OrigamiDock.openAccessibilitySettings(context)
            }
        },
        label = stringResource(R.string.origami_dock_main_switch),
        description = stringResource(R.string.origami_dock_inner_only),
    ) {
        if (!serviceOn || talkBack) {
            PreferenceGroup {
                if (!serviceOn) {
                    OrigamiAnchor("dock_paused", icon = Icons.Outlined.PauseCircle) {
                        PreferenceTemplate(
                            title = { Text(stringResource(R.string.origami_dock_paused)) },
                            description = { Text(stringResource(R.string.origami_dock_paused_summary)) },
                            endWidget = {
                                Button(onClick = { OrigamiDock.openAccessibilitySettings(context) }, shapes = ButtonDefaults.shapes()) {
                                    Text(stringResource(R.string.origami_dock_turn_on))
                                }
                            },
                        )
                    }
                }
                if (talkBack) {
                    OrigamiAnchor("dock_talkback", icon = Icons.Outlined.AccessibilityNew) {
                        PreferenceTemplate(
                            title = { Text(stringResource(R.string.origami_dock_talkback)) },
                            description = { Text(stringResource(R.string.origami_dock_talkback_summary)) },
                        )
                    }
                }
            }
        }
        OrigamiDockShowGroup()
        OrigamiDockAppsGroup()
        OrigamiDockBehaviourGroup(serviceOn = serviceOn)
        OrigamiDockPermissionsGroup(serviceOn = serviceOn, usage = usage)
    }
}

/** Show the dock: Trigger, Strip height, Strip width (bottom strip only), Handle hint, Hold to open. */
@Composable
private fun OrigamiDockShowGroup() {
    val prefs = preferenceManager()
    val trigger = prefs.origamiDockTrigger.getAdapter()
    val bottom = DockTrigger.of(trigger.state.value) == DockTrigger.BOTTOM
    PreferenceGroup(heading = stringResource(R.string.origami_dock_section_show)) {
        OrigamiAnchor("dock_trigger", segmented = true) {
            val ids = DockTrigger.entries.map { it.id }
            OrigamiSegmentedRow(
                label = stringResource(R.string.origami_dock_trigger),
                options = listOf(
                    stringResource(R.string.origami_dock_trigger_bottom),
                    stringResource(R.string.origami_dock_trigger_left),
                    stringResource(R.string.origami_dock_trigger_right),
                ),
                selected = ids.indexOf(DockTrigger.of(trigger.state.value).id),
                onSelect = { trigger.onChange(ids[it]) },
                note = if (bottom) null else stringResource(R.string.origami_dock_trigger_edge_note),
            )
        }
        // The strip size only applies to the bottom strip: hidden (not greyed) for a left/right
        // edge handle, like other rows that don't apply; the stored values are kept.
        ExpandAndShrink(visible = bottom) {
            OrigamiAnchor("dock_strip_height") {
                SliderPreference(
                    label = stringResource(R.string.origami_dock_strip_height),
                    adapter = prefs.origamiDockStripHeight.getAdapter(),
                    valueRange = DockGeometry.STRIP_HEIGHT_MIN_DP..DockGeometry.STRIP_HEIGHT_MAX_DP,
                    step = 2,
                    showUnit = "dp",
                )
            }
        }
        ExpandAndShrink(visible = bottom) {
            OrigamiAnchor("dock_strip_width") {
                SliderPreference(
                    label = stringResource(R.string.origami_dock_strip_width),
                    adapter = prefs.origamiDockStripWidth.getAdapter(),
                    valueRange = DockGeometry.STRIP_WIDTH_MIN_PERCENT..DockGeometry.STRIP_WIDTH_MAX_PERCENT,
                    step = 5,
                    showUnit = "%",
                )
            }
        }
        OrigamiAnchor("dock_handle_hint", icon = Icons.Outlined.DragHandle) {
            SwitchPreference(
                adapter = prefs.origamiDockHandleHint.getAdapter(),
                label = stringResource(R.string.origami_dock_handle_hint),
                description = stringResource(R.string.origami_dock_handle_hint_summary),
            )
        }
        OrigamiAnchor("dock_hold_to_open", icon = Icons.Outlined.TouchApp) {
            SwitchPreference(
                adapter = prefs.origamiDockHoldToOpen.getAdapter(),
                label = stringResource(R.string.origami_dock_hold_to_open),
                description = stringResource(R.string.origami_dock_hold_to_open_summary),
            )
        }
    }
}

/** Apps: Pinned apps (Home dock or Custom), Recent apps, App drawer button; then App pairs. */
@Composable
private fun OrigamiDockAppsGroup() {
    val prefs = preferenceManager()
    val pinned = prefs.origamiDockPinned.getAdapter()
    PreferenceGroup(heading = stringResource(R.string.origami_dock_section_apps)) {
        OrigamiAnchor("dock_pinned", segmented = true) {
            OrigamiSegmentedRow(
                label = stringResource(R.string.origami_dock_pinned),
                options = listOf(stringResource(R.string.origami_dock_pinned_home), stringResource(R.string.origami_dock_pinned_custom)),
                selected = if (pinned.state.value == "custom") 1 else 0,
                // Stage 1: Custom is its own list; switching never touches the Home dock
                onSelect = { pinned.onChange(if (it == 1) "custom" else "home") },
                note = stringResource(if (pinned.state.value == "custom") R.string.origami_dock_pinned_note_custom else R.string.origami_dock_pinned_note),
            )
        }
        OrigamiDockCustomPinnedRow()
        OrigamiAnchor("dock_recents") {
            SliderPreference(
                label = stringResource(R.string.origami_dock_recents),
                adapter = prefs.origamiDockRecents.getAdapter(),
                valueRange = 0..5,
                step = 1,
                description = stringResource(R.string.origami_dock_recents_summary),
            )
        }
        OrigamiAnchor("dock_drawer_button", icon = Icons.Outlined.Apps) {
            SwitchPreference(
                adapter = prefs.origamiDockDrawerButton.getAdapter(),
                label = stringResource(R.string.origami_dock_drawer_button_pref),
                description = stringResource(R.string.origami_dock_drawer_button_summary),
            )
        }
    }
    OrigamiDockPairsGroup()
}

/** Behaviour: Auto-hide after, Hide over the keyboard (the window list) and its mode, Hide in full-screen apps and games, Haptics. */
@Composable
private fun OrigamiDockBehaviourGroup(serviceOn: Boolean) {
    val prefs = preferenceManager()
    val shizuku by rememberShizukuStatus()
    val autoHide = prefs.origamiDockAutoHide.getAdapter()
    PreferenceGroup(heading = stringResource(R.string.origami_dock_section_behaviour)) {
        OrigamiAnchor("dock_auto_hide", segmented = true) {
            OrigamiSegmentedRow(
                label = stringResource(R.string.origami_dock_auto_hide),
                options = DockAutoHide.CHOICES.map {
                    if (it == 0) stringResource(R.string.origami_dock_auto_hide_never) else stringResource(R.string.origami_dock_seconds, it)
                },
                selected = DockAutoHide.index(autoHide.state.value),
                onSelect = { autoHide.onChange(DockAutoHide.CHOICES[it]) },
            )
        }
        val hideKeyboard = prefs.origamiDockHideKeyboard.getAdapter()
        OrigamiAnchor("dock_hide_keyboard", icon = Icons.Outlined.Keyboard) {
            SwitchPreference(
                adapter = hideKeyboard,
                label = stringResource(R.string.origami_dock_hide_keyboard),
                description = stringResource(R.string.origami_dock_hide_keyboard_summary),
            )
        }
        // What happens over the keyboard only applies while Hide over the keyboard is on: hidden
        // (not greyed) under that switch while it's off, keeping the stored mode (DESIGN.md 4.7)
        ExpandAndShrink(visible = hideKeyboard.state.value) {
            OrigamiAnchor("dock_keyboard_mode", segmented = true) {
                val mode = prefs.origamiDockKeyboardMode.getAdapter()
                val modes = DockKeyboardMode.entries
                OrigamiSegmentedRow(
                    label = stringResource(R.string.origami_dock_keyboard_mode),
                    options = listOf(stringResource(R.string.origami_dock_keyboard_handle), stringResource(R.string.origami_dock_keyboard_hide)),
                    selected = modes.indexOf(DockKeyboardMode.of(mode.state.value)).coerceAtLeast(0),
                    onSelect = { mode.onChange(modes[it].id) },
                    // Only for the side handle: the grey line never repeats the choice (DESIGN.md 4.3a)
                    note = if (DockKeyboardMode.of(mode.state.value) == DockKeyboardMode.HANDLE) stringResource(R.string.origami_dock_keyboard_mode_summary) else null,
                )
            }
        }
        OrigamiAnchor("dock_hide_fullscreen", icon = Icons.Outlined.Fullscreen) {
            SwitchPreference(
                adapter = prefs.origamiDockHideFullscreen.getAdapter(),
                label = stringResource(R.string.origami_dock_hide_fullscreen),
                description = stringResource(R.string.origami_dock_hide_fullscreen_summary),
            )
        }
        OrigamiAnchor("dock_haptics", icon = Icons.Outlined.Vibration) {
            SwitchPreference(
                adapter = prefs.origamiDockHaptics.getAdapter(),
                label = stringResource(R.string.origami_dock_haptics),
                description = stringResource(R.string.origami_dock_haptics_summary),
            )
        }
        // Build 307: on One UI only WMShell's own split command (through Shizuku) splits from full
        // screen, so it is on by default here, guarded (DockWmShellGuard); was a Developer option
        val shellSplit = prefs.origamiDockShellSplit.getAdapter()
        OrigamiAnchor("dock_shell_split", icon = Icons.Outlined.VerticalSplit) {
            SwitchPreference(
                adapter = shellSplit,
                label = stringResource(R.string.origami_dock_shell_split),
                description = stringResource(R.string.origami_dock_shell_split_summary),
            )
        }
        // One quiet line while the dock splits with Shizuku and Shizuku isn't there (it drops on
        // wireless debugging); the dock binds again by itself when it is back (DockShell)
        val hint = ShizukuHint.forDock(
            serviceOn,
            shellSplit.state.value,
            shizuku != ShizukuHint.Kind.NOT_RUNNING,
            shizuku == ShizukuHint.Kind.NONE,
        )
        ExpandAndShrink(visible = hint != ShizukuHint.Kind.NONE) {
            ShizukuHintRow(kind = hint, text = stringResource(R.string.origami_dock_shizuku_stopped))
        }
        // Build 316 ("Can we remove that flash?"): the split preview over the switch for an app
        // that has no task yet (DockSplitCover)
        OrigamiAnchor("dock_split_cover", icon = Icons.Outlined.VerticalSplit) {
            SwitchPreference(
                adapter = prefs.origamiDockSplitCover.getAdapter(),
                label = stringResource(R.string.origami_dock_split_cover),
                description = stringResource(R.string.origami_dock_split_cover_summary),
            )
        }
    }
}

/** Permissions: the accessibility service, Usage access (optional), What Origami Dock uses. */
@Composable
private fun OrigamiDockPermissionsGroup(serviceOn: Boolean, usage: Boolean) {
    val context = LocalContext.current
    val sheet = bottomSheetHandler
    PreferenceGroup(heading = stringResource(R.string.origami_dock_section_permissions)) {
        OrigamiAnchor("dock_service", icon = Icons.Outlined.AccessibilityNew) {
            PreferenceTemplate(
                title = { Text(stringResource(R.string.origami_dock_service)) },
                description = { Text(stringResource(R.string.origami_dock_service_summary)) },
                endWidget = {
                    OrigamiDockStatusButton(
                        on = serviceOn,
                        onText = stringResource(R.string.origami_dock_allowed),
                        offText = stringResource(R.string.origami_dock_turn_on),
                    ) { OrigamiDock.openAccessibilitySettings(context) }
                },
                onClick = { OrigamiDock.openAccessibilitySettings(context) },
            )
        }
        OrigamiAnchor("dock_usage", icon = Icons.Outlined.QueryStats) {
            PreferenceTemplate(
                title = { Text(stringResource(R.string.origami_dock_usage)) },
                description = { Text(stringResource(R.string.origami_dock_usage_summary)) },
                endWidget = {
                    OrigamiDockStatusButton(
                        on = usage,
                        onText = stringResource(R.string.origami_dock_allowed),
                        offText = stringResource(R.string.origami_dock_allow),
                    ) { OrigamiDock.openUsageAccessSettings(context) }
                },
                onClick = { OrigamiDock.openUsageAccessSettings(context) },
            )
        }
        OrigamiAnchor("dock_what_it_uses", icon = Icons.Outlined.Shield, tone = OrigamiRowDecor.Tone.ACTION) {
            PreferenceTemplate(
                title = { Text(stringResource(R.string.origami_dock_what_it_uses)) },
                onClick = { showOrigamiDockDisclosure(sheet, agreeing = false) {} },
            )
        }
    }
}

@Composable
private fun OrigamiDockStatusButton(on: Boolean, onText: String, offText: String, onClick: () -> Unit) {
    if (on) {
        FilledTonalButton(onClick = onClick, shapes = ButtonDefaults.shapes()) { Text(onText) }
    } else {
        Button(onClick = onClick, shapes = ButtonDefaults.shapes()) { Text(offText) }
    }
}

/**
 * The prominent disclosure (board 07, C6) before Android's accessibility screen: what it does,
 * why it needs an accessibility service, what it never does, the optional extras, and Android's
 * generic warning with the restricted-settings step. [agreeing]: Not now / Agree and continue
 * (consent is stored with its text version and date); otherwise only Close ("What Origami Dock
 * uses").
 */
internal fun showOrigamiDockDisclosure(sheet: BottomSheetHandler, agreeing: Boolean, onAgree: () -> Unit) {
    sheet.show {
        val context = LocalContext.current
        ModalBottomSheetContent(
            title = {
                Column {
                    Text(stringResource(R.string.origami_dock_disclosure_title), style = MaterialTheme.typography.headlineSmall)
                    Text(
                        stringResource(R.string.origami_dock_disclosure_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            buttons = {
                if (agreeing) {
                    OutlinedButton(onClick = { sheet.hide() }, shapes = ButtonDefaults.shapes()) {
                        Text(stringResource(R.string.origami_dock_disclosure_not_now))
                    }
                    Button(
                        onClick = {
                            sheet.hide()
                            onAgree()
                        },
                        shapes = ButtonDefaults.shapes(),
                        modifier = Modifier.padding(start = 8.dp),
                    ) {
                        Text(stringResource(R.string.origami_dock_disclosure_agree))
                    }
                } else {
                    Button(onClick = { sheet.hide() }, shapes = ButtonDefaults.shapes()) {
                        Text(stringResource(R.string.origami_dock_disclosure_close))
                    }
                }
            },
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier
                    .heightIn(max = 560.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                DisclosureItem(Icons.Outlined.CallToAction, R.string.origami_dock_disclosure_does, R.string.origami_dock_disclosure_does_body)
                DisclosureItem(Icons.Outlined.AccessibilityNew, R.string.origami_dock_disclosure_why, R.string.origami_dock_disclosure_why_body)
                DisclosureItem(Icons.Outlined.Block, R.string.origami_dock_disclosure_never, R.string.origami_dock_disclosure_never_body)
                DisclosureItem(Icons.Outlined.Tune, R.string.origami_dock_disclosure_extras, R.string.origami_dock_disclosure_extras_body)
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.Top) {
                        Icon(Icons.Outlined.Info, contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            stringResource(R.string.origami_dock_disclosure_warning),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 12.dp),
                        )
                    }
                }
                if (!agreeing) {
                    val consent = OrigamiDock.prefs(context).getString(OrigamiDock.KEY_CONSENT, "").orEmpty()
                    val date = consent.substringAfter('@', "")
                    if (date.isNotEmpty()) {
                        Text(
                            stringResource(R.string.origami_dock_disclosure_agreed, date),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DisclosureItem(icon: ImageVector, title: Int, body: Int) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
        Column(modifier = Modifier.padding(start = 16.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
