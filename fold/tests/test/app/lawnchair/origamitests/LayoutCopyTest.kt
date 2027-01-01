package app.lawnchair.origamitests

import app.lawnchair.layouts.LayoutCopy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Separate layouts M3, the copy that becomes the inner screen's own layout ([LayoutCopy]): on
 * the four sample databases (Alex's cover layout, fine grid x24, a widget stack, a free Glance),
 * every row copied once with a new id, pages 0+1 -> inner 0 and 2+3 -> inner 1 on the wide grid
 * (the right page moved right by the cover's columns), dock rows unchanged, folder and widget
 * stack children pointing at their parent's copy, widget ids kept (linked), the checks pass, and
 * a broken copy is caught.
 */
class LayoutCopyTest {

    private fun rows(f: LayoutFixtures.Fixture) = f.items.map {
        LayoutCopy.Row(it.id, it.container, it.screen, it.cellX, it.cellY, it.spanX, it.spanY, it.itemType)
    }

    @Test fun pairsPagesOntoTheWidePage() {
        assertEquals(0, LayoutCopy.innerPage(0))
        assertEquals(0, LayoutCopy.innerPage(1))
        assertEquals(1, LayoutCopy.innerPage(2))
        assertEquals(1, LayoutCopy.innerPage(3))
        assertEquals(2, LayoutCopy.innerPage(4)) // an unpaired last page fills the left half
        assertEquals(0, LayoutCopy.xOffset(0, 5))
        assertEquals(5, LayoutCopy.xOffset(1, 5))
        assertEquals(120, LayoutCopy.xOffset(3, 120)) // fine grid x24: sub-cells
    }

    @Test fun everySampleCopiesExactly() {
        for (f in LayoutFixtures.all()) {
            val cols = f.cols * f.multiplier
            val gridRows = f.rows * f.multiplier
            val cover = rows(f)
            val maxId = cover.maxOf { it.id }
            val plan = LayoutCopy.plan(cover, cols, maxId + 1, emptyList())

            assertEquals(f.name, cover.size, plan.rows.size)
            // new ids, all above every cover id, unique
            assertTrue(f.name, plan.rows.all { it.id > maxId })
            assertEquals(f.name, plan.rows.size, plan.rows.map { it.id }.toSet().size)

            cover.forEachIndexed { i, c ->
                val n = plan.rows[i]
                assertEquals(f.name, plan.idMap.getValue(c.id), n.id)
                assertEquals(c.spanX to c.spanY, n.spanX to n.spanY)
                assertEquals(c.y, n.y)
                assertEquals(c.itemType, n.itemType)
                when {
                    c.container == LayoutCopy.CONTAINER_DESKTOP -> {
                        assertEquals("${f.name} ${c.id}", c.screen / 2, n.screen)
                        assertEquals("${f.name} ${c.id}", c.x + (c.screen % 2) * cols, n.x)
                    }
                    c.container == LayoutCopy.CONTAINER_HOTSEAT -> assertEquals(c, n.copy(id = c.id))
                    c.container >= 0 -> assertEquals("${f.name} ${c.id} follows its parent", plan.idMap.getValue(c.container), n.container)
                }
            }
            // the checks pass on an exact copy
            assertEquals(f.name, emptyList<String>(), LayoutCopy.check(cover, plan.rows, plan, cols, cols * 2, gridRows))
            // the wide grid holds everything, nothing overlaps that didn't before
            val mapped = f.allowedOverlaps.map { p -> p.map { plan.idMap.getValue(it) }.sorted().let { it[0] to it[1] } }.toSet()
            assertTrue(f.name, (LayoutCopy.overlaps(plan.rows) - mapped).isEmpty())
            // pages in order, each pair once
            val pages = cover.filter { it.container == LayoutCopy.CONTAINER_DESKTOP }.map { it.screen / 2 }.toSortedSet().toList()
            assertEquals(f.name, pages, plan.screenOrder)
        }
    }

    @Test fun widgetStackChildrenAreRemapped() {
        val f = LayoutFixtures.load("alex-cover-5x7-widget-stack")
        val cover = rows(f)
        val plan = LayoutCopy.plan(cover, f.cols * f.multiplier, cover.maxOf { it.id } + 1, emptyList())
        val stacks = cover.filter { it.itemType == LayoutFixtures.WIDGET_STACK }.map { it.id }
        assertTrue(stacks.isNotEmpty())
        val children = plan.rows.filter { r -> stacks.any { plan.idMap[it] == r.container } }
        assertEquals(cover.count { it.container in stacks }, children.size)
    }

    @Test fun pageOrderFollowsTheCoversOrder() {
        val cover = listOf(
            LayoutCopy.Row(1, LayoutCopy.CONTAINER_DESKTOP, 2, 0, 0),
            LayoutCopy.Row(2, LayoutCopy.CONTAINER_DESKTOP, 0, 0, 0),
            LayoutCopy.Row(3, LayoutCopy.CONTAINER_DESKTOP, 5, 0, 0),
        )
        assertEquals(listOf(1, 0, 2), LayoutCopy.screenOrder(cover, listOf(3, 2, 0, 1)))
    }

    @Test fun aBrokenCopyIsCaught() {
        val f = LayoutFixtures.load("alex-cover-5x7")
        val cols = f.cols * f.multiplier
        val cover = rows(f)
        val plan = LayoutCopy.plan(cover, cols, cover.maxOf { it.id } + 1, emptyList())
        // one item missing
        assertTrue(LayoutCopy.check(cover, plan.rows.drop(1), plan, cols, cols * 2, f.rows).isNotEmpty())
        // one desktop item moved onto another
        val desk = plan.rows.filter { it.container == LayoutCopy.CONTAINER_DESKTOP }
        val a = desk[0]
        val b = desk.first { it.id != a.id && it.screen == a.screen }
        val moved = plan.rows.map { if (it.id == b.id) it.copy(x = a.x, y = a.y) else it }
        assertTrue(LayoutCopy.check(cover, moved, plan, cols, cols * 2, f.rows).isNotEmpty())
        // a copy on the cover's grid (not widened) puts the right pages off it
        assertTrue(LayoutCopy.check(cover, plan.rows, plan, cols, cols, f.rows).isNotEmpty())
    }
}
