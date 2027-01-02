package app.lawnchair.origamitests

import app.lawnchair.dock.DockForegroundRules
import app.lawnchair.dock.DockRect
import app.lawnchair.dock.DockSplitCheck
import app.lawnchair.dock.DockSplitSide
import app.lawnchair.dock.DockWindowBox
import app.lawnchair.dock.DockWindowsResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Origami Dock's "did it split?" check (`DockSplitCheck`) on the window lists of real debug
 * reports (Fold8 Ultra inner screen, 2256 × 2504 px): what a window list reads as, the split's
 * orientation, its log description and which app is on each half.
 */
class DockSplitCheckTest {
    private val w = 2256
    private val h = 2504

    private fun app(l: Int, t: Int, r: Int, b: Int, pkg: String? = null) = DockWindowBox(DockForegroundRules.WINDOW_APPLICATION, DockRect(l, t, r, b), pkg)
    private fun divider(l: Int, t: Int, r: Int, b: Int) = DockWindowBox(DockForegroundRules.WINDOW_SPLIT_DIVIDER, DockRect(l, t, r, b))

    private class Row(val why: String, val expected: DockWindowsResult, vararg val boxes: DockWindowBox)

    @Test fun windowListClassifies() {
        val rows = listOf(
            // ---- full screen ----
            Row("build 281: one full-screen window 600 ms after the adjacent launch", DockWindowsResult.FULL_SCREEN, app(0, 0, w, h)),
            Row("a translucent activity over its app is still full screen", DockWindowsResult.FULL_SCREEN, app(0, 0, w, h), app(0, 0, w, h)),
            Row("build 313 03:53:22: Samsung Settings' two panes are one app", DockWindowsResult.FULL_SCREEN, app(857, 0, w, h), app(0, 0, 857, h)),
            Row("build 313: the two panes with packages read", DockWindowsResult.FULL_SCREEN, app(857, 0, w, h, "com.android.settings"), app(0, 0, 857, h, "com.android.settings")),
            // ---- split ----
            Row("left | right", DockWindowsResult.SPLIT, app(0, 0, 1120, h), app(1136, 0, w, h)),
            Row("uneven divider (One UI lets the user drag it)", DockWindowsResult.SPLIT, app(0, 0, 820, h), app(836, 0, w, h)),
            Row("left | right with the divider listed", DockWindowsResult.SPLIT, app(0, 0, 1120, h), divider(1120, 0, 1136, h), app(1136, 0, w, h)),
            Row("build 292 23:07:09: top | bottom", DockWindowsResult.SPLIT, app(0, 0, w, 1244), app(0, 1260, w, h)),
            Row("top | bottom, other order", DockWindowsResult.SPLIT, app(0, 1260, w, h), app(0, 0, w, 1244)),
            Row("build 292 23:08:51: one half with the divider, the other not listed yet", DockWindowsResult.SPLIT, app(0, 0, 1120, h), divider(1120, 0, 1136, h)),
            Row("build 313 03:53:01: right half listed first, with divider", DockWindowsResult.SPLIT, app(1136, 0, w, h), app(0, 0, 1120, h), divider(1120, 0, 1136, h)),
            Row("build 313: the divider not listed, the 16 px gap still says split", DockWindowsResult.SPLIT, app(1136, 0, w, h), app(0, 0, 1120, h)),
            Row("build 313: two different apps edge to edge", DockWindowsResult.SPLIT, app(0, 0, 1128, h, "com.readdle.spark"), app(1128, 0, w, h, "com.spotify.music")),
            Row(
                "build 313: a pane app inside one half of a split",
                DockWindowsResult.SPLIT,
                app(0, 0, 1120, h, "com.readdle.spark"), app(1136, 0, 1500, h, "com.android.settings"), app(1500, 0, w, h, "com.android.settings"), divider(1120, 0, 1136, h),
            ),
            // ---- settling ----
            Row("build 292 23:07:08: overlapping halves sliding in", DockWindowsResult.SETTLING, app(0, 1111, w, h), app(24, 13, 2232, 1231)),
            Row("build 292 23:08:50: half a split, its partner not there yet", DockWindowsResult.SETTLING, app(27, 61, 1093, 2443)),
            Row("build 292 23:09:02: a window shrinking", DockWindowsResult.SETTLING, app(0, 0, 1974, h), app(1182, 102, 2210, 2402)),
            Row("build 292: a divider over a still full-screen app is the split animating in", DockWindowsResult.SETTLING, app(0, 0, w, h), divider(1120, 0, 1136, h)),
            // ---- pop-up / unknown ----
            Row("a pop-up over a full-screen app", DockWindowsResult.POPUP, app(0, 0, w, h), app(300, 400, 1500, 1800)),
            Row("a pop-up over a split", DockWindowsResult.POPUP, app(0, 0, 1120, h), app(1136, 0, w, h), app(500, 500, 1500, 1500)),
            Row("no app windows", DockWindowsResult.UNKNOWN),
        )
        for (r in rows) assertEquals(r.why, r.expected, DockSplitCheck.result(r.boxes.toList(), w, h))
    }

    @Test fun orientationAndDescription() {
        assertEquals("top | bottom", DockSplitCheck.orientation(listOf(app(0, 0, w, 1244), app(0, 1260, w, h)), w, h))
        assertEquals("left | right", DockSplitCheck.orientation(listOf(app(0, 0, 1120, h), app(1136, 0, w, h)), w, h))
        assertNull(DockSplitCheck.orientation(listOf(app(0, 0, w, h)), w, h))
        // build 313: one app's panes are no split
        assertNull(DockSplitCheck.orientation(listOf(app(857, 0, w, h), app(0, 0, 857, h)), w, h))
        assertEquals("2 app windows [0,0][1120,2504] [1136,0][2256,2504]", DockSplitCheck.describe(listOf(app(0, 0, 1120, h), app(1136, 0, w, h))))
        assertTrue(DockSplitCheck.describe(listOf(app(857, 0, w, h), app(0, 0, 857, h))).contains("panes of one app"))
    }

    @Test fun theAppOnEachHalf() {
        val boxes = listOf(app(0, 0, 1120, h, "dev.dawnofwar911.foldlauncher"), app(1136, 0, w, h, "com.readdle.spark"), divider(1120, 0, 1136, h))
        assertEquals("dev.dawnofwar911.foldlauncher", DockSplitCheck.packageOnSide(boxes, DockSplitSide.LEFT, w, h))
        assertEquals("com.readdle.spark", DockSplitCheck.packageOnSide(boxes, DockSplitSide.RIGHT, w, h))
        val stacked = listOf(app(0, 0, w, 1244, "a"), app(0, 1260, w, h, "b"))
        assertEquals("a", DockSplitCheck.packageOnSide(stacked, DockSplitSide.LEFT, w, h))
        assertEquals("b", DockSplitCheck.packageOnSide(stacked, DockSplitSide.RIGHT, w, h))
        assertNull(DockSplitCheck.packageOnSide(listOf(app(0, 0, 1120, h), app(1136, 0, w, h)), DockSplitSide.LEFT, w, h))
    }
}
