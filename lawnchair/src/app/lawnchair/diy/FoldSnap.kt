package app.lawnchair.diy

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Fold Launcher: alignment guides for the DIY free canvas, like Good Lock's Home Up.
 *
 * Pure geometry, in the coordinates of one home screen page ([com.android.launcher3.CellLayout]).
 * While an item is dragged or resized its rectangle is pulled, within a threshold (about 7 dp),
 * onto:
 * - the left / centre / right edges and top / middle / bottom of every other item on the page,
 * - the page margins (the edges of the grid area) and the screen's centre lines,
 * - equal spacing: the gap to its neighbour matching a gap between two other items, or sitting
 *   exactly halfway between its two neighbours,
 * - when resizing, the width or height of another item.
 *
 * Each axis snaps on its own, to the closest candidate (alignments win ties over spacing). The
 * [Guides] describe the thin accent lines and spacing markers to draw while snapped, and carry a
 * signature so the caller can play one light haptic tick when a new snap engages.
 *
 * Cost per call is O(n^2) in the number of items on the page (gaps between pairs), about 40
 * items at most, so a few thousand float compares per touch move.
 */
object FoldSnap {

    const val LEFT = 1
    const val TOP = 2
    const val RIGHT = 4
    const val BOTTOM = 8

    const val KIND_LINE = 0
    const val KIND_GAP = 1
    const val KIND_SIZE = 2

    /** The page area items are placed in, and the screen's centre lines, in page coordinates. */
    class Frame {
        @JvmField val bounds = RectF()

        @JvmField var centerX = 0f

        @JvmField var centerY = 0f
    }

    /** Guide segments to draw (page coordinates). */
    class Guides {
        private var data = FloatArray(5 * 32)
        var count = 0
            private set

        /** Identifies what is snapped; changes when a different snap engages (0 = none). */
        @JvmField var signature = 0L

        val isEmpty get() = count == 0

        fun clear() {
            count = 0
            signature = 0L
        }

        fun add(x1: Float, y1: Float, x2: Float, y2: Float, kind: Int) {
            if ((count + 1) * 5 > data.size) data = data.copyOf(data.size * 2)
            val i = count * 5
            data[i] = x1
            data[i + 1] = y1
            data[i + 2] = x2
            data[i + 3] = y2
            data[i + 4] = kind.toFloat()
            count++
        }

        fun set(other: Guides) {
            if (data.size < other.data.size) data = FloatArray(other.data.size)
            System.arraycopy(other.data, 0, data, 0, other.count * 5)
            count = other.count
            signature = other.signature
        }

        /** Draws the guides: 1 dp accent lines; spacing and size markers get end ticks. */
        fun draw(canvas: Canvas, paint: Paint, density: Float) {
            val tick = 4f * density
            for (n in 0 until count) {
                val i = n * 5
                val x1 = data[i]
                val y1 = data[i + 1]
                val x2 = data[i + 2]
                val y2 = data[i + 3]
                canvas.drawLine(x1, y1, x2, y2, paint)
                if (data[i + 4].toInt() != KIND_LINE) {
                    if (abs(y1 - y2) < 0.5f) {
                        canvas.drawLine(x1, y1 - tick, x1, y1 + tick, paint)
                        canvas.drawLine(x2, y2 - tick, x2, y2 + tick, paint)
                    } else {
                        canvas.drawLine(x1 - tick, y1, x1 + tick, y1, paint)
                        canvas.drawLine(x2 - tick, y2, x2 + tick, y2, paint)
                    }
                }
            }
        }
    }

    private const val SPACING_PENALTY = 0.5f
    private const val EXACT = 0.75f

    private class Candidate {
        var delta = Float.MAX_VALUE
        var score = Float.MAX_VALUE
        var code = 0L
        var drawer: ((Guides, RectF) -> Unit)? = null

        fun offer(d: Float, threshold: Float, penalty: Float, code: Long, drawer: ((Guides, RectF) -> Unit)?) {
            if (abs(d) > threshold) return
            val s = abs(d) + penalty
            if (s < score) {
                score = s
                delta = d
                this.code = code
                this.drawer = drawer
            }
        }

        val found get() = score != Float.MAX_VALUE
    }

    private fun overlapsY(a: RectF, b: RectF) = a.top < b.bottom && b.top < a.bottom
    private fun overlapsX(a: RectF, b: RectF) = a.left < b.right && b.left < a.right

    private fun code(axis: Int, kind: Int, value: Float): Long =
        (axis.toLong() shl 60) or (kind.toLong() shl 56) or (value.toRawBits().toLong() and 0xffffffffL)

    /**
     * Snaps a dragged item's [moving] rectangle. Returns the offset applied to it (it is moved
     * in place) and fills [out] with the guides to draw.
     */
    @JvmStatic
    fun snapMove(moving: RectF, others: List<RectF>, frame: Frame, threshold: Float, out: Guides): PointF {
        out.clear()
        val cx = Candidate()
        val cy = Candidate()
        val fx = floatArrayOf(moving.left, moving.centerX(), moving.right)
        val fy = floatArrayOf(moving.top, moving.centerY(), moving.bottom)

        fun offerX(target: Float) {
            for (f in fx) cx.offer(target - f, threshold, 0f, code(0, KIND_LINE, target), null)
        }
        fun offerY(target: Float) {
            for (f in fy) cy.offer(target - f, threshold, 0f, code(1, KIND_LINE, target), null)
        }
        for (o in others) {
            offerX(o.left); offerX(o.centerX()); offerX(o.right)
            offerY(o.top); offerY(o.centerY()); offerY(o.bottom)
        }
        offerX(frame.bounds.left); offerX(frame.bounds.right); offerX(frame.centerX)
        offerY(frame.bounds.top); offerY(frame.bounds.bottom); offerY(frame.centerY)

        offerSpacingX(moving, others, threshold, cx)
        offerSpacingY(moving, others, threshold, cy)

        val dx = if (cx.found) cx.delta else 0f
        val dy = if (cy.found) cy.delta else 0f
        moving.offset(dx, dy)
        if (cx.found || cy.found) {
            out.signature = (if (cx.found) cx.code else 0L) * 31 + (if (cy.found) cy.code else 0L) + 1
            drawAlignments(moving, others, frame, out, xAxis = cx.found && cx.drawer == null, yAxis = cy.found && cy.drawer == null)
            cx.drawer?.invoke(out, moving)
            cy.drawer?.invoke(out, moving)
        }
        return PointF(dx, dy)
    }

    /**
     * Snaps the [edges] being dragged of a resized item's [moving] rectangle (adjusted in place):
     * to other items' edges and centres, the page margins and centre lines, and to other items'
     * widths (right / left edge) and heights (top / bottom edge). Returns whether it snapped.
     */
    @JvmStatic
    fun snapResize(moving: RectF, edges: Int, others: List<RectF>, frame: Frame, threshold: Float, out: Guides): Boolean {
        out.clear()
        val cx = Candidate()
        val cy = Candidate()
        val xEdge = when {
            edges and RIGHT != 0 -> moving.right
            edges and LEFT != 0 -> moving.left
            else -> Float.NaN
        }
        val yEdge = when {
            edges and BOTTOM != 0 -> moving.bottom
            edges and TOP != 0 -> moving.top
            else -> Float.NaN
        }
        if (!xEdge.isNaN()) {
            fun offer(t: Float) = cx.offer(t - xEdge, threshold, 0f, code(0, KIND_LINE, t), null)
            for (o in others) { offer(o.left); offer(o.centerX()); offer(o.right) }
            offer(frame.bounds.left); offer(frame.bounds.right); offer(frame.centerX)
            for (o in others) {
                val w = o.width()
                val t = if (edges and RIGHT != 0) moving.left + w else moving.right - w
                cx.offer(t - xEdge, threshold, SPACING_PENALTY, code(0, KIND_SIZE, w)) { g, m ->
                    val y = m.top - 6f
                    g.add(m.left, y, m.right, y, KIND_SIZE)
                    g.add(o.left, o.top - 6f, o.right, o.top - 6f, KIND_SIZE)
                }
            }
        }
        if (!yEdge.isNaN()) {
            fun offer(t: Float) = cy.offer(t - yEdge, threshold, 0f, code(1, KIND_LINE, t), null)
            for (o in others) { offer(o.top); offer(o.centerY()); offer(o.bottom) }
            offer(frame.bounds.top); offer(frame.bounds.bottom); offer(frame.centerY)
            for (o in others) {
                val h = o.height()
                val t = if (edges and BOTTOM != 0) moving.top + h else moving.bottom - h
                cy.offer(t - yEdge, threshold, SPACING_PENALTY, code(1, KIND_SIZE, h)) { g, m ->
                    val x = m.left - 6f
                    g.add(x, m.top, x, m.bottom, KIND_SIZE)
                    g.add(o.left - 6f, o.top, o.left - 6f, o.bottom, KIND_SIZE)
                }
            }
        }
        if (cx.found) {
            if (edges and RIGHT != 0) moving.right += cx.delta else moving.left += cx.delta
        }
        if (cy.found) {
            if (edges and BOTTOM != 0) moving.bottom += cy.delta else moving.top += cy.delta
        }
        if (!cx.found && !cy.found) return false
        out.signature = (if (cx.found) cx.code else 0L) * 31 + (if (cy.found) cy.code else 0L) + 1
        drawAlignments(moving, others, frame, out, xAxis = cx.found && cx.drawer == null, yAxis = cy.found && cy.drawer == null)
        cx.drawer?.invoke(out, moving)
        cy.drawer?.invoke(out, moving)
        return true
    }

    /** Lines for every alignment that holds after the snap (several items can line up at once). */
    private fun drawAlignments(m: RectF, others: List<RectF>, frame: Frame, out: Guides, xAxis: Boolean, yAxis: Boolean) {
        if (xAxis) {
            val fx = floatArrayOf(m.left, m.centerX(), m.right)
            for (f in fx) {
                var drawn = false
                for (o in others) {
                    if (abs(o.left - f) < EXACT || abs(o.centerX() - f) < EXACT || abs(o.right - f) < EXACT) {
                        out.add(f, min(m.top, o.top), f, max(m.bottom, o.bottom), KIND_LINE)
                        drawn = true
                    }
                }
                if (!drawn && (abs(frame.centerX - f) < EXACT || abs(frame.bounds.left - f) < EXACT || abs(frame.bounds.right - f) < EXACT)) {
                    out.add(f, frame.bounds.top, f, frame.bounds.bottom, KIND_LINE)
                }
            }
        }
        if (yAxis) {
            val fy = floatArrayOf(m.top, m.centerY(), m.bottom)
            for (f in fy) {
                var drawn = false
                for (o in others) {
                    if (abs(o.top - f) < EXACT || abs(o.centerY() - f) < EXACT || abs(o.bottom - f) < EXACT) {
                        out.add(min(m.left, o.left), f, max(m.right, o.right), f, KIND_LINE)
                        drawn = true
                    }
                }
                if (!drawn && (abs(frame.centerY - f) < EXACT || abs(frame.bounds.top - f) < EXACT || abs(frame.bounds.bottom - f) < EXACT)) {
                    out.add(frame.bounds.left, f, frame.bounds.right, f, KIND_LINE)
                }
            }
        }
    }

    /** Gaps between horizontally adjacent items that share a row: (gap, left item, right item). */
    private class Gap(val size: Float, val a: RectF, val b: RectF)

    private fun gapsX(others: List<RectF>): List<Gap> {
        val gaps = ArrayList<Gap>()
        for (a in others) {
            var best: RectF? = null
            for (b in others) {
                if (b === a || b.left < a.right || !overlapsY(a, b)) continue
                if (best == null || b.left < best.left) best = b
            }
            if (best != null && best.left - a.right > 0.5f) gaps += Gap(best.left - a.right, a, best)
        }
        return gaps
    }

    private fun gapsY(others: List<RectF>): List<Gap> {
        val gaps = ArrayList<Gap>()
        for (a in others) {
            var best: RectF? = null
            for (b in others) {
                if (b === a || b.top < a.bottom || !overlapsX(a, b)) continue
                if (best == null || b.top < best.top) best = b
            }
            if (best != null && best.top - a.bottom > 0.5f) gaps += Gap(best.top - a.bottom, a, best)
        }
        return gaps
    }

    private fun offerSpacingX(m: RectF, others: List<RectF>, threshold: Float, c: Candidate) {
        var left: RectF? = null
        var right: RectF? = null
        for (o in others) {
            if (!overlapsY(o, m)) continue
            if (o.right <= m.centerX() && (left == null || o.right > left.right)) left = o
            if (o.left >= m.centerX() && (right == null || o.left < right.left)) right = o
        }
        val gaps = gapsX(others)
        val l = left
        val r = right
        for (g in gaps) {
            if (l != null && g.a !== l) {
                c.offer(l.right + g.size - m.left, threshold, SPACING_PENALTY, code(0, KIND_GAP, g.size)) { out, mv ->
                    val y = (max(mv.top, l.top) + min(mv.bottom, l.bottom)) / 2f
                    out.add(l.right, y, mv.left, y, KIND_GAP)
                    markGapX(out, g)
                }
            }
            if (r != null && g.b !== r) {
                c.offer(r.left - g.size - m.right, threshold, SPACING_PENALTY, code(0, KIND_GAP, -g.size)) { out, mv ->
                    val y = (max(mv.top, r.top) + min(mv.bottom, r.bottom)) / 2f
                    out.add(mv.right, y, r.left, y, KIND_GAP)
                    markGapX(out, g)
                }
            }
        }
        if (l != null && r != null && r.left - l.right > m.width()) {
            val d = (l.right + r.left) / 2f - m.centerX()
            c.offer(d, threshold, SPACING_PENALTY, code(0, KIND_GAP, l.right + r.left)) { out, mv ->
                val y1 = (max(mv.top, l.top) + min(mv.bottom, l.bottom)) / 2f
                val y2 = (max(mv.top, r.top) + min(mv.bottom, r.bottom)) / 2f
                out.add(l.right, y1, mv.left, y1, KIND_GAP)
                out.add(mv.right, y2, r.left, y2, KIND_GAP)
            }
        }
    }

    private fun offerSpacingY(m: RectF, others: List<RectF>, threshold: Float, c: Candidate) {
        var above: RectF? = null
        var below: RectF? = null
        for (o in others) {
            if (!overlapsX(o, m)) continue
            if (o.bottom <= m.centerY() && (above == null || o.bottom > above.bottom)) above = o
            if (o.top >= m.centerY() && (below == null || o.top < below.top)) below = o
        }
        val gaps = gapsY(others)
        val a = above
        val b = below
        for (g in gaps) {
            if (a != null && g.a !== a) {
                c.offer(a.bottom + g.size - m.top, threshold, SPACING_PENALTY, code(1, KIND_GAP, g.size)) { out, mv ->
                    val x = (max(mv.left, a.left) + min(mv.right, a.right)) / 2f
                    out.add(x, a.bottom, x, mv.top, KIND_GAP)
                    markGapY(out, g)
                }
            }
            if (b != null && g.b !== b) {
                c.offer(b.top - g.size - m.bottom, threshold, SPACING_PENALTY, code(1, KIND_GAP, -g.size)) { out, mv ->
                    val x = (max(mv.left, b.left) + min(mv.right, b.right)) / 2f
                    out.add(x, mv.bottom, x, b.top, KIND_GAP)
                    markGapY(out, g)
                }
            }
        }
        if (a != null && b != null && b.top - a.bottom > m.height()) {
            val d = (a.bottom + b.top) / 2f - m.centerY()
            c.offer(d, threshold, SPACING_PENALTY, code(1, KIND_GAP, a.bottom + b.top)) { out, mv ->
                val x1 = (max(mv.left, a.left) + min(mv.right, a.right)) / 2f
                val x2 = (max(mv.left, b.left) + min(mv.right, b.right)) / 2f
                out.add(x1, a.bottom, x1, mv.top, KIND_GAP)
                out.add(x2, mv.bottom, x2, b.top, KIND_GAP)
            }
        }
    }

    private fun markGapX(out: Guides, g: Gap) {
        val y = (max(g.a.top, g.b.top) + min(g.a.bottom, g.b.bottom)) / 2f
        out.add(g.a.right, y, g.b.left, y, KIND_GAP)
    }

    private fun markGapY(out: Guides, g: Gap) {
        val x = (max(g.a.left, g.b.left) + min(g.a.right, g.b.right)) / 2f
        out.add(x, g.a.bottom, x, g.b.top, KIND_GAP)
    }
}
