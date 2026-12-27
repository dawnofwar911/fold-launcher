package app.lawnchair.smartspace.glance

import kotlin.math.ceil

/**
 * Fold Launcher: when a calendar event deserves the At a Glance line, and how urgent it is.
 *
 * Pure logic (no Android types) so it can be unit tested.
 * - Upcoming: shown from [LEAD_MINUTES] before start, counting down.
 * - Started: shown as "Now" for the first [NOW_MINUTES] (or until it ends, if sooner).
 */
object GlanceTiming {
    const val LEAD_MINUTES = 60L
    const val NOW_MINUTES = 10L
    private const val MINUTE = 60_000L

    /** Scores sit between calendar (3) and low battery (10) in SmartspaceScores. */
    const val MIN_SCORE = 3f
    const val MAX_SCORE = 9.5f

    data class Event(val id: Long, val title: String, val begin: Long, val end: Long, val location: String?)

    sealed interface Phase {
        val event: Event
        data class Upcoming(override val event: Event, val minutesUntil: Long) : Phase
        data class Now(override val event: Event) : Phase
    }

    fun phaseOf(event: Event, now: Long): Phase? {
        val untilStart = event.begin - now
        return when {
            untilStart > LEAD_MINUTES * MINUTE -> null
            untilStart > 0 -> Phase.Upcoming(event, ceil(untilStart / MINUTE.toDouble()).toLong().coerceAtLeast(1))
            now < event.end && now < event.begin + NOW_MINUTES * MINUTE -> Phase.Now(event)
            else -> null
        }
    }

    /** The one event that matters right now: something happening beats something coming up. */
    fun pick(events: List<Event>, now: Long): Phase? {
        val phases = events.mapNotNull { phaseOf(it, now) }
        return phases.firstOrNull { it is Phase.Now } ?: phases.minByOrNull { it.event.begin }
    }

    /** Urgency rises as the start approaches; peaks while it is starting. */
    fun score(phase: Phase): Float = when (phase) {
        is Phase.Now -> MAX_SCORE
        is Phase.Upcoming -> {
            val closeness = 1f - (phase.minutesUntil.toFloat() / LEAD_MINUTES).coerceIn(0f, 1f)
            MIN_SCORE + (MAX_SCORE - MIN_SCORE) * closeness
        }
    }
}
