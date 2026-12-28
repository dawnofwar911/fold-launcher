package app.lawnchair.ui.preferences.destinations

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.smartspace.glance.GlanceFootballTeams
import app.lawnchair.smartspace.glance.GlanceWarnings
import app.lawnchair.smartspace.glance.OctopusCredentials
import app.lawnchair.smartspace.provider.WeatherWarningProvider
import app.lawnchair.ui.preferences.LocalNavController
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.components.controls.ListPreference
import app.lawnchair.ui.preferences.components.controls.ListPreferenceEntry
import app.lawnchair.ui.preferences.components.controls.SliderPreference
import app.lawnchair.ui.preferences.components.controls.TextPreference
import app.lawnchair.ui.preferences.components.layout.ExpandAndShrink
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.navigation.SmartspaceFootballTeams
import com.android.launcher3.R

/**
 * Fold Launcher: settings for the network-backed Glance sources: which football team, the
 * Octopus Energy API key / account number / price thresholds, and the Met Office region.
 * Each part shows only while its source is on.
 */
@Composable
fun GlanceSources2Preferences(
    modifier: Modifier = Modifier,
) {
    val prefs = preferenceManager2()
    val football by prefs.smartspaceFootball.getAdapter()
    val octopus by prefs.smartspaceOctopus.getAdapter()
    val warnings by prefs.smartspaceWeatherWarnings.getAdapter()
    if (!football && !octopus && !warnings) return

    PreferenceGroup(
        heading = stringResource(id = R.string.glance_sources2_heading),
        modifier = modifier.padding(top = 8.dp),
    ) {
        ExpandAndShrink(visible = football) {
            FootballTeamsPreference()
        }
        ExpandAndShrink(visible = octopus) {
            OctopusPreferences()
        }
        ExpandAndShrink(visible = warnings) {
            WeatherWarningRegionPreference()
        }
    }
}

/** "Football teams: Spurs, England", opening the team picker. */
@Composable
private fun FootballTeamsPreference() {
    val prefs = preferenceManager2()
    val navController = LocalNavController.current
    val json by prefs.smartspaceFootballTeams.getAdapter()
    val legacyId by prefs.smartspaceFootballTeamId.getAdapter()
    val legacyLeague by prefs.smartspaceFootballLeague.getAdapter()
    val teams = remember(json, legacyId, legacyLeague) { GlanceFootballTeams.decode(json, legacyId, legacyLeague) }
    ClickablePreference(
        label = stringResource(id = R.string.glance_football_teams),
        subtitle = teams.joinToString { it.label }.ifEmpty { stringResource(id = R.string.glance_football_teams_none) },
    ) {
        navController.navigate(SmartspaceFootballTeams)
    }
}

@Composable
private fun OctopusPreferences() {
    val context = LocalContext.current
    val prefs = preferenceManager2()
    val credentials = remember { OctopusCredentials.get(context) }
    val config by credentials.config.collectAsState()
    val notSet = stringResource(id = R.string.glance_octopus_not_set)
    Column {
        // The key is never put back in the field or shown whole.
        val masked = config?.apiKey?.takeIf { it.isNotEmpty() }?.let { credentials.maskedKey() }
        TextPreference(
            value = "",
            onChange = { credentials.save(apiKey = it, account = null) },
            label = stringResource(id = R.string.glance_octopus_api_key),
            description = { masked ?: notSet },
        )
        TextPreference(
            value = config?.account.orEmpty(),
            onChange = { credentials.save(apiKey = null, account = it) },
            label = stringResource(id = R.string.glance_octopus_account),
            description = { value -> value.ifBlank { notSet } },
        )
        SliderPreference(
            label = stringResource(id = R.string.glance_octopus_cheap_threshold),
            adapter = prefs.smartspaceOctopusCheapPence.getAdapter(),
            valueRange = 0f..30f,
            step = 0.5f,
            showUnit = "p",
        )
        SliderPreference(
            label = stringResource(id = R.string.glance_octopus_peak_threshold),
            adapter = prefs.smartspaceOctopusPeakPence.getAdapter(),
            valueRange = 15f..60f,
            step = 1f,
            showUnit = "p",
        )
        if (config != null) {
            ClickablePreference(
                label = stringResource(id = R.string.glance_octopus_forget),
                confirmationText = stringResource(id = R.string.glance_octopus_forget_confirm),
            ) {
                credentials.clear()
            }
        }
    }
}

@Composable
private fun WeatherWarningRegionPreference() {
    val entries = remember {
        listOf(
            ListPreferenceEntry(
                value = GlanceWarnings.REGION_AUTO,
                description = { stringResource(id = R.string.metoffice_region_auto_description) },
            ) { stringResource(id = R.string.metoffice_region_auto) },
        ) + GlanceWarnings.Region.values().map { region ->
            ListPreferenceEntry(region.code) { stringResource(id = WeatherWarningProvider.regionName(region)) }
        }
    }
    ListPreference(
        adapter = preferenceManager2().smartspaceWeatherWarningRegion.getAdapter(),
        entries = entries,
        label = stringResource(id = R.string.metoffice_region),
    )
}
