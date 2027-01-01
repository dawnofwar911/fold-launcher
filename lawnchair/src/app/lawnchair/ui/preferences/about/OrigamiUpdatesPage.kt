/*
 * Copyright (c) 2027 dawnofwar911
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

package app.lawnchair.ui.preferences.about

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.InstallMobile
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Update
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.components.layout.PreferenceTemplate
import app.lawnchair.ui.preferences.destinations.OrigamiAnchor
import app.lawnchair.ui.preferences.destinations.OrigamiNavRow
import app.lawnchair.ui.preferences.destinations.OrigamiPageId
import app.lawnchair.util.getApkVersionComparison
import com.android.launcher3.R
import com.android.launcher3.util.MSDLPlayerWrapper
import com.google.android.msdl.data.model.MSDLToken
import kotlinx.coroutines.launch

/*
 * Origami: Settings › About & troubleshooting › Updates, the one place for everything about updates (as the
 * Enhanced apps' About › Updates): Update channel (Stable | Nightly, connected buttons), Check for
 * updates with the installed build or what the check found, then the one next step (Download and
 * install, its progress, Install), the channel's newest build on GitHub; then Automatic: the daily
 * check and, when it can't notify, Allow notifications. About & troubleshooting shows one Updates row
 * ([OrigamiUpdatesRow]) with the same state line, and open this page.
 *
 * The update notification opens this page with [OrigamiUpdater.EXTRA_INSTALL_UPDATE]: it downloads
 * and installs straight away. Stored values are unchanged: pref_updateChannel ("stable" / "nightly")
 * and enable_nightly_auto_updater.
 */

/** The Updates page's content (OrigamiPageId.ABOUT_UPDATES). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OrigamiUpdatesPage() {
    val context = LocalContext.current
    val prefs2 = preferenceManager2()
    val repository = remember { NightlyBuildsRepository.getInstance(context) }
    val state by repository.updateState.collectAsStateWithLifecycle()
    val channelAdapter = prefs2.updateChannel.getAdapter()
    val channel = channelAdapter.state.value
    val autoAdapter = prefs2.autoUpdaterNightly.getAdapter()
    val auto = autoAdapter.state.value
    val scope = rememberCoroutineScope()

    var notificationsAllowed by remember { mutableStateOf(notificationsAllowed(context)) }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notificationsAllowed = it
    }
    // Back from Android's "install unknown apps" or notification settings: carry on / look again
    LifecycleResumeEffect(Unit) {
        repository.onResumed()
        notificationsAllowed = notificationsAllowed(context)
        onPauseOrDispose { }
    }
    // The update notification: download and install now
    LaunchedEffect(Unit) {
        val intent = context.findActivity()?.intent
        if (OrigamiUpdater.isSupported && intent != null && intent.getBooleanExtra(OrigamiUpdater.EXTRA_INSTALL_UPDATE, false)) {
            intent.removeExtra(OrigamiUpdater.EXTRA_INSTALL_UPDATE)
            repository.downloadAndInstall()
        }
    }

    // The Updates sheet: the changes since the installed build, then Download update. Its notes
    // are loaded first (progress on the tapped row, at most 3 s), so the sheet opens once at its
    // full height and never grows while open; ModalBottomSheet shows itself when composed.
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var sheetNotes by remember { mutableStateOf<UpdateNotesSheet.Outcome?>(null) }
    var loadingNotes by remember { mutableStateOf(false) }
    val available = state as? UpdateState.Available
    LaunchedEffect(available == null) {
        if (available == null) {
            sheetNotes = null
            loadingNotes = false
        }
    }
    val openSheet: (UpdateState.Available) -> Unit = { offer ->
        if (!loadingNotes && sheetNotes == null) {
            loadingNotes = true
            scope.launch {
                val outcome = repository.notesForSheet(offer)
                loadingNotes = false
                // Still offered (not checking again, not switched channel): open
                if (repository.updateState.value is UpdateState.Available) sheetNotes = outcome
            }
        }
    }
    val shown = sheetNotes
    if (shown != null && available != null) {
        ChangesDialog(
            changelogState = shown.notes,
            sheetState = sheetState,
            onDismiss = {
                scope.launch { sheetState.hide() }.invokeOnCompletion { sheetNotes = null }
            },
            onDownload = { repository.downloadAndInstall() },
            lastLoaded = shown is UpdateNotesSheet.Outcome.Fallback,
            // The header names this offer, even over an older offer's notes or none
            offerBuild = available.buildNumber,
            offerVersion = OrigamiVersion.stableOfferVersion(available.channel, available.tag).orEmpty(),
        )
    }
    (state as? UpdateState.MajorUpdate)?.let { MajorUpdateDialog(it, repository) }

    PreferenceGroup {
        // Stable (v* releases) or Nightly (fold-nightly); choosing one checks it straight away
        OrigamiAnchor("update_channel") {
            UpdateChannelButtons(
                selected = channel,
                onSelect = { channelAdapter.onChange(it) },
            )
        }
        val busy = state is UpdateState.Checking || state is UpdateState.Downloading
        OrigamiAnchor("check_updates", icon = Icons.Outlined.SystemUpdate) {
            PreferenceTemplate(
                title = { Text(stringResource(R.string.origami_check_updates)) },
                description = { Text(updateStateText(state)) },
                enabled = !busy,
                onClick = if (busy) null else ({ repository.checkForUpdate() }),
            )
        }
        when (val s = state) {
            is UpdateState.Available -> OrigamiAnchor("download_update", icon = Icons.Outlined.Download) {
                val msdl = MSDLPlayerWrapper.INSTANCE.get(context)
                // While the sheet's notes load: a small spinner on this row, then the sheet opens
                PreferenceTemplate(
                    title = { Text(stringResource(R.string.origami_update_download_install)) },
                    description = { Text(stringResource(R.string.origami_update_download_install_desc, offerName(s))) },
                    endWidget = if (loadingNotes) {
                        { CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp) }
                    } else {
                        null
                    },
                    onClick = {
                        msdl.playToken(MSDLToken.TAP_LOW_EMPHASIS)
                        openSheet(s)
                    },
                )
            }
            is UpdateState.Downloading -> OrigamiAnchor("download_update", icon = Icons.Outlined.Download) {
                PreferenceTemplate(
                    title = { Text(stringResource(R.string.origami_update_download_install)) },
                    description = { Text(stringResource(R.string.origami_update_downloading, (s.progress * 100).toInt())) },
                    enabled = false,
                    endWidget = { CircularProgressIndicator(progress = { s.progress }, modifier = Modifier.size(24.dp)) },
                )
            }
            is UpdateState.Downloaded -> OrigamiAnchor("download_update", icon = Icons.Outlined.InstallMobile) {
                ClickablePreference(
                    label = s.offer?.let { installLabel(it) } ?: stringResource(R.string.install_update),
                    subtitle = stringResource(R.string.origami_update_ready_desc),
                    onClick = { repository.installUpdate(s.file) },
                )
            }
            else -> Unit
        }
        // The channel's newest build on GitHub: the latest stable release, or fold-nightly
        val stableTag = (state as? UpdateState.Available)?.tag?.takeIf { channel == UpdateChannel.STABLE }
            ?: (state as? UpdateState.AheadOfStable)?.stableTag
        val stable = channel == UpdateChannel.STABLE
        OrigamiAnchor("latest_build", icon = Icons.Outlined.Public) {
            ClickablePreference(
                label = stringResource(if (stable) R.string.origami_update_latest_release else R.string.origami_update_latest_nightly),
                subtitle = stringResource(if (stable) R.string.origami_update_latest_release_desc else R.string.origami_update_latest_nightly_desc),
                onClick = { openUrl(context, OrigamiVersion.latestBuildUrl(channel, stableTag)) },
            )
        }
    }
    PreferenceGroup(heading = stringResource(R.string.origami_update_automatic)) {
        OrigamiAnchor("auto_update", icon = Icons.Outlined.Update) {
            SwitchPreference(
                checked = auto,
                onCheckedChange = {
                    autoAdapter.onChange(it)
                    if (it && !notificationsAllowed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                },
                label = stringResource(R.string.origami_auto_update_label),
                description = stringResource(R.string.origami_auto_update_description),
            )
        }
        if (auto && !notificationsAllowed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            OrigamiAnchor("update_notifications", icon = Icons.Outlined.Notifications) {
                ClickablePreference(
                    label = stringResource(R.string.origami_update_allow_notifications),
                    subtitle = stringResource(R.string.origami_update_allow_notifications_desc),
                    onClick = { askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) },
                )
            }
        }
    }
}

/**
 * The Updates row on About & troubleshooting: the state line, then whether it checks daily
 * ("Up to date (0.1.0-abc1234 (430)) · checks daily", "Build 431 is available · checks daily").
 */
@Composable
fun OrigamiUpdatesRow() {
    OrigamiNavRow(
        OrigamiPageId.ABOUT_UPDATES,
        subtitle = origamiUpdatesSummary(),
        anchor = "updates",
        icon = Icons.Outlined.SystemUpdate,
    )
}

@Composable
fun origamiUpdatesSummary(): String {
    val context = LocalContext.current
    val state by NightlyBuildsRepository.getInstance(context).updateState.collectAsStateWithLifecycle()
    val auto = preferenceManager2().autoUpdaterNightly.getAdapter().state.value
    return updateStateText(state) + " · " +
        stringResource(if (auto) R.string.origami_update_checks_daily else R.string.origami_update_no_daily_check)
}

/**
 * Update channel as the Enhanced apps draw it: the label, one line on what each channel gets,
 * then Stable | Nightly as connected buttons (the chosen one ticked).
 */
@Composable
private fun UpdateChannelButtons(selected: UpdateChannel, onSelect: (UpdateChannel) -> Unit) {
    val msdl = MSDLPlayerWrapper.INSTANCE.get(LocalContext.current)
    val options = listOf(
        UpdateChannel.STABLE to stringResource(R.string.origami_update_channel_stable),
        UpdateChannel.NIGHTLY to stringResource(R.string.origami_update_channel_nightly),
    )
    PreferenceTemplate(
        title = { Text(stringResource(R.string.origami_update_channel_label)) },
        takesRowIcon = false,
        // A Column, as the Enhanced apps': the supporting slot overlays its children otherwise
        description = {
            Column {
                Text(stringResource(R.string.origami_update_channel_desc))
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp)) {
                    options.forEachIndexed { index, (value, text) ->
                        SegmentedButton(
                            selected = value == selected,
                            onClick = {
                                if (value != selected) {
                                    msdl.playToken(MSDLToken.TAP_LOW_EMPHASIS)
                                    onSelect(value)
                                }
                            },
                            shape = SegmentedButtonDefaults.itemShape(index, options.size),
                            label = { Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        )
                    }
                }
            }
        },
    )
}

/** The update check's state in words, as the Enhanced apps word it. */
@Composable
internal fun updateStateText(state: UpdateState): String {
    val installed = OrigamiVersion.display(OrigamiVersion.current)
    return when (state) {
        UpdateState.Hidden -> stringResource(R.string.origami_update_installed, installed)
        UpdateState.Checking -> stringResource(R.string.origami_update_checking)
        UpdateState.UpToDate -> stringResource(R.string.origami_update_up_to_date, installed)
        is UpdateState.AheadOfStable -> stringResource(R.string.origami_update_ahead_of_stable_tag, OrigamiVersion.stripV(state.stableTag))
        UpdateState.NoStableRelease -> stringResource(R.string.origami_update_no_stable)
        is UpdateState.Available -> availableText(state)
        is UpdateState.Downloading -> stringResource(R.string.origami_update_downloading, (state.progress * 100).toInt())
        is UpdateState.Downloaded -> state.offer?.let { availableText(it) } ?: stringResource(R.string.origami_update_downloaded)
        is UpdateState.MajorUpdate -> stringResource(R.string.origami_update_downloaded)
        UpdateState.Failed -> stringResource(R.string.origami_update_failed)
        is UpdateState.Disabled -> stringResource(
            if (state.reason == UpdateDisabledReason.MAJOR_IS_NEWER) R.string.pro_disabled_by_major_is_newer else R.string.pro_disabled_by_unknown,
        )
    }
}

/** "Version 1.1.0 is available" for a stable release, "Build 431 is available" for a nightly. */
@Composable
private fun availableText(offer: UpdateState.Available): String =
    OrigamiVersion.stableOfferVersion(offer.channel, offer.tag)
        ?.let { stringResource(R.string.origami_update_available_version, it) }
        ?: stringResource(R.string.origami_update_available_build, offer.buildNumber)

/** "version 1.1.0" / "build 431", for Download and install's line. */
@Composable
private fun offerName(offer: UpdateState.Available): String =
    OrigamiVersion.stableOfferVersion(offer.channel, offer.tag)
        ?.let { stringResource(R.string.origami_update_name_version, it) }
        ?: stringResource(R.string.origami_update_name_build, offer.buildNumber)

@Composable
private fun installLabel(offer: UpdateState.Available): String =
    OrigamiVersion.stableOfferVersion(offer.channel, offer.tag)
        ?.let { stringResource(R.string.origami_update_install_version, it) }
        ?: stringResource(R.string.origami_update_install_build, offer.buildNumber)

/** Lawnchair's check before installing a build with a newer major version. */
@Composable
private fun MajorUpdateDialog(state: UpdateState.MajorUpdate, repository: NightlyBuildsRepository) {
    val context = LocalContext.current
    val comparison = remember(state.file) { context.getApkVersionComparison(state.file) }
    val currentMajor = comparison?.first?.getOrNull(0) ?: 0
    val apkMajor = comparison?.second?.getOrNull(0) ?: 0
    AlertDialog(
        onDismissRequest = { repository.resetToDownloaded(state.file) },
        title = { Text(stringResource(R.string.major_update_label)) },
        text = { Text(stringResource(R.string.major_update_description, "$currentMajor", "$apkMajor")) },
        icon = { Icon(Icons.Rounded.Warning, null) },
        confirmButton = {
            TextButton(onClick = { repository.installUpdate(state.file, forceInstall = true) }, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.install_update))
            }
        },
        dismissButton = {
            TextButton(onClick = { repository.resetToDownloaded(state.file) }, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(android.R.string.cancel))
            }
        },
    )
}

private fun notificationsAllowed(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

private fun openUrl(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private fun Context.findActivity(): Activity? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}
