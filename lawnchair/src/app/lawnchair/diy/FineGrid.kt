package app.lawnchair.diy

import android.content.Context
import app.lawnchair.preferences.PreferenceManager
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.util.GridOccupancy
import com.android.launcher3.widget.PendingAddWidgetInfo

/**
 * Fold Launcher: DIY ("Good Lock Home Up") fine grid.
 *
 * With the fine grid on, every cell of the visible grid is split into N x N sub-cells and the
 * workspace grid ([InvariantDeviceProfile.numColumns] / [InvariantDeviceProfile.numRows]) counts
 * sub-cells. An app icon or folder takes N x N sub-cells by default (the size of one cell) and
 * can be moved by one sub-cell; widgets resize in sub-cell steps. The database file and grid
 * migration keep using the logical grid, and the loader converts item positions whenever the
 * multiplier the database was written with differs from the current one ([FineGridDb]).
 *
 * See docs/DIY_GRID.md.
 */
object FineGrid {

    const val OFF = 1
    const val MIN = 2
    const val MAX = 4
    const val DEFAULT = 4

    /**
     * "Free" precision (DIY mode's default): 24 x 24 sub-cells per cell. On the cover screen a
     * cell is about 80-110 dp, so a sub-cell is about 3-4.5 dp and moves show no visible
     * snapping. 24 divides by 2, 3, 4, 6 and 8, so 2x / 3x / 4x layouts convert up exactly.
     */
    const val FREE = 24

    /** Every precision the settings and DIY bar offer, Free first. */
    @JvmField
    val PRECISIONS = intArrayOf(FREE, 2, 3, 4)

    /** Whether [m] is a valid stored precision (2-4 or Free). */
    @JvmStatic
    fun isPrecision(m: Int): Boolean = m == FREE || m in MIN..MAX

    /** The multiplier of the grid built last (for code without a context). */
    @JvmField
    @Volatile
    var lastMultiplier = OFF

    /** The multiplier the settings ask for (1 = off), read when the grid is (re)built. */
    @JvmStatic
    fun desiredMultiplier(context: Context): Int = runCatching {
        PreferenceManager.getInstance(context).foldFineGrid.get()
    }.getOrDefault(OFF).let { if (it == FREE) FREE else if (it < MIN) OFF else it.coerceAtMost(MAX) }

    /** The multiplier in effect for [idp] (1 = off). */
    @JvmStatic
    fun multiplier(idp: InvariantDeviceProfile): Int = idp.foldGridMultiplier.coerceAtLeast(1)

    @JvmStatic
    fun multiplier(context: Context): Int = multiplier(InvariantDeviceProfile.INSTANCE.get(context))

    @JvmStatic
    fun isOn(idp: InvariantDeviceProfile): Boolean = multiplier(idp) > 1

    @JvmStatic
    fun isOn(context: Context): Boolean = multiplier(context) > 1

    /** The Free precision is in use: a free canvas, items never push each other and may overlap. */
    @JvmStatic
    fun isFree(idp: InvariantDeviceProfile): Boolean = multiplier(idp) == FREE

    @JvmStatic
    fun isFree(context: Context): Boolean = multiplier(context) == FREE

    /**
     * A span in sub-cells as the whole cells the user sees (rounded up, at least 1), for every
     * size shown to the user: the widget picker, resize announcements, the layout import list.
     * With the fine grid off the span is returned as it is.
     */
    @JvmStatic
    fun displaySpan(span: Int, m: Int): Int {
        if (m <= 1) return span
        return ((span + m - 1) / m).coerceAtLeast(1)
    }

    @JvmStatic
    fun displaySpan(span: Int, idp: InvariantDeviceProfile): Int = displaySpan(span, multiplier(idp))

    /** Whether [type] takes one cell like an app icon (not a widget). */
    @JvmStatic
    fun isIconType(type: Int): Boolean = when (type) {
        Favorites.ITEM_TYPE_APPLICATION,
        Favorites.ITEM_TYPE_DEEP_SHORTCUT,
        Favorites.ITEM_TYPE_FOLDER,
        Favorites.ITEM_TYPE_APP_PAIR,
        -> true
        else -> false
    }

    /** Whether [info] is an app, shortcut, folder or app pair (its span is a footprint, not a widget size). */
    @JvmStatic
    fun isIconLike(info: ItemInfo?): Boolean =
        info != null && info !is PendingAddWidgetInfo && isIconType(info.itemType)

    /**
     * Gives an icon-like [info] the footprint of one cell (N x N sub-cells), for an item that is
     * about to be added to the desktop from outside it (all apps, a folder, the dock, the model).
     */
    @JvmStatic
    fun normalizeNewIcon(info: ItemInfo?, idp: InvariantDeviceProfile) {
        if (!isIconLike(info)) return
        val m = multiplier(idp)
        info!!.spanX = m
        info.spanY = m
    }

    /**
     * The spans an icon-like item being dragged should take over a layout: one slot in the dock,
     * its own footprint when it started on the desktop, one cell (N x N) otherwise.
     */
    @JvmStatic
    fun dragSpan(info: ItemInfo, overHotseat: Boolean, origin: IntArray?, idp: InvariantDeviceProfile): IntArray {
        if (overHotseat) return intArrayOf(1, 1)
        if (origin != null && origin[0] > 0 && origin[1] > 0) return origin
        val m = multiplier(idp)
        return intArrayOf(m, m)
    }

    /**
     * Finds room for a [spanX] x [spanY] item on [grid], trying cell-aligned spots first in fine
     * grid mode so auto-placed icons line up with the visible grid. Returns false when full.
     */
    @JvmStatic
    fun findVacantCell(grid: GridOccupancy, out: IntArray, spanX: Int, spanY: Int, firstRow: Int, m: Int): Boolean {
        if (m > 1) {
            val countX = grid.cells.size
            val countY = if (countX > 0) grid.cells[0].size else 0
            var y = firstRow
            while (y + spanY <= countY) {
                var x = 0
                while (x + spanX <= countX) {
                    if (grid.isRegionVacant(x, y, spanX, spanY)) {
                        out[0] = x
                        out[1] = y
                        return true
                    }
                    x += m
                }
                y += m
            }
        }
        return grid.findVacantCell(out, spanX, spanY)
    }
}
