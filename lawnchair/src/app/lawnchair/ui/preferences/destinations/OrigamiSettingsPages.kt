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

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lawnchair.ui.preferences.LocalIsExpandedScreen
import app.lawnchair.ui.preferences.LocalNavController
import app.lawnchair.ui.preferences.components.NavigationActionPreference
import app.lawnchair.ui.preferences.components.layout.PreferenceLayout
import app.lawnchair.ui.preferences.navigation.AppDrawer
import app.lawnchair.ui.preferences.navigation.AppDrawerFolder
import app.lawnchair.ui.preferences.navigation.AppDrawerHiddenApps
import app.lawnchair.ui.preferences.navigation.BackupAndRestore
import app.lawnchair.ui.preferences.navigation.Dock
import app.lawnchair.ui.preferences.navigation.DockSearchProvider
import app.lawnchair.ui.preferences.navigation.ExperimentalFeatures
import app.lawnchair.ui.preferences.navigation.Folders
import app.lawnchair.ui.preferences.navigation.General
import app.lawnchair.ui.preferences.navigation.GeneralAdvancedIcons
import app.lawnchair.ui.preferences.navigation.GeneralIconPack
import app.lawnchair.ui.preferences.navigation.GeneralThemedIcons
import app.lawnchair.ui.preferences.navigation.Gestures
import app.lawnchair.ui.preferences.navigation.GlassBlur
import app.lawnchair.ui.preferences.navigation.HomeScreen
import app.lawnchair.ui.preferences.navigation.HomeScreenPopupEditor
import app.lawnchair.ui.preferences.navigation.OrigamiPage
import app.lawnchair.ui.preferences.navigation.Predictions
import app.lawnchair.ui.preferences.navigation.PreferenceRootRoute
import app.lawnchair.ui.preferences.navigation.PreferenceRoute
import app.lawnchair.ui.preferences.navigation.Quickstep
import app.lawnchair.ui.preferences.navigation.Root
import app.lawnchair.ui.preferences.navigation.Search
import app.lawnchair.ui.preferences.navigation.Smartspace
import com.android.launcher3.R
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

/**
 * Origami: the Settings pages (work/settings-design/PLAN.md). Seven entries on the Settings home
 * (Home screen, App drawer, Search, Glance & Feed, Look, Gestures, System), each a short page of a
 * few sections; anything longer is a sub-page behind a row that shows its current value. Every
 * setting has one home. Pages are built from Lawnchair's and Origami's own controls and adapters
 * (OrigamiPages.kt); keys, defaults and pickers are unchanged, only the arrangement is new.
 *
 * Routes: [OrigamiPage] (id + an optional row anchor). Lawnchair's old routes (deep links, the
 * launcher's settings search, links inside pickers) open the Origami page that holds their
 * settings ([origamiPageForOldRoute]); none of Lawnchair's old pages can be reached.
 */
enum class OrigamiPageId(
    val id: String,
    @StringRes val title: Int,
    val parent: OrigamiPageId? = null,
    /** Whether it holds settings kept per screen (shows the Cover | Inner pill). */
    val perScreen: Boolean = true,
) {
    HOME("home", R.string.origami_entry_home),
    HOME_GRID("home/grid", R.string.grid, HOME),
    HOME_DOCK("home/dock", R.string.dock_label, HOME),
    HOME_DOCK_SPACING("home/dock/spacing", R.string.origami_page_dock_spacing, HOME_DOCK),
    HOME_FOLDERS("home/folders", R.string.folders_label, HOME),
    HOME_FOLDERS_CLOSED("home/folders/closed", R.string.fold_folder_closed_heading, HOME_FOLDERS),
    HOME_FOLDERS_OPEN("home/folders/open", R.string.fold_folder_open_heading, HOME_FOLDERS),
    HOME_WIDGETS("home/widgets", R.string.widget_button_text, HOME),
    HOME_DOTS("home/dots", R.string.notification_dots, HOME),
    HOME_ADVANCED("home/advanced", R.string.origami_section_advanced, HOME),

    APPS("apps", R.string.origami_card_app_drawer),
    APPS_ADVANCED("apps/advanced", R.string.origami_section_advanced, APPS),

    SEARCH("search", R.string.origami_card_search),
    SEARCH_DOCK_BAR("search/dock-bar", R.string.origami_page_dock_search_bar, SEARCH),
    SEARCH_RESULTS("search/results", R.string.origami_page_what_to_search, SEARCH),

    GLANCE("glance", R.string.origami_card_glance_feed),
    GLANCE_CARDS("glance/cards", R.string.what_to_show, GLANCE),
    GLANCE_DATE_TIME("glance/date-time", R.string.smartspace_date_and_time, GLANCE),

    LOOK("look", R.string.origami_card_look, perScreen = false),
    LOOK_ICON_DETAILS("look/icon-details", R.string.origami_page_icon_details, LOOK, perScreen = false),
    LOOK_FONTS("look/fonts", R.string.font_label, LOOK, perScreen = false),

    GESTURES("gestures", R.string.origami_card_gestures),
    GESTURES_RECENTS("gestures/recents", R.string.quickstep_label, GESTURES),

    SYSTEM("system", R.string.origami_entry_system, perScreen = false),
    SYSTEM_ADVANCED("system/advanced", R.string.origami_section_advanced, SYSTEM, perScreen = false),
    ;

    val top: OrigamiPageId get() = parent?.top ?: this

    val route: OrigamiPage get() = OrigamiPage(id)

    companion object {
        fun of(id: String): OrigamiPageId = entries.firstOrNull { it.id == id } ?: HOME
    }
}

/** The Settings home's entries, in its three cards. */
enum class OrigamiEntry(
    val page: OrigamiPageId,
    @StringRes val summary: Int,
    @DrawableRes val icon: Int,
    val card: Int,
) {
    HOME(OrigamiPageId.HOME, R.string.origami_entry_home_summary, R.drawable.ic_home_screen, 0),
    APPS(OrigamiPageId.APPS, R.string.origami_entry_apps_summary, R.drawable.ic_apps, 0),
    SEARCH(OrigamiPageId.SEARCH, R.string.origami_entry_search_summary, R.drawable.ic_search, 0),
    GLANCE(OrigamiPageId.GLANCE, R.string.origami_entry_glance_summary, R.drawable.ic_smartspace, 0),
    LOOK(OrigamiPageId.LOOK, R.string.origami_entry_look_summary, R.drawable.ic_general, 1),
    GESTURES(OrigamiPageId.GESTURES, R.string.origami_entry_gestures_summary, R.drawable.ic_gestures, 1),
    SYSTEM(OrigamiPageId.SYSTEM, R.string.origami_entry_system_summary, R.drawable.backup_restore, 2),
}

/**
 * The Origami page (and row anchor) an old route now opens, or null for a page of its own
 * (pickers, About, the debug menu). Pickers that are whole sub-pages (Hidden apps, Suggestions,
 * Drawer folders, Pop-up menu, Icon pack, Themed icons) keep their own routes.
 */
fun origamiPageForOldRoute(route: PreferenceRoute): OrigamiPage? = when (route) {
    is OrigamiPage -> route
    is HomeScreen -> OrigamiPageId.HOME.route
    is Dock -> OrigamiPageId.HOME_DOCK.route
    is Folders -> OrigamiPageId.HOME_FOLDERS.route
    is AppDrawer -> OrigamiPageId.APPS.route
    is Search -> OrigamiPageId.SEARCH.route
    is Smartspace -> OrigamiPageId.GLANCE.route
    is General -> OrigamiPageId.LOOK.route
    is GlassBlur -> OrigamiPage("look", "glass")
    is GeneralAdvancedIcons -> OrigamiPageId.LOOK_ICON_DETAILS.route
    is Gestures -> OrigamiPageId.GESTURES.route
    is Quickstep -> OrigamiPageId.GESTURES_RECENTS.route
    is BackupAndRestore -> OrigamiPageId.SYSTEM.route
    is ExperimentalFeatures -> OrigamiPageId.SYSTEM_ADVANCED.route
    else -> null
}

/** Which Settings home entry [route] belongs to (the inner screen's list highlights it). */
fun origamiEntryOf(route: PreferenceRoute?): OrigamiEntry? {
    val page = when (route) {
        null, is Root -> return null
        is AppDrawerHiddenApps, is AppDrawerFolder, is Predictions -> OrigamiPageId.APPS
        is HomeScreenPopupEditor -> OrigamiPageId.HOME
        is DockSearchProvider -> OrigamiPageId.SEARCH
        is GeneralIconPack, is GeneralThemedIcons -> OrigamiPageId.LOOK
        else -> origamiPageForOldRoute(route)?.let { OrigamiPageId.of(it.id) } ?: return null
    }
    return OrigamiEntry.entries.firstOrNull { it.page == page.top }
}

/** Kept for the inner screen's list: the top-level route an entry opens. */
val OrigamiEntry.rootRoute: PreferenceRootRoute get() = page.route

/** Where the anchors of the page being drawn report, and which one search asked to show. */
internal class OrigamiAnchors(val target: String) {
    val rows = mutableStateMapOf<String, LayoutCoordinates>()
    var content: LayoutCoordinates? = null
    val pulse = Animatable(0f)
}

internal val LocalOrigamiAnchors = staticCompositionLocalOf<OrigamiAnchors?> { null }

/**
 * One row (or group) a search result can land on: records where it is, and pulses (persimmon,
 * 10%, 1 s) when it is the row the search opened.
 */
@Composable
fun OrigamiAnchor(key: String, content: @Composable () -> Unit) {
    val anchors = LocalOrigamiAnchors.current
    if (anchors == null) {
        content()
        return
    }
    val isTarget = anchors.target == key
    Box(
        modifier = Modifier
            .onGloballyPositioned { anchors.rows[key] = it }
            .then(
                if (isTarget) {
                    Modifier.drawWithContent {
                        drawContent()
                        val a = anchors.pulse.value
                        if (a > 0f) drawRect(OrigamiPersimmon.copy(alpha = 0.10f * a))
                    }
                } else {
                    Modifier
                },
            ),
    ) {
        content()
    }
}

internal val OrigamiPersimmon = Color(0xFFE8643C)

/**
 * An Origami page: its title, a back arrow (not on the inner screen's top-level detail pane), the
 * Cover | Inner pill on per-screen pages, and its sections. Opening it with [anchor] scrolls to
 * that row and pulses it.
 */
@Composable
fun OrigamiPageScreen(page: OrigamiPageId, anchor: String = "") {
    val expanded = LocalIsExpandedScreen.current
    val navController = LocalNavController.current
    val scrollState = rememberScrollState()
    val anchors = remember(page, anchor) { OrigamiAnchors(anchor) }
    val margin = with(LocalDensity.current) { 24.dp.toPx() }
    // Folded with a page that was opened on the inner screen's detail pane: back goes to the
    // Settings home rather than leaving Settings
    BackHandler(enabled = !expanded && page.parent == null && navController.previousBackStackEntry == null) {
        navController.navigate(Root) {
            popUpTo(navController.graph.id) { inclusive = true }
        }
    }
    PreferenceLayout(
        label = stringResource(page.title),
        backArrowVisible = !expanded || page.parent != null,
        perScreen = page.perScreen,
        scrollState = scrollState,
    ) {
        CompositionLocalProvider(LocalOrigamiAnchors provides anchors) {
            Column(modifier = Modifier.onGloballyPositioned { anchors.content = it }) {
                OrigamiPageContent(page)
            }
        }
    }
    if (anchor.isNotEmpty()) {
        LaunchedEffect(page, anchor) {
            val row = snapshotFlow { anchors.rows[anchor] }.filterNotNull().first()
            val content = anchors.content
            val y = if (content != null && content.isAttached && row.isAttached) {
                content.localPositionOf(row, Offset.Zero).y
            } else {
                0f
            }
            scrollState.animateScrollTo((y - margin).toInt().coerceAtLeast(0))
            anchors.pulse.snapTo(1f)
            anchors.pulse.animateTo(0f, tween(durationMillis = 1000))
        }
    }
}

/** A row that opens an Origami sub-page, with its current value as the summary. */
@Composable
fun OrigamiNavRow(
    page: OrigamiPageId,
    subtitle: String? = null,
    @StringRes label: Int = page.title,
    anchor: String = page.id,
) {
    OrigamiAnchor(anchor) {
        NavigationActionPreference(
            label = stringResource(label),
            destination = page.route,
            subtitle = subtitle,
        )
    }
}

/** A row that opens a route of its own (a picker or a whole sub-page that already exists). */
@Composable
fun OrigamiRouteRow(
    @StringRes label: Int,
    destination: PreferenceRoute,
    anchor: String,
    subtitle: String? = null,
    endWidget: (@Composable () -> Unit)? = null,
) {
    OrigamiAnchor(anchor) {
        NavigationActionPreference(
            label = stringResource(label),
            destination = destination,
            subtitle = subtitle,
            endWidget = endWidget,
        )
    }
}
