package app.lawnchair.ui.preferences.destinations

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lawnchair.smartspace.glance.GlancePreview
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import com.android.launcher3.R

/** Fold Launcher: "Preview cards" shows a sample of every At a Glance source for two minutes. */
@Composable
fun GlancePreviewPreferences(
    modifier: Modifier = Modifier,
) {
    val active by GlancePreview.active.collectAsState(initial = false)
    PreferenceGroup(
        heading = stringResource(id = R.string.smartspace_preview_heading),
        modifier = modifier.padding(top = 8.dp),
    ) {
        SwitchPreference(
            checked = active,
            onCheckedChange = { on -> if (on) GlancePreview.start() else GlancePreview.stop() },
            label = stringResource(id = R.string.smartspace_preview_cards),
            description = stringResource(id = R.string.smartspace_preview_cards_description),
        )
    }
}
