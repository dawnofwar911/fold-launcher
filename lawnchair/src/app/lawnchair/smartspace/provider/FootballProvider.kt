package app.lawnchair.smartspace.provider

import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.util.Log
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.smartspace.glance.GlanceBackoff
import app.lawnchair.smartspace.glance.GlanceBold
import app.lawnchair.smartspace.glance.GlanceFootball
import app.lawnchair.smartspace.glance.GlanceFootballTeams
import app.lawnchair.smartspace.glance.GlanceImages
import app.lawnchair.smartspace.glance.GlanceNet
import app.lawnchair.smartspace.model.SmartspaceAction
import app.lawnchair.smartspace.model.SmartspaceTarget
import com.android.launcher3.R
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onEach

/**
 * Fold Launcher: your football teams on At a Glance (see [GlanceFootball]). Any number of clubs
 * and national teams, picked in At a Glance settings (Tottenham Hotspur by default). Each team
 * gives its own card; a match between two tracked teams gives one. The list order is priority.
 *
 * Per team, fixtures are cached 3 h and the team page 1 h. Only a team with a match from 5 min
 * before kick-off until it ends is polled every 60 s, and a match two tracked teams share is
 * polled once.
 */
class FootballProvider(context: Context) :
    SmartspaceDataSource(
        context,
        R.string.smartspace_football,
        { smartspaceFootball },
    ) {

    private val icon = Icon.createWithResource(context, R.drawable.ic_smartspace_football)
    private val prefs = PreferenceManager2.getInstance(context)

    /** The last team list seen, for [sample]. */
    @Volatile
    private var lastTeams: List<GlanceFootballTeams.Team> = listOf(GlanceFootballTeams.TOTTENHAM)

    @OptIn(ExperimentalCoroutinesApi::class)
    override val internalTargets: Flow<List<SmartspaceTarget>> =
        combine(
            prefs.smartspaceFootballTeams.get(),
            prefs.smartspaceFootballTeamId.get(),
            prefs.smartspaceFootballLeague.get(),
        ) { json, legacyTeam, legacyLeague -> GlanceFootballTeams.decode(json, legacyTeam, legacyLeague) }
            .distinctUntilChanged()
            .onEach { lastTeams = it }
            .flatMapLatest { teams -> if (teams.isEmpty()) flowOf(emptyList()) else track(teams) }
            .distinctUntilChanged()

    private class TeamState {
        val backoff = GlanceBackoff()
        var fixturesAt = 0L
        var teamAt = 0L
        var retryAt = 0L
    }

    private fun track(teams: List<GlanceFootballTeams.Team>): Flow<List<SmartspaceTarget>> = flow {
        val matches = LinkedHashMap<String, GlanceFootball.Match>()
        val fullTimeAt = HashMap<String, Long>()
        val states = teams.associate { it.espnId to TeamState() }

        fun merge(match: GlanceFootball.Match, now: Long) {
            if (match.id.isBlank()) return
            val before = matches[match.id]
            // A cached fixtures list must not turn a finished match back into an upcoming one.
            if (before != null && before.state.ordinal > match.state.ordinal) return
            if (match.state == GlanceFootball.State.POST && before?.state != GlanceFootball.State.POST) {
                // Seen going to full time: now. Already finished when we first saw it: about 115 min after kick-off.
                fullTimeAt[match.id] = if (before != null) now else match.kickOff + 115 * MINUTE
            }
            matches[match.id] = match
        }

        while (true) {
            val now = System.currentTimeMillis()
            matches.values.removeAll { now - it.kickOff > DAY }
            fullTimeAt.keys.retainAll(matches.keys)
            // Matches already polled this round, so two tracked teams playing each other cost one request.
            val polled = HashSet<String>()
            for (team in teams) {
                val state = states.getValue(team.espnId)
                if (now < state.retryAt) continue
                try {
                    if (now - state.fixturesAt > GlanceFootball.FIXTURES_MAX_AGE_MS) {
                        val json = GlanceNet.get(
                            context,
                            GlanceFootball.fixturesUrl(team.espnId, team.league),
                            GlanceFootball.FIXTURES_MAX_AGE_MS,
                        )
                        GlanceFootball.parseSchedule(json).forEach { merge(it, now) }
                        state.fixturesAt = now
                    }
                    val matchTime = matches.values.filter { involves(it, team) && GlanceFootball.isMatchTime(it, now) }
                    val live = matchTime.isNotEmpty()
                    val due = if (live) matchTime.any { it.id !in polled } else now - state.teamAt > HOUR
                    if (due) {
                        val maxAge = if (live) GlanceFootball.LIVE_POLL_MS - 5_000L else HOUR
                        val json = GlanceNet.get(
                            context,
                            GlanceFootball.teamUrl(team.espnId, team.league),
                            maxAge,
                            diskCache = !live,
                        )
                        GlanceFootball.parseTeam(json)?.let {
                            merge(it, now)
                            polled += it.id
                        }
                        state.teamAt = now
                        // Two matches on (rare), or the team page moved on: read the league scoreboard instead.
                        matchTime.filter { it.id !in polled && it.leagueSlug != null }.forEach { m ->
                            val board = GlanceNet.get(
                                context,
                                GlanceFootball.scoreboardUrl(m.leagueSlug!!, m.kickOff),
                                GlanceFootball.LIVE_POLL_MS - 5_000L,
                                diskCache = false,
                            )
                            GlanceFootball.parseScoreboard(board, m.id)?.let { merge(it, now) }
                            polled += m.id
                        }
                    }
                    state.backoff.success()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.d(TAG, "Football data unavailable for one team: ${e.javaClass.simpleName}")
                    state.retryAt = now + state.backoff.failure()
                }
            }
            val phases = phasesFor(teams, matches.values, now) { fullTimeAt[it.id] ?: (it.kickOff + 115 * MINUTE) }
            // Fold: the 2-row Glance shows both crests; fetch them once (cached) before the cards.
            phases.forEach { (phase, _) ->
                listOf(phase.match.home, phase.match.away).forEach { GlanceImages.load(context, crestUrl(it, teams)) }
            }
            emit(phases.map { (phase, priority) -> toTarget(phase, now, teams, priority) })
            val retries = states.values.map { it.retryAt }.filter { it > now }
            val next = (listOf(nextChange(phases.map { it.first }, matches.values, fullTimeAt, now)) + retries).min()
            delay((next - System.currentTimeMillis()).coerceIn(1_000L, 15 * MINUTE) + 50)
        }
    }

    private fun involves(match: GlanceFootball.Match, team: GlanceFootballTeams.Team) =
        match.home.teamId == team.espnId || match.away.teamId == team.espnId

    /** One phase per team, in team order; a match two tracked teams share appears once, at the higher priority. */
    private fun phasesFor(
        teams: List<GlanceFootballTeams.Team>,
        matches: Collection<GlanceFootball.Match>,
        now: Long,
        fullTimeAt: (GlanceFootball.Match) -> Long,
    ): List<Pair<GlanceFootball.Phase, Int>> {
        val byMatch = LinkedHashMap<String, Pair<GlanceFootball.Phase, Int>>()
        teams.forEachIndexed { index, team ->
            val phase = GlanceFootball.phaseOf(matches.filter { involves(it, team) }, now, fullTimeAt) ?: return@forEachIndexed
            if (phase.match.id !in byMatch) byMatch[phase.match.id] = phase to index
        }
        return byMatch.values.toList()
    }

    private fun nextChange(
        phases: List<GlanceFootball.Phase>,
        matches: Collection<GlanceFootball.Match>,
        fullTimeAt: Map<String, Long>,
        now: Long,
    ): Long {
        if (matches.any { GlanceFootball.isMatchTime(it, now) }) return now + GlanceFootball.LIVE_POLL_MS
        if (phases.any { it is GlanceFootball.Phase.Upcoming && it.minutesUntil <= 60 }) return now + MINUTE - now % MINUTE
        val marks = buildList {
            matches.filter { it.state == GlanceFootball.State.PRE }.forEach {
                add(it.kickOff - GlanceFootball.LEAD_MS)
                add(it.kickOff - GlanceFootball.LAST_HOUR_MS)
                add(it.kickOff - 5 * MINUTE)
            }
            fullTimeAt.values.forEach { add(it + GlanceFootball.FULL_TIME_SHOWN_MS) }
        }.filter { it > now }
        return marks.minOrNull() ?: (now + 15 * MINUTE)
    }

    /** The user's short name for a tracked team ("Spurs"), else ESPN's. */
    private fun nameOf(side: GlanceFootball.Side, teams: List<GlanceFootballTeams.Team>): String =
        teams.firstOrNull { it.espnId == side.teamId }?.shortName?.takeIf { it.isNotBlank() } ?: side.name

    private fun toTarget(
        phase: GlanceFootball.Phase,
        now: Long,
        teams: List<GlanceFootballTeams.Team>,
        priority: Int,
    ): SmartspaceTarget {
        val m = phase.match
        val home = nameOf(m.home, teams)
        val away = nameOf(m.away, teams)
        val title = when (phase) {
            is GlanceFootball.Phase.Upcoming ->
                context.getString(R.string.smartspace_football_fixture, home, away, kickOffText(m.kickOff, now))
            is GlanceFootball.Phase.Live -> {
                val score = context.getString(R.string.smartspace_football_score, home, m.home.score ?: "0", m.away.score ?: "0", away)
                m.clock?.let { context.getString(R.string.smartspace_football_live, score, it) } ?: score
            }
            is GlanceFootball.Phase.FullTime -> context.getString(
                R.string.smartspace_football_full_time,
                context.getString(R.string.smartspace_football_score, home, m.home.score ?: "0", m.away.score ?: "0", away),
            )
        }
        return SmartspaceTarget(
            id = "football-${m.id}",
            headerAction = SmartspaceAction(
                id = "footballAction-${m.id}-${phase.javaClass.simpleName}",
                icon = icon,
                title = title,
                subtitle = m.competition,
                intent = if (m.id.startsWith("sample")) null else matchIntent(m.id),
            ),
            // Earlier teams in the list win a tie.
            score = GlanceFootball.score(phase) - PRIORITY_STEP * priority.coerceAtMost(GlanceFootballTeams.MAX_TEAMS),
            featureType = SmartspaceTarget.FeatureType.FEATURE_SPORTS,
            bold = boldInfo(phase, home, away, teams), // Fold
        )
    }

    /**
     * Fold: the 2-row Glance: the competition above, the fixture or the score (in big numerals)
     * as the headline, kick-off or the clock under it, and both crests at the end.
     */
    private fun boldInfo(
        phase: GlanceFootball.Phase,
        home: String,
        away: String,
        teams: List<GlanceFootballTeams.Team>,
    ): GlanceBold.Info {
        val m = phase.match
        val score = context.getString(R.string.smartspace_football_score, home, m.home.score ?: "0", m.away.score ?: "0", away)
        // An upcoming fixture splits its own title ("Spurs v Arsenal · 8:45pm").
        val (headline, support) = when (phase) {
            is GlanceFootball.Phase.Upcoming -> null to null
            is GlanceFootball.Phase.Live -> score to listOfNotNull(context.getString(R.string.glance_bold_live), m.clock).joinToString(GlanceBold.SEPARATOR)
            is GlanceFootball.Phase.FullTime -> score to context.getString(R.string.glance_bold_full_time)
        }
        val crests = listOf(m.home, m.away).mapNotNull { GlanceImages.cached(crestUrl(it, teams)) }
        return GlanceBold.Info(
            eyebrow = m.competition,
            headline = headline,
            support = support,
            visuals = crests,
            numeric = phase !is GlanceFootball.Phase.Upcoming,
        )
    }

    /** Fold: a tracked team's own crest, else ESPN's crest for that team id. */
    private fun crestUrl(side: GlanceFootball.Side, teams: List<GlanceFootballTeams.Team>): String? =
        teams.firstOrNull { it.espnId == side.teamId }?.logoUrl
            ?: side.teamId.takeIf { id -> id.isNotEmpty() && id.all { it.isDigit() } }
                ?.let { "https://a.espncdn.com/i/teamlogos/soccer/500/$it.png" }

    /** "17:30" today, "Tue 19:30" otherwise. */
    private fun kickOffText(kickOff: Long, now: Long): String {
        val time = DateFormat.getTimeFormat(context).format(Date(kickOff))
        return if (DateUtils.isToday(kickOff) || kickOff <= now) time else "${DateFormat.format("EEE", kickOff)} $time"
    }

    private fun matchIntent(id: String) =
        Intent(Intent.ACTION_VIEW, Uri.parse("https://www.espn.co.uk/football/match/_/gameId/$id")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** The first tracked team's kick-off this afternoon, and the second team's match live (or the first's). */
    override fun sample(now: Long): List<SmartspaceTarget> {
        val teams = lastTeams.ifEmpty { listOf(GlanceFootballTeams.TOTTENHAM) }
        fun opponent(team: GlanceFootballTeams.Team) = if (team.national) {
            GlanceFootball.Side("sample-opponent", context.getString(R.string.smartspace_sample_football_away_national), null)
        } else {
            GlanceFootball.Side("sample-opponent", context.getString(R.string.smartspace_sample_football_away), null)
        }
        fun competition(team: GlanceFootballTeams.Team) = context.getString(
            if (team.national) R.string.smartspace_sample_football_competition_national else R.string.smartspace_sample_football_competition,
        )
        fun side(team: GlanceFootballTeams.Team, score: String?) = GlanceFootball.Side(team.espnId, team.label, score)
        val first = teams[0]
        val second = teams.getOrNull(1) ?: first
        val later = GlanceFootball.Match(
            "sample-pre", now + 3 * HOUR, null, competition(first),
            side(first, null), opponent(first), GlanceFootball.State.PRE, null,
        )
        val live = GlanceFootball.Match(
            "sample-live", now - 72 * MINUTE, null, competition(second),
            side(second, "2"), opponent(second).copy(score = "1"), GlanceFootball.State.LIVE, "67'",
        )
        return listOf(
            toTarget(GlanceFootball.Phase.Upcoming(later, 180), now, teams, 0),
            toTarget(GlanceFootball.Phase.Live(live), now, teams, if (second === first) 0 else 1),
        )
    }

    private companion object {
        const val TAG = "FootballProvider"
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
        const val DAY = 24 * HOUR
        const val PRIORITY_STEP = 0.02f
    }
}
