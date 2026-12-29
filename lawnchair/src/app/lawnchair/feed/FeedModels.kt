package app.lawnchair.feed

import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONObject

/**
 * Fold Launcher: one place the feed reads stories from. Either any RSS/Atom feed by URL, or a
 * Google News search ("topic") whose feed URL is built from [query].
 *
 * [topic] is the interest the source's stories count towards for learning and for diversity
 * ("Formula 1", "Tottenham Hotspur"); a Google News source's topic is its query.
 */
data class FeedSource(
    val id: String,
    val kind: Kind,
    val title: String,
    /** RSS/Atom URL; for [Kind.GOOGLE_NEWS] the built feed URL. */
    val url: String,
    val topic: String,
    val enabled: Boolean = true,
    /** Shipped with the launcher: can be switched off but not removed. */
    val builtIn: Boolean = false,
    /** Site the favicon comes from. */
    val siteUrl: String? = null,
    /** Google News search terms. */
    val query: String? = null,
) {
    enum class Kind { RSS, GOOGLE_NEWS }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("kind", kind.name)
        .put("title", title)
        .put("url", url)
        .put("topic", topic)
        .put("enabled", enabled)
        .put("builtIn", builtIn)
        .put("siteUrl", siteUrl ?: JSONObject.NULL)
        .put("query", query ?: JSONObject.NULL)

    companion object {
        fun fromJson(o: JSONObject): FeedSource? {
            val id = o.optString("id").ifBlank { return null }
            val url = o.optString("url").ifBlank { return null }
            return FeedSource(
                id = id,
                kind = runCatching { Kind.valueOf(o.optString("kind")) }.getOrDefault(Kind.RSS),
                title = o.optString("title").ifBlank { url },
                url = url,
                topic = o.optString("topic").ifBlank { o.optString("title") },
                enabled = o.optBoolean("enabled", true),
                builtIn = o.optBoolean("builtIn", false),
                siteUrl = o.optString("siteUrl").takeIf { it.isNotBlank() && it != "null" },
                query = o.optString("query").takeIf { it.isNotBlank() && it != "null" },
            )
        }

        fun googleNewsUrl(query: String): String =
            "https://news.google.com/rss/search?q=${URLEncoder.encode(query.trim(), "UTF-8")}&hl=en-GB&gl=GB&ceid=GB:en"

        fun googleNews(query: String, builtIn: Boolean = false, enabled: Boolean = true): FeedSource {
            val q = query.trim()
            return FeedSource(
                id = "gnews:" + q.lowercase(),
                kind = Kind.GOOGLE_NEWS,
                title = q,
                url = googleNewsUrl(q),
                topic = q,
                enabled = enabled,
                builtIn = builtIn,
                siteUrl = "https://news.google.com",
                query = q,
            )
        }

        fun rss(
            url: String,
            title: String,
            topic: String,
            siteUrl: String?,
            builtIn: Boolean = false,
            enabled: Boolean = true,
        ) = FeedSource(
            id = "rss:" + url.trim(),
            kind = Kind.RSS,
            title = title,
            url = url.trim(),
            topic = topic,
            enabled = enabled,
            builtIn = builtIn,
            siteUrl = siteUrl,
        )
    }
}

/** One story. [publisher] is who wrote it (for Google News, the outlet behind the link). */
data class FeedItem(
    val id: String,
    val sourceId: String,
    val topic: String,
    val title: String,
    val link: String,
    val publisher: String,
    val publisherSite: String?,
    val publishedAt: Long,
    val imageUrl: String?,
    val fromGoogleNews: Boolean,
    /** One or two lines from the feed's description, HTML stripped; null when it only repeats the title. */
    val summary: String? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("sourceId", sourceId)
        .put("topic", topic)
        .put("title", title)
        .put("link", link)
        .put("publisher", publisher)
        .put("publisherSite", publisherSite ?: JSONObject.NULL)
        .put("publishedAt", publishedAt)
        .put("imageUrl", imageUrl ?: JSONObject.NULL)
        .put("gnews", fromGoogleNews)
        .put("summary", summary ?: JSONObject.NULL)

    companion object {
        fun fromJson(o: JSONObject): FeedItem? {
            val id = o.optString("id").ifBlank { return null }
            return FeedItem(
                id = id,
                sourceId = o.optString("sourceId"),
                topic = o.optString("topic"),
                title = o.optString("title").ifBlank { return null },
                link = o.optString("link").ifBlank { return null },
                publisher = o.optString("publisher"),
                publisherSite = o.optString("publisherSite").takeIf { it.isNotBlank() && it != "null" },
                publishedAt = o.optLong("publishedAt"),
                imageUrl = o.optString("imageUrl").takeIf { it.isNotBlank() && it != "null" },
                fromGoogleNews = o.optBoolean("gnews"),
                summary = o.optString("summary").takeIf { it.isNotBlank() && it != "null" },
            )
        }

        fun listToJson(items: List<FeedItem>): String = JSONArray().apply { items.forEach { put(it.toJson()) } }.toString()

        fun listFromJson(text: String?): List<FeedItem> = runCatching {
            val a = JSONArray(text ?: return emptyList())
            (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::fromJson) }
        }.getOrDefault(emptyList())
    }
}

/**
 * One card in the feed: every story about the same event (see [StoryClusterer]). [lead] is the
 * one shown, [others] the rest, best first, opened from the card's source stack.
 */
data class FeedCluster(val lead: FeedItem, val others: List<FeedItem> = emptyList()) {
    val id: String get() = lead.id
    val items: List<FeedItem> get() = listOf(lead) + others

    /** The other outlets covering it, by name, the lead's own left out. */
    val otherSources: List<FeedItem> get() =
        others.distinctBy { it.publisher.lowercase() }.filter { !it.publisher.equals(lead.publisher, ignoreCase = true) }
}

/** A compact card in the strip above the stories (sport, weather, and later other glance items). */
sealed interface StripItem {
    val key: String

    data class Football(
        override val key: String,
        val competition: String?,
        val homeName: String,
        val awayName: String,
        val homeLogo: String?,
        val awayLogo: String?,
        val homeScore: String?,
        val awayScore: String?,
        val kickOff: Long,
        /** "Live 67'", "HT", "FT", or null before kick-off. */
        val status: String?,
        val live: Boolean,
        val url: String,
    ) : StripItem

    data class F1(
        override val key: String,
        val headline: String,
        val detail: String,
        /** Session start for a countdown, or null for a result card. */
        val startsAt: Long?,
        val live: Boolean,
        val url: String,
    ) : StripItem

    data class Weather(
        override val key: String,
        val temperatureC: Int,
        val highC: Int?,
        val lowC: Int?,
        val code: Int,
        val isDay: Boolean,
        val place: String?,
        /** Start of the next hour with a 50%+ chance of rain in the next 12 h, if any. */
        val rainAt: Long?,
        val url: String,
    ) : StripItem
}

/**
 * The strip's offline copy, so the pills show the moment the feed opens (after a launcher restart
 * too) while a fresh load runs, like the story cards do from their cache.
 */
object StripJson {
    fun toJson(items: List<StripItem>): String = JSONArray().apply {
        items.forEach { item ->
            val o = JSONObject().put("key", item.key)
            when (item) {
                is StripItem.Football -> o.put("type", "football")
                    .put("competition", item.competition)
                    .put("homeName", item.homeName)
                    .put("awayName", item.awayName)
                    .put("homeLogo", item.homeLogo)
                    .put("awayLogo", item.awayLogo)
                    .put("homeScore", item.homeScore)
                    .put("awayScore", item.awayScore)
                    .put("kickOff", item.kickOff)
                    .put("status", item.status)
                    .put("live", item.live)
                    .put("url", item.url)
                is StripItem.F1 -> o.put("type", "f1")
                    .put("headline", item.headline)
                    .put("detail", item.detail)
                    .put("startsAt", item.startsAt)
                    .put("live", item.live)
                    .put("url", item.url)
                is StripItem.Weather -> o.put("type", "weather")
                    .put("temperatureC", item.temperatureC)
                    .put("highC", item.highC)
                    .put("lowC", item.lowC)
                    .put("code", item.code)
                    .put("isDay", item.isDay)
                    .put("place", item.place)
                    .put("rainAt", item.rainAt)
                    .put("url", item.url)
            }
            put(o)
        }
    }.toString()

    fun fromJson(json: String): List<StripItem> {
        val a = JSONArray(json)
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            runCatching { parse(o) }.getOrNull()
        }
    }

    private fun parse(o: JSONObject): StripItem? {
        val key = o.getString("key")
        return when (o.optString("type")) {
            "football" -> StripItem.Football(
                key = key,
                competition = o.str("competition"),
                homeName = o.getString("homeName"),
                awayName = o.getString("awayName"),
                homeLogo = o.str("homeLogo"),
                awayLogo = o.str("awayLogo"),
                homeScore = o.str("homeScore"),
                awayScore = o.str("awayScore"),
                kickOff = o.getLong("kickOff"),
                status = o.str("status"),
                live = o.optBoolean("live"),
                url = o.getString("url"),
            )
            "f1" -> StripItem.F1(
                key = key,
                headline = o.getString("headline"),
                detail = o.getString("detail"),
                startsAt = if (o.has("startsAt") && !o.isNull("startsAt")) o.getLong("startsAt") else null,
                live = o.optBoolean("live"),
                url = o.getString("url"),
            )
            "weather" -> StripItem.Weather(
                key = key,
                temperatureC = o.getInt("temperatureC"),
                highC = if (o.has("highC") && !o.isNull("highC")) o.getInt("highC") else null,
                lowC = if (o.has("lowC") && !o.isNull("lowC")) o.getInt("lowC") else null,
                code = o.getInt("code"),
                isDay = o.optBoolean("isDay", true),
                place = o.str("place"),
                rainAt = if (o.has("rainAt") && !o.isNull("rainAt")) o.getLong("rainAt") else null,
                url = o.getString("url"),
            )
            else -> null
        }
    }

    private fun JSONObject.str(name: String): String? =
        if (has(name) && !isNull(name)) optString(name).takeIf { it.isNotEmpty() } else null
}
