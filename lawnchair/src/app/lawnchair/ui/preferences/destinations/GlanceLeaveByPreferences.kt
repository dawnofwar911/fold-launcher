package app.lawnchair.ui.preferences.destinations

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.ui.preferences.components.controls.ListPreference
import app.lawnchair.ui.preferences.components.controls.ListPreferenceEntry
import app.lawnchair.ui.preferences.components.controls.SliderPreference
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import com.android.launcher3.R

/**
 * Fold Launcher: settings for the "Leave by" Glance source: how much slack to add to the drive,
 * and the travel mode (driving only for now). Shown only while the source is on.
 */
@Composable
fun GlanceLeaveByPreferences(
    modifier: Modifier = Modifier,
) {
    val prefs = preferenceManager2()
    val leaveBy by prefs.smartspaceLeaveBy.getAdapter()
    if (!leaveBy) return

    PreferenceGroup(
        heading = stringResource(id = R.string.glance_leave_by_heading),
        modifier = modifier.padding(top = 8.dp),
    ) {
        SliderPreference(
            label = stringResource(id = R.string.glance_leave_by_buffer),
            adapter = prefs.smartspaceLeaveByBufferMinutes.getAdapter(),
            valueRange = 0..45,
            step = 5,
            showUnit = stringResource(id = R.string.glance_leave_by_minutes_unit),
        )
        val modes = remember {
            listOf(
                ListPreferenceEntry(MODE_DRIVING) { stringResource(id = R.string.glance_leave_by_mode_driving) },
            )
        }
        ListPreference(
            adapter = prefs.smartspaceLeaveByMode.getAdapter(),
            entries = modes,
            label = stringResource(id = R.string.glance_leave_by_mode),
        )
    }
}

private const val MODE_DRIVING = "driving"
