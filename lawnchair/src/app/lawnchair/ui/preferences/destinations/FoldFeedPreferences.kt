package app.lawnchair.ui.preferences.destinations

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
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
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.State
import androidx.compose.runtime.rememberUpdatedState
import app.lawnchair.preferences.PreferenceAdapter
import app.lawnchair.ui.preferences.components.controls.SliderPreference
import app.lawnchair.ui.theme.isSelectedThemeDark
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lawnchair.feed.FeedDefaults
import app.lawnchair.feed.FeedParser
import app.lawnchair.feed.FeedRepository
import app.lawnchair.feed.FeedSource
import app.lawnchair.feed.FeedStore
import app.lawnchair.ui.preferences.LocalIsExpandedScreen
import app.lawnchair.ui.preferences.LocalNavController
import app.lawnchair.ui.preferences.components.layout.PreferenceGroupItem
import app.lawnchair.ui.preferences.components.layout.PreferenceLazyColumn
import app.lawnchair.ui.preferences.components.layout.PreferenceScaffold
import app.lawnchair.ui.preferences.components.layout.PreferenceTemplate
import app.lawnchair.ui.preferences.components.layout.preferenceGroupItems
import app.lawnchair.ui.preferences.navigation.SmartspaceFootballTeams
import coil.compose.AsyncImage
import com.android.launcher3.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Fold Launcher: settings for the built-in feed. Topics (Google News searches, with suggestions),
 * every source with an on/off switch, adding any RSS/Atom feed by URL (fetched and parsed first,
 * so only a real feed is added), removing your own sources, the top strip, and the on-device
 * learning (muted publishers, reset).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FoldFeedPreferences(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val store = remember { FeedStore.get(context) }
    val sources by store.sources.collectAsState()
    val weights by store.weights.collectAsState()
    val strip by store.strip.collectAsState()
    val navController = LocalNavController.current
    val scope = rememberCoroutineScope()

    var topic by rememberSaveable { mutableStateOf("") }
    var feedUrl by rememberSaveable { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var feedMessage by remember { mutableStateOf<String?>(null) }
    var confirmReset by remember { mutableStateOf(false) }

    val topicSources = sources.filter { it.kind == FeedSource.Kind.GOOGLE_NEWS }
    val feedSources = sources.filter { it.kind == FeedSource.Kind.RSS }
    val muted = remember(weights) { store.mutedPublishers() }
    // -1 means "the default for the theme", shown as that default until the slider is moved.
    val opacitySetting by store.backgroundOpacity.collectAsState()
    val dark = isSelectedThemeDark
    val opacityValue = if (opacitySetting < 0) {
        if (dark) FeedStore.DEFAULT_OPACITY_DARK else FeedStore.DEFAULT_OPACITY_LIGHT
    } else {
        opacitySetting
    }
    val opacityState = rememberUpdatedState(opacityValue)
    val opacityAdapter = remember(store) {
        object : PreferenceAdapter<Int> {
            override val state: State<Int> = opacityState
            override fun onChange(newValue: Int) = store.setBackgroundOpacity(newValue)
        }
    }

    fun addTopic(text: String) {
        val q = text.trim()
        if (q.isEmpty()) return
        store.addSource(FeedSource.googleNews(q))
        topic = ""
    }

    fun addFeed() {
        var url = feedUrl.trim()
        if (url.isEmpty() || checking) return
        if (!url.startsWith("http://") && !url.startsWith("https://")) url = "https://$url"
        checking = true
        feedMessage = null
        scope.launch {
            feedMessage = try {
                val parsed = FeedRepository.validate(context, url)
                val title = parsed.title?.takeIf { it.isNotBlank() } ?: FeedParser.host(url) ?: url
                val added = store.addSource(
                    FeedSource.rss(url = url, title = title, topic = title, siteUrl = parsed.siteUrl ?: url),
                )
                if (added) {
                    feedUrl = ""
                    context.getString(R.string.fold_feed_added, title)
                } else {
                    context.getString(R.string.fold_feed_already_added)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                context.getString(R.string.fold_feed_not_a_feed)
            }
            checking = false
        }
    }

    PreferenceScaffold(
        label = stringResource(id = R.string.enhanced_feed_settings_title),
        modifier = modifier,
        isExpandedScreen = LocalIsExpandedScreen.current,
    ) { padding ->
        PreferenceLazyColumn(padding) {
            // ---- Topics ----
            item {
                PreferenceGroupItem {
                    Column(Modifier.padding(16.dp)) {
                        Text(stringResource(R.string.fold_feed_topics_heading), style = MaterialTheme.typography.titleMedium)
                        Text(
                            stringResource(R.string.fold_feed_topics_description),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            modifier = Modifier.padding(top = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val chosen = topicSources.filter { it.enabled }.mapNotNull { it.query?.lowercase() }.toSet()
                            (FeedDefaults.PRESET_TOPICS + topicSources.mapNotNull { it.query })
                                .distinctBy { it.lowercase() }
                                .forEach { preset ->
                                    val on = preset.lowercase() in chosen
                                    FilterChip(
                                        selected = on,
                                        onClick = {
                                            val existing = topicSources.firstOrNull { it.query.equals(preset, ignoreCase = true) }
                                            if (existing != null) store.setEnabled(existing.id, !on) else addTopic(preset)
                                        },
                                        label = { Text(preset) },
                                        leadingIcon = if (on) {
                                            { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                                        } else {
                                            null
                                        },
                                    )
                                }
                        }
                        OutlinedTextField(
                            value = topic,
                            onValueChange = { topic = it.take(80) },
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            singleLine = true,
                            label = { Text(stringResource(R.string.fold_feed_add_topic)) },
                            placeholder = { Text(stringResource(R.string.fold_feed_add_topic_hint)) },
                            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                            trailingIcon = {
                                IconButton(onClick = { addTopic(topic) }, enabled = topic.isNotBlank()) {
                                    Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.fold_feed_add))
                                }
                            },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { addTopic(topic) }),
                        )
                    }
                }
            }

            // ---- Sources ----
            preferenceGroupItems(
                items = topicSources + feedSources,
                isFirstChild = false,
                heading = { context.getString(R.string.fold_feed_sources_heading) },
                key = { _, s -> "source-${s.id}" },
            ) { _, source ->
                SourceRow(
                    source = source,
                    onToggle = { store.setEnabled(source.id, it) },
                    onRemove = { store.removeSource(source.id) },
                )
            }

            item {
                PreferenceGroupItem(modifier = Modifier.padding(top = 8.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        OutlinedTextField(
                            value = feedUrl,
                            onValueChange = {
                                feedUrl = it.take(500)
                                feedMessage = null
                            },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text(stringResource(R.string.fold_feed_add_feed)) },
                            placeholder = { Text(stringResource(R.string.fold_feed_add_feed_hint)) },
                            trailingIcon = {
                                if (checking) {
                                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                                } else {
                                    IconButton(onClick = { addFeed() }, enabled = feedUrl.isNotBlank()) {
                                        Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.fold_feed_add))
                                    }
                                }
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { addFeed() }),
                        )
                        val message = if (checking) stringResource(R.string.fold_feed_checking) else feedMessage
                        if (message != null) {
                            Text(
                                message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 6.dp, start = 4.dp),
                            )
                        }
                    }
                }
            }

            // ---- Top strip ----
            preferenceGroupItems(
                count = 4,
                isFirstChild = false,
                heading = { context.getString(R.string.fold_feed_strip_heading) },
            ) { index ->
                when (index) {
                    0 -> SwitchRow(stringResource(R.string.fold_feed_strip_football), strip.football) { store.saveStrip(strip.copy(football = it)) }
                    1 -> PreferenceTemplate(
                        title = { Text(stringResource(R.string.fold_feed_football_teams)) },
                        onClick = { navController.navigate(SmartspaceFootballTeams) },
                    )
                    2 -> SwitchRow(stringResource(R.string.fold_feed_strip_f1), strip.f1) { store.saveStrip(strip.copy(f1 = it)) }
                    else -> SwitchRow(stringResource(R.string.fold_feed_strip_weather), strip.weather) { store.saveStrip(strip.copy(weather = it)) }
                }
            }

            // ---- Look ----
            preferenceGroupItems(
                count = 1,
                isFirstChild = false,
                heading = { context.getString(R.string.fold_feed_look_heading) },
            ) {
                SliderPreference(
                    label = stringResource(R.string.fold_feed_background_opacity),
                    adapter = opacityAdapter,
                    valueRange = FeedStore.MIN_OPACITY..FeedStore.MAX_OPACITY,
                    step = 1,
                    showUnit = "%",
                )
            }

            // ---- Learning ----
            preferenceGroupItems(
                count = muted.size + 1,
                isFirstChild = false,
                heading = { context.getString(R.string.fold_feed_learning_heading) },
            ) { index ->
                if (index < muted.size) {
                    val publisher = muted[index]
                    PreferenceTemplate(
                        title = { Text(publisher) },
                        description = { Text(stringResource(R.string.fold_feed_muted_publishers)) },
                        endWidget = {
                            TextButton(onClick = { store.unmute(FeedStore.publisherKey(publisher)) }) {
                                Text(stringResource(R.string.fold_feed_unmute))
                            }
                        },
                    )
                } else {
                    PreferenceTemplate(
                        title = { Text(stringResource(R.string.fold_feed_reset_learning)) },
                        description = { Text(stringResource(R.string.fold_feed_learning_description)) },
                        onClick = { confirmReset = true },
                    )
                }
            }
        }
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            text = { Text(stringResource(R.string.fold_feed_reset_learning_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    store.resetLearning()
                    confirmReset = false
                }) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmReset = false }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun SourceRow(source: FeedSource, onToggle: (Boolean) -> Unit, onRemove: () -> Unit) {
    val favicon = remember(source.siteUrl, source.url) { FeedParser.faviconUrl(source.siteUrl ?: source.url) }
    PreferenceTemplate(
        title = { Text(source.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        description = {
            Text(
                if (source.kind == FeedSource.Kind.GOOGLE_NEWS) {
                    stringResource(R.string.fold_feed_google_news_topic, source.query ?: source.title)
                } else {
                    FeedParser.host(source.url) ?: source.url
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        startWidget = {
            if (favicon != null) {
                AsyncImage(model = favicon, contentDescription = null, modifier = Modifier.size(24.dp).clip(CircleShape))
            }
        },
        endWidget = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!source.builtIn) {
                    IconButton(onClick = onRemove) {
                        Icon(Icons.Rounded.Delete, contentDescription = stringResource(R.string.fold_feed_remove))
                    }
                }
                Switch(checked = source.enabled, onCheckedChange = onToggle)
            }
        },
        onClick = { onToggle(!source.enabled) },
    )
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    PreferenceTemplate(
        title = { Text(label) },
        endWidget = { Switch(checked = checked, onCheckedChange = onChange) },
        onClick = { onChange(!checked) },
    )
}
