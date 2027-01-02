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

import android.os.Build
import android.view.ContextThemeWrapper
import android.view.ViewGroup
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import app.lawnchair.allapps.DrawerPreviewItems
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences.preferenceManager
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.smartspace.SmartspaceViewContainer
import app.lawnchair.smartspace.glance.GlanceSizePreviewSpec
import app.lawnchair.ui.preferences.components.WithWallpaper
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.R
import com.android.launcher3.util.Themes
import com.google.accompanist.drawablepainter.rememberDrawablePainter
import kotlin.math.roundToInt

/**
 * Origami: a preview pinned at the top of its page: it scrolls with the page until it reaches the
 * top, then stays there while the rows scroll under it (drawn over them, on the page's colour).
 * Only for a page drawn by [OrigamiPageScreen] (its scroll is in [OrigamiAnchors]); elsewhere it
 * just scrolls with the page.
 */
@Composable
internal fun OrigamiPinnedPreview(content: @Composable ColumnScope.() -> Unit) {
    val anchors = LocalOrigamiAnchors.current
    val scroll = anchors?.scroll
    // The page's list starts 8 dp under the top bar (PreferenceColumn's top padding)
    val listTop = with(LocalDensity.current) { 8.dp.toPx() }
    var naturalY by remember { mutableFloatStateOf(0f) }
    Column(
        modifier = Modifier
            .zIndex(1f)
            .fillMaxWidth()
            // Where it sits on the page, outside its own layer (never its pinned offset)
            .onGloballyPositioned { coords ->
                val page = anchors?.content
                if (page != null && page.isAttached && coords.isAttached) {
                    naturalY = page.localPositionOf(coords, Offset.Zero).y
                }
                anchors?.pinnedPx = coords.size.height.toFloat()
            }
            .graphicsLayer {
                translationY = ((scroll?.value ?: 0) - listTop - naturalY).coerceAtLeast(0f)
            }
            .background(MaterialTheme.colorScheme.background)
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
    ) {
        content()
    }
}

/**
 * Glance & Feed › Size and position (settings audit v3): one live preview of the real Glance on
 * your wallpaper, with a dimmed row of your apps under it, drawn for [glanceRows] and [fullWidth]
 * as they are being picked (before Apply) and the backdrop as set. [inner]: the inner screen's
 * two pages (the Glance one page wide, or across both). Layout: [GlanceSizePreviewSpec].
 */
@Composable
internal fun ColumnScope.GlanceSizeLivePreview(
    glanceRows: Int,
    fullWidth: Boolean,
    inner: Boolean,
    holdingEdited: Boolean,
) {
    val context = LocalContext.current
    val prefs = preferenceManager()
    val prefs2 = preferenceManager2()
    val columns = prefs.workspaceColumns.getAdapter().state.value
    val plate = prefs.glanceBoldPlate.getAdapter().state.value
    val frosted = prefs.glanceBoldPlateFrosted.getAdapter().state.value
    val hidden = prefs2.hiddenApps.getAdapter().state.value
    val robolectric = Build.FINGERPRINT == "robolectric"
    val screenWidth = when {
        holdingEdited -> androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.toFloat()
        inner -> GlanceSizePreviewSpec.INNER_WIDTH_DP
        else -> GlanceSizePreviewSpec.COVER_WIDTH_DP
    }
    // The screen in hand: its own cell height (the other screen's is estimated from its width)
    val cellHeight = remember(holdingEdited, robolectric) {
        if (!holdingEdited || robolectric) {
            null
        } else {
            runCatching {
                val dp = InvariantDeviceProfile.INSTANCE.get(context).getDeviceProfile(context)
                dp.cellHeightPx / context.resources.displayMetrics.density
            }.getOrNull()
        }
    }
    val layout = remember(screenWidth, inner, fullWidth, glanceRows, columns, cellHeight) {
        GlanceSizePreviewSpec.layout(
            GlanceSizePreviewSpec.Input(
                screenWidthDp = screenWidth,
                inner = inner,
                fullWidth = fullWidth,
                glanceRows = glanceRows,
                columns = columns,
                cellHeightDp = cellHeight,
            ),
        )
    }
    val items by produceState(DrawerPreviewItems.Snapshot.EMPTY, hidden) {
        // Robolectric (Settings screenshots) has no launcher model: placeholders keep the images stable
        if (robolectric) return@produceState
        value = DrawerPreviewItems.load(context, layout.apps.size.coerceAtLeast(24), hidden, false, false)
    }
    val apps = items.list.filter { !it.isFolder }
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val shape = MaterialTheme.shapes.large
    val description = stringResource(id = R.string.preview_label)

    WithWallpaper { wallpaper ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .semantics { contentDescription = description },
        ) {
            val scale = maxWidth.value / layout.widthDp
            fun d(v: Float): Dp = (v * scale).dp
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(d(layout.heightDp))
                    .clip(shape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f), shape),
            ) {
                if (wallpaper != null) {
                    // The top of the wallpaper, filling the box (the preview is wider than it is tall)
                    Image(
                        painter = rememberDrawablePainter(wallpaper),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        alignment = Alignment.TopCenter,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                val hinge = layout.hingeXDp
                if (hinge != null) {
                    // The fold: a faint line down the middle of the two pages
                    Box(
                        Modifier
                            .offset(x = d(hinge) - 0.5.dp)
                            .width(1.dp)
                            .fillMaxSize()
                            .background(quiet.copy(alpha = 0.2f)),
                    )
                }
                // The apps around the Glance, dimmed: only there to show where it ends
                layout.apps.forEachIndexed { index, cell ->
                    val left = layout.cellLeftDp(cell.column) + (layout.cellWidthDp - layout.iconDp) / 2f
                    val top = layout.cellTopDp(cell.row) + (layout.cellHeightDp - layout.iconDp) / 2f
                    val icon = apps.getOrNull(index)?.icon
                    val iconModifier = Modifier
                        .offset(x = d(left), y = d(top))
                        .size(d(layout.iconDp))
                        .alpha(DIMMED_APPS)
                    if (icon != null) {
                        Image(painter = rememberDrawablePainter(icon), contentDescription = null, modifier = iconModifier)
                    } else {
                        Box(iconModifier.background(quiet.copy(alpha = 0.5f), CircleShape))
                    }
                }
                // The Glance itself, drawn at the screen's size and scaled to the preview
                Box(
                    modifier = Modifier
                        .offset(x = d(layout.glanceLeftDp), y = d(layout.glanceTopDp))
                        .drawnAtScale(layout.glanceWidthDp, layout.glanceHeightDp, scale),
                ) {
                    if (robolectric) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .padding(4.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f)),
                        )
                    } else {
                        // The backdrop is drawn by the cards as set; a new look builds the Glance again
                        key(plate, frosted) { PreviewGlance(glanceRows = layout.glanceRows) }
                    }
                }
            }
        }
    }
}

/** The real Glance (its preview cards), laid out for [glanceRows] grid rows. */
@Composable
private fun PreviewGlance(glanceRows: Int) {
    val context = LocalContext.current
    // Text as home colours it on this wallpaper
    val themed = remember(context) { ContextThemeWrapper(context, Themes.getActivityThemeRes(context)) }
    CompositionLocalProvider(LocalContext provides themed) {
        AndroidView(
            factory = {
                SmartspaceViewContainer(it, previewMode = true).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    setPreviewRows(glanceRows)
                }
            },
            update = { it.setPreviewRows(glanceRows) },
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/**
 * Lays the content out at [widthDp] x [heightDp] (the screen's own size, so the Glance's text and
 * spacing are home's) and draws it [scale] times as big, taking that scaled space.
 */
private fun Modifier.drawnAtScale(widthDp: Float, heightDp: Float, scale: Float): Modifier = layout { measurable, _ ->
    val w = widthDp.dp.roundToPx().coerceAtLeast(1)
    val h = heightDp.dp.roundToPx().coerceAtLeast(1)
    val placeable = measurable.measure(Constraints.fixed(w, h))
    layout((w * scale).roundToInt(), (h * scale).roundToInt()) {
        placeable.placeWithLayer(0, 0) {
            scaleX = scale
            scaleY = scale
            transformOrigin = TransformOrigin(0f, 0f)
        }
    }
}

private const val DIMMED_APPS = 0.45f
