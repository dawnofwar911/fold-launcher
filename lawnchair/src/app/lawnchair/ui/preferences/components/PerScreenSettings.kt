package app.lawnchair.ui.preferences.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import com.android.launcher3.R

/**
 * Fold: "Cover | Inner" at the top of every Settings page while separate settings for the cover
 * and the inner screen are on. The page shows and changes the picked screen's settings; it
 * starts on the screen Settings was opened on.
 */
@Composable
fun PerScreenSelector(modifier: Modifier = Modifier) {
    val ui by ScreenScope.uiState.collectAsState()
    if (!ui.enabled) return
    Surface(color = MaterialTheme.colorScheme.surface, modifier = modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
        ) {
            Text(
                text = stringResource(R.string.fold_per_screen_editing),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            ) {
                SegmentOption(
                    label = stringResource(R.string.fold_per_screen_cover),
                    description = stringResource(R.string.fold_per_screen_cover_selected),
                    selected = ui.editing == ScreenScope.Screen.COVER,
                    onClick = { ScreenScope.setEditScreen(ScreenScope.Screen.COVER) },
                    modifier = Modifier.weight(1f),
                )
                SegmentOption(
                    label = stringResource(R.string.fold_per_screen_inner),
                    description = stringResource(R.string.fold_per_screen_inner_selected),
                    selected = ui.editing == ScreenScope.Screen.INNER,
                    onClick = { ScreenScope.setEditScreen(ScreenScope.Screen.INNER) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun SegmentOption(
    label: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .padding(3.dp)
            .clip(RoundedCornerShape(17.dp))
            .background(if (selected) colors.secondaryContainer else colors.surfaceContainerHighest)
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics {
                this.selected = selected
                if (selected) contentDescription = description
            }
            .fillMaxWidth()
            .height(34.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant,
        )
    }
}

/** Fold: the "Separate settings for cover and inner screen" switch (General). */
@Composable
fun PerScreenSwitchPreference(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val ui by ScreenScope.uiState.collectAsState()
    val busy = remember { mutableStateOf(false) }
    SwitchPreference(
        checked = ui.enabled,
        onCheckedChange = { on ->
            if (!busy.value) {
                busy.value = true
                ScreenScope.setEnabled(context, on) { busy.value = false }
            }
        },
        label = stringResource(R.string.fold_per_screen_label),
        description = stringResource(
            if (ui.enabled) R.string.fold_per_screen_description_on else R.string.fold_per_screen_description_off,
        ),
        enabled = !busy.value,
        modifier = modifier,
    )
}
