/*
 * Copyright 2022, Lawnchair
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.ui.preferences.about

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.ui.preferences.LocalIsExpandedScreen
import app.lawnchair.ui.preferences.components.NavigationActionPreference
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.components.layout.PreferenceDivider
import app.lawnchair.ui.preferences.components.layout.PreferenceGroupHeading
import app.lawnchair.ui.preferences.components.layout.PreferenceGroupItem
import app.lawnchair.ui.preferences.components.layout.PreferenceLayoutLazyColumn
import app.lawnchair.ui.preferences.components.layout.PreferenceTemplate
import app.lawnchair.ui.preferences.navigation.AboutLicenses
import com.android.launcher3.BuildConfig
import com.android.launcher3.R
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun About(
    modifier: Modifier = Modifier,
    viewModel: AboutViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val sheetState = rememberModalBottomSheetState(true)
    var openBottomSheet by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val prefs: PreferenceManager = PreferenceManager.getInstance(context)

    // Origami: the update notification opens About to download and install the new build
    LaunchedEffect(Unit) {
        val activity = context.findActivity()
        if (viewModel.updatesSupported &&
            activity?.intent?.getBooleanExtra(OrigamiUpdater.EXTRA_INSTALL_UPDATE, false) == true
        ) {
            activity.intent.removeExtra(OrigamiUpdater.EXTRA_INSTALL_UPDATE)
            viewModel.downloadAndInstall()
        }
    }
    // Origami: back from allowing "install unknown apps": carry on with the install
    LifecycleResumeEffect(Unit) {
        viewModel.onResumed()
        onPauseOrDispose { }
    }

    if (openBottomSheet) {
        val updateState = uiState.updateState
        if (updateState is UpdateState.Available) {
            ChangesDialog(
                changelogState = updateState.changelogState,
                onDismiss = {
                    scope.launch {
                        sheetState.hide()
                    }.invokeOnCompletion {
                        openBottomSheet = false
                    }
                },
                onDownload = {
                    viewModel.downloadUpdate()
                },
                sheetState = sheetState,
            )
        }
    }

    PreferenceLayoutLazyColumn(
        label = stringResource(id = R.string.about_label),
        modifier = modifier,
        backArrowVisible = !LocalIsExpandedScreen.current,
    ) {
        item {
            Spacer(Modifier.padding(top = 8.dp))
        }
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_origami_about),
                    contentDescription = null,
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape),
                )
            }
        }
        item {
            Spacer(modifier = Modifier.height(12.dp))
        }
        item {
            Text(
                text = stringResource(id = R.string.derived_app_name),
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        // Origami: what it is, under the name
        item {
            Text(
                text = stringResource(id = R.string.origami_tagline),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            Text(
                text = stringResource(id = R.string.origami_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 8.dp),
            )
        }
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = if (prefs.hideVersionInfo.get()) {
                        prefs.pseudonymVersion.get() + " (pseudonym)"
                    } else {
                        stringResource(R.string.origami_version, "${BuildConfig.VERSION_DISPLAY_NAME} (${BuildConfig.COMMIT_HASH})")
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .combinedClickable(
                            onClick = {},
                            onLongClick = {
                                val commitUrl =
                                    "$ORIGAMI_REPO/commit/${BuildConfig.COMMIT_HASH}"
                                context.startActivity(Intent(Intent.ACTION_VIEW, commitUrl.toUri()))
                            },
                        ),
                )
            }
        }
        item {
            Spacer(modifier = Modifier.height(8.dp))
        }
        item {
            UpdateSection(
                updateState = uiState.updateState,
                onInstall = {
                    viewModel.installUpdate(it)
                },
                onForceInstall = {
                    viewModel.installUpdate(it, forceInstall = true)
                },
                onViewChanges = {
                    openBottomSheet = true
                    scope.launch {
                        sheetState.show()
                    }
                },
                onDismissMajorUpdate = {
                    viewModel.resetToDownloaded(it)
                },
                onCheck = if (viewModel.updatesSupported) {
                    { viewModel.checkForUpdate() }
                } else {
                    null
                },
            )
        }
        item {
            Spacer(modifier = Modifier.requiredHeight(16.dp))
        }
        // Fold: share logs without adb
        item {
            PreferenceGroupHeading(stringResource(R.string.fold_debug_heading))
        }
        item {
            PreferenceGroupItem(cutTop = false, cutBottom = true) {
                ClickablePreference(
                    label = stringResource(R.string.fold_debug_share_logs),
                    subtitle = stringResource(R.string.fold_debug_share_logs_summary),
                    onClick = {
                        scope.launch { app.lawnchair.debug.FoldDebugReport.share(context) }
                    },
                )
            }
        }
        item {
            Spacer(Modifier.height(3.dp))
        }
        item {
            PreferenceGroupItem(cutTop = true, cutBottom = false) {
                ClickablePreference(
                    label = stringResource(R.string.fold_debug_copy_feed),
                    subtitle = stringResource(R.string.fold_debug_copy_feed_summary),
                    onClick = { app.lawnchair.debug.FoldDebugReport.copyFeedDiagnostics(context) },
                )
            }
        }
        item {
            Spacer(modifier = Modifier.requiredHeight(16.dp))
        }
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            ) {
                uiState.topLinks.forEach { link ->
                    LawnchairLink(
                        iconResId = link.iconResId,
                        label = stringResource(id = link.labelResId),
                        modifier = Modifier.weight(weight = 1f),
                        url = link.url,
                    )
                }
            }
        }
        // Origami: sister apps (repositories not public yet, so no links)
        item {
            PreferenceGroupHeading(stringResource(R.string.origami_sister_apps))
        }
        item {
            PreferenceGroupItem(cutTop = false, cutBottom = true) {
                PreferenceTemplate(
                    title = { Text(stringResource(R.string.origami_enhanced_glance_app)) },
                    description = { Text(stringResource(R.string.origami_coming_soon)) },
                )
            }
        }
        item {
            Spacer(Modifier.height(3.dp))
        }
        item {
            PreferenceGroupItem(cutTop = true, cutBottom = false) {
                PreferenceTemplate(
                    title = { Text(stringResource(R.string.origami_enhanced_feed_app)) },
                    description = { Text(stringResource(R.string.origami_coming_soon)) },
                )
            }
        }
        // Origami: credit Lawnchair and AOSP Launcher3, which Origami is based on (Apache 2.0)
        item {
            PreferenceGroupHeading(stringResource(R.string.origami_credits))
        }
        item {
            PreferenceGroupItem(cutTop = false, cutBottom = true) {
                ClickablePreference(
                    label = stringResource(R.string.origami_based_on_lawnchair),
                    subtitle = stringResource(R.string.origami_based_on_lawnchair_summary),
                    onClick = { context.openUrl(LAWNCHAIR_SITE) },
                )
            }
        }
        item {
            Spacer(Modifier.height(3.dp))
        }
        item {
            PreferenceGroupItem(cutTop = true, cutBottom = true) {
                HorizontalLawnchairLink(
                    iconResId = R.drawable.ic_github,
                    label = stringResource(R.string.origami_lawnchair_on_github),
                    url = LAWNCHAIR_REPO,
                )
            }
        }
        item {
            Spacer(Modifier.height(3.dp))
        }
        item {
            PreferenceGroupItem(cutTop = true, cutBottom = true) {
                ClickablePreference(
                    label = stringResource(R.string.origami_lawnchair_team),
                    subtitle = stringResource(R.string.origami_lawnchair_team_summary),
                    onClick = { context.openUrl(LAWNCHAIR_CONTRIBUTORS) },
                )
            }
        }
        item {
            Spacer(Modifier.height(3.dp))
        }
        item {
            PreferenceGroupItem(cutTop = true, cutBottom = false) {
                ClickablePreference(
                    label = stringResource(R.string.origami_launcher3),
                    subtitle = stringResource(R.string.origami_launcher3_summary),
                    onClick = { context.openUrl(LAUNCHER3_SOURCE) },
                )
            }
        }
        item {
            PreferenceGroupHeading(
                stringResource(R.string.legal),
            )
        }
        item {
            PreferenceGroupItem(
                cutTop = false,
                cutBottom = true,
            ) {
                NavigationActionPreference(
                    label = stringResource(id = R.string.acknowledgements),
                    destination = AboutLicenses,
                )
            }
        }
        item {
            Spacer(Modifier.height(3.dp))
        }
        item {
            PreferenceGroupItem(
                cutTop = true,
                cutBottom = false,
            ) {
                ClickablePreference(
                    label = stringResource(id = R.string.origami_lawnchair_privacy_policy),
                    onClick = {
                        val webpage = PRIVACY_POLICY.toUri()
                        val intent = Intent(Intent.ACTION_VIEW, webpage)
                        if (intent.resolveActivity(context.packageManager) != null) {
                            context.startActivity(intent)
                        }
                    },
                )
            }
        }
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

private fun Context.openUrl(url: String) {
    val intent = Intent(Intent.ACTION_VIEW, url.toUri())
    if (intent.resolveActivity(packageManager) != null) {
        startActivity(intent)
    }
}

private const val PRIVACY_POLICY = "https://lawnchair.app/privacy_policy"
private const val ORIGAMI_REPO = "https://github.com/dawnofwar911/fold-launcher"
private const val LAWNCHAIR_SITE = "https://lawnchair.app"
private const val LAWNCHAIR_REPO = "https://github.com/LawnchairLauncher/lawnchair"
private const val LAWNCHAIR_CONTRIBUTORS = "https://github.com/LawnchairLauncher/lawnchair/graphs/contributors"
private const val LAUNCHER3_SOURCE = "https://android.googlesource.com/platform/packages/apps/Launcher3/"
