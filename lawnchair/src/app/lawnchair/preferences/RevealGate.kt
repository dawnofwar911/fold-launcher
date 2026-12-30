package app.lawnchair.preferences

/**
 * Origami: when the launcher, hidden for a per-screen rebuild on a fold ([ScreenScope]), is shown
 * again. Pure (no Android calls) so it is unit tested (fold/tests).
 *
 * [hide] notes the moment the window content was hidden; the first of [reveal] (the rebuilt
 * launcher bound or drew its first frame, or the hard timeout) shows it again and returns how
 * long it was hidden; later calls return null. [isOverdue] is the hard timeout: the launcher
 * must never stay hidden longer than [timeoutMs], whatever signals do or don't arrive.
 */
class RevealGate(val timeoutMs: Long) {

    /** Uptime the content was hidden at, or [NOT_HIDDEN]. */
    var hiddenAt: Long = NOT_HIDDEN
        private set

    val isHidden: Boolean get() = hiddenAt != NOT_HIDDEN

    /** The content is hidden from [now] (a second hide while hidden starts the clock again). */
    fun hide(now: Long) {
        hiddenAt = now
    }

    /** Shows the content: how long it was hidden (ms), or null when it wasn't hidden. */
    fun reveal(now: Long): Long? {
        if (!isHidden) return null
        val elapsed = (now - hiddenAt).coerceAtLeast(0L)
        hiddenAt = NOT_HIDDEN
        return elapsed
    }

    /** Whether it has been hidden for [timeoutMs] or longer. */
    fun isOverdue(now: Long): Boolean = isHidden && now - hiddenAt >= timeoutMs

    companion object {
        const val NOT_HIDDEN = Long.MIN_VALUE
    }
}
