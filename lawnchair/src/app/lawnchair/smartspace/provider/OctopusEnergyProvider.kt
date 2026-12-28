package app.lawnchair.smartspace.provider

import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.text.format.DateFormat
import android.util.Log
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.smartspace.glance.GlanceBold
import app.lawnchair.smartspace.glance.GlanceBackoff
import app.lawnchair.smartspace.glance.GlanceOctopus
import app.lawnchair.smartspace.glance.OctopusCredentials
import app.lawnchair.smartspace.model.SmartspaceAction
import app.lawnchair.smartspace.model.SmartspaceTarget
import com.android.launcher3.R
import java.text.DecimalFormat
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

/**
 * Fold Launcher: Octopus Energy on At a Glance (see [GlanceOctopus]).
 * - "Saving Session 17:30–18:30" from 3 h before (9 in the last hour), "ends in 20 min" during (9.6)
 * - "Cheap power now · 7.5p until 05:30" while the rate is under the user's threshold (4)
 * - "Peak price 16:00–19:00" heads-up from 3 h before and while it lasts (3)
 * Shows nothing until the API key and account number are entered in At a Glance settings.
 * Rates and sessions refresh every 30 min, backing off when Octopus can't be reached.
 */
class OctopusEnergyProvider(context: Context) :
    SmartspaceDataSource(
        context,
        R.string.smartspace_octopus,
        { smartspaceOctopus },
    ) {

    private val icon = Icon.createWithResource(context, R.drawable.ic_smartspace_bolt)
    private val credentials = OctopusCredentials.get(context)
    private val prefs = PreferenceManager2.getInstance(context)
    private val pence = DecimalFormat("0.#")

    private data class Settings(val config: OctopusCredentials.Config?, val cheap: Float, val peak: Float)

    @OptIn(ExperimentalCoroutinesApi::class)
    override val internalTargets: Flow<List<SmartspaceTarget>> =
        combine(credentials.config, prefs.smartspaceOctopusCheapPence.get(), prefs.smartspaceOctopusPeakPence.get()) { c, cheap, peak ->
            Settings(c, cheap, peak)
        }
            .distinctUntilChanged()
            .flatMapLatest { settings ->
                val config = settings.config
                if (config == null || config.apiKey.isEmpty() || config.account.isEmpty()) {
                    flowOf(emptyList())
                } else {
                    track(config, settings.cheap, settings.peak)
                }
            }
            .distinctUntilChanged()

    private fun track(config: OctopusCredentials.Config, cheapPence: Float, peakPence: Float): Flow<List<SmartspaceTarget>> = flow {
        var rates = emptyList<GlanceOctopus.Rate>()
        var sessions = emptyList<GlanceOctopus.SavingSession>()
        var ratesAt = 0L
        var sessionsAt = 0L
        var ratesRetry = 0L
        var sessionsRetry = 0L
        val ratesBackoff = GlanceBackoff()
        val sessionsBackoff = GlanceBackoff()
        while (true) {
            val now = System.currentTimeMillis()
            if (now - ratesAt > GlanceOctopus.REFRESH_MS && now >= ratesRetry) {
                try {
                    rates = GlanceOctopus.tariff(context, config, now)?.let { GlanceOctopus.rates(context, it, now) } ?: emptyList()
                    ratesAt = now
                    ratesBackoff.success()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.d(TAG, "Rates unavailable: ${e.javaClass.simpleName}")
                    ratesRetry = now + ratesBackoff.failure()
                }
            }
            if (now - sessionsAt > GlanceOctopus.REFRESH_MS && now >= sessionsRetry) {
                try {
                    sessions = GlanceOctopus.savingSessions(config, now)
                    sessionsAt = now
                    sessionsBackoff.success()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.d(TAG, "Saving Sessions unavailable: ${e.javaClass.simpleName}")
                    sessionsRetry = now + sessionsBackoff.failure()
                }
            }
            emit(buildTargets(rates, sessions, cheapPence, peakPence, now))
            delay(MINUTE - System.currentTimeMillis() % MINUTE + 50)
        }
    }

    private fun buildTargets(
        rates: List<GlanceOctopus.Rate>,
        sessions: List<GlanceOctopus.SavingSession>,
        cheapPence: Float,
        peakPence: Float,
        now: Long,
    ): List<SmartspaceTarget> = listOfNotNull(
        GlanceOctopus.savingPhase(sessions, now)?.let { savingTarget(it) },
        GlanceOctopus.cheapNow(rates, cheapPence, now)?.let { cheapTarget(it) },
        GlanceOctopus.peak(rates, peakPence, now)?.let { peakTarget(it, now) },
    )

    private fun savingTarget(phase: GlanceOctopus.SavingPhase): SmartspaceTarget {
        val s = phase.session
        val subtitle = when (phase) {
            is GlanceOctopus.SavingPhase.During -> context.getString(R.string.smartspace_octopus_ends_in, minutes(phase.minutesLeft))
            is GlanceOctopus.SavingPhase.Before -> listOf(
                context.getString(R.string.smartspace_glance_in, minutes(phase.minutesUntil)),
                context.getString(if (s.joined) R.string.smartspace_octopus_joined else R.string.smartspace_octopus_not_joined),
            ).joinToString(" · ")
        }
        // Fold: 2-row Glance: "Saving Session" above the times, a track filling during the session
        val length = (s.end - s.start).coerceAtLeast(1L)
        val bold = GlanceBold.Info(
            eyebrow = context.getString(R.string.glance_bold_saving_session),
            headline = "${time(s.start)}–${time(s.end)}",
            support = subtitle,
            progress = (phase as? GlanceOctopus.SavingPhase.During)?.let { 1f - (it.minutesLeft * MINUTE).toFloat() / length },
        )
        return target(
            "octopus-saving-${s.id}",
            context.getString(R.string.smartspace_octopus_saving_session, time(s.start), time(s.end)),
            subtitle,
            GlanceOctopus.score(phase),
            bold,
        )
    }

    private fun cheapTarget(span: GlanceOctopus.Span): SmartspaceTarget = target(
        "octopus-cheap",
        context.getString(R.string.smartspace_octopus_cheap_now, pence.format(span.pence), time(span.to)),
        null,
        GlanceOctopus.SCORE_CHEAP,
        // Fold: 2-row Glance: the price as the headline, the time left in the cheap spell as a track
        GlanceBold.Info(
            eyebrow = context.getString(R.string.glance_bold_cheap_power),
            headline = context.getString(R.string.glance_bold_pence_kwh, pence.format(span.pence)),
            support = context.getString(R.string.glance_bold_until, time(span.to)),
            progress = spanProgress(span),
        ),
    )

    /** Fold: how far through [span] we are, 0..1. */
    private fun spanProgress(span: GlanceOctopus.Span): Float {
        val length = (span.to - span.from).coerceAtLeast(1L)
        return ((System.currentTimeMillis() - span.from).toFloat() / length).coerceIn(0f, 1f)
    }

    private fun peakTarget(span: GlanceOctopus.Span, now: Long): SmartspaceTarget {
        val subtitle = if (now >= span.from) {
            context.getString(R.string.smartspace_octopus_peak_now, pence.format(span.pence))
        } else {
            context.getString(R.string.smartspace_octopus_peak_up_to, pence.format(span.pence))
        }
        return target(
            "octopus-peak-${span.from}",
            context.getString(R.string.smartspace_octopus_peak, time(span.from), time(span.to)),
            subtitle,
            GlanceOctopus.SCORE_PEAK,
            GlanceBold.Info( // Fold
                eyebrow = context.getString(R.string.glance_bold_peak_price),
                headline = "${time(span.from)}–${time(span.to)}",
                support = subtitle,
                progress = if (now >= span.from) spanProgress(span) else null,
            ),
        )
    }

    private fun target(id: String, title: String, subtitle: String?, score: Float, bold: GlanceBold.Info? = null) = SmartspaceTarget(
        id = id,
        headerAction = SmartspaceAction(
            id = "${id}Action",
            icon = icon,
            title = title,
            subtitle = subtitle,
            intent = Intent(Intent.ACTION_VIEW, Uri.parse(GlanceOctopus.DASHBOARD_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ),
        score = score,
        featureType = SmartspaceTarget.FeatureType.FEATURE_REMINDER,
        bold = bold, // Fold
    )

    private fun time(t: Long) = DateFormat.getTimeFormat(context).format(Date(t))

    private fun minutes(m: Long): String = if (m < 60) {
        context.getString(R.string.smartspace_flight_minutes, m)
    } else {
        context.getString(R.string.smartspace_flight_hours_minutes, m / 60, m % 60)
    }

    /** A joined Saving Session under way, and cheap overnight power. */
    override fun sample(now: Long): List<SmartspaceTarget> {
        val session = GlanceOctopus.SavingSession("sample", now - 40 * MINUTE, now + 20 * MINUTE, joined = true)
        return listOf(
            savingTarget(GlanceOctopus.SavingPhase.During(session, 20)),
            cheapTarget(GlanceOctopus.Span(now - 30 * MINUTE, now + 4 * 60 * MINUTE, 7.5)),
        )
    }

    private companion object {
        const val TAG = "OctopusEnergy"
        const val MINUTE = 60_000L
    }
}
