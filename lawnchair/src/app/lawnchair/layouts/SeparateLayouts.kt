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
import app.lawnchair.preferences.FoldDevice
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
     * Whether the switch can be turned on at all. True from M3 (the migration and the Settings
     * row, Home screen › "Same home screen on both screens"). The stored default is still
     * "same home screen" (separate off), so until it is turned off every path answers exactly as
     * before.
     */
    const val AVAILABLE = true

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
        linkedWidgetIds = emptySet()
    }

    /**
     * The rule (pure): the stored switch counts only on a device that folds ([FoldDevice]). A phone
     * that doesn't fold (or a foldable acting as one) is one screen with the cover's home screen;
     * the stored switch and the inner layout are kept, so a backup from a foldable loses nothing.
     */
    @JvmStatic
    fun effectiveOn(stored: Boolean, foldable: Boolean): Boolean = stored && foldable

    @Volatile private var lastFoldable: Boolean? = null

    /**
     * Whether each screen has its own home screen now: the stored switch ([isStoredOn]) on a
     * device that folds ([effectiveOn]). What the loader, binds and writes go by.
     */
    @JvmStatic
    fun isOn(context: Context): Boolean {
        onForTest?.let { return it }
        if (!AVAILABLE) return false
        val foldable = FoldDevice.isFoldable
        if (lastFoldable != foldable) {
            // Whether it folds changed (Launcher3's device type, or Developer options › Act as a
            // phone that doesn't fold): the prepared bind sets were made for the other answer
            if (lastFoldable != null) bindSets.clear()
            lastFoldable = foldable
        }
        return effectiveOn(isStoredOn(context), foldable)
    }

    /** The stored switch, whatever the device ("Same home screen on both screens" off). */
    @JvmStatic
    fun isStoredOn(context: Context): Boolean {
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

    @JvmStatic
    fun prefs(context: Context): android.content.SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * Stores the switch ([on] = separate layouts; "Same home screen on both screens" off) and drops
     * the prepared bind sets. Only [SeparateLayoutsMigration] calls it, which reloads home after.
     */
    @JvmStatic
    fun setOn(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_ON, on).commit()
        cached = on
        bindSets.clear()
        if (!on) linkedWidgetIds = emptySet()
    }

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
        // Origami (1 Jan 2027): the layout's own screen's Glance height (GlanceHeightSplit)
        return if (reserves) GlancePlacement.layoutRows(context, layout) else 0
    }

    /**
     * M5: the Glance rows page [screenId] of the inner layout keeps, by the separate-layouts rule
     * ([WideHome.reservesGlanceRows]) whether the switch is on or off: for work on the inner
     * table itself (fine grid conversion, Glance reflow), which is only ever shown with it on.
     */
    @JvmStatic
    fun innerGlanceReservedRows(context: Context, screenId: Int): Int =
        innerGlanceReservedRows(context, screenId, GlancePlacement.layoutRows(context, HomeLayouts.INNER))

    /** [innerGlanceReservedRows] for a Glance of [rows] rows (the size the layout was laid out for). */
    @JvmStatic
    fun innerGlanceReservedRows(context: Context, screenId: Int, rows: Int): Int {
        val placement = GlancePlacement.current(context)
        val reserves = WideHome.reservesGlanceRows(
            separateOn = true,
            screenId = screenId,
            pinned = placement == GlancePlacement.PINNED,
            everyPage = placement == GlancePlacement.EVERY_PAGE,
            pairedFullWidth = false,
        )
        return if (reserves) rows else 0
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

    /**
     * M4: the widget ids both layouts use (linked widgets, [LayoutEditRules.linkedWidgetIds]),
     * worked out with each prepared bind set, so the widget long-press menu can offer
     * "Make separate" without reading the model on the main thread. Empty while off.
     */
    @JvmStatic
    @Volatile
    var linkedWidgetIds: Set<Int> = emptySet()
        private set

    /** M4: [appWidgetId] is no longer linked (Make separate gave one row a new id). */
    @JvmStatic
    fun forgetLinked(appWidgetId: Int) {
        linkedWidgetIds = linkedWidgetIds - appWidgetId
    }

    /** M4: [appWidgetId] is linked again (Make separate's Undo). */
    @JvmStatic
    fun rememberLinked(appWidgetId: Int) {
        linkedWidgetIds = linkedWidgetIds + appWidgetId
    }

    private fun prepare(all: WorkspaceData, layout: Int): LayoutBindSet.Prepared<WorkspaceData> {
        val start = android.os.SystemClock.uptimeMillis()
        val picked = android.util.SparseArray<com.android.launcher3.model.data.ItemInfo>()
        val widgetRows = ArrayList<LayoutEditRules.WidgetRow>()
        all.forEach {
            if (LayoutBindSet.shows(true, layout, it.layout)) picked.put(it.id, it)
            if (it is com.android.launcher3.model.data.LauncherAppWidgetInfo) {
                widgetRows += LayoutEditRules.WidgetRow(it.id, it.layout, it.appWidgetId)
            }
        }
        linkedWidgetIds = LayoutEditRules.linkedWidgetIds(true, widgetRows)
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
        val exists = on && innerTableExists(db)
        if (on && !exists) {
            // M3: on, but the database has no inner layout (a backup from before separate layouts
            // was restored, or a new database): same home screen again, nothing to show or lose
            Log.w(TAG, "separate layouts: on but the database has no inner layout; same home screen on both screens again")
            setOn(context, false)
            SeparateLayoutsMigration.relayout(context)
        }
        return HomeLayouts.tablesToLoad(on && exists, exists)
    }

    /**
     * M3: Launcher3's grid migration (the cover's grid or dock count changed, so the database file
     * name did) copies `favorites` into a new file. The inner layout goes with it, exactly as it
     * is: its grid is its own. Ids that clash with the migrated cover rows are moved up (children
     * follow their folder). Never throws; a failure is logged and the old file keeps its copy.
     */
    @JvmStatic
    fun carryInnerLayout(context: Context, from: SQLiteDatabase, to: SQLiteDatabase) {
        try {
            if (from.path == to.path || !innerTableExists(from)) return
            com.android.launcher3.provider.LauncherDbUtils.copyTable(
                from, HomeLayouts.INNER_TABLE, to, HomeLayouts.INNER_TABLE, context,
            )
            val clash = to.rawQuery(
                "SELECT COUNT(*) FROM ${HomeLayouts.INNER_TABLE} WHERE ${Favorites._ID} IN (SELECT ${Favorites._ID} FROM ${Favorites.TABLE_NAME})",
                null,
            ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
            if (clash > 0) {
                val max = to.rawQuery(
                    "SELECT MAX(m) FROM (SELECT MAX(${Favorites._ID}) AS m FROM ${Favorites.TABLE_NAME} UNION ALL SELECT MAX(${Favorites._ID}) FROM ${HomeLayouts.INNER_TABLE})",
                    null,
                ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
                val off = max + 1
                to.execSQL(
                    "UPDATE ${HomeLayouts.INNER_TABLE} SET ${Favorites._ID} = ${Favorites._ID} + $off, " +
                        "${Favorites.CONTAINER} = CASE WHEN ${Favorites.CONTAINER} >= 0 THEN ${Favorites.CONTAINER} + $off ELSE ${Favorites.CONTAINER} END",
                )
            }
            Log.i(TAG, "separate layouts: inner layout moved to ${to.path?.substringAfterLast('/')}${if (clash > 0) " ($clash ids moved up)" else ""}")
        } catch (t: Throwable) {
            Log.e(TAG, "separate layouts: couldn't move the inner layout to the new database file; the old file keeps it", t)
        }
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
