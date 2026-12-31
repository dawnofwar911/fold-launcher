/*
 * Copyright (C) 2026 dawnofwar911
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.blur

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.util.Log
import androidx.annotation.WorkerThread
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs

/**
 * Origami: a still of the live wallpaper for glass to blur while Shizuku isn't there
 * ([GlassSource.LIVE_STILL] / [GlassSource.LIVE_THUMBNAIL]).
 *
 * - While the Shizuku capture runs, the backdrop keeps its latest blurred frame here, per wallpaper
 *   and window size (at most once a minute, and when home goes to the background), in the app's
 *   no-backup files. Only the already blurred, reduced copy is kept, never a sharp frame.
 * - Without a kept frame, the live wallpaper's own preview image is used, when it is a picture.
 * - Turning the capture off deletes the kept frames ([clear]).
 */
object LiveWallpaperStill {

    private const val TAG = "FoldGlass"
    private const val DIR = "glass_stills"
    private const val MAX_FILES = 4
    private const val IDENTITY_CACHE_MS = 2_000L

    @Volatile private var index: MutableSet<String>? = null

    @Volatile private var identity: String? = null
    @Volatile private var identityAt = Long.MIN_VALUE / 2
    private val thumbnailUsable = HashMap<String, Boolean>()

    /** The live wallpaper set now ("component#id"), or null for a static one. Cached for a moment. */
    fun identity(context: Context, refresh: Boolean = false): String? {
        val now = SystemClock.uptimeMillis()
        if (!refresh && now - identityAt < IDENTITY_CACHE_MS) return identity
        identity = try {
            val wm = WallpaperManager.getInstance(context)
            val info = wm.wallpaperInfo
            if (info == null) {
                null
            } else {
                val id = runCatching { wm.getWallpaperId(WallpaperManager.FLAG_SYSTEM) }.getOrDefault(-1)
                info.component.flattenToShortString() + "#" + id
            }
        } catch (t: Throwable) {
            null
        }
        identityAt = now
        return identity
    }

    private fun dir(context: Context): File = File(context.applicationContext.noBackupFilesDir, DIR)

    private fun keys(context: Context): MutableSet<String> {
        index?.let { return it }
        synchronized(this) {
            index?.let { return it }
            val found = runCatching {
                dir(context).listFiles()?.filter { it.name.endsWith(".jpg") }?.map { it.name.removeSuffix(".jpg") }
            }.getOrNull().orEmpty()
            return java.util.Collections.synchronizedSet(found.toMutableSet()).also { index = it }
        }
    }

    /** Whether a frame is kept for the live wallpaper set now, on any screen of its shape. */
    fun hasStill(context: Context): Boolean {
        val id = identity(context) ?: return false
        val prefix = GlassSource.stillKey(id, 1, 1)?.substringBeforeLast('_') ?: return false
        return keys(context).toList().any { it.startsWith(prefix + "_") }
    }

    /** Whether the live wallpaper's own preview is a picture glass can blur. */
    fun hasThumbnail(context: Context): Boolean {
        val id = identity(context) ?: return false
        synchronized(thumbnailUsable) { thumbnailUsable[id]?.let { return it } }
        val usable = thumbnail(context)?.let { GlassSource.usableThumbnail(it.intrinsicWidth, it.intrinsicHeight) } == true
        synchronized(thumbnailUsable) { thumbnailUsable[id] = usable }
        return usable
    }

    /** The live wallpaper's preview image, or null. */
    fun thumbnail(context: Context): Drawable? = try {
        WallpaperManager.getInstance(context).wallpaperInfo?.loadThumbnail(context.packageManager)
    } catch (t: Throwable) {
        null
    }

    /**
     * The kept, already blurred frame for this wallpaper at [width] x [height], or the kept frame of
     * the same shape (within 10%), or null. Not the main thread.
     */
    @WorkerThread
    fun load(context: Context, width: Int, height: Int): Bitmap? {
        val id = identity(context, refresh = true) ?: return null
        val exact = GlassSource.stillKey(id, width, height) ?: return null
        val prefix = exact.substringBeforeLast('_') + "_"
        val all = keys(context).toList()
        val key = all.firstOrNull { it == exact } ?: all.filter { it.startsWith(prefix) }.firstOrNull { k ->
            val size = k.removePrefix(prefix).split('x').mapNotNull { it.toIntOrNull() }
            size.size == 2 && size[0] > 0 && size[1] > 0 &&
                abs(size[0].toFloat() / size[1] - width.toFloat() / height) <= 0.1f * (width.toFloat() / height)
        } ?: return null
        return try {
            BitmapFactory.decodeFile(File(dir(context), "$key.jpg").path)
        } catch (t: Throwable) {
            Log.w(TAG, "glass: couldn't read the kept live wallpaper frame", t)
            null
        }
    }

    /** Keeps [blurred] (a blurred, reduced frame) for this wallpaper at [width] x [height]. Not the main thread. */
    @WorkerThread
    fun save(context: Context, blurred: Bitmap, width: Int, height: Int) {
        val key = GlassSource.stillKey(identity(context, refresh = true), width, height) ?: return
        try {
            val d = dir(context).apply { mkdirs() }
            val tmp = File(d, "$key.tmp")
            FileOutputStream(tmp).use { blurred.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            if (!tmp.renameTo(File(d, "$key.jpg"))) tmp.delete()
            keys(context).add(key)
            // Only the newest few
            d.listFiles()?.filter { it.name.endsWith(".jpg") }?.sortedByDescending { it.lastModified() }?.drop(MAX_FILES)?.forEach {
                keys(context).remove(it.name.removeSuffix(".jpg"))
                it.delete()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "glass: couldn't keep the live wallpaper frame", t)
        }
    }

    /** Deletes every kept frame (the capture was turned off). */
    fun clear(context: Context) {
        runCatching { dir(context).listFiles()?.forEach { it.delete() } }
        index?.clear()
    }
}
