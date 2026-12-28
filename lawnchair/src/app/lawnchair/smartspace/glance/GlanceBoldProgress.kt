package app.lawnchair.smartspace.glance

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import com.android.app.animation.Interpolators
import com.android.launcher3.R
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * Fold Launcher: the thin progress track under the 2-row Glance's headline (a timer, a Saving
 * Session, an F1 countdown, a meeting in progress), drawn Material 3 Expressive style: a gently
 * wavy indicator, a gap, the flat rest of the track, and a stop dot at the end. Changes in
 * progress glide rather than jump.
 */
class GlanceBoldProgress @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val stroke = resources.getDimension(R.dimen.glance_bold_progress_stroke)
    private val amplitude = resources.getDimension(R.dimen.glance_bold_progress_wave)
    private val wavelength = resources.getDimension(R.dimen.glance_bold_progress_wavelength)
    private val gap = resources.getDimension(R.dimen.glance_bold_progress_gap)
    private val maxWidth = resources.getDimension(R.dimen.glance_bold_progress_max_width)

    private val indicatorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = stroke
    }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = stroke
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val wave = Path()

    private var shown = 0f
    private var animator: ValueAnimator? = null

    /** 0..1. Animates from the current value unless [animate] is false (a new card). */
    fun setProgress(value: Float, animate: Boolean) {
        val target = value.coerceIn(0f, 1f)
        animator?.cancel()
        if (!animate || !ValueAnimator.areAnimatorsEnabled() || !isShown) {
            shown = target
            invalidate()
            return
        }
        if (shown == target) return
        animator = ValueAnimator.ofFloat(shown, target).apply {
            duration = GLIDE_MS
            interpolator = Interpolators.EMPHASIZED_DECELERATE
            addUpdateListener {
                shown = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun setColors(indicator: Int, track: Int) {
        indicatorPaint.color = indicator
        dotPaint.color = indicator
        trackPaint.color = track
        invalidate()
    }

    /** Defaults from one colour: the indicator in it, the track faint. */
    fun setColor(color: Int) = setColors(color, ColorUtils.setAlphaComponent(color, (Color.alpha(color) * 0.28f).toInt()))

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val width = min(width - paddingLeft - paddingRight.toFloat(), maxWidth)
        if (width <= stroke * 2) return
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val half = stroke / 2f
        val start = half
        val end = width - half
        val cy = height / 2f
        val split = start + (end - start) * shown

        canvas.save()
        if (rtl) {
            canvas.translate(this.width - paddingRight.toFloat(), 0f)
            canvas.scale(-1f, 1f)
        } else {
            canvas.translate(paddingLeft.toFloat(), 0f)
        }

        // The rest of the track, after a gap, with a stop dot at its end.
        val trackStart = if (shown > 0f) split + gap + stroke else start
        if (trackStart < end) canvas.drawLine(trackStart, cy, end, cy, trackPaint)
        canvas.drawCircle(end, cy, half * STOP_DOT, dotPaint)

        // The indicator: wavy while it has room, a dot at 0.
        if (shown > 0f) {
            val length = split - start
            if (length > wavelength / 2f) {
                wave.reset()
                wave.moveTo(start, cy)
                var x = start
                val step = 2f
                while (x < split) {
                    x = min(x + step, split)
                    val phase = ((x - start) / wavelength) * 2f * PI.toFloat()
                    wave.lineTo(x, cy + amplitude * sin(phase))
                }
                canvas.drawPath(wave, indicatorPaint)
            } else {
                canvas.drawLine(start, cy, split, cy, indicatorPaint)
            }
        }
        canvas.restore()
    }

    private companion object {
        const val GLIDE_MS = 450L
        const val STOP_DOT = 0.8f
    }
}
