package app.lawnchair.search.algorithms

import android.content.Context
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.search.adapter.SearchLinksTarget
import app.lawnchair.search.adapter.SearchTargetCompat
import app.lawnchair.search.adapter.SearchTargetFactory
import app.lawnchair.search.algorithms.engine.ActionsSectionBuilder
import app.lawnchair.search.algorithms.engine.AppsAndShortcutsSectionBuilder
import app.lawnchair.search.algorithms.engine.CalculationSectionBuilder
import app.lawnchair.search.algorithms.engine.ContactsSectionBuilder
import app.lawnchair.search.algorithms.engine.EmptyStateSectionBuilder
import app.lawnchair.search.algorithms.engine.FilesSectionBuilder
import app.lawnchair.search.algorithms.engine.FoldAppsSectionBuilder
import app.lawnchair.search.algorithms.engine.FoldContactsSectionBuilder
import app.lawnchair.search.algorithms.engine.FoldSettingsSectionBuilder
import app.lawnchair.search.algorithms.engine.FoldWebSearchSectionBuilder
import app.lawnchair.search.algorithms.engine.FoldWebSuggestionsSectionBuilder
import app.lawnchair.search.algorithms.engine.HistorySectionBuilder
import app.lawnchair.search.algorithms.engine.SearchProvider
import app.lawnchair.search.algorithms.engine.SearchResult
import app.lawnchair.search.algorithms.engine.SearchSettingsSectionBuilder
import app.lawnchair.search.algorithms.engine.SectionBuilder
import app.lawnchair.search.algorithms.engine.SettingsSectionBuilder
import app.lawnchair.search.algorithms.engine.WebSuggestionsSectionBuilder
import app.lawnchair.search.algorithms.engine.provider.CalculatorSearchProvider
import app.lawnchair.search.algorithms.engine.provider.ContactsSearchProvider
import app.lawnchair.search.algorithms.engine.provider.FileSearchProvider
import app.lawnchair.search.algorithms.engine.provider.HistorySearchProvider
import app.lawnchair.search.algorithms.engine.provider.SettingsSearchProvider
import app.lawnchair.search.algorithms.engine.provider.ShortcutSearchProvider
import app.lawnchair.search.algorithms.engine.provider.apps.AppSearchProvider
import app.lawnchair.search.algorithms.engine.provider.web.CustomWebSearchProvider
import app.lawnchair.search.algorithms.engine.provider.web.WebSuggestionProvider
import app.lawnchair.allapps.views.SearchResultView.Companion.EXTRA_QUICK_LAUNCH
import app.lawnchair.search.fold.FoldSearch
import app.lawnchair.search.fold.FoldSettingsIndex
import com.android.launcher3.LauncherAppState
import com.android.launcher3.R
import com.android.launcher3.allapps.BaseAllAppsAdapter
import com.android.launcher3.search.SearchCallback
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LawnchairLocalSearchAlgorithm(context: Context) : LawnchairSearchAlgorithm(context) {

    private val appState = LauncherAppState.getInstance(context)

    private val coroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var currentJob: Job? = null
    private var modelRetryJob: Job? = null

    private val appSearchProvider = AppSearchProvider
    private val shortcutSearchProvider = ShortcutSearchProvider
    private val historySearchProvider = HistorySearchProvider

    private val searchProviders: List<SearchProvider> = listOf(
        SettingsSearchProvider,
        FileSearchProvider,
        ContactsSearchProvider,
        WebSuggestionProvider,
    )

    override fun doSearch(query: String, callback: SearchCallback<BaseAllAppsAdapter.AdapterItem>) {
        modelRetryJob?.cancel()
        modelRetryJob = appState.model.runWhenModelLoaded(coroutineScope) { apps ->
            val appResults = appSearchProvider.search(context, query, apps)
            // Fold: Pixel-style search shows the top app's shortcuts for any strong match, and
            // App info / App notifications for it under Settings.
            val pixelSearch = FoldSearch.isPixelSearch(context)
            val shortcutResults = if (pixelSearch) {
                shortcutSearchProvider.searchTopApp(context, query, appResults)
            } else {
                shortcutSearchProvider.search(context, appResults)
            }
            val appSettingResults = if (pixelSearch) foldAppSettings(query, appResults) else emptyList()

            currentJob?.cancel()
            currentJob = coroutineScope.launch {
                // Each provider flow starts by emitting an empty list so that combine() can
                // produce a first value without waiting for the slowest provider (e.g. web
                // suggestions blocked on a network roundtrip, or contacts/files with no
                // timeout). App and shortcut matches are computed synchronously above, so this
                // lets them appear immediately and then be augmented as providers complete.
                // See issue #7325 (symptom 1: results gated behind the slowest provider).
                val nonAppProvidersFlow = combine(
                    searchProviders.map { provider ->
                        provider.search(context, query).onStart { emit(emptyList()) }
                    },
                ) { resultsArray ->
                    resultsArray.toList().flatten()
                }

                nonAppProvidersFlow.collect { nonAppResults ->
                    val calcResult = CalculatorSearchProvider.search(context, query)
                        .firstOrNull()

                    val allResults = if (pixelSearch) {
                        // Named system settings first, then the top app's own pages
                        val (settings, others) = nonAppResults.partition { it is SearchResult.Setting }
                        appResults + shortcutResults + settings + appSettingResults + (calcResult ?: emptyList()) + others +
                            generateActionResults(query, pixelSearch = true)
                    } else {
                        appResults + shortcutResults + (calcResult ?: emptyList()) + nonAppResults + generateActionResults(query)
                    }

                    val searchTargets = translateToSearchTargets(allResults, pixelSearch)
                    if (pixelSearch) {
                        setExactAppQuickLaunch(searchTargets, query, appResults)
                    } else {
                        setFirstItemQuickLaunch(searchTargets)
                    }
                    val adapterItems = transformSearchResults(searchTargets)
                    withContext(Dispatchers.Main) {
                        callback.onSearchResult(query, ArrayList(adapterItems))
                    }
                }
            }
        }
    }

    override fun doZeroStateSearch(callback: SearchCallback<BaseAllAppsAdapter.AdapterItem>) {
        modelRetryJob?.cancel()
        currentJob?.cancel()

        val prefs = PreferenceManager.getInstance(context)
        val historyEnabled = prefs.searchResulRecentSuggestion.get()

        if (!historyEnabled) {
            callback.clearSearchResult()
        } else {
            currentJob = coroutineScope.launch {
                val prefs2 = PreferenceManager2.getInstance(context)
                val maxHistory = prefs2.maxRecentResultCount.firstCached()

                val historyResults = historySearchProvider.getRecentKeywords(context, maxHistory)

                // Fold: with Pixel-style search an empty query shows the predicted apps and the
                // A-Z grid, not a "no recent searches" card
                if (historyResults.isEmpty() && FoldSearch.isPixelSearch(context)) {
                    withContext(Dispatchers.Main) { callback.clearSearchResult() }
                    return@launch
                }
                val resultsToTranslate = if (historyResults.isNotEmpty()) {
                    historyResults + listOf(SearchResult.Action.SearchSettings)
                } else {
                    listOf(
                        SearchResult.Action.EmptyState(
                            titleRes = R.string.search_empty_state_title,
                            subtitleRes = R.string.search_empty_state_no_history_subtitle,
                        ),
                        SearchResult.Action.SearchSettings,
                    )
                }

                val searchTargets = translateToSearchTargets(resultsToTranslate)
                val adapterItems = transformSearchResults(searchTargets)
                withContext(Dispatchers.Main) {
                    callback.onSearchResult("", ArrayList(adapterItems))
                }
            }
        }
    }

    override fun cancel(interruptActiveRequests: Boolean) {
        modelRetryJob?.cancel()
        currentJob?.cancel()
    }

    /** Fold: App info / App notifications for the top app when it is a strong match. */
    private fun foldAppSettings(query: String, appResults: List<SearchResult.App>): List<SearchResult.Setting> {
        val prefs = PreferenceManager.getInstance(context)
        if (!prefs.searchResultSettingsEntry.get()) return emptyList()
        val top = appResults.firstOrNull()?.data ?: return emptyList()
        if (appResults.size != 1 && !FoldSearch.isPrefixMatch(query, top.title)) return emptyList()
        return runCatching { FoldSettingsIndex.appPages(context, top) }
            .getOrDefault(emptyList())
            .map { SearchResult.Setting(it) }
    }

    /**
     * Fold: Pixel's Enter rule. Only an exact app-name match is marked for quick launch; with
     * none, Enter falls through to a Google search (see AllAppsSearchInput).
     */
    private fun setExactAppQuickLaunch(
        searchTargets: List<SearchTargetCompat>,
        query: String,
        appResults: List<SearchResult.App>,
    ) {
        val exact = appResults.firstOrNull { FoldSearch.isExactMatch(query, it.data.title) }?.data ?: return
        val key = exact.componentName ?: return
        searchTargets.firstOrNull {
            it.resultType == SearchTargetCompat.RESULT_TYPE_APPLICATION &&
                it.packageName == key.packageName &&
                it.extras.getString("class") == key.className &&
                it.userHandle == exact.user
        }?.extras?.putBoolean(EXTRA_QUICK_LAUNCH, true)
    }

    private fun generateActionResults(query: String, pixelSearch: Boolean = false): List<SearchResult.Action> {
        val actions = mutableListOf<SearchResult.Action>()
        val prefs = PreferenceManager.getInstance(context)
        val prefs2 = PreferenceManager2.getInstance(context)

        if (prefs.searchResultStartPageSuggestion.get()) {
            val provider = prefs2.webSuggestionProvider.firstCached()
            val webProvider = provider.configure(context)

            val providerName = if (webProvider is CustomWebSearchProvider) {
                webProvider.getDisplayName()
            } else {
                context.getString(webProvider.label)
            }

            actions.add(
                SearchResult.Action.WebSearch(
                    query = query,
                    providerName = providerName,
                    searchUrl = webProvider.getSearchUrl(query),
                    providerIconRes = webProvider.iconRes,
                    tintIcon = webProvider is CustomWebSearchProvider,
                ),
            )
        }

        if (pixelSearch) {
            // Fold: Pixel-style search ends on "Search Google for “query”", even when web
            // suggestions are switched off
            if (actions.isEmpty()) {
                val webProvider = prefs2.webSuggestionProvider.firstCached().configure(context)
                actions.add(
                    SearchResult.Action.WebSearch(
                        query = query,
                        providerName = if (webProvider is CustomWebSearchProvider) {
                            webProvider.getDisplayName()
                        } else {
                            context.getString(webProvider.label)
                        },
                        searchUrl = webProvider.getSearchUrl(query),
                        providerIconRes = webProvider.iconRes,
                        tintIcon = webProvider is CustomWebSearchProvider,
                    ),
                )
            }
            return actions
        }

        if (SearchLinksTarget.resolveMarketSearchActivity(context) != null) {
            actions.add(SearchResult.Action.MarketSearch(query = query))
        }

        actions.add(SearchResult.Action.SearchSettings)

        return actions
    }

    private val sectionBuilders: List<SectionBuilder> = listOf(
        AppsAndShortcutsSectionBuilder,
        CalculationSectionBuilder,
        WebSuggestionsSectionBuilder,
        ContactsSectionBuilder,
        FilesSectionBuilder,
        SettingsSectionBuilder,
        HistorySectionBuilder,
        ActionsSectionBuilder,
        EmptyStateSectionBuilder,
        SearchSettingsSectionBuilder,
    )

    // Fold: Pixel-style order. Apps row, shortcuts, settings, contacts, calculator, files, web
    // suggestions, history, then "Search Google for “query”" last.
    private val foldSectionBuilders: List<SectionBuilder> = listOf(
        FoldAppsSectionBuilder,
        FoldSettingsSectionBuilder,
        FoldContactsSectionBuilder,
        CalculationSectionBuilder,
        FilesSectionBuilder,
        FoldWebSuggestionsSectionBuilder,
        HistorySectionBuilder,
        FoldWebSearchSectionBuilder,
        EmptyStateSectionBuilder,
    )

    private fun translateToSearchTargets(
        results: List<SearchResult>,
        pixelSearch: Boolean = false,
    ): List<SearchTargetCompat> {
        val factory = SearchTargetFactory(context)
        val builders = if (pixelSearch) foldSectionBuilders else sectionBuilders

        // The new function is just a flatMap. It's declarative and beautiful.
        return builders.flatMap { builder ->
            builder.build(context, factory, results)
        }
    }
}
