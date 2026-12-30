package app.lawnchair.ui.preferences.about

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.ui.preferences.components.controls.ListPreference
import app.lawnchair.ui.preferences.components.controls.ListPreferenceEntry
import com.android.launcher3.R

/**
 * Origami: Settings › System › Updates › Update channel (Stable or Nightly, see [UpdateChannel]).
 * Its summary is the chosen channel and, once checked, what the updater found on it ("Stable ·
 * You're ahead of the latest stable release", "Stable · No stable release yet"). Choosing a
 * channel checks it straight away (PreferenceManager2.updateChannel's onSet).
 */
@Composable
fun UpdateChannelPreference(modifier: Modifier = Modifier) {
    val prefs2 = preferenceManager2()
    val adapter = prefs2.updateChannel.getAdapter()
    val context = LocalContext.current
    val updateState by NightlyBuildsRepository.getInstance(context).updateState.collectAsStateWithLifecycle()
    val channel = adapter.state.value
    val channelLabel = stringResource(
        if (channel == UpdateChannel.NIGHTLY) R.string.origami_update_channel_nightly else R.string.origami_update_channel_stable,
    )
    val status = when (val state = updateState) {
        UpdateState.Checking -> stringResource(R.string.origami_check_updates) + "…"
        UpdateState.UpToDate -> stringResource(R.string.pro_updated)
        is UpdateState.Available -> {
            val stableVersion = OrigamiVersion.stableOfferVersion(state.channel, state.tag)
            if (state.channel != channel) {
                null
            } else if (stableVersion != null) {
                stringResource(R.string.origami_update_available_stable, stableVersion)
            } else {
                stringResource(R.string.origami_update_available, state.buildNumber)
            }
        }
        is UpdateState.AheadOfStable -> stringResource(R.string.origami_update_ahead_of_stable)
        UpdateState.NoStableRelease -> stringResource(R.string.origami_update_no_stable)
        UpdateState.Failed -> stringResource(R.string.update_check_failed)
        else -> null
    }
    ListPreference(
        adapter = adapter,
        entries = listOf(
            ListPreferenceEntry(
                UpdateChannel.STABLE,
                description = { stringResource(R.string.origami_update_channel_stable_desc) },
            ) { stringResource(R.string.origami_update_channel_stable) },
            ListPreferenceEntry(
                UpdateChannel.NIGHTLY,
                description = { stringResource(R.string.origami_update_channel_nightly_desc) },
            ) { stringResource(R.string.origami_update_channel_nightly) },
        ),
        label = stringResource(R.string.origami_update_channel_label),
        description = if (status != null) "$channelLabel · $status" else channelLabel,
        modifier = modifier,
    )
}
