package app.lawnchair.origamitests

import app.lawnchair.layouts.InstallPlacement
import app.lawnchair.layouts.WideHome
import com.android.launcher3.util.GridOccupancy
import java.util.function.IntPredicate
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * A new app's icon goes to the first free cell below the Glance ([InstallPlacement]). Alex
 * (1 Jan 2027): never in the Glance's cells, scanning top to bottom and left to right, so with only
 * the Glance on page 0 the first app lands at the far left of the first row under it; the cover
 * (and the shared home) used to skip page 0 while the Glance was pinned and add a new page.
 */
@RunWith(OrigamiRobolectricRunner::class)
@Config(sdk = [36])
class InstallPlacementTest {

    private data class Rect(val x: Int, val y: Int, val w: Int, val h: Int)

    /** The finder's per-page check: items marked, then [InstallPlacement.findCellOnPage]. */
    private fun fits(
        grid: IntArray,
        items: List<Rect>,
        reserve: Int,
        out: IntArray,
        m: Int = 1,
        span: Int = 1,
    ): Boolean {
        val occ = GridOccupancy(grid[0], grid[1])
        items.forEach { occ.markCells(it.x, it.y, it.w, it.h, true) }
        return InstallPlacement.findCellOnPage(occ, reserve, span, span, m, out)
    }

    private val coverGrid = intArrayOf(4, 6)
    private val innerGrid = WideHome.homeGrid(true, 4, 6, 0, 0) // the wide inner page, 8 x 6

    private fun onlyGlanceOnPageZero(grid: IntArray, glanceRows: Int): Pair<Int?, IntArray> {
        val out = IntArray(2)
        val page = InstallPlacement.firstPageWithRoom(
            intArrayOf(0),
            InstallPlacement.skipsFirstPage(glancePinned = true),
            0,
            IntPredicate { fits(grid, emptyList(), if (it == 0) glanceRows else 0, out) },
        )
        return page to out
    }

    @Test fun pageZeroIsSearchedWhileTheGlanceIsPinned() {
        assertTrue(InstallPlacement.SEARCH_PAGE_ZERO)
        assertFalse(InstallPlacement.skipsFirstPage(glancePinned = true))
        assertFalse(InstallPlacement.skipsFirstPage(glancePinned = false))
    }

    @Test fun coverFirstAppGoesFarLeftOfTheRowUnderTheGlance() {
        for (rows in 1..3) {
            val (page, out) = onlyGlanceOnPageZero(coverGrid, rows)
            assertEquals(0, page)
            assertArrayEquals("Glance $rows rows", intArrayOf(0, rows), out)
        }
    }

    @Test fun innerFirstAppGoesFarLeftOfTheRowUnderTheGlance() {
        for (rows in 1..3) {
            val (page, out) = onlyGlanceOnPageZero(innerGrid, rows)
            assertEquals(0, page)
            assertArrayEquals("Glance $rows rows", intArrayOf(0, rows), out)
        }
    }

    @Test fun scanIsTopToBottomThenLeftToRight() {
        val out = IntArray(2)
        // row 1 (under a 1-row Glance) has its first two cells taken: the next is (2, 1), not (0, 2)
        assertTrue(fits(coverGrid, listOf(Rect(0, 1, 2, 1)), 1, out))
        assertArrayEquals(intArrayOf(2, 1), out)
    }

    @Test fun glanceCellsAreNeverUsedEvenWhenEverythingBelowIsFull() {
        val out = IntArray(2)
        val belowGlance = (2 until 6).flatMap { y -> (0 until 4).map { x -> Rect(x, y, 1, 1) } }
        assertFalse(fits(coverGrid, belowGlance, 2, out))
        assertNull(InstallPlacement.firstPageWithRoom(intArrayOf(0), false, 0,
            IntPredicate { fits(coverGrid, belowGlance, 2, out) }))
        // a 2x2 widget-sized request can't straddle the Glance rows either
        assertTrue(fits(coverGrid, emptyList(), 2, out, span = 2))
        assertTrue(out[1] >= 2)
    }

    @Test fun theMoveAnywhereGlanceWidgetsCellsAreTaken() {
        // FREE placement reserves no rows; the Glance widget is an item at (0,0) 4x2
        val out = IntArray(2)
        assertTrue(fits(coverGrid, listOf(Rect(0, 0, 4, 2)), 0, out))
        assertArrayEquals(intArrayOf(0, 2), out)
        // placed lower down, the cells around it are used but never its own
        assertTrue(fits(coverGrid, listOf(Rect(0, 0, 4, 1), Rect(0, 1, 3, 2)), 0, out))
        assertArrayEquals(intArrayOf(3, 1), out)
    }

    @Test fun existingItemsArePassedByAndPagesGoInOrder() {
        val full = (0 until 6).flatMap { y -> (0 until 4).map { x -> Rect(x, y, 1, 1) } }
        val pages = mapOf(0 to full, 3 to listOf(Rect(0, 0, 4, 1)), 1 to emptyList())
        val out = IntArray(2)
        val page = InstallPlacement.firstPageWithRoom(intArrayOf(0, 3, 1), false, 0,
            IntPredicate { fits(coverGrid, pages[it].orEmpty(), if (it == 0) 1 else 0, out) })
        assertEquals(3, page)
        assertArrayEquals(intArrayOf(0, 1), out)
        assertEquals(2, InstallPlacement.reservedRows(everyPageRows = 2, pageRows = 1))
        assertEquals(3, InstallPlacement.reservedRows(everyPageRows = 0, pageRows = 3))
    }

    @Test fun fineGridPlacesOnCellBoundariesBelowTheGlance() {
        val m = 2
        val fine = intArrayOf(coverGrid[0] * m, coverGrid[1] * m)
        val out = IntArray(2)
        assertTrue(fits(fine, emptyList(), 1 * m, out, m))
        assertArrayEquals(intArrayOf(0, 2), out) // far left, first whole row under the Glance
        // a taken sub-cell pushes it to the next cell boundary, not into half a cell
        assertTrue(fits(fine, listOf(Rect(0, 2, 1, 1)), 1 * m, out, m))
        assertArrayEquals(intArrayOf(2, 2), out)
    }

    @Test fun coverAndInnerShareOnePlacementPath() {
        // separate layouts (#117): one rule for both layouts, no per-layout skip of page 0
        assertArrayEquals(intArrayOf(8, 6), innerGrid)
        val (coverPage, coverOut) = onlyGlanceOnPageZero(coverGrid, 1)
        val (innerPage, innerOut) = onlyGlanceOnPageZero(innerGrid, 1)
        assertEquals(coverPage, innerPage)
        assertArrayEquals(coverOut, innerOut)
    }

    @Test fun innerPagesGoInTheInnerPageOrder() {
        val full = (0 until 6).flatMap { y -> (0 until 8).map { x -> Rect(x, y, 1, 1) } }
        val pages = mapOf(0 to full, 3 to listOf(Rect(0, 1, 8, 5)), 1 to listOf(Rect(0, 0, 2, 2)))
        val out = IntArray(2)
        // the inner screen's own page order: 0, 3, 1
        val page = InstallPlacement.firstPageWithRoom(intArrayOf(0, 3, 1), false, 0,
            IntPredicate { fits(innerGrid, pages[it].orEmpty(), 0, out) })
        assertEquals(3, page)
        assertArrayEquals(intArrayOf(0, 0), out)
    }

    @Test fun aFreeCellInTheWideRightHalfCounts() {
        // copied cover pages 0+1 side by side: the left half full, the right half has room
        val left = (0 until 6).flatMap { y -> (0 until 4).map { x -> Rect(x, y, 1, 1) } }
        val out = IntArray(2)
        assertTrue(fits(innerGrid, left, 1, out))
        assertArrayEquals(intArrayOf(4, 1), out)
        // on the cover's 4-column grid the same page has no room: why the layout's own grid is used
        assertFalse(fits(coverGrid, left, 1, IntArray(2)))
    }
}
