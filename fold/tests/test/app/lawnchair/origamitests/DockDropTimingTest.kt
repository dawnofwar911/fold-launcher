package app.lawnchair.origamitests

import app.lawnchair.dock.DockDropPid
import app.lawnchair.dock.DockDropTiming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Origami Dock's drop timing (build 390, "could be slightly quicker"): SystemUI's pid read at the
 * drop stands in only while fresh (`DockDropPid`), and the "timing:" log line adds up its parts
 * (`DockDropTiming`).
 */
class DockDropTimingTest {
    @Test fun thePidReadAtTheDropStandsInOnlyWhileFresh() {
        assertTrue(DockDropPid.usable(startedAt = 1000, now = 1150, gapEndedAt = 0))
        assertTrue(DockDropPid.usable(startedAt = 1000, now = 1000 + DockDropPid.MAX_AGE_MS, gapEndedAt = 0))
        assertFalse(DockDropPid.usable(startedAt = 1000, now = 1001 + DockDropPid.MAX_AGE_MS, gapEndedAt = 0))
        // a wait for the gap between WMShell calls ended after it: read again
        assertFalse(DockDropPid.usable(startedAt = 1000, now = 1100, gapEndedAt = 1050))
        assertTrue(DockDropPid.usable(startedAt = 1060, now = 1100, gapEndedAt = 1050))
        assertFalse(DockDropPid.usable(startedAt = 0, now = 100, gapEndedAt = 0))
    }

    @Test fun theTimingLineAddsUpAndNeverGoesNegative() {
        val t = DockDropTiming(startedAt = 1000)
        t.add(DockDropTiming.LIST, 2)
        t.add(DockDropTiming.DECISION, 3)
        t.add(DockDropTiming.PID, 100)
        t.add(DockDropTiming.SHELL, 200)
        t.add(DockDropTiming.SETTLE, 600)
        t.add(DockDropTiming.PID, 10)
        t.note("list from the drag, 116 ms old")
        val line = t.line(now = 2000)
        assertTrue(line, line.startsWith("timing: 1000 ms = list 2 + decision 3 + pid 110 + shell call 200 + settle 600 + other 85 ms"))
        assertTrue(line, line.endsWith("(list from the drag, 116 ms old)"))
        assertEquals(110L, t.ms(DockDropTiming.PID))
        // never negative
        val neg = DockDropTiming(startedAt = 1000)
        neg.add(DockDropTiming.SHELL, 500)
        neg.add(DockDropTiming.GAP, -5)
        assertTrue(neg.line(now = 1200).contains("other 0"))
        assertEquals(0L, neg.ms(DockDropTiming.GAP))
    }
}
