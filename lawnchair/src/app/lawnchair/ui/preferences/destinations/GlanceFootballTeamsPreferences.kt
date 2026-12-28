package app.lawnchair.ui.preferences.destinations

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SportsSoccer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.smartspace.glance.GlanceFootballTeams
import app.lawnchair.smartspace.glance.GlanceNet
import app.lawnchair.ui.preferences.LocalIsExpandedScreen
import app.lawnchair.ui.preferences.components.layout.PreferenceGroupItem
import app.lawnchair.ui.preferences.components.layout.PreferenceLazyColumn
import app.lawnchair.ui.preferences.components.layout.PreferenceScaffold
import app.lawnchair.ui.preferences.components.layout.PreferenceTemplate
import app.lawnchair.ui.preferences.components.layout.preferenceGroupItems
import coil.compose.SubcomposeAsyncImage
import com.android.launcher3.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Fold Launcher: pick the football teams At a Glance follows. Your teams sit at the top (order is
 * priority; move with the arrows, rename the card's short name, remove); below, a search over
 * ESPN (debounced) and, when the search is empty or ESPN's search is down, browsing by league.
 * Every network call is caught: failures show a retry, never a crash.
 */
@Composable
fun GlanceFootballTeamsPreferences(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val prefs = preferenceManager2()
    val teamsAdapter = prefs.smartspaceFootballTeams.getAdapter()
    val legacyId by prefs.smartspaceFootballTeamId.getAdapter()
    val legacyLeague by prefs.smartspaceFootballLeague.getAdapter()
    val json by teamsAdapter.state
    val teams = remember(json, legacyId, legacyLeague) { GlanceFootballTeams.decode(json, legacyId, legacyLeague) }
    val scope = rememberCoroutineScope()

    fun save(list: List<GlanceFootballTeams.Team>) = teamsAdapter.onChange(GlanceFootballTeams.encode(list))

    fun current() = GlanceFootballTeams.decode(teamsAdapter.state.value, legacyId, legacyLeague)

    /** Fills in ESPN's short name ("Spurs") and crest for a team added from search or migrated. */
    fun backfill(espnId: String) {
        scope.launch {
            val info = try {
                GlanceFootballTeams.parseTeamInfo(GlanceNet.get(context, GlanceFootballTeams.teamUrl(espnId), DAY_MS))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            } ?: return@launch
            val list = current()
            if (list.none { it.espnId == espnId }) return@launch
            save(
                list.map { t ->
                    if (t.espnId != espnId) {
                        t
                    } else {
                        t.copy(
                            name = if (t.name.startsWith("ESPN team ")) info.name else t.name,
                            shortName = t.shortName.ifBlank { info.shortName },
                            logoUrl = t.logoUrl ?: info.logoUrl,
                            national = t.national || info.national,
                        )
                    }
                },
            )
        }
    }

    // A team migrated from the old id setting has no name yet.
    LaunchedEffect(teams.map { it.espnId }) {
        teams.filter { it.name.startsWith("ESPN team ") || it.logoUrl == null }.forEach { backfill(it.espnId) }
    }

    var query by rememberSaveable { mutableStateOf("") }
    var league by rememberSaveable { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<PickerResult>(PickerResult.Idle) }
    var editing by remember { mutableStateOf<GlanceFootballTeams.Team?>(null) }

    LaunchedEffect(query, league, retry) {
        val q = query.trim()
        if (q.length < 2 && league == null) {
            result = PickerResult.Idle
            return@LaunchedEffect
        }
        if (q.length >= 2) delay(SEARCH_DEBOUNCE_MS)
        result = PickerResult.Loading
        result = try {
            PickerResult.Done(if (q.length >= 2) search(context, q) else browse(context, league!!))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PickerResult.Failed
        }
    }

    PreferenceScaffold(
        label = stringResource(id = R.string.glance_football_teams),
        modifier = modifier,
        isExpandedScreen = LocalIsExpandedScreen.current,
    ) { padding ->
        PreferenceLazyColumn(padding) {
            if (teams.isEmpty()) {
                item {
                    PreferenceGroupItem {
                        PreferenceTemplate(title = { Text(stringResource(id = R.string.glance_football_no_teams)) })
                    }
                }
            } else {
                preferenceGroupItems(
                    items = teams,
                    isFirstChild = true,
                    heading = { stringResource(id = R.string.glance_football_your_teams) },
                    key = { _, team -> "tracked-${team.espnId}" },
                ) { index, team ->
                    TrackedTeamRow(
                        team = team,
                        canMoveUp = index > 0,
                        canMoveDown = index < teams.lastIndex,
                        onMove = { delta ->
                            val list = teams.toMutableList()
                            val to = (index + delta).coerceIn(0, list.lastIndex)
                            list.add(to, list.removeAt(index))
                            save(list)
                        },
                        onEdit = { editing = team },
                        onRemove = { save(teams.filterNot { it.espnId == team.espnId }) },
                    )
                }
            }

            item {
                PreferenceGroupItem(modifier = Modifier.padding(top = 16.dp)) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it.take(60) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        singleLine = true,
                        label = { Text(stringResource(id = R.string.glance_football_search)) },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                IconButton(onClick = { query = "" }) {
                                    Icon(Icons.Rounded.Clear, contentDescription = stringResource(id = R.string.glance_football_clear))
                                }
                            }
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { retry++ }),
                    )
                }
            }

            if (query.trim().length < 2) {
                item {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text(
                            text = stringResource(id = R.string.glance_football_browse),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(bottom = 4.dp),
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GlanceFootballTeams.BROWSE_LEAGUES.forEach { (slug, label) ->
                                FilterChip(
                                    selected = league == slug,
                                    onClick = { league = if (league == slug) null else slug },
                                    label = { Text(label) },
                                )
                            }
                        }
                    }
                }
            }

            when (val r = result) {
                PickerResult.Idle -> Unit
                PickerResult.Loading -> item {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
                PickerResult.Failed -> item {
                    PreferenceGroupItem(modifier = Modifier.padding(top = 8.dp)) {
                        PreferenceTemplate(
                            title = { Text(stringResource(id = R.string.glance_football_error)) },
                            endWidget = {
                                TextButton(onClick = { retry++ }) {
                                    Text(stringResource(id = R.string.glance_football_retry))
                                }
                            },
                        )
                    }
                }
                is PickerResult.Done -> if (r.teams.isEmpty()) {
                    item {
                        PreferenceGroupItem(modifier = Modifier.padding(top = 8.dp)) {
                            PreferenceTemplate(title = { Text(stringResource(id = R.string.glance_football_no_results)) })
                        }
                    }
                } else {
                    preferenceGroupItems(
                        items = r.teams,
                        isFirstChild = false,
                        key = { _, team -> "result-${team.espnId}" },
                    ) { _, team ->
                        val tracked = teams.any { it.espnId == team.espnId }
                        val full = teams.size >= GlanceFootballTeams.MAX_TEAMS
                        PreferenceTemplate(
                            title = { Text(team.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            description = subtitleOf(team)?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
                            startWidget = { Crest(team.logoUrl) },
                            endWidget = {
                                Icon(
                                    if (tracked) Icons.Rounded.Check else Icons.Rounded.Add,
                                    contentDescription = stringResource(
                                        id = if (tracked) R.string.glance_football_added else R.string.glance_football_add,
                                    ),
                                )
                            },
                            enabled = tracked || !full,
                            onClick = {
                                if (!tracked && !full) {
                                    save(current() + team.copy(subtitle = null))
                                    if (team.shortName.isBlank()) backfill(team.espnId)
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    editing?.let { team ->
        ShortNameDialog(
            team = team,
            onDismiss = { editing = null },
            onSave = { name ->
                save(current().map { if (it.espnId == team.espnId) it.copy(shortName = name.trim().take(24)) else it })
                editing = null
            },
        )
    }
}

private sealed interface PickerResult {
    data object Idle : PickerResult
    data object Loading : PickerResult
    data object Failed : PickerResult
    data class Done(val teams: List<GlanceFootballTeams.Team>) : PickerResult
}

/** ESPN's web search first, then its common search; both fail = error (the league chips still work). */
private suspend fun search(context: android.content.Context, query: String): List<GlanceFootballTeams.Team> {
    val first = try {
        GlanceFootballTeams.parseSearchV2(GlanceNet.get(context, GlanceFootballTeams.searchUrlV2(query), SEARCH_MAX_AGE_MS))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
    if (!first.isNullOrEmpty()) return first
    return GlanceFootballTeams.parseSearchV3(GlanceNet.get(context, GlanceFootballTeams.searchUrlV3(query), SEARCH_MAX_AGE_MS))
}

private suspend fun browse(context: android.content.Context, slug: String): List<GlanceFootballTeams.Team> =
    GlanceFootballTeams.parseLeagueTeams(GlanceNet.get(context, GlanceFootballTeams.leagueTeamsUrl(slug), DAY_MS), slug)

@Composable
private fun subtitleOf(team: GlanceFootballTeams.Team): String? {
    val national = stringResource(id = R.string.glance_football_national)
    return when {
        team.subtitle != null && team.national && !team.subtitle.contains("team", ignoreCase = true) -> "$national · ${team.subtitle}"
        team.subtitle != null -> team.subtitle
        team.national -> national
        else -> null
    }
}

@Composable
private fun TrackedTeamRow(
    team: GlanceFootballTeams.Team,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMove: (Int) -> Unit,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
) {
    val type = stringResource(id = if (team.national) R.string.glance_football_national else R.string.glance_football_club)
    PreferenceTemplate(
        title = { Text(team.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        description = {
            Text(
                stringResource(id = R.string.glance_football_card_name, team.shortName.ifBlank { team.name }, type),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        startWidget = { Crest(team.logoUrl) },
        endWidget = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { onMove(-1) }, enabled = canMoveUp) {
                    Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = stringResource(id = R.string.glance_football_move_up))
                }
                IconButton(onClick = { onMove(1) }, enabled = canMoveDown) {
                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = stringResource(id = R.string.glance_football_move_down))
                }
                IconButton(onClick = onEdit) {
                    Icon(Icons.Rounded.Edit, contentDescription = stringResource(id = R.string.glance_football_edit_short_name))
                }
                IconButton(onClick = onRemove) {
                    Icon(Icons.Rounded.Delete, contentDescription = stringResource(id = R.string.glance_football_remove))
                }
            }
        },
    )
}

@Composable
private fun Crest(url: String?) {
    val placeholder = @Composable {
        Icon(
            Icons.Rounded.SportsSoccer,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (url == null) {
        Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) { placeholder() }
        return
    }
    SubcomposeAsyncImage(
        model = url,
        contentDescription = null,
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        loading = { Box(contentAlignment = Alignment.Center) { placeholder() } },
        error = { Box(contentAlignment = Alignment.Center) { placeholder() } },
    )
}

@Composable
private fun ShortNameDialog(
    team: GlanceFootballTeams.Team,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var text by rememberSaveable(team.espnId) { mutableStateOf(team.shortName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(team.name) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(24) },
                singleLine = true,
                label = { Text(stringResource(id = R.string.glance_football_short_name)) },
                placeholder = { Text(team.name) },
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(text) }) { Text(stringResource(id = android.R.string.ok)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(id = android.R.string.cancel)) }
        },
    )
}

private const val SEARCH_DEBOUNCE_MS = 400L
private const val SEARCH_MAX_AGE_MS = 10 * 60_000L
private const val DAY_MS = 24 * 60 * 60_000L
