package app.lawnchair.origamitests

import app.lawnchair.foldmotion.HomeGuard
import app.lawnchair.foldmotion.HomeGuard.Fix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The home guard 1.5 s after a fold change ([HomeGuard]); blank home reports 29 and 31 Dec. */
class HomeGuardTest {

    private fun snap(
        since: Long = 1500,
        showing: Boolean = true,
        atRest: Boolean = true,
        run: Boolean = false,
        decor: Float = 1f,
        root: Float = 1f,
        rootVisible: Boolean = true,
        drag: Float = 1f,
        shift: Float = 0f,
        ws: Float = 1f,
        wsVisible: Boolean = true,
        hs: Float = 1f,
        hsVisible: Boolean = true,
        feed: Float = 0f,
        feedWindow: Boolean = true,
        rebuild: Boolean = false,
        hiddenPose: Boolean = false,
        posed: Boolean = false,
        frames: Boolean = false,
        firstBind: Boolean = false,
    ) = HomeGuard.Snapshot(
        sinceFoldMs = since,
        screen = "INNER",
        showingHome = showing,
        atRestState = atRest,
        runPlaying = run,
        decorAlpha = decor,
        rootAlpha = root,
        rootVisible = rootVisible,
        dragLayerAlpha = drag,
        dragLayerShiftPx = shift,
        workspaceAlpha = ws,
        workspaceVisible = wsVisible,
        hotseatAlpha = hs,
        hotseatVisible = hsVisible,
        overlayProgress = feed,
        feedWindowAttached = feedWindow,
        hiddenForRebuild = rebuild,
        hiddenForRebuildMs = if (rebuild) 1600 else 0,
        homeHiddenForPose = hiddenPose,
        posedNotPlaying = posed,
        framesHeld = frames,
        firstBindPending = firstBind,
    )

    @Test fun aVisibleHomeIsOkAndFixesNothing() {
        val v = HomeGuard.evaluate(snap())
        assertTrue(v.ok)
        assertTrue(v.fixes.isEmpty())
        assertTrue(HomeGuard.logLine(snap(), v, emptyList()).contains(": ok ("))
    }

    @Test fun aRebuildThatNeverRevealedIsShownEvenWithHomeNotInFront() {
        val v = HomeGuard.evaluate(snap(showing = false, rebuild = true, decor = 0f))
        assertEquals(setOf(Fix.REVEAL_REBUILD, Fix.SHOW_WINDOW), v.fixes)
        // the "home guard" log line names what hid home and what was fixed
        val s = snap(rebuild = true, decor = 0f)
        val fixed = HomeGuard.evaluate(s)
        val line = HomeGuard.logLine(s, fixed, listOf("rebuild reveal forced"))
        assertTrue(line, line.startsWith("home guard (+1500 ms after the fold to INNER): HOME WAS HIDDEN"))
        assertTrue(line, line.contains("hidden for a per-screen rebuild 1600 ms"))
        assertTrue(line, line.contains("fixed: rebuild reveal forced"))
    }

    @Test fun nothingElseIsJudgedWhenHomeIsNotInFront() {
        val v = HomeGuard.evaluate(snap(showing = false, ws = 0f, drag = 0f, firstBind = true, posed = true))
        assertTrue(v.ok)
    }

    @Test fun aPlayingRunIsLookedAtAgainNotCut() {
        val v = HomeGuard.evaluate(snap(run = true, ws = 0.4f))
        assertEquals(HomeGuard.RUN_RECHECK_MS, v.defer)
        assertTrue(v.fixes.isEmpty())
        assertFalse(v.ok)
    }

    @Test fun aRunStillPlayingLongAfterTheFoldIsLetGo() {
        val v = HomeGuard.evaluate(snap(since = HomeGuard.RUN_STUCK_MS, run = true))
        assertNull(v.defer)
        assertTrue(Fix.RELEASE_HOLDS in v.fixes)
    }

    @Test fun anUnfoldPoseOrHiddenHomeOrHeldFramesAreLetGo() {
        assertEquals(setOf(Fix.RELEASE_HOLDS), HomeGuard.evaluate(snap(posed = true)).fixes)
        assertEquals(setOf(Fix.RELEASE_HOLDS), HomeGuard.evaluate(snap(hiddenPose = true, ws = 1f)).fixes)
        assertEquals(setOf(Fix.RELEASE_HOLDS), HomeGuard.evaluate(snap(frames = true)).fixes)
    }

    @Test fun feedProgressWithNoFeedWindowPutsHomeBack() {
        // Folded with the -1 feed open: its window detached, home stayed shifted out and faded
        val v = HomeGuard.evaluate(snap(feed = 1f, feedWindow = false, drag = 0f, shift = 2208f))
        assertEquals(setOf(Fix.RESET_FEED), v.fixes)
    }

    @Test fun theFeedOpenWithItsWindowIsLeftAlone() {
        val v = HomeGuard.evaluate(snap(feed = 1f, feedWindow = true, drag = 0f, shift = 2208f))
        assertTrue(v.ok)
    }

    @Test fun aFadedOrShiftedHomeLayerAtRestIsShown() {
        assertEquals(setOf(Fix.SHOW_DRAG_LAYER), HomeGuard.evaluate(snap(drag = 0f)).fixes)
        assertEquals(setOf(Fix.SHOW_DRAG_LAYER), HomeGuard.evaluate(snap(shift = 400f)).fixes)
        assertTrue(HomeGuard.evaluate(snap(shift = 1f, drag = 0.99f)).ok)
    }

    @Test fun pagesAndDockLeftAtAlphaZeroAreShownOnlyInTheHomeState() {
        assertEquals(setOf(Fix.SHOW_WORKSPACE, Fix.SHOW_HOTSEAT), HomeGuard.evaluate(snap(ws = 0f, hs = 0f)).fixes)
        assertEquals(setOf(Fix.SHOW_WORKSPACE), HomeGuard.evaluate(snap(wsVisible = false)).fixes)
        // All apps / overview / a folder open: see-through on purpose
        assertTrue(HomeGuard.evaluate(snap(atRest = false, ws = 0f, hs = 0f, drag = 0f)).ok)
    }

    @Test fun aRootOrWindowLeftHiddenIsShown() {
        assertEquals(setOf(Fix.SHOW_ROOT), HomeGuard.evaluate(snap(root = 0f)).fixes)
        assertEquals(setOf(Fix.SHOW_ROOT), HomeGuard.evaluate(snap(rootVisible = false)).fixes)
        assertEquals(setOf(Fix.SHOW_WINDOW), HomeGuard.evaluate(snap(decor = 0f)).fixes)
    }

    @Test fun aMissingFirstBindIsBoundAgain() {
        val v = HomeGuard.evaluate(snap(firstBind = true))
        assertEquals(setOf(Fix.BIND_FROM_MEMORY), v.fixes)
    }
}
