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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class LawnchairLocalSearchAlgorithm(context: Context) : LawnchairSearchAlgorithm(context) {

    private val appState = LauncherAppState.getInstance(context)

    private val coroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var currentJob: Job? = null
    private var modelRetryJob: Job? = null

    private val appSearchProvider = AppSearchProvider
    private val shortcutSearchProvider = ShortcutSearchProvider
    private val historySearchProvider = HistorySearchProvider

    // Fold: the on-device providers Pixel-style search waits for before it draws a query
    private val localProviders: List<SearchProvider> = listOf(
        SettingsSearchProvider,
        FileSearchProvider,
        ContactsSearchProvider,
    )

    private val searchProviders: List<SearchProvider> = listOf(
        SettingsSearchProvider,
        FileSearchProvider,
        ContactsSearchProvider,
        WebSuggestionProvider,
    )

    // Fold: the query the drawer is showing now, set on the main thread by doSearch and
    // doZeroStateSearch. A result for any other query is dropped instead of drawn.
    @Volatile
    private var latestQuery: String? = null

    override fun doSearch(query: String, callback: SearchCallback<BaseAllAppsAdapter.AdapterItem>) {
        latestQuery = query
        modelRetryJob?.cancel()
        // Fold: cancel the previous query's providers straight away rather than once the model
        // task for this query has run, so nothing from it can land after this keystroke.
        currentJob?.cancel()
        modelRetryJob = appState.model.runWhenModelLoaded(coroutineScope) { apps ->
            // Fold: Pixel-style search builds each query's list in one go, see doPixelSearch
            if (FoldSearch.isPixelSearch(context)) {
                doPixelSearch(query, apps, callback)
                return@runWhenModelLoaded
            }
            val appResults = appSearchProvider.search(context, query, apps)
            val shortcutResults = shortcutSearchProvider.search(context, appResults)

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

                    val allResults =
                        appResults + shortcutResults + (calcResult ?: emptyList()) + nonAppResults + generateActionResults(query)

                    val searchTargets = translateToSearchTargets(allResults)
                    setFirstItemQuickLaunch(searchTargets)
                    val adapterItems = transformSearchResults(searchTargets)
                    withContext(Dispatchers.Main) {
                        if (query != latestQuery) return@withContext
                        callback.onSearchResult(query, ArrayList(adapterItems))
                    }
                }
            }
        }
    }

    /**
     * Fold: Pixel-style search, one complete list per query.
     *
     * The old path drew the apps first and then redrew as each provider answered, so a single
     * keystroke went through several layouts (apps only, then settings, then web) and a slow
     * answer for an earlier query could land on top of a newer one. Here:
     * - keystrokes typed within [PIXEL_DEBOUNCE_MS] of each other skip the heavier providers;
     * - apps, shortcuts, settings, contacts, files and the calculator are gathered first and
     *   published together as one list;
     * - web suggestions join that list if they arrive within [WEB_GRACE_MS], otherwise they are
     *   added once they come, above the last "Search Google" row, without moving what is there;
     * - every publish checks that its query is still the one in the search box.
     */
    private fun doPixelSearch(
        query: String,
        apps: com.android.launcher3.model.AllAppsList,
        callback: SearchCallback<BaseAllAppsAdapter.AdapterItem>,
    ) {
        val appResults = dedupeApps(
            filterShortQuery(query, appSearchProvider.search(context, query, apps)),
        )
        // Top-app shortcuts and App info / Notifications: on a one-letter query only when that
        // letter leaves a single app, so "d" is not followed by a block of Deliveroo rows.
        val strongTopApp = FoldSearch.normalize(query).length >= 2 || appResults.size == 1
        val shortcutResults = if (strongTopApp) {
            shortcutSearchProvider.searchTopApp(context, query, appResults)
        } else {
            emptyList()
        }
        val appSettingResults = if (strongTopApp) foldAppSettings(query, appResults) else emptyList()

        currentJob?.cancel()
        currentJob = coroutineScope.launch {
            delay(PIXEL_DEBOUNCE_MS)
            if (query != latestQuery) return@launch

            val web = async {
                runCatching { WebSuggestionProvider.search(context, query).firstOrNull() }
                    .getOrNull()
                    .orEmpty()
            }
            val local = localProviders.map { provider ->
                async {
                    runCatching {
                        withTimeoutOrNull(LOCAL_PROVIDER_TIMEOUT_MS) {
                            provider.search(context, query).firstOrNull()
                        }
                    }.getOrNull().orEmpty()
                }
            }.awaitAll().flatten()
            val calcResult = runCatching {
                CalculatorSearchProvider.search(context, query).firstOrNull()
            }.getOrNull().orEmpty()

            suspend fun publish(webResults: List<SearchResult>) {
                // Named system settings first, then the top app's own pages
                val (settings, others) = local.partition { it is SearchResult.Setting }
                val allResults = appResults + shortcutResults + settings + appSettingResults +
                    calcResult + others + webResults + generateActionResults(query, pixelSearch = true)
                val searchTargets = translateToSearchTargets(allResults, pixelSearch = true)
                setExactAppQuickLaunch(searchTargets, query, appResults)
                val adapterItems = transformSearchResults(searchTargets)
                withContext(Dispatchers.Main) {
                    if (query != latestQuery) return@withContext
                    callback.onSearchResult(query, ArrayList(adapterItems))
                }
            }

            val earlyWeb = withTimeoutOrNull(WEB_GRACE_MS) { web.await() }
            publish(earlyWeb.orEmpty())
            if (earlyWeb == null) {
                val lateWeb = web.await()
                if (lateWeb.isNotEmpty()) publish(lateWeb)
            }
        }
    }

    /**
     * Fold: on a one-letter query Pixel only offers apps whose name, or a word in it, starts
     * with that letter. The fuzzy matcher's substring/fuzzy hits ("t" in YouTube) are dropped.
     */
    private fun filterShortQuery(query: String, results: List<SearchResult.App>): List<SearchResult.App> {
        if (FoldSearch.normalize(query).length >= 2) return results
        return results.filter { FoldSearch.isWordStartMatch(query, it.data.title) }
    }

    /**
     * Fold: one icon per app name and profile. Two launcher entries with the same label in the
     * same profile showed as two identical icons; the same app in the work profile is kept (it
     * carries the work badge).
     */
    private fun dedupeApps(results: List<SearchResult.App>): List<SearchResult.App> =
        results.distinctBy { FoldSearch.normalize(it.data.title) to it.data.user }

    override fun doZeroStateSearch(callback: SearchCallback<BaseAllAppsAdapter.AdapterItem>) {
        latestQuery = ""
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
        // Fold: a drawer reset clears the query; drop anything still on its way
        if (interruptActiveRequests) latestQuery = null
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

    private companion object {
        /** Fold: a keystroke this soon after the last one skips the heavier providers. */
        const val PIXEL_DEBOUNCE_MS = 70L

        /** Fold: a slow contacts or files query is left out rather than holding the list. */
        const val LOCAL_PROVIDER_TIMEOUT_MS = 400L

        /** Fold: how long the first list waits for web suggestions before drawing without them. */
        const val WEB_GRACE_MS = 220L
    }
}
