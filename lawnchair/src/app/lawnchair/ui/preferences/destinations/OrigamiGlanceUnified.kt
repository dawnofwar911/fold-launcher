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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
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
import app.lawnchair.smartspace.glance.settings.GlanceSizeSheetRequest
import app.lawnchair.smartspace.glance.settings.MakeBiggerDialog
import app.lawnchair.smartspace.glance.wide.GlanceHostSpace
import app.lawnchair.ui.ModalBottomSheetContent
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
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = modifier,
    ) {
        Text(
            text = stringResource(res),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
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
    val sheet = bottomSheetHandler
    val prefs2 = preferenceManager2()
    val rows = prefs2.glanceHeight.getAdapter().state.value
    val width = prefs2.glanceWidth.getAdapter().state.value
    val placement = prefs2.glancePlacement.getAdapter().state.value
    val plate = preferenceManager().glanceBoldPlate.getAdapter().state.value
    val open = { sheet.show { OrigamiGlanceSizeSheet(onDone = { sheet.hide() }) } }
    // Keyed on the request: Settings already open (CLEAR_TOP) gets "Change in Origami" too
    LaunchedEffect(GlanceSizeSheetRequest.pending) {
        if (GlanceSizeSheetRequest.pending) {
            GlanceSizeSheetRequest.pending = false
            open()
        }
    }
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
 * The Glance size sheet (proposal A): inner and cover side by side (stacked on a narrow screen),
 * height shared ("Both screens": one home layout), width inner only, then the Look (plate, frosted
 * glass, both screens). No differs dots: none of these differ per screen.
 */
@Composable
internal fun OrigamiGlanceSizeSheet(onDone: () -> Unit) {
    val context = LocalContext.current
    val prefs2 = preferenceManager2()
    val prefs = preferenceManager()
    val height = prefs2.glanceHeight.getAdapter()
    val width = prefs2.glanceWidth.getAdapter()
    val placement = prefs2.glancePlacement.getAdapter().state.value
    val plate = prefs.glanceBoldPlate.getAdapter()
    val frosted = prefs.glanceBoldPlateFrosted.getAdapter()
    val free = placement == GlancePlacement.FREE
    // Build 328 ("the shared settings aren't doing anything and get stuck"): a height or width tap
    // shows at once in the sheet and is saved when the sheet closes (OK, swipe or back), as the old
    // Glance height list did. Saving reloads and rebuilds home (glance_height_rows / glance_width
    // onSet), which must not run under an open sheet; the save itself runs outside the sheet's
    // composition with a deadline, is logged to fold.log and says so if it fails
    // (GlanceSettingsWrites). Never a silent no-op.
    var rowsShown by remember { mutableStateOf(height.state.value) }
    var widthShown by remember { mutableStateOf(width.state.value) }
    val prefs2Now = remember(context) { PreferenceManager2.getInstance(context) }
    // Only what the user tapped is saved, against the stored value at close (never a default read
    // before the settings loaded)
    var rowsTapped by remember { mutableStateOf(false) }
    var widthTapped by remember { mutableStateOf(false) }
    val rowsNow = if (rowsTapped) rowsShown else height.state.value
    val widthNow = if (widthTapped) widthShown else width.state.value
    val setRows: (Int) -> Unit = { v ->
        android.util.Log.i("FoldGlance", "settings: size sheet tap height $v (stored ${height.state.value})")
        rowsShown = v
        rowsTapped = true
    }
    val setWidth: (String) -> Unit = { v ->
        android.util.Log.i("FoldGlance", "settings: size sheet tap width $v (stored ${width.state.value})")
        widthShown = v
        widthTapped = true
    }
    val pending by androidx.compose.runtime.rememberUpdatedState(
        Triple(rowsNow.takeIf { rowsTapped }, widthNow.takeIf { widthTapped }, height.state.value to width.state.value),
    )
    DisposableEffect(Unit) {
        android.util.Log.i("FoldGlance", "settings: size sheet open (${height.state.value} rows, ${width.state.value}, plate ${plate.state.value})")
        onDispose {
            val (tappedRows, tappedWidth, stored) = pending
            val r = tappedRows?.coerceIn(1, GlanceSettingsModel.MAX_ROWS)?.takeIf { it != stored.first }
            val w = tappedWidth?.takeIf { it != stored.second }
            if (r == null && w == null) {
                android.util.Log.i("FoldGlance", "settings: size sheet closed, size unchanged")
            } else {
                android.util.Log.i("FoldGlance", "settings: size sheet closed, saving ${stored.first} rows ${stored.second} -> ${r ?: stored.first} rows ${w ?: stored.second}")
                GlanceSettingsWrites.write(context, "glance size ${r ?: stored.first} rows ${w ?: stored.second}") {
                    if (w != null) prefs2Now.glanceWidth.set(w)
                    if (r != null) prefs2Now.glanceHeight.set(r)
                }
            }
        }
    }
    val rows = rowsNow.coerceIn(1, GlanceSettingsModel.MAX_ROWS)
    // Enhanced Glance shows the plate read-only: tell it when it changes (rows / width are watched)
    var lastLook by remember { mutableStateOf(plate.state.value to frosted.state.value) }
    LaunchedEffect(plate.state.value, frosted.state.value) {
        val now = plate.state.value to frosted.state.value
        if (now != lastLook) {
            lastLook = now
            android.util.Log.i("FoldGlance", "settings: size sheet look plate ${now.first}, frosted ${now.second}")
            GlanceHostSpace.hostSettingsChanged(context)
        }
    }
    val rowOptions = (1..GlanceSettingsModel.MAX_ROWS).map { it to it.toString() }
    val widthOptions = listOf(
        GlancePlacement.WIDTH_NORMAL to stringResource(R.string.glance_size_width_normal),
        GlancePlacement.WIDTH_FULL to stringResource(R.string.glance_size_width_full),
    )
    ModalBottomSheetContent(
        title = { Text(stringResource(R.string.glance_size)) },
        buttons = {
            OutlinedButton(onClick = onDone, shapes = ButtonDefaults.shapes()) {
                Text(text = stringResource(id = android.R.string.ok))
            }
        },
    ) {
        // Scrolls: on the cover and a portrait inner screen the sheet is taller than the window
        // (build 328's sheet ran past the bottom with OK cut off)
        Column(
            modifier = Modifier
                .heightIn(max = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.62f).dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (free) {
                Text(text = stringResource(R.string.glance_size_free), style = MaterialTheme.typography.bodyMedium)
            } else {
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val sideBySide = maxWidth >= 520.dp
                    val inner: @Composable (Modifier) -> Unit = { m ->
                        SizeCard(stringResource(R.string.glance_size_inner), m) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(text = stringResource(R.string.glance_size_width))
                                ScreenTag(screen = ScreenScope.Screen.INNER)
                            }
                            Chips(widthOptions, widthNow) { setWidth(it) }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(text = stringResource(R.string.glance_size_height))
                                ScreenTag(screen = null)
                            }
                            Chips(rowOptions, rows) { setRows(it) }
                        }
                    }
                    val cover: @Composable (Modifier) -> Unit = { m ->
                        SizeCard(stringResource(R.string.glance_size_cover), m) {
                            Text(text = stringResource(R.string.glance_size_cover_width), style = MaterialTheme.typography.bodySmall)
                            // Height is set once (Inner card, tagged Both screens): one home layout
                            Text(text = stringResource(R.string.glance_size_height_shared), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (sideBySide) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            inner(Modifier.weight(1f))
                            cover(Modifier.weight(1f))
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            inner(Modifier.fillMaxWidth())
                            cover(Modifier.fillMaxWidth())
                        }
                    }
                }
            }
            SizeCard(stringResource(R.string.glance_size_look), Modifier.fillMaxWidth(), tag = { ScreenTag(screen = null) }) {
                SwitchPreference(
                    adapter = plate,
                    label = stringResource(id = R.string.glance_bold_plate),
                    description = if (rows >= 2) {
                        stringResource(id = R.string.glance_bold_plate_description)
                    } else {
                        stringResource(id = R.string.glance_size_plate_needs_rows)
                    },
                    enabled = rows >= 2,
                )
                if (plate.state.value && rows >= 2) {
                    SwitchPreference(
                        adapter = frosted,
                        label = stringResource(id = R.string.glance_bold_plate_frosted),
                        description = stringResource(id = R.string.glance_bold_plate_frosted_description),
                    )
                }
            }
            Text(text = stringResource(R.string.glance_size_footnote), style = MaterialTheme.typography.bodySmall)
        }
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
    offer?.let { (to, item, option) ->
        MakeBiggerDialog(
            from = size,
            to = to,
            reason = option.title,
            onConfirm = {
                val app = context.applicationContext
                thread(name = "glance-size") { GlanceHostSettings.apply(app, to, option.title) }
                if (item.value != option.value) scope.launch { EgGlanceSettingsClient.set(app, item.key, option.value) }
                offer = null
            },
            onDismiss = { offer = null },
        )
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
