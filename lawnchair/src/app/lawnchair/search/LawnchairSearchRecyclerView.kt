package app.lawnchair.search

import android.content.Context
import android.util.AttributeSet
import app.lawnchair.search.fold.FoldSearch
import com.android.launcher3.R
import com.android.launcher3.allapps.SearchRecyclerView
import kotlin.math.max

class LawnchairSearchRecyclerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
    defStyleRes: Int = 0,
) : SearchRecyclerView(context, attrs, defStyleAttr, defStyleRes) {

    // Fold: padding as requested by the container, before the centring below
    private var requestedLeft = 0
    private var requestedRight = 0

    override fun setPadding(left: Int, top: Int, right: Int, bottom: Int) {
        requestedLeft = left
        requestedRight = right
        val extraPadding = resources.getDimensionPixelSize(R.dimen.search_result_recycler_view_padding)
        val centring = centringPadding(width, left + right + 2 * extraPadding)
        super.setPadding(left + extraPadding + centring, top, right + extraPadding + centring, bottom)
    }

    /**
     * Fold: on a wide screen (the Fold's inner display) keep results in a centred column no wider
     * than [R.dimen.fold_search_results_max_width], like Pixel on tablets and foldables.
     */
    private fun centringPadding(viewWidth: Int, basePadding: Int): Int {
        if (viewWidth <= 0 || !FoldSearch.isPixelSearch(context)) return 0
        val maxWidth = resources.getDimensionPixelSize(R.dimen.fold_search_results_max_width)
        return max(0, (viewWidth - basePadding - maxWidth) / 2)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw) {
            val top = paddingTop
            val bottom = paddingBottom
            post { setPadding(requestedLeft, top, requestedRight, bottom) }
        }
    }
}
