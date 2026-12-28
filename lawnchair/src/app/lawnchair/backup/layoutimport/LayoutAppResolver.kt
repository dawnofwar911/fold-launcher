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

    /** One installed widget provider, as offered in the preview's list. */
    data class WidgetOption(
        val info: AppWidgetProviderInfo,
        val user: UserHandle,
        val appLabel: String,
        val widgetLabel: String,
        /** Default size in cells, or null when it couldn't be worked out. */
        val spanX: Int?,
        val spanY: Int?,
        val minSpanX: Int?,
        val minSpanY: Int?,
    ) {
        val key: String get() = optionKey(info, user)
        val packageName: String get() = info.provider.packageName
    }

    /** Every widget provider installed, in every profile (personal first), by app and widget name. */
    val widgetOptions: List<WidgetOption> by lazy {
        val manager = AppWidgetManager.getInstance(context)
        val pm = context.packageManager
        profiles.sortedBy { if (it == myUser) 0 else 1 }.flatMap { user ->
            runCatching { manager.getInstalledProvidersForProfile(user) }
                .onFailure { Log.w(TAG, "Couldn't list the widgets of $user", it) }
                .getOrDefault(emptyList())
                .map { info ->
                    val spans = runCatching { LauncherAppWidgetProviderInfo.fromProviderInfo(context, info) }.getOrNull()
                    val appLabel = runCatching { info.providerInfo.applicationInfo.loadLabel(pm).toString() }
                        .getOrNull()?.takeIf { it.isNotBlank() } ?: info.provider.packageName
                    val widgetLabel = runCatching { info.loadLabel(pm) }.getOrNull()?.takeIf { it.isNotBlank() }
                        ?: info.provider.shortClassName
                    WidgetOption(
                        info = info,
                        user = user,
                        appLabel = appLabel,
                        widgetLabel = widgetLabel,
                        spanX = spans?.spanX,
                        spanY = spans?.spanY,
                        minSpanX = spans?.minSpanX,
                        minSpanY = spans?.minSpanY,
                    )
                }
        }
            .sortedWith(compareBy({ it.user != myUser }, { it.appLabel.lowercase() }, { it.widgetLabel.lowercase() }))
            .also { Log.i(TAG, "Installed widget providers: ${it.size}") }
    }

    fun widgetOption(key: String): WidgetOption? = widgetOptions.firstOrNull { it.key == key }

    /** The app the file guesses a widget belongs to, for "no matching app installed (…)". */
    fun guessedWidgetApp(item: LayoutItem): String =
        item.widgetAppLabel ?: item.widgetProviderHint?.let { ComponentName.unflattenFromString(it)?.packageName ?: it }
            ?: item.widgetKind ?: "?"

    /**
     * The installed provider for [item]. Candidates come from, in order of trust: the exact
     * component in the hint; the hinted package; the app named by `widgetAppLabel`; apps that
     * usually carry this kind of widget (Samsung and Google clocks, weather, photos, calendars);
     * and last any installed widget whose name (or app name) fits `widgetKind`. Among them, a
     * widget whose name fits the kind and whose size is closest wins.
     */
    fun resolveWidget(item: LayoutItem): WidgetOption? {
        val options = widgetOptions
        val exactComponent = item.widgetProviderHint?.let(ComponentName::unflattenFromString)
        if (exactComponent != null) {
            options.firstOrNull { it.info.provider == exactComponent }?.let {
                Log.d(TAG, "Widget '${item.label}': exact component ${it.info.provider}")
                return it
            }
        }
        val hintPackage = item.widgetProviderHint?.let { exactComponent?.packageName ?: it }
        val labelPackages = item.widgetAppLabel?.let { appLabel ->
            val byLauncher = resolve(LayoutApp(appLabel, null, null, false))?.component?.packageName
            val wanted = normalize(appLabel)
            // Apps without a launcher icon still own widgets; match those by their app name too.
            val byWidgetApp = options.filter { wanted.length >= MIN_FUZZY_LENGTH && normalize(it.appLabel) == wanted }
                .map { it.packageName }
            listOfNotNull(byLauncher) + byWidgetApp
        }.orEmpty().toSet()
        val keywords = kindKeywords(item.widgetKind)
        val fallbackPackages = kindPackages(item.widgetKind)

        fun rank(option: WidgetOption): Int? {
            val pkg = option.packageName
            val nameFits = keywords.any { k -> option.widgetLabel.lowercase().contains(k) || option.appLabel.lowercase().contains(k) }
            return when {
                pkg == hintPackage -> 0
                pkg in labelPackages -> 1
                pkg in fallbackPackages -> 2 + fallbackPackages.indexOf(pkg).coerceAtMost(3)
                nameFits -> 6
                else -> null
            }
        }

        val scored = options.mapNotNull { option ->
            val rank = rank(option) ?: return@mapNotNull null
            val sizeScore = if (option.spanX == null || option.spanY == null) {
                SIZE_UNKNOWN
            } else {
                abs(option.spanX - item.spanX) + abs(option.spanY - item.spanY) +
                    // Too big to fit where it was costs more than leaving space.
                    (if ((option.minSpanX ?: 1) > item.spanX || (option.minSpanY ?: 1) > item.spanY) TOO_BIG else 0)
            }
            val label = option.widgetLabel.lowercase()
            val kindScore = if (keywords.any { label.contains(it) }) -KIND_BONUS else 0
            val profileScore = if (option.user == myUser) 0 else 1
            option to rank * RANK_WEIGHT + sizeScore * 2 + kindScore + profileScore
        }
        val best = scored.minByOrNull { it.second }?.first
        Log.d(
            TAG,
            "Widget '${item.label}' (kind=${item.widgetKind}, hint=$hintPackage, app=${item.widgetAppLabel}): " +
                "${scored.size} candidates, chose ${best?.let { "${it.appLabel} / ${it.widgetLabel} (${it.info.provider})" }}",
        )
        return best
    }

    companion object {
        private const val TAG = "FoldLayoutImport"
        private const val RANK_WEIGHT = 10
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
            "clock", "time" -> listOf("clock", "digital", "time")
            "date" -> listOf("date", "clock", "digital")
            "weather" -> listOf("weather", "forecast")
            "photos", "photo", "gallery" -> listOf("photo", "memories", "people")
            "countdown" -> listOf("countdown", "race", "grand prix", "formula", "f1")
            "calendar" -> listOf("calendar", "agenda", "schedule")
            "unknown", "" -> emptyList()
            else -> listOf(kind.lowercase())
        }

        /** Apps that usually carry this kind of widget, most likely first (Samsung, then Google). */
        private fun kindPackages(kind: String?): List<String> = when (kind?.lowercase()) {
            "alarm", "clock", "time", "date" -> listOf(
                "com.sec.android.app.clockpackage",
                "com.google.android.deskclock",
                "com.android.deskclock",
            )
            "weather" -> listOf(
                "com.sec.android.daemonapp",
                "com.google.android.googlequicksearchbox",
                "com.google.android.apps.weather",
            )
            "photos", "photo", "gallery" -> listOf("com.google.android.apps.photos", "com.sec.android.gallery3d")
            "calendar" -> listOf("com.samsung.android.calendar", "com.google.android.calendar")
            else -> emptyList()
        }

        fun optionKey(info: AppWidgetProviderInfo, user: UserHandle) =
            "${info.provider.flattenToString()}#${user.hashCode()}"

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
