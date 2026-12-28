package app.lawnchair.smartspace.glance

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Fold Launcher: the small HTTP client the network-backed Glance sources share (F1, football,
 * Octopus Energy, Met Office warnings). Plain HttpURLConnection on Dispatchers.IO, a memory cache,
 * an optional disk cache for public data, and no API keys of our own: anything secret comes from
 * the user and goes only in headers, never in a log line or on disk.
 */
object GlanceNet {
    private const val TAG = "GlanceNet"
    private const val TIMEOUT_MS = 15_000
    private const val USER_AGENT = "FoldLauncher-Glance/1 (+https://github.com/dawnofwar911/fold-launcher)"

    class HttpException(val code: Int) : IOException("HTTP $code")

    private data class Cached(val fetchedAt: Long, val body: String)

    private val memory = ConcurrentHashMap<String, Cached>()

    /**
     * GET [url] as text. A cached copy younger than [maxAgeMs] is returned without a request.
     * When the request fails, a stale copy is returned if one exists and [staleOk]; otherwise it throws.
     * [diskCache] keeps public responses across launcher restarts; leave it off for anything signed.
     */
    suspend fun get(
        context: Context,
        url: String,
        maxAgeMs: Long,
        headers: Map<String, String> = emptyMap(),
        diskCache: Boolean = true,
        staleOk: Boolean = true,
    ): String = withContext(Dispatchers.IO) {
        val key = sha1(url + headers.keys.sorted().joinToString())
        val now = System.currentTimeMillis()
        val cached = memory[key] ?: if (diskCache) readDisk(context, key) else null
        if (cached != null && now - cached.fetchedAt in 0L until maxAgeMs) return@withContext cached.body
        try {
            val body = request("GET", url, headers, null)
            Cached(System.currentTimeMillis(), body).also {
                memory[key] = it
                if (diskCache) writeDisk(context, key, it)
            }.body
        } catch (e: IOException) {
            // Never log the URL's query or headers: some carry the user's account number or key.
            Log.d(TAG, "GET ${URL(url).host} failed: ${e.javaClass.simpleName} ${(e as? HttpException)?.code ?: ""}")
            if (staleOk && cached != null) cached.body else throw e
        }
    }

    /** POST a JSON body; never cached. */
    suspend fun postJson(url: String, json: String, headers: Map<String, String> = emptyMap()): String =
        withContext(Dispatchers.IO) {
            request("POST", url, headers + ("Content-Type" to "application/json"), json)
        }

    fun forget(url: String, headers: Map<String, String> = emptyMap()) {
        memory.remove(sha1(url + headers.keys.sorted().joinToString()))
    }

    private fun request(method: String, url: String, headers: Map<String, String>, body: String?): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Accept", "application/json, application/rss+xml, application/xml, */*")
            headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            if (code !in 200..299) throw HttpException(code)
            return connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            connection.disconnect()
        }
    }

    private fun dir(context: Context) = File(context.cacheDir, "glance_net").apply { mkdirs() }

    private fun readDisk(context: Context, key: String): Cached? = runCatching {
        val file = File(dir(context), key)
        if (!file.exists()) return null
        Cached(file.lastModified(), file.readText()).also { memory[key] = it }
    }.getOrNull()

    private fun writeDisk(context: Context, key: String, cached: Cached) {
        runCatching {
            val file = File(dir(context), key)
            file.writeText(cached.body)
            file.setLastModified(cached.fetchedAt)
        }
    }

    private fun sha1(text: String): String =
        MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    /**
     * Epoch millis for an ISO 8601 timestamp: "2026-12-29T19:30Z", "2026-12-29T19:30:00+00:00",
     * "2026-12-29T19:30:00" (read in [zoneForLocal]) or a bare date (its start in [zoneForLocal]).
     */
    fun parseInstant(text: String?, zoneForLocal: ZoneId = ZoneOffset.UTC): Long? {
        val s = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        runCatching { return OffsetDateTime.parse(s).toInstant().toEpochMilli() }
        runCatching { return LocalDateTime.parse(s).atZone(zoneForLocal).toInstant().toEpochMilli() }
        runCatching { return LocalDate.parse(s).atStartOfDay(zoneForLocal).toInstant().toEpochMilli() }
        return null
    }
}

/** Fold Launcher: doubling retry delay for a network source, reset by a success. */
class GlanceBackoff(private val baseMs: Long = 60_000L, private val maxMs: Long = 60 * 60_000L) {
    private var failures = 0

    val failing get() = failures > 0

    fun success() {
        failures = 0
    }

    /** Records a failure and returns how long to wait before trying again. */
    fun failure(): Long {
        failures++
        return min(maxMs, baseMs shl min(failures - 1, 8))
    }
}
