/*
 * Copyright (C) 2027 dawnofwar911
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

package app.lawnchair.wallpaper

import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.util.Log
import android.util.Size
import androidx.annotation.WorkerThread
import androidx.core.graphics.drawable.toBitmap
import androidx.core.graphics.drawable.toDrawable
import app.lawnchair.blur.FoldScreenWallpapers
import app.lawnchair.blur.LiveWallpaperCapture
import app.lawnchair.blur.LiveWallpaperStill
import app.lawnchair.util.scaleDownToDisplaySize
import java.io.File
import java.io.FileOutputStream

/**
 * Origami: the wallpaper Settings draws behind its previews (Dock, Home screen grid, Icons, the
 * Dock style picker, Backup).
 *
 * Why previews showed a pink/orange gradient instead of Alex's wallpaper (1 Jan 2027): Lawnchair's
 * preview took `WallpaperInfo.loadThumbnail()` whenever the wallpaper is live. On One UI the live
 * (video / motion) wallpaper service's thumbnail is the service's own generic picture, not the
 * wallpaper that is set, so every preview showed that picture. A static wallpaper needed wallpaper
 * access (`getDrawable` needs READ_WALLPAPER_INTERNAL or all-files access), else nothing.
 *
 * Now the preview uses what Origami's glass already reads, in this order ([candidates]):
 * - a static wallpaper: `getDrawable` / `getFastDrawable` with access, else `getWallpaperFile`
 *   where the platform lets a launcher open it;
 * - a live wallpaper: the frame home last showed, kept here from the Shizuku capture ([keepFrame],
 *   from HomeBackdrop while the capture runs), else a Shizuku capture now, else glass's kept,
 *   blurred still (#85);
 * - else a soft gradient of the wallpaper's own colours (WallpaperColors, readable by any app),
 *   else nothing, so the preview box keeps its neutral theme colour. Never the service thumbnail.
 *
 * Each load logs one line, `preview wallpaper: source=...` (Fold log tag FoldGlass).
 */
object PreviewWallpaper {

    private const val TAG = "FoldGlass"
    private const val DIR = "preview_wallpaper"

    /** The kept frame's width: enough for a preview, small on disk (one per wallpaper and screen). */
    const val FRAME_WIDTH = 720
    private const val MAX_FILES = 4

    /** Where a preview's wallpaper came from (the `source=` in the log). */
    enum class Source(val key: String) {
        /** A static wallpaper read with wallpaper access (getDrawable / getFastDrawable). */
        STATIC("static"),

        /** A static wallpaper's file (getWallpaperFile), where the platform allows it. */
        STATIC_FILE("static_file"),

        /** The live wallpaper's frame home last showed, kept from the Shizuku capture. */
        LIVE_FRAME("live_frame"),

        /** A Shizuku capture of the wallpaper window now. */
        LIVE_CAPTURE("live_capture"),

        /** Glass's kept, blurred still of the live wallpaper (#85). */
        GLASS_STILL("glass_still"),

        /** A gradient of the wallpaper's own colours. */
        COLOURS("colours"),

        /** Nothing readable: the preview box's own neutral theme colour. */
        THEME("theme"),
    }

    /**
     * The sources to try, best first; the loader takes the first that gives a picture. Pure, so it
     * is unit tested (PreviewWallpaperTest). [live]: a live wallpaper is set on this screen.
     * [access]: wallpaper access is granted. [captureConnected]: the Shizuku capture service is
     * connected. [hasFrame]: a frame is kept for this wallpaper and screen. [hasStill]: glass keeps
     * a blurred still for it. [hasColours]: the wallpaper's colours are known.
     */
    @JvmStatic
    fun candidates(
        live: Boolean,
        access: Boolean,
        captureConnected: Boolean,
        hasFrame: Boolean,
        hasStill: Boolean,
        hasColours: Boolean,
    ): List<Source> = buildList {
        if (live) {
            if (hasFrame) add(Source.LIVE_FRAME)
            if (captureConnected) add(Source.LIVE_CAPTURE)
            if (hasStill) add(Source.GLASS_STILL)
        } else {
            if (access) add(Source.STATIC)
            add(Source.STATIC_FILE)
            if (captureConnected) add(Source.LIVE_CAPTURE)
        }
        if (hasColours) add(Source.COLOURS)
        add(Source.THEME)
    }

    /**
     * Whether a captured frame shows something: a hidden wallpaper window captures as black (or
     * transparent). [pixels] is a sample of ARGB pixels. Pure.
     */
    @JvmStatic
    fun showsSomething(pixels: IntArray): Boolean {
        if (pixels.isEmpty()) return false
        val lit = pixels.count { p ->
            val a = p ushr 24
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            a > 16 && (r + g + b) > 24
        }
        return lit * 20 >= pixels.size // at least 5 % of the sample isn't black
    }

    /** The key a frame is kept under: this wallpaper ("component#id") on this screen. Pure. */
    @JvmStatic
    fun frameKey(identity: String?, screen: String): String? {
        if (identity.isNullOrBlank()) return null
        val safe = identity.map { if (it.isLetterOrDigit() || it == '.' || it == '_' || it == '-') it else '_' }.joinToString("")
        return "${safe}_$screen"
    }

    /** The picture for a preview and where it came from; [drawable] null = the theme colour. */
    class Result(val drawable: Drawable?, val source: Source)

    /** Loads the preview wallpaper for the screen [context] is on. Not the main thread. */
    @SuppressLint("MissingPermission")
    @WorkerThread
    fun load(context: Context, hasAccess: Boolean): Result {
        val wm = runCatching { WallpaperManager.getInstance(context) }.getOrNull()
            ?: return Result(null, Source.THEME).also { log(context, it, "no WallpaperManager") }
        val live = runCatching { wm.wallpaperInfo != null }.getOrDefault(false)
        val colours = runCatching { wm.getWallpaperColors(WallpaperManager.FLAG_SYSTEM) }.getOrNull()
        val list = candidates(
            live = live,
            access = hasAccess,
            captureConnected = LiveWallpaperCapture.isConnected,
            hasFrame = live && frameFile(context)?.exists() == true,
            hasStill = live && runCatching { LiveWallpaperStill.hasStill(context) }.getOrDefault(false),
            hasColours = colours != null,
        )
        val missed = ArrayList<String>()
        for (source in list) {
            var failed = false
            val drawable = try {
                when (source) {
                    Source.STATIC -> (wm.drawable ?: wm.fastDrawable)?.let { scaled(context, it) }
                    Source.STATIC_FILE -> staticFile(context, wm)
                    Source.LIVE_FRAME -> frameFile(context)?.takeIf { it.exists() }
                        ?.let { BitmapFactory.decodeFile(it.path) }?.toDrawable(context.resources)
                    Source.LIVE_CAPTURE -> captureNow()?.toDrawable(context.resources)
                    Source.GLASS_STILL -> glassStill(context)?.toDrawable(context.resources)
                    Source.COLOURS -> colours?.let { gradient(it) }
                    Source.THEME -> null
                }
            } catch (t: Throwable) {
                // SecurityException for a wallpaper read without access, among others
                missed += "${source.key}: ${t.javaClass.simpleName}"
                failed = true
                null
            }
            if (drawable != null || source == Source.THEME) {
                return Result(drawable, source).also { log(context, it, "live=$live, access=$hasAccess" + if (missed.isEmpty()) "" else ", missed ${missed.joinToString()}") }
            }
            if (!failed) missed += "${source.key}: none"
        }
        return Result(null, Source.THEME)
    }

    private fun log(context: Context, result: Result, detail: String) {
        Log.i(TAG, "preview wallpaper: source=${result.source.key} (screen=${FoldScreenWallpapers.screenOf(context)}, $detail)")
    }

    private fun scaled(context: Context, drawable: Drawable): Drawable? {
        val w = drawable.intrinsicWidth
        val h = drawable.intrinsicHeight
        if (w <= 0 || h <= 0) return null
        val size = Size(w, h).scaleDownToDisplaySize(context)
        return drawable.toBitmap(size.width, size.height).toDrawable(context.resources)
    }

    private fun staticFile(context: Context, wm: WallpaperManager): Drawable? {
        val pfd = wm.getWallpaperFile(WallpaperManager.FLAG_SYSTEM) ?: return null
        return pfd.use { fd ->
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFileDescriptor(fd.fileDescriptor, null, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@use null
            val display = context.resources.displayMetrics
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= display.widthPixels && bounds.outHeight / (sample * 2) >= display.heightPixels) sample *= 2
            runCatching { android.system.Os.lseek(fd.fileDescriptor, 0, android.system.OsConstants.SEEK_SET) }
            BitmapFactory.decodeFileDescriptor(fd.fileDescriptor, null, BitmapFactory.Options().apply { inSampleSize = sample })
                ?.toDrawable(context.resources)
        }
    }

    private fun captureNow(): Bitmap? {
        val shot = LiveWallpaperCapture.capture(FRAME_WIDTH) ?: return null
        if (!showsSomething(sample(shot))) {
            shot.recycle()
            return null
        }
        return shot
    }

    private fun glassStill(context: Context): Bitmap? {
        val dm = context.resources.displayMetrics
        return LiveWallpaperStill.load(context, dm.widthPixels, dm.heightPixels)
    }

    /** The wallpaper's colours as a soft top-to-bottom gradient: its look without its picture. */
    private fun gradient(colours: android.app.WallpaperColors): Drawable {
        val primary = colours.primaryColor.toArgb()
        val secondary = colours.secondaryColor?.toArgb() ?: primary
        val tertiary = colours.tertiaryColor?.toArgb() ?: secondary
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(soften(secondary), soften(primary), soften(tertiary)),
        )
    }

    /** Pulls a colour a little towards grey, so the gradient reads as a blurred wallpaper. */
    private fun soften(color: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(color or (0xFF shl 24), hsv)
        hsv[1] = hsv[1] * 0.75f
        return Color.HSVToColor(hsv)
    }

    private fun sample(bitmap: Bitmap): IntArray {
        val step = maxOf(1, minOf(bitmap.width, bitmap.height) / 24)
        val out = ArrayList<Int>()
        var y = step / 2
        while (y < bitmap.height) {
            var x = step / 2
            while (x < bitmap.width) {
                out += bitmap.getPixel(x, y)
                x += step
            }
            y += step
        }
        return out.toIntArray()
    }

    private fun dir(context: Context) = File(context.applicationContext.noBackupFilesDir, DIR)

    private fun frameFile(context: Context): File? {
        val key = frameKey(LiveWallpaperStill.identity(context), FoldScreenWallpapers.screenOf(context).name) ?: return null
        return File(dir(context), "$key.jpg")
    }

    /**
     * Keeps the live wallpaper as the screen [context] is on shows it now, for Settings' previews
     * (HomeBackdrop calls this while the Shizuku capture runs, with glass's own kept still). One
     * reduced frame per wallpaper and screen, in no-backup files; [clear] deletes them.
     */
    @WorkerThread
    fun keepFrame(context: Context) {
        if (!LiveWallpaperCapture.isConnected) return
        val file = frameFile(context) ?: return
        val shot = captureNow() ?: return
        try {
            val d = dir(context).apply { mkdirs() }
            val tmp = File(d, file.name + ".tmp")
            FileOutputStream(tmp).use { shot.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            if (!tmp.renameTo(file)) tmp.delete()
            d.listFiles()?.filter { it.name.endsWith(".jpg") }?.sortedByDescending { it.lastModified() }?.drop(MAX_FILES)?.forEach { it.delete() }
        } catch (t: Throwable) {
            Log.w(TAG, "preview wallpaper: couldn't keep the live wallpaper frame", t)
        } finally {
            shot.recycle()
        }
    }

    /** Deletes the kept frames (the live wallpaper capture was turned off). */
    fun clear(context: Context) {
        runCatching { dir(context).listFiles()?.forEach { it.delete() } }
    }
}
