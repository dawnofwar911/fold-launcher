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

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.lawnchair.ui.preferences.destinations

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CallToAction
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Search as OutlinedSearch
import androidx.compose.material.icons.outlined.SettingsBackupRestore
import androidx.compose.material.icons.outlined.Swipe
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RichTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.ui.preferences.LocalIsExpandedScreen
import app.lawnchair.ui.preferences.LocalNavController
import app.lawnchair.ui.preferences.components.NavigationActionPreference
import app.lawnchair.ui.preferences.components.ScreenOnlyGate
import app.lawnchair.ui.preferences.components.closedPhoneIcon
import app.lawnchair.ui.preferences.components.layout.LocalOrigamiRowDecor
import app.lawnchair.ui.preferences.components.layout.OrigamiRowDecor
import app.lawnchair.ui.preferences.components.layout.PreferenceLayout
import app.lawnchair.ui.preferences.components.openPhoneIcon
import app.lawnchair.ui.preferences.components.rememberPerScreenSheet
import app.lawnchair.ui.preferences.navigation.AppDrawer
import app.lawnchair.ui.preferences.navigation.AppDrawerFolder
import app.lawnchair.ui.preferences.navigation.AppDrawerHiddenApps
import app.lawnchair.ui.preferences.navigation.BackupAndRestore
import app.lawnchair.ui.preferences.navigation.DebugMenu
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
 * Origami: the Settings pages (work/settings-design/PLAN.md). Entries on the Settings home (Home
 * screen, App drawer, Search, Glance & Feed, Look, Gestures, Origami Dock, Backup & import, then
 * About & troubleshooting on its own card), each a short page of a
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
    /**
     * The one screen the whole page is used on (ScreenOnly), or null: on the other screen the page
     * is shown and editable as usual under one grey subtitle, "Applies to the inner screen", and
     * the rows that open it say "Inner screen" in grey ([ScreenOnlyGate]).
     */
    val screenOnly: ScreenScope.Screen? = null,
    /** Only means something on a phone that folds: hidden on any other device (FoldDevice). */
    val foldOnly: Boolean = false,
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

    /** B+ stage 3: Glance size with a Now / After preview and Apply (was a sheet). One value for both screens. */
    GLANCE_SIZE("glance/size", R.string.origami_glance_size_and_position, GLANCE, perScreen = false),

    LOOK("look", R.string.origami_card_look, perScreen = false),
    LOOK_ICON_DETAILS("look/icon-details", R.string.origami_page_icon_details, LOOK, perScreen = false),
    LOOK_UNFOLD("look/unfold", R.string.fold_unfold_animation_label, LOOK, perScreen = false, screenOnly = ScreenScope.Screen.INNER, foldOnly = true),
    LOOK_FONTS("look/fonts", R.string.font_label, LOOK, perScreen = false),
    LOOK_GLASS("look/glass", R.string.glass_blur_label, LOOK),

    GESTURES("gestures", R.string.origami_card_gestures),
    GESTURES_RECENTS("gestures/recents", R.string.quickstep_label, GESTURES),

    /** Origami Dock (work/dock-design/DESIGN.md §9): inner screen only, so no Cover | Inner pill. */
    DOCK("dock", R.string.origami_dock_title, perScreen = false, screenOnly = ScreenScope.Screen.INNER),

    /** Origami Dock › Pinned apps › Custom: choose and order the dock's own list (stage 1). */
    DOCK_PINNED("dock/pinned", R.string.origami_dock_pinned_choose, DOCK, perScreen = false, screenOnly = ScreenScope.Screen.INNER),

    /** Backup & import (Option C, 1 Jan 2027): backup and restore, other launchers, undo. */
    BACKUP("backup", R.string.origami_backup_import_title, perScreen = false),

    /** Every safety backup but the newest (that one is the Undo row). */
    BACKUP_OLDER("backup/older", R.string.origami_older_safety_backups, BACKUP, perScreen = false),

    /**
     * About & troubleshooting (Option C): the app, Updates, Troubleshooting (Share debug logs, Run
     * setup again, Developer options once unlocked), Sister apps, Credits and legal. Opened by the
     * Settings home's own About card (route About).
     */
    ABOUT("about", R.string.origami_about_title, perScreen = false),

    /** Everything about updates in one place (channel, check, download, install, daily check). */
    ABOUT_UPDATES("about/updates", R.string.origami_updates_title, ABOUT, perScreen = false),

    /** Developer options (work/settings-design/developer-audit.md, mockups v2/39). */
    ABOUT_DEVELOPER("about/developer", R.string.origami_debug_menu, ABOUT, perScreen = false),
    ABOUT_DEVELOPER_TOOLS("about/developer/tools", R.string.origami_dev_page_tools, ABOUT_DEVELOPER, perScreen = false),
    ;

    val top: OrigamiPageId get() = parent?.top ?: this

    val route: OrigamiPage get() = OrigamiPage(id)

    companion object {
        fun of(id: String): OrigamiPageId = entries.firstOrNull { it.id == id } ?: OrigamiLegacyPages.redirect(id, "")?.let { r -> entries.firstOrNull { it.id == r.id } } ?: HOME
    }
}

/** The Settings home's entries, in its three cards. */
enum class OrigamiEntry(
    val page: OrigamiPageId,
    @StringRes val summary: Int,
    val icon: ImageVector,
    val card: Int,
    /** A small tag after the name ("New"). */
    @StringRes val badge: Int? = null,
) {
    HOME(OrigamiPageId.HOME, R.string.origami_entry_home_summary, Icons.Outlined.Home, 0),
    APPS(OrigamiPageId.APPS, R.string.origami_entry_apps_summary, Icons.Outlined.Apps, 0),
    SEARCH(OrigamiPageId.SEARCH, R.string.origami_entry_search_summary, Icons.Outlined.OutlinedSearch, 0),
    GLANCE(OrigamiPageId.GLANCE, R.string.origami_entry_glance_summary, Icons.Outlined.AutoAwesome, 0),
    LOOK(OrigamiPageId.LOOK, R.string.origami_entry_look_summary, Icons.Outlined.Palette, 1),
    GESTURES(OrigamiPageId.GESTURES, R.string.origami_entry_gestures_summary, Icons.Outlined.Swipe, 1),
    DOCK(OrigamiPageId.DOCK, R.string.origami_dock_entry_summary, Icons.Outlined.CallToAction, 1, badge = R.string.origami_dock_new),
    BACKUP(OrigamiPageId.BACKUP, R.string.origami_backup_import_summary, Icons.Outlined.SettingsBackupRestore, 2),
}

/**
 * The Origami page (and row anchor) an old route now opens, or null for a page of its own
 * (pickers, About, the debug menu). Pickers that are whole sub-pages (Hidden apps, Suggestions,
 * Drawer folders, Pop-up menu, Icon pack, Themed icons) keep their own routes.
 */
fun origamiPageForOldRoute(route: PreferenceRoute): OrigamiPage? = when (route) {
    is OrigamiPage -> OrigamiLegacyPages.resolve(route)
    is HomeScreen -> OrigamiPageId.HOME.route
    is Dock -> OrigamiPageId.HOME_DOCK.route
    is Folders -> OrigamiPageId.HOME_FOLDERS.route
    is AppDrawer -> OrigamiPageId.APPS.route
    is Search -> OrigamiPageId.SEARCH.route
    is Smartspace -> OrigamiPageId.GLANCE.route
    is General -> OrigamiPageId.LOOK.route
    is GlassBlur -> OrigamiPageId.LOOK_GLASS.route
    is GeneralAdvancedIcons -> OrigamiPageId.LOOK_ICON_DETAILS.route
    is Gestures -> OrigamiPageId.GESTURES.route
    is Quickstep -> OrigamiPageId.GESTURES_RECENTS.route
    is BackupAndRestore -> OrigamiPageId.BACKUP.route
    is ExperimentalFeatures -> OrigamiPage(OrigamiPageId.ABOUT_DEVELOPER.id, "gnc")
    is DebugMenu -> OrigamiPageId.ABOUT_DEVELOPER.route
    is app.lawnchair.ui.preferences.navigation.About -> OrigamiPageId.ABOUT.route
    else -> null
}

/**
 * Pages (and rows) that moved: an old page id, from a link made before the move, opens the page
 * and row that now holds it. Only ids that are no longer pages are redirected.
 */
object OrigamiLegacyPages {
    private val BACKUP_ROWS = setOf("create_backup", "restore_backup", "restore_nova", "import_layout", "undo_import", "older_backups", "glance_resize_restore")

    fun redirect(id: String, anchor: String): OrigamiPage? {
        if (OrigamiPageId.entries.any { it.id == id }) return null
        return when (id) {
            // System (split, Option C): its backup rows went to Backup & import, the rest to About
            "system" -> when (anchor) {
                in BACKUP_ROWS -> OrigamiPage(OrigamiPageId.BACKUP.id, anchor)
                "safety_backups" -> OrigamiPage(OrigamiPageId.BACKUP.id, "undo_import")
                "system/updates", "updates" -> OrigamiPage(OrigamiPageId.ABOUT.id, "updates")
                "auto_update" -> OrigamiPage(OrigamiPageId.ABOUT_UPDATES.id, "auto_update")
                "setup_again" -> OrigamiPage(OrigamiPageId.ABOUT.id, "setup_again")
                "developer", "system/advanced", "system/advanced/developer" -> OrigamiPage(OrigamiPageId.ABOUT.id, "developer")
                else -> OrigamiPage(OrigamiPageId.BACKUP.id, "")
            }
            "system/safety-backups" -> OrigamiPage(OrigamiPageId.BACKUP_OLDER.id, anchor)
            // System › Advanced (removed): its switch is in Developer options › Experimental, Developer options in About
            "system/advanced" -> when (anchor) {
                "system/advanced/developer", "developer" -> OrigamiPage(OrigamiPageId.ABOUT.id, "developer")
                else -> OrigamiPage(OrigamiPageId.ABOUT_DEVELOPER.id, "gnc")
            }
            "system/updates" -> OrigamiPage(OrigamiPageId.ABOUT_UPDATES.id, anchor)
            "system/advanced/developer" -> resolve(OrigamiPage(OrigamiPageId.ABOUT_DEVELOPER.id, anchor))
            "system/advanced/developer/tools" -> resolve(OrigamiPage(OrigamiPageId.ABOUT_DEVELOPER_TOOLS.id, anchor))
            else -> null
        }
    }

    /** [route] with a moved page or row sent to where it is now (anything else as it is). */
    fun resolve(route: OrigamiPage): OrigamiPage {
        redirect(route.id, route.anchor)?.let { return it }
        return when {
            // Rows that moved off a page that is still there
            route.id == OrigamiPageId.ABOUT_DEVELOPER.id && route.anchor == "share_logs" -> OrigamiPage(OrigamiPageId.ABOUT.id, "share_logs")
            // Use GestureNavContract API: Look › Motion until 2 Jan 2027, now Developer options › Experimental
            route.id == OrigamiPageId.LOOK.id && route.anchor == "gnc" -> OrigamiPage(OrigamiPageId.ABOUT_DEVELOPER.id, "gnc")
            route.id == OrigamiPageId.ABOUT_DEVELOPER_TOOLS.id && route.anchor == "reimport" -> OrigamiPage(OrigamiPageId.BACKUP.id, "import_layout")
            else -> route
        }
    }
}

/** Which Settings home entry [route] belongs to (the inner screen's list highlights it). */
fun origamiEntryOf(route: PreferenceRoute?): OrigamiEntry? {
    val page = when (route) {
        null, is Root -> return null
        is AppDrawerHiddenApps, is AppDrawerFolder, is Predictions -> OrigamiPageId.APPS
        is app.lawnchair.ui.preferences.navigation.AppDrawerAppListToFolder,
        is app.lawnchair.ui.preferences.navigation.DismissedPredictionApps,
        -> OrigamiPageId.APPS
        is HomeScreenPopupEditor, is app.lawnchair.ui.preferences.navigation.HomeScreenGrid -> OrigamiPageId.HOME
        is DockSearchProvider, is app.lawnchair.ui.preferences.navigation.SearchProviderPreference -> OrigamiPageId.SEARCH
        is GeneralIconPack, is GeneralThemedIcons -> OrigamiPageId.LOOK
        is app.lawnchair.ui.preferences.navigation.GeneralFontSelection,
        is app.lawnchair.ui.preferences.navigation.GeneralIconShape,
        is app.lawnchair.ui.preferences.navigation.GeneralCustomIconShapeCreator,
        -> OrigamiPageId.LOOK
        // Origami: pages opened from outside Settings keep their entry selected on the inner screen
        is app.lawnchair.ui.preferences.navigation.SmartspaceWidget -> OrigamiPageId.GLANCE
        is app.lawnchair.ui.preferences.navigation.GesturesPickApp -> OrigamiPageId.GESTURES
        is app.lawnchair.ui.preferences.navigation.CreateBackup,
        is app.lawnchair.ui.preferences.navigation.RestoreBackup,
        is app.lawnchair.ui.preferences.navigation.RestoreNovaBackup,
        is app.lawnchair.ui.preferences.navigation.ImportLayout,
        -> OrigamiPageId.BACKUP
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

    /** The page's scroll, for a preview pinned at its top ([OrigamiPinnedPreview]). */
    var scroll: androidx.compose.foundation.ScrollState? = null

    /** The height of a preview pinned at the page's top, in px (a search landing scrolls past it). */
    var pinnedPx: Float = 0f
}

internal val LocalOrigamiAnchors = staticCompositionLocalOf<OrigamiAnchors?> { null }

/** The Origami page being drawn (its rows look up their settings by it). */
internal val LocalOrigamiPage = compositionLocalOf<OrigamiPageId?> { null }

/**
 * One row (or group) of an Origami page, as the settings mockups draw it: its [icon] (outlined,
 * at the start of the first row that takes one), the persimmon dot after its title when one of
 * its per-screen settings differs on the other screen (with a tooltip: the other value, Match,
 * Compare all), and its choices as connected buttons when [segmented]. It also records where the
 * row is, and pulses (persimmon, 10%, 1 s) when it is the row a search opened.
 *
 * [keys] are the stored settings the row shows (by default the ones [OrigamiSettingsKeys] has
 * for it on this page), for the dot.
 */
@Composable
fun OrigamiAnchor(
    key: String,
    icon: ImageVector? = null,
    segmented: Boolean = false,
    keys: List<String>? = null,
    tone: OrigamiRowDecor.Tone = OrigamiRowDecor.Tone.NORMAL,
    /**
     * The one screen the row's setting is used on (ScreenOnly), or null for both: on the other
     * screen the row is shown and editable with a grey "Inner screen" hint ([ScreenOnlyGate]).
     */
    screenOnly: ScreenScope.Screen? = null,
    /**
     * Only means something on a phone that folds (FoldDevice.FOLD_ONLY_KEYS): the row isn't
     * drawn on any other device. Its search entry says [OrigamiRowCondition.FOLDABLE].
     */
    foldOnly: Boolean = false,
    /**
     * B+: whether the row's own control may be split per screen while the screens are separate
     * ([SplitScreenRow]); false for rows that only open another page.
     */
    splittable: Boolean = true,
    content: @Composable () -> Unit,
) {
    // A device that doesn't fold is one screen (FoldDevice, DESIGN.md 4.7): fold options and
    // rows for the other size of screen aren't drawn; their values are kept
    if (foldOnly && !app.lawnchair.preferences.FoldDevice.isFoldable) return
    if (!app.lawnchair.ui.preferences.components.rememberScreenOnlyApplies(screenOnly)) return
    val page = LocalOrigamiPage.current
    val rowKeys = remember(page, key, keys) {
        keys ?: page?.let { OrigamiSettingsKeys.keysOf(it, key) }.orEmpty()
    }
    val ui by ScreenScope.uiState.collectAsState()
    // B+: no differs dots (a split row shows both values instead)
    val decor = remember(icon, segmented, tone) { OrigamiRowDecor(icon, false, segmented, tone) }
    val splitKeys = if (splittable && ui.enabled && screenOnly == null && rowKeys.isNotEmpty()) splitKeysOf(rowKeys) else emptyList()
    CompositionLocalProvider(LocalOrigamiRowDecor provides decor) {
        // Used on one screen only: shown on both, with a grey hint on the other screen (not
        // repeated on a page that is itself for that screen: its subtitle says it)
        ScreenOnlyGate(screenOnly, showHint = page?.screenOnly != screenOnly) {
            if (splitKeys.isEmpty()) {
                AnchorBox(key, content)
            } else {
                AnchorBox(key) { SplitScreenRow(rowKeys, splitKeys, content) }
            }
        }
    }
}

@Composable
private fun AnchorBox(key: String, content: @Composable () -> Unit) {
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

/**
 * The differs dot's tooltip for [keys] (settings that differ): the other screen's value, "Use …
 * on both" (Match: the value on the screen being edited goes to the other one too) and Compare
 * all (the per-screen sheet). On paper, in navy, like the mockup.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun origamiDotTooltip(keys: List<String>): @Composable androidx.compose.material3.TooltipScope.(dismiss: () -> Unit) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val openSheet = rememberPerScreenSheet()
    return { dismiss ->
        val ui = ScreenScope.uiState.value
        val editing = ui.editing
        val key = keys.first()
        val (here, there) = OrigamiDiffers.values(context, key, editing)
        val otherIsInner = editing == ScreenScope.Screen.COVER
        RichTooltip(
            colors = TooltipDefaults.richTooltipColors(
                containerColor = OrigamiPaper,
                contentColor = OrigamiNavy,
                titleContentColor = OrigamiNavy,
                actionContentColor = OrigamiPersimmon,
            ),
            action = {
                Row {
                    TextButton(onClick = {
                        OrigamiDiffers.match(context, scope, keys, editing)
                        dismiss()
                    }) {
                        Text(stringResource(R.string.origami_differs_use_on_both, here), color = OrigamiPersimmon)
                    }
                    TextButton(onClick = {
                        dismiss()
                        openSheet()
                    }) {
                        Text(stringResource(R.string.origami_differs_compare_all), color = OrigamiNavy.copy(alpha = 0.8f))
                    }
                }
            },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                Icon(
                    imageVector = if (otherIsInner) openPhoneIcon else closedPhoneIcon,
                    contentDescription = null,
                    tint = OrigamiNavy.copy(alpha = 0.7f),
                    modifier = Modifier.padding(end = 10.dp),
                )
                Text(
                    text = stringResource(if (otherIsInner) R.string.origami_inner_screen else R.string.origami_cover_screen),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(16.dp))
                Text(text = there, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** The crane's paper and navy (Origami's tooltip and per-screen colours). */
internal val OrigamiPaper = Color(0xFFECE4D6)
internal val OrigamiNavy = Color(0xFF1C2A50)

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
    anchors.scroll = scrollState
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
        val differing = rememberOrigamiDiffering()
        CompositionLocalProvider(
            LocalOrigamiAnchors provides anchors,
            LocalOrigamiPage provides page,
            LocalOrigamiDiffering provides differing,
        ) {
            Column(modifier = Modifier.onGloballyPositioned { anchors.content = it }) {
                // A page used on one screen only: shown and editable on both, with one grey
                // subtitle on the other screen ("Applies to the inner screen")
                ScreenOnlyGate(page.screenOnly, page = true) {
                    OrigamiPageContent(page)
                }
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
            // A preview pinned at the page's top stays over the rows: land under it
            scrollState.animateScrollTo((y - margin - anchors.pinnedPx).toInt().coerceAtLeast(0))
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
    icon: ImageVector? = null,
) {
    // Its dot: a setting on the page it opens (or under it) differs; a page for one screen says so
    OrigamiAnchor(anchor, icon = icon, keys = remember(page) { OrigamiSettingsKeys.keysUnder(page) }, screenOnly = page.screenOnly, foldOnly = page.foldOnly, splittable = false) {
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
    icon: ImageVector? = null,
    tone: OrigamiRowDecor.Tone = OrigamiRowDecor.Tone.NORMAL,
) {
    val opens = (destination as? OrigamiPage)?.let { OrigamiPageId.of(it.id) }
    val opensKeys = remember(opens) { opens?.let { OrigamiSettingsKeys.keysUnder(it) } }
    OrigamiAnchor(anchor, icon = icon, keys = opensKeys, tone = tone, screenOnly = opens?.screenOnly, foldOnly = opens?.foldOnly == true, splittable = false) {
        NavigationActionPreference(
            label = stringResource(label),
            destination = destination,
            subtitle = subtitle,
            endWidget = endWidget,
        )
    }
}
