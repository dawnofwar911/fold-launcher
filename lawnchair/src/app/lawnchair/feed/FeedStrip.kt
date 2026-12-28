package app.lawnchair.feed

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.util.Log
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.smartspace.glance.GlanceF1
import app.lawnchair.smartspace.glance.GlanceFootball
import app.lawnchair.smartspace.glance.GlanceFootballTeams
import app.lawnchair.smartspace.glance.GlanceNet
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import org.json.JSONObject

/**
 * Fold Launcher: the compact cards at the top of the feed. Reuses the Glance data code:
 * football from ESPN for the teams picked in At a Glance settings (Tottenham by default), F1 from
 * Jolpica, weather from Open-Meteo at the phone's last known coarse location (no new permission
 * asked; without it there is no weather card). Every source fails on its own without breaking
 * the others.
 */
object FeedStrip {
    private const val TAG = "FeedStrip"
    private const val MINUTE = 60_000L
    private const val HOUR = 60 * MINUTE
    private const val DAY = 24 * HOUR
    private const val MAX_TEAMS = 4

    suspend fun load(context: Context, settings: FeedStore.StripSettings, now: Long = System.currentTimeMillis()): List<StripItem> =
        coroutineScope {
            val football = async { if (settings.football) safe { football(context, now) } ?: emptyList() else emptyList() }
            val f1 = async { if (settings.f1) safe { listOfNotNull(f1(context, now)) } ?: emptyList() else emptyList() }
            val weather = async { if (settings.weather) safe { listOfNotNull(weather(context)) } ?: emptyList() else emptyList() }
            val sport = (football.await() + f1.await())
            // Live first, then whatever starts soonest.
            val ordered = sport.sortedWith(
                compareByDescending<StripItem> { (it as? StripItem.Football)?.live == true || (it as? StripItem.F1)?.live == true }
                    .thenBy { sortTime(it, now) },
            )
            ordered + weather.await()
        }

    private fun sortTime(item: StripItem, now: Long): Long = when (item) {
        is StripItem.Football -> kotlin.math.abs(item.kickOff - now)
        is StripItem.F1 -> item.startsAt?.let { kotlin.math.abs(it - now) } ?: (30 * DAY)
        is StripItem.Weather -> Long.MAX_VALUE
    }

    private suspend fun <T> safe(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.d(TAG, "strip source failed: ${e.javaClass.simpleName} ${e.message}")
        null
    }

    // ---- Football ----

    private suspend fun football(context: Context, now: Long): List<StripItem> = coroutineScope {
        val prefs = PreferenceManager2.getInstance(context)
        val teams = GlanceFootballTeams.decode(
            prefs.smartspaceFootballTeams.get().first(),
            prefs.smartspaceFootballTeamId.get().first(),
            prefs.smartspaceFootballLeague.get().first(),
        ).take(MAX_TEAMS)
        teams.map { team ->
            async {
                safe {
                    val url = GlanceFootball.teamUrl(team.espnId, team.league)
                    // Short cache: the team page carries the live score.
                    val json = GlanceNet.get(context, url, maxAgeMs = 2 * MINUTE)
                    val match = GlanceFootball.parseTeam(json) ?: return@safe null
                    // Show from a week before kick-off until 6 h after.
                    if (match.kickOff - now > 7 * DAY || now - match.kickOff > 6 * HOUR) return@safe null
                    val logos = logos(json)
                    val live = match.state == GlanceFootball.State.LIVE
                    val status = when (match.state) {
                        GlanceFootball.State.LIVE -> match.clock?.let { if (it == "HT") "HT" else "Live $it" } ?: "Live"
                        GlanceFootball.State.POST -> "FT"
                        GlanceFootball.State.PRE -> null
                    }
                    StripItem.Football(
                        key = "football:${match.id}",
                        competition = match.competition,
                        homeName = label(match.home, team),
                        awayName = label(match.away, team),
                        homeLogo = logos[match.home.teamId],
                        awayLogo = logos[match.away.teamId],
                        homeScore = match.home.score.takeIf { match.state != GlanceFootball.State.PRE },
                        awayScore = match.away.score.takeIf { match.state != GlanceFootball.State.PRE },
                        kickOff = match.kickOff,
                        status = status,
                        live = live,
                        url = "https://www.espn.co.uk/football/match/_/gameId/${match.id}",
                    )
                }
            }
        }.awaitAll().filterNotNull().distinctBy { it.key }
    }

    private fun label(side: GlanceFootball.Side, team: GlanceFootballTeams.Team): String =
        if (side.teamId == team.espnId) team.label else side.name

    /** Crest URLs by team id from the team page's nextEvent. */
    private fun logos(json: String): Map<String, String> = runCatching {
        val competitors = JSONObject(json).optJSONObject("team")
            ?.optJSONArray("nextEvent")?.optJSONObject(0)
            ?.optJSONArray("competitions")?.optJSONObject(0)
            ?.optJSONArray("competitors") ?: return emptyMap()
        (0 until competitors.length()).mapNotNull { i ->
            val team = competitors.optJSONObject(i)?.optJSONObject("team") ?: return@mapNotNull null
            val logo = team.optJSONArray("logos")?.optJSONObject(0)?.optString("href")?.takeIf { it.isNotBlank() }
                ?: team.optString("logo").takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            team.optString("id") to logo
        }.toMap()
    }.getOrDefault(emptyMap())

    // ---- F1 ----

    private suspend fun f1(context: Context, now: Long): StripItem.F1? {
        val weekend = GlanceF1.parse(GlanceNet.get(context, GlanceF1.SCHEDULE_URL, maxAgeMs = 3 * HOUR))
        val session = weekend?.sessions?.firstOrNull { it.end > now }
        if (weekend != null && session != null) {
            val live = now >= session.start
            return StripItem.F1(
                key = "f1:${weekend.season}:${weekend.round}:${session.kind}",
                headline = weekend.shortName,
                detail = sessionName(session.kind),
                startsAt = session.start,
                live = live,
                url = "https://www.formula1.com/en/racing/${weekend.season}",
            )
        }
        // Between seasons: the last result.
        val year = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).year
        for (season in listOf(year, year - 1)) {
            val json = GlanceNet.get(context, "https://api.jolpi.ca/ergast/f1/$season/last/results.json?limit=3", maxAgeMs = 12 * HOUR)
            val race = JSONObject(json).optJSONObject("MRData")?.optJSONObject("RaceTable")
                ?.optJSONArray("Races")?.optJSONObject(0) ?: continue
            val results = race.optJSONArray("Results") ?: continue
            val podium = (0 until minOf(3, results.length())).mapNotNull { i ->
                results.optJSONObject(i)?.optJSONObject("Driver")?.let { d ->
                    d.optString("code").ifBlank { d.optString("familyName") }
                }
            }
            return StripItem.F1(
                key = "f1:result:$season:${race.optString("round")}",
                headline = race.optString("raceName").replace("Grand Prix", "GP"),
                detail = "Result · " + podium.joinToString(" · "),
                startsAt = null,
                live = false,
                url = "https://www.formula1.com/en/results/$season/races",
            )
        }
        return null
    }

    fun sessionName(kind: GlanceF1.Kind): String = when (kind) {
        GlanceF1.Kind.PRACTICE_1 -> "Practice 1"
        GlanceF1.Kind.PRACTICE_2 -> "Practice 2"
        GlanceF1.Kind.PRACTICE_3 -> "Practice 3"
        GlanceF1.Kind.SPRINT_QUALIFYING -> "Sprint qualifying"
        GlanceF1.Kind.SPRINT -> "Sprint"
        GlanceF1.Kind.QUALIFYING -> "Qualifying"
        GlanceF1.Kind.RACE -> "Race"
    }

    // ---- Weather ----

    private suspend fun weather(context: Context): StripItem.Weather? {
        val location = lastLocation(context) ?: return null
        val lat = String.format(Locale.US, "%.2f", location.latitude)
        val lon = String.format(Locale.US, "%.2f", location.longitude)
        val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,weather_code,is_day&hourly=precipitation_probability" +
            "&daily=temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=2"
        val o = JSONObject(GlanceNet.get(context, url, maxAgeMs = 20 * MINUTE))
        val current = o.optJSONObject("current") ?: return null
        val daily = o.optJSONObject("daily")
        return StripItem.Weather(
            key = "weather",
            temperatureC = current.optDouble("temperature_2m").roundToInt(),
            highC = daily?.optJSONArray("temperature_2m_max")?.optDouble(0)?.takeIf { !it.isNaN() }?.roundToInt(),
            lowC = daily?.optJSONArray("temperature_2m_min")?.optDouble(0)?.takeIf { !it.isNaN() }?.roundToInt(),
            code = current.optInt("weather_code"),
            isDay = current.optInt("is_day", 1) == 1,
            place = null,
            rainAt = rainAt(o),
            url = "https://www.google.com/search?q=weather",
        )
    }

    /** Open-Meteo hourly times are local without an offset; utc_offset_seconds says which. */
    private fun rainAt(o: JSONObject): Long? {
        val hourly = o.optJSONObject("hourly") ?: return null
        val times = hourly.optJSONArray("time") ?: return null
        val chances = hourly.optJSONArray("precipitation_probability") ?: return null
        val offset = java.time.ZoneOffset.ofTotalSeconds(o.optInt("utc_offset_seconds"))
        val now = System.currentTimeMillis()
        for (i in 0 until minOf(times.length(), chances.length())) {
            val at = GlanceNet.parseInstant(times.optString(i), offset) ?: continue
            if (at + HOUR <= now) continue
            if (at - now > 12 * HOUR) break
            if (chances.optInt(i, 0) >= 50) return maxOf(at, now)
        }
        return null
    }

    private fun lastLocation(context: Context): Location? {
        val coarse = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val fine = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!coarse && !fine) return null
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        return try {
            listOf(LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER, LocationManager.GPS_PROVIDER)
                .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
                .maxByOrNull { it.time }
        } catch (e: SecurityException) {
            null
        }
    }

    /** WMO weather code to a short English description. */
    fun describe(code: Int): String = when (code) {
        0 -> "Clear"
        1 -> "Mainly clear"
        2 -> "Partly cloudy"
        3 -> "Cloudy"
        45, 48 -> "Fog"
        51, 53, 55, 56, 57 -> "Drizzle"
        61, 63, 66 -> "Rain"
        65, 67 -> "Heavy rain"
        71, 73, 75, 77 -> "Snow"
        80, 81 -> "Showers"
        82 -> "Heavy showers"
        85, 86 -> "Snow showers"
        95, 96, 99 -> "Thunderstorms"
        else -> "Weather"
    }
}
