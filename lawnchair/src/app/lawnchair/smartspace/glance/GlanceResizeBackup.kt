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

import app.lawnchair.diy.HomeItemGuard
import app.lawnchair.diy.HomeItemGuardDb
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import androidx.annotation.WorkerThread
import app.lawnchair.diy.FineGridDb
import app.lawnchair.layouts.SeparateLayouts
import app.lawnchair.preferences.scope.GlanceHeightSplit
import app.lawnchair.preferences2.PreferenceManager2
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.util.Executors.MAIN_EXECUTOR
import com.android.launcher3.util.Executors.MODEL_EXECUTOR
import com.patrykmichalik.opto.core.setBlocking

/**
 * Origami: a full copy of the home screen taken right before a Glance resize moves anything
 * ([GlancePlacementMigration]), so the layout from before can always be put back, whatever
 * happened since: Settings > System > Backup & restore > "Restore home from before the Glance
 * resize" ([restoreAsync]). The Undo snackbar ([GlanceReflowUndo]) is the quick way back; this is
 * the safety net behind it.
 *
 * The copy is the whole favorites table (every page, folder contents, dock) in [TABLE] of the
 * same database file, with the DIY fine grid's multiplier it was written at, and the Glance
 * size it was laid out for. Restoring puts the table back, the Glance size back, and reloads.
 * Only the newest copy is kept.
 */
object GlanceResizeBackup {

    private const val TAG = "GlancePlacement"
    const val TABLE = "favorites_glance_resize_backup"
    private const val PREFS_NAME = "fold_glance_resize_backup"
    private const val KEY_AT = "at"
    private const val KEY_ROWS = "rows"
    private const val KEY_WIDTH = "width"
    private const val KEY_MULTIPLIER = "multiplier"
    private const val KEY_MOVED = "moved"
    // Origami (1 Jan 2027): each screen's Glance height the copy was laid out for (GlanceHeightSplit)
    private const val KEY_COVER_ROWS = "cover_rows"
    private const val KEY_INNER_ROWS = "inner_rows"

    data class Info(val at: Long, val rows: Int, val width: String, val moved: Int)

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** The copy on file (when it was taken, the Glance size it holds), or null. */
    @JvmStatic
    fun info(context: Context): Info? {
        val p = prefs(context)
        val at = p.getLong(KEY_AT, 0L)
        if (at <= 0L) return null
        return Info(at, p.getInt(KEY_ROWS, 1), p.getString(KEY_WIDTH, GlancePlacement.WIDTH_NORMAL) ?: GlancePlacement.WIDTH_NORMAL, p.getInt(KEY_MOVED, 0))
    }

    /** Origami: the DIY fine grid multiplier the copy was written at (the restore preview). */
    @JvmStatic
    fun multiplier(context: Context): Int = prefs(context).getInt(KEY_MULTIPLIER, 1).coerceAtLeast(1)

    /**
     * Copies the favorites table of [db] (laid out for a [beforeRows]-row, [beforeWidth] Glance at
     * fine-grid [multiplier]) before a resize to [afterRows] / [afterWidth] moves [moved] items.
     * Returns false (and logs) when it couldn't; the resize still checks every write.
     */
    @WorkerThread
    @JvmOverloads
    fun save(
        context: Context,
        db: SQLiteDatabase,
        multiplier: Int,
        beforeRows: Int,
        beforeWidth: String,
        afterRows: Int,
        afterWidth: String,
        moved: Int,
        before: GlanceHeightSplit.Heights = GlanceHeightSplit.Heights(beforeRows, beforeRows),
    ): Boolean = try {
        db.beginTransaction()
        try {
            db.execSQL("DROP TABLE IF EXISTS $TABLE")
            db.execSQL("CREATE TABLE $TABLE AS SELECT * FROM ${Favorites.TABLE_NAME}")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val count = db.rawQuery("SELECT COUNT(*) FROM $TABLE", null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
        prefs(context).edit()
            .putLong(KEY_AT, System.currentTimeMillis())
            .putInt(KEY_ROWS, beforeRows)
            .putString(KEY_WIDTH, beforeWidth)
            .putInt(KEY_MULTIPLIER, multiplier.coerceAtLeast(1))
            .putInt(KEY_MOVED, moved)
            .putInt(KEY_COVER_ROWS, before.cover)
            .putInt(KEY_INNER_ROWS, before.inner)
            .commit()
        Log.i(TAG, "reflow: home copied before the resize ($count rows; Glance $beforeRows rows $beforeWidth -> $afterRows rows $afterWidth, $moved to move)")
        true
    } catch (e: RuntimeException) {
        Log.e(TAG, "reflow: couldn't copy the home screen before the resize", e)
        false
    }

    /**
     * Puts the copy back: the favorites table, the fine grid multiplier it was written at, and the
     * Glance size it was laid out for; then reloads. [onDone] gets whether there was a copy, on
     * the main thread.
     */
    @JvmStatic
    fun restoreAsync(context: Context, onDone: (Boolean) -> Unit) {
        val app = context.applicationContext
        val info = info(app)
        MODEL_EXECUTOR.execute {
            val ok = try {
                if (info == null) {
                    false
                } else {
                    val model = LauncherAppState.getInstance(app).model
                    val db = model.modelDbController.db
                    val multiplier = prefs(app).getInt(KEY_MULTIPLIER, 1)
                    restore(db, multiplier).also { restored ->
                        if (restored) {
                            // The size the copy was laid out for, so nothing moves on the reload
                            val prefs2 = PreferenceManager2.getInstance(app)
                            prefs2.glanceWidth.setBlocking(info.width)
                            // Origami (1 Jan 2027): the copy is the cover's (or the one shared)
                            // layout: the cover's height back, and the inner screen's too while both
                            // screens share the layout (a copy from before the split: one height)
                            val p = prefs(app)
                            val cover = p.getInt(KEY_COVER_ROWS, info.rows)
                            val inner = p.getInt(KEY_INNER_ROWS, info.rows)
                            GlanceHeights.writeBlocking(app, cover, if (SeparateLayouts.isOn(app)) null else inner, "restore home from before the Glance resize")
                            GlanceReflowUndo.forget(app)
                            GlancePlacementMigration.layoutReplaced(app)
                        }
                    }
                }
            } catch (e: RuntimeException) {
                Log.e(TAG, "reflow: restoring the copy from before the resize failed", e)
                false
            }
            MAIN_EXECUTOR.execute {
                if (ok) LauncherAppState.getInstance(app).model.forceReload()
                onDone(ok)
            }
        }
    }

    @WorkerThread
    private fun restore(db: SQLiteDatabase, multiplier: Int): Boolean {
        val exists = db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name=?", arrayOf(TABLE)).use { it.moveToFirst() }
        if (!exists) return false
        val count = db.rawQuery("SELECT COUNT(*) FROM $TABLE", null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
        if (count == 0) return false
        val cols = columns(db, Favorites.TABLE_NAME).filter { it in columns(db, TABLE).toSet() }
        if (cols.isEmpty()) return false
        val list = cols.joinToString(",") { "\"$it\"" }
        db.beginTransaction()
        try {
            val guardBefore = HomeItemGuardDb.count(db)
            db.execSQL("DELETE FROM ${Favorites.TABLE_NAME}")
            db.execSQL("INSERT INTO ${Favorites.TABLE_NAME} ($list) SELECT $list FROM $TABLE")
            FineGridDb.writeMultiplier(db, multiplier.coerceAtLeast(1))
            // Origami: the copy arrives whole or not at all
            HomeItemGuardDb.verify(
                db, "restore home from before Glance resize", guardBefore, HomeItemGuard.Expect.Exactly(count),
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        Log.i(TAG, "reflow: home restored from the copy before the Glance resize ($count rows, x$multiplier)")
        return true
    }

    private fun columns(db: SQLiteDatabase, table: String): List<String> =
        db.rawQuery("PRAGMA table_info($table)", null).use { c ->
            val idx = c.getColumnIndex("name")
            val out = mutableListOf<String>()
            while (c.moveToNext()) out += c.getString(idx)
            out
        }
}
