package app.lawnchair.smartspace.provider

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.drawable.Icon
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.text.format.DateFormat
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.content.getSystemService
import app.lawnchair.BlankActivity
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.smartspace.glance.GlanceLeaveBy
import app.lawnchair.smartspace.glance.GlanceNet
import app.lawnchair.smartspace.glance.LauncherVisibility
import app.lawnchair.smartspace.glance.PermissionRequestActivity
import app.lawnchair.smartspace.model.SmartspaceAction
import app.lawnchair.smartspace.model.SmartspaceTarget
import com.android.launcher3.R
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onCompletion

/**
 * Fold Launcher: "Leave by 08:20 for Dentist · 25 min drive to Aylesbury" for the next calendar
 * event in the next 3 hours that has a place to drive to. The place is geocoded once (the phone's
 * Geocoder, else OpenStreetMap Nominatim) and the drive timed by the public OSRM server from the
 * last known location, plus 15% for traffic and the buffer from settings. Shown from 90 min
 * before the leave time; "Leave now" once it has passed, until the event starts. While it shows,
 * the plain calendar card for the same event steps aside.
 */
class LeaveByProvider(context: Context) :
    SmartspaceDataSource(
        context,
        R.string.smartspace_leave_by,
        { smartspaceLeaveBy },
    ) {

    private val icon = Icon.createWithResource(context, R.drawable.ic_smartspace_car)
    private val bufferPref = PreferenceManager2.getInstance(context).smartspaceLeaveByBufferMinutes
    private val geocodeStore = context.getSharedPreferences(GEOCODE_STORE, Context.MODE_PRIVATE)

    private data class Route(val fromLat: Double, val fromLon: Double, val fetchedAt: Long, val seconds: Double)

    private val routes = ConcurrentHashMap<String, Route>()

    private data class Candidate(val id: Long, val title: String, val begin: Long, val location: String)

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

    @OptIn(ExperimentalCoroutinesApi::class)
    override val internalTargets: Flow<List<SmartspaceTarget>> =
        combine(calendarChanges, minuteTicks, LauncherVisibility.visible, bufferPref.get()) { _, _, visible, buffer ->
            visible to buffer
        }
            .mapLatest { (visible, buffer) ->
                val now = System.currentTimeMillis()
                val plan = try {
                    planFor(now, online = visible, bufferMinutes = buffer)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.d(TAG, "Leave-by unavailable: ${e.javaClass.simpleName}")
                    null
                }
                GlanceLeaveBy.setShown(setOfNotNull(plan?.key))
                listOfNotNull(plan?.let { toTarget(it, now) })
            }
            .onCompletion { GlanceLeaveBy.setShown(emptySet()) }
            .distinctUntilChanged()
            .flowOn(Dispatchers.IO)

    /** The event to leave for now, if any. Network only when [online] (home screen showing). */
    private suspend fun planFor(now: Long, online: Boolean, bufferMinutes: Int): GlanceLeaveBy.Plan? {
        val candidates = queryEvents(now)
        if (candidates.isEmpty()) return null
        val here = lastLocation() ?: return null
        return candidates.take(MAX_CANDIDATES).mapNotNull { event ->
            val place = geocode(event.location, online) ?: return@mapNotNull null
            val away = GlanceLeaveBy.distanceMetres(here.latitude, here.longitude, place.lat, place.lon)
            if (away < GlanceLeaveBy.NEAR_METRES) return@mapNotNull null
            val seconds = routeSeconds(here, place, online, now) ?: return@mapNotNull null
            val drive = GlanceLeaveBy.driveMinutes(seconds)
            GlanceLeaveBy.Plan(
                eventId = event.id,
                begin = event.begin,
                title = event.title,
                place = GlanceLeaveBy.shortPlace(event.location, place.locality),
                lat = place.lat,
                lon = place.lon,
                driveMinutes = drive,
                leaveAt = GlanceLeaveBy.leaveAt(event.begin, drive, bufferMinutes),
            )
        }
            .filter { GlanceLeaveBy.showing(it, now) }
            .minByOrNull { it.leaveAt }
    }

    private fun queryEvents(now: Long): List<Candidate> {
        if (!hasCalendar()) return emptyList()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            android.content.ContentUris.appendId(it, now)
            android.content.ContentUris.appendId(it, now + GlanceLeaveBy.LOOKAHEAD_MS)
        }.build()
        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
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
                            val begin = c.getLong(2)
                            val location = c.getString(3)?.trim().orEmpty()
                            if (begin <= now || location.isEmpty() || GlanceLeaveBy.isOnline(location)) continue
                            val title = c.getString(1)?.takeIf { it.isNotBlank() }
                                ?: context.getString(R.string.smartspace_calendar_untitled)
                            add(Candidate(c.getLong(0), title, begin, location))
                        }
                    }
                } ?: emptyList()
        } catch (e: SecurityException) {
            emptyList()
        }
    }

    /** Cached per location text; misses are retried after a day. */
    private suspend fun geocode(location: String, online: Boolean): GlanceLeaveBy.Place? {
        val key = location.lowercase(Locale.ROOT)
        geocodeStore.getString(key, null)?.let { saved ->
            val parts = saved.split('|')
            val at = parts.getOrNull(0)?.toLongOrNull() ?: 0L
            if (parts.getOrNull(1) == MISS) {
                if (System.currentTimeMillis() - at < MISS_RETRY_MS) return null
            } else {
                val lat = parts.getOrNull(1)?.toDoubleOrNull()
                val lon = parts.getOrNull(2)?.toDoubleOrNull()
                if (lat != null && lon != null) return GlanceLeaveBy.Place(lat, lon, parts.getOrNull(3)?.ifBlank { null })
            }
        }
        if (!online) return null
        val found = geocodeWithAndroid(location) ?: geocodeWithNominatim(location)
        val now = System.currentTimeMillis()
        geocodeStore.edit {
            putString(
                key,
                if (found == null) {
                    "$now|$MISS"
                } else {
                    "$now|${found.lat}|${found.lon}|${found.locality.orEmpty().replace("|", " ")}"
                },
            )
        }
        return found
    }

    @Suppress("DEPRECATION") // the listener form is API 33+; this runs on Dispatchers.IO
    private fun geocodeWithAndroid(location: String): GlanceLeaveBy.Place? {
        if (!Geocoder.isPresent()) return null
        return try {
            Geocoder(context).getFromLocationName(location, 1)?.firstOrNull()?.let { a ->
                GlanceLeaveBy.Place(a.latitude, a.longitude, a.locality ?: a.subLocality ?: a.subAdminArea)
            }
        } catch (e: Exception) {
            Log.d(TAG, "Geocoder failed: ${e.javaClass.simpleName}")
            null
        }
    }

    private suspend fun geocodeWithNominatim(location: String): GlanceLeaveBy.Place? = try {
        GlanceLeaveBy.parseNominatim(
            GlanceNet.get(context, GlanceLeaveBy.geocodeUrl(location), MISS_RETRY_MS, diskCache = false, staleOk = false),
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.d(TAG, "Nominatim failed: ${e.javaClass.simpleName}")
        null
    }

    private suspend fun routeSeconds(here: Location, place: GlanceLeaveBy.Place, online: Boolean, now: Long): Double? {
        val destKey = "${place.lat},${place.lon}"
        val cached = routes[destKey]
        val moved = cached != null &&
            GlanceLeaveBy.distanceMetres(cached.fromLat, cached.fromLon, here.latitude, here.longitude) > MOVED_METRES
        if (cached != null && !moved && now - cached.fetchedAt < GlanceLeaveBy.ROUTE_REFRESH_MS) return cached.seconds
        if (!online) return cached?.takeIf { now - it.fetchedAt < OFFLINE_ROUTE_MS }?.seconds
        return try {
            val url = GlanceLeaveBy.routeUrl(here.latitude, here.longitude, place.lat, place.lon)
            val seconds = GlanceLeaveBy.parseRouteSeconds(
                GlanceNet.get(context, url, GlanceLeaveBy.ROUTE_REFRESH_MS, diskCache = false, staleOk = false),
            )
            if (seconds != null) routes[destKey] = Route(here.latitude, here.longitude, now, seconds)
            seconds ?: cached?.seconds
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "Route unavailable: ${e.javaClass.simpleName}")
            cached?.seconds
        }
    }

    @SuppressLint("MissingPermission") // checked by hasLocation(), and SecurityException is caught
    private fun lastLocation(): Location? {
        if (!hasLocation()) return null
        val manager = context.getSystemService<LocationManager>() ?: return null
        return try {
            manager.getProviders(true)
                .mapNotNull { manager.getLastKnownLocation(it) }
                .maxByOrNull { it.time }
        } catch (e: SecurityException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    private fun toTarget(plan: GlanceLeaveBy.Plan, now: Long): SmartspaceTarget {
        val title = if (GlanceLeaveBy.leaveNow(plan, now)) {
            context.getString(R.string.smartspace_leave_now, plan.title)
        } else {
            context.getString(R.string.smartspace_leave_by_time, DateFormat.getTimeFormat(context).format(Date(plan.leaveAt)), plan.title)
        }
        val h = plan.driveMinutes / 60
        val m = plan.driveMinutes % 60
        val drive = when {
            h == 0L -> context.getString(R.string.smartspace_rain_minutes, m)
            m == 0L -> context.getString(R.string.smartspace_rain_hours, h)
            else -> context.getString(R.string.smartspace_rain_hours_minutes, h, m)
        }
        return SmartspaceTarget(
            id = "leaveBy-${plan.key}",
            headerAction = SmartspaceAction(
                id = "leaveByAction-${plan.key}",
                icon = icon,
                title = title,
                subtitle = context.getString(R.string.smartspace_leave_by_drive, drive, plan.place),
                intent = navigationIntent(plan.lat, plan.lon),
            ),
            score = GlanceLeaveBy.score(plan, now),
            featureType = SmartspaceTarget.FeatureType.FEATURE_TIME_TO_LEAVE,
        )
    }

    /** Google Maps turn-by-turn, else a maps link any browser or maps app can open. */
    private fun navigationIntent(lat: Double, lon: Double): Intent {
        val point = "${"%.6f".format(Locale.ROOT, lat)},${"%.6f".format(Locale.ROOT, lon)}"
        val navigate = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$point&mode=d"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val resolves = runCatching { context.packageManager.resolveActivity(navigate, 0) != null }.getOrDefault(false)
        return if (resolves) {
            navigate
        } else {
            Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/dir/?api=1&destination=$point&travelmode=driving"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    override fun sample(now: Long): List<SmartspaceTarget> {
        val drive = 25L
        val leaveAt = now + 20 * MINUTE
        val plan = GlanceLeaveBy.Plan(
            eventId = -1,
            begin = leaveAt + (drive + 10) * MINUTE,
            title = context.getString(R.string.smartspace_sample_leave_by_event),
            place = context.getString(R.string.smartspace_sample_leave_by_place),
            lat = 51.8156,
            lon = -0.8084,
            driveMinutes = drive,
            leaveAt = leaveAt,
        )
        return listOf(toTarget(plan, now))
    }

    private fun hasCalendar() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    private fun hasLocation() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    override suspend fun requiresSetup(): Boolean = !hasCalendar() || !hasLocation()

    override suspend fun startSetup(activity: Activity) {
        if (!hasCalendar()) {
            BlankActivity.startBlankActivityForResult(
                activity,
                PermissionRequestActivity.intent(activity, Manifest.permission.READ_CALENDAR),
            )
        }
        if (!hasLocation()) {
            BlankActivity.startBlankActivityForResult(
                activity,
                PermissionRequestActivity.intent(activity, Manifest.permission.ACCESS_COARSE_LOCATION),
            )
        }
    }

    companion object {
        private const val TAG = "LeaveByProvider"
        private const val MINUTE = 60_000L
        private const val MAX_CANDIDATES = 3
        private const val GEOCODE_STORE = "fold_glance_leave_by_places"
        private const val MISS = "-"
        private const val MISS_RETRY_MS = 24 * 60 * 60_000L
        /** A route is re-timed when the phone has moved this far since it was fetched. */
        private const val MOVED_METRES = 2_000.0
        /** With the home screen hidden, a route this old is still good enough to keep the card. */
        private const val OFFLINE_ROUTE_MS = 2 * 60 * 60_000L
    }
}
