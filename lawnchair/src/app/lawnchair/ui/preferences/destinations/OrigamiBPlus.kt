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

import android.content.SharedPreferences
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lawnchair.folderstyle.FoldFolderStyle
import app.lawnchair.preferences.LocalSettingsScreen
import app.lawnchair.preferences.ScreenOnly
import app.lawnchair.preferences.PreferenceAdapter
import app.lawnchair.preferences.ScreenPairsStore
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.preferences.scope.SplitRowRule
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.ui.preferences.components.ScreenOnlyNote
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.components.controls.SliderPreference
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.layout.LocalOrigamiRowDecor
import com.android.launcher3.LauncherPrefs
import com.android.launcher3.R

/*
 * Origami settings B+ (docs/PER_SCREEN_SETTINGS.md, work/settings-redesign-v2/NOTES.md "Decision"):
 *
 * - One master switch, "Same settings on both screens" (on by default; stored inverted as
 *   ScreenScope.KEY_ENABLED). On: one value per row. Off: every per-screen row shows
 *   "Cover x · Inner y" and opens a dialog with the row's own control twice, one per screen.
 * - Turning it off copies the shared values to both screens (nothing moves). Turning it on when
 *   something differs asks which screen to keep and lists what differs; Cancel keeps it off.
 * - Settings follows the screen you're holding: no screen picker, no peek.
 */

/** The master switch, the first row of Settings itself (Settings home). Foldables only. */
@Composable
fun SameOnBothScreensSwitch(modifier: Modifier = Modifier) {
    if (!isFoldableDevice) return
    val context = LocalContext.current
    val ui by ScreenScope.uiState.collectAsState()
    var busy by remember { mutableStateOf(false) }
    var join by remember { mutableStateOf<List<String>?>(null) }
    SwitchPreference(
        checked = !ui.enabled,
        onCheckedChange = { same ->
            if (!busy) {
                if (!same) {
                    // Separate: both screens start with the current values (nothing moves)
                    busy = true
                    ScreenScope.setEnabled(context, true) { busy = false }
                } else {
                    // Dock icons and drawer columns join too (ScreenPairs, like One UI's mirroring)
                    val differing = ScreenScope.differingKeys().filterNot { OrigamiDiffers.isPair(it) } +
                        app.lawnchair.preferences.ScreenPairsStore.differing(context)
                    if (differing.isEmpty()) {
                        busy = true
                        ScreenScope.setEnabled(context, false) { busy = false }
                    } else {
                        // Never a silent overwrite: ask which screen to keep
                        join = differing
                    }
                }
            }
        },
        label = stringResource(R.string.bplus_same_label),
        description = stringResource(if (ui.enabled) R.string.bplus_same_off else R.string.bplus_same_on),
        enabled = !busy,
        modifier = modifier,
    )
    PairsJoinUndoLine()
    TrimUndoLine()
    join?.let { keys ->
        JoinScreensDialog(
            keys = keys,
            onKeep = { keep ->
                join = null
                busy = true
                ScreenScope.joinScreens(context, keep) { ok ->
                    busy = false
                    if (!ok) Toast.makeText(context, R.string.bplus_join_failed, Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { join = null },
        )
    }
}

/** Turning the master switch on while [keys] differ: what differs (both values), Keep cover / Keep inner / Cancel. */
@Composable
private fun JoinScreensDialog(keys: List<String>, onKeep: (ScreenScope.Screen) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val lines = remember(keys) {
        keys.mapNotNull { key ->
            val row = OrigamiSettingsKeys.byKey[key] ?: return@mapNotNull null
            context.getString(row.label) to coverInner(context, key)
        }.distinct()
    }
    val unlabelled = keys.count { it !in OrigamiSettingsKeys.byKey }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.bplus_join_title)) },
        text = {
            Column(modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(
                    text = stringResource(R.string.bplus_join_text),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                for ((label, values) in lines) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    Text(text = values, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (unlabelled > 0) {
                    Text(
                        text = stringResource(R.string.bplus_join_more, unlabelled),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = { onKeep(ScreenScope.Screen.COVER) }) { Text(stringResource(R.string.bplus_keep_cover)) }
                TextButton(onClick = { onKeep(ScreenScope.Screen.INNER) }) { Text(stringResource(R.string.bplus_keep_inner)) }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.bplus_cancel)) }
        },
    )
}

/** "Cover 90% · Inner 100%" for [key], read from storage. */
internal fun coverInner(context: android.content.Context, key: String): String = context.getString(
    R.string.bplus_cover_inner,
    OrigamiDiffers.format(context, key, OrigamiDiffers.valueOf(context, key, ScreenScope.Screen.COVER)),
    OrigamiDiffers.format(context, key, OrigamiDiffers.valueOf(context, key, ScreenScope.Screen.INNER)),
)

/**
 * Changes whenever a stored setting changes (launcher SharedPreferences, Folder style, the
 * DataStore), so summaries read from storage are worked out again.
 */
@Composable
internal fun rememberStoredSettingsVersion(): Int {
    val context = LocalContext.current
    var version by remember { mutableIntStateOf(0) }
    DisposableEffect(context) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> version++ }
        val launcherPrefs = LauncherPrefs.getPrefs(context)
        val folderPrefs = FoldFolderStyle.rawPrefs(context)
        launcherPrefs.registerOnSharedPreferenceChangeListener(listener)
        folderPrefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose {
            launcherPrefs.unregisterOnSharedPreferenceChangeListener(listener)
            folderPrefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }
    val raw by remember(context) { PreferenceManager2.getInstance(context).rawPreferencesFlow() }.collectAsState(initial = null)
    return version * 31 + System.identityHashCode(raw)
}

/**
 * The per-screen settings among [rowKeys] that a row shows split while the screens are separate
 * (never a pair kept per fold state, which isn't affected by the switch).
 */
internal fun splitKeysOf(rowKeys: List<String>): List<String> =
    SplitRowRule.splitKeys(rowKeys, ScreenScope::isPerScreen, OrigamiDiffers::isPair)

/**
 * A row whose settings are per screen, while the screens are separate: its label and
 * "Cover x · Inner y" (always, even when equal); a tap opens [SplitValuesDialog] with the row's
 * own control for each screen, Folder style and colour rows included (P20: they draw their
 * swatches in place and their colour page opens for that half's screen). Only a row that also
 * holds shared settings keeps its control for the screen you're holding, with the two values in
 * a grey line under it.
 */
@Composable
internal fun SplitScreenRow(rowKeys: List<String>, splitKeys: List<String>, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val version = rememberStoredSettingsVersion()
    val first = splitKeys.first()
    val summary = remember(version, first) { coverInner(context, first) }
    val row = OrigamiSettingsKeys.byKey[first]
    val mode = SplitRowRule.mode(
        separate = true,
        splittable = true,
        screenOnly = false,
        rowKeys = rowKeys,
        isPerScreen = ScreenScope::isPerScreen,
        isPair = OrigamiDiffers::isPair,
        // P20: Folder style rows and colour rows are drawn for either screen too (their reads and
        // writes follow LocalSettingsScreen), so every split row opens the two-value dialog
        ownControl = SplitRowRule.DRAWN_FOR_EITHER_SCREEN,
        hasLabel = row != null,
    )
    if (mode != SplitRowRule.Mode.DIALOG || row == null) {
        Column {
            content()
            ScreenOnlyNote(summary + " · " + stringResource(R.string.bplus_fold_to_change))
        }
        return
    }
    var open by remember { mutableStateOf(false) }
    val title = stringResource(row.label)
    ClickablePreference(label = title, subtitle = summary, onClick = { open = true })
    if (open) SplitValuesDialog(title = title, content = content, onDone = { open = false })
}

/** The two values of a split row: its own control once for the cover, once for the inner screen. */
@Composable
private fun SplitValuesDialog(title: String, content: @Composable () -> Unit, onDone: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(title) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                for (screen in listOf(ScreenScope.Screen.COVER, ScreenScope.Screen.INNER)) {
                    Text(
                        text = stringResource(if (screen == ScreenScope.Screen.COVER) R.string.bplus_cover_screen else R.string.bplus_inner_screen),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                    )
                    // The row's adapters read and write this screen's value (LocalSettingsScreen)
                    CompositionLocalProvider(LocalSettingsScreen provides screen, LocalOrigamiRowDecor provides null) {
                        Column(modifier = Modifier.clip(MaterialTheme.shapes.large)) { content() }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDone) { Text(stringResource(R.string.bplus_done)) }
        },
    )
}

/**
 * At the bottom of a page with settings used only on the other screen (hidden here): one grey
 * line, "More Dock settings on the inner screen".
 */
@Composable
internal fun ScreenOnlyMoreLine(page: OrigamiPageId) {
    if (!isFoldableDevice || page.screenOnly != null) return
    val ui by ScreenScope.uiState.collectAsState()
    val other = if (ui.editing == ScreenScope.Screen.COVER) ScreenScope.Screen.INNER else ScreenScope.Screen.COVER
    val hidden = remember(page, other) {
        OrigamiSettingsKeys.rows.any { it.page == page && ScreenOnly.screenOf(it.key) == other } ||
            OrigamiPageId.entries.any { it.parent == page && it.screenOnly == other }
    }
    if (!hidden) return
    ScreenOnlyNote(
        stringResource(
            if (other == ScreenScope.Screen.INNER) R.string.bplus_more_inner else R.string.bplus_more_cover,
            stringResource(page.title),
        ),
    )
}

/**
 * Dock icons / drawer columns ([app.lawnchair.preferences.scope.ScreenPairs]): with "Same settings
 * on both screens" on, one value used on both screens (One UI's Cover screen mirroring); off,
 * "Cover x · Inner y" and a dialog with a slider for each screen. [innerView]: how the inner
 * screen shows a value (the Dock style's minimum). The cover's dock key names the home database,
 * so the one value is a key of its own and turning the switch on never writes the per-screen keys.
 */
@Composable
internal fun ScreenPairRow(
    label: String,
    valueRange: IntRange,
    cover: PreferenceAdapter<Int>,
    inner: PreferenceAdapter<Int>,
    same: PreferenceAdapter<Int>,
    innerMin: Int = valueRange.first,
    description: String? = null,
    innerView: @Composable (PreferenceAdapter<Int>) -> PreferenceAdapter<Int> = { it },
) {
    if (!isFoldableDevice) {
        SliderPreference(label = label, adapter = cover, step = 1, valueRange = valueRange, description = description)
        return
    }
    val ui by ScreenScope.uiState.collectAsState()
    val holdingInner = ui.editing == ScreenScope.Screen.INNER
    if (!ui.enabled) {
        val held = if (holdingInner) inner else cover
        val one = remember(same, held) { OneValueAdapter(same, held) }
        SliderPreference(
            label = label,
            adapter = if (holdingInner) innerView(one) else one,
            step = 1,
            valueRange = (if (holdingInner) innerMin else valueRange.first)..valueRange.last,
            description = description,
        )
        return
    }
    var open by remember { mutableStateOf(false) }
    ClickablePreference(
        label = label,
        subtitle = stringResource(R.string.bplus_cover_inner, cover.state.value.toString(), inner.state.value.toString()),
        onClick = { open = true },
    )
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(label) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    for (isInner in listOf(false, true)) {
                        Text(
                            text = stringResource(if (isInner) R.string.bplus_inner_screen else R.string.bplus_cover_screen),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                        )
                        CompositionLocalProvider(LocalOrigamiRowDecor provides null) {
                            Column(modifier = Modifier.clip(MaterialTheme.shapes.large)) {
                                SliderPreference(
                                    label = label,
                                    adapter = if (isInner) inner else cover,
                                    step = 1,
                                    valueRange = (if (isInner) innerMin else valueRange.first)..valueRange.last,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { open = false }) { Text(stringResource(R.string.bplus_done)) }
            },
        )
    }
}

/** The one value while it is set, else the held screen's own (until a value is chosen). */
private class OneValueAdapter(
    private val same: PreferenceAdapter<Int>,
    private val held: PreferenceAdapter<Int>,
) : PreferenceAdapter<Int> {
    override val state = derivedStateOf { same.state.value.takeIf { it > 0 } ?: held.state.value }

    override fun onChange(newValue: Int) {
        same.onChange(newValue)
    }
}

/**
 * After dock icons and drawer columns were joined into one value for both screens (the update's
 * migration or the turn-on dialog): one grey line with Undo, which puts the previous values back.
 */
@Composable
internal fun PairsJoinUndoLine() {
    val context = LocalContext.current
    val version = rememberStoredSettingsVersion()
    val pending = remember(version) { ScreenPairsStore.pendingUndo(context) }
    if (pending == null) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = stringResource(R.string.bplus_pairs_joined),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { ScreenPairsStore.dismissUndo(context) }) { Text(stringResource(R.string.bplus_pairs_keep)) }
        TextButton(onClick = { ScreenPairsStore.undo(context) }) { Text(stringResource(R.string.bplus_pairs_undo)) }
    }
}

/**
 * After the per-screen trim made look and behaviour rows one value for both screens: one grey line
 * with Undo (each of those rows takes the other screen's value instead), shown until OK or Undo.
 */
@Composable
internal fun TrimUndoLine() {
    val context = LocalContext.current
    val version = rememberStoredSettingsVersion()
    val rows = remember(version) { app.lawnchair.preferences.PerScreenTrimMigration.pendingUndoRows(context) }
    if (rows <= 0) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = pluralStringResource(R.plurals.bplus_trim_joined, rows, rows),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { app.lawnchair.preferences.PerScreenTrimMigration.dismissUndo(context) }) { Text(stringResource(R.string.bplus_pairs_keep)) }
        TextButton(onClick = { app.lawnchair.preferences.PerScreenTrimMigration.undo(context) }) { Text(stringResource(R.string.bplus_pairs_undo)) }
    }
}
