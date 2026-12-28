package app.lawnchair.smartspace.glance

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.json.JSONArray
import org.json.JSONObject

/**
 * Fold Launcher: one football team's next match and live score, from ESPN's public site API
 * (no key). Team = ESPN team id (Tottenham Hotspur is 367) and a league slug for the schedule;
 * "all" covers every competition (league, cups, Europe).
 *
 * - From 24 h before: "Spurs v Arsenal · 17:30" (score 3, last hour rising to 8.5)
 * - Live: "Spurs 2–1 Arsenal · 67'" (score 9.3), refreshed every 60 s
 * - Full time: "FT Spurs 2–1 Arsenal" for 2 h (score 3)
 */
object GlanceFootball {
    const val DEFAULT_TEAM_ID = "367"
    const val DEFAULT_LEAGUE = "all"
    private const val BASE = "https://site.api.espn.com/apis/site/v2/sports/soccer"

    const val FIXTURES_MAX_AGE_MS = 3 * 60 * 60_000L
    const val RESULTS_MAX_AGE_MS = 30 * 60_000L
    const val LIVE_POLL_MS = 60_000L
    const val LEAD_MS = 24 * 60 * 60_000L
    const val LAST_HOUR_MS = 60 * 60_000L
    const val FULL_TIME_SHOWN_MS = 2 * 60 * 60_000L
    /** Give up on a match that never reports full time (abandoned, feed stuck). */
    const val MAX_MATCH_MS = 4 * 60 * 60_000L
    private const val MINUTE = 60_000L

    const val SCORE_LATER = 3f
    const val SCORE_KICK_OFF = 8.5f
    const val SCORE_LIVE = 9.3f
    const val SCORE_FULL_TIME = 3f

    private val ESPN_DATE = DateTimeFormatter.ofPattern("yyyyMMdd")
    /** ESPN files a match under its US Eastern date. */
    private val ESPN_ZONE: ZoneId = ZoneId.of("America/New_York")

    enum class State { PRE, LIVE, POST }

    data class Side(val teamId: String, val name: String, val score: String?)

    data class Match(
        val id: String,
        val kickOff: Long,
        val leagueSlug: String?,
        val competition: String?,
        val home: Side,
        val away: Side,
        val state: State,
        /** "67'", "HT", "FT"… */
        val clock: String?,
    )

    sealed interface Phase {
        val match: Match
        data class Upcoming(override val match: Match, val minutesUntil: Long) : Phase
        data class Live(override val match: Match) : Phase
        data class FullTime(override val match: Match) : Phase
    }

    fun fixturesUrl(teamId: String, league: String) = "$BASE/${slug(league)}/teams/${id(teamId)}/schedule?fixture=true"
    fun resultsUrl(teamId: String, league: String) = "$BASE/${slug(league)}/teams/${id(teamId)}/schedule"
    /** The team's page: its nextEvent carries the live status and score, at a tenth of the schedule's size. */
    fun teamUrl(teamId: String, league: String) = "$BASE/${slug(league)}/teams/${id(teamId)}"
    fun scoreboardUrl(leagueSlug: String, kickOff: Long): String =
        "$BASE/${slug(leagueSlug)}/scoreboard?dates=${ESPN_DATE.format(Instant.ofEpochMilli(kickOff).atZone(ESPN_ZONE))}"

    private fun slug(s: String) = s.trim().lowercase().filter { it.isLetterOrDigit() || it == '.' || it == '_' }.ifEmpty { DEFAULT_LEAGUE }
    private fun id(s: String) = s.trim().filter { it.isDigit() }.ifEmpty { DEFAULT_TEAM_ID }

    /** Matches in a team schedule response (events[]). */
    fun parseSchedule(json: String): List<Match> = JSONObject(json).optJSONArray("events").objects().mapNotNull { parseEvent(it, null) }

    /** The team's next (or current) match, from team.nextEvent[0]. */
    fun parseTeam(json: String): Match? =
        JSONObject(json).optJSONObject("team")?.optJSONArray("nextEvent")?.optJSONObject(0)?.let { parseEvent(it, null) }

    /** One match from a league scoreboard response, by its id. */
    fun parseScoreboard(json: String, matchId: String): Match? {
        val root = JSONObject(json)
        val slug = root.optJSONArray("leagues")?.optJSONObject(0)?.optString("slug")
        return root.optJSONArray("events").objects().firstOrNull { it.optString("id") == matchId }?.let { parseEvent(it, slug) }
    }

    private fun parseEvent(event: JSONObject, leagueSlug: String?): Match? {
        val competition = event.optJSONArray("competitions")?.optJSONObject(0) ?: return null
        val kickOff = GlanceNet.parseInstant(competition.optString("date").ifBlank { event.optString("date") }) ?: return null
        val sides = competition.optJSONArray("competitors").objects().map { c ->
            val team = c.optJSONObject("team")
            c.optString("homeAway") to Side(
                teamId = team?.optString("id").orEmpty(),
                name = team?.optString("shortDisplayName")?.takeIf { it.isNotBlank() }
                    ?: team?.optString("displayName").orEmpty(),
                score = scoreOf(c.opt("score")),
            )
        }.toMap()
        val home = sides["home"] ?: return null
        val away = sides["away"] ?: return null
        val status = competition.optJSONObject("status") ?: event.optJSONObject("status")
        val type = status?.optJSONObject("type")
        val state = when (type?.optString("state")) {
            "in" -> State.LIVE
            "post" -> State.POST
            else -> State.PRE
        }
        val clock = when {
            state == State.LIVE && type?.optString("name") == "STATUS_HALFTIME" -> "HT"
            state == State.LIVE -> status?.optString("displayClock")?.takeIf { it.isNotBlank() }
            else -> type?.optString("shortDetail")?.takeIf { it.isNotBlank() }
        }
        val league = event.optJSONObject("league")
        return Match(
            id = event.optString("id"),
            kickOff = kickOff,
            leagueSlug = league?.optString("slug")?.takeIf { it.isNotBlank() } ?: leagueSlug,
            competition = league?.optString("abbreviation")?.takeIf { it.isNotBlank() }
                ?: league?.optString("shortName")?.takeIf { it.isNotBlank() },
            home = home,
            away = away,
            state = state,
            clock = clock,
        )
    }

    /** Schedules give {"displayValue":"2"}, scoreboards give "2". */
    private fun scoreOf(raw: Any?): String? = when (raw) {
        is JSONObject -> raw.optString("displayValue").takeIf { it.isNotBlank() }
        is String -> raw.takeIf { it.isNotBlank() }
        is Number -> raw.toInt().toString()
        else -> null
    }

    /**
     * What to show now: a live match, then a match that kicked off but hasn't reported yet,
     * then a result from the last 2 h, then the next kick-off within 24 h.
     */
    fun phaseOf(matches: Collection<Match>, now: Long, fullTimeAt: (Match) -> Long): Phase? {
        matches.firstOrNull { it.state == State.LIVE && now - it.kickOff < MAX_MATCH_MS }?.let { return Phase.Live(it) }
        matches.filter { it.state == State.POST && now - fullTimeAt(it) in 0L until FULL_TIME_SHOWN_MS }
            .maxByOrNull { it.kickOff }?.let { return Phase.FullTime(it) }
        val next = matches.filter { it.state == State.PRE && it.kickOff - now <= LEAD_MS && now - it.kickOff < MAX_MATCH_MS }
            .minByOrNull { it.kickOff } ?: return null
        val minutes = ((next.kickOff - now + MINUTE - 1) / MINUTE).coerceAtLeast(0)
        return Phase.Upcoming(next, minutes)
    }

    /** True while the match should be polled every minute: from 5 min before kick-off until it ends. */
    fun isMatchTime(match: Match, now: Long): Boolean =
        match.state != State.POST && now >= match.kickOff - 5 * MINUTE && now - match.kickOff < MAX_MATCH_MS

    fun score(phase: Phase): Float = when (phase) {
        is Phase.Live -> SCORE_LIVE
        is Phase.FullTime -> SCORE_FULL_TIME
        is Phase.Upcoming -> {
            val lastHour = LAST_HOUR_MS / MINUTE
            if (phase.minutesUntil >= lastHour) {
                SCORE_LATER
            } else {
                SCORE_LATER + (SCORE_KICK_OFF - SCORE_LATER) * (1f - phase.minutesUntil.toFloat() / lastHour)
            }
        }
    }

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
}
