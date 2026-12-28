package app.lawnchair.feed

import android.util.Xml
import java.io.StringReader
import java.net.URI
import java.security.MessageDigest
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.xmlpull.v1.XmlPullParser

/**
 * Fold Launcher: a forgiving RSS 2.0 / Atom parser on XmlPullParser (no namespace processing, so
 * "media:content" arrives as one tag name). Pulls title, link, date, publisher and the best image
 * it can find: media:content / media:thumbnail / enclosure, else the first <img> in the HTML.
 */
object FeedParser {

    data class Parsed(val title: String?, val siteUrl: String?, val iconUrl: String?, val items: List<Entry>)

    data class Entry(
        val title: String,
        val link: String,
        val publishedAt: Long?,
        val imageUrl: String?,
        /** Google News: <source url="…">Outlet</source>. */
        val sourceName: String?,
        val sourceUrl: String?,
        /** The description / summary as plain text, trimmed to a couple of lines' worth. */
        val summary: String? = null,
    )

    private const val MAX_ITEMS = 60

    fun parse(xml: String): Parsed {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        // Relaxed mode lets KXmlParser accept HTML entities such as &nbsp; that some feeds use.
        runCatching { parser.setFeature("http://xmlpull.org/v1/doc/features.html#relaxed", true) }
        parser.setInput(StringReader(xml.trimStart('\uFEFF', ' ', '\n', '\r', '\t')))

        var feedTitle: String? = null
        var siteUrl: String? = null
        var iconUrl: String? = null
        val items = ArrayList<Entry>()

        var inItem = false
        var inImage = false
        var depthItem = 0
        var title: String? = null
        var link: String? = null
        var date: Long? = null
        var image: String? = null
        var imageScore = -1
        var html: String? = null
        var desc: String? = null
        var srcName: String? = null
        var srcUrl: String? = null

        fun offerImage(url: String?, score: Int) {
            val u = url?.trim()?.takeIf { it.startsWith("http") } ?: return
            if (score > imageScore) {
                image = u
                imageScore = score
            }
        }

        var event = parser.eventType
        try {
            while (event != XmlPullParser.END_DOCUMENT && items.size < MAX_ITEMS) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        val name = parser.name.lowercase(Locale.ROOT)
                        if (!inItem && (name == "item" || name == "entry")) {
                            inItem = true
                            depthItem = parser.depth
                            title = null; link = null; date = null; image = null; imageScore = -1
                            html = null; desc = null; srcName = null; srcUrl = null
                        } else if (inItem) {
                            when (name) {
                                "title" -> title = readText(parser)
                                "link" -> {
                                    val href = parser.getAttributeValue(null, "href")
                                    val rel = parser.getAttributeValue(null, "rel")
                                    if (href != null) {
                                        if (rel == null || rel == "alternate") link = link ?: href
                                        if (rel == "enclosure" && parser.getAttributeValue(null, "type")?.startsWith("image") == true) offerImage(href, 3)
                                    } else {
                                        readText(parser)?.let { if (it.isNotBlank()) link = it.trim() }
                                    }
                                }
                                "guid", "id" -> {
                                    val permalink = parser.getAttributeValue(null, "isPermaLink")
                                    val text = readText(parser)
                                    if (link == null && permalink != "false" && text?.startsWith("http") == true) link = text
                                }
                                "pubdate", "published", "updated", "dc:date" -> {
                                    val d = parseDate(readText(parser))
                                    if (d != null && (date == null || name != "updated")) date = d
                                }
                                "media:content" -> {
                                    val medium = parser.getAttributeValue(null, "medium")
                                    val type = parser.getAttributeValue(null, "type")
                                    if (medium == null || medium == "image" || type?.startsWith("image") == true) {
                                        val w = parser.getAttributeValue(null, "width")?.toIntOrNull() ?: 600
                                        offerImage(parser.getAttributeValue(null, "url"), 10 + minOf(w, 2000) / 100)
                                    }
                                }
                                "media:thumbnail" -> {
                                    val w = parser.getAttributeValue(null, "width")?.toIntOrNull() ?: 300
                                    offerImage(parser.getAttributeValue(null, "url"), 5 + minOf(w, 2000) / 200)
                                }
                                "enclosure" -> {
                                    if (parser.getAttributeValue(null, "type")?.startsWith("image") == true) {
                                        offerImage(parser.getAttributeValue(null, "url"), 8)
                                    }
                                }
                                "source" -> {
                                    srcUrl = parser.getAttributeValue(null, "url")
                                    srcName = readText(parser)
                                }
                                "description", "summary", "content", "content:encoded" -> {
                                    val text = readText(parser)
                                    if (text != null && (html == null || name.startsWith("content"))) html = text
                                    if (text != null && desc == null && (name == "description" || name == "summary")) desc = text
                                }
                            }
                        } else {
                            when (name) {
                                "image" -> inImage = true
                                "title" -> if (feedTitle == null && !inImage) feedTitle = readText(parser)
                                "url" -> if (inImage && iconUrl == null) iconUrl = readText(parser)
                                "icon", "logo" -> if (iconUrl == null) iconUrl = readText(parser)
                                "link" -> {
                                    val href = parser.getAttributeValue(null, "href")
                                    val rel = parser.getAttributeValue(null, "rel")
                                    if (href != null) {
                                        if (siteUrl == null && (rel == null || rel == "alternate")) siteUrl = href
                                    } else if (siteUrl == null && !inImage) {
                                        siteUrl = readText(parser)?.trim()?.takeIf { it.startsWith("http") }
                                    }
                                }
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val name = parser.name.lowercase(Locale.ROOT)
                        if (name == "image") inImage = false
                        if (inItem && parser.depth == depthItem && (name == "item" || name == "entry")) {
                            inItem = false
                            if (imageScore < 0) offerImage(firstImg(html), 1)
                            val t = clean(title)
                            val l = link?.trim()
                            if (!t.isNullOrBlank() && !l.isNullOrBlank() && l.startsWith("http")) {
                                items += Entry(t, l, date, image?.let(::upgradeImage), srcName?.trim(), srcUrl, snippet(desc ?: html))
                            }
                        }
                    }
                }
                event = parser.next()
            }
        } catch (e: org.xmlpull.v1.XmlPullParserException) {
            // Broken markup part-way through: keep the stories read so far, if any.
            if (items.isEmpty()) throw e
        }
        return Parsed(clean(feedTitle), siteUrl, iconUrl, items)
    }

    /** Reads an element's text (CDATA included), skipping any nested tags. */
    private fun readText(parser: XmlPullParser): String? {
        val sb = StringBuilder()
        val depth = parser.depth
        var event = parser.next()
        while (!(event == XmlPullParser.END_TAG && parser.depth == depth) && event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.TEXT || event == XmlPullParser.CDSECT) sb.append(parser.text)
            event = parser.next()
        }
        return sb.toString().takeIf { it.isNotBlank() }
    }

    private val IMG = Regex("""<img[^>]+src\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val TAGS = Regex("<[^>]+>")
    private val SPACES = Regex("\\s+")

    private fun firstImg(html: String?): String? =
        html?.let { IMG.find(it)?.groupValues?.get(1) }?.replace("&amp;", "&")?.replace("&#038;", "&")

    private val BLOCKS = Regex("(?is)<(script|style|figure|figcaption)[^>]*>.*?</\\1>")

    /** Plain text for a card's snippet: tags and entities gone, at most about two lines. */
    fun snippet(html: String?): String? {
        val text = clean(html?.replace(BLOCKS, " "))?.replace(WP_FOOTER, "")?.trim() ?: return null
        if (text.length < 20) return null
        if (text.length <= 220) return text
        val cut = text.take(220)
        return cut.substringBeforeLast(' ', cut).trimEnd(',', ';', ':', ' ') + "\u2026"
    }

    fun clean(text: String?): String? = text
        ?.replace(TAGS, " ")
        ?.let(::unescape)
        ?.replace(SPACES, " ")
        ?.trim()

    private fun unescape(s: String): String = s
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&#039;", "'").replace("&apos;", "'")
        .replace("&#8217;", "\u2019").replace("&#8216;", "\u2018").replace("&#8220;", "\u201C")
        .replace("&#8221;", "\u201D").replace("&#8211;", "\u2013").replace("&#8212;", "\u2014")
        .replace("&nbsp;", " ").replace("&#160;", " ")
        .replace(NUMERIC) { m ->
            val code = m.groupValues[1].let { if (it.startsWith("x") || it.startsWith("X")) it.drop(1).toIntOrNull(16) else it.toIntOrNull() }
            code?.takeIf { Character.isValidCodePoint(it) }?.let { String(Character.toChars(it)) } ?: m.value
        }

    private val NUMERIC = Regex("&#([xX]?[0-9a-fA-F]+);")
    private val WP_FOOTER = Regex("(?i)\\s*(The post .{0,300} appeared first on .*|Continue reading.*|Read more.*)$")

    /** BBC thumbnails come at 240 px; the same path serves 976 px. */
    fun upgradeImage(url: String): String =
        url.replace("/ace/standard/240/", "/ace/standard/976/")
            .replace("/ace/standard/144/", "/ace/standard/976/")

    private val RFC_1123 = DateTimeFormatter.RFC_1123_DATE_TIME
    private val RFC_822_NAMED = DateTimeFormatter.ofPattern("EEE, d MMM yyyy HH:mm[:ss] zzz", Locale.ENGLISH)
    private val RFC_822_NODAY = DateTimeFormatter.ofPattern("d MMM yyyy HH:mm[:ss] Z", Locale.ENGLISH)

    fun parseDate(text: String?): Long? {
        val s = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        runCatching { return OffsetDateTime.parse(s).toInstant().toEpochMilli() }
        runCatching { return ZonedDateTime.parse(s, RFC_1123).toInstant().toEpochMilli() }
        runCatching { return ZonedDateTime.parse(s, RFC_822_NAMED).toInstant().toEpochMilli() }
        runCatching { return ZonedDateTime.parse(s, RFC_822_NODAY).toInstant().toEpochMilli() }
        return null
    }

    fun host(url: String?): String? = runCatching { URI(url).host?.removePrefix("www.") }.getOrNull()

    fun faviconUrl(siteUrl: String?): String? {
        val host = runCatching { URI(siteUrl).host }.getOrNull() ?: return null
        return "https://www.google.com/s2/favicons?domain=$host&sz=64"
    }

    fun stableId(link: String): String =
        MessageDigest.getInstance("SHA-1").digest(link.toByteArray()).take(10).joinToString("") { "%02x".format(it) }
}
