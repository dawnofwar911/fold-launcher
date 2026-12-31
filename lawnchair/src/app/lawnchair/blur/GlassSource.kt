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

/**
 * Origami: what launcher glass blurs on this screen right now. Pure, so it is unit tested
 * (GlassSourceTest).
 *
 * A live wallpaper can't be read as an image, so without the window compositor only a Shizuku
 * capture could blur it, and every glass surface (the wide Glance's frosted plate, the dock, the
 * search bar, folder icons) went back to its plain look whenever Shizuku stopped (Alex, build 372:
 * Shizuku's session keeps closing). Now, while the live wallpaper capture is on but Shizuku isn't
 * there, glass keeps blurring a still: the last frame the capture took on this screen
 * ([LIVE_STILL], [LiveWallpaperStill]), else the live wallpaper's own preview image
 * ([LIVE_THUMBNAIL]). When Shizuku comes back the launcher goes back to live frames by itself
 * (LiveWallpaperCapture's binder listeners, HomeBackdrop's capture listener).
 */
enum class GlassSource {
    /** The window compositor blurs behind the launcher. */
    COMPOSITOR,

    /** The launcher's own blurred copy of a static wallpaper (needs wallpaper access). */
    STATIC_COPY,

    /** Live frames of a live wallpaper, through Shizuku. */
    LIVE_CAPTURE,

    /** Shizuku isn't there: the last captured frame of the live wallpaper, blurred. */
    LIVE_STILL,

    /** Shizuku isn't there and no frame was kept yet: the live wallpaper's preview image, blurred. */
    LIVE_THUMBNAIL,

    /** Nothing to blur: surfaces keep their plain look (the Glance plate a stronger tint). */
    NONE,
    ;

    /** Whether glass surfaces can blur with this source. */
    val blurs: Boolean get() = this != NONE

    /** A still in place of live frames, because Shizuku isn't there (Glass and blur's hint). */
    val isStillForLive: Boolean get() = this == LIVE_STILL || this == LIVE_THUMBNAIL

    companion object {
        /**
         * [compositor]: the window compositor can blur. [live]: the wallpaper is live.
         * [staticAccess]: wallpaper access is granted (a static wallpaper can be read).
         * [captureOn]: the user turned the live wallpaper capture on. [captureReady]: Shizuku is
         * running and allows the capture. [hasStill]: a captured frame is kept for this
         * wallpaper and screen. [hasThumbnail]: the live wallpaper has a usable preview image.
         */
        fun decide(
            compositor: Boolean,
            live: Boolean,
            staticAccess: Boolean,
            captureOn: Boolean,
            captureReady: Boolean,
            hasStill: Boolean,
            hasThumbnail: Boolean,
        ): GlassSource = when {
            compositor -> COMPOSITOR
            !live -> if (staticAccess) STATIC_COPY else NONE
            // Only for someone who asked for glass on a live wallpaper (the capture switch)
            !captureOn -> NONE
            captureReady -> LIVE_CAPTURE
            hasStill -> LIVE_STILL
            hasThumbnail -> LIVE_THUMBNAIL
            else -> NONE
        }

        /** A preview image is usable when it is a picture, not an icon: at least this many px a side. */
        const val MIN_THUMBNAIL_SIDE = 160

        fun usableThumbnail(width: Int, height: Int): Boolean = width >= MIN_THUMBNAIL_SIDE && height >= MIN_THUMBNAIL_SIDE

        /**
         * The key a kept frame is stored under: the wallpaper ([identity]) and the window size it
         * was taken for, so the cover's frame is never shown inside and a new wallpaper never
         * gets the old one's frame. Null when the wallpaper can't be told apart.
         */
        fun stillKey(identity: String?, width: Int, height: Int): String? {
            if (identity.isNullOrBlank() || width <= 0 || height <= 0) return null
            val safe = identity.map { if (it.isLetterOrDigit() || it == '.' || it == '_' || it == '-') it else '_' }.joinToString("")
            return "${safe}_${width}x$height"
        }

        /** Kept frames are taken again no more often than this (while the launcher is in front). */
        const val STILL_SAVE_INTERVAL_MS = 60_000L

        fun stillDue(lastSavedAt: Long, now: Long): Boolean = lastSavedAt <= 0L || now - lastSavedAt >= STILL_SAVE_INTERVAL_MS
    }
}
