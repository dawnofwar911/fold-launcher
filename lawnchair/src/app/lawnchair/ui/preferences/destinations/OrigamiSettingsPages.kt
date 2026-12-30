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
import androidx.annotation.StringRes
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Transition
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.lawnchair.LawnchairApp
import app.lawnchair.ui.preferences.LocalIsExpandedScreen
import app.lawnchair.ui.preferences.LocalNavController
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.components.layout.EmbeddedSectionTitle
import app.lawnchair.ui.preferences.components.layout.LocalPreferenceEmbed
import app.lawnchair.ui.preferences.components.layout.PreferenceEmbed
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.components.layout.PreferenceLayout
import app.lawnchair.ui.preferences.navigation.AppDrawer
import app.lawnchair.ui.preferences.navigation.BackupAndRestore
import app.lawnchair.ui.preferences.navigation.Dock
import app.lawnchair.ui.preferences.navigation.ExperimentalFeatures
import app.lawnchair.ui.preferences.navigation.Folders
import app.lawnchair.ui.preferences.navigation.General
import app.lawnchair.ui.preferences.navigation.Gestures
import app.lawnchair.ui.preferences.navigation.GlassBlur
import app.lawnchair.ui.preferences.navigation.HomeScreen
import app.lawnchair.ui.preferences.navigation.PreferenceRootRoute
import app.lawnchair.ui.preferences.navigation.Quickstep
import app.lawnchair.ui.preferences.navigation.Search
import app.lawnchair.ui.preferences.navigation.Smartspace
import app.lawnchair.util.EnhancedAppLinks
import com.android.launcher3.BuildConfig
import com.android.launcher3.R
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

/**
 * Origami: the Settings pages. Each card on the Settings home opens one of these, and every
 * setting lives on one of them, regrouped by area. The settings themselves (their rows, keys,
 * defaults and the leaf pickers they open) are Lawnchair's; an Origami page draws them inside its
 * own sections ([LocalPreferenceEmbed]), so Lawnchair's own page tree is never shown. The old
 * top-level routes (deep links, the launcher's settings search, links between pages) open the
 * Origami page that now holds them, scrolled to the right section.
 */
enum class OrigamiArea(
    @StringRes val title: Int,
    @StringRes val summary: Int,
    @DrawableRes val icon: Int,
    /** The route the card opens (one of the routes the page answers for). */
    val route: PreferenceRootRoute,
) {
    HOME(R.string.origami_card_home, R.string.origami_card_home_summary, R.drawable.ic_home_screen, HomeScreen),
    APP_DRAWER(R.string.origami_card_app_drawer, R.string.origami_card_app_drawer_page_summary, R.drawable.ic_apps, AppDrawer),
    SEARCH(R.string.origami_card_search, R.string.origami_card_search_summary, R.drawable.ic_search, Search()),
    GLANCE_FEED(R.string.origami_card_glance_feed, R.string.origami_card_glance_feed_summary, R.drawable.ic_smartspace, Smartspace),
    LOOK(R.string.origami_card_look, R.string.origami_card_look_summary, R.drawable.ic_general, General),
    GESTURES(R.string.origami_card_gestures, R.string.origami_card_gestures_summary, R.drawable.ic_gestures, Gestures),
    BACKUP_ABOUT(R.string.origami_card_backup_about, R.string.origami_card_backup_about_summary, R.drawable.backup_restore, BackupAndRestore),
}

/** Sections a route can land on inside its page. */
enum class OrigamiSection { TOP, DOCK, FOLDERS, GLASS, RECENTS, ADVANCED }

/** The Origami page that holds [route], or null for a page of its own (About, debug, pickers). */
fun origamiAreaOf(route: PreferenceRootRoute): OrigamiArea? = when (route) {
    is HomeScreen, is Dock, is Folders -> OrigamiArea.HOME
    is AppDrawer -> OrigamiArea.APP_DRAWER
    is Search -> OrigamiArea.SEARCH
    is Smartspace -> OrigamiArea.GLANCE_FEED
    is General, is GlassBlur -> OrigamiArea.LOOK
    is Gestures, is Quickstep -> OrigamiArea.GESTURES
    is BackupAndRestore, is ExperimentalFeatures -> OrigamiArea.BACKUP_ABOUT
    else -> null
}

/**
 * One section of a page: its title (none when it is a single group, whose own heading shows),
 * and what it takes from Lawnchair's pages.
 */
private class Section(
    val key: OrigamiSection?,
    val title: String?,
    val content: @Composable ColumnScope.() -> Unit,
)

/**
 * @param enter the page's enter transition (the NavHost's slide-in). While it runs only the first
 * [EAGER_SECTIONS] sections are composed: composing a whole area at once (Home takes five of
 * Lawnchair's pages, the Dock one with a live launcher preview) stalled the first frames, so the
 * slide-in froze part-way and the page then jumped the last few pixels into place. The rest,
 * below the fold, are composed once the page has settled.
 */
@Composable
fun OrigamiAreaPage(
    area: OrigamiArea,
    focus: OrigamiSection = OrigamiSection.TOP,
    enter: Transition<EnterExitState>? = null,
) {
    val scrollState = rememberScrollState()
    val offsets = remember { mutableStateMapOf<OrigamiSection, Int>() }
    // A deep link to a section further down needs every section laid out to scroll to it.
    var settled by remember { mutableStateOf(focus != OrigamiSection.TOP || enter == null) }
    if (!settled && enter != null) {
        LaunchedEffect(enter) {
            snapshotFlow { enter.isRunning || enter.currentState != enter.targetState }.first { !it }
            withFrameNanos { }
            settled = true
        }
    }
    val sections = sectionsOf(area)
    PreferenceLayout(
        label = stringResource(area.title),
        backArrowVisible = !LocalIsExpandedScreen.current,
        perScreen = area != OrigamiArea.BACKUP_ABOUT,
        scrollState = scrollState,
    ) {
        (if (settled) sections else sections.take(EAGER_SECTIONS)).forEach { section ->
            Column(
                modifier = section.key?.let { key ->
                    Modifier.onGloballyPositioned { offsets[key] = it.positionInParent().y.toInt() }
                } ?: Modifier,
            ) {
                section.title?.let { EmbeddedSectionTitle(it) }
                section.content(this)
            }
        }
    }
    if (focus != OrigamiSection.TOP) {
        LaunchedEffect(area, focus) {
            val y = snapshotFlow { offsets[focus] }.filterNotNull().first()
            scrollState.animateScrollTo(y)
        }
    }
}

/** Sections composed while a page slides in (enough to fill the first screen). */
private const val EAGER_SECTIONS = 2

/** Draws [content] (a Lawnchair page) inside the Origami page, taking only the groups [embed] shows. */
@Composable
private fun Embed(embed: PreferenceEmbed = PreferenceEmbed(), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalPreferenceEmbed provides embed) { content() }
}

@Composable
private fun sectionsOf(area: OrigamiArea): List<Section> {
    val updater = stringResource(R.string.updater)
    val perScreen = stringResource(R.string.fold_per_screen_heading)
    val motion = stringResource(R.string.fold_motion_heading)
    val font = stringResource(R.string.font_label)
    val icons = stringResource(R.string.icons)
    val colors = stringResource(R.string.colors)
    val dots = stringResource(R.string.notification_dots)
    return when (area) {
        OrigamiArea.HOME -> listOf(
            Section(OrigamiSection.TOP, null) {
                // Separate cover / inner settings (the Cover | Inner pill in the bar picks the screen)
                Embed(PreferenceEmbed(include = setOf(perScreen), untitled = false)) { GeneralPreferences() }
            },
            Section(null, stringResource(R.string.home_screen_label)) { Embed { HomeScreenPreferences() } },
            Section(OrigamiSection.DOCK, stringResource(R.string.dock_label)) { Embed { DockPreferences() } },
            Section(OrigamiSection.FOLDERS, stringResource(R.string.folders_label)) { Embed { FolderPreferences() } },
            Section(OrigamiSection.ADVANCED, stringResource(R.string.origami_section_advanced)) {
                // Home screen rotation (General's untitled group)
                Embed(PreferenceEmbed(include = emptySet(), untitled = true)) { GeneralPreferences() }
            },
        )

        OrigamiArea.APP_DRAWER -> listOf(
            Section(OrigamiSection.TOP, null) { Embed { AppDrawerPreferences() } },
        )

        OrigamiArea.SEARCH -> listOf(
            Section(OrigamiSection.TOP, null) { Embed { SearchPreferences() } },
        )

        OrigamiArea.GLANCE_FEED -> listOf(
            Section(OrigamiSection.TOP, null) { EnhancedAppsGroup() },
            Section(null, stringResource(R.string.origami_section_glance)) {
                Embed { SmartspacePreferences(fromWidget = false) }
            },
        )

        OrigamiArea.LOOK -> listOf(
            Section(OrigamiSection.TOP, null) {
                Embed(PreferenceEmbed(include = setOf(colors), untitled = false)) { GeneralPreferences() }
            },
            Section(null, null) {
                Embed(PreferenceEmbed(include = setOf(icons), untitled = false)) { GeneralPreferences() }
            },
            Section(null, null) {
                Embed(PreferenceEmbed(include = setOf(font), untitled = false)) { GeneralPreferences() }
            },
            Section(OrigamiSection.GLASS, stringResource(R.string.glass_blur_label)) { Embed { GlassBlurPreferences() } },
            Section(null, null) {
                Embed(PreferenceEmbed(include = setOf(motion), untitled = false)) { GeneralPreferences() }
            },
            Section(null, null) {
                Embed(PreferenceEmbed(include = setOf(dots), untitled = false)) { GeneralPreferences() }
            },
        )

        OrigamiArea.GESTURES -> listOfNotNull(
            Section(OrigamiSection.TOP, null) { Embed { GesturePreferences() } },
            if (LawnchairApp.isRecentsEnabled || BuildConfig.DEBUG) {
                Section(OrigamiSection.RECENTS, stringResource(R.string.quickstep_label)) { Embed { QuickstepPreferences() } }
            } else {
                null
            },
        )

        OrigamiArea.BACKUP_ABOUT -> listOf(
            Section(OrigamiSection.TOP, stringResource(R.string.backup_and_restore_label)) { Embed { BackupAndRestorePreference() } },
            Section(null, null) {
                Embed(PreferenceEmbed(include = setOf(updater), untitled = false)) { GeneralPreferences() }
            },
            Section(null, stringResource(R.string.origami_section_origami)) { OrigamiAboutGroup() },
            Section(OrigamiSection.ADVANCED, stringResource(R.string.origami_section_advanced)) {
                Embed { ExperimentalFeaturesPreferences() }
            },
        )
    }
}

/** Enhanced Glance and Enhanced Feed: installed version (opens the app's settings) or a download link. */
@Composable
private fun EnhancedAppsGroup() {
    val context = LocalContext.current
    var glance by remember { mutableStateOf(EnhancedAppLinks.installedVersion(context, EnhancedAppLinks.GLANCE_PACKAGE)) }
    var feed by remember { mutableStateOf(EnhancedAppLinks.installedVersion(context, EnhancedAppLinks.FEED_PACKAGE)) }
    LifecycleResumeEffect(Unit) {
        glance = EnhancedAppLinks.installedVersion(context, EnhancedAppLinks.GLANCE_PACKAGE)
        feed = EnhancedAppLinks.installedVersion(context, EnhancedAppLinks.FEED_PACKAGE)
        onPauseOrDispose { }
    }
    PreferenceGroup(heading = stringResource(R.string.origami_section_enhanced_apps)) {
        EnhancedAppRow(R.string.origami_enhanced_glance_app, glance, EnhancedAppLinks.GLANCE_PACKAGE, EnhancedAppLinks.GLANCE_DOWNLOAD)
        EnhancedAppRow(R.string.origami_enhanced_feed_app, feed, EnhancedAppLinks.FEED_PACKAGE, EnhancedAppLinks.FEED_DOWNLOAD)
    }
}

@Composable
private fun EnhancedAppRow(@StringRes label: Int, version: String?, pkg: String, download: String) {
    val context = LocalContext.current
    ClickablePreference(
        label = stringResource(label),
        subtitle = if (version != null) {
            stringResource(R.string.origami_setup_installed, version) + " · " + stringResource(R.string.origami_card_app_open)
        } else {
            stringResource(R.string.origami_card_app_get)
        },
    ) {
        EnhancedAppLinks.openSettingsOrDownload(context, pkg, download)
    }
}

/** Run setup again, and About (version, sister apps, credits; its own page). */
@Composable
private fun OrigamiAboutGroup() {
    val context = LocalContext.current
    val navController = LocalNavController.current
    PreferenceGroup {
        ClickablePreference(
            label = stringResource(R.string.about_label),
            subtitle = stringResource(R.string.origami_about_summary),
        ) {
            navController.navigate(app.lawnchair.ui.preferences.navigation.About)
        }
        ClickablePreference(
            label = stringResource(R.string.origami_setup_again),
            subtitle = stringResource(R.string.origami_setup_again_summary),
        ) {
            OrigamiSetupGate.open(context)
        }
    }
}
