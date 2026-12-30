package app.lawnchair.ui.preferences.data.liveinfo

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import app.lawnchair.ui.preferences.data.liveinfo.model.LiveInformation
import kotlinx.coroutines.flow.first

/**
 * Origami: live information is off for good (no lawnchair.app request, no announcements). This
 * clears what an older build stored: the switch (it had a debug-menu row, now removed) and any
 * cached announcements and remote defaults.
 */
@Composable
fun SyncLiveInformation(
    liveInformationManager: LiveInformationManager = liveInformationManager(),
) {
    LaunchedEffect(Unit) {
        runCatching {
            if (liveInformationManager.enabled.get().first()) liveInformationManager.enabled.set(false)
            if (liveInformationManager.liveInformation.get().first() != LiveInformation()) {
                liveInformationManager.liveInformation.set(LiveInformation())
            }
        }
    }
}
