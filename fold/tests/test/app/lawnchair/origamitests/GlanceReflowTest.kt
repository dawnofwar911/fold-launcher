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
 * width normal / full across the inner screen): nothing is deleted or resized, nothing lands in a
 * Glance row or on another item, items carry to the next page with room, and a size that can't
 * fit moves nothing. Also the inner-screen-only settings (one shared value).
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

    @Test fun aFullPageMovesOnlyWhatIsInTheWayAndCarriesToTheNextPage() {
        // Page 0 full (4x5 icons below a 1-row Glance); a 2-row Glance needs row 1 too
        val page0 = (1 until rows).flatMap { y -> (0 until cols).map { x -> Item(y * 10 + x, 0, x, y, 1, 1) } }
        val page1 = listOf(Item(100, 1, 0, 0, 2, 2))
        val items = page0 + page1
        val reservedNew: (Int) -> Int = { if (it == 0) 2 else 0 }
        val plan = GlanceReflow.plan(items, cols, rows, { if (it == 0) 1 else 0 }, reservedNew, allowShift = true, firstNewScreen = 2)
        val out = after(items, plan, reservedNew)
        // Row 1's icons went to page 1 (beside the widget), the rest of page 0 stayed
        (0 until cols).forEach { x -> assertEquals(1, out.getValue(10 + x).screen) }
        (2 until rows).forEach { y -> (0 until cols).forEach { x -> assertEquals(Item(y * 10 + x, 0, x, y, 1, 1), out.getValue(y * 10 + x)) } }
        assertEquals(Item(100, 1, 0, 0, 2, 2), out.getValue(100))
        assertTrue(plan.newScreens.isEmpty())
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
            assertFalse(ScreenOnly.shownWhileEditing(key, ScreenScope.Screen.COVER))
            // Shown whenever the screens share their settings
            assertTrue(ScreenOnly.shown(key, ScreenScope.UiState(false, ScreenScope.Screen.COVER)))
            assertFalse(ScreenOnly.shown(key, ScreenScope.UiState(true, ScreenScope.Screen.COVER)))
            // The inner screen's old copy wins once
            assertEquals(key + ScreenScope.INNER_SUFFIX, ScreenOnly.promoteFrom(key, hasInnerCopy = true))
            assertEquals(null, ScreenOnly.promoteFrom(key, hasInnerCopy = false))
        }
        // Other Glance settings are untouched
        assertEquals(null, ScreenOnly.screenOf("glance_height_rows"))
        assertTrue(ScreenOnly.shownWhileEditing("glance_height_rows", ScreenScope.Screen.COVER))
    }
}
