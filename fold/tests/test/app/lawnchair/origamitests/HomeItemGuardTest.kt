package app.lawnchair.origamitests

import app.lawnchair.diy.HomeItemGuard
import app.lawnchair.diy.HomeItemGuard.Counts
import app.lawnchair.diy.HomeItemGuard.Expect
import app.lawnchair.diy.HomeItemGuard.Place
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The home item-count guard (separate-layouts plan, M0; `HomeItemGuard`): a bulk write that would
 * leave fewer home items of any type than it may is refused (rolled back) and logged; moves,
 * adds, a whole backup put back and a deliberate replace pass. Run on the sample databases.
 */
class HomeItemGuardTest {

    private fun counts(rows: List<LayoutFixtures.Row>) = Counts.of(rows.map { it.itemType to it.container })

    @Test fun countsTheFixtureByTypeAndPlace() {
        val f = LayoutFixtures.load("alex-cover-5x7")
        val c = counts(f.items)
        assertEquals(f.items.size, c.total)
        assertEquals(10, c.ofType(LayoutFixtures.FOLDER))
        assertEquals(7, c.ofType(LayoutFixtures.APPWIDGET))
        assertEquals(5, c.rows[LayoutFixtures.APP to Place.DOCK])
        assertTrue(c.summary(), c.summary().startsWith("${f.items.size} rows: app "))
    }

    @Test fun movesPass() {
        for (f in LayoutFixtures.all()) {
            val before = counts(f.items)
            // Every desktop item to another page and spot: same rows, same types
            val moved = f.items.map { if (it.container == LayoutFixtures.DESKTOP) it.copy(screen = it.screen + 1, cellY = it.cellY + 1) else it }
            val v = HomeItemGuard.check("Glance reflow", "favorites", before, counts(moved), Expect.Same)
            assertTrue(v.line, v.ok)
            assertTrue(v.line, v.line.contains(": ok"))
        }
    }

    @Test fun aLostWidgetIsRefusedWhateverTheBatch() {
        val f = LayoutFixtures.load("alex-cover-5x7-fine-x24")
        val before = counts(f.items)
        val overlapping = f.allowedOverlaps.single()
        val lost = f.items.filterNot { it.itemType == LayoutFixtures.APPWIDGET && it.id in overlapping }
        for (expect in listOf(Expect.Same, Expect.NoLoss)) {
            val v = HomeItemGuard.check("fine grid to x1", "favorites", before, counts(lost), expect)
            assertFalse(v.line, v.ok)
            assertTrue(v.line, v.line.contains("refused, rolled back, nothing changed: widget 7 -> 6"))
        }
    }

    @Test fun aLostFolderChildIsRefused() {
        val f = LayoutFixtures.load("alex-cover-5x7")
        val child = f.items.first { it.container >= 0 }
        val v = HomeItemGuard.check("pile-up recovery", "favorites", counts(f.items), counts(f.items - child), Expect.Same)
        assertFalse(v.line, v.ok)
    }

    @Test fun movesOnlyRefusesNewRowsToo() {
        val f = LayoutFixtures.load("alex-cover-5x7")
        val extra = f.items + f.items.first().copy(id = 9999)
        assertFalse(HomeItemGuard.check("Glance reflow", "favorites", counts(f.items), counts(extra), Expect.Same).ok)
        assertTrue(HomeItemGuard.check("Glance placement", "favorites", counts(f.items), counts(extra), Expect.NoLoss).ok)
    }

    @Test fun aRestoreMustArriveWhole() {
        val now = LayoutFixtures.load("alex-cover-5x7")
        val backup = LayoutFixtures.load("alex-cover-5x7-widget-stack")
        val ok = HomeItemGuard.check("restore layout backup", "favorites", counts(now.items), counts(backup.items), Expect.Exactly(backup.items.size))
        assertTrue(ok.line, ok.ok)
        val short = HomeItemGuard.check("restore layout backup", "favorites", counts(now.items), counts(backup.items.drop(3)), Expect.Exactly(backup.items.size))
        assertFalse(short.line, short.ok)
        assertTrue(short.line, short.line.contains("${backup.items.size - 3} rows written of ${backup.items.size}"))
    }

    @Test fun aReplaceWithItsOwnUndoIsLoggedNotRefused() {
        val f = LayoutFixtures.load("alex-cover-5x7")
        val v = HomeItemGuard.check("import layout", "favorites", counts(f.items), counts(f.items.take(20)), Expect.Replace)
        assertTrue(v.line, v.ok)
        assertTrue(v.line, v.line.contains("fewer:"))
    }

    @Test fun places() {
        assertEquals(Place.DESKTOP, HomeItemGuard.placeOf(-100))
        assertEquals(Place.DOCK, HomeItemGuard.placeOf(-101))
        assertEquals(Place.INSIDE, HomeItemGuard.placeOf(42))
        assertEquals(Place.OTHER, HomeItemGuard.placeOf(-103))
    }
}
