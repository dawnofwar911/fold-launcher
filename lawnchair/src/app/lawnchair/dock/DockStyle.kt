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

package app.lawnchair.dock

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.provider.Settings

/**
 * The dock's look (§8): Origami's v2 palette, dark or light by Look › Theme (not the app
 * underneath), glass or solid by Look › Glass & blur.
 *
 * Glass here is Origami's tint (dark (30, 23, 17) at 72 %, light (250, 246, 240) at 78 %) with a
 * 1.5 dp rim at 24 % white. The compositor blur under it is not drawn in v1: an accessibility
 * overlay has no public background-blur API (Window#setBackgroundBlurRadius is for activity and
 * dialog windows, and FLAG_BLUR_BEHIND blurs the whole screen).
 */
class DockStyle(val dark: Boolean, val glass: Boolean, val reducedMotion: Boolean, private val density: Float) {
    val surface: Int = when {
        glass && dark -> Color.argb(184, 30, 23, 17)
        glass -> Color.argb(199, 250, 246, 240)
        dark -> Color.rgb(38, 29, 24)
        else -> Color.rgb(246, 240, 232)
    }
    val rim: Int = when {
        glass -> Color.argb(61, 255, 255, 255)
        dark -> Color.rgb(74, 62, 54)
        else -> Color.rgb(214, 204, 192)
    }
    val surfaceVariant: Int = if (dark) Color.rgb(64, 55, 49) else Color.rgb(228, 220, 210)
    val onSurface: Int = if (dark) Color.rgb(236, 228, 214) else Color.rgb(40, 32, 26)
    val onSurfaceVariant: Int = if (dark) Color.rgb(196, 186, 172) else Color.rgb(96, 86, 76)
    val divider: Int = if (dark) Color.argb(72, 236, 228, 214) else Color.argb(72, 40, 32, 26)
    val menuSurface: Int = if (dark) Color.rgb(44, 35, 29) else Color.rgb(250, 245, 238)

    /** Drag targets (board 04, §8): lit target accent and its container fill, unlit target surface. */
    val accent: Int = if (dark) Color.rgb(183, 198, 250) else Color.rgb(52, 68, 118)
    val accentContainer: Int = if (dark) Color.rgb(52, 68, 118) else Color.rgb(218, 225, 255)
    val onAccentContainer: Int = if (dark) Color.rgb(226, 231, 255) else Color.rgb(20, 30, 66)
    val targetSurface: Int = if (dark) Color.argb(235, 30, 23, 17) else Color.argb(240, 250, 246, 240)

    /**
     * Stage 1's one accent (Alex: quiet, single peach accent): the drop preview's soft highlight
     * and rim, and the running dots under dock icons.
     */
    val peach: Int = if (dark) Color.rgb(255, 196, 166) else Color.rgb(176, 92, 56)

    /** The drop preview's fill: the accent at 18 % over the glass tint. */
    val previewFill: Int = Color.argb(46, Color.red(peach), Color.green(peach), Color.blue(peach))

    /** A lit full-screen or pop-up target: the target surface with 18 % of the accent mixed in. */
    val litSurface: Int = Color.argb(
        Color.alpha(targetSurface),
        (Color.red(targetSurface) * 0.82f + Color.red(peach) * 0.18f).toInt(),
        (Color.green(targetSurface) * 0.82f + Color.green(peach) * 0.18f).toInt(),
        (Color.blue(targetSurface) * 0.82f + Color.blue(peach) * 0.18f).toInt(),
    )

    /** The search field in the dock's drawer. */
    val field: Int = if (dark) Color.rgb(56, 46, 40) else Color.rgb(234, 226, 216)

    /** The handle hint: 28 % of the theme's on-surface colour. */
    val hint: Int = Color.argb(71, Color.red(onSurface), Color.green(onSurface), Color.blue(onSurface))

    fun px(dp: Float): Float = dp * density
    fun pxi(dp: Float): Int = (dp * density + 0.5f).toInt()

    fun panel(radiusDp: Float = DockGeometry.DOCK_RADIUS_DP.toFloat(), fill: Int = surface): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = px(radiusDp)
        setColor(fill)
        setStroke(pxi(1.5f), rim)
    }

    fun drawerButton(): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = px(DockGeometry.ICON_DP * 0.3f)
        setColor(surfaceVariant)
    }

    fun placeholder(): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = px(DockGeometry.ICON_DP * 0.3f)
        setColor(Color.TRANSPARENT)
        setStroke(pxi(1.5f), divider, px(4f), px(4f))
    }

    companion object {
        fun from(context: Context): DockStyle {
            val sp = OrigamiDock.prefs(context)
            val theme = sp.getString("pref_launcherTheme", "system")
            val systemDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            val dark = when (theme) {
                "dark" -> true
                "light" -> false
                else -> systemDark
            }
            val glass = sp.getBoolean("pref_glassBlurEnabled", false) && sp.getBoolean("pref_glassSurfaceDock", true)
            return DockStyle(dark, glass, isReducedMotion(context), context.resources.displayMetrics.density)
        }

        /** Remove animations, or an animator duration scale of 0 (§7). */
        fun isReducedMotion(context: Context): Boolean {
            if (!ValueAnimator.areAnimatorsEnabled()) return true
            val scale = runCatching {
                Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            }.getOrDefault(1f)
            val removeAnimations = runCatching {
                Settings.Global.getFloat(context.contentResolver, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f) == 0f &&
                    Settings.Global.getFloat(context.contentResolver, Settings.Global.WINDOW_ANIMATION_SCALE, 1f) == 0f
            }.getOrDefault(false)
            return scale == 0f || removeAnimations
        }
    }
}
