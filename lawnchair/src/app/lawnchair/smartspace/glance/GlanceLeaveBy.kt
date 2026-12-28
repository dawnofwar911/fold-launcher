package app.lawnchair.smartspace.glance

import java.util.Locale
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Fold Launcher: "Leave by 08:20 for Dentist". When to set off for the next calendar event that
 * has a place, from a driving time (OSRM, no traffic) plus 15% and the user's buffer.
 *
 * The timing part is pure Kotlin so it can be unit tested; the JSON helpers read OSRM and
 * Nominatim responses.
 */
object GlanceLeaveBy {
    /** Events starting within this window are considered. */
    const val LOOKAHEAD_MS = 3 * 60 * 60_000L
    /** The card appears this long before the leave time. */
    const val SHOW_BEFORE_MS = 90 * 60_000L
    /** ...and climbs to [MAX_SCORE] over the last this-long before it. */
    const val RAMP_MS = 10 * 60_000L
    const val MIN_SCORE = 4f
    const val MAX_SCORE = 9.6f
    /** OSRM has no traffic, so pad its time by this much. */
    const val TRAFFIC_FACTOR = 1.15
    /** Places closer than this are walking distance (or where you already are). */
    const val NEAR_METRES = 1_000.0
    const val ROUTE_REFRESH_MS = 10 * 60_000L

    private const val MINUTE = 60_000L

    private val ONLINE = Regex(
        """(https?://|www\.|\bteams\b|\bzoom\b|google meet|meet\.google|\bwebex\b|\bskype\b|\bonline\b|\bvirtual\b)""",
        RegexOption.IGNORE_CASE,
    )

    /** Online meetings, links and dial-ins aren't somewhere to drive to. */
    fun isOnline(location: String): Boolean = ONLINE.containsMatchIn(location)

    data class Plan(
        val eventId: Long,
        val begin: Long,
        val title: String,
        val place: String,
        val lat: Double,
        val lon: Double,
        val driveMinutes: Long,
        val leaveAt: Long,
    ) {
        val key get() = key(eventId, begin)
    }

    fun key(eventId: Long, begin: Long) = "$eventId-$begin"

    /** Drive time in whole minutes: OSRM seconds plus [TRAFFIC_FACTOR]. */
    fun driveMinutes(osrmSeconds: Double): Long = ceil(osrmSeconds * TRAFFIC_FACTOR / 60.0).toLong().coerceAtLeast(1)

    fun leaveAt(begin: Long, driveMinutes: Long, bufferMinutes: Int): Long =
        begin - (driveMinutes + bufferMinutes.coerceAtLeast(0)) * MINUTE

    /** Whether the card is due: from [SHOW_BEFORE_MS] before the leave time until the event starts. */
    fun showing(plan: Plan, now: Long): Boolean = now >= plan.leaveAt - SHOW_BEFORE_MS && now < plan.begin

    fun leaveNow(plan: Plan, now: Long): Boolean = now >= plan.leaveAt

    fun score(plan: Plan, now: Long): Float {
        val untilLeave = plan.leaveAt - now
        return when {
            untilLeave <= 0 -> MAX_SCORE
            untilLeave >= RAMP_MS -> MIN_SCORE
            else -> MIN_SCORE + (MAX_SCORE - MIN_SCORE) * (1f - untilLeave.toFloat() / RAMP_MS)
        }
    }

    /** Great-circle distance in metres. */
    fun distanceMetres(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * r * asin(sqrt(a))
    }

    /** "Dentist, 12 High St, Aylesbury HP20 1AB" -> a short place name for the subtitle. */
    fun shortPlace(location: String, locality: String?): String =
        locality?.takeIf { it.isNotBlank() } ?: location.split(',').map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: location

    private fun fmt(v: Double) = "%.5f".format(Locale.ROOT, v)

    /** Public OSRM demo server, driving profile. Origin rounded to ~100 m so a still phone reuses the cache. */
    fun routeUrl(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): String =
        "https://router.project-osrm.org/route/v1/driving/" +
            "${"%.3f".format(Locale.ROOT, fromLon)},${"%.3f".format(Locale.ROOT, fromLat)};${fmt(toLon)},${fmt(toLat)}" +
            "?overview=false&alternatives=false&steps=false"

    /** Seconds of driving from an OSRM route response, or null when there is no route. */
    fun parseRouteSeconds(json: String): Double? {
        val root = JSONObject(json)
        if (root.optString("code") != "Ok") return null
        val route = root.optJSONArray("routes")?.optJSONObject(0) ?: return null
        return route.optDouble("duration").takeIf { !it.isNaN() && it > 0 }
    }

    fun geocodeUrl(query: String): String =
        "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=1&addressdetails=1&q=" +
            java.net.URLEncoder.encode(query, "UTF-8")

    data class Place(val lat: Double, val lon: Double, val locality: String?)

    /** First hit of a Nominatim search response. */
    fun parseNominatim(json: String): Place? {
        val hit = JSONArray(json).optJSONObject(0) ?: return null
        val lat = hit.optString("lat").toDoubleOrNull() ?: return null
        val lon = hit.optString("lon").toDoubleOrNull() ?: return null
        val address = hit.optJSONObject("address")
        val locality = address?.let { a ->
            listOf("town", "city", "village", "suburb", "hamlet").firstNotNullOfOrNull { k -> a.optString(k).takeIf { it.isNotBlank() } }
        }
        return Place(lat, lon, locality)
    }

    private val _shown = MutableStateFlow<Set<String>>(emptySet())

    /** Events the leave-by card is covering, by [key], so the plain calendar card stays out of the way. */
    val shown: StateFlow<Set<String>> = _shown.asStateFlow()

    fun setShown(keys: Set<String>) {
        _shown.value = keys
    }
}
