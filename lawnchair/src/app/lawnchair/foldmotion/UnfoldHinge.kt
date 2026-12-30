package app.lawnchair.foldmotion

/**
 * Paper unfold and the hinge line, pure so it is unit tested (fold/tests): which half each item
 * belongs to, how far its cascade may pull it toward the hinge without crossing it, and how far
 * an item's animated bounds went over the hinge (logged).
 *
 * Why: the halves are two separate clipped surfaces (two panels: each page's item container
 * clips to its bounds, and the workspace clips each page to its bounds; the inner edges of both
 * sit at the hinge). The cascade pulled every item toward the hinge (14 dp + 10 dp a column from
 * it), so an item resting a few px from the hinge was pushed over it and sliced at the hinge
 * line mid-run ("cut in the middle"). Now each item belongs wholly to one half and its pull is
 * capped so its near edge stays on its own side for the whole run; the clips are also lifted
 * while it runs, so nothing can be sliced even if it did cross.
 */
object UnfoldHinge {

    /** How far an item's near edge is kept from the hinge line (dp). */
    const val MARGIN_DP = 2f

    /** Over the hinge by more than this (px) is logged as a crossing (sub-pixel AA is not). */
    const val CROSS_TOLERANCE_PX = 0.5f

    enum class Side { LEFT, RIGHT, ACROSS }

    /**
     * The half an item with rest bounds [left]..[right] (root x) belongs to. Wholly to one
     * side: that side. Over the hinge: the side holding its centre, unless both parts are at
     * least [acrossMinPx] wide (a wide widget really across the middle), which is [Side.ACROSS]
     * and stays flat as one piece.
     */
    fun side(left: Float, right: Float, hinge: Float, acrossMinPx: Float = 1f): Side {
        if (right <= hinge) return Side.LEFT
        if (left >= hinge) return Side.RIGHT
        val l = hinge - left
        val r = right - hinge
        if (l >= acrossMinPx && r >= acrossMinPx) return Side.ACROSS
        return if (l >= r) Side.LEFT else Side.RIGHT
    }

    /**
     * The most an item may be pulled toward the hinge (px, ≥ 0) so its near edge never gets
     * nearer the hinge than [marginPx] at any point of the settle.
     *
     * At settle value c (1 at the start, 0 at rest; overshoot below 0 only moves it away) the
     * near edge is [gapPx] + k·c from the hinge before the fold, with k = (1 - [startScale]) ×
     * [ownScale] × [armPx] (the scale-down about its pivot pulls the near edge in by that much,
     * [armPx] being the pivot's distance to the near edge). Turning by up to [maxAngleDeg] about
     * the hinge only ever brings a point at most cos θ nearer (perspective with the outer edges
     * coming nearer only moves it out), and the pull P·c is added after. So the near edge is at
     * least (gap + k·c)·cos θ - P·c, linear in c, and ≥ margin for c in 0..1 when
     * P ≤ (gap + k)·cos θ - margin.
     */
    fun maxPullPx(
        gapPx: Float,
        armPx: Float,
        ownScale: Float,
        startScale: Float,
        maxAngleDeg: Float,
        marginPx: Float,
    ): Float {
        if (gapPx.isNaN()) return 0f
        val k = (1f - startScale).coerceAtLeast(0f) * ownScale.coerceAtLeast(0f) * armPx.coerceAtLeast(0f)
        val cos = kotlin.math.cos(Math.toRadians(maxAngleDeg.toDouble().coerceIn(0.0, 89.0))).toFloat()
        return ((gapPx.coerceAtLeast(0f) + k) * cos - marginPx).coerceAtLeast(0f)
    }

    /** [wantedPx] capped by [maxPullPx] (never negative). */
    fun cappedPull(wantedPx: Float, maxPx: Float): Float = wantedPx.coerceIn(0f, maxPx.coerceAtLeast(0f))

    /**
     * The near edge's distance from the hinge at settle [c] and fold [angleDeg], worst case
     * (cos θ foreshortening, no perspective help), for the test that the cap holds.
     */
    fun nearEdgeGapPx(gapPx: Float, armPx: Float, ownScale: Float, startScale: Float, angleDeg: Float, c: Float, pullPx: Float): Float {
        val k = (1f - startScale) * ownScale * armPx
        val cos = kotlin.math.cos(Math.toRadians(kotlin.math.abs(angleDeg).toDouble())).toFloat()
        return (gapPx + k * c) * cos - pullPx * c
    }

    /** How far animated bounds [minX]..[maxX] (root x) went over the hinge from [side] (px, 0 = not). */
    fun overHingePx(side: Side, minX: Float, maxX: Float, hinge: Float): Float = when (side) {
        Side.LEFT -> (maxX - hinge).coerceAtLeast(0f)
        Side.RIGHT -> (hinge - minX).coerceAtLeast(0f)
        Side.ACROSS -> 0f
    }

    /** The per-run log line: what sat across the hinge at rest, what was capped, what crossed. */
    fun summary(
        pieces: Int,
        acrossAtRest: List<String>,
        assignedByCentre: List<String>,
        capped: List<String>,
        clipsLifted: List<String>,
        crossed: List<String>,
    ): String = buildString {
        append("unfold hinge: ").append(pieces).append(" pieces; at rest across the hinge: ")
        append(if (acrossAtRest.isEmpty() && assignedByCentre.isEmpty()) "none" else "${acrossAtRest.size + assignedByCentre.size}")
        if (assignedByCentre.isNotEmpty()) append(" (to the half with its centre: ").append(assignedByCentre.joinToString(", ")).append(')')
        if (acrossAtRest.isNotEmpty()) append(" (flat as one piece: ").append(acrossAtRest.joinToString(", ")).append(')')
        append("; pull capped: ").append(if (capped.isEmpty()) "none" else "${capped.size} (${capped.joinToString(", ")})")
        append("; clips lifted: ").append(if (clipsLifted.isEmpty()) "none" else clipsLifted.joinToString(", "))
        append("; crossed the hinge during the run: ").append(if (crossed.isEmpty()) "none" else "${crossed.size} (${crossed.joinToString(", ")})")
    }
}
