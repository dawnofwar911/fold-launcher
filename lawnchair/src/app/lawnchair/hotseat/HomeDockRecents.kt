package app.lawnchair.hotseat

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process
import app.lawnchair.dock.DockRecents
import app.lawnchair.dock.MruEntry
import app.lawnchair.dock.OrigamiDock
import com.android.launcher3.util.Executors

/**
 * Origami: the recent apps the home dock shows (Split dock's recents side, the tray's Recent row).
 * Read-only: Origami Dock's own recents list (what it has seen come to the front) merged with
 * Usage access's last 24 h when that is granted; newest first. "Clear" in the tray only hides what
 * is there now (a time kept in this file), it never edits Origami Dock's list.
 */
object HomeDockRecents {
    private const val FILE = "origami_home_dock"
    private const val KEY_CLEARED_AT = "recents_cleared_at"
    private const val DAY_MS = 24L * 60 * 60 * 1000

    /** Packages never shown as a recent app: Origami itself, One UI Home and SystemUI. */
    fun excluded(context: Context): Set<String> = buildSet {
        add(context.packageName)
        addAll(OrigamiDock.ONE_UI_HOME)
        add(OrigamiDock.SYSTEM_UI)
    }

    /**
     * The recent packages, newest first, on a background thread; [onLoaded] runs on the main thread.
     * [pinned] are left out (they're in the dock already), as are [excluded] and ones [launchable]
     * says can't be opened.
     */
    fun load(context: Context, pinned: Set<String>, count: Int, launchable: (String) -> Boolean, onLoaded: (List<String>) -> Unit) {
        val app = context.applicationContext
        if (count <= 0) {
            onLoaded(emptyList())
            return
        }
        Executors.THREAD_POOL_EXECUTOR.execute {
            val list = runCatching {
                val mru = DockRecents.decode(
                    app.getSharedPreferences(OrigamiDock.MRU_FILE, Context.MODE_PRIVATE).getString(OrigamiDock.MRU_KEY, ""),
                )
                DockRecents.seed(mru, if (hasUsageAccess(app)) usage(app) else emptyList())
            }.getOrDefault(emptyList())
            val cleared = app.getSharedPreferences(FILE, Context.MODE_PRIVATE).getLong(KEY_CLEARED_AT, 0L)
            val excluded = excluded(app)
            Executors.MAIN_EXECUTOR.execute {
                onLoaded(visible(list, cleared, pinned, excluded, launchable, count))
            }
        }
    }

    /** What is shown from [list]: after the last Clear, not pinned or excluded, launchable, newest first. */
    @JvmStatic
    fun visible(
        list: List<MruEntry>,
        clearedAt: Long,
        pinned: Set<String>,
        excluded: Set<String>,
        launchable: (String) -> Boolean,
        count: Int,
    ): List<String> = DockRecents.visible(
        list.filter { it.lastSeen > clearedAt }.sortedByDescending { it.lastSeen },
        null, pinned, excluded, launchable, count,
    )

    /** The tray's Clear: hides every recent app seen until now (Origami Dock's list is kept). */
    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putLong(KEY_CLEARED_AT, System.currentTimeMillis()).apply()
    }

    fun hasUsageAccess(context: Context): Boolean = runCatching {
        val ops = context.getSystemService(AppOpsManager::class.java) ?: return false
        @Suppress("DEPRECATION")
        val mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        mode == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    private fun usage(context: Context): List<MruEntry> {
        val usm = context.getSystemService(UsageStatsManager::class.java) ?: return emptyList()
        val now = System.currentTimeMillis()
        val events = usm.queryEvents(now - DAY_MS, now)
        val e = UsageEvents.Event()
        val last = HashMap<String, Long>()
        val resumed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) UsageEvents.Event.ACTIVITY_RESUMED else 1
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            if (e.eventType == resumed) last[e.packageName] = maxOf(last[e.packageName] ?: 0L, e.timeStamp)
        }
        return last.map { MruEntry(it.key, it.value) }
    }
}
