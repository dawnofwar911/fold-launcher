package app.lawnchair.ui.preferences.components.search

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences.not
import app.lawnchair.preferences.preferenceManager
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.search.algorithms.LawnchairSearchAlgorithm
import app.lawnchair.search.algorithms.engine.provider.web.CustomWebSearchProvider
import app.lawnchair.ui.preferences.LocalNavController
import app.lawnchair.ui.preferences.components.HiddenAppsInSearchPreference
import app.lawnchair.ui.preferences.components.controls.ListPreference
import app.lawnchair.ui.preferences.components.controls.ListPreferenceEntry
import app.lawnchair.ui.preferences.components.controls.MainSwitchPreference
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.controls.TwoTargetSwitchPreference
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.navigation.SearchProviderPreference
import app.lawnchair.util.FileAccessManager
import com.android.launcher3.R
import com.android.launcher3.pm.UserCache
import com.android.launcher3.util.Executors.MODEL_EXECUTOR
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberPermissionState
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

private fun UserCache.hasPrivateSpace() = userProfiles.any { getUserInfo(it).isPrivate }

@Composable
private fun ASISearchSettings(prefs: PreferenceManager) {
    SwitchPreference(
        adapter = prefs.searchResultShortcuts.getAdapter(),
        label = stringResource(id = R.string.search_pref_result_shortcuts_title),
    )
    SwitchPreference(
        adapter = prefs.searchResultPeople.getAdapter(),
        label = stringResource(id = R.string.search_pref_result_people_title),
    )
    SwitchPreference(
        adapter = prefs.searchResultPixelTips.getAdapter(),
        label = stringResource(id = R.string.search_pref_result_tips_title),
    )
    SwitchPreference(
        adapter = prefs.searchResultSettings.getAdapter(),
        label = stringResource(id = R.string.search_pref_result_settings_title),
    )
}

@Composable
private fun SearchProvider(
    context: Context,
) {
    val searchAlgorithmEntries = remember {
        sequenceOf(
            ListPreferenceEntry(LawnchairSearchAlgorithm.APP_SEARCH) { stringResource(R.string.search_algorithm_app_search) },
            ListPreferenceEntry(LawnchairSearchAlgorithm.LOCAL_SEARCH) { stringResource(R.string.search_algorithm_global_search_on_device) },
            ListPreferenceEntry(LawnchairSearchAlgorithm.ASI_SEARCH) { stringResource(R.string.search_algorithm_global_search_via_asi) },
        ).filter {
            when (it.value) {
                LawnchairSearchAlgorithm.ASI_SEARCH -> LawnchairSearchAlgorithm.isASISearchEnabled(
                    context,
                )

                else -> true
            }
        }.toList()
    }

    ListPreference(
        adapter = preferenceManager2().searchAlgorithm.getAdapter(),
        entries = searchAlgorithmEntries,
        label = stringResource(R.string.app_search_algorithm),
    )
}

// ---- Origami: the rows of Search and Search › Results, one control each ----

/** Whether the device has a private space (its apps can be hidden from search). */
@Composable
internal fun rememberHasPrivateSpace(): Boolean {
    val context = LocalContext.current
    val hasPrivateSpace by produceState(initialValue = false) {
        val userCache = UserCache.INSTANCE.get(context)
        value = withContext(MODEL_EXECUTOR.asCoroutineDispatcher()) { userCache.hasPrivateSpace() }
    }
    return hasPrivateSpace
}

/** Search algorithm (apps only / on device / via ASI). */
@Composable
internal fun SearchAlgorithmPreference() {
    SearchProvider(context = LocalContext.current)
}

/** Apps & shortcuts: switch + its detail page (max count). Not shown with ASI search. */
@Composable
internal fun AppsSearchResultPreference() {
    val prefs = preferenceManager()
    val navController = LocalNavController.current
    val searchAlgorithm = preferenceManager2().searchAlgorithm.getAdapter().state.value
    if (searchAlgorithm == LawnchairSearchAlgorithm.ASI_SEARCH) return
    val canDisable = searchAlgorithm != LawnchairSearchAlgorithm.APP_SEARCH
    val adapter = prefs.searchResultApps.getAdapter()
    TwoTargetSwitchPreference(
        checked = if (canDisable) adapter.state.value else true,
        onCheckedChange = if (canDisable) adapter::onChange else ({}),
        enabled = canDisable,
        label = stringResource(R.string.search_pref_result_apps_and_shortcuts_title),
        onClick = { navController.navigate(SearchProviderPreference(SearchProviderId.APPS)) },
    )
}

/** Shortcuts, people, tips and settings from system search (ASI only). */
@Composable
internal fun AsiSearchResultPreferences() {
    ASISearchSettings(preferenceManager())
}

@OptIn(ExperimentalPermissionsApi::class)
@Composable
internal fun PeopleSearchResultPreference() {
    val prefs = preferenceManager()
    val navController = LocalNavController.current
    val peopleAdapter = prefs.searchResultPeople.getAdapter()
    val peopleEnabled = rememberPermissionState(android.Manifest.permission.READ_CONTACTS).status.isGranted
    TwoTargetSwitchPreference(
        checked = peopleEnabled && peopleAdapter.state.value,
        onCheckedChange = peopleAdapter::onChange,
        switchEnabled = peopleEnabled,
        label = stringResource(id = R.string.search_pref_result_people_title),
        description = stringResource(id = R.string.search_pref_result_contacts_description),
        onClick = { navController.navigate(SearchProviderPreference(SearchProviderId.CONTACTS)) },
    )
}

@Composable
internal fun FilesSearchResultPreference() {
    val prefs = preferenceManager()
    val context = LocalContext.current
    val navController = LocalNavController.current
    val filesAdapter = prefs.searchResultFilesToggle.getAdapter()
    val filesEnabled = remember { FileAccessManager.getInstance(context) }.hasAnyPermission.collectAsStateWithLifecycle().value
    TwoTargetSwitchPreference(
        checked = filesEnabled && filesAdapter.state.value,
        onCheckedChange = filesAdapter::onChange,
        switchEnabled = filesEnabled,
        label = stringResource(R.string.search_pref_result_files_title),
        description = stringResource(R.string.search_pref_result_files_description),
        onClick = { navController.navigate(SearchProviderPreference(SearchProviderId.FILES)) },
    )
}

@Composable
internal fun SettingsSearchResultPreference() {
    val navController = LocalNavController.current
    TwoTargetSwitchPreference(
        adapter = preferenceManager().searchResultSettingsEntry.getAdapter(),
        label = stringResource(id = R.string.search_pref_result_settings_title),
        onClick = { navController.navigate(SearchProviderPreference(SearchProviderId.SETTINGS)) },
    )
}

@Composable
internal fun CalculatorSearchResultPreference() {
    SwitchPreference(
        adapter = preferenceManager().searchResultCalculator.getAdapter(),
        label = stringResource(R.string.all_apps_search_result_calculator),
    )
}

@Composable
internal fun RecentSearchesResultPreference() {
    val navController = LocalNavController.current
    TwoTargetSwitchPreference(
        adapter = preferenceManager().searchResulRecentSuggestion.getAdapter(),
        label = stringResource(id = R.string.search_pref_result_history_title),
        onClick = { navController.navigate(SearchProviderPreference(SearchProviderId.HISTORY)) },
    )
}

@Composable
internal fun WebSuggestionsResultPreference() {
    val navController = LocalNavController.current
    val prefs2 = preferenceManager2()
    val webSuggestionProvider = stringResource(prefs2.webSuggestionProvider.getAdapter().state.value.label)
    TwoTargetSwitchPreference(
        adapter = preferenceManager().searchResultStartPageSuggestion.getAdapter(),
        label = stringResource(id = R.string.search_pref_result_web_title),
        description = if (webSuggestionProvider == stringResource(CustomWebSearchProvider.label)) {
            webSuggestionProvider
        } else {
            stringResource(id = R.string.search_pref_result_web_provider_description, webSuggestionProvider)
        },
        onClick = { navController.navigate(SearchProviderPreference(SearchProviderId.WEB)) },
    )
}
