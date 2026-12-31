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

package app.lawnchair.preferences

import android.content.Context
import android.util.Log
import app.lawnchair.preferences.scope.ScreenPairs
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.LauncherPrefs

/**
 * Origami: reads and writes the dock icon and drawer column pairs ([ScreenPairs]) in storage.
 * Only the one-value keys and the Undo line are ever written here; the per-screen keys (the
 * cover's dock key names the home database) are never touched.
 */
object ScreenPairsStore {

    private const val TAG = "FoldScreenScope"

    /** Each pair's cover and inner count as the screens read them (defaults included) and its one value. */
    fun values(context: Context): Map<String, Int?> {
        val app = context.applicationContext ?: context
        val prefs = PreferenceManager.getInstance(app)
        val out = LinkedHashMap<String, Int?>()
        out[ScreenPairs.DOCK.cover] = runCatching { prefs.hotseatColumns.get() }.getOrNull()
        out[ScreenPairs.DOCK.inner] = runCatching { prefs.hotseatColumnsUnfolded.get() }.getOrNull()
        out[ScreenPairs.DOCK.same] = runCatching { prefs.foldDockIconsSame.get() }.getOrNull()
        runCatching {
            val prefs2 = PreferenceManager2.getInstance(app)
            val grid = InvariantDeviceProfile.INSTANCE.get(app).closestProfile
            out[ScreenPairs.DRAWER.cover] = prefs2.drawerColumns.firstCached(gridOption = grid)
            out[ScreenPairs.DRAWER.inner] = prefs2.drawerColumnsUnfolded.firstCached(gridOption = grid)
        }.onFailure { Log.w(TAG, "drawer columns not readable yet", it) }
        out[ScreenPairs.DRAWER.same] = runCatching { prefs.foldDrawerColumnsSame.get() }.getOrNull()
        return out
    }

    /** The pairs whose two screens' own values differ now (by cover key), for the turn-on dialog. */
    fun differing(context: Context): List<String> {
        val v = values(context)
        return ScreenPairs.ALL.filter { p ->
            val c = v[p.cover]
            val i = v[p.inner]
            c != null && i != null && c != i
        }.map { it.cover }
    }

    /**
     * "Same settings on both screens" turned on keeping [keepInner]'s values: each pair's one value
     * becomes that screen's own count. The previous one values go into the Undo line when the
     * screens differed ([recordUndo]). Raw writes: the preferences' listeners reload the grid.
     */
    fun join(context: Context, keepInner: Boolean, recordUndo: Boolean = true): Boolean = runCatching {
        val app = context.applicationContext ?: context
        val v = values(app)
        val plan = ScreenPairs.plan(
            separate = false,
            values = v + ScreenPairs.ALL.associate { it.same to -1 },
            keptInnerNote = keepInner,
        )
        val undo = ScreenPairs.ALL.filter { p -> plan.decisions.any { it.pair == p && it.differed } }
            .joinToString(";") { "${it.id}=${v[it.same] ?: -1}" }
        val editor = LauncherPrefs.getPrefs(app).edit()
        plan.put.forEach { (k, value) -> editor.putInt(k, value) }
        if (recordUndo && undo.isNotEmpty()) editor.putString(ScreenPairs.KEY_UNDO, undo)
        check(editor.commit()) { "couldn't save" }
        Log.d(TAG, "dock icons / drawer columns joined (${if (keepInner) "inner" else "cover"}): ${plan.put}")
        true
    }.onFailure { Log.e(TAG, "joining dock icons / drawer columns failed", it) }.getOrDefault(false)

    /** The Undo line of the last automatic join, or null. */
    fun pendingUndo(context: Context): String? =
        runCatching { LauncherPrefs.getPrefs(context).getString(ScreenPairs.KEY_UNDO, null) }.getOrNull()

    /** Puts back the one values the last join replaced and drops the Undo line. */
    fun undo(context: Context) {
        val sp = LauncherPrefs.getPrefs(context)
        val previous = ScreenPairs.parseUndo(sp.getString(ScreenPairs.KEY_UNDO, null))
        val editor = sp.edit()
        previous.forEach { (k, value) -> if (value > 0) editor.putInt(k, value) else editor.remove(k) }
        editor.remove(ScreenPairs.KEY_UNDO).commit()
        Log.d(TAG, "dock icons / drawer columns join undone: $previous")
    }

    /** Keeps the join and drops its Undo line. */
    fun dismissUndo(context: Context) {
        LauncherPrefs.getPrefs(context).edit().remove(ScreenPairs.KEY_UNDO).apply()
    }
}
