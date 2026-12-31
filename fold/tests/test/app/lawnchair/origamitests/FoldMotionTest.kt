package app.lawnchair.origamitests

import app.lawnchair.foldmotion.FoldMotionTimeline as T
import app.lawnchair.foldmotion.UnfoldFrameTiming
import app.lawnchair.foldmotion.UnfoldHome
import app.lawnchair.foldmotion.UnfoldRenderTiming
import app.lawnchair.foldmotion.UnfoldTrigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fold animations: the unfold reveal always ends at rest (never a dim or half-turned home), the
 * scrim never hides home, and an unfold plays once, only after a cover-to-inner move.
 */
class FoldMotionTest {

    private val eps = 1e-4f

    @Test fun revealEndsAtRest() {
        for (t in listOf(1f, 1.2f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertEquals(0f, T.foldAngle(t), eps)
            assertEquals(0f, T.creaseShade(t), eps)
            assertEquals(0f, T.creaseRamp(t), eps)
            assertEquals(0f, T.bloom(t), eps)
            assertEquals(0f, T.sheenStrength(t), eps)
            assertEquals(0f, T.iconCascade(t, 2f, 5), eps)
            assertEquals(0f, T.glance(t), eps)
            assertEquals(0f, T.dock(t, 1f), eps)
            assertEquals(0f, T.reducedSheenStrength(t), eps)
        }
        println("tests: reveal ends at rest 4 cases")
    }

    @Test fun revealStoryboard() {
        assertEquals(T.FOLD_START_DEG, T.foldAngle(0f), eps)
        assertTrue("never folded past the start angle (edge clipping)", T.FOLD_START_DEG <= 32f)
        // The fold is nearly flat by ~380 ms (t ~ 0.61)
        assertTrue(T.foldAngle(0.62f) < 1f)
        // Shade, ramp and bloom fade with the angle and stay readable
        assertEquals(T.CREASE_SHADE_MAX, T.creaseShade(0f), eps)
        assertTrue(T.creaseWidth(0f) < T.creaseWidth(0.5f)) // the shadow sweeps off as it fades
        // Sheen: off before 120 ms, travels outward, off by 560 ms
        assertEquals(0f, T.sheenStrength(0.1f), eps)
        assertTrue(T.sheenStrength(0.55f) > 0f)
        assertTrue(T.sheenPosition(0.7f) > T.sheenPosition(0.4f))
        assertEquals(0f, T.sheenStrength(0.95f), eps)
        // Icons cascade from the hinge: an outer icon starts later than one next to the hinge
        assertTrue(T.iconCascade(0.1f, 2f, 0) > T.iconCascade(0.1f, 0f, 0))
        // with a light overshoot past rest
        var minCascade = 1f
        var t = 0f
        while (t <= 1f) {
            val shade = T.creaseShade(t) + T.creaseRamp(t)
            assertTrue("shade never hides home", shade <= 0.6f)
            assertTrue("angle stays between flat and the start", T.foldAngle(t) in -T.FOLD_START_DEG * 0.1f..T.FOLD_START_DEG + eps)
            minCascade = minOf(minCascade, T.iconCascade(t, 0f, 0))
            t += 0.005f
        }
        assertTrue("icons overshoot a little", minCascade < 0f && minCascade > -0.12f)
        // The dock settles last
        assertEquals(1f, T.dock(0.2f, 0f), eps)
        assertEquals(1f, T.spring(0f, 300f, 0.62f), eps)
        println("tests: reveal storyboard 13 cases")
    }

    @Test fun springMatchesClosedForm() {
        // Critically damped and underdamped both decay to rest
        assertTrue(kotlin.math.abs(T.spring(2f, 220f, 0.86f)) < 1e-4f)
        assertTrue(kotlin.math.abs(T.spring(2f, 120f, 1f)) < 1e-4f)
        assertEquals(0f, T.emphasizedDecelerate(0f), eps)
        assertEquals(1f, T.emphasizedDecelerate(1f), 1e-3f)
        assertTrue(T.emphasizedDecelerate(0.3f) > 0.5f) // decelerate: most of the move early
        println("tests: spring 5 cases")
    }

    @Test fun folderSheet() {
        assertEquals(1f, T.sheetScaleY(T.sheetProgress(1f, opening = true)), eps)
        assertEquals(0f, T.sheetRotationX(T.sheetProgress(1f, opening = true)), eps)
        assertEquals(T.SHEET_MIN_SCALE_Y, T.sheetScaleY(T.sheetProgress(0f, opening = true)), eps)
        // Closing runs it backwards
        assertEquals(1f, T.sheetScaleY(T.sheetProgress(0f, opening = false)), eps)
        assertEquals(T.SHEET_START_ROTATION_X, T.sheetRotationX(T.sheetProgress(1f, opening = false)), eps)
        println("tests: folder sheet 5 cases")
    }

    @Test fun unfoldTrigger() {
        val tr = UnfoldTrigger(2000)
        assertFalse(tr.onScreen(UnfoldTrigger.Screen.INNER, 0)) // first screen seen: start-up, not an unfold
        assertFalse(tr.isDue(10))
        assertFalse(tr.onScreen(UnfoldTrigger.Screen.COVER, 100))
        assertTrue(tr.onScreen(UnfoldTrigger.Screen.INNER, 1000))
        assertFalse(tr.onScreen(UnfoldTrigger.Screen.INNER, 1100)) // repeated signal: same unfold
        assertTrue(tr.isDue(1500))
        assertTrue(tr.consume(1500))
        assertFalse(tr.consume(1600)) // plays once
        // Expires after the window
        tr.onScreen(UnfoldTrigger.Screen.COVER, 5000)
        tr.onScreen(UnfoldTrigger.Screen.INNER, 6000)
        assertFalse(tr.consume(8001))
        // Folding back cancels
        tr.onScreen(UnfoldTrigger.Screen.COVER, 9000)
        tr.onScreen(UnfoldTrigger.Screen.INNER, 9100)
        tr.onScreen(UnfoldTrigger.Screen.COVER, 9200)
        assertFalse(tr.isDue(9300))
        println("tests: unfold trigger 10 cases")
    }

    /**
     * Per-screen settings applied live (no recreate): the launcher stays resumed across the
     * unfold and no onResume comes, while a second launcher Activity sits stopped in another
     * task. The reveal must play on the resumed one, never wait on the stopped one.
     */
    @Test fun unfoldNoRecreatePath() {
        val showing = Any()
        val stopped = Any()
        val resumedFocused = UnfoldHome.State(started = true, resumed = true, windowFocused = true, windowVisible = true)
        val stoppedState = UnfoldHome.State(started = false, resumed = false, windowFocused = false, windowVisible = false)
        // The 13:43 Fold8 case: the stopped launcher is listed first and is the one that signalled
        assertSame(showing, UnfoldHome.pick(listOf(stopped to stoppedState, showing to resumedFocused), signalled = stopped))
        assertSame(showing, UnfoldHome.pick(listOf(showing to resumedFocused, stopped to stoppedState), signalled = null))
        assertTrue(UnfoldHome.isShowingHome(resumedFocused))
        assertFalse(UnfoldHome.isShowingHome(stoppedState))
        // Started with the window focused or visible counts, even before the resumed flag is back
        assertTrue(UnfoldHome.isShowingHome(UnfoldHome.State(started = true, resumed = false, windowFocused = true, windowVisible = false)))
        assertTrue(UnfoldHome.isShowingHome(UnfoldHome.State(started = true, resumed = false, windowFocused = false, windowVisible = true)))
        assertFalse(UnfoldHome.isShowingHome(UnfoldHome.State(started = true, resumed = false, windowFocused = false, windowVisible = false)))
        // A finishing or destroyed Activity never counts, even if its flags still say resumed
        assertFalse(UnfoldHome.isShowingHome(resumedFocused.copy(finishing = true)))
        assertFalse(UnfoldHome.isShowingHome(resumedFocused.copy(destroyed = true)))
        // Recreate path: nothing showing yet, keep the one that signalled (the new Activity)
        val fresh = Any()
        val old = Any()
        val creating = UnfoldHome.State(started = false, resumed = false, windowFocused = false, windowVisible = false)
        assertSame(fresh, UnfoldHome.pick(listOf(old to creating.copy(destroyed = true), fresh to creating), signalled = fresh))
        assertSame(fresh, UnfoldHome.pick(listOf(old to creating.copy(finishing = true), fresh to creating), signalled = old))
        assertNull(UnfoldHome.pick(listOf(old to creating.copy(destroyed = true)), signalled = old))
        // Two showing: prefer the one that signalled
        val other = Any()
        assertSame(other, UnfoldHome.pick(listOf(showing to resumedFocused, other to resumedFocused), signalled = other))
        println("tests: unfold no-recreate path 13 cases")
    }

    /** The tilt holds at the start (One UI's screen-on transition) and the run is long enough to be seen. */
    @Test fun unfoldHoldsThenSettles() {
        assertTrue(T.UNFOLD_DURATION_MS >= 700L)
        val holdT = T.FOLD_HOLD_S * 1000f / T.UNFOLD_DURATION_MS
        assertEquals(T.FOLD_START_DEG, T.foldAngle(holdT * 0.5f), eps)
        assertEquals(T.FOLD_START_DEG, T.foldAngle(holdT), eps)
        assertTrue(T.foldAngle(holdT + 0.05f) < T.FOLD_START_DEG)
        // No sheen while the tilt holds
        assertEquals(0f, T.sheenStrength(holdT), eps)
        println("tests: unfold hold 5 cases")
    }

    @Test fun frameTimingSummary() {
        val ui = UnfoldFrameTiming(1000f / 120f)
        repeat(10) { ui.addInterval(8.33f) }
        ui.addInterval(25f) // two vsyncs missed
        ui.addInterval(Float.NaN) // ignored
        ui.addInterval(-1f) // ignored
        assertEquals(11, ui.frames)
        assertEquals(1, ui.janky)
        assertEquals(2, ui.missedVsyncs)
        assertEquals(25f, ui.worstMs, eps)
        assertTrue(ui.summary().contains("janky 1"))
        // A panel that fell to 60 Hz shows it in the rate used
        val slow = UnfoldFrameTiming(1000f / 120f)
        repeat(20) { slow.addInterval(16.67f) }
        assertEquals(60f, slow.effectiveHz, 0.5f)
        assertEquals(20, slow.janky)
        assertEquals("no frames", UnfoldFrameTiming(8.33f).summary())

        val render = UnfoldRenderTiming(1000f / 120f)
        render.add(6f, 8.3f, 3f, 1f, 0.2f, 1f, 0.3f)
        render.add(12f, Float.NaN, Float.NaN, 4f, 0.5f, 2f, 0.4f) // no deadline: the vsync budget
        render.add(7f, 16.6f, 9f, 1f, 0.2f, 1f, 0.3f)
        assertEquals(3, render.frames)
        assertEquals(1, render.overDeadline)
        assertEquals(12f, render.worstTotalMs, eps)
        assertEquals(9f, render.worstGpuMs, eps)
        assertTrue(render.summary().contains("over deadline 1"))
        println("tests: frame timing 14 cases")
    }
}
