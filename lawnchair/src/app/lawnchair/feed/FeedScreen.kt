package app.lawnchair.feed

import android.Manifest
import android.content.BroadcastReceiver
import android.content.IntentFilter
import androidx.compose.runtime.DisposableEffect
import androidx.core.content.ContextCompat
import android.content.Context
import android.content.pm.PackageManager
import android.content.Intent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.rememberTextMeasurer
import kotlin.math.max
import kotlin.math.min
import android.provider.ContactsContract
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Thunderstorm
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Umbrella
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lawnchair.smartspace.glance.GlanceF1
import app.lawnchair.ui.theme.LawnchairTheme
import app.lawnchair.ui.theme.isSelectedThemeDark
import coil.compose.AsyncImage
import coil.request.ImageRequest
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import com.android.launcher3.R
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val CardShape = RoundedCornerShape(24.dp)
private val PillShape = RoundedCornerShape(percent = 50)
private val Papaya = Color(0xFFFF8000)

/** How cards look: frosted glass over the blurred wallpaper, or Material 3 surfaces. */
private data class FeedLook(val glass: Boolean, val liquid: Boolean)

/**
 * The feed's colours, all derived from the background the feed itself draws, never from the
 * launcher's workspace text colour. With glass on, the background is the blurred wallpaper under
 * a strong [scrim] (dark 80% or light 88%), so even an unblurred white or black wallpaper ends up
 * a calm, near-solid surface; without glass it is the Material surface.
 *
 * Surfaces (glass): dark cards are 14% white with a 19% white rim and pills 16% white, which keeps
 * a card at >= 1.44:1 against the page over any wallpaper. Light cards are 94% white (pills 98%)
 * over a slightly grey scrim (#D8DBE1 at 88%) with an 8% black rim, >= 1.31:1 even over a white
 * wallpaper.
 *
 * Text: headlines are the full text colour. Secondary text (date/weather, snippet, source and age,
 * pill detail) starts at 80% and is raised until it reads at 7:1 on the page, a card and a pill
 * over a mid-grey wallpaper (the usual blurred case), and never below 4.5:1 over the worst
 * wallpaper (white under the dark scrim, black under the light one). Footer icons are 88% and
 * checked to 4.5:1 the same way. The accent is checked against the page and the card at runtime.
 */
@Immutable
private data class FeedPalette(
    val dark: Boolean,
    /** Drawn over the (blurred) wallpaper; null when the feed has a solid surface. */
    val scrim: Color?,
    val page: Color,
    val card: Color,
    val text: Color,
    val textSecondary: Color,
    /** Footer action icons (heart, share, overflow). */
    val icon: Color,
    val accent: Color,
    val cardFill: Color,
    val cardRim: Color,
    val pillFill: Color,
    /** The small circle behind team crests and site icons, so dark logos show on a dark card. */
    val badge: Color,
    val badgeRim: Color,
    val placeholder: Color,
    val shimmer: Color,
)

private val LocalFeedPalette = staticCompositionLocalOf<FeedPalette> { error("FeedPalette not provided") }

/**
 * Whether the feed is fully open. Menus close as soon as it starts closing: a Compose popup is its
 * own focused window with its own back callback, and one left open over the home screen took the
 * next back swipe there and was torn down mid-gesture.
 */
private val LocalFeedShown = compositionLocalOf { true }

private val ScrimDark = Color(0xFF0E0F12)
private val ScrimLight = Color(0xFFD8DBE1)
private val InkLight = Color(0xFF15161A)

private fun contrast(a: Color, b: Color): Float {
    val la = a.luminance()
    val lb = b.luminance()
    return (max(la, lb) + 0.05f) / (min(la, lb) + 0.05f)
}

/** [color], moved towards [toward] until it reads at [min]:1 on every one of [backgrounds]. */
private fun readable(color: Color, backgrounds: List<Color>, toward: Color, min: Float = 4.5f): Color {
    val base = color.copy(alpha = 1f)
    var c = base
    var t = 0f
    while (t < 1f && backgrounds.any { contrast(c, it) < min }) {
        t += 0.1f
        c = lerp(base, toward, t.coerceAtMost(1f))
    }
    return c
}

/** The lowest alpha of [text] from [from] that reads at [min]:1 on every one of [backgrounds]. */
private fun alphaFor(text: Color, backgrounds: List<Color>, from: Float, min: Float): Float {
    var a = from
    while (a < 1f && backgrounds.any { contrast(text.copy(alpha = a).compositeOver(it), it) < min }) a += 0.02f
    return a.coerceAtMost(1f)
}

/**
 * One colour equal to [black] of black, then [white] of white, layered over anything: what a card
 * draws behind its text so it stays readable however bright the wallpaper under the glass is.
 */
private fun layeredTint(black: Float, white: Float): Color {
    val alpha = 1f - (1f - white) * (1f - black)
    if (alpha <= 0f) return Color.Transparent
    val grey = (white / alpha).coerceIn(0f, 1f)
    return Color(grey, grey, grey, alpha)
}

/** The lightest black tint (with [white] on top) that keeps [text] at [min]:1 over [page]. */
private fun darkSurface(text: Color, page: Color, white: Float, from: Float, min: Float = 4.5f): Color {
    var black = from
    while (black < 0.85f && contrast(text, layeredTint(black, white).compositeOver(page)) < min) black += 0.02f
    return layeredTint(black, white)
}

@Composable
private fun rememberFeedPalette(look: FeedLook, dark: Boolean, opacity: Float): FeedPalette {
    val cs = MaterialTheme.colorScheme
    return remember(look, dark, cs, opacity) {
        val text = if (dark) Color.White else InkLight
        val scrim: Color?
        val page: Color
        val pageTypical: Color
        val cardFill: Color
        val cardRim: Color
        val pillFill: Color
        val placeholder: Color
        if (look.glass) {
            // The "Background opacity" setting: how much of the blurred wallpaper the scrim hides.
            scrim = if (dark) ScrimDark.copy(alpha = opacity) else ScrimLight.copy(alpha = opacity)
            // Worst case behind the scrim: the opposite extreme of wallpaper.
            page = scrim.compositeOver(if (dark) Color.White else Color.Black)
            // The usual case: a blurred wallpaper averages out to something mid-grey.
            pageTypical = scrim.compositeOver(Color(0xFF808080))
            // Dark cards: a black tint under a faint white frost, as dark as it must be for the
            // headline to read at 4.5:1 even over a white wallpaper at this opacity.
            cardFill = if (dark) darkSurface(text, page, white = 0.10f, from = 0.20f) else Color.White.copy(alpha = 0.94f)
            cardRim = if (dark) Color.White.copy(alpha = 0.19f) else Color.Black.copy(alpha = 0.08f)
            pillFill = if (dark) darkSurface(text, page, white = 0.13f, from = 0.16f) else Color.White.copy(alpha = 0.98f)
            placeholder = if (dark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f)
        } else {
            scrim = null
            page = cs.surface
            pageTypical = page
            cardFill = cs.surfaceContainer
            cardRim = Color.Transparent
            pillFill = cs.secondaryContainer
            placeholder = cs.surfaceContainerHighest
        }
        val card = cardFill.compositeOver(page)
        val pill = pillFill.compositeOver(page)
        val worst = listOf(page, card, pill)
        val typical = listOf(pageTypical, cardFill.compositeOver(pageTypical), pillFill.compositeOver(pageTypical))
        val secondaryAlpha = alphaFor(text, worst, alphaFor(text, typical, 0.80f, 7f), 4.5f)
        val iconAlpha = alphaFor(text, worst, 0.88f, 4.5f)
        FeedPalette(
            dark = dark,
            scrim = scrim,
            page = page,
            card = card,
            text = text,
            textSecondary = text.copy(alpha = secondaryAlpha),
            icon = text.copy(alpha = iconAlpha),
            accent = readable(cs.primary, listOf(page, card), toward = text),
            cardFill = cardFill,
            cardRim = cardRim,
            pillFill = pillFill,
            badge = Color.White,
            badgeRim = if (dark) Color.Transparent else Color.Black.copy(alpha = 0.10f),
            placeholder = placeholder,
            shimmer = if (dark) Color.White.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.7f),
        )
    }
}

/** A logo on a small light circle, so a dark crest or icon shows on a dark surface. */
@Composable
private fun LogoBadge(model: Any, size: Dp, padding: Dp = 2.dp) {
    val palette = LocalFeedPalette.current
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(palette.badge, CircleShape)
            .border(1.dp, palette.badgeRim, CircleShape)
            .padding(padding),
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(model = model, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().clip(CircleShape))
    }
}

/** Card and pill surfaces: with glass a faint fill and rim over the scrim, else Material containers. */
@Composable
private fun Modifier.feedSurface(look: FeedLook, shape: Shape, tonal: Boolean = false): Modifier {
    val palette = LocalFeedPalette.current
    val fill = if (tonal) palette.pillFill else palette.cardFill
    return if (look.glass) {
        val rim = if (look.liquid) {
            Brush.verticalGradient(listOf(palette.cardRim.copy(alpha = (palette.cardRim.alpha * 1.6f).coerceAtMost(0.4f)), palette.cardRim.copy(alpha = palette.cardRim.alpha * 0.8f)))
        } else {
            SolidColor(palette.cardRim)
        }
        this
            .clip(shape)
            .background(fill, shape)
            .border(1.dp, rim, shape)
    } else {
        this.clip(shape).background(fill, shape)
    }
}

/**
 * Origami: the feed's UI. Greeting and date/weather, a row of compact pills (football,
 * F1, weather), then "For you": one large story, the rest compact. Two columns on the inner
 * screen (600 dp and wider). Pull down to refresh; each story has More/Less like this, Not
 * interested in its source, and Hide.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedScreen(panel: FeedPanelView, overlay: FoldFeedOverlay) {
    val context = LocalContext.current
    val glassConfig = remember { overlay.glassConfig(context) }
    val look = remember(glassConfig) { FeedLook(glass = panel.isGlass, liquid = glassConfig?.liquidGlass == true) }
    // The feed paints its own background (a scrim over the wallpaper, or the surface), so it can
    // follow the app theme either way.
    val dark = isSelectedThemeDark
    SideEffect { overlay.panelIsDark = dark }

    val store = remember { FeedStore.get(context) }
    val opacitySetting by store.backgroundOpacity.collectAsState()
    val opacity = remember(opacitySetting, dark) { store.backgroundOpacityFor(dark) }

    LawnchairTheme(darkTheme = dark) {
        val palette = rememberFeedPalette(look, dark, opacity)
        MaterialTheme(colorScheme = MaterialTheme.colorScheme.copy(primary = palette.accent, onSurface = palette.text, onSurfaceVariant = palette.textSecondary)) {
            CompositionLocalProvider(
                LocalFeedPalette provides palette,
                LocalContentColor provides palette.text,
                LocalFeedShown provides panel.shown.value,
            ) {
                FeedContent(panel, overlay, look)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FeedContent(panel: FeedPanelView, overlay: FoldFeedOverlay, look: FeedLook) {
    val context = LocalContext.current
    val palette = LocalFeedPalette.current
    run {
        val repo = remember { FeedRepository.get(context) }
        val store = remember { FeedStore.get(context) }
        val state by repo.state.collectAsState()
        val liked by store.liked.collectAsState()
        val snackbar = remember { SnackbarHostState() }
        // Fold: an Undo snackbar doesn't outlive the feed (Enhanced Feed does the same): closing the
        // feed dismisses it, so it isn't still waiting the next time the feed opens.
        val feedShown = panel.shown.value
        LaunchedEffect(feedShown) { if (!feedShown) snackbar.currentSnackbarData?.dismiss() }
        val scope = rememberCoroutineScope()
        // Owned by the panel view, not this composition (see FeedPanelView.gridState).
        val gridState = panel.gridState
        val insets = panel.insets.value
        val density = LocalDensity.current
        val top = with(density) { insets.top.toDp() }
        val bottom = with(density) { insets.bottom.toDp() }
        val start = with(density) { insets.left.toDp() }
        val end = with(density) { insets.right.toDp() }

        // Cards are revealed progressively: the first screen at once, each later one only when its
        // picture question is settled (decoded, or none) or after REVEAL_TIMEOUT_MS, so a card
        // never appears and then changes shape. Appending at the end never moves what is above.
        val allStories = state.items
        val revealedCount = FeedViewMemory.revealed.value.coerceAtLeast(FIRST_SCREEN)
        val stories = if (allStories.size > revealedCount) allStories.take(revealedCount) else allStories
        val gated = stories.size < allStories.size

        // Remember where the list is (first visible key + offset), and tell the repository
        // whether it may reorder (only while the list sits at the very top).
        LaunchedEffect(gridState) {
            snapshotFlow {
                val index = gridState.firstVisibleItemIndex
                val offset = gridState.firstVisibleItemScrollOffset
                val key = gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.key
                Triple(index, offset, key)
            }.collect { (index, offset, key) ->
                repo.scrolledDown = index > 0 || offset > 0
                if (key != null) {
                    FeedViewMemory.anchorKey = key
                    FeedViewMemory.anchorOffset = offset
                }
            }
        }

        // A new panel (the launcher was recreated) puts the list back where it was, by key.
        LaunchedEffect(Unit) {
            val key = FeedViewMemory.anchorKey ?: return@LaunchedEffect
            if (gridState.firstVisibleItemIndex != 0 || gridState.firstVisibleItemScrollOffset != 0) return@LaunchedEffect
            val items = snapshotFlow { repo.state.value.items }.first { it.isNotEmpty() }
            val storyIndex = items.indexOfFirst { it.id == key }
            if (storyIndex >= 0 && storyIndex + REVEAL_AHEAD > FeedViewMemory.revealed.value) {
                FeedViewMemory.revealed.value = storyIndex + REVEAL_AHEAD
            }
            val headerCount = if (repo.state.value.strip.isNotEmpty()) 3 else 2
            val index = when {
                storyIndex >= 0 -> headerCount + storyIndex
                key == "header" -> 0
                key == "strip" -> 1
                key == "foryou" -> headerCount - 1
                else -> return@LaunchedEffect
            }
            snapshotFlow { gridState.layoutInfo.totalItemsCount }.first { it > index }
            gridState.scrollToItem(index, FeedViewMemory.anchorOffset)
        }

        // A reaction on a card applies to the whole cluster; source and heart follow the lead story.
        val react: (FeedCluster, Reaction) -> Unit = { cluster, reaction ->
            val item = cluster.lead
            val snapshot = store.snapshot()
            val message = when (reaction) {
                Reaction.MORE -> {
                    FeedLearning.moreLikeThis(store, item)
                    context.getString(R.string.fold_feed_done_more)
                }
                Reaction.LESS -> {
                    FeedLearning.lessLikeThis(store, cluster)
                    context.getString(R.string.fold_feed_done_less)
                }
                Reaction.MUTE -> {
                    val label = FeedLearning.sourceLabel(store, item)
                    FeedLearning.notInterested(store, item)
                    context.getString(R.string.fold_feed_done_muted, label)
                }
                Reaction.HIDE -> {
                    FeedLearning.hide(store, cluster)
                    context.getString(R.string.fold_feed_done_hidden)
                }
            }
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                // An action label makes Material 3 default to Indefinite, so the Undo never went away.
                val result = snackbar.showSnackbar(
                    message,
                    actionLabel = context.getString(R.string.fold_feed_undo),
                    withDismissAction = false,
                    duration = SnackbarDuration.Long,
                )
                if (result == SnackbarResult.ActionPerformed) store.restore(snapshot)
            }
        }

        val toggleLike: (FeedCluster) -> Unit = { cluster ->
            val item = cluster.lead
            val likedIds = store.liked.value
            if (cluster.items.any { it.id in likedIds }) {
                store.unlikeAll(cluster.items.map { it.id })
                FeedLearning.undoMoreLikeThis(store, item)
            } else {
                store.setLiked(item.id, true)
                FeedLearning.moreLikeThis(store, item)
                scope.launch {
                    snackbar.currentSnackbarData?.dismiss()
                    snackbar.showSnackbar(context.getString(R.string.fold_feed_done_more))
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.scrim ?: palette.page),
        ) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth >= 600.dp
                val side = if (wide) 24.dp else 16.dp
                // Picture sizes, exactly as the cards lay them out, so prefetched bitmaps are
                // decoded at display size and hit Coil's memory cache when the card shows.
                val contentWidth = maxWidth - start - end - side * 2
                val laneWidth = if (wide) (contentWidth - 12.dp) / 2 else contentWidth
                val laneW = with(density) { laneWidth.roundToPx() }
                val leadW = with(density) { contentWidth.roundToPx() }
                val leadH = if (wide) leadW / 2 else leadW * 9 / 16
                val laneH = laneW * 9 / 16
                val lanes = if (wide) 2 else 1
                SideEffect {
                    if (panel.lanes != lanes) {
                        val was = panel.lanes
                        panel.lanes = lanes
                        if (was != 0) overlay.logPanelState("lanes $was -> $lanes")
                    }
                }
                val baseFling = androidx.compose.foundation.gestures.ScrollableDefaults.flingBehavior()
                val maxFling = remember(context) { android.view.ViewConfiguration.get(context).scaledMaximumFlingVelocity.toFloat() }
                val flingBehavior = remember(baseFling, panel, maxFling) { FeedFlingBehavior(baseFling, panel, maxFling) }

                // Ahead of the viewport: find and decode the next REVEAL_AHEAD cards' pictures,
                // and reveal cards as their pictures settle.
                LaunchedEffect(allStories, laneW, leadW) {
                    if (allStories.isEmpty() || laneW <= 0) return@LaunchedEffect
                    val indexOf = HashMap<Any, Int>(allStories.size).apply { allStories.forEachIndexed { i, c -> put(c.id, i) } }
                    val lastVisible = snapshotFlow {
                        gridState.layoutInfo.visibleItemsInfo.maxOfOrNull { indexOf[it.key] ?: -1 } ?: -1
                    }.distinctUntilChanged()
                    combine(lastVisible, FeedImages.settledCount) { last, _ -> last }.collectLatest { last ->
                        while (true) {
                            val shown = FeedViewMemory.revealed.value.coerceAtLeast(FIRST_SCREEN).coerceAtMost(allStories.size)
                            val window = (maxOf(last, shown - 1) + REVEAL_AHEAD).coerceAtMost(allStories.lastIndex)
                            for (i in 0..window) {
                                val item = allStories[i].lead
                                if (i == 0) FeedImages.prefetch(context, item, leadW, leadH) else FeedImages.prefetch(context, item, laneW, laneH)
                            }
                            var r = shown
                            while (r < allStories.size && r <= window) {
                                val item = allStories[r].lead
                                if (!FeedImages.isSettled(context, item) && FeedImages.waitedMs(item) < REVEAL_TIMEOUT_MS) break
                                r++
                            }
                            if (r > FeedViewMemory.revealed.value) FeedViewMemory.revealed.value = r
                            if (r >= allStories.size || r > window) break
                            delay((REVEAL_TIMEOUT_MS - FeedImages.waitedMs(allStories[r].lead)).coerceIn(50L, REVEAL_TIMEOUT_MS))
                        }
                    }
                }
                PullToRefreshBox(
                    isRefreshing = state.refreshing && state.items.isNotEmpty(),
                    onRefresh = { repo.refresh() },
                    modifier = Modifier.fillMaxSize(),
                ) {
                    LazyVerticalStaggeredGrid(
                        columns = StaggeredGridCells.Fixed(if (wide) 2 else 1),
                        state = gridState,
                        modifier = Modifier.fillMaxSize(),
                        flingBehavior = flingBehavior,
                        contentPadding = PaddingValues(start = start + side, end = end + side, top = top + 16.dp, bottom = bottom + 24.dp),
                        verticalItemSpacing = 12.dp,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item(key = "header", span = StaggeredGridItemSpan.FullLine) {
                            FeedHeader(
                                look = look,
                                weather = state.strip.filterIsInstance<StripItem.Weather>().firstOrNull(),
                                onRefresh = { repo.refresh() },
                                onCustomise = overlay::openSettings,
                            )
                        }
                        if (state.strip.isNotEmpty()) {
                            item(key = "strip", span = StaggeredGridItemSpan.FullLine) {
                                PillRow(
                                    pills = state.strip,
                                    look = look,
                                    onOpen = { overlay.openUrl(it) },
                                    modifier = Modifier.onGloballyPositioned { c ->
                                        val b = c.boundsInRoot()
                                        panel.stripBounds.set(0, b.top.roundToInt(), panel.width, b.bottom.roundToInt())
                                    },
                                )
                            }
                        } else {
                            panel.stripBounds.setEmpty()
                        }
                        item(key = "foryou", span = StaggeredGridItemSpan.FullLine) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.fold_feed_for_you),
                                    style = MaterialTheme.typography.titleMedium.withShadow(backdropShadow()),
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.text,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = overlay::openSettings) {
                                    Text(stringResource(R.string.fold_feed_customise), color = palette.accent, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge.withShadow(backdropShadow()))
                                }
                            }
                        }

                        if (stories.isEmpty()) {
                            item(key = "status", span = StaggeredGridItemSpan.FullLine) {
                                StatusCard(state = state, look = look, onRetry = { repo.refresh() }, onCustomise = overlay::openSettings)
                            }
                        } else {
                            items(
                                items = stories,
                                key = { it.id },
                                span = { if (it.id == stories.first().id) StaggeredGridItemSpan.FullLine else StaggeredGridItemSpan.SingleLane },
                            ) { cluster ->
                                StoryCard(
                                    cluster = cluster,
                                    look = look,
                                    allowPendingSlot = remember(cluster.id) { stories.indexOfFirst { it.id == cluster.id } in 0 until FIRST_SCREEN },
                                    lead = cluster.id == stories.first().id,
                                    wide = wide,
                                    liked = cluster.items.any { it.id in liked },
                                    onOpen = { overlay.openStory(it) },
                                    onLike = { toggleLike(cluster) },
                                    onShare = { shareStory(context, cluster.lead) },
                                    onReact = { react(cluster, it) },
                                )
                            }
                            if (gated) {
                                item(key = "more", span = StaggeredGridItemSpan.FullLine) {
                                    Box(Modifier.fillMaxWidth().padding(vertical = 20.dp), contentAlignment = Alignment.Center) {
                                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp, color = palette.textSecondary)
                                    }
                                }
                            } else {
                                item(key = "footer", span = StaggeredGridItemSpan.FullLine) {
                                    Footer(state = state, onCustomise = overlay::openSettings)
                                }
                            }
                        }
                    }
                }
            }
            // Fold: once the list scrolls, a band matching the feed background backs the status
            // bar and fades out below it, so the status icons stay readable and cards slide
            // softly under them instead of being cut at the top edge (like Discover).
            val scrolled by remember(gridState) {
                derivedStateOf { gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0 }
            }
            val scrimAlpha by animateFloatAsState(if (scrolled) 1f else 0f, label = "statusScrim")
            if (scrimAlpha > 0f && top > 0.dp) {
                val band = palette.scrim?.let { it.copy(alpha = maxOf(it.alpha, 0.9f)) } ?: palette.page
                val fade = 20.dp
                val solidStop = top / (top + fade)
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(top + fade)
                        .graphicsLayer { alpha = scrimAlpha }
                        .background(
                            Brush.verticalGradient(
                                0f to band,
                                solidStop * 0.7f to band,
                                solidStop to band.copy(alpha = band.alpha * 0.75f),
                                1f to band.copy(alpha = 0f),
                            ),
                        ),
                )
            }
            // Stories that arrived while you were reading wait here instead of reshuffling the list.
            AnimatedVisibility(
                visible = state.newStories,
                enter = fadeIn() + slideInVertically { -it },
                exit = fadeOut() + slideOutVertically { -it },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = top + 12.dp),
            ) {
                NewStoriesPill(onClick = {
                    scope.launch {
                        FeedImages.forgetLayouts()
                        FeedViewMemory.revealed.value = 0
                        repo.applyPending()
                        gridState.scrollToItem(0)
                    }
                })
            }
            SnackbarHost(
                hostState = snackbar,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = bottom + 8.dp, start = 16.dp, end = 16.dp),
            )
        }
    }
}

enum class Reaction { MORE, LESS, MUTE, HIDE }

/** Story cards shown at once when the feed opens; later ones wait for their picture. */
private const val FIRST_SCREEN = 6

/** How many cards beyond the last visible one get their pictures ready (and may be revealed). */
private const val REVEAL_AHEAD = 6

/** The longest a card waits for its picture before it is shown without one. */
private const val REVEAL_TIMEOUT_MS = 1500L

@Composable
private fun NewStoriesPill(onClick: () -> Unit) {
    val palette = LocalFeedPalette.current
    Row(
        modifier = Modifier
            .clip(PillShape)
            .background(palette.accent, PillShape)
            .clickable(onClick = onClick)
            .padding(start = 14.dp, end = 18.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val on = if (palette.accent.luminance() > 0.4f) InkLight else Color.White
        Icon(Icons.Rounded.ArrowUpward, contentDescription = null, tint = on, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.fold_feed_new_stories), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = on)
    }
}

/** A soft shadow under text drawn straight on the see-through backdrop (not on a card). */
@Composable
private fun backdropShadow(): Shadow? {
    val palette = LocalFeedPalette.current
    if (palette.scrim == null) return null
    return if (palette.dark) {
        Shadow(color = Color.Black.copy(alpha = 0.55f), offset = Offset(0f, 1.5f), blurRadius = 8f)
    } else {
        Shadow(color = Color.White.copy(alpha = 0.7f), offset = Offset(0f, 1f), blurRadius = 8f)
    }
}

private fun TextStyle.withShadow(shadow: Shadow?): TextStyle = if (shadow == null) this else copy(shadow = shadow)

// ---- Header ----

@Composable
private fun FeedHeader(look: FeedLook, weather: StripItem.Weather?, onRefresh: () -> Unit, onCustomise: () -> Unit) {
    val context = LocalContext.current
    val name by produceState<String?>(initialValue = null) {
        value = withContext(Dispatchers.IO) { ownerFirstName(context) }
    }
    // Fold: the greeting and the date follow the wall clock: it ticks just after every full hour
    // (so midnight for the date and 05:00 / 12:00 / 18:00 for the greeting), on a date, time or
    // time zone change, and when the feed comes back into view (see rememberWallClock).
    val clock = rememberWallClock()
    val greeting = stringResource(
        when (FeedClock.greeting(clock.hour)) {
            FeedClock.Greeting.MORNING -> R.string.fold_feed_good_morning
            FeedClock.Greeting.AFTERNOON -> R.string.fold_feed_good_afternoon
            FeedClock.Greeting.EVENING -> R.string.fold_feed_good_evening
        },
    )
    val today = clock.toLocalDate()
    val date = remember(today) { DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEdMMM")).format(today) }
    var menu by remember { mutableStateOf(false) }
    val shown = LocalFeedShown.current
    LaunchedEffect(shown) { if (!shown) menu = false }

    Row(modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                text = name?.let { stringResource(R.string.fold_feed_greeting_named, greeting, it) } ?: greeting,
                style = MaterialTheme.typography.headlineMedium.withShadow(backdropShadow()),
                fontWeight = FontWeight.SemiBold,
                color = LocalFeedPalette.current.text,
                maxLines = 2,
            )
            val weatherText = weather?.let { "  ·  ${it.temperatureC}°  ${FeedStrip.describe(it.code)}" }.orEmpty()
            Text(
                text = date + weatherText,
                style = MaterialTheme.typography.bodyLarge.withShadow(backdropShadow()),
                color = LocalFeedPalette.current.textSecondary,
            )
        }
        Box {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .feedSurface(look, CircleShape, tonal = true)
                    .clickable { menu = true },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.MoreHoriz, contentDescription = stringResource(R.string.fold_feed_more_options), tint = LocalFeedPalette.current.text)
            }
            DropdownMenu(expanded = menu && shown, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.fold_feed_refresh)) },
                    leadingIcon = { Icon(Icons.Rounded.Refresh, null) },
                    onClick = {
                        menu = false
                        onRefresh()
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.fold_feed_settings_title)) },
                    leadingIcon = { Icon(Icons.Rounded.Tune, null) },
                    onClick = {
                        menu = false
                        onCustomise()
                    },
                )
            }
        }
    }
}

/** The phone owner's first name from their own contact card ("Me"), if Contacts access is granted. */
private fun ownerFirstName(context: Context): String? {
    if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
    return runCatching {
        context.contentResolver.query(
            ContactsContract.Profile.CONTENT_URI,
            arrayOf(ContactsContract.Profile.DISPLAY_NAME_PRIMARY),
            null,
            null,
            null,
        )?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.trim()?.split(' ')?.firstOrNull()?.takeIf { it.isNotBlank() } else null
        }
    }.getOrNull()
}

// ---- Pills ----

@Composable
private fun PillRow(pills: List<StripItem>, look: FeedLook, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(pills, key = { it.key }) { item ->
            Pill(item, look, onOpen)
        }
    }
}

@Composable
private fun Pill(item: StripItem, look: FeedLook, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    val (title, detail, url) = pillText(context, item)
    Row(
        modifier = Modifier
            .height(48.dp)
            .feedSurface(look, PillShape, tonal = true)
            .clickable { onOpen(url) }
            .padding(start = 14.dp, end = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PillLeading(item)
        Spacer(Modifier.width(10.dp))
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = LocalFeedPalette.current.text, maxLines = 1)
        if (detail.isNotBlank()) {
            Spacer(Modifier.width(10.dp))
            Text(
                detail,
                style = MaterialTheme.typography.bodyMedium,
                color = if (isLive(item)) MaterialTheme.colorScheme.error else LocalFeedPalette.current.textSecondary,
                fontWeight = if (isLive(item)) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
            )
        }
    }
}

private fun isLive(item: StripItem) = (item as? StripItem.Football)?.live == true || (item as? StripItem.F1)?.live == true

@Composable
private fun PillLeading(item: StripItem) {
    when (item) {
        is StripItem.Football -> {
            val logo = item.homeLogo ?: item.awayLogo
            if (logo != null) {
                LogoBadge(logo, 28.dp)
            } else {
                Dot(Color.White)
            }
        }
        is StripItem.F1 -> Dot(Papaya)
        is StripItem.Weather -> Icon(weatherIcon(item), contentDescription = null, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun Dot(color: Color, size: Dp = 12.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(color))
}

private fun weatherIcon(w: StripItem.Weather): ImageVector = when {
    w.rainAt != null -> Icons.Rounded.Umbrella
    w.code == 0 || w.code == 1 -> if (w.isDay) Icons.Rounded.WbSunny else Icons.Rounded.NightsStay
    w.code == 45 || w.code == 48 -> Icons.Rounded.Cloud
    w.code in 71..77 || w.code == 85 || w.code == 86 -> Icons.Rounded.AcUnit
    w.code >= 95 -> Icons.Rounded.Thunderstorm
    w.code in 51..67 || w.code in 80..82 -> Icons.Rounded.Umbrella
    else -> Icons.Rounded.Cloud
}

private fun timeText(context: Context, at: Long): String = DateFormat.getTimeFormat(context).format(java.util.Date(at))

/** "Tue 19:30", "Today 19:30", "Tomorrow 19:30". */
private fun dayAndTime(context: Context, at: Long): String {
    val zone = ZoneId.systemDefault()
    val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val today = LocalDate.now(zone)
    val time = timeText(context, at)
    return when (day) {
        today -> context.getString(R.string.fold_feed_today_at, time)
        today.plusDays(1) -> context.getString(R.string.fold_feed_tomorrow_at, time)
        else -> DateTimeFormatter.ofPattern("EEE", Locale.getDefault()).format(day) + " " + time
    }
}

/** Title, detail and link for a pill. */
private fun pillText(context: Context, item: StripItem): Triple<String, String, String> {
    val now = System.currentTimeMillis()
    return when (item) {
        is StripItem.Football -> {
            val scored = item.homeScore != null && item.awayScore != null
            val title = if (scored) "${item.homeName} ${item.homeScore}\u2013${item.awayScore} ${item.awayName}" else "${item.homeName} v ${item.awayName}"
            val detail = when {
                item.live -> item.status?.removePrefix("Live ")?.let { if (it == "Live") context.getString(R.string.fold_feed_live) else it }
                    ?: context.getString(R.string.fold_feed_live)
                item.status != null -> item.status
                else -> dayAndTime(context, item.kickOff)
            }
            Triple(title, detail, item.url)
        }
        is StripItem.F1 -> {
            val title = "F1 \u00B7 ${item.headline}"
            val start = item.startsAt
            val detail = when {
                start == null -> item.detail
                item.live -> "${item.detail} \u00B7 " + context.getString(R.string.fold_feed_live)
                start - now < 60 * 60_000L -> "${item.detail} " + context.getString(R.string.fold_feed_in_minutes, ((start - now) / 60_000L).toInt().coerceAtLeast(1))
                start - now < 7 * 24 * 60 * 60_000L -> "${item.detail} \u00B7 ${dayAndTime(context, start)}"
                else -> context.getString(R.string.fold_feed_in_days, ((start - now) / (24 * 60 * 60_000L)).toInt())
            }
            Triple(title, detail, if (item.live) GlanceF1.LIVE_TIMING_URL else item.url)
        }
        is StripItem.Weather -> {
            val rain = item.rainAt
            val title = if (rain != null) context.getString(R.string.fold_feed_rain_at, timeText(context, rain)) else FeedStrip.describe(item.code)
            val detail = buildString {
                append("${item.temperatureC}\u00B0")
                if (item.highC != null && item.lowC != null) append("  ${item.highC}\u00B0 / ${item.lowC}\u00B0")
            }
            Triple(title, detail, item.url)
        }
    }
}

// ---- Stories ----

/** A story's picture: [url] once known; [pending] while a lookup may still find one. */
private data class StoryImage(val url: String?, val pending: Boolean)

@Composable
private fun rememberStoryImage(item: FeedItem): StoryImage {
    val context = LocalContext.current
    val initial = remember(item.id) {
        val known = item.imageUrl ?: FeedImages.cached(context, item)?.ifEmpty { null }
        StoryImage(known, known == null && FeedImages.mayFind(context, item))
    }
    val image by produceState(initialValue = initial, item.id) {
        if (value.url == null && value.pending) value = StoryImage(FeedImages.resolve(context, item), pending = false)
    }
    return image
}

/** A soft light sweep across a placeholder while its picture loads. */
@Composable
private fun Modifier.shimmer(active: Boolean, base: Color, highlight: Color): Modifier {
    if (!active) return this.background(base)
    val transition = rememberInfiniteTransition(label = "shimmer")
    val x by transition.animateFloat(
        initialValue = -0.5f,
        targetValue = 1.5f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 1300, easing = LinearEasing), RepeatMode.Restart),
        label = "shimmerX",
    )
    return this.drawBehind {
        drawRect(base)
        val w = size.width
        drawRect(
            Brush.linearGradient(
                colors = listOf(Color.Transparent, highlight, Color.Transparent),
                start = Offset(w * x - w * 0.35f, 0f),
                end = Offset(w * x + w * 0.35f, size.height),
            ),
        )
    }
}

/**
 * One story, Discover style: a full-width picture on top (when there is one), the headline, a
 * line or two of the feed's description, then the source and age with heart (More like this),
 * share and the overflow menu. Without a picture it is the same card without the picture.
 */
@Composable
private fun StoryCard(
    cluster: FeedCluster,
    look: FeedLook,
    allowPendingSlot: Boolean,
    lead: Boolean,
    wide: Boolean,
    liked: Boolean,
    onOpen: (FeedItem) -> Unit,
    onLike: () -> Unit,
    onShare: () -> Unit,
    onReact: (Reaction) -> Unit,
) {
    val item = cluster.lead
    val palette = LocalFeedPalette.current
    var expanded by remember(cluster.id) { mutableStateOf(false) }
    val image = rememberStoryImage(item)
    var loading by remember(image.url) { mutableStateOf(image.url != null) }
    var failed by remember(image.url) { mutableStateOf(false) }
    // The card's shape is decided the first time it shows and kept for the session: with a
    // picture slot when the picture is known (or, on the first screen, still being looked up),
    // else as a text card, even if a picture turns up later. Only a first-screen lookup that
    // finds nothing can still drop its slot.
    val withSlot = remember(item.id) {
        FeedImages.layoutFor(item.id) ?: FeedImages.rememberLayout(item.id, image.url != null || (image.pending && allowPendingSlot))
    }
    val showImage = withSlot && (image.pending || image.url != null)
    val context = LocalContext.current
    val request = remember(image.url) {
        image.url?.let { ImageRequest.Builder(context).data(it).crossfade(150).build() }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .feedSurface(look, CardShape),
    ) {
        Column(Modifier.fillMaxWidth().clickable { onOpen(item) }) {
            if (showImage) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(if (lead && wide) 2f else 16f / 9f)
                        .shimmer(active = image.pending || loading, base = palette.placeholder, highlight = palette.shimmer),
                ) {
                    if (request != null && failed) {
                        // Keep the reserved space rather than collapsing the card under the finger.
                        val favicon = remember(item.publisherSite) { FeedParser.faviconUrl(item.publisherSite) }
                        if (favicon != null) {
                            Box(Modifier.align(Alignment.Center)) { LogoBadge(favicon, 40.dp, padding = 4.dp) }
                        }
                    } else if (request != null) {
                        AsyncImage(
                            model = request,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            onLoading = { loading = true },
                            onSuccess = { loading = false },
                            onError = {
                                loading = false
                                failed = true
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                        val host = remember(item.publisherSite) { FeedParser.host(item.publisherSite) }
                        if (host != null && !loading && !host.contains("news.google")) {
                            DomainChip(host, Modifier.align(Alignment.BottomEnd).padding(10.dp))
                        }
                    }
                }
            }
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleLarge.copy(
                    fontSize = if (lead && wide) 22.sp else 20.sp,
                    lineHeight = if (lead && wide) 28.sp else 26.sp,
                ),
                fontWeight = FontWeight.Medium,
                color = palette.text,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = if (showImage) 14.dp else 18.dp),
            )
            item.summary?.let { summary ->
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp),
                )
            }
            StoryFooter(item, cluster.otherSources.ifEmpty { cluster.others.distinctBy { it.publisher.lowercase() } }, expanded, { expanded = !expanded }, liked, onLike, onShare, onReact)
        }
        if (expanded && cluster.others.isNotEmpty()) {
            OtherCoverage(cluster.others, onOpen)
        }
    }
}

/**
 * Up to three other outlets' icons, overlapping, then "+4 sources", Discover style. Tapping it
 * opens the list of the other articles under the card.
 */
@Composable
private fun SourceStack(sources: List<FeedItem>, expanded: Boolean, onToggle: () -> Unit) {
    val context = LocalContext.current
    val palette = LocalFeedPalette.current
    val label = context.resources.getQuantityString(R.plurals.fold_feed_more_sources, sources.size, sources.size)
    val action = stringResource(if (expanded) R.string.fold_feed_hide_coverage else R.string.fold_feed_show_coverage)
    BoxWithConstraints {
    // Narrow: fewer icons, then no label, then nothing; never squeezes the source name.
    val room = maxWidth
    if (room < 32.dp) return@BoxWithConstraints
    val iconCount = when {
        room >= 120.dp -> 3
        room >= 100.dp -> 2
        else -> 1
    }
    // Fold: the label is "+9 sources" when it fits, else just "+9", else nothing; never an
    // ellipsised word ("+9 so…").
    val icon = 20.dp
    val step = 13.dp
    val shownCount = minOf(iconCount, sources.size)
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelLarge
    val shortLabel = stringResource(R.string.fold_feed_more_sources_short, sources.size)
    val labelRoom = room - 12.dp - (icon + step * (shownCount - 1)) - 6.dp - 1.dp
    val shownLabel = remember(label, shortLabel, labelStyle, labelRoom, density) {
        fun widthOf(text: String) = with(density) {
            textMeasurer.measure(text, style = labelStyle, maxLines = 1, softWrap = false).size.width.toDp()
        }
        when {
            widthOf(label) <= labelRoom -> label
            widthOf(shortLabel) <= labelRoom -> shortLabel
            else -> null
        }
    }
    Row(
        modifier = Modifier
            .clip(PillShape)
            .clickable(onClickLabel = action, onClick = onToggle)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val shown = sources.take(shownCount)
        Box(Modifier.width(icon + step * (shown.size - 1)).height(icon)) {
            shown.forEachIndexed { i, source ->
                val favicon = remember(source.publisherSite) { FeedParser.faviconUrl(source.publisherSite) }
                Box(
                    modifier = Modifier
                        .padding(start = step * i)
                        .size(icon)
                        .clip(CircleShape)
                        .background(palette.card, CircleShape)
                        .padding(1.5.dp),
                ) {
                    if (favicon != null) {
                        LogoBadge(favicon, icon - 3.dp, padding = 1.5.dp)
                    } else {
                        Box(
                            Modifier.fillMaxSize().clip(CircleShape).background(palette.badge),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = source.publisher.take(1).uppercase(),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                                fontWeight = FontWeight.Bold,
                                color = InkLight,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        if (shownLabel != null) {
            Spacer(Modifier.width(6.dp))
            Text(
                text = shownLabel,
                style = labelStyle,
                color = palette.textSecondary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
            )
        }
    }
    }
}

/** The other articles about the same event: icon, outlet and age, then the headline; each opens on its own. */
@Composable
private fun OtherCoverage(others: List<FeedItem>, onOpen: (FeedItem) -> Unit) {
    val palette = LocalFeedPalette.current
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Box(
            Modifier
                .padding(horizontal = 16.dp)
                .fillMaxWidth()
                .height(1.dp)
                .background(palette.cardRim.copy(alpha = maxOf(palette.cardRim.alpha, 0.12f))),
        )
        others.forEach { other ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpen(other) }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val favicon = remember(other.publisherSite) { FeedParser.faviconUrl(other.publisherSite) }
                    if (favicon != null) {
                        LogoBadge(favicon, 18.dp)
                    } else {
                        Dot(palette.accent, 14.dp)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = other.publisher,
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Text(
                        text = " \u00B7 " + timeAgo(other.publishedAt),
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.textSecondary,
                        maxLines = 1,
                    )
                }
                Text(
                    text = other.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = palette.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

/** "hollywoodreporter.com" over the bottom-right of the picture. */
@Composable
private fun DomainChip(host: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(PillShape)
            .background(Color.Black.copy(alpha = 0.6f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Link, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text(host, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1)
    }
}

@Composable
private fun StoryFooter(
    item: FeedItem,
    otherSources: List<FeedItem>,
    expanded: Boolean,
    onToggleSources: () -> Unit,
    liked: Boolean,
    onLike: () -> Unit,
    onShare: () -> Unit,
    onReact: (Reaction) -> Unit,
) {
    val palette = LocalFeedPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Source, age and the other outlets share what the action buttons leave. The source name
        // comes first (up to 62% of that space, at least ~80 dp on any card), then the age; the
        // "+N sources" stack takes the rest and shrinks (fewer icons, then no label) before the
        // name is ever ellipsised to nothing.
        BoxWithConstraints(Modifier.weight(1f)) {
            val nameMax = (maxWidth * 0.62f).coerceAtLeast(minOf(80.dp, maxWidth - 44.dp).coerceAtLeast(0.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val favicon = remember(item.publisherSite) { FeedParser.faviconUrl(item.publisherSite) }
                if (favicon != null) {
                    LogoBadge(favicon, 22.dp)
                } else {
                    Dot(palette.accent, 16.dp)
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = item.publisher,
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.textSecondary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = nameMax),
                )
                Text(
                    text = " \u00B7 " + timeAgo(item.publishedAt),
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.textSecondary,
                    maxLines = 1,
                    softWrap = false,
                )
                if (otherSources.isNotEmpty()) {
                    Box(Modifier.weight(1f).padding(start = 4.dp), contentAlignment = Alignment.CenterStart) {
                        SourceStack(otherSources, expanded, onToggleSources)
                    }
                }
            }
        }
        val likeLabel = stringResource(R.string.fold_feed_more_like_this)
        IconToggleButton(checked = liked, onCheckedChange = { onLike() }, modifier = Modifier.size(44.dp)) {
            Icon(
                imageVector = if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDescription = likeLabel,
                tint = if (liked) palette.accent else palette.icon,
                modifier = Modifier.size(24.dp),
            )
        }
        IconButton(onClick = onShare, modifier = Modifier.size(44.dp)) {
            Icon(Icons.Rounded.Share, contentDescription = stringResource(R.string.fold_feed_share), tint = palette.icon, modifier = Modifier.size(24.dp))
        }
        StoryMenu(item, onReact)
    }
}

/** The Android share sheet with the headline and the article link (the publisher's, when known). */
private fun shareStory(context: Context, item: FeedItem) {
    val link = FeedImages.shareLink(item)
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, item.title)
        .putExtra(Intent.EXTRA_TEXT, "${item.title}\n$link")
    runCatching { context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

@Composable
private fun StoryMenu(item: FeedItem, onReact: (Reaction) -> Unit) {
    val context = LocalContext.current
    val palette = LocalFeedPalette.current
    var open by remember { mutableStateOf(false) }
    val shown = LocalFeedShown.current
    LaunchedEffect(shown) { if (!shown) open = false }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.size(44.dp)) {
            Icon(Icons.Rounded.MoreVert, contentDescription = stringResource(R.string.fold_feed_more_options), tint = palette.icon, modifier = Modifier.size(24.dp))
        }
        DropdownMenu(expanded = open && shown, onDismissRequest = { open = false }) {
            val label = remember(item.id) { FeedLearning.sourceLabel(FeedStore.get(context), item) }
            listOf(
                Triple(Reaction.LESS, Icons.Rounded.ThumbDown, stringResource(R.string.fold_feed_less_like_this)),
                Triple(Reaction.MUTE, Icons.Rounded.Block, stringResource(R.string.fold_feed_not_interested, label)),
                Triple(Reaction.HIDE, Icons.Rounded.VisibilityOff, stringResource(R.string.fold_feed_hide_story)),
            ).forEach { (reaction, icon, text) ->
                DropdownMenuItem(
                    text = { Text(text) },
                    leadingIcon = { Icon(icon, null) },
                    onClick = {
                        open = false
                        onReact(reaction)
                    },
                )
            }
        }
    }
}

@Composable
private fun StatusCard(state: FeedRepository.State, look: FeedLook, onRetry: () -> Unit, onCustomise: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .feedSurface(look, CardShape)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        when {
            !state.loaded || state.refreshing -> {
                CircularProgressIndicator()
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.fold_feed_loading), style = MaterialTheme.typography.bodyLarge)
            }
            state.error -> {
                Text(stringResource(R.string.fold_feed_error), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(12.dp))
                FilledTonalButton(onClick = onRetry) { Text(stringResource(R.string.fold_feed_retry)) }
            }
            else -> {
                Text(stringResource(R.string.fold_feed_empty), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(12.dp))
                FilledTonalButton(onClick = onCustomise) { Text(stringResource(R.string.fold_feed_customise)) }
            }
        }
    }
}

@Composable
private fun Footer(state: FeedRepository.State, onCustomise: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.fold_feed_caught_up), style = MaterialTheme.typography.titleSmall)
        val sub = if (state.error) {
            stringResource(R.string.fold_feed_offline)
        } else if (state.updatedAt > 0) {
            stringResource(R.string.fold_feed_updated, timeAgo(state.updatedAt))
        } else {
            null
        }
        if (sub != null) {
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton(onClick = onCustomise) { Text(stringResource(R.string.fold_feed_settings_title)) }
    }
}

/** "now", "5m", "3h", "2d". */
private fun timeAgo(at: Long): String {
    val minutes = ((System.currentTimeMillis() - at) / 60_000L).coerceAtLeast(0)
    return when {
        minutes < 1 -> "now"
        minutes < 60 -> "${minutes}m"
        minutes < 24 * 60 -> "${minutes / 60}h"
        else -> "${minutes / (24 * 60)}d"
    }
}

/**
 * The grid's standard fling (Compose's spline decay, exactly as on the cover), started with the
 * release velocity the feed panel measured itself from every event of the gesture when that is
 * clearly faster in the same direction than what Compose measured. Compose tracks the pointer from
 * the window's raw screen coordinates; after a fold/unfold those (or the events Compose got) can
 * disagree with the view, and a fast swipe came out as a crawl that stopped dead on release. On a
 * normal screen the two velocities match and nothing changes. Logged under FoldFeed.
 */
private class FeedFlingBehavior(
    private val base: androidx.compose.foundation.gestures.FlingBehavior,
    private val panel: FeedPanelView,
    private val maxVelocity: Float,
) : androidx.compose.foundation.gestures.FlingBehavior {
    override suspend fun androidx.compose.foundation.gestures.ScrollScope.performFling(initialVelocity: Float): Float {
        val own = panel.takeReleaseVelocity()
        var velocity = initialVelocity
        if (own != null && kotlin.math.abs(own) > kotlin.math.abs(initialVelocity) * 1.25f &&
            (kotlin.math.abs(initialVelocity) < 1f || kotlin.math.sign(own) == kotlin.math.sign(initialVelocity))
        ) {
            velocity = own.coerceIn(-maxVelocity, maxVelocity)
        }
        android.util.Log.d(
            FoldFeedOverlay.FEED_TAG,
            "fling: compose=${initialVelocity.toInt()} panel=${own?.toInt()} used=${velocity.toInt()} lanes=${panel.lanes}",
        )
        return with(base) { performFling(velocity) }
    }
}

/**
 * Fold: the local date and time, kept current for the header (greeting and date). The feed panel
 * stays composed across opens, so a clock read once goes stale. Updates just after every full hour
 * ([FeedClock.millisUntilNextHour]; the wait is recomputed after every update and on a time or zone
 * change), on ACTION_DATE_CHANGED / TIME_SET / TIMEZONE_CHANGED (a delay counts uptime, which stops
 * while the phone sleeps, so the broadcast catches a boundary slept through), and whenever the feed
 * is shown again. Same behaviour as Enhanced Feed's rememberWallClock (docs/PARITY.md).
 */
@Composable
private fun rememberWallClock(): LocalDateTime {
    val context = LocalContext.current
    val shown = LocalFeedShown.current
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    // Bumped by a clock change, so the wait below starts again from the new clock.
    var clockChanges by remember { mutableStateOf(0) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                now = LocalDateTime.now()
                clockChanges++
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        val registered = runCatching {
            ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }.isSuccess
        onDispose { if (registered) runCatching { context.unregisterReceiver(receiver) } }
    }
    LaunchedEffect(shown) { if (shown) now = LocalDateTime.now() }
    LaunchedEffect(clockChanges) {
        while (true) {
            delay(FeedClock.millisUntilNextHour(LocalDateTime.now()))
            now = LocalDateTime.now()
        }
    }
    return now
}
