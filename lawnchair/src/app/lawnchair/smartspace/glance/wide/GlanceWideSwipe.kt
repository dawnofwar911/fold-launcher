package app.lawnchair.smartspace.glance.wide

import kotlin.math.abs

/**
 * Origami: one swipe for the whole wide Glance (Alex, 31 Dec video 18163). On the unfolded inner
 * screen the card pager is only the left box; the detail panel and tiles beside it are siblings,
 * so a swipe that started on them reached no pager and changed nothing. [BcSmartspaceView] now
 * watches touches that start outside the pager and, once they turn into a card swipe, hands the
 * gesture to the pager. Taps on the panel and tiles still reach them; a swipe across the pager's
 * axis (up or down) is let go to home (drawer, notifications).
 *
 * Pure rules, unit tested in GlanceWideSwipeTest (fold/tests).
 */
object GlanceWideSwipe {

    enum class Decision {
        /** Not moved past the touch slop yet: keep watching, children still get the touch. */
        PENDING,

        /** A card swipe: take the touch from the panel or tile and give it to the pager. */
        PAGE,

        /** Not ours (a swipe up or down, or nothing to page): stop watching. */
        RELEASE,
    }

    /**
     * Whether a touch that went down at a point should be watched: the Glance is drawn wide, it
     * is on home (not Settings' preview), there is more than one card to page through, and the
     * touch did not start on the pager itself (the pager handles its own swipes).
     */
    fun shouldTrack(wideActive: Boolean, preview: Boolean, cards: Int, downOnPager: Boolean): Boolean =
        wideActive && !preview && cards > 1 && !downOnPager

    /**
     * The movement so far ([dx], [dy] in px from where the finger went down) against the touch
     * slop: a card swipe once it moves sideways past the slop and more sideways than up or down,
     * the same test the pager itself uses. Moving up or down past the slop first lets it go.
     */
    fun decide(dx: Float, dy: Float, touchSlop: Float, cards: Int): Decision {
        if (cards <= 1) return Decision.RELEASE
        val ax = abs(dx)
        val ay = abs(dy)
        if (ax > touchSlop && ax > ay) return Decision.PAGE
        if (ay > touchSlop && ay >= ax) return Decision.RELEASE
        return Decision.PENDING
    }
}
