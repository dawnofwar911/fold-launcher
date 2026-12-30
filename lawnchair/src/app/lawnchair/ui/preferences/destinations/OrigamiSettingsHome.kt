/*
 * Copyright (C) 2026 dawnofwar911
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.ui.preferences.destinations

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.ui.preferences.about.OrigamiVersion
import app.lawnchair.ui.preferences.components.PerScreenPill
import app.lawnchair.ui.preferences.components.layout.PreferenceTemplate
import app.lawnchair.ui.preferences.components.rememberPerScreenSheet
import com.android.launcher3.R

/**
 * Origami: the Settings home, as the approved mockups (work/settings-design/v2, 01 and 02): the
 * crane header with "Settings · Origami" and the Cover | Inner pill, the search field that finds
 * every row, the "Editing Cover screen · N settings differ" caption, and the seven entries in
 * three cards of segmented rows (an outlined icon, the name, a summary), then About Origami on a
 * card of its own with the version. Each entry opens its Origami page ([OrigamiPageScreen]).
 */
object OrigamiPalette {
    /** The crane icon's navy (colors_origami.xml origami_icon_background). */
    val Navy = Color(0xFF1D2B53)

    /** The crane's paper. */
    val Paper = Color(0xFFFBF8F2)
    val PaperShade = Color(0xFFE6E0D4)
}

/**
 * The crane header in place of the top app bar: the crane in its circle, "Settings" with
 * "Origami" under it, then the Cover | Inner pill (lit when any setting differs) and [actions].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrigamiSettingsHeader(
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val differing = origamiDiffering()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(TopAppBarDefaults.windowInsets)
            .padding(start = 20.dp, end = 12.dp, top = 10.dp, bottom = 14.dp),
    ) {
        Image(
            painter = painterResource(id = R.drawable.ic_origami_about),
            contentDescription = null,
            modifier = Modifier
                .size(52.dp)
                .clip(CircleShape),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.settings),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.derived_app_name),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        PerScreenPill(differsOverride = differing.isNotEmpty())
        actions()
    }
}

/**
 * The Settings home's entries in three cards (One UI style): [Home screen, App drawer, Search,
 * Glance & Feed] [Look, Gestures] [System], then About Origami on its own at the bottom with the
 * version. On the inner screen's list pane the open entry is lit.
 */
@Composable
fun OrigamiSettingsCards(
    selected: OrigamiEntry?,
    onOpen: (OrigamiEntry) -> Unit,
    modifier: Modifier = Modifier,
    aboutSelected: Boolean = false,
    onOpenAbout: () -> Unit = {},
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier.padding(horizontal = 16.dp),
    ) {
        OrigamiEntry.entries.groupBy { it.card }.toSortedMap().values.forEach { group ->
            EntryCard {
                group.forEach { entry ->
                    OrigamiEntryRow(
                        title = stringResource(entry.page.title),
                        summary = stringResource(entry.summary),
                        icon = entry.icon,
                        selected = entry == selected,
                        onClick = { onOpen(entry) },
                        badge = entry.badge?.let { stringResource(it) },
                    )
                }
            }
        }
        // About Origami: its own card, last (below System), with the version as its summary
        EntryCard {
            OrigamiEntryRow(
                title = stringResource(R.string.origami_about_entry),
                summary = origamiVersionSummary(),
                icon = Icons.Outlined.Info,
                selected = aboutSelected,
                onClick = onOpenAbout,
            )
        }
    }
}

/** One card of entries: segmented rows with the small gap between them, as PreferenceGroup. */
@Composable
private fun EntryCard(content: @Composable () -> Unit) {
    Column(
        verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large),
    ) {
        content()
    }
}

/**
 * "Version 0.1.0-215e701 (242)" on a nightly (version name and CI build number); a stable release
 * shows only "Version 1.0.0", no commit ([OrigamiVersion]).
 */
@Composable
fun origamiVersionSummary(): String =
    stringResource(R.string.origami_version, OrigamiVersion.display(OrigamiVersion.current))

/**
 * The search field on the Settings home (a 56 dp pill). While it has a query, the results
 * ("Label — Page › Section") replace the cards; a result opens its page scrolled to the row,
 * which pulses.
 */
@Composable
fun OrigamiSettingsSearch(
    query: String,
    onQueryChange: (String) -> Unit,
    onOpen: (OrigamiSearchEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    Column(modifier = modifier.padding(horizontal = 16.dp)) {
        TextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge,
            placeholder = {
                Text(
                    text = stringResource(R.string.origami_search_settings),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurfaceVariant,
                )
            },
            leadingIcon = {
                Icon(Icons.Rounded.Search, contentDescription = null, tint = colors.onSurfaceVariant)
            },
            trailingIcon = if (query.isNotEmpty()) {
                {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.origami_search_clear))
                    }
                }
            } else {
                null
            },
            shape = CircleShape,
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent,
                focusedContainerColor = colors.surfaceContainerHigh,
                unfocusedContainerColor = colors.surfaceContainerHigh,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
        )
        if (query.isNotBlank()) {
            val results = remember(query) { OrigamiSettingsIndex.search(context, query) }
            Spacer(Modifier.height(12.dp))
            EntryCard {
                if (results.isEmpty()) {
                    PreferenceTemplate(
                        title = {
                            Text(
                                text = stringResource(R.string.origami_search_no_results),
                                color = colors.onSurfaceVariant,
                            )
                        },
                    )
                }
                results.forEach { result ->
                    PreferenceTemplate(
                        title = { Text(text = stringResource(result.label)) },
                        description = {
                            Text(text = result.path(context), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        onClick = { onOpen(result) },
                    )
                }
            }
        }
    }
}

/**
 * "Editing Cover screen · 3 settings differ" / "Both screens share settings" under the search,
 * centred; a tap opens the per-screen sheet (the switch, what differs, copying between screens).
 * Foldables only.
 */
@Composable
fun OrigamiScreensCaption(modifier: Modifier = Modifier) {
    if (!isFoldableDevice) return
    val ui by ScreenScope.uiState.collectAsState()
    val openSheet = rememberPerScreenSheet()
    val differ = origamiDiffering().size
    val text = when {
        !ui.enabled -> stringResource(R.string.origami_screens_shared)
        else -> {
            val editing = stringResource(
                if (ui.editing == ScreenScope.Screen.COVER) R.string.fold_per_screen_editing_cover else R.string.fold_per_screen_editing_inner,
            )
            if (differ > 0) {
                editing + "  ·  " + LocalContext.current.resources.getQuantityString(R.plurals.origami_settings_differ, differ, differ)
            } else {
                editing
            }
        }
    }
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(CircleShape)
            .clickable(onClick = openSheet)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    )
}

/**
 * One entry: a segmented row with the entry's outlined icon, its name and summary; the open one
 * (inner screen) in primaryContainer.
 */
@Composable
private fun OrigamiEntryRow(
    title: String,
    summary: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    badge: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    val content = if (selected) colors.onPrimaryContainer else colors.onSurface
    val subtle = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant
    PreferenceTemplate(
        title = {
            if (badge == null) {
                Text(text = title, color = content)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(text = title, color = content, modifier = Modifier.weight(1f, fill = false))
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (selected) colors.primary.copy(alpha = 0.18f) else colors.secondaryContainer,
                        modifier = Modifier.padding(start = 10.dp),
                    ) {
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) colors.onPrimaryContainer else colors.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                        )
                    }
                }
            }
        },
        description = { Text(text = summary, color = subtle, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        startWidget = {
            Icon(imageVector = icon, contentDescription = null, tint = subtle, modifier = Modifier.size(24.dp))
        },
        colors = ListItemDefaults.segmentedColors(
            containerColor = if (selected) colors.primaryContainer else colors.surfaceContainer,
            supportingContentColor = subtle,
        ),
        onClick = onClick,
    )
}
