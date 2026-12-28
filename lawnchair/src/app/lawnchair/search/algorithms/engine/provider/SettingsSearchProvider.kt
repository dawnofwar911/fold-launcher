package app.lawnchair.search.algorithms.engine.provider

import android.content.Context
import android.provider.Settings
import android.util.Log
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.search.algorithms.data.SettingInfo
import app.lawnchair.search.algorithms.engine.SearchProvider
import app.lawnchair.search.algorithms.engine.SearchResult
import app.lawnchair.search.fold.FoldSearch
import app.lawnchair.search.fold.FoldSettingsIndex
import java.lang.reflect.Modifier
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext

object SettingsSearchProvider : SearchProvider {

    override val id: String = "settings"

    override fun search(
        context: Context,
        query: String,
    ): Flow<List<SearchResult>> = flow {
        // We get the preference manager instance when needed, using the passed context.
        val prefs = PreferenceManager.getInstance(context)
        val prefs2 = PreferenceManager2.getInstance(context)

        if (query.isBlank() || !prefs.searchResultSettingsEntry.get()) {
            emit(emptyList())
            return@flow
        }

        val maxResults = prefs2.maxSettingsEntryResultCount.firstCached()
        // Fold: Pixel-style search uses the named settings index first; the constant-name
        // matcher below only fills in when the index finds nothing.
        val settingsInfoList = if (FoldSearch.isPixelSearch(context)) {
            val named = withContext(Dispatchers.IO) {
                runCatching { FoldSettingsIndex.search(context, query, maxResults) }
                    .onFailure { Log.e("SettingSearch", "Settings index failed", it) }
                    .getOrDefault(emptyList())
            }
            // Fold: the constant-name fallback matches substrings of names like
            // ACTION_DATE_SETTINGS, so short queries ("t", "tv") pulled in unrelated pages
            if (named.isEmpty() && query.trim().length >= 3) {
                findSettingsByNameAndAction(query.trim(), maxResults)
            } else {
                named
            }
        } else {
            findSettingsByNameAndAction(query, maxResults)
        }

        val searchResults = settingsInfoList.map { settingInfo ->
            SearchResult.Setting(data = settingInfo)
        }
        emit(searchResults)
    }
}

private suspend fun findSettingsByNameAndAction(query: String, max: Int): List<SettingInfo> = try {
    if (query.isBlank() || max <= 0) {
        emptyList()
    } else {
        withContext(
            Dispatchers.IO + CoroutineExceptionHandler { _, e ->
                Log.e("SettingSearch", "Something went wrong ", e)
            },
        ) {
            Settings::class.java.fields
                .asSequence()
                .filter {
                    it.type == String::class.java &&
                        Modifier.isStatic(it.modifiers) &&
                        it.name.startsWith("ACTION_")
                }
                .map { it.name to it.get(null) as String }
                .filter { (name, action) ->
                    name.contains(query, ignoreCase = true) &&
                        !action.contains("REQUEST", ignoreCase = true) &&
                        !name.contains("REQUEST", ignoreCase = true) &&
                        !action.contains("PERMISSION", ignoreCase = true) &&
                        !name.contains("DETAIL", ignoreCase = true) &&
                        !name.contains("REMOTE", ignoreCase = true)
                }
                .map { (name, action) ->
                    val id = name + action
                    val requiresUri = action.contains("URI")
                    SettingInfo(id, name, action, requiresUri)
                }
                .toList().take(max)
        }
    }
} catch (e: Exception) {
    Log.e("SettingSearch", "Something went wrong ", e)
    emptyList()
}
