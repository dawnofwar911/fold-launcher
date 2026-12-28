package app.lawnchair.ui.preferences.destinations

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.ui.preferences.components.controls.SliderPreference
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.layout.ExpandAndShrink
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.R

/**
 * Fold Launcher: "Dock width": how much of the home grid's width the dock spans. 100% puts each
 * dock icon on a home screen column (like One UI) when the dock has as many icons as the grid has
 * columns.
 */
@Composable
fun DockWidthPreference(
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        SliderPreference(
            label = stringResource(id = R.string.fold_dock_width),
            adapter = preferenceManager2().dockWidthFactor.getAdapter(),
            step = 0.01f,
            valueRange = 0.6f..1f,
            showAsPercentage = true,
        )
        Text(
            text = stringResource(id = R.string.fold_dock_width_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        )
    }
}

/**
 * Fold Launcher: "Search bar width" of the dock's search bar, on its own: matching the home grid
 * (the outer icons' edges, the default) or 60-100% of the width inside the home screen padding.
 */
@Composable
fun DockSearchWidthPreference(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val adapter = preferenceManager2().dockSearchWidthFactor.getAdapter()
    var factor by adapter
    val matchGrid = factor < 0f
    Column(modifier = modifier) {
        SwitchPreference(
            checked = matchGrid,
            onCheckedChange = { match ->
                factor = if (match) {
                    -1f
                } else {
                    // Start the slider where the bar already is.
                    runCatching {
                        InvariantDeviceProfile.INSTANCE.get(context)
                            .getDeviceProfile(context).foldQsbMatchGridFactor
                    }.getOrDefault(0.9f)
                }
            },
            label = stringResource(id = R.string.fold_dock_search_width_match),
            description = stringResource(id = R.string.fold_dock_search_width_match_description),
        )
        ExpandAndShrink(visible = !matchGrid) {
            SliderPreference(
                label = stringResource(id = R.string.fold_dock_search_width),
                adapter = adapter,
                step = 0.01f,
                valueRange = 0.6f..1f,
                showAsPercentage = true,
            )
        }
    }
}
