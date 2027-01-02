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

import android.widget.Toast
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.CenterFocusWeak
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeveloperMode
import androidx.compose.material.icons.outlined.DynamicFeed
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.SlowMotionVideo
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.lawnchair.backup.SafetyBackups
import app.lawnchair.debug.DeveloperOptions
import app.lawnchair.debug.FoldDebugReport
import app.lawnchair.debug.FoldLog
import app.lawnchair.debug.OrigamiDevTools
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences.preferenceManager
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.ui.ModalBottomSheetContent
import app.lawnchair.ui.preferences.LocalNavController
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.components.controls.MainSwitchPreference
import app.lawnchair.ui.preferences.components.controls.OrigamiSegmentedRow
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.controls.WarningPreference
import app.lawnchair.ui.preferences.components.layout.ExpandAndShrink
import app.lawnchair.ui.preferences.components.layout.OrigamiRowDecor
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.components.layout.PreferenceTemplate
import app.lawnchair.ui.preferences.navigation.Root
import app.lawnchair.ui.util.bottomSheetHandler
import app.lawnchair.util.isGestureNavContractCompatible
import com.android.launcher3.BuildConfig
import com.android.launcher3.R
import com.android.launcher3.Utilities
import kotlinx.coroutines.launch

// ---- About & troubleshooting › Developer options (work/settings-design/developer-audit.md, v2/39) ----

/**
 * Developer options, hidden by default: tapping the version 7 times in About shows its row
 * (DeveloperOptions). Its Show developer options switch at the top hides it again and goes back to
 * About. Then Logs, Unfold motion, Screens, Origami Dock (Show trigger strip) and Diagnostics and
 * resets. Nothing on it changes the layout.
 */
@Composable
internal fun OrigamiDeveloperPage() {
    val context = LocalContext.current
    val prefs = preferenceManager()
    val developer = prefs.enableDebugMenu.getAdapter()
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    MainSwitchPreference(
        checked = developer.state.value,
        onCheckedChange = { on ->
            DeveloperOptions.set(context, on)
            if (!on) backDispatcher?.onBackPressed()
        },
        label = stringResource(R.string.origami_dev_main_switch),
    ) {
        PreferenceGroup {
            OrigamiAnchor("dev_banner", icon = Icons.Outlined.DeveloperMode) {
                PreferenceTemplate(title = { Text(stringResource(R.string.origami_dev_banner)) })
            }
        }
        OrigamiDevLogsGroup()
        // A phone that doesn't fold never unfolds: its unfold rows are hidden and the group is "Motion"
        PreferenceGroup(heading = stringResource(if (isFoldableDevice) R.string.origami_dev_section_unfold else R.string.origami_dev_section_motion)) {
            OrigamiAnchor("slow_unfold", icon = Icons.Outlined.SlowMotionVideo, screenOnly = ScreenScope.Screen.INNER, foldOnly = true) {
                SwitchPreference(
                    adapter = prefs.foldSlowUnfold.getAdapter(),
                    label = stringResource(R.string.origami_slow_unfold),
                    description = stringResource(R.string.origami_slow_unfold_summary),
                )
            }
            OrigamiAnchor("rest_toast", icon = Icons.Outlined.CenterFocusWeak, screenOnly = ScreenScope.Screen.INNER, foldOnly = true) {
                SwitchPreference(
                    adapter = prefs.debugRestCheckToast.getAdapter(),
                    label = stringResource(R.string.origami_dev_rest_toast),
                    description = stringResource(R.string.origami_dev_rest_toast_summary),
                )
            }
            OrigamiAnchor("frames_toast", icon = Icons.Outlined.Speed) {
                SwitchPreference(
                    adapter = prefs.debugFrameStatsToast.getAdapter(),
                    label = stringResource(R.string.origami_dev_frames_toast),
                    description = stringResource(R.string.origami_dev_frames_toast_summary),
                )
            }
        }
        // Screens: only on a phone that folds (the act-as row stays while it's on, to turn it off)
        if (app.lawnchair.preferences.FoldDevice.hardwareFolds) {
            PreferenceGroup(heading = stringResource(R.string.origami_dev_section_screens)) {
                OrigamiAnchor("force_profile", foldOnly = true) { OrigamiDevForceProfileRow() }
                OrigamiAnchor("act_not_foldable", icon = Icons.Outlined.Smartphone) {
                    val act = prefs.debugActNotFoldable.getAdapter()
                    SwitchPreference(
                        checked = act.state.value,
                        onCheckedChange = { on ->
                            act.onChange(on)
                            // Every page (and the list pane beside it) draws again for the device it now is
                            generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }
                                .filterIsInstance<android.app.Activity>().firstOrNull()?.recreate()
                        },
                        label = stringResource(R.string.origami_dev_act_not_foldable),
                        description = stringResource(R.string.origami_dev_act_not_foldable_summary),
                    )
                }
            }
        }
        // Origami Dock works on the inner screen only: no group on a phone that doesn't fold
        if (app.lawnchair.ui.preferences.components.rememberScreenOnlyApplies(ScreenScope.Screen.INNER)) {
            PreferenceGroup(heading = stringResource(R.string.origami_dev_section_dock)) {
                OrigamiAnchor("dock_debug_strip", icon = Icons.Outlined.Visibility, screenOnly = ScreenScope.Screen.INNER) {
                    SwitchPreference(
                        adapter = prefs.origamiDockDebugStrip.getAdapter(),
                        label = stringResource(R.string.origami_dev_dock_strip),
                        description = stringResource(R.string.origami_dev_dock_strip_summary),
                    )
                }
            }
        }
        // Experimental: untested on Origami (Alex 2 Jan 2027), so it is here and not in Look › Motion
        PreferenceGroup(heading = stringResource(R.string.origami_section_experimental)) {
            OrigamiGestureNavContractRow()
        }
        PreferenceGroup {
            OrigamiNavRow(
                OrigamiPageId.ABOUT_DEVELOPER_TOOLS,
                subtitle = stringResource(R.string.origami_dev_page_tools_summary),
                icon = Icons.Outlined.Analytics,
            )
        }
    }
}

/** Logs: Fold log tags, Crash notification, Test crash (Share debug logs is in About). */
@Composable
private fun OrigamiDevLogsGroup() {
    val prefs = preferenceManager()
    PreferenceGroup(heading = stringResource(R.string.origami_dev_section_logs)) {
        // Share debug logs is in About only (one place for it, Option C)
        OrigamiAnchor("log_tags", icon = Icons.AutoMirrored.Outlined.Label) { OrigamiDevLogTagsRow() }
        OrigamiAnchor("crash_notification", icon = Icons.Outlined.BugReport) {
            SwitchPreference(
                adapter = prefs.debugCrashNotification.getAdapter(),
                label = stringResource(R.string.origami_dev_crash_notification),
                description = stringResource(R.string.origami_dev_crash_notification_summary),
            )
        }
        OrigamiAnchor("test_crash", icon = Icons.Outlined.Warning, tone = OrigamiRowDecor.Tone.DANGER) {
            ClickablePreference(
                label = stringResource(R.string.origami_dev_test_crash),
                subtitle = stringResource(R.string.origami_dev_test_crash_summary),
                confirmationText = stringResource(R.string.origami_dev_test_crash_confirm),
                onClick = { throw RuntimeException("Test crash from Developer options") },
            )
        }
    }
}

/**
 * Fold log tags: which of [FoldLog.TAGS] go to fold.log, and whether verbose lines do. The
 * summary names the first few tags kept; a sheet has a box per tag and the verbose switch. The
 * reader restarts with the new filter at once ([FoldLog.reload]).
 */
@Composable
private fun OrigamiDevLogTagsRow() {
    val prefs = preferenceManager()
    val tagsOff = prefs.debugFoldLogTagsOff.getAdapter()
    val verbose = prefs.debugFoldLogVerbose.getAdapter()
    val sheet = bottomSheetHandler
    val kept = FoldLog.TAGS.filter { it !in tagsOff.state.value }
    val shown = kept.take(4).map { FoldLog.label(it) }
    val names = when {
        kept.isEmpty() -> stringResource(R.string.origami_dev_log_tags_none)
        kept.size > shown.size -> stringResource(R.string.origami_dev_log_tags_more, shown.joinToString(", "), kept.size - shown.size)
        else -> shown.joinToString(", ")
    }
    val level = stringResource(if (verbose.state.value) R.string.origami_dev_log_verbose else R.string.origami_dev_log_debug)
    PreferenceTemplate(
        title = { Text(stringResource(R.string.origami_dev_log_tags)) },
        description = { Text("$names · $level") },
        endWidget = { Text(stringResource(R.string.origami_dev_log_tags_count, kept.size), style = MaterialTheme.typography.bodyLarge) },
        onClick = {
            sheet.show {
                ModalBottomSheetContent(
                    title = { Text(stringResource(R.string.origami_dev_log_tags)) },
                    buttons = {
                        OutlinedButton(onClick = { sheet.hide() }, shapes = ButtonDefaults.shapes()) {
                            Text(stringResource(android.R.string.ok))
                        }
                    },
                ) {
                    Column(modifier = Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                        SwitchPreference(
                            checked = verbose.state.value,
                            onCheckedChange = {
                                verbose.onChange(it)
                                FoldLog.reload()
                            },
                            label = stringResource(R.string.origami_dev_log_verbose_label),
                            description = stringResource(R.string.origami_dev_log_verbose_summary),
                        )
                        val allOn = tagsOff.state.value.none { it in FoldLog.TAGS }
                        OrigamiDevCheckRow(stringResource(R.string.origami_dev_log_all), allOn) { on ->
                            tagsOff.onChange(if (on) emptySet() else FoldLog.TAGS.toSet())
                            FoldLog.reload()
                        }
                        FoldLog.TAGS.forEach { tag ->
                            OrigamiDevCheckRow("${FoldLog.label(tag)}  ($tag)", tag !in tagsOff.state.value) { on ->
                                tagsOff.onChange(if (on) tagsOff.state.value - tag else tagsOff.state.value + tag)
                                FoldLog.reload()
                            }
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun OrigamiDevCheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    PreferenceTemplate(
        title = { Text(label) },
        startWidget = { Checkbox(checked = checked, onCheckedChange = null) },
        onClick = { onChange(!checked) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

/**
 * Force screen profile: Automatic (follows the hinge), Cover or Inner. In memory only
 * ([ScreenScope.setForcedProfile]), so it is back on Automatic after a restart.
 */
@Composable
private fun OrigamiDevForceProfileRow() {
    val ui by ScreenScope.uiState.collectAsState()
    if (!ui.enabled) {
        // Needs separate settings for each screen, which is set on the Settings home, not here:
        // the row stays with a grey reason and a tap that goes there (DESIGN.md 4.7)
        val navController = LocalNavController.current
        ClickablePreference(
            label = stringResource(R.string.origami_dev_force_profile),
            subtitle = stringResource(R.string.origami_dev_force_profile_needs_split),
        ) {
            navController.navigate(Root) {
                popUpTo(navController.graph.id) { inclusive = true }
            }
        }
        return
    }
    var forced by remember { mutableStateOf(ScreenScope.forcedProfile()) }
    val options = listOf(null, ScreenScope.Screen.COVER, ScreenScope.Screen.INNER)
    OrigamiSegmentedRow(
        label = stringResource(R.string.origami_dev_force_profile),
        options = listOf(
            stringResource(R.string.origami_dev_force_auto),
            stringResource(R.string.origami_dev_force_cover),
            stringResource(R.string.origami_dev_force_inner),
        ),
        selected = options.indexOf(forced).coerceAtLeast(0),
        onSelect = { i ->
            ScreenScope.setForcedProfile(options[i])
            forced = ScreenScope.forcedProfile()
        },
        note = stringResource(R.string.origami_dev_force_profile_note),
    )
}

// ---- Developer options › Diagnostics and resets ----

@Composable
internal fun OrigamiDeveloperToolsPage() {
    val context = LocalContext.current
    val prefs = preferenceManager()
    val prefs2 = preferenceManager2()
    PreferenceGroup(heading = stringResource(R.string.origami_dev_section_diagnostics)) {
        OrigamiAnchor("feed_status", icon = Icons.Outlined.DynamicFeed) { OrigamiDevFeedStatusRow() }
        OrigamiAnchor("copy_feed", icon = Icons.Outlined.ContentCopy, tone = OrigamiRowDecor.Tone.ACTION) {
            ClickablePreference(
                label = stringResource(R.string.fold_debug_copy_feed),
                subtitle = stringResource(R.string.fold_debug_copy_feed_summary),
                onClick = { FoldDebugReport.copyFeedDiagnostics(context) },
            )
        }
        OrigamiAnchor("colours_provider", icon = Icons.Outlined.Palette) { OrigamiDevColoursRow() }
        OrigamiAnchor("capabilities", icon = Icons.Outlined.Memory) { OrigamiDevCapabilitiesRow() }
        OrigamiAnchor("component_names", icon = Icons.Outlined.Code) {
            SwitchPreference(
                adapter = prefs2.showComponentNames.getAdapter(),
                label = stringResource(R.string.origami_dev_component_names),
                description = stringResource(R.string.origami_dev_component_names_summary),
            )
        }
    }
    var backups by remember { mutableStateOf(SafetyBackups.list(context).size) }
    LifecycleResumeEffect(Unit) {
        backups = SafetyBackups.list(context).size
        onPauseOrDispose { }
    }
    PreferenceGroup(heading = stringResource(R.string.origami_dev_section_setup)) {
        // Run setup again is in About, importing a layout in Backup & import (one place each, Option C)
        // Origami settings B+: every setting back as it was before the update (its first start's backup)
        val restoreScope = rememberCoroutineScope()
        OrigamiAnchor("restore_bplus", icon = Icons.Outlined.History, tone = OrigamiRowDecor.Tone.DANGER, splittable = false) {
            ClickablePreference(
                label = stringResource(R.string.bplus_restore_label),
                subtitle = stringResource(R.string.bplus_restore_summary),
                confirmationText = stringResource(R.string.bplus_restore_confirm),
            ) {
                restoreScope.launch {
                    val line = prefs2.restoreSettingsFromBeforeBPlus()
                    android.widget.Toast.makeText(context, line, android.widget.Toast.LENGTH_LONG).show()
                    app.lawnchair.preferences.ScreenScope.scheduleReapply()
                }
            }
        }
        OrigamiRouteRow(
            label = R.string.origami_dev_safety_backups,
            destination = app.lawnchair.ui.preferences.navigation.OrigamiPage(OrigamiPageId.BACKUP.id, "undo_import"),
            anchor = "safety_backups",
            subtitle = stringResource(R.string.origami_dev_safety_backups_summary),
            endWidget = { Text(backups.toString(), style = MaterialTheme.typography.bodyLarge) },
            icon = Icons.Outlined.History,
        )
        OrigamiAnchor("reset_tips", icon = Icons.Outlined.Lightbulb, tone = OrigamiRowDecor.Tone.ACTION) {
            ClickablePreference(
                label = stringResource(R.string.origami_dev_reset_tips),
                subtitle = stringResource(R.string.origami_dev_reset_tips_summary),
            ) {
                OrigamiDevTools.resetTips(context)
                Toast.makeText(context, R.string.origami_dev_reset_tips_done, Toast.LENGTH_SHORT).show()
            }
        }
    }
    // Trust any feed app: debug builds only (release builds never trust an unpinned feed app)
    if (BuildConfig.DEBUG) {
        PreferenceGroup(
            heading = stringResource(R.string.origami_dev_section_debug_builds),
            description = stringResource(R.string.origami_dev_footer),
        ) {
            OrigamiAnchor("trust_feed", icon = Icons.Outlined.Security) {
                SwitchPreference(
                    adapter = prefs.ignoreFeedWhitelist.getAdapter(),
                    label = stringResource(R.string.origami_dev_trust_feed),
                    description = stringResource(R.string.origami_dev_trust_feed_summary),
                )
            }
        }
    }
}

/** Feed and overlay: the feed app, whether its overlay is bound, its key, the last swipe. */
@Composable
private fun OrigamiDevFeedStatusRow() {
    val context = LocalContext.current
    var summary by remember { mutableStateOf(OrigamiDevTools.feedSummary(context)) }
    LifecycleResumeEffect(Unit) {
        summary = OrigamiDevTools.feedSummary(context)
        onPauseOrDispose { }
    }
    ClickablePreference(
        label = stringResource(R.string.origami_dev_feed_status),
        subtitle = summary,
        onClick = { summary = OrigamiDevTools.feedSummary(context) },
    )
}

/** Colours provider: the bundle other apps get from "Use launcher's colours", with Copy. */
@Composable
private fun OrigamiDevColoursRow() {
    val context = LocalContext.current
    val sheet = bottomSheetHandler
    val title = stringResource(R.string.origami_dev_colours)
    ClickablePreference(
        label = title,
        subtitle = stringResource(R.string.origami_dev_colours_summary),
    ) {
        val dump = OrigamiDevTools.colorsDump(context)
        if (dump == null) {
            Toast.makeText(context, R.string.origami_dev_colours_failed, Toast.LENGTH_SHORT).show()
            return@ClickablePreference
        }
        android.util.Log.i("FoldTheme", "colours provider bundle:\n$dump")
        sheet.show {
            OrigamiDevTextSheet(title, dump) {
                OrigamiDevTools.copy(context, title, dump)
                Toast.makeText(context, R.string.origami_dev_colours_copied, Toast.LENGTH_SHORT).show()
            }
        }
    }
}

/** Device capabilities: window blurs, app suggestions, recents provider, live wallpaper capture. */
@Composable
private fun OrigamiDevCapabilitiesRow() {
    val context = LocalContext.current
    val sheet = bottomSheetHandler
    val title = stringResource(R.string.origami_dev_capabilities)
    ClickablePreference(
        label = title,
        subtitle = stringResource(R.string.origami_dev_capabilities_summary),
    ) {
        val yes = context.getString(R.string.origami_dev_cap_yes)
        val no = context.getString(R.string.origami_dev_cap_no)
        val text = OrigamiDevTools.capabilities(context).joinToString("\n") { (label, on) ->
            "${context.getString(label)}: ${if (on) yes else no}"
        }
        sheet.show {
            OrigamiDevTextSheet(title, text) { OrigamiDevTools.copy(context, title, text) }
        }
    }
}

@Composable
private fun OrigamiDevTextSheet(title: String, text: String, onCopy: () -> Unit) {
    val sheet = bottomSheetHandler
    ModalBottomSheetContent(
        title = { Text(title) },
        buttons = {
            OutlinedButton(onClick = onCopy, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.action_copy))
            }
            OutlinedButton(
                onClick = { sheet.hide() },
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.padding(start = 8.dp),
            ) {
                Text(stringResource(android.R.string.ok))
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 420.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Text(text = text, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
    }
}

/**
 * Developer options › Experimental: Use GestureNavContract API (upstream's Experimental features;
 * then System › Advanced, then Look › Motion until 2 Jan 2027). Its stored value (pref_enableGnc)
 * is kept wherever the row is, and still applies while Developer options is hidden.
 */
@Composable
internal fun OrigamiGestureNavContractRow() {
    val gnc = preferenceManager().enableGnc.getAdapter()
    OrigamiAnchor("gnc", icon = Icons.Outlined.Science) {
        Column {
            SwitchPreference(
                adapter = gnc,
                label = stringResource(id = R.string.gesturenavcontract_label),
                description = stringResource(id = R.string.gesturenavcontract_description),
                enabled = Utilities.ATLEAST_Q,
            )
            ExpandAndShrink(visible = gnc.state.value && !isGestureNavContractCompatible) {
                WarningPreference(stringResource(R.string.gesturenavcontract_warning_incompatibility))
            }
        }
    }
    // "Taskbar on the phone" was on System › Advanced: removed (stage 1, Alex 31 Dec), it fights
    // Origami Dock. Kept off by TaskbarOffMigration (value backed up first; Developer options › Restore settings).
}
