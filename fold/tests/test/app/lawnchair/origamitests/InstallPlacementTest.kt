package app.lawnchair.origamitests

import app.lawnchair.diy.FineGrid
import app.lawnchair.layouts.HomeLayouts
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
 * A new app's icon on the inner screen goes to the first free cell of an existing inner page
 * ([InstallPlacement]). 1 Jan 2027 19:39 (Alex, #117 build 523): installed while unfolded, the
 * icon went to a brand-new inner page, because page 0 (under the pinned Glance) was skipped.
 */
@RunWith(OrigamiRobolectricRunner::class)
@Config(sdk = [36])
class InstallPlacementTest {

    private data class Rect(val x: Int, val y: Int, val w: Int, val h: Int)

    /** The finder's per-page check: Glance rows and items marked, then the first vacant cell. */
    private fun fits(grid: IntArray, items: List<Rect>, reserve: Int, out: IntArray, m: Int = 1): Boolean {
        val occ = GridOccupancy(grid[0], grid[1])
        if (reserve > 0) occ.markCells(0, 0, grid[0], reserve, true)
        items.forEach { occ.markCells(it.x, it.y, it.w, it.h, true) }
        return FineGrid.findVacantCell(occ, out, 1, 1, reserve, m)
    }

    private val innerGrid = WideHome.homeGrid(true, 4, 6, 0, 0) // the wide inner page, 8 x 6

    @Test fun theInnerLayoutSearchesPageZeroBelowThePinnedGlance() {
        assertFalse(InstallPlacement.skipsFirstPage(separate = true, layout = HomeLayouts.INNER, glancePinned = true))
        // A fresh inner screen: page 0 holds only the Glance (1 row). The icon goes on page 0, row 1.
        val out = IntArray(2)
        val glanceRows = 1
        val page = InstallPlacement.firstPageWithRoom(intArrayOf(0), skipFirst = false, firstPage = 0,
            fits = IntPredicate { fits(innerGrid, emptyList(), if (it == 0) glanceRows else 0, out) })
        assertEquals(0, page)
        assertArrayEquals(intArrayOf(0, 1), out)
    }

    @Test fun theCoverKeepsLauncher3sRule() {
        assertTrue(InstallPlacement.skipsFirstPage(separate = true, layout = HomeLayouts.COVER, glancePinned = true))
        assertTrue(InstallPlacement.skipsFirstPage(separate = false, layout = HomeLayouts.COVER, glancePinned = true))
        // "Same home screen" on: the inner layout is never asked, the cover's rule holds
        assertTrue(InstallPlacement.skipsFirstPage(separate = false, layout = HomeLayouts.INNER, glancePinned = true))
        assertFalse(InstallPlacement.skipsFirstPage(separate = true, layout = HomeLayouts.COVER, glancePinned = false))
    }

    @Test fun theFirstPageWithRoomInPageOrderWins() {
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
        assertFalse(fits(intArrayOf(4, 6), left, 1, IntArray(2)))
    }

    @Test fun glanceRowsStayFreeAndNoRoomMeansANewPage() {
        val out = IntArray(2)
        val belowGlance = (1 until 6).flatMap { y -> (0 until 8).map { x -> Rect(x, y, 1, 1) } }
        assertNull(InstallPlacement.firstPageWithRoom(intArrayOf(0), false, 0,
            IntPredicate { fits(innerGrid, belowGlance, 1, out) }))
        assertNull(InstallPlacement.firstPageWithRoom(intArrayOf(0), true, 0, IntPredicate { true }))
        assertEquals(2, InstallPlacement.reservedRows(everyPageRows = 2, pageRows = 1))
        assertEquals(3, InstallPlacement.reservedRows(everyPageRows = 0, pageRows = 3))
    }

    @Test fun fineGridPlacesOnCellBoundariesBelowTheGlance() {
        val m = 2
        val fine = intArrayOf(innerGrid[0] * m, innerGrid[1] * m)
        val out = IntArray(2)
        assertTrue(fits(fine, emptyList(), 1 * m, out, m))
        assertEquals(0, out[0] % m)
        assertTrue(out[1] >= 2)
    }
}
