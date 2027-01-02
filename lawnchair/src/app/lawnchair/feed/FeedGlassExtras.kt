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
import app.lawnchair.blur.GLASS_TEXTURE_PAPER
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
     * the system night mode when it follows the system.
     */
    const val KEY_DARK = GlassKeys.KEY_DARK

    /**
     * Glass texture (GlassKeys v2): the grain Origami draws over its glass, "none" / "film" /
     * "paper". Always sent, so the feed can tell "texture off" from an older launcher.
     */
    const val KEY_TEXTURE = GlassKeys.KEY_TEXTURE

    /** Glass texture strength, Float 0..1 (Origami's "Texture intensity" / 100). */
    const val KEY_TEXTURE_INTENSITY = GlassKeys.KEY_TEXTURE_INTENSITY

    /**
     * Always true (origami-core v0.6.0): Origami's OPEN_GLANCE_SETTINGS handles section "glass"
     * and opens Look › Glass & blur, so the feed's "Set in Origami" row can link straight there.
     * Presence is the signal; [KEY_VERSION] stays 2.
     */
    const val KEY_SETTINGS_LINK = GlassKeys.KEY_SETTINGS_LINK

    const val VERSION = GlassKeys.VERSION
    const val STYLE_STANDARD = GlassKeys.STYLE_STANDARD
    const val STYLE_LIQUID = GlassKeys.STYLE_LIQUID
    const val TEXTURE_NONE = GlassKeys.TEXTURE_NONE
    const val TEXTURE_FILM = GlassKeys.TEXTURE_FILM
    const val TEXTURE_PAPER = GlassKeys.TEXTURE_PAPER

    /** What [build] sends, before it becomes a Bundle. */
    data class Values(
        val enabled: Boolean,
        val style: String,
        val radius: Int,
        val capture: Boolean,
        val dark: Boolean,
        val texture: String,
        val textureIntensity: Float,
    )

    /** The wire texture value for Origami's texture switch and style setting. */
    fun textureOf(textureEnabled: Boolean, textureStyle: String): String = when {
        !textureEnabled -> TEXTURE_NONE
        textureStyle == GLASS_TEXTURE_PAPER -> TEXTURE_PAPER
        else -> TEXTURE_FILM
    }

    /** Origami's "Texture intensity" (0..100) as the wire Float 0..1. */
    fun textureIntensityOf(intensityPercent: Int): Float = intensityPercent.coerceIn(0, 100) / 100f

    /** The glass keys for the screen the launcher is on now. */
    fun build(context: Context): Bundle {
        val prefs = PreferenceManager.getInstance(context)
        val dark = runCatching { Utilities.isDarkTheme(context) }.getOrDefault(false)
        val enabled = isLauncherGlassSupported && prefs.glassBlurEnabled.get()
        val style = if (prefs.glassBlurStyle.get() == GLASS_STYLE_LIQUID) STYLE_LIQUID else STYLE_STANDARD
        val radius = prefs.glassBlurRadius.get()
        // No backdrop opacity: the feed's own setting wins. An overlay reads a missing
        // KEY_OPACITY as "use your own".
        // No compositor blur (e.g. an inner screen without cross-window blur): the feed should use
        // its blurred-wallpaper fallback.
        val capture = !runCatching { hasCompositorBlur() }.getOrDefault(false)
        // The grain itself (GlassNoise / OrigamiPaperGrain) is unchanged: the feed draws its own
        // from the style name and strength.
        val texture = textureOf(prefs.glassTextureEnabled.get(), prefs.glassTextureStyle.get())
        val textureIntensity = textureIntensityOf(prefs.glassTextureIntensity.get())
        return toBundle(Values(enabled, style, radius, capture, dark, texture, textureIntensity))
    }

    /** [values] as the windowAttached2 extras. */
    fun toBundle(values: Values): Bundle = Bundle().apply {
        putInt(KEY_VERSION, VERSION)
        putBoolean(KEY_ENABLED, values.enabled)
        putString(KEY_STYLE, values.style)
        putInt(KEY_RADIUS, values.radius)
        // 0 = the feed's own default tint
        putInt(KEY_TINT, 0)
        putBoolean(KEY_WALLPAPER_CAPTURE, values.capture)
        putBoolean(KEY_DARK, values.dark)
        putString(KEY_TEXTURE, values.texture)
        putFloat(KEY_TEXTURE_INTENSITY, values.textureIntensity)
        putBoolean(KEY_SETTINGS_LINK, true)
    }

    /** One line for the log: what was sent. */
    fun describe(b: Bundle): String =
        "glass v${b.getInt(KEY_VERSION)} enabled=${b.getBoolean(KEY_ENABLED)} style=${b.getString(KEY_STYLE)} " +
            "radius=${b.getInt(KEY_RADIUS)} opacity=${if (b.containsKey(KEY_OPACITY)) b.getFloat(KEY_OPACITY) else "(feed's own)"} tint=${b.getInt(KEY_TINT)} " +
            "capture=${b.getBoolean(KEY_WALLPAPER_CAPTURE)} dark=${b.getBoolean(KEY_DARK)} " +
            "texture=${b.getString(KEY_TEXTURE) ?: "(feed's own)"} " +
            "texture_intensity=${if (b.containsKey(KEY_TEXTURE_INTENSITY)) b.getFloat(KEY_TEXTURE_INTENSITY) else "(feed's own)"} " +
            "settings_link=${b.getBoolean(KEY_SETTINGS_LINK)}"

    fun log(b: Bundle, reason: String) {
        Log.i("FoldFeed", "overlay attach ($reason): ${describe(b)}")
    }

}
