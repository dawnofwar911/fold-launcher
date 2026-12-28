package app.lawnchair.smartspace.provider

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import app.lawnchair.BlankActivity
import app.lawnchair.smartspace.glance.GlanceBold
import app.lawnchair.smartspace.glance.GlanceTimers
import app.lawnchair.smartspace.glance.LauncherVisibility
import app.lawnchair.smartspace.glance.googlehome.GoogleHomeCredentials
import app.lawnchair.smartspace.glance.googlehome.GoogleHomeSignInActivity
import app.lawnchair.smartspace.glance.googlehome.GoogleHomeTimers
import app.lawnchair.smartspace.model.SmartspaceAction
import app.lawnchair.smartspace.model.SmartspaceTarget
import com.android.launcher3.R
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

/**
 * Fold Launcher: Google Home / Nest speaker timers on At a Glance, read straight from the
 * speakers on the home Wi-Fi (no Home Assistant). "Kitchen timer · 4:32", ticking every second.
 *
 * Polls every 60 s while the home screen is in front, every 5 s once a timer is under 2 minutes,
 * and not at all off Wi-Fi, signed out, or while another app is open.
 */
class GoogleHomeTimerProvider(context: Context) :
    SmartspaceDataSource(
        context,
        R.string.smartspace_google_home_timers,
        { smartspaceGoogleHomeTimers },
    ) {

    private val icon = Icon.createWithResource(context, R.drawable.ic_smartspace_timer)
    private val credentials = GoogleHomeCredentials.get(context)
    private val repository = GoogleHomeTimers.get(context)

    private val onWifi: Flow<Boolean> = callbackFlow {
        val cm = context.getSystemService<ConnectivityManager>()
        if (cm == null) {
            trySend(false)
            awaitClose {}
            return@callbackFlow
        }
        fun isLan(caps: NetworkCapabilities?) = caps != null &&
            (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                trySend(isLan(networkCapabilities))
            }

            override fun onLost(network: Network) {
                trySend(false)
            }
        }
        trySend(runCatching { isLan(cm.getNetworkCapabilities(cm.activeNetwork)) }.getOrDefault(false))
        runCatching { cm.registerDefaultNetworkCallback(callback) }
        awaitClose { runCatching { cm.unregisterNetworkCallback(callback) } }
    }.distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    override val internalTargets: Flow<List<SmartspaceTarget>> =
        combine(credentials.signedIn, LauncherVisibility.visible, onWifi) { signedIn, visible, wifi ->
            signedIn && visible && wifi
        }
            .distinctUntilChanged()
            .flatMapLatest { active -> if (active) polling() else flowOf(emptyList()) }

    private fun polling(): Flow<List<SmartspaceTarget>> = flow {
        while (true) {
            val speakerTimers = repository.poll()
            val polledAt = System.currentTimeMillis()
            val timers = speakerTimers.mapNotNull { toGlance(it, polledAt) }
            val interval = pollInterval(timers, polledAt)
            val nextPoll = polledAt + interval
            while (true) {
                val now = System.currentTimeMillis()
                val urgent = GlanceTimers.mostUrgent(timers.map { it.second }, now)
                val entry = timers.firstOrNull { it.second == urgent }
                emit(listOfNotNull(entry?.let { buildTarget(it.first, it.second, now) }))
                val untilPoll = nextPoll - now
                if (untilPoll <= 0) break
                val wait = if (urgent != null && !urgent.isPaused) {
                    minOf(GlanceTimers.delayToNextSecond(urgent, now), untilPoll)
                } else {
                    untilPoll
                }
                delay(wait)
            }
        }
    }

    private fun pollInterval(timers: List<Pair<GoogleHomeTimers.Timer, GlanceTimers.Timer>>, now: Long): Long {
        val soon = timers.any { (_, t) ->
            when (val state = GlanceTimers.stateOf(t, now)) {
                is GlanceTimers.State.Running -> state.remainingMs < GlanceTimers.FAST_POLL_BELOW_MS
                GlanceTimers.State.Ringing -> true
                else -> false
            }
        }
        return if (soon) FAST_POLL_MS else SLOW_POLL_MS
    }

    private fun toGlance(t: GoogleHomeTimers.Timer, now: Long): Pair<GoogleHomeTimers.Timer, GlanceTimers.Timer>? {
        val key = "${t.speakerId}:${t.timer.id}"
        val timer = when {
            t.timer.isRunning -> GlanceTimers.Timer(key, t.timer.label, endsAt = t.timer.fireTime ?: return null)
            t.timer.isPaused -> GlanceTimers.Timer(key, t.timer.label, endsAt = null, pausedRemaining = t.timer.remainingMs)
            t.timer.isRinging -> GlanceTimers.Timer(key, t.timer.label, endsAt = t.timer.fireTime ?: (now - 1))
            else -> return null
        }
        return t to timer
    }

    private fun buildTarget(speaker: GoogleHomeTimers.Timer, timer: GlanceTimers.Timer, now: Long): SmartspaceTarget? {
        val state = GlanceTimers.stateOf(timer, now) ?: return null
        val name = timer.label?.let {
            context.getString(R.string.smartspace_speaker_timer_labelled, speaker.speakerName, it)
        } ?: context.getString(R.string.smartspace_speaker_timer, speaker.speakerName)
        val title = when (state) {
            is GlanceTimers.State.Running -> context.getString(
                R.string.smartspace_speaker_timer_running,
                name,
                GlanceTimers.formatRemaining(state.remainingMs),
            )
            is GlanceTimers.State.Paused -> context.getString(
                R.string.smartspace_timer_paused,
                name,
                GlanceTimers.formatRemaining(state.remainingMs),
            )
            GlanceTimers.State.Ringing -> context.getString(R.string.smartspace_timer_done, name)
        }
        return SmartspaceTarget(
            id = "speakerTimer-${timer.key}",
            headerAction = SmartspaceAction(
                id = "speakerTimerAction-${timer.key}",
                icon = icon,
                title = title,
                intent = homeAppIntent(),
                extras = Bundle().apply {
                    putLong(GlanceTimers.EXTRA_ENDS_AT, timer.endsAt ?: -1L)
                    putBoolean(GlanceTimers.EXTRA_FROM_SPEAKER, true)
                },
            ),
            score = GlanceTimers.SCORE,
            featureType = SmartspaceTarget.FeatureType.FEATURE_TIMER,
            bold = GlanceBold.timerInfo(context, timer, state, speaker.speakerName, now), // Fold
        )
    }

    private fun homeAppIntent(): Intent? = context.packageManager
        .getLaunchIntentForPackage(GOOGLE_HOME_PACKAGE)
        ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    override suspend fun requiresSetup(): Boolean =
        !credentials.signedIn.value || !hasLocalNetworkPermission(context)

    override suspend fun startSetup(activity: Activity) {
        BlankActivity.startBlankActivityForResult(
            activity,
            Intent(activity, GoogleHomeSignInActivity::class.java),
        )
    }

    companion object {
        private const val FAST_POLL_MS = 5_000L
        private const val SLOW_POLL_MS = 60_000L
        private const val GOOGLE_HOME_PACKAGE = "com.google.android.apps.chromecast.app"
        const val PERMISSION_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

        /** Android 17 asks apps targeting it for "Nearby devices" before they can reach the LAN. */
        fun needsLocalNetworkPermission() = Build.VERSION.SDK_INT >= 37

        fun hasLocalNetworkPermission(context: Context) = !needsLocalNetworkPermission() ||
            ContextCompat.checkSelfPermission(context, PERMISSION_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED
    }
}
