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

import android.graphics.drawable.Drawable
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lawnchair.allapps.DrawerPreviewItems
import app.lawnchair.allapps.DrawerPreviewSpec
import app.lawnchair.blur.GlassSurface
import app.lawnchair.blur.rememberGlassConfig
import app.lawnchair.preferences.LocalSettingsScreen
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences.preferenceManager
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.theme.color.tokens.ColorTokens
import app.lawnchair.ui.preferences.components.WallpaperPreview
import app.lawnchair.ui.preferences.components.WithWallpaper
import app.lawnchair.ui.preferences.components.layout.PreferenceGroupHeading
import app.lawnchair.util.resolveFolderPreviewColor
import com.android.launcher3.R
import com.google.accompanist.drawablepainter.rememberDrawablePainter

/**
 * Origami: the preview at the top of Settings › App drawer. A few rows of the drawer with your own
 * apps (and its search bar) on your wallpaper, for the screen you're editing (cover, or inner with
 * the hinge split when Fold-aware layout is on), redrawn as any setting on the page changes:
 * columns, row height, icon size, labels and their size, two-line labels, compact rows, Fold-aware
 * layout, Drawer style (List, or Folders with its folder tiles) and Apps screen (On Home shows the
 * apps on a home page instead). Layout maths: [DrawerPreviewSpec]; apps: [DrawerPreviewItems].
 *
 * Quiet: the drawer's own background (its colour and opacity, or glass over the blurred
 * wallpaper), grey search bar text, and one accent (the theme's peach) for the current page dot.
 */
@Composable
internal fun ColumnScope.OrigamiDrawerPreview() {
    val ui by ScreenScope.uiState.collectAsState()
    val foldable = isFoldableDevice
    val inner = foldable && ui.editing == ScreenScope.Screen.INNER
    val screen = if (inner) ScreenScope.Screen.INNER else ScreenScope.Screen.COVER
    // Read every value as stored for the screen you're editing (the pill), as the rows below do
    CompositionLocalProvider(LocalSettingsScreen provides (if (foldable) screen else null)) {
        PreferenceGroupHeading(heading = stringResource(id = R.string.preview_label))
        Column(modifier = Modifier.padding(horizontal = 16.dp)) {
            WithWallpaper { wallpaper ->
                DrawerPreviewCard(
                    wallpaper = wallpaper,
                    inner = inner,
                    foldable = foldable,
                    perScreen = ui.enabled,
                    holdingEdited = !foldable || ui.editing == ui.physical,
                )
            }
        }
    }
}

@Composable
private fun DrawerPreviewCard(
    wallpaper: Drawable?,
    inner: Boolean,
    foldable: Boolean,
    perScreen: Boolean,
    holdingEdited: Boolean,
) {
    val context = LocalContext.current
    val prefs = preferenceManager()
    val prefs2 = preferenceManager2()

    val deck = prefs2.deckLayout.getAdapter().state.value
    val listStyle = prefs.drawerList.getAdapter().state.value
    val hidden = prefs2.hiddenApps.getAdapter().state.value
    val hideSingle = prefs.hideSingleAppFolders.getAdapter().state.value
    val folderApps = prefs.folderApps.getAdapter().state.value

    val columns = if (deck) {
        prefs.workspaceColumns.getAdapter().state.value.coerceIn(DrawerPreviewSpec.MIN_COLUMNS, DrawerPreviewSpec.MAX_COLUMNS)
    } else {
        DrawerPreviewSpec.columns(
            perScreen = perScreen,
            inner = inner,
            cover = prefs2.drawerColumns.getAdapter().state.value,
            innerColumns = prefs2.drawerColumnsUnfolded.getAdapter().state.value,
            same = prefs.foldDrawerColumnsSame.getAdapter().state.value,
        )
    }
    val screenWidth = when {
        holdingEdited -> LocalConfiguration.current.screenWidthDp.toFloat()
        inner -> DrawerPreviewSpec.INNER_WIDTH_DP
        else -> DrawerPreviewSpec.COVER_WIDTH_DP
    }
    val input = if (deck) {
        // On Home (Beta): the apps live on home pages, with home's icons and labels
        DrawerPreviewSpec.Input(
            screenWidthDp = screenWidth,
            inner = inner,
            foldable = foldable,
            columns = columns,
            iconSize = prefs2.homeIconSizeFactor.getAdapter().state.value,
            labels = prefs2.showIconLabelsOnHomeScreen.getAdapter().state.value,
            labelSize = prefs2.homeIconLabelSizeFactor.getAdapter().state.value,
            searchBar = false,
        )
    } else {
        DrawerPreviewSpec.Input(
            screenWidthDp = screenWidth,
            inner = inner,
            foldable = foldable,
            columns = columns,
            rowHeight = prefs2.drawerCellHeightFactor.getAdapter().state.value,
            iconSize = prefs2.drawerIconSizeFactor.getAdapter().state.value,
            labels = prefs2.showIconLabelsInDrawer.getAdapter().state.value,
            labelSize = prefs2.drawerIconLabelSizeFactor.getAdapter().state.value,
            twoLineLabels = prefs2.twoLineAllApps.getAdapter().state.value,
            compactCover = prefs2.foldDrawerCompactCover.getAdapter().state.value,
            foldAware = prefs2.foldAwareDrawer.getAdapter().state.value,
            searchBar = !prefs2.hideAppDrawerSearchBar.getAdapter().state.value,
        )
    }
    val layout = remember(input) { DrawerPreviewSpec.layout(input) }

    val items by produceState(DrawerPreviewItems.Snapshot.EMPTY, hidden, hideSingle, folderApps) {
        // Robolectric (Settings screenshots) has no launcher model: placeholders keep the images stable
        if (Build.FINGERPRINT == "robolectric") return@produceState
        value = DrawerPreviewItems.load(context, DrawerPreviewSpec.MAX_TILES, hidden, hideSingle, folderApps)
    }
    val tiles = when {
        deck -> items.list.filter { !it.isFolder }
        listStyle -> items.list
        else -> items.folders
    }

    // The drawer's background: its colour at its opacity, or glass (the wallpaper blurred, tinted)
    val bgOption = prefs2.appDrawerBackgroundColor.getAdapter().state.value
    val opacity = prefs.drawerOpacity.getAdapter().state.value
    val glass = rememberGlassConfig(GlassSurface.DRAWER)
    val baseColor = remember(bgOption) {
        val picked = runCatching { bgOption.colorPreferenceEntry.lightColor.invoke(context) }.getOrDefault(0)
        val fallback = runCatching { ColorTokens.AllAppsScrimColor.resolveColor(context) }.getOrDefault(0xFF404040.toInt())
        Color(if (picked != 0) picked else fallback).copy(alpha = 1f)
    }
    val scrimAlpha = when {
        deck -> 0f
        glass != null -> minOf(opacity, glass.maxOpacity).coerceIn(0f, 1f)
        else -> opacity.coerceIn(0f, 1f)
    }
    // Labels as the drawer colours them: dark on a light, mostly opaque background, else light
    val labelColor = if (!deck && scrimAlpha > 0.3f && baseColor.luminance() > 0.5f) Color(0xDE000000) else Color(0xF2FFFFFF)
    val folderPlate = remember { runCatching { Color(resolveFolderPreviewColor(context)) }.getOrDefault(Color(0x66FFFFFF)) }

    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val accent = MaterialTheme.colorScheme.primary
    val shape = MaterialTheme.shapes.large
    val description = stringResource(id = R.string.preview_label)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .semantics { contentDescription = description },
    ) {
        val scale = maxWidth.value / layout.widthDp
        fun d(v: Float): Dp = (v * scale).dp
        val pageDots = if (deck) 14f else 0f
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(d(layout.heightDp + pageDots + 6f))
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f), shape),
        ) {
            if (wallpaper != null) {
                // Glass blurs what's behind the drawer (Android 12 and later draw the blur)
                val blur = glass?.takeIf { !deck && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S }
                    ?.let { Modifier.blur(d(it.radiusDp.toFloat().coerceIn(1f, 60f))) }
                WallpaperPreview(
                    wallpaper = wallpaper,
                    modifier = Modifier
                        .fillMaxSize()
                        .then(blur ?: Modifier),
                )
            }
            if (scrimAlpha > 0f) {
                Box(Modifier.fillMaxSize().background(baseColor.copy(alpha = scrimAlpha)))
            }
            if (layout.searchBar) {
                DrawerSearchBar(
                    top = d(layout.searchTopDp),
                    height = d(layout.searchHeightDp),
                    side = d(input.base.sidePaddingDp),
                    filled = prefs2.appDrawerSearchBarBackground.getAdapter().state.value,
                    quiet = quiet,
                    textSize = 14f * scale,
                )
            }
            val hinge = layout.hingeXDp
            if (hinge != null) {
                // The fold: a faint line down the middle of the two panes
                Box(
                    Modifier
                        .offset(x = d(hinge) - 0.5.dp, y = d(layout.gridTopDp))
                        .width(1.dp)
                        .height(d(layout.rows * layout.cellHeightDp))
                        .background(quiet.copy(alpha = 0.25f)),
                )
            }
            for (row in 0 until layout.rows) {
                for (column in 0 until layout.columns) {
                    val index = row * layout.columns + column
                    val centre = layout.columnCentresDp[column]
                    val cellLeft = centre - layout.cellWidthDp / 2f
                    Column(
                        modifier = Modifier
                            .offset(x = d(cellLeft), y = d(layout.gridTopDp + row * layout.cellHeightDp + layout.iconTopInCellDp))
                            .width(d(layout.cellWidthDp)),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        val tile = tiles.getOrNull(index)
                        PreviewTile(tile, d(layout.iconDp), folderPlate, quiet, placeholder = items.isEmpty)
                        if (layout.labelLines > 0) {
                            Spacer(Modifier.height(d(DrawerPreviewSpec.LABEL_GAP_DP)))
                            val label = tile?.label?.toString()
                            if (label != null) {
                                Text(
                                    text = label,
                                    color = labelColor,
                                    fontSize = (layout.labelSp * scale).sp,
                                    lineHeight = (layout.labelSp * scale * DrawerPreviewSpec.LINE_HEIGHT).sp,
                                    maxLines = layout.labelLines,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(horizontal = 2.dp),
                                )
                            } else if (items.isEmpty) {
                                Box(
                                    Modifier
                                        .width(d(layout.iconDp * 0.8f))
                                        .height(d(layout.labelSp * 0.7f).coerceAtLeast(2.dp))
                                        .clip(CircleShape)
                                        .background(quiet.copy(alpha = 0.3f)),
                                )
                            }
                        }
                    }
                }
            }
            if (deck) {
                // A home page: its dots, the current one in the accent
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = d(6f)),
                ) {
                    repeat(3) { i ->
                        Box(
                            Modifier
                                .padding(horizontal = 2.dp)
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(if (i == 0) accent else quiet.copy(alpha = 0.5f)),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawerSearchBar(top: Dp, height: Dp, side: Dp, filled: Boolean, quiet: Color, textSize: Float) {
    val pill = CircleShape
    Row(
        modifier = Modifier
            .padding(top = top, start = side, end = side)
            .fillMaxWidth()
            .height(height)
            .clip(pill)
            .then(
                if (filled) {
                    Modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.9f))
                } else {
                    Modifier.border(1.dp, quiet.copy(alpha = 0.35f), pill)
                },
            )
            .padding(horizontal = height * 0.35f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.Search,
            contentDescription = null,
            tint = quiet,
            modifier = Modifier.size(height * 0.45f),
        )
        Spacer(Modifier.width(height * 0.25f))
        Text(
            text = stringResource(id = R.string.all_apps_search_bar_hint),
            color = quiet,
            fontSize = textSize.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** An app's icon, a folder (its plate with its first apps), or a faint ring while apps load. */
@Composable
private fun PreviewTile(
    tile: DrawerPreviewItems.Tile?,
    size: Dp,
    folderPlate: Color,
    quiet: Color,
    placeholder: Boolean,
) {
    when {
        tile == null -> if (placeholder) {
            Box(
                Modifier
                    .size(size)
                    .background(quiet.copy(alpha = 0.18f), CircleShape),
            )
        } else {
            Spacer(Modifier.size(size))
        }
        tile.isFolder -> FolderTile(tile.folderIcons.orEmpty(), size, folderPlate, quiet)
        tile.icon != null -> Image(
            painter = rememberDrawablePainter(tile.icon),
            contentDescription = null,
            modifier = Modifier.size(size),
        )
        else -> Box(Modifier.size(size).background(quiet.copy(alpha = 0.18f), CircleShape))
    }
}

@Composable
private fun FolderTile(icons: List<Drawable?>, size: Dp, plate: Color, quiet: Color) {
    val mini = size * 0.34f
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.3f))
            .background(plate),
        contentAlignment = Alignment.Center,
    ) {
        Column {
            for (r in 0 until 2) {
                Row {
                    for (c in 0 until 2) {
                        val icon = icons.getOrNull(r * 2 + c)
                        Box(Modifier.padding(size * 0.04f).size(mini)) {
                            if (icon != null) {
                                Image(
                                    painter = rememberDrawablePainter(icon),
                                    contentDescription = null,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Box(Modifier.fillMaxSize().background(quiet.copy(alpha = 0.2f), CircleShape))
                            }
                        }
                    }
                }
            }
        }
    }
}
