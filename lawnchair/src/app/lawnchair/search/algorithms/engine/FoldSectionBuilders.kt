package app.lawnchair.search.algorithms.engine

import android.content.Context
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.search.adapter.SPACE
import app.lawnchair.search.adapter.SearchTargetCompat
import app.lawnchair.search.adapter.SearchTargetFactory
import app.lawnchair.search.algorithms.engine.provider.web.WebSearchProvider
import app.lawnchair.search.fold.FoldSearch
import com.android.launcher3.R

/*
 * Fold Launcher: section builders for the Pixel-style drawer search. The order is set in
 * LawnchairLocalSearchAlgorithm: apps row, shortcuts, settings, contacts, calculator, files,
 * web suggestions, history, then "Search Google for “query”" as the last row.
 */

/** Up to five app icons in one row, then the top app's shortcuts as rows (no duplicate app row). */
data object FoldAppsSectionBuilder : SectionBuilder {
    override fun build(
        context: Context,
        factory: SearchTargetFactory,
        results: List<SearchResult>,
    ): List<SearchTargetCompat> {
        val apps = results.filterIsInstance<SearchResult.App>()
        val shortcuts = results.filterIsInstance<SearchResult.Shortcut>()
        if (apps.isEmpty()) return emptyList()

        val targets = mutableListOf<SearchTargetCompat>()
        targets.addAll(apps.map { factory.createAppSearchTarget(it.data, asRow = false) })
        if (shortcuts.isNotEmpty()) {
            targets.add(factory.createHeaderTarget(SPACE))
            targets.addAll(shortcuts.map { factory.createShortcutTarget(it.data) })
        }
        targets.add(factory.createHeaderTarget(SPACE))
        return targets
    }
}

data object FoldSettingsSectionBuilder : SectionBuilder {
    override fun build(
        context: Context,
        factory: SearchTargetFactory,
        results: List<SearchResult>,
    ): List<SearchTargetCompat> {
        val settings = results.filterIsInstance<SearchResult.Setting>()
            .distinctBy { it.data.id }
            .mapNotNull { factory.createSettingsTarget(it.data) }
        if (settings.isEmpty()) return emptyList()

        val targets = mutableListOf<SearchTargetCompat>()
        targets.add(factory.createHeaderTarget(context.getString(R.string.fold_search_header_settings)))
        targets.addAll(settings)
        targets.add(factory.createHeaderTarget(SPACE))
        return targets
    }
}

data object FoldContactsSectionBuilder : SectionBuilder {
    override fun build(
        context: Context,
        factory: SearchTargetFactory,
        results: List<SearchResult>,
    ): List<SearchTargetCompat> {
        val contacts = results.filterIsInstance<SearchResult.Contact>()
        if (contacts.isEmpty()) return emptyList()

        val targets = mutableListOf<SearchTargetCompat>()
        targets.add(factory.createHeaderTarget(context.getString(R.string.fold_search_header_contacts)))
        targets.addAll(contacts.map { factory.createContactsTarget(it.data) })
        targets.add(factory.createHeaderTarget(SPACE))
        return targets
    }
}

/** Web suggestions; with Google as the provider they open in the Google app when installed. */
data object FoldWebSuggestionsSectionBuilder : SectionBuilder {
    override fun build(
        context: Context,
        factory: SearchTargetFactory,
        results: List<SearchResult>,
    ): List<SearchTargetCompat> {
        val webSuggestions = results.filterIsInstance<SearchResult.WebSuggestion>()
        if (webSuggestions.isEmpty()) return emptyList()

        val targets = mutableListOf<SearchTargetCompat>()
        targets.add(factory.createHeaderTarget(context.getString(R.string.fold_search_header_web)))
        targets.addAll(
            webSuggestions.map {
                val provider = WebSearchProvider.fromString(it.provider)
                factory.createWebSuggestionsTarget(
                    suggestion = it.suggestion,
                    suggestionProvider = it.provider,
                    intentOverride = if (FoldSearch.usesGoogle(provider)) {
                        FoldSearch.googleSearchIntent(context, it.suggestion)
                    } else {
                        null
                    },
                )
            },
        )
        targets.add(factory.createHeaderTarget(SPACE))
        return targets
    }
}

/** The last row: "Search Google for “query”" (Google app, else browser). */
data object FoldWebSearchSectionBuilder : SectionBuilder {
    override fun build(
        context: Context,
        factory: SearchTargetFactory,
        results: List<SearchResult>,
    ): List<SearchTargetCompat> {
        val webSearch = results.filterIsInstance<SearchResult.Action.WebSearch>().firstOrNull()
            ?: return emptyList()
        val provider = PreferenceManager2.getInstance(context).webSuggestionProvider.firstCached()
        val google = FoldSearch.usesGoogle(provider)
        val target = factory.createWebSearchActionTarget(
            query = webSearch.query,
            providerName = webSearch.providerName,
            searchUrl = webSearch.searchUrl,
            providerIconRes = webSearch.providerIconRes,
            tintIcon = webSearch.tintIcon,
            titleOverride = if (google) {
                context.getString(R.string.fold_search_google_for, webSearch.query)
            } else {
                context.getString(R.string.fold_search_provider_for, webSearch.providerName, webSearch.query)
            },
            intentOverride = if (google) FoldSearch.googleSearchIntent(context, webSearch.query) else null,
        )
        return listOf(target, factory.createHeaderTarget(SPACE))
    }
}
