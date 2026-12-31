package app.lawnchair.foldmotion

import java.util.Locale

/**
 * When a posed unfold starts moving (pure, see UnfoldStartTest).
 *
 * Alex, build 278: "seems good, only thing is it seems to suck in briefly and then does the
 * animation". Since build 270 home is put in the folded start pose (items pulled toward the hinge,
 * scale 0.92, tilt) before its first frame on the inner screen and HELD there until the run
 * started: display on, the glass blur's copy for the inner screen (up to 900 ms), one drawn frame
 * + a fixed 140 ms, and since 274 a home reload (up to 700 ms) + 120 ms widget settle. Whatever
 * of that hold came after the panel lit was a still, sucked-in home before the motion (19:21 log:
 * pose held 222-261 ms on every unfold).
 *
 * Now the decision is made on every frame of home while it is posed, before that frame draws:
 * - display not on yet (or the window not visible): the pose is held; nothing of it can be seen,
 *   so those frames don't count;
 * - ready, display on: the run starts on this frame, the first one that can be seen, and its
 *   clock is anchored to it so the next frame already moves ([START]);
 * - the glass blur's new copy is never waited for (the run holds the glass it has);
 * - a home reload / rebind / widget settle still in flight: home is hidden (not shown posed) for
 *   at most [HIDE_MAX_MS], then the run starts with the rest overlapped ([START_OVERLAPPED]);
 * - anything else that holds the pose with the display on (the launcher's first bind): hidden at
 *   most [HIDE_MAX_MS], then dropped to rest with no run ([DROP]), never posed from rest later.
 * A pose is never held visible: at most the one frame the run starts on.
 */
object UnfoldStart {

    /** The longest home is hidden instead of shown posed while something it waits for lands. */
    const val HIDE_MAX_MS = 300L

    /** At most this many frames of the still pose can be seen before the motion (the start frame). */
    const val VISIBLE_POSE_MAX_FRAMES = 1

    // android.view.Display states (copied: this file stays free of Android for the unit tests)
    const val STATE_UNKNOWN = 0
    const val STATE_OFF = 1
    const val STATE_ON = 2
    const val STATE_DOZE = 3
    const val STATE_DOZE_SUSPEND = 4
    const val STATE_VR = 5
    const val STATE_ON_SUSPEND = 6

    /** What the posed run is waiting for, by how it can be seen. */
    enum class Wait {
        /** Nothing: ready. */
        NONE,

        /** Something that can't be seen anyway (display not on, home's window not visible). */
        INVISIBLE,

        /** A home reload, rebind or widget settle in flight: worth hiding home for a moment. */
        REBIND,

        /** Anything else that holds the pose (the launcher's first bind, a recreate). */
        OTHER,
    }

    enum class Action {
        /** Start the run on this frame (its clock anchored so the next frame moves). */
        START,

        /** Keep the pose; this frame can't be seen. */
        HOLD_INVISIBLE,

        /** Draw this frame with home hidden (workspace and dock alpha 0), pose kept underneath. */
        HIDE,

        /** Hidden long enough: start the run now, what it waited for lands during it. */
        START_OVERLAPPED,

        /** Hidden long enough and no run can start: put home at rest, no run this unfold. */
        DROP,
    }

    /**
     * Whether a frame drawn with the display in [state] can be seen. A state that can't be read
     * (null) or reads unknown counts as on: then the run starts on the first inner frame.
     */
    fun displayVisible(state: Int?): Boolean = when (state) {
        null, STATE_UNKNOWN, STATE_ON, STATE_VR, STATE_ON_SUSPEND -> true
        else -> false
    }

    /**
     * What to do with the posed run on the frame about to draw.
     * [hiddenForMs]: how long home has been hidden this unfold (null: not hidden yet);
     * [hideSpent]: the hide budget was used up earlier this unfold.
     */
    fun decide(wait: Wait, displayVisible: Boolean, hiddenForMs: Long?, hideSpent: Boolean): Action {
        if (!displayVisible || wait == Wait.INVISIBLE) return Action.HOLD_INVISIBLE
        if (wait == Wait.NONE) return Action.START
        val budgetLeft = !hideSpent && (hiddenForMs == null || hiddenForMs < HIDE_MAX_MS)
        if (budgetLeft) return Action.HIDE
        return if (wait == Wait.REBIND) Action.START_OVERLAPPED else Action.DROP
    }

    /**
     * The clock's head start so the frame after the start frame already moves: one frame
     * interval of [refreshHz] (60 Hz when unknown), as a fraction of a run of [durationMs].
     */
    fun headStartFraction(refreshHz: Float?, durationMs: Long): Float {
        if (durationMs <= 0L) return 0f
        val hz = refreshHz?.takeIf { it.isFinite() && it >= 24f && it <= 240f } ?: 60f
        return ((1000f / hz) / durationMs).coerceIn(0f, 0.1f)
    }

    /**
     * The per-run log line: how long the still pose could be seen before the motion.
     * [visibleFrames] frames of it were drawn with the display on and home shown, the first at
     * [firstVisibleAt] (0: none); [startAt] the frame the run started on.
     */
    fun holdLine(
        firstVisibleAt: Long,
        visibleFrames: Int,
        startAt: Long,
        invisibleFrames: Int,
        hiddenFrames: Int,
        reasons: Collection<String>,
    ): String {
        val ms = if (firstVisibleAt > 0L) (startAt - firstVisibleAt).coerceAtLeast(0L) else 0L
        val why = if (reasons.isEmpty()) "none" else reasons.joinToString("; ")
        val over = if (visibleFrames > VISIBLE_POSE_MAX_FRAMES) " OVER (max $VISIBLE_POSE_MAX_FRAMES)" else ""
        return String.format(
            Locale.US,
            "unfold: visible posed hold %d ms (frames %d) before motion%s; posed unseen (display off / window not shown) %d frames, hidden %d frames; held for: %s",
            ms, visibleFrames, over, invisibleFrames, hiddenFrames, why,
        )
    }
}
