package app.lawnchair.smartspace.provider

import android.app.Activity
import android.app.Notification
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.Chronometer
import android.widget.FrameLayout
import android.widget.Toast
import androidx.annotation.RequiresApi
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
import com.android.launcher3.notification.NotificationListener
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
        .map { sbns -> withContext(Dispatchers.Main.immediate) { parseAll(sbns) to diagnose(sbns) } }
        .distinctUntilChanged()
        .flatMapLatest { (timers, debug) -> tick(timers, debug) }

    /** Last reason a clock app's custom view couldn't be read, for [diagnose]. */
    private var lastViewError: String? = null

    /**
     * Temporary (DEBUG_TIMERS): when a clock app has a notification up but no timer was read,
     * say what it looked like on the Glance itself so it can be screenshotted.
     */
    private fun diagnose(sbns: List<StatusBarNotification>): List<SmartspaceTarget> {
        if (!DEBUG_TIMERS) return emptyList()
        val lines = mutableListOf<String>()
        if (NotificationListener.getInstanceIfConnected() == null) {
            lines += "Timer debug: notification listener not connected"
        }
        sbns.filter { it.packageName in CLOCK_PACKAGES || it.packageName.contains("clock", ignoreCase = true) }
            .filter { parsedCache[it.key]?.second == null }
            .forEach { sbn ->
                val n = sbn.notification ?: return@forEach
                val e = n.extras
                @Suppress("DEPRECATION")
                val views = listOfNotNull(n.contentView, n.bigContentView, n.headsUpContentView).size
                val ongoing = (n.flags and Notification.FLAG_ONGOING_EVENT) != 0
                val title = e.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.take(20)
                val text = e.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.take(20)
                val style = e.getString(Notification.EXTRA_TEMPLATE)?.substringAfterLast('$')
                lines += "Timer debug: ${sbn.packageName.substringAfterLast('.')} cat=${n.category} " +
                    "ongoing=$ongoing chrono=${e.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)}/" +
                    "${e.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN)} views=$views " +
                    "style=$style t=\"$title\" x=\"$text\" err=$lastViewError " +
                    "whenDelta=${(n.`when` - System.currentTimeMillis()) / 1000}s extras=" +
                    e.keySet().sorted().joinToString(",") { k ->
                        @Suppress("DEPRECATION")
                        val v = e.get(k)
                        val shown = when (v) {
                            null -> "null"
                            is CharSequence, is Number, is Boolean -> v.toString().take(24)
                            else -> v.javaClass.simpleName
                        }
                        "${k.removePrefix("android.")}=$shown"
                    }
            }
        if (lines.isEmpty() && sbns.none { it.packageName in CLOCK_PACKAGES }) {
            lines += "Timer debug: ${sbns.size} notifications seen, none from a clock app"
        }
        // Tap a debug card to copy its full text, since the Glance line truncates it.
        return lines.mapIndexed { i, line ->
            SmartspaceTarget(
                id = "phoneTimerDebug-$i",
                headerAction = SmartspaceAction(
                    id = "phoneTimerDebugAction-$i",
                    icon = icon,
                    title = line,
                    onClick = Runnable {
                        val clipboard = context.getSystemService(ClipboardManager::class.java)
                        clipboard?.setPrimaryClip(ClipData.newPlainText("Timer debug", line))
                        Toast.makeText(context, "Timer debug copied", Toast.LENGTH_SHORT).show()
                    },
                ),
                score = if (line.contains("none from a clock app")) 0.5f else GlanceTimers.SCORE,
                featureType = SmartspaceTarget.FeatureType.FEATURE_TIMER,
            )
        }
    }

    private fun tick(timers: List<PhoneTimer>, debug: List<SmartspaceTarget>): Flow<List<SmartspaceTarget>> = flow {
        if (timers.isEmpty()) {
            emit(debug)
            return@flow
        }
        while (true) {
            val now = System.currentTimeMillis()
            val urgent = GlanceTimers.mostUrgent(timers.map { it.timer }, now)
            val phoneTimer = timers.firstOrNull { it.timer == urgent }
            emit(listOfNotNull(phoneTimer?.let { buildTarget(it, now) }) + debug)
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

        // 0. Android 17 MetricStyle (Google Clock on SDK 37): the timer is a TimeDifference metric.
        if (Build.VERSION.SDK_INT >= 37) {
            metricTimer(n, key)?.let { return PhoneTimer(it, n.contentIntent) }
        }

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

    /** A running or paused timer from a [Notification.MetricStyle] notification. */
    @RequiresApi(37)
    private fun metricTimer(n: Notification, key: String): GlanceTimers.Timer? {
        val style = Notification.Builder.recoverBuilder(context, n).style as? Notification.MetricStyle
            ?: return null
        val metric = style.metrics.firstOrNull { (it.value as? Notification.Metric.TimeDifference)?.isTimer == true }
            ?: return null
        val value = metric.value as Notification.Metric.TimeDifference
        val label = metric.label?.toString()?.trim()?.trimEnd(':')
            ?.takeIf { l -> l.isNotEmpty() && GENERIC_TITLES.none { l.equals(it, ignoreCase = true) } }
            ?.take(MAX_LABEL)
            ?: labelOf(n)
        value.pausedDuration?.let { paused ->
            return GlanceTimers.Timer(key, label, endsAt = null, pausedRemaining = paused.toMillis())
        }
        val endsAt = value.zeroTime?.toEpochMilli()
            ?: zeroElapsedRealtimeOf(value)?.let { System.currentTimeMillis() + (it - SystemClock.elapsedRealtime()) }
            ?: return null
        return GlanceTimers.Timer(key, label, endsAt)
    }

    // Not in the SDK 37.2 stubs we compile against yet, though the platform has it.
    private fun zeroElapsedRealtimeOf(value: Any): Long? = runCatching {
        value.javaClass.getMethod("getZeroElapsedRealtime").invoke(value) as? Long
    }.getOrNull()

    /** End time (epoch ms) of a counting-down Chronometer in the notification's own views, and what was left when posted. */
    @Suppress("DEPRECATION")
    private fun chronometerEnd(sbn: StatusBarNotification, n: Notification, now: Long): Pair<Long, Long>? {
        val views = listOfNotNull(n.contentView, n.bigContentView, n.headsUpContentView)
        if (views.isEmpty()) return null
        val parent = FrameLayout(context)
        lastViewError = null
        for (remoteViews in views) {
            val root = runCatching { remoteViews.apply(context, parent) }
                .onFailure { lastViewError = it.javaClass.simpleName + ":" + it.message?.take(40) }
                .getOrNull() ?: continue
            val chronometer = findChronometer(root)
            if (chronometer == null) {
                lastViewError = "noChronometer"
                continue
            }
            if (!chronometer.isCountDown) {
                lastViewError = "notCountDown"
                continue
            }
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

        // Fold Launcher: shows why a clock notification wasn't read. Turn off once timers work.
        private const val DEBUG_TIMERS = true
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
