package app.lawnchair.debug

import android.util.Log
import android.view.View
import android.view.ViewGroup
import com.android.launcher3.DeviceProfile
import com.android.launcher3.R
import com.android.launcher3.widget.WidgetCell

/**
 * Origami: one FoldWidget line (fold.log) each time the widget picker opens, with the sheet and
 * pane sizes and every preview shown so far, so a picker that "doesn't look right" on one screen
 * can be read from a debug report: which grid precision it measured against, how big the panes
 * were, and the size each preview container came out at.
 */
object WidgetPickerLog {

    private const val TAG = "FoldWidget"
    private const val MAX_CELLS = 12

    @JvmStatic
    fun logOpen(
        sheet: View,
        twoPane: Boolean,
        dp: DeviceProfile,
        leftPane: View?,
        rightPane: View?,
        recommendations: Int,
    ) {
        try {
            val cells = ArrayList<WidgetCell>()
            collect(sheet, cells)
            val m = dp.inv.foldGridMultiplier.coerceAtLeast(1)
            val sb = StringBuilder()
            sb.append("picker open: ").append(if (twoPane) "two-pane" else "one-pane")
                .append(" screen=").append(dp.deviceProperties.widthPx).append('x').append(dp.deviceProperties.heightPx)
                .append(" sheet=").append(size(sheet))
                .append(" left=").append(size(leftPane))
                .append(" right=").append(size(rightPane))
                .append(" grid=").append(dp.inv.numColumns).append('x').append(dp.inv.numRows)
                .append(" precision=x").append(m)
                .append(" cell=").append(dp.cellWidthPx).append('x').append(dp.cellHeightPx)
                .append(" suggestions=").append(recommendations)
                .append(" previews=").append(cells.size)
            cells.take(MAX_CELLS).forEach { cell ->
                val item = cell.widgetItem ?: return@forEach
                val container = cell.findViewById<View>(R.id.widget_preview_container)
                sb.append(" | ").append(item.label?.take(18) ?: "?")
                    .append(' ').append(item.spanX).append('x').append(item.spanY)
                if (m > 1) {
                    sb.append("(=").append(shown(item.spanX, m)).append('x').append(shown(item.spanY, m)).append(')')
                }
                sb.append(" -> ").append(size(container))
            }
            Log.i(TAG, sb.toString())
        } catch (t: Throwable) {
            Log.w(TAG, "picker open: log failed", t)
        }
    }

    private fun shown(span: Int, m: Int) = ((span + m - 1) / m).coerceAtLeast(1)

    private fun size(v: View?): String = if (v == null) "-" else "${v.width}x${v.height}"

    private fun collect(v: View, out: MutableList<WidgetCell>) {
        if (v is WidgetCell) {
            if (v.isShown) out += v
            return
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) collect(v.getChildAt(i), out)
        }
    }
}
