package app.lawnchair.origamitests

import app.lawnchair.blur.OrigamiPaperGrain
import app.lawnchair.util.OrigamiLookRules
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Origami's look: only fresh installs take the new defaults (an update in place never changes the
 * launcher's look), the fold-aware drawer's two panes either side of the hinge, and the paper
 * grain for glass.
 */
class OrigamiLookTest {

    @Test fun onlyFreshInstallsTakeNewDefaults() {
        // Fresh install: both times are the install time.
        assertTrue(OrigamiLookRules.takesNewDefaults(true, 1_700_000_000_000, 1_700_000_000_000))
        // Updated in place (Alex's phone): keeps the old defaults.
        assertFalse(OrigamiLookRules.takesNewDefaults(true, 1_700_000_000_000, 1_760_000_000_000))
        // Not the Origami build, or times unknown: old defaults.
        assertFalse(OrigamiLookRules.takesNewDefaults(false, 5, 5))
        assertFalse(OrigamiLookRules.takesNewDefaults(true, 0, 0))
        println("tests: origami look fresh-install rule 4 cases")
    }

    @Test fun hingeGutterSplitsEvenGrids() {
        val gutter = 24
        for (columns in intArrayOf(4, 6, 8, 10)) {
            val half = columns / 2
            val insets = (0 until columns).map { OrigamiLookRules.hingeGutterInsets(it, columns, gutter) }
            // Outer columns stay put.
            assertArrayEquals(intArrayOf(0, 0), insets.first())
            assertArrayEquals(intArrayOf(0, 0), insets.last())
            // Left pane only gives up space on the right, right pane on the left.
            for (c in 0 until half) assertEquals(0, insets[c][0])
            for (c in half until columns) assertEquals(0, insets[c][1])
            // Mirror image.
            for (c in 0 until columns) {
                assertEquals(insets[c][1], insets[columns - 1 - c][0])
            }
            // Each icon's centre moves by half its inset: the two middle ones move apart by the gutter.
            val apart = (insets[half - 1][1] + insets[half][0]) / 2
            assertTrue("columns=$columns apart=$apart", kotlin.math.abs(apart - gutter) <= 1)
            // No column loses more than the gutter's width.
            insets.forEach { assertTrue(it[0] + it[1] <= gutter + 1) }
        }
        println("tests: hinge gutter 4 grids")
    }

    @Test fun hingeGutterLeavesOtherGridsAlone() {
        for (columns in intArrayOf(1, 2, 3, 5, 7)) {
            for (c in 0 until columns) {
                assertArrayEquals(intArrayOf(0, 0), OrigamiLookRules.hingeGutterInsets(c, columns, 24))
            }
        }
        assertArrayEquals(intArrayOf(0, 0), OrigamiLookRules.hingeGutterInsets(9, 8, 24))
        assertArrayEquals(intArrayOf(0, 0), OrigamiLookRules.hingeGutterInsets(2, 8, 0))
    }

    @Test fun paperGrainIsStableAndTranslucent() {
        val a = OrigamiPaperGrain.pixels(128, 7)
        val b = OrigamiPaperGrain.pixels(128, 7)
        assertEquals(128 * 128, a.size)
        assertArrayEquals(a, b)
        // Translucent overall, so glass stays glass: average alpha well under half.
        val avgAlpha = a.map { (it ushr 24) and 0xFF }.average()
        assertTrue("avg alpha $avgAlpha", avgAlpha in 10.0..128.0)
        // Two warm tones only (light and dark paper).
        val tones = a.map { it and 0x00FFFFFF }.toSet()
        assertEquals(setOf(0xF6EFE2, 0x6B5638), tones)
    }
}
