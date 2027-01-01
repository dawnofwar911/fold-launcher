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

package app.lawnchair.backup.preview

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.Log
import com.android.launcher3.LauncherAppState
import com.android.launcher3.model.data.WorkspaceItemInfo
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Origami: icons for the home previews, the launcher's own where it has them (so the icon pack,
 * themed icons and shapes match Home), else the app's icon from the system, else a stored icon.
 * Keys are [HomePreviewKeys]; a key nothing matches is left out (the preview draws a quiet dot).
 */
object HomePreviewIcons {

    private const val TAG = "FoldBackupPreview"
    private const val MODEL_WAIT_MS = 4_000L

    suspend fun load(context: Context, keys: Set<String>, blobs: Map<String, ByteArray>): Map<String, Drawable> {
        if (keys.isEmpty()) return emptyMap()
        val app = context.applicationContext
        val out = HashMap<String, Drawable>()
        val fromModel = withTimeoutOrNull(MODEL_WAIT_MS) { modelIcons(app) }.orEmpty()
        withContext(Dispatchers.IO) {
            keys.forEach { key ->
                val icon = when {
                    key.startsWith(HomePreviewKeys.BLOB) -> blobs[key]?.let { bytes ->
                        runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
                            ?.let { BitmapDrawable(app.resources, it) }
                    }
                    else -> fromModel[key] ?: HomePreviewKeys.packageOf(key)?.let { pkg ->
                        fromModel[HomePreviewKeys.pkg(pkg)] ?: runCatching { app.packageManager.getApplicationIcon(pkg) }.getOrNull()
                    }
                }
                if (icon != null) out[key] = icon
            }
        }
        Log.d(TAG, "home preview: ${out.size} of ${keys.size} icons (launcher ${fromModel.size})")
        return out
    }

    /** The launcher's icons by component and by package (the first app of each package). */
    private suspend fun modelIcons(app: Context): Map<String, Drawable> = suspendCancellableCoroutine { cont ->
        val model = runCatching { LauncherAppState.INSTANCE.get(app).model }.getOrNull()
        if (model == null) {
            cont.resume(emptyMap())
            return@suspendCancellableCoroutine
        }
        try {
            model.loadAsync { data ->
                if (data == null) {
                    if (cont.isActive) cont.resume(emptyMap())
                    return@loadAsync
                }
                model.enqueueModelUpdateTask { _, dataModel, apps ->
                    val map = HashMap<String, Drawable>()
                    try {
                        apps.data.forEach { a ->
                            val cn = a.componentName ?: return@forEach
                            val icon = runCatching { a.newIcon(app) }.getOrNull() ?: return@forEach
                            map[HomePreviewKeys.component(cn.flattenToString())] = icon
                            map.putIfAbsent(HomePreviewKeys.pkg(cn.packageName), icon)
                        }
                        // Shortcuts on home (deep shortcuts) by their app
                        val items = synchronized(dataModel) { dataModel.itemsIdMap.copy() }
                        items.forEach { info ->
                            val w = info as? WorkspaceItemInfo ?: return@forEach
                            val pkg = w.targetComponent?.packageName ?: w.intent?.`package` ?: return@forEach
                            if (HomePreviewKeys.pkg(pkg) in map) return@forEach
                            runCatching { w.newIcon(app) }.getOrNull()?.let { map[HomePreviewKeys.pkg(pkg)] = it }
                        }
                    } catch (t: Throwable) {
                        Log.w(TAG, "home preview: launcher icons not read", t)
                    }
                    if (cont.isActive) cont.resume(map)
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "home preview: launcher model not available", t)
            if (cont.isActive) cont.resume(emptyMap())
        }
    }
}
