package app.lawnchair.ui.preferences.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DevicesFold
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import com.android.launcher3.R
import com.android.launcher3.util.MSDLPlayerWrapper
import com.google.android.msdl.data.model.MSDLToken

/**
 * Fold: a small "Cover" / "Inner" chip in the top app bar's actions of a Settings page that holds
 * per-screen settings, shown only while separate settings for the cover and the inner screen are
 * on. The page shows and changes the picked screen's settings; it starts on the screen Settings
 * was opened on. Tapping the chip switches to the other screen.
 */
@Composable
fun PerScreenChip(modifier: Modifier = Modifier) {
    val ui by ScreenScope.uiState.collectAsState()
    if (!ui.enabled) return
    val context = LocalContext.current
    val msdl = remember(context) { MSDLPlayerWrapper.INSTANCE.get(context) }
    val cover = ui.editing == ScreenScope.Screen.COVER
    val description = stringResource(
        if (cover) R.string.fold_per_screen_cover_selected else R.string.fold_per_screen_inner_selected,
    )
    Surface(
        onClick = {
            msdl.playToken(MSDLToken.TAP_LOW_EMPHASIS)
            ScreenScope.setEditScreen(if (cover) ScreenScope.Screen.INNER else ScreenScope.Screen.COVER)
        },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = modifier
            .padding(horizontal = 4.dp)
            .height(32.dp)
            .semantics { contentDescription = description },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(start = 10.dp, end = 12.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.DevicesFold,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            AnimatedContent(
                targetState = cover,
                transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(150)) },
                label = "perScreenChipLabel",
            ) { isCover ->
                Text(
                    text = stringResource(if (isCover) R.string.fold_per_screen_cover else R.string.fold_per_screen_inner),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    modifier = Modifier.clearAndSetSemantics { },
                )
            }
        }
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
