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
import app.lawnchair.smartspace.glance.GlanceFootball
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

/**
 * Fold Launcher: your football team on At a Glance (see [GlanceFootball]). Tottenham Hotspur by
 * default; any ESPN team id and league slug can be set in At a Glance settings.
 * Fixtures are cached 3 h, the team page 1 h, and while a match is on it is polled every 60 s.
 */
class FootballProvider(context: Context) :
    SmartspaceDataSource(
        context,
        R.string.smartspace_football,
        { smartspaceFootball },
    ) {

    private val icon = Icon.createWithResource(context, R.drawable.ic_smartspace_football)
    private val prefs = PreferenceManager2.getInstance(context)

    @OptIn(ExperimentalCoroutinesApi::class)
    override val internalTargets: Flow<List<SmartspaceTarget>> =
        combine(prefs.smartspaceFootballTeamId.get(), prefs.smartspaceFootballLeague.get()) { team, league -> team to league }
            .distinctUntilChanged()
            .flatMapLatest { (team, league) -> track(team, league) }
            .distinctUntilChanged()

    private fun track(teamId: String, league: String): Flow<List<SmartspaceTarget>> = flow {
        val matches = LinkedHashMap<String, GlanceFootball.Match>()
        val fullTimeAt = HashMap<String, Long>()
        val backoff = GlanceBackoff()
        var fixturesAt = 0L
        var teamAt = 0L
        var retryAt = 0L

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
            if (now >= retryAt) {
                try {
                    if (now - fixturesAt > GlanceFootball.FIXTURES_MAX_AGE_MS) {
                        val json = GlanceNet.get(context, GlanceFootball.fixturesUrl(teamId, league), GlanceFootball.FIXTURES_MAX_AGE_MS)
                        GlanceFootball.parseSchedule(json).forEach { merge(it, now) }
                        fixturesAt = now
                    }
                    val matchTime = matches.values.filter { GlanceFootball.isMatchTime(it, now) }
                    if (matchTime.isNotEmpty() || now - teamAt > HOUR) {
                        val maxAge = if (matchTime.isNotEmpty()) GlanceFootball.LIVE_POLL_MS - 5_000L else HOUR
                        val json = GlanceNet.get(context, GlanceFootball.teamUrl(teamId, league), maxAge, diskCache = matchTime.isEmpty())
                        val fromTeam = GlanceFootball.parseTeam(json)?.also { merge(it, now) }
                        teamAt = now
                        // Two matches on (rare), or the team page moved on: read the league scoreboard instead.
                        matchTime.filter { it.id != fromTeam?.id && it.leagueSlug != null }.forEach { m ->
                            val board = GlanceNet.get(
                                context,
                                GlanceFootball.scoreboardUrl(m.leagueSlug!!, m.kickOff),
                                GlanceFootball.LIVE_POLL_MS - 5_000L,
                                diskCache = false,
                            )
                            GlanceFootball.parseScoreboard(board, m.id)?.let { merge(it, now) }
                        }
                    }
                    backoff.success()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.d(TAG, "Football data unavailable: ${e.javaClass.simpleName}")
                    retryAt = now + backoff.failure()
                }
            }
            val phase = GlanceFootball.phaseOf(matches.values, now) { fullTimeAt[it.id] ?: (it.kickOff + 115 * MINUTE) }
            emit(listOfNotNull(phase?.let { toTarget(it, now) }))
            delay((nextChange(phase, matches.values, fullTimeAt, now) - System.currentTimeMillis()).coerceIn(1_000L, 15 * MINUTE) + 50)
        }
    }

    private fun nextChange(
        phase: GlanceFootball.Phase?,
        matches: Collection<GlanceFootball.Match>,
        fullTimeAt: Map<String, Long>,
        now: Long,
    ): Long {
        if (matches.any { GlanceFootball.isMatchTime(it, now) }) return now + GlanceFootball.LIVE_POLL_MS
        if (phase is GlanceFootball.Phase.Upcoming && phase.minutesUntil <= 60) return now + MINUTE - now % MINUTE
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

    private fun toTarget(phase: GlanceFootball.Phase, now: Long): SmartspaceTarget {
        val m = phase.match
        val home = m.home.name
        val away = m.away.name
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
            score = GlanceFootball.score(phase),
            featureType = SmartspaceTarget.FeatureType.FEATURE_SPORTS,
        )
    }

    /** "17:30" today, "Tue 19:30" otherwise. */
    private fun kickOffText(kickOff: Long, now: Long): String {
        val time = DateFormat.getTimeFormat(context).format(Date(kickOff))
        return if (DateUtils.isToday(kickOff) || kickOff <= now) time else "${DateFormat.format("EEE", kickOff)} $time"
    }

    private fun matchIntent(id: String) =
        Intent(Intent.ACTION_VIEW, Uri.parse("https://www.espn.co.uk/football/match/_/gameId/$id")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Kick-off this afternoon, and the same match live. */
    override fun sample(now: Long): List<SmartspaceTarget> {
        val spurs = context.getString(R.string.smartspace_sample_football_home)
        val arsenal = context.getString(R.string.smartspace_sample_football_away)
        val league = context.getString(R.string.smartspace_sample_football_competition)
        fun match(id: String, state: GlanceFootball.State, kickOff: Long, score: Pair<String?, String?>, clock: String?) =
            GlanceFootball.Match(
                id, kickOff, "eng.1", league,
                GlanceFootball.Side("367", spurs, score.first), GlanceFootball.Side("359", arsenal, score.second),
                state, clock,
            )
        val later = match("sample-pre", GlanceFootball.State.PRE, now + 3 * HOUR, null to null, null)
        val live = match("sample-live", GlanceFootball.State.LIVE, now - 72 * MINUTE, "2" to "1", "67'")
        return listOf(
            toTarget(GlanceFootball.Phase.Upcoming(later, 180), now),
            toTarget(GlanceFootball.Phase.Live(live), now),
        )
    }

    private companion object {
        const val TAG = "FootballProvider"
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
        const val DAY = 24 * HOUR
    }
}
