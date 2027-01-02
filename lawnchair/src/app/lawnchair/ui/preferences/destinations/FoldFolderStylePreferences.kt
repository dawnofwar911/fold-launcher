package app.lawnchair.ui.preferences.destinations

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lawnchair.folderstyle.FoldFolderStyle
import app.lawnchair.folderstyle.FoldFolderStyle.Effect
import app.lawnchair.icons.shape.IconShape
import app.lawnchair.preferences.LocalSettingsScreen
import app.lawnchair.preferences.PreferenceAdapter
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.preferences.customPreferenceAdapter
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences2.firstCached
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.ui.ModalBottomSheetContent
import app.lawnchair.ui.preferences.LocalNavController
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.components.controls.ListPreference
import app.lawnchair.ui.preferences.components.controls.ListPreferenceEntry
import app.lawnchair.ui.preferences.components.controls.OrigamiTile
import app.lawnchair.ui.preferences.components.controls.OrigamiTilePicker
import app.lawnchair.ui.preferences.components.controls.SliderPreference
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.layout.ExpandAndShrink
import app.lawnchair.ui.preferences.components.layout.PreferenceTemplate
import app.lawnchair.ui.preferences.navigation.GeneralIconShape
import app.lawnchair.ui.util.bottomSheetHandler
import com.android.launcher3.R

/*
 * Origami: Settings > Folders, Folder style. The pieces FolderPreferences puts together:
 * the preset, then the closed folder and open folder options. Values live in FoldFolderStyle.
 */

/**
 * Settings B+ (P20): the screen a Folder style row reads and writes inside a split row's
 * two-value dialog ("Cover screen" / "Inner screen"), or null for the screen you're holding.
 * Folder style keeps both screens' values in its own file, so the row's reads and writes run
 * as if that screen's profile were being built ([onScreen]); nothing the launcher reads changes.
 */
@Composable
@ReadOnlyComposable
internal fun folderScreen(): ScreenScope.Screen? {
    val screen = LocalSettingsScreen.current ?: return null
    if (!ScreenScope.isSeparate()) return null
    return if (screen == ScreenScope.effective()) null else screen
}

/** [block] reading and writing [screen]'s Folder style values (null: the screen in use). */
internal inline fun <T> onScreen(screen: ScreenScope.Screen?, block: () -> T): T =
    if (screen == null) block() else ScreenScope.building(screen, block)

/**
 * Per-screen trim: the style is one value for both screens, but its grid, panel width, title and
 * icon size and spacing stay per screen. With separate screens a preset sets those on both
 * screens (each can change its own after), the other screen's first.
 */
internal fun applyPresetBothScreens(context: android.content.Context, preset: String): FoldFolderStyle.Preset {
    otherScreenForPreset()?.let { other -> onScreen(other) { FoldFolderStyle.applyPreset(context, preset) } }
    return FoldFolderStyle.applyPreset(context, preset)
}

/** The other screen a preset also sets (separate screens, style shared), else null. */
internal fun otherScreenForPreset(): ScreenScope.Screen? {
    if (!ScreenScope.isSeparate() || ScreenScope.isPerScreen(FoldFolderStyle.KEY_PRESET)) return null
    return if (ScreenScope.effective() == ScreenScope.Screen.INNER) ScreenScope.Screen.COVER else ScreenScope.Screen.INNER
}

/** Recomposes when any Folder style value changes. */
@Composable
internal fun rememberFolderStyleVersion(): Int {
    val version by FoldFolderStyle.version.collectAsState()
    return version
}

@Composable
internal fun FolderStylePresetPreference(onPreset: (FoldFolderStyle.Preset) -> Unit) {
    val context = LocalContext.current
    rememberFolderStyleVersion()
    val folderOn = folderScreen()
    val entries = listOf(
        ListPreferenceEntry(FoldFolderStyle.PRESET_PIXEL, description = { stringResource(R.string.fold_folder_preset_pixel_desc) }) {
            stringResource(R.string.fold_folder_preset_pixel)
        },
        ListPreferenceEntry(FoldFolderStyle.PRESET_ONE_UI, description = { stringResource(R.string.fold_folder_preset_oneui_desc) }) {
            stringResource(R.string.fold_folder_preset_oneui)
        },
        ListPreferenceEntry(FoldFolderStyle.PRESET_LAWNCHAIR, description = { stringResource(R.string.fold_folder_preset_lawnchair_desc) }) {
            stringResource(R.string.fold_folder_preset_lawnchair)
        },
        ListPreferenceEntry(FoldFolderStyle.PRESET_CUSTOM, enabled = false) {
            stringResource(R.string.fold_folder_preset_custom)
        },
    )
    // Origami: the four styles as thumbnail tiles (the mockup's Folders › Style); Custom is lit
    // once an option was changed away from its style, and can't be picked itself
    val current = onScreen(folderOn) { FoldFolderStyle.preset() }
    OrigamiTilePicker(
        label = stringResource(R.string.origami_folder_style_label),
        tiles = entries.map { entry ->
            OrigamiTile(label = entry.label(), enabled = entry.enabled) { selected -> FolderStyleThumb(entry.value, selected) }
        },
        selected = entries.indexOfFirst { it.value == current },
        onSelect = { index ->
            val preset = entries[index].value
            if (preset != FoldFolderStyle.PRESET_CUSTOM) onPreset(if (folderOn == null) applyPresetBothScreens(context, preset) else onScreen(folderOn) { FoldFolderStyle.applyPreset(context, preset) })
        },
    )
    // Fold: set every option back to the style's preset (the one it was made from when Custom)
    val base = onScreen(folderOn) { FoldFolderStyle.basePreset() }
    val baseName = when (base) {
        FoldFolderStyle.PRESET_PIXEL -> stringResource(R.string.fold_folder_preset_pixel)
        FoldFolderStyle.PRESET_ONE_UI -> stringResource(R.string.fold_folder_preset_oneui)
        FoldFolderStyle.PRESET_LAWNCHAIR -> stringResource(R.string.fold_folder_preset_lawnchair)
        else -> null
    }
    // Origami: shown only once the style was changed away from its preset (Custom)
    if (baseName != null && onScreen(folderOn) { FoldFolderStyle.preset() } == FoldFolderStyle.PRESET_CUSTOM) {
        ClickablePreference(
            label = stringResource(R.string.fold_folder_reapply_preset),
            subtitle = stringResource(R.string.fold_folder_reapply_preset_desc, baseName),
            onClick = { onPreset(if (folderOn == null) applyPresetBothScreens(context, base) else onScreen(folderOn) { FoldFolderStyle.applyPreset(context, base) }) },
        )
    }
}

@Composable
internal fun FolderShapeChoice() {
    val context = LocalContext.current
    rememberFolderStyleVersion()
    val folderOn = folderScreen()
    val follow = onScreen(folderOn) { FoldFolderStyle.shapeFollowsIcon(context) }
    val current = if (follow) {
        "follow"
    } else {
        val shape = runCatching {
            app.lawnchair.preferences2.PreferenceManager2.getInstance(context).folderShape.firstCached()
        }.getOrNull()
        when (shape) {
            IconShape.Circle -> "circle"
            IconShape.Squircle -> "squircle"
            IconShape.RoundedSquare -> "rounded"
            else -> "other"
        }
    }
    // Origami: one Shape picker for the folder (Lawnchair's folder shape row is merged in here);
    // Custom… opens the shape picker and keeps folder_shape's custom shape
    val navController = LocalNavController.current
    val entries = listOf(
        ListPreferenceEntry("follow") { stringResource(R.string.fold_folder_shape_follow) },
        ListPreferenceEntry("circle") { stringResource(R.string.fold_folder_shape_circle) },
        ListPreferenceEntry("squircle") { stringResource(R.string.fold_folder_shape_squircle) },
        ListPreferenceEntry("rounded") { stringResource(R.string.fold_folder_shape_rounded) },
        ListPreferenceEntry("other") { stringResource(R.string.origami_folder_shape_custom) },
    )
    ListPreference(
        entries = entries,
        value = current,
        onValueChange = { choice ->
            when (choice) {
                "follow" -> onScreen(folderOn) { FoldFolderStyle.setBoolean(context, FoldFolderStyle.KEY_SHAPE_FOLLOWS_ICON, true, Effect.SHAPE) }
                "circle" -> onScreen(folderOn) { FoldFolderStyle.setFolderShape(context, IconShape.Circle) }
                "squircle" -> onScreen(folderOn) { FoldFolderStyle.setFolderShape(context, IconShape.Squircle) }
                "rounded" -> onScreen(folderOn) { FoldFolderStyle.setFolderShape(context, IconShape.RoundedSquare) }
                "other" -> navController.navigate(GeneralIconShape(ShapeRoute.FOLDER_SHAPE))
            }
        },
        label = stringResource(R.string.fold_folder_shape),
    )
}

/** Mini-icon layout, size, spacing, plate colour, blur and label of a closed folder. */
// ---- Origami: Home › Folders rows, one control each ----

/** Opens: next to the folder (anchored) or centred. */
@Composable
internal fun FolderOpenPositionRow() {
    val context = LocalContext.current
    rememberFolderStyleVersion()
    val folderOn = folderScreen()
    ListPreference(
        entries = listOf(
            ListPreferenceEntry(FoldFolderStyle.OPEN_ANCHORED) { stringResource(R.string.fold_folder_open_anchored) },
            ListPreferenceEntry(FoldFolderStyle.OPEN_CENTERED) { stringResource(R.string.fold_folder_open_centered) },
        ),
        value = if (onScreen(folderOn) { FoldFolderStyle.openCentered() }) FoldFolderStyle.OPEN_CENTERED else FoldFolderStyle.OPEN_ANCHORED,
        onValueChange = { onScreen(folderOn) { FoldFolderStyle.setString(context, FoldFolderStyle.KEY_OPEN_POSITION, it) } },
        label = stringResource(R.string.fold_folder_open_position),
        description = stringResource(R.string.fold_folder_open_description),
    )
}

/**
 * Plate colour: the closed folder's colour and its opacity in one sheet (Origami's plate colour
 * and Lawnchair's preview opacity merged; Lawnchair's separate folder colour row is gone).
 */
@Composable
internal fun FolderPlateColorRow() {
    val context = LocalContext.current
    rememberFolderStyleVersion()
    val folderOn = folderScreen()
    val opacity = preferenceManager2().folderPreviewBackgroundOpacity.getAdapter()
    FolderColorSheetRow(
        label = stringResource(R.string.fold_folder_plate_color),
        selected = onScreen(folderOn) { FoldFolderStyle.plateColor() },
        current = { onScreen(folderOn) { FoldFolderStyle.plateColor() } },
        followText = null,
        opacityLabel = stringResource(R.string.folder_preview_bg_opacity_label),
        opacity = opacity,
        onSelect = { onScreen(folderOn) { FoldFolderStyle.setInt(context, FoldFolderStyle.KEY_PLATE_COLOR, it) } },
    )
}

/** Panel colour: the open folder's colour and its opacity in one sheet. */
@Composable
internal fun FolderPanelColorRow() {
    val context = LocalContext.current
    rememberFolderStyleVersion()
    val folderOn = folderScreen()
    val opacity = preferenceManager2().folderBackgroundOpacity.getAdapter()
    FolderColorSheetRow(
        label = stringResource(R.string.fold_folder_panel_color),
        selected = onScreen(folderOn) { FoldFolderStyle.panelColor() },
        current = { onScreen(folderOn) { FoldFolderStyle.panelColor() } },
        // Fold: with One UI's style, "follow" keeps One UI's dark plate rather than the theme's
        followText = if (onScreen(folderOn) { FoldFolderStyle.isOneUiLook() }) stringResource(R.string.fold_folder_color_oneui_default) else null,
        opacityLabel = stringResource(R.string.folder_bg_opacity_label),
        opacity = opacity,
        onSelect = { onScreen(folderOn) { FoldFolderStyle.setInt(context, FoldFolderStyle.KEY_PANEL_COLOR, it) } },
    )
}

@Composable
private fun FolderColorSheetRow(
    label: String,
    selected: Int,
    current: () -> Int,
    followText: String?,
    opacityLabel: String,
    opacity: PreferenceAdapter<Float>,
    onSelect: (Int) -> Unit,
) {
    // B+ (P20): inside a split row's dialog (one half per screen) the swatches and opacity are
    // drawn in place; a sheet would open behind the dialog
    if (LocalSettingsScreen.current != null) {
        Column {
            rememberFolderStyleVersion()
            FolderColorSwatches(label = label, selected = current(), onSelect = onSelect, followText = followText)
            SliderPreference(label = opacityLabel, adapter = opacity, step = 0.05F, valueRange = 0F..1F, showAsPercentage = true)
        }
        return
    }
    val sheet = bottomSheetHandler
    val followLabel = followText ?: stringResource(R.string.fold_folder_color_follow)
    val percent = (opacity.state.value * 100).toInt()
    PreferenceTemplate(
        title = { Text(text = label) },
        description = {
            Text(text = (if (selected == 0) followLabel else "#%06X".format(selected and 0xFFFFFF)) + " · $percent%")
        },
        endWidget = {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                    .padding(3.dp)
                    .background(
                        if (selected == 0) MaterialTheme.colorScheme.surfaceVariant else Color(selected),
                        CircleShape,
                    ),
            )
        },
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
                    Column {
                        rememberFolderStyleVersion()
                        FolderColorSwatches(
                            label = label,
                            selected = current(),
                            onSelect = onSelect,
                            followText = followText,
                        )
                        SliderPreference(
                            label = opacityLabel,
                            adapter = opacity,
                            step = 0.05F,
                            valueRange = 0F..1F,
                            showAsPercentage = true,
                        )
                    }
                }
            }
        },
    )
}

@Composable
internal fun FolderPreviewGridRow() {
    val context = LocalContext.current
    rememberFolderStyleVersion()
    val folderOn = folderScreen()
    ListPreference(
        entries = listOf(
            ListPreferenceEntry(FoldFolderStyle.PREVIEW_PIXEL) { stringResource(R.string.fold_folder_preview_pixel) },
            ListPreferenceEntry(FoldFolderStyle.PREVIEW_GRID_2) { stringResource(R.string.fold_folder_preview_grid2) },
            ListPreferenceEntry(FoldFolderStyle.PREVIEW_GRID_3) { stringResource(R.string.fold_folder_preview_grid3) },
        ),
        value = onScreen(folderOn) { FoldFolderStyle.previewGrid() },
        onValueChange = { onScreen(folderOn) { FoldFolderStyle.setInt(context, FoldFolderStyle.KEY_PREVIEW_GRID, it, Effect.GRID) } },
        label = stringResource(R.string.fold_folder_preview_layout),
    )
}

@Composable
internal fun FolderShowLabelRow() {
    val context = LocalContext.current
    rememberFolderStyleVersion()
    val folderOn = folderScreen()
    SwitchPreference(
        checked = onScreen(folderOn) { FoldFolderStyle.showLabel() },
        onCheckedChange = { onScreen(folderOn) { FoldFolderStyle.setBoolean(context, FoldFolderStyle.KEY_SHOW_LABEL, it) } },
        label = stringResource(R.string.fold_folder_show_label),
    )
}

@Composable
internal fun FolderMiniIconSizeRow() {
    val context = LocalContext.current
    rememberFolderStyleVersion()
    val folderOn = folderScreen()
    SliderPreference(
        label = stringResource(R.string.fold_folder_mini_icon_size),
        adapter = floatAdapter(onScreen(folderOn) { FoldFolderStyle.miniIconScale() }) {
            onScreen(folderOn) { FoldFolderStyle.setFloat(context, FoldFolderStyle.KEY_MINI_ICON_SCALE, it) }
        },
        valueRange = 0.6f..1.3f,
        step = 0.05f,
        showAsPercentage = true,
    )
}

@Composable
internal fun FolderMiniIconSpacingRow() {
    val context = LocalContext.current
    rememberFolderStyleVersion()
    val folderOn = folderScreen()
    SliderPreference(
        label = stringResource(R.string.fold_folder_mini_icon_spacing),
        adapter = floatAdapter(onScreen(folderOn) { FoldFolderStyle.miniIconSpacing() }) {
            onScreen(folderOn) { FoldFolderStyle.setFloat(context, FoldFolderStyle.KEY_MINI_ICON_SPACING, it) }
        },
        valueRange = 0.4f..1.8f,
        step = 0.1f,
        showAsPercentage = true,
    )
}

@Composable
internal fun FolderPlateBlurRow() {
    val context = LocalContext.current
    rememberFolderStyleVersion()
    val folderOn = folderScreen()
    SwitchPreference(
        checked = onScreen(folderOn) { FoldFolderStyle.plateBlur() },
        onCheckedChange = { onScreen(folderOn) { FoldFolderStyle.setBoolean(context, FoldFolderStyle.KEY_PLATE_BLUR, it) } },
        label = stringResource(R.string.fold_folder_plate_blur),
        description = stringResource(R.string.fold_folder_blur_description),
    )
}

@Composable
internal fun FolderPanelRadiusRow() {
    val context = LocalContext.current
    rememberFolderStyleVersion()
    val folderOn = folderScreen()
    val radius = onScreen(folderOn) { FoldFolderStyle.panelRadiusDp() }
    Column {
        SwitchPreference(
            checked = radius < 0,
            onCheckedChange = { themeRadius ->
                onScreen(folderOn) { FoldFolderStyle.setInt(context, FoldFolderStyle.KEY_PANEL_RADIUS_DP, if (themeRadius) -1 else 28) }
            },
            label = stringResource(R.string.fold_folder_radius_theme),
        )
        ExpandAndShrink(visible = radius >= 0) {
            SliderPreference(
                label = stringResource(R.string.fold_folder_radius),
                adapter = intAdapter(radius.coerceAtLeast(0)) {
                    onScreen(folderOn) { FoldFolderStyle.setInt(context, FoldFolderStyle.KEY_PANEL_RADIUS_DP, it) }
                },
                valueRange = 0..48,
                step = 2,
                showUnit = "dp",
            )
        }
    }
}

@Composable
internal fun FolderPanelBlurRow() {
    val context = LocalContext.current
    rememberFolderStyleVersion()
    val folderOn = folderScreen()
    SwitchPreference(
        checked = onScreen(folderOn) { FoldFolderStyle.panelBlur() },
        onCheckedChange = { onScreen(folderOn) { FoldFolderStyle.setBoolean(context, FoldFolderStyle.KEY_PANEL_BLUR, it) } },
        label = stringResource(R.string.fold_folder_panel_blur),
        description = stringResource(R.string.fold_folder_blur_description),
    )
}

@Composable
internal fun FolderSolidPlateRow() {
    val context = LocalContext.current
    rememberFolderStyleVersion()
    val folderOn = folderScreen()
    SwitchPreference(
        checked = onScreen(folderOn) { FoldFolderStyle.solidPlate() },
        onCheckedChange = { onScreen(folderOn) { FoldFolderStyle.setBoolean(context, FoldFolderStyle.KEY_SOLID_PLATE, it) } },
        label = stringResource(R.string.fold_folder_solid_plate),
        description = stringResource(R.string.fold_folder_solid_plate_desc),
    )
}

/** Width: 'Automatic' switch, with the slider under it when off. */
@Composable
internal fun FolderPanelWidthRow() {
    val context = LocalContext.current
    rememberFolderStyleVersion()
    val folderOn = folderScreen()
    val panelWidth = onScreen(folderOn) { FoldFolderStyle.panelWidthFactor() }
    Column {
        SwitchPreference(
            checked = panelWidth <= 0f,
            onCheckedChange = { auto ->
                onScreen(folderOn) { FoldFolderStyle.setFloat(context, FoldFolderStyle.KEY_PANEL_WIDTH, if (auto) 0f else FoldFolderStyle.ONE_UI_PANEL_WIDTH, Effect.GRID) }
            },
            label = stringResource(R.string.fold_folder_panel_width_auto),
            description = stringResource(R.string.fold_folder_panel_width_auto_desc),
        )
        ExpandAndShrink(visible = panelWidth > 0f) {
            SliderPreference(
                label = stringResource(R.string.fold_folder_panel_width),
                adapter = floatAdapter(if (panelWidth > 0f) panelWidth else FoldFolderStyle.ONE_UI_PANEL_WIDTH) {
                    onScreen(folderOn) { FoldFolderStyle.setFloat(context, FoldFolderStyle.KEY_PANEL_WIDTH, it, Effect.GRID) }
                },
                valueRange = 0.6f..1f,
                step = 0.01f,
                showAsPercentage = true,
            )
        }
    }
}

@Composable
internal fun FolderFitContentsRow() {
    val context = LocalContext.current
    rememberFolderStyleVersion()
    val folderOn = folderScreen()
    SwitchPreference(
        checked = onScreen(folderOn) { FoldFolderStyle.fitFolderToContents() },
        onCheckedChange = { onScreen(folderOn) { FoldFolderStyle.setBoolean(context, FoldFolderStyle.KEY_FIT_CONTENTS, it, Effect.GRID) } },
        label = stringResource(R.string.fold_folder_fit_contents),
        description = stringResource(R.string.fold_folder_fit_contents_desc),
    )
}

@Composable
internal fun FolderTitlePositionRow() {
    val context = LocalContext.current
    rememberFolderStyleVersion()
    val folderOn = folderScreen()
    ListPreference(
        entries = listOf(
            ListPreferenceEntry(FoldFolderStyle.TITLE_TOP) { stringResource(R.string.fold_folder_title_top) },
            ListPreferenceEntry(FoldFolderStyle.TITLE_BOTTOM) { stringResource(R.string.fold_folder_title_bottom) },
        ),
        value = if (onScreen(folderOn) { FoldFolderStyle.titleOnTop() }) FoldFolderStyle.TITLE_TOP else FoldFolderStyle.TITLE_BOTTOM,
        onValueChange = { onScreen(folderOn) { FoldFolderStyle.setString(context, FoldFolderStyle.KEY_TITLE_POSITION, it) } },
        label = stringResource(R.string.fold_folder_title_position),
    )
}

@Composable
internal fun FolderTitleSizeRow() {
    val context = LocalContext.current
    rememberFolderStyleVersion()
    val folderOn = folderScreen()
    SliderPreference(
        label = stringResource(R.string.fold_folder_title_size),
        adapter = floatAdapter(onScreen(folderOn) { FoldFolderStyle.titleScale() }) {
            onScreen(folderOn) { FoldFolderStyle.setFloat(context, FoldFolderStyle.KEY_TITLE_SCALE, it) }
        },
        valueRange = 0.8f..2f,
        step = 0.05f,
        showAsPercentage = true,
    )
}

@Composable
internal fun FolderIconSizeRow() {
    val context = LocalContext.current
    rememberFolderStyleVersion()
    val folderOn = folderScreen()
    SliderPreference(
        label = stringResource(R.string.fold_folder_icon_size),
        adapter = floatAdapter(onScreen(folderOn) { FoldFolderStyle.folderIconScale() }) {
            onScreen(folderOn) { FoldFolderStyle.setFloat(context, FoldFolderStyle.KEY_ICON_SCALE, it, Effect.GRID) }
        },
        valueRange = 0.7f..1.2f,
        step = 0.05f,
        showAsPercentage = true,
    )
}

/** Spacing: 'Default' switch, with the horizontal and vertical sliders under it when off. */
@Composable
internal fun FolderIconSpacingRow() {
    val context = LocalContext.current
    rememberFolderStyleVersion()
    val folderOn = folderScreen()
    val spacingH = onScreen(folderOn) { FoldFolderStyle.iconSpacingHDp() }
    val spacingV = onScreen(folderOn) { FoldFolderStyle.iconSpacingVDp() }
    val defaultSpacing = spacingH < 0 && spacingV < 0
    Column {
        SwitchPreference(
            checked = defaultSpacing,
            onCheckedChange = { useDefault ->
                onScreen(folderOn) { FoldFolderStyle.setInt(context, FoldFolderStyle.KEY_ICON_SPACING_H, if (useDefault) -1 else 8, Effect.GRID) }
                onScreen(folderOn) { FoldFolderStyle.setInt(context, FoldFolderStyle.KEY_ICON_SPACING_V, if (useDefault) -1 else 20, Effect.GRID) }
            },
            label = stringResource(R.string.fold_folder_spacing_default),
        )
        ExpandAndShrink(visible = !defaultSpacing) {
            Column {
                SliderPreference(
                    label = stringResource(R.string.fold_folder_spacing_h),
                    adapter = intAdapter(spacingH.coerceAtLeast(0)) {
                        onScreen(folderOn) { FoldFolderStyle.setInt(context, FoldFolderStyle.KEY_ICON_SPACING_H, it, Effect.GRID) }
                    },
                    valueRange = 0..48,
                    step = 2,
                    showUnit = "dp",
                )
                SliderPreference(
                    label = stringResource(R.string.fold_folder_spacing_v),
                    adapter = intAdapter(spacingV.coerceAtLeast(0)) {
                        onScreen(folderOn) { FoldFolderStyle.setInt(context, FoldFolderStyle.KEY_ICON_SPACING_V, it, Effect.GRID) }
                    },
                    valueRange = 0..48,
                    step = 2,
                    showUnit = "dp",
                )
            }
        }
    }
}

@Composable
internal fun FolderAddButtonRow() {
    val context = LocalContext.current
    rememberFolderStyleVersion()
    val folderOn = folderScreen()
    SwitchPreference(
        checked = onScreen(folderOn) { FoldFolderStyle.addButton() },
        onCheckedChange = { onScreen(folderOn) { FoldFolderStyle.setBoolean(context, FoldFolderStyle.KEY_ADD_BUTTON, it) } },
        label = stringResource(R.string.fold_folder_add_button_pref),
        description = stringResource(R.string.fold_folder_add_button_desc),
    )
}

@Composable
internal fun FolderColorButtonRow() {
    val context = LocalContext.current
    rememberFolderStyleVersion()
    val folderOn = folderScreen()
    SwitchPreference(
        checked = onScreen(folderOn) { FoldFolderStyle.colorButton() },
        onCheckedChange = { onScreen(folderOn) { FoldFolderStyle.setBoolean(context, FoldFolderStyle.KEY_COLOR_BUTTON, it) } },
        label = stringResource(R.string.fold_folder_color_button_pref),
        description = stringResource(R.string.fold_folder_color_button_desc),
    )
}

@Composable
internal fun floatAdapter(value: Float, onChange: (Float) -> Unit): PreferenceAdapter<Float> =
    customPreferenceAdapter(value, onChange)

@Composable
internal fun intAdapter(value: Int, onChange: (Int) -> Unit): PreferenceAdapter<Int> =
    customPreferenceAdapter(value, onChange)

/** A row of colour dots: "follow the theme" first, then [FoldFolderStyle.PALETTE]. */
@Composable
private fun FolderColorSwatches(
    label: String,
    selected: Int,
    onSelect: (Int) -> Unit,
    followText: String? = null,
) {
    val followLabel = followText ?: stringResource(R.string.fold_folder_color_follow)
    val swatchLabel = stringResource(R.string.fold_folder_color_swatch)
    Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)) {
        Text(text = label, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Text(
            text = if (selected == 0) followLabel else "#%06X".format(selected and 0xFFFFFF),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier
                .padding(top = 8.dp)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            (listOf(0) + FoldFolderStyle.PALETTE.toList()).forEach { color ->
                val isSelected = color == selected
                val ring = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .border(if (isSelected) 3.dp else 1.dp, ring, CircleShape)
                        .padding(4.dp)
                        .background(
                            if (color == 0) MaterialTheme.colorScheme.surfaceVariant else Color(color),
                            CircleShape,
                        )
                        .clickable { onSelect(color) }
                        .semantics { contentDescription = if (color == 0) followLabel else swatchLabel },
                    contentAlignment = Alignment.Center,
                ) {
                    if (color == 0) {
                        Text(text = "A", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}


/**
 * A folder style's little picture for its tile: Pixel's round plate with four apps, One UI's
 * rounded square with nine, Lawnchair's squarer plate with four, Custom's warm plate.
 */
@Composable
private fun FolderStyleThumb(preset: String, selected: Boolean) {
    val plate = when (preset) {
        FoldFolderStyle.PRESET_PIXEL -> Color(0xFF58648C)
        FoldFolderStyle.PRESET_ONE_UI -> Color(0xFF4E463E)
        FoldFolderStyle.PRESET_LAWNCHAIR -> Color(0xFF46546E)
        else -> Color(0xFF605042)
    }.let { if (selected) it else it.copy(alpha = 0.9f) }
    val apps = listOf(Color(0xFFE8785A), Color(0xFF78B4E6), Color(0xFF8CC88C), Color(0xFFF0C86E))
    val n = if (preset == FoldFolderStyle.PRESET_ONE_UI) 3 else 2
    androidx.compose.foundation.Canvas(modifier = Modifier.size(48.dp)) {
        val side = size.minDimension
        if (preset == FoldFolderStyle.PRESET_PIXEL) {
            drawCircle(plate, radius = side / 2f)
        } else {
            val r = side * (if (preset == FoldFolderStyle.PRESET_LAWNCHAIR) 0.25f else 0.33f)
            drawRoundRect(plate, cornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r))
        }
        val inner = side * 0.7f
        val step = inner / n
        val start = (side - inner) / 2f
        for (i in 0 until n) {
            for (j in 0 until n) {
                drawCircle(
                    color = apps[(i * n + j) % apps.size],
                    radius = step * 0.36f,
                    center = androidx.compose.ui.geometry.Offset(start + step * (i + 0.5f), start + step * (j + 0.5f)),
                )
            }
        }
    }
}
