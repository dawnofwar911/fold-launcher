package app.lawnchair.origamitests

import app.lawnchair.foldmotion.FoldMotionTimeline as T
import app.lawnchair.foldmotion.UnfoldSeam
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Paper unfold: home ends exactly where it rests (the last frame before the end is within
 * 0.5 px / 0.1° of rest, arriving with no velocity, at normal speed and at the 5× debug speed),
 * the overlay is gone before the end, the crease is soft, and the two halves turning about one
 * shared hinge point meet at the hinge (mirror-symmetric, no vertical step).
 */
class UnfoldSeamTest {

    // Fold8 inner screen: 420 dpi class (density 2.625), camera 9000 dp
    private val density = 2.625f
    private val dpi = 420
    private val focal = UnfoldSeam.focalPx(9000f * density, dpi)

    /** The worst item's distance from rest at progress [t] (every ring, row and kind). */
    private fun worstPx(t: Float): Float {
        val angle = T.foldAngle(t)
        var worst = UnfoldSeam.foldOffsetPx(1100f, 1000f, angle, focal) // a page's far corner
        for (ring in 0..8) {
            for (row in 0..9) {
                worst = maxOf(
                    worst,
                    UnfoldSeam.itemOffsetPx(angle, 1100f, 1000f, focal, T.iconCascade(t, ring.toFloat(), row), T.iconPullDp(ring.toFloat()) * density, T.ICON_START_SCALE, 600f),
                )
            }
        }
        worst = maxOf(worst, UnfoldSeam.itemOffsetPx(angle, 1100f, 1000f, focal, T.glance(t), T.GLANCE_PULL_DP * density, T.GLANCE_START_SCALE, 1100f))
        for (d in listOf(0f, 0.5f, 1f)) {
            worst = maxOf(worst, UnfoldSeam.itemOffsetPx(angle, 1100f, 1000f, focal, T.dock(t, d), T.DOCK_DROP_DP * density, T.DOCK_START_SCALE, 200f))
        }
        return worst
    }

    @Test fun lastFrameLandsAtRest() {
        // 120 Hz and 60 Hz, normal (750 ms) and the slow debug option (5×)
        for (ms in listOf(T.UNFOLD_DURATION_MS, T.UNFOLD_DURATION_MS * 5)) {
            for (hz in listOf(120f, 60f)) {
                val last = 1f - (1000f / hz) / ms
                val px = worstPx(last)
                val deg = T.foldAngle(last)
                assertTrue("last frame $px px from rest ($ms ms, $hz Hz)", px < UnfoldSeam.LANDING_MAX_PX)
                assertTrue("last frame $deg° from flat ($ms ms, $hz Hz)", kotlin.math.abs(deg) < UnfoldSeam.LANDING_MAX_DEG)
                assertTrue(UnfoldSeam.landsClean(px, deg))
            }
        }
        assertEquals(0f, worstPx(1f), 1e-4f)
        println("tests: unfold landing 9 cases")
    }

    @Test fun arrivesWithNoVelocity() {
        // The step between the last two frames at 120 Hz is far below a pixel: no snap at the end
        val step = 1f / 90f
        val a = worstPx(1f - step)
        val b = worstPx(1f - 2 * step)
        assertTrue("last step ${b - a} px", kotlin.math.abs(b - a) < 0.25f)
        // The landing taper is 1 until it starts and 0 at the end, flat at both ends
        assertEquals(1f, T.landing(T.LAND_START), 1e-6f)
        assertEquals(0f, T.landing(1f), 1e-6f)
        assertTrue(T.landing(0.999f) < 1e-4f)
        assertTrue(1f - T.landing(T.LAND_START + 0.001f) < 1e-4f)
        println("tests: unfold arrives with no velocity 5 cases")
    }

    @Test fun overlayGoneBeforeTheEnd() {
        var t = T.OVERLAY_FADE_END
        while (t <= 1f) {
            assertEquals(0f, T.creaseShade(t), 1e-6f)
            assertEquals(0f, T.creaseRamp(t), 1e-6f)
            assertEquals(0f, T.bloom(t), 1e-6f)
            assertEquals(0f, T.sheenStrength(t), 1e-6f)
            t += 0.01f
        }
        // Fades with no step: neighbouring frames differ by little
        var prev = T.creaseShade(0f)
        t = 0f
        while (t <= 1f) {
            val v = T.creaseShade(t)
            assertTrue("crease shade step at $t", kotlin.math.abs(v - prev) < 0.03f)
            prev = v
            t += 1f / 90f
        }
        println("tests: unfold overlay fades before the end")
    }

    @Test fun creaseIsSoft() {
        // Never a narrow core at the hinge: the shadow is wide from the start and only widens
        assertTrue(T.creaseWidth(0f) >= 0.2f)
        assertTrue(T.creaseWidth(0.5f) >= T.creaseWidth(0f))
        assertTrue(T.BLOOM_WIDTH >= 0.1f)
        assertTrue(T.RAMP_WIDTH >= 0.5f)
        assertTrue(T.CREASE_SHADE_MAX <= 0.32f)
        println("tests: unfold crease soft 5 cases")
    }

    @Test fun halvesMeetAtTheSharedHinge() {
        // Turning about one pivot on the hinge: a point on the pivot stays put at any angle,
        // the two halves are mirror images (same x either side, same height: no vertical step)
        for (angle in listOf(0f, 8f, 20f, 32f)) {
            assertEquals(0f, UnfoldSeam.projectX(0f, angle, focal), 1e-4f)
            assertEquals(-UnfoldSeam.projectX(24f, angle, focal), UnfoldSeam.projectX(-24f, angle, focal), 1e-3f)
            assertEquals(
                UnfoldSeam.projectY(-24f, 900f, angle, focal),
                UnfoldSeam.projectY(24f, 900f, angle, focal),
                1e-3f,
            )
        }
        // At flat the seam is exactly its rest gap; folding only moves inner edges a few px
        // (pages hold them in place on the device with the measured drift)
        assertEquals(0f, UnfoldSeam.seamOpening(24f, 24f, 0f, focal), 1e-4f)
        val open = UnfoldSeam.seamOpening(24f, 24f, T.FOLD_START_DEG, focal)
        assertTrue("seam at the start $open px", open <= 0f && open > -10f)
        // A valley fold brings the outer edges nearer: they project larger than they are
        assertTrue(UnfoldSeam.perspective(1100f, T.FOLD_START_DEG, focal) > 1f)
        println("tests: unfold seam 15 cases")
    }
}
