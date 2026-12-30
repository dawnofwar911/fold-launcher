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

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.ui.preferences.components.PerScreenSwitchPreference
import app.lawnchair.ui.preferences.components.closedPhoneIcon
import app.lawnchair.ui.preferences.components.layout.origamiDotColor
import app.lawnchair.ui.preferences.components.openPhoneIcon
import com.android.launcher3.R

/** Above this many settings that differ, the sheet lists them in page groups that open one at a time. */
private const val GROUPED_ABOVE = 8

/** The settings that differ on one top-level page. */
private class DiffGroup(val page: OrigamiPageId, val keys: List<String>)

/**
 * Origami: the per-screen sheet ("Cover & Inner", from a long-press on the Cover | Inner pill or
 * a tap on the Settings home's caption), as perscreen/01-05: the title with the screen being
 * edited (a tap switches it), the "Separate settings per screen" switch, then what differs:
 *
 * - up to [GROUPED_ABOVE]: one card, "N settings differ · Review", opening a list grouped by page
 *   (the page's name opens it), each setting with both screens' values and Match;
 * - more: "N settings differ on M pages", then a card per page with its count and Match all,
 *   opening to its settings.
 *
 * The list scrolls (with "N more below" while there is more), and the footer stays put above the
 * navigation bar: Copy Cover → Inner, Copy Inner → Cover and Done.
 */
@Composable
internal fun OrigamiPerScreenSheetContent(navController: NavController?, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ui by ScreenScope.uiState.collectAsState()
    val differing by rememberOrigamiDiffering()
    val editing = ui.editing
    val groups = remember(differing) {
        differing
            .groupBy { OrigamiSettingsKeys.byKey[it]?.page?.top ?: OrigamiPageId.HOME }
            .entries
            .sortedBy { it.key.ordinal }
            .map { DiffGroup(it.key, it.value) }
    }
    val count = differing.size
    val grouped = count > GROUPED_ABOVE
    var reviewOpen by remember { mutableStateOf(false) }
    var openGroup by remember { mutableStateOf<OrigamiPageId?>(null) }
    var confirmCopy by remember { mutableStateOf<ScreenScope.Screen?>(null) }
    val colors = MaterialTheme.colorScheme
    val openPage: (OrigamiPageId) -> Unit = { page ->
        onDone()
        navController?.navigate(page.route)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        // Title and the screen being edited
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 24.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
        ) {
            Text(
                text = stringResource(R.string.origami_sheet_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            if (ui.enabled) {
                val cover = editing == ScreenScope.Screen.COVER
                Surface(
                    shape = CircleShape,
                    color = colors.surfaceContainerHighest,
                    onClick = { ScreenScope.setEditScreen(if (cover) ScreenScope.Screen.INNER else ScreenScope.Screen.COVER) },
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Icon(
                            imageVector = if (cover) closedPhoneIcon else openPhoneIcon,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(if (cover) R.string.origami_sheet_editing_cover else R.string.origami_sheet_editing_inner),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }

        // The list: scrolls between the title and the footer
        val listState = rememberLazyListState()
        val moreBelow by remember {
            derivedStateOf {
                val info = listState.layoutInfo
                val last = info.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf 0
                val hidden = info.totalItemsCount - 1 - last.index
                if (listState.canScrollForward) hidden.coerceAtLeast(1) else 0
            }
        }
        Box(modifier = Modifier.weight(1f, fill = false)) {
            LazyColumn(
                state = listState,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(horizontal = 16.dp),
            ) {
                item(key = "switch") {
                    Column(Modifier.clip(MaterialTheme.shapes.large)) {
                        PerScreenSwitchPreference(
                            label = stringResource(R.string.origami_sheet_separate),
                            description = stringResource(R.string.origami_sheet_separate_summary),
                        )
                    }
                }
                if (ui.enabled) {
                    if (count == 0) {
                        item(key = "none") {
                            Text(
                                text = stringResource(R.string.origami_sheet_none_differ),
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                    } else if (!grouped) {
                        item(key = "review") {
                            ReviewCard(
                                count = count,
                                open = reviewOpen,
                                onToggle = { reviewOpen = !reviewOpen },
                            ) {
                                MatchNote(editing)
                                groups.forEach { group ->
                                    PageHeading(group.page) { openPage(group.page) }
                                    group.keys.forEachIndexed { index, key ->
                                        if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 24.dp), color = colors.outlineVariant.copy(alpha = 0.5f))
                                        DiffRow(key, editing) { OrigamiDiffers.match(context, scope, listOf(key), editing) }
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                            }
                        }
                    } else {
                        item(key = "summary") {
                            Column(Modifier.padding(horizontal = 4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(12.dp).clip(CircleShape).background(origamiDotColor()))
                                    Spacer(Modifier.width(14.dp))
                                    Text(
                                        text = pluralStringResource(R.plurals.origami_settings_differ, count, count),
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = pluralStringResource(R.plurals.origami_sheet_on_pages, groups.size, groups.size),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                                MatchNote(editing, Modifier.padding(top = 6.dp))
                            }
                        }
                        items(groups, key = { "group_" + it.page.id }) { group ->
                            GroupCard(
                                group = group,
                                open = openGroup == group.page,
                                onToggle = { openGroup = if (openGroup == group.page) null else group.page },
                                onMatchAll = { OrigamiDiffers.match(context, scope, group.keys, editing) },
                            ) {
                                group.keys.forEachIndexed { index, key ->
                                    if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 24.dp), color = colors.outlineVariant.copy(alpha = 0.5f))
                                    DiffRow(key, editing) { OrigamiDiffers.match(context, scope, listOf(key), editing) }
                                }
                            }
                        }
                    }
                }
                item(key = "shared") {
                    Text(
                        text = stringResource(R.string.origami_sheet_shared_note),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                    )
                }
            }
            if (moreBelow > 0) {
                Surface(
                    shape = CircleShape,
                    color = colors.surfaceContainerHighest,
                    shadowElevation = 2.dp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(start = 16.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
                    ) {
                        Text(
                            text = pluralStringResource(R.plurals.origami_sheet_more_below, moreBelow, moreBelow),
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }

        // The footer: always visible, above the navigation bar
        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.4f))
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp),
        ) {
            if (ui.enabled) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CopyButton(ScreenScope.Screen.COVER, Modifier.weight(1f)) { confirmCopy = ScreenScope.Screen.COVER }
                    CopyButton(ScreenScope.Screen.INNER, Modifier.weight(1f)) { confirmCopy = ScreenScope.Screen.INNER }
                }
            }
            Button(
                onClick = onDone,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
            ) {
                Text(text = stringResource(R.string.origami_sheet_done), style = MaterialTheme.typography.titleMedium)
            }
        }
    }

    confirmCopy?.let { from ->
        val done = stringResource(R.string.origami_per_screen_copied)
        val failed = stringResource(R.string.origami_per_screen_copy_failed)
        AlertDialog(
            onDismissRequest = { confirmCopy = null },
            title = {
                Text(
                    stringResource(
                        if (from == ScreenScope.Screen.COVER) R.string.origami_per_screen_copy_cover_to_inner else R.string.origami_per_screen_copy_inner_to_cover,
                    ),
                )
            },
            text = {
                Text(
                    stringResource(
                        if (from == ScreenScope.Screen.COVER) {
                            R.string.origami_per_screen_copy_cover_to_inner_confirm
                        } else {
                            R.string.origami_per_screen_copy_inner_to_cover_confirm
                        },
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmCopy = null
                    ScreenScope.copyScreen(context, from) { ok ->
                        Toast.makeText(context, if (ok) done else failed, Toast.LENGTH_SHORT).show()
                    }
                }) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmCopy = null }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun MatchNote(editing: ScreenScope.Screen, modifier: Modifier = Modifier) {
    Text(
        text = stringResource(if (editing == ScreenScope.Screen.COVER) R.string.origami_sheet_match_cover else R.string.origami_sheet_match_inner),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(horizontal = 20.dp, vertical = 4.dp),
    )
}

/** "● N settings differ   Review ⌄": the card that opens the list (up to [GROUPED_ABOVE]). */
@Composable
private fun ReviewCard(count: Int, open: Boolean, onToggle: () -> Unit, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(colors.surfaceContainer),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(if (open) colors.surfaceContainerHighest else colors.surfaceContainer)
                .clickable(onClick = onToggle)
                .heightIn(min = 64.dp)
                .padding(horizontal = 20.dp),
        ) {
            Box(Modifier.size(12.dp).clip(CircleShape).background(origamiDotColor()))
            Spacer(Modifier.width(14.dp))
            Text(
                text = pluralStringResource(R.plurals.origami_settings_differ, count, count),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(if (open) R.string.origami_sheet_hide else R.string.origami_sheet_review),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurfaceVariant,
            )
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = if (open) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
            )
        }
        AnimatedVisibility(visible = open, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            Column { content() }
        }
    }
}

/** A page's group (more than [GROUPED_ABOVE]): its icon, name, count, Match all; opens to its settings. */
@Composable
private fun GroupCard(
    group: DiffGroup,
    open: Boolean,
    onToggle: () -> Unit,
    onMatchAll: () -> Unit,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val accent = origamiDotColor()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(colors.surfaceContainer),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(if (open) colors.surfaceContainerHighest else colors.surfaceContainer)
                .clickable(onClick = onToggle)
                .heightIn(min = 72.dp)
                .padding(start = 12.dp, end = 12.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surfaceContainerHighest),
            ) {
                Icon(pageIcon(group.page), contentDescription = null, tint = colors.primary, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(14.dp))
            Text(
                text = stringResource(group.page.title),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.width(10.dp))
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.25f)),
            ) {
                Text(text = group.keys.size.toString(), style = MaterialTheme.typography.labelLarge, color = accent)
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onMatchAll) {
                Text(text = stringResource(R.string.origami_sheet_match_all), color = accent, style = MaterialTheme.typography.titleSmall)
            }
            Icon(
                imageVector = if (open) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
            )
        }
        AnimatedVisibility(visible = open, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            Column(Modifier.padding(bottom = 8.dp)) { content() }
        }
    }
}

/** "HOME SCREEN ›": a page's heading in the list; a tap opens the page. */
@Composable
private fun PageHeading(page: OrigamiPageId, onClick: () -> Unit) {
    val accent = origamiDotColor()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .padding(start = 12.dp, top = 12.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            text = stringResource(page.title).uppercase(),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = accent,
        )
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
    }
}

/** One setting: its name ("always per screen" for the pairs), both screens' values, Match. */
@Composable
private fun DiffRow(key: String, editing: ScreenScope.Screen, onMatch: () -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val row = OrigamiSettingsKeys.byKey[key]
    val cover = OrigamiDiffers.format(context, key, OrigamiDiffers.valueOf(context, key, ScreenScope.Screen.COVER))
    val inner = OrigamiDiffers.format(context, key, OrigamiDiffers.valueOf(context, key, ScreenScope.Screen.INNER))
    val editingCover = editing == ScreenScope.Screen.COVER
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = row?.let { stringResource(it.label) } ?: key,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (OrigamiDiffers.isPair(key)) {
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.origami_sheet_always_per_screen),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                ScreenValue(closedPhoneIcon, cover, lit = editingCover)
                Spacer(Modifier.width(22.dp))
                ScreenValue(openPhoneIcon, inner, lit = !editingCover)
            }
        }
        Spacer(Modifier.width(12.dp))
        FilledTonalButton(onClick = onMatch) {
            Text(text = stringResource(R.string.origami_sheet_match))
        }
    }
}

/** A screen's glyph and value; the screen being edited is lit (persimmon glyph, bold value). */
@Composable
private fun ScreenValue(icon: ImageVector, value: String, lit: Boolean) {
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (lit) origamiDotColor() else colors.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (lit) FontWeight.SemiBold else FontWeight.Normal,
            color = if (lit) colors.onSurface else colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A top-level page's icon (its Settings home entry's). */
private fun pageIcon(page: OrigamiPageId): ImageVector =
    (OrigamiEntry.entries.firstOrNull { it.page == page.top } ?: OrigamiEntry.HOME).icon

/** Copy Cover → Inner / Copy Inner → Cover. */
@Composable
private fun CopyButton(from: ScreenScope.Screen, modifier: Modifier = Modifier, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        modifier = modifier.height(52.dp),
    ) {
        Text(
            text = stringResource(
                if (from == ScreenScope.Screen.COVER) R.string.origami_per_screen_copy_cover_to_inner else R.string.origami_per_screen_copy_inner_to_cover,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
