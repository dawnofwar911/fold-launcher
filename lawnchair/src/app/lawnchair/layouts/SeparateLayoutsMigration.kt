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

package app.lawnchair.layouts

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.provider.BaseColumns
import android.util.Log
import app.lawnchair.LawnchairLauncher
import app.lawnchair.backup.SafetyBackups
import app.lawnchair.diy.FoldItemStyles
import app.lawnchair.diy.HomeItemGuard
import app.lawnchair.diy.HomeItemGuardDb
import app.lawnchair.preferences.SettingsBPlusMigration
import app.lawnchair.smartspace.glance.GlancePlacementMigration
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherPrefs
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.pm.UserCache
import com.android.launcher3.util.Executors.MAIN_EXECUTOR
import com.android.launcher3.util.Executors.MODEL_EXECUTOR
import com.android.launcher3.widget.LauncherWidgetHolder
import com.android.launcher3.widget.WidgetAddFlowHandler
import com.android.launcher3.widget.WidgetManagerHelper
import com.android.launcher3.widget.util.WidgetSizes
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Origami: turning "Same home screen on both screens" off and on, and replacing the inner screen's
 * own layout (separate-layouts plan v2; since 1 Jan 16:15 modelled on One UI).
 *
 * **Off (separate), [turnOn]:**
 * 1. Snapshot: a safety backup of home and settings ([SafetyBackups], reason
 *    [SafetyBackups.REASON_SEPARATE], listed under Backup & import › Undo) and a backup of every
 *    settings store (files/settings_backup/). If either fails, nothing changes.
 * 2. The inner screen gets a fresh start ([LayoutCopy.freshStart]): the cover's dock copied as the
 *    inner screen's own items and an empty first page (the Glance is put on it by the load when
 *    it is on). In one exclusive transaction, checked, all or nothing. `favorites` is never
 *    written. An inner layout kept from an earlier time can be used again instead ([Start.KEEP]).
 * 3. The inner grid is stored, the switch turned off, home reloaded.
 * 4. Undo ([undo]): the switch back on and the inner table as it was before (kept in
 *    [UNDO_TABLE]). Later, Backup & import › Undo restores the snapshot.
 *
 * **Replacing the inner layout while separate ([replaceInner], Home screen › Foldable screens):**
 * [Fill.COPY] copies every page, folder, app and widget of the cover as fully independent items
 * (widgets get new widget ids, [IndependentWidgets]); [Fill.FRESH] is step 2 again. Both take a
 * safety backup first, keep the inner rows they replace for [undoReplace], and never write the
 * cover's table.
 *
 * **On (same home screen), [turnOff]:** only the switch; the inner table is kept for later
 * ([undoTurnOff] turns it straight back). Nothing deleted.
 *
 * Every step runs to its end on the model thread whatever the screen does meanwhile: a fold or
 * unfold during a copy shows the old home from memory until the reload, and a copy that fails
 * its checks is rolled back whole.
 */
object SeparateLayoutsMigration {

    private const val TAG = "FoldHome"
    private const val LOG = LayoutEditRules.TAG // "FoldLayout"
    private const val KEY_COPIED_AT = "copied_at"
    private const val KEY_SNAPSHOT = "snapshot"

    /** The inner rows (and their styles) the last replacement took away, for its Undo. */
    const val UNDO_TABLE = "favorites_inner_undo"
    private const val UNDO_STYLES = "fold_item_style_inner_undo"
    private const val KEY_UNDO_READY = "undo_ready"
    private const val KEY_UNDO_HAD_TABLE = "undo_had_table"
    private const val KEY_UNDO_ORDER = "undo_inner_order"
    private const val KEY_UNDO_COLUMNS = "undo_inner_columns"
    private const val KEY_UNDO_ROWS = "undo_inner_rows"
    private const val KEY_UNDO_MADE_IDS = "undo_made_widget_ids"
    private const val KEY_PENDING_BIND = "pending_bind_rows"

    /** How separate layouts start when an inner layout from before is there. */
    enum class Start { FRESH, KEEP }

    /** What the inner layout gets: the default inner view, or a copy of the cover. */
    enum class Fill { FRESH, COPY }

    /** What [turnOn] or [replaceInner] did. */
    sealed class Result {
        data class Done(
            val copied: Int,
            val reused: Boolean,
            val widgets: List<IndependentWidgets.Outcome> = emptyList(),
        ) : Result()
        data class Failed(val reason: String) : Result()
    }

    /** Inner rows kept from an earlier time (0 without the table). Model thread. */
    suspend fun innerRowsKept(context: Context): Int = withContext(MODEL_EXECUTOR.asCoroutineDispatcher()) {
        runCatching {
            val db = db(context)
            if (!SeparateLayouts.innerTableExists(db)) 0
            else DatabaseUtils.queryNumEntries(db, HomeLayouts.INNER_TABLE).toInt()
        }.getOrDefault(0)
    }

    /** Separate layouts on: snapshot, fresh start (or the kept layout), switch, reload. Never throws. */
    suspend fun turnOn(context: Context, start: Start = Start.FRESH): Result {
        val app = context.applicationContext
        if (SeparateLayouts.isOn(app)) return Result.Done(0, reused = true)
        return try {
            val keep = start == Start.KEEP && innerRowsKept(app) > 0
            // 1. Snapshot first; nothing changes without it
            val snapshot = SafetyBackups.take(app, SafetyBackups.REASON_SEPARATE)
                ?: return fail("the safety backup couldn't be taken")
            SettingsBPlusMigration.backupNow(app, "before separate home screens")
                ?: return fail("the settings backup couldn't be written")
            val written = if (keep) {
                Log.i(TAG, "separate layouts: using the inner layout kept from before")
                forgetUndo(app)
                null
            } else {
                withContext(MODEL_EXECUTOR.asCoroutineDispatcher()) { write(app, Fill.FRESH, "separate layouts on") }
                    ?: return fail("the fresh start failed its checks; rolled back, nothing changed")
            }
            SeparateLayouts.prefs(app).edit()
                .putLong(KEY_COPIED_AT, System.currentTimeMillis())
                .putString(KEY_SNAPSHOT, snapshot.name)
                .commit()
            SeparateLayouts.setOn(app, true)
            Log.i(TAG, "separate layouts: on (${if (keep) "inner layout from before" else "fresh start, ${written?.rows} dock items"}; snapshot ${snapshot.name})")
            relayout(app)
            Result.Done(written?.rows ?: 0, reused = keep)
        } catch (t: Throwable) {
            Log.e(TAG, "separate layouts: turning on failed; nothing changed", t)
            Result.Failed(t.message ?: t.javaClass.simpleName)
        }
    }

    /** Same home screen on both screens again; the inner layout is kept for later. */
    fun turnOff(context: Context) {
        val app = context.applicationContext
        SeparateLayouts.setOn(app, false)
        Log.i(TAG, "separate layouts: off (same home screen on both screens; inner layout kept)")
        relayout(app)
    }

    /** Undo of [turnOff]: separate home screens again, with the inner layout that was kept. */
    suspend fun undoTurnOff(context: Context): Boolean {
        val app = context.applicationContext
        if (innerRowsKept(app) <= 0 && !withContext(MODEL_EXECUTOR.asCoroutineDispatcher()) {
                runCatching { SeparateLayouts.innerTableExists(db(app)) }.getOrDefault(false)
            }
        ) {
            Log.w(TAG, "separate layouts: Undo of same home screen, but no inner layout is kept; nothing changed")
            return false
        }
        SeparateLayouts.setOn(app, true)
        Log.i(TAG, "separate layouts: Undo, separate home screens again (inner layout kept)")
        relayout(app)
        return true
    }

    /**
     * Undo straight after turning on: same home screen again and the inner table put back as it
     * was before the fresh start (emptied when there was none). Returns whether it worked; on
     * failure the switch is still turned back (the inner rows are then only kept, never shown).
     */
    suspend fun undo(context: Context): Boolean {
        val app = context.applicationContext
        SeparateLayouts.setOn(app, false)
        val ok = withContext(MODEL_EXECUTOR.asCoroutineDispatcher()) {
            runCatching { putBack(app) }.onFailure {
                Log.e(TAG, "separate layouts: Undo couldn't put the inner layout back; it is kept, not shown", it)
            }.getOrDefault(false)
        }
        Log.i(TAG, "separate layouts: Undo, same home screen on both screens again${if (ok) ", inner layout as before" else ""}")
        relayout(app)
        return ok
    }

    /**
     * Home screen › Foldable screens: the inner layout replaced by [fill] while separate home screens
     * are on. Safety backup first (nothing changes without it), then the checked write, then a
     * reload. Never throws; never writes the cover's table.
     */
    suspend fun replaceInner(context: Context, fill: Fill): Result {
        val app = context.applicationContext
        if (!SeparateLayouts.isOn(app)) return fail("separate home screens are off")
        return try {
            val reason = if (fill == Fill.COPY) SafetyBackups.REASON_INNER_COPY else SafetyBackups.REASON_INNER_FRESH
            val snapshot = SafetyBackups.take(app, reason) ?: return fail("the safety backup couldn't be taken")
            val label = if (fill == Fill.COPY) "copy cover home to inner screen" else "start inner screen fresh"
            val before = SeparateLayouts.homeGrid(app, InvariantDeviceProfile.INSTANCE.get(app), true).toList()
            val written = withContext(MODEL_EXECUTOR.asCoroutineDispatcher()) { write(app, fill, label) }
                ?: return fail("$label failed its checks; rolled back, nothing changed")
            val after = SeparateLayouts.homeGrid(app, InvariantDeviceProfile.INSTANCE.get(app), true).toList()
            Log.i(LOG, "$label: done, ${written.rows} items, ${written.widgets.size} widgets (${written.widgets.count { it.bound }} bound, " +
                "${written.widgets.count { it.waitsOnPermission }} wait on permission); snapshot ${snapshot.name}")
            reload(app, gridChanged = before != after)
            Result.Done(written.rows, reused = false, widgets = written.widgets)
        } catch (t: Throwable) {
            Log.e(LOG, "inner layout: replacing failed; nothing changed", t)
            Result.Failed(t.message ?: t.javaClass.simpleName)
        }
    }

    /** Undo of [replaceInner]: the inner layout as it was before. Returns whether it worked. */
    suspend fun undoReplace(context: Context): Boolean {
        val app = context.applicationContext
        val before = SeparateLayouts.homeGrid(app, InvariantDeviceProfile.INSTANCE.get(app), true).toList()
        val ok = withContext(MODEL_EXECUTOR.asCoroutineDispatcher()) {
            runCatching { putBack(app) }.onFailure {
                Log.e(LOG, "inner layout: Undo failed; the inner layout is unchanged", it)
            }.getOrDefault(false)
        }
        val after = SeparateLayouts.homeGrid(app, InvariantDeviceProfile.INSTANCE.get(app), true).toList()
        Log.i(LOG, "inner layout: Undo ${if (ok) "done, inner layout as before" else "not done"}")
        if (ok) reload(app, gridChanged = before != after)
        return ok
    }

    /** Whether [undo] / [undoReplace] has something to put back. */
    fun canUndo(context: Context): Boolean = SeparateLayouts.prefs(context).getBoolean(KEY_UNDO_READY, false)

    /**
     * After Android's bind prompt for the copy's first waiting widget ([IndependentWidgets.promptFor]):
     * [allowed], every widget of the copy still waiting is bound silently; declined, they stay
     * "Tap to set up". Model thread for the rows, then a reload. Returns how many were bound.
     */
    suspend fun afterBindPrompt(context: Context, allowed: Boolean): Int {
        val app = context.applicationContext
        val waiting = pendingBind(app)
        if (waiting.isEmpty()) return 0
        val retry = IndependentWidgets.retryAfterPrompt(waiting, allowed)
        val bound = withContext(MODEL_EXECUTOR.asCoroutineDispatcher()) {
            val manager = AppWidgetManager.getInstance(app)
            var n = 0
            retry.forEach { o ->
                val info = runCatching { manager.getAppWidgetInfo(o.appWidgetId) }.getOrNull()
                val provider = ComponentName.unflattenFromString(o.provider) ?: return@forEach
                val ok = info?.provider == provider || runCatching {
                    val row = rowProvider(app, o.rowId) ?: return@runCatching false
                    manager.bindAppWidgetIdIfAllowed(o.appWidgetId, row.second, provider, null)
                }.getOrDefault(false)
                if (ok) {
                    val flags = IndependentWidgets.restoredFlags(o.appWidgetId, true, o.needsConfigure)
                    val cv = ContentValues().apply { put(Favorites.RESTORED, flags) }
                    runCatching {
                        db(app).update(HomeLayouts.INNER_TABLE, cv, "${BaseColumns._ID}=? AND ${Favorites.APPWIDGET_ID}=?", arrayOf(o.rowId.toString(), o.appWidgetId.toString()))
                    }.onSuccess { if (it > 0) n++ }
                }
            }
            n
        }
        SeparateLayouts.prefs(app).edit().remove(KEY_PENDING_BIND).commit()
        Log.i(LOG, "copy cover home: bind prompt ${if (allowed) "allowed" else "declined"}, $bound of ${waiting.size} widgets bound; " +
            "${waiting.size - bound} stay \"Tap to set up\"")
        if (bound > 0) reload(app, gridChanged = false)
        return bound
    }

    /** The widgets of the last copy still waiting on the bind permission (from the prefs). */
    fun pendingBind(context: Context): List<IndependentWidgets.Outcome> =
        SeparateLayouts.prefs(context).getString(KEY_PENDING_BIND, null).orEmpty().split(";").mapNotNull { e ->
            val f = e.split("|")
            if (f.size != 4) return@mapNotNull null
            IndependentWidgets.Outcome(f[0].toIntOrNull() ?: return@mapNotNull null, f[1].toIntOrNull() ?: return@mapNotNull null, f[2], false, f[3] == "1")
        }

    private fun fail(reason: String): Result {
        Log.e(TAG, "separate layouts: not done, $reason")
        return Result.Failed(reason)
    }

    private fun db(context: Context): SQLiteDatabase =
        LauncherAppState.getInstance(context).model.modelDbController.db

    private class Written(val rows: Int, val widgets: List<IndependentWidgets.Outcome>)

    /** The provider user of inner row [rowId], read back (for the silent bind after the prompt). */
    private fun rowProvider(context: Context, rowId: Int): Pair<String, android.os.UserHandle>? = runCatching {
        db(context).rawQuery(
            "SELECT ${Favorites.APPWIDGET_PROVIDER}, ${Favorites.PROFILE_ID} FROM ${HomeLayouts.INNER_TABLE} WHERE ${BaseColumns._ID}=?",
            arrayOf(rowId.toString()),
        ).use { c ->
            if (!c.moveToFirst()) null
            else c.getString(0) to (UserCache.INSTANCE.get(context).getUserForSerialNumber(c.getLong(1)) ?: android.os.Process.myUserHandle())
        }
    }.getOrNull()

    /**
     * The inner layout replaced by [fill], in one exclusive transaction: the rows it replaces (and
     * their styles) go to the Undo table first, the new rows are written and checked (cover
     * untouched, every row where the plan put it, counts equal, no widget id shared with the
     * cover), and anything off rolls the whole write back and gives the new widget ids back.
     * Returns what was written, or null. Model thread.
     */
    private fun write(context: Context, fill: Fill, label: String): Written? {
        val controller = LauncherAppState.getInstance(context).model.modelDbController
        val db = controller.db
        val idp = InvariantDeviceProfile.INSTANCE.get(context)
        val m = idp.foldGridMultiplier.coerceAtLeast(1)
        val coverColumns = idp.numColumns
        val coverRows = idp.numRows
        val innerColumns = WideHome.innerColumns(coverColumns, 0)
        val innerRows = WideHome.innerRows(coverRows, 0)
        val made = ArrayList<Int>() // new widget ids, given back if anything fails
        val host = AppWidgetHost(context, LauncherWidgetHolder.APPWIDGET_HOST_ID)
        var committed = false
        db.beginTransaction() // exclusive
        try {
            val coverBefore = HomeItemGuardDb.count(db, HomeLayouts.COVER_TABLE)
            val hadTable = SeparateLayouts.innerTableExists(db)
            if (!hadTable) {
                SeparateLayouts.createInnerTable(db, controller.getSerialNumberForUser(android.os.Process.myUserHandle()))
            }
            val maxBefore = maxOf(maxId(db, HomeLayouts.COVER_TABLE), maxId(db, HomeLayouts.INNER_TABLE))
            keepForUndo(db)
            val p0 = SeparateLayouts.prefs(context)
            val undoOrder = LauncherPrefs.get(context).get(LauncherPrefs.WORKSPACE_SCREEN_ORDER_INNER)
            val undoColumns = p0.getInt(SeparateLayouts.KEY_INNER_COLUMNS, 0)
            val undoRows = p0.getInt(SeparateLayouts.KEY_INNER_ROWS, 0)
            // Only now, with the backup taken and the rows kept for Undo: the old inner rows go
            if (tableExists(db, FoldItemStyles.TABLE)) {
                db.execSQL(
                    "DELETE FROM ${FoldItemStyles.TABLE} WHERE item_id IN (SELECT ${BaseColumns._ID} FROM ${HomeLayouts.INNER_TABLE})" +
                        " AND item_id NOT IN (SELECT ${BaseColumns._ID} FROM ${HomeLayouts.COVER_TABLE})",
                )
            }
            db.delete(HomeLayouts.INNER_TABLE, null, null)

            // Every cover row, all columns
            val values = HashMap<Int, ContentValues>()
            val rows = ArrayList<LayoutCopy.Row>()
            db.query(HomeLayouts.COVER_TABLE, null, null, null, null, null, BaseColumns._ID).use { c ->
                while (c.moveToNext()) {
                    val cv = ContentValues()
                    DatabaseUtils.cursorRowToContentValues(c, cv)
                    val r = rowOf(cv)
                    values[r.id] = cv
                    rows += r
                }
            }
            // New ids from Launcher3's own counter, so items added later never reuse one
            val first = maxOf(controller.generateNewItemId(), maxBefore + 1)
            val plan = if (fill == Fill.COPY) {
                val order = LauncherPrefs.get(context).get(LauncherPrefs.WORKSPACE_SCREEN_ORDER)
                    .split(",").mapNotNull { it.trim().toIntOrNull() }
                LayoutCopy.plan(rows, coverColumns, first, order)
            } else {
                LayoutCopy.freshStart(rows, first)
            }
            val last = plan.rows.maxOfOrNull { it.id } ?: 0
            while (controller.generateNewItemId() < last) { /* move the counter past the new rows */ }

            val rebind = LayoutCopy.widgetsToRebind(plan.source).toSet()
            val outcomes = ArrayList<IndependentWidgets.Outcome>()
            val manager = AppWidgetManager.getInstance(context)
            val users = UserCache.INSTANCE.get(context)
            plan.source.forEachIndexed { i, src ->
                val r = plan.rows[i]
                val cv = ContentValues(values.getValue(src.id))
                cv.put(BaseColumns._ID, r.id)
                cv.put(Favorites.CONTAINER, r.container)
                cv.put(Favorites.SCREEN, r.screen)
                cv.put(Favorites.CELLX, r.x)
                if (src.id in rebind) {
                    val o = newWidget(context, host, manager, users, cv, r, m)
                    if (o.appWidgetId > 0) made += o.appWidgetId
                    cv.put(Favorites.APPWIDGET_ID, o.appWidgetId)
                    cv.put(Favorites.RESTORED, IndependentWidgets.restoredFlags(o.appWidgetId, o.bound, o.needsConfigure))
                    outcomes += o
                }
                if (db.insert(HomeLayouts.INNER_TABLE, null, cv) < 0) error("row ${src.id} not written")
            }
            val styles = copyStyles(db, plan.idMap)

            // The checks
            HomeItemGuardDb.verify(db, "$label (cover untouched)", coverBefore, HomeItemGuard.Expect.Same, HomeLayouts.COVER_TABLE)
            val inner = ArrayList<LayoutCopy.Row>()
            db.query(HomeLayouts.INNER_TABLE, null, null, null, null, null, BaseColumns._ID).use { c ->
                while (c.moveToNext()) {
                    val cv = ContentValues()
                    DatabaseUtils.cursorRowToContentValues(c, cv)
                    inner += rowOf(cv)
                }
            }
            val problems = LayoutCopy.check(plan.source, inner, plan, coverColumns, innerColumns, innerRows)
            val shared = IndependentWidgets.sharedIds(
                SeparateLayouts.widgetIdsIn(db, HomeLayouts.COVER_TABLE),
                SeparateLayouts.widgetIdsIn(db, HomeLayouts.INNER_TABLE),
            )
            if (problems.isNotEmpty() || shared.isNotEmpty()) {
                Log.e(LOG, "$label: ${problems.size} problem(s)${problems.firstOrNull()?.let { ", first: $it" } ?: ""}" +
                    "${if (shared.isNotEmpty()) ", widget ids still shared with the cover: $shared" else ""}; rolled back, nothing changed")
                return null
            }
            db.setTransactionSuccessful()
            committed = true

            // After the commit: the inner grid and page order (only read with the switch on)
            val p = SeparateLayouts.prefs(context)
            p.edit()
                // what Undo puts back, written only now the rows are kept
                .putBoolean(KEY_UNDO_READY, true)
                .putBoolean(KEY_UNDO_HAD_TABLE, hadTable)
                .putString(KEY_UNDO_ORDER, undoOrder)
                .putInt(KEY_UNDO_COLUMNS, undoColumns)
                .putInt(KEY_UNDO_ROWS, undoRows)
                .putInt(SeparateLayouts.KEY_INNER_COLUMNS, innerColumns / m)
                .putInt(SeparateLayouts.KEY_INNER_ROWS, innerRows / m)
                .putString(KEY_UNDO_MADE_IDS, made.joinToString(","))
                .putString(
                    KEY_PENDING_BIND,
                    outcomes.filter { it.waitsOnPermission }.joinToString(";") { "${it.rowId}|${it.appWidgetId}|${it.provider}|${if (it.needsConfigure) 1 else 0}" },
                )
                .commit()
            LauncherPrefs.get(context).putSync(
                LauncherPrefs.WORKSPACE_SCREEN_ORDER_INNER.to(plan.screenOrder.joinToString(",")),
            )
            GlancePlacementMigration.innerLayoutReplaced(context)
            Log.i(
                LOG,
                "$label: ${plan.rows.size} rows (${HomeItemGuardDb.count(db, HomeLayouts.INNER_TABLE).summary()}), $styles styles, " +
                    "${outcomes.size} widgets with their own ids, inner grid ${innerColumns / m}x${innerRows / m}${if (m > 1) " (x$m)" else ""}, " +
                    "pages ${plan.screenOrder}; checked",
            )
            return Written(plan.rows.size, outcomes)
        } catch (t: Throwable) {
            Log.e(LOG, "$label failed; rolled back, nothing changed", t)
            return null
        } finally {
            db.endTransaction()
            if (!committed) {
                made.forEach { id -> runCatching { host.deleteAppWidgetId(id) } }
                if (made.isNotEmpty()) Log.i(LOG, "$label: ${made.size} new widget ids given back")
            }
        }
    }

    /**
     * A new widget id for the copied widget row [cv] (its provider and user), bound silently when
     * Android allows it. Never throws: no provider or no id gives an outcome the loader finishes.
     */
    private fun newWidget(
        context: Context,
        host: AppWidgetHost,
        manager: AppWidgetManager,
        users: UserCache,
        cv: ContentValues,
        r: LayoutCopy.Row,
        m: Int,
    ): IndependentWidgets.Outcome {
        val providerName = cv.getAsString(Favorites.APPWIDGET_PROVIDER).orEmpty()
        val component = ComponentName.unflattenFromString(providerName)
        val user = cv.getAsLong(Favorites.PROFILE_ID)?.let { users.getUserForSerialNumber(it) } ?: android.os.Process.myUserHandle()
        val provider = component?.let { runCatching { WidgetManagerHelper(context).findProvider(it, user) }.getOrNull() }
        if (provider == null) {
            Log.w(LOG, "copy: widget ${cv.getAsInteger(BaseColumns._ID)} ($providerName) has no provider now; the load sets it up")
            return IndependentWidgets.Outcome(r.id, -1, providerName, bound = false, needsConfigure = false)
        }
        val needsConfigure = runCatching { WidgetAddFlowHandler(provider).needsConfigure() }.getOrDefault(false)
        val id = runCatching { host.allocateAppWidgetId() }.onFailure { Log.w(LOG, "copy: no widget id for $providerName", it) }.getOrDefault(-1)
        val options = runCatching {
            WidgetSizes.getWidgetSizeOptions(context, provider.provider, (r.spanX / m).coerceAtLeast(1), (r.spanY / m).coerceAtLeast(1))
        }.getOrNull()
        val bound = id > 0 && runCatching { manager.bindAppWidgetIdIfAllowed(id, user, provider.provider, options) }.getOrDefault(false)
        return IndependentWidgets.Outcome(r.id, id, providerName, bound, needsConfigure)
    }

    /** Keeps the inner rows about to be replaced, and their styles, for Undo. In the caller's transaction. */
    private fun keepForUndo(db: SQLiteDatabase) {
        db.execSQL("DROP TABLE IF EXISTS $UNDO_TABLE")
        db.execSQL("DROP TABLE IF EXISTS $UNDO_STYLES")
        db.execSQL("CREATE TABLE $UNDO_TABLE AS SELECT * FROM ${HomeLayouts.INNER_TABLE}")
        if (tableExists(db, FoldItemStyles.TABLE)) {
            db.execSQL(
                "CREATE TABLE $UNDO_STYLES AS SELECT * FROM ${FoldItemStyles.TABLE} WHERE item_id IN " +
                    "(SELECT ${BaseColumns._ID} FROM ${HomeLayouts.INNER_TABLE}) AND item_id NOT IN (SELECT ${BaseColumns._ID} FROM ${HomeLayouts.COVER_TABLE})",
            )
        }
    }

    private fun forgetUndo(context: Context) {
        SeparateLayouts.prefs(context).edit().putBoolean(KEY_UNDO_READY, false).remove(KEY_PENDING_BIND).commit()
    }

    /**
     * Puts the inner rows kept by the last replacement back (the cover checked untouched) and gives
     * the widget ids that replacement made back to the host once no row uses them. Model thread.
     */
    private fun putBack(context: Context): Boolean {
        val p = SeparateLayouts.prefs(context)
        if (!p.getBoolean(KEY_UNDO_READY, false)) {
            Log.w(LOG, "inner layout: nothing kept to put back")
            return false
        }
        val db = db(context)
        if (!SeparateLayouts.innerTableExists(db) || !tableExists(db, UNDO_TABLE)) return false
        db.beginTransaction()
        try {
            val cover = HomeItemGuardDb.count(db, HomeLayouts.COVER_TABLE)
            if (tableExists(db, FoldItemStyles.TABLE)) {
                db.execSQL(
                    "DELETE FROM ${FoldItemStyles.TABLE} WHERE item_id IN (SELECT ${BaseColumns._ID} FROM ${HomeLayouts.INNER_TABLE})" +
                        " AND item_id NOT IN (SELECT ${BaseColumns._ID} FROM ${HomeLayouts.COVER_TABLE})",
                )
                if (tableExists(db, UNDO_STYLES)) db.execSQL("INSERT OR REPLACE INTO ${FoldItemStyles.TABLE} SELECT * FROM $UNDO_STYLES")
            }
            db.delete(HomeLayouts.INNER_TABLE, null, null)
            db.execSQL("INSERT INTO ${HomeLayouts.INNER_TABLE} SELECT * FROM $UNDO_TABLE")
            HomeItemGuardDb.verify(db, "inner layout Undo (cover untouched)", cover, HomeItemGuard.Expect.Same, HomeLayouts.COVER_TABLE)
            db.execSQL("DROP TABLE IF EXISTS $UNDO_TABLE")
            db.execSQL("DROP TABLE IF EXISTS $UNDO_STYLES")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val made = p.getString(KEY_UNDO_MADE_IDS, null).orEmpty().split(",").mapNotNull { it.trim().toIntOrNull() }
        val used = SeparateLayouts.widgetIdsIn(db, HomeLayouts.COVER_TABLE) + SeparateLayouts.widgetIdsIn(db, HomeLayouts.INNER_TABLE)
        val release = IndependentWidgets.idsToRelease(made, used)
        if (release.isNotEmpty()) {
            val host = AppWidgetHost(context, LauncherWidgetHolder.APPWIDGET_HOST_ID)
            release.forEach { runCatching { host.deleteAppWidgetId(it) } }
            Log.i(LOG, "inner layout Undo: ${release.size} widget ids of the copy given back")
        }
        val e = p.edit()
            .putBoolean(KEY_UNDO_READY, false)
            .remove(KEY_UNDO_MADE_IDS)
            .remove(KEY_PENDING_BIND)
            .putInt(SeparateLayouts.KEY_INNER_COLUMNS, p.getInt(KEY_UNDO_COLUMNS, 0))
            .putInt(SeparateLayouts.KEY_INNER_ROWS, p.getInt(KEY_UNDO_ROWS, 0))
        e.commit()
        LauncherPrefs.get(context).putSync(
            LauncherPrefs.WORKSPACE_SCREEN_ORDER_INNER.to(p.getString(KEY_UNDO_ORDER, null).orEmpty()),
        )
        GlancePlacementMigration.innerLayoutReplaced(context)
        return true
    }

    private fun rowOf(cv: ContentValues) = LayoutCopy.Row(
        id = cv.getAsInteger(BaseColumns._ID) ?: 0,
        container = cv.getAsInteger(Favorites.CONTAINER) ?: 0,
        screen = cv.getAsInteger(Favorites.SCREEN) ?: 0,
        x = cv.getAsInteger(Favorites.CELLX) ?: 0,
        y = cv.getAsInteger(Favorites.CELLY) ?: 0,
        spanX = cv.getAsInteger(Favorites.SPANX) ?: 1,
        spanY = cv.getAsInteger(Favorites.SPANY) ?: 1,
        itemType = cv.getAsInteger(Favorites.ITEM_TYPE) ?: 0,
    )

    /** Copies the item styles of the copied rows to their new ids. Returns how many. */
    private fun copyStyles(db: SQLiteDatabase, idMap: Map<Int, Int>): Int {
        if (!tableExists(db, FoldItemStyles.TABLE)) return 0
        val copies = ArrayList<ContentValues>()
        db.query(FoldItemStyles.TABLE, null, null, null, null, null, null).use { c ->
            while (c.moveToNext()) {
                val cv = ContentValues()
                DatabaseUtils.cursorRowToContentValues(c, cv)
                val newId = idMap[cv.getAsInteger("item_id")] ?: continue
                cv.put("item_id", newId)
                copies += cv
            }
        }
        copies.forEach { db.insertWithOnConflict(FoldItemStyles.TABLE, null, it, SQLiteDatabase.CONFLICT_REPLACE) }
        return copies.size
    }

    private fun maxId(db: SQLiteDatabase, table: String): Int = runCatching {
        db.rawQuery("SELECT MAX(${BaseColumns._ID}) FROM $table", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
    }.getOrDefault(0)

    private fun tableExists(db: SQLiteDatabase, table: String): Boolean = runCatching {
        db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name=?", arrayOf(table)).use { it.moveToFirst() }
    }.getOrDefault(false)

    /**
     * After replacing the inner layout: a reload from the database, and a new profile and launcher
     * only when the inner grid changed (otherwise home stays drawn and swaps in place, no blank).
     */
    private fun reload(context: Context, gridChanged: Boolean) {
        if (gridChanged) {
            relayout(context)
            return
        }
        val app = context.applicationContext
        SeparateLayouts.bindSets.clear()
        MAIN_EXECUTOR.execute {
            runCatching { LauncherAppState.getInstance(app).model.forceReload() }
                .onFailure { Log.e(TAG, "separate layouts: reload failed", it) }
        }
    }

    /** Rebuilds home for the switch: reload from the database, new profiles, a new launcher. */
    @JvmStatic
    fun relayout(context: Context) {
        val app = context.applicationContext
        SeparateLayouts.bindSets.clear()
        MAIN_EXECUTOR.execute {
            runCatching { LauncherAppState.getInstance(app).model.forceReload() }
                .onFailure { Log.e(TAG, "separate layouts: reload failed", it) }
            runCatching { InvariantDeviceProfile.INSTANCE.get(app).onPreferencesChanged(app) }
                .onFailure { Log.e(TAG, "separate layouts: profile rebuild failed", it) }
            runCatching { LawnchairLauncher.instance?.recreateIfNotScheduled() }
                .onFailure { Log.e(TAG, "separate layouts: launcher rebuild failed", it) }
        }
    }
}
