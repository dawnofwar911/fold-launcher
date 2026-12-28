package app.lawnchair.smartspace.provider

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.provider.AlarmClock
import android.text.format.DateFormat
import androidx.core.content.getSystemService
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.smartspace.glance.GlanceBold
import app.lawnchair.smartspace.glance.GlanceAlarm
import app.lawnchair.smartspace.model.SmartspaceAction
import app.lawnchair.smartspace.model.SmartspaceTarget
import app.lawnchair.util.broadcastReceiverFlow
import com.android.launcher3.R
import java.util.Calendar
import java.util.Date
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

/**
 * Fold Launcher: the next alarm on At a Glance, the evening before. "Alarm 06:30" · "Tomorrow".
 * Shown when the alarm is within 12 h, or from 20:00 for an alarm the next morning, and only
 * ever in front when nothing else matters (score 1.5). Tap opens the clock app's alarm.
 */
class NextAlarmProvider(context: Context) :
    SmartspaceDataSource(
        context,
        R.string.smartspace_next_alarm,
        { smartspaceNextAlarm },
    ) {

    private val icon = Icon.createWithResource(context, R.drawable.ic_smartspace_alarm)
    private val alarmManager = context.getSystemService<AlarmManager>()

    private val alarmChanges: Flow<Unit> =
        broadcastReceiverFlow(context, IntentFilter(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED))
            .map { }
            .onStart { emit(Unit) }

    private val minuteTicks: Flow<Long> = flow {
        while (true) {
            val now = System.currentTimeMillis()
            emit(now)
            delay(MINUTE - now % MINUTE + 50)
        }
    }

    override val internalTargets: Flow<List<SmartspaceTarget>> =
        combine(alarmChanges, minuteTicks, PreferenceManager2.INSTANCE.get(context).smartspaceAlarmApp.get()) { _, _, app ->
            alarmApp = app
            listOfNotNull(buildTarget(System.currentTimeMillis()))
        }
            .distinctUntilChanged()

    private fun buildTarget(now: Long): SmartspaceTarget? {
        val alarm = alarmManager?.nextAlarmClock ?: return null
        // Fold: say which app set it, and honour "Alarm app" (Samsung Clock's bedtime reminders etc.)
        val creator = alarm.showIntent?.creatorPackage
        val wanted = alarmApp
        if (wanted.isNotEmpty() && creator != wanted) return null
        val hourNow = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)
        if (!GlanceAlarm.shouldShow(alarm.triggerTime, now, hourNow)) return null
        return alarmTarget(alarm.triggerTime, alarm.showIntent, now, creator?.let(::appLabel))
    }

    @Volatile private var alarmApp: String = ""

    private fun appLabel(pkg: String): String? = runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrNull()

    /** Tomorrow at 06:30. */
    override fun sample(now: Long): List<SmartspaceTarget> {
        val at = Calendar.getInstance().apply {
            timeInMillis = now
            add(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 6)
            set(Calendar.MINUTE, 30)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        return listOf(alarmTarget(at, null, now))
    }

    private fun alarmTarget(triggerTime: Long, showIntent: android.app.PendingIntent?, now: Long, app: String? = null): SmartspaceTarget {
        val time = DateFormat.getTimeFormat(context).format(Date(triggerTime))
        val day = if (isTomorrow(triggerTime, now)) context.getString(R.string.smartspace_alarm_tomorrow) else null
        val subtitle = listOfNotNull(day, app).joinToString(" · ").ifEmpty { null }
        val showAlarms = Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return SmartspaceTarget(
            id = "nextAlarm-$triggerTime",
            headerAction = SmartspaceAction(
                id = "nextAlarmAction-$triggerTime",
                icon = icon,
                title = context.getString(R.string.smartspace_alarm_at, time),
                subtitle = subtitle,
                pendingIntent = showIntent,
                intent = if (showIntent == null) showAlarms else null,
            ),
            score = GlanceAlarm.SCORE,
            featureType = SmartspaceTarget.FeatureType.FEATURE_UPCOMING_ALARM,
            // Fold: 2-row Glance: "Alarm" above the time in big numerals, the day (and app) under it
            bold = GlanceBold.Info(headline = time, support = subtitle, numeric = true),
        )
    }

    private fun isTomorrow(time: Long, now: Long): Boolean {
        val a = Calendar.getInstance().apply { timeInMillis = time }
        val b = Calendar.getInstance().apply { timeInMillis = now }
        return a.get(Calendar.DAY_OF_YEAR) != b.get(Calendar.DAY_OF_YEAR) || a.get(Calendar.YEAR) != b.get(Calendar.YEAR)
    }

    companion object {
        private const val MINUTE = 60_000L

        /** Fold: choices for "Alarm app"; "" = any app. */
        val APPS = listOf(
            "" to R.string.glance_alarm_app_any,
            "com.urbandroid.sleep" to R.string.glance_alarm_app_sleep_as_android,
            "com.google.android.deskclock" to R.string.glance_alarm_app_google_clock,
            "com.sec.android.app.clockpackage" to R.string.glance_alarm_app_samsung_clock,
        )
    }
}
