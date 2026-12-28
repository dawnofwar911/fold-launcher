package app.lawnchair.feed

import android.content.Context
import android.os.SystemClock
import android.util.Log
import coil.imageLoader
import coil.request.ImageRequest
import coil.size.Precision
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Fold Launcher: finds a picture for a story that came without one, lazily, as its card shows.
 *
 * - RSS stories: the article's og:image / twitter:image (read from the page's <head> only).
 * - Google News stories: their links are Google redirect pages. Older links carry the publisher
 *   URL inside the base64 id, which is decoded locally; newer ones need the same batchexecute
 *   lookup news.google.com makes in the browser (the page that holds its signature is ~600 KB
 *   and the signature sits near the end, so the page is read to the end). Then the publisher's
 *   og:image. The lookup is capped at [GNEWS_PER_HOUR] per hour and stops for 6 h after Google
 *   refuses one (HTTP 429 or its "sorry" page), so the phone never hammers Google.
 *
 * Results are cached on disk per story (= per link), "no picture" too, except a Google News
 * lookup that failed before reaching the publisher, which is retried after half an hour.
 */
object FeedImages {
    private const val TAG = "FeedImages"
    private const val UA = "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0 Mobile Safari/537.36"
    private const val MAX_HTML = 512 * 1024
    private const val MAX_GNEWS_PAGE = 2 * 1024 * 1024
    private const val GNEWS_PER_HOUR = 30
    private const val GNEWS_PAUSE_MS = 6 * 60 * 60_000L
    private const val RETRY_MS = 30 * 60_000L
    private const val MAX_CACHE = 600
    private const val NONE = ""

    private val gate = Semaphore(4)
    private val cache = ConcurrentHashMap<String, String>()

    /** Publisher URLs behind Google News links, for sharing the real article. In memory only. */
    private val articles = ConcurrentHashMap<String, String>()

    /** Google News lookups that failed this session, by story id, with when. */
    private val failedAt = ConcurrentHashMap<String, Long>()
    @Volatile private var loaded = false
    @Volatile private var dirty = 0

    private val gnewsCalls = ArrayDeque<Long>()
    @Volatile private var gnewsPausedUntil = 0L

    // ---- Prefetch (ahead of the viewport) ----

    private val prefetchScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val inFlight = ConcurrentHashMap<String, Job>()

    /** When the feed first asked for a story's picture ([SystemClock.elapsedRealtime]). */
    private val requestedAt = ConcurrentHashMap<String, Long>()

    /** Stories whose picture is decoded into Coil's caches, or known to have none / to have failed. */
    private val settledIds = ConcurrentHashMap.newKeySet<String>()

    private val _settled = MutableStateFlow(0)

    /** Bumps each time a prefetch settles, so the feed can reveal the next cards. */
    val settledCount: StateFlow<Int> = _settled.asStateFlow()

    /**
     * Gets a story's picture ready before its card shows: finds the URL (og:image or the Google
     * News lookup) if needed, then has Coil download and decode it at [widthPx]×[heightPx] into
     * its memory and disk caches, which the card's AsyncImage then hits instantly (same data key,
     * a decoded size at least as large as the card's).
     */
    fun prefetch(context: Context, item: FeedItem, widthPx: Int, heightPx: Int) {
        requestedAt.putIfAbsent(item.id, SystemClock.elapsedRealtime())
        if (item.id in settledIds || inFlight.containsKey(item.id)) return
        val known = item.imageUrl ?: cached(context, item)
        if (known == NONE || (known == null && !mayFind(context, item))) {
            markSettled(item.id)
            return
        }
        val app = context.applicationContext
        inFlight[item.id] = prefetchScope.launch {
            try {
                val url = known ?: resolve(app, item)
                if (url != null && widthPx > 0 && heightPx > 0) {
                    val request = ImageRequest.Builder(app)
                        .data(url)
                        .size(widthPx, heightPx)
                        .precision(Precision.INEXACT)
                        .build()
                    app.imageLoader.execute(request)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.d(TAG, "prefetch failed: ${e.javaClass.simpleName}")
            } finally {
                inFlight.remove(item.id)
                markSettled(item.id)
            }
        }
    }

    private fun markSettled(id: String) {
        if (settledIds.add(id)) _settled.value = _settled.value + 1
    }

    /** Whether a story's picture question is answered: decoded, none, or failed. */
    fun isSettled(context: Context, item: FeedItem): Boolean {
        if (item.id in settledIds) return true
        if (inFlight.containsKey(item.id)) return false
        if (item.imageUrl != null) return false
        val known = cached(context, item)
        return known == NONE || (known == null && !mayFind(context, item))
    }

    /** How long ago the feed first asked for this story's picture, or 0. */
    fun waitedMs(item: FeedItem): Long = requestedAt[item.id]?.let { SystemClock.elapsedRealtime() - it } ?: 0L

    // ---- Card layout, decided once per story ----

    /** Whether each story's card was first shown with a picture slot, so it never changes shape. */
    private val layouts = ConcurrentHashMap<String, Boolean>()

    fun layoutFor(id: String): Boolean? = layouts[id]

    fun rememberLayout(id: String, withPicture: Boolean): Boolean = layouts.putIfAbsent(id, withPicture) ?: withPicture

    /** The feed went back to the top with a fresh list: cards may be laid out afresh. */
    fun forgetLayouts() = layouts.clear()

    /** The cached answer without any network: null = not looked up yet, "" = no picture. */
    fun cached(context: Context, item: FeedItem): String? {
        ensureLoaded(context)
        return cache[item.id]
    }

    /** Whether [resolve] may still find a picture now, so the card can hold a placeholder for it. */
    fun mayFind(context: Context, item: FeedItem): Boolean {
        if (item.imageUrl != null) return false
        ensureLoaded(context)
        if (cache.containsKey(item.id)) return false
        if (!item.fromGoogleNews) return true
        val failed = failedAt[item.id]
        if (failed != null && System.currentTimeMillis() - failed < RETRY_MS) return false
        return oldStyleArticle(item.link) != null || !gnewsLimited()
    }

    /** The link to share: the publisher's article when it is known, else the story's link. */
    fun shareLink(item: FeedItem): String = articles[item.id] ?: oldStyleArticle(item.link) ?: item.link

    suspend fun resolve(context: Context, item: FeedItem): String? {
        item.imageUrl?.let { return it }
        ensureLoaded(context)
        cache[item.id]?.let { return it.ifEmpty { null } }
        return gate.withPermit {
            cache[item.id]?.let { return@withPermit it.ifEmpty { null } }
            var article: String? = null
            val found = try {
                withContext(Dispatchers.IO) {
                    article = if (item.fromGoogleNews) decodeGoogleNews(item.link) else item.link
                    article?.let { ogImage(it) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.d(TAG, "image lookup failed: ${e.javaClass.simpleName}")
                null
            }
            val publisherUrl = article
            if (item.fromGoogleNews && publisherUrl != null && !publisherUrl.contains("news.google.com")) {
                articles[item.id] = publisherUrl
            }
            // A Google News story whose publisher was never reached is retried later; anything else is final.
            if (found != null || !item.fromGoogleNews || publisherUrl != null) {
                cache[item.id] = found ?: NONE
                persistSoon(context)
            } else {
                failedAt[item.id] = System.currentTimeMillis()
            }
            found
        }
    }

    private fun gnewsLimited(): Boolean {
        val now = System.currentTimeMillis()
        if (now < gnewsPausedUntil) return true
        synchronized(gnewsCalls) {
            while (gnewsCalls.isNotEmpty() && now - gnewsCalls.first() > 3_600_000L) gnewsCalls.removeFirst()
            return gnewsCalls.size >= GNEWS_PER_HOUR
        }
    }

    private val SIG = Regex("""data-n-a-sg="([^"]+)"""")
    private val TS = Regex("""data-n-a-ts="([^"]+)"""")
    private val RESULT = Regex("""garturlres\\",\\"(https?://[^\\"]+)""")

    private fun articleId(link: String): String? =
        link.substringAfter("/articles/", "").substringBefore("?").takeIf { it.isNotBlank() }

    /**
     * Older Google News ids are base64 of a small protobuf holding the publisher URL itself
     * (0x08 0x13 0x22, a length, the URL). Newer ones hold an opaque "AU_yqL…" token instead.
     */
    private fun oldStyleArticle(link: String): String? {
        if (!link.contains("news.google.com")) return null
        val id = articleId(link) ?: return null
        return runCatching {
            val bytes = android.util.Base64.decode(id, android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP)
            if (bytes.size < 4 || bytes[0] != 0x08.toByte() || bytes[2] != 0x22.toByte()) return@runCatching null
            var i = 3
            var len = 0
            var shift = 0
            while (i < bytes.size) {
                val b = bytes[i++].toInt() and 0xFF
                len = len or ((b and 0x7F) shl shift)
                if (b and 0x80 == 0) break
                shift += 7
            }
            if (len <= 0 || i + len > bytes.size) return@runCatching null
            String(bytes, i, len, Charsets.UTF_8).takeIf { it.startsWith("http") && !it.contains(' ') }
        }.getOrNull()
    }

    /** The publisher URL behind a news.google.com/rss/articles/… link, or null. */
    private fun decodeGoogleNews(link: String): String? {
        if (!link.contains("news.google.com")) return link
        oldStyleArticle(link)?.let { return it }
        if (gnewsLimited()) return null
        synchronized(gnewsCalls) { gnewsCalls.addLast(System.currentTimeMillis()) }
        val id = articleId(link) ?: return null
        val page = try {
            http("https://news.google.com/rss/articles/$id", null, MAX_GNEWS_PAGE, stopAfter = "data-n-a-sg=")
        } catch (e: RefusedException) {
            gnewsPausedUntil = System.currentTimeMillis() + GNEWS_PAUSE_MS
            return null
        }
        val sig = SIG.find(page)?.groupValues?.get(1) ?: return null
        val ts = TS.find(page)?.groupValues?.get(1) ?: return null
        val inner = "[\"garturlreq\",[[\"X\",\"X\",[\"X\",\"X\"],null,null,1,1,\"US:en\",null,1,null,null,null,null,null,0,1]," +
            "\"X\",\"X\",1,[1,1,1],1,1,null,0,0,null,0],\"$id\",$ts,\"$sig\"]"
        val req = JSONObjectArray.wrap(inner)
        val body = "f.req=" + URLEncoder.encode(req, "UTF-8")
        val response = try {
            http("https://news.google.com/_/DotsSplashUi/data/batchexecute", body, MAX_HTML)
        } catch (e: RefusedException) {
            gnewsPausedUntil = System.currentTimeMillis() + GNEWS_PAUSE_MS
            return null
        }
        return RESULT.find(response)?.groupValues?.get(1)?.replace("\\u003d", "=")?.replace("\\u0026", "&")
    }

    /** Builds [[["Fbv4je", "<inner>", null, "generic"]]] with the inner request JSON-escaped. */
    private object JSONObjectArray {
        fun wrap(inner: String): String = "[[[\"Fbv4je\"," + JSONObject.quote(inner) + ",null,\"generic\"]]]"
    }

    /** Google said no (429, 403 or its "sorry" page): back off. */
    private class RefusedException(message: String) : IOException(message)

    private val OG = listOf(
        Regex("""<meta[^>]+property=["']og:image(?::secure_url|:url)?["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
        Regex("""<meta[^>]+content=["']([^"']+)["'][^>]+property=["']og:image(?::secure_url|:url)?["']""", RegexOption.IGNORE_CASE),
        Regex("""<meta[^>]+name=["']twitter:image(?::src)?["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
        Regex("""<meta[^>]+content=["']([^"']+)["'][^>]+name=["']twitter:image(?::src)?["']""", RegexOption.IGNORE_CASE),
        Regex("""<link[^>]+rel=["']image_src["'][^>]+href=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
    )

    private fun ogImage(url: String): String? {
        val html = http(url, null, MAX_HTML, stopAfter = "</head>")
        val raw = OG.firstNotNullOfOrNull { it.find(html)?.groupValues?.get(1) } ?: return null
        val clean = raw.replace("&amp;", "&").replace("&#038;", "&").trim()
        if (clean.contains("googleusercontent.com") && url.contains("news.google.com")) return null
        // Site logos stand in for a missing picture on some pages; a card is better without them.
        if (LOGO.containsMatchIn(clean.substringBefore('?'))) return null
        return runCatching { URL(URL(url), clean).toString() }.getOrNull()
            ?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
            ?.let(FeedParser::upgradeImage)
    }

    private val LOGO = Regex("""(?i)(logo|favicon|default[-_]?(share|og|image)|placeholder)[^/]*\.(png|svg|jpe?g|webp)$""")

    /**
     * GETs (or POSTs [postBody] to) [url] and returns at most [maxBytes] of it as text, stopping
     * early a little after [stopAfter] appears (the end of <head>, say).
     */
    private fun http(url: String, postBody: String?, maxBytes: Int, stopAfter: String? = null): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 12_000
            c.readTimeout = 15_000
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", UA)
            c.setRequestProperty("Accept-Language", "en-GB,en;q=0.8")
            if (postBody != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8")
                c.outputStream.use { it.write(postBody.toByteArray()) }
            }
            val code = c.responseCode
            val google = c.url.host?.contains("google.com") == true
            if (google && (code == 429 || code == 403)) throw RefusedException("HTTP $code")
            if (code !in 200..299) throw IOException("HTTP $code")
            // Google answers a refused call with a redirect to its "sorry" page.
            if (google && c.url.path.startsWith("/sorry")) throw RefusedException("sorry page")
            c.inputStream.use { input ->
                val buffer = ByteArray(16 * 1024)
                val out = java.io.ByteArrayOutputStream()
                val marker = stopAfter?.toByteArray()
                var tail = ByteArray(0)
                var markerAt = -1
                while (out.size() < maxBytes) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    val before = out.size()
                    out.write(buffer, 0, n)
                    if (marker == null) continue
                    if (markerAt < 0) {
                        // Search the new bytes plus the end of the old ones, so a split marker is found.
                        val window = tail + buffer.copyOf(n)
                        val at = indexOf(window, marker)
                        if (at >= 0) markerAt = before - tail.size + at
                        tail = window.copyOfRange((window.size - marker.size + 1).coerceAtLeast(0), window.size)
                    } else if (out.size() - markerAt > 4096) {
                        break
                    }
                }
                return out.toString("UTF-8")
            }
        } finally {
            c.disconnect()
        }
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty()) return -1
        var i = 0
        val last = haystack.size - needle.size
        while (i <= last) {
            var j = 0
            while (j < needle.size && haystack[i + j] == needle[j]) j++
            if (j == needle.size) return i
            i++
        }
        return -1
    }

    // ---- Disk cache ----

    // v2: v1 cached "no picture" for every Google News story, because the signature sits past
    // the first 256 KB of Google's page and the lookup always failed.
    private fun file(context: Context) = File(context.cacheDir, "fold_feed_images_v2.json")

    private fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            runCatching {
                val f = file(context)
                if (f.exists()) {
                    val o = JSONObject(f.readText())
                    o.keys().forEach { cache[it] = o.optString(it) }
                }
            }
            loaded = true
        }
    }

    private fun persistSoon(context: Context) {
        if (++dirty % 5 != 0) return
        persist(context)
    }

    fun persist(context: Context) {
        runCatching {
            val entries = cache.entries.toList().takeLast(MAX_CACHE)
            val o = JSONObject()
            entries.forEach { o.put(it.key, it.value) }
            file(context).writeText(o.toString())
        }
    }
}
