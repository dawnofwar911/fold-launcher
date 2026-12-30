package app.lawnchair.origamitests

import app.lawnchair.foldmotion.FoldMotionTimeline as T
import app.lawnchair.foldmotion.UnfoldTrigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
