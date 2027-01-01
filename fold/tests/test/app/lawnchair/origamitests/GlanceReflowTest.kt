package app.lawnchair.origamitests

import app.lawnchair.preferences.ScreenOnly
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.smartspace.glance.GlancePlacement
import app.lawnchair.smartspace.glance.GlanceReflow
import app.lawnchair.smartspace.glance.GlanceReflow.Item
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Moving the home screen out of the built-in Glance's way when its size changes (height 1-3 rows,
 * width normal / full across the inner screen): a page moves down as a whole, only what is pushed
 * past the bottom goes to the top of the next page (same columns, cascading); nothing is deleted
 * or resized, nothing lands in a Glance row or on another item, and a size that can't fit moves
 * nothing. The recovery on other loads moves only what the loader would drop. Also the
 * inner-screen-only settings (one shared value).
 */
class GlanceReflowTest {

    private val cols = 4
    private val rows = 6

    /** Positions after [plan], with the checks every plan must pass. */
    private fun after(items: List<Item>, plan: GlanceReflow.Plan, reserved: (Int) -> Int): Map<Int, Item> {
        assertTrue(plan.reason, plan.ok)
        val out = items.associateBy { it.id }.toMutableMap()
        for (m in plan.moves) {
            val it = out.getValue(m.id)
            out[m.id] = it.copy(screen = m.toScreen, x = m.toX, y = m.toY)
        }
        // Same items, same sizes
        assertEquals(items.map { it.id }.toSet(), out.keys)
        items.forEach { assertEquals(it.spanX to it.spanY, out.getValue(it.id).spanX to out.getValue(it.id).spanY) }
        // Inside the grid, below the Glance rows, no overlaps
        for ((screen, page) in out.values.groupBy { it.screen }) {
            val cells = HashSet<Pair<Int, Int>>()
            for (it in page) {
                assertTrue("$it in the grid", it.x >= 0 && it.y >= 0 && it.x + it.spanX <= cols && it.y + it.spanY <= rows)
                assertTrue("$it below the Glance on $screen", it.y >= reserved(screen))
                for (x in it.x until it.x + it.spanX) for (y in it.y until it.y + it.spanY) {
                    assertTrue("$it overlaps", cells.add(x to y))
                }
            }
        }
        return out
    }

    @Test fun growingShiftsAPageWithRoomAsAWhole() {
        val items = listOf(Item(1, 0, 0, 1, 1, 1), Item(2, 0, 2, 3, 2, 2))
        val plan = GlanceReflow.plan(items, cols, rows, { 1 }, { 2 }, allowShift = true, firstNewScreen = 1)
        val out = after(items, plan) { 2 }
        assertEquals(2, out.getValue(1).y)
        assertEquals(4, out.getValue(2).y)
        assertTrue(plan.moves.all { it.why == "shift down" })
    }

    @Test fun shrinkingShiftsBackUp() {
        val items = listOf(Item(1, 0, 0, 2, 1, 1), Item(2, 0, 1, 4, 1, 2))
        val plan = GlanceReflow.plan(items, cols, rows, { 2 }, { 1 }, allowShift = true, firstNewScreen = 1)
        val out = after(items, plan) { 1 }
        assertEquals(1, out.getValue(1).y)
        assertEquals(3, out.getValue(2).y)
    }

    @Test fun aFullPageMovesDownAsAWholeAndOnlyTheBottomRowSpillsToTheNextPage() {
        // Page 0 full (4x5 icons below a 1-row Glance); a 2-row Glance needs row 1 too
        val page0 = (1 until rows).flatMap { y -> (0 until cols).map { x -> Item(y * 10 + x, 0, x, y, 1, 1) } }
        val page1 = listOf(Item(100, 1, 0, 0, 2, 2))
        val items = page0 + page1
        val reservedNew: (Int) -> Int = { if (it == 0) 2 else 0 }
        val plan = GlanceReflow.plan(items, cols, rows, { if (it == 0) 1 else 0 }, reservedNew, allowShift = true, firstNewScreen = 2)
        val out = after(items, plan, reservedNew)
        // Rows 1-4 moved down one row, keeping their columns
        (1 until rows - 1).forEach { y -> (0 until cols).forEach { x -> assertEquals(Item(y * 10 + x, 0, x, y + 1, 1, 1), out.getValue(y * 10 + x)) } }
        // The bottom row went to the top of page 1, same columns, in order
        (0 until cols).forEach { x -> assertEquals(Item(50 + x, 1, x, 0, 1, 1), out.getValue(50 + x)) }
        // ... and page 1 moved down just enough to make room
        assertEquals(Item(100, 1, 0, 1, 2, 2), out.getValue(100))
        assertTrue(plan.newScreens.isEmpty())
    }

    @Test fun overflowCascadesPageByPageKeepingColumnsAndLayout() {
        // Glance at the top of the first page (1 -> 2 rows); pages 1 and 2 are full
        val page0 = (1 until rows).flatMap { y -> (0 until cols).map { x -> Item(y * 10 + x, 0, x, y, 1, 1) } }
        val full = (1..2).flatMap { s -> (0 until rows).flatMap { y -> (0 until cols).map { x -> Item(s * 100 + y * 10 + x, s, x, y, 1, 1) } } }
        val items = page0 + full
        val reservedNew: (Int) -> Int = { if (it == 0) 2 else 0 }
        val plan = GlanceReflow.plan(items, cols, rows, { if (it == 0) 1 else 0 }, reservedNew, allowShift = true, firstNewScreen = 3)
        val out = after(items, plan, reservedNew)
        // Each page's bottom row is the next page's top row, same columns; the last one a new page
        (0 until cols).forEach { x ->
            assertEquals(Item(50 + x, 1, x, 0, 1, 1), out.getValue(50 + x))
            assertEquals(Item(150 + x, 2, x, 0, 1, 1), out.getValue(150 + x))
            assertEquals(Item(250 + x, 3, x, 0, 1, 1), out.getValue(250 + x))
        }
        assertEquals(listOf(3), plan.newScreens)
        // Everything else one row down, same page, same column
        (1..2).forEach { s -> (0 until rows - 1).forEach { y -> (0 until cols).forEach { x -> assertEquals(Item(s * 100 + y * 10 + x, s, x, y + 1, 1, 1), out.getValue(s * 100 + y * 10 + x)) } } }
    }

    @Test fun aWidgetSpillingOverKeepsItsSizeAndColumn() {
        // A 2x2 widget at the bottom right and an icon beside it
        val items = listOf(Item(1, 0, 2, 4, 2, 2), Item(2, 0, 0, 5, 1, 1), Item(3, 0, 0, 1, 1, 1))
        val plan = GlanceReflow.plan(items, cols, rows, { 1 }, { 2 }, allowShift = true, firstNewScreen = 1)
        val out = after(items, plan) { 2 }
        assertEquals(Item(3, 0, 0, 2, 1, 1), out.getValue(3))
        // The widget and the icon both left the page together and kept their layout
        assertEquals(Item(1, 1, 2, 2, 2, 2), out.getValue(1))
        assertEquals(Item(2, 1, 0, 3, 1, 1), out.getValue(2))
        assertEquals(listOf(1), plan.newScreens)
    }

    @Test fun aPageWithRoomUnderTheGlanceDoesntMove() {
        val items = listOf(Item(1, 0, 0, 3, 1, 1), Item(2, 0, 1, 5, 1, 1))
        val plan = GlanceReflow.plan(items, cols, rows, { 1 }, { 3 }, allowShift = true, firstNewScreen = 1)
        assertTrue(plan.ok)
        assertTrue(plan.moves.isEmpty())
    }

    @Test fun fineGridMovesInWholeRows() {
        // DIY fine grid x4: 4 cols x 6 rows = 16 x 24 sub-cells; an item one sub-cell into the new row
        val m = 4
        val items = listOf(Item(1, 0, 0, 2 * m - 1, m, m), Item(2, 0, m, 3 * m, m, m))
        val plan = GlanceReflow.plan(items, cols * m, rows * m, { m }, { 2 * m }, allowShift = true, firstNewScreen = 1, step = m)
        assertTrue(plan.reason, plan.ok)
        val moved = plan.moves.associateBy { it.id }
        // One whole row (m sub-cells) down, both, keeping their gap
        assertEquals(3 * m - 1, moved.getValue(1).toY)
        assertEquals(4 * m, moved.getValue(2).toY)
    }

    @Test fun growingAndShrinkingNeverLosesAnItem() {
        val page0 = (1 until rows).flatMap { y -> (0 until cols).map { x -> Item(y * 10 + x, 0, x, y, 1, 1) } }
        val widget = Item(99, 1, 0, 1, 4, 3)
        var items = page0 + widget
        for ((from, to) in listOf(1 to 2, 2 to 3, 3 to 1, 1 to 3, 3 to 2)) {
            val plan = GlanceReflow.plan(items, cols, rows, { from }, { to }, allowShift = true, firstNewScreen = (items.maxOf { it.screen }) + 1)
            items = after(items, plan) { to }.values.toList()
        }
        assertEquals(page0.size + 1, items.size)
    }

    @Test fun recoveryMovesOnlyWhatTheLoaderWouldDrop() {
        val items = listOf(
            Item(1, 0, 0, 2, 1, 1), // fine
            Item(2, 0, 1, 0, 1, 1), // under the 2-row Glance
            Item(3, 0, 7, 3, 1, 1), // off the grid (column 7 of 4)
            Item(4, 0, 0, 2, 1, 1), // on top of item 1
            Item(5, 0, 2, 5, 2, 2), // past the bottom
        )
        val plan = GlanceReflow.recover(items, cols, rows, { 2 }, allowOverlap = false, firstNewScreen = 1)
        val out = after(items, plan) { 2 }
        assertEquals(Item(1, 0, 0, 2, 1, 1), out.getValue(1))
        assertEquals(setOf(2, 3, 4, 5), plan.moves.map { it.id }.toSet())
        assertTrue(plan.moves.all { it.why == GlanceReflow.WHY_RECOVER })
    }

    @Test fun recoveryLeavesOverlapsAloneOnAFreeCanvas() {
        val items = listOf(Item(1, 0, 0, 2, 2, 2), Item(2, 0, 1, 3, 1, 1))
        val plan = GlanceReflow.recover(items, cols, rows, { 2 }, allowOverlap = true, firstNewScreen = 1)
        assertTrue(plan.ok)
        assertTrue(plan.moves.isEmpty())
    }

    @Test fun aSteadyLayoutIsLeftAlone() {
        val items = listOf(Item(1, 0, 0, 2, 1, 1), Item(2, 1, 1, 0, 2, 2))
        val reserved: (Int) -> Int = { if (it == 0) 2 else 0 }
        assertTrue(GlanceReflow.plan(items, cols, rows, reserved, reserved, allowShift = true, firstNewScreen = 2).moves.isEmpty())
        assertTrue(GlanceReflow.recover(items, cols, rows, reserved, allowOverlap = false, firstNewScreen = 2).moves.isEmpty())
    }

    @Test fun verifyCatchesABadPlan() {
        val items = listOf(Item(1, 0, 0, 2, 1, 1), Item(2, 0, 1, 2, 1, 1))
        val bad = GlanceReflow.Plan(true, listOf(GlanceReflow.Move(2, 0, 1, 2, 0, 0, 2, "test")), emptyList(), "test")
        assertFalse(GlanceReflow.verify(items, bad, cols, rows) { 2 }.isEmpty()) // lands on item 1
        val under = GlanceReflow.Plan(true, listOf(GlanceReflow.Move(2, 0, 1, 2, 0, 1, 0, "test")), emptyList(), "test")
        assertFalse(GlanceReflow.verify(items, under, cols, rows) { 2 }.isEmpty()) // under the Glance
    }

    @Test fun fullWidthClearsTheSecondPagesTopRowsCascadingToNewPages() {
        // Full width at the top: screen 1 (the right panel) keeps 2 rows free too; it is full
        val page1 = (0 until rows).flatMap { y -> (0 until cols).map { x -> Item(100 + y * 10 + x, 1, x, y, 1, 1) } }
        val reservedNew: (Int) -> Int = { if (it == 0 || it == 1) 2 else 0 }
        val plan = GlanceReflow.plan(page1, cols, rows, { if (it == 0) 2 else 0 }, reservedNew, allowShift = true, firstNewScreen = 2)
        val out = after(page1, plan, reservedNew)
        val moved = out.values.filter { it.screen == 2 }
        assertEquals(2 * cols, moved.size) // the two top rows, in reading order on a new page
        assertEquals(listOf(2), plan.newScreens)
        assertEquals((0 until 2 * cols).map { it % cols to it / cols }, moved.sortedBy { it.id }.map { it.x to it.y })
    }

    @Test fun aWidgetGoesToTheNextPageWithRoomAtItsSize() {
        val widget = Item(7, 0, 0, 1, 4, 4) // 4x4 under a 1-row Glance on a 6-row grid
        val small = Item(8, 1, 0, 0, 1, 1) // page 1 has room, but not for a 4x4 below 2 rows... it does: rows 2-5
        val items = listOf(widget, small)
        val reservedNew: (Int) -> Int = { 2 } // every page, 2 rows
        val plan = GlanceReflow.plan(items, cols, rows, { 1 }, reservedNew, allowShift = false, firstNewScreen = 2)
        val out = after(items, plan, reservedNew)
        assertEquals(4 to 4, out.getValue(7).spanX to out.getValue(7).spanY)
        assertEquals(2, out.getValue(7).y)
    }

    @Test fun anItemThatCanNeverFitMovesNothing() {
        // A full-height widget with the Glance on every page: no page can take it
        val items = listOf(Item(1, 0, 0, 1, 4, 5), Item(2, 0, 0, 0, 1, 1))
        val plan = GlanceReflow.plan(items, cols, rows, { 1 }, { 2 }, allowShift = true, firstNewScreen = 1)
        assertFalse(plan.ok)
        assertTrue(plan.moves.isEmpty())
    }

    @Test fun nothingInTheWayMovesNothing() {
        val items = listOf(Item(1, 0, 0, 2, 1, 1), Item(2, 3, 1, 0, 1, 1))
        val plan = GlanceReflow.plan(items, cols, rows, { if (it == 0) 2 else 0 }, { if (it == 0) 2 else 0 }, allowShift = true, firstNewScreen = 4)
        assertTrue(plan.ok)
        assertTrue(plan.moves.isEmpty())
    }

    @Test fun glanceRowsForTheGrid() {
        assertEquals(3, GlancePlacement.rowsFor(3, 6))
        assertEquals(2, GlancePlacement.rowsFor(3, 4)) // too short for 3, still 2
        assertEquals(1, GlancePlacement.rowsFor(2, 3))
        assertEquals(1, GlancePlacement.rowsFor(1, 6))
    }

    @Test fun innerOnlySettingsKeepOneValue() {
        listOf("glance_wide_inner", "glance_width").forEach { key ->
            assertEquals(ScreenScope.Screen.INNER, ScreenOnly.screenOf(key))
            assertTrue(ScreenOnly.shownWhileEditing(key, ScreenScope.Screen.INNER))
            assertTrue(ScreenOnly.shownWhileEditing(key, ScreenScope.Screen.COVER))
            // 1 Jan 2027: shown on the cover too (grey "Inner screen"), whatever the switch
            assertTrue(ScreenOnly.shown(key, ScreenScope.UiState(false, ScreenScope.Screen.COVER)))
            assertTrue(ScreenOnly.shown(key, ScreenScope.UiState(false, ScreenScope.Screen.INNER)))
            assertTrue(ScreenOnly.shown(key, ScreenScope.UiState(true, ScreenScope.Screen.COVER)))
            assertEquals(ScreenScope.Screen.INNER, ScreenOnly.hintFor(key, ScreenScope.UiState(true, ScreenScope.Screen.COVER)))
            // The inner screen's old copy wins once
            assertEquals(key + ScreenScope.INNER_SUFFIX, ScreenOnly.promoteFrom(key, hasInnerCopy = true))
            assertEquals(null, ScreenOnly.promoteFrom(key, hasInnerCopy = false))
        }
        // Other Glance settings are untouched
        assertEquals(null, ScreenOnly.screenOf("glance_height_rows"))
        assertTrue(ScreenOnly.shownWhileEditing("glance_height_rows", ScreenScope.Screen.COVER))
    }
}
