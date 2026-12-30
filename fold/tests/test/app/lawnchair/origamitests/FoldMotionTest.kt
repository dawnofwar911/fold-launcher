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
            assertEquals(0f, T.pageAngle(t), eps)
            assertEquals(0f, T.scrim(t), eps)
            assertEquals(0f, T.pageShadow(t), eps)
            assertEquals(0f, T.creaseAlpha(t), eps)
            assertEquals(0f, T.settle(t), eps)
        }
        println("tests: reveal ends at rest 4 cases")
    }

    @Test fun revealStoryboard() {
        assertEquals(T.PAGE_START_DEG, T.pageAngle(0f), eps)
        assertEquals(0f, T.pageAngle(T.MEET), eps) // halves meet at ~250 ms
        assertEquals(1f, T.creaseAlpha(T.MEET), eps) // crease brightest there
        assertTrue(T.creaseAlpha(0f) > 0f) // a faint crease from the start
        assertTrue(T.creaseAlpha(0.9f) < T.creaseAlpha(T.MEET)) // then fades
        var last = Float.MAX_VALUE
        var t = 0f
        while (t <= 1f) {
            val s = T.scrim(t)
            assertTrue("scrim never hides home", s <= T.SCRIM_MAX + eps && s < 0.5f)
            assertTrue("page only turns towards flat", T.pageAngle(t) <= last + eps)
            last = T.pageAngle(t)
            t += 0.01f
        }
        println("tests: reveal storyboard 5 cases")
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
