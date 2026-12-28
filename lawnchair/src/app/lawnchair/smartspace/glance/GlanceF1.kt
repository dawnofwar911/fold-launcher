package app.lawnchair.smartspace.glance

import kotlin.math.ceil
import org.json.JSONObject

/**
 * Fold Launcher: the next Formula 1 session, from the free Jolpica (Ergast-compatible) API.
 * - From 24 h before: "Qualifying · Abu Dhabi GP" · "Sat 14:00" (score 3)
 * - Last hour: "in 25 min", score rising to 9 (like calendar events)
 * - During the session (race 2 h, the rest 1 h): "Race live · Abu Dhabi GP" (score 9.4)
 *
 * Live positions / lap / gap come from [liveSource]; the default ([F1LiveSource.None]) has none,
 * so the live card says "Lap data soon". The M5 live tracker plugs in here.
 */
object GlanceF1 {
    const val SCHEDULE_URL = "https://api.jolpi.ca/ergast/f1/current/next.json"
    const val LIVE_TIMING_URL = "https://www.formula1.com/en/timing/f1-live"
    /** The official F1 app (live timing lives in it). */
    const val F1_APP_PACKAGE = "com.softpauer.f1timingapp2014.basic"

    const val SCHEDULE_MAX_AGE_MS = 6 * 60 * 60_000L
    const val LEAD_MS = 24 * 60 * 60_000L
    const val LAST_HOUR_MS = 60 * 60_000L
    private const val MINUTE = 60_000L

    const val SCORE_LATER = 3f
    const val SCORE_STARTING = 9f
    const val SCORE_LIVE = 9.4f

    @Volatile var liveSource: F1LiveSource = F1LiveSource.None

    enum class Kind(val durationMs: Long) {
        PRACTICE_1(60 * MINUTE),
        PRACTICE_2(60 * MINUTE),
        PRACTICE_3(60 * MINUTE),
        SPRINT_QUALIFYING(60 * MINUTE),
        SPRINT(60 * MINUTE),
        QUALIFYING(60 * MINUTE),
        RACE(120 * MINUTE),
    }

    data class Session(val kind: Kind, val start: Long) {
        val end get() = start + kind.durationMs
    }

    data class Weekend(val season: String, val round: String, val raceName: String, val sessions: List<Session>) {
        /** "Abu Dhabi GP" */
        val shortName get() = raceName.replace("Grand Prix", "GP").trim()
    }

    sealed interface Phase {
        val session: Session
        data class Upcoming(override val session: Session, val minutesUntil: Long) : Phase
        data class Live(override val session: Session) : Phase
    }

    /** Jolpica's MRData.RaceTable.Races[0], or null between seasons (Races is empty). */
    fun parse(json: String): Weekend? {
        val race = JSONObject(json).optJSONObject("MRData")
            ?.optJSONObject("RaceTable")
            ?.optJSONArray("Races")
            ?.optJSONObject(0) ?: return null
        val sessions = buildList {
            fun session(kind: Kind, obj: JSONObject?) {
                val start = obj?.let { at(it.optString("date"), it.optString("time")) } ?: return
                this.add(Session(kind, start))
            }
            session(Kind.PRACTICE_1, race.optJSONObject("FirstPractice"))
            session(Kind.PRACTICE_2, race.optJSONObject("SecondPractice"))
            session(Kind.PRACTICE_3, race.optJSONObject("ThirdPractice"))
            session(Kind.SPRINT_QUALIFYING, race.optJSONObject("SprintQualifying") ?: race.optJSONObject("SprintShootout"))
            session(Kind.SPRINT, race.optJSONObject("Sprint"))
            session(Kind.QUALIFYING, race.optJSONObject("Qualifying"))
            session(Kind.RACE, race)
        }.sortedBy { it.start }
        if (sessions.isEmpty()) return null
        return Weekend(
            season = race.optString("season"),
            round = race.optString("round"),
            raceName = race.optString("raceName").ifBlank { "Grand Prix" },
            sessions = sessions,
        )
    }

    /** "2026-12-06" + "13:00:00Z" → epoch millis (UTC). A missing time means it isn't scheduled yet. */
    private fun at(date: String, time: String): Long? {
        if (date.isBlank() || time.isBlank()) return null
        val t = if (time.endsWith("Z") || time.contains('+')) time else "${time}Z"
        return GlanceNet.parseInstant("${date}T$t")
    }

    /** A session under way wins; otherwise the next one starting within 24 h. */
    fun phaseOf(weekend: Weekend, now: Long): Phase? {
        weekend.sessions.firstOrNull { now >= it.start && now < it.end }?.let { return Phase.Live(it) }
        val next = weekend.sessions.firstOrNull { it.start > now } ?: return null
        val until = next.start - now
        if (until > LEAD_MS) return null
        return Phase.Upcoming(next, ceil(until / MINUTE.toDouble()).toLong().coerceAtLeast(1))
    }

    fun score(phase: Phase): Float = when (phase) {
        is Phase.Live -> SCORE_LIVE
        is Phase.Upcoming -> {
            val minutes = phase.minutesUntil
            val lastHour = LAST_HOUR_MS / MINUTE
            if (minutes >= lastHour) {
                SCORE_LATER
            } else {
                SCORE_LATER + (SCORE_STARTING - SCORE_LATER) * (1f - minutes.toFloat() / lastHour)
            }
        }
    }

    /** When the card next needs redrawing: each minute in the last hour and live, else at the hour mark. */
    fun nextChange(weekend: Weekend?, phase: Phase?, now: Long): Long {
        if (phase is Phase.Live || (phase is Phase.Upcoming && phase.minutesUntil <= LAST_HOUR_MS / MINUTE)) {
            return now + MINUTE - now % MINUTE
        }
        val upcoming = weekend?.sessions?.firstOrNull { it.start > now } ?: return now + 60 * MINUTE
        val marks = listOf(upcoming.start - LEAD_MS, upcoming.start - LAST_HOUR_MS, upcoming.start).filter { it > now }
        return (marks.minOrNull() ?: (now + 60 * MINUTE)).coerceAtMost(now + 15 * MINUTE)
    }
}

/**
 * Fold Launcher: live race data for the F1 card. The planned M5 tracker (F1's unofficial live
 * timing SignalR feed) implements this; until then [None] returns nothing and the card falls back
 * to "Lap data soon".
 */
interface F1LiveSource {
    data class Position(val position: Int, val driverCode: String)

    data class LiveState(
        /** Running order, leader first; may be partial. */
        val positions: List<Position>,
        val lap: Int?,
        val totalLaps: Int?,
        /** Gap from P1 to P2, as the timing feed writes it ("+2.104"). */
        val leaderGap: String?,
    )

    /** Called about every 30 s while [session] is live. Return null when nothing is known. */
    suspend fun live(session: GlanceF1.Session, weekend: GlanceF1.Weekend): LiveState?

    object None : F1LiveSource {
        override suspend fun live(session: GlanceF1.Session, weekend: GlanceF1.Weekend): LiveState? = null
    }
}
