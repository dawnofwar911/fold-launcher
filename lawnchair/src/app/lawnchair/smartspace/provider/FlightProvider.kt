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
import app.lawnchair.smartspace.model.SmartspaceAction
import app.lawnchair.smartspace.model.SmartspaceTarget
import com.android.launcher3.R
import java.util.Date
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/**
 * Fold Launcher: the next flight on At a Glance, from calendar events (Gmail adds them for you).
 * - From 24 h before: "BA 31 to Hong Kong" · "Departs 18:40"
 * - Within 3 h: "Boarding in 25 min · departs 18:40", then "Departs in 10 min"
 * - In the air: "BA 31 lands 13:55" (in the arrival airport's time zone when the event has one)
 *
 * The plain calendar card for the same event is left out by [CalendarEventProvider] while this is on.
 * Live gate and delay data can come from [GlanceFlights.statusSource]; by default there is none.
 */
class FlightProvider(context: Context) :
    SmartspaceDataSource(
        context,
        R.string.smartspace_flights,
        { smartspaceFlights },
    ) {

    private val icon = Icon.createWithResource(context, R.drawable.ic_smartspace_flight)

    private data class FlightEvent(
        val id: Long,
        val begin: Long,
        val end: Long,
        val beginZone: String?,
        val endZone: String?,
        val flight: GlanceFlights.Flight,
    )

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

    @OptIn(ExperimentalCoroutinesApi::class)
    override val internalTargets: Flow<List<SmartspaceTarget>> = calendarChanges
        .flatMapLatest {
            flow {
                while (true) {
                    val now = System.currentTimeMillis()
                    val (target, nextChange) = buildTarget(now)
                    emit(listOfNotNull(target))
                    delay((nextChange - System.currentTimeMillis()).coerceIn(1_000L, 15 * MINUTE) + 50)
                }
            }
        }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    private suspend fun buildTarget(now: Long): Pair<SmartspaceTarget?, Long> {
        val candidates = queryFlights(now).mapNotNull { event ->
            val status = runCatching { GlanceFlights.statusSource.statusOf(event.flight, event.begin) }
                .onFailure { Log.d(TAG, "Flight status unavailable: ${it.javaClass.simpleName}") }
                .getOrNull()
            GlanceFlights.phaseOf(event.begin, event.end, now, status)?.let { (event to status) to it }
        }
        val (picked, phase) = GlanceFlights.pick(candidates) ?: return null to now + 15 * MINUTE
        val (event, status) = picked
        return toTarget(event, status, phase) to GlanceFlights.nextChange(phase, now)
    }

    private fun toTarget(event: FlightEvent, status: GlanceFlights.Status?, phase: GlanceFlights.Phase): SmartspaceTarget {
        val flight = event.flight
        val departs = timeIn(phase.departure, event.beginZone)
        val lands = timeIn(phase.arrival, event.endZone ?: event.beginZone)
        val named = flight.to?.let { context.getString(R.string.smartspace_flight_to, flight.code, it) } ?: flight.code
        val gate = status?.gate?.let { context.getString(R.string.smartspace_flight_gate, it) }
        val (title, subtitle) = when (phase) {
            is GlanceFlights.Phase.Later -> named to context.getString(R.string.smartspace_flight_departs, departs)
            is GlanceFlights.Phase.BoardingIn -> named to listOfNotNull(
                context.getString(R.string.smartspace_flight_boarding_in, formatMinutes(phase.minutes)),
                gate,
                context.getString(R.string.smartspace_flight_departs_lower, departs),
            ).joinToString(" · ")
            is GlanceFlights.Phase.DepartsIn -> named to listOfNotNull(
                context.getString(R.string.smartspace_flight_departs_in, formatMinutes(phase.minutes)),
                gate,
            ).joinToString(" · ")
            is GlanceFlights.Phase.InFlight ->
                context.getString(R.string.smartspace_flight_lands, flight.code, lands) to flight.to
        }
        val openEvent = Intent(Intent.ACTION_VIEW)
            .setData(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, event.id))
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, event.begin)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, event.end)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return SmartspaceTarget(
            id = "flight-${event.id}-${event.begin}",
            headerAction = SmartspaceAction(
                id = "flightAction-${event.id}-${event.begin}",
                icon = icon,
                title = title,
                subtitle = subtitle,
                intent = openEvent,
            ),
            score = GlanceFlights.score(phase),
            featureType = SmartspaceTarget.FeatureType.FEATURE_FLIGHT,
            bold = boldInfo(flight, phase, subtitle, lands), // Fold
        )
    }

    /**
     * Fold: the 2-row Glance: the flight number above, where it's going as the headline, boarding,
     * gate or landing time under it, and a track across the flight while it's in the air.
     */
    private fun boldInfo(flight: GlanceFlights.Flight, phase: GlanceFlights.Phase, subtitle: String?, lands: String): GlanceBold.Info {
        val inAir = phase is GlanceFlights.Phase.InFlight
        val length = (phase.arrival - phase.departure).coerceAtLeast(1L)
        return GlanceBold.Info(
            eyebrow = flight.code,
            headline = flight.to?.let { to -> flight.from?.let { "$it → $to" } ?: to } ?: flight.code,
            support = if (inAir) context.getString(R.string.smartspace_flight_lands, flight.code, lands).substringAfter(flight.code).trim() else subtitle,
            progress = if (inAir) ((System.currentTimeMillis() - phase.departure).toFloat() / length).coerceIn(0f, 1f) else null,
        )
    }

    override fun sample(now: Long): List<SmartspaceTarget> {
        val flight = GlanceFlights.Flight("BA", "31", "London", "Hong Kong")
        val duration = 12 * 60 * MINUTE + 15 * MINUTE
        // Before departure, boarding countdown, in the air.
        return listOf(now + 6 * 60 * MINUTE, now + GlanceFlights.BOARDING_BEFORE_MS + 25 * MINUTE, now - 2 * 60 * MINUTE)
            .mapIndexedNotNull { i, departs ->
                val event = FlightEvent(-1L - i, departs, departs + duration, "Europe/London", "Asia/Hong_Kong", flight)
                GlanceFlights.phaseOf(event.begin, event.end, now)?.let { toTarget(event, null, it) }
            }
    }

    /** "18:40" in the airport's zone when the calendar knows it, else the phone's. */
    private fun timeIn(time: Long, zone: String?): String {
        val format = DateFormat.getTimeFormat(context)
        zone?.let { TimeZone.getTimeZone(it) }?.let { format.timeZone = it }
        return format.format(Date(time))
    }

    private fun formatMinutes(minutes: Long): String = if (minutes < 60) {
        context.getString(R.string.smartspace_flight_minutes, minutes)
    } else {
        context.getString(R.string.smartspace_flight_hours_minutes, minutes / 60, minutes % 60)
    }

    private fun queryFlights(now: Long): List<FlightEvent> {
        if (!hasPermission()) return emptyList()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, now - GlanceFlights.MAX_DURATION_MS)
            ContentUris.appendId(it, now + GlanceFlights.LEAD_MS)
        }.build()
        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.EVENT_TIMEZONE,
            CalendarContract.Instances.EVENT_END_TIMEZONE,
        )
        val selection = "${CalendarContract.Instances.ALL_DAY} = 0" +
            " AND ${CalendarContract.Instances.VISIBLE} = 1" +
            " AND ${CalendarContract.Instances.SELF_ATTENDEE_STATUS} != ${CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED}"
        return try {
            context.contentResolver.query(uri, projection, selection, null, "${CalendarContract.Instances.BEGIN} ASC")
                ?.use { c ->
                    buildList {
                        while (c.moveToNext()) {
                            val title = c.getString(1) ?: continue
                            val flight = GlanceFlights.parse(title, c.getString(4)) ?: continue
                            add(
                                FlightEvent(
                                    id = c.getLong(0),
                                    begin = c.getLong(2),
                                    end = c.getLong(3),
                                    beginZone = c.getString(5),
                                    endZone = c.getString(6),
                                    flight = flight,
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

    // Calendar events asks for the same permission; don't ask twice.
    override suspend fun requiresSetup(): Boolean = !hasPermission() &&
        !PreferenceManager2.getInstance(context).smartspaceCalendarEvents.get().first()

    override suspend fun startSetup(activity: Activity) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.fromParts("package", activity.packageName, null))
        BlankActivity.startBlankActivityDialog(
            activity,
            intent,
            activity.getString(R.string.smartspace_calendar_permission_title),
            activity.getString(R.string.smartspace_flights_permission_message),
            activity.getString(R.string.title_change_settings),
        )
    }

    companion object {
        private const val TAG = "FlightProvider"
        private const val MINUTE = 60_000L
    }
}
