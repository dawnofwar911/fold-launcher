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

package app.lawnchair.dock

import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.util.Log
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.util.firstBlocking
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherSettings
import com.android.launcher3.model.data.AppInfo
import com.android.launcher3.model.data.WorkspaceItemInfo

/** An app the dock can show: what launches it, its label (content description) and Origami's icon. */
class DockApp(
    val pkg: String,
    val component: ComponentName,
    val user: UserHandle,
    val label: CharSequence,
    val icon: Drawable?,
)

/**
 * The pinned apps (Origami's Home dock, in its order), the launchable apps by package, and the
 * dock drawer's list: every launcher activity in every profile Origami's drawer shows, Hidden
 * apps left out, A–Z ([DockDrawerLogic.sortedIndices]).
 */
class DockAppsSnapshot(
    val pinned: List<DockApp>,
    val apps: Map<String, DockApp>,
    val drawer: List<DockApp> = emptyList(),
) {
    val pinnedPackages: Set<String> = pinned.map { it.pkg }.toSet()

    companion object {
        val EMPTY = DockAppsSnapshot(emptyList(), emptyMap())
    }
}

/**
 * Reads the pinned apps and the app list from Origami's own launcher model, on the model thread,
 * once per reveal (nothing is watched or polled). Pinned = the Home dock (hotseat) apps in rank
 * order; folders and shortcuts in the dock are left out in v1. Icons are the launcher's, so the
 * icon pack, themed icons and shapes match Home.
 */
object DockApps {
    private val main = Handler(Looper.getMainLooper())

    fun load(context: Context, onLoaded: (DockAppsSnapshot) -> Unit) {
        val app = context.applicationContext
        val model = runCatching { LauncherAppState.INSTANCE.get(app).model }.getOrNull()
        if (model == null) {
            onLoaded(DockAppsSnapshot.EMPTY)
            return
        }
        try {
            model.loadAsync { data ->
                if (data == null) {
                    main.post { onLoaded(DockAppsSnapshot.EMPTY) }
                    return@loadAsync
                }
                model.enqueueModelUpdateTask { _, dataModel, apps ->
                    val snapshot = try {
                        val items = synchronized(dataModel) { dataModel.itemsIdMap.copy() }
                        val homePinned = items
                            .filter { it.container == LauncherSettings.Favorites.CONTAINER_HOTSEAT }
                            .filterIsInstance<WorkspaceItemInfo>()
                            .filter { it.itemType == LauncherSettings.Favorites.ITEM_TYPE_APPLICATION }
                            .sortedBy { it.screenId }
                            .mapNotNull { item ->
                                val cn = item.targetComponent ?: return@mapNotNull null
                                DockApp(cn.packageName, cn, item.user, item.title ?: cn.packageName, runCatching { item.newIcon(app) }.getOrNull())
                            }
                            .distinctBy { it.pkg to it.user }
                        val me = Process.myUserHandle()
                        val byPkg = LinkedHashMap<String, DockApp>()
                        val byComponent = HashMap<String, DockApp>()
                        apps.data.filter { it.user == me && it.componentName != null }.forEach { info: AppInfo ->
                            val cn = info.componentName ?: return@forEach
                            val d = DockApp(cn.packageName, cn, info.user, info.title ?: cn.packageName, runCatching { info.newIcon(app) }.getOrNull())
                            if (cn.packageName !in byPkg) byPkg[cn.packageName] = d
                            byComponent[cn.flattenToString()] = d
                        }
                        // Pinned apps: the Home dock, or Settings › Origami Dock › Pinned apps › Custom
                        val mode = OrigamiDock.settings(app).pinnedMode
                        val pinned = DockCustomPins.resolve(mode, homePinned, OrigamiDock.customApps(app), byComponent)
                        // The drawer: Origami's all-apps list (its icon pack, themed icons and
                        // shapes), less Settings › Hidden apps, sorted A–Z
                        val hidden = runCatching {
                            PreferenceManager2.getInstance(app).hiddenApps.get().firstBlocking()
                        }.getOrDefault(emptySet())
                        val drawerApps = apps.data
                            .filter { it.componentName != null && it.toComponentKey().toString() !in hidden }
                            .map { info ->
                                val cn = info.componentName!!
                                DockApp(cn.packageName, cn, info.user, info.title ?: cn.packageName, runCatching { info.newIcon(app) }.getOrNull())
                            }
                            .distinctBy { it.component to it.user }
                        val order = DockDrawerLogic.sortedIndices(drawerApps.map { it.label.toString() })
                        DockAppsSnapshot(pinned, byPkg, order.map { drawerApps[it] })
                    } catch (t: Throwable) {
                        Log.w(OrigamiDock.TAG, "dock apps not read", t)
                        DockAppsSnapshot.EMPTY
                    }
                    main.post { onLoaded(snapshot) }
                }
            }
        } catch (t: Throwable) {
            Log.w(OrigamiDock.TAG, "launcher model not available", t)
            onLoaded(DockAppsSnapshot.EMPTY)
        }
    }
}
