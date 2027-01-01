package app.lawnchair.ui.preferences.destinations

import app.lawnchair.backup.preview.HomePreviewConfirmRow
import app.lawnchair.backup.preview.HomePreviewSources
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import app.lawnchair.diy.FineGrid
import app.lawnchair.diy.FoldLayoutBackup
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences.preferenceManager
import app.lawnchair.ui.preferences.components.controls.ListPreference
import app.lawnchair.ui.preferences.components.controls.ListPreferenceEntry
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.layout.ExpandAndShrink
import com.android.launcher3.R

/**
 * Origami: the DIY fine grid (Good Lock Home Up style). On: every cell is split into
 * N x N sub-cells so icons and widgets can be placed and sized freely; the layout is converted
 * both ways, keeping where everything is. See docs/DIY_GRID.md.
 */
@Composable
fun FineGridPreference(
    modifier: Modifier = Modifier,
) {
    val prefs = preferenceManager()
    val adapter = prefs.foldFineGrid.getAdapter()
    val lastAdapter = prefs.foldFineGridLast.getAdapter()
    val value = adapter.state.value
    val on = FineGrid.isPrecision(value)
    // Fold: turning it off rounds free placement to whole cells - say so first
    var confirmOff by remember { mutableStateOf(false) }
    if (confirmOff) {
        AlertDialog(
            onDismissRequest = { confirmOff = false },
            title = { Text(stringResource(id = R.string.fold_fine_grid_off_title)) },
            text = { Text(stringResource(id = R.string.fold_fine_grid_off_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmOff = false
                    adapter.onChange(FineGrid.OFF)
                }) { Text(stringResource(id = R.string.fold_fine_grid_off_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmOff = false }) { Text(stringResource(id = android.R.string.cancel)) }
            },
        )
    }

    SwitchPreference(
        checked = on,
        onCheckedChange = { checked ->
            val last = lastAdapter.state.value.let { if (FineGrid.isPrecision(it)) it else FineGrid.DEFAULT }
            if (checked) adapter.onChange(last) else confirmOff = true
        },
        label = stringResource(id = R.string.fold_fine_grid),
        description = stringResource(id = R.string.fold_fine_grid_description),
        modifier = modifier,
    )
    ExpandAndShrink(visible = on) {
        val entries = remember {
            FineGrid.PRECISIONS.map { n ->
                if (n == FineGrid.FREE) {
                    ListPreferenceEntry(
                        value = n,
                        description = { stringResource(id = R.string.fold_fine_grid_precision_free_description) },
                        label = { stringResource(id = R.string.fold_fine_grid_precision_free) },
                    )
                } else {
                    ListPreferenceEntry(
                        value = n,
                        description = { stringResource(id = R.string.fold_fine_grid_precision_entry_description, n, n) },
                        label = { stringResource(id = R.string.fold_fine_grid_precision_entry, n) },
                    )
                }
            }
        }
        ListPreference(
            entries = entries,
            value = if (on) value else lastAdapter.state.value,
            onValueChange = { n ->
                lastAdapter.onChange(n)
                adapter.onChange(n)
            },
            label = stringResource(id = R.string.fold_fine_grid_precision),
        )
    }
    // Fold: DIY Home - animate items that overlap an app when it opens (One UI 8 Home Up)
    val overlapAdapter = prefs.foldDiyOverlapAnimation.getAdapter()
    SwitchPreference(
        checked = overlapAdapter.state.value,
        onCheckedChange = { overlapAdapter.onChange(it) },
        label = stringResource(id = R.string.fold_diy_overlap_animation),
        description = stringResource(id = R.string.fold_diy_overlap_animation_description),
    )
    // Fold: the copy of the layout taken before DIY mode or a precision change (FoldLayoutBackup)
    val context = LocalContext.current
    // Origami: asks with the home it puts back (cover and inner screen)
    HomePreviewConfirmRow(
        label = stringResource(id = R.string.fold_diy_restore_layout),
        subtitle = stringResource(id = R.string.fold_diy_restore_layout_description),
        confirmationText = stringResource(id = R.string.fold_diy_restore_layout_confirm),
        load = { HomePreviewSources.diyCopy(context) },
        onConfirm = {
            FoldLayoutBackup.restoreAsync(context) { ok ->
                Toast.makeText(
                    context,
                    if (ok) R.string.fold_diy_restore_layout_done else R.string.fold_diy_restore_layout_none,
                    Toast.LENGTH_SHORT,
                ).show()
            }
        },
    )
}
