package app.lawnchair.origamitests

import app.lawnchair.shizuku.ShizukuHint
import app.lawnchair.shizuku.ShizukuHint.Kind
import app.lawnchair.shizuku.ShizukuRebind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Shizuku dropping on Alex's Fold (wireless debugging): rebinding and the one Settings line. */
class ShizukuRebindTest {

    @Test fun triesBackOffThenStop() {
        val r = ShizukuRebind()
        val delays = generateSequence { r.nextDelay() }.toList()
        assertEquals(ShizukuRebind.MAX_ATTEMPTS, delays.size)
        assertEquals(ShizukuRebind.DELAYS_MS.toList(), delays)
        assertTrue(delays.zipWithNext().all { (a, b) -> b >= a })
        assertNull(r.nextDelay())
    }

    @Test fun givingUpIsSaidOnce() {
        val r = ShizukuRebind()
        assertFalse(r.takeGaveUp())
        repeat(ShizukuRebind.MAX_ATTEMPTS) { r.nextDelay() }
        assertTrue(r.takeGaveUp())
        assertFalse(r.takeGaveUp())
    }

    @Test fun shizukuComingBackOrAConnectStartsAgain() {
        val r = ShizukuRebind()
        repeat(ShizukuRebind.MAX_ATTEMPTS) { r.nextDelay() }
        r.reset()
        assertEquals(ShizukuRebind.DELAYS_MS[0], r.nextDelay())
        r.onConnected()
        assertEquals(0, r.attempts)
        assertEquals(ShizukuRebind.DELAYS_MS[0], r.nextDelay())
    }

    @Test fun glassHintOnlyWhileCaptureIsOn() {
        assertEquals(Kind.NONE, ShizukuHint.forGlass(captureOn = false, running = false, permission = false))
        assertEquals(Kind.NOT_RUNNING, ShizukuHint.forGlass(captureOn = true, running = false, permission = false))
        assertEquals(Kind.NO_PERMISSION, ShizukuHint.forGlass(captureOn = true, running = true, permission = false))
        assertEquals(Kind.NONE, ShizukuHint.forGlass(captureOn = true, running = true, permission = true))
    }

    @Test fun dockHintOnlyWhileTheDockSplitsWithShizuku() {
        assertEquals(Kind.NONE, ShizukuHint.forDock(dockOn = false, shellSplitOn = true, running = false, permission = false))
        assertEquals(Kind.NONE, ShizukuHint.forDock(dockOn = true, shellSplitOn = false, running = false, permission = false))
        assertEquals(Kind.NOT_RUNNING, ShizukuHint.forDock(dockOn = true, shellSplitOn = true, running = false, permission = true))
        assertEquals(Kind.NONE, ShizukuHint.forDock(dockOn = true, shellSplitOn = true, running = true, permission = true))
    }
}
