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
import app.lawnchair.smartspace.glance.GlancePlacement
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.model.data.WorkspaceData

/**
 * Origami: the separate-layouts switch ("Same home screen on both screens" turned off) and the
 * inner table, on the device. Plan: docs/plans/SEPARATE_LAYOUTS.md, M1 (storage only).
 *
 * **Off and hidden in M1 and M2.** There is no row in Settings, and [isOn] is false whatever is stored
 * until [AVAILABLE] is set by the stage that makes the inner screen bind only its own layout
 * (M2): before that, an inner layout in the model would be drawn on top of the cover's. So with
 * this build nothing reads or writes `favorites_inner`; [HomeLayouts] answers "cover" for every
 * question while the switch is off.
 */
object SeparateLayouts {

    private const val TAG = "FoldHome"

    /**
     * Whether the switch can be turned on at all. Still false in M2 (the per-layout bind is built
     * but the migration, M3, and the Settings row aren't): nothing reads or writes
     * `favorites_inner`, and every M2 path answers exactly as before.
     */
    const val AVAILABLE = false

    const val PREFS = "origami_separate_layouts"
    const val KEY_ON = "separate_layouts_on"

    @Volatile private var cached: Boolean? = null

    // Tests only (setOnForTest): null in every real run, so the switch reads as below
    @Volatile private var onForTest: Boolean? = null

    /**
     * Tests only: answers [isOn] with [on] (null: back to the real answer) and drops the prepared
     * bind sets. Nothing in the app calls it.
     */
    @JvmStatic
    @androidx.annotation.VisibleForTesting
    fun setOnForTest(on: Boolean?) {
        onForTest = on
        cached = null
        bindSets.clear()
    }

    /** Whether the switch is on (never, in M1: see [AVAILABLE]). */
    @JvmStatic
    fun isOn(context: Context): Boolean {
        onForTest?.let { return it }
        if (!AVAILABLE) return false
        cached?.let { return it }
        val on = runCatching {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ON, false)
        }.getOrDefault(false)
        cached = on
        return on
    }

    /** The inner grid's stored columns and rows (logical cells; 0 = derived, M5's setting). */
    const val KEY_INNER_COLUMNS = "inner_columns"
    const val KEY_INNER_ROWS = "inner_rows"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * The home grid (columns, rows, in the cells the loader and CellLayout count, so times the
     * DIY fine-grid multiplier) of the wide inner page when [wideHome], else the cover's
     * (inv.numColumns / inv.numRows, exactly as before).
     */
    @JvmStatic
    fun homeGrid(context: Context, inv: InvariantDeviceProfile, wideHome: Boolean): IntArray {
        if (!wideHome) return intArrayOf(inv.numColumns, inv.numRows)
        val m = inv.foldGridMultiplier.coerceAtLeast(1)
        val p = runCatching { prefs(context) }.getOrNull()
        val cols = (p?.getInt(KEY_INNER_COLUMNS, 0) ?: 0) * m
        val rows = (p?.getInt(KEY_INNER_ROWS, 0) ?: 0) * m
        return WideHome.homeGrid(true, inv.numColumns, inv.numRows, cols, rows)
    }

    /**
     * How far a widget may grow on either screen ([WideHome.largestGrid]): exactly
     * inv.numColumns x inv.numRows while off. Widget span limits (provider info, stacks, the
     * Glance widget) use it; each page still clamps to its own grid when it places or resizes.
     */
    @JvmStatic
    fun largestHomeGrid(context: Context, inv: InvariantDeviceProfile): IntArray {
        if (!isOn(context)) return intArrayOf(inv.numColumns, inv.numRows)
        val inner = homeGrid(context, inv, true)
        return WideHome.largestGrid(true, inv.numColumns, inv.numRows, inner[0], inner[1])
    }

    /** The default size limit for a new widget ([WideHome.smallestGrid]); inv's grid while off. */
    @JvmStatic
    fun smallestHomeGrid(context: Context, inv: InvariantDeviceProfile): IntArray {
        if (!isOn(context)) return intArrayOf(inv.numColumns, inv.numRows)
        val inner = homeGrid(context, inv, true)
        return WideHome.smallestGrid(true, inv.numColumns, inv.numRows, inner[0], inner[1])
    }

    /** The grid the loader checks rows of [layout] against ([WideHome.gridForLayout]). */
    @JvmStatic
    fun gridForLayout(context: Context, inv: InvariantDeviceProfile, layout: Int): IntArray =
        homeGrid(context, inv, isOn(context) && layout == HomeLayouts.INNER)

    /**
     * How many top rows of page [screenId] of [layout] are kept for the Glance. Separate off:
     * exactly GlancePlacement.reservedRows. Separate on: [WideHome.reservesGlanceRows] (no paired
     * page-1 reservation on either screen). Reads the Glance settings, changes none of them.
     */
    @JvmStatic
    fun glanceReservedRows(context: Context, layout: Int, screenId: Int): Int {
        if (!isOn(context)) return GlancePlacement.reservedRows(context, screenId)
        val placement = GlancePlacement.current(context)
        val reserves = WideHome.reservesGlanceRows(
            separateOn = true,
            screenId = screenId,
            pinned = placement == GlancePlacement.PINNED,
            everyPage = placement == GlancePlacement.EVERY_PAGE,
            pairedFullWidth = false,
        )
        return if (reserves) GlancePlacement.rows(context) else 0
    }

    /** The page order key of [layout] (Launcher3's own while off). */
    @JvmStatic
    fun screenOrderKey(context: Context, layout: Int): String =
        HomeLayouts.screenOrderKey(layout, isOn(context))

    /**
     * Item sets per layout, prepared ahead so a fold binds the other layout from memory
     * ([LayoutBindSet]). Empty while off: nothing is prepared or filtered then.
     */
    @JvmField
    val bindSets = LayoutBindSet.Cache<WorkspaceData>()

    /**
     * The items a bind on a screen showing [shownLayout] binds, and the note for the fold timing
     * line. Off: [all] itself (no copy, no filter). On: the layout's prepared set when the model
     * hasn't changed since it was made, else one made now.
     */
    @JvmStatic
    fun itemsToBind(context: Context, all: WorkspaceData, shownLayout: Int): Pair<WorkspaceData, String?> {
        if (!isOn(context)) return all to null
        val key = LayoutBindSet.Key(all.version, all.modificationId, shownLayout)
        bindSets.get(key)?.let { p ->
            return p.items to LayoutBindSet.planNote(shownLayout, true, p.items.count(), all.count(), p.tookMs)
        }
        val p = prepare(all, shownLayout)
        bindSets.put(p)
        return p.items to LayoutBindSet.planNote(shownLayout, false, p.items.count(), all.count(), p.tookMs)
    }

    /**
     * Prepares the set of [layout] from [all] (model thread, after a bind, for the layout the next
     * fold shows). Does nothing while off or when a fresh set is already there.
     */
    @JvmStatic
    fun preload(context: Context, all: WorkspaceData, layout: Int) {
        if (!isOn(context)) return
        val key = LayoutBindSet.Key(all.version, all.modificationId, layout)
        if (bindSets.has(key)) return
        val p = prepare(all, layout)
        bindSets.put(p)
        Log.d(TAG, "separate layouts: ${HomeLayouts.name(layout)} layout preloaded, ${p.items.count()} of ${all.count()} items in ${p.tookMs} ms")
    }

    private fun prepare(all: WorkspaceData, layout: Int): LayoutBindSet.Prepared<WorkspaceData> {
        val start = android.os.SystemClock.uptimeMillis()
        val picked = android.util.SparseArray<com.android.launcher3.model.data.ItemInfo>()
        all.forEach { if (LayoutBindSet.shows(true, layout, it.layout)) picked.put(it.id, it) }
        val data = WorkspaceData.ImmutableWorkspaceData(all.version, all.modificationId, emptyList(), picked)
        return LayoutBindSet.Prepared(
            LayoutBindSet.Key(all.version, all.modificationId, layout),
            data,
            android.os.SystemClock.uptimeMillis() - start,
        )
    }

    /**
     * The items of [items] that belong to [layout] (all of them while off): for code that reads
     * the model's dock or pages itself, such as the inner screen's dock tray.
     */
    @JvmStatic
    fun <T : com.android.launcher3.model.data.ItemInfo> ofLayout(context: Context, items: Iterable<T>, layout: Int): List<T> =
        LayoutBindSet.select(items, isOn(context), layout) { it.layout }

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
