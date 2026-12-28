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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import app.lawnchair.preferences.PreferenceAdapter
import app.lawnchair.preferences.customPreferenceAdapter
import app.lawnchair.preferences2.firstCached
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.components.controls.ListPreference
import app.lawnchair.ui.preferences.components.controls.ListPreferenceEntry
import app.lawnchair.ui.preferences.components.controls.SliderPreference
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.layout.ExpandAndShrink
import com.android.launcher3.R

/*
 * Fold Launcher: Settings > Folders, Folder style. The pieces FolderPreferences puts together:
 * the preset, then the closed folder and open folder options. Values live in FoldFolderStyle.
 */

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
    ListPreference(
        entries = entries,
        value = FoldFolderStyle.preset(),
        onValueChange = { preset ->
            if (preset != FoldFolderStyle.PRESET_CUSTOM) onPreset(FoldFolderStyle.applyPreset(context, preset))
        },
        label = stringResource(R.string.fold_folder_preset),
        description = stringResource(R.string.fold_folder_preset_description),
    )
    // Fold: set every option back to the style's preset (the one it was made from when Custom)
    val base = FoldFolderStyle.basePreset()
    val baseName = when (base) {
        FoldFolderStyle.PRESET_PIXEL -> stringResource(R.string.fold_folder_preset_pixel)
        FoldFolderStyle.PRESET_ONE_UI -> stringResource(R.string.fold_folder_preset_oneui)
        FoldFolderStyle.PRESET_LAWNCHAIR -> stringResource(R.string.fold_folder_preset_lawnchair)
        else -> null
    }
    if (baseName != null) {
        ClickablePreference(
            label = stringResource(R.string.fold_folder_reapply_preset),
            subtitle = stringResource(R.string.fold_folder_reapply_preset_desc, baseName),
            onClick = { onPreset(FoldFolderStyle.applyPreset(context, base)) },
        )
    }
}

@Composable
internal fun FolderShapeChoice() {
    val context = LocalContext.current
    rememberFolderStyleVersion()
    val follow = FoldFolderStyle.shapeFollowsIcon(context)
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
    val entries = listOf(
        ListPreferenceEntry("follow") { stringResource(R.string.fold_folder_shape_follow) },
        ListPreferenceEntry("circle") { stringResource(R.string.fold_folder_shape_circle) },
        ListPreferenceEntry("squircle") { stringResource(R.string.fold_folder_shape_squircle) },
        ListPreferenceEntry("rounded") { stringResource(R.string.fold_folder_shape_rounded) },
        ListPreferenceEntry("other", enabled = false) { stringResource(R.string.fold_folder_shape_other) },
    )
    ListPreference(
        entries = entries,
        value = current,
        onValueChange = { choice ->
            when (choice) {
                "follow" -> FoldFolderStyle.setBoolean(context, FoldFolderStyle.KEY_SHAPE_FOLLOWS_ICON, true, Effect.SHAPE)
                "circle" -> FoldFolderStyle.setFolderShape(context, IconShape.Circle)
                "squircle" -> FoldFolderStyle.setFolderShape(context, IconShape.Squircle)
                "rounded" -> FoldFolderStyle.setFolderShape(context, IconShape.RoundedSquare)
            }
        },
        label = stringResource(R.string.fold_folder_shape),
    )
}

/** Mini-icon layout, size, spacing, plate colour, blur and label of a closed folder. */
@Composable
internal fun ClosedFolderStylePreferences() {
    val context = LocalContext.current
    rememberFolderStyleVersion()
    FolderColorSwatches(
        label = stringResource(R.string.fold_folder_plate_color),
        selected = FoldFolderStyle.plateColor(),
        onSelect = { FoldFolderStyle.setInt(context, FoldFolderStyle.KEY_PLATE_COLOR, it) },
    )
    ListPreference(
        entries = listOf(
            ListPreferenceEntry(FoldFolderStyle.PREVIEW_PIXEL) { stringResource(R.string.fold_folder_preview_pixel) },
            ListPreferenceEntry(FoldFolderStyle.PREVIEW_GRID_2) { stringResource(R.string.fold_folder_preview_grid2) },
            ListPreferenceEntry(FoldFolderStyle.PREVIEW_GRID_3) { stringResource(R.string.fold_folder_preview_grid3) },
        ),
        value = FoldFolderStyle.previewGrid(),
        onValueChange = { FoldFolderStyle.setInt(context, FoldFolderStyle.KEY_PREVIEW_GRID, it, Effect.GRID) },
        label = stringResource(R.string.fold_folder_preview_layout),
    )
    SliderPreference(
        label = stringResource(R.string.fold_folder_mini_icon_size),
        adapter = floatAdapter(FoldFolderStyle.miniIconScale()) {
            FoldFolderStyle.setFloat(context, FoldFolderStyle.KEY_MINI_ICON_SCALE, it)
        },
        valueRange = 0.6f..1.3f,
        step = 0.05f,
        showAsPercentage = true,
    )
    SliderPreference(
        label = stringResource(R.string.fold_folder_mini_icon_spacing),
        adapter = floatAdapter(FoldFolderStyle.miniIconSpacing()) {
            FoldFolderStyle.setFloat(context, FoldFolderStyle.KEY_MINI_ICON_SPACING, it)
        },
        valueRange = 0.4f..1.8f,
        step = 0.1f,
        showAsPercentage = true,
    )
    SwitchPreference(
        checked = FoldFolderStyle.plateBlur(),
        onCheckedChange = { FoldFolderStyle.setBoolean(context, FoldFolderStyle.KEY_PLATE_BLUR, it) },
        label = stringResource(R.string.fold_folder_plate_blur),
        description = stringResource(R.string.fold_folder_blur_description),
    )
    SwitchPreference(
        checked = FoldFolderStyle.showLabel(),
        onCheckedChange = { FoldFolderStyle.setBoolean(context, FoldFolderStyle.KEY_SHOW_LABEL, it) },
        label = stringResource(R.string.fold_folder_show_label),
    )
}

/** Panel colour, corner radius, blur, title, icon size, header buttons and position of an open folder. */
@Composable
internal fun OpenFolderStylePreferences() {
    val context = LocalContext.current
    rememberFolderStyleVersion()
    FolderColorSwatches(
        label = stringResource(R.string.fold_folder_panel_color),
        selected = FoldFolderStyle.panelColor(),
        onSelect = { FoldFolderStyle.setInt(context, FoldFolderStyle.KEY_PANEL_COLOR, it) },
        // Fold: with One UI's style, "follow" keeps One UI's dark plate rather than the theme's
        followText = if (FoldFolderStyle.isOneUiLook()) stringResource(R.string.fold_folder_color_oneui_default) else null,
    )
    SwitchPreference(
        checked = FoldFolderStyle.solidPlate(),
        onCheckedChange = { FoldFolderStyle.setBoolean(context, FoldFolderStyle.KEY_SOLID_PLATE, it) },
        label = stringResource(R.string.fold_folder_solid_plate),
        description = stringResource(R.string.fold_folder_solid_plate_desc),
    )
    val radius = FoldFolderStyle.panelRadiusDp()
    SwitchPreference(
        checked = radius < 0,
        onCheckedChange = { themeRadius ->
            FoldFolderStyle.setInt(context, FoldFolderStyle.KEY_PANEL_RADIUS_DP, if (themeRadius) -1 else 28)
        },
        label = stringResource(R.string.fold_folder_radius_theme),
    )
    ExpandAndShrink(visible = radius >= 0) {
        SliderPreference(
            label = stringResource(R.string.fold_folder_radius),
            adapter = intAdapter(radius.coerceAtLeast(0)) {
                FoldFolderStyle.setInt(context, FoldFolderStyle.KEY_PANEL_RADIUS_DP, it)
            },
            valueRange = 0..48,
            step = 2,
            showUnit = "dp",
        )
    }
    SwitchPreference(
        checked = FoldFolderStyle.panelBlur(),
        onCheckedChange = { FoldFolderStyle.setBoolean(context, FoldFolderStyle.KEY_PANEL_BLUR, it) },
        label = stringResource(R.string.fold_folder_panel_blur),
        description = stringResource(R.string.fold_folder_blur_description),
    )
    ListPreference(
        entries = listOf(
            ListPreferenceEntry(FoldFolderStyle.TITLE_TOP) { stringResource(R.string.fold_folder_title_top) },
            ListPreferenceEntry(FoldFolderStyle.TITLE_BOTTOM) { stringResource(R.string.fold_folder_title_bottom) },
        ),
        value = if (FoldFolderStyle.titleOnTop()) FoldFolderStyle.TITLE_TOP else FoldFolderStyle.TITLE_BOTTOM,
        onValueChange = { FoldFolderStyle.setString(context, FoldFolderStyle.KEY_TITLE_POSITION, it) },
        label = stringResource(R.string.fold_folder_title_position),
    )
    SliderPreference(
        label = stringResource(R.string.fold_folder_title_size),
        adapter = floatAdapter(FoldFolderStyle.titleScale()) {
            FoldFolderStyle.setFloat(context, FoldFolderStyle.KEY_TITLE_SCALE, it)
        },
        valueRange = 0.8f..2f,
        step = 0.05f,
        showAsPercentage = true,
    )
    SliderPreference(
        label = stringResource(R.string.fold_folder_icon_size),
        adapter = floatAdapter(FoldFolderStyle.folderIconScale()) {
            FoldFolderStyle.setFloat(context, FoldFolderStyle.KEY_ICON_SCALE, it, Effect.GRID)
        },
        valueRange = 0.7f..1.2f,
        step = 0.05f,
        showAsPercentage = true,
    )
    // Fold: keep the set columns in every folder (One UI) or fit the grid to the apps (Pixel)
    SwitchPreference(
        checked = FoldFolderStyle.fitFolderToContents(),
        onCheckedChange = { FoldFolderStyle.setBoolean(context, FoldFolderStyle.KEY_FIT_CONTENTS, it, Effect.GRID) },
        label = stringResource(R.string.fold_folder_fit_contents),
        description = stringResource(R.string.fold_folder_fit_contents_desc),
    )
    // Fold: how wide the open folder goes and the gaps between its icons (One UI spreads them out)
    val panelWidth = FoldFolderStyle.panelWidthFactor()
    SwitchPreference(
        checked = panelWidth <= 0f,
        onCheckedChange = { auto ->
            FoldFolderStyle.setFloat(context, FoldFolderStyle.KEY_PANEL_WIDTH, if (auto) 0f else FoldFolderStyle.ONE_UI_PANEL_WIDTH, Effect.GRID)
        },
        label = stringResource(R.string.fold_folder_panel_width_auto),
        description = stringResource(R.string.fold_folder_panel_width_auto_desc),
    )
    ExpandAndShrink(visible = panelWidth > 0f) {
        SliderPreference(
            label = stringResource(R.string.fold_folder_panel_width),
            adapter = floatAdapter(if (panelWidth > 0f) panelWidth else FoldFolderStyle.ONE_UI_PANEL_WIDTH) {
                FoldFolderStyle.setFloat(context, FoldFolderStyle.KEY_PANEL_WIDTH, it, Effect.GRID)
            },
            valueRange = 0.6f..1f,
            step = 0.01f,
            showAsPercentage = true,
        )
    }
    val spacingH = FoldFolderStyle.iconSpacingHDp()
    val spacingV = FoldFolderStyle.iconSpacingVDp()
    val defaultSpacing = spacingH < 0 && spacingV < 0
    SwitchPreference(
        checked = defaultSpacing,
        onCheckedChange = { useDefault ->
            FoldFolderStyle.setInt(context, FoldFolderStyle.KEY_ICON_SPACING_H, if (useDefault) -1 else 8, Effect.GRID)
            FoldFolderStyle.setInt(context, FoldFolderStyle.KEY_ICON_SPACING_V, if (useDefault) -1 else 20, Effect.GRID)
        },
        label = stringResource(R.string.fold_folder_spacing_default),
    )
    ExpandAndShrink(visible = !defaultSpacing) {
        Column {
            SliderPreference(
                label = stringResource(R.string.fold_folder_spacing_h),
                adapter = intAdapter(spacingH.coerceAtLeast(0)) {
                    FoldFolderStyle.setInt(context, FoldFolderStyle.KEY_ICON_SPACING_H, it, Effect.GRID)
                },
                valueRange = 0..48,
                step = 2,
                showUnit = "dp",
            )
            SliderPreference(
                label = stringResource(R.string.fold_folder_spacing_v),
                adapter = intAdapter(spacingV.coerceAtLeast(0)) {
                    FoldFolderStyle.setInt(context, FoldFolderStyle.KEY_ICON_SPACING_V, it, Effect.GRID)
                },
                valueRange = 0..48,
                step = 2,
                showUnit = "dp",
            )
        }
    }
    SwitchPreference(
        checked = FoldFolderStyle.addButton(),
        onCheckedChange = { FoldFolderStyle.setBoolean(context, FoldFolderStyle.KEY_ADD_BUTTON, it) },
        label = stringResource(R.string.fold_folder_add_button_pref),
        description = stringResource(R.string.fold_folder_add_button_desc),
    )
    SwitchPreference(
        checked = FoldFolderStyle.colorButton(),
        onCheckedChange = { FoldFolderStyle.setBoolean(context, FoldFolderStyle.KEY_COLOR_BUTTON, it) },
        label = stringResource(R.string.fold_folder_color_button_pref),
        description = stringResource(R.string.fold_folder_color_button_desc),
    )
    ListPreference(
        entries = listOf(
            ListPreferenceEntry(FoldFolderStyle.OPEN_ANCHORED) { stringResource(R.string.fold_folder_open_anchored) },
            ListPreferenceEntry(FoldFolderStyle.OPEN_CENTERED) { stringResource(R.string.fold_folder_open_centered) },
        ),
        value = if (FoldFolderStyle.openCentered()) FoldFolderStyle.OPEN_CENTERED else FoldFolderStyle.OPEN_ANCHORED,
        onValueChange = { FoldFolderStyle.setString(context, FoldFolderStyle.KEY_OPEN_POSITION, it) },
        label = stringResource(R.string.fold_folder_open_position),
        description = stringResource(R.string.fold_folder_open_description),
    )
}

@Composable
private fun floatAdapter(value: Float, onChange: (Float) -> Unit): PreferenceAdapter<Float> =
    customPreferenceAdapter(value, onChange)

@Composable
private fun intAdapter(value: Int, onChange: (Int) -> Unit): PreferenceAdapter<Int> =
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
