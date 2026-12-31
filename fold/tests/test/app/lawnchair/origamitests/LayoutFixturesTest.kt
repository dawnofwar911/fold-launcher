package app.lawnchair.origamitests

import app.lawnchair.origamitests.LayoutFixtures.APP
import app.lawnchair.origamitests.LayoutFixtures.APPWIDGET
import app.lawnchair.origamitests.LayoutFixtures.CUSTOM_APPWIDGET
import app.lawnchair.origamitests.LayoutFixtures.DESKTOP
import app.lawnchair.origamitests.LayoutFixtures.FOLDER
import app.lawnchair.origamitests.LayoutFixtures.HOTSEAT
import app.lawnchair.origamitests.LayoutFixtures.WIDGET_STACK
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The sample home databases (separate-layouts plan, M0) are what they say: loadable as Launcher3
 * would read them (unique ids, every folder / stack child in an existing container, everything on
 * the grid and below the Glance rows, no overlap but the one placed on purpose), anonymised, and
 * shaped like Alex's layout (5 dock icons, 10 folders, a work-profile folder of 13).
 */
class LayoutFixturesTest {

    @Test fun everyFixtureLoads() {
        assertEquals(LayoutFixtures.NAMES.size, LayoutFixtures.all().size)
        LayoutFixtures.all().forEach { assertTrue(it.name, it.items.size > 100) }
    }

    @Test fun idsAreUniqueAndChildrenHaveAContainer() {
        for (f in LayoutFixtures.all()) {
            val ids = f.items.map { it.id }
            assertEquals(f.name, ids.size, ids.toSet().size)
            val byId = f.items.associateBy { it.id }
            for (r in f.items.filter { it.container >= 0 }) {
                val parent = byId[r.container]
                assertTrue("${f.name}: ${r.id} in missing ${r.container}", parent != null)
                assertTrue("${f.name}: ${r.id} in a ${parent!!.itemType}", parent.itemType == FOLDER || parent.itemType == WIDGET_STACK)
                if (parent.itemType == WIDGET_STACK) assertEquals(APPWIDGET, r.itemType)
                if (parent.itemType == FOLDER) assertEquals(APP, r.itemType)
            }
        }
    }

    @Test fun desktopItemsAreOnTheGridBelowTheGlanceAndDontOverlap() {
        for (f in LayoutFixtures.all()) {
            val m = f.multiplier
            val reserved = if (f.glancePlacement == "everyPage") f.glanceRows * m else 0
            val desk = f.items.filter { it.container == DESKTOP }
            for (r in desk) {
                assertTrue("${f.name}: ${r.id} off the grid", r.cellX >= 0 && r.cellY >= 0 && r.cellX + r.spanX <= f.cols * m && r.cellY + r.spanY <= f.rows * m)
                assertTrue("${f.name}: ${r.id} under the Glance", r.cellY >= reserved)
            }
            for (a in desk) for (b in desk) {
                if (a.id >= b.id || a.screen != b.screen) continue
                val overlap = a.cellX < b.cellX + b.spanX && b.cellX < a.cellX + a.spanX &&
                    a.cellY < b.cellY + b.spanY && b.cellY < a.cellY + a.spanY
                if (overlap) assertTrue("${f.name}: ${a.id} and ${b.id} overlap", setOf(a.id, b.id) in f.allowedOverlaps)
            }
            f.allowedOverlaps.forEach { pair -> pair.forEach { id -> assertTrue(f.name, desk.any { it.id == id }) } }
        }
    }

    @Test fun shapedLikeAlexsLayout() {
        val f = LayoutFixtures.load("alex-cover-5x7")
        assertEquals(5 to 7, f.cols to f.rows)
        assertEquals(5, f.items.count { it.container == HOTSEAT })
        val folders = f.items.filter { it.itemType == FOLDER }
        assertEquals(10, folders.size)
        assertEquals(setOf(0, 1), f.items.filter { it.container == DESKTOP }.map { it.screen }.toSet())
        val work = folders.single { folder -> f.items.any { it.container == folder.id && it.profileId != 0 } }
        assertTrue(f.items.filter { it.container == work.id }.all { it.profileId == 10 })
        assertEquals(13, f.items.count { it.container == work.id })
        assertEquals(7, f.items.count { it.itemType == APPWIDGET })
        // Page 2's items start below the Glance rows (Glance on every page, 2 rows)
        assertEquals(2, f.items.filter { it.container == DESKTOP && it.screen == 1 }.minOf { it.cellY })
    }

    @Test fun variantsAddWhatTheySay() {
        val base = LayoutFixtures.load("alex-cover-5x7")
        val fine = LayoutFixtures.load("alex-cover-5x7-fine-x24")
        assertEquals(24, fine.multiplier)
        assertEquals(base.items.size, fine.items.size)
        assertEquals(1, fine.allowedOverlaps.size)
        val stack = LayoutFixtures.load("alex-cover-5x7-widget-stack")
        val s = stack.items.single { it.itemType == WIDGET_STACK }
        assertEquals(listOf(0, 1), stack.items.filter { it.container == s.id }.map { it.rank }.sorted())
        val free = LayoutFixtures.load("alex-cover-5x7-free-glance")
        val g = free.items.single { it.itemType == CUSTOM_APPWIDGET }
        assertEquals(listOf(0, 0, 5, 2), listOf(g.cellX, g.cellY, g.spanX, g.spanY))
    }

    @Test fun anonymised() {
        for (f in LayoutFixtures.all()) for (r in f.items) {
            r.intent?.let { assertTrue("${f.name}: ${r.id} $it", it.contains("component=fixture.app.")) }
            r.appWidgetProvider?.let {
                assertTrue("${f.name}: ${r.id} $it", it.startsWith("fixture.widget.") || it.endsWith("/#custom-widget-glance"))
            }
            r.title?.let { assertTrue("${f.name}: ${r.id} $it", it.matches(Regex("App \\d{3}|Folder [A-Z]"))) }
        }
    }
}
