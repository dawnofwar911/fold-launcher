@file:OptIn(ExperimentalFoundationApi::class)

package app.lawnchair.hotseat

import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lawnchair.layouts.SeparateLayouts
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.views.ComposeBottomSheet
import com.android.launcher3.Launcher
import com.android.launcher3.LauncherSettings
import com.android.launcher3.LauncherState
import com.android.launcher3.R
import com.android.launcher3.model.data.AppInfo
import com.android.launcher3.model.data.FolderInfo
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.model.data.ItemInfoWithIcon
import com.android.launcher3.model.data.WorkspaceItemInfo
import com.android.launcher3.views.Snackbar
import com.google.accompanist.drawablepainter.rememberDrawablePainter

/**
 * Origami: the home dock's **tray** (Dock style Swipe-up tray, B; Two rows + pages resting at one
 * row, D). Swipe up on the dock or tap its handle; swipe down, tap outside, Home or opening an app
 * closes it (Launcher3's bottom sheet). docs/HOME_DOCK.md.
 *
 * What it shows is read from the launcher model each time it opens (nothing is watched):
 * - **Dock items the row can't show**: B, the tray's ranks after the row; D, the whole open dock
 *   (both rows, every page) in the same places it has without Rest at one row. They are the
 *   dock's own items: the tray never renumbers or moves one. Remove (long-press) is deferred
 *   behind an Undo snackbar: nothing leaves the database until the snackbar goes.
 * - B only, each if switched on: **Recent** (read-only, [HomeDockRecents]; Clear hides what's
 *   there now) and **Folders** (the home screen's folders; tap one to show its apps here).
 * - B: the **search bar** (opens app search) and the **drawer** button.
 */
object HomeDockTray {
    private const val TAG = "HomeDockTray"
    private val main = Handler(Looper.getMainLooper())

    /** One thing in the tray. */
    private class Entry(val info: ItemInfo, val label: CharSequence, val icon: Drawable?, val rank: Int, val apps: List<Entry> = emptyList())

    private class Content(
        val style: HomeDockStyle.Style,
        val layout: HomeDockStyle.Layout,
        val pinned: List<Entry>,
        val folders: List<Entry>,
        /** Every app package in the dock (row and tray), left out of Recent. */
        val dockPackages: Set<String>,
    )

    /** Opens the tray (from the handle or a swipe up on the dock; [from] is logged). */
    @JvmStatic
    fun open(launcher: Launcher, from: String) {
        val dp = launcher.deviceProfile
        val layout = dp.foldDockStyleLayout ?: return
        if (!dp.isFoldDockTray) return
        if (!launcher.isInState(LauncherState.NORMAL)) return
        val prefs = PreferenceManager.getInstance(launcher)
        val style = HomeDockStyleSettings.style(prefs)
        val options = HomeDockStyleSettings.options(prefs)
        val open = HomeDockStyle.expanded(style, dp.numShownHotseatIcons, prefs.hotseatRows.get(), prefs.dockPages.get(), options)
        Log.d(TAG, "open from $from: style ${style.key}, row ${layout.capacity}, tray ${layout.trayRanks}")
        load(launcher, style, layout) { content ->
            val recents = style == HomeDockStyle.Style.TRAY && prefs.foldHomeDockTrayRecents.get()
            show(launcher, content, open, recents)
        }
    }

    private fun load(launcher: Launcher, style: HomeDockStyle.Style, layout: HomeDockStyle.Layout, onLoaded: (Content) -> Unit) {
        val app = launcher.applicationContext
        val withFolders = style == HomeDockStyle.Style.TRAY && PreferenceManager.getInstance(app).foldHomeDockTrayFolders.get()
        // B shows the ranks past the row; D the whole open dock
        val first = if (style == HomeDockStyle.Style.TRAY) layout.capacity else 0
        // Origami: separate layouts (M2), the dock of the layout this screen shows
        val homeLayout = launcher.deviceProfile.homeLayout
        launcher.model.enqueueModelUpdateTask { _, dataModel, _ ->
            val content = runCatching {
                val items = SeparateLayouts.ofLayout(
                    app, synchronized(dataModel) { dataModel.itemsIdMap.copy() }, homeLayout,
                )
                val pinned = items
                    .filter { it.container == LauncherSettings.Favorites.CONTAINER_HOTSEAT && it.screenId in first until layout.reach }
                    .sortedBy { it.screenId }
                    .mapNotNull { entry(app, it, it.screenId) }
                val folders = if (!withFolders) {
                    emptyList()
                } else {
                    items.filterIsInstance<FolderInfo>()
                        .filter { it.container == LauncherSettings.Favorites.CONTAINER_DESKTOP }
                        .sortedWith(compareBy({ it.screenId }, { it.cellY }, { it.cellX }))
                        .mapNotNull { entry(app, it, -1) }
                }
                val dockPackages = items
                    .filter { it.container == LauncherSettings.Favorites.CONTAINER_HOTSEAT }
                    .mapNotNull { it.targetComponent?.packageName }
                    .toSet()
                Content(style, layout, pinned, folders, dockPackages)
            }.onFailure { Log.w(TAG, "tray not read", it) }.getOrNull()
            if (content != null) main.post { onLoaded(content) }
        }
    }

    private fun entry(context: android.content.Context, info: ItemInfo, rank: Int): Entry? = when (info) {
        is FolderInfo -> Entry(
            info, info.title ?: "", null, rank,
            info.getContents().mapNotNull { if (it is WorkspaceItemInfo) entry(context, it, -1) else null },
        )
        is ItemInfoWithIcon -> Entry(info, info.title ?: "", runCatching { info.newIcon(context) }.getOrNull(), rank)
        else -> null
    }

    private fun show(launcher: Launcher, content: Content, open: HomeDockStyle.Layout, showRecents: Boolean) {
        ComposeBottomSheet.show(context = launcher) {
            val sheet = this
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Grab bar
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .size(width = 28.dp, height = 4.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)),
                )
                if (content.style == HomeDockStyle.Style.TRAY) {
                    if (content.folders.isNotEmpty()) {
                        FoldersRow(launcher, content.folders) { sheet.close(true) }
                    }
                    if (showRecents) {
                        RecentsRow(launcher, open.icons, content.dockPackages) { sheet.close(true) }
                    }
                    SearchPill {
                        sheet.close(false)
                        val search = launcher.appsView.searchUiManager
                        search.setDirectFocus(true)
                        search.editText?.showKeyboard()
                        launcher.stateManager.goToState(LauncherState.ALL_APPS)
                    }
                }
                PinnedGrid(launcher, content, open, onClose = { sheet.close(true) })
            }
        }
    }

    @Composable
    private fun SectionLabel(text: String, trailing: (@Composable () -> Unit)? = null) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            trailing?.invoke()
        }
    }

    @Composable
    private fun FoldersRow(launcher: Launcher, folders: List<Entry>, onClose: () -> Unit) {
        var openFolder by remember { mutableStateOf<Long?>(null) }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionLabel(stringResource(R.string.fold_home_dock_tray_folders))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                folders.take(6).forEach { f ->
                    val selected = openFolder == f.info.id.toLong()
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(
                                if (selected) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                },
                            )
                            .combinedClickable(onClick = { openFolder = if (selected) null else f.info.id.toLong() })
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = f.label.toString().ifBlank { stringResource(R.string.fold_home_dock_tray_folder) },
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            val shown = folders.firstOrNull { it.info.id.toLong() == openFolder }
            if (shown != null) {
                IconRow(launcher, shown.apps, onClose)
            }
        }
    }

    @Composable
    private fun RecentsRow(launcher: Launcher, count: Int, pinned: Set<String>, onClose: () -> Unit) {
        var apps by remember { mutableStateOf<List<AppInfo>>(emptyList()) }
        var cleared by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            val byPkg = LinkedHashMap<String, AppInfo>()
            launcher.appsView?.appsStore?.apps?.forEach { a -> a.componentName?.packageName?.let { if (it !in byPkg) byPkg[it] = a } }
            HomeDockRecents.load(launcher, pinned, count.coerceIn(1, HomeDockStyle.TRAY_MAX_APPS), { it in byPkg }) { pkgs ->
                apps = pkgs.mapNotNull { byPkg[it] }
            }
        }
        val list = if (cleared) emptyList() else apps
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionLabel(stringResource(R.string.fold_home_dock_tray_recent)) {
                if (list.isNotEmpty()) {
                    TextButton(onClick = {
                        HomeDockRecents.clear(launcher)
                        cleared = true
                    }) { Text(stringResource(R.string.fold_home_dock_tray_clear)) }
                }
            }
            if (list.isEmpty()) {
                Text(
                    text = stringResource(R.string.fold_home_dock_tray_no_recents),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                IconRow(launcher, list.map { Entry(it, it.title ?: "", runCatching { it.newIcon(launcher) }.getOrNull(), -1) }, onClose)
            }
        }
    }

    @Composable
    private fun SearchPill(onClick: () -> Unit) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .combinedClickable(onClick = onClick)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            Text(
                text = stringResource(R.string.fold_home_dock_tray_search),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    @Composable
    private fun PinnedGrid(launcher: Launcher, content: Content, open: HomeDockStyle.Layout, onClose: () -> Unit) {
        val perRow = maxOf(1, open.icons)
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (content.style == HomeDockStyle.Style.TRAY) {
                SectionLabel(stringResource(R.string.fold_home_dock_tray_pinned))
                val cells: List<Entry?> = content.pinned
                if (cells.isEmpty()) {
                    Text(
                        text = stringResource(R.string.fold_home_dock_tray_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // In rank order, wrapped at Dock icons per row; the drawer button last
                val withDrawer = cells + listOf(null)
                withDrawer.chunked(perRow).forEach { row -> GridRow(launcher, content, row, perRow, onClose) }
            } else {
                // D: the open dock, page by page, each item in its own place (rank → page, row, column)
                val byRank = content.pinned.associateBy { it.rank }
                for (page in 0 until open.pages) {
                    for (y in 0 until open.rows) {
                        val row = (0 until open.icons).map { x -> byRank[HomeDockStyle.rank(page, x, y, open)] }
                        GridRow(launcher, content, row, perRow, onClose, emptyCells = true)
                    }
                    if (page < open.pages - 1) Spacer(Modifier.height(4.dp))
                }
            }
        }
    }

    @Composable
    private fun GridRow(
        launcher: Launcher,
        content: Content,
        row: List<Entry?>,
        perRow: Int,
        onClose: () -> Unit,
        emptyCells: Boolean = false,
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            for (i in 0 until perRow) {
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
                    val e = row.getOrNull(i)
                    when {
                        e != null -> Cell(launcher, e, removable = e.rank >= content.layout.capacity, onClose = onClose)
                        i < row.size && !emptyCells -> DrawerCell(launcher, onClose)
                        else -> Spacer(Modifier.size(56.dp))
                    }
                }
            }
        }
    }

    @Composable
    private fun IconRow(launcher: Launcher, entries: List<Entry>, onClose: () -> Unit) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            entries.take(HomeDockStyle.TRAY_MAX_APPS).forEach { e ->
                Box(modifier = Modifier.width(72.dp), contentAlignment = Alignment.TopCenter) {
                    Cell(launcher, e, removable = false, onClose = onClose)
                }
            }
        }
    }

    @Composable
    private fun Cell(launcher: Launcher, e: Entry, removable: Boolean, onClose: () -> Unit) {
        val view = LocalView.current
        var menu by remember { mutableStateOf(false) }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .combinedClickable(
                    onClick = {
                        onClose()
                        launch(launcher, view, e.info)
                    },
                    onLongClick = { if (removable) menu = true },
                )
                .padding(4.dp)
                .semantics { contentDescription = e.label.toString() },
        ) {
            if (e.icon != null) {
                Image(painter = rememberDrawablePainter(e.icon), contentDescription = null, modifier = Modifier.size(52.dp))
            } else {
                Box(
                    Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                )
            }
            Text(
                text = e.label.toString(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.width(68.dp),
            )
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.fold_home_dock_tray_remove)) },
                    onClick = {
                        menu = false
                        onClose()
                        remove(launcher, e.info)
                    },
                )
            }
        }
    }

    @Composable
    private fun DrawerCell(launcher: Launcher, onClose: () -> Unit) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .combinedClickable(onClick = {
                    onClose()
                    launcher.stateManager.goToState(LauncherState.ALL_APPS)
                })
                .padding(4.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Apps, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(
                text = stringResource(R.string.fold_home_dock_tray_all_apps),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }

    private fun launch(launcher: Launcher, view: View, info: ItemInfo) {
        val intent = info.intent ?: return
        runCatching { launcher.startActivitySafely(view, intent, info) }
            .onFailure { Log.w(TAG, "not opened: ${info.targetComponent}", it) }
    }

    /**
     * Removes a tray item from the dock, deferred: the snackbar's Undo keeps it, and only when the
     * snackbar goes without Undo is it deleted from the database (nothing else moves).
     */
    private fun remove(launcher: Launcher, info: ItemInfo) {
        var undone = false
        Log.d(TAG, "remove offered: id ${info.id} rank ${info.screenId}")
        Snackbar.show(
            launcher,
            launcher.getString(R.string.fold_home_dock_tray_removed),
            R.string.undo,
            {
                if (!undone) {
                    launcher.modelWriter.deleteItemFromDatabase(info, "Origami dock tray: removed by the user")
                    Log.d(TAG, "removed: id ${info.id} rank ${info.screenId}")
                }
            },
            {
                undone = true
                Log.d(TAG, "remove undone: id ${info.id}")
            },
        )
    }

    /**
     * Adds [source] (an app from Home or the drawer) to the tray's first free rank, with Undo.
     * Nothing else in the dock moves. Returns false when the tray is full.
     */
    @JvmStatic
    fun add(launcher: Launcher, source: ItemInfo) {
        val dp = launcher.deviceProfile
        val layout = dp.foldDockStyleLayout ?: return
        if (!dp.isFoldDockTray) return
        val homeLayout = dp.homeLayout // Origami: separate layouts (M2), this screen's dock
        launcher.model.enqueueModelUpdateTask { _, dataModel, _ ->
            val used = synchronized(dataModel) {
                SeparateLayouts.ofLayout(launcher, dataModel.itemsIdMap.copy(), homeLayout)
                    .filter { it.container == LauncherSettings.Favorites.CONTAINER_HOTSEAT }
                    .map { it.screenId }
            }
            val rank = HomeDockStyle.firstFreeTrayRank(layout, used)
            main.post {
                if (rank < 0) {
                    Snackbar.show(launcher, launcher.getString(R.string.fold_home_dock_tray_full), null)
                    return@post
                }
                val item = when (source) {
                    is AppInfo -> source.makeWorkspaceItem(launcher)
                    is WorkspaceItemInfo -> WorkspaceItemInfo(source).also { it.id = ItemInfo.NO_ID }
                    else -> null
                } ?: return@post
                val hotseat = launcher.hotseat
                launcher.modelWriter.addItemToDatabase(
                    item, LauncherSettings.Favorites.CONTAINER_HOTSEAT, rank,
                    hotseat.getCellXFromOrder(rank), hotseat.getCellYFromOrder(rank),
                )
                Log.d(TAG, "added ${item.targetComponent} at tray rank $rank")
                Snackbar.show(
                    launcher,
                    launcher.getString(R.string.fold_home_dock_tray_added),
                    R.string.undo,
                    null,
                ) { launcher.modelWriter.deleteItemFromDatabase(item, "Origami dock tray: add undone") }
            }
        }
    }
}
