package app.lawnchair.origamitests

import app.lawnchair.preferences.RevealGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The launcher hidden for a per-screen rebuild on a fold is always shown again (`RevealGate`:
 * first signal or the 1.5 s timeout, once). Build after 29 Dec 2026: home invisible after unfolding.
 */
class RevealGateTest {

    @Test fun revealGateShowsOnceWithElapsed() {
        val gate = RevealGate(1500)
        assertFalse(gate.isHidden)
        assertNull(gate.reveal(10)) // nothing hidden: nothing to show
        gate.hide(1000)
        assertTrue(gate.isHidden)
        assertEquals(240L, gate.reveal(1240))
        assertFalse(gate.isHidden)
        assertNull(gate.reveal(1300)) // the timeout after a signal does nothing
        println("tests: reveal gate once 5 cases")
    }

    @Test fun revealGateTimeout() {
        val gate = RevealGate(1500)
        assertFalse(gate.isOverdue(99_999)) // never hidden
        gate.hide(1000)
        assertFalse(gate.isOverdue(2499))
        assertTrue(gate.isOverdue(2500))
        assertEquals(1500L, gate.reveal(2500))
        assertFalse(gate.isOverdue(10_000))
        println("tests: reveal gate timeout 5 cases")
    }

    @Test fun revealGateSecondHideRestartsClock() {
        val gate = RevealGate(1500)
        gate.hide(1000)
        gate.hide(2000)
        assertFalse(gate.isOverdue(3000))
        assertEquals(100L, gate.reveal(2100))
        // A clock that went backwards never reports a negative time
        gate.hide(5000)
        assertEquals(0L, gate.reveal(4000))
        println("tests: reveal gate re-hide 3 cases")
    }
}
