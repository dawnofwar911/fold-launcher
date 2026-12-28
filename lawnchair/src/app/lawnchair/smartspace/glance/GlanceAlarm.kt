package app.lawnchair.smartspace.glance

/**
 * Fold Launcher: when the next alarm earns a place on At a Glance.
 *
 * Pure logic (no Android types) so it can be unit tested.
 */
object GlanceAlarm {
    private const val HOUR = 60 * 60_000L

    /** Above charging (1), below now playing (2): only in front when nothing else is going on. */
    const val SCORE = 1.5f

    /** Any alarm this close is shown. */
    const val WITHIN_MS = 12 * HOUR

    /** From this hour, the next morning's alarm is shown too ("the evening before"). */
    const val EVENING_HOUR = 20

    /** How far ahead "the next morning" reaches from the evening (20:00 + 16 h = noon). */
    const val EVENING_REACH_MS = 16 * HOUR

    fun shouldShow(triggerTime: Long, now: Long, hourNow: Int): Boolean {
        val until = triggerTime - now
        if (until <= 0) return false
        return until <= WITHIN_MS || (hourNow >= EVENING_HOUR && until <= EVENING_REACH_MS)
    }
}
