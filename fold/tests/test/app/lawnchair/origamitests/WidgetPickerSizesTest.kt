package app.lawnchair.origamitests

import com.android.launcher3.widget.picker.util.HANDHELD_WIDGET_PREVIEW_SIZES
import com.android.launcher3.widget.picker.util.WidgetPreviewContainerSize
import com.android.launcher3.widget.picker.util.WidgetPreviewContainerSize.Companion.forSpans
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Widget picker previews with the DIY fine grid on: item spans count sub-cells, so the preview
 * container is matched on the whole cells the user sees and handed back in sub-cells. Before
 * this, a 4x2 widget at x24 (96x48 sub-cells) got a 4x3 *sub-cell* container, a few dp across,
 * so every preview in the picker drew as a dot (Fold8 inner screen, 30 Dec).
 */
class WidgetPickerSizesTest {

    private val sizes = HANDHELD_WIDGET_PREVIEW_SIZES

    private fun c(x: Int, y: Int) = WidgetPreviewContainerSize(x, y)

    @Test
    fun fineGridOffIsUnchanged() {
        assertEquals(c(4, 2), forSpans(4, 2, sizes, 1))
        assertEquals(c(2, 2), forSpans(2, 2, sizes, 1))
        assertEquals(c(4, 3), forSpans(5, 5, sizes, 1))
        assertEquals(c(1, 1), forSpans(1, 1, sizes, 1))
    }

    @Test
    fun fineGridMatchesWholeCells() {
        for (m in intArrayOf(2, 3, 4, 24)) {
            assertEquals("4x2 at x$m", c(4 * m, 2 * m), forSpans(4 * m, 2 * m, sizes, m))
            assertEquals("2x2 at x$m", c(2 * m, 2 * m), forSpans(2 * m, 2 * m, sizes, m))
            assertEquals("1x1 at x$m", c(m, m), forSpans(m, m, sizes, m))
            assertEquals("4x1 at x$m", c(4 * m, m), forSpans(4 * m, m, sizes, m))
        }
    }

    @Test
    fun fineGridMatchesItsOwnOffGridAnswer() {
        // Whatever the precision, a widget gets the same container (in whole cells) as with the
        // fine grid off, so the picker looks the same at every precision.
        for (m in intArrayOf(2, 3, 4, 24)) {
            for (x in 1..6) for (y in 1..6) {
                val off = forSpans(x, y, sizes, 1)
                val on = forSpans(x * m, y * m, sizes, m)
                assertEquals("${x}x$y at x$m", c(off.spanX * m, off.spanY * m), on)
            }
        }
    }

    @Test
    fun partCellSpansRoundUp() {
        // 3.5 x 1.25 cells at x4 shows as 4 x 2 cells
        assertEquals(c(16, 8), forSpans(14, 5, sizes, 4))
    }

    @Test
    fun neverTheOldSubCellDot() {
        // The bug: at x24 a 4x2 widget (96x48) got 4x3 sub-cells.
        val got = forSpans(96, 48, sizes, 24)
        assertTrue("container $got is under one cell", got.spanX >= 24 && got.spanY >= 24)
    }
}

/** The inner-screen picker's cards stay readable under glass (GlassOpacity.capColorAtLeast). */
class WidgetPickerCardOpacityTest {

    private fun alpha(c: Int) = (c ushr 24) and 0xFF

    @Test
    fun lowGlassOpacityIsRaisedToTheFloor() {
        val c = app.lawnchair.blur.GlassOpacity.capColorAtLeast(0xFF261D18.toInt(), 0.35f, 0.86f)
        assertEquals(Math.round(0.86f * 255), alpha(c))
        assertEquals(0x261D18, c and 0xFFFFFF)
    }

    @Test
    fun higherGlassOpacityIsKept() {
        val c = app.lawnchair.blur.GlassOpacity.capColorAtLeast(0xFF261D18.toInt(), 0.95f, 0.86f)
        assertEquals(Math.round(0.95f * 255), alpha(c))
    }

    @Test
    fun alreadyTranslucentColourIsNotMadeMoreOpaque() {
        val c = app.lawnchair.blur.GlassOpacity.capColorAtLeast(0x40261D18, 0.35f, 0.86f)
        assertEquals(0x40, alpha(c))
    }
}
