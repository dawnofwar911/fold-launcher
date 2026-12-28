package app.lawnchair.feed

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Fold Launcher: finds a picture for a story that came without one, lazily, as its card shows.
 *
 * - RSS stories: the article's og:image / twitter:image (first 256 KB of the page only).
 * - Google News stories: their links are Google redirect pages, so first the real article URL is
 *   looked up (the same batchexecute call news.google.com makes in the browser), then its og:image.
 *   That lookup is capped at [GNEWS_PER_HOUR] per hour and stops for 6 h after any refusal, so the
 *   phone never hammers Google. Without it the card simply has no picture.
 *
 * Results (including "no picture") are cached on disk, so each story is looked up once.
 */
object FeedImages {
    private const val TAG = "FeedImages"
    private const val UA = "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0 Mobile Safari/537.36"
    private const val MAX_HTML = 256 * 1024
    private const val GNEWS_PER_HOUR = 20
    private const val GNEWS_PAUSE_MS = 6 * 60 * 60_000L
    private const val MAX_CACHE = 600
    private const val NONE = ""

    private val gate = Semaphore(3)
    private val cache = ConcurrentHashMap<String, String>()
    @Volatile private var loaded = false
    @Volatile private var dirty = 0

    private val gnewsCalls = ArrayDeque<Long>()
    @Volatile private var gnewsPausedUntil = 0L

    /** The cached answer without any network: null = not looked up yet, "" = no picture. */
    fun cached(context: Context, item: FeedItem): String? {
        ensureLoaded(context)
        return cache[item.id]
    }

    suspend fun resolve(context: Context, item: FeedItem): String? {
        item.imageUrl?.let { return it }
        ensureLoaded(context)
        cache[item.id]?.let { return it.ifEmpty { null } }
        return gate.withPermit {
            cache[item.id]?.let { return@withPermit it.ifEmpty { null } }
            val found = try {
                withContext(Dispatchers.IO) {
                    val article = if (item.fromGoogleNews) decodeGoogleNews(item.link) else item.link
                    article?.let { ogImage(it) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.d(TAG, "image lookup failed: ${e.javaClass.simpleName}")
                null
            }
            // A Google News lookup skipped by the cap is retried later; anything else is final.
            if (found != null || !item.fromGoogleNews || !gnewsLimited()) {
                cache[item.id] = found ?: NONE
                persistSoon(context)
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

    /** The publisher URL behind a news.google.com/rss/articles/… link, or null. */
    private fun decodeGoogleNews(link: String): String? {
        if (!link.contains("news.google.com")) return link
        if (gnewsLimited()) return null
        synchronized(gnewsCalls) { gnewsCalls.addLast(System.currentTimeMillis()) }
        val id = link.substringAfter("/articles/").substringBefore("?").takeIf { it.isNotBlank() } ?: return null
        val page = try {
            http("https://news.google.com/rss/articles/$id", null)
        } catch (e: IOException) {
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
            http("https://news.google.com/_/DotsSplashUi/data/batchexecute", body)
        } catch (e: IOException) {
            gnewsPausedUntil = System.currentTimeMillis() + GNEWS_PAUSE_MS
            return null
        }
        return RESULT.find(response)?.groupValues?.get(1)?.replace("\\u003d", "=")?.replace("\\u0026", "&")
    }

    /** Builds [[["Fbv4je", "<inner>", null, "generic"]]] with the inner request JSON-escaped. */
    private object JSONObjectArray {
        fun wrap(inner: String): String = "[[[\"Fbv4je\"," + JSONObject.quote(inner) + ",null,\"generic\"]]]"
    }

    private val OG = listOf(
        Regex("""<meta[^>]+property=["']og:image(?::secure_url)?["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
        Regex("""<meta[^>]+content=["']([^"']+)["'][^>]+property=["']og:image["']""", RegexOption.IGNORE_CASE),
        Regex("""<meta[^>]+name=["']twitter:image(?::src)?["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
    )

    private fun ogImage(url: String): String? {
        val html = http(url, null)
        val raw = OG.firstNotNullOfOrNull { it.find(html)?.groupValues?.get(1) } ?: return null
        val clean = raw.replace("&amp;", "&").trim()
        if (clean.contains("googleusercontent.com") && url.contains("news.google.com")) return null
        return runCatching { URL(URL(url), clean).toString() }.getOrNull()?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
    }

    private fun http(url: String, postBody: String?): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 12_000
            c.readTimeout = 12_000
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
            if (code !in 200..299) throw IOException("HTTP $code")
            // Google answers a refused call with a redirect to its "sorry" page.
            if (c.url.host?.contains("google.com") == true && c.url.path.startsWith("/sorry")) throw IOException("refused")
            c.inputStream.use { input ->
                val buffer = ByteArray(16 * 1024)
                val out = java.io.ByteArrayOutputStream()
                while (out.size() < MAX_HTML) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                }
                return out.toString("UTF-8")
            }
        } finally {
            c.disconnect()
        }
    }

    // ---- Disk cache ----

    private fun file(context: Context) = File(context.cacheDir, "fold_feed_images.json")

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
