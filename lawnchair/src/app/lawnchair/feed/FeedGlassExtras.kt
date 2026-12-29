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

package app.lawnchair.feed

import android.content.Context
import android.os.Bundle
import android.util.Log
import app.lawnchair.blur.GLASS_STYLE_LIQUID
import app.lawnchair.blur.hasCompositorBlur
import app.lawnchair.blur.isLauncherGlassSupported
import app.lawnchair.preferences.PreferenceManager
import com.android.launcher3.Utilities
import dev.dawnofwar911.core.protocol.GlassKeys

/**
 * Origami: Glass & blur settings passed to an overlay feed (Enhanced Feed) in the
 * ILauncherOverlay.windowAttached2 bundle, so it can match the launcher's glass (Enhanced Feed
 * docs/LAUNCHER_INTEGRATION.md). Extra keys are ignored by overlays that don't know them.
 *
 * Every value is read through Origami's preference layer, so it is the current screen's value
 * when cover and inner screen have separate settings.
 */
object FeedGlassExtras {
    // Wire keys and values from origami-core (core-protocol GlassKeys).
    const val KEY_VERSION = GlassKeys.KEY_VERSION
    const val KEY_ENABLED = GlassKeys.KEY_ENABLED
    const val KEY_STYLE = GlassKeys.KEY_STYLE
    const val KEY_RADIUS = GlassKeys.KEY_RADIUS
    const val KEY_OPACITY = GlassKeys.KEY_OPACITY
    const val KEY_TINT = GlassKeys.KEY_TINT
    const val KEY_WALLPAPER_CAPTURE = GlassKeys.KEY_WALLPAPER_CAPTURE

    /**
     * Origami's effective dark theme for the feed: the launcher theme setting (light / dark), or
     * the system night mode when it follows the system, as Origami's own feed decides it.
     */
    const val KEY_DARK = GlassKeys.KEY_DARK

    const val VERSION = GlassKeys.VERSION
    const val STYLE_STANDARD = GlassKeys.STYLE_STANDARD
    const val STYLE_LIQUID = GlassKeys.STYLE_LIQUID

    /** The glass keys for the screen the launcher is on now. */
    fun build(context: Context): Bundle {
        val prefs = PreferenceManager.getInstance(context)
        val dark = runCatching { Utilities.isDarkTheme(context) }.getOrDefault(false)
        val enabled = isLauncherGlassSupported && prefs.glassBlurEnabled.get()
        val style = if (prefs.glassBlurStyle.get() == GLASS_STYLE_LIQUID) STYLE_LIQUID else STYLE_STANDARD
        val radius = prefs.glassBlurRadius.get()
        // The backdrop opacity Origami's own feed uses over the blurred wallpaper, for the theme in use.
        val opacity = runCatching { FeedStore.get(context).backgroundOpacityFor(dark) }
            .getOrDefault(DEFAULT_OPACITY)
            .coerceIn(0f, 1f)
        // No compositor blur (e.g. an inner screen without cross-window blur): the feed should use
        // its blurred-wallpaper fallback.
        val capture = !runCatching { hasCompositorBlur() }.getOrDefault(false)
        return Bundle().apply {
            putInt(KEY_VERSION, VERSION)
            putBoolean(KEY_ENABLED, enabled)
            putString(KEY_STYLE, style)
            putInt(KEY_RADIUS, radius)
            putFloat(KEY_OPACITY, opacity)
            // 0 = the feed's own default tint
            putInt(KEY_TINT, 0)
            putBoolean(KEY_WALLPAPER_CAPTURE, capture)
            putBoolean(KEY_DARK, dark)
        }
    }

    /** One line for the log: what was sent. */
    fun describe(b: Bundle): String =
        "glass v${b.getInt(KEY_VERSION)} enabled=${b.getBoolean(KEY_ENABLED)} style=${b.getString(KEY_STYLE)} " +
            "radius=${b.getInt(KEY_RADIUS)} opacity=${b.getFloat(KEY_OPACITY)} tint=${b.getInt(KEY_TINT)} " +
            "capture=${b.getBoolean(KEY_WALLPAPER_CAPTURE)} dark=${b.getBoolean(KEY_DARK)}"

    fun log(b: Bundle, reason: String) {
        Log.i(FoldFeedOverlay.FEED_TAG, "overlay attach ($reason): ${describe(b)}")
    }

    private const val DEFAULT_OPACITY = 0.8f
}
