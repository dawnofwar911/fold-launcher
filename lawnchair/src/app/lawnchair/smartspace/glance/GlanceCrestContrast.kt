package app.lawnchair.smartspace.glance

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import androidx.core.graphics.ColorUtils
import java.util.WeakHashMap
import kotlin.math.max
import kotlin.math.min

/**
 * Fold Launcher: keeps full-colour crests and logos readable in the 2-row Glance.
 *
 * A navy crest (Tottenham's) almost disappears over a dark wallpaper. Each crest is sampled once
 * (24 x 24): if fewer than [MIN_READABLE_SHARE] of its opaque pixels reach a [MIN_RATIO]
 * contrast ratio against the backdrop the Glance text is chosen for (light text = dark backdrop),
 * it gets a soft disc behind it - near-white over dark wallpapers, near-black over light ones -
 * the same treatment the feed gives team crests (crest on a white circle). Crests that already
 * stand out (Brighton's blue and white) are left as they are.
 */
internal object GlanceCrestContrast {

    private const val SAMPLE = 24
    private const val MIN_RATIO = 3f
    private const val MIN_READABLE_SHARE = 0.4f
    private const val DARK_BACKDROP_LUMINANCE = 0.03
    private const val LIGHT_BACKDROP_LUMINANCE = 0.8
    private const val LIGHT_DISC = 0xEBFFFFFF.toInt()
    private const val DARK_DISC = 0xD91C1C1E.toInt()

    /** Inset of the crest inside its disc, as a share of the visual's size. */
    const val PAD_FRACTION = 0.13f

    // Per drawable: share of opaque pixels readable on a dark / a light backdrop.
    private val cache = WeakHashMap<Drawable, FloatArray>()

    /** Whether [drawable] needs a disc behind it over a dark ([darkBackdrop]) or light backdrop. */
    fun needsBacking(drawable: Drawable?, darkBackdrop: Boolean): Boolean {
        val shares = drawable?.let { sample(it) } ?: return false
        return shares[if (darkBackdrop) 0 else 1] < MIN_READABLE_SHARE
    }

    /** The disc drawn behind a crest that needs it. */
    fun backing(darkBackdrop: Boolean): Drawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(if (darkBackdrop) LIGHT_DISC else DARK_DISC)
    }

    private fun sample(d: Drawable): FloatArray? {
        cache[d]?.let { return it }
        val result = runCatching {
            val bmp = Bitmap.createBitmap(SAMPLE, SAMPLE, Bitmap.Config.ARGB_8888)
            val old = d.copyBounds()
            d.setBounds(0, 0, SAMPLE, SAMPLE)
            d.draw(Canvas(bmp))
            d.bounds = old
            val px = IntArray(SAMPLE * SAMPLE)
            bmp.getPixels(px, 0, SAMPLE, 0, 0, SAMPLE, SAMPLE)
            bmp.recycle()
            var opaque = 0
            var onDark = 0
            var onLight = 0
            for (c in px) {
                if (Color.alpha(c) < 128) continue
                opaque++
                val l = ColorUtils.calculateLuminance(c or (0xFF shl 24))
                if (ratio(l, DARK_BACKDROP_LUMINANCE) >= MIN_RATIO) onDark++
                if (ratio(l, LIGHT_BACKDROP_LUMINANCE) >= MIN_RATIO) onLight++
            }
            if (opaque == 0) null else floatArrayOf(onDark / opaque.toFloat(), onLight / opaque.toFloat())
        }.getOrNull() ?: return null
        cache[d] = result
        return result
    }

    private fun ratio(a: Double, b: Double): Float =
        ((max(a, b) + 0.05) / (min(a, b) + 0.05)).toFloat()
}
