package app.lawnchair.smartspace

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.view.isVisible
import com.android.launcher3.R
import com.android.launcher3.util.Themes
import kotlin.math.roundToInt

class PageIndicator @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val rect = RectF()

    private var primaryColor = Themes.getAttrColor(context, R.attr.workspaceTextColor)
    private var currentPageIndex = -1
    private var positionOffset = 0f
    private var numPages = -1
    private var dotRadius = 0f
    private var diameter = 0f
    private var gapWidth = 0f

    // Origami: first pip of the condensed window last drawn (-1 = none yet), see GlancePagerMotion
    private var dotWindow = -1

    /**
     * Fold: show at most this many dots (0 = all), like Pixel's condensed indicator: a window
     * that follows the current page, with the end dots smaller while more pages lie beyond.
     */
    var maxVisibleDots = 0
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
            invalidate()
        }

    private val visibleDots get() = if (maxVisibleDots in 1 until numPages) maxVisibleDots else numPages

    fun setNumPages(numPages: Int) {
        if (this.numPages != numPages) {
            this.numPages = numPages
            currentPageIndex = if (numPages > 0) currentPageIndex.coerceIn(0 until numPages) else -1
            requestLayout()
            invalidate()
        }
        isVisible = numPages >= 2
    }

    fun setPageOffset(position: Int, positionOffset: Float) {
        // Fold: a pager laid out at zero width (the floating Glance mid-transition) reports NaN
        if (positionOffset.isNaN()) return setPageOffset(position, 0f)
        val clampedPosition = if (numPages > 0) position.coerceIn(0, numPages - 1) else position
        val clampedOffset = positionOffset.coerceIn(0f, 1f)

        if (this.currentPageIndex == clampedPosition && this.positionOffset == clampedOffset) return
        this.currentPageIndex = clampedPosition
        this.positionOffset = clampedOffset

        if (numPages > 0) {
            val isRtl = layoutDirection == LAYOUT_DIRECTION_RTL
            val rawActivePos = if (clampedOffset < 0.5f) clampedPosition else clampedPosition + 1
            val activePos = rawActivePos.coerceIn(0, numPages - 1)
            val displayPage = if (isRtl) numPages - activePos else activePos + 1
            contentDescription = context.getString(
                R.string.accessibility_smartspace_page,
                displayPage,
                numPages,
            )
        }
        invalidate()
    }

    private fun updateDotMetrics() {
        dotRadius = resources.getDimension(R.dimen.page_indicator_dot_size) / 2f
        diameter = 2f * dotRadius
        gapWidth = resources.getDimension(R.dimen.page_indicator_gap_width)
        // Fold: a long row (one pip per card) sits a little tighter so it stays compact
        if (visibleDots > TIGHT_FROM_DOTS) gapWidth *= TIGHT_GAP_SCALE
    }

    private companion object {
        const val TIGHT_FROM_DOTS = 6
        const val TIGHT_GAP_SCALE = 0.7f
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (numPages < 2) {
            setMeasuredDimension(0, 0)
            return
        }
        updateDotMetrics()

        val dots = visibleDots // Fold: condensed
        val contentWidth = (dots + 1) * diameter + (dots - 1) * gapWidth
        val contentHeight = diameter

        val width = resolveSize((contentWidth + paddingLeft + paddingRight).toInt(), widthMeasureSpec)
        val height = resolveSize((contentHeight + paddingTop + paddingBottom).toInt(), heightMeasureSpec)
        setMeasuredDimension(width, height)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (numPages < 2) return
        updateDotMetrics()

        val dots = visibleDots // Fold: condensed
        val contentWidth = (dots + 1) * diameter + (dots - 1) * gapWidth
        val contentHeight = diameter

        val startX = paddingLeft + (width - paddingLeft - paddingRight - contentWidth) / 2f
        val startY = paddingTop + (height - paddingTop - paddingBottom - contentHeight) / 2f

        val pos = currentPageIndex.coerceIn(0, numPages - 1)
        val offset = if (positionOffset.isNaN()) 0f else positionOffset.coerceIn(0f, 1f) // Fold

        val isRtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val activeIndex = if (isRtl) numPages - 1 - pos else pos
        val nextActiveIndex = if (isRtl) activeIndex - 1 else activeIndex + 1

        paint.color = primaryColor
        val baseAlpha = Color.alpha(primaryColor)

        // Fold: the window of dots shown. Origami (video 18350): it keeps its place and only slides
        // when the active pip nears its outer pip, so a swipe moves one pip, not all of them.
        val movingTo = if (offset > 0f) nextActiveIndex.coerceIn(0, numPages - 1) else activeIndex
        val windowStart = if (dots < numPages) {
            val previous = if (dotWindow < 0) (activeIndex - dots / 2).coerceIn(0, numPages - dots) else dotWindow
            app.lawnchair.smartspace.glance.wide.GlancePagerMotion.dotWindowStart(previous, activeIndex, movingTo, dots, numPages)
        } else {
            0
        }
        dotWindow = if (dots < numPages) windowStart else -1
        val windowEnd = windowStart + dots - 1

        var currentX = startX
        for (i in windowStart..windowEnd) {
            val activeFraction = when (i) {
                activeIndex -> 1f - offset
                nextActiveIndex -> offset
                else -> 0f
            }

            val alphaFraction = 0.5f + 0.5f * activeFraction
            val dotWidth = diameter * (1f + activeFraction)
            // Fold: the end dots of a condensed row shrink when more pages lie beyond them
            val edge = activeFraction == 0f &&
                ((i == windowStart && windowStart > 0) || (i == windowEnd && windowEnd < numPages - 1))
            val inset = if (edge) diameter * 0.2f else 0f

            rect.set(
                currentX + inset,
                startY + inset,
                currentX + dotWidth - inset,
                startY + diameter - inset,
            )
            paint.alpha = (baseAlpha * alphaFraction).roundToInt()

            canvas.drawRoundRect(rect, dotRadius, dotRadius, paint)

            currentX += dotWidth + gapWidth
        }
    }
}
