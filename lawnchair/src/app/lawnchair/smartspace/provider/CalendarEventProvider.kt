package app.lawnchair.smartspace.provider

import android.Manifest
import android.app.Activity
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.provider.Settings
import android.text.format.DateFormat
import android.util.Log
import androidx.core.content.ContextCompat
import app.lawnchair.BlankActivity
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.smartspace.glance.GlanceBold
import app.lawnchair.smartspace.glance.GlanceFlights
import app.lawnchair.smartspace.glance.GlanceLeaveBy
import app.lawnchair.smartspace.glance.GlanceTiming
import app.lawnchair.smartspace.model.SmartspaceAction
import app.lawnchair.smartspace.model.SmartspaceTarget
import com.android.launcher3.R
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * Fold Launcher: next calendar event on At a Glance.
 * "Standup · In 12 min · Room 3", then "Standup · Now · until 10:15".
 * Re-evaluated on every minute boundary and whenever the calendar changes.
 */
class CalendarEventProvider(context: Context) :
    SmartspaceDataSource(
        context,
        R.string.smartspace_calendar_events,
        { smartspaceCalendarEvents },
    ) {

    private val icon = Icon.createWithResource(context, R.drawable.ic_smartspace_event)

    private val calendarChanges: Flow<Unit> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }
        context.contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, observer)
        trySend(Unit)
        awaitClose { context.contentResolver.unregisterContentObserver(observer) }
    }

    private val minuteTicks: Flow<Long> = flow {
        while (true) {
            val now = System.currentTimeMillis()
            emit(now)
            delay(MINUTE - now % MINUTE + 50)
        }
    }

    // Flights get their own card (FlightProvider); leave them out here while it's on.
    private val flightsShownElsewhere = PreferenceManager2.getInstance(context).smartspaceFlights.get()

    override val internalTargets: Flow<List<SmartspaceTarget>> =
        // Fold: events the leave-by card is covering are left out too
        combine(calendarChanges, minuteTicks, flightsShownElsewhere, GlanceLeaveBy.shown) { _, _, skipFlights, leaveBy ->
            Triple(System.currentTimeMillis(), skipFlights, leaveBy)
        }
            .map { (now, skipFlights, leaveBy) -> listOfNotNull(buildTarget(now, skipFlights, leaveBy)) }
            .distinctUntilChanged()
            .flowOn(Dispatchers.IO)

    private fun buildTarget(now: Long, skipFlights: Boolean, leaveBy: Set<String> = emptySet()): SmartspaceTarget? {
        val events = queryEvents(now).let { all ->
            if (skipFlights) all.filter { GlanceFlights.parse(it.title, it.location) == null } else all
        }.filter { GlanceLeaveBy.key(it.id, it.begin) !in leaveBy } // Fold: leave-by covers these
        val phase = GlanceTiming.pick(events, now) ?: return null
        return toTarget(phase)
    }

    override fun sample(now: Long): List<SmartspaceTarget> {
        val event = GlanceTiming.Event(
            id = -1,
            title = context.getString(R.string.smartspace_sample_event),
            begin = now + 12 * MINUTE,
            end = now + 42 * MINUTE,
            location = context.getString(R.string.smartspace_sample_event_room),
        )
        // Fold: and one already on, so the 2-row Glance's track shows in the preview
        val onNow = event.copy(id = -2, begin = now - 6 * MINUTE, end = now + 24 * MINUTE)
        return listOfNotNull(
            GlanceTiming.phaseOf(event, now)?.let { toTarget(it) },
            GlanceTiming.phaseOf(onNow, now)?.let { toTarget(it) },
        )
    }

    private fun toTarget(phase: GlanceTiming.Phase): SmartspaceTarget {
        val event = phase.event
        val timeFormat = DateFormat.getTimeFormat(context)
        val whenText = when (phase) {
            is GlanceTiming.Phase.Upcoming -> context.getString(R.string.smartspace_calendar_in_minutes, phase.minutesUntil)
            is GlanceTiming.Phase.Now -> context.getString(
                R.string.smartspace_calendar_now_until,
                timeFormat.format(Date(event.end)),
            )
        }
        val subtitle = listOfNotNull(whenText, event.location?.takeIf { it.isNotBlank() })
            .joinToString(" · ")
        val openEvent = Intent(Intent.ACTION_VIEW)
            .setData(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, event.id))
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, event.begin)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, event.end)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return SmartspaceTarget(
            id = "calendarEvent-${event.id}-${event.begin}",
            headerAction = SmartspaceAction(
                id = "calendarEventAction-${event.id}-${event.begin}",
                icon = icon,
                title = event.title,
                subtitle = subtitle,
                intent = openEvent,
            ),
            score = GlanceTiming.score(phase),
            featureType = SmartspaceTarget.FeatureType.FEATURE_CALENDAR,
            // Fold: 2-row Glance: the event as the headline, a track while it's on
            bold = GlanceBold.Info(
                eyebrow = context.getString(
                    if (phase is GlanceTiming.Phase.Now) R.string.glance_bold_happening_now else R.string.glance_bold_calendar,
                ),
                headline = event.title,
                support = if (phase is GlanceTiming.Phase.Now) {
                    listOfNotNull(
                        context.getString(R.string.glance_bold_until, timeFormat.format(Date(event.end))),
                        event.location?.takeIf { it.isNotBlank() },
                    ).joinToString(GlanceBold.SEPARATOR)
                } else {
                    subtitle
                },
                progress = if (phase is GlanceTiming.Phase.Now && event.end > event.begin) {
                    ((System.currentTimeMillis() - event.begin).toFloat() / (event.end - event.begin)).coerceIn(0f, 1f)
                } else {
                    null
                },
            ),
        )
    }

    private fun queryEvents(now: Long): List<GlanceTiming.Event> {
        if (!hasPermission()) return emptyList()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, now - GlanceTiming.NOW_MINUTES * MINUTE)
            ContentUris.appendId(it, now + GlanceTiming.LEAD_MINUTES * MINUTE)
        }.build()
        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.EVENT_LOCATION,
        )
        val selection = "${CalendarContract.Instances.ALL_DAY} = 0" +
            " AND ${CalendarContract.Instances.VISIBLE} = 1" +
            " AND ${CalendarContract.Instances.SELF_ATTENDEE_STATUS} != ${CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED}"
        return try {
            context.contentResolver.query(uri, projection, selection, null, "${CalendarContract.Instances.BEGIN} ASC")
                ?.use { c ->
                    buildList {
                        while (c.moveToNext()) {
                            add(
                                GlanceTiming.Event(
                                    id = c.getLong(0),
                                    title = c.getString(1)?.takeIf { it.isNotBlank() }
                                        ?: context.getString(R.string.smartspace_calendar_untitled),
                                    begin = c.getLong(2),
                                    end = c.getLong(3),
                                    location = c.getString(4),
                                ),
                            )
                        }
                    }
                } ?: emptyList()
        } catch (e: SecurityException) {
            Log.w(TAG, "Calendar permission revoked", e)
            emptyList()
        }
    }

    private fun hasPermission() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    override suspend fun requiresSetup(): Boolean = !hasPermission()

    override suspend fun startSetup(activity: Activity) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.fromParts("package", activity.packageName, null))
        BlankActivity.startBlankActivityDialog(
            activity,
            intent,
            activity.getString(R.string.smartspace_calendar_permission_title),
            activity.getString(R.string.smartspace_calendar_permission_message),
            activity.getString(R.string.title_change_settings),
        )
    }

    companion object {
        private const val TAG = "CalendarEventProvider"
        private const val MINUTE = 60_000L
    }
}
