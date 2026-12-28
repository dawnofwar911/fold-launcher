package app.lawnchair.smartspace.provider

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.content.getSystemService
import app.lawnchair.BlankActivity
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.smartspace.glance.GlanceBackoff
import app.lawnchair.smartspace.glance.GlanceNet
import app.lawnchair.smartspace.glance.GlanceWarnings
import app.lawnchair.smartspace.glance.PermissionRequestActivity
import app.lawnchair.smartspace.model.SmartspaceAction
import app.lawnchair.smartspace.model.SmartspaceTarget
import com.android.launcher3.R
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow

/**
 * Fold Launcher: Met Office severe weather warnings for your region on At a Glance
 * (see [GlanceWarnings]). The region comes from the phone's last known coarse location, or is
 * picked in At a Glance settings. Feed checked every 15 min. Tap opens the Met Office warnings page.
 */
class WeatherWarningProvider(context: Context) :
    SmartspaceDataSource(
        context,
        R.string.smartspace_weather_warnings,
        { smartspaceWeatherWarnings },
    ) {

    private val icon = Icon.createWithResource(context, R.drawable.ic_smartspace_weather_warning)
    private val regionPref = PreferenceManager2.getInstance(context).smartspaceWeatherWarningRegion
    private val store = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)

    @OptIn(ExperimentalCoroutinesApi::class)
    override val internalTargets: Flow<List<SmartspaceTarget>> = regionPref.get()
        .distinctUntilChanged()
        .flatMapLatest { setting -> track(setting) }
        .distinctUntilChanged()

    private fun track(setting: String): Flow<List<SmartspaceTarget>> = flow {
        val backoff = GlanceBackoff()
        var warnings = emptyList<GlanceWarnings.Warning>()
        var region: GlanceWarnings.Region? = null
        var fetchedAt = 0L
        var retryAt = 0L
        while (true) {
            val now = System.currentTimeMillis()
            if (now - fetchedAt > GlanceWarnings.REFRESH_MS && now >= retryAt) {
                region = regionFor(setting)
                val r = region
                if (r == null) {
                    warnings = emptyList()
                    fetchedAt = now
                } else {
                    try {
                        warnings = GlanceWarnings.parse(GlanceNet.get(context, r.feedUrl, GlanceWarnings.REFRESH_MS), now)
                        fetchedAt = now
                        backoff.success()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.d(TAG, "Warnings feed unavailable: ${e.javaClass.simpleName}")
                        retryAt = now + backoff.failure()
                    }
                }
            }
            val live = GlanceWarnings.relevant(warnings, now)
            emit(listOfNotNull(live.firstOrNull()?.let { toTarget(it, live.size - 1, region, now) }))
            val nextEnd = live.mapNotNull { it.until }.filter { it > now }.minOrNull() ?: Long.MAX_VALUE
            val nextStart = live.mapNotNull { it.from }.filter { it > now }.minOrNull() ?: Long.MAX_VALUE
            val next = minOf(fetchedAt + GlanceWarnings.REFRESH_MS, nextEnd, nextStart, retryAt.takeIf { it > now } ?: Long.MAX_VALUE)
            delay((next - System.currentTimeMillis()).coerceIn(1_000L, GlanceWarnings.REFRESH_MS) + 50)
        }
    }

    /** A chosen region, else the one around the last known location, else the last one found. */
    private fun regionFor(setting: String): GlanceWarnings.Region? {
        GlanceWarnings.Region.fromCode(setting)?.let { return it }
        val found = lastLocation()?.let { GlanceWarnings.Region.nearest(it.latitude, it.longitude) }
        if (found != null) {
            store.edit { putString(KEY_LAST_REGION, found.code) }
            return found
        }
        return GlanceWarnings.Region.fromCode(store.getString(KEY_LAST_REGION, null))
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
            Log.d(TAG, "Location not allowed")
            null
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    private fun toTarget(w: GlanceWarnings.Warning, more: Int, region: GlanceWarnings.Region?, now: Long): SmartspaceTarget {
        val level = context.getString(
            when (w.level) {
                GlanceWarnings.Level.YELLOW -> R.string.smartspace_warning_yellow
                GlanceWarnings.Level.AMBER -> R.string.smartspace_warning_amber
                GlanceWarnings.Level.RED -> R.string.smartspace_warning_red
            },
        )
        val title = when {
            w.from != null && w.from > now -> context.getString(R.string.smartspace_warning_from, level, w.type, dayTime(w.from))
            w.until != null -> context.getString(R.string.smartspace_warning_until, level, w.type, dayTime(w.until))
            else -> context.getString(R.string.smartspace_warning, level, w.type)
        }
        val subtitle = listOfNotNull(
            region?.let { context.getString(regionName(it)) },
            if (more > 0) context.resources.getQuantityString(R.plurals.smartspace_warning_more, more, more) else null,
        ).joinToString(" · ").ifBlank { null }
        return SmartspaceTarget(
            id = "metoffice-${w.level}-${w.type}-${w.from}",
            headerAction = SmartspaceAction(
                id = "metofficeAction-${w.level}-${w.type}-${w.from}-${w.until}",
                icon = icon,
                title = title,
                subtitle = subtitle,
                intent = Intent(Intent.ACTION_VIEW, Uri.parse(w.link ?: GlanceWarnings.WARNINGS_PAGE)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            ),
            score = w.level.score,
            featureType = SmartspaceTarget.FeatureType.FEATURE_SEVERE_WEATHER_ALERT,
        )
    }

    /** "18:00" today, else "Tue 18:00". */
    private fun dayTime(t: Long): String {
        val time = DateFormat.getTimeFormat(context).format(Date(t))
        return if (DateUtils.isToday(t)) time else "${DateFormat.format("EEE", t)} $time"
    }

    override fun sample(now: Long): List<SmartspaceTarget> {
        val until = now + 5 * 60 * 60_000L
        val warning = GlanceWarnings.Warning(
            GlanceWarnings.Level.YELLOW,
            context.getString(R.string.smartspace_sample_warning_type),
            now - 60 * 60_000L,
            until,
            null,
        )
        return listOf(toTarget(warning, 0, GlanceWarnings.Region.LONDON_SOUTH_EAST, now))
    }

    private fun hasLocation() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    // Only "Automatic" needs location; a chosen region needs nothing.
    override suspend fun requiresSetup(): Boolean =
        regionPref.get().first() == GlanceWarnings.REGION_AUTO && !hasLocation()

    override suspend fun startSetup(activity: Activity) {
        BlankActivity.startBlankActivityForResult(
            activity,
            PermissionRequestActivity.intent(activity, Manifest.permission.ACCESS_COARSE_LOCATION),
        )
    }

    companion object {
        private const val TAG = "WeatherWarnings"
        private const val STORE = "fold_glance_weather_warnings"
        private const val KEY_LAST_REGION = "last_region"

        fun regionName(region: GlanceWarnings.Region): Int = when (region) {
            GlanceWarnings.Region.ORKNEY_SHETLAND -> R.string.metoffice_region_os
            GlanceWarnings.Region.HIGHLANDS_EILEAN_SIAR -> R.string.metoffice_region_he
            GlanceWarnings.Region.GRAMPIAN -> R.string.metoffice_region_gr
            GlanceWarnings.Region.STRATHCLYDE -> R.string.metoffice_region_st
            GlanceWarnings.Region.CENTRAL_TAYSIDE_FIFE -> R.string.metoffice_region_ta
            GlanceWarnings.Region.DUMFRIES_LOTHIAN_BORDERS -> R.string.metoffice_region_dg
            GlanceWarnings.Region.NORTHERN_IRELAND -> R.string.metoffice_region_ni
            GlanceWarnings.Region.WALES -> R.string.metoffice_region_wl
            GlanceWarnings.Region.NORTH_WEST_ENGLAND -> R.string.metoffice_region_nw
            GlanceWarnings.Region.NORTH_EAST_ENGLAND -> R.string.metoffice_region_ne
            GlanceWarnings.Region.YORKSHIRE_HUMBER -> R.string.metoffice_region_yh
            GlanceWarnings.Region.WEST_MIDLANDS -> R.string.metoffice_region_wm
            GlanceWarnings.Region.EAST_MIDLANDS -> R.string.metoffice_region_em
            GlanceWarnings.Region.EAST_OF_ENGLAND -> R.string.metoffice_region_ee
            GlanceWarnings.Region.SOUTH_WEST_ENGLAND -> R.string.metoffice_region_sw
            GlanceWarnings.Region.LONDON_SOUTH_EAST -> R.string.metoffice_region_se
        }
    }
}
