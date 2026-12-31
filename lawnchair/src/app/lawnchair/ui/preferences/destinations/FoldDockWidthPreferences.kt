package app.lawnchair.ui.preferences.destinations

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.lawnchair.dock.DockSearchWidth
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.ui.preferences.components.controls.ListPreference
import app.lawnchair.ui.preferences.components.controls.ListPreferenceEntry
import app.lawnchair.ui.preferences.components.controls.SliderPreference
import app.lawnchair.ui.preferences.components.layout.ExpandAndShrink
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.R

/**
 * Origami: "Dock width": how much of the home grid's width the dock spans. 100% puts each
 * dock icon on a home screen column (like One UI) when the dock has as many icons as the grid has
 * columns.
 */
@Composable
fun DockWidthPreference(
    modifier: Modifier = Modifier,
    // Origami: Dock style (inner screen) sets the width: shown disabled with its reason
    enabled: Boolean = true,
    reason: String? = null,
) {
    SliderPreference(
        label = stringResource(id = R.string.fold_dock_width),
        adapter = preferenceManager2().dockWidthFactor.getAdapter(),
        step = 0.01f,
        valueRange = 0.6f..1f,
        modifier = modifier,
        showAsPercentage = true,
        enabled = enabled,
        // In the card under the label, like other rows' summaries (it was loose text below it)
        description = reason ?: stringResource(id = R.string.fold_dock_width_description),
    )
}

/**
 * Origami: "Search bar width" of the dock's search bar, on its own (Dock icons and Dock width
 * don't change it), per screen like the dock's other looks: Dock (as wide as the dock icons), Home
 * grid (the outer home icons' edges; on the inner screen across both pages) or Custom (40-100% of
 * the width inside the home screen padding; 100% is the full width). Not set, it keeps what each
 * screen always had: the home grid on the cover, the dock on the inner screen's two pages
 * ([DockSearchWidth.AUTO]). [inner]: Settings is editing the inner screen.
 */
@Composable
fun DockSearchWidthPreference(
    modifier: Modifier = Modifier,
    inner: Boolean = false,
) {
    val context = LocalContext.current
    val adapter = preferenceManager2().dockSearchWidthFactor.getAdapter()
    var stored by adapter
    val mode = DockSearchWidth.mode(stored, twoPanels = inner)
    val entries = remember {
        listOf(
            ListPreferenceEntry(value = DockSearchWidth.Mode.DOCK, label = { stringResource(id = R.string.fold_dock_search_width_dock) }),
            ListPreferenceEntry(value = DockSearchWidth.Mode.GRID, label = { stringResource(id = R.string.fold_dock_search_width_grid) }),
            ListPreferenceEntry(value = DockSearchWidth.Mode.CUSTOM, label = { stringResource(id = R.string.fold_dock_search_width_custom) }),
        )
    }
    Column(modifier = modifier) {
        ListPreference(
            entries = entries,
            value = mode,
            onValueChange = { picked ->
                // Picking what's already shown keeps it (an unset value stays unset: no new difference)
                if (picked == mode) return@ListPreference
                stored = DockSearchWidth.storedFor(
                    picked,
                    stored,
                    // Start the slider where the bar already is
                    startCustom = runCatching {
                        InvariantDeviceProfile.INSTANCE.get(context)
                            .getDeviceProfile(context).foldQsbMatchGridFactor
                    }.getOrDefault(0.9f),
                )
            },
            label = stringResource(id = R.string.fold_dock_search_width),
            description = stringResource(
                id = when (mode) {
                    DockSearchWidth.Mode.DOCK -> R.string.fold_dock_search_width_dock_description
                    DockSearchWidth.Mode.GRID -> if (inner) R.string.fold_dock_search_width_grid_description_inner else R.string.fold_dock_search_width_match_description
                    DockSearchWidth.Mode.CUSTOM -> if (inner) R.string.fold_dock_search_width_custom_description_inner else R.string.fold_dock_search_width_custom_description
                },
            ),
        )
        ExpandAndShrink(visible = mode == DockSearchWidth.Mode.CUSTOM) {
            SliderPreference(
                label = stringResource(id = R.string.fold_dock_search_width_custom_label),
                adapter = adapter,
                step = 0.01f,
                valueRange = DockSearchWidth.MIN_FACTOR..DockSearchWidth.MAX_FACTOR,
                showAsPercentage = true,
            )
        }
    }
}
