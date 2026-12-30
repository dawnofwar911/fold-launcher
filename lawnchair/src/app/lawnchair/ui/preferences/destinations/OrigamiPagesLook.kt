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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lawnchair.LawnchairApp
import app.lawnchair.animation.FolderAnimationSpeed
import app.lawnchair.backup.layoutimport.LayoutImporter
import app.lawnchair.backup.layoutimport.ui.importLayoutOpener
import app.lawnchair.backup.ui.restoreBackupOpener
import app.lawnchair.backup.ui.restoreNovaBackupOpener
import app.lawnchair.foldmotion.UnfoldStyle
import app.lawnchair.gestures.handlers.SleepMode
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences.observeAsState
import app.lawnchair.preferences.preferenceManager
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.theme.color.ColorOption
import app.lawnchair.ui.preferences.LocalNavController
import app.lawnchair.ui.preferences.LocalPreferenceInteractor
import app.lawnchair.ui.preferences.components.FontPreference
import app.lawnchair.ui.preferences.components.GestureHandlerPreference
import app.lawnchair.ui.preferences.components.OverlayHandlerPreference
import app.lawnchair.ui.preferences.components.QuickActionsPreferences
import app.lawnchair.ui.preferences.components.RecentsQuickAction
import app.lawnchair.ui.preferences.components.ThemePreference
import app.lawnchair.ui.preferences.components.colorpreference.ColorPreference
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.components.controls.ListPreference
import app.lawnchair.ui.preferences.components.controls.ListPreferenceEntry
import app.lawnchair.ui.preferences.components.controls.SliderPreference
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.controls.TwoTargetSwitchPreference
import app.lawnchair.ui.preferences.components.controls.WarningPreference
import app.lawnchair.ui.preferences.components.layout.ExpandAndShrink
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.destinations.icons.ThemedIconsState
import app.lawnchair.ui.preferences.navigation.About
import app.lawnchair.ui.preferences.navigation.CreateBackup
import app.lawnchair.ui.preferences.navigation.DebugMenu
import app.lawnchair.ui.preferences.navigation.GeneralIconPack
import app.lawnchair.ui.preferences.navigation.GeneralIconShape
import app.lawnchair.ui.preferences.navigation.GeneralThemedIcons
import app.lawnchair.ui.preferences.navigation.GlassBlur
import app.lawnchair.util.isGestureNavContractCompatible
import app.lawnchair.util.isOnePlusStock
import com.android.launcher3.BuildConfig
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.google.android.msdl.data.model.FeedbackLevel
import kotlinx.coroutines.launch

// ---- Look ----

@Composable
internal fun OrigamiLookPage() {
    val context = LocalContext.current
    val prefs = preferenceManager()
    val prefs2 = preferenceManager2()
    val accent = prefs2.accentColor.getAdapter()
    // The Origami palette is a fixed set of tonal palettes, so it has no colour style
    val showColorStyle = (
        !(Utilities.ATLEAST_S && accent.state.value == ColorOption.SystemAccent) || !Utilities.ATLEAST_S
        ) && accent.state.value != ColorOption.Origami
    PreferenceGroup(heading = stringResource(R.string.colors)) {
        OrigamiAnchor("theme") { ThemePreference() }
        OrigamiAnchor("accent") { ColorPreference(preference = prefs2.accentColor) }
        if (showColorStyle) OrigamiAnchor("color_style") { ColorStylePreference(prefs2.colorStyle.getAdapter()) }
    }
    val iconPacks by LocalPreferenceInteractor.current.iconPacks.collectAsStateWithLifecycle()
    val iconPackName = iconPacks.find { it.packageName == prefs.iconPackPackage.get() }?.name
    val themed = ThemedIconsState.getForSettings(
        themedIcons = prefs.themedIcons.getAdapter().state.value,
        drawerThemedIcons = prefs.drawerThemedIcons.getAdapter().state.value,
    )
    val iconShape = prefs2.iconShape.getAdapter()
    val iconShapeName = iconShapeEntries(context).firstOrNull { it.value == iconShape.state.value }?.label?.invoke()
        ?: stringResource(id = R.string.custom)
    PreferenceGroup(heading = stringResource(R.string.icons)) {
        OrigamiRouteRow(label = R.string.icon_pack, destination = GeneralIconPack, anchor = "icon_pack", subtitle = iconPackName)
        OrigamiRouteRow(
            label = R.string.themed_icon_title,
            destination = GeneralThemedIcons,
            anchor = "themed_icons",
            subtitle = stringResource(themed.labelResourceId),
        )
        OrigamiRouteRow(
            label = R.string.icon_shape_label,
            destination = GeneralIconShape(ShapeRoute.APP_SHAPE),
            anchor = "icon_shape",
            subtitle = iconShapeName,
            endWidget = { IconShapePreview(iconShape = iconShape.state.value) },
        )
        OrigamiNavRow(OrigamiPageId.LOOK_ICON_DETAILS)
    }
    PreferenceGroup(heading = stringResource(R.string.origami_section_surfaces)) {
        OrigamiRouteRow(
            label = R.string.glass_blur_label,
            destination = GlassBlur,
            anchor = "glass",
            subtitle = stringResource(if (prefs.glassBlurEnabled.getAdapter().state.value) R.string.origami_on else R.string.origami_off),
        )
        OrigamiNavRow(OrigamiPageId.LOOK_FONTS, subtitle = prefs.fontWorkspace.getAdapter().state.value.fullDisplayName)
    }
    val foldAnimations = prefs.foldAnimations.getAdapter()
    PreferenceGroup(heading = stringResource(R.string.fold_motion_heading)) {
        OrigamiAnchor("fold_animations") {
            Column {
                SwitchPreference(
                    adapter = foldAnimations,
                    label = stringResource(id = R.string.fold_animations_label),
                    description = stringResource(id = R.string.fold_animations_description),
                )
                ExpandAndShrink(visible = foldAnimations.state.value) {
                    UnfoldAnimationPreference()
                }
            }
        }
        OrigamiAnchor("folder_animation_speed") {
            ListPreference(
                adapter = prefs2.folderAnimationSpeed.getAdapter(),
                entries = FolderAnimationSpeed.entries(),
                label = stringResource(R.string.folder_animation_speed_label),
            )
        }
        OrigamiAnchor("closing_animation") {
            OverlayHandlerPreference(
                adapter = prefs2.closingAppOverlay.getAdapter(),
                label = stringResource(id = R.string.app_closing_animation),
            )
        }
    }
    Text(
        text = stringResource(R.string.origami_look_both_screens),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 32.dp, vertical = 12.dp),
    )
}

/** Unfold animation: one entry per [UnfoldStyle] (Paper unfold, Off; more can be added there). */
@Composable
internal fun UnfoldAnimationPreference() {
    val adapter = preferenceManager().foldUnfoldAnimation.getAdapter()
    val entries = remember {
        UnfoldStyle.entries.map { style ->
            ListPreferenceEntry(
                value = style.id,
                description = { stringResource(id = style.description) },
                label = { stringResource(id = style.label) },
            )
        }
    }
    ListPreference(
        entries = entries,
        value = UnfoldStyle.fromId(adapter.state.value).id,
        onValueChange = { adapter.onChange(it) },
        label = stringResource(id = R.string.fold_unfold_animation_label),
    )
}

@Composable
internal fun OrigamiLookIconDetailsPage() {
    val prefs = preferenceManager()
    val prefs2 = preferenceManager2()
    val wrap = prefs.wrapAdaptiveIcons.getAdapter()
    val reload = prefs2.alwaysReloadIcons.getAdapter()
    PreferenceGroup(heading = stringResource(R.string.icons)) {
        OrigamiAnchor("reshape_icons") {
            Column {
                SwitchPreference(
                    adapter = wrap,
                    label = stringResource(id = R.string.reshape_unthemed_icons_title),
                    description = stringResource(id = R.string.reshape_unthemed_icons_description),
                )
                ExpandAndShrink(visible = wrap.state.value) {
                    SliderPreference(
                        label = stringResource(id = R.string.background_lightness_label),
                        adapter = prefs.coloredBackgroundLightness.getAdapter(),
                        valueRange = 0F..1F,
                        step = 0.1f,
                        showAsPercentage = true,
                    )
                }
            }
        }
        OrigamiAnchor("icon_shadow") {
            SwitchPreference(adapter = prefs.shadowBGIcons.getAdapter(), label = stringResource(id = R.string.shadow_bg_icons_label))
        }
        OrigamiAnchor("reload_icons") {
            Column {
                SwitchPreference(
                    adapter = reload,
                    label = stringResource(id = R.string.always_reload_icons_label),
                    description = stringResource(id = R.string.always_reload_icons_description),
                )
                ExpandAndShrink(visible = reload.state.value) {
                    WarningPreference(stringResource(R.string.always_reload_icons_warning))
                }
            }
        }
    }
}

@Composable
internal fun OrigamiLookFontsPage() {
    val prefs = preferenceManager()
    PreferenceGroup(heading = stringResource(R.string.font_label)) {
        OrigamiAnchor("font_general") { FontPreference(fontPref = prefs.fontWorkspace, label = stringResource(R.string.fontWorkspace)) }
        OrigamiAnchor("font_heading") { FontPreference(fontPref = prefs.fontHeading, label = stringResource(R.string.fontHeading)) }
        OrigamiAnchor("font_heading_medium") { FontPreference(fontPref = prefs.fontHeadingMedium, label = stringResource(R.string.fontHeadingMedium)) }
        OrigamiAnchor("font_body") { FontPreference(fontPref = prefs.fontBody, label = stringResource(R.string.fontBody)) }
        OrigamiAnchor("font_body_medium") { FontPreference(fontPref = prefs.fontBodyMedium, label = stringResource(R.string.fontBodyMedium)) }
    }
}

// ---- Gestures ----

@Composable
internal fun OrigamiGesturesPage() {
    val prefs = preferenceManager()
    val prefs2 = preferenceManager2()
    PreferenceGroup(heading = stringResource(R.string.origami_section_on_home)) {
        OrigamiAnchor("double_tap") {
            GestureHandlerPreference(adapter = prefs2.doubleTapGestureHandler.getAdapter(), label = stringResource(id = R.string.gesture_double_tap))
        }
        OrigamiAnchor("swipe_up") {
            GestureHandlerPreference(adapter = prefs2.swipeUpGestureHandler.getAdapter(), label = stringResource(id = R.string.gesture_swipe_up))
        }
        OrigamiAnchor("swipe_down") {
            GestureHandlerPreference(adapter = prefs2.swipeDownGestureHandler.getAdapter(), label = stringResource(id = R.string.gesture_swipe_down))
        }
        OrigamiAnchor("two_finger_up") {
            GestureHandlerPreference(
                adapter = prefs2.twoFingerSwipeUpGestureHandler.getAdapter(),
                label = stringResource(id = R.string.gesture_two_finger_swipe_up),
            )
        }
        OrigamiAnchor("two_finger_down") {
            GestureHandlerPreference(
                adapter = prefs2.twoFingerSwipeDownGestureHandler.getAdapter(),
                label = stringResource(id = R.string.gesture_two_finger_swipe_down),
            )
        }
    }
    PreferenceGroup(heading = stringResource(R.string.origami_section_buttons_sleep)) {
        OrigamiAnchor("home_button") {
            GestureHandlerPreference(adapter = prefs2.homePressGestureHandler.getAdapter(), label = stringResource(id = R.string.gesture_home_tap))
        }
        OrigamiAnchor("back_button") {
            GestureHandlerPreference(adapter = prefs2.backPressGestureHandler.getAdapter(), label = stringResource(id = R.string.gesture_back_tap))
        }
        OrigamiAnchor("sleep") {
            ListPreference(adapter = prefs2.sleepMode.getAdapter(), entries = SleepMode.entries(), label = stringResource(id = R.string.sleep_mode_label))
        }
    }
    PreferenceGroup(heading = stringResource(R.string.origami_section_feedback)) {
        OrigamiAnchor("vibration") {
            ListPreference(
                adapter = prefs.vibrationFeedbackLevel.getAdapter(),
                entries = listOf(
                    ListPreferenceEntry(FeedbackLevel.NO_FEEDBACK.ordinal) { stringResource(R.string.vibration_feedback_no_feedback_choice) },
                    ListPreferenceEntry(FeedbackLevel.MINIMAL.ordinal) { stringResource(R.string.vibration_feedback_minimal_choice) },
                    ListPreferenceEntry(FeedbackLevel.DEFAULT.ordinal) { stringResource(R.string.vibration_feedback_default_choice) },
                    ListPreferenceEntry(FeedbackLevel.EXPRESSIVE.ordinal) { stringResource(R.string.vibration_feedback_expressive_choice) },
                ),
                label = stringResource(R.string.vibration_feedback_level_label),
            )
        }
    }
    if (LawnchairApp.isRecentsEnabled || BuildConfig.DEBUG) {
        PreferenceGroup {
            OrigamiNavRow(OrigamiPageId.GESTURES_RECENTS)
        }
    }
}

@Composable
internal fun OrigamiGesturesRecentsPage() {
    val prefs = preferenceManager()
    val prefs2 = preferenceManager2()
    val context = LocalContext.current
    val lensAvailable = remember { context.packageManager.getLaunchIntentForPackage("com.google.ar.lens") != null }
    if (!LawnchairApp.isRecentsEnabled) QuickSwitchIgnoredWarning()
    val actions: List<RecentsQuickAction> = listOfNotNull(
        RecentsQuickAction(
            id = 0,
            adapter = prefs.recentsActionScreenshot.getAdapter(),
            label = stringResource(id = R.string.action_screenshot),
        ).takeIf { !isOnePlusStock },
        RecentsQuickAction(id = 1, adapter = prefs.recentsActionShare.getAdapter(), label = stringResource(id = R.string.action_share)),
        RecentsQuickAction(
            id = 2,
            adapter = prefs.recentsActionLens.getAdapter(),
            label = stringResource(id = R.string.action_lens),
        ).takeIf { lensAvailable },
        RecentsQuickAction(
            id = 3,
            adapter = prefs.recentsActionLocked.getAdapter(),
            label = stringResource(id = R.string.recents_lock_unlock),
            description = stringResource(id = R.string.recents_lock_unlock_description),
        ),
        RecentsQuickAction(id = 4, adapter = prefs.recentsActionClearAll.getAdapter(), label = stringResource(id = R.string.recents_clear_all)),
    )
    // Actions (each with its switch) and their order
    OrigamiAnchor("recents_actions") {
        QuickActionsPreferences(items = actions, adapter = prefs.recentActionOrder.getAdapter())
    }
    val translucent by prefs.recentsTranslucentBackground.observeAsState()
    val corner by prefs.overrideWindowCornerRadius.observeAsState()
    PreferenceGroup(heading = stringResource(R.string.origami_section_look)) {
        OrigamiAnchor("recents_opacity") {
            Column {
                SwitchPreference(
                    adapter = prefs.recentsTranslucentBackground.getAdapter(),
                    label = stringResource(id = R.string.custom_translucent_background_alpha_label),
                )
                ExpandAndShrink(visible = translucent) {
                    SliderPreference(
                        adapter = prefs.recentsTranslucentBackgroundAlpha.getAdapter(),
                        label = stringResource(id = R.string.translucent_background_alpha),
                        step = 0.05f,
                        valueRange = 0f..1f,
                        showAsPercentage = true,
                    )
                }
            }
        }
        OrigamiAnchor("recents_corner") {
            Column {
                SwitchPreference(
                    adapter = prefs.overrideWindowCornerRadius.getAdapter(),
                    label = stringResource(id = R.string.override_window_corner_radius_label),
                    description = stringResource(id = R.string.window_corner_radius_description).takeIf { corner },
                )
                ExpandAndShrink(visible = corner) {
                    SliderPreference(
                        label = stringResource(id = R.string.window_corner_radius_label),
                        adapter = prefs.windowCornerRadius.getAdapter(),
                        step = 0,
                        valueRange = 70..150,
                    )
                }
            }
        }
    }
    if (Utilities.ATLEAST_S_V2) {
        PreferenceGroup(heading = stringResource(id = R.string.taskbar_label)) {
            OrigamiAnchor("taskbar") {
                SwitchPreference(adapter = prefs2.enableTaskbarOnPhone.getAdapter(), label = stringResource(id = R.string.enable_taskbar_experimental))
            }
        }
    }
}

// ---- System ----

@Composable
internal fun OrigamiSystemPage() {
    val context = LocalContext.current
    val prefs2 = preferenceManager2()
    val scope = rememberCoroutineScope()
    var canUndo by remember { mutableStateOf(LayoutImporter.hasUndo(context)) }
    LifecycleResumeEffect(Unit) {
        canUndo = LayoutImporter.hasUndo(context)
        onPauseOrDispose { }
    }
    PreferenceGroup(heading = stringResource(R.string.origami_section_backup)) {
        OrigamiRouteRow(label = R.string.create_backup, destination = CreateBackup, anchor = "create_backup", subtitle = stringResource(R.string.create_backup_description))
        OrigamiAnchor("restore_backup") {
            ClickablePreference(
                label = stringResource(R.string.restore_backup),
                subtitle = stringResource(R.string.restore_backup_description),
                onClick = restoreBackupOpener(),
            )
        }
        OrigamiAnchor("import_layout") {
            Column {
                ClickablePreference(
                    label = stringResource(R.string.fold_import_layout),
                    subtitle = stringResource(R.string.fold_import_layout_description),
                    onClick = importLayoutOpener(),
                )
                if (canUndo) {
                    ClickablePreference(
                        label = stringResource(R.string.fold_undo_layout_import),
                        subtitle = stringResource(R.string.fold_undo_layout_import_description),
                        confirmationText = stringResource(R.string.fold_undo_layout_import_confirm),
                        onClick = {
                            scope.launch {
                                val ok = runCatching { LayoutImporter.undo(context) }.getOrDefault(false)
                                canUndo = LayoutImporter.hasUndo(context)
                                Toast.makeText(
                                    context,
                                    if (ok) R.string.fold_undo_layout_import_done else R.string.fold_undo_layout_import_error,
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                    )
                }
            }
        }
        OrigamiAnchor("restore_nova") {
            ClickablePreference(
                label = stringResource(R.string.restore_nova_backup),
                subtitle = stringResource(R.string.restore_nova_backup_description),
                onClick = restoreNovaBackupOpener(),
            )
        }
    }
    val origamiUpdater = app.lawnchair.ui.preferences.about.OrigamiUpdater.isSupported
    if (origamiUpdater || BuildConfig.APPLICATION_ID.contains("nightly")) {
        PreferenceGroup(heading = stringResource(R.string.updater)) {
            OrigamiAnchor("auto_update") {
                SwitchPreference(
                    adapter = prefs2.autoUpdaterNightly.getAdapter(),
                    label = stringResource(id = if (origamiUpdater) R.string.origami_auto_update_label else R.string.auto_updater_label),
                    description = stringResource(id = if (origamiUpdater) R.string.origami_auto_update_description else R.string.auto_updater_description),
                )
            }
        }
    }
    PreferenceGroup(heading = stringResource(R.string.origami_section_origami)) {
        OrigamiRouteRow(label = R.string.about_label, destination = About, anchor = "about", subtitle = stringResource(R.string.origami_about_summary))
        OrigamiAnchor("setup_again") {
            ClickablePreference(
                label = stringResource(R.string.origami_setup_again),
                subtitle = stringResource(R.string.origami_setup_again_summary),
            ) {
                OrigamiSetupGate.open(context)
            }
        }
    }
    PreferenceGroup {
        OrigamiNavRow(OrigamiPageId.SYSTEM_ADVANCED, subtitle = stringResource(R.string.origami_system_advanced_summary))
    }
}

@Composable
internal fun OrigamiSystemAdvancedPage() {
    val prefs = preferenceManager()
    val navController = LocalNavController.current
    val gnc = prefs.enableGnc.getAdapter()
    PreferenceGroup(heading = stringResource(R.string.origami_section_experimental)) {
        OrigamiAnchor("gnc") {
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
    }
    PreferenceGroup(heading = stringResource(R.string.origami_section_developer)) {
        OrigamiAnchor("debug_menu") {
            TwoTargetSwitchPreference(
                adapter = prefs.enableDebugMenu.getAdapter(),
                label = stringResource(R.string.origami_debug_menu),
                description = stringResource(R.string.origami_debug_menu_summary),
                onClick = { navController.navigate(DebugMenu) },
            )
        }
    }
}
