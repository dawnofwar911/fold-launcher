package app.lawnchair.origamitests

import app.lawnchair.foldmotion.HomeHolds
import app.lawnchair.foldmotion.HomeHolds.Exit
import app.lawnchair.foldmotion.HomeHolds.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every hold on home has a limit and is let go on every way out, exactly once ([HomeHolds]).
 * Build 285 (Alex, 22:01): "closed an app, then widgets and the notifications hadn't loaded".
 */
class HomeHoldsTest {

    private var now = 1_000L
    private val holds = HomeHolds { now }

    private class Counter {
        var n = 0
        val release: () -> Unit = { n++ }
    }

    @Test fun aHoldIsLetGoOnceWhenItsOwnEndComes() {
        val c = Counter()
        val id = holds.begin(Kind.FRAMES, owner = 7, maxMs = 400) { c.release() }
        now += 60
        val r = holds.end(id, Exit.DONE)
        assertEquals(1, c.n)
        assertEquals(60L, r!!.heldMs)
        assertEquals(Exit.DONE, r.exit)
        // A second end (another release path) does nothing
        assertNull(holds.end(id, Exit.CANCEL))
        assertEquals(1, c.n)
        assertTrue(holds.active().isEmpty())
    }

    @Test fun everyExitPathLetsTheHoldGo() {
        for (exit in Exit.values()) {
            val c = Counter()
            val id = holds.begin(Kind.WIDGET_UPDATES, owner = 3, maxMs = 2000) { c.release() }
            val r = holds.end(id, exit)
            assertEquals("$exit", 1, c.n)
            assertEquals(exit, r!!.exit)
        }
        assertTrue(holds.active().isEmpty())
    }

    @Test fun aHoldNobodyLetsGoIsLetGoByItsLimit() {
        val c = Counter()
        holds.begin(Kind.HIDDEN, owner = 1, maxMs = 500) { c.release() }
        now += 499
        assertTrue(holds.sweep().isEmpty())
        assertEquals(0, c.n)
        now += 1
        val swept = holds.sweep()
        assertEquals(1, swept.size)
        assertEquals(Exit.TIMEOUT, swept[0].exit)
        assertEquals(1, c.n)
        // Nothing left to time out
        now += 10_000
        assertTrue(holds.sweep().isEmpty())
        assertEquals(1, c.n)
    }

    @Test fun aDestroyedLauncherLetsGoEverythingItHolds_andNothingElse() {
        val mine = Counter()
        val other = Counter()
        holds.begin(Kind.FRAMES, owner = 11, maxMs = 400) { mine.release() }
        holds.begin(Kind.HIDDEN, owner = 11, maxMs = 300) { mine.release() }
        holds.begin(Kind.WIDGET_UPDATES, owner = 11, maxMs = 2000) { mine.release() }
        holds.begin(Kind.WIDGET_UPDATES, owner = 22, maxMs = 2000) { other.release() }
        val let = holds.endOwner(11, Exit.DESTROY)
        assertEquals(3, let.size)
        assertTrue(let.all { it.exit == Exit.DESTROY })
        assertEquals(3, mine.n)
        assertEquals(0, other.n)
        assertEquals(1, holds.active().size)
    }

    @Test fun pauseStopCancelSkipAndConfigChangeLetGoTheOwnersHolds() {
        for (exit in listOf(Exit.PAUSE, Exit.STOP, Exit.CANCEL, Exit.SKIP, Exit.CONFIG)) {
            val c = Counter()
            holds.begin(Kind.FRAMES, owner = 5, maxMs = 400) { c.release() }
            holds.begin(Kind.WIDGET_UPDATES, owner = 5, maxMs = 2000) { c.release() }
            assertEquals("$exit", 2, holds.endOwner(5, exit).size)
            assertEquals("$exit", 2, c.n)
        }
        assertTrue(holds.active().isEmpty())
    }

    @Test fun aReleaseThatCallsEndAgainRunsOnce() {
        // FoldMotion: the hold's release path itself ends the hold (releaseBindHold -> end)
        var n = 0
        var id = 0L
        id = holds.begin(Kind.FRAMES, owner = 1, maxMs = 400) {
            n++
            holds.end(id, Exit.DONE)
        }
        holds.endAll(Exit.WATCHDOG)
        assertEquals(1, n)
        assertFalse(holds.isActive(id))
    }

    @Test fun aReleaseThatThrowsStillLetsTheHoldGo() {
        val id = holds.begin(Kind.FRAMES, owner = 1, maxMs = 400) { throw IllegalStateException("view gone") }
        val r = holds.end(id, Exit.DESTROY)
        assertTrue(r!!.failed)
        assertFalse(holds.isActive(id))
    }

    @Test fun theWatchdogSeesHoldsOnTooLongAndLetsThemGo() {
        val c = Counter()
        holds.begin(Kind.WIDGET_UPDATES, owner = 9, maxMs = 5000) { c.release() }
        now += 2100
        assertEquals(1, holds.olderThan(2000).size)
        assertTrue(holds.describe().contains("widget updates held for the unfold (2100 ms"))
        assertEquals(1, holds.endAll(Exit.WATCHDOG).size)
        assertEquals(1, c.n)
        assertEquals("none", holds.describe())
    }

    @Test fun aHoldNeverHasALimitBelowOneMs() {
        val c = Counter()
        holds.begin(Kind.FRAMES, owner = 1, maxMs = 0) { c.release() }
        assertTrue(holds.sweep().isEmpty())
        now += 1
        assertEquals(1, holds.sweep().size)
    }
}
