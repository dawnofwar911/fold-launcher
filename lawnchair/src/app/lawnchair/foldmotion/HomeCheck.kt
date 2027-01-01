package app.lawnchair.foldmotion

import android.os.SystemClock
import android.util.Log
import com.android.launcher3.CellLayout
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
        // One view per widget first (a stale view of a widget behind its live one, 1 Jan 2027)
        val duplicates = runCatching {
            val ws = launcher.workspace
            val pages = (0 until (ws?.childCount ?: 0)).mapNotNull { ws?.getPageAt(it) as? CellLayout }
            val holder = launcher.appWidgetHolder
            WidgetDuplicates.sweep(
                pages,
                { v -> holder.foldIsRegistered(v) },
                { v -> (v as? LauncherAppWidgetHostView)?.foldHasContent() == true },
            )
        }.getOrDefault(0)
        val held = ArrayList<LauncherAppWidgetHostView>()
        val placeholders = ArrayList<PendingAppWidgetHostView>()
        val empty = ArrayList<LauncherAppWidgetHostView>()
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
                            if (!view.foldContentIsClean() && !view.foldIsDeferringUpdates()) {
                                runCatching { view.foldRepairContent("home check: ${view.childCount} content views") }
                            }
                            if (!view.foldHasContent()) {
                                noContent++
                                empty += view
                            }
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
            Log.d(TAG, HomeWatchdog.logLine(snapshot, verdict, emptyList()) +
                if (duplicates > 0) "; duplicate widget views removed ($duplicates)" else "")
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
                    HomeWatchdog.Heal.REQUEST_CONTENT -> {
                        requestContent(launcher, empty, now)?.let { healed += it }
                    }
                    HomeWatchdog.Heal.BIND_FROM_MEMORY -> {
                        launcher.model.rebindForDeviceProfileChange("home check: first bind missing")
                        healed += heal.label
                    }
                }
            }.onFailure { Log.w(TAG, "home check: ${heal.label} failed", it) }
        }
        if (duplicates > 0) healed += "duplicate widget views removed ($duplicates)"
        Log.w(TAG, HomeWatchdog.logLine(snapshot, verdict, healed))
    }

    /**
     * Asks the system again for the content of each widget in [empty] that still has none (after
     * held updates were applied), at most every 30 s a widget; one "widget content:" line each.
     * The healed label, or null when every widget was asked too recently.
     */
    private fun requestContent(launcher: Launcher, empty: List<LauncherAppWidgetHostView>, now: Long): String? {
        val holder = launcher.appWidgetHolder
        var asked = 0
        var got = 0
        for (v in empty) {
            if (v.foldHasContent()) continue
            val name = WidgetContent.name(v.appWidgetId, v.appWidgetInfo?.provider)
            val attached = if (v.isAttachedToWindow) "on home" else "not attached"
            if (!WidgetContent.limiter.tryAsk(v.appWidgetId, now)) {
                Log.i(WidgetContent.TAG, WidgetContent.line(name, "no content, $attached; ${WidgetContent.Refetch.TOO_SOON.label}"))
                continue
            }
            val r = runCatching { holder.foldRequestContent(v) }.getOrDefault(WidgetContent.Refetch.FAILED)
            asked++
            if (r == WidgetContent.Refetch.GOT_CONTENT) got++
            Log.i(WidgetContent.TAG, WidgetContent.line(name, "no content, $attached; ${r.label}"))
        }
        if (asked == 0) return null
        return "${HomeWatchdog.Heal.REQUEST_CONTENT.label} ($asked widgets, $got with content now)"
    }
}
