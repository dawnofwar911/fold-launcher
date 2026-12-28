package app.lawnchair.smartspace.glance

import kotlin.math.abs
import kotlin.math.ceil

/**
 * Fold Launcher: countdown timers on At a Glance (phone clock apps and Google Home speakers).
 *
 * Pure logic (no Android types) so it can be unit tested.
 */
object GlanceTimers {
    /**
     * Above every calendar score (max 9.5) and low battery (10), below the torch (11).
     * A running timer is the thing you need right now, Pixel-style; low battery returns when it ends.
     */
    const val SCORE = 10.5f

    /** A timer still ringing after this long is dropped, in case its source forgot to clear it. */
    const val RINGING_GRACE_MS = 10 * 60_000L

    /** Two timers ending this close together are taken to be the same timer seen twice. */
    const val SAME_TIMER_MS = 3_000L

    /** Speakers are polled faster once a timer is this close to done. */
    const val FAST_POLL_BELOW_MS = 2 * 60_000L

    /** Key in a target's extras holding the epoch millis its timer ends at. */
    const val EXTRA_ENDS_AT = "foldGlanceTimerEndsAt"

    /** Key in a target's extras saying the timer came from a speaker (preferred when de-duplicating). */
    const val EXTRA_FROM_SPEAKER = "foldGlanceTimerFromSpeaker"

    data class Timer(
        val key: String,
        val label: String?,
        /** Epoch millis it ends at, or null when paused. */
        val endsAt: Long?,
        /** Remaining millis while paused. */
        val pausedRemaining: Long? = null,
    ) {
        val isPaused get() = endsAt == null
    }

    sealed interface State {
        data class Running(val remainingMs: Long) : State
        data class Paused(val remainingMs: Long) : State
        data object Ringing : State
    }

    fun stateOf(timer: Timer, now: Long): State? {
        val endsAt = timer.endsAt
        if (endsAt == null) {
            return timer.pausedRemaining?.takeIf { it > 0 }?.let { State.Paused(it) }
        }
        val remaining = endsAt - now
        return when {
            remaining > 0 -> State.Running(remaining)
            -remaining < RINGING_GRACE_MS -> State.Ringing
            else -> null
        }
    }

    /** "4:32", "12:05", "1:02:03". Rounds up so it never shows 0:00 while still running. */
    fun formatRemaining(remainingMs: Long): String {
        val totalSeconds = ceil(remainingMs.coerceAtLeast(0) / 1000.0).toLong()
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            "%d:%02d:%02d".format(hours, minutes, seconds)
        } else {
            "%d:%02d".format(minutes, seconds)
        }
    }

    /** The soonest-ending running timer first, then ringing ones, then paused ones. */
    fun mostUrgent(timers: List<Timer>, now: Long): Timer? = timers
        .mapNotNull { t -> stateOf(t, now)?.let { t to it } }
        .minByOrNull { (_, state) ->
            when (state) {
                is State.Ringing -> -1L
                is State.Running -> state.remainingMs
                is State.Paused -> Long.MAX_VALUE / 2 + state.remainingMs
            }
        }
        ?.first

    /** Milliseconds until the displayed seconds change, so the ticker lands right on the boundary. */
    fun delayToNextSecond(timer: Timer, now: Long): Long {
        val endsAt = timer.endsAt ?: return 1000L
        val remaining = endsAt - now
        if (remaining <= 0) return 1000L
        val intoSecond = remaining % 1000
        return (if (intoSecond == 0L) 1000L else intoSecond) + 5
    }

    /** Whether two end times belong to the same timer seen from two places. */
    fun isSameTimer(endsAtA: Long?, endsAtB: Long?): Boolean =
        endsAtA != null && endsAtB != null && abs(endsAtA - endsAtB) <= SAME_TIMER_MS

    /**
     * Keeps one of each timer that shows on both the phone and a speaker.
     * [endsAtOf] reads a candidate's end time (null for non-timers, which are always kept);
     * [fromSpeaker] says which copy to keep (the speaker's, as it carries the room name).
     */
    fun <T> dedupe(items: List<T>, endsAtOf: (T) -> Long?, fromSpeaker: (T) -> Boolean): List<T> {
        val speakerEnds = items.filter(fromSpeaker).mapNotNull(endsAtOf)
        return items.filter { item ->
            if (fromSpeaker(item)) return@filter true
            val endsAt = endsAtOf(item) ?: return@filter true
            speakerEnds.none { isSameTimer(it, endsAt) }
        }
    }
}
