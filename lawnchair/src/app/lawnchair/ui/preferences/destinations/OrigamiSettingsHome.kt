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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.foundation.layout.height
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.ui.preferences.components.rememberPerScreenSheet
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.android.launcher3.BuildConfig
import com.android.launcher3.R

/**
 * Origami: the Settings home. The crane header, the Cover | Inner pill in the bar, a search field
 * that finds every row, the per-screen caption, and the seven entries in three cards; each entry
 * opens its Origami page ([OrigamiPageScreen]). Lawnchair's page tree is not reachable from here.
 */
object OrigamiPalette {
    /** The crane icon's navy (colors_origami.xml origami_icon_background). */
    val Navy = Color(0xFF1D2B53)

    /** The crane's paper. */
    val Paper = Color(0xFFFBF8F2)
    val PaperShade = Color(0xFFE6E0D4)
}

@Composable
fun OrigamiSettingsHeader(modifier: Modifier = Modifier) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 2.dp),
    ) {
        Image(
            painter = painterResource(id = R.drawable.ic_origami_about),
            contentDescription = null,
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.derived_app_name),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.origami_tagline),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * The Settings home's entries in three cards (One UI style): [Home screen, App drawer, Search,
 * Glance & Feed] [Look, Gestures] [System], then About Origami on its own at the bottom. On the
 * inner screen's list pane the open entry is highlighted.
 */
@Composable
fun OrigamiSettingsCards(
    selected: OrigamiEntry?,
    onOpen: (OrigamiEntry) -> Unit,
    modifier: Modifier = Modifier,
    aboutSelected: Boolean = false,
    onOpenAbout: () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier.padding(horizontal = 16.dp),
    ) {
        OrigamiEntry.entries.groupBy { it.card }.toSortedMap().values.forEach { group ->
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = colors.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                    group.forEach { entry ->
                        OrigamiEntryRow(
                            title = stringResource(entry.page.title),
                            summary = stringResource(entry.summary),
                            icon = entry.icon,
                            selected = entry == selected,
                            onClick = { onOpen(entry) },
                        )
                    }
                }
            }
        }
        // About Origami: its own card, last (below System), with the version as its summary
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = colors.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                OrigamiEntryRow(
                    title = stringResource(R.string.origami_about_entry),
                    summary = origamiVersionSummary(),
                    icon = R.drawable.ic_about,
                    selected = aboutSelected,
                    onClick = onOpenAbout,
                )
            }
        }
    }
}

/** "Version 0.1.0-215e701 (242)": the version name and the CI build number. */
@Composable
fun origamiVersionSummary(): String =
    stringResource(R.string.origami_about_entry_version, BuildConfig.VERSION_NAME, BuildConfig.BUILD_NUMBER)

/**
 * The search field on the Settings home. While it has a query, the results ("Label — Page ›
 * Section") replace the cards; a result opens its page scrolled to the row, which pulses.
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
            placeholder = { Text(stringResource(R.string.origami_search_settings)) },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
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
                focusedContainerColor = colors.surfaceContainerHigh,
                unfocusedContainerColor = colors.surfaceContainerHigh,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        if (query.isNotBlank()) {
            val results = remember(query) { OrigamiSettingsIndex.search(context, query) }
            Spacer(Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = colors.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                    if (results.isEmpty()) {
                        Text(
                            text = stringResource(R.string.origami_search_no_results),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        )
                    }
                    results.forEach { result ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpen(result) }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                        ) {
                            Text(
                                text = stringResource(result.label),
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.onSurface,
                            )
                            Text(
                                text = result.path(context),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * "Editing Cover screen · 3 settings differ" / "Both screens share settings" under the search;
 * a tap opens the per-screen sheet (the switch and copying between screens). Foldables only.
 */
@Composable
fun OrigamiScreensCaption(modifier: Modifier = Modifier) {
    if (!isFoldableDevice) return
    val ui by ScreenScope.uiState.collectAsState()
    val openSheet = rememberPerScreenSheet()
    val differ = remember(ui) { if (ui.enabled) ScreenScope.differingKeys().size else 0 }
    val text = when {
        !ui.enabled -> stringResource(R.string.origami_screens_shared)
        else -> {
            val editing = stringResource(
                if (ui.editing == ScreenScope.Screen.COVER) R.string.fold_per_screen_editing_cover else R.string.fold_per_screen_editing_inner,
            )
            if (differ > 0) {
                editing + " · " + LocalContext.current.resources.getQuantityString(R.plurals.origami_settings_differ, differ, differ)
            } else {
                editing
            }
        }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(CircleShape)
            .clickable(onClick = openSheet)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        if (ui.enabled && differ > 0) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(OrigamiPersimmon),
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun OrigamiEntryRow(
    title: String,
    summary: String,
    @androidx.annotation.DrawableRes icon: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    // Navy / paper accents: a navy badge with a paper glyph by day, the reverse at night
    val badge = if (dark) OrigamiPalette.PaperShade else OrigamiPalette.Navy
    val glyph = if (dark) OrigamiPalette.Navy else OrigamiPalette.Paper
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) colors.secondaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(badge),
        ) {
            Icon(painter = painterResource(icon), contentDescription = null, tint = glyph, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
            )
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}
