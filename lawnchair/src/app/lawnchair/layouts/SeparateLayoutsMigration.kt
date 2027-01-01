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
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherPrefs
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.util.Executors.MAIN_EXECUTOR
import com.android.launcher3.util.Executors.MODEL_EXECUTOR
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Origami: turning "Same home screen on both screens" off and on (separate-layouts plan v2, M3).
 *
 * **Off (separate):**
 * 1. Snapshot: a safety backup of home and settings ([SafetyBackups], reason
 *    [SafetyBackups.REASON_SEPARATE], listed under Backup & import › Undo) and a backup of every
 *    settings store (files/settings_backup/). If either fails, nothing changes.
 * 2. In one exclusive transaction, `favorites_inner` gets a copy of every `favorites` row
 *    ([LayoutCopy]: pages paired onto the wide grid, folders and widget stacks remapped, widgets
 *    linked) and their item styles. `favorites` itself is never written.
 * 3. Check: counts per type and place equal in both tables, the cover's unchanged (item guard),
 *    every row where the copy put it, no new overlap. Anything off rolls the whole copy back.
 * 4. The inner grid is stored (today's rows, twice today's columns), the inner page order written,
 *    the switch turned off, home reloaded: the inner screen binds its own layout as one wide page,
 *    looking as it did a moment before.
 * 5. Undo ([undo]): the switch back on and the inner table emptied (it was only a copy; widget ids
 *    stay, the cover still uses them). Later, Backup & import › Undo restores the snapshot.
 *
 * An inner table left by an earlier time (turned back on without Undo) can be used again as it
 * was ([Start.KEEP]) or replaced by a fresh copy ([Start.FRESH], snapshot first).
 *
 * **On (same home screen):** only the switch; the inner table is kept for later. Nothing deleted.
 */
object SeparateLayoutsMigration {

    private const val TAG = "FoldHome"
    private const val KEY_COPIED_AT = "copied_at"
    private const val KEY_SNAPSHOT = "snapshot"

    /** How separate layouts start when an inner layout from before is there. */
    enum class Start { FRESH, KEEP }

    /** What [turnOn] did. */
    sealed class Result {
        data class Done(val copied: Int, val reused: Boolean) : Result()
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

    /** Separate layouts on: snapshot, copy, check, switch, reload. Never throws. */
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
            val copied = if (keep) {
                Log.i(TAG, "separate layouts: using the inner layout kept from before")
                0
            } else {
                withContext(MODEL_EXECUTOR.asCoroutineDispatcher()) { copy(app) }
                    ?: return fail("the copy failed its checks; rolled back, nothing changed")
            }
            SeparateLayouts.prefs(app).edit()
                .putLong(KEY_COPIED_AT, System.currentTimeMillis())
                .putString(KEY_SNAPSHOT, snapshot.name)
                .commit()
            SeparateLayouts.setOn(app, true)
            Log.i(TAG, "separate layouts: on (${if (keep) "inner layout from before" else "$copied items copied"}; snapshot ${snapshot.name})")
            relayout(app)
            Result.Done(copied, reused = keep)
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

    /**
     * Undo straight after turning on: same home screen again and the inner copy emptied (its
     * widget ids stay: the cover still uses them). Returns whether it worked; on failure the
     * switch is still turned back (the copy is then only kept, never shown).
     */
    suspend fun undo(context: Context): Boolean {
        val app = context.applicationContext
        SeparateLayouts.setOn(app, false)
        val ok = withContext(MODEL_EXECUTOR.asCoroutineDispatcher()) {
            runCatching { clearInner(db(app)) }.onFailure {
                Log.e(TAG, "separate layouts: Undo couldn't empty the inner copy; it is kept, not shown", it)
            }.isSuccess
        }
        Log.i(TAG, "separate layouts: Undo, same home screen on both screens again${if (ok) ", inner copy emptied" else ""}")
        relayout(app)
        return ok
    }

    private fun fail(reason: String): Result {
        Log.e(TAG, "separate layouts: not turned on, $reason")
        return Result.Failed(reason)
    }

    private fun db(context: Context): SQLiteDatabase =
        LauncherAppState.getInstance(context).model.modelDbController.db

    /** Empties the inner table and drops its item styles, checking the cover is untouched. */
    private fun clearInner(db: SQLiteDatabase) {
        if (!SeparateLayouts.innerTableExists(db)) return
        db.beginTransaction()
        try {
            val cover = HomeItemGuardDb.count(db, HomeLayouts.COVER_TABLE)
            if (tableExists(db, FoldItemStyles.TABLE)) {
                db.execSQL(
                    "DELETE FROM ${FoldItemStyles.TABLE} WHERE item_id IN (SELECT ${BaseColumns._ID} FROM ${HomeLayouts.INNER_TABLE})" +
                        " AND item_id NOT IN (SELECT ${BaseColumns._ID} FROM ${HomeLayouts.COVER_TABLE})",
                )
            }
            db.delete(HomeLayouts.INNER_TABLE, null, null)
            HomeItemGuardDb.verify(db, "separate layouts Undo (cover untouched)", cover, HomeItemGuard.Expect.Same, HomeLayouts.COVER_TABLE)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Steps 2 and 3: the checked copy in one exclusive transaction. Returns how many rows were
     * copied, or null when anything was off (rolled back, nothing changed). Model thread.
     */
    private fun copy(context: Context): Int? {
        val db = db(context)
        val idp = InvariantDeviceProfile.INSTANCE.get(context)
        val m = idp.foldGridMultiplier.coerceAtLeast(1)
        val coverColumns = idp.numColumns
        val coverRows = idp.numRows
        val innerColumns = WideHome.innerColumns(coverColumns, 0)
        val innerRows = WideHome.innerRows(coverRows, 0)
        db.beginTransaction() // exclusive
        try {
            val coverBefore = HomeItemGuardDb.count(db, HomeLayouts.COVER_TABLE)
            if (!SeparateLayouts.innerTableExists(db)) {
                SeparateLayouts.createInnerTable(db, LauncherAppState.getInstance(context).model.modelDbController.getSerialNumberForUser(android.os.Process.myUserHandle()))
            } else {
                // a fresh copy: the old inner rows (and only their styles) go first
                if (tableExists(db, FoldItemStyles.TABLE)) {
                    db.execSQL(
                        "DELETE FROM ${FoldItemStyles.TABLE} WHERE item_id IN (SELECT ${BaseColumns._ID} FROM ${HomeLayouts.INNER_TABLE})" +
                            " AND item_id NOT IN (SELECT ${BaseColumns._ID} FROM ${HomeLayouts.COVER_TABLE})",
                    )
                }
                db.delete(HomeLayouts.INNER_TABLE, null, null)
            }

            // Every cover row, all columns
            val values = ArrayList<ContentValues>()
            val rows = ArrayList<LayoutCopy.Row>()
            db.query(HomeLayouts.COVER_TABLE, null, null, null, null, null, BaseColumns._ID).use { c ->
                while (c.moveToNext()) {
                    val cv = ContentValues()
                    DatabaseUtils.cursorRowToContentValues(c, cv)
                    values += cv
                    rows += rowOf(cv)
                }
            }
            val maxId = maxOf(maxId(db, HomeLayouts.COVER_TABLE), maxId(db, HomeLayouts.INNER_TABLE))
            val order = LauncherPrefs.get(context).get(LauncherPrefs.WORKSPACE_SCREEN_ORDER)
                .split(",").mapNotNull { it.trim().toIntOrNull() }
            val plan = LayoutCopy.plan(rows, coverColumns, maxId + 1, order)

            plan.rows.forEachIndexed { i, r ->
                val cv = ContentValues(values[i])
                cv.put(BaseColumns._ID, r.id)
                cv.put(Favorites.CONTAINER, r.container)
                cv.put(Favorites.SCREEN, r.screen)
                cv.put(Favorites.CELLX, r.x)
                if (db.insert(HomeLayouts.INNER_TABLE, null, cv) < 0) error("row ${values[i].getAsInteger(BaseColumns._ID)} not copied")
            }
            val styles = copyStyles(db, plan.idMap)

            // Step 3: the checks
            HomeItemGuardDb.verify(db, "separate layouts copy (cover untouched)", coverBefore, HomeItemGuard.Expect.Same, HomeLayouts.COVER_TABLE)
            val innerCounts = HomeItemGuardDb.count(db, HomeLayouts.INNER_TABLE)
            val verdict = HomeItemGuard.check("separate layouts copy", HomeLayouts.INNER_TABLE, coverBefore, innerCounts, HomeItemGuard.Expect.Same)
            if (!verdict.ok) {
                Log.e(TAG, verdict.line)
                return null
            }
            val inner = ArrayList<LayoutCopy.Row>()
            db.query(HomeLayouts.INNER_TABLE, null, null, null, null, null, BaseColumns._ID).use { c ->
                while (c.moveToNext()) {
                    val cv = ContentValues()
                    DatabaseUtils.cursorRowToContentValues(c, cv)
                    inner += rowOf(cv)
                    val old = values.firstOrNull { plan.idMap[it.getAsInteger(BaseColumns._ID)] == cv.getAsInteger(BaseColumns._ID) }
                    if (old == null || old.getAsInteger(Favorites.APPWIDGET_ID) != cv.getAsInteger(Favorites.APPWIDGET_ID)) {
                        Log.e(TAG, "separate layouts copy: row ${cv.getAsInteger(BaseColumns._ID)} lost its widget id")
                        return null
                    }
                }
            }
            val problems = LayoutCopy.check(rows, inner, plan, coverColumns, innerColumns, innerRows)
            if (problems.isNotEmpty()) {
                Log.e(TAG, "separate layouts copy: ${problems.size} problem(s), first: ${problems.first()}; rolled back, nothing changed")
                return null
            }
            db.setTransactionSuccessful()

            // After the commit: the inner grid and page order (only read with the switch on)
            SeparateLayouts.prefs(context).edit()
                .putInt(SeparateLayouts.KEY_INNER_COLUMNS, innerColumns / m)
                .putInt(SeparateLayouts.KEY_INNER_ROWS, innerRows / m)
                .commit()
            LauncherPrefs.get(context).putSync(
                LauncherPrefs.WORKSPACE_SCREEN_ORDER_INNER.to(plan.screenOrder.joinToString(",")),
            )
            Log.i(
                TAG,
                "separate layouts copy: ${plan.rows.size} rows (${innerCounts.summary()}), $styles styles, " +
                    "inner grid ${innerColumns / m}x${innerRows / m}${if (m > 1) " (x$m)" else ""}, pages ${plan.screenOrder}; checked",
            )
            return plan.rows.size
        } catch (t: Throwable) {
            Log.e(TAG, "separate layouts copy failed; rolled back, nothing changed", t)
            return null
        } finally {
            db.endTransaction()
        }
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
