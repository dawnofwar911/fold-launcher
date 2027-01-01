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

package app.lawnchair.hotseat

import android.content.Context
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.Log
import app.lawnchair.layouts.HomeLayouts
import app.lawnchair.layouts.SeparateLayouts
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherSettings
import com.android.launcher3.model.data.FolderInfo
import com.android.launcher3.model.data.WorkspaceItemInfo

/**
 * Origami: the Home dock's items for the Dock style picker's previews, read once from the launcher
 * model (nothing is written or watched), plus the recent apps Split dock would show. Icons are the
 * launcher's own, so the icon pack, themed icons and shapes match Home.
 */
object HomeDockPreviewItems {

    private const val TAG = "FoldHomeDock"
    private val main = Handler(Looper.getMainLooper())

    /** A dock item at its rank: an app or shortcut's icon, or a folder ([folder], no icon). */
    class Item(val icon: Drawable?, val label: CharSequence?, val folder: Boolean = false)

    /** [items] by rank (hotseat screenId; null = empty rank); [recents] Split dock's recent-app icons. */
    class Snapshot(val items: List<Item?>, val recents: List<Drawable?>) {
        companion object {
            val EMPTY = Snapshot(emptyList(), emptyList())
        }
    }

    /**
     * The dock items, at most [maxRanks] ranks, and up to [recents] recent apps. [onLoaded] runs
     * on the main thread, with [Snapshot.EMPTY] when the model can't be read.
     *
     * Origami: separate layouts (M2), [layout] is whose dock is shown (the inner screen's for the
     * Dock style picker); with "Same home screen on both screens" on, the one shared dock.
     */
    fun load(context: Context, maxRanks: Int, recents: Int, layout: Int = HomeLayouts.INNER, onLoaded: (Snapshot) -> Unit) {
        val app = context.applicationContext
        val model = runCatching { LauncherAppState.INSTANCE.get(app).model }.getOrNull()
        if (model == null) {
            onLoaded(Snapshot.EMPTY)
            return
        }
        try {
            model.loadAsync { data ->
                if (data == null) {
                    main.post { onLoaded(Snapshot.EMPTY) }
                    return@loadAsync
                }
                model.enqueueModelUpdateTask { _, dataModel, apps ->
                    val read = try {
                        val all = SeparateLayouts.ofLayout(app, synchronized(dataModel) { dataModel.itemsIdMap.copy() }, layout)
                        val dock = all.filter { it.container == LauncherSettings.Favorites.CONTAINER_HOTSEAT }
                        val byRank = arrayOfNulls<Item>(maxRanks.coerceAtLeast(0))
                        val pinned = HashSet<String>()
                        dock.forEach { info ->
                            val rank = info.screenId
                            (info as? WorkspaceItemInfo)?.targetComponent?.packageName?.let { pinned += it }
                            if (rank !in byRank.indices || byRank[rank] != null) return@forEach
                            byRank[rank] = when (info) {
                                is FolderInfo -> Item(null, info.title, folder = true)
                                is WorkspaceItemInfo -> Item(runCatching { info.newIcon(app) }.getOrNull(), info.title)
                                else -> null
                            }
                        }
                        val icons = HashMap<String, Drawable?>()
                        apps.data.forEach { a ->
                            val pkg = a.componentName?.packageName ?: return@forEach
                            if (pkg !in icons) icons[pkg] = runCatching { a.newIcon(app) }.getOrNull()
                        }
                        Triple(byRank.toList(), pinned, icons)
                    } catch (t: Throwable) {
                        Log.w(TAG, "dock style previews: dock items not read", t)
                        null
                    }
                    main.post {
                        if (read == null) {
                            onLoaded(Snapshot.EMPTY)
                            return@post
                        }
                        val (items, pinned, icons) = read
                        HomeDockRecents.load(app, pinned, recents, { it in icons }) { list ->
                            onLoaded(Snapshot(items, list.map { icons[it] }))
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "dock style previews: launcher model not available", t)
            onLoaded(Snapshot.EMPTY)
        }
    }
}
