package app.lawnchair.origamitests

import app.lawnchair.dock.DockGesture
import app.lawnchair.dock.DockPassThrough
import app.lawnchair.dock.DockTrigger
import app.lawnchair.dock.DockTriggerGesture
import app.lawnchair.dock.DockTriggerGesture.Out
import app.lawnchair.dock.DockTriggerGesture.PassKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tap pass-through (Alex, build 281: the strip sat over Hark's "Message Hark" box and swallowed
 * taps): which touches on the strip are the dock's (a swipe up, a hold when it's on) and which
 * are replayed in the app underneath (a tap, a long-press, a sideways or downward move).
 * Positions in dp, y down, times in ms.
 */
class OrigamiDockPassThroughTest {

    private fun strip(hold: Boolean = DockGesture.holdToOpen(DockTrigger.BOTTOM, false)) =
        DockTriggerGesture(DockTrigger.BOTTOM, holdToOpen = hold, longPressMs = 400)

    @Test fun holdIsOffOnTheBottomStripByDefaultAndAlwaysOnForHandles() {
        assertEquals(false, DockGesture.holdToOpen(DockTrigger.BOTTOM, false))
        assertEquals(true, DockGesture.holdToOpen(DockTrigger.BOTTOM, true))
        assertEquals(true, DockGesture.holdToOpen(DockTrigger.RIGHT, false))
        assertEquals(true, DockGesture.holdToOpen(DockTrigger.LEFT, false))
        assertEquals(600L, DockGesture.holdMs(DockTrigger.BOTTOM))
        assertEquals(400L, DockGesture.holdMs(DockTrigger.RIGHT))
    }

    @Test fun aQuickTapReachesTheApp() {
        val g = strip()
        g.down(500f, 920f, 0)
        g.move(501f, 919f, 30) // a tap's wobble
        assertEquals(Out.PassThrough(PassKind.TAP, 70), g.up(501f, 919f, 70, 0f))
    }

    @Test fun aStillFingerIsTheAppsLongPressWhenHoldIsOff() {
        val g = strip()
        g.down(500f, 920f, 0)
        assertEquals(Out.None, g.holdCheck(700)) // hold off: never opens
        assertEquals(Out.PassThrough(PassKind.LONG_PRESS, 900), g.up(500f, 920f, 900, 0f))
    }

    @Test fun withHoldOnAReleaseBefore600msIsALongPressAndAfterItOpens() {
        val early = strip(hold = true)
        early.down(500f, 920f, 0)
        assertEquals(Out.None, early.holdCheck(500))
        assertEquals(Out.PassThrough(PassKind.LONG_PRESS, 550), early.up(500f, 920f, 550, 0f))
        val held = strip(hold = true)
        held.down(500f, 920f, 0)
        assertEquals(Out.Hold(600), held.holdCheck(600))
        assertEquals(Out.None, held.up(500f, 920f, 800, 0f)) // the dock's, nothing replayed
        // Under the long-press timeout it's still a tap
        val tap = strip(hold = true)
        tap.down(500f, 920f, 0)
        assertEquals(Out.PassThrough(PassKind.TAP, 300), tap.up(500f, 920f, 300, 0f))
    }

    @Test fun sidewaysOrDownwardMovesAreReplayedAsTheAppsSwipe() {
        val side = strip()
        side.down(500f, 920f, 0)
        assertTrue(side.move(530f, 918f, 40) is Out.Rejected)
        assertEquals(Out.None, side.move(600f, 918f, 120))
        assertEquals(Out.PassThrough(PassKind.STROKE, 160), side.up(620f, 918f, 160, 0f))
        val down = strip()
        down.down(500f, 920f, 0)
        assertTrue(down.move(500f, 930f, 30) is Out.Rejected)
        assertEquals(Out.PassThrough(PassKind.STROKE, 50), down.up(500f, 935f, 50, 0f))
    }

    @Test fun aSwipeUpIsTheDocksEvenWhenItDoesntOpen() {
        val open = strip()
        open.down(500f, 920f, 0)
        assertTrue(open.move(500f, 905f, 30) is Out.RevealStart)
        assertTrue((open.up(500f, 890f, 60, 900f) as Out.End).commit)
        // A short slow swipe up doesn't open, and isn't replayed either
        val short = strip()
        short.down(500f, 920f, 0)
        assertTrue(short.move(500f, 911f, 100) is Out.RevealStart)
        val end = short.up(500f, 911f, 400, 50f) as Out.End
        assertEquals(false, end.commit)
    }

    @Test fun aSystemCancelIsNeverReplayed() {
        val g = strip()
        g.down(500f, 920f, 0)
        assertTrue(g.cancel() is Out.Rejected)
        // The next touch starts clean
        g.down(500f, 920f, 100)
        assertEquals(Out.PassThrough(PassKind.TAP, 50), g.up(500f, 920f, 150, 0f))
    }

    @Test fun replayDurationsReadAsTheSameGesture() {
        assertEquals(40L, DockPassThrough.replayMs(PassKind.TAP, 5, 400))
        assertEquals(120L, DockPassThrough.replayMs(PassKind.TAP, 120, 400))
        assertEquals(300L, DockPassThrough.replayMs(PassKind.TAP, 390, 400)) // never long enough to be a long-press
        assertEquals(550L, DockPassThrough.replayMs(PassKind.LONG_PRESS, 420, 400)) // clearly past the timeout
        assertEquals(3000L, DockPassThrough.replayMs(PassKind.LONG_PRESS, 9000, 400))
        assertEquals(5000L, DockPassThrough.replayMs(PassKind.STROKE, 20000, 400))
    }

    @Test fun longPathsAreThinnedKeepingTheEnds() {
        val pts = (0 until 200).toList()
        val thin = DockPassThrough.thin(pts, 40)
        assertEquals(40, thin.size)
        assertEquals(0, thin.first())
        assertEquals(199, thin.last())
        assertEquals(listOf(1, 2, 3), DockPassThrough.thin(listOf(1, 2, 3), 40))
    }
}
