/*
 * Copyright (C) 2026 dawnofwar911
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.ui.preferences.destinations

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.lawnchair.handover.EnhancedAppLinks
import app.lawnchair.handover.OrigamiHandover
import app.lawnchair.handover.OrigamiHandover.AppState
import app.lawnchair.smartspace.glance.app.EnhancedGlanceAppClient
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.components.layout.PreferenceTemplate
import com.android.launcher3.R

private fun AppState?.finished() = this == AppState.DONE || this == AppState.NOTHING_TO_MOVE

private fun stateRes(state: AppState?): Int = when (state) {
    AppState.DONE -> R.string.origami_handover_state_done
    AppState.NOTHING_TO_MOVE -> R.string.origami_handover_state_nothing
    AppState.NOT_INSTALLED -> R.string.origami_handover_state_not_installed
    AppState.NOT_TRUSTED -> R.string.origami_handover_state_not_trusted
    AppState.NEEDS_ACCESS -> R.string.origami_handover_state_needs_access
    AppState.TOO_OLD -> R.string.origami_handover_state_too_old
    AppState.REFUSED -> R.string.origami_handover_state_refused
    AppState.FAILED -> R.string.origami_handover_state_failed
    null -> R.string.origami_handover_state_pending
}

/**
 * Origami: the switch-over from the removed built-in Glance and feed (gap list #8). Shown in the
 * Glance settings until both hand-overs are finished: where each one stands, the step that unblocks
 * it (install, allow, update, retry), and Enhanced Glance's own permission setup.
 */
@Composable
fun OrigamiHandoverGroup(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val status by OrigamiHandover.status.collectAsState()
    val client = remember { EnhancedGlanceAppClient.get(context) }
    // Re-checks after the permission dialog (access granted: the Glance hand-over runs).
    val permissionLauncher = rememberEnhancedGlancePermissionLauncher { OrigamiHandover.runAgain(context) }
    LaunchedEffect(Unit) { OrigamiHandover.start(context) }
    if (status.glance.finished() && status.feed.finished()) return

    PreferenceGroup(
        heading = stringResource(R.string.origami_handover_heading),
        description = stringResource(R.string.origami_handover_description),
        modifier = modifier.padding(top = 8.dp),
    ) {
        ClickablePreference(
            label = stringResource(R.string.origami_handover_glance),
            subtitle = stringResource(stateRes(status.glance)),
        ) {
            when (status.glance) {
                AppState.NOT_INSTALLED, AppState.TOO_OLD, AppState.REFUSED -> EnhancedAppLinks.download(context, EnhancedAppLinks.GLANCE_DOWNLOAD)
                AppState.NEEDS_ACCESS -> runCatching { permissionLauncher.launch(client.permissionIntent(context)) }
                else -> OrigamiHandover.runAgain(context)
            }
        }
        ClickablePreference(
            label = stringResource(R.string.origami_handover_feed),
            subtitle = stringResource(stateRes(status.feed)),
        ) {
            when (status.feed) {
                AppState.NOT_INSTALLED, AppState.TOO_OLD, AppState.REFUSED -> EnhancedAppLinks.download(context, EnhancedAppLinks.FEED_DOWNLOAD)
                else -> OrigamiHandover.runAgain(context)
            }
        }
        if (EnhancedAppLinks.isInstalled(context, EnhancedAppLinks.GLANCE_PACKAGE)) {
            ClickablePreference(
                label = stringResource(R.string.origami_handover_permissions),
                subtitle = stringResource(R.string.origami_handover_permissions_summary),
            ) {
                EnhancedAppLinks.open(context, EnhancedAppLinks.GLANCE_PACKAGE)
            }
        }
    }
}

/** Origami: Settings → About → Debug: hand over again (overwrite stays off) and the last result. */
@Composable
fun OrigamiHandoverDebug(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val status by OrigamiHandover.status.collectAsState()
    LaunchedEffect(Unit) { OrigamiHandover.start(context) }
    val never = stringResource(R.string.origami_handover_never)
    Column(modifier = modifier) {
    ClickablePreference(
        label = stringResource(R.string.origami_handover_again),
        subtitle = if (status.running) stringResource(R.string.origami_handover_running) else stringResource(R.string.origami_handover_again_summary),
    ) {
        OrigamiHandover.runAgain(context)
    }
    PreferenceTemplate(
        title = { Text(text = stringResource(R.string.origami_handover_last)) },
        description = {
            Text(
                text = "Enhanced Glance: ${status.glance?.name ?: "-"} · ${status.glanceLast ?: never}\n" +
                    "Enhanced Feed: ${status.feed?.name ?: "-"} · ${status.feedLast ?: never}",
            )
        },
    )
    }
}

/** Origami: Enhanced Glance's download page while it isn't installed (Glance settings). */
@Composable
fun EnhancedGlanceGetLink(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    if (EnhancedAppLinks.isInstalled(context, EnhancedAppLinks.GLANCE_PACKAGE)) return
    ClickablePreference(
        label = stringResource(R.string.origami_enhanced_glance_get),
        subtitle = stringResource(R.string.origami_enhanced_glance_get_summary),
        modifier = modifier,
    ) {
        EnhancedAppLinks.download(context, EnhancedAppLinks.GLANCE_DOWNLOAD)
    }
}

/**
 * Origami: Settings → About → Sister apps: an installed app shows its version and opens it; a
 * missing one links to its nightly release. Re-checked whenever About comes back to the front.
 */
@Composable
fun EnhancedSisterApp(title: String, pkg: String, downloadUrl: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var version by remember { mutableStateOf(EnhancedAppLinks.installedVersion(context, pkg)) }
    LifecycleResumeEffect(pkg) {
        version = EnhancedAppLinks.installedVersion(context, pkg)
        onPauseOrDispose { }
    }
    val installed = version
    ClickablePreference(
        label = title,
        subtitle = if (installed != null) {
            stringResource(R.string.origami_sister_installed, installed)
        } else {
            stringResource(R.string.origami_sister_get)
        },
        modifier = modifier,
    ) {
        if (installed == null || !EnhancedAppLinks.open(context, pkg)) EnhancedAppLinks.download(context, downloadUrl)
    }
}
