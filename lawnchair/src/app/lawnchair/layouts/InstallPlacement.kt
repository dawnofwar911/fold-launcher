package app.lawnchair.layouts

import app.lawnchair.diy.FineGrid
import com.android.launcher3.util.GridOccupancy

/**
 * Where a newly installed app's icon goes on the home screen (see InstallPlacementTest).
 *
 * Launcher3 skipped page 0 entirely while the Glance was pinned to it (its first page was the
 * QSB's), so with only the Glance on page 0 every install made a new page. Alex (1 Jan 2027): new
 * apps go in the first free cell BELOW the Glance, scanning top to bottom and left to right, so
 * with only the Glance on page 0 the first app lands at the far left of the first row under it.
 * The Glance's own cells are never used: its reserved top rows (pinned, every page, and the second
 * page of a full-width Glance) are marked taken, and the "Move anywhere" Glance widget is a home
 * item, so its cells are taken like any other item's. Same rule on the cover and the inner screen.
 */
object InstallPlacement {

    /** Whether page 0 (under a pinned Glance) is searched. The one switch for this behaviour. */
    const val SEARCH_PAGE_ZERO = true

    /** Whether the search skips page 0 altogether (Launcher3's rule while the Glance is pinned). */
    @JvmStatic
    fun skipsFirstPage(glancePinned: Boolean): Boolean = glancePinned && !SEARCH_PAGE_ZERO

    /** The top rows kept free on a page: the every-page Glance's or that page's own, the larger. */
    @JvmStatic
    fun reservedRows(everyPageRows: Int, pageRows: Int): Int = maxOf(everyPageRows, pageRows, 0)

    /**
     * The first page of [pages] (in their order) where [fits] finds room, skipping [firstPage]
     * when [skipFirst]; null when none has room (the caller adds a page at the end).
     */
    @JvmStatic
    fun firstPageWithRoom(
        pages: IntArray,
        skipFirst: Boolean,
        firstPage: Int,
        fits: java.util.function.IntPredicate,
    ): Int? {
        for (page in pages) {
            if (skipFirst && page == firstPage) continue
            if (fits.test(page)) return page
        }
        return null
    }

    /**
     * The first vacant [spanX] x [spanY] cell of one page, top to bottom then left to right, into
     * [out]. [occupied] already holds the page's items (the "Move anywhere" Glance widget among
     * them); its top [reservedRows] rows (the Glance's) are marked taken here and never returned.
     * [multiplier] is the DIY fine grid's (cell boundaries first).
     */
    @JvmStatic
    fun findCellOnPage(
        occupied: GridOccupancy,
        reservedRows: Int,
        spanX: Int,
        spanY: Int,
        multiplier: Int,
        out: IntArray,
    ): Boolean {
        val countX = occupied.cells.size
        val countY = if (countX > 0) occupied.cells[0].size else 0
        val reserve = reservedRows.coerceIn(0, countY)
        if (reserve > 0) occupied.markCells(0, 0, countX, reserve, true)
        if (!FineGrid.findVacantCell(occupied, out, spanX, spanY, reserve, maxOf(1, multiplier))) return false
        // never in the Glance's rows, whatever the search did
        return out[1] >= reserve
    }
}
