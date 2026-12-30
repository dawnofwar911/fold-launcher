package app.lawnchair.theme.blur

import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.Log
import app.lawnchair.blur.GlassOpacity
import java.util.WeakHashMap

/**
 * Origami: Glass & blur settings applied live, without recreating the launcher.
 *
 * The maximum opacity is read when glass surfaces draw ([GlassDrawable], through [maxOpacity])
 * and re-applied to the layers inside them ([capLayer]: drawer tabs, cards, buttons...), which
 * remember their own colour so the cap can be worked out again. So the setting can differ
 * between the cover and the inner screen (separate settings) without a fold having to recreate
 * the launcher, and a change in Settings shows straight away.
 *
 * The blur radius, style and grain are still read when the surfaces are made (their setting
 * recreates the launcher, and a fold between screens where they differ rebuilds it hidden).
 */
object GlassLive {

    private const val TAG = "FoldGlass"

    /** The live maximum opacity (0..1), or NaN until the setting first changes. */
    @Volatile private var maxOpacity = Float.NaN

    private class Layer(val color: Int?, val alpha: Int)

    /** Layers capped at the maximum opacity, with their own color (or alpha). Weak keys. */
    private val layers = WeakHashMap<Drawable, Layer>()

    private val main by lazy { Handler(Looper.getMainLooper()) }

    /** The maximum opacity to draw with: the live one once the setting changed, else [fallback]. */
    @JvmStatic
    fun maxOpacity(fallback: Float): Float {
        val live = maxOpacity
        return if (live.isNaN()) fallback else live
    }

    /**
     * The setting (or the screen whose setting is in use) changed to [percent]: every glass
     * surface and layer showing is redrawn with it. Any thread.
     */
    @JvmStatic
    fun onMaxOpacityChanged(percent: Int) {
        val value = GlassOpacity.fromPercent(percent)
        if (value == maxOpacity) return
        val first = maxOpacity.isNaN()
        maxOpacity = value
        main.post {
            runCatching {
                recapLayers(value)
                GlassDrawable.invalidateGlassHosts()
            }.onFailure { Log.e(TAG, "applying max opacity failed", it) }
        }
        if (!first) Log.d(TAG, "glass max opacity now $percent% (applied live)")
    }

    /** Caps [drawable] at [max] (0..1) and keeps it for [onMaxOpacityChanged]. */
    @JvmStatic
    fun capLayer(drawable: Drawable, max: Float) {
        val layer = synchronized(layers) {
            layers[drawable] ?: run {
                val original = if (drawable is GradientDrawable) {
                    val color = drawable.color?.defaultColor ?: return
                    Layer(color, 255)
                } else {
                    Layer(null, drawable.alpha)
                }
                layers[drawable] = original
                original
            }
        }
        apply(drawable, layer, max)
    }

    private fun apply(drawable: Drawable, layer: Layer, max: Float) {
        val color = layer.color
        if (color != null && drawable is GradientDrawable) {
            drawable.setColor(GlassOpacity.capColor(color, max))
        } else {
            drawable.alpha = GlassOpacity.capAlpha(layer.alpha, max)
        }
    }

    private fun recapLayers(max: Float) {
        val snapshot = synchronized(layers) { layers.entries.map { it.key to it.value } }
        for ((drawable, layer) in snapshot) {
            if (drawable == null) continue
            runCatching {
                apply(drawable, layer, max)
                drawable.invalidateSelf()
            }
        }
    }
}
