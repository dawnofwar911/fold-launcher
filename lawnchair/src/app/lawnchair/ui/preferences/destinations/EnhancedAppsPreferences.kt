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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.util.EnhancedAppLinks
import com.android.launcher3.R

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
