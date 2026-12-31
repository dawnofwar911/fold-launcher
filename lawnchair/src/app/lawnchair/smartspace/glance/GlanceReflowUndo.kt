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

package app.lawnchair.smartspace.glance

import android.content.ContentValues
import android.content.Context
import android.provider.BaseColumns
import android.util.Log
import androidx.annotation.MainThread
import androidx.annotation.WorkerThread
import app.lawnchair.preferences2.PreferenceManager2
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.Launcher
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.R
import com.android.launcher3.model.ModelDbController
import com.android.launcher3.util.GridOccupancy
import com.android.launcher3.views.Snackbar
import com.patrykmichalik.opto.core.setBlocking
import org.json.JSONArray
import org.json.JSONObject

/**
 * Origami: the safety net for a Glance size change ([GlancePlacementMigration], [GlanceReflow]).
 *
 * - Before the moves are written, where every moved item was is kept ([record], one snapshot: the
 *   last reflow), with the Glance height / width settings from before.
 * - Once home has bound ([offer], from Launcher.finishBindingItems) a snackbar says how many items
 *   moved, with Undo. Undo puts the settings back; on that load the items return to their old
 *   cells ([restoreIfAsked]) where those are still free, then the usual rules tidy the rest. Nothing
 *   is deleted either way.
 * - A size the home screen couldn't take ([refused]) puts the setting back and says so.
 */
object GlanceReflowUndo {

    private const val TAG = "GlancePlacement"
    private const val PREFS_NAME = "fold_glance_reflow"
    private const val KEY_SNAPSHOT = "snapshot"
    private const val KEY_OFFER = "offer" // "moved" or "refused"
    private const val KEY_OFFER_AT = "offer_at"
    private const val KEY_UNDO = "undo"
    private const val OFFER_FOR_MS = 120_000L

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Keeps where [moves]' items were, and the settings before ([beforeRows], [beforeWidth]). */
    @WorkerThread
    fun record(context: Context, moves: List<GlanceReflow.Move>, beforeRows: Int, beforeWidth: String, afterRows: Int, afterWidth: String) {
        val list = JSONArray()
        moves.forEach {
            list.put(
                JSONObject()
                    .put("id", it.id)
                    .put("s", it.fromScreen).put("x", it.fromX).put("y", it.fromY)
                    .put("ts", it.toScreen).put("tx", it.toX).put("ty", it.toY),
            )
        }
        val snapshot = JSONObject()
            .put("beforeRows", beforeRows).put("beforeWidth", beforeWidth)
            .put("afterRows", afterRows).put("afterWidth", afterWidth)
            .put("moves", list)
            .put("up", moves.isNotEmpty() && moves.all { it.why == GlanceReflow.WHY_UP })
        prefs(context).edit()
            .putString(KEY_SNAPSHOT, snapshot.toString())
            .putString(KEY_OFFER, "moved")
            .putLong(KEY_OFFER_AT, System.currentTimeMillis())
            .remove(KEY_UNDO)
            .commit()
        Log.i(TAG, "reflow: snapshot of ${moves.size} item(s) kept for Undo (Glance $beforeRows rows $beforeWidth -> $afterRows rows $afterWidth)")
    }

    /** The asked-for size didn't fit: the settings go back to [keptRows] / [keptWidth]. */
    @WorkerThread
    fun refused(context: Context, keptRows: Int, keptWidth: String) {
        prefs(context).edit()
            .putString(KEY_OFFER, "refused")
            .putLong(KEY_OFFER_AT, System.currentTimeMillis())
            .commit()
        setSettings(context, keptRows, keptWidth)
    }

    /** Drops the last reflow's Undo (the layout was replaced by a copy). */
    @JvmStatic
    fun forget(context: Context) {
        prefs(context).edit().remove(KEY_SNAPSHOT).remove(KEY_OFFER).remove(KEY_OFFER_AT).remove(KEY_UNDO).commit()
    }

    /** Shows the snackbar for the last reflow, once, shortly after it. */
    @MainThread
    @JvmStatic
    fun offer(launcher: Launcher) {
        val p = prefs(launcher)
        val kind = p.getString(KEY_OFFER, null) ?: return
        val at = p.getLong(KEY_OFFER_AT, 0L)
        p.edit().remove(KEY_OFFER).remove(KEY_OFFER_AT).apply()
        if (System.currentTimeMillis() - at > OFFER_FOR_MS) return
        runCatching {
            if (kind == "refused") {
                Snackbar.show(launcher, launcher.getString(R.string.glance_reflow_refused), null)
                return
            }
            val snapshot = p.getString(KEY_SNAPSHOT, null)?.let { JSONObject(it) } ?: return
            val count = snapshot.optJSONArray("moves")?.length() ?: 0
            if (count == 0) return
            val up = snapshot.optBoolean("up", false)
            val text = launcher.resources.getQuantityString(if (up) R.plurals.glance_reflow_moved_up else R.plurals.glance_reflow_moved, count, count)
            Snackbar.show(launcher, text, R.string.undo, null) { undo(launcher.applicationContext) }
        }.onFailure { Log.w(TAG, "reflow: snackbar failed", it) }
    }

    /** Whether the last reflow's snapshot is still kept (Settings' fallback "Undo last Glance resize" row). */
    @JvmStatic
    fun hasSnapshot(context: Context): Boolean = runCatching { prefs(context).contains(KEY_SNAPSHOT) }.getOrDefault(false)

    /** Undo: the settings go back to the snapshot's; the next load puts the items back. */
    fun undo(context: Context) {
        val snapshot = prefs(context).getString(KEY_SNAPSHOT, null)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return
        prefs(context).edit().putBoolean(KEY_UNDO, true).commit()
        Log.i(TAG, "reflow: Undo pressed")
        setSettings(context, snapshot.optInt("beforeRows", 1), snapshot.optString("beforeWidth", GlancePlacement.WIDTH_NORMAL), reload = true)
    }

    private fun setSettings(context: Context, rows: Int, width: String, reload: Boolean = false) {
        val app = context.applicationContext
        Thread({
            runCatching {
                val prefs2 = PreferenceManager2.getInstance(app)
                prefs2.glanceHeight.setBlocking(rows)
                prefs2.glanceWidth.setBlocking(width)
                if (reload) LauncherAppState.getInstance(app).model.forceReload()
            }.onFailure { Log.w(TAG, "reflow: putting the Glance size back failed", it) }
        }, "GlanceReflowUndo").start()
    }

    /**
     * On the load after Undo, once the settings are back to the snapshot's ([storedRows] /
     * [storedWidth]): each moved item that is still where the reflow put it goes back to its old
     * cell when that is free. Returns whether it ran (then the layout isn't shifted again).
     */
    @WorkerThread
    fun restoreIfAsked(context: Context, db: ModelDbController, storedRows: Int, storedWidth: String): Boolean {
        val p = prefs(context)
        if (!p.getBoolean(KEY_UNDO, false)) return false
        val snapshot = p.getString(KEY_SNAPSHOT, null)?.let { runCatching { JSONObject(it) }.getOrNull() }
        if (snapshot == null) {
            p.edit().remove(KEY_UNDO).apply()
            return false
        }
        // The settings may not have landed yet: wait for the load that has them
        if (snapshot.optInt("beforeRows") != storedRows || snapshot.optString("beforeWidth") != storedWidth) return false
        p.edit().remove(KEY_UNDO).remove(KEY_SNAPSHOT).apply()

        val idp = InvariantDeviceProfile.INSTANCE.get(context)
        val moves = snapshot.optJSONArray("moves") ?: JSONArray()
        val items = GlancePlacementMigration.readDesktopItems(db).associateBy { it.id }
        val back = ArrayList<Pair<GlancePlacementMigration.Item, JSONObject>>()
        for (i in 0 until moves.length()) {
            val m = moves.getJSONObject(i)
            val item = items[m.getInt("id")] ?: continue
            // Only items the user hasn't moved since
            if (item.screen == m.getInt("ts") && item.x == m.getInt("tx") && item.y == m.getInt("ty")) back += item to m
        }
        // Every item that goes back leaves its cell first (a page that moved down as a whole goes
        // back as a whole), then each takes its old cell when nothing else is there now; one whose
        // old cell is taken (the user put something there since) stays where it is, or, if that
        // spot is now someone's old cell, takes the first free spot on its page or a new page.
        val going = back.map { it.first.id }.toSet()
        val grids = HashMap<Int, GridOccupancy>()
        fun grid(screen: Int) = grids.getOrPut(screen) {
            GridOccupancy(idp.numColumns, idp.numRows).also { g ->
                items.values.filter { it.screen == screen && it.id !in going }.forEach { g.markCells(it.x, it.y, it.spanX, it.spanY, true) }
            }
        }
        fun write(id: Int, s: Int, x: Int, y: Int) {
            val values = ContentValues().apply {
                put(Favorites.SCREEN, s)
                put(Favorites.CELLX, x)
                put(Favorites.CELLY, y)
            }
            db.update(values, "${BaseColumns._ID}=?", arrayOf(id.toString()))
        }
        var restored = 0
        val stuck = ArrayList<GlancePlacementMigration.Item>()
        for ((item, m) in back) {
            val s = m.getInt("s")
            val x = m.getInt("x")
            val y = m.getInt("y")
            val g = grid(s)
            if (x < 0 || y < 0 || x + item.spanX > idp.numColumns || y + item.spanY > idp.numRows ||
                !g.isRegionVacant(x, y, item.spanX, item.spanY)
            ) {
                stuck += item
                continue
            }
            g.markCells(x, y, item.spanX, item.spanY, true)
            write(item.id, s, x, y)
            restored++
            Log.i(TAG, "reflow undo: item ${item.id} ${item.screen}:(${item.x},${item.y}) -> $s:($x,$y)")
        }
        var nextScreen = (items.values.maxOfOrNull { it.screen } ?: 0) + 1
        for (item in stuck) {
            val here = grid(item.screen)
            if (here.isRegionVacant(item.x, item.y, item.spanX, item.spanY)) {
                here.markCells(item.x, item.y, item.spanX, item.spanY, true)
                Log.i(TAG, "reflow undo: item ${item.id} stays at ${item.screen}:(${item.x},${item.y}) (its old cell is taken)")
                continue
            }
            val cell = IntArray(2)
            var screen = item.screen
            var found = here.findVacantCell(cell, item.spanX, item.spanY)
            var tries = 0
            while (!found && tries++ < GlanceReflow.MAX_NEW_PAGES) {
                screen = nextScreen++
                found = grid(screen).findVacantCell(cell, item.spanX, item.spanY)
            }
            if (!found) {
                Log.w(TAG, "reflow undo: no room for item ${item.id}; left at ${item.screen}:(${item.x},${item.y})")
                continue
            }
            grid(screen).markCells(cell[0], cell[1], item.spanX, item.spanY, true)
            write(item.id, screen, cell[0], cell[1])
            Log.i(TAG, "reflow undo: item ${item.id} ${item.screen}:(${item.x},${item.y}) -> $screen:(${cell[0]},${cell[1]}) (its old cell and its spot were taken)")
        }
        Log.i(TAG, "reflow undo: $restored of ${moves.length()} item(s) back")
        return true
    }
}
