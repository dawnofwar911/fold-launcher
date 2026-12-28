package app.lawnchair.smartspace.glance

import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.ChronoField
import java.util.Locale
import kotlin.math.cos
import kotlin.math.hypot

/**
 * Fold Launcher: Met Office National Severe Weather Warnings, from the public per-region RSS feeds
 * (https://www.metoffice.gov.uk/public/data/PWSCache/WarningsRSS/Region/<code>; empty when there are none).
 * "Yellow warning · Wind until 18:00": yellow 7, amber 9, red 10.4.
 */
object GlanceWarnings {
    const val FEED_BASE = "https://www.metoffice.gov.uk/public/data/PWSCache/WarningsRSS/Region/"
    const val WARNINGS_PAGE = "https://www.metoffice.gov.uk/weather/warnings-and-advice/uk-warnings"
    const val REGION_AUTO = "auto"
    const val REFRESH_MS = 15 * 60_000L

    const val SCORE_YELLOW = 7f
    const val SCORE_AMBER = 9f
    const val SCORE_RED = 10.4f

    private val UK: ZoneId = ZoneId.of("Europe/London")

    /** Met Office warning regions, with a rough centre for picking one from a location. */
    enum class Region(val code: String, val lat: Double, val lng: Double) {
        ORKNEY_SHETLAND("os", 59.6, -2.2),
        HIGHLANDS_EILEAN_SIAR("he", 57.6, -5.0),
        GRAMPIAN("gr", 57.2, -2.6),
        STRATHCLYDE("st", 55.7, -4.7),
        CENTRAL_TAYSIDE_FIFE("ta", 56.4, -3.6),
        DUMFRIES_LOTHIAN_BORDERS("dg", 55.4, -3.2),
        NORTHERN_IRELAND("ni", 54.6, -6.7),
        WALES("wl", 52.3, -3.7),
        NORTH_WEST_ENGLAND("nw", 54.0, -2.7),
        NORTH_EAST_ENGLAND("ne", 54.9, -1.7),
        YORKSHIRE_HUMBER("yh", 53.9, -1.2),
        WEST_MIDLANDS("wm", 52.5, -2.2),
        EAST_MIDLANDS("em", 52.9, -0.9),
        EAST_OF_ENGLAND("ee", 52.3, 0.6),
        SOUTH_WEST_ENGLAND("sw", 50.8, -3.7),
        LONDON_SOUTH_EAST("se", 51.3, -0.5),
        ;

        val feedUrl get() = FEED_BASE + code

        companion object {
            fun fromCode(code: String?): Region? = values().firstOrNull { it.code == code }

            /** Nearest region centre; null outside the UK. Good enough for a regional feed, not a county one. */
            fun nearest(lat: Double, lng: Double): Region? {
                if (lat !in 49.5..61.5 || lng !in -8.8..2.2) return null
                return values().minByOrNull { r -> hypot(r.lat - lat, (r.lng - lng) * cos(Math.toRadians(lat))) }
            }
        }
    }

    enum class Level(val score: Float) { YELLOW(SCORE_YELLOW), AMBER(SCORE_AMBER), RED(SCORE_RED) }

    data class Warning(
        val level: Level,
        /** "Wind", "Rain", "Snow, ice"… */
        val type: String,
        val from: Long?,
        val until: Long?,
        val link: String?,
    )

    /** <item>s of a region feed. */
    fun parse(rss: String, now: Long): List<Warning> =
        Regex("<item>(.*?)</item>", RegexOption.DOT_MATCHES_ALL).findAll(rss).mapNotNull { item ->
            val body = item.groupValues[1]
            val title = tag(body, "title") ?: return@mapNotNull null
            val description = tag(body, "description").orEmpty()
            val head = Regex("^(Yellow|Amber|Red) warning of (.+?) affecting", RegexOption.IGNORE_CASE).find(title)
                ?: return@mapNotNull null
            val level = Level.valueOf(head.groupValues[1].uppercase(Locale.ROOT))
            val type = head.groupValues[2].trim().replaceFirstChar { it.titlecase(Locale.UK) }
            val valid = Regex("valid from (\\d{4} \\w{3} \\d{1,2} \\w{3,4}) to (\\d{4} \\w{3} \\d{1,2} \\w{3,4})", RegexOption.IGNORE_CASE)
                .find(description)
            val from = valid?.let { ukTime(it.groupValues[1], now) }
            val until = valid?.let { ukTime(it.groupValues[2], now) }?.let { u -> if (from != null && u < from) plusYear(u) else u }
            val link = tag(body, "link")?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
                ?.replaceFirst("http://", "https://")
            Warning(level, type, from, until, link)
        }.toList()

    /** Warnings still in force or to come, worst (then soonest) first. */
    fun relevant(warnings: List<Warning>, now: Long): List<Warning> =
        warnings.filter { it.until == null || it.until > now }
            .sortedWith(compareByDescending<Warning> { it.level.ordinal }.thenBy { it.from ?: 0L })

    private fun tag(body: String, name: String): String? =
        Regex("<$name>(.*?)</$name>", RegexOption.DOT_MATCHES_ALL).find(body)?.groupValues?.get(1)?.let { unescape(it.trim()) }

    private fun unescape(s: String) = s
        .removePrefix("<![CDATA[").removeSuffix("]]>")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&")

    /** "0600 Sun 21 Jan" (UK time, no year) → epoch millis, in the year that puts it nearest [now]. */
    private fun ukTime(text: String, now: Long): Long? = runCatching {
        val nowUk = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(now), UK)
        // Parse without the weekday (it would clash with the placeholder year), then pick the year.
        val parts = text.trim().split(Regex("\\s+"))
        // English short months ("Sep"; en-GB would want "Sept").
        val noDay = "${parts[0]} ${parts[2]} ${parts[3].take(3)}"
        val f = DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("HHmm d MMM")
            .parseDefaulting(ChronoField.YEAR, nowUk.year.toLong()).toFormatter(Locale.ENGLISH)
        val local = LocalDateTime.parse(noDay, f)
        listOf(local.minusYears(1), local, local.plusYears(1))
            .map { it.atZone(UK).toInstant().toEpochMilli() }
            .minByOrNull { kotlin.math.abs(it - now) }!!
    }.getOrNull()

    private fun plusYear(t: Long): Long =
        ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(t), UK).plusYears(1).toInstant().toEpochMilli()
}
