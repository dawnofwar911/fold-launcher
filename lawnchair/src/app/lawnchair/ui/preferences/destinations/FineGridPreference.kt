package app.lawnchair.ui.preferences.destinations

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.lawnchair.diy.FineGrid
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences.preferenceManager
import app.lawnchair.ui.preferences.components.controls.ListPreference
import app.lawnchair.ui.preferences.components.controls.ListPreferenceEntry
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.layout.ExpandAndShrink
import com.android.launcher3.R

/**
 * Fold Launcher: the DIY fine grid (Good Lock Home Up style). On: every cell is split into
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
    val on = value >= FineGrid.MIN

    SwitchPreference(
        checked = on,
        onCheckedChange = { checked ->
            val last = lastAdapter.state.value.let { if (it in FineGrid.MIN..FineGrid.MAX) it else FineGrid.DEFAULT }
            adapter.onChange(if (checked) last else FineGrid.OFF)
        },
        label = stringResource(id = R.string.fold_fine_grid),
        description = stringResource(id = R.string.fold_fine_grid_description),
        modifier = modifier,
    )
    ExpandAndShrink(visible = on) {
        val entries = remember {
            (FineGrid.MIN..FineGrid.MAX).map { n ->
                ListPreferenceEntry(
                    value = n,
                    description = { stringResource(id = R.string.fold_fine_grid_precision_entry_description, n, n) },
                    label = { stringResource(id = R.string.fold_fine_grid_precision_entry, n) },
                )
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
}
