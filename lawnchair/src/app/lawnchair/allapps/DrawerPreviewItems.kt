/*
 * Copyright (C) 2027 dawnofwar911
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

package app.lawnchair.allapps

import android.content.Context
import android.graphics.drawable.Drawable
import android.os.Process
import android.util.Log
import app.lawnchair.data.folder.FolderEntry
import app.lawnchair.data.folder.service.FolderService
import app.lawnchair.util.categorizeAppsWithSystemAndGoogle
import com.android.launcher3.LauncherAppState
import com.android.launcher3.model.data.AppInfo
import kotlin.coroutines.resume
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Origami: the first apps of the drawer for App drawer's preview, read once from the launcher
 * model (nothing is written or watched). Icons are the launcher's own, so the icon pack, themed
 * icons and shapes match the drawer.
 *
 * Both drawer styles are read, so switching List | Folders redraws at once:
 * - [Snapshot.list]: List, as LawnchairAlphabeticalAppsList lays it out: your drawer folders first
 *   (App drawer › Folders), then the apps by name, without the ones in a folder.
 * - [Snapshot.folders]: Folders, the drawer's automatic categories (System, Google, then
 *   Flowerpot's): a category of one app is that app, the rest are folders.
 *
 * Hidden apps and work or private space apps are left out, as the drawer's main tab does.
 */
object DrawerPreviewItems {

    private const val TAG = "FoldDrawerPreview"

    /** An app ([icon]) or a folder ([folderIcons], its first few apps) in the preview. */
    class Tile(
        val label: CharSequence?,
        val icon: Drawable?,
        val folderIcons: List<Drawable?>? = null,
    ) {
        val isFolder: Boolean get() = folderIcons != null
    }

    class Snapshot(val list: List<Tile>, val folders: List<Tile>) {
        val isEmpty: Boolean get() = list.isEmpty() && folders.isEmpty()

        companion object {
            val EMPTY = Snapshot(emptyList(), emptyList())
        }
    }

    /** Icons drawn inside a folder tile. */
    private const val FOLDER_PREVIEW_ICONS = 4

    /**
     * Up to [max] tiles of each style. [hiddenApps] are component keys (Hidden apps);
     * [hideSingleAppFolders] and [folderAppsHidden] are App drawer › Folders' own options.
     * Returns [Snapshot.EMPTY] when the model can't be read (Settings opened before the launcher).
     */
    suspend fun load(
        context: Context,
        max: Int,
        hiddenApps: Set<String>,
        hideSingleAppFolders: Boolean,
        folderAppsHidden: Boolean,
    ): Snapshot {
        val app = context.applicationContext ?: context
        val folders = runCatching {
            withTimeoutOrNull(FOLDERS_TIMEOUT_MS) { FolderService.INSTANCE.get(app).getFoldersFlow().first() }
        }.onFailure { Log.w(TAG, "drawer preview: drawer folders not read", it) }.getOrNull().orEmpty()
        val model = runCatching { LauncherAppState.INSTANCE.get(app).model }.getOrNull() ?: return Snapshot.EMPTY
        return try {
            suspendCancellableCoroutine { cont ->
                model.loadAsync { data ->
                    if (data == null) {
                        if (cont.isActive) cont.resume(Snapshot.EMPTY)
                        return@loadAsync
                    }
                    model.enqueueModelUpdateTask { _, _, apps ->
                        val snapshot = try {
                            val me = Process.myUserHandle()
                            val all = apps.data
                                .filter { it.user == me && it.toComponentKey().toString() !in hiddenApps }
                                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title?.toString().orEmpty() })
                            Snapshot(
                                list = listTiles(app, all, folders, max, hideSingleAppFolders, folderAppsHidden),
                                folders = categoryTiles(app, all, max),
                            )
                        } catch (t: Throwable) {
                            Log.w(TAG, "drawer preview: apps not read", t)
                            Snapshot.EMPTY
                        }
                        if (cont.isActive) cont.resume(snapshot)
                    }
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "drawer preview: launcher model not available", t)
            Snapshot.EMPTY
        }
    }

    private fun listTiles(
        context: Context,
        apps: List<AppInfo>,
        folders: List<FolderEntry>,
        max: Int,
        hideSingleAppFolders: Boolean,
        folderAppsHidden: Boolean,
    ): List<Tile> {
        val byKey = apps.associateBy { it.toComponentKey().toString() }
        val out = ArrayList<Tile>()
        val inFolders = HashSet<AppInfo>()
        val minSize = if (hideSingleAppFolders) 2 else 1
        folders.filter { !it.hide }.sortedBy { it.rank }.forEach { folder ->
            val members = folder.itemComponentKeys.mapNotNull { byKey[it] }.distinct()
            if (members.size < minSize) return@forEach
            inFolders += members
            if (out.size < max) out += folderTile(context, folder.title, members)
        }
        apps.forEach { a ->
            if (out.size >= max) return out
            if (folderAppsHidden && a in inFolders) return@forEach
            out += appTile(context, a)
        }
        return out
    }

    private fun categoryTiles(context: Context, apps: List<AppInfo>, max: Int): List<Tile> {
        val categories = runCatching { categorizeAppsWithSystemAndGoogle(apps, context) }
            .onFailure { Log.w(TAG, "drawer preview: categories not read", it) }
            .getOrNull() ?: return emptyList()
        val out = ArrayList<Tile>()
        for ((name, members) in categories) {
            if (out.size >= max) break
            out += if (members.size == 1) appTile(context, members.first()) else folderTile(context, name, members)
        }
        return out
    }

    private fun appTile(context: Context, a: AppInfo) =
        Tile(a.title, runCatching { a.newIcon(context) }.getOrNull())

    private fun folderTile(context: Context, title: CharSequence?, members: List<AppInfo>) =
        Tile(title, null, members.take(FOLDER_PREVIEW_ICONS).map { runCatching { it.newIcon(context) }.getOrNull() })

    private const val FOLDERS_TIMEOUT_MS = 2_000L
}
