package app.lawnchair.smartspace.provider

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import app.lawnchair.BlankActivity
import app.lawnchair.smartspace.glance.GlanceBackoff
import app.lawnchair.smartspace.glance.GlanceNet
import app.lawnchair.smartspace.glance.GlanceRain
import app.lawnchair.smartspace.glance.LauncherVisibility
import app.lawnchair.smartspace.glance.PermissionRequestActivity
import app.lawnchair.smartspace.model.SmartspaceAction
import app.lawnchair.smartspace.model.SmartspaceTarget
import com.android.launcher3.R
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow

/**
 * Fold Launcher: "Rain starting in 15 min" / "Light rain for the next 30 min" / "Rain stopping in
 * 20 min" on At a Glance, from Open-Meteo's free 15-minute forecast (Met Office UKV model in the
 * UK) at the phone's last known coarse location. Checked every 10 min, every 5 while rain is
 * close, and only while the home screen is showing. Hidden when it stays dry.
 */
class RainProvider(context: Context) :
    SmartspaceDataSource(
        context,
        R.string.smartspace_rain,
        { smartspaceRain },
    ) {

    private val icon = Icon.createWithResource(context, R.drawable.ic_smartspace_rain)

    // Survives the home screen going to the background, so coming back shows the last forecast at once.
    @Volatile private var slots: List<GlanceRain.Slot> = emptyList()

    @Volatile private var fetchedAt = 0L

    @Volatile private var ukModelFailed = false

    private val backoff = GlanceBackoff()

    @Volatile private var retryAt = 0L

    @OptIn(ExperimentalCoroutinesApi::class)
    override val internalTargets: Flow<List<SmartspaceTarget>> = LauncherVisibility.visible
        .flatMapLatest { visible -> track(fetch = visible) }
        .distinctUntilChanged()

    private fun track(fetch: Boolean): Flow<List<SmartspaceTarget>> = flow {
        while (true) {
            val now = System.currentTimeMillis()
            val due = now - fetchedAt > GlanceRain.refreshFor(GlanceRain.nowcast(slots, now))
            if (fetch && due && now >= retryAt) refresh(now)
            val cast = GlanceRain.nowcast(slots.takeIf { now - fetchedAt < STALE_MS }.orEmpty(), now)
            emit(listOfNotNull(cast?.let { toTarget(it) }))
            // Minute boundaries keep the countdown honest; refreshes ride on them.
            delay(MINUTE - System.currentTimeMillis() % MINUTE + 50)
        }
    }

    private suspend fun refresh(now: Long) {
        val location = lastLocation() ?: return
        val lat = location.latitude
        val lon = location.longitude
        val useUk = GlanceRain.inUk(lat, lon) && !ukModelFailed
        try {
            val body = try {
                GlanceNet.get(context, GlanceRain.url(lat, lon, useUk), GlanceRain.REFRESH_SOON_MS, diskCache = false, staleOk = false)
            } catch (e: GlanceNet.HttpException) {
                // Open-Meteo answers 400 for a model it doesn't offer here; use its default blend instead.
                if (!useUk || e.code != 400) throw e
                ukModelFailed = true
                GlanceNet.get(context, GlanceRain.url(lat, lon, false), GlanceRain.REFRESH_SOON_MS, diskCache = false, staleOk = false)
            }
            slots = GlanceRain.parse(body)
            fetchedAt = now
            backoff.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "Rain forecast unavailable: ${e.javaClass.simpleName}")
            retryAt = now + backoff.failure()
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

    private fun toTarget(cast: GlanceRain.Nowcast): SmartspaceTarget {
        val noun = context.getString(
            when (cast.intensity) {
                GlanceRain.Intensity.LIGHT -> R.string.smartspace_rain_noun_light
                GlanceRain.Intensity.MODERATE -> R.string.smartspace_rain_noun_moderate
                GlanceRain.Intensity.HEAVY -> R.string.smartspace_rain_noun_heavy
            },
        )
        val title = when (cast) {
            is GlanceRain.Nowcast.Starting -> context.getString(R.string.smartspace_rain_starting, duration(cast.minutes))
            is GlanceRain.Nowcast.Stopping -> context.getString(R.string.smartspace_rain_stopping, duration(cast.minutes))
            is GlanceRain.Nowcast.Continuing -> context.getString(R.string.smartspace_rain_for_next, noun, duration(cast.minutes))
        }
        val adjective = context.getString(
            when (cast.intensity) {
                GlanceRain.Intensity.LIGHT -> R.string.smartspace_rain_light
                GlanceRain.Intensity.MODERATE -> R.string.smartspace_rain_moderate
                GlanceRain.Intensity.HEAVY -> R.string.smartspace_rain_heavy
            },
        )
        val subtitle = context.getString(R.string.smartspace_rain_subtitle, adjective, String.format(Locale.getDefault(), "%.1f", cast.mm))
        val phase = cast.javaClass.simpleName
        return SmartspaceTarget(
            id = "rain-$phase",
            headerAction = SmartspaceAction(
                id = "rainAction-$phase",
                icon = icon,
                title = title,
                subtitle = subtitle,
                intent = weatherIntent(),
            ),
            score = GlanceRain.score(cast),
            featureType = SmartspaceTarget.FeatureType.FEATURE_WEATHER_ALERT,
        )
    }

    /** "15 min", "1 h 30 min". */
    private fun duration(minutes: Long): String {
        val h = minutes / 60
        val m = minutes % 60
        return when {
            h == 0L -> context.getString(R.string.smartspace_rain_minutes, m)
            m == 0L -> context.getString(R.string.smartspace_rain_hours, h)
            else -> context.getString(R.string.smartspace_rain_hours_minutes, h, m)
        }
    }

    /** Google's weather screen (what Lawnchair's weather chip opens), else a weather search. */
    private fun weatherIntent(): Intent {
        val google = Intent().setComponent(WEATHER_COMPONENT).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val resolves = runCatching { context.packageManager.resolveActivity(google, 0) != null }.getOrDefault(false)
        return if (resolves) {
            google
        } else {
            Intent(Intent.ACTION_VIEW, Uri.parse(WEATHER_SEARCH)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    override fun sample(now: Long): List<SmartspaceTarget> =
        listOf(toTarget(GlanceRain.Nowcast.Starting(15, GlanceRain.Intensity.LIGHT, 0.6)))

    private fun hasLocation() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    override suspend fun requiresSetup(): Boolean = !hasLocation()

    override suspend fun startSetup(activity: Activity) {
        BlankActivity.startBlankActivityForResult(
            activity,
            PermissionRequestActivity.intent(activity, Manifest.permission.ACCESS_COARSE_LOCATION),
        )
    }

    companion object {
        private const val TAG = "RainProvider"
        private const val MINUTE = 60_000L
        /** A forecast older than this isn't shown (phone was away from home screen, or offline). */
        private const val STALE_MS = 45 * 60_000L
        private const val WEATHER_SEARCH = "https://www.google.com/search?q=weather"
        private val WEATHER_COMPONENT = ComponentName(
            "com.google.android.googlequicksearchbox",
            "com.google.android.apps.search.weather.WeatherExportedActivity",
        )
    }
}
