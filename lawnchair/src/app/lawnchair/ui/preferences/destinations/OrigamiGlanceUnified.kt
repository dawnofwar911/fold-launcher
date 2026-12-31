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

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences.preferenceManager
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.smartspace.glance.GlancePlacement
import app.lawnchair.smartspace.glance.settings.EgGlanceSettingsClient
import app.lawnchair.smartspace.glance.settings.GlanceHostSettings
import app.lawnchair.smartspace.glance.settings.GlanceSettingsContract as C
import app.lawnchair.smartspace.glance.settings.GlanceSettingsModel
import app.lawnchair.smartspace.glance.settings.GlanceSettingsModel.Fit
import app.lawnchair.smartspace.glance.settings.GlanceSettingsModel.HostSize
import app.lawnchair.smartspace.glance.settings.GlanceSettingsWrites
import app.lawnchair.smartspace.glance.settings.GlanceSizeDraft
import app.lawnchair.smartspace.glance.settings.GlanceSizeSheetRequest
import app.lawnchair.smartspace.glance.settings.MakeBiggerDialog
import app.lawnchair.smartspace.glance.wide.GlanceHostSpace
import app.lawnchair.ui.ModalBottomSheetContent
import app.lawnchair.ui.preferences.LocalNavController
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.components.layout.PreferenceTemplate
import app.lawnchair.ui.util.bottomSheetHandler
import com.android.launcher3.R
import kotlin.concurrent.thread
import kotlinx.coroutines.launch

/*
 * Origami: glance-settings v1 (docs/contracts/glance-settings-v1.md). While Origami hosts Enhanced
 * Glance, Glance & Feed is the one place for the Glance: Origami's size and look (the Glance size
 * sheet, both screens side by side with "Both screens" / "Inner screen only" tags and no differs
 * dots) and Enhanced Glance's layout options, drawn here from EG's typed schema, each marked when it
 * won't fit the Glance with a one-tap "Make Glance bigger" (always confirmed; Undo on home).
 * An Enhanced Glance without glance-settings v1 gets today's link to its own settings instead.
 */

/** A small tag saying which screen a Glance setting applies to: null = both screens. */
@Composable
fun ScreenTag(screen: ScreenScope.Screen?, modifier: Modifier = Modifier) {
    val res = if (screen == null) {
        R.string.glance_tag_both
    } else if (screen == ScreenScope.Screen.INNER) {
        R.string.glance_tag_inner
    } else {
        R.string.glance_tag_cover
    }
    // B+ quiet styling: grey text, no coloured tag
    Text(
        text = stringResource(res),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

private fun screenOfTag(tag: String): ScreenScope.Screen? = when (tag) {
    C.SCREEN_INNER -> ScreenScope.Screen.INNER
    C.SCREEN_COVER -> ScreenScope.Screen.COVER
    else -> null
}

@Composable
private fun TitleWithTag(title: String, screen: ScreenScope.Screen?, showTag: Boolean = true) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text = title, modifier = Modifier.weight(1f, fill = false))
        if (showTag) ScreenTag(screen)
    }
}

/** "Inner: Full width · 3 rows · Cover: 3 rows · Plate on" */
@Composable
private fun glanceSizeSummary(rows: Int, width: String, placement: GlancePlacement, plate: Boolean): String {
    val rowsText = if (rows <= 1) stringResource(R.string.glance_size_one_row) else stringResource(R.string.glance_size_rows, rows)
    if (placement == GlancePlacement.FREE) return stringResource(R.string.glance_size_free)
    val widthText = stringResource(if (width == GlancePlacement.WIDTH_FULL) R.string.glance_size_width_full else R.string.glance_size_width_normal)
    val parts = mutableListOf(
        stringResource(R.string.glance_size_summary_inner, widthText, rowsText),
        stringResource(R.string.glance_size_summary_cover, rowsText),
    )
    if (plate && rows >= 2) parts += stringResource(R.string.glance_size_summary_plate)
    return parts.joinToString(" · ")
}

/** Glance & Feed › Glance size: one row, opening the size sheet (also from EG's "Change in Origami"). */
@Composable
internal fun OrigamiGlanceSizeRow() {
    val prefs2 = preferenceManager2()
    val rows = prefs2.glanceHeight.getAdapter().state.value
    val width = prefs2.glanceWidth.getAdapter().state.value
    val placement = prefs2.glancePlacement.getAdapter().state.value
    val plate = preferenceManager().glanceBoldPlate.getAdapter().state.value
    // B+ stage 3: an ordinary page with a Now / After preview and Apply (no sheet)
    val navController = LocalNavController.current
    val open = { navController.navigate(OrigamiPageId.GLANCE_SIZE.route) }
    // B+ stage 3: "Change in Origami" and Enhanced Glance's request open the page itself
    // (GlanceSizeSheetRequest.pageIntent); Origami's own "Make Glance bigger" navigates to it
    PreferenceTemplate(
        title = { androidx.compose.material3.Text(text = stringResource(R.string.glance_size)) },
        description = { androidx.compose.material3.Text(text = glanceSizeSummary(rows, width, placement, plate)) },
        onClick = { open() },
    )
}

@Composable
private fun SizeCard(
    title: String,
    modifier: Modifier,
    tag: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text = title, style = MaterialTheme.typography.titleSmall)
                tag?.invoke()
            }
            content()
        }
    }
}

@Composable
private fun <T> Chips(options: List<Pair<T, String>>, selected: T, enabled: Boolean = true, onSelect: (T) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (value, label) ->
            FilterChip(
                selected = value == selected,
                onClick = { onSelect(value) },
                label = { Text(label) },
                enabled = enabled,
            )
        }
    }
}

/**
 * Glance & Feed › Glance size (B+ stage 3, mockup work/settings-redesign-v2/04): Height (both
 * screens) and, on the inner screen, Width are picked first and shown as Now / After; nothing is
 * saved and nothing on home moves until Apply ([GlanceSizeDraft]). Cancel, back or leaving the page
 * changes nothing. The plate and frosted glass apply at once. Quiet: grey scope words, the one
 * accent for what is chosen.
 */
@Composable
internal fun OrigamiGlanceSizePage() {
    val context = LocalContext.current
    val prefs2 = preferenceManager2()
    val prefs = preferenceManager()
    val height = prefs2.glanceHeight.getAdapter()
    val width = prefs2.glanceWidth.getAdapter()
    val placement = prefs2.glancePlacement.getAdapter().state.value
    val plate = prefs.glanceBoldPlate.getAdapter()
    val frosted = prefs.glanceBoldPlateFrosted.getAdapter()
    val columns = prefs.workspaceColumns.getAdapter().state.value
    val gridRows = prefs.workspaceRows.getAdapter().state.value
    val ui by ScreenScope.uiState.collectAsState()
    val inner = ui.editing == ScreenScope.Screen.INNER
    val prefs2Now = remember(context) { PreferenceManager2.getInstance(context) }
    // A resize asked for elsewhere ("Make Glance bigger"): its size is picked, never applied yet
    val asked = remember { GlanceSizeSheetRequest.take() }
    var pickedRows by remember { mutableStateOf(asked.rows) }
    var pickedWidth by remember { mutableStateOf(asked.width) }
    var egChoice by remember { mutableStateOf(asked.egKey?.let { k -> asked.egValue?.let { v -> k to v } }) }
    val scope = rememberCoroutineScope()
    val draft = GlanceSizeDraft.of(
        storedRows = height.state.value.coerceIn(1, GlanceSettingsModel.MAX_ROWS),
        storedWidth = width.state.value,
        pickedRows = pickedRows,
        pickedWidth = pickedWidth,
    )
    val free = placement == GlancePlacement.FREE
    // Width is an inner-screen setting: hidden on the cover (B+)
    val showWidth = app.lawnchair.preferences.ScreenOnly.shown("glance_width", ui)
    // Enhanced Glance shows the plate read-only: tell it when it changes (rows / width are watched)
    var lastLook by remember { mutableStateOf(plate.state.value to frosted.state.value) }
    LaunchedEffect(plate.state.value, frosted.state.value) {
        val now = plate.state.value to frosted.state.value
        if (now != lastLook) {
            lastLook = now
            android.util.Log.i("FoldGlance", "settings: size page look plate ${now.first}, frosted ${now.second}")
            GlanceHostSpace.hostSettingsChanged(context)
        }
    }
    val rowOptions = (1..GlanceSettingsModel.MAX_ROWS).map { it to it.toString() }
    val widthOptions = listOf(
        GlancePlacement.WIDTH_NORMAL to stringResource(R.string.glance_size_width_normal),
        GlancePlacement.WIDTH_FULL to stringResource(R.string.glance_size_width_full),
    )
    if (free) {
        PreferenceGroup {
            Text(
                text = stringResource(R.string.glance_size_free),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(16.dp),
            )
        }
    } else {
        PreferenceGroup {
            SizeChoice(title = stringResource(R.string.glance_size_height), scope = ScreenTagText(null)) {
                Chips(rowOptions, draft.rows) { v ->
                    android.util.Log.i("FoldGlance", "settings: size page pick height $v (stored ${draft.storedRows})")
                    pickedRows = v
                }
            }
            if (showWidth) {
                SizeChoice(title = stringResource(R.string.glance_size_width), scope = ScreenTagText(ScreenScope.Screen.INNER)) {
                    Chips(widthOptions, draft.width) { v ->
                        android.util.Log.i("FoldGlance", "settings: size page pick width $v (stored ${draft.storedWidth})")
                        pickedWidth = v
                    }
                }
            }
        }
        if (draft.changed && asked.reason != null) {
            Text(
                text = stringResource(R.string.glance_bigger_needs, asked.reason),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
            )
        }
        if (draft.changed) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                GlancePreviewFrame(
                    label = stringResource(R.string.bplus_glance_now),
                    glanceRows = draft.storedRows,
                    fullWidth = draft.storedWidth == GlancePlacement.WIDTH_FULL,
                    inner = inner,
                    columns = columns,
                    rows = gridRows,
                    highlight = false,
                    modifier = Modifier.weight(1f),
                )
                GlancePreviewFrame(
                    label = stringResource(R.string.bplus_glance_after),
                    glanceRows = draft.rows,
                    fullWidth = draft.width == GlancePlacement.WIDTH_FULL,
                    inner = inner,
                    columns = columns,
                    rows = gridRows,
                    highlight = true,
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                text = stringResource(
                    when (draft.move) {
                        GlanceSizeDraft.Move.DOWN -> R.string.bplus_glance_moves_down
                        GlanceSizeDraft.Move.UP -> R.string.bplus_glance_moves_up
                        else -> R.string.bplus_glance_width_only
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                TextButton(onClick = {
                    android.util.Log.i("FoldGlance", "settings: size page cancel (kept ${draft.storedRows} rows ${draft.storedWidth})")
                    pickedRows = null
                    pickedWidth = null
                    egChoice = null
                }) { Text(stringResource(R.string.bplus_cancel)) }
                androidx.compose.material3.Button(onClick = {
                    val r = draft.rowsToSave()
                    val w = draft.widthToSave()
                    android.util.Log.i("FoldGlance", "settings: size page apply ${draft.storedRows} rows ${draft.storedWidth} -> ${r ?: draft.storedRows} rows ${w ?: draft.storedWidth}")
                    // Saved outside the page's composition with a deadline, logged, and it says so if it fails
                    GlanceSettingsWrites.write(context, "glance size ${r ?: draft.storedRows} rows ${w ?: draft.storedWidth}") {
                        if (w != null) prefs2Now.glanceWidth.set(w)
                        if (r != null) prefs2Now.glanceHeight.set(r)
                    }
                    // An Enhanced Glance layout that needed the bigger size: chosen now it fits
                    egChoice?.let { (key, value) ->
                        val app = context.applicationContext
                        scope.launch { EgGlanceSettingsClient.set(app, key, value) }
                        egChoice = null
                    }
                    // The picks stay until the saved values catch up (then nothing is left to apply)
                }) { Text(stringResource(R.string.bplus_glance_apply)) }
            }
        }
    }
    PreferenceGroup(heading = stringResource(R.string.glance_size_look)) {
        SwitchPreference(
            adapter = plate,
            label = stringResource(id = R.string.glance_bold_plate),
            description = if (draft.storedRows >= 2) {
                stringResource(id = R.string.glance_bold_plate_description)
            } else {
                stringResource(id = R.string.glance_size_plate_needs_rows)
            },
            enabled = draft.storedRows >= 2,
        )
        if (plate.state.value && draft.storedRows >= 2) {
            SwitchPreference(
                adapter = frosted,
                label = stringResource(id = R.string.glance_bold_plate_frosted),
                description = stringResource(id = R.string.glance_bold_plate_frosted_description),
            )
        }
    }
    // The fallback to home's Undo snackbar: while the last resize's snapshot is kept
    var canUndo by remember { mutableStateOf(app.lawnchair.smartspace.glance.GlanceReflowUndo.hasSnapshot(context)) }
    LifecycleResumeEffect(Unit) {
        canUndo = app.lawnchair.smartspace.glance.GlanceReflowUndo.hasSnapshot(context)
        onPauseOrDispose { }
    }
    if (canUndo) {
        PreferenceGroup {
            ClickablePreference(
                label = stringResource(R.string.bplus_glance_undo_last),
                subtitle = stringResource(R.string.bplus_glance_undo_last_summary),
            ) {
                android.util.Log.i("FoldGlance", "settings: size page Undo last Glance resize")
                val appContext = context.applicationContext
                thread(name = "glance-undo") { app.lawnchair.smartspace.glance.GlanceReflowUndo.undo(appContext) }
                canUndo = false
            }
        }
    }
    Text(
        text = stringResource(R.string.glance_size_footnote),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
    )
}

/** "Both screens" / "Inner screen" in grey, right of a choice's title. */
@Composable
private fun ScreenTagText(screen: ScreenScope.Screen?): String = stringResource(
    when (screen) {
        null -> R.string.glance_tag_both
        ScreenScope.Screen.INNER -> R.string.bplus_inner_screen
        ScreenScope.Screen.COVER -> R.string.bplus_cover_screen
    },
)

/** One choice on the size page: its title, the screens it applies to in grey, then its chips. */
@Composable
private fun SizeChoice(title: String, scope: String, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Text(text = scope, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        content()
    }
}

/**
 * A small drawing of home on this screen: the Glance [glanceRows] tall (on the inner screen one
 * page wide, or both with [fullWidth]) and the app grid under it. [highlight]: the After frame,
 * its Glance outlined in the accent.
 */
@Composable
private fun GlancePreviewFrame(
    label: String,
    glanceRows: Int,
    fullWidth: Boolean,
    inner: Boolean,
    columns: Int,
    rows: Int,
    highlight: Boolean,
    modifier: Modifier = Modifier,
) {
    val frame = MaterialTheme.colorScheme.surfaceContainerHigh
    val glance = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f)
    val dot = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
    val accent = MaterialTheme.colorScheme.primary
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        androidx.compose.foundation.Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(if (inner) 0.9f else 0.55f),
        ) {
            val pad = size.width * 0.07f
            val corner = androidx.compose.ui.geometry.CornerRadius(size.width * 0.08f)
            drawRoundRect(color = frame, cornerRadius = corner)
            val cols = (if (inner) columns * 2 else columns).coerceIn(2, 16)
            val gridTop = pad
            val cellW = (size.width - pad * 2) / cols
            val cellH = (size.height - pad * 2) / rows.coerceIn(3, 12)
            val g = glanceRows.coerceIn(1, 3)
            val glanceW = if (!inner || fullWidth) size.width - pad * 2 else (size.width - pad * 2) / 2f
            val glanceTop = androidx.compose.ui.geometry.Offset(pad, gridTop)
            val glanceSize = androidx.compose.ui.geometry.Size(glanceW, cellH * g - cellH * 0.15f)
            val glanceCorner = androidx.compose.ui.geometry.CornerRadius(cellH * 0.3f)
            drawRoundRect(color = glance, topLeft = glanceTop, size = glanceSize, cornerRadius = glanceCorner)
            if (highlight) {
                drawRoundRect(
                    color = accent,
                    topLeft = glanceTop,
                    size = glanceSize,
                    cornerRadius = glanceCorner,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = size.width * 0.012f),
                )
            }
            val radius = minOf(cellW, cellH) * 0.28f
            val visibleRows = rows.coerceIn(3, 12)
            // Apps under the Glance: on the inner screen's other page they start at the top when the Glance is one page wide
            for (r in 0 until visibleRows) {
                for (c in 0 until cols) {
                    val onGlancePage = !inner || fullWidth || c < cols / 2
                    if (onGlancePage && r < g) continue
                    val cx = pad + cellW * (c + 0.5f)
                    val cy = gridTop + cellH * (r + 0.5f)
                    if (cy + radius > size.height - pad) continue
                    drawCircle(color = dot, radius = radius, center = androidx.compose.ui.geometry.Offset(cx, cy))
                }
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/** Origami installed and set up, but another app is home (state d): say where the settings apply. */
@Composable
internal fun OrigamiGlanceNotHomeNote() {
    val context = LocalContext.current
    var home by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        home = GlanceHostSettings.isDefaultHome(context)
        onPauseOrDispose { }
    }
    if (!home) {
        PreferenceTemplate(
            title = { Text(text = stringResource(R.string.glance_not_home_title)) },
            description = { Text(text = stringResource(R.string.glance_not_home_summary)) },
        )
    }
}

private fun fitText(context: Context, fit: Fit): String? = when (fit) {
    is Fit.Fits -> null
    is Fit.WideOff -> context.getString(R.string.glance_fit_wide_off)
    is Fit.CantFit -> context.getString(if (fit.why == GlanceSettingsModel.WHY_FREE) R.string.glance_fit_free else R.string.glance_fit_too_big)
    is Fit.NeedsBigger -> when {
        fit.rowsChange && fit.widthChange -> context.getString(R.string.glance_fit_needs_both, fit.to.rows)
        fit.widthChange -> context.getString(R.string.glance_fit_needs_width)
        else -> context.getString(R.string.glance_fit_needs_rows, fit.to.rows)
    }
}

/**
 * Glance & Feed › Layout, while Enhanced Glance is the source: Origami's "Wide layouts on the
 * inner screen" switch, then Enhanced Glance's own layout options from its glance-settings v1
 * schema (wide layout, tiles, pinned cards...), each option marked when it won't fit the Glance as
 * it is. Without glance-settings v1 (an older Enhanced Glance): a link to its settings.
 */
@Composable
internal fun OrigamiEgLayoutGroup() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by EgGlanceSettingsClient.state.collectAsState()
    val snapshot by GlanceHostSpace.snapshot.collectAsState()
    LifecycleResumeEffect(Unit) {
        val job = scope.launch { EgGlanceSettingsClient.refresh(context) }
        onPauseOrDispose { job.cancel() }
    }
    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                scope.launch { EgGlanceSettingsClient.refresh(context) }
            }
        }
        runCatching {
            ContextCompat.registerReceiver(context, receiver, IntentFilter(C.ACTION_SETTINGS_CHANGED), ContextCompat.RECEIVER_EXPORTED)
        }
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    val prefs2 = preferenceManager2()
    val wide = prefs2.glanceWideInner.getAdapter()
    val rows = prefs2.glanceHeight.getAdapter().state.value
    val widthNow = prefs2.glanceWidth.getAdapter().state.value
    val placement = prefs2.glancePlacement.getAdapter().state.value
    val size = HostSize(
        rows.coerceIn(1, GlanceSettingsModel.MAX_ROWS),
        if (widthNow == GlancePlacement.WIDTH_FULL) C.WIDTH_FULL else C.WIDTH_NORMAL,
        placement.toString(),
    )
    val measured = remember(snapshot) { GlanceHostSettings.measuredInner() }
    // "Make Glance bigger": the size to offer, the option it is for (picked too on confirm)
    var offer by remember { mutableStateOf<Triple<HostSize, GlanceSettingsModel.Item, GlanceSettingsModel.Option>?>(null) }

    val ready = state as? EgGlanceSettingsClient.State.Ready
    val sections = ready?.schema?.sections.orEmpty()
    val layoutSection = sections.firstOrNull { it.id == C.SECTION_LAYOUT }
    PreferenceGroup(heading = stringResource(R.string.glance_section_layout)) {
        OrigamiAnchor("glance_wide", icon = Icons.Outlined.OpenInFull, keys = emptyList()) {
            PreferenceTemplate(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(text = stringResource(R.string.glance_wide_inner), modifier = Modifier.weight(1f, fill = false))
                        ScreenTag(screen = ScreenScope.Screen.INNER)
                    }
                },
                description = { Text(text = stringResource(R.string.glance_wide_inner_description)) },
                endWidget = { Switch(checked = wide.state.value, onCheckedChange = { wide.onChange(it) }) },
                onClick = { wide.onChange(!wide.state.value) },
            )
        }
        if (ready == null) {
            OrigamiAnchor("eg_layout_link", icon = Icons.Outlined.Tune, keys = emptyList()) {
                ClickablePreference(
                    label = stringResource(R.string.glance_layout_fallback_title),
                    subtitle = stringResource(R.string.glance_layout_fallback_summary),
                ) { EgGlanceSettingsClient.open(context, C.SECTION_LAYOUT) }
            }
        }
        layoutSection?.items?.forEach { item ->
            EgItem(item, size, measured, wide.state.value, onOffer = { to, opt -> offer = Triple(to, item, opt) })
        }
    }
    sections.filter { it !== layoutSection }.forEach { section ->
        PreferenceGroup(heading = section.title, description = section.summary) {
            section.items.forEach { item ->
                EgItem(item, size, measured, wide.state.value, onOffer = { to, opt -> offer = Triple(to, item, opt) })
            }
        }
    }
    // B+ stage 3: "Make Glance bigger" opens the Glance size page with the size picked (Now / After,
    // Cancel / Apply); the layout choice is set once Apply lands
    val navController = LocalNavController.current
    offer?.let { (to, item, option) ->
        LaunchedEffect(to, item.key, option.value) {
            GlanceSizeSheetRequest.ask(
                rows = to.rows,
                width = to.width,
                reason = option.title,
                egKey = item.key.takeIf { item.value != option.value },
                egValue = option.value.takeIf { item.value != option.value },
            )
            offer = null
            navController.navigate(OrigamiPageId.GLANCE_SIZE.route)
        }
    }
}

/** One of Enhanced Glance's schema items, drawn natively. */
@Composable
private fun EgItem(
    item: GlanceSettingsModel.Item,
    size: HostSize,
    measured: GlanceSettingsModel.Measured?,
    wideAllowed: Boolean,
    onOffer: (HostSize, GlanceSettingsModel.Option) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tag = screenOfTag(item.screen)
    when (item.type) {
        C.TYPE_CHOICE -> {
            val shown = GlanceSettingsModel.shownNow(item, size, measured, wideAllowed)
            PreferenceTemplate(
                title = { TitleWithTag(item.title, tag) },
                description = summaryOf(item.summary),
                enabled = item.enabled,
            )
            item.options.forEach { option ->
                val fit = GlanceSettingsModel.fit(option, size, measured, wideAllowed)
                val chosen = item.value == option.value
                val note = fitText(context, fit)
                val showing = if (chosen && fit != Fit.Fits) {
                    if (shown != null && shown.value != option.value) {
                        context.getString(R.string.glance_fit_showing, shown.title)
                    } else {
                        context.getString(R.string.glance_fit_showing_card)
                    }
                } else {
                    null
                }
                val lines = listOfNotNull(option.summary, note, showing)
                val bigger = (fit as? Fit.NeedsBigger)?.let { nb -> biggerButton(item.enabled) { onOffer(nb.to, option) } }
                PreferenceTemplate(
                    title = { Text(text = option.title) },
                    description = summaryOf(lines.takeIf { it.isNotEmpty() }?.joinToString("\n")),
                    startWidget = { RadioButton(selected = chosen, onClick = null) },
                    endWidget = bigger,
                    enabled = item.enabled,
                    onClick = {
                        if (!chosen) scope.launch { EgGlanceSettingsClient.set(context, item.key, option.value) }
                    },
                )
            }
        }
        C.TYPE_SWITCH -> {
            val on = item.value as? Boolean ?: false
            PreferenceTemplate(
                title = { TitleWithTag(item.title, tag, showTag = tag != null) },
                description = summaryOf(item.summary),
                endWidget = {
                    Switch(
                        checked = on,
                        onCheckedChange = { v -> scope.launch { EgGlanceSettingsClient.set(context, item.key, v) } },
                        enabled = item.enabled,
                    )
                },
                enabled = item.enabled,
                onClick = { scope.launch { EgGlanceSettingsClient.set(context, item.key, !on) } },
            )
        }
        C.TYPE_LINK -> ClickablePreference(label = item.title, subtitle = item.summary) {
            EgGlanceSettingsClient.open(context, item.target)
        }
        else -> PreferenceTemplate(
            title = { Text(text = item.title) },
            description = summaryOf(item.summary),
        )
    }
}

/** The "Make Glance bigger" button for a row's end slot. */
private fun biggerButton(enabled: Boolean, onClick: () -> Unit): @Composable () -> Unit {
    return {
        TextButton(onClick = onClick, enabled = enabled) {
            Text(text = stringResource(R.string.glance_make_bigger))
        }
    }
}

/** A row's description slot for [text], or none. */
private fun summaryOf(text: String?): (@Composable () -> Unit)? {
    if (text == null) return null
    return { Text(text = text) }
}
