package app.lawnchair.smartspace.glance

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import com.android.launcher3.R
import kotlin.math.max

/**
 * Fold Launcher: the subtitle line of an At a Glance card, followed by a posted card's buttons.
 *
 * Child 0 is the subtitle, child 1 the buttons. The buttons sit after the subtitle on the same
 * line when both fit, vertically centred on it; otherwise they drop to a compact row below. With
 * no buttons (child 1 gone) this measures exactly like the subtitle alone.
 */
class GlanceSubtitleRow @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : ViewGroup(context, attrs) {

    private val gap = resources.getDimensionPixelSize(R.dimen.glance_button_gap)
    private val rowGap = resources.getDimensionPixelSize(R.dimen.glance_button_row_gap)
    private var stacked = false

    /** Fold: always put the buttons on their own line below the subtitle (2-row Glance). */
    var forceStacked = false
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val available = if (widthMode == MeasureSpec.UNSPECIFIED) {
            Int.MAX_VALUE / 2
        } else {
            MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        }.coerceAtLeast(0)
        val childHeightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        val childWidthSpec = MeasureSpec.makeMeasureSpec(available, MeasureSpec.AT_MOST)

        val subtitle = getChildAt(0)
        val buttons = getChildAt(1)
        var subtitleW = 0
        var subtitleH = 0
        if (subtitle != null && subtitle.visibility != GONE) {
            subtitle.measure(childWidthSpec, childHeightSpec)
            subtitleW = subtitle.measuredWidth
            subtitleH = subtitle.measuredHeight
        }
        var buttonsW = 0
        var buttonsH = 0
        if (buttons != null && buttons.visibility != GONE) {
            buttons.measure(childWidthSpec, childHeightSpec)
            buttonsW = buttons.measuredWidth
            buttonsH = buttons.measuredHeight
        }

        val contentW: Int
        val contentH: Int
        if (buttonsW == 0 && buttonsH == 0) {
            stacked = false
            contentW = subtitleW
            contentH = subtitleH
        } else {
            val inlineGap = if (subtitleW > 0) gap else 0
            stacked = (forceStacked && subtitleW > 0) || subtitleW + inlineGap + buttonsW > available
            if (stacked) {
                contentW = max(subtitleW, buttonsW)
                contentH = subtitleH + rowGap + buttonsH
            } else {
                contentW = subtitleW + inlineGap + buttonsW
                contentH = max(subtitleH, buttonsH)
            }
        }
        setMeasuredDimension(
            resolveSize(contentW + paddingLeft + paddingRight, widthMeasureSpec),
            resolveSize(contentH + paddingTop + paddingBottom, heightMeasureSpec),
        )
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val width = r - l
        val subtitle = getChildAt(0)?.takeIf { it.visibility != GONE }
        val buttons = getChildAt(1)?.takeIf { it.visibility != GONE }
        val subtitleW = subtitle?.measuredWidth ?: 0
        val subtitleH = subtitle?.measuredHeight ?: 0
        val buttonsH = buttons?.measuredHeight ?: 0

        fun place(child: View, start: Int, top: Int) {
            val w = child.measuredWidth
            val left = if (rtl) width - paddingRight - start - w else paddingLeft + start
            child.layout(left, top, left + w, top + child.measuredHeight)
        }

        if (buttons == null || stacked) {
            subtitle?.let { place(it, 0, paddingTop) }
            buttons?.let { place(it, 0, paddingTop + subtitleH + rowGap) }
        } else {
            val lineH = max(subtitleH, buttonsH)
            subtitle?.let { place(it, 0, paddingTop + (lineH - subtitleH) / 2) }
            val start = if (subtitleW > 0) subtitleW + gap else 0
            place(buttons, start, paddingTop + (lineH - buttonsH) / 2)
        }
    }

    override fun shouldDelayChildPressedState() = false
}
