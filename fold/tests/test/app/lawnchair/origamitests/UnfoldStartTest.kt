package app.lawnchair.origamitests

import app.lawnchair.foldmotion.UnfoldStart
import app.lawnchair.foldmotion.UnfoldStart.Action
import app.lawnchair.foldmotion.UnfoldStart.Wait
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * When a posed unfold starts ([UnfoldStart]). Alex, build 278: "it seems to suck in briefly and
 * then does the animation": the 19:21 log held the still pose 222-261 ms after it was first drawn
 * (display settle +140 ms, glass blur wait, reload / widget waits) before the motion began.
 */
class UnfoldStartTest {

    @Test fun readyWithTheDisplayOnStartsOnThisFrame() {
        assertEquals(Action.START, UnfoldStart.decide(Wait.NONE, displayVisible = true, hiddenForMs = null, hideSpent = false))
    }

    @Test fun framesThatCantBeSeenKeepThePoseAndDontCount() {
        // Display not on yet: the pose may wait as long as it likes, nothing of it shows
        assertEquals(Action.HOLD_INVISIBLE, UnfoldStart.decide(Wait.NONE, displayVisible = false, hiddenForMs = null, hideSpent = false))
        assertEquals(Action.HOLD_INVISIBLE, UnfoldStart.decide(Wait.REBIND, displayVisible = false, hiddenForMs = null, hideSpent = false))
        // Home's window not shown yet
        assertEquals(Action.HOLD_INVISIBLE, UnfoldStart.decide(Wait.INVISIBLE, displayVisible = true, hiddenForMs = null, hideSpent = false))
        // Unseen frames don't use the hide budget
        assertEquals(Action.HOLD_INVISIBLE, UnfoldStart.decide(Wait.OTHER, displayVisible = false, hiddenForMs = 5000, hideSpent = true))
    }

    @Test fun displayStates() {
        assertTrue(UnfoldStart.displayVisible(UnfoldStart.STATE_ON))
        assertTrue(UnfoldStart.displayVisible(UnfoldStart.STATE_VR))
        assertTrue(UnfoldStart.displayVisible(UnfoldStart.STATE_ON_SUSPEND))
        assertFalse(UnfoldStart.displayVisible(UnfoldStart.STATE_OFF))
        assertFalse(UnfoldStart.displayVisible(UnfoldStart.STATE_DOZE))
        assertFalse(UnfoldStart.displayVisible(UnfoldStart.STATE_DOZE_SUSPEND))
        // Can't be read: start immediately on the first inner frame
        assertTrue(UnfoldStart.displayVisible(null))
        assertTrue(UnfoldStart.displayVisible(UnfoldStart.STATE_UNKNOWN))
    }

    @Test fun aRebindInFlightHidesHomeInsteadOfShowingItStillThenOverlaps() {
        assertEquals(Action.HIDE, UnfoldStart.decide(Wait.REBIND, true, hiddenForMs = null, hideSpent = false))
        assertEquals(Action.HIDE, UnfoldStart.decide(Wait.REBIND, true, hiddenForMs = UnfoldStart.HIDE_MAX_MS - 1, hideSpent = false))
        assertEquals(Action.START_OVERLAPPED, UnfoldStart.decide(Wait.REBIND, true, hiddenForMs = UnfoldStart.HIDE_MAX_MS, hideSpent = false))
        // Budget used up earlier this unfold (e.g. hidden before it could be posed)
        assertEquals(Action.START_OVERLAPPED, UnfoldStart.decide(Wait.REBIND, true, hiddenForMs = null, hideSpent = true))
        // Once it lands, the hidden home starts at once
        assertEquals(Action.START, UnfoldStart.decide(Wait.NONE, true, hiddenForMs = 120, hideSpent = false))
    }

    @Test fun anyOtherWaitWithTheDisplayOnHidesThenDropsToRestNeverHeldVisible() {
        assertEquals(Action.HIDE, UnfoldStart.decide(Wait.OTHER, true, hiddenForMs = 0, hideSpent = false))
        assertEquals(Action.DROP, UnfoldStart.decide(Wait.OTHER, true, hiddenForMs = UnfoldStart.HIDE_MAX_MS, hideSpent = false))
        assertEquals(Action.DROP, UnfoldStart.decide(Wait.OTHER, true, hiddenForMs = null, hideSpent = true))
        assertEquals(300L, UnfoldStart.HIDE_MAX_MS)
    }

    @Test fun noVisibleOutcomeHoldsAStillPose() {
        // Every combination with the display on either starts, hides, or drops: never "keep posed, shown"
        for (wait in Wait.values()) for (hidden in listOf(null, 0L, 299L, 300L, 1000L)) for (spent in listOf(false, true)) {
            val a = UnfoldStart.decide(wait, true, hidden, spent)
            if (wait == Wait.INVISIBLE) {
                assertEquals(Action.HOLD_INVISIBLE, a)
            } else {
                assertTrue("$wait $hidden $spent -> $a", a != Action.HOLD_INVISIBLE)
            }
        }
        assertEquals(1, UnfoldStart.VISIBLE_POSE_MAX_FRAMES)
    }

    @Test fun theClockGetsOneFrameOfHeadStartSoTheNextFrameMoves() {
        assertEquals(8.333f / 750f, UnfoldStart.headStartFraction(120f, 750), 1e-4f)
        assertEquals(16.667f / 750f, UnfoldStart.headStartFraction(60f, 750), 1e-4f)
        // Unknown / odd rates: 60 Hz
        assertEquals(16.667f / 750f, UnfoldStart.headStartFraction(null, 750), 1e-4f)
        assertEquals(16.667f / 750f, UnfoldStart.headStartFraction(0f, 750), 1e-4f)
        assertEquals(16.667f / 750f, UnfoldStart.headStartFraction(Float.NaN, 750), 1e-4f)
        // Slow debug option (5x): a smaller fraction, same frame
        assertEquals(8.333f / 3750f, UnfoldStart.headStartFraction(120f, 3750), 1e-5f)
        assertEquals(0f, UnfoldStart.headStartFraction(120f, 0), 0f)
    }

    @Test fun theHoldLineSaysHowLongTheStillPoseWasSeen() {
        val line = UnfoldStart.holdLine(
            firstVisibleAt = 1000,
            visibleFrames = 1,
            startAt = 1000,
            invisibleFrames = 3,
            hiddenFrames = 0,
            reasons = listOf("unseen: inner display not fully on (state 1)"),
        )
        assertTrue(line, line.startsWith("unfold: visible posed hold 0 ms (frames 1) before motion;"))
        assertTrue(line, line.contains("posed unseen (display off / window not shown) 3 frames, hidden 0 frames"))
        assertTrue(line, line.endsWith("held for: unseen: inner display not fully on (state 1)"))
        assertFalse(line, line.contains("OVER"))
        val over = UnfoldStart.holdLine(1000, 30, 1250, 0, 0, emptyList())
        assertTrue(over, over.startsWith("unfold: visible posed hold 250 ms (frames 30) before motion OVER (max 1);"))
        assertTrue(over, over.endsWith("held for: none"))
    }
}
