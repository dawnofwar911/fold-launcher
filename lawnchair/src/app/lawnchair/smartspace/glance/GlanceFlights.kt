package app.lawnchair.smartspace.glance

import kotlin.math.ceil

/**
 * Fold Launcher: flights on At a Glance, read from calendar events.
 *
 * Gmail adds flights to Google Calendar as "Flight to Hong Kong (BA 31)", starting at departure
 * and ending at arrival. Other titles work when they name a flight number and say it is a flight
 * ("BA31 flight", "✈ EZY 8123") or a route ("BA 31 LHR → HKG", "U2 8123 London to Geneva").
 *
 * Pure logic (no Android types) so it can be unit tested.
 */
object GlanceFlights {
    private const val MINUTE = 60_000L
    private const val HOUR = 60 * MINUTE

    /** Shown from this long before departure. */
    const val LEAD_MS = 24 * HOUR

    /** Inside this window the card counts down to boarding and outranks the calendar. */
    const val SOON_MS = 3 * HOUR

    /** Boarding usually opens this long before departure, when no live data says otherwise. */
    const val BOARDING_BEFORE_MS = 35 * MINUTE

    /** Where live flight data comes from; [FlightStatusSource.None] until a real source is added. */
    @Volatile var statusSource: FlightStatusSource = FlightStatusSource.None

    /** Longest believable flight; a longer event is not treated as one flight. */
    const val MAX_DURATION_MS = 22 * HOUR

    /** Between the calendar (up to 9.5) and timers (10.5). */
    const val SCORE_SOON = 9.8f

    /** Above an upcoming calendar event's base score (3). */
    const val SCORE_LATER = 4f

    data class Flight(
        /** IATA (2) or ICAO (3) airline code, upper case: "BA", "EZY". */
        val airline: String,
        /** Flight number, without the airline: "31", "8123". */
        val number: String,
        val from: String?,
        val to: String?,
    ) {
        val code get() = "$airline $number"
    }

    /** Live data a [FlightStatusSource] may add. Every field is optional. */
    data class Status(
        val gate: String? = null,
        val terminal: String? = null,
        /** Epoch millis of the estimated or actual departure. */
        val departure: Long? = null,
        /** Epoch millis of the estimated or actual arrival. */
        val arrival: Long? = null,
        /** Epoch millis boarding opens. */
        val boarding: Long? = null,
        val cancelled: Boolean = false,
    )

    sealed interface Phase {
        val departure: Long
        val arrival: Long

        /** More than [SOON_MS] to go. */
        data class Later(override val departure: Long, override val arrival: Long) : Phase

        /** Within [SOON_MS], before boarding opens. */
        data class BoardingIn(override val departure: Long, override val arrival: Long, val minutes: Long) : Phase

        /** Boarding has (probably) opened; counting down to departure. */
        data class DepartsIn(override val departure: Long, override val arrival: Long, val minutes: Long) : Phase

        /** Departed, not landed yet. */
        data class InFlight(override val departure: Long, override val arrival: Long) : Phase
    }

    // "Flight to Hong Kong (BA 31)" (Gmail), "Flight to Geneva (U2 8123)"
    private val GMAIL_TITLE = Regex("""(?i)\bflight\s+to\s+(.+?)\s*\(\s*([A-Z0-9]{2,3})\s?(\d{1,4})[A-Z]?\s*\)""")

    // "BA 31", "BA31", "EZY8123", "U2 8123". The airline part needs at least one letter.
    private val FLIGHT_CODE = Regex("""\b([A-Z]{2,3}|[A-Z][0-9]|[0-9][A-Z])\s?(\d{1,4})[A-Z]?\b""")

    // "LHR → HKG", "LHR-HKG", "LHR to HKG"
    private val AIRPORT_PAIR = Regex("""\b([A-Z]{3})\s*(?:→|->|–|—|-|\bto\b)\s*([A-Z]{3})\b""")

    private val TO_PLACE = Regex("""(?i)\bto\s+([\p{L}][\p{L} .'-]{1,40}?)\s*(?:$|[(·|,]|\bon\b|\bvia\b)""")
    private val FROM_PLACE = Regex("""(?i)\bfrom\s+([\p{L}][\p{L} .'-]{1,40}?)\s*(?:$|[(·|,]|\bto\b|\bon\b)""")
    private val FLIGHT_WORD = Regex("""(?i)(\bflight\b|\bflug\b|\bvol\b|\bvuelo\b|✈)""")

    // Codes that look like flight numbers in ordinary titles.
    private val NOT_AIRLINES = setOf("Q1", "Q2", "Q3", "Q4", "H1", "H2", "FY", "PR", "PM", "AM", "UTC", "GMT", "BST")

    /** The flight an event describes, or null when it isn't one. */
    fun parse(title: String, location: String? = null): Flight? {
        GMAIL_TITLE.find(title)?.let { m ->
            val (to, airline, number) = m.destructured
            return Flight(airline.uppercase(), number.trimStart('0').ifEmpty { "0" }, fromOf(title, location), to.trim())
        }
        val code = FLIGHT_CODE.findAll(title).firstOrNull { it.groupValues[1] !in NOT_AIRLINES } ?: return null
        val pair = AIRPORT_PAIR.find(title)
        if (!FLIGHT_WORD.containsMatchIn(title) && pair == null) return null
        val airline = code.groupValues[1]
        val number = code.groupValues[2].trimStart('0').ifEmpty { "0" }
        val rest = title.removeRange(code.range)
        val to = pair?.groupValues?.get(2) ?: TO_PLACE.find(rest)?.groupValues?.get(1)?.trim()
        val from = pair?.groupValues?.get(1) ?: fromOf(rest, location)
        return Flight(airline, number, from, to?.takeIf { it.isNotBlank() })
    }

    private fun fromOf(text: String, location: String?): String? =
        FROM_PLACE.find(text)?.groupValues?.get(1)?.trim()
            ?: location?.trim()?.takeIf { it.isNotEmpty() && it.length <= 40 }

    /**
     * Where the flight is right now, or null outside the card's window.
     * [begin]/[end] are the event's start (departure) and end (arrival).
     */
    fun phaseOf(begin: Long, end: Long, now: Long, status: Status? = null): Phase? {
        if (status?.cancelled == true) return null
        val departure = status?.departure ?: begin
        val arrival = (status?.arrival ?: end).let { if (it - departure in 1..MAX_DURATION_MS) it else departure }
        val boarding = status?.boarding ?: (departure - BOARDING_BEFORE_MS)
        return when {
            now < departure - LEAD_MS -> null
            now < departure - SOON_MS -> Phase.Later(departure, arrival)
            now < boarding -> Phase.BoardingIn(departure, arrival, minutesUntil(boarding, now))
            now < departure -> Phase.DepartsIn(departure, arrival, minutesUntil(departure, now))
            now < arrival -> Phase.InFlight(departure, arrival)
            else -> null
        }
    }

    fun score(phase: Phase): Float = when (phase) {
        is Phase.BoardingIn, is Phase.DepartsIn -> SCORE_SOON
        is Phase.Later, is Phase.InFlight -> SCORE_LATER
    }

    /** Of several flights, the one to show: one about to go beats one in the air beats a later one. */
    fun <T> pick(candidates: List<Pair<T, Phase>>): Pair<T, Phase>? {
        fun rank(p: Phase) = when (p) {
            is Phase.DepartsIn, is Phase.BoardingIn -> 0
            is Phase.InFlight -> 1
            is Phase.Later -> 2
        }
        return candidates.minWithOrNull(compareBy<Pair<T, Phase>>({ rank(it.second) }, { it.second.departure }))
    }

    /** When the card's text next changes, so the provider can sleep until then. */
    fun nextChange(phase: Phase, now: Long): Long = when (phase) {
        is Phase.Later -> minOf(phase.departure - SOON_MS, now + 15 * MINUTE)
        is Phase.BoardingIn, is Phase.DepartsIn -> now + MINUTE - now % MINUTE
        is Phase.InFlight -> minOf(phase.arrival, now + 15 * MINUTE)
    }

    private fun minutesUntil(at: Long, now: Long) = ceil((at - now) / MINUTE.toDouble()).toLong().coerceAtLeast(1)
}

/**
 * Fold Launcher: live flight data (gate, delays, boarding time) for the flight card.
 * The default reads nothing; a source backed by an airline or flight-status API can be set on
 * [GlanceFlights.statusSource] later without touching the provider.
 */
interface FlightStatusSource {
    /** Live status for [flight] scheduled to leave at [scheduledDeparture], or null when unknown. */
    suspend fun statusOf(flight: GlanceFlights.Flight, scheduledDeparture: Long): GlanceFlights.Status?

    /** The default: no live data, so the card works from the calendar event alone. */
    object None : FlightStatusSource {
        override suspend fun statusOf(flight: GlanceFlights.Flight, scheduledDeparture: Long): GlanceFlights.Status? = null
    }
}
