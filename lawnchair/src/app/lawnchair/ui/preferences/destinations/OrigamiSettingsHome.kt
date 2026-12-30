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

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lawnchair.LawnchairApp
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.ui.preferences.components.PerScreenSwitchPreference
import app.lawnchair.ui.preferences.navigation.About
import app.lawnchair.ui.preferences.navigation.AppDrawer
import app.lawnchair.ui.preferences.navigation.BackupAndRestore
import app.lawnchair.ui.preferences.navigation.Dock
import app.lawnchair.ui.preferences.navigation.ExperimentalFeatures
import app.lawnchair.ui.preferences.navigation.Folders
import app.lawnchair.ui.preferences.navigation.General
import app.lawnchair.ui.preferences.navigation.GeneralFontSelection
import app.lawnchair.ui.preferences.navigation.GeneralIconShape
import app.lawnchair.ui.preferences.navigation.Gestures
import app.lawnchair.ui.preferences.navigation.GlassBlur
import app.lawnchair.ui.preferences.navigation.HomeScreen
import app.lawnchair.ui.preferences.navigation.PreferenceRootRoute
import app.lawnchair.ui.preferences.navigation.PreferenceRoute
import app.lawnchair.ui.preferences.navigation.Quickstep
import app.lawnchair.ui.preferences.navigation.Search
import app.lawnchair.ui.preferences.navigation.Smartspace
import app.lawnchair.util.EnhancedAppLinks
import com.android.launcher3.BuildConfig
import com.android.launcher3.R

/**
 * Origami: the Settings home. Large rounded cards (Home, Glance & Feed, Cover screen, Inner screen,
 * Look, Gestures, Backup & about) in place of Lawnchair's long list. Each card opens to the
 * existing pages it holds, so every page is still one tap from a card and keeps its route (deep
 * links and the settings search still land on the same pages).
 */
object OrigamiPalette {
    /** The crane icon's navy (colors_origami.xml origami_icon_background). */
    val Navy = Color(0xFF1D2B53)

    /** The crane's paper. */
    val Paper = Color(0xFFFBF8F2)
    val PaperShade = Color(0xFFE6E0D4)
}

/** One row in a card: an existing Settings page, or an action. */
private class OrigamiEntry(
    val label: String,
    val summary: String? = null,
    @DrawableRes val icon: Int,
    val route: PreferenceRoute? = null,
    val external: Boolean = false,
    val onClick: (() -> Unit)? = null,
)

private enum class OrigamiCard { HOME, GLANCE_FEED, COVER, INNER, LOOK, GESTURES, BACKUP_ABOUT }

/** Which card holds [route], so the card around the open page (two-pane) starts open. */
private fun cardOf(route: PreferenceRootRoute): OrigamiCard? = when (route) {
    is HomeScreen, is Dock, is Folders, is AppDrawer, is Search -> OrigamiCard.HOME
    is Smartspace -> OrigamiCard.GLANCE_FEED
    is General, is GlassBlur -> OrigamiCard.LOOK
    is Gestures, is Quickstep -> OrigamiCard.GESTURES
    is BackupAndRestore, is About, is ExperimentalFeatures -> OrigamiCard.BACKUP_ABOUT
    else -> null
}

@Composable
fun OrigamiSettingsHeader(modifier: Modifier = Modifier) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Image(
            painter = painterResource(id = R.drawable.ic_origami_about),
            contentDescription = null,
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape),
        )
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.derived_app_name),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.origami_tagline),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun OrigamiSettingsCards(
    currentRoute: PreferenceRootRoute,
    onNavigate: (PreferenceRootRoute) -> Unit,
    onNavigateSub: (PreferenceRoute) -> Unit,
    deckLayout: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var open by rememberSaveable { mutableStateOf(cardOf(currentRoute)?.name) }
    LaunchedEffect(currentRoute) {
        cardOf(currentRoute)?.let { open = it.name }
    }
    val ui by ScreenScope.uiState.collectAsState()

    val navigate: (PreferenceRoute) -> Unit = { route ->
        if (route is PreferenceRootRoute) onNavigate(route) else onNavigateSub(route)
    }
    // Cover / Inner cards: the page opens on that screen's settings (a peek when it isn't the
    // screen in use, as with the pill)
    fun onScreen(screen: ScreenScope.Screen, route: PreferenceRootRoute): () -> Unit = {
        ScreenScope.setEditScreen(screen)
        onNavigate(route)
    }
    val homeLabel = stringResource(R.string.home_screen_label)
    val dockLabel = stringResource(R.string.dock_label)
    val foldersLabel = stringResource(R.string.folders_label)
    val glanceLabel = stringResource(R.string.smartspace_widget)
    val glassLabel = stringResource(R.string.glass_blur_label)
    val gesturesLabel = stringResource(R.string.gestures_label)
    fun screenEntries(screen: ScreenScope.Screen) = listOf(
        OrigamiEntry(homeLabel, icon = R.drawable.ic_home_screen, onClick = onScreen(screen, HomeScreen)),
        OrigamiEntry(dockLabel, icon = R.drawable.ic_dock, onClick = onScreen(screen, Dock)),
        OrigamiEntry(foldersLabel, icon = R.drawable.ic_folder, onClick = onScreen(screen, Folders)),
        OrigamiEntry(glanceLabel, icon = R.drawable.ic_smartspace, onClick = onScreen(screen, Smartspace)),
        OrigamiEntry(glassLabel, icon = R.drawable.ic_glass_blur, onClick = onScreen(screen, GlassBlur)),
        OrigamiEntry(gesturesLabel, icon = R.drawable.ic_gestures, onClick = onScreen(screen, Gestures)),
    )

    val glanceInstalled = EnhancedAppLinks.isInstalled(context, EnhancedAppLinks.GLANCE_PACKAGE)
    val feedInstalled = EnhancedAppLinks.isInstalled(context, EnhancedAppLinks.FEED_PACKAGE)

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier.padding(horizontal = 16.dp),
    ) {
        OrigamiCardView(
            card = OrigamiCard.HOME,
            title = stringResource(R.string.origami_card_home),
            summary = stringResource(R.string.origami_card_home_summary),
            icon = R.drawable.ic_home_screen,
            open = open,
            onToggle = { open = it },
            currentRoute = currentRoute,
            onEntry = navigate,
            entries = listOfNotNull(
                OrigamiEntry(stringResource(R.string.home_screen_label), stringResource(R.string.home_screen_description), R.drawable.ic_home_screen, HomeScreen),
                OrigamiEntry(stringResource(R.string.dock_label), stringResource(R.string.origami_card_dock_summary), R.drawable.ic_dock, Dock),
                OrigamiEntry(stringResource(R.string.folders_label), stringResource(R.string.folders_description), R.drawable.ic_folder, Folders),
                if (!deckLayout) OrigamiEntry(stringResource(R.string.app_drawer_label), stringResource(R.string.origami_card_app_drawer_summary), R.drawable.ic_apps, AppDrawer) else null,
                OrigamiEntry(stringResource(R.string.search_bar_label), stringResource(R.string.drawer_search_description), R.drawable.ic_search, Search()),
            ),
        )
        OrigamiCardView(
            card = OrigamiCard.GLANCE_FEED,
            title = stringResource(R.string.origami_card_glance_feed),
            summary = stringResource(R.string.origami_card_glance_feed_summary),
            icon = R.drawable.ic_smartspace,
            open = open,
            onToggle = { open = it },
            currentRoute = currentRoute,
            onEntry = navigate,
            entries = listOf(
                OrigamiEntry(stringResource(R.string.smartspace_widget), stringResource(R.string.smartspace_widget_description), R.drawable.ic_smartspace, Smartspace),
                OrigamiEntry(
                    label = stringResource(R.string.origami_enhanced_glance_app),
                    summary = stringResource(if (glanceInstalled) R.string.origami_card_app_open else R.string.origami_card_app_get),
                    icon = R.drawable.ic_smartspace,
                    external = true,
                    onClick = { EnhancedAppLinks.openSettingsOrDownload(context, EnhancedAppLinks.GLANCE_PACKAGE, EnhancedAppLinks.GLANCE_DOWNLOAD) },
                ),
                OrigamiEntry(
                    label = stringResource(R.string.origami_enhanced_feed_app),
                    summary = stringResource(if (feedInstalled) R.string.origami_card_app_open else R.string.origami_card_app_get),
                    icon = R.drawable.ic_home_screen,
                    external = true,
                    onClick = { EnhancedAppLinks.openSettingsOrDownload(context, EnhancedAppLinks.FEED_PACKAGE, EnhancedAppLinks.FEED_DOWNLOAD) },
                ),
            ),
        )
        OrigamiCardView(
            card = OrigamiCard.COVER,
            title = stringResource(R.string.origami_card_cover),
            summary = stringResource(if (ui.enabled) R.string.origami_card_cover_summary else R.string.origami_card_screens_off_summary),
            icon = R.drawable.ic_dock,
            open = open,
            onToggle = { open = it },
            currentRoute = currentRoute,
            onEntry = navigate,
            header = { PerScreenSwitchPreference() },
            entries = if (ui.enabled) screenEntries(ScreenScope.Screen.COVER) else emptyList(),
        )
        OrigamiCardView(
            card = OrigamiCard.INNER,
            title = stringResource(R.string.origami_card_inner),
            summary = stringResource(if (ui.enabled) R.string.origami_card_inner_summary else R.string.origami_card_screens_off_summary),
            icon = R.drawable.ic_home_screen,
            open = open,
            onToggle = { open = it },
            currentRoute = currentRoute,
            onEntry = navigate,
            header = { PerScreenSwitchPreference() },
            entries = if (ui.enabled) screenEntries(ScreenScope.Screen.INNER) else emptyList(),
        )
        OrigamiCardView(
            card = OrigamiCard.LOOK,
            title = stringResource(R.string.origami_card_look),
            summary = stringResource(R.string.origami_card_look_summary),
            icon = R.drawable.ic_general,
            open = open,
            onToggle = { open = it },
            currentRoute = currentRoute,
            onEntry = navigate,
            entries = listOf(
                OrigamiEntry(stringResource(R.string.origami_look_theme_icons), stringResource(R.string.origami_look_theme_summary), R.drawable.ic_general, General),
                // Origami look (#53): icon shape (Origami fold) and font (Origami Sans) pages directly
                OrigamiEntry(stringResource(R.string.icon_shape_label), stringResource(R.string.origami_look_icon_shape_summary), R.drawable.ic_general, GeneralIconShape()),
                OrigamiEntry(stringResource(R.string.origami_look_font), stringResource(R.string.origami_look_font_summary), R.drawable.ic_general, GeneralFontSelection("pref_workspaceFont")),
                OrigamiEntry(stringResource(R.string.glass_blur_label), stringResource(R.string.origami_look_glass_summary), R.drawable.ic_glass_blur, GlassBlur),
                // Fold animations (#51) live under General > Motion
                OrigamiEntry(stringResource(R.string.fold_animations_label), stringResource(R.string.origami_look_motion_summary), R.drawable.ic_general, General),
            ),
        )
        OrigamiCardView(
            card = OrigamiCard.GESTURES,
            title = stringResource(R.string.origami_card_gestures),
            summary = stringResource(R.string.origami_card_gestures_summary),
            icon = R.drawable.ic_gestures,
            open = open,
            onToggle = { open = it },
            currentRoute = currentRoute,
            onEntry = navigate,
            entries = listOfNotNull(
                OrigamiEntry(stringResource(R.string.gestures_label), stringResource(R.string.gestures_description), R.drawable.ic_gestures, Gestures),
                if (LawnchairApp.isRecentsEnabled || BuildConfig.DEBUG) {
                    OrigamiEntry(stringResource(R.string.quickstep_label), stringResource(R.string.quickstep_description), R.drawable.ic_quickstep, Quickstep)
                } else {
                    null
                },
            ),
        )
        OrigamiCardView(
            card = OrigamiCard.BACKUP_ABOUT,
            title = stringResource(R.string.origami_card_backup_about),
            summary = stringResource(R.string.origami_card_backup_about_summary),
            icon = R.drawable.backup_restore,
            open = open,
            onToggle = { open = it },
            currentRoute = currentRoute,
            onEntry = navigate,
            entries = listOf(
                OrigamiEntry(stringResource(R.string.backup_and_restore_label), stringResource(R.string.backup_and_restore_description), R.drawable.backup_restore, BackupAndRestore),
                OrigamiEntry(stringResource(R.string.about_label), stringResource(R.string.origami_tagline), R.drawable.ic_about, About),
                OrigamiEntry(stringResource(R.string.experimental_features_label), null, R.drawable.ic_about, ExperimentalFeatures),
                OrigamiEntry(
                    label = stringResource(R.string.origami_setup_again),
                    summary = stringResource(R.string.origami_setup_again_summary),
                    icon = R.drawable.ic_home_screen,
                    onClick = { OrigamiSetupGate.open(context) },
                ),
            ),
        )
    }
}

@Composable
private fun OrigamiCardView(
    card: OrigamiCard,
    title: String,
    summary: String,
    @DrawableRes icon: Int,
    open: String?,
    onToggle: (String?) -> Unit,
    currentRoute: PreferenceRootRoute,
    onEntry: (PreferenceRoute) -> Unit,
    entries: List<OrigamiEntry>,
    header: (@Composable () -> Unit)? = null,
) {
    val expanded = open == card.name
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    // Navy / paper accents: a navy badge with a paper glyph by day, the reverse at night
    val badge = if (dark) OrigamiPalette.PaperShade else OrigamiPalette.Navy
    val glyph = if (dark) OrigamiPalette.Navy else OrigamiPalette.Paper
    val chevron by animateFloatAsState(if (expanded) 180f else 0f, label = "origamiCardChevron")
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = colors.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggle(if (expanded) null else card.name) }
                    .padding(horizontal = 20.dp, vertical = 18.dp),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(badge),
                ) {
                    Icon(painter = painterResource(icon), contentDescription = null, tint = glyph, modifier = Modifier.size(24.dp))
                }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(text = title, style = MaterialTheme.typography.titleLarge, color = colors.onSurface)
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.rotate(chevron),
                )
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column(Modifier.padding(start = 8.dp, end = 8.dp, bottom = 12.dp)) {
                    header?.invoke()
                    entries.forEach { entry ->
                        val selected = entry.route != null && entry.route == currentRoute
                        OrigamiEntryRow(entry = entry, selected = selected) {
                            entry.onClick?.invoke() ?: entry.route?.let(onEntry)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OrigamiEntryRow(entry: OrigamiEntry, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(if (selected) colors.secondaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Icon(
            painter = painterResource(entry.icon),
            contentDescription = null,
            tint = colors.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(text = entry.label, style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
            entry.summary?.let {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (entry.external) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
