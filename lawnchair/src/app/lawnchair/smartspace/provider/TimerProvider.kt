package app.lawnchair.smartspace.provider

import android.app.Activity
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.Chronometer
import android.widget.FrameLayout
import app.lawnchair.BlankActivity
import app.lawnchair.NotificationManager
import app.lawnchair.smartspace.glance.GlanceTimers
import app.lawnchair.smartspace.model.SmartspaceAction
import app.lawnchair.smartspace.model.SmartspaceTarget
import app.lawnchair.ui.preferences.PreferenceActivity
import app.lawnchair.ui.preferences.components.isNotificationServiceEnabled
import app.lawnchair.ui.preferences.components.notificationDotsEnabled
import app.lawnchair.ui.preferences.navigation.General
import com.android.launcher3.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * Fold Launcher: a running countdown timer from the phone's clock app on At a Glance.
 * "Timer · 4:32 left" (or the timer's label), ticking every second; tap opens the clock app.
 *
 * Reads the launcher's existing notification listener (the one behind notification dots),
 * so it needs no new service. Understands:
 * - any notification with a counting-down chronometer (EXTRA_SHOW_CHRONOMETER + EXTRA_CHRONOMETER_COUNT_DOWN, `when` = end),
 * - clock apps that draw their own chronometer in a custom view (Google Clock), by inflating it,
 * - as a last resort for known clock apps, a "4:32" in the notification text.
 */
class TimerProvider(context: Context) :
    SmartspaceDataSource(
        context,
        R.string.smartspace_phone_timers,
        { smartspacePhoneTimers },
    ) {

    private val icon = Icon.createWithResource(context, R.drawable.ic_smartspace_timer)
    private val notificationManager = NotificationManager.INSTANCE.get(context)
    private val parsedCache = mutableMapOf<String, Pair<Long, PhoneTimer?>>()

    private data class PhoneTimer(
        val timer: GlanceTimers.Timer,
        val contentIntent: PendingIntent?,
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    override val internalTargets: Flow<List<SmartspaceTarget>> = notificationManager.notifications
        // Inflating a clock app's custom view (Google Clock) must happen on the main thread;
        // flowOn(Default) below would otherwise run it on a worker, where it fails silently.
        .map { sbns -> withContext(Dispatchers.Main.immediate) { parseAll(sbns) } }
        .distinctUntilChanged()
        .flatMapLatest { timers -> tick(timers) }

    private fun tick(timers: List<PhoneTimer>): Flow<List<SmartspaceTarget>> = flow {
        if (timers.isEmpty()) {
            emit(emptyList())
            return@flow
        }
        while (true) {
            val now = System.currentTimeMillis()
            val urgent = GlanceTimers.mostUrgent(timers.map { it.timer }, now)
            val phoneTimer = timers.firstOrNull { it.timer == urgent }
            emit(listOfNotNull(phoneTimer?.let { buildTarget(it, now) }))
            if (urgent == null) return@flow
            delay(GlanceTimers.delayToNextSecond(urgent, now))
        }
    }.flowOn(Dispatchers.Default)

    private fun parseAll(sbns: List<StatusBarNotification>): List<PhoneTimer> {
        val live = sbns.mapTo(mutableSetOf()) { it.key }
        parsedCache.keys.retainAll(live)
        return sbns.mapNotNull { sbn ->
            val cached = parsedCache[sbn.key]
            if (cached != null && cached.first == sbn.postTime) {
                cached.second
            } else {
                val parsed = runCatching { parse(sbn) }
                    .onFailure { Log.d(TAG, "Could not read a timer notification: ${it.javaClass.simpleName}") }
                    .getOrNull()
                parsedCache[sbn.key] = sbn.postTime to parsed
                parsed
            }
        }
    }

    private fun parse(sbn: StatusBarNotification): PhoneTimer? {
        val n = sbn.notification ?: return null
        val extras = n.extras
        val isClockApp = sbn.packageName in CLOCK_PACKAGES
        val category = n.category
        val isTimerCategory = category == Notification.CATEGORY_ALARM ||
            category == CATEGORY_STOPWATCH ||
            category == Notification.CATEGORY_PROGRESS && isClockApp
        val label = labelOf(n)
        val key = "${sbn.packageName}:${sbn.key}"
        val paused = looksPaused(n)

        // 1. A standard counting-down chronometer: `when` is the end time.
        if (extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) &&
            extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN)
        ) {
            return PhoneTimer(GlanceTimers.Timer(key, label, n.`when`), n.contentIntent)
        }
        if (!isClockApp && !isTimerCategory) return null

        // 2. A custom view with its own chronometer (Google Clock draws one this way).
        val now = System.currentTimeMillis()
        chronometerEnd(sbn, n, now)?.let { (endsAt, remainingAtPost) ->
            val timer = if (paused) {
                GlanceTimers.Timer(key, label, endsAt = null, pausedRemaining = remainingAtPost)
            } else {
                GlanceTimers.Timer(key, label, endsAt)
            }
            return PhoneTimer(timer, n.contentIntent)
        }

        // 3. Known clock apps only: a remaining time written in an ongoing timer's text.
        // Kept narrow so an alarm ("7:00") or a stopwatch never reads as a timer.
        if (!isClockApp || category == CATEGORY_STOPWATCH) return null
        if ((n.flags and Notification.FLAG_ONGOING_EVENT) == 0 || !mentionsTimer(n)) return null
        val remaining = textRemaining(n) ?: return null
        val timer = if (paused) {
            GlanceTimers.Timer(key, label, endsAt = null, pausedRemaining = remaining)
        } else {
            GlanceTimers.Timer(key, label, sbn.postTime + remaining)
        }
        return PhoneTimer(timer, n.contentIntent)
    }

    /** End time (epoch ms) of a counting-down Chronometer in the notification's own views, and what was left when posted. */
    @Suppress("DEPRECATION")
    private fun chronometerEnd(sbn: StatusBarNotification, n: Notification, now: Long): Pair<Long, Long>? {
        val views = listOfNotNull(n.contentView, n.bigContentView, n.headsUpContentView)
        if (views.isEmpty()) return null
        val parent = FrameLayout(context)
        for (remoteViews in views) {
            val root = runCatching { remoteViews.apply(context, parent) }.getOrNull() ?: continue
            val chronometer = findChronometer(root) ?: continue
            if (!chronometer.isCountDown) continue
            val elapsedNow = SystemClock.elapsedRealtime()
            val endsAt = now + (chronometer.base - elapsedNow)
            val elapsedAtPost = elapsedNow - (now - sbn.postTime)
            return endsAt to (chronometer.base - elapsedAtPost)
        }
        return null
    }

    private fun findChronometer(view: View): Chronometer? {
        if (view is Chronometer) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findChronometer(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private fun textRemaining(n: Notification): Long? {
        val extras = n.extras
        val texts = listOf(Notification.EXTRA_TITLE, Notification.EXTRA_TEXT, Notification.EXTRA_SUB_TEXT)
            .mapNotNull { extras.getCharSequence(it)?.toString() }
        for (text in texts) {
            val match = TIME_PATTERN.find(text) ?: continue
            val parts = match.value.split(":").map { it.toLong() }
            val seconds = parts.fold(0L) { acc, part -> acc * 60 + part }
            if (seconds > 0) return seconds * 1000
        }
        return null
    }

    private fun mentionsTimer(n: Notification): Boolean {
        val extras = n.extras
        val text = listOf(Notification.EXTRA_TITLE, Notification.EXTRA_TEXT, Notification.EXTRA_SUB_TEXT)
            .mapNotNull { extras.getCharSequence(it)?.toString()?.lowercase() }
            .joinToString(" ")
        return text.contains("timer") && !text.contains("alarm")
    }

    private fun labelOf(n: Notification): String? {
        val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim()
            ?: return null
        if (title.isEmpty() || TIME_PATTERN.containsMatchIn(title)) return null
        if (GENERIC_TITLES.any { title.equals(it, ignoreCase = true) }) return null
        return title.take(MAX_LABEL)
    }

    /** Clock apps offer "Resume"/"Start" on a paused timer and "Pause" on a running one. */
    private fun looksPaused(n: Notification): Boolean {
        val titles = n.actions?.mapNotNull { it.title?.toString()?.lowercase() } ?: return false
        val canResume = titles.any { t -> RESUME_WORDS.any { t.contains(it) } }
        val canPause = titles.any { t -> PAUSE_WORDS.any { t.contains(it) } }
        return canResume && !canPause
    }

    private fun buildTarget(phoneTimer: PhoneTimer, now: Long): SmartspaceTarget? {
        val timer = phoneTimer.timer
        val state = GlanceTimers.stateOf(timer, now) ?: return null
        val name = timer.label ?: context.getString(R.string.smartspace_timer)
        val title = when (state) {
            is GlanceTimers.State.Running -> context.getString(
                R.string.smartspace_timer_left,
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
            id = "phoneTimer-${timer.key}",
            headerAction = SmartspaceAction(
                id = "phoneTimerAction-${timer.key}",
                icon = icon,
                title = title,
                pendingIntent = phoneTimer.contentIntent,
                extras = Bundle().apply { putLong(GlanceTimers.EXTRA_ENDS_AT, timer.endsAt ?: -1L) },
            ),
            score = GlanceTimers.SCORE,
            featureType = SmartspaceTarget.FeatureType.FEATURE_TIMER,
        )
    }

    override suspend fun requiresSetup(): Boolean = isNotificationServiceEnabled(context = context).not() ||
        notificationDotsEnabled(context = context).first().not()

    override suspend fun startSetup(activity: Activity) {
        val intent = PreferenceActivity.createIntent(activity, General)
        val message = activity.getString(
            R.string.event_provider_missing_notification_dots,
            activity.getString(providerName),
        )
        BlankActivity.startBlankActivityDialog(
            activity,
            intent,
            activity.getString(R.string.title_missing_notification_access),
            message,
            context.getString(R.string.title_change_settings),
        )
    }

    companion object {
        private const val TAG = "TimerProvider"
        private const val MAX_LABEL = 30

        // Notification.CATEGORY_STOPWATCH is API 36; the value is stable.
        private const val CATEGORY_STOPWATCH = "stopwatch"

        val CLOCK_PACKAGES = setOf(
            "com.sec.android.app.clockpackage",
            "com.google.android.deskclock",
            "com.android.deskclock",
        )

        private val TIME_PATTERN = Regex("""\b(?:\d{1,2}:)?\d{1,2}:\d{2}\b""")
        private val GENERIC_TITLES = listOf("Timer", "Timers", "Clock")
        private val RESUME_WORDS = listOf("resume", "start", "continue")
        private val PAUSE_WORDS = listOf("pause", "stop")
    }
}
