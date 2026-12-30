package app.lawnchair.foldmotion

/**
 * Paper unfold geometry, pure so it is unit tested (fold/tests): where a point of a half lands on
 * screen at a fold angle, how far the two halves' inner edges open or overlap at the hinge (the
 * seam), and how far the last frame before the end is from rest (the landing).
 *
 * The projection is the one Android's RenderNode uses for rotationY: the view is turned about its
 * pivot and seen from a camera on the pivot's axis, [focalPx] in front of it. Every folding view
 * (both pages, the dock icons, or each item of one wide page) gets the same pivot, a point on the
 * hinge line in root coordinates, and the same camera distance, so home projects as one sheet:
 * at the hinge both halves are at depth 0, so their inner edges stay where they are.
 */
object UnfoldSeam {

    /** The most the last frame before the end may be from rest (px). */
    const val LANDING_MAX_PX = 0.5f

    /** The most the last frame before the end may be from flat (degrees). */
    const val LANDING_MAX_DEG = 0.1f

    /**
     * The camera's distance in px as the RenderNode sees it: View.setCameraDistance(px) stores
     * px / dpi inches and Skia's camera works in points (72 an inch).
     */
    fun focalPx(cameraDistancePx: Float, densityDpi: Int): Float =
        72f * kotlin.math.abs(cameraDistancePx) / densityDpi.coerceAtLeast(1)

    /** How much nearer the viewer a point [dx] px from the pivot comes at [angleDeg] (a valley fold). */
    private fun depth(dx: Float, angleDeg: Float): Float =
        kotlin.math.abs(dx) * kotlin.math.sin(Math.toRadians(kotlin.math.abs(angleDeg).toDouble())).toFloat()

    /** Perspective scale of a point [dx] from the pivot at [angleDeg]. */
    fun perspective(dx: Float, angleDeg: Float, focal: Float): Float {
        val f = focal.coerceAtLeast(1f)
        val d = depth(dx, angleDeg).coerceAtMost(f * 0.9f)
        return f / (f - d)
    }

    /** Where a point [dx] px right of the pivot lands horizontally (px from the pivot). */
    fun projectX(dx: Float, angleDeg: Float, focal: Float): Float =
        dx * kotlin.math.cos(Math.toRadians(angleDeg.toDouble())).toFloat() * perspective(dx, angleDeg, focal)

    /** Where a point [dy] px below the pivot, [dx] across, lands vertically (px from the pivot). */
    fun projectY(dx: Float, dy: Float, angleDeg: Float, focal: Float): Float = dy * perspective(dx, angleDeg, focal)

    /**
     * How far the seam opens (positive) or overlaps (negative) beyond its gap at rest, in px, for
     * a left half whose inner edge is [leftInner] px left of the shared pivot and a right half
     * whose inner edge is [rightInner] px right of it, both folding by [angleDeg].
     */
    fun seamOpening(leftInner: Float, rightInner: Float, angleDeg: Float, focal: Float): Float {
        val l = projectX(-kotlin.math.abs(leftInner), angleDeg, focal)
        val r = projectX(kotlin.math.abs(rightInner), angleDeg, focal)
        return (r - l) - (kotlin.math.abs(leftInner) + kotlin.math.abs(rightInner))
    }

    /**
     * How far (px) a point [reach] px from the pivot (horizontally) and [halfHeight] px from it
     * vertically is from where it rests, at [angleDeg]: the fold's share of a frame's distance
     * from rest.
     */
    fun foldOffsetPx(reach: Float, halfHeight: Float, angleDeg: Float, focal: Float): Float {
        val x = kotlin.math.abs(projectX(reach, angleDeg, focal) - reach)
        val y = kotlin.math.abs(projectY(reach, halfHeight, angleDeg, focal) - halfHeight)
        return maxOf(x, y)
    }

    /**
     * How far (px) a moving item is from rest at progress [t]: its fold (the item [reach] px from
     * the pivot, [halfHeight] from it vertically) plus its settle [settle] (1 at the start, 0 at
     * rest) times its pull [pullPx] and its scale gap ([startScale] over [sizePx]).
     */
    fun itemOffsetPx(
        angleDeg: Float,
        reach: Float,
        halfHeight: Float,
        focal: Float,
        settle: Float,
        pullPx: Float,
        startScale: Float,
        sizePx: Float,
    ): Float = foldOffsetPx(reach, halfHeight, angleDeg, focal) +
        kotlin.math.abs(settle) * pullPx +
        kotlin.math.abs(settle) * (1f - startScale) * sizePx / 2f

    /** Whether a last frame [px] / [deg] from rest is close enough that the end shows no jump. */
    fun landsClean(px: Float, deg: Float): Boolean =
        px < LANDING_MAX_PX && kotlin.math.abs(deg) < LANDING_MAX_DEG
}
