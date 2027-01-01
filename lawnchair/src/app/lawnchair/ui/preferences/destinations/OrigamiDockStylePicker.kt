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

import android.R as AndroidR
import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lawnchair.hotseat.DisabledHotseat
import app.lawnchair.hotseat.HomeDockPreviewItems
import app.lawnchair.hotseat.HomeDockPreviewSpec
import app.lawnchair.hotseat.HomeDockStyle
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences.preferenceManager
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.ui.ModalBottomSheetContent
import app.lawnchair.ui.preferences.components.controls.ListPreferenceEntry
import app.lawnchair.ui.preferences.components.layout.PreferenceDivider
import app.lawnchair.ui.preferences.components.layout.PreferenceTemplate
import app.lawnchair.ui.preferences.components.previewWallpaper
import app.lawnchair.ui.util.bottomSheetHandler
import app.lawnchair.util.FileAccessManager
import app.lawnchair.util.FileAccessState
import com.android.launcher3.R
import com.android.launcher3.util.MSDLPlayerWrapper
import com.google.accompanist.drawablepainter.rememberDrawablePainter
import com.google.android.msdl.data.model.MSDLToken
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Origami: the Dock style row and its picker. Each choice shows a small picture of the inner
 * screen's dock in that style, drawn from the same layout the dock uses
 * ([HomeDockPreviewSpec] from [HomeDockStyle.inner]) with the dock's own icons in their ranks
 * ([HomeDockPreviewItems]), Split dock's real recent apps, and the wallpaper Settings' previews use
 * ([previewWallpaper]). Picking a choice works as before (the row's Undo still applies).
 */
@Composable
internal fun HomeDockStylePickerRow(
    entries: List<ListPreferenceEntry<HomeDockStyle.Style>>,
    current: HomeDockStyle.Style,
    label: String,
    description: String,
    onPick: (HomeDockStyle.Style) -> Unit,
    modifier: Modifier = Modifier,
) {
    val sheet = bottomSheetHandler
    val context = LocalContext.current
    val haptics = remember { MSDLPlayerWrapper.INSTANCE.get(context) }
    val dockUi = preferenceManager()
    val dockUi2 = preferenceManager2()
    // What the pictures need (read here, where the page's adapters are; the sheet is short-lived)
    val icons = dockUi.hotseatColumnsUnfolded.getAdapter().state.value
    val rows = dockUi.hotseatRows.getAdapter().state.value
    val pages = dockUi.dockPages.getAdapter().state.value
    val options = HomeDockStyle.Options(
        inlineSearch = dockUi.foldHomeDockInlineSearch.getAdapter().state.value,
        restOneRow = dockUi.foldHomeDockRestOneRow.getAdapter().state.value,
        trayApps = dockUi.foldHomeDockTrayApps.getAdapter().state.value,
        splitRecents = dockUi.foldHomeDockSplitRecents.getAdapter().state.value,
    )
    val searchShown = dockUi2.hotseatMode.getAdapter().state.value != DisabledHotseat
    val searchAbove = dockUi2.dockSearchAboveDock.getAdapter().state.value

    PreferenceTemplate(
        title = { Text(text = label) },
        modifier = modifier,
        description = { Text(text = description) },
        onClick = {
            haptics.playToken(MSDLToken.TAP_MEDIUM_EMPHASIS)
            sheet.show {
                ModalBottomSheetContent(
                    title = { Text(label) },
                    buttons = {
                        OutlinedButton(onClick = { sheet.hide() }, shapes = ButtonDefaults.shapes()) {
                            Text(text = stringResource(id = AndroidR.string.cancel))
                        }
                    },
                ) {
                    val wallpaper = dockPreviewWallpaper()
                    val dock = dockPreviewItems(options)
                    LazyColumn {
                        itemsIndexed(entries) { index, item ->
                            if (index > 0) PreferenceDivider(startIndent = 40.dp)
                            val pick: () -> Unit = {
                                haptics.playToken(MSDLToken.TAP_LOW_EMPHASIS)
                                onPick(item.value)
                                sheet.hide()
                            }
                            Column(modifier = Modifier.clickable(onClick = pick)) {
                                PreferenceTemplate(
                                    title = { Text(item.label()) },
                                    description = item.description?.let { { Text(it()) } },
                                    onClick = pick,
                                    startWidget = { RadioButton(selected = item.value == current, onClick = null) },
                                    colors = ListItemDefaults.colors(
                                        containerColor = Color.Transparent,
                                        disabledContainerColor = Color.Transparent,
                                    ),
                                )
                                val spec = HomeDockPreviewSpec.of(item.value, icons, rows, pages, options, searchShown, searchAbove)
                                val name = item.label()
                                DockStyleThumbnail(
                                    spec = spec,
                                    dock = dock,
                                    wallpaper = wallpaper,
                                    selected = item.value == current,
                                    modifier = Modifier
                                        .padding(start = 56.dp, end = 16.dp, bottom = 12.dp)
                                        .semantics { contentDescription = name },
                                )
                            }
                        }
                    }
                }
            }
        },
    )
}

/** The preview wallpaper (null while it loads, or when only the theme colour is left). */
@Composable
private fun dockPreviewWallpaper(): Drawable? {
    val context = LocalContext.current
    val access = remember { FileAccessManager.getInstance(context).wallpaperAccessState.value == FileAccessState.Full }
    return previewWallpaper(access)?.drawable
}

/** The dock's items and Split dock's recents, read once when the picker opens. */
@Composable
private fun dockPreviewItems(options: HomeDockStyle.Options): HomeDockPreviewItems.Snapshot {
    val context = LocalContext.current
    val snapshot by produceState(HomeDockPreviewItems.Snapshot.EMPTY) {
        value = suspendCancellableCoroutine { cont ->
            HomeDockPreviewItems.load(
                context,
                maxRanks = HomeDockStyle.MAX_ICONS * HomeDockStyle.MAX_ROWS,
                recents = maxOf(options.splitRecents, 1),
            ) { if (cont.isActive) cont.resume(it) }
        }
    }
    return snapshot
}

/**
 * One style's picture: the bottom of the inner screen (its wallpaper) with the dock as that style
 * lays it out. Quiet: the dock's own icons, a grey search bar, and one accent (the peach of the
 * theme) for the tray handle, the current page dot and the recent apps' dots.
 */
@Composable
private fun DockStyleThumbnail(
    spec: HomeDockPreviewSpec,
    dock: HomeDockPreviewItems.Snapshot,
    wallpaper: Drawable?,
    selected: Boolean,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val shape = RoundedCornerShape(14.dp)
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(THUMBNAIL_RATIO)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) accent else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                shape = shape,
            ),
    ) {
        if (wallpaper != null) {
            Image(
                painter = rememberDrawablePainter(wallpaper),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = Alignment.BottomCenter,
                modifier = Modifier.fillMaxSize(),
            )
        }
        val width = maxWidth
        val icon = iconSize(width, spec)
        val gap = icon * 0.45f
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(bottom = icon * 0.35f),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(icon * 0.22f),
        ) {
            if (spec.handle) {
                Box(
                    Modifier
                        .width(icon * 0.9f)
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(accent),
                )
            }
            if (spec.search == HomeDockPreviewSpec.Search.ABOVE) SearchPill(width * 0.42f, icon)
            if (spec.recents > 0 || spec.search == HomeDockPreviewSpec.Search.CENTRE) {
                SplitRow(spec, dock, icon, width, accent, quiet)
            } else {
                spec.rows.forEach { ranks ->
                    Row(
                        modifier = if (spec.fullWidth) Modifier.fillMaxWidth().padding(horizontal = width * 0.04f) else Modifier,
                        horizontalArrangement = if (spec.fullWidth) Arrangement.SpaceBetween else Arrangement.spacedBy(gap),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (spec.search == HomeDockPreviewSpec.Search.ROW_START) SearchPill(icon * 3.2f, icon)
                        ranks.forEach { rank -> DockSlot(dock.items.getOrNull(rank), icon, quiet) }
                    }
                }
            }
            if (spec.search == HomeDockPreviewSpec.Search.BELOW) SearchPill(width * 0.42f, icon)
            if (spec.pages > 1) PageDots(spec.pages, accent, quiet)
        }
    }
}

/** Split dock: pinned apps from the left, the search bar in the middle, a divider, then recents. */
@Composable
private fun SplitRow(
    spec: HomeDockPreviewSpec,
    dock: HomeDockPreviewItems.Snapshot,
    icon: Dp,
    width: Dp,
    accent: Color,
    quiet: Color,
) {
    val gap = icon * 0.35f
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = width * 0.04f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
            spec.rows.firstOrNull().orEmpty().forEach { rank -> DockSlot(dock.items.getOrNull(rank), icon, quiet) }
        }
        Spacer(Modifier.weight(1f))
        if (spec.search == HomeDockPreviewSpec.Search.CENTRE) SearchPill(width * 0.22f, icon)
        Spacer(Modifier.weight(1f))
        if (spec.recents > 0) {
            Box(
                Modifier
                    .padding(end = gap)
                    .width(1.dp)
                    .height(icon * 0.8f)
                    .background(quiet.copy(alpha = 0.5f)),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                repeat(spec.recents) { i ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        val recent = dock.recents.getOrNull(i)
                        if (recent != null) {
                            IconImage(recent, icon)
                        } else {
                            EmptySlot(icon, quiet)
                        }
                        Box(
                            Modifier
                                .padding(top = 2.dp)
                                .size(3.dp)
                                .clip(CircleShape)
                                .background(accent),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DockSlot(item: HomeDockPreviewItems.Item?, size: Dp, quiet: Color) {
    when {
        item == null -> EmptySlot(size, quiet)
        item.folder -> Box(
            Modifier
                .size(size)
                .clip(RoundedCornerShape(size * 0.3f))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f)),
        )
        item.icon != null -> IconImage(item.icon, size)
        else -> EmptySlot(size, quiet)
    }
}

@Composable
private fun IconImage(drawable: Drawable, size: Dp) {
    Image(
        painter = rememberDrawablePainter(drawable),
        contentDescription = null,
        modifier = Modifier.size(size),
    )
}

/** A rank the style has room for but the dock doesn't fill: a faint ring, so the shape reads. */
@Composable
private fun EmptySlot(size: Dp, quiet: Color) {
    Box(
        Modifier
            .size(size)
            .border(1.dp, quiet.copy(alpha = 0.35f), CircleShape),
    )
}

@Composable
private fun SearchPill(width: Dp, icon: Dp) {
    Box(
        Modifier
            .width(width)
            .height(icon * 0.62f)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.85f)),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .padding(start = icon * 0.22f)
                .size(icon * 0.22f)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)),
        )
    }
}

@Composable
private fun PageDots(pages: Int, accent: Color, quiet: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(pages.coerceAtMost(HomeDockStyle.MAX_PAGES)) { i ->
            Box(
                Modifier
                    .size(4.dp)
                    .clip(CircleShape)
                    .background(if (i == 0) accent else quiet.copy(alpha = 0.5f)),
            )
        }
    }
}

/** The picture's width to height: a band along the bottom of the inner screen. */
private const val THUMBNAIL_RATIO = 4.2f

/** Icons as big as the inner screen's (about 6.2 % of its width), smaller when a row needs it. */
private fun iconSize(width: Dp, spec: HomeDockPreviewSpec): Dp {
    val natural = width * 0.062f
    val slots = spec.columns + spec.recents + when (spec.search) {
        HomeDockPreviewSpec.Search.ROW_START -> 4
        HomeDockPreviewSpec.Search.CENTRE -> 5
        else -> 0
    }
    if (slots <= 0) return natural
    // Each slot is the icon and its gap (1.45 icons); keep 8 % of the width for the margins
    val fit = width * 0.92f / (slots * 1.45f)
    return minOf(natural, fit)
}
