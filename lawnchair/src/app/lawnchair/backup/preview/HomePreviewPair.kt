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

import android.content.Context
import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lawnchair.ui.preferences.components.previewWallpaper
import app.lawnchair.util.FileAccessManager
import app.lawnchair.util.FileAccessState
import com.android.launcher3.R
import com.android.launcher3.util.DisplayController
import com.google.accompanist.drawablepainter.rememberDrawablePainter

/**
 * Origami: the backup and restore preview. The cover and the inner screen side by side, each at
 * its own shape and grid, with a small grey "Cover screen" / "Inner screen" under it. Drawn from
 * [preview] (the layout's own rows: icons, folders, widget boxes, dock) over [wallpaper], else the
 * theme's background. While [preview] is null (loading, or unreadable) the two screens are empty.
 *
 * Quiet: no labels under icons, white-ish boxes for folders and widgets, a faint line for the
 * inner screen's fold, small grey page dots when there is more than one page.
 */
@Composable
fun HomePreviewPair(
    preview: HomePreview?,
    wallpaper: Drawable?,
    modifier: Modifier = Modifier,
    maxHeight: Dp = 320.dp,
) {
    val context = LocalContext.current
    val shapes = remember { HomePreviewShapes.of(context) }
    val icons by produceState<Map<String, Drawable>>(emptyMap(), preview) {
        value = preview?.let { HomePreviewIcons.load(context, it.iconKeys, it.blobs) }.orEmpty()
    }
    val painter = wallpaper?.let { rememberDrawablePainter(it) }
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val gap = 12.dp
        val labelSpace = 24.dp
        val heightLimit = minOf(maxHeight, this.maxHeight) - labelSpace
        val ratios = if (shapes.foldable) shapes.cover + shapes.inner else shapes.cover
        val byWidth = (this.maxWidth - if (shapes.foldable) gap else 0.dp) / ratios
        val h = minOf(heightLimit, byWidth).coerceAtLeast(80.dp)
        Row(
            modifier = Modifier.align(Alignment.Center),
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalAlignment = Alignment.Top,
        ) {
            PreviewWithLabel(
                screen = preview?.cover,
                label = if (shapes.foldable) stringResource(R.string.origami_cover_screen) else null,
                width = h * shapes.cover,
                height = h,
                painter = painter,
                icons = icons,
                innerPanels = 1,
            )
            if (shapes.foldable) {
                PreviewWithLabel(
                    screen = preview?.inner,
                    label = stringResource(R.string.origami_inner_screen),
                    width = h * shapes.inner,
                    height = h,
                    painter = painter,
                    icons = icons,
                    innerPanels = 2,
                )
            }
        }
    }
}

/** The wallpaper the previews of the current home use (the same one Settings' previews show). */
@Composable
fun rememberCurrentPreviewWallpaper(): Drawable? {
    val context = LocalContext.current
    val access = remember { FileAccessManager.getInstance(context) }
    val state by access.wallpaperAccessState.collectAsStateWithLifecycle()
    return previewWallpaper(state == FileAccessState.Full)?.drawable
}

@Composable
private fun PreviewWithLabel(
    screen: PreviewScreen?,
    label: String?,
    width: Dp,
    height: Dp,
    painter: androidx.compose.ui.graphics.painter.Painter?,
    icons: Map<String, Drawable>,
    innerPanels: Int,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        ScreenFrame(screen, width, height, painter, icons, innerPanels, label)
        if (label != null) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

@Composable
private fun ScreenFrame(
    screen: PreviewScreen?,
    width: Dp,
    height: Dp,
    painter: androidx.compose.ui.graphics.painter.Painter?,
    icons: Map<String, Drawable>,
    emptyPanels: Int,
    label: String?,
) {
    val onWallpaper = painter != null
    val boxColour = if (onWallpaper) Color.White.copy(alpha = 0.22f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
    val faint = if (onWallpaper) Color.White.copy(alpha = 0.16f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    Box(
        modifier = Modifier
            .size(width, height)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .semantics { label?.let { contentDescription = it } },
    ) {
        if (painter != null) {
            Image(painter = painter, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        val top = height * 0.07f
        val dockH = height * 0.12f
        val dotsH = height * 0.035f
        val side = width * 0.04f
        val panels = screen?.panels?.size ?: emptyPanels
        val panelGap = if (panels > 1) width * 0.05f else 0.dp
        val panelW = (width - side * 2 - panelGap * (panels - 1)) / panels
        val gridH = height - top - dockH - dotsH
        val columns = screen?.columns ?: 1
        val rows = screen?.rows ?: 1
        val cellW = panelW / columns
        val cellH = gridH / rows
        val icon = minOf(cellW, cellH) * 0.64f

        if (panels > 1) {
            // The fold between the inner screen's two pages
            Box(
                modifier = Modifier
                    .offset(x = width / 2 - 0.5.dp, y = top)
                    .size(1.dp, gridH)
                    .background(faint),
            )
        }
        screen?.panels?.forEachIndexed { p, items ->
            val left = side + (panelW + panelGap) * p
            items.forEachIndexed { index, item ->
                key(p, index) {
                    PlacedItem(
                        item = item,
                        x = left + cellW * item.x,
                        y = top + cellH * item.y,
                        w = cellW * item.spanX,
                        h = cellH * item.spanY,
                        icon = icon,
                        icons = icons,
                        boxColour = boxColour,
                        faint = faint,
                    )
                }
            }
        }
        // Page dots
        val pages = screen?.pageCount ?: 1
        if (pages > 1) {
            val dot = (dotsH * 0.4f).coerceAtLeast(2.dp)
            val shown = pages.coerceAtMost(8)
            val dotsW = dot * shown + dot * (shown - 1)
            Row(
                modifier = Modifier.offset(x = (width - dotsW) / 2, y = top + gridH + (dotsH - dot) / 2),
                horizontalArrangement = Arrangement.spacedBy(dot),
            ) {
                repeat(shown) { i ->
                    Box(
                        modifier = Modifier
                            .size(dot)
                            .clip(CircleShape)
                            .background(if (i == 0) boxColour.copy(alpha = 0.7f) else faint),
                    )
                }
            }
        }
        // Dock
        val dock = screen?.dock.orEmpty()
        if (dock.isNotEmpty()) {
            val slotW = (width - side * 2) / dock.size
            val dockIcon = minOf(icon, slotW * 0.7f)
            dock.forEachIndexed { rank, item ->
                if (item == null) return@forEachIndexed
                key("dock", rank) {
                    PlacedItem(
                        item = item,
                        x = side + slotW * rank,
                        y = height - dockH,
                        w = slotW,
                        h = dockH,
                        icon = dockIcon,
                        icons = icons,
                        boxColour = boxColour,
                        faint = faint,
                    )
                }
            }
        }
    }
}

@Composable
private fun PlacedItem(
    item: PreviewItem,
    x: Dp,
    y: Dp,
    w: Dp,
    h: Dp,
    icon: Dp,
    icons: Map<String, Drawable>,
    boxColour: Color,
    faint: Color,
) {
    when (item.kind) {
        PreviewKind.WIDGET -> {
            val inset = minOf(w, h) * 0.06f
            Box(
                modifier = Modifier
                    .offset(x = x + inset, y = y + inset)
                    .size((w - inset * 2).coerceAtLeast(2.dp), (h - inset * 2).coerceAtLeast(2.dp))
                    .clip(RoundedCornerShape(minOf(w, h) * 0.16f))
                    .background(boxColour),
                contentAlignment = Alignment.Center,
            ) {
                val d = item.iconKey?.let { icons[it] }
                if (d != null) {
                    Image(
                        painter = rememberDrawablePainter(d),
                        contentDescription = null,
                        modifier = Modifier.size(minOf(icon * 0.7f, minOf(w, h) * 0.5f)),
                    )
                }
            }
        }
        PreviewKind.FOLDER -> {
            Box(
                modifier = Modifier
                    .offset(x = x + (w - icon) / 2, y = y + (h - icon) / 2)
                    .size(icon)
                    .clip(RoundedCornerShape(icon * 0.3f))
                    .background(boxColour),
            ) {
                val mini = icon * 0.36f
                val pad = icon * 0.1f
                item.folderKeys.take(4).forEachIndexed { i, k ->
                    val d = k?.let { icons[it] }
                    val mx = pad + (mini + pad * 0.8f) * (i % 2)
                    val my = pad + (mini + pad * 0.8f) * (i / 2)
                    if (d != null) {
                        Image(
                            painter = rememberDrawablePainter(d),
                            contentDescription = null,
                            modifier = Modifier.offset(x = mx, y = my).size(mini),
                        )
                    } else {
                        Box(modifier = Modifier.offset(x = mx, y = my).size(mini).clip(CircleShape).background(faint))
                    }
                }
            }
        }
        PreviewKind.APP -> {
            val d = item.iconKey?.let { icons[it] }
            val mod = Modifier.offset(x = x + (w - icon) / 2, y = y + (h - icon) / 2).size(icon)
            if (d != null) {
                Image(painter = rememberDrawablePainter(d), contentDescription = null, modifier = mod)
            } else {
                Box(modifier = mod.clip(CircleShape).background(faint))
            }
        }
    }
}

/** Each screen's shape (width / height, portrait), from the display's sizes. */
internal class HomePreviewShapes(val cover: Float, val inner: Float, val foldable: Boolean) {
    companion object {
        // Galaxy Z Fold screens in dp, for when the display doesn't list both
        private const val COVER = 411f / 960f
        private const val INNER = 859f / 954f

        fun of(context: Context): HomePreviewShapes {
            // The one check (FoldDevice): a phone that doesn't fold, or a foldable acting as one, shows one screen
            val foldable = runCatching { app.lawnchair.preferences.FoldDevice.isFoldable }.getOrDefault(false)
            val sizes = runCatching {
                DisplayController.INSTANCE.get(context).info.supportedBounds.map { b ->
                    val w = minOf(b.bounds.width(), b.bounds.height()).toFloat()
                    val h = maxOf(b.bounds.width(), b.bounds.height()).toFloat()
                    w to h
                }.filter { it.first > 0f && it.second > 0f }.distinct()
            }.getOrDefault(emptyList())
            if (!foldable) {
                val one = sizes.maxByOrNull { it.first }
                return HomePreviewShapes(one?.let { it.first / it.second } ?: COVER, INNER, foldable = false)
            }
            val narrow = sizes.minByOrNull { it.first }
            val wide = sizes.maxByOrNull { it.first }
            val ok = narrow != null && wide != null && wide.first > narrow.first * 1.3f
            return if (ok) {
                HomePreviewShapes(narrow!!.first / narrow.second, wide!!.first / wide.second, foldable = true)
            } else {
                HomePreviewShapes(COVER, INNER, foldable = true)
            }
        }
    }
}
