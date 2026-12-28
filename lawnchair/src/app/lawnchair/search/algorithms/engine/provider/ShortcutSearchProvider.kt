package app.lawnchair.search.algorithms.engine.provider

import android.content.Context
import android.content.pm.ShortcutInfo
import app.lawnchair.launcher
import app.lawnchair.search.algorithms.engine.SearchResult
import app.lawnchair.util.isDefaultLauncher
import com.android.launcher3.model.data.AppInfo
import com.android.launcher3.popup.PopupPopulator
import com.android.launcher3.shortcuts.ShortcutRequest

object ShortcutSearchProvider {
    fun search(context: Context, appResults: List<SearchResult.App>): List<SearchResult.Shortcut> {
        if (appResults.size == 1 && context.isDefaultLauncher()) {
            val singleApp = appResults.first().data
            val shortcuts = getShortcuts(singleApp, context)
            return shortcuts.map { SearchResult.Shortcut(data = it) }
        }
        return emptyList()
    }

    /**
     * Fold: Pixel-style search shows the top app's shortcuts whenever the top app is a strong
     * match (exact or prefix), not only when it is the single match.
     */
    fun searchTopApp(context: Context, query: String, appResults: List<SearchResult.App>, max: Int = 4): List<SearchResult.Shortcut> {
        val top = appResults.firstOrNull()?.data ?: return emptyList()
        if (!context.isDefaultLauncher()) return emptyList()
        if (appResults.size != 1 && !app.lawnchair.search.fold.FoldSearch.isPrefixMatch(query, top.title)) return emptyList()
        return runCatching { getShortcuts(top, context) }
            .getOrDefault(emptyList())
            .take(max)
            .map { SearchResult.Shortcut(data = it) }
    }

    private fun getShortcuts(app: AppInfo, context: Context): List<ShortcutInfo> {
        val shortcuts = ShortcutRequest(context.launcher, app.user)
            .withContainer(app.targetComponent)
            .query(ShortcutRequest.PUBLISHED)
        return PopupPopulator.sortAndFilterShortcuts(shortcuts)
    }
}
