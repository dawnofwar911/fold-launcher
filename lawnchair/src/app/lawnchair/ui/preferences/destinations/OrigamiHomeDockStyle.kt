package app.lawnchair.ui.preferences.destinations

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lawnchair.hotseat.HomeDockStyle
import app.lawnchair.preferences.PreferenceAdapter
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences.preferenceManager
import app.lawnchair.ui.preferences.components.controls.ListPreferenceEntry
import com.android.launcher3.R

/**
 * Origami: Dock › Icons › **Dock style** (inner screen only, one value; HomeDockStyle). A style
 * reuses Dock icons / rows / pages / width: what it needs from them is derived when the dock is laid
 * out and shown on those rows with the reason, never stored. Changing it moves no dock item in the
 * database (items keep their order; any that don't fit stay stored, hidden); the previous style and
 * Dock settings are kept for Undo until the page is left.
 */
@Composable
fun HomeDockStylePreference(modifier: Modifier = Modifier) {
    // `dock` (not `prefs`): the stored Dock values are only read and restored here, their rows
    // are below (generate_settings_keys.py maps a `prefs.x` to this row)
    val dock = preferenceManager()
    val styleAdapter = preferenceManager().foldHomeDockStyle.getAdapter()
    // Snapshot of what the change replaced, for Undo (style + the stored Dock values)
    var undo by rememberSaveable { mutableStateOf<String?>(null) }
    val current = HomeDockStyle.Style.of(styleAdapter.state.value)
    val entries = remember {
        listOf(
            ListPreferenceEntry(
                value = HomeDockStyle.Style.STANDARD,
                label = { stringResource(id = R.string.fold_home_dock_style_standard) },
                description = { stringResource(id = R.string.fold_home_dock_style_standard_description) },
            ),
            ListPreferenceEntry(
                value = HomeDockStyle.Style.EXTENDED,
                label = { stringResource(id = R.string.fold_home_dock_style_extended) },
                description = { stringResource(id = R.string.fold_home_dock_style_extended_description) },
            ),
            ListPreferenceEntry(
                value = HomeDockStyle.Style.TRAY,
                label = { stringResource(id = R.string.fold_home_dock_style_tray) },
                description = { stringResource(id = R.string.fold_home_dock_style_tray_description) },
            ),
            ListPreferenceEntry(
                value = HomeDockStyle.Style.SPLIT,
                label = { stringResource(id = R.string.fold_home_dock_style_split) },
                description = { stringResource(id = R.string.fold_home_dock_style_split_description) },
            ),
            ListPreferenceEntry(
                value = HomeDockStyle.Style.TWO_ROWS,
                label = { stringResource(id = R.string.fold_home_dock_style_two_rows) },
                description = { stringResource(id = R.string.fold_home_dock_style_two_rows_description) },
            ),
        )
    }
    Column(modifier = modifier) {
        // Origami: each choice with a picture of the dock in that style (OrigamiDockStylePicker)
        HomeDockStylePickerRow(
            entries = entries,
            current = current,
            onPick = { picked ->
                if (picked == current) return@HomeDockStylePickerRow
                // The stored Dock values are only read here (the style never writes them)
                undo = snapshot(current, dock.hotseatColumnsUnfolded.get(), dock.hotseatRows.get(), dock.dockPages.get())
                styleAdapter.onChange(picked.key)
            },
            label = stringResource(id = R.string.fold_home_dock_style),
            // The chosen style and what it decides ("Extended row · one row across the screen");
            // each choice's longer line is in the picker (REVIEW.md P4)
            description = stringResource(
                id = R.string.fold_home_dock_style_summary,
                stringResource(id = styleLabel(current)),
                stringResource(id = styleShort(current)),
            ),
        )
        val pending = undo
        if (pending != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(id = R.string.fold_home_dock_style_changed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = {
                    restore(pending, styleAdapter, dock)
                    undo = null
                }) {
                    Text(stringResource(id = R.string.fold_home_dock_style_undo))
                }
            }
        }
    }
}

private fun styleLabel(style: HomeDockStyle.Style): Int = when (style) {
    HomeDockStyle.Style.STANDARD -> R.string.fold_home_dock_style_standard
    HomeDockStyle.Style.EXTENDED -> R.string.fold_home_dock_style_extended
    HomeDockStyle.Style.TRAY -> R.string.fold_home_dock_style_tray
    HomeDockStyle.Style.SPLIT -> R.string.fold_home_dock_style_split
    HomeDockStyle.Style.TWO_ROWS -> R.string.fold_home_dock_style_two_rows
}

private fun styleShort(style: HomeDockStyle.Style): Int = when (style) {
    HomeDockStyle.Style.STANDARD -> R.string.fold_home_dock_style_standard_short
    HomeDockStyle.Style.EXTENDED -> R.string.fold_home_dock_style_extended_short
    HomeDockStyle.Style.TRAY -> R.string.fold_home_dock_style_tray_short
    HomeDockStyle.Style.SPLIT -> R.string.fold_home_dock_style_split_short
    HomeDockStyle.Style.TWO_ROWS -> R.string.fold_home_dock_style_two_rows_short
}

private fun snapshot(style: HomeDockStyle.Style, icons: Int, rows: Int, pages: Int) =
    "${style.key}|$icons|$rows|$pages"

private fun restore(
    snapshot: String,
    style: PreferenceAdapter<String>,
    dock: PreferenceManager,
) {
    val parts = snapshot.split('|')
    if (parts.size != 4) return
    // Stored Dock values first (only those that changed since), then the style
    parts[1].toIntOrNull()?.let { if (it != dock.hotseatColumnsUnfolded.get()) dock.hotseatColumnsUnfolded.set(it) }
    parts[2].toIntOrNull()?.let { if (it != dock.hotseatRows.get()) dock.hotseatRows.set(it) }
    parts[3].toIntOrNull()?.let { if (it != dock.dockPages.get()) dock.dockPages.set(it) }
    if (style.state.value != parts[0]) style.onChange(parts[0])
}

/** The inner screen's Dock style while Settings edits the inner screen of a foldable, else Standard. */
@Composable
internal fun editedDockStyle(inner: Boolean): HomeDockStyle.Style {
    if (!inner) return HomeDockStyle.Style.STANDARD
    val value = preferenceManager().foldHomeDockStyle.getAdapter().state.value
    return HomeDockStyle.Style.of(value)
}

/**
 * [adapter] as the dock shows it under [style]: at least the style's minimum (the stored value is
 * kept until the slider is moved), so the derived value is what the row reads.
 */
@Composable
internal fun styledDockAdapter(
    adapter: PreferenceAdapter<Int>,
    style: HomeDockStyle.Style,
    setting: HomeDockStyle.Setting,
): PreferenceAdapter<Int> {
    val min = HomeDockStyle.minimum(style, setting)
    val fixedRows = setting == HomeDockStyle.Setting.ROWS && HomeDockStyle.fixes(style, setting)
    val fixedPages = setting == HomeDockStyle.Setting.PAGES && HomeDockStyle.fixes(style, setting)
    val fixed = when {
        fixedRows -> HomeDockStyle.inner(style, 5, 1, 1).rows
        fixedPages -> HomeDockStyle.inner(style, 5, 1, 1).pages
        else -> -1
    }
    // Keyed on the style too, so a style change re-derives what the row shows
    return remember(adapter, style, setting) { StyledDockAdapter(adapter, min, fixed) }
}

private class StyledDockAdapter(
    private val parent: PreferenceAdapter<Int>,
    private val min: Int,
    private val fixed: Int,
) : PreferenceAdapter<Int> {
    override val state = derivedStateOf { if (fixed > 0) fixed else maxOf(parent.state.value, min) }

    override fun onChange(newValue: Int) {
        if (fixed <= 0) parent.onChange(newValue)
    }
}

/** The reason under a Dock row the inner screen's Dock style sets, or null. */
@Composable
internal fun dockStyleReason(style: HomeDockStyle.Style, setting: HomeDockStyle.Setting): String? = when {
    style == HomeDockStyle.Style.EXTENDED && setting == HomeDockStyle.Setting.ICONS ->
        stringResource(id = R.string.fold_home_dock_style_min_icons, HomeDockStyle.EXTENDED_MIN_ICONS)
    style == HomeDockStyle.Style.EXTENDED && setting == HomeDockStyle.Setting.ROWS ->
        stringResource(id = R.string.fold_home_dock_style_sets_rows_extended)
    style == HomeDockStyle.Style.EXTENDED && setting == HomeDockStyle.Setting.WIDTH ->
        stringResource(id = R.string.fold_home_dock_style_sets_width)
    style == HomeDockStyle.Style.TWO_ROWS && setting == HomeDockStyle.Setting.ROWS ->
        stringResource(id = R.string.fold_home_dock_style_sets_rows_two)
    style == HomeDockStyle.Style.TWO_ROWS && setting == HomeDockStyle.Setting.PAGES ->
        stringResource(id = R.string.fold_home_dock_style_min_pages, HomeDockStyle.TWO_ROWS_MIN_PAGES)
    else -> null
}
