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
import android.widget.Toast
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
import app.lawnchair.ui.preferences.LocalNavController
import app.lawnchair.ui.preferences.destinations.OrigamiPageId
import app.lawnchair.ui.preferences.components.NavigationActionPreference
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.components.layout.PreferenceDivider
import app.lawnchair.ui.preferences.components.layout.PreferenceGroupHeading
import app.lawnchair.ui.preferences.components.layout.PreferenceGroupItem
import app.lawnchair.ui.preferences.components.layout.PreferenceLayoutLazyColumn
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
    val navController = LocalNavController.current
    // Origami: tap the version 7 times to turn on Developer options (as Android's build number)
    var versionTaps by remember { mutableStateOf(0) }
    var lastToast by remember { mutableStateOf<Toast?>(null) }
    fun devToast(text: String) {
        lastToast?.cancel()
        lastToast = Toast.makeText(context, text, Toast.LENGTH_SHORT).also { it.show() }
    }
    val onVersionTap: () -> Unit = {
        if (prefs.enableDebugMenu.get()) {
            devToast(context.getString(R.string.origami_dev_already_on))
            navController.navigate(OrigamiPageId.SYSTEM_DEVELOPER.route)
        } else {
            versionTaps++
            val left = DEV_TAPS - versionTaps
            when {
                left <= 0 -> {
                    versionTaps = 0
                    prefs.enableDebugMenu.set(true)
                    devToast(context.getString(R.string.origami_dev_unlocked))
                    navController.navigate(OrigamiPageId.SYSTEM_DEVELOPER.route)
                }
                left == 1 -> devToast(context.getString(R.string.origami_dev_tap_left))
                left <= 4 -> devToast(context.getString(R.string.origami_dev_taps_left, left))
                else -> Unit
            }
        }
    }

    // Origami: the update notification opens About to download and install the new build
    LaunchedEffect(Unit) {
        val intent = context.findActivity()?.intent
        if (viewModel.updatesSupported && intent != null &&
            intent.getBooleanExtra(OrigamiUpdater.EXTRA_INSTALL_UPDATE, false)
        ) {
            intent.removeExtra(OrigamiUpdater.EXTRA_INSTALL_UPDATE)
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
                    text = stringResource(R.string.origami_version, BuildConfig.VERSION_DISPLAY_NAME),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .combinedClickable(
                            onClick = onVersionTap,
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
            PreferenceGroupItem(cutTop = false, cutBottom = false) {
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
        // Origami: sister apps (installed version + open, else the nightly release)
        item {
            PreferenceGroupHeading(stringResource(R.string.origami_sister_apps))
        }
        item {
            PreferenceGroupItem(cutTop = false, cutBottom = true) {
                app.lawnchair.ui.preferences.destinations.EnhancedSisterApp(
                    title = stringResource(R.string.origami_enhanced_glance_app),
                    pkg = app.lawnchair.util.EnhancedAppLinks.GLANCE_PACKAGE,
                    downloadUrl = app.lawnchair.util.EnhancedAppLinks.GLANCE_DOWNLOAD,
                )
            }
        }
        item {
            Spacer(Modifier.height(3.dp))
        }
        item {
            PreferenceGroupItem(cutTop = true, cutBottom = false) {
                app.lawnchair.ui.preferences.destinations.EnhancedSisterApp(
                    title = stringResource(R.string.origami_enhanced_feed_app),
                    pkg = app.lawnchair.util.EnhancedAppLinks.FEED_PACKAGE,
                    downloadUrl = app.lawnchair.util.EnhancedAppLinks.FEED_DOWNLOAD,
                )
            }
        }
        // Origami: credit Lawnchair and AOSP Launcher3, which Origami is based on (Apache 2.0)
        item {
            PreferenceGroupHeading(stringResource(R.string.origami_credits))
        }
        item {
            PreferenceGroupItem(cutTop = false, cutBottom = false) {
                OrigamiCreditsPreference()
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
                    label = stringResource(id = R.string.origami_privacy_policy),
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

private const val PRIVACY_POLICY = "https://github.com/dawnofwar911/origami/blob/main/docs/PRIVACY.md"
private const val ORIGAMI_REPO = "https://github.com/dawnofwar911/origami"

/** Origami: taps on the version that turn on Developer options. */
private const val DEV_TAPS = 7
