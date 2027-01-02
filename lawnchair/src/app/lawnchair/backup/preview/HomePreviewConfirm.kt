/*
 * Copyright (C) 2027 dawnofwar911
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

package app.lawnchair.backup.preview

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lawnchair.ui.ModalBottomSheetContent
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.util.bottomSheetHandler

/**
 * Origami: a restore or Undo that replaces home asks first with the cover and inner screen as
 * they would be afterwards ([HomePreviewPair]), above its own one line and Cancel / OK. [load]
 * reads the layout that would be put back; the wallpaper is the current one (these keep it).
 */
@Composable
fun HomePreviewConfirmation(
    title: String,
    text: String,
    load: suspend () -> HomePreview?,
    onConfirm: () -> Unit,
    onDismissRequest: () -> Unit,
) {
    val preview by produceState<HomePreview?>(null) { value = load() }
    val wallpaper = rememberCurrentPreviewWallpaper()
    ModalBottomSheetContent(
        title = { Text(text = title) },
        text = { Text(text = text) },
        content = {
            HomePreviewPair(
                preview = preview,
                wallpaper = wallpaper,
                modifier = Modifier.padding(horizontal = 16.dp),
                maxHeight = 300.dp,
            )
        },
        buttons = {
            OutlinedButton(onClick = onDismissRequest, shapes = ButtonDefaults.shapes()) {
                Text(text = stringResource(id = android.R.string.cancel))
            }
            Spacer(modifier = Modifier.requiredWidth(8.dp))
            Button(
                onClick = {
                    onDismissRequest()
                    onConfirm()
                },
                shapes = ButtonDefaults.shapes(),
            ) {
                Text(text = stringResource(id = android.R.string.ok))
            }
        },
    )
}

/** A row that asks with [HomePreviewConfirmation] before [onConfirm] (instead of a text-only ask). */
@Composable
fun HomePreviewConfirmRow(
    label: String,
    subtitle: String?,
    confirmationText: String,
    load: suspend () -> HomePreview?,
    onConfirm: () -> Unit,
) {
    val sheet = bottomSheetHandler
    ClickablePreference(
        label = label,
        subtitle = subtitle,
        onClick = {
            sheet.show {
                HomePreviewConfirmation(
                    title = label,
                    text = confirmationText,
                    load = load,
                    onConfirm = onConfirm,
                    onDismissRequest = { sheet.hide() },
                )
            }
        },
    )
}
