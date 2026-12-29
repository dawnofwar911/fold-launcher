package app.lawnchair.smartspace.glance

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.util.Log
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Fold Launcher: small public images for the 2-row Glance's bold layout (football crests). Each is
 * fetched once over https, scaled down, kept on disk for [MAX_AGE_MS] and in memory as one [Icon]
 * per url, so a card rebuilt every minute keeps the same Icon and the view doesn't reload it.
 * [cached] never touches the network, for code that can't wait.
 */
object GlanceImages {
    private const val TAG = "GlanceImages"
    private const val TIMEOUT_MS = 10_000
    private const val MAX_BYTES = 512 * 1024
    private const val TARGET_PX = 192
    private const val MAX_AGE_MS = 14L * 24 * 60 * 60_000L
    private const val RETRY_MS = 30 * 60_000L

    private val icons = ConcurrentHashMap<String, Icon>()
    private val failedAt = ConcurrentHashMap<String, Long>()

    /** The image at [url] if it is already in memory. */
    fun cached(url: String?): Icon? = url?.let { icons[it] }

    /** The image at [url], from memory, disk or the network; null when it can't be had (retried later). */
    suspend fun load(context: Context, url: String?): Icon? {
        if (url.isNullOrBlank() || !url.startsWith("https://")) return null
        icons[url]?.let { return it }
        failedAt[url]?.let { if (System.currentTimeMillis() - it < RETRY_MS) return null }
        return withContext(Dispatchers.IO) {
            try {
                val file = File(File(context.cacheDir, "glance_images").apply { mkdirs() }, sha1(url))
                val fresh = file.exists() && System.currentTimeMillis() - file.lastModified() < MAX_AGE_MS
                val bytes = if (fresh) file.readBytes() else download(url)?.also { file.writeBytes(it) }
                val bitmap = bytes?.let { decode(it) }
                if (bitmap == null) {
                    failedAt[url] = System.currentTimeMillis()
                    null
                } else {
                    Icon.createWithBitmap(bitmap).also { icons[url] = it }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.d(TAG, "Image unavailable: ${e.javaClass.simpleName}")
                failedAt[url] = System.currentTimeMillis()
                null
            }
        }
    }

    private fun download(url: String): ByteArray? {
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.instanceFollowRedirects = true
            if (connection.responseCode !in 200..299) return null
            connection.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > MAX_BYTES) return null
                }
                out.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun decode(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= TARGET_PX && bounds.outHeight / (sample * 2) >= TARGET_PX) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    private fun sha1(text: String): String =
        MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
}
