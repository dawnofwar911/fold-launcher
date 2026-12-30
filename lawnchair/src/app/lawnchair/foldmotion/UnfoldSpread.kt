package app.lawnchair.foldmotion

/**
 * Paper unfold's start pose, pure so it is unit tested (fold/tests): how far each item on home
 * starts pulled toward the hinge, so that it looks like the approved Concept A mockup on any
 * screen width and no two items ever overlap.
 *
 * The concept (work/anim-concept/render.py, a 540 px wide inner screen, 6 columns 88 px apart,
 * the nearest column's centre 44 px from the hinge) pulls an icon 14 + 10 × ring px toward the
 * hinge, ring 0 next to it and 2 at the outer edge, and scales it 0.92 → 1. As a share of the
 * screen that is 2.6% to 6.3% of the width: [conceptPullPx] keeps those proportions on the
 * device (1812 px: 47 to 114 px) with the ring worked out from the item's distance from the
 * hinge in concept units ([ring]), so a fine DIY grid with many narrow columns gets the same
 * spread as the mockup instead of 10 dp more per narrow column.
 *
 * Why items overlapped (build 266): the pull was 14 + 10 dp per *device* column (up to 44 dp) and
 * then capped item by item so nothing reached the hinge ([UnfoldHinge]). An item next to the
 * hinge was capped to a few px while its neighbour one column out still got its full 24 dp, so
 * the two were pushed into each other at the start ("icons folded into each other"); on a fine
 * grid the 10 dp a column step was also far more than the gap between items.
 *
 * Now, per half:
 * 1. Every item's wanted pull grows with its distance from the hinge at the concept's slope
 *    (10 px per 88 px, ~11%), so the pull alone shrinks each gap by at most that share.
 * 2. The hinge cap lowers the *whole half's* pull by one amount ([hingeShift]) instead of each
 *    item on its own, so the differences between neighbours (the spread) are kept and order is
 *    never reversed.
 * 3. A pair check ([solve]) runs the real curves (the stagger, overshoot and scale of every item,
 *    and the fold's foreshortening) over the run for every pair of neighbours in a row, and if
 *    any pair would come closer than min(rest gap / 2, [MIN_GAP_DP]) the half's pulls are scaled down
 *    together until none does. Logged as "unfold pose".
 */
object UnfoldSpread {

    /** The concept preview's width (px), the unit its numbers are in. */
    const val CONCEPT_WIDTH_PX = 540f

    /** The concept's pull for the column next to the hinge (px at [CONCEPT_WIDTH_PX]). */
    const val CONCEPT_PULL_PX = 14f

    /** The concept's extra pull a column further out (px). */
    const val CONCEPT_PULL_PER_RING_PX = 10f

    /** The concept's column pitch (px), and how far the nearest column's centre is from the hinge. */
    const val CONCEPT_PITCH_PX = 88f
    const val CONCEPT_NEAR_PX = 44f

    /** The concept's outer column (its ring 2): nothing is pulled further than that. */
    const val MAX_RING = 2f

    /** The concept's Glance pull (px at [CONCEPT_WIDTH_PX]). */
    const val CONCEPT_GLANCE_PULL_PX = 18f

    /**
     * Neighbours are never closer than this (dp) at any point, or than half their rest gap if
     * that is less (gaps shrink in proportion, never to nothing).
     */
    const val MIN_GAP_DP = 3f

    /** The share of a rest gap under [MIN_GAP_DP] that is always kept. */
    const val MIN_GAP_SHARE = 0.5f

    /** Progress samples for the pair check (plus t = 0). */
    const val SAMPLES = 72

    /**
     * An item's ring (0 next to the hinge, [MAX_RING] at the concept's outer column) from the
     * distance of its centre from the hinge [distPx] on a screen [screenWidthPx] wide.
     */
    fun ring(distPx: Float, screenWidthPx: Float): Float {
        if (screenWidthPx <= 0f || distPx.isNaN()) return 0f
        val conceptDist = kotlin.math.abs(distPx) * CONCEPT_WIDTH_PX / screenWidthPx
        return ((conceptDist - CONCEPT_NEAR_PX) / CONCEPT_PITCH_PX).coerceIn(0f, MAX_RING)
    }

    /** The concept's pull for an item at [ring] (14 + 10 × ring px at 540), scaled to [screenWidthPx]. */
    fun conceptPullPx(ring: Float, screenWidthPx: Float): Float =
        (CONCEPT_PULL_PX + CONCEPT_PULL_PER_RING_PX * ring.coerceIn(0f, MAX_RING)) / CONCEPT_WIDTH_PX * screenWidthPx.coerceAtLeast(0f)

    /** The concept's Glance pull scaled to [screenWidthPx]. */
    fun glancePullPx(screenWidthPx: Float): Float = CONCEPT_GLANCE_PULL_PX / CONCEPT_WIDTH_PX * screenWidthPx.coerceAtLeast(0f)

    /**
     * How much a half's pulls are all lowered by so every item keeps within its hinge cap
     * ([UnfoldHinge.maxPullPx]): the largest wanted − cap (0 if none is over). Lowering all by
     * one amount keeps the differences between neighbours, so nothing is pushed into another.
     */
    fun hingeShift(wanted: FloatArray, caps: FloatArray): Float {
        var shift = 0f
        for (i in wanted.indices) shift = maxOf(shift, wanted[i] - caps[i])
        return shift
    }

    /** [wanted] lowered by [shift], never below 0 (order and spacing are kept: differences only shrink). */
    fun shifted(wanted: Float, shift: Float): Float = (wanted - shift).coerceAtLeast(0f)

    /**
     * One item on a half for the pair check, all in root px at rest: its visual bounds, the x of
     * the point it scales about, its start scale (relative to its rest) and its settle curve
     * (1 at the start, 0 at rest), and which way is toward the hinge (+1 left half, -1 right).
     */
    class Item(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val pivotX: Float,
        val toward: Float,
        val startScale: Float,
        val curve: (Float) -> Float,
    )

    /** Two neighbours in a row that must not come closer than [minGap] (px, on the turned sheet). */
    class Neighbours(val near: Int, val far: Int, val restGap: Float, val minGap: Float)

    /** What [solve] decided for one half. */
    class Result(
        /** The pull for each item (px), in input order. */
        val pullPx: FloatArray,
        /** The share of the shifted pulls kept (1 = the concept's spread unchanged). */
        val factor: Float,
        /** Neighbour pairs checked. */
        val pairs: Int,
        /** Pairs still closer than their minimum at the factor chosen (0 unless even no pull overlaps). */
        val tooClose: Int,
        /** The smallest gap margin over the run at the chosen factor (gap − minimum, px). */
        val worstMarginPx: Float,
    )

    /**
     * The neighbour pairs on one half: two items whose rest bounds share a row band (they
     * overlap vertically) and sit side by side (apart horizontally). Items stacked in different
     * rows can't be pushed into each other (the pull is sideways, the scale only shrinks), and
     * items that already overlap at rest (a sticker on a widget) are left as they are.
     */
    fun pairs(items: List<Item>, minGapPx: Float): List<Neighbours> {
        val out = ArrayList<Neighbours>()
        for (a in items.indices) {
            for (b in a + 1 until items.size) {
                val p = items[a]
                val q = items[b]
                val vertical = minOf(p.bottom, q.bottom) - maxOf(p.top, q.top)
                if (vertical <= 0.5f) continue
                val gapPQ = q.left - p.right
                val gapQP = p.left - q.right
                if (gapPQ < -0.5f && gapQP < -0.5f) continue
                // "near" is the one nearer the hinge (it moves less)
                val pNearer = if (p.toward > 0f) p.right > q.right else p.left < q.left
                val near = if (pNearer) a else b
                val far = if (pNearer) b else a
                val gap = maxOf(gapPQ, gapQP).coerceAtLeast(0f)
                out += Neighbours(near, far, gap, minOf(gap * MIN_GAP_SHARE, minGapPx))
            }
        }
        return out
    }

    /**
     * The gap between the facing edges of [near] and [far] at progress [t] (px; < 0 overlap):
     * each scaled about its own pivot by its curve, the half foreshortened toward the hinge by
     * cos([angleDeg]) (the worst the fold can do to a gap: perspective only widens it on the
     * outer side), then each pulled toward the hinge by its pull × its curve.
     */
    fun gapAt(near: Item, far: Item, nearPull: Float, farPull: Float, hinge: Float, angleDeg: Float, t: Float): Float {
        val cn = near.curve(t)
        val cf = far.curve(t)
        val mn = startScaleAt(cn, near.startScale)
        val mf = startScaleAt(cf, far.startScale)
        val cos = foreshortening(angleDeg)
        fun x(item: Item, edge: Float, m: Float, c: Float, pull: Float): Float {
            val scaled = item.pivotX + (edge - item.pivotX) * m
            return hinge + (scaled - hinge) * cos + item.toward * pull * c
        }
        return if (near.toward > 0f) {
            // Left half: near is to the right of far
            x(near, near.left, mn, cn, nearPull) - x(far, far.right, mf, cf, farPull)
        } else {
            x(far, far.left, mf, cf, farPull) - x(near, near.right, mn, cn, nearPull)
        }
    }

    /**
     * An item's scale (relative to its rest) at settle value [c]: the start scale easing to 1,
     * never above 1 (the spring's overshoot moves an item but doesn't grow it, so two items that
     * touch at rest are never made to overlap by it). The device's apply() uses the same.
     */
    fun startScaleAt(c: Float, startScale: Float): Float = FoldMotionTimeline.scaleFor(c.coerceAtLeast(0f), startScale)

    /**
     * cos of the fold angle: how much the fold itself narrows a gap on screen (the whole half
     * turns as one sheet, so a gap and the items either side narrow together; the minimum a
     * pair must keep is measured on that turned sheet, so the fold alone never counts as too close).
     */
    fun foreshortening(angleDeg: Float): Float = kotlin.math.cos(Math.toRadians(kotlin.math.abs(angleDeg).toDouble().coerceIn(0.0, 89.0))).toFloat()

    /** The smallest (gap − minimum) over the run for [pulls] (px; < 0: some pair too close). */
    fun worstMargin(items: List<Item>, pairs: List<Neighbours>, pulls: FloatArray, hinge: Float, angle: (Float) -> Float): Float {
        var worst = Float.MAX_VALUE
        for (s in 0..SAMPLES) {
            val t = s / SAMPLES.toFloat()
            val deg = angle(t)
            val cos = foreshortening(deg)
            for (p in pairs) {
                val g = gapAt(items[p.near], items[p.far], pulls[p.near], pulls[p.far], hinge, deg, t) - p.minGap * cos
                if (g < worst) worst = g
            }
        }
        return if (worst == Float.MAX_VALUE) 0f else worst
    }

    /** How many pairs come closer than their minimum (by more than [tolPx]) at some point of the run. */
    fun tooClose(items: List<Item>, pairs: List<Neighbours>, pulls: FloatArray, hinge: Float, angle: (Float) -> Float, tolPx: Float = 0.05f): Int {
        var n = 0
        for (p in pairs) {
            var bad = false
            var s = 0
            while (!bad && s <= SAMPLES) {
                val t = s / SAMPLES.toFloat()
                val deg = angle(t)
                if (gapAt(items[p.near], items[p.far], pulls[p.near], pulls[p.far], hinge, deg, t) < p.minGap * foreshortening(deg) - tolPx) bad = true
                s++
            }
            if (bad) n++
        }
        return n
    }

    /**
     * The pulls for one half: [wantedPx] (already lowered for the hinge, see [hingeShift]) scaled
     * by the largest share in 0..1 at which no neighbour pair comes closer than its minimum
     * anywhere in the run ([angle]: the fold angle at progress t). With no pair too close the
     * concept's spread is kept as it is (factor 1).
     */
    fun solve(items: List<Item>, wantedPx: FloatArray, hinge: Float, minGapPx: Float, angle: (Float) -> Float): Result {
        val pairs = pairs(items, minGapPx)
        val pulls = FloatArray(items.size)
        fun at(f: Float): FloatArray {
            for (i in pulls.indices) pulls[i] = wantedPx[i] * f
            return pulls
        }
        if (pairs.isEmpty()) {
            at(1f)
            return Result(pulls.copyOf(), 1f, 0, 0, 0f)
        }
        var factor = 1f
        if (worstMargin(items, pairs, at(1f), hinge, angle) < -0.01f) {
            var lo = 0f
            var hi = 1f
            repeat(16) {
                val mid = (lo + hi) / 2f
                if (worstMargin(items, pairs, at(mid), hinge, angle) >= -0.01f) lo = mid else hi = mid
            }
            factor = lo
        }
        at(factor)
        val margin = worstMargin(items, pairs, pulls, hinge, angle)
        val bad = tooClose(items, pairs, pulls, hinge, angle)
        return Result(pulls.copyOf(), factor, pairs.size, bad, margin)
    }

    /**
     * Pairs of animated bounds (root px: minX, minY, maxX, maxY per item, 4 floats each) that
     * overlap by more than [tolPx] each way and didn't at rest ([restBounds], same layout).
     * For the "overlapping at t=0" and "during the run" counts in the log.
     */
    fun overlaps(bounds: FloatArray, restBounds: FloatArray, count: Int, tolPx: Float = 0.5f): Int {
        var n = 0
        for (a in 0 until count) {
            for (b in a + 1 until count) {
                if (overlapPx(bounds, a, b) > tolPx && overlapPx(restBounds, a, b) <= tolPx) n++
            }
        }
        return n
    }

    /** How far boxes [a] and [b] in [bounds] overlap (the smaller of the x and y overlaps; ≤ 0 apart). */
    fun overlapPx(bounds: FloatArray, a: Int, b: Int): Float {
        val ax0 = bounds[a * 4]
        val ay0 = bounds[a * 4 + 1]
        val ax1 = bounds[a * 4 + 2]
        val ay1 = bounds[a * 4 + 3]
        val bx0 = bounds[b * 4]
        val by0 = bounds[b * 4 + 1]
        val bx1 = bounds[b * 4 + 2]
        val by1 = bounds[b * 4 + 3]
        if (ax0.isNaN() || bx0.isNaN()) return 0f
        val ox = minOf(ax1, bx1) - maxOf(ax0, bx0)
        val oy = minOf(ay1, by1) - maxOf(ay0, by0)
        return minOf(ox, oy)
    }
}
