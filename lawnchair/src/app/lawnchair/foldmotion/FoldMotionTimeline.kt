package app.lawnchair.foldmotion

/**
 * Origami "Fold animations": the curves of the unfold animation ("Paper unfold") and the folder
 * sheet, and when an unfold is due ([UnfoldTrigger]). Pure (no Android calls) so it is unit tested
 * (fold/tests). Everything is driven by one animator running 0..1 over [UNFOLD_DURATION_MS]; the
 * springs are closed-form ([spring]) of the elapsed seconds, so the curves are deterministic and
 * clamped: at t >= 1 every value is exactly at rest (flat, no shade, no sheen, no offset).
 *
 * Paper unfold (750 ms; 620 in the concept, plus a short hold of the tilt): the two halves start
 * tipped toward you like an opening book (a valley fold, [FOLD_START_DEG]) and spring flat; a soft shadow in the crease sweeps outward and fades
 * with the angle, a faint paper sheen travels from the hinge to the edges, the icons spread out
 * from the hinge on a spring stagger (35 ms a column, 15 ms a row) and the dock settles last.
 */
object FoldMotionTimeline {

    /**
     * 750 ms (620 in the concept): on the Fold8 the inner screen is still finishing One UI's own
     * screen-on transition when it starts, so the tilt holds a little longer ([FOLD_HOLD_S])
     * and the whole run is longer, so the settle isn't over before it is seen.
     */
    const val UNFOLD_DURATION_MS = 750L
    private const val DURATION_S = UNFOLD_DURATION_MS / 1000f

    /** How long the halves hold their starting tilt before springing flat (seconds). */
    const val FOLD_HOLD_S = 0.08f

    /** The lighter variant for reduced motion: the sheen only, no movement. */
    const val REDUCED_DURATION_MS = 250L

    /** The halves' starting angle (degrees from flat). Kept at or under 32 so the edges barely clip. */
    const val FOLD_START_DEG = 32f

    /**
     * The darkest the crease shadow gets (at the start, in the crease). Home is always readable.
     * Softer than the concept's 0.42: on the Fold8 a dark core right on the hinge, between two
     * panels that already have a gap there, read as the screen "cut in the middle".
     */
    const val CREASE_SHADE_MAX = 0.30f
    const val CREASE_RAMP_MAX = 0.12f
    const val BLOOM_MAX = 0.06f
    const val SHEEN_MAX = 0.16f

    /** The crease shadow's narrowest 1/e half-width, as a fraction of a half (it only widens). */
    const val CREASE_MIN_WIDTH = 0.24f

    /** The bloom's 1/e half-width, as a fraction of a half (a glow, never a stroke). */
    const val BLOOM_WIDTH = 0.14f

    /** The broad darkening's 1/e half-width, as a fraction of a half (a smooth hump, no ridge). */
    const val RAMP_WIDTH = 0.70f

    /**
     * Landing: from [LAND_START] every moving value is eased into exactly rest by the curve
     * itself (a smoothstep taper times the spring), so the last frame before t = 1 is within a
     * hair of rest and lands with no velocity; nothing is left for the end-of-run reset to jump.
     */
    const val LAND_START = 0.80f

    /** The overlay (crease shadow, ramp, bloom) fades out fully between these, well before the end. */
    const val OVERLAY_FADE_START = 0.60f
    const val OVERLAY_FADE_END = 0.85f

    /** Smoothstep 0..1 over [a]..[b] (zero slope at both ends). */
    fun smoothstep(a: Float, b: Float, x: Float): Float {
        if (x.isNaN()) return 1f
        val u = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return u * u * (3f - 2f * u)
    }

    /** 1 until [LAND_START], easing to 0 at t = 1 with zero slope (see [LAND_START]). */
    fun landing(t: Float): Float = 1f - smoothstep(LAND_START, 1f, t)

    /** 1 until [OVERLAY_FADE_START], 0 from [OVERLAY_FADE_END]: the overlay is gone before the end. */
    fun overlayFade(t: Float): Float = 1f - smoothstep(OVERLAY_FADE_START, OVERLAY_FADE_END, t)

    fun clamp01(v: Float): Float = if (v.isNaN()) 1f else v.coerceIn(0f, 1f)

    /**
     * A damped spring's displacement going from 1 to 0 (mass 1, stiffness [k], damping ratio
     * [zeta], as AndroidX SpringForce), [s] seconds after it starts. 1 before it starts.
     */
    fun spring(s: Float, k: Float, zeta: Float): Float {
        if (s.isNaN()) return 0f
        if (s <= 0f) return 1f
        val w0 = kotlin.math.sqrt(k)
        return if (zeta < 1f) {
            val wd = w0 * kotlin.math.sqrt(1f - zeta * zeta)
            (kotlin.math.exp(-zeta * w0 * s) * (kotlin.math.cos(wd * s) + (zeta * w0 / wd) * kotlin.math.sin(wd * s))).toFloat()
        } else {
            (kotlin.math.exp(-w0 * s) * (1f + w0 * s)).toFloat()
        }
    }

    /** Seconds since the start for progress [t]. */
    private fun seconds(t: Float): Float = clamp01(t) * DURATION_S

    private inline fun atRest(t: Float, value: () -> Float): Float =
        if (t.isNaN() || t >= 1f) 0f else value()

    /** The halves' fold angle in degrees: [FOLD_START_DEG] at t = 0, springing flat (k 220, ζ 0.86). */
    fun foldAngle(t: Float): Float = atRest(t) { FOLD_START_DEG * spring(seconds(t) - FOLD_HOLD_S, 220f, 0.86f) * landing(t) }

    /** How folded it still is, 1 at the start to 0 flat (drives the crease shadow and bloom). */
    fun foldAmount(t: Float): Float = atRest(t) { (foldAngle(t) / FOLD_START_DEG).coerceIn(0f, 1f) }

    /** Peak alpha of the crease shadow (gaussian at the hinge). */
    fun creaseShade(t: Float): Float = CREASE_SHADE_MAX * foldAmount(t) * overlayFade(t)

    /**
     * Width of the crease shadow as a fraction of a half: [CREASE_MIN_WIDTH] while folded, growing
     * to 80% as it fades, so the shadow sweeps off instead of shrinking to a line.
     */
    fun creaseWidth(t: Float): Float = CREASE_MIN_WIDTH + (0.80f - CREASE_MIN_WIDTH) * (1f - foldAmount(t))

    /** The broad darkening toward the crease. */
    fun creaseRamp(t: Float): Float = CREASE_RAMP_MAX * foldAmount(t) * overlayFade(t)

    /** The warm persimmon glow in the crease core. */
    fun bloom(t: Float): Float = BLOOM_MAX * foldAmount(t) * overlayFade(t)

    /** The sheen's own progress (120 to 560 ms after the hold), or -1 while it isn't showing. */
    private fun sheenProgress(t: Float): Float {
        val s = seconds(t) - FOLD_HOLD_S
        val p = (s - 0.12f) / 0.44f
        return if (t >= 1f || p <= 0f || p >= 1f) -1f else p
    }

    /** Where the sheen band is, as a fraction of a half from the hinge (0) to 1.15. */
    fun sheenPosition(t: Float): Float {
        val p = sheenProgress(t)
        return if (p < 0f) 0f else 1.15f * emphasizedDecelerate(p)
    }

    /** The sheen band's strength (a sine envelope over its run). */
    fun sheenStrength(t: Float): Float {
        val p = sheenProgress(t)
        return if (p < 0f) 0f else SHEEN_MAX * kotlin.math.sin(Math.PI.toFloat() * p) * overlayFade(t)
    }

    /** The reduced-motion variant: the sheen alone over its own 0..1. */
    fun reducedSheenPosition(t: Float): Float = 1.15f * emphasizedDecelerate(clamp01(t))
    fun reducedSheenStrength(t: Float): Float =
        if (t.isNaN() || t >= 1f || t <= 0f) 0f else SHEEN_MAX * kotlin.math.sin(Math.PI.toFloat() * t)

    /**
     * An icon's cascade from the hinge, 1 (full offset) to 0 at rest, with a light overshoot
     * (k 300, ζ 0.62). [ring] is how far it is from the hinge in columns (0 next to it), [row] its
     * row from the top.
     */
    fun iconCascade(t: Float, ring: Float, row: Int): Float = atRest(t) {
        spring(seconds(t) - (0.035f * ring.coerceAtLeast(0f) + 0.015f * row.coerceAtLeast(0)), 300f, 0.62f) * landing(t)
    }

    /**
     * The old per-device-column pull (dp): 14 + 10 per column, up to 44 dp. No longer used on
     * device (it pushed neighbours into each other once the column next to the hinge was capped);
     * the pull is [UnfoldSpread.conceptPullPx], the concept's proportions of the screen width.
     */
    fun iconPullDp(ring: Float): Float = 14f + 10f * ring.coerceIn(0f, 3f)

    const val ICON_START_SCALE = 0.92f

    /** The Glance's settle (60 ms on, k 260, ζ 0.75): 18 dp toward the hinge, scale 0.96. */
    fun glance(t: Float): Float = atRest(t) { spring(seconds(t) - 0.06f, 260f, 0.75f) * landing(t) }
    const val GLANCE_PULL_DP = 18f
    const val GLANCE_START_SCALE = 0.96f

    /** A dock icon's settle (160 ms on, + 50 ms toward the edges; k 320, ζ 0.7). */
    fun dock(t: Float, distance: Float): Float = atRest(t) {
        spring(seconds(t) - (0.16f + 0.05f * distance.coerceIn(0f, 1f)), 320f, 0.7f) * landing(t)
    }
    const val DOCK_DROP_DP = 10f
    const val DOCK_START_SCALE = 0.95f

    /** Scale for a settle value [v] (1 at the start, 0 at rest) from [start]. */
    fun scaleFor(v: Float, start: Float): Float = 1f - (1f - start) * v

    /** M3 emphasized-decelerate, cubic-bezier(0.05, 0.7, 0.1, 1.0). */
    fun emphasizedDecelerate(x: Float): Float = cubicBezier(0.05f, 0.7f, 0.1f, 1f, clamp01(x))

    private fun cubicBezier(x1: Float, y1: Float, x2: Float, y2: Float, x: Float): Float {
        // Solve for the curve parameter u at x (Newton, then bisection as a fallback)
        fun bx(u: Float) = 3f * (1 - u) * (1 - u) * u * x1 + 3f * (1 - u) * u * u * x2 + u * u * u
        fun by(u: Float) = 3f * (1 - u) * (1 - u) * u * y1 + 3f * (1 - u) * u * u * y2 + u * u * u
        var lo = 0f
        var hi = 1f
        var u = x
        repeat(24) {
            val v = bx(u)
            if (kotlin.math.abs(v - x) < 1e-5f) return by(u)
            if (v < x) lo = u else hi = u
            u = (lo + hi) / 2f
        }
        return by(u)
    }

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

/**
 * Which launcher Activity the unfold reveal plays on, and whether it is really showing home.
 *
 * More than one launcher Activity can be alive at once (one stopped in another task), and with
 * per-screen settings applied live the launcher is not recreated on unfold: it stays resumed
 * across the screen swap, so no onResume arrives. The reveal therefore asks, on every retry,
 * which live launcher is showing home now, instead of waiting for a resume callback or trusting
 * whichever Activity a lookup happens to return first.
 */
object UnfoldHome {

    /** What one launcher Activity looks like at this instant. */
    data class State(
        val started: Boolean,
        val resumed: Boolean,
        val windowFocused: Boolean,
        val windowVisible: Boolean,
        val destroyed: Boolean = false,
        val finishing: Boolean = false,
    ) {
        val live: Boolean get() = !destroyed && !finishing
    }

    /**
     * Home is showing when the Activity is resumed, or started with its window focused or
     * visible (the no-recreate unfold: still resumed, or resumed flags briefly out of step while
     * the window stays on screen).
     */
    fun isShowingHome(s: State): Boolean =
        s.live && (s.resumed || (s.started && (s.windowFocused || s.windowVisible)))

    /**
     * Picks the launcher to play on: one showing home (the one that signalled if it is), else the
     * one that signalled if still live (it may be recreating or binding), else any live one.
     */
    fun <T : Any> pick(candidates: List<Pair<T, State>>, signalled: T?): T? {
        val showing = candidates.filter { isShowingHome(it.second) }
        showing.firstOrNull { it.first === signalled }?.let { return it.first }
        showing.firstOrNull()?.let { return it.first }
        candidates.firstOrNull { it.first === signalled && it.second.live }?.let { return it.first }
        return candidates.firstOrNull { it.second.live }?.first
    }
}
