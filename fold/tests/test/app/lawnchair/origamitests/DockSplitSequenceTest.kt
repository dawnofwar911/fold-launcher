package app.lawnchair.origamitests

import app.lawnchair.dock.DockSplitMethod
import app.lawnchair.dock.DockSplitOutcome
import app.lawnchair.dock.DockSplitPlan
import app.lawnchair.dock.DockSplitSequence
import app.lawnchair.dock.DockSplitWatch
import app.lawnchair.dock.DockWindowsResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Origami Dock's split request (`DockSplitWatch`, `DockSplitSequence`): the settle-before-deciding
 * watch and the one-try-at-a-time sequence (no cascade, no WMShell or toggle while a split is up,
 * a drop on a split replaces the half in place, cancel when the user moves on). Readings from the
 * build 292 and build 313 debug reports. The window-list check itself is `DockSplitCheckTest`.
 */
class DockSplitSequenceTest {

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

    @Test fun fromASplitFullScreenWithTheAppIsAnAnswerAtOnce() {
        // 03:52:24 FULL_SCREEN at +808 ms: no need to wait 1.8 s when the split was up before
        val watch = DockSplitWatch(0, fromSplit = true, windowListOn = true)
        assertEquals(DockSplitWatch.Verdict.Wait, watch.feed(DockWindowsResult.SPLIT, "s", 400, targetShown = false))
        assertEquals(DockSplitWatch.Verdict.Wait, watch.feed(DockWindowsResult.FULL_SCREEN, "f", 800, targetShown = true))
        assertEquals(DockSplitWatch.Verdict.Wait, watch.feed(DockWindowsResult.FULL_SCREEN, "f", 1000, targetShown = true))
        val v = watch.feed(DockWindowsResult.FULL_SCREEN, "f", 1200, targetShown = true)
        assertTrue(v is DockSplitWatch.Verdict.Done && v.result == DockWindowsResult.FULL_SCREEN && v.ms < DockSplitWatch.FULL_SCREEN_AFTER_MS)
        // not before the app came up
        val w2 = DockSplitWatch(0, fromSplit = true, windowListOn = true)
        w2.feed(DockWindowsResult.FULL_SCREEN, "f", 400, targetShown = false)
        assertEquals(DockSplitWatch.Verdict.Wait, w2.feed(DockWindowsResult.FULL_SCREEN, "f", 1000, targetShown = false))
    }

    @Test fun anEmptyWindowListMidChangeIsWaitedOut() {
        // 03:53:11 "+602 ms: UNKNOWN, 0 app windows" then "unchecked" 220 ms later
        val watch = DockSplitWatch(0, fromSplit = true, windowListOn = true)
        assertEquals(DockSplitWatch.Verdict.Wait, watch.feed(DockWindowsResult.UNKNOWN, "", 600))
        assertEquals(DockSplitWatch.Verdict.Wait, watch.feed(DockWindowsResult.UNKNOWN, "", 820))
        assertEquals(DockSplitWatch.Verdict.Wait, watch.feed(DockWindowsResult.FULL_SCREEN, "f", 1020, targetShown = true))
        assertEquals(DockSplitWatch.Verdict.Wait, watch.feed(DockWindowsResult.FULL_SCREEN, "f", 1220, targetShown = true))
        assertTrue(watch.feed(DockWindowsResult.FULL_SCREEN, "f", 1420, targetShown = true) is DockSplitWatch.Verdict.Done)
        // still empty after a second: unknown
        val w2 = DockSplitWatch(0, windowListOn = true)
        w2.feed(DockWindowsResult.UNKNOWN, "", 400)
        assertEquals(DockSplitWatch.Verdict.Wait, w2.feed(DockWindowsResult.UNKNOWN, "", 1200))
        assertTrue(w2.feed(DockWindowsResult.UNKNOWN, "", 1400) is DockSplitWatch.Verdict.Done)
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

    @Test fun aDropOnASplitNoLongerLaunchesAdjacentThenRejoins() {
        // build 332: the rejoin (WMShell on the kept app after One UI closed the split) restarted
        // SystemUI; a drop on a split now replaces the asked half in place, nothing else
        val plan = DockSplitPlan.forSplit(shellSplit = true, toggleListed = false, splitUp = true)
        assertEquals(listOf(DockSplitMethod.SHELL_REPLACE), plan)
        assertEquals(DockSplitOutcome.NOTHING_WORKED, DockSplitSequence.replaceOutcome(DockWindowsResult.FULL_SCREEN, targetSeen = true, undecided = false))
        assertEquals(DockSplitSequence.Next.Stop(DockSplitOutcome.NOTHING_WORKED), DockSplitSequence.afterCheck(plan, 0, DockWindowsResult.FULL_SCREEN, undecided = false))
        // the replace runs only on a settled split
        assertNull(DockSplitSequence.beforeTry(DockSplitMethod.SHELL_REPLACE, 0, DockWindowsResult.SPLIT, splitAtStart = true).second)
        assertNotNull(DockSplitSequence.beforeTry(DockSplitMethod.SHELL_REPLACE, 0, DockWindowsResult.FULL_SCREEN, splitAtStart = true).second)
        assertNotNull(DockSplitSequence.beforeTry(DockSplitMethod.SHELL_REPLACE, 0, DockWindowsResult.SETTLING, splitAtStart = true).second)
        assertNotNull(DockSplitSequence.beforeTry(DockSplitMethod.SHELL_SPLIT, 0, DockWindowsResult.UNKNOWN).second)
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
        // build 313: the kept app coming back (the half that stays) is not moving on; another app is
        assertFalse(DockSplitSequence.movedOn("dev.dawnofwar911.foldlauncher", true, false, target = "com.spotify.music", onScreen = "com.readdle.spark", keep = "dev.dawnofwar911.foldlauncher"))
        assertTrue(DockSplitSequence.movedOn("com.whatsapp", true, false, target = "com.spotify.music", onScreen = "com.readdle.spark", keep = "dev.dawnofwar911.foldlauncher"))
    }
}
