package app.lawnchair.feed

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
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
import androidx.compose.material.icons.rounded.ThumbUp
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
import androidx.compose.material3.MaterialTheme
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
import com.android.launcher3.R
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val CardShape = RoundedCornerShape(24.dp)
private val ImageShape = RoundedCornerShape(18.dp)
private val PillShape = RoundedCornerShape(percent = 50)
private val Papaya = Color(0xFFFF8000)

/** How cards look: frosted glass over the blurred wallpaper, or Material 3 surfaces. */
private data class FeedLook(val glass: Boolean, val liquid: Boolean)

@Composable
private fun Modifier.feedSurface(look: FeedLook, shape: Shape, tonal: Boolean = false): Modifier {
    return if (look.glass) {
        val rim = if (look.liquid) {
            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.42f), Color.White.copy(alpha = 0.12f)))
        } else {
            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.28f), Color.White.copy(alpha = 0.28f)))
        }
        this
            .clip(shape)
            .background(Color.White.copy(alpha = if (tonal) 0.18f else 0.14f), shape)
            .border(if (look.liquid) 1.5.dp else 1.dp, rim, shape)
    } else {
        val color = if (tonal) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer
        this.clip(shape).background(color, shape)
    }
}

/**
 * Fold Launcher: the feed's UI. Greeting and date/weather, a row of compact pills (football,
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
    val dark = if (look.glass) true else isSelectedThemeDark
    SideEffect { overlay.panelIsDark = dark }

    LawnchairTheme(darkTheme = dark) {
        val repo = remember { FeedRepository.get(context) }
        val store = remember { FeedStore.get(context) }
        val state by repo.state.collectAsState()
        val snackbar = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()
        val gridState = rememberLazyStaggeredGridState()
        val insets = panel.insets.value
        val density = LocalDensity.current
        val top = with(density) { insets.top.toDp() }
        val bottom = with(density) { insets.bottom.toDp() }
        val start = with(density) { insets.left.toDp() }
        val end = with(density) { insets.right.toDp() }

        LaunchedEffect(panel.scrollToTopRequest.value) {
            if (panel.scrollToTopRequest.value > 0) gridState.scrollToItem(0)
        }

        val react: (FeedItem, Reaction) -> Unit = { item, reaction ->
            val snapshot = store.snapshot()
            val message = when (reaction) {
                Reaction.MORE -> {
                    FeedLearning.moreLikeThis(store, item)
                    context.getString(R.string.fold_feed_done_more)
                }
                Reaction.LESS -> {
                    FeedLearning.lessLikeThis(store, item)
                    context.getString(R.string.fold_feed_done_less)
                }
                Reaction.MUTE -> {
                    val label = FeedLearning.sourceLabel(store, item)
                    FeedLearning.notInterested(store, item)
                    context.getString(R.string.fold_feed_done_muted, label)
                }
                Reaction.HIDE -> {
                    FeedLearning.hide(store, item)
                    context.getString(R.string.fold_feed_done_hidden)
                }
            }
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                val result = snackbar.showSnackbar(message, actionLabel = context.getString(R.string.fold_feed_undo), withDismissAction = false)
                if (result == SnackbarResult.ActionPerformed) store.restore(snapshot)
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(if (look.glass) Modifier else Modifier.background(MaterialTheme.colorScheme.surface)),
        ) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth >= 600.dp
                val side = if (wide) 24.dp else 16.dp
                PullToRefreshBox(
                    isRefreshing = state.refreshing && state.items.isNotEmpty(),
                    onRefresh = { repo.refresh() },
                    modifier = Modifier.fillMaxSize(),
                ) {
                    LazyVerticalStaggeredGrid(
                        columns = StaggeredGridCells.Fixed(if (wide) 2 else 1),
                        state = gridState,
                        modifier = Modifier.fillMaxSize(),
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
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = overlay::openSettings) {
                                    Text(stringResource(R.string.fold_feed_customise))
                                }
                            }
                        }

                        val stories = state.items
                        if (stories.isEmpty()) {
                            item(key = "status", span = StaggeredGridItemSpan.FullLine) {
                                StatusCard(state = state, look = look, onRetry = { repo.refresh() }, onCustomise = overlay::openSettings)
                            }
                        } else {
                            items(
                                items = stories,
                                key = { it.id },
                                span = { if (it.id == stories.first().id) StaggeredGridItemSpan.FullLine else StaggeredGridItemSpan.SingleLane },
                            ) { item ->
                                if (item.id == stories.first().id) {
                                    LargeStory(item, look, onOpen = { overlay.openStory(item) }, onReact = { react(item, it) })
                                } else {
                                    CompactStory(item, look, onOpen = { overlay.openStory(item) }, onReact = { react(item, it) })
                                }
                            }
                            item(key = "footer", span = StaggeredGridItemSpan.FullLine) {
                                Footer(state = state, onCustomise = overlay::openSettings)
                            }
                        }
                    }
                }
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

// ---- Header ----

@Composable
private fun FeedHeader(look: FeedLook, weather: StripItem.Weather?, onRefresh: () -> Unit, onCustomise: () -> Unit) {
    val context = LocalContext.current
    val name by produceState<String?>(initialValue = null) {
        value = withContext(Dispatchers.IO) { ownerFirstName(context) }
    }
    val hour = LocalTime.now().hour
    val greeting = stringResource(
        when (hour) {
            in 5..11 -> R.string.fold_feed_good_morning
            in 12..17 -> R.string.fold_feed_good_afternoon
            else -> R.string.fold_feed_good_evening
        },
    )
    val date = remember { DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEdMMM")).format(LocalDate.now()) }
    var menu by remember { mutableStateOf(false) }

    Row(modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                text = name?.let { stringResource(R.string.fold_feed_greeting_named, greeting, it) } ?: greeting,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
            )
            val weatherText = weather?.let { "  ·  ${it.temperatureC}°  ${FeedStrip.describe(it.code)}" }.orEmpty()
            Text(
                text = date + weatherText,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                Icon(Icons.Rounded.MoreHoriz, contentDescription = stringResource(R.string.fold_feed_more_options))
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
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
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1)
        if (detail.isNotBlank()) {
            Spacer(Modifier.width(10.dp))
            Text(
                detail,
                style = MaterialTheme.typography.bodyMedium,
                color = if (isLive(item)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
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
                AsyncImage(model = logo, contentDescription = null, modifier = Modifier.size(22.dp))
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

@Composable
private fun rememberStoryImage(item: FeedItem): String? {
    val context = LocalContext.current
    val image by produceState(initialValue = item.imageUrl ?: FeedImages.cached(context, item)?.ifEmpty { null }, item.id) {
        if (value == null && FeedImages.cached(context, item) == null) value = FeedImages.resolve(context, item)
    }
    return image
}

@Composable
private fun StoryMeta(item: FeedItem, modifier: Modifier = Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        val favicon = remember(item.publisherSite) { FeedParser.faviconUrl(item.publisherSite) }
        if (favicon != null) {
            AsyncImage(
                model = favicon,
                contentDescription = null,
                modifier = Modifier.size(18.dp).clip(CircleShape).background(Color.White),
            )
        } else {
            Dot(MaterialTheme.colorScheme.primary, 16.dp)
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = item.publisher,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Text(
            text = "  \u00B7  " + timeAgo(item.publishedAt),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

@Composable
private fun LargeStory(item: FeedItem, look: FeedLook, onOpen: () -> Unit, onReact: (Reaction) -> Unit) {
    val image = rememberStoryImage(item)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .feedSurface(look, CardShape)
            .clickable(onClick = onOpen),
    ) {
        if (image != null) {
            AsyncImage(
                model = image,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .padding(8.dp)
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(ImageShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            )
        }
        StoryMeta(item, Modifier.padding(start = 20.dp, end = 20.dp, top = if (image != null) 8.dp else 20.dp))
        Text(
            text = item.title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .heightIn(min = 36.dp)
                    .feedSurface(look, PillShape, tonal = true)
                    .clickable { onReact(Reaction.MORE) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(R.string.fold_feed_more_like_this), style = MaterialTheme.typography.labelLarge)
            }
            Spacer(Modifier.weight(1f))
            StoryMenu(item, onReact)
        }
    }
}

@Composable
private fun CompactStory(item: FeedItem, look: FeedLook, onOpen: () -> Unit, onReact: (Reaction) -> Unit) {
    val image = rememberStoryImage(item)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .feedSurface(look, CardShape)
            .clickable(onClick = onOpen)
            .padding(start = 20.dp, top = 14.dp, bottom = 14.dp, end = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StoryMeta(item, Modifier.weight(1f))
                StoryMenu(item, onReact, small = true)
            }
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp, end = 8.dp),
            )
        }
        if (image != null) {
            AsyncImage(
                model = image,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .padding(top = 4.dp)
                    .size(96.dp)
                    .clip(ImageShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            )
        }
    }
}

@Composable
private fun StoryMenu(item: FeedItem, onReact: (Reaction) -> Unit, small: Boolean = false) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = if (small) Modifier.size(32.dp) else Modifier) {
            Icon(Icons.Rounded.MoreVert, contentDescription = stringResource(R.string.fold_feed_more_options), modifier = if (small) Modifier.size(18.dp) else Modifier)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            val label = remember(item.id) { FeedLearning.sourceLabel(FeedStore.get(context), item) }
            listOf(
                Triple(Reaction.MORE, Icons.Rounded.ThumbUp, stringResource(R.string.fold_feed_more_like_this)),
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
