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

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.DynamicFeed
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Update
import androidx.compose.material.icons.outlined.VolunteerActivism
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.ui.preferences.LocalNavController
import app.lawnchair.ui.preferences.components.NavigationActionPreference
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.components.layout.PreferenceTemplate
import app.lawnchair.ui.preferences.destinations.OrigamiAnchor
import app.lawnchair.ui.preferences.destinations.OrigamiPageId
import app.lawnchair.ui.preferences.destinations.OrigamiPageScreen
import app.lawnchair.ui.preferences.destinations.OrigamiTroubleshootingRows
import app.lawnchair.ui.preferences.navigation.AboutLicenses
import app.lawnchair.util.EnhancedAppLinks
import com.android.launcher3.BuildConfig
import com.android.launcher3.R
import kotlinx.coroutines.launch

/** The About route (the Settings home's About card, deep links): About & troubleshooting. */
@Composable
fun About() {
    OrigamiPageScreen(OrigamiPageId.ABOUT)
}

/**
 * Origami (Option C, 1 Jan 2027): About & troubleshooting, as Enhanced Glance's. The app (crane,
 * name, what it is, the version: tap it 7 times for Developer options, hold it for its release or
 * commit), Updates (one row opening About › Updates), Troubleshooting (Share debug logs, Run setup
 * again, then Developer options once unlocked), Sister apps (Enhanced Glance and Feed, with Open),
 * and Credits and legal. Opening it doesn't check for updates (the daily check and About › Updates
 * do), so the page reads the same offline.
 */
@Composable
internal fun OrigamiAboutPage() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = PreferenceManager.getInstance(context)
    val navController = LocalNavController.current
    // Tap the version 7 times to turn on Developer options (as Android's build number)
    var versionTaps by remember { mutableStateOf(0) }
    var lastToast by remember { mutableStateOf<Toast?>(null) }
    fun devToast(text: String) {
        lastToast?.cancel()
        lastToast = Toast.makeText(context, text, Toast.LENGTH_SHORT).also { it.show() }
    }
    val onVersionTap: () -> Unit = {
        if (prefs.enableDebugMenu.get()) {
            devToast(context.getString(R.string.origami_dev_already_on))
            navController.navigate(OrigamiPageId.ABOUT_DEVELOPER.route)
        } else {
            versionTaps++
            val left = DEV_TAPS - versionTaps
            when {
                left <= 0 -> {
                    versionTaps = 0
                    prefs.enableDebugMenu.set(true)
                    devToast(context.getString(R.string.origami_dev_unlocked))
                    navController.navigate(OrigamiPageId.ABOUT_DEVELOPER.route)
                }
                left == 1 -> devToast(context.getString(R.string.origami_dev_tap_left))
                left <= 4 -> devToast(context.getString(R.string.origami_dev_taps_left, left))
                else -> Unit
            }
        }
    }

    // The app: crane, name, what it is, the version
    OrigamiAnchor("about_app") {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 20.dp),
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_origami_about),
                    contentDescription = null,
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(id = R.string.derived_app_name),
                    style = MaterialTheme.typography.titleLarge,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource(id = R.string.origami_tagline),
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource(id = R.string.origami_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
                Text(
                    text = stringResource(R.string.origami_version, OrigamiVersion.display(OrigamiVersion.current)),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .clip(MaterialTheme.shapes.small)
                        .combinedClickable(
                            onClick = onVersionTap,
                            onLongClick = {
                                // Stable: its release page; nightly: its commit
                                val versionUrl = OrigamiVersion.versionLink(OrigamiVersion.current)
                                context.startActivity(Intent(Intent.ACTION_VIEW, versionUrl.toUri()))
                            },
                        )
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
    }

    // Updates: one row with the update state; its page holds every update option
    if (OrigamiUpdater.isSupported) {
        PreferenceGroup {
            OrigamiUpdatesRow()
        }
    } else if (BuildConfig.APPLICATION_ID.contains("nightly")) {
        PreferenceGroup(heading = stringResource(R.string.updater)) {
            OrigamiAnchor("auto_update", icon = Icons.Outlined.Update) {
                SwitchPreference(
                    adapter = preferenceManager2().autoUpdaterNightly.getAdapter(),
                    label = stringResource(id = R.string.auto_updater_label),
                    description = stringResource(id = R.string.auto_updater_description),
                )
            }
        }
    }

    // Troubleshooting: Share debug logs (the one place for it), Run setup again, Developer options
    PreferenceGroup(heading = stringResource(R.string.origami_section_troubleshooting)) {
        OrigamiAnchor("share_logs", icon = Icons.Outlined.Share) {
            ClickablePreference(
                label = stringResource(R.string.fold_debug_share_logs),
                subtitle = stringResource(R.string.fold_debug_share_logs_summary),
                onClick = { scope.launch { app.lawnchair.debug.FoldDebugReport.share(context) } },
            )
        }
        OrigamiTroubleshootingRows(developerPage = OrigamiPageId.ABOUT_DEVELOPER)
    }

    PreferenceGroup(heading = stringResource(R.string.origami_sister_apps)) {
        SisterAppRow(
            anchor = "sister_glance",
            title = stringResource(R.string.origami_enhanced_glance_app),
            icon = Icons.Outlined.AutoAwesome,
            pkg = EnhancedAppLinks.GLANCE_PACKAGE,
            downloadUrl = EnhancedAppLinks.GLANCE_DOWNLOAD,
        )
        SisterAppRow(
            anchor = "sister_feed",
            title = stringResource(R.string.origami_enhanced_feed_app),
            icon = Icons.Outlined.DynamicFeed,
            pkg = EnhancedAppLinks.FEED_PACKAGE,
            downloadUrl = EnhancedAppLinks.FEED_DOWNLOAD,
        )
    }

    // Credit Lawnchair and AOSP Launcher3, which Origami is based on (Apache 2.0)
    PreferenceGroup(heading = stringResource(R.string.origami_credits_and_legal)) {
        OrigamiAnchor("credits", icon = Icons.Outlined.VolunteerActivism) {
            OrigamiCreditsPreference()
        }
        OrigamiAnchor("acknowledgements", icon = Icons.AutoMirrored.Outlined.Article) {
            NavigationActionPreference(
                label = stringResource(id = R.string.acknowledgements),
                destination = AboutLicenses,
            )
        }
        OrigamiAnchor("privacy", icon = Icons.Outlined.PrivacyTip) {
            ClickablePreference(
                label = stringResource(id = R.string.origami_privacy_policy),
                onClick = { context.openUrl(PRIVACY_POLICY) },
            )
        }
        OrigamiAnchor("source_code", icon = Icons.Outlined.Code) {
            ClickablePreference(
                label = stringResource(id = R.string.origami_source_code),
                onClick = { context.openUrl(OrigamiVersion.REPO_URL) },
            )
        }
    }
}

/** A sister app: its installed version with Open, or where to get it with Get. */
@Composable
private fun SisterAppRow(anchor: String, title: String, icon: ImageVector, pkg: String, downloadUrl: String) {
    val context = LocalContext.current
    var version by remember { mutableStateOf(EnhancedAppLinks.installedVersion(context, pkg)) }
    LifecycleResumeEffect(pkg) {
        version = EnhancedAppLinks.installedVersion(context, pkg)
        onPauseOrDispose { }
    }
    val installed = version
    val open = { if (installed == null || !EnhancedAppLinks.open(context, pkg)) EnhancedAppLinks.download(context, downloadUrl) }
    OrigamiAnchor(anchor, icon = icon) {
        PreferenceTemplate(
            title = { Text(title) },
            description = {
                Text(
                    if (installed != null) {
                        stringResource(R.string.origami_sister_installed_version, installed)
                    } else {
                        stringResource(R.string.origami_sister_not_installed)
                    },
                )
            },
            endWidget = {
                FilledTonalButton(onClick = open) {
                    Text(stringResource(if (installed != null) R.string.origami_sister_open else R.string.origami_sister_get_button))
                }
            },
            onClick = open,
        )
    }
}

private fun android.content.Context.openUrl(url: String) {
    val intent = Intent(Intent.ACTION_VIEW, url.toUri())
    if (intent.resolveActivity(packageManager) != null) {
        startActivity(intent)
    }
}

private const val PRIVACY_POLICY = "https://github.com/dawnofwar911/origami/blob/main/docs/PRIVACY.md"

/** Origami: taps on the version that turn on Developer options. */
private const val DEV_TAPS = 7
