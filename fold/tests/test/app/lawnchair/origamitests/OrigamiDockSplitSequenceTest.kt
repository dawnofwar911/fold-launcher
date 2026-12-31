package app.lawnchair.origamitests

import app.lawnchair.dock.DockForegroundRules
import app.lawnchair.dock.DockRect
import app.lawnchair.dock.DockSplitCheck
import app.lawnchair.dock.DockSplitMethod
import app.lawnchair.dock.DockSplitOutcome
import app.lawnchair.dock.DockSplitPlan
import app.lawnchair.dock.DockSplitSequence
import app.lawnchair.dock.DockSplitWatch
import app.lawnchair.dock.DockWindowBox
import app.lawnchair.dock.DockWindowsResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Origami Dock build 293 (Alex on 292: "behaviour is not quite there yet" and a SystemUI restart):
 * the split detector on the window lists build 292 logged, the settle-before-deciding watch, and
 * the one-try-at-a-time sequence (no cascade, no WMShell or toggle while a split is up, cancel
 * when the user moves on).
 */
class OrigamiDockSplitSequenceTest {

    // Fold8 Ultra inner screen, build 292 report: 2256 × 2504 px
    private val w = 2256
    private val h = 2504

    private fun app(l: Int, t: Int, r: Int, b: Int) = DockWindowBox(DockForegroundRules.WINDOW_APPLICATION, DockRect(l, t, r, b))
    private fun divider(l: Int, t: Int, r: Int, b: Int) = DockWindowBox(DockForegroundRules.WINDOW_SPLIT_DIVIDER, DockRect(l, t, r, b))
    private fun read(vararg boxes: DockWindowBox) = DockSplitCheck.result(boxes.toList(), w, h)

    // ---- the detector, on build 292's own readings ----

    @Test fun topBottomSplitIsASplit() {
        // 23:07:09 "pop-up check: FULL_SCREEN, 2 app windows [0,0][2256,1244] [0,1260][2256,2504]": a real split
        assertEquals(DockWindowsResult.SPLIT, read(app(0, 0, w, 1244), app(0, 1260, w, h)))
        assertEquals("top | bottom", DockSplitCheck.orientation(listOf(app(0, 0, w, 1244), app(0, 1260, w, h)), w, h))
        // either order
        assertEquals(DockWindowsResult.SPLIT, read(app(0, 1260, w, h), app(0, 0, w, 1244)))
    }

    @Test fun leftRightSplitIsASplit() {
        assertEquals(DockWindowsResult.SPLIT, read(app(0, 0, 1120, h), app(1136, 0, w, h)))
        assertEquals("left | right", DockSplitCheck.orientation(listOf(app(0, 0, 1120, h), app(1136, 0, w, h)), w, h))
        // Uneven divider position (One UI lets the user drag it)
        assertEquals(DockWindowsResult.SPLIT, read(app(0, 0, 820, h), app(836, 0, w, h)))
        // with the divider window listed
        assertEquals(DockWindowsResult.SPLIT, read(app(0, 0, 1120, h), divider(1120, 0, 1136, h), app(1136, 0, w, h)))
    }

    @Test fun oneHalfWithTheDividerIsASplit() {
        // 23:08:51 "1 app window [0,0][1120,2504], divider" (the other half not listed yet)
        assertEquals(DockWindowsResult.SPLIT, read(app(0, 0, 1120, h), divider(1120, 0, 1136, h)))
    }

    @Test fun windowsMidAnimationAreSettlingNotFullScreen() {
        // 23:07:08 "[0,1111][2256,2504] [24,13][2232,1231]": overlapping halves, sliding in
        assertEquals(DockWindowsResult.SETTLING, read(app(0, 1111, w, h), app(24, 13, 2232, 1231)))
        // 23:08:50 "1 app window [27,61][1093,2443]": half a split, its partner not there yet
        assertEquals(DockWindowsResult.SETTLING, read(app(27, 61, 1093, 2443)))
        // 23:09:02 "[0,0][1974,2504] [1182,102][2210,2402]": a window shrinking
        assertEquals(DockWindowsResult.SETTLING, read(app(0, 0, 1974, h), app(1182, 102, 2210, 2402)))
        // a divider over a still full-screen app
        assertEquals(DockWindowsResult.SETTLING, read(app(0, 0, w, h), divider(1120, 0, 1136, h)))
    }

    @Test fun fullScreenAndPopups() {
        assertEquals(DockWindowsResult.FULL_SCREEN, read(app(0, 0, w, h)))
        // two stacked full-screen windows (a translucent activity over its app) are still full screen
        assertEquals(DockWindowsResult.FULL_SCREEN, read(app(0, 0, w, h), app(0, 0, w, h)))
        assertEquals(DockWindowsResult.POPUP, read(app(0, 0, w, h), app(300, 400, 1500, 1800)))
        // a pop-up over a split
        assertEquals(DockWindowsResult.POPUP, read(app(0, 0, 1120, h), app(1136, 0, w, h), app(500, 500, 1500, 1500)))
        assertEquals(DockWindowsResult.UNKNOWN, read())
        assertNull(DockSplitCheck.orientation(listOf(app(0, 0, w, h)), w, h))
    }

    // ---- the watch: decide only once the screen settled ----

    @Test fun watchWaitsForASettledSplit() {
        val watch = DockSplitWatch(0)
        assertEquals(DockSplitWatch.Verdict.Wait, watch.feed(DockWindowsResult.SETTLING, "a", 400))
        assertEquals(DockSplitWatch.Verdict.Wait, watch.feed(DockWindowsResult.SPLIT, "b", 600))
        val v = watch.feed(DockWindowsResult.SPLIT, "b", 800)
        assertTrue(v is DockSplitWatch.Verdict.Done && v.result == DockWindowsResult.SPLIT)
    }

    @Test fun watchDoesNotCallFullScreenBeforeTheAppCouldHaveMoved() {
        // The app on screen reads full screen for the first ~0.6 s of any launch
        val watch = DockSplitWatch(0)
        assertEquals(DockSplitWatch.Verdict.Wait, watch.feed(DockWindowsResult.FULL_SCREEN, "x", 400))
        assertEquals(DockSplitWatch.Verdict.Wait, watch.feed(DockWindowsResult.FULL_SCREEN, "x", 600))
        assertEquals(DockSplitWatch.Verdict.Wait, watch.feed(DockWindowsResult.FULL_SCREEN, "x", 1400))
        // then the split comes in: it wins
        assertEquals(DockSplitWatch.Verdict.Wait, watch.feed(DockWindowsResult.SETTLING, "m", 1600))
        assertEquals(DockSplitWatch.Verdict.Wait, watch.feed(DockWindowsResult.SPLIT, "s", 1800))
        val v = watch.feed(DockWindowsResult.SPLIT, "s", 2000)
        assertTrue(v is DockSplitWatch.Verdict.Done && v.result == DockWindowsResult.SPLIT)
    }

    @Test fun watchCallsFullScreenOnlyWhenItHeld() {
        val watch = DockSplitWatch(0)
        var v: DockSplitWatch.Verdict = DockSplitWatch.Verdict.Wait
        var t = 400L
        while (v == DockSplitWatch.Verdict.Wait && t < 6000) {
            v = watch.feed(DockWindowsResult.FULL_SCREEN, "x", t)
            t += DockSplitWatch.POLL_MS
        }
        assertTrue(v is DockSplitWatch.Verdict.Done && v.result == DockWindowsResult.FULL_SCREEN)
        assertTrue((v as DockSplitWatch.Verdict.Done).ms >= DockSplitWatch.FULL_SCREEN_AFTER_MS)
    }

    @Test fun watchStillMovingAtTheDeadlineIsUndecided() {
        val watch = DockSplitWatch(0)
        var v: DockSplitWatch.Verdict = DockSplitWatch.Verdict.Wait
        var t = 400L
        var i = 0
        while (v == DockSplitWatch.Verdict.Wait && t < 10_000) {
            v = watch.feed(DockWindowsResult.SETTLING, "frame ${i++}", t)
            t += DockSplitWatch.POLL_MS
        }
        assertTrue(v is DockSplitWatch.Verdict.Undecided)
        assertTrue(t - DockSplitWatch.POLL_MS >= DockSplitWatch.DEADLINE_MS)
    }

    @Test fun watchWithTheWindowListOffStopsAtOnce() {
        val v = DockSplitWatch(0).feed(DockWindowsResult.UNKNOWN, "", 400)
        // first reading: wait one more to be sure, then it's unknown
        val v2 = DockSplitWatch(0).also { it.feed(DockWindowsResult.UNKNOWN, "", 400) }.feed(DockWindowsResult.UNKNOWN, "", 600)
        assertEquals(DockSplitWatch.Verdict.Wait, v)
        assertTrue(v2 is DockSplitWatch.Verdict.Done && v2.result == DockWindowsResult.UNKNOWN)
    }

    // ---- the sequence: one try at a time ----

    private val ladder = DockSplitPlan.forSplit(shellSplit = true, toggleListed = true) // SHELL_SPLIT, ADJACENT, A11Y_TOGGLE

    @Test fun nextTryOnlyAfterASettledFullScreen() {
        assertEquals(DockSplitSequence.Next.Try(1), DockSplitSequence.afterCheck(ladder, 0, DockWindowsResult.FULL_SCREEN, undecided = false))
        assertEquals(DockSplitSequence.Next.Try(2), DockSplitSequence.afterCheck(ladder, 1, DockWindowsResult.FULL_SCREEN, undecided = false))
        assertEquals(
            DockSplitSequence.Next.Stop(DockSplitOutcome.NOTHING_WORKED),
            DockSplitSequence.afterCheck(ladder, 2, DockWindowsResult.FULL_SCREEN, undecided = false),
        )
    }

    @Test fun anythingButFullScreenEndsTheRequest() {
        // Build 292 fired tries 2 and 3 in the same millisecond on a split that had worked
        assertEquals(DockSplitSequence.Next.Stop(DockSplitOutcome.SPLIT), DockSplitSequence.afterCheck(ladder, 0, DockWindowsResult.SPLIT, false))
        assertEquals(DockSplitSequence.Next.Stop(DockSplitOutcome.POPUP), DockSplitSequence.afterCheck(ladder, 0, DockWindowsResult.POPUP, false))
        assertEquals(DockSplitSequence.Next.Stop(DockSplitOutcome.UNCHECKED), DockSplitSequence.afterCheck(ladder, 0, DockWindowsResult.UNKNOWN, false))
        assertEquals(DockSplitSequence.Next.Stop(DockSplitOutcome.UNDECIDED), DockSplitSequence.afterCheck(ladder, 0, DockWindowsResult.SETTLING, true))
        assertEquals(DockSplitSequence.Next.Stop(DockSplitOutcome.UNDECIDED), DockSplitSequence.afterCheck(ladder, 0, DockWindowsResult.FULL_SCREEN, true))
    }

    @Test fun aLateSplitStopsTheNextTry() {
        val (stop, skip) = DockSplitSequence.beforeTry(DockSplitMethod.ADJACENT, 1, DockWindowsResult.SPLIT)
        assertEquals(DockSplitOutcome.SPLIT, stop?.outcome)
        assertNull(skip)
        assertEquals(DockSplitOutcome.UNDECIDED, DockSplitSequence.beforeTry(DockSplitMethod.A11Y_TOGGLE, 2, DockWindowsResult.SETTLING).first?.outcome)
        assertEquals(DockSplitOutcome.POPUP, DockSplitSequence.beforeTry(DockSplitMethod.A11Y_TOGGLE, 2, DockWindowsResult.POPUP).first?.outcome)
        // the first try runs whatever the screen is (dragging into an existing split replaces a half)
        assertNull(DockSplitSequence.beforeTry(DockSplitMethod.ADJACENT, 0, DockWindowsResult.SPLIT).first)
        assertNull(DockSplitSequence.beforeTry(DockSplitMethod.ADJACENT, 0, DockWindowsResult.SPLIT).second)
    }

    @Test fun wmShellNeverRunsWhileSplitIsUp() {
        // 23:07:47: moveToSideStage with Hark and Spark already split → SystemUI restarted
        val (stop, skip) = DockSplitSequence.beforeTry(DockSplitMethod.SHELL_SPLIT, 0, DockWindowsResult.SPLIT)
        assertNull(stop)
        assertNotNull(skip)
        assertNotNull(DockSplitSequence.beforeTry(DockSplitMethod.SHELL_SPLIT, 0, DockWindowsResult.SETTLING).second)
        assertNull(DockSplitSequence.beforeTry(DockSplitMethod.SHELL_SPLIT, 0, DockWindowsResult.FULL_SCREEN).second)
        // nor the toggle, which would close the split
        assertNotNull(DockSplitSequence.beforeTry(DockSplitMethod.A11Y_TOGGLE, 0, DockWindowsResult.SPLIT).second)
        assertNull(DockSplitSequence.beforeTry(DockSplitMethod.A11Y_TOGGLE, 1, DockWindowsResult.FULL_SCREEN).second)
    }

    @Test fun movingOnCancelsTheRemainingTries() {
        // the app being opened or the one beside it coming to the front is the request working
        assertFalse(DockSplitSequence.movedOn("com.readdle.spark", true, false, "com.readdle.spark", "com.hark.android"))
        assertFalse(DockSplitSequence.movedOn("com.hark.android", true, false, "com.readdle.spark", "com.hark.android"))
        // One UI recents / the toggle's picker, SystemUI: not an app
        assertFalse(DockSplitSequence.movedOn("com.sec.android.app.launcher", false, false, "com.readdle.spark", "com.hark.android"))
        // another app or home: the user moved on
        assertTrue(DockSplitSequence.movedOn("com.android.chrome", true, false, "com.readdle.spark", "com.hark.android"))
        assertTrue(DockSplitSequence.movedOn("dev.dawnofwar911.foldlauncher", false, true, "com.readdle.spark", "com.hark.android"))
    }
}
