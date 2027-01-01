package app.lawnchair.ui.preferences.about

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.ui.preferences.PreferenceActivity
import com.android.launcher3.BuildConfig
import com.android.launcher3.R
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Origami: the once-a-day update check on the chosen update channel ([UpdateChannel]: Stable by
 * default, or Nightly). The launcher calls [maybeAutoCheck] when it comes to the front; at most one check runs per day (one an hour after a failed one), only while
 * "Check for updates automatically" is on. A new build posts one notification; tapping it opens
 * Settings › About & troubleshooting › Updates, which downloads the build and opens the installer.
 * Log tag: FoldUpdate.
 */
object OrigamiUpdater {
    private const val TAG = NightlyBuildsRepository.TAG

    /** Intent extra on the notification's Settings intent: download and install the update. */
    const val EXTRA_INSTALL_UPDATE = "app.lawnchair.fold.INSTALL_UPDATE"

    private const val PREFS = "fold_update"
    private const val KEY_NEXT_CHECK = "next_check_at"
    private const val KEY_NOTIFIED_SHA = "notified_sha"
    private const val CHANNEL_ID = "fold_updates"
    private const val NOTIFICATION_ID = 0x0F01D
    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val RETRY_MS = 60L * 60 * 1000

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = AtomicBoolean(false)

    /** The updater works for the Origami (fold) build, which Origami's releases carry. */
    val isSupported: Boolean
        get() = BuildConfig.APPLICATION_ID == "dev.dawnofwar911.foldlauncher"

    fun maybeAutoCheck(context: Context) {
        try {
            if (!isSupported) return
            val app = context.applicationContext
            val sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            if (now < sp.getLong(KEY_NEXT_CHECK, 0L)) return
            if (!running.compareAndSet(false, true)) return
            scope.launch {
                try {
                    val enabled = PreferenceManager2.getInstance(app).autoUpdaterNightly.get().first()
                    if (!enabled) {
                        sp.edit().putLong(KEY_NEXT_CHECK, now + DAY_MS).apply()
                        return@launch
                    }
                    val result = NightlyBuildsRepository.getInstance(app).runCheck(withChangelog = false)
                    val next = if (result is UpdateState.Failed) now + RETRY_MS else now + DAY_MS
                    sp.edit().putLong(KEY_NEXT_CHECK, next).apply()
                    // Notified once per build (a stable APK with no known commit: once per tag + build)
                    val notifyKey = (result as? UpdateState.Available)?.let { it.commit.ifEmpty { "${it.tag}#${it.buildNumber}" } }
                    if (result is UpdateState.Available && notifyKey != sp.getString(KEY_NOTIFIED_SHA, null)) {
                        if (notifyUpdate(app, result)) {
                            sp.edit().putString(KEY_NOTIFIED_SHA, notifyKey).apply()
                        }
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "daily check failed", t)
                    sp.edit().putLong(KEY_NEXT_CHECK, now + RETRY_MS).apply()
                } finally {
                    running.set(false)
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "daily check not started", t)
        }
    }

    /**
     * Settings › Update channel changed: drop the other channel's notification and pending
     * download, and check the new channel now (About shows the result).
     */
    fun onChannelChanged(context: Context, channel: UpdateChannel) {
        try {
            if (!isSupported) return
            val app = context.applicationContext
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                // the next daily check (when the launcher is back in front) reads the new channel
                .remove(KEY_NEXT_CHECK)
                .remove(KEY_NOTIFIED_SHA)
                .apply()
            app.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
            NightlyBuildsRepository.getInstance(app).onChannelChanged(channel)
        } catch (t: Throwable) {
            Log.w(TAG, "channel change check not started", t)
        }
    }

    private fun notifyUpdate(context: Context, update: UpdateState.Available): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                Log.i(TAG, "build ${update.buildNumber} available; notifications not allowed, shown in About only")
                return false
            }
            val nm = context.getSystemService(NotificationManager::class.java) ?: return false
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.origami_update_channel),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
            // Opens About & troubleshooting › Updates (on the inner screen, above About, so Back goes
            // there), which downloads and installs it
            val intent = PreferenceActivity.createIntent(context, app.lawnchair.ui.preferences.destinations.OrigamiPageId.ABOUT_UPDATES.route).apply {
                putExtra(EXTRA_INSTALL_UPDATE, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val pending = PendingIntent.getActivity(
                context,
                NOTIFICATION_ID,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_fold_update_notification)
                .setContentTitle(
                    OrigamiVersion.stableOfferVersion(update.channel, update.tag)
                        ?.let { context.getString(R.string.origami_update_notification_title_stable, it) }
                        ?: context.getString(R.string.origami_update_notification_title, update.buildNumber),
                )
                .setContentText(context.getString(R.string.origami_update_notification_text))
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build()
            nm.notify(NOTIFICATION_ID, notification)
            Log.i(TAG, "notified: build ${update.buildNumber} (${update.commit})")
            true
        } catch (t: Throwable) {
            Log.w(TAG, "notification failed", t)
            false
        }
    }
}
