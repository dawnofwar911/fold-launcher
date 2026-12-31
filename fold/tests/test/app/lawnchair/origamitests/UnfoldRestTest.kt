package app.lawnchair.origamitests

import app.lawnchair.foldmotion.UnfoldPose
import app.lawnchair.foldmotion.UnfoldRest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Paper Unfold ends with home exactly where Launcher puts it: the rest translation is the sum
 * of Launcher's own translate-delegate parts (not a value saved at the start), and the end-of-run
 * check names every view and property that isn't at rest.
 */
class UnfoldRestTest {

    @Test fun restTranslationIsTheDelegateSum() {
        // No parts set: rest is 0, whatever the view was at when the run started
        assertEquals(0f, UnfoldRest.translationRest(FloatArray(9)), 0f)
        // Widget centring (index 4) + dock bubble adjustment (index 3) are kept
        val parts = FloatArray(9).also { it[3] = 12f; it[4] = -4.5f }
        assertEquals(7.5f, UnfoldRest.translationRest(parts), 1e-4f)
        // A delegate with fewer parts reads NaN for the missing ones, which don't count
        val short = floatArrayOf(2f, Float.NaN, 3f, Float.NaN)
        assertEquals(5f, UnfoldRest.translationRest(short), 1e-4f)
        println("tests: unfold rest translation 3 cases")
    }

    @Test fun atRestHasNoDeviations() {
        val rest = UnfoldPose(rotation = 12f, scaleX = 1.2f, scaleY = 1.2f, translationX = 7.5f)
        // Within tolerance (sub-pixel, float noise from the last frame)
        val now = rest.copy(rotationY = 0.01f, scaleX = 1.2005f, translationX = 7.7f)
        assertTrue(UnfoldRest.deviations("icon[0] BubbleTextView@1", now, rest).isEmpty())
        assertEquals(
            "unfold rest check (end): all 35 views at rest",
            UnfoldRest.summary("end", 35, emptyList()),
        )
    }

    @Test fun offRestNamesViewPropertyAndValue() {
        val rest = UnfoldPose()
        val now = UnfoldPose(
            rotationY = 3.2f,
            scaleX = 0.94f,
            scaleY = 0.94f,
            translationY = 18f,
            hardwareLayer = true,
            highFrameRate = true,
        )
        val off = UnfoldRest.deviations("page0 CellLayout@ab", now, rest)
        assertEquals(6, off.size)
        assertTrue(off.contains("page0 CellLayout@ab rotationY=3.20 (rest 0.00)"))
        assertTrue(off.contains("page0 CellLayout@ab scaleX=0.94 (rest 1.00)"))
        assertTrue(off.contains("page0 CellLayout@ab translationY=18.00 (rest 0.00)"))
        assertTrue(off.contains("page0 CellLayout@ab layer=hardware (rest none)"))
        assertTrue(off.contains("page0 CellLayout@ab frameRate=high (rest as before)"))
        // A NaN (a broken frame) is never taken for rest
        assertEquals(1, UnfoldRest.deviations("x", UnfoldPose(translationX = Float.NaN), rest).size)
    }

    @Test fun summaryListsAndCaps() {
        val off = (1..20).map { "icon[$it] BubbleTextView@$it scaleX=0.90 (rest 1.00)" }
        val line = UnfoldRest.summary("+500 ms", 41, off, max = 16)
        assertTrue(line.startsWith("unfold rest check (+500 ms): 20 off rest across 41 views: icon[1] "))
        assertTrue(line.endsWith(" (+4 more)"))
        assertFalse(line.contains("icon[17]"))
    }

    @Test fun relayoutDetection() {
        assertFalse(UnfoldRest.boundsChanged(0, 0, 100, 200, 0, 0, 100, 200))
        assertTrue(UnfoldRest.boundsChanged(0, 0, 120, 200, 0, 0, 100, 200)) // resized
        assertTrue(UnfoldRest.boundsChanged(10, 0, 110, 200, 0, 0, 100, 200)) // moved
    }
}
