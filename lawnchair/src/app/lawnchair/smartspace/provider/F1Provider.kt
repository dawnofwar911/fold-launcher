package app.lawnchair.smartspace.provider

import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.text.format.DateFormat
import android.util.Log
import app.lawnchair.smartspace.glance.GlanceBold
import app.lawnchair.smartspace.glance.F1LiveSource
import app.lawnchair.smartspace.glance.GlanceBackoff
import app.lawnchair.smartspace.glance.GlanceF1
import app.lawnchair.smartspace.glance.GlanceNet
import app.lawnchair.smartspace.model.SmartspaceAction
import app.lawnchair.smartspace.model.SmartspaceTarget
import com.android.launcher3.R
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow

/**
 * Fold Launcher: the next F1 session on At a Glance (see [GlanceF1]). Schedule cached 6 h.
 * Tap opens the F1 app if it is installed, else F1 live timing on the web.
 */
class F1Provider(context: Context) :
    SmartspaceDataSource(
        context,
        R.string.smartspace_f1,
        { smartspaceF1 },
    ) {

    private val icon = Icon.createWithResource(context, R.drawable.ic_smartspace_flag)
    private val backoff = GlanceBackoff()

    override val internalTargets: Flow<List<SmartspaceTarget>> = flow {
        var weekend: GlanceF1.Weekend? = null
        var fetchedAt = 0L
        var retryAt = 0L
        while (true) {
            val now = System.currentTimeMillis()
            if (now - fetchedAt > GlanceF1.SCHEDULE_MAX_AGE_MS && now >= retryAt) {
                try {
                    weekend = GlanceF1.parse(GlanceNet.get(context, GlanceF1.SCHEDULE_URL, GlanceF1.SCHEDULE_MAX_AGE_MS))
                    fetchedAt = now
                    backoff.success()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.d(TAG, "Schedule unavailable: ${e.javaClass.simpleName}")
                    retryAt = now + backoff.failure()
                }
            }
            val phase = weekend?.let { GlanceF1.phaseOf(it, now) }
            // The race weekend moved on (last session over): fetch the next one sooner.
            if (weekend != null && phase == null && weekend.sessions.all { it.end < now }) fetchedAt = 0L
            val live = if (phase is GlanceF1.Phase.Live && weekend != null) liveState(phase.session, weekend) else null
            emit(listOfNotNull(if (phase != null && weekend != null) toTarget(weekend, phase, live, now) else null))
            val next = if (phase is GlanceF1.Phase.Live) now + LIVE_POLL_MS else GlanceF1.nextChange(weekend, phase, now)
            delay((next - System.currentTimeMillis()).coerceIn(1_000L, 15 * MINUTE) + 50)
        }
    }.distinctUntilChanged()

    private suspend fun liveState(session: GlanceF1.Session, weekend: GlanceF1.Weekend): F1LiveSource.LiveState? = try {
        GlanceF1.liveSource.live(session, weekend)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.d(TAG, "Live data unavailable: ${e.javaClass.simpleName}")
        null
    }

    private fun toTarget(weekend: GlanceF1.Weekend, phase: GlanceF1.Phase, live: F1LiveSource.LiveState?, now: Long): SmartspaceTarget {
        val session = phase.session
        val name = context.getString(sessionName(session.kind))
        val (title, subtitle) = when (phase) {
            is GlanceF1.Phase.Live -> context.getString(R.string.smartspace_f1_live, name, weekend.shortName) to liveText(live)
            is GlanceF1.Phase.Upcoming -> context.getString(R.string.smartspace_f1_session, name, weekend.shortName) to
                whenText(session.start, phase.minutesUntil)
        }
        return SmartspaceTarget(
            id = "f1-${weekend.season}-${weekend.round}-${session.kind}",
            headerAction = SmartspaceAction(
                id = "f1Action-${weekend.season}-${weekend.round}-${session.kind}",
                icon = icon,
                title = title,
                subtitle = subtitle,
                intent = openIntent(),
            ),
            score = GlanceF1.score(phase),
            featureType = SmartspaceTarget.FeatureType.FEATURE_SPORTS,
            bold = boldInfo(weekend, phase, name, subtitle, live), // Fold
        )
    }

    /**
     * Fold: the 2-row Glance: the Grand Prix above, the session as the headline, when (or the
     * laps) under it, the flag at the end, and a track counting down the last hours (or the laps).
     */
    private fun boldInfo(
        weekend: GlanceF1.Weekend,
        phase: GlanceF1.Phase,
        name: String,
        subtitle: String,
        live: F1LiveSource.LiveState?,
    ): GlanceBold.Info {
        val progress = when (phase) {
            is GlanceF1.Phase.Upcoming -> if (phase.minutesUntil <= COUNTDOWN_MINUTES) {
                1f - phase.minutesUntil.toFloat() / COUNTDOWN_MINUTES
            } else {
                null
            }
            is GlanceF1.Phase.Live -> {
                val lap = live?.lap
                val total = live?.totalLaps
                if (lap != null && total != null && total > 0) lap.toFloat() / total else null
            }
        }
        return GlanceBold.Info(
            eyebrow = weekend.shortName,
            headline = name,
            support = if (phase is GlanceF1.Phase.Live) {
                listOf(context.getString(R.string.glance_bold_live), subtitle).joinToString(GlanceBold.SEPARATOR)
            } else {
                subtitle
            },
            progress = progress,
            visuals = listOf(icon),
            visualStyle = GlanceBold.VisualStyle.TONAL,
        )
    }

    private fun liveText(live: F1LiveSource.LiveState?): String {
        if (live == null) return context.getString(R.string.smartspace_f1_lap_data_soon)
        val lap = live.lap?.let { lap ->
            live.totalLaps?.let { context.getString(R.string.smartspace_f1_lap_of, lap, it) }
                ?: context.getString(R.string.smartspace_f1_lap, lap)
        }
        val leader = live.positions.minByOrNull { it.position }?.driverCode
        val gap = live.leaderGap?.let { g -> leader?.let { "$it $g" } } ?: leader
        return listOfNotNull(lap, gap).joinToString(" · ").ifBlank { context.getString(R.string.smartspace_f1_lap_data_soon) }
    }

    /** "in 25 min", "in 2 h 15 min", or "Sat 14:00" when it's more than 6 h away. */
    private fun whenText(start: Long, minutesUntil: Long): String = when {
        minutesUntil < 60 -> context.getString(R.string.smartspace_glance_in_minutes, minutesUntil)
        minutesUntil < 6 * 60 -> context.getString(R.string.smartspace_glance_in_hours_minutes, minutesUntil / 60, minutesUntil % 60)
        else -> dayAndTime(start)
    }

    private fun dayAndTime(time: Long): String {
        val day = DateFormat.format("EEE", time)
        return "$day ${DateFormat.getTimeFormat(context).format(Date(time))}"
    }

    private fun openIntent(): Intent {
        val app = runCatching { context.packageManager.getLaunchIntentForPackage(GlanceF1.F1_APP_PACKAGE) }.getOrNull()
        return (app ?: Intent(Intent.ACTION_VIEW, Uri.parse(GlanceF1.LIVE_TIMING_URL))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private fun sessionName(kind: GlanceF1.Kind): Int = when (kind) {
        GlanceF1.Kind.PRACTICE_1 -> R.string.smartspace_f1_fp1
        GlanceF1.Kind.PRACTICE_2 -> R.string.smartspace_f1_fp2
        GlanceF1.Kind.PRACTICE_3 -> R.string.smartspace_f1_fp3
        GlanceF1.Kind.SPRINT_QUALIFYING -> R.string.smartspace_f1_sprint_qualifying
        GlanceF1.Kind.SPRINT -> R.string.smartspace_f1_sprint
        GlanceF1.Kind.QUALIFYING -> R.string.smartspace_f1_qualifying
        GlanceF1.Kind.RACE -> R.string.smartspace_f1_race
    }

    /** Qualifying in 2 h 15 min, and the race live. */
    override fun sample(now: Long): List<SmartspaceTarget> {
        val quali = GlanceF1.Session(GlanceF1.Kind.QUALIFYING, now + 135 * MINUTE)
        val race = GlanceF1.Session(GlanceF1.Kind.RACE, now - 40 * MINUTE)
        val weekend = GlanceF1.Weekend("sample", "0", "Abu Dhabi Grand Prix", listOf(quali, race))
        return listOf(
            toTarget(weekend, GlanceF1.Phase.Upcoming(quali, 135), null, now),
            toTarget(weekend, GlanceF1.Phase.Live(race), null, now),
        )
    }

    private companion object {
        const val TAG = "F1Provider"
        const val MINUTE = 60_000L
        const val LIVE_POLL_MS = 30_000L
        const val COUNTDOWN_MINUTES = 180L // Fold
    }
}
