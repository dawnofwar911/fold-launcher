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

package app.lawnchair.ui.preferences.components.controls

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.lawnchair.blur.LiveWallpaperCapture
import app.lawnchair.shizuku.ShizukuApp
import app.lawnchair.shizuku.ShizukuHint
import app.lawnchair.ui.preferences.components.layout.PreferenceTemplate
import app.lawnchair.ui.preferences.components.layout.ProvideDescriptionTextStyle
import com.android.launcher3.R

/** Whether Shizuku runs and Origami holds its permission, kept current while the page is open. */
@Composable
fun rememberShizukuStatus(): MutableState<ShizukuHint.Kind> {
    val state = remember { mutableStateOf(readShizuku()) }
    // Shizuku's binder arriving or dying (LiveWallpaperCapture listens to both)
    DisposableEffect(Unit) {
        val update = Runnable { state.value = readShizuku() }
        LiveWallpaperCapture.addListener(update)
        onDispose { LiveWallpaperCapture.removeListener(update) }
    }
    LifecycleResumeEffect(Unit) {
        state.value = readShizuku()
        onPauseOrDispose { }
    }
    return state
}

private fun readShizuku(): ShizukuHint.Kind =
    ShizukuHint.status(LiveWallpaperCapture.isShizukuRunning(), LiveWallpaperCapture.hasPermission())

/**
 * The one quiet Shizuku line: [text] in the description style, and Open Shizuku at the end
 * (the whole row opens it). Nothing when [kind] is NONE.
 */
@Composable
fun ShizukuHintRow(kind: ShizukuHint.Kind, text: String, modifier: Modifier = Modifier) {
    if (kind == ShizukuHint.Kind.NONE) return
    val context = LocalContext.current
    PreferenceTemplate(
        modifier = modifier,
        title = {
            ProvideDescriptionTextStyle {
                Text(
                    text = if (kind == ShizukuHint.Kind.NO_PERMISSION) stringResource(R.string.origami_shizuku_no_permission) else text,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        endWidget = {
            Text(
                text = stringResource(R.string.origami_shizuku_open),
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelLarge,
            )
        },
        onClick = { ShizukuApp.open(context) },
        takesRowIcon = false,
        appendsRowDot = false,
    )
}
