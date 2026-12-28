package app.lawnchair.allapps.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import android.view.ViewGroup
import androidx.core.graphics.ColorUtils
import app.lawnchair.blur.GlassSurface
import app.lawnchair.blur.glassConfigFor
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.theme.color.tokens.ColorTokens
import com.android.launcher3.R
import com.android.systemui.shared.system.BlurUtils
import com.android.systemui.util.dpToPx

class SearchItemBackground(
    context: Context,
    showBackground: Boolean,
    roundTop: Boolean,
    roundBottom: Boolean,
) {
    private val resources = context.resources

    private val searchDecorationPadding = resources.getDimensionPixelSize(R.dimen.search_decoration_padding)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tmpPath = Path()
    private val tmpRect = RectF()

    val supportBlur = BlurUtils.supportsBlursOnWindows()
    val focusHighlight = if (supportBlur) {
        ColorTokens.FocusHighlightBlur.resolveColor(context)
    } else {
        ColorTokens.FocusHighlight.resolveColor(context)
    }
    // Fold: with Glass & blur on for the drawer (e.g. Liquid glass) the wallpaper shows through
    // the results, so the 54% blur fill can leave text below 4.5:1. Use an 82% surface fill
    // there, like the feed's card scrim: white text on the dark fill stays above ~8:1 even over
    // a white wallpaper (and dark text on the light fill likewise).
    private val drawerGlass = PreferenceManager.getInstance(context).glassConfigFor(GlassSurface.DRAWER) != null
    val groupHighlight = if (showBackground) {
        if (drawerGlass) {
            ColorUtils.setAlphaComponent(ColorTokens.GroupHighlight.resolveColor(context), 0xD1)
        } else if (supportBlur) {
            ColorTokens.GroupHighlightBlur.resolveColor(context)
        } else {
            ColorTokens.GroupHighlight.resolveColor(context)
        }
    } else {
        0
    }

    val cornerRadii: FloatArray

    init {
        val searchGroupRadius = resources.getDimensionPixelSize(R.dimen.search_group_radius).toFloat()
        val searchResultRadius = resources.getDimensionPixelSize(R.dimen.search_result_radius).toFloat()

        val topRadius = if (roundTop) searchGroupRadius else searchResultRadius
        val bottomRadius = if (roundBottom) searchGroupRadius else searchResultRadius

        cornerRadii = floatArrayOf(
            topRadius,
            topRadius,
            topRadius,
            topRadius,
            bottomRadius,
            bottomRadius,
            bottomRadius,
            bottomRadius,
        )
    }

    fun draw(c: Canvas, child: View, isFocused: Boolean) {
        val color = if (isFocused) focusHighlight else groupHighlight
        if (color == 0) return
        // Fold: the card is drawn by the list's decoration, not by the row, so it ignored the
        // row's fade. When results animate in (first letter typed, rows fading in one by one)
        // that left empty cards on screen before their text and icons appeared. Follow the
        // row's alpha and offset so card and content always appear together.
        if (child.visibility != View.VISIBLE) return
        val alpha = (Color.alpha(color) * contentAlpha(child)).toInt()
        if (alpha <= 0) return

        paint.color = color
        paint.alpha = alpha

        // The search transition moves rows with translationY and shrinks them with scaleY
        // (pivot at the top), so the card follows the row's drawn bounds, not its layout.
        val drawnTop = child.top.toFloat() + child.translationY
        val drawnHeight = child.height * child.scaleY
        var left = child.left.toFloat() + child.translationX + searchDecorationPadding
        var top = drawnTop + searchDecorationPadding
        var right = child.right.toFloat() + child.translationX - searchDecorationPadding
        var bottom = drawnTop + drawnHeight - searchDecorationPadding
        if (bottom <= top) return

        if (child is SearchResultIcon) {
            val iconSize = child.iconSize.toFloat()
            val desiredWidth = iconSize + 48.dpToPx(resources)
            val cellWidth = child.width.toFloat()
            if (desiredWidth < cellWidth) {
                val inset = (cellWidth - desiredWidth) / 2
                left += inset
                right -= inset
            }
            val isTwoLine = child.lineCount > 1
            val insetTop = 6.dpToPx(resources)
            val insetBottom = if (isTwoLine) 6.dpToPx(resources) else 0.dpToPx(resources)
            top += insetTop
            bottom -= insetBottom
        }

        tmpRect.set(left, top, right, bottom)

        tmpPath.reset()
        tmpPath.addRoundRect(tmpRect, cornerRadii, Path.Direction.CW)

        c.drawPath(tmpPath, paint)
    }

    /**
     * Fold: how visible the row's content is. The search transition fades a row either through
     * its own alpha or, for rows with a ripple background, through each of its children while
     * the row itself stays opaque (see RecyclerViewAnimationController.onProgressUpdated).
     */
    private fun contentAlpha(child: View): Float {
        var alpha = child.alpha.coerceIn(0f, 1f)
        if (child is ViewGroup && child.childCount > 0 && child.background != null) {
            var childMax = -1f
            for (i in 0 until child.childCount) {
                val c = child.getChildAt(i)
                if (c.visibility == View.VISIBLE) childMax = maxOf(childMax, c.alpha)
            }
            if (childMax >= 0f) alpha *= childMax.coerceIn(0f, 1f)
        }
        return alpha
    }
}
