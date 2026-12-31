package app.lawnchair.origamitests

import app.lawnchair.foldmotion.FoldMotionTimeline as T
import app.lawnchair.foldmotion.UnfoldHinge
import app.lawnchair.foldmotion.UnfoldHinge.Side
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Paper unfold never slices an item at the hinge: each item belongs wholly to one half (the one
 * holding its centre, or flat as one piece when it really sits across), and the cascade's pull
 * toward the hinge is capped so the item's near edge stays on its own side for the whole run.
 */
class UnfoldHingeTest {

    // Fold8 inner screen: ~1812 px wide, hinge at 906, density 2.625
    private val density = 2.625f
    private val hinge = 906f
    private val margin = UnfoldHinge.MARGIN_DP * density

    @Test fun eachItemBelongsWhollyToOneHalf() {
        assertEquals(Side.LEFT, UnfoldHinge.side(745f, 895f, hinge)) // the clock widget at rest
        assertEquals(Side.RIGHT, UnfoldHinge.side(935f, 1062f, hinge)) // the Money folder at rest
        assertEquals(Side.LEFT, UnfoldHinge.side(800f, hinge, hinge)) // touching the line
        assertEquals(Side.RIGHT, UnfoldHinge.side(hinge, 1000f, hinge))
        // Over by under a pixel: the half with its centre
        assertEquals(Side.LEFT, UnfoldHinge.side(800f, hinge + 0.5f, hinge))
        assertEquals(Side.RIGHT, UnfoldHinge.side(hinge - 0.5f, 1000f, hinge))
        // Really across (a wide widget in the middle of one wide page): one flat piece
        assertEquals(Side.ACROSS, UnfoldHinge.side(600f, 1200f, hinge))
        assertEquals(Side.ACROSS, UnfoldHinge.side(hinge - 40f, hinge + 2f, hinge))
        // A bigger minimum: the side holding most of it
        assertEquals(Side.LEFT, UnfoldHinge.side(hinge - 40f, hinge + 2f, hinge, acrossMinPx = 8f))
    }

    @Test fun theScreenshotCaseNoLongerCrossesTheHinge() {
        // The clock widget rested ~11 px left of the hinge, 150 px wide (pivot centre); the old
        // pull for the column next to the hinge was 14 dp = 36.75 px, so at the start it went
        // ~20 px over the line and the page clip cut it in two.
        val gap = 11f
        val arm = 75f
        val wanted = T.iconPullDp(0f) * density
        val old = UnfoldHinge.nearEdgeGapPx(gap, arm, 1f, T.ICON_START_SCALE, 0f, 1f, wanted)
        assertTrue("old pull crossed the hinge ($old px)", old < 0f)
        val max = UnfoldHinge.maxPullPx(gap, arm, 1f, T.ICON_START_SCALE, T.FOLD_START_DEG, margin)
        val pull = UnfoldHinge.cappedPull(wanted, max)
        assertTrue("capped ($pull < $wanted)", pull < wanted)
        for (deg in 0..32) {
            val g = UnfoldHinge.nearEdgeGapPx(gap, arm, 1f, T.ICON_START_SCALE, deg.toFloat(), 1f, pull)
            assertTrue("near edge $g px from the hinge at $deg°", g >= margin - 1e-3f)
        }
    }

    @Test fun nearEdgeStaysOnItsSideForTheWholeRun() {
        // Every ring and row, a range of gaps, widths and own scales, over the real curves
        for (ring in 0..4) {
            for (row in 0..8) {
                for (gap in listOf(0f, 2f, 5f, 11f, 20f, 40f, 80f, 200f)) {
                    for (arm in listOf(20f, 75f, 200f, 400f)) {
                        for (own in listOf(0.6f, 1f, 1.2f)) {
                            val wanted = T.iconPullDp(ring.toFloat()) * density
                            val pull = UnfoldHinge.cappedPull(wanted, UnfoldHinge.maxPullPx(gap, arm, own, T.ICON_START_SCALE, T.FOLD_START_DEG, margin))
                            var t = 0f
                            while (t <= 1f) {
                                val c = T.iconCascade(t, ring.toFloat(), row)
                                assertTrue("cascade above its start ($c at t=$t)", c <= 1f + 1e-4f)
                                val g = UnfoldHinge.nearEdgeGapPx(gap, arm, own, T.ICON_START_SCALE, T.foldAngle(t), c, pull)
                                // At rest it is where it rests (a gap under the margin stays as it is).
                                // In the spring's overshoot (c < 0) the item is a hair bigger than at
                                // rest, which can bring its near edge in by its own growth (k·|c|),
                                // under a pixel even for the biggest item (see overshootIsTiny).
                                val cos = kotlin.math.cos(Math.toRadians(T.foldAngle(t).toDouble())).toFloat()
                                val growth = if (c < 0f) (1f - T.ICON_START_SCALE) * own * arm * -c * cos else 0f
                                val floor = minOf(margin, gap * cos) - growth
                                assertTrue(
                                    "ring $ring row $row gap $gap arm $arm own $own: near edge $g px at t=$t (pull $pull)",
                                    g >= floor - 1e-3f,
                                )
                                t += 1f / 240f
                            }
                        }
                    }
                }
            }
        }
    }

    @Test fun overshootIsLight() {
        // The cascade's spring barely goes past rest (about 8%), so the overshoot growth that
        // nearEdgeStaysOnItsSideForTheWholeRun allows is a small fraction of the item's own
        // scale-down (k): 0.6 px for an icon, ~3 px for a 400 px-arm widget resting right on
        // the margin, and the halves' clips are lifted while it runs so even that isn't cut.
        var lowest = 0f
        for (ring in 0..4) {
            for (row in 0..8) {
                var t = 0f
                while (t < 1f) {
                    lowest = minOf(lowest, T.iconCascade(t, ring.toFloat(), row))
                    t += 1f / 480f
                }
            }
        }
        assertTrue("overshoot $lowest", lowest > -0.10f)
    }

    @Test fun itemsAwayFromTheHingeKeepTheirFullPull() {
        // One column in (gap ~ a cell, 178 px): the cascade is unchanged
        val wanted = T.iconPullDp(1f) * density
        val max = UnfoldHinge.maxPullPx(90f, 62f, 1f, T.ICON_START_SCALE, T.FOLD_START_DEG, margin)
        assertEquals(wanted, UnfoldHinge.cappedPull(wanted, max), 0f)
        // The Glance's pull, far from the hinge
        val g = T.GLANCE_PULL_DP * density
        assertEquals(g, UnfoldHinge.cappedPull(g, UnfoldHinge.maxPullPx(300f, 400f, 1f, T.GLANCE_START_SCALE, T.FOLD_START_DEG, margin)), 0f)
        // Never negative, never more than wanted
        assertEquals(0f, UnfoldHinge.maxPullPx(0f, 0f, 1f, 1f, T.FOLD_START_DEG, margin), 0f)
        assertEquals(0f, UnfoldHinge.cappedPull(10f, -5f), 0f)
        assertEquals(0f, UnfoldHinge.maxPullPx(Float.NaN, 10f, 1f, 0.9f, 32f, margin), 0f)
    }

    @Test fun overTheHingeIsMeasuredFromTheItemsOwnSide() {
        assertEquals(0f, UnfoldHinge.overHingePx(Side.LEFT, 700f, hinge, hinge), 0f)
        assertEquals(12f, UnfoldHinge.overHingePx(Side.LEFT, 700f, hinge + 12f, hinge), 1e-4f)
        assertEquals(0f, UnfoldHinge.overHingePx(Side.RIGHT, hinge, 1100f, hinge), 0f)
        assertEquals(30f, UnfoldHinge.overHingePx(Side.RIGHT, hinge - 30f, 1100f, hinge), 1e-4f)
        assertEquals(0f, UnfoldHinge.overHingePx(Side.ACROSS, 0f, 2000f, hinge), 0f)
    }

    @Test fun theLogSaysWhatStraddledWhatWasCappedAndWhatCrossed() {
        val clean = UnfoldHinge.summary(36, emptyList(), emptyList(), emptyList(), listOf("workspace (children)"), emptyList())
        assertTrue(clean, clean.contains("36 pieces"))
        assertTrue(clean, clean.contains("at rest across the hinge: none"))
        assertTrue(clean, clean.contains("pull capped: none"))
        assertTrue(clean, clean.contains("clips lifted: workspace (children)"))
        assertTrue(clean, clean.contains("crossed the hinge during the run: none"))
        val busy = UnfoldHinge.summary(
            36,
            listOf("still[3] AppWidgetHostView@x"),
            listOf("icon[4] FolderIcon@y right"),
            listOf("icon[5] clock: 37->9 px"),
            emptyList(),
            listOf("icon[5] left over 1.2 px at t=0.10"),
        )
        assertTrue(busy, busy.contains("at rest across the hinge: 2"))
        assertTrue(busy, busy.contains("flat as one piece: still[3]"))
        assertTrue(busy, busy.contains("to the half with its centre: icon[4]"))
        assertTrue(busy, busy.contains("pull capped: 1"))
        assertTrue(busy, busy.contains("clips lifted: none"))
        assertTrue(busy, busy.contains("during the run: 1 (icon[5]"))
    }
}
