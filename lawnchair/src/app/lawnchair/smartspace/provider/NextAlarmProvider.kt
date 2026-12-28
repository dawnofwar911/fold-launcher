package app.lawnchair.smartspace.provider

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.provider.AlarmClock
import android.text.format.DateFormat
import androidx.core.content.getSystemService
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
        combine(alarmChanges, minuteTicks) { _, _ -> listOfNotNull(buildTarget(System.currentTimeMillis())) }
            .distinctUntilChanged()

    private fun buildTarget(now: Long): SmartspaceTarget? {
        val alarm = alarmManager?.nextAlarmClock ?: return null
        val hourNow = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)
        if (!GlanceAlarm.shouldShow(alarm.triggerTime, now, hourNow)) return null
        return alarmTarget(alarm.triggerTime, alarm.showIntent, now)
    }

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

    private fun alarmTarget(triggerTime: Long, showIntent: android.app.PendingIntent?, now: Long): SmartspaceTarget {
        val time = DateFormat.getTimeFormat(context).format(Date(triggerTime))
        val subtitle = if (isTomorrow(triggerTime, now)) context.getString(R.string.smartspace_alarm_tomorrow) else null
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
        )
    }

    private fun isTomorrow(time: Long, now: Long): Boolean {
        val a = Calendar.getInstance().apply { timeInMillis = time }
        val b = Calendar.getInstance().apply { timeInMillis = now }
        return a.get(Calendar.DAY_OF_YEAR) != b.get(Calendar.DAY_OF_YEAR) || a.get(Calendar.YEAR) != b.get(Calendar.YEAR)
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}
