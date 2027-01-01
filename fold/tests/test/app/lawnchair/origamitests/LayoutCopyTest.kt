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
 * stack children pointing at their parent's copy, the checks pass, and a broken copy is caught.
 *
 * Since 1 Jan 16:15 (like One UI): the fresh start ([LayoutCopy.freshStart], the default inner
 * view: the dock only, as its own items) and independent widgets (every real widget of a copy is
 * marked for its own new id; the launcher-drawn Glance keeps its own; none stays shared).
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

    @Test fun freshStartCopiesOnlyTheDock() {
        for (f in LayoutFixtures.all()) {
            val cover = rows(f)
            val maxId = cover.maxOf { it.id }
            val plan = LayoutCopy.freshStart(cover, maxId + 1)
            val dock = cover.filter { it.container == LayoutCopy.CONTAINER_HOTSEAT }
            val dockIds = dock.map { it.id }.toSet()
            val inside = cover.filter { it.container in dockIds }
            assertEquals(f.name, dock.size + inside.size, plan.rows.size)
            assertEquals(f.name, plan.rows.size, plan.source.size)
            // no pages, no widgets: an empty first page
            assertTrue(f.name, plan.rows.none { it.container == LayoutCopy.CONTAINER_DESKTOP })
            assertTrue(f.name, plan.rows.none { it.itemType == LayoutFixtures.APPWIDGET || it.itemType == LayoutFixtures.WIDGET_STACK })
            assertEquals(f.name, listOf(0), plan.screenOrder)
            // new ids above every cover id; dock places as on the cover; folder contents follow
            assertTrue(f.name, plan.rows.all { it.id > maxId })
            plan.source.forEachIndexed { i, c ->
                val n = plan.rows[i]
                if (c.container == LayoutCopy.CONTAINER_HOTSEAT) assertEquals(f.name, c, n.copy(id = c.id))
                if (c.container >= 0) assertEquals(f.name, plan.idMap.getValue(c.container), n.container)
            }
            // the same check the write runs passes on it
            val cols = f.cols * f.multiplier
            assertEquals(f.name, emptyList<String>(), LayoutCopy.check(plan.source, plan.rows, plan, cols, cols * 2, f.rows * f.multiplier))
        }
    }

    @Test fun freshStartKeepsDockFoldersWithTheirApps() {
        val cover = listOf(
            LayoutCopy.Row(1, LayoutCopy.CONTAINER_HOTSEAT, 0, 0, 0),
            LayoutCopy.Row(2, LayoutCopy.CONTAINER_HOTSEAT, 1, 1, 0, itemType = LayoutFixtures.FOLDER),
            LayoutCopy.Row(3, 2, 0, 0, 0), // in the dock folder
            LayoutCopy.Row(4, 2, 0, 1, 0),
            LayoutCopy.Row(5, LayoutCopy.CONTAINER_DESKTOP, 0, 0, 0, itemType = LayoutFixtures.FOLDER),
            LayoutCopy.Row(6, 5, 0, 0, 0), // in a desktop folder: not copied
            LayoutCopy.Row(7, LayoutCopy.CONTAINER_DESKTOP, 1, 0, 0, 4, 2, LayoutFixtures.APPWIDGET),
        )
        val plan = LayoutCopy.freshStart(cover, 100)
        assertEquals(listOf(1, 2, 3, 4), plan.source.map { it.id })
        assertEquals(listOf(100, 101, 102, 103), plan.rows.map { it.id })
        assertEquals(101, plan.rows[2].container)
        assertEquals(101, plan.rows[3].container)
        assertTrue(LayoutCopy.widgetsToRebind(plan.source).isEmpty())
    }

    @Test fun anEmptyDockStartsEmpty() {
        val cover = listOf(LayoutCopy.Row(1, LayoutCopy.CONTAINER_DESKTOP, 0, 0, 0))
        val plan = LayoutCopy.freshStart(cover, 2)
        assertTrue(plan.rows.isEmpty())
        assertEquals(listOf(0), plan.screenOrder)
        assertEquals(emptyList<String>(), LayoutCopy.check(plan.source, plan.rows, plan, 5, 10, 6))
    }

    @Test fun aCopyGivesEveryWidgetItsOwnId() {
        for (f in LayoutFixtures.all()) {
            val cover = rows(f)
            val plan = LayoutCopy.plan(cover, f.cols * f.multiplier, cover.maxOf { it.id } + 1, emptyList())
            val rebind = LayoutCopy.widgetsToRebind(plan.source).toSet()
            // every real widget, stack children included; never the launcher-drawn Glance
            assertEquals(f.name, f.items.filter { it.itemType == LayoutFixtures.APPWIDGET }.map { it.id }.toSet(), rebind)
            assertTrue(f.name, f.items.none { it.itemType == LayoutFixtures.CUSTOM_APPWIDGET && it.id in rebind })
            // the write gives each a new id: nothing is shared with the cover afterwards
            val coverIds = f.items.filter { it.itemType == LayoutFixtures.APPWIDGET }.map { it.appWidgetId }
            var next = (coverIds.maxOrNull() ?: 0) + 1000
            val innerIds = f.items.filter { it.itemType == LayoutFixtures.APPWIDGET }.map { next++ }
            assertTrue(f.name, app.lawnchair.layouts.IndependentWidgets.sharedIds(coverIds, innerIds).isEmpty())
            // the old linked copy (M3) would have been caught
            if (coverIds.any { it > 0 }) {
                assertTrue(f.name, app.lawnchair.layouts.IndependentWidgets.sharedIds(coverIds, coverIds).isNotEmpty())
            }
        }
    }
}
