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
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MoreVert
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
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.ui.preferences.about.OrigamiVersion
import app.lawnchair.ui.preferences.components.layout.PreferenceTemplate
import app.lawnchair.ui.preferences.components.rememberPerScreenSheet
import app.lawnchair.ui.preferences.components.rememberScreenOnlyHint
import app.lawnchair.ui.preferences.components.screenOnlyHintText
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
 * The title is never cut: where the row is too narrow for all of it (a large font on the cover
 * screen) the pill moves to a row of its own under the title, end-aligned, and at the largest
 * font scales the ⋮ goes with it ([OrigamiHeaderArrangement]). [pillInCorner]: the inner
 * screen's two panes, where the header holds the crane and the title only and the pill and the ⋮
 * are at the screen's top right ([OrigamiScreenCorner]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrigamiSettingsHeader(
    modifier: Modifier = Modifier,
    pillInCorner: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
) {
    OrigamiSettingsHeaderLayout(
        // The header is the first item of the Settings home's scrolling list now (build 372):
        // the scaffold's status-bar strip and content padding have taken the system bars, so it
        // doesn't pad for them again
        modifier = modifier.fillMaxWidth(),
        // B+: no screen picker
        pill = {},
        actions = if (pillInCorner) NoHeaderActions else actions,
        twoPane = pillInCorner,
    )
}

private val NoHeaderActions: @Composable RowScope.() -> Unit = {}

private val CraneSize = 52.dp
private val CraneGap = 12.dp
private val HeaderRowGap = 6.dp
private val HeaderTop = 10.dp
private val HeaderBottom = 14.dp
private val HeaderEnd = 12.dp

/**
 * The header's first row height ([OrigamiHeaderArrangement.rowHeight]): the crane, or the
 * title over "Origami" at full size when they are taller. Shared by the header and the corner
 * strip so the pill is centred on the crane's row.
 */
@Composable
private fun rememberOrigamiHeaderRowHeight(
    title: String = stringResource(R.string.settings),
    subtitle: String = stringResource(R.string.derived_app_name),
): androidx.compose.ui.unit.Dp {
    val titleStyle = MaterialTheme.typography.headlineMedium
    val subtitleStyle = MaterialTheme.typography.bodyLarge
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    return remember(title, subtitle, titleStyle, subtitleStyle, density, measurer) {
        val t = measurer.measure(text = title, style = titleStyle, maxLines = 1, softWrap = false).size.height
        val s = measurer.measure(text = subtitle, style = subtitleStyle, maxLines = 1, softWrap = false).size.height
        with(density) { OrigamiHeaderArrangement.rowHeight(CraneSize.roundToPx(), t, s).toDp() }
    }
}

/**
 * The inner screen's two panes: the Cover | Inner pill (its differs dot, a long-press opens the
 * per-screen sheet) then [actions] (the ⋮) at the top right of the whole screen, on a strip above
 * the open page, centred on the crane header's row in the list pane. Nothing of the page sits
 * under it, so the page's own title and actions never meet it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrigamiScreenCorner(
    differs: Boolean,
    modifier: Modifier = Modifier,
    pill: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
) {
    OrigamiScreenCornerLayout(
        pill = pill,
        actions = actions,
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(TopAppBarDefaults.windowInsets),
    )
}

@Composable
internal fun OrigamiScreenCornerLayout(
    pill: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    modifier: Modifier = Modifier,
) {
    val rowHeight = rememberOrigamiHeaderRowHeight()
    Row(
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            // The header's top padding and row height, so the pill is centred on the crane's row;
            // a small gap under it to the open page
            .padding(top = HeaderTop, end = HeaderEnd, bottom = 4.dp)
            .heightIn(min = rowHeight),
    ) {
        pill()
        actions()
    }
}

/**
 * The crane header's layout without its state, so it can be previewed at the list pane's width
 * and at a large font scale ([OrigamiSettingsHeaderPreviewPane] and the others below).
 */
@Composable
internal fun OrigamiSettingsHeaderLayout(
    pill: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    modifier: Modifier = Modifier,
    title: String = stringResource(R.string.settings),
    subtitle: String = stringResource(R.string.derived_app_name),
    twoPane: Boolean = false,
) {
    val titleStyle = MaterialTheme.typography.headlineMedium.copy(color = MaterialTheme.colorScheme.onSurface)
    val subtitleStyle = MaterialTheme.typography.bodyLarge
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    // The lead's full width: the crane, its gap and the wider of the two lines at full size
    val leadPx = remember(title, subtitle, titleStyle, subtitleStyle, density, measurer) {
        val t = measurer.measure(text = title, style = titleStyle, maxLines = 1, softWrap = false).size.width
        val s = measurer.measure(text = subtitle, style = subtitleStyle, maxLines = 1, softWrap = false).size.width
        with(density) { (CraneSize + CraneGap).roundToPx() } + maxOf(t, s) + 1
    }
    val rowHeight = rememberOrigamiHeaderRowHeight(title, subtitle)
    val lead: @Composable () -> Unit = {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            // The same row height as the corner strip in the other pane ([OrigamiScreenCorner])
            modifier = Modifier.heightIn(min = rowHeight),
        ) {
            Image(
                painter = painterResource(id = R.drawable.ic_origami_about),
                contentDescription = null,
                modifier = Modifier
                    .size(CraneSize)
                    .clip(CircleShape),
            )
            Spacer(Modifier.width(CraneGap))
            Column {
                // Full size whenever it fits (always, but in a pane narrower than the word at an
                // extreme font scale, where it steps down rather than cutting to "Settin…")
                BasicText(
                    text = title,
                    style = titleStyle,
                    maxLines = 1,
                    softWrap = false,
                    autoSize = TextAutoSize.StepBased(
                        minFontSize = 18.sp,
                        maxFontSize = titleStyle.fontSize,
                    ),
                )
                Text(
                    text = subtitle,
                    style = subtitleStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
    val actionsRow: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically, content = actions)
    }
    Layout(
        contents = listOf(lead, pill, actionsRow),
        modifier = modifier.padding(start = 20.dp, end = HeaderEnd, top = HeaderTop, bottom = HeaderBottom),
    ) { (leadMeasurables, pillMeasurables, actionMeasurables), constraints ->
        val bounded = constraints.hasBoundedWidth
        val maxW = if (bounded) constraints.maxWidth else Constraints.Infinity
        val loose = if (bounded) Constraints(maxWidth = maxW) else Constraints()
        val gap = HeaderRowGap.roundToPx()
        // Two panes: the pill and the ⋮ are in the screen's corner, never measured here
        val pills = if (twoPane) emptyList() else pillMeasurables.map { it.measure(loose) }
        val acts = if (twoPane) emptyList() else actionMeasurables.map { it.measure(loose) }
        val pillW = pills.maxOfOrNull { it.width } ?: 0
        val pillH = pills.maxOfOrNull { it.height } ?: 0
        val actW = acts.maxOfOrNull { it.width } ?: 0
        val actH = acts.maxOfOrNull { it.height } ?: 0
        val arrangement = if (bounded || twoPane) {
            OrigamiHeaderArrangement.choose(maxW, leadPx, pillW, actW, twoPane = twoPane)
        } else {
            OrigamiHeaderArrangement.ONE_ROW
        }
        val leadMax = when (arrangement) {
            OrigamiHeaderArrangement.ONE_ROW -> maxW - pillW - actW
            OrigamiHeaderArrangement.PILL_BELOW -> maxW - actW
            OrigamiHeaderArrangement.PILL_AND_ACTIONS_BELOW,
            OrigamiHeaderArrangement.CORNER,
            -> maxW
        }.coerceAtLeast(0)
        val leads = leadMeasurables.map { it.measure(if (bounded) Constraints(maxWidth = leadMax) else Constraints()) }
        val leadH = leads.maxOfOrNull { it.height } ?: 0
        val width = if (bounded) maxW else (leads.maxOfOrNull { it.width } ?: 0) + pillW + actW
        when (arrangement) {
            OrigamiHeaderArrangement.ONE_ROW -> {
                val h = maxOf(leadH, pillH, actH)
                layout(width, h) {
                    leads.forEach { it.placeRelative(0, (h - it.height) / 2) }
                    pills.forEach { it.placeRelative(width - actW - it.width, (h - it.height) / 2) }
                    acts.forEach { it.placeRelative(width - it.width, (h - it.height) / 2) }
                }
            }
            OrigamiHeaderArrangement.PILL_BELOW -> {
                val row1 = maxOf(leadH, actH)
                val h = if (pillH > 0) row1 + gap + pillH else row1
                layout(width, h) {
                    leads.forEach { it.placeRelative(0, (row1 - it.height) / 2) }
                    acts.forEach { it.placeRelative(width - it.width, (row1 - it.height) / 2) }
                    pills.forEach { it.placeRelative(width - it.width, row1 + gap) }
                }
            }
            OrigamiHeaderArrangement.PILL_AND_ACTIONS_BELOW -> {
                val row2 = maxOf(pillH, actH)
                val h = if (row2 > 0) leadH + gap + row2 else leadH
                layout(width, h) {
                    leads.forEach { it.placeRelative(0, 0) }
                    pills.forEach { it.placeRelative(width - actW - it.width, leadH + gap + (row2 - it.height) / 2) }
                    acts.forEach { it.placeRelative(width - it.width, leadH + gap + (row2 - it.height) / 2) }
                }
            }
            OrigamiHeaderArrangement.CORNER -> {
                layout(width, leadH) {
                    leads.forEach { it.placeRelative(0, 0) }
                }
            }
        }
    }
}

/** A stand-in for the Cover | Inner pill in previews (its real size, 120 × 48 dp, with the dot). */
@Composable
private fun PreviewPill() {
    Box(Modifier.padding(horizontal = 4.dp)) {
        Box(
            Modifier
                .size(width = 112.dp, height = 48.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        )
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .size(11.dp)
                .clip(CircleShape)
                .background(app.lawnchair.ui.preferences.components.layout.origamiDotColor()),
        )
    }
}

@Composable
private fun PreviewHeader(twoPane: Boolean = false) {
    OrigamiSettingsHeaderLayout(
        title = "Settings",
        subtitle = "Origami",
        pill = { PreviewPill() },
        actions = { PreviewMenu() },
        twoPane = twoPane,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun PreviewMenu() {
    IconButton(onClick = {}) {
        Icon(imageVector = Icons.Rounded.MoreVert, contentDescription = null)
    }
}

/**
 * The inner screen's two panes as on the Fold8 (list pane ≈ 277 dp, the open page beside it):
 * the crane and the title alone in the list pane, the pill then the ⋮ at the screen's top right,
 * centred on the crane's row, and the page's large title under them in its panel.
 */
@Composable
private fun PreviewTwoPane() {
    Row(Modifier.fillMaxWidth()) {
        Column(Modifier.width(277.dp)) {
            PreviewHeader(twoPane = true)
            Box(
                Modifier
                    .padding(horizontal = 16.dp)
                    .fillMaxWidth()
                    .height(56.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            )
        }
        Column(Modifier.weight(1f)) {
            OrigamiScreenCornerLayout(pill = { PreviewPill() }, actions = { PreviewMenu() }, modifier = Modifier.fillMaxWidth())
            Box(
                Modifier
                    .padding(end = 12.dp)
                    .fillMaxWidth()
                    .height(160.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest),
            ) {
                Text(
                    text = "System",
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.padding(start = 16.dp, top = 76.dp),
                )
            }
        }
    }
}

/** The inner screen's list pane (Fold8: 728 px at 420 dpi ≈ 277 dp): the crane and the title only. */
@Preview(name = "Header · two-pane list pane", widthDp = 277, showBackground = true, backgroundColor = 0xFF1A1512)
@Composable
private fun OrigamiSettingsHeaderPreviewPane() = PreviewHeader(twoPane = true)

@Preview(name = "Header · list pane, font 1.3×", widthDp = 277, fontScale = 1.3f, showBackground = true, backgroundColor = 0xFF1A1512)
@Composable
private fun OrigamiSettingsHeaderPreviewPaneLarge() = PreviewHeader(twoPane = true)

@Preview(name = "Header · list pane, font 2×", widthDp = 277, fontScale = 2f, showBackground = true, backgroundColor = 0xFF1A1512)
@Composable
private fun OrigamiSettingsHeaderPreviewPaneHuge() = PreviewHeader(twoPane = true)

/** The inner screen whole (Fold8 ≈ 690 dp): the pill and the ⋮ at the top right. */
@Preview(name = "Two panes · pill top right", widthDp = 690, showBackground = true, backgroundColor = 0xFF1A1512)
@Composable
private fun OrigamiSettingsTwoPanePreview() = PreviewTwoPane()

@Preview(name = "Two panes · pill top right, font 1.3×", widthDp = 690, fontScale = 1.3f, showBackground = true, backgroundColor = 0xFF1A1512)
@Composable
private fun OrigamiSettingsTwoPanePreviewLarge() = PreviewTwoPane()

/** The cover screen (single pane): one row, as mockup 01. */
@Preview(name = "Header · cover screen", widthDp = 411, showBackground = true, backgroundColor = 0xFF1A1512)
@Composable
private fun OrigamiSettingsHeaderPreviewCover() = PreviewHeader()

@Preview(name = "Header · cover screen, font 1.3×", widthDp = 411, fontScale = 1.3f, showBackground = true, backgroundColor = 0xFF1A1512)
@Composable
private fun OrigamiSettingsHeaderPreviewCoverLarge() = PreviewHeader()

/**
 * The Settings home's entries in three cards (One UI style): [Home screen, App drawer, Search,
 * Glance & Feed] [Look, Gestures, Origami Dock] [Backup & import], then About & troubleshooting on
 * its own at the bottom with the version. On the inner screen's list pane the open entry is lit.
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
        // "Same settings on both screens": it changes Home, Apps, Search, Gestures, Look and the
        // dock, so it is first in Settings, not on one page (settings review P1). Foldables only.
        if (isFoldableDevice) {
            EntryCard {
                SameOnBothScreensSwitch()
                // Origami: separate home screens (separate-layouts plan, M3), its own switch
                SameHomeScreenSwitch()
            }
        }
        // A page for the other size of screen (Origami Dock on a phone that doesn't fold) isn't
        // listed, and a card with nothing left isn't drawn (FoldDevice)
        val oneScreen = app.lawnchair.preferences.FoldDevice.oneScreen()
        OrigamiEntry.entries
            .filter { app.lawnchair.preferences.ScreenOnly.appliesOn(it.page.screenOnly, oneScreen, it.page.foldOnly) }
            .groupBy { it.card }.toSortedMap().values.forEach { group ->
            EntryCard {
                group.forEach { entry ->
                    // A page for one screen only says so in grey on the other one ("… · Inner screen")
                    val hint = rememberScreenOnlyHint(entry.page.screenOnly)
                    val summary = stringResource(entry.summary)
                    OrigamiEntryRow(
                        title = stringResource(entry.page.title),
                        summary = if (hint != null) summary + " · " + screenOnlyHintText(hint) else summary,
                        icon = entry.icon,
                        selected = entry == selected,
                        onClick = { onOpen(entry) },
                        badge = entry.badge?.let { stringResource(it) },
                    )
                }
            }
        }
        // About & troubleshooting: its own card, last (below Backup & import), with the version
        EntryCard {
            OrigamiEntryRow(
                title = stringResource(R.string.origami_about_title),
                summary = stringResource(R.string.origami_about_entry_summary, OrigamiVersion.display(OrigamiVersion.current)),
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
            // B+: no screen being "edited"; say the screens are separate, and how many differ
            val separate = stringResource(R.string.bplus_same_off)
            if (differ > 0) {
                separate + "  ·  " + LocalContext.current.resources.getQuantityString(R.plurals.origami_settings_differ, differ, differ)
            } else {
                separate
            }
        }
    }
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        // Origami: wraps to a second line in the inner screen's list pane at a large font
        // instead of cutting "… 3 settings dif…"
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = openSheet)
            .padding(horizontal = 12.dp, vertical = 10.dp),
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
        description = { Text(text = summary, color = subtle, maxLines = 3, overflow = TextOverflow.Ellipsis) },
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
