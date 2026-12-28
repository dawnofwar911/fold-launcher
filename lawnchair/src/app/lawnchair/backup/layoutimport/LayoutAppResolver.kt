package app.lawnchair.backup.layoutimport

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherApps
import android.os.Process
import android.os.UserHandle
import android.util.Log
import com.android.launcher3.widget.LauncherAppWidgetProviderInfo
import kotlin.math.abs
import kotlin.math.min

/**
 * Fold Launcher: finds the installed app (launcher activity, in any profile) for a [LayoutApp],
 * and the installed widget provider for a widget [LayoutItem].
 *
 * Apps: the package hint if it is installed, then the label (exact, ignoring case), the label
 * with punctuation and spacing removed, a label shown cut short as a prefix, one label containing
 * the other, and finally labels at most two edits apart. Each step prefers the profile the file
 * asks for (`"profile":"work"`, else the personal one).
 */
class LayoutAppResolver(private val context: Context) {

    data class Target(
        val component: ComponentName,
        val user: UserHandle,
        val label: String,
    )

    private data class Entry(
        val target: Target,
        val normalized: String,
        val isMainUser: Boolean,
    )

    private val myUser = Process.myUserHandle()
    private val launcherApps = context.getSystemService(LauncherApps::class.java)
    private val profiles: List<UserHandle> = runCatching { launcherApps.profiles }.getOrDefault(listOf(myUser))

    private val entries: List<Entry> by lazy {
        profiles.flatMap { user ->
            runCatching { launcherApps.getActivityList(null, user) }
                .onFailure { Log.w(TAG, "Couldn't list the apps of $user", it) }
                .getOrDefault(emptyList())
                .map { info ->
                    val label = info.label?.toString().orEmpty()
                    Entry(Target(info.componentName, user, label), normalize(label), user == myUser)
                }
        }
    }

    fun resolve(app: LayoutApp): Target? {
        val ordered = entries.sortedBy { if (it.isMainUser != app.work) 0 else 1 }

        app.pkgHint?.let { pkg ->
            val inPackage = ordered.filter { it.target.component.packageName == pkg }
            if (inPackage.isNotEmpty()) {
                return (inPackage.firstOrNull { it.normalized == normalize(app.label) } ?: inPackage.first()).target
            }
        }

        val label = app.label.trim()
        val shown = app.shown?.trim()?.trimEnd('.', '…', ' ')?.takeIf { it.isNotEmpty() }
        val names = listOfNotNull(label, shown).distinct()

        // Exact, ignoring case.
        for (name in names) {
            ordered.firstOrNull { it.target.label.equals(name, ignoreCase = true) }?.let { return it.target }
        }
        // Without punctuation and spaces ("John Lewis & Partners" = "John Lewis and Partners").
        val normalizedNames = names.map(::normalize).filter { it.isNotEmpty() }
        for (name in normalizedNames) {
            ordered.firstOrNull { it.normalized == name }?.let { return it.target }
        }
        // A label shown cut short.
        if (shown != null && app.shown != shown) {
            val prefix = normalize(shown)
            if (prefix.length >= MIN_FUZZY_LENGTH) {
                ordered.filter { it.normalized.startsWith(prefix) }
                    .minByOrNull { it.normalized.length }
                    ?.let { return it.target }
            }
        }
        // One contains the other ("Amazon Shopping" / "Amazon"), closest in length first.
        for (name in normalizedNames.filter { it.length >= MIN_FUZZY_LENGTH }) {
            ordered.filter {
                it.normalized.length >= MIN_FUZZY_LENGTH && (it.normalized.contains(name) || name.contains(it.normalized))
            }
                .minByOrNull { abs(it.normalized.length - name.length) }
                ?.let { return it.target }
        }
        // A typo or two.
        for (name in normalizedNames.filter { it.length >= MIN_FUZZY_LENGTH }) {
            ordered.map { it to levenshtein(it.normalized, name, MAX_EDITS) }
                .filter { it.second <= MAX_EDITS }
                .minByOrNull { it.second }
                ?.let { return it.first.target }
        }
        return null
    }

    /**
     * The installed provider for [item]: from the package hint, or else the app named by
     * `widgetAppLabel`, the one closest in size (and, among those, whose name fits `widgetKind`).
     */
    fun resolveWidget(item: LayoutItem): Pair<AppWidgetProviderInfo, UserHandle>? {
        val manager = AppWidgetManager.getInstance(context)
        val packages = buildList {
            item.widgetProviderHint?.let { hint ->
                add(ComponentName.unflattenFromString(hint)?.packageName ?: hint)
            }
            item.widgetAppLabel?.let { label ->
                resolve(LayoutApp(label, null, null, false))?.let { add(it.component.packageName) }
            }
        }.distinct()
        if (packages.isEmpty()) return null
        val exactComponent = item.widgetProviderHint?.let(ComponentName::unflattenFromString)
        val keywords = kindKeywords(item.widgetKind)
        val pm = context.packageManager

        for (pkg in packages) {
            val candidates = profiles.flatMap { user ->
                runCatching { manager.getInstalledProvidersForPackage(pkg, user) }
                    .getOrDefault(emptyList())
                    .map { it to user }
            }
            if (candidates.isEmpty()) continue
            candidates.firstOrNull { it.first.provider == exactComponent }?.let { return it }
            return candidates.minByOrNull { (info, user) ->
                val spans = runCatching { LauncherAppWidgetProviderInfo.fromProviderInfo(context, info) }.getOrNull()
                val sizeScore = if (spans == null) {
                    SIZE_UNKNOWN
                } else {
                    abs(spans.spanX - item.spanX) + abs(spans.spanY - item.spanY) +
                        // Too big to fit where it was costs more than leaving space.
                        (if (spans.minSpanX > item.spanX || spans.minSpanY > item.spanY) TOO_BIG else 0)
                }
                val name = runCatching { info.loadLabel(pm) }.getOrNull()?.lowercase().orEmpty()
                val kindScore = if (keywords.any { name.contains(it) }) -KIND_BONUS else 0
                val profileScore = if (user == myUser) 0 else 1
                sizeScore * 4 + kindScore + profileScore
            }
        }
        return null
    }

    companion object {
        private const val TAG = "LayoutAppResolver"
        private const val MIN_FUZZY_LENGTH = 4
        private const val MAX_EDITS = 2
        private const val SIZE_UNKNOWN = 3
        private const val TOO_BIG = 4
        private const val KIND_BONUS = 6

        fun normalize(label: String): String = label.lowercase()
            .replace("&", "and")
            .replace("+", "plus")
            .filter { it.isLetterOrDigit() }

        private fun kindKeywords(kind: String?): List<String> = when (kind?.lowercase()) {
            null -> emptyList()
            "alarm" -> listOf("alarm")
            "clock" -> listOf("clock", "time", "digital")
            "weather" -> listOf("weather", "forecast")
            "photos" -> listOf("people", "memories", "photo")
            "countdown" -> listOf("countdown", "race", "next")
            "calendar" -> listOf("calendar", "agenda", "schedule")
            else -> listOf(kind.lowercase())
        }

        /** Edit distance, or [limit] + 1 once it is certainly larger than [limit]. */
        fun levenshtein(a: String, b: String, limit: Int): Int {
            if (abs(a.length - b.length) > limit) return limit + 1
            var previous = IntArray(b.length + 1) { it }
            for (i in 1..a.length) {
                val current = IntArray(b.length + 1)
                current[0] = i
                var rowMin = current[0]
                for (j in 1..b.length) {
                    val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                    current[j] = min(min(current[j - 1] + 1, previous[j] + 1), previous[j - 1] + cost)
                    rowMin = min(rowMin, current[j])
                }
                if (rowMin > limit) return limit + 1
                previous = current
            }
            return previous[b.length]
        }
    }
}
