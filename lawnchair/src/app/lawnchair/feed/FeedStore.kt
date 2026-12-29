package app.lawnchair.feed

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Fold Launcher: everything the feed keeps on the device, in one small SharedPreferences file
 * ("fold_feed") plus the cached stories in filesDir. Nothing leaves the phone: the learning is
 * a handful of weights per topic, per source and per publisher.
 *
 * Shared by the launcher (the -1 screen) and the settings screen, which run in one process, so
 * changes made in settings reach the feed through the flows here.
 */
class FeedStore private constructor(private val context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _sources = MutableStateFlow(loadSources())
    val sources: StateFlow<List<FeedSource>> = _sources.asStateFlow()

    private val _weights = MutableStateFlow(loadWeights())
    val weights: StateFlow<Map<String, Double>> = _weights.asStateFlow()

    private val _hidden = MutableStateFlow(loadHidden())
    val hidden: StateFlow<Set<String>> = _hidden.asStateFlow()

    private val _liked = MutableStateFlow(loadLiked())

    /** Stories whose heart is on ("More like this"). */
    val liked: StateFlow<Set<String>> = _liked.asStateFlow()

    private val _strip = MutableStateFlow(loadStrip())
    val strip: StateFlow<StripSettings> = _strip.asStateFlow()

    private val _backgroundOpacity = MutableStateFlow(prefs.getInt(KEY_BACKGROUND_OPACITY, -1))

    /**
     * How opaque the feed's backdrop is over the blurred wallpaper, in percent (30-90), or -1 for
     * the default ([DEFAULT_OPACITY_DARK] / [DEFAULT_OPACITY_LIGHT]).
     */
    val backgroundOpacity: StateFlow<Int> = _backgroundOpacity.asStateFlow()

    fun setBackgroundOpacity(percent: Int) {
        val v = percent.coerceIn(MIN_OPACITY, MAX_OPACITY)
        prefs.edit().putInt(KEY_BACKGROUND_OPACITY, v).apply()
        _backgroundOpacity.value = v
    }

    /** The backdrop opacity to use, 0..1, for the dark or light theme. */
    fun backgroundOpacityFor(dark: Boolean): Float {
        val v = _backgroundOpacity.value
        return (if (v < 0) (if (dark) DEFAULT_OPACITY_DARK else DEFAULT_OPACITY_LIGHT) else v) / 100f
    }

    data class StripSettings(val football: Boolean = true, val f1: Boolean = true, val weather: Boolean = true)

    /** What an action changed, so the feed can offer Undo. */
    data class Snapshot(val weights: Map<String, Double>, val hidden: Set<String>, val sources: List<FeedSource>)

    fun snapshot() = Snapshot(_weights.value, _hidden.value, _sources.value)

    fun restore(snapshot: Snapshot) {
        saveWeights(snapshot.weights)
        saveHidden(snapshot.hidden)
        saveSources(snapshot.sources)
    }

    // ---- Sources ----

    private fun loadSources(): List<FeedSource> {
        val text = prefs.getString(KEY_SOURCES, null) ?: return FeedDefaults.sources()
        val stored = runCatching {
            val a = JSONArray(text)
            (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(FeedSource::fromJson) }
        }.getOrNull() ?: return FeedDefaults.sources()
        // Built-in sources added in a later version appear (switched as shipped); removed ones stay gone.
        val known = prefs.getStringSet(KEY_KNOWN_DEFAULTS, emptySet()).orEmpty()
        val added = FeedDefaults.sources().filter { it.id !in known && stored.none { s -> s.id == it.id } }
        return stored + added
    }

    fun saveSources(list: List<FeedSource>) {
        val clean = list.distinctBy { it.id }
        prefs.edit()
            .putString(KEY_SOURCES, JSONArray().apply { clean.forEach { put(it.toJson()) } }.toString())
            .putStringSet(KEY_KNOWN_DEFAULTS, FeedDefaults.sources().map { it.id }.toSet())
            .apply()
        _sources.value = clean
    }

    fun setEnabled(id: String, enabled: Boolean) =
        saveSources(_sources.value.map { if (it.id == id) it.copy(enabled = enabled) else it })

    /** Adds a source, or switches it back on when it is already there. Returns false if it was already on. */
    fun addSource(source: FeedSource): Boolean {
        val existing = _sources.value.firstOrNull { it.id == source.id || it.url == source.url }
        if (existing != null) {
            if (existing.enabled) return false
            setEnabled(existing.id, true)
            return true
        }
        saveSources(_sources.value + source)
        return true
    }

    fun removeSource(id: String) = saveSources(_sources.value.filterNot { it.id == id && !it.builtIn })

    // ---- Learning ----

    private fun loadWeights(): Map<String, Double> = runCatching {
        val o = JSONObject(prefs.getString(KEY_WEIGHTS, null) ?: return emptyMap())
        o.keys().asSequence().associateWith { o.optDouble(it, 1.0) }
    }.getOrDefault(emptyMap())

    private fun saveWeights(map: Map<String, Double>) {
        prefs.edit().putString(KEY_WEIGHTS, JSONObject(map.mapValues { it.value }).toString()).apply()
        _weights.value = map
    }

    fun weight(key: String): Double = _weights.value[key] ?: 1.0

    /** Multiplies one weight, kept between [MIN_WEIGHT] and [MAX_WEIGHT]; a muted (0) weight stays muted. */
    fun nudge(key: String, factor: Double) {
        val now = _weights.value[key] ?: 1.0
        if (now == 0.0) return
        saveWeights(_weights.value + (key to (now * factor).coerceIn(MIN_WEIGHT, MAX_WEIGHT)))
    }

    fun nudgeAll(changes: List<Pair<String, Double>>) {
        val map = _weights.value.toMutableMap()
        changes.forEach { (key, factor) ->
            val now = map[key] ?: 1.0
            if (now != 0.0) map[key] = (now * factor).coerceIn(MIN_WEIGHT, MAX_WEIGHT)
        }
        saveWeights(map)
    }

    fun mute(key: String) = saveWeights(_weights.value + (key to 0.0))

    fun unmute(key: String) = saveWeights(_weights.value - key)

    fun mutedPublishers(): List<String> =
        _weights.value.filter { it.key.startsWith(PUBLISHER) && it.value == 0.0 }.keys.map { it.removePrefix(PUBLISHER) }.sorted()

    fun resetLearning() {
        saveWeights(emptyMap())
        saveHidden(emptySet())
        prefs.edit().remove(KEY_LIKED).apply()
        _liked.value = emptySet()
    }

    // ---- Hidden stories ----

    private fun loadHidden(): Set<String> = runCatching {
        val a = JSONArray(prefs.getString(KEY_HIDDEN, null) ?: return emptySet())
        (0 until a.length()).map { a.optString(it) }.toCollection(LinkedHashSet())
    }.getOrDefault(emptySet())

    private fun saveHidden(set: Set<String>) {
        val trimmed = set.toList().takeLast(MAX_HIDDEN).toCollection(LinkedHashSet())
        prefs.edit().putString(KEY_HIDDEN, JSONArray(trimmed.toList()).toString()).apply()
        _hidden.value = trimmed
    }

    fun hide(id: String) = saveHidden(_hidden.value + id)

    /** Hides every story of a card at once. */
    fun hideAll(ids: Collection<String>) = saveHidden(_hidden.value + ids)

    // ---- Liked stories (the heart) ----

    private fun loadLiked(): Set<String> = runCatching {
        val a = JSONArray(prefs.getString(KEY_LIKED, null) ?: return emptySet())
        (0 until a.length()).map { a.optString(it) }.toCollection(LinkedHashSet())
    }.getOrDefault(emptySet())

    fun setLiked(id: String, liked: Boolean) {
        val set = (if (liked) _liked.value + id else _liked.value - id).toList().takeLast(MAX_HIDDEN).toCollection(LinkedHashSet())
        prefs.edit().putString(KEY_LIKED, JSONArray(set.toList()).toString()).apply()
        _liked.value = set
    }

    /** Turns the heart off for every story of a card (its lead may have changed since it was liked). */
    fun unlikeAll(ids: Collection<String>) {
        val set = (_liked.value - ids.toSet()).toCollection(LinkedHashSet())
        prefs.edit().putString(KEY_LIKED, JSONArray(set.toList()).toString()).apply()
        _liked.value = set
    }

    // ---- Strip ----

    private fun loadStrip() = StripSettings(
        football = prefs.getBoolean(KEY_STRIP_FOOTBALL, true),
        f1 = prefs.getBoolean(KEY_STRIP_F1, true),
        weather = prefs.getBoolean(KEY_STRIP_WEATHER, true),
    )

    fun saveStrip(settings: StripSettings) {
        prefs.edit()
            .putBoolean(KEY_STRIP_FOOTBALL, settings.football)
            .putBoolean(KEY_STRIP_F1, settings.f1)
            .putBoolean(KEY_STRIP_WEATHER, settings.weather)
            .apply()
        _strip.value = settings
    }

    // ---- Offline cache ----

    private val cacheFile get() = File(context.filesDir, "fold_feed_cache.json")

    fun readCache(): Pair<Long, List<FeedItem>> = runCatching {
        val file = cacheFile
        if (!file.exists()) return 0L to emptyList()
        file.lastModified() to FeedItem.listFromJson(file.readText())
    }.getOrDefault(0L to emptyList())

    fun writeCache(items: List<FeedItem>) {
        runCatching {
            val tmp = File(context.filesDir, "fold_feed_cache.json.tmp")
            tmp.writeText(FeedItem.listToJson(items))
            tmp.renameTo(cacheFile)
        }
    }

    // ---- Strip cache ----

    private val stripCacheFile get() = File(context.filesDir, "fold_feed_strip.json")

    /** The last strip loaded and when ([System.currentTimeMillis]), or 0 and nothing. */
    fun readStripCache(): Pair<Long, List<StripItem>> = runCatching {
        val file = stripCacheFile
        if (!file.exists()) return 0L to emptyList()
        file.lastModified() to StripJson.fromJson(file.readText())
    }.getOrDefault(0L to emptyList())

    fun writeStripCache(items: List<StripItem>) {
        runCatching {
            val tmp = File(context.filesDir, "fold_feed_strip.json.tmp")
            tmp.writeText(StripJson.toJson(items))
            tmp.renameTo(stripCacheFile)
        }
    }

    companion object {
        private const val PREFS = "fold_feed"
        private const val KEY_SOURCES = "sources"
        private const val KEY_KNOWN_DEFAULTS = "known_defaults"
        private const val KEY_WEIGHTS = "weights"
        private const val KEY_HIDDEN = "hidden"
        private const val KEY_LIKED = "liked"
        private const val KEY_STRIP_FOOTBALL = "strip_football"
        private const val KEY_STRIP_F1 = "strip_f1"
        private const val KEY_STRIP_WEATHER = "strip_weather"
        private const val MAX_HIDDEN = 500
        private const val KEY_BACKGROUND_OPACITY = "background_opacity"
        const val MIN_OPACITY = 30
        const val MAX_OPACITY = 90
        const val DEFAULT_OPACITY_DARK = 58
        const val DEFAULT_OPACITY_LIGHT = 65

        const val MIN_WEIGHT = 0.25
        const val MAX_WEIGHT = 4.0

        const val TOPIC = "t:"
        const val SOURCE = "s:"
        const val PUBLISHER = "p:"

        fun topicKey(topic: String) = TOPIC + topic.trim().lowercase()
        fun sourceKey(sourceId: String) = SOURCE + sourceId
        fun publisherKey(publisher: String) = PUBLISHER + publisher.trim().lowercase()

        @Volatile
        private var instance: FeedStore? = null

        fun get(context: Context): FeedStore = instance ?: synchronized(this) {
            instance ?: FeedStore(context.applicationContext).also { instance = it }
        }
    }
}

/** Fold Launcher: the sources a new install starts with, from Alex's interests. Every URL checked with curl. */
object FeedDefaults {
    val PRESET_TOPICS = listOf(
        "McLaren F1",
        "Formula 1",
        "Tottenham Hotspur",
        "England football",
        "Premier League",
        "Game development",
        "Godot Engine",
        "Unreal Engine",
        "Jaguar I-Pace OR electric cars",
        "JLR",
        "Mazda",
        "Android",
        "Samsung Galaxy",
        "Automotive engineering",
        "UK news",
        "Aylesbury",
    )

    fun sources(): List<FeedSource> = listOf(
        FeedSource.googleNews("McLaren F1", builtIn = true),
        FeedSource.googleNews("Tottenham Hotspur", builtIn = true),
        FeedSource.googleNews("England football", builtIn = true),
        FeedSource.googleNews("Game development", builtIn = true),
        FeedSource.googleNews("Jaguar I-Pace OR electric cars", builtIn = true),
        FeedSource.googleNews("JLR", builtIn = true),
        FeedSource.googleNews("Mazda", builtIn = true, enabled = false),
        FeedSource.googleNews("Android", builtIn = true),
        FeedSource.rss("https://feeds.bbci.co.uk/news/rss.xml", "BBC News", "UK news", "https://www.bbc.co.uk/news", builtIn = true),
        FeedSource.rss("https://feeds.bbci.co.uk/sport/formula1/rss.xml", "BBC Sport · Formula 1", "Formula 1", "https://www.bbc.co.uk/sport/formula1", builtIn = true),
        FeedSource.rss(
            "https://feeds.bbci.co.uk/sport/football/teams/tottenham-hotspur/rss.xml",
            "BBC Sport · Tottenham Hotspur",
            "Tottenham Hotspur",
            "https://www.bbc.co.uk/sport/football/teams/tottenham-hotspur",
            builtIn = true,
        ),
        FeedSource.rss("https://feeds.bbci.co.uk/news/technology/rss.xml", "BBC News · Technology", "Technology", "https://www.bbc.co.uk/news/technology", builtIn = true),
        FeedSource.rss("https://www.theverge.com/rss/index.xml", "The Verge", "Technology", "https://www.theverge.com", builtIn = true),
        FeedSource.rss("https://feeds.arstechnica.com/arstechnica/index", "Ars Technica", "Technology", "https://arstechnica.com", builtIn = true),
        FeedSource.rss("https://www.gamedeveloper.com/rss.xml", "Game Developer", "Game development", "https://www.gamedeveloper.com", builtIn = true),
        FeedSource.rss("https://www.gamesindustry.biz/feed", "GamesIndustry.biz", "Game development", "https://www.gamesindustry.biz", builtIn = true, enabled = false),
        FeedSource.rss("https://www.autocar.co.uk/rss", "Autocar", "Cars", "https://www.autocar.co.uk", builtIn = true),
        FeedSource.rss("https://electrek.co/feed/", "Electrek", "Electric cars", "https://electrek.co", builtIn = true, enabled = false),
        FeedSource.rss("https://www.androidpolice.com/feed/", "Android Police", "Android", "https://www.androidpolice.com", builtIn = true),
        FeedSource.rss("https://www.motorsport.com/rss/f1/news/", "Motorsport.com · F1", "Formula 1", "https://www.motorsport.com/f1", builtIn = true, enabled = false),
    )
}
