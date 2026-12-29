package app.lawnchair.feed

import android.content.Context
import android.os.SystemClock
import android.util.Log
import app.lawnchair.smartspace.glance.GlanceNet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Fold Launcher: loads the feed. Fetches every enabled source in parallel (four at a time), keeps
 * the raw stories in an offline cache, and re-ranks on the spot when a weight changes (a tap on
 * "More like this" reorders without a network call).
 */
class FeedRepository private constructor(private val context: Context) {

    data class State(
        /** One card per event, best first; each card's stories are grouped by [StoryClusterer]. */
        val items: List<FeedCluster> = emptyList(),
        val strip: List<StripItem> = emptyList(),
        val refreshing: Boolean = false,
        /** Set when the last refresh got nothing at all (offline, every source down). */
        val error: Boolean = false,
        val updatedAt: Long = 0L,
        /** True once the cache (or a first fetch) has been read. */
        val loaded: Boolean = false,
        /**
         * A refresh or re-rank arrived while the list was held (see [isHeld]) and brought stories
         * the list doesn't show yet: the feed offers a "New stories" pill instead of reordering.
         */
        val newStories: Boolean = false,
    )

    private val store = FeedStore.get(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    @Volatile private var raw: List<FeedItem> = emptyList()
    private var refreshJob: Job? = null
    private var sourcesChanged = false

    /** The ranking held back while the list is held, applied by [applyPending]. */
    private var pending: List<FeedCluster>? = null

    /** Set by the feed while the list is scrolled away from the top. */
    @Volatile var scrolledDown = false

    /** The order on screen when the hold began, hidden cards included (so Undo brings one back). */
    private var heldOrder: List<FeedCluster>? = null

    /** When a story was last opened from the feed ([SystemClock.elapsedRealtime]), or 0. */
    @Volatile private var storyOpenedAt = 0L

    /**
     * Whether the list must keep its order: the user has scrolled down, or opened a story in the
     * last [HOLD_AFTER_STORY_MS]. A held list never reorders under the user; new rankings wait in
     * [pending] behind the "New stories" pill.
     */
    fun isHeld(): Boolean =
        scrolledDown || (storyOpenedAt > 0 && SystemClock.elapsedRealtime() - storyOpenedAt < HOLD_AFTER_STORY_MS)

    /** Called just before a story opens, so the learning nudge it triggers doesn't reorder the list. */
    fun noteStoryOpened() {
        storyOpenedAt = SystemClock.elapsedRealtime()
    }

    /** Forgets the story hold (the feed was reset to the top after a long time away). */
    fun clearStoryHold() {
        storyOpenedAt = 0L
    }

    /**
     * Shows [ranked]: straight away when the list is free to change (or empty), else keeps the
     * current order, drops only what was hidden, muted or switched off, and holds [ranked] back.
     */
    private fun publish(ranked: List<FeedCluster>, base: State = _state.value, force: Boolean = false): State {
        val current = base.items
        if (force || current.isEmpty() || !isHeld()) {
            pending = null
            heldOrder = null
            return base.copy(items = ranked, newStories = false)
        }
        pending = ranked
        val order = heldOrder ?: current.also { heldOrder = it }
        val kept = order.filter { visible(it) }
        val shown = kept.mapTo(HashSet()) { it.id }
        val shownStories = kept.flatMapTo(HashSet()) { c -> c.items.map { it.id } }
        val fresh = ranked.any { c -> c.id !in shown && c.items.none { it.id in shownStories } }
        return base.copy(items = kept, newStories = base.newStories || fresh)
    }

    /** Whether a card already on screen may stay: not hidden, its source on, its outlet not muted. */
    private fun visible(cluster: FeedCluster): Boolean {
        val lead = cluster.lead
        if (lead.id in store.hidden.value) return false
        if (store.sources.value.none { it.id == lead.sourceId && it.enabled }) return false
        return store.weight(FeedStore.publisherKey(lead.publisher)) > 0.0
    }

    /** Shows the held-back ranking (the "New stories" pill, or the feed reset to the top). */
    fun applyPending() {
        val next = pending
        pending = null
        heldOrder = null
        if (next != null) {
            _state.value = _state.value.copy(items = next, newStories = false)
        } else if (_state.value.newStories) {
            _state.value = _state.value.copy(newStories = false)
        }
    }

    private var stripJob: Job? = null

    /** When the strip was last loaded ([SystemClock.elapsedRealtime]), or 0 before the first load. */
    @Volatile private var stripLoadedAt = 0L

    init {
        // The strip first: it is small, and it is what shows at the very top of the feed.
        scope.launch {
            val (time, cached) = withContext(Dispatchers.IO) { store.readStripCache() }
            val now = System.currentTimeMillis()
            val usable = if (now - time in 0..STRIP_CACHE_MAX_MS) stillRelevant(cached, now) else emptyList()
            Log.i(FEED_TAG, "strip: cache ${cached.size} items, ${(now - time) / 1000}s old, showing ${usable.size}")
            if (stripLoadedAt == 0L && _state.value.strip.isEmpty() && usable.isNotEmpty()) {
                _state.value = _state.value.copy(strip = usable)
            }
            // Fresh scores and weather straight away, not only after a pull to refresh.
            refreshStrip()
        }
        scope.launch {
            val (time, cached) = withContext(Dispatchers.IO) { store.readCache() }
            Log.i(FEED_TAG, "stories: cache ${cached.size} items, ${(System.currentTimeMillis() - time) / 1000}s old")
            if (cached.isEmpty()) Log.w(FEED_TAG, "stories: no cached stories, the feed shows nothing until a refresh succeeds")
            if (raw.isEmpty() && cached.isNotEmpty()) {
                raw = cached
                FeedDiagnostics.storiesCount = cached.size
                val ranked = withContext(Dispatchers.Default) { rerank(cached) }
                FeedDiagnostics.cardsCount = ranked.size
                _state.value = publish(ranked).copy(updatedAt = time, loaded = true)
            }
        }
        // Learning or hidden stories changed: re-rank what we have.
        combine(store.weights, store.hidden, store.sources) { _, _, _ -> }
            .drop(1)
            .onEach {
                val ranked = withContext(Dispatchers.Default) { rerank(raw) }
                _state.value = publish(ranked)
            }
            .launchIn(scope)
        // Sources changed in settings: refresh next time the feed shows.
        store.sources.drop(1).onEach { sourcesChanged = true }.launchIn(scope)
        // Strip cards switched on or off: load the strip again now (cheap), not on the next full refresh.
        store.strip.drop(1).onEach {
            stripJob?.cancel()
            refreshStrip(force = true)
        }.launchIn(scope)
    }

    /** Cached pills that still make sense: a match is shown until 6 h after kick-off. */
    private fun stillRelevant(items: List<StripItem>, now: Long): List<StripItem> {
        val settings = store.strip.value
        return items.filter { item ->
            when (item) {
                is StripItem.Football -> settings.football && now - item.kickOff <= 6 * 60 * 60_000L
                is StripItem.F1 -> settings.f1
                is StripItem.Weather -> settings.weather
            }
        }
    }

    /** Clustering compares every pair of stories, so this runs off the main thread. */
    private fun rerank(items: List<FeedItem>): List<FeedCluster> {
        val enabled = store.sources.value.filter { it.enabled }.mapTo(HashSet()) { it.id }
        return FeedRanker.rank(items.filter { it.sourceId in enabled }, store.weights.value, store.hidden.value)
    }

    /**
     * A background refresh, when the feed is older than [maxAgeMs] or sources changed. While the
     * list is held its result waits behind the "New stories" pill.
     */
    fun refreshIfStale(maxAgeMs: Long = STALE_MS) {
        val s = _state.value
        if (s.refreshing) return
        if (sourcesChanged || System.currentTimeMillis() - s.updatedAt > maxAgeMs) refresh(userInitiated = false)
    }

    /** [userInitiated]: pull to refresh or the Refresh menu item, which always shows the result. */
    fun refresh(userInitiated: Boolean = true) {
        if (refreshJob?.isActive == true) return
        sourcesChanged = false
        _state.value = _state.value.copy(refreshing = true)
        refreshJob = scope.launch {
            val stripLoad = async { runCatching { FeedStrip.load(context, store.strip.value) }.getOrNull() }
            val enabledSources = store.sources.value.filter { it.enabled }
            val failures = java.util.concurrent.ConcurrentHashMap<String, String>()
            val fetched = fetchAll(enabledSources, failures)
            val strip = stripLoad.await()?.let { acceptStrip(it) }
            noteRefresh(enabledSources.size, fetched.size, failures, userInitiated)
            if (fetched.isNotEmpty()) {
                raw = fetched
                withContext(Dispatchers.IO) { store.writeCache(fetched) }
            }
            val ranked = withContext(Dispatchers.Default) { rerank(raw) }
            FeedDiagnostics.cardsCount = ranked.size
            _state.value = publish(ranked, force = userInitiated).copy(
                strip = strip ?: _state.value.strip,
                refreshing = false,
                error = fetched.isEmpty() && store.sources.value.any { it.enabled },
                updatedAt = if (fetched.isNotEmpty()) System.currentTimeMillis() else _state.value.updatedAt,
                loaded = true,
            )
        }
    }

    /**
     * Only the strip (live scores, weather), cheap: every page is cached for a couple of minutes.
     * Runs on its own, whatever the stories' age, so the pills never wait for a story refresh.
     * [force] loads even if a load finished less than [STRIP_FRESH_MS] ago.
     */
    fun refreshStrip(force: Boolean = true) {
        if (stripJob?.isActive == true) return
        if (!force && stripLoadedAt != 0L && SystemClock.elapsedRealtime() - stripLoadedAt < STRIP_FRESH_MS) return
        stripJob = scope.launch {
            val started = SystemClock.elapsedRealtime()
            val strip = try {
                FeedStrip.load(context, store.strip.value)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(FEED_TAG, "strip: load failed", e)
                null
            }
            Log.i(FEED_TAG, "strip: loaded ${strip?.size ?: -1} items in ${SystemClock.elapsedRealtime() - started}ms")
            val accepted = strip?.let { acceptStrip(it) } ?: return@launch
            FeedDiagnostics.stripCount = accepted.size
            _state.value = _state.value.copy(strip = accepted)
        }
    }

    /** The strip if it is older than [STRIP_FRESH_MS]: called whenever the feed opens or comes back. */
    fun refreshStripIfStale() = refreshStrip(force = false)

    /**
     * Takes a freshly loaded strip: saved for the next start, and shown. An empty load while cards
     * are switched on usually means no network; the pills already shown stay (minus finished
     * matches) instead of disappearing.
     */
    private suspend fun acceptStrip(loaded: List<StripItem>): List<StripItem> {
        stripLoadedAt = SystemClock.elapsedRealtime()
        val settings = store.strip.value
        val anyOn = settings.football || settings.f1 || settings.weather
        if (loaded.isEmpty() && anyOn && _state.value.strip.isNotEmpty()) {
            return stillRelevant(_state.value.strip, System.currentTimeMillis())
        }
        withContext(Dispatchers.IO) { store.writeStripCache(loaded) }
        return loaded
    }

    private suspend fun fetchAll(sources: List<FeedSource>, failures: MutableMap<String, String>): List<FeedItem> = coroutineScope {
        val gate = Semaphore(4)
        sources.map { source ->
            async { gate.withPermit { fetch(source, failures) } }
        }.awaitAll().flatten()
    }

    /** One FoldFeed line per refresh, and the reason when it brought no stories. */
    private fun noteRefresh(sources: Int, stories: Int, failures: Map<String, String>, userInitiated: Boolean) {
        val now = System.currentTimeMillis()
        FeedDiagnostics.lastRefreshAt = now
        val failed = if (failures.isEmpty()) "" else " ${failures.size} failed: " + failures.entries.take(8).joinToString { "${it.key} (${it.value})" }
        val result = when {
            sources == 0 -> "0 stories: no feed sources are switched on (Feed settings > Sources)"
            stories == 0 && failures.isNotEmpty() && failures.values.all { isNetworkError(it) } -> "0 stories: network error, all $sources sources failed;$failed"
            stories == 0 && failures.values.any { isParseError(it) } -> "0 stories: parse error;$failed"
            stories == 0 -> "0 stories from $sources sources;$failed"
            else -> "$stories stories from $sources sources;$failed"
        }
        FeedDiagnostics.lastRefreshResult = "(${if (userInitiated) "pull" else "background"}) $result"
        FeedDiagnostics.storiesCount = stories
        if (stories == 0) {
            Log.w(FEED_TAG, "refresh: $result")
            FeedDiagnostics.error("refresh: $result")
        } else {
            Log.i(FEED_TAG, "refresh: $result")
        }
    }

    private fun isNetworkError(name: String) = name.contains("UnknownHost") || name.contains("Timeout") ||
        name.contains("Connect") || name.contains("SSL") || name.contains("Socket") || name.contains("IOException") ||
        name.contains("HTTP")

    private fun isParseError(name: String) = name.contains("Parse") || name.contains("XmlPull") || name.contains("Json") ||
        name.contains("NumberFormat")

    private suspend fun fetch(source: FeedSource, failures: MutableMap<String, String>): List<FeedItem> = try {
        val xml = GlanceNet.get(context, source.url, maxAgeMs = 10 * 60_000L)
        val parsed = withContext(Dispatchers.Default) { FeedParser.parse(xml) }
        val now = System.currentTimeMillis()
        parsed.items.map { e -> toItem(source, parsed, e, now) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(FEED_TAG, "source ${source.title} failed: ${e.javaClass.simpleName}: ${e.message?.take(120)}")
        failures[source.title] = e.javaClass.simpleName
        emptyList()
    }

    private fun toItem(source: FeedSource, parsed: FeedParser.Parsed, e: FeedParser.Entry, now: Long): FeedItem {
        val google = source.kind == FeedSource.Kind.GOOGLE_NEWS
        var title = e.title
        val publisher = when {
            google && !e.sourceName.isNullOrBlank() -> e.sourceName
            else -> source.title.substringBefore(" · ").ifBlank { parsed.title ?: source.title }
        }
        // Google News appends " - Outlet" to every headline.
        if (google && title.endsWith(" - $publisher")) title = title.removeSuffix(" - $publisher").trim()
        return FeedItem(
            id = FeedParser.stableId(e.link),
            sourceId = source.id,
            topic = source.topic,
            title = title,
            link = e.link,
            publisher = publisher,
            publisherSite = if (google) e.sourceUrl ?: source.siteUrl else source.siteUrl ?: parsed.siteUrl,
            // A story without a date counts as an hour old.
            publishedAt = e.publishedAt?.coerceAtMost(now) ?: (now - 3_600_000L),
            imageUrl = e.imageUrl,
            fromGoogleNews = google,
            // A Google News description is only the headline and the outlet again.
            summary = if (google) null else e.summary?.takeUnless { similar(it, title) },
        )
    }

    /** True when a snippet only repeats the headline. */
    private fun similar(summary: String, title: String): Boolean {
        val a = summary.lowercase().filter { it.isLetterOrDigit() }
        val b = title.lowercase().filter { it.isLetterOrDigit() }
        return b.isNotEmpty() && (a.startsWith(b.take(40)) && a.length < b.length + 40 || a == b)
    }

    companion object {
        private const val TAG = "FeedRepository"
        private const val FEED_TAG = FoldFeedOverlay.FEED_TAG

        /** A strip loaded this recently isn't loaded again when the feed opens. */
        const val STRIP_FRESH_MS = 2 * 60_000L

        /** A cached strip older than this isn't shown at all (scores and weather would mislead). */
        const val STRIP_CACHE_MAX_MS = 12 * 60 * 60_000L
        const val STALE_MS = 60 * 60_000L

        /** After opening a story the list keeps its order this long. */
        const val HOLD_AFTER_STORY_MS = 30 * 60_000L

        @Volatile private var instance: FeedRepository? = null

        fun get(context: Context): FeedRepository = instance ?: synchronized(this) {
            instance ?: FeedRepository(context.applicationContext).also { instance = it }
        }

        /** Fetches and parses a feed URL for the "Add a feed" box. Throws when it isn't a readable feed. */
        suspend fun validate(context: Context, url: String): FeedParser.Parsed {
            val xml = GlanceNet.get(context, url, maxAgeMs = 0L, diskCache = false, staleOk = false)
            val parsed = withContext(Dispatchers.Default) { FeedParser.parse(xml) }
            if (parsed.items.isEmpty()) throw IllegalArgumentException("No stories in this feed")
            return parsed
        }
    }
}
