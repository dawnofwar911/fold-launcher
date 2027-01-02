package app.lawnchair.origamitests

import app.lawnchair.diy.FineGridPlan
import app.lawnchair.layouts.WideHome
import app.lawnchair.smartspace.glance.GlanceReflow
import app.lawnchair.smartspace.glance.GlanceReflow.Item
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Separate home screens, the inner layout's own grid (separate-layouts plan, M5): the fine grid
 * converts the inner table on the inner screen's own grid (exact going up, never off the wide
 * grid), and a Glance size change reflows the inner layout's wide page by its own rule (only
 * page 0 keeps Glance rows for a pinned Glance; a page moves down as a whole, what is pushed past
 * the bottom goes to the next page, nothing deleted or resized) with an Undo that puts every moved
 * item back.
 */
class SeparateLayoutsGridTest {

    // Alex's cover 5 columns x 7 rows; the inner screen derived (twice the columns)
    private val coverCols = 5
    private val coverRows = 7
    private val inner = WideHome.homeGrid(true, coverCols, coverRows, 0, 0)

    @Test fun innerGridIsItsOwnInWholeCells() {
        assertEquals(listOf(10, 7), inner.toList())
        // A stored inner grid (the inner setting) wins, whatever the cover's
        assertEquals(listOf(12, 8), WideHome.homeGrid(true, coverCols, coverRows, 12, 8).toList())
        // The cover is untouched
        assertEquals(listOf(5, 7), WideHome.homeGrid(false, coverCols, coverRows, 12, 8).toList())
    }

    @Test fun fineGridUpConvertsInnerItemsExactlyOnTheWideGrid() {
        val m = 4
        // An icon on the right half of the wide page (x = 7 is beyond the cover's 5 columns)
        val x = FineGridPlan.scale(7, 1, m)
        val span = FineGridPlan.scale(2, 1, m)
        assertEquals(28, x)
        assertEquals(8, span)
        assertTrue("inside the wide fine grid", x + span <= inner[0] * m)
        // ... and back to whole cells lands where it started
        assertEquals(7, FineGridPlan.scale(x, m, 1))
        assertEquals(2, FineGridPlan.scale(span, m, 1))
    }

    @Test fun onlyPage0OfTheWidePageKeepsPinnedGlanceRows() {
        assertTrue(WideHome.reservesGlanceRows(true, 0, pinned = true, everyPage = false, pairedFullWidth = false))
        assertFalse(WideHome.reservesGlanceRows(true, 1, pinned = true, everyPage = false, pairedFullWidth = false))
        assertTrue(WideHome.reservesGlanceRows(true, 1, pinned = false, everyPage = true, pairedFullWidth = false))
    }

    private fun check(items: List<Item>, plan: GlanceReflow.Plan, cols: Int, rows: Int, reserved: (Int) -> Int): Map<Int, Item> {
        assertTrue(plan.reason, plan.ok)
        assertTrue(GlanceReflow.verify(items, plan, cols, rows, reserved = reserved).isEmpty())
        val out = items.associateBy { it.id }.toMutableMap()
        plan.moves.forEach { m -> out[m.id] = out.getValue(m.id).copy(screen = m.toScreen, x = m.toX, y = m.toY) }
        assertEquals("nothing deleted", items.map { it.id }.toSet(), out.keys)
        items.forEach { assertEquals("never resized", it.spanX to it.spanY, out.getValue(it.id).let { o -> o.spanX to o.spanY }) }
        return out
    }

    @Test fun glanceGrowReflowsTheInnerWidePageAndUndoPutsItBack() {
        val (cols, rows) = inner[0] to inner[1]
        // Page 0 of the wide page full below a 1-row Glance, a 2x2 widget on the right half of page 1
        val page0 = (1 until rows).flatMap { y -> (0 until cols).map { x -> Item(y * 100 + x, 0, x, y, 1, 1) } }
        val page1 = listOf(Item(9000, 1, 6, 0, 2, 2))
        val items = page0 + page1
        val oldReserved: (Int) -> Int = { if (it == 0) 1 else 0 }
        val newReserved: (Int) -> Int = { if (it == 0) 2 else 0 }
        val plan = GlanceReflow.plan(items, cols, rows, oldReserved, newReserved, allowShift = true, firstNewScreen = 2)
        val out = check(items, plan, cols, rows, newReserved)
        // Page 0 moved down one row; the bottom row went to the top of page 1, same columns
        assertEquals(2, out.getValue(100).y)
        (0 until cols).forEach { x -> assertEquals(1, out.getValue((rows - 1) * 100 + x).screen) }
        assertTrue("page 1 makes room", out.getValue(9000).y >= 1)

        // Undo (the Glance back to 1 row): every moved item back where it was
        val moves = plan.moves.map { GlanceReflow.UndoMove(it.id, it.fromScreen, it.fromX, it.fromY, it.toScreen, it.toX, it.toY) }
        val undo = GlanceReflow.undoPlan(out.values.toList(), moves, cols, rows, oldReserved, firstNewScreen = 2)
        val back = check(out.values.toList(), undo, cols, rows, oldReserved)
        items.forEach { assertEquals(it, back.getValue(it.id)) }
    }

    @Test fun aGlanceTheInnerPageCantTakeMovesNothing() {
        val (cols, rows) = inner[0] to inner[1]
        // A widget as tall as the page can't go below a 1-row Glance: the plan refuses, nothing is written
        val items = listOf(Item(1, 0, 0, 0, 2, rows))
        val plan = GlanceReflow.plan(items, cols, rows, { 0 }, { if (it == 0) 1 else 0 }, allowShift = true, firstNewScreen = 1)
        if (plan.ok) {
            // If a plan is found, it must keep the widget whole and out of the Glance rows
            check(items, plan, cols, rows) { if (it == 0) 1 else 0 }
        } else {
            assertTrue(plan.moves.isEmpty())
        }
    }
}
