package app.lawnchair.feed

import android.content.Context
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Fold Launcher: what the Fold feed did last, for Settings > About > Copy feed diagnostics and the
 * shared debug logs. Plain fields written by the overlay and the repository; reading them never
 * fails and never touches the feed itself.
 */
object FeedDiagnostics {
    @Volatile var overlaySelected: Boolean? = null
    @Volatile var overlayEnabled: Boolean? = null
    @Volatile var overlayAttached = false
    @Volatile var workspaceHasOverlay: Boolean? = null
    @Volatile var panelBuilt = false
    @Volatile var progress = 0f
    @Volatile var lastAttachAt = 0L
    @Volatile var lastAttachReason = ""
    @Volatile var lastOpenAt = 0L
    @Volatile var lastOpenedAt = 0L
    @Volatile var lastRefreshAt = 0L
    @Volatile var lastRefreshResult = ""
    @Volatile var storiesCount = -1
    @Volatile var cardsCount = -1
    @Volatile var stripCount = -1
    @Volatile var recoveries = 0
    @Volatile var lastError = ""
    @Volatile var lastErrorAt = 0L

    fun error(message: String) {
        lastError = message
        lastErrorAt = System.currentTimeMillis()
    }

    private fun time(t: Long) = if (t <= 0L) "never" else SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(t))

    /** One "key: value" line each, safe to call from any thread. */
    fun statusText(context: Context): String {
        val provider = runCatching { PreferenceManager.getInstance(context).feedProvider.get() }.getOrElse { "? (${it.javaClass.simpleName})" }
        val enabled = runCatching { PreferenceManager2.getInstance(context).enableFeed.firstCached().toString() }.getOrElse { "? (${it.javaClass.simpleName})" }
        val selected = runCatching { FoldFeed.isSelected(context).toString() }.getOrElse { "?" }
        return buildString {
            appendLine("FoldFeed diagnostics ${time(System.currentTimeMillis())}")
            appendLine("feed provider: ${provider.ifEmpty { "(blank = Enhanced Feed on this build)" }}")
            appendLine("fold feed selected: $selected (launcher uses fold overlay: ${overlaySelected ?: "unknown"})")
            appendLine("feed enabled pref: $enabled (overlay sees: ${overlayEnabled ?: "unknown"})")
            appendLine("overlay attached: $overlayAttached (workspace has overlay: ${workspaceHasOverlay ?: "unknown"})")
            appendLine("last attach: ${time(lastAttachAt)} $lastAttachReason")
            appendLine("panel built: $panelBuilt, progress: $progress")
            appendLine("last open attempt: ${time(lastOpenAt)}, last fully opened: ${time(lastOpenedAt)}")
            appendLine("last refresh: ${time(lastRefreshAt)} $lastRefreshResult")
            appendLine("stories: $storiesCount, cards: $cardsCount, strip items: $stripCount")
            appendLine("panel recoveries in the last minute: $recoveries")
            appendLine("last error: ${if (lastError.isEmpty()) "none" else "${time(lastErrorAt)} $lastError"}")
        }
    }
}
