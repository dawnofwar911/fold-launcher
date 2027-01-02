package app.lawnchair.smartspace.glance.wide

import kotlin.math.roundToInt

/**
 * Origami: how the wide At a Glance moves between cards (Alex, 1 Jan 2027, video 18350, unfolded
 * Fold8 Ultra, cycling Enhanced Glance's sample cards).
 *
 * What the video showed: cards never moved with the finger, they faded in place; a fast swipe left
 * the whole strip blank for ~250 ms (26.08-26.33 s) and then the next card snapped in; mid-swipe
 * both cards were drawn half see-through on top of each other; the pips jumped. Cause: the wide
 * Glance used the 2-row card's shared-axis fade (page transformer: each page's slide cancelled and
 * its alpha 0 by the halfway point) and the detail panel and tiles copied that fade, so around the
 * middle of a swipe nothing was drawn, and a settle that lingered there showed an empty strip.
 *
 * Now the wide Glance slides: the card moves with the finger inside its box and ViewPager's own
 * fling/snap settles it. The panel and tiles are windows that slide the same fraction of their own
 * width: the card in front's panel and tiles go out while the neighbour's come in, bound before
 * they show ([peerFor]); nothing fades, so no frame is ever blank. When the two cards need
 * different boxes (one has a panel, the other not) the panel and tiles change at the halfway point
 * instead, each still sliding, never faded ([frontWhenShapesDiffer]).
 *
 * Pure rules, unit tested in GlancePagerMotionTest (fold/tests).
 */
object GlancePagerMotion {

    /**
     * Sideways shift (px) of the panel or tiles bound to card [index] while the pager is at
     * [position] + [offset] (ViewPager's onPageScrolled), for a window [stride] px wide: the card
     * on the left goes out (-offset x stride), the one on the right comes in ((1 - offset) x stride).
     */
    fun shift(index: Int, position: Int, offset: Float, stride: Float): Float {
        val o = if (offset.isNaN()) 0f else offset.coerceIn(0f, 1f)
        return (index - position - o) * stride
    }

    /**
     * The window a shifted view is clipped to, in its own coordinates (left, right), so it is only
     * drawn inside the box it is laid out in: View.setClipBounds moves with the translation.
     */
    fun clip(shift: Float, width: Int): Pair<Int, Int> {
        val left = (-shift).roundToInt()
        return left to left + width
    }

    /**
     * The neighbour to draw beside the card whose panel and tiles are in front ([front]) while the
     * pager is between [position] and [position] + 1, or -1 when there is none (at rest, or past
     * either end). When [front] is neither of the two (a jump over several cards) there is no
     * neighbour either: the caller binds the front again first.
     */
    fun peerFor(front: Int, position: Int, offset: Float, count: Int): Int {
        if (count <= 1 || offset.isNaN() || offset <= 0f) return -1
        val right = position + 1
        if (position !in 0 until count || right !in 0 until count) return -1
        return when (front) {
            position -> right
            right -> position
            else -> -1
        }
    }

    /** The card whose panel and tiles are drawn when the two cards need different boxes. */
    fun frontWhenShapesDiffer(position: Int, offset: Float, count: Int): Int {
        val o = if (offset.isNaN()) 0f else offset
        return (if (o >= 0.5f) position + 1 else position).coerceIn(0, (count - 1).coerceAtLeast(0))
    }

    /** The front card while the pager is between [position] and [position] + 1, when the bound one is neither. */
    fun nearest(position: Int, offset: Float, count: Int): Int = frontWhenShapesDiffer(position, offset, count)

    /**
     * First pip shown when only [dots] of [pages] fit. The window keeps where it was ([previous])
     * and only slides when the active pip (or the one it is moving to, [next]) would reach its
     * outer pip while more cards lie beyond, so one swipe moves the active pip, not every pip.
     * Before this the window was re-centred on every card, so all pips jumped at once.
     */
    fun dotWindowStart(previous: Int, active: Int, next: Int, dots: Int, pages: Int): Int {
        if (dots <= 0 || pages <= dots) return 0
        val maxStart = pages - dots
        var start = previous.coerceIn(0, maxStart)
        val lo = minOf(active, next).coerceIn(0, pages - 1)
        val hi = maxOf(active, next).coerceIn(0, pages - 1)
        // Keep one pip of room at either end while there are more cards that way
        val minInside = if (start > 0) start + 1 else start
        val maxInside = if (start < maxStart) start + dots - 2 else start + dots - 1
        if (lo < minInside) start = (lo - 1).coerceAtLeast(0)
        if (hi > maxInside) start = (hi - dots + 2).coerceAtMost(maxStart)
        return start.coerceIn(0, maxStart)
    }

    /**
     * Whether a cards update gets the card-change hand-off (old card fades out while the new one
     * fades in). Only when the card in front is a different card: the same id (rebuilt in place,
     * or its type changed) is swapped without a fade, which otherwise dipped the Glance to almost
     * empty between two looks of one card (EG, 2 Jan 2027).
     */
    fun handOffWanted(oldFrontId: String?, newFrontId: String?): Boolean =
        oldFrontId == null || newFrontId == null || oldFrontId != newFrontId

    // --- fold.log lines, tag FoldGlance ----------------------------------------------------------

    fun heldLine(what: String, cards: Int): String =
        "glance pager: $what arrived mid-swipe ($cards cards), held until the swipe settles (no rebind during scroll)"

    fun appliedLine(what: String): String = "glance pager: applying the held $what after the swipe settled"

    fun rebindAvoidedLine(reason: String, front: Int): String =
        "glance pager: rebind during scroll avoided ($reason), panel and tiles stay on card ${front + 1}"

    fun settledLine(card: Int, how: String): String = "glance pager: settled on card ${card + 1} ($how)"

    fun handOffLine(reason: String): String = "glance pager: card change animation ended early ($reason)"
}
