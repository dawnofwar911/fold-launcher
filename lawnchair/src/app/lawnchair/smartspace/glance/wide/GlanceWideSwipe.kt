package app.lawnchair.smartspace.glance.wide

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Origami: one swipe for the whole wide Glance (Alex, 31 Dec video 18163; still broken in build
 * 430, 1 Jan). On the unfolded inner screen the card pager is only the left box; the detail panel,
 * tiles and plate beside it are siblings in [app.lawnchair.smartspace.BcSmartspaceView], so a swipe
 * that started on them reached no pager and changed nothing. [BcSmartspaceView] watches touches
 * that start outside the pager and, once they turn into a card swipe, hands the gesture to the
 * pager. Taps on tiles still reach them; a swipe across the pager's axis (up or down) is let go
 * to home (drawer, notifications).
 *
 * Why build 430 (PR #99) still did nothing on the right: the detail panel and the plate are not
 * clickable, so nothing under the finger took the ACTION_DOWN, BcSmartspaceView's own
 * onTouchEvent returned false, and its parent SmartspaceViewContainer (whose onTouchEvent always
 * returns true) became the touch target. Android then sends every later MOVE straight to the
 * container, so BcSmartspaceView's onInterceptTouchEvent never saw the swipe. Fix: when a watched
 * touch goes down where no child takes it, BcSmartspaceView claims it ([claimDown]) and makes the
 * same decision in its own onTouchEvent. Parents still intercept as before (the container's
 * long-press, the drag layer's swipe up/down), so nothing else changes.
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

    /** What is under the finger when it goes down, topmost first (for the log and [shouldTrack]). */
    enum class Target(val label: String) {
        CARD("card"),
        DOTS("dots"),
        TILE("tiles"),
        PANEL("panel"),
        PLATE("plate"),
        GAP("gap"),
    }

    /** A child's box in the Glance's own coordinates (px), as it is drawn (with its translation). */
    data class Box(val target: Target, val left: Float, val top: Float, val right: Float, val bottom: Float) {
        fun contains(x: Float, y: Float) = x >= left && x < right && y >= top && y < bottom
    }

    /** The topmost of [boxes] (listed topmost first) under ([x], [y]); the gap between boxes otherwise. */
    fun targetAt(x: Float, y: Float, boxes: List<Box>): Target =
        boxes.firstOrNull { it.contains(x, y) }?.target ?: Target.GAP

    /**
     * Whether a touch that went down at a point should be watched: the Glance is drawn wide, it
     * is on home (not Settings' preview), there is more than one card to page through, and the
     * touch did not start on the pager itself (the pager handles its own swipes).
     */
    fun shouldTrack(wideActive: Boolean, preview: Boolean, cards: Int, downOnPager: Boolean): Boolean =
        wideActive && !preview && cards > 1 && !downOnPager

    /** [shouldTrack] from the target under the finger. */
    fun shouldTrack(wideActive: Boolean, preview: Boolean, cards: Int, target: Target): Boolean =
        shouldTrack(wideActive, preview, cards, target == Target.CARD)

    /**
     * Whether the Glance takes a watched touch's ACTION_DOWN itself: only when no child under
     * the finger took it (the panel, the plate and the gaps are not clickable; a tile or the dots
     * are). Without this the parent container becomes the touch target and the Glance never sees
     * the rest of the swipe (build 430).
     */
    fun claimDown(tracked: Boolean, childTookDown: Boolean): Boolean = tracked && !childTookDown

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

    // --- fold.log lines ("glance swipe: ..."), tag FoldGlance -----------------------------------

    /** The finger went down on the wide Glance. [via]: "child" (a tile or the dots took it) or "glance". */
    fun downLine(target: Target, tracked: Boolean, cards: Int, via: String?): String =
        "glance swipe: down on ${target.label}, $cards cards, " + when {
            target == Target.CARD -> "the pager handles it"
            !tracked -> "not watched"
            else -> "watching (down taken by ${via ?: "?"})"
        }

    /** What the watched touch turned into, with the movement in dp. */
    fun decisionLine(decision: Decision, dxDp: Float, dyDp: Float, path: String): String {
        val move = "dx ${dxDp.roundToInt()} dp, dy ${dyDp.roundToInt()} dp"
        return when (decision) {
            Decision.PAGE -> "glance swipe: sideways ($move, $path): handed to the pager"
            Decision.RELEASE -> "glance swipe: up/down ($move, $path): left to home, not handed to the pager"
            Decision.PENDING -> "glance swipe: pending ($move, $path)"
        }
    }

    /** The gesture ended. */
    fun endLine(paged: Boolean, cancelled: Boolean, fromCard: Int, toCard: Int): String = when {
        !paged -> "glance swipe: ended as a tap or hold, not handed to the pager"
        cancelled -> "glance swipe: cancelled by home after paging started (card ${fromCard + 1} -> ${toCard + 1})"
        else -> "glance swipe: done, card ${fromCard + 1} -> ${toCard + 1}"
    }
}
