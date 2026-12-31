package app.lawnchair.foldmotion

import android.os.SystemClock
import android.util.Log
import com.android.launcher3.Launcher
import com.android.launcher3.notification.NotificationListener
import com.android.launcher3.widget.LauncherAppWidgetHostView
import com.android.launcher3.widget.LauncherAppWidgetProviderInfo
import com.android.launcher3.widget.PendingAppWidgetHostView

/**
 * The home check on a launcher ([HomeWatchdog] decides; this gathers and heals). Runs on the main
 * thread from FoldMotion, [HomeWatchdog.CHECK_AFTER_MS] after home was shown or last bound.
 */
internal object HomeCheck {

    private const val TAG = "FoldHome"

    /**
     * Checks [launcher] (home shown at [shownAt]); [holds] are the Origami holds still on it;
     * [releaseHolds] lets them go and says what it let go.
     */
    fun run(launcher: Launcher, shownAt: Long, holds: List<String>, releaseHolds: () -> List<String>) {
        val now = SystemClock.uptimeMillis()
        val held = ArrayList<LauncherAppWidgetHostView>()
        val placeholders = ArrayList<PendingAppWidgetHostView>()
        var widgets = 0
        var noContent = 0
        var unapplied = 0
        var heldNow = 0
        runCatching {
            launcher.workspace?.mapOverItems { _, view ->
                when (view) {
                    is PendingAppWidgetHostView -> if (view.isDeferredWidget) placeholders += view
                    is LauncherAppWidgetHostView -> {
                        val info = view.appWidgetInfo
                        if (info != null && !(info is LauncherAppWidgetProviderInfo && info.isCustomWidget)) {
                            widgets++
                            if (!view.foldHasContent()) noContent++
                            if (view.foldIsDeferringUpdates()) {
                                heldNow++
                                held += view
                            }
                            if (view.foldHasUnappliedUpdate()) {
                                unapplied++
                                held += view
                            }
                        }
                    }
                }
                false
            }
        }
        val popup = runCatching { launcher.popupDataProvider }.getOrNull()
        val snapshot = HomeWatchdog.Snapshot(
            shownForMs = now - shownAt,
            firstBindPending = launcher.foldIsWaitingForFirstBind(),
            widgets = widgets,
            widgetsWithoutContent = noContent,
            widgetsHeld = heldNow,
            widgetsWithHeldUpdate = unapplied,
            deferredPlaceholders = placeholders.size,
            hostListening = runCatching { launcher.appWidgetHolder.isListening }.getOrDefault(false),
            holds = holds,
            dotsConnected = NotificationListener.getInstanceIfConnected() != null,
            dotsRefreshedSinceShown = (popup?.foldLastFullRefreshAt ?: 0L) >= shownAt,
        )
        val verdict = HomeWatchdog.evaluate(snapshot)
        if (verdict.ok) {
            Log.d(TAG, HomeWatchdog.logLine(snapshot, verdict, emptyList()))
            return
        }
        val healed = ArrayList<String>()
        for (heal in verdict.heals) {
            runCatching {
                when (heal) {
                    HomeWatchdog.Heal.RELEASE_HOLDS -> {
                        val let = releaseHolds()
                        healed += heal.label + if (let.isEmpty()) "" else " (${let.joinToString(", ")})"
                    }
                    HomeWatchdog.Heal.APPLY_HELD_UPDATES -> {
                        for (v in held.distinct()) runCatching { v.endDeferringUpdates() }
                        healed += "${heal.label} (${held.distinct().size} widgets)"
                    }
                    HomeWatchdog.Heal.INFLATE_PLACEHOLDERS -> {
                        for (p in placeholders) runCatching { p.reInflate() }
                        healed += "${heal.label} (${placeholders.size})"
                    }
                    HomeWatchdog.Heal.REFRESH_DOTS -> {
                        // Registering again asks the listener for a full refresh
                        NotificationListener.addNotificationsChangedListener(popup)
                        healed += heal.label
                    }
                    HomeWatchdog.Heal.BIND_FROM_MEMORY -> {
                        launcher.model.rebindForDeviceProfileChange("home check: first bind missing")
                        healed += heal.label
                    }
                }
            }.onFailure { Log.w(TAG, "home check: ${heal.label} failed", it) }
        }
        Log.w(TAG, HomeWatchdog.logLine(snapshot, verdict, healed))
    }
}
