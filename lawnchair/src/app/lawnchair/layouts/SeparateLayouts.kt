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

package app.lawnchair.layouts

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import com.android.launcher3.LauncherSettings.Favorites

/**
 * Origami: the separate-layouts switch ("Same home screen on both screens" turned off) and the
 * inner table, on the device. Plan: docs/plans/SEPARATE_LAYOUTS.md, M1 (storage only).
 *
 * **Off and hidden in M1.** There is no row in Settings, and [isOn] is false whatever is stored
 * until [AVAILABLE] is set by the stage that makes the inner screen bind only its own layout
 * (M2): before that, an inner layout in the model would be drawn on top of the cover's. So with
 * this build nothing reads or writes `favorites_inner`; [HomeLayouts] answers "cover" for every
 * question while the switch is off.
 */
object SeparateLayouts {

    private const val TAG = "FoldHome"

    /** Set to true by M2 (per-layout bind). Until then the switch can't be turned on. */
    const val AVAILABLE = false

    const val PREFS = "origami_separate_layouts"
    const val KEY_ON = "separate_layouts_on"

    @Volatile private var cached: Boolean? = null

    /** Whether the switch is on (never, in M1: see [AVAILABLE]). */
    @JvmStatic
    fun isOn(context: Context): Boolean {
        if (!AVAILABLE) return false
        cached?.let { return it }
        val on = runCatching {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ON, false)
        }.getOrDefault(false)
        cached = on
        return on
    }

    /** The table a write for an item of [layout] goes to (`favorites` while off). */
    @JvmStatic
    fun tableForWrite(context: Context, layout: Int): String =
        HomeLayouts.tableForWrite(layout, isOn(context))

    /** Whether [db] holds the inner table. */
    @JvmStatic
    fun innerTableExists(db: SQLiteDatabase): Boolean = runCatching {
        db.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='table' AND name=?",
            arrayOf(HomeLayouts.INNER_TABLE),
        ).use { it.moveToFirst() }
    }.getOrDefault(false)

    /**
     * Creates the inner table with `favorites`' schema (for the migration, M3; nothing calls it
     * while the switch can't be turned on).
     */
    @JvmStatic
    fun createInnerTable(db: SQLiteDatabase, myProfileId: Long) {
        Favorites.addTableToDb(db, myProfileId, true, HomeLayouts.INNER_TABLE)
        Log.i(TAG, "separate layouts: ${HomeLayouts.INNER_TABLE} ready")
    }

    /** The tables the loader reads (only `favorites` while off). */
    @JvmStatic
    fun tablesToLoad(context: Context, db: SQLiteDatabase): List<String> {
        val on = isOn(context)
        // Only look for the table when the switch is on: off, the answer is `favorites` anyway
        return HomeLayouts.tablesToLoad(on, on && innerTableExists(db))
    }

    /** The widget ids [table] refers to (empty when it doesn't exist). */
    @JvmStatic
    fun widgetIdsIn(db: SQLiteDatabase, table: String): List<Int> = runCatching {
        db.rawQuery(
            "SELECT ${Favorites.APPWIDGET_ID} FROM $table WHERE ${Favorites.ITEM_TYPE}=${Favorites.ITEM_TYPE_APPWIDGET}",
            null,
        ).use { c ->
            val out = ArrayList<Int>(c.count)
            while (c.moveToNext()) out += c.getInt(0)
            out
        }
    }.getOrDefault(emptyList())

    /** (row id, appWidgetId) of every row of [table] using [appWidgetId]. */
    @JvmStatic
    fun rowsUsingWidgetId(db: SQLiteDatabase, table: String, appWidgetId: Int): List<Pair<Int, Int>> = runCatching {
        db.rawQuery(
            "SELECT ${Favorites._ID} FROM $table WHERE ${Favorites.APPWIDGET_ID}=?",
            arrayOf(appWidgetId.toString()),
        ).use { c ->
            val out = ArrayList<Pair<Int, Int>>()
            while (c.moveToNext()) out += c.getInt(0) to appWidgetId
            out
        }
    }.getOrDefault(emptyList())

    /**
     * Whether the widget host may delete [appWidgetId] when the row [rowId] of [table] goes
     * ([WidgetIdRefs.mayDeleteHostId]). Always true without an inner table (Launcher3's own
     * behaviour); with one, only when no other row of either table uses the id.
     */
    @JvmStatic
    fun mayDeleteHostId(db: SQLiteDatabase, appWidgetId: Int, table: String, rowId: Int): Boolean {
        if (!innerTableExists(db)) return true
        val ok = WidgetIdRefs.mayDeleteHostId(
            appWidgetId, table, rowId,
            rowsUsingWidgetId(db, HomeLayouts.COVER_TABLE, appWidgetId),
            rowsUsingWidgetId(db, HomeLayouts.INNER_TABLE, appWidgetId),
        )
        if (!ok) Log.i(TAG, "separate layouts: widget id $appWidgetId kept, the other screen still uses it")
        return ok
    }
}
