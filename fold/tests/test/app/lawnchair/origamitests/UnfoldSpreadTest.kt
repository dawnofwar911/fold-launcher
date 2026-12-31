package app.lawnchair.origamitests

import app.lawnchair.foldmotion.FoldMotionTimeline as T
import app.lawnchair.foldmotion.UnfoldHinge
import app.lawnchair.foldmotion.UnfoldSpread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Paper unfold's start pose ([UnfoldSpread]): the pull toward the hinge keeps Concept A's
 * proportions on the device's screen width, and no two items ever overlap at the start or at any
 * point of the run, whatever the grid (Alex, build 266: "at the start some icons are folded into
 * each other").
 */
class UnfoldSpreadTest {

    // Fold8 inner screen: ~1812 px wide, hinge at 906, density 2.625
    private val width = 1812f
    private val hinge = 906f
    private val density = 2.625f
    private val minGap = UnfoldSpread.MIN_GAP_DP * density
    private val margin = UnfoldHinge.MARGIN_DP * density
    private val angle: (Float) -> Float = { T.foldAngle(it) }

    @Test fun pullKeepsTheConceptProportionsOfTheScreenWidth() {
        // The concept: 14 + 10 × ring px on a 540 px screen, ring 0..2 (2.6% to 6.3% of the width)
        assertEquals(14f, UnfoldSpread.conceptPullPx(0f, 540f), 1e-4f)
        assertEquals(34f, UnfoldSpread.conceptPullPx(2f, 540f), 1e-4f)
        assertEquals(0.0259f, UnfoldSpread.conceptPullPx(0f, width) / width, 1e-3f)
        assertEquals(0.0630f, UnfoldSpread.conceptPullPx(2f, width) / width, 1e-3f)
        // Never further than the concept's outer column
        assertEquals(UnfoldSpread.conceptPullPx(2f, width), UnfoldSpread.conceptPullPx(5f, width), 1e-4f)
        // The ring from the distance in screen widths: the concept's columns at 44, 132, 220 px
        assertEquals(0f, UnfoldSpread.ring(44f, 540f), 1e-4f)
        assertEquals(1f, UnfoldSpread.ring(132f, 540f), 1e-4f)
        assertEquals(2f, UnfoldSpread.ring(220f, 540f), 1e-4f)
        assertEquals(1f, UnfoldSpread.ring(132f * width / 540f, width), 1e-3f)
        assertEquals(UnfoldSpread.ring(-300f, width), UnfoldSpread.ring(300f, width), 1e-6f)
        // The Glance: 18 px at 540
        assertEquals(18f / 540f * width, UnfoldSpread.glancePullPx(width), 1e-3f)
    }

    @Test fun pullGrowsSlowerThanTheDistanceSoGapsOnlyShrinkByAShare() {
        // Pull per px of distance from the hinge is the concept's 10 px per 88 px column
        var last = UnfoldSpread.conceptPullPx(UnfoldSpread.ring(0f, width), width)
        var d = 0f
        while (d < hinge) {
            d += 10f
            val p = UnfoldSpread.conceptPullPx(UnfoldSpread.ring(d, width), width)
            assertTrue("pull never decreases outward", p >= last - 1e-4f)
            assertTrue("pull grows at most 10/88 of the distance (${p - last} over 10 px)", p - last <= 10f * 10f / 88f + 1e-3f)
            last = p
        }
    }

    @Test fun hingeShiftLowersTheHalfAsOneAndKeepsTheSpread() {
        val wanted = floatArrayOf(47f, 64f, 81f, 98f)
        val caps = floatArrayOf(16f, 200f, 300f, 400f)
        val shift = UnfoldSpread.hingeShift(wanted, caps)
        assertEquals(31f, shift, 1e-4f)
        val shifted = wanted.map { UnfoldSpread.shifted(it, shift) }
        for (i in wanted.indices) assertTrue(shifted[i] <= caps[i] + 1e-4f)
        // Differences between neighbours kept (the old per-item cap made 47 -> 16 next to 64)
        for (i in 1 until wanted.size) assertEquals(wanted[i] - wanted[i - 1], shifted[i] - shifted[i - 1], 1e-4f)
        assertEquals(0f, UnfoldSpread.hingeShift(wanted, FloatArray(4) { 500f }), 0f)
    }

    /** A left half of [cols] × [rows] items [itemW] wide in cells [cellW] wide, the first [hingeGap] px from the hinge. */
    private fun leftHalf(cols: Int, rows: Int, cellW: Float, itemW: Float, hingeGap: Float): Pair<List<UnfoldSpread.Item>, FloatArray> {
        val items = ArrayList<UnfoldSpread.Item>()
        val wanted = ArrayList<Float>()
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val right = hinge - hingeGap - c * cellW - (cellW - itemW) / 2f
                val left = right - itemW
                val cx = (left + right) / 2f
                val ring = UnfoldSpread.ring(hinge - cx, width)
                items += UnfoldSpread.Item(left, r * 220f, right, r * 220f + 180f, cx, 1f, T.ICON_START_SCALE) { T.iconCascade(it, ring, r) }
                wanted += UnfoldSpread.conceptPullPx(ring, width)
            }
        }
        // The hinge, as the device does it: one shift for the half
        val caps = FloatArray(items.size) { i ->
            val it = items[i]
            UnfoldHinge.maxPullPx(hinge - it.right, (it.right - it.left) / 2f, 1f, T.ICON_START_SCALE, T.FOLD_START_DEG, margin)
        }
        val w = wanted.toFloatArray()
        val shift = UnfoldSpread.hingeShift(w, caps)
        return items to FloatArray(w.size) { UnfoldSpread.shifted(w[it], shift) }
    }

    @Test fun noNeighboursOverlapAtTheStartOrDuringTheRun() {
        // Roomy icons (the concept's look), tight icons, a fine DIY grid and touching items
        val layouts = listOf(
            listOf(5f, 160f, 120f, 40f),
            listOf(5f, 160f, 130f, 30f),
            listOf(6f, 150f, 140f, 11f),
            listOf(8f, 110f, 108f, 11f),
            listOf(12f, 75f, 74f, 5f),
            listOf(6f, 150f, 150f, 0f),
        )
        for ((cols, cellW, itemW, gap) in layouts) {
            val (items, wanted) = leftHalf(cols.toInt(), 3, cellW, itemW, gap)
            val result = UnfoldSpread.solve(items, wanted, hinge, minGap, angle)
            assertEquals("no pair too close ($cols cols, $itemW in $cellW)", 0, result.tooClose)
            assertTrue("closest margin ${result.worstMarginPx} px", result.worstMarginPx >= -0.05f)
            for (i in wanted.indices) assertTrue(result.pullPx[i] <= wanted[i] + 1e-4f)
            // At t = 0 every pair is apart (no overlap, at least min(rest gap / 2, 4 dp) foreshortened)
            for (p in UnfoldSpread.pairs(items, minGap)) {
                val g = UnfoldSpread.gapAt(items[p.near], items[p.far], result.pullPx[p.near], result.pullPx[p.far], hinge, angle(0f), 0f)
                assertTrue("gap at t=0 $g px", g >= 0f)
            }
        }
    }

    @Test fun roomyIconsKeepTheConceptsFullSpread() {
        // Icons with room between them (like the mockup) are not scaled down at all
        val (items, wanted) = leftHalf(5, 3, 180f, 120f, 50f)
        val result = UnfoldSpread.solve(items, wanted, hinge, minGap, angle)
        assertEquals(1f, result.factor, 1e-4f)
        assertEquals(UnfoldSpread.conceptPullPx(2f, width), result.pullPx.maxOrNull() ?: 0f, 1e-3f)
    }

    @Test fun theOldPerItemCapPushedNeighboursTogether() {
        // Build 266: the column next to the hinge capped to ~16 px while the next one kept 24 dp
        // (63 px): with icon views 10 px apart they overlapped at the start
        val near = UnfoldSpread.Item(760f, 0f, 896f, 180f, 828f, 1f, T.ICON_START_SCALE) { T.iconCascade(it, 0f, 0) }
        val far = UnfoldSpread.Item(614f, 0f, 750f, 180f, 682f, 1f, T.ICON_START_SCALE) { T.iconCascade(it, 1f, 0) }
        val old = UnfoldSpread.gapAt(near, far, 16f, T.iconPullDp(1f) * density, hinge, angle(0f), 0f)
        assertTrue("old pose overlapped ($old px)", old < 0f)
        val items = listOf(near, far)
        val caps = floatArrayOf(16f, 1000f)
        val wanted = floatArrayOf(UnfoldSpread.conceptPullPx(0f, width), UnfoldSpread.conceptPullPx(UnfoldSpread.ring(906f - 682f, width), width))
        val shift = UnfoldSpread.hingeShift(wanted, caps)
        val shifted = FloatArray(2) { UnfoldSpread.shifted(wanted[it], shift) }
        val result = UnfoldSpread.solve(items, shifted, hinge, minGap, angle)
        assertEquals(0, result.tooClose)
        assertTrue(result.pullPx[0] <= 16f + 1e-3f)
        for (s in 0..UnfoldSpread.SAMPLES) {
            val t = s / UnfoldSpread.SAMPLES.toFloat()
            assertTrue(UnfoldSpread.gapAt(near, far, result.pullPx[0], result.pullPx[1], hinge, angle(t), t) >= 0f)
        }
    }

    @Test fun rightHalfMirrors() {
        val near = UnfoldSpread.Item(916f, 0f, 1052f, 180f, 984f, -1f, T.ICON_START_SCALE) { T.iconCascade(it, 0f, 0) }
        val far = UnfoldSpread.Item(1062f, 0f, 1198f, 180f, 1130f, -1f, T.ICON_START_SCALE) { T.iconCascade(it, 1f, 0) }
        val pairs = UnfoldSpread.pairs(listOf(far, near), minGap)
        assertEquals(1, pairs.size)
        assertEquals(1, pairs[0].near) // near is the one nearer the hinge
        assertEquals(10f, pairs[0].restGap, 1e-4f)
        // At rest the gap is the rest gap
        assertEquals(10f, UnfoldSpread.gapAt(near, far, 0f, 0f, hinge, 0f, 1f), 1e-3f)
        // Pulling the far one more than the near one closes it
        assertTrue(UnfoldSpread.gapAt(near, far, 0f, 30f, hinge, 0f, 0f) < 10f)
    }

    @Test fun stackedAndOverlappingItemsAreNotNeighbours() {
        val top = UnfoldSpread.Item(700f, 0f, 850f, 180f, 775f, 1f, 0.92f) { 1f }
        val below = UnfoldSpread.Item(700f, 200f, 850f, 380f, 775f, 1f, 0.92f) { 1f }
        val sticker = UnfoldSpread.Item(720f, 20f, 800f, 100f, 760f, 1f, 0.92f) { 1f }
        assertTrue(UnfoldSpread.pairs(listOf(top, below, sticker), minGap).isEmpty())
    }

    @Test fun overlapCountIgnoresPairsAlreadyOverlappingAtRest() {
        // Boxes: a, b side by side at rest; c on top of a at rest (a sticker)
        val rest = floatArrayOf(0f, 0f, 100f, 100f, 110f, 0f, 210f, 100f, 10f, 10f, 50f, 50f)
        val now = floatArrayOf(0f, 0f, 100f, 100f, 95f, 0f, 195f, 100f, 10f, 10f, 50f, 50f)
        assertEquals(0, UnfoldSpread.overlaps(rest, rest, 3))
        assertEquals(1, UnfoldSpread.overlaps(now, rest, 3))
        val untracked = now.copyOf().also { it[4] = Float.NaN }
        assertEquals(0, UnfoldSpread.overlaps(untracked, rest, 3))
    }
}
