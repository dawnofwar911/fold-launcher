package app.lawnchair.origamitests

import app.lawnchair.blur.GlassOpacity
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The Glass & blur maximum opacity cap applied live (`GlassOpacity`), and the floor that keeps the
 * inner-screen widget picker's cards readable under glass (`capColorAtLeast`).
 */
class GlassOpacityTest {

    private fun alpha(c: Int) = (c ushr 24) and 0xFF

    @Test fun percentAndAlpha() {
        for ((percent, opacity) in listOf(80 to 0.8f, 150 to 1f, -5 to 0f)) {
            assertEquals("$percent%", opacity, GlassOpacity.fromPercent(percent), 0.0001f)
        }
        // (alpha, cap) -> capped alpha
        val alphas = listOf(
            Triple(255, 0.8f, 204),
            Triple(100, 0.8f, 100), // already translucent: unchanged
            Triple(255, 1f, 255),
            Triple(255, 0f, 0),
            Triple(999, 2f, 255), // clamped
        )
        for ((a, cap, expected) in alphas) assertEquals("$a at $cap", expected, GlassOpacity.capAlpha(a, cap))
    }

    @Test fun colourKeepsItsRgb() {
        val opaque = 0xFF123456.toInt()
        // (colour, cap) -> capped colour
        val caps = listOf(
            Triple(opaque, 0.8f, 0xCC123456.toInt()),
            Triple(0x40ABCDEF, 0.8f, 0x40ABCDEF), // already translucent
            Triple(opaque, 0.5f, 0x80123456.toInt()),
            Triple(opaque, 1f, opaque), // live re-cap works from the layer's own colour: down then back up is lossless
        )
        for ((c, cap, expected) in caps) assertEquals("${Integer.toHexString(c)} at $cap", expected, GlassOpacity.capColor(c, cap))
        // With a floor (widget picker cards at 0.86): (colour, cap) -> alpha
        val floors = listOf(
            Triple(0xFF261D18.toInt(), 0.35f, Math.round(0.86f * 255)), // low glass opacity is raised to the floor
            Triple(0xFF261D18.toInt(), 0.95f, Math.round(0.95f * 255)), // higher is kept
            Triple(0x40261D18, 0.35f, 0x40), // already translucent is not made more opaque
        )
        for ((c, cap, expected) in floors) assertEquals("${Integer.toHexString(c)} at $cap", expected, alpha(GlassOpacity.capColorAtLeast(c, cap, 0.86f)))
        assertEquals(0x261D18, GlassOpacity.capColorAtLeast(0xFF261D18.toInt(), 0.35f, 0.86f) and 0xFFFFFF)
    }
}
