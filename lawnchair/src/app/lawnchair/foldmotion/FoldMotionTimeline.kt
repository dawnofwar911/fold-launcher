package app.lawnchair.foldmotion

/**
 * Origami "Fold animations": the curves of the unfold paper-crease reveal and the folder sheet,
 * and when an unfold is due ([UnfoldTrigger]). Pure (no Android calls) so it is unit tested
 * (fold/tests). Every value is a function of the animation's progress t in 0..1 and is clamped,
 * so a stray t (a cancelled or over-run animator) can never leave a half-turned page or a dark
 * screen: at t >= 1 everything is back at rest (angle 0, no scrim, no crease, no offset).
 *
 * Storyboard (about 350 ms): 0 ms home dimmed, crease line; ~120 ms the left half swings in like a
 * turning page with a soft shadow; ~250 ms the halves meet and the crease glows in the accent
 * colour; 350 ms the crease fades and the icons settle in.
 */
object FoldMotionTimeline {

    const val UNFOLD_DURATION_MS = 350L

    /** Where the halves meet (the page is flat and the crease brightest), as progress. */
    const val MEET = 250f / 350f

    /** The left page's starting angle (degrees from flat). */
    const val PAGE_START_DEG = 60f

    /** The darkest the scrim over home gets (at t = 0). Never near 1: home is always visible. */
    const val SCRIM_MAX = 0.35f

    /** The darkest the shadow on the turning page gets (at t = 0). */
    const val PAGE_SHADOW_MAX = 0.45f

    fun clamp01(v: Float): Float = if (v.isNaN()) 1f else v.coerceIn(0f, 1f)

    /** Cubic ease-out. */
    fun easeOut(v: Float): Float {
        val x = 1f - clamp01(v)
        return 1f - x * x * x
    }

    /** How far the page has turned, 0 (edge on) to 1 (flat), reaching 1 when the halves meet. */
    fun pageProgress(t: Float): Float = easeOut(clamp01(t) / MEET)

    /** The left page's angle in degrees: [PAGE_START_DEG] at t = 0, 0 from [MEET] on. */
    fun pageAngle(t: Float): Float = PAGE_START_DEG * (1f - pageProgress(t))

    /** The dim over the whole home screen, gone by 60% of the way. */
    fun scrim(t: Float): Float = SCRIM_MAX * (1f - easeOut(clamp01(t) / 0.6f))

    /** The soft shadow on the turning page, gone once it is flat. */
    fun pageShadow(t: Float): Float = PAGE_SHADOW_MAX * (1f - pageProgress(t))

    /**
     * The crease line's opacity: a faint line from the start, glowing up to 1 when the halves
     * meet, then fading out by the end.
     */
    fun creaseAlpha(t: Float): Float {
        val c = clamp01(t)
        if (c >= 1f) return 0f
        return if (c <= MEET) {
            0.25f + 0.75f * easeOut(c / MEET)
        } else {
            1f - (c - MEET) / (1f - MEET)
        }.coerceIn(0f, 1f)
    }

    /** The icons' settle offset, 1 (full offset) at t = 0 to 0 at rest. */
    fun settle(t: Float): Float = 1f - easeOut(clamp01(t))

    // ---- Folder: opens like a sheet unfolding from its crease ----

    const val SHEET_MIN_SCALE_Y = 0.6f
    const val SHEET_START_ROTATION_X = 14f

    /** The folder's vertical scale at open progress p (0 closed, 1 open). */
    fun sheetScaleY(p: Float): Float = SHEET_MIN_SCALE_Y + (1f - SHEET_MIN_SCALE_Y) * clamp01(p)

    /** The folder's tilt (degrees about its horizontal crease) at open progress p. */
    fun sheetRotationX(p: Float): Float = SHEET_START_ROTATION_X * (1f - clamp01(p))

    /** Open progress for an animator fraction f: opening runs 0 to 1, closing 1 to 0. */
    fun sheetProgress(fraction: Float, opening: Boolean): Float =
        if (opening) clamp01(fraction) else 1f - clamp01(fraction)
}

/**
 * When an unfold reveal is due. The launcher learns of a fold from several places (the display
 * changing, the device profile changing, a bind, a resume) in any order; this keeps one answer:
 * an unfold is a move from the cover to the inner screen, it is due for [windowMs] after it was
 * seen, and it plays at most once ([consume]). Folding back to the cover cancels it. The first
 * screen ever seen (the launcher starting) is never an unfold.
 */
class UnfoldTrigger(val windowMs: Long) {

    enum class Screen { COVER, INNER }

    var last: Screen? = null
        private set

    private var unfoldAt = NONE

    /** The screen now in front; returns true when this is an unfold (cover to inner). */
    fun onScreen(screen: Screen, now: Long): Boolean {
        val previous = last
        last = screen
        if (screen == Screen.COVER) {
            unfoldAt = NONE
            return false
        }
        if (previous == Screen.COVER) {
            unfoldAt = now
            return true
        }
        return false
    }

    /** Whether an unfold is waiting to be shown at [now]. */
    fun isDue(now: Long): Boolean =
        unfoldAt != NONE && now >= unfoldAt && now - unfoldAt <= windowMs

    /** Takes the waiting unfold (true once); a later call returns false until the next unfold. */
    fun consume(now: Long): Boolean {
        if (!isDue(now)) {
            if (unfoldAt != NONE && now - unfoldAt > windowMs) unfoldAt = NONE
            return false
        }
        unfoldAt = NONE
        return true
    }

    /** Drops a waiting unfold (the launcher went away, or the animations are off). */
    fun cancel() {
        unfoldAt = NONE
    }

    private companion object {
        const val NONE = Long.MIN_VALUE
    }
}
