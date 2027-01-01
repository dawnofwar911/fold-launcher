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

package app.lawnchair.ui.preferences.destinations

import android.widget.Toast
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.lawnchair.layouts.SeparateLayouts
import app.lawnchair.layouts.SeparateLayoutsMigration
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import com.android.launcher3.R
import kotlinx.coroutines.launch

/**
 * Origami: "Same home screen on both screens" (separate-layouts plan v2, M3), right under "Same
 * settings on both screens" at the top of Settings. On by default (today's home). Off: the
 * inner screen gets its own home screen, one wide page copied from what it shows now
 * ([SeparateLayoutsMigration.turnOn]: snapshot, checked copy, Undo). Back on: both screens show
 * the cover's home again and the inner layout is kept. Foldables only.
 */
@Composable
fun SameHomeScreenSwitch(modifier: Modifier = Modifier) {
    if (!isFoldableDevice) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var separate by remember { mutableStateOf(SeparateLayouts.isOn(context)) }
    var busy by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf(Ask.NONE) }

    fun separateNow(start: SeparateLayoutsMigration.Start) {
        ask = Ask.NONE
        busy = true
        scope.launch {
            when (SeparateLayoutsMigration.turnOn(context, start)) {
                is SeparateLayoutsMigration.Result.Done -> {
                    separate = true
                    ask = Ask.DONE
                }
                is SeparateLayoutsMigration.Result.Failed -> {
                    separate = SeparateLayouts.isOn(context)
                    Toast.makeText(context, R.string.sl_failed, Toast.LENGTH_LONG).show()
                }
            }
            busy = false
        }
    }

    SwitchPreference(
        checked = !separate,
        onCheckedChange = { same ->
            if (!busy) {
                if (!same) {
                    scope.launch {
                        ask = if (SeparateLayoutsMigration.innerRowsKept(context) > 0) Ask.KEPT else Ask.SEPARATE
                    }
                } else {
                    ask = Ask.JOIN
                }
            }
        },
        label = stringResource(R.string.sl_same_home_label),
        description = stringResource(
            when {
                busy -> R.string.sl_busy
                separate -> R.string.sl_same_home_off
                else -> R.string.sl_same_home_on
            },
        ),
        enabled = !busy,
        modifier = modifier,
    )

    when (ask) {
        Ask.NONE -> Unit
        Ask.SEPARATE -> AlertDialog(
            onDismissRequest = { ask = Ask.NONE },
            title = { Text(stringResource(R.string.sl_separate_title)) },
            text = { Text(stringResource(R.string.sl_separate_text)) },
            confirmButton = {
                TextButton(onClick = { separateNow(SeparateLayoutsMigration.Start.FRESH) }) {
                    Text(stringResource(R.string.sl_separate_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { ask = Ask.NONE }) { Text(stringResource(R.string.bplus_cancel)) }
            },
        )
        Ask.KEPT -> AlertDialog(
            onDismissRequest = { ask = Ask.NONE },
            title = { Text(stringResource(R.string.sl_kept_title)) },
            text = { Text(stringResource(R.string.sl_kept_text)) },
            confirmButton = {
                TextButton(onClick = { separateNow(SeparateLayoutsMigration.Start.KEEP) }) {
                    Text(stringResource(R.string.sl_kept_use))
                }
            },
            dismissButton = {
                TextButton(onClick = { separateNow(SeparateLayoutsMigration.Start.FRESH) }) {
                    Text(stringResource(R.string.sl_kept_fresh))
                }
            },
        )
        Ask.DONE -> AlertDialog(
            onDismissRequest = { ask = Ask.NONE },
            text = { Text(stringResource(R.string.sl_done_text)) },
            confirmButton = {
                TextButton(onClick = { ask = Ask.NONE }) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        ask = Ask.NONE
                        busy = true
                        scope.launch {
                            SeparateLayoutsMigration.undo(context)
                            separate = SeparateLayouts.isOn(context)
                            busy = false
                            Toast.makeText(context, R.string.sl_undone, Toast.LENGTH_SHORT).show()
                        }
                    },
                ) { Text(stringResource(R.string.sl_done_undo)) }
            },
        )
        Ask.JOIN -> AlertDialog(
            onDismissRequest = { ask = Ask.NONE },
            title = { Text(stringResource(R.string.sl_join_title)) },
            text = { Text(stringResource(R.string.sl_join_text)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        ask = Ask.NONE
                        SeparateLayoutsMigration.turnOff(context)
                        separate = false
                    },
                ) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = {
                TextButton(onClick = { ask = Ask.NONE }) { Text(stringResource(R.string.bplus_cancel)) }
            },
        )
    }
}

private enum class Ask { NONE, SEPARATE, KEPT, DONE, JOIN }
