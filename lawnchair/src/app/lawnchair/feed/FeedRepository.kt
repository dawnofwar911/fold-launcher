package app.lawnchair.feed

import android.content.Context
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
    )

    private val store = FeedStore.get(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    @Volatile private var raw: List<FeedItem> = emptyList()
    private var refreshJob: Job? = null
    private var sourcesChanged = false

    init {
        scope.launch {
            val (time, cached) = withContext(Dispatchers.IO) { store.readCache() }
            if (raw.isEmpty() && cached.isNotEmpty()) {
                raw = cached
                val ranked = withContext(Dispatchers.Default) { rerank(cached) }
                _state.value = _state.value.copy(items = ranked, updatedAt = time, loaded = true)
            }
        }
        // Learning or hidden stories changed: re-rank what we have.
        combine(store.weights, store.hidden, store.sources) { _, _, _ -> }
            .drop(1)
            .onEach {
                val ranked = withContext(Dispatchers.Default) { rerank(raw) }
                _state.value = _state.value.copy(items = ranked)
            }
            .launchIn(scope)
        // Sources changed in settings: refresh next time the feed shows.
        store.sources.drop(1).onEach { sourcesChanged = true }.launchIn(scope)
        store.strip.drop(1).onEach { sourcesChanged = true }.launchIn(scope)
    }

    /** Clustering compares every pair of stories, so this runs off the main thread. */
    private fun rerank(items: List<FeedItem>): List<FeedCluster> {
        val enabled = store.sources.value.filter { it.enabled }.mapTo(HashSet()) { it.id }
        return FeedRanker.rank(items.filter { it.sourceId in enabled }, store.weights.value, store.hidden.value)
    }

    /** Refreshes when the feed is older than [maxAgeMs], when sources changed, or when [force]d. */
    fun refreshIfStale(maxAgeMs: Long = STALE_MS) {
        val s = _state.value
        if (s.refreshing) return
        if (sourcesChanged || System.currentTimeMillis() - s.updatedAt > maxAgeMs) refresh()
    }

    fun refresh() {
        if (refreshJob?.isActive == true) return
        sourcesChanged = false
        _state.value = _state.value.copy(refreshing = true)
        refreshJob = scope.launch {
            val stripJob = async { runCatching { FeedStrip.load(context, store.strip.value) }.getOrNull() }
            val fetched = fetchAll(store.sources.value.filter { it.enabled })
            val strip = stripJob.await()
            if (fetched.isNotEmpty()) {
                raw = fetched
                withContext(Dispatchers.IO) { store.writeCache(fetched) }
            }
            val ranked = withContext(Dispatchers.Default) { rerank(raw) }
            _state.value = _state.value.copy(
                items = ranked,
                strip = strip ?: _state.value.strip,
                refreshing = false,
                error = fetched.isEmpty() && store.sources.value.any { it.enabled },
                updatedAt = if (fetched.isNotEmpty()) System.currentTimeMillis() else _state.value.updatedAt,
                loaded = true,
            )
        }
    }

    /** Only the strip (live scores), cheap: every page is cached for a couple of minutes. */
    fun refreshStrip() {
        scope.launch {
            val strip = runCatching { FeedStrip.load(context, store.strip.value) }.getOrNull() ?: return@launch
            _state.value = _state.value.copy(strip = strip)
        }
    }

    private suspend fun fetchAll(sources: List<FeedSource>): List<FeedItem> = coroutineScope {
        val gate = Semaphore(4)
        sources.map { source ->
            async { gate.withPermit { fetch(source) } }
        }.awaitAll().flatten()
    }

    private suspend fun fetch(source: FeedSource): List<FeedItem> = try {
        val xml = GlanceNet.get(context, source.url, maxAgeMs = 10 * 60_000L)
        val parsed = withContext(Dispatchers.Default) { FeedParser.parse(xml) }
        val now = System.currentTimeMillis()
        parsed.items.map { e -> toItem(source, parsed, e, now) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.d(TAG, "${source.title} failed: ${e.javaClass.simpleName}")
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
        const val STALE_MS = 60 * 60_000L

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
