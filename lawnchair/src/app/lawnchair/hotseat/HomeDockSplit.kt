package app.lawnchair.hotseat

/**
 * Origami: Dock style **Split dock** (C) geometry, pure so it is unit tested (HomeDockStyleTest).
 *
 * One row across the inner screen: the pinned apps (Dock icons) from the left edge of the home
 * grid, the search bar centred on the screen, a divider, then the recent apps up to the grid's
 * right edge. The recents shrink first when the search bar would be narrower than its minimum;
 * the pinned apps are never dropped (they are dock items). Everything is in px, in the hotseat's
 * own coordinates (0 = the screen's left edge).
 */
object HomeDockSplit {

    /** Where each part of the split dock goes. Right edges are exclusive. */
    data class Geometry(
        val pinnedLeft: Int,
        val pinnedRight: Int,
        val qsbLeft: Int,
        val qsbRight: Int,
        val recentsLeft: Int,
        val recentsRight: Int,
        /** How many recent-app slots fit (≤ the setting). */
        val recents: Int,
        /** Centre x of the divider before the recents, or -1 without recents. */
        val dividerX: Int,
    ) {
        val qsbWidth: Int get() = qsbRight - qsbLeft
    }

    /**
     * @param width the hotseat's width (the screen's)
     * @param left left edge of the home grid's icons; [right] its right edge
     * @param icon icon size; [gap] the space between two dock icons
     * @param pinned dock icons on the pinned side (≥ 0)
     * @param recents recent apps wanted after the divider (0–5)
     * @param minQsb the search bar's minimum width; [maxQsb] its widest (≤ 0 = no limit)
     */
    @JvmStatic
    fun layout(width: Int, left: Int, right: Int, icon: Int, gap: Int, pinned: Int, recents: Int, minQsb: Int, maxQsb: Int): Geometry {
        val l = left.coerceIn(0, width)
        val r = right.coerceIn(l, width)
        val g = maxOf(0, gap)
        val section = g * 2 // between pinned and the bar, and the bar and the divider/recents
        val p = maxOf(0, pinned)
        val pinnedRight = l + block(p, icon, g)
        val centre = width / 2
        var shown = recents.coerceIn(0, HomeDockStyle.SPLIT_MAX_RECENTS)
        while (true) {
            val recentsLeft = r - block(shown, icon, g)
            val barStart = if (p > 0) pinnedRight + section else l
            val barEnd = if (shown > 0) recentsLeft - section else r
            // Centred on the screen: as wide as the nearer limit allows on both sides
            val half = minOf(centre - barStart, barEnd - centre)
            var qsb = 2 * half
            if (maxQsb > 0) qsb = minOf(qsb, maxQsb)
            if (qsb >= minQsb || shown == 0) {
                val qsbLeft: Int
                val qsbRight: Int
                if (qsb >= minQsb) {
                    qsbLeft = centre - qsb / 2
                    qsbRight = qsbLeft + qsb
                } else {
                    // No room to centre it even without recents: fill what's left after the pinned
                    qsbLeft = barStart
                    qsbRight = maxOf(barStart, barEnd)
                }
                val divider = if (shown > 0) recentsLeft - g else -1
                return Geometry(l, pinnedRight, qsbLeft, qsbRight, if (shown > 0) recentsLeft else r, r, shown, divider)
            }
            shown--
        }
    }

    /** Width of [count] icons with [gap] between them. */
    @JvmStatic
    fun block(count: Int, icon: Int, gap: Int): Int = if (count <= 0) 0 else count * icon + (count - 1) * gap
}
