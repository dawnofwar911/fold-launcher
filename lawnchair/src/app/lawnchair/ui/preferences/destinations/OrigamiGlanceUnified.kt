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
import androidx.compose.material.icons.outlined.VerticalAlignTop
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
import app.lawnchair.preferences2.firstCached
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.preferences.scope.GlanceHeightSplit
import app.lawnchair.smartspace.glance.GlanceHeights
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

/** Settings redesign stage E: "Every page · 2 rows · Full width" (placement first; Move anywhere alone). */
@Composable
private fun glanceSizeSummary(rows: Int, width: String, placement: GlancePlacement, heights: GlanceHeightSplit.Heights? = null): String {
    val where = stringResource(placement.labelResId)
    if (placement == GlancePlacement.FREE) return where
    // Origami (1 Jan 2027): "Cover 1 · Inner 2 rows" while the screens keep a height each and differ
    val rowsText = if (heights != null && heights.cover != heights.inner) {
        stringResource(R.string.glance_size_rows_per_screen, heights.cover, heights.inner)
    } else if (rows <= 1) stringResource(R.string.glance_size_one_row) else stringResource(R.string.glance_size_rows, rows)
    val widthText = stringResource(if (width == GlancePlacement.WIDTH_FULL) R.string.glance_size_width_full else R.string.glance_size_width_normal)
    return listOf(where, rowsText, widthText).joinToString(" · ")
}

/** Glance & Feed › Glance size: one row, opening the size sheet (also from EG's "Change in Origami"). */
@Composable
internal fun OrigamiGlanceSizeRow() {
    val prefs2 = preferenceManager2()
    val rows = prefs2.glanceHeight.getAdapter().state.value
    val width = prefs2.glanceWidth.getAdapter().state.value
    val placement = prefs2.glancePlacement.getAdapter().state.value
    val heights = rememberGlanceHeights()
    // B+ stage 3: an ordinary page with a Now / After preview and Apply (no sheet)
    val navController = LocalNavController.current
    val open = { navController.navigate(OrigamiPageId.GLANCE_SIZE.route) }
    // B+ stage 3: "Change in Origami" and Enhanced Glance's request open the page itself
    // (GlanceSizeSheetRequest.pageIntent); Origami's own "Make Glance bigger" navigates to it
    PreferenceTemplate(
        title = { androidx.compose.material3.Text(text = stringResource(R.string.origami_glance_size_and_position)) },
        description = { androidx.compose.material3.Text(text = glanceSizeSummary(rows, width, placement, heights.takeIf { GlanceHeights.separate() })) },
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
 * screens) and Width (inner screen; on the cover too, tagged) are picked first and shown as Now / After; nothing is
 * saved and nothing on home moves until Apply ([GlanceSizeDraft]). Cancel, back or leaving the page
 * changes nothing. The plate and frosted glass apply at once, per screen. Quiet: grey scope words, the one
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
    // Origami (1 Jan 2027): the height is per screen while the screens keep their own settings
    // (GlanceHeightSplit): "Cover x · Inner y", a Cover / Inner choice for the one being changed
    // (the screen you're holding first), each applied to its own screen
    val heights = rememberGlanceHeights()
    val perScreen = ui.enabled && GlanceHeights.separate()
    var heightScreen by remember { mutableStateOf(if (inner) ScreenScope.Screen.INNER else ScreenScope.Screen.COVER) }
    val heightInner = perScreen && heightScreen == ScreenScope.Screen.INNER
    val storedHeight = if (!perScreen) height.state.value else if (heightInner) heights.inner else heights.cover
    // A resize asked for elsewhere ("Make Glance bigger"): its size is picked, never applied yet
    val asked = remember { GlanceSizeSheetRequest.take() }
    var pickedRows by remember { mutableStateOf(asked.rows) }
    var pickedWidth by remember { mutableStateOf(asked.width) }
    var egChoice by remember { mutableStateOf(asked.egKey?.let { k -> asked.egValue?.let { v -> k to v } }) }
    val scope = rememberCoroutineScope()
    val draft = GlanceSizeDraft.of(
        storedRows = storedHeight.coerceIn(1, GlanceSettingsModel.MAX_ROWS),
        storedWidth = width.state.value,
        pickedRows = pickedRows,
        pickedWidth = pickedWidth,
    )
    val free = placement == GlancePlacement.FREE
    // Width is an inner-screen setting: shown on the cover too, tagged "Inner screen" (1 Jan 2027)
    val showWidth = app.lawnchair.preferences.ScreenOnly.shown("glance_width", ui)
    // The Now / After drawing shows the inner screen when a width change is picked on the cover
    // (width only shows there)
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
    // Settings redesign stage E (P13): Placement is on this page (it changes what size means)
    PreferenceGroup(heading = stringResource(R.string.origami_glance_position)) {
        // Search lands here (one shared value, never split)
        OrigamiAnchor("glance_placement", icon = Icons.Outlined.VerticalAlignTop, keys = emptyList()) { GlancePlacementPreference() }
    }
    if (free) {
        PreferenceGroup {
            Text(
                text = stringResource(R.string.glance_size_free),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(16.dp),
            )
        }
    } else {
        PreferenceGroup(heading = stringResource(R.string.origami_glance_size_section)) {
            SizeChoice(
                title = stringResource(R.string.glance_size_height),
                scope = if (perScreen) {
                    stringResource(R.string.bplus_cover_inner, heights.cover.toString(), heights.inner.toString())
                } else {
                    ScreenTagText(null)
                },
            ) {
                if (perScreen) {
                    Chips(
                        listOf(
                            ScreenScope.Screen.COVER to stringResource(R.string.bplus_cover_screen),
                            ScreenScope.Screen.INNER to stringResource(R.string.bplus_inner_screen),
                        ),
                        heightScreen,
                    ) { screen ->
                        if (screen != heightScreen) {
                            android.util.Log.i("FoldGlance", "settings: size page height for $screen")
                            heightScreen = screen
                            pickedRows = null
                        }
                    }
                }
                Chips(rowOptions, draft.rows) { v ->
                    android.util.Log.i("FoldGlance", "settings: size page pick height $v${if (perScreen) " on $heightScreen" else ""} (stored ${draft.storedRows})")
                    pickedRows = v
                }
            }
            if (showWidth) {
                SizeChoice(title = stringResource(R.string.glance_size_width), scope = ScreenTagText(ScreenScope.Screen.INNER)) {
                    Chips(widthOptions, draft.width) { v ->
                        android.util.Log.i("FoldGlance", "settings: size page pick width $v (stored ${draft.storedWidth})")
                        pickedWidth = v
                    }
                    // Q2 (Alex 31 Dec): Full width is also "Enhanced Glance may use its wide layouts"
                    Text(
                        text = stringResource(R.string.origami_glance_full_width_wide),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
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
            val previewInner = if (perScreen) {
                heightInner || (isFoldableDevice && draft.width != draft.storedWidth)
            } else {
                inner || (isFoldableDevice && draft.width != draft.storedWidth)
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                GlancePreviewFrame(
                    label = stringResource(R.string.bplus_glance_now),
                    glanceRows = draft.storedRows,
                    fullWidth = draft.storedWidth == GlancePlacement.WIDTH_FULL,
                    inner = previewInner,
                    columns = columns,
                    rows = gridRows,
                    highlight = false,
                    modifier = Modifier.weight(1f),
                )
                GlancePreviewFrame(
                    label = stringResource(R.string.bplus_glance_after),
                    glanceRows = draft.rows,
                    fullWidth = draft.width == GlancePlacement.WIDTH_FULL,
                    inner = previewInner,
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
                        if (w != null) {
                            // Wide layouts follow Width (Full width = wide layouts), written with it
                            app.lawnchair.smartspace.glance.GlanceWideFollowsWidth.target(w, placement.toString(), prefs2Now.glanceWideInner.firstCached(prefs2Now))
                                ?.let { prefs2Now.glanceWideInner.set(it) }
                            prefs2Now.glanceWidth.set(w)
                        }
                        if (r != null) {
                            if (perScreen) {
                                // The chosen screen's own height (reloads home for its layout)
                                GlanceHeights.write(
                                    context,
                                    cover = r.takeIf { !heightInner },
                                    inner = r.takeIf { heightInner },
                                    why = "settings",
                                )
                            } else {
                                prefs2Now.glanceHeight.set(r)
                            }
                        }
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
    // The backdrop needs a 2-row Glance: on either screen while each keeps its own height
    val plateRows = if (perScreen) maxOf(heights.cover, heights.inner) else draft.storedRows
    PreferenceGroup(heading = stringResource(R.string.glance_size_look)) {
        // The backdrop is kept per screen (GlancePlateSplit): with separate screens each row shows
        // both values and sets each screen's (its adapters are made inside, for the screen drawn)
        OrigamiAnchor("glance_plate", keys = listOf("pref_foldGlanceBoldPlate")) {
            SwitchPreference(
                adapter = prefs.glanceBoldPlate.getAdapter(),
                label = stringResource(id = R.string.glance_bold_plate),
                description = if (plateRows >= 2) {
                    stringResource(id = R.string.glance_bold_plate_description)
                } else {
                    stringResource(id = R.string.glance_size_plate_needs_rows)
                },
                enabled = plateRows >= 2,
            )
        }
        if (plateRows >= 2 && (plate.state.value || ui.enabled)) {
            OrigamiAnchor("glance_plate_frosted", keys = listOf("pref_foldGlanceBoldPlateFrosted")) {
                SwitchPreference(
                    adapter = prefs.glanceBoldPlateFrosted.getAdapter(),
                    label = stringResource(id = R.string.glance_bold_plate_frosted),
                    description = stringResource(id = R.string.glance_bold_plate_frosted_description),
                )
            }
        }
    }
    // Undo after any resize (Settings, Enhanced Glance's request, handles on home): here, under the size
    GlanceResizeUndoGroup()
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

/**
 * Each screen's stored Glance height ([GlanceHeightSplit]), kept up to date with the DataStore:
 * the one value twice while "Same settings on both screens" is on.
 */
@Composable
internal fun rememberGlanceHeights(): GlanceHeightSplit.Heights {
    val prefs2 = preferenceManager2()
    val ui by ScreenScope.uiState.collectAsState()
    val scopes by ScreenScope.scopesVersion.collectAsState()
    val flow = remember(prefs2) { prefs2.rawPreferencesFlow() }
    val raw by flow.collectAsState(initial = prefs2.getRawCachedPreferences())
    return remember(raw, ui.enabled, scopes) {
        val values = raw.asMap().entries.associate { it.key.name to it.value }
        val separate = GlanceHeights.separate()
        GlanceHeightSplit.Heights(
            GlanceHeightSplit.storedRows(values, innerScreen = false, separateSettings = separate),
            GlanceHeightSplit.storedRows(values, innerScreen = true, separateSettings = separate),
        )
    }
}
