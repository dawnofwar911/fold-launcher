package app.lawnchair.smartspace.glance.wide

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
 * Build 638 then felt like three widgets (Alex, 2 Jan 2027, videos 18485/18486): the card, its
 * panel and the tiles each slid inside their own box by their own width, so the next card's
 * headline came in at the card box's right edge while its panel came in at the panel box's right
 * edge, and the tiles slid to the next card's set too.
 *
 * Now the card and its detail panel are ONE page (Enhanced Glance's request, 2 Jan 2027, EG PR #69
 * "wide Glance must page as one widget"): each ViewPager page is one container the hero wide (card
 * box | gap | panel box, [pageBoxes]) holding that card and its own panel, so the pager moves both by
 * its one stride (hero width + page margin, [shift]) inside its one clip (the pager's box, the hero).
 * There is no separate panel window any more, and the neighbour's card and panel come in bound
 * together because they are one page. Nothing fades, so no frame is blank.
 *
 * The tiles (the other cards) never move during a swipe ([tilesShift]). Enhanced Glance sends the
 * same `tileIds` on every card, so once a swipe settles at most two slots change (the new front
 * card leaves the list, the previous one takes its fixed slot): only those slots crossfade, in
 * place ([tilesChange], [changedSlots]).
 *
 * Pure rules, unit tested in GlancePagerMotionTest (fold/tests).
 */
object GlancePagerMotion {

    /**
     * Where ViewPager draws page [index] (card + panel together) while it is at [position] +
     * [offset] (onPageScrolled), relative to the pager's box. [stride] is the pager's own (its
     * width + page margin): the page on the left goes out (-offset x stride), the one on the right
     * comes in ((1 - offset) x stride). Both boxes of a page ([pageBoxes]) move by exactly this.
     */
    fun shift(index: Int, position: Int, offset: Float, stride: Float): Float {
        val o = if (offset.isNaN()) 0f else offset.coerceIn(0f, 1f)
        return (index - position - o) * stride
    }

    /** A card's page as laid out: its card box and its panel box (null: no panel), in page px. */
    data class PageBoxes(val cardLeft: Int, val cardRight: Int, val panelLeft: Int, val panelRight: Int) {
        val hasPanel get() = panelRight > panelLeft
    }

    /**
     * The boxes inside one page [heroWidth] wide: with a panel, the card box is [cardWidth] and the
     * panel sits after the [gap] up to the page's end; without one the card takes the whole hero
     * (contract 5.3 "No panel: the card takes the hero"). Both boxes are inside [0, heroWidth), the
     * pager's one clip.
     */
    fun pageBoxes(hasPanel: Boolean, heroWidth: Int, cardWidth: Int, gap: Int): PageBoxes {
        val hero = heroWidth.coerceAtLeast(0)
        if (!hasPanel) return PageBoxes(0, hero, hero, hero)
        val card = cardWidth.coerceIn(0, hero)
        return PageBoxes(0, card, (card + gap).coerceAtMost(hero), hero)
    }

    /**
     * Room kept free at the end of a card's page (px) so its text stays in the card box while the
     * page spans the hero: the panel's box and the gap before it when the card has a panel, none
     * when it has not (its page is the whole hero, as the card box is then).
     */
    fun cardInset(hasPanel: Boolean, heroWidth: Int, cardWidth: Int): Int =
        if (hasPanel) (heroWidth - cardWidth).coerceAtLeast(0) else 0

    /** The tiles' sideways shift while the pager is at [position] + [offset]: always none. */
    @Suppress("UNUSED_PARAMETER")
    fun tilesShift(position: Int, offset: Float): Float = 0f

    /** What the tiles do when they could change from [shown] (card ids) to [next]. */
    enum class TilesChange {
        /** Nothing: mid-swipe, or the same cards. */
        KEEP,

        /** Other cards in some of the same slots ([changedSlots]): only those crossfade, in place. */
        SLOTS,

        /** A different number of tiles (other boxes): laid out again for them, no motion. */
        RELAYOUT,
    }

    /**
     * Whether the tiles change: never before the swipe has [settled] (they stay as they are under
     * the finger), and then only when the id list differs.
     */
    fun tilesChange(settled: Boolean, shown: List<String>, next: List<String>): TilesChange = when {
        !settled || shown == next -> TilesChange.KEEP
        shown.size != next.size || shown.isEmpty() -> TilesChange.RELAYOUT
        else -> TilesChange.SLOTS
    }

    /** The slots whose card changes from [shown] to [next] (same length), in order. */
    fun changedSlots(shown: List<String>, next: List<String>): List<Int> =
        if (shown.size != next.size) next.indices.toList() else next.indices.filter { shown[it] != next[it] }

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
        "glance pager: rebind during scroll avoided ($reason), tiles stay on card ${front + 1}'s set"

    fun tilesLine(change: TilesChange, card: Int, slots: Int = 0): String = when (change) {
        TilesChange.KEEP -> "glance pager: tiles unchanged for card ${card + 1}"
        TilesChange.SLOTS -> "glance pager: $slots tile slot(s) crossfade in place for card ${card + 1} after the swipe settled"
        TilesChange.RELAYOUT -> "glance pager: tiles laid out again for card ${card + 1} (different count)"
    }

    fun settledLine(card: Int, how: String): String = "glance pager: settled on card ${card + 1} ($how)"

    fun handOffLine(reason: String): String = "glance pager: card change animation ended early ($reason)"
}
