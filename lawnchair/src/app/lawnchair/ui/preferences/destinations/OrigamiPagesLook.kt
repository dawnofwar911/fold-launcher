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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.outlined.Animation
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.BlurOn
import androidx.compose.material.icons.outlined.Brightness6
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.CallToAction
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.CloseFullscreen
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.FontDownload
import androidx.compose.material.icons.outlined.Interests
import androidx.compose.material.icons.outlined.Opacity
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.RestorePage
import androidx.compose.material.icons.outlined.RocketLaunch
import androidx.compose.material.icons.outlined.RoundedCorner
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.SwipeDown
import androidx.compose.material.icons.outlined.SwipeDownAlt
import androidx.compose.material.icons.outlined.SwipeUp
import androidx.compose.material.icons.outlined.SwipeUpAlt
import androidx.compose.material.icons.outlined.Title
import androidx.compose.material.icons.outlined.Tonality
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.NewReleases
import androidx.compose.material.icons.outlined.Update
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.Vibration
import androidx.compose.material.icons.outlined.ViewCarousel
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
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
import app.lawnchair.ui.preferences.components.colorpreference.accentDynamicColors
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.components.controls.ListPreference
import app.lawnchair.ui.preferences.components.controls.ListPreferenceEntry
import app.lawnchair.ui.preferences.components.controls.OrigamiRadioRow
import app.lawnchair.ui.preferences.components.controls.OrigamiSwatchRow
import app.lawnchair.ui.preferences.components.controls.SliderPreference
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.controls.WarningPreference
import app.lawnchair.ui.preferences.components.layout.ExpandAndShrink
import app.lawnchair.ui.preferences.components.layout.OrigamiRowDecor
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.destinations.icons.ThemedIconsState
import app.lawnchair.ui.preferences.navigation.ColorSelection
import app.lawnchair.ui.preferences.navigation.CreateBackup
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
import com.patrykmichalik.opto.domain.Preference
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
        OrigamiAnchor("theme", segmented = true) { ThemePreference() }
        OrigamiAnchor("accent") { OrigamiAccentSwatches(prefs2.accentColor) }
        if (showColorStyle) OrigamiAnchor("color_style", icon = Icons.Outlined.Tonality) { ColorStylePreference(prefs2.colorStyle.getAdapter()) }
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
        OrigamiRouteRow(label = R.string.icon_pack, destination = GeneralIconPack, anchor = "icon_pack", subtitle = iconPackName, icon = Icons.Outlined.Category)
        OrigamiRouteRow(
            label = R.string.themed_icon_title,
            destination = GeneralThemedIcons,
            anchor = "themed_icons",
            subtitle = stringResource(themed.labelResourceId),
            icon = Icons.Outlined.Brightness6,
        )
        OrigamiRouteRow(
            label = R.string.icon_shape_label,
            destination = GeneralIconShape(ShapeRoute.APP_SHAPE),
            anchor = "icon_shape",
            subtitle = iconShapeName,
            endWidget = { IconShapePreview(iconShape = iconShape.state.value) },
            icon = Icons.Outlined.Interests,
        )
        // P19: the value ("Reshape on · shadow off")
        OrigamiNavRow(
            OrigamiPageId.LOOK_ICON_DETAILS,
            subtitle = stringResource(
                R.string.origami_icon_details_summary,
                stringResource(if (prefs.wrapAdaptiveIcons.getAdapter().state.value) R.string.origami_on_lower else R.string.origami_off_lower),
                stringResource(if (prefs.shadowBGIcons.getAdapter().state.value) R.string.origami_on_lower else R.string.origami_off_lower),
            ),
            icon = Icons.Outlined.Tune,
        )
    }
    PreferenceGroup(heading = stringResource(R.string.origami_section_surfaces)) {
        OrigamiRouteRow(
            label = R.string.glass_blur_label,
            destination = GlassBlur,
            anchor = "glass",
            // Settings review P19: the value, "On · Frosted"
            subtitle = if (prefs.glassBlurEnabled.getAdapter().state.value) {
                stringResource(R.string.origami_on) + " · " + (glassStyleEntries.firstOrNull { it.value == prefs.glassBlurStyle.getAdapter().state.value }?.label?.invoke() ?: "")
            } else {
                stringResource(R.string.origami_off)
            }.trimEnd(' ', '·'),
            icon = Icons.Outlined.BlurOn,
        )
        OrigamiNavRow(OrigamiPageId.LOOK_FONTS, subtitle = prefs.fontWorkspace.getAdapter().state.value.fullDisplayName, icon = Icons.Outlined.FontDownload)
    }
    val foldAnimations = prefs.foldAnimations.getAdapter()
    PreferenceGroup(heading = stringResource(R.string.fold_motion_heading)) {
        OrigamiAnchor("fold_animations", icon = Icons.Outlined.Animation) {
            SwitchPreference(
                adapter = foldAnimations,
                label = stringResource(id = R.string.fold_animations_label),
                description = stringResource(id = R.string.fold_animations_description),
            )
        }
        // Unfold animation: a row now (settings review P15), inner screen only, while fold
        // animations are on; its old page stays for links. Folder animation speed moved to Folders.
        if (foldAnimations.state.value) {
            OrigamiAnchor("unfold_animation", icon = Icons.Outlined.AutoStories, screenOnly = app.lawnchair.preferences.ScreenScope.Screen.INNER) {
                UnfoldAnimationPreference()
            }
        }
        OrigamiAnchor("closing_animation", icon = Icons.Outlined.CloseFullscreen) {
            OverlayHandlerPreference(
                adapter = prefs2.closingAppOverlay.getAdapter(),
                label = stringResource(id = R.string.app_closing_animation),
            )
        }
    }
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

/** Look › Unfold animation: one radio row per [UnfoldStyle], with what it does. */
@Composable
internal fun OrigamiLookUnfoldPage() {
    val adapter = preferenceManager().foldUnfoldAnimation.getAdapter()
    val current = UnfoldStyle.fromId(adapter.state.value)
    PreferenceGroup {
        UnfoldStyle.entries.forEach { style ->
            OrigamiAnchor("unfold_" + style.id) {
                OrigamiRadioRow(
                    label = stringResource(style.label),
                    description = stringResource(style.description),
                    selected = style == current,
                    onClick = { adapter.onChange(style.id) },
                )
            }
        }
    }
    Text(
        text = stringResource(R.string.origami_unfold_page_note),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 32.dp, vertical = 12.dp),
    )
}

/**
 * Look › Accent colour as swatches (the mockup's row): Origami's palette, the system's and the
 * wallpaper's colours, a few presets, and the current custom colour; the row itself opens the
 * full colour picker.
 */
@Composable
private fun OrigamiAccentSwatches(pref: Preference<ColorOption, String, Preferences.Key<String>>) {
    val context = LocalContext.current
    val navController = LocalNavController.current
    val adapter = pref.getAdapter()
    val current = adapter.state.value
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val presets = listOf(ColorOption.LawnchairBlue, ColorOption.CustomColor(0xFF47B84F), ColorOption.CustomColor(0xFFFFBB00))
    val options = remember(current) {
        val base = accentDynamicColors.map { it.value } + presets
        if (current in base || current == ColorOption.Default) base else base + current
    }
    val labels = options.map { it.colorPreferenceEntry.label() }
    OrigamiSwatchRow(
        label = stringResource(R.string.accent_color),
        summary = current.colorPreferenceEntry.label(),
        swatches = options.map { option ->
            val entry = option.colorPreferenceEntry
            Color(if (dark) entry.darkColor(context) else entry.lightColor(context))
        },
        selected = options.indexOf(current),
        onSelect = { adapter.onChange(options[it]) },
        swatchDescription = { labels[it] },
        onClick = { navController.navigate(ColorSelection(pref.key.name)) },
    )
}

@Composable
internal fun OrigamiLookIconDetailsPage() {
    val prefs = preferenceManager()
    val prefs2 = preferenceManager2()
    val wrap = prefs.wrapAdaptiveIcons.getAdapter()
    val reload = prefs2.alwaysReloadIcons.getAdapter()
    PreferenceGroup(heading = stringResource(R.string.icons)) {
        OrigamiAnchor("reshape_icons", icon = Icons.Outlined.Interests) {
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
        OrigamiAnchor("icon_shadow", icon = Icons.Outlined.Contrast) {
            SwitchPreference(adapter = prefs.shadowBGIcons.getAdapter(), label = stringResource(id = R.string.shadow_bg_icons_label))
        }
        OrigamiAnchor("reload_icons", icon = Icons.Outlined.Refresh) {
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
        OrigamiAnchor("font_general", icon = Icons.Outlined.FontDownload) { FontPreference(fontPref = prefs.fontWorkspace, label = stringResource(R.string.fontWorkspace)) }
        OrigamiAnchor("font_heading", icon = Icons.Outlined.Title) { FontPreference(fontPref = prefs.fontHeading, label = stringResource(R.string.fontHeading)) }
        OrigamiAnchor("font_heading_medium", icon = Icons.Outlined.Title) { FontPreference(fontPref = prefs.fontHeadingMedium, label = stringResource(R.string.fontHeadingMedium)) }
        OrigamiAnchor("font_body", icon = Icons.AutoMirrored.Outlined.Notes) { FontPreference(fontPref = prefs.fontBody, label = stringResource(R.string.fontBody)) }
        OrigamiAnchor("font_body_medium", icon = Icons.AutoMirrored.Outlined.Notes) { FontPreference(fontPref = prefs.fontBodyMedium, label = stringResource(R.string.fontBodyMedium)) }
    }
}

// ---- Gestures ----

@Composable
internal fun OrigamiGesturesPage() {
    val prefs = preferenceManager()
    val prefs2 = preferenceManager2()
    PreferenceGroup(heading = stringResource(R.string.origami_section_on_home)) {
        OrigamiAnchor("double_tap", icon = Icons.Outlined.TouchApp) {
            GestureHandlerPreference(adapter = prefs2.doubleTapGestureHandler.getAdapter(), label = stringResource(id = R.string.gesture_double_tap))
        }
        OrigamiAnchor("swipe_up", icon = Icons.Outlined.SwipeUp) {
            GestureHandlerPreference(adapter = prefs2.swipeUpGestureHandler.getAdapter(), label = stringResource(id = R.string.gesture_swipe_up))
        }
        OrigamiAnchor("swipe_down", icon = Icons.Outlined.SwipeDown) {
            GestureHandlerPreference(adapter = prefs2.swipeDownGestureHandler.getAdapter(), label = stringResource(id = R.string.gesture_swipe_down))
        }
        OrigamiAnchor("two_finger_up", icon = Icons.Outlined.SwipeUpAlt) {
            GestureHandlerPreference(
                adapter = prefs2.twoFingerSwipeUpGestureHandler.getAdapter(),
                label = stringResource(id = R.string.gesture_two_finger_swipe_up),
            )
        }
        OrigamiAnchor("two_finger_down", icon = Icons.Outlined.SwipeDownAlt) {
            GestureHandlerPreference(
                adapter = prefs2.twoFingerSwipeDownGestureHandler.getAdapter(),
                label = stringResource(id = R.string.gesture_two_finger_swipe_down),
            )
        }
    }
    PreferenceGroup(heading = stringResource(R.string.origami_section_buttons_sleep)) {
        OrigamiAnchor("home_button", icon = Icons.Outlined.RadioButtonUnchecked) {
            GestureHandlerPreference(adapter = prefs2.homePressGestureHandler.getAdapter(), label = stringResource(id = R.string.gesture_home_tap))
        }
        OrigamiAnchor("back_button", icon = Icons.AutoMirrored.Outlined.ArrowBack) {
            GestureHandlerPreference(adapter = prefs2.backPressGestureHandler.getAdapter(), label = stringResource(id = R.string.gesture_back_tap))
        }
        OrigamiAnchor("sleep", icon = Icons.Outlined.Bedtime) {
            ListPreference(adapter = prefs2.sleepMode.getAdapter(), entries = SleepMode.entries(), label = stringResource(id = R.string.origami_lock_method))
        }
    }
    PreferenceGroup(heading = stringResource(R.string.origami_section_feedback)) {
        OrigamiAnchor("vibration", icon = Icons.Outlined.Vibration) {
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
            OrigamiNavRow(OrigamiPageId.GESTURES_RECENTS, icon = Icons.Outlined.ViewCarousel)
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
        OrigamiAnchor("recents_opacity", icon = Icons.Outlined.Opacity) {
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
        OrigamiAnchor("recents_corner", icon = Icons.Outlined.RoundedCorner) {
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
    // Show taskbar moved to System › Advanced › Experimental (settings review P16)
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
        OrigamiRouteRow(label = R.string.create_backup, destination = CreateBackup, anchor = "create_backup", subtitle = stringResource(R.string.create_backup_description), icon = Icons.Outlined.Backup, tone = OrigamiRowDecor.Tone.ACTION)
        OrigamiAnchor("restore_backup", icon = Icons.Outlined.Restore, tone = OrigamiRowDecor.Tone.ACTION) {
            ClickablePreference(
                label = stringResource(R.string.restore_backup),
                subtitle = stringResource(R.string.restore_backup_description),
                onClick = restoreBackupOpener(),
            )
        }
        OrigamiAnchor("import_layout", icon = Icons.Outlined.UploadFile, tone = OrigamiRowDecor.Tone.ACTION) {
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
        OrigamiAnchor("restore_nova", icon = Icons.Outlined.RestorePage, tone = OrigamiRowDecor.Tone.ACTION) {
            ClickablePreference(
                label = stringResource(R.string.restore_nova_backup),
                subtitle = stringResource(R.string.restore_nova_backup_description),
                onClick = restoreNovaBackupOpener(),
            )
        }
    }
    // Origami: undo a restore or an import from the safety backup taken just before it
    // (anchored: Developer options › Safety backups opens it)
    OrigamiAnchor("safety_backups") { app.lawnchair.backup.ui.SafetyBackupsGroup() }
    val origamiUpdater = app.lawnchair.ui.preferences.about.OrigamiUpdater.isSupported
    if (origamiUpdater || BuildConfig.APPLICATION_ID.contains("nightly")) {
        PreferenceGroup(heading = stringResource(R.string.updater)) {
            OrigamiAnchor("auto_update", icon = Icons.Outlined.Update) {
                SwitchPreference(
                    adapter = prefs2.autoUpdaterNightly.getAdapter(),
                    label = stringResource(id = if (origamiUpdater) R.string.origami_auto_update_label else R.string.auto_updater_label),
                    description = stringResource(id = if (origamiUpdater) R.string.origami_auto_update_description else R.string.auto_updater_description),
                )
            }
            if (origamiUpdater) {
                // Stable (v* releases, the default) or Nightly (fold-nightly); its summary is the
                // channel's status. Choosing one checks it straight away.
                OrigamiAnchor("update_channel", icon = Icons.Outlined.NewReleases) {
                    app.lawnchair.ui.preferences.about.UpdateChannelPreference()
                }
            }
        }
    }
    PreferenceGroup(heading = stringResource(R.string.origami_section_origami)) {
        OrigamiAnchor("setup_again", icon = Icons.Outlined.RocketLaunch) {
            ClickablePreference(
                label = stringResource(R.string.origami_setup_again),
                subtitle = stringResource(R.string.origami_setup_again_summary),
            ) {
                OrigamiSetupGate.open(context)
            }
        }
    }
    PreferenceGroup {
        OrigamiNavRow(OrigamiPageId.SYSTEM_ADVANCED, subtitle = stringResource(R.string.origami_system_advanced_summary), icon = Icons.Outlined.Tune)
    }
}

@Composable
internal fun OrigamiSystemAdvancedPage() {
    val prefs = preferenceManager()
    val gnc = prefs.enableGnc.getAdapter()
    PreferenceGroup(heading = stringResource(R.string.origami_section_experimental)) {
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
        // Moved from Gestures › Recents screen (settings review P16)
        if (Utilities.ATLEAST_S_V2) {
            OrigamiAnchor("taskbar", icon = Icons.Outlined.CallToAction) {
                SwitchPreference(adapter = preferenceManager2().enableTaskbarOnPhone.getAdapter(), label = stringResource(id = R.string.origami_taskbar_on_phone))
            }
        }
    }
    // Developer options: its own page (main switch on it); also opened by tapping the version
    // 7 times in About Origami
    val developer = prefs.enableDebugMenu.getAdapter().state.value
    PreferenceGroup(heading = stringResource(R.string.origami_section_developer)) {
        OrigamiNavRow(
            OrigamiPageId.SYSTEM_DEVELOPER,
            subtitle = stringResource(if (developer) R.string.origami_dev_on else R.string.origami_dev_off),
            icon = Icons.Outlined.BugReport,
        )
    }
}
