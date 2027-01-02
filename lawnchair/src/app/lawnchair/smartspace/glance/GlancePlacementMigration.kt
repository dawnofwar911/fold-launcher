package app.lawnchair.smartspace.glance

import app.lawnchair.diy.HomeItemGuard
import app.lawnchair.diy.HomeItemGuardDb
import android.content.ContentValues
import android.content.Context
import android.os.Process
import android.provider.BaseColumns
import android.util.Log
import androidx.annotation.WorkerThread
import app.lawnchair.preferences2.firstCached
import app.lawnchair.layouts.HomeLayouts
import app.lawnchair.layouts.SeparateLayouts
import app.lawnchair.preferences.scope.GlanceHeightSplit
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.WorkspaceLayoutManager
import com.android.launcher3.model.ModelDbController
import com.android.launcher3.model.data.LauncherAppWidgetInfo
import com.android.launcher3.util.GridOccupancy
import com.android.launcher3.widget.custom.CustomWidgetManager

/**
 * Origami: brings the workspace DB in line with [GlancePlacement] before the loader reads
 * it (the loader drops items that overlap a reserved row, so they must be moved first).
 *
 * - "Move anywhere": adds the Glance widget at the top of the first page when switching to it.
 * - Otherwise: removes the Glance widget, and moves items out of every reserved top row (rows 0-1
 *   with "Glance height: 2 rows") to the first free cell on their page, or onto a new page when it
 *   is full.
 *
 * Changing the Glance size (height 1-3 rows, width normal / full) moves the home screen out of its
 * way with [GlanceReflow]: each page moves down as a whole and only what is pushed past the bottom
 * goes to the top of the next page (same columns, cascading, new pages at the end). Before anything
 * moves the whole home screen is copied ([GlanceResizeBackup], Backup & restore); the moves are
 * written in one transaction and read back, and anything unexpected rolls it all back and keeps
 * the old size. Nothing is deleted or resized, every move is logged (tag GlancePlacement,
 * "reflow:"), and the last reflow can be undone from the snackbar ([GlanceReflowUndo]). A size that
 * can't fit is kept back ([GlancePlacement.held]) and the setting returns to the size the layout
 * has. In "Move anywhere" the widget grows to / shrinks from the new height instead. Every other
 * load runs the recovery ([GlanceReflow.recover]): an item off the grid, under the Glance or on
 * another item, which the loader would drop, moves to a free spot.
 *
 * Everything except adding the widget is idempotent and runs on every load, so a widget the user
 * removed in "Move anywhere" is not added back.
 */
object GlancePlacementMigration {

    private const val TAG = "GlancePlacement"
    private const val PREFS_NAME = "fold_glance_placement"
    private const val KEY_APPLIED = "applied"
    private const val KEY_ROWS = "rows" // Fold: the Glance height (rows) last applied
    private const val KEY_FULL = "full_width" // Origami: the Glance width (full across the inner screen) last applied
    private const val KEY_STORED_ROWS = "stored_rows" // Origami: the Glance height setting last applied
    private const val KEY_STORED_WIDTH = "stored_width" // Origami: the Glance width setting last applied
    private const val OFF = "off"
    private const val KEY_REPLACED = "layout_replaced" // Origami: a restored layout, already laid out for the size in the settings
    // Origami: separate layouts (M5), what the inner layout was last laid out for
    private const val KEY_APPLIED_INNER = "applied_inner"
    private const val KEY_ROWS_INNER = "rows_inner"
    // Origami (1 Jan 2027): Glance height per screen (GlanceHeightSplit): each screen's height
    // setting last applied, and the inner layout's own last applied setting
    private const val KEY_STORED_COVER = "stored_rows_cover"
    private const val KEY_STORED_INNER = "stored_rows_inner_screen"
    private const val KEY_STORED_ROWS_INNER = "stored_rows_inner_layout"

    internal class Item(
        val id: Int,
        val screen: Int,
        val x: Int,
        val y: Int,
        val spanX: Int,
        val spanY: Int,
        val isGlance: Boolean,
    )

    @JvmStatic
    @WorkerThread
    fun apply(context: Context, db: ModelDbController) {
        val placement = GlancePlacement.current(context)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val idp = InvariantDeviceProfile.INSTANCE.get(context)
        // Fold: DIY fine grid; [rows] stays in whole rows (it is what's remembered), the grid
        // work below is in sub-cells.
        val m = idp.foldGridMultiplier.coerceAtLeast(1)
        val applied = prefs.getString(KEY_APPLIED, null)
        // A layout put back from a copy is already laid out for the settings it came with: that
        // load only recovers (no reflow, nothing to undo)
        val replaced = prefs.getBoolean(KEY_REPLACED, false)
        val samePlacement = replaced || applied == (placement?.toString() ?: OFF)
        // A size the layout couldn't take earlier is held back; try the asked-for size again
        GlancePlacement.held = null
        // Origami (1 Jan 2027): the rows the cover's (or the one shared) layout keeps, from each
        // screen's own height (GlanceHeightSplit.layoutRows)
        var rows = GlancePlacement.layoutRows(context, HomeLayouts.COVER)
        var full = GlancePlacement.fullWidth(context)
        val appliedRows = if (replaced || !prefs.contains(KEY_ROWS)) rows else prefs.getInt(KEY_ROWS, rows)
        val appliedFull = if (replaced) full else prefs.getBoolean(KEY_FULL, false)
        // The stored settings (whatever the source), to tell the user's own size change apart
        val prefs2 = app.lawnchair.preferences2.PreferenceManager2.INSTANCE.get(context)
        // Origami (1 Jan 2027): this layout's stored height (the cover's, or the larger of the two
        // screens' while they share one layout) and each screen's, for Undo
        val storedRows = GlancePlacement.layoutStoredRows(context, HomeLayouts.COVER)
        val storedWidth = prefs2.glanceWidth.firstCached(prefs2)
        val stored = GlanceHeightSplit.Heights(GlancePlacement.storedRowsOn(context, false), GlancePlacement.storedRowsOn(context, true))
        val lastStored = if (replaced) stored else GlanceHeightSplit.Heights(
            prefs.getInt(KEY_STORED_COVER, prefs.getInt(KEY_STORED_ROWS, stored.cover)),
            prefs.getInt(KEY_STORED_INNER, prefs.getInt(KEY_STORED_ROWS, stored.inner)),
        )
        val resize = System.currentTimeMillis()
        val lastStoredRows = if (replaced) storedRows else prefs.getInt(KEY_STORED_ROWS, storedRows)
        val lastStoredWidth = if (replaced) storedWidth else prefs.getString(KEY_STORED_WIDTH, storedWidth) ?: storedWidth
        try {
            if (placement == GlancePlacement.FREE) {
                if (applied != placement.toString()) {
                    addWidgetIfMissing(context, db, idp, rows * m)
                } else if (appliedRows != rows) {
                    resizeWidget(db, idp, appliedRows, rows, m)
                }
                full = false
            } else {
                db.delete(
                    "${Favorites.ITEM_TYPE}=${Favorites.ITEM_TYPE_CUSTOM_APPWIDGET} AND ${Favorites.APPWIDGET_PROVIDER}=?",
                    arrayOf(GlanceWidget.COMPONENT.flattenToString()),
                )
                if (placement != null) {
                    val sizeChanged = samePlacement && (appliedRows != rows || appliedFull != full)
                    // Origami: separate layouts (M2): the cover's own pages only (no paired page-1
                    // reservation); exactly as before while "Same home screen" is on
                    val separateOn = SeparateLayouts.isOn(context)
                    val oldReserved: (Int) -> Int = { screen ->
                        if (!samePlacement) 0 else reservedFor(placement, screen, appliedRows, appliedFull && !separateOn) * m
                    }
                    val newReserved: (Int) -> Int = { screen ->
                        (if (separateOn) SeparateLayouts.glanceReservedRows(context, HomeLayouts.COVER, screen)
                        else GlancePlacement.reservedRows(context, screen)) * m
                    }
                    // Set straight back to the size before the last resize: that is Undo, so the
                    // items go back exactly (not a second reflow, and the last copy is kept)
                    if (sizeChanged && (storedRows != lastStoredRows || storedWidth != lastStoredWidth)) {
                        GlanceReflowUndo.armIfReverse(context, lastStoredRows, lastStoredWidth, storedRows, storedWidth)
                    }
                    // Undo of the last reflow: items go back where they were first
                    val undone = GlanceReflowUndo.restoreIfAsked(
                        context, db, storedRows, storedWidth, idp.numColumns, idp.numRows, newReserved, m,
                    )
                    val items = readDesktopItems(db).filter { !it.isGlance }.map {
                        GlanceReflow.Item(it.id, it.screen, it.x, it.y, it.spanX, it.spanY)
                    }
                    val reflow = sizeChanged || !samePlacement
                    var plan = if (reflow) {
                        GlanceReflow.plan(
                            items, idp.numColumns, idp.numRows, oldReserved, newReserved,
                            allowShift = samePlacement && !undone, firstNewScreen = db.newScreenId, step = m,
                        )
                    } else {
                        // Every other load: anything the loader would drop (off the grid, under the
                        // Glance, on another item) moves on its own; the rest stays put
                        GlanceReflow.recover(
                            items, idp.numColumns, idp.numRows, newReserved,
                            allowOverlap = allowsOverlap(context, m), firstNewScreen = db.newScreenId, step = m,
                        )
                    }
                    if (!plan.ok && sizeChanged) {
                        plan = keepSize(context, items, idp, m, rows, full, appliedRows, appliedFull, lastStoredRows, lastStoredWidth, keptHeights(context, stored, lastStored), oldReserved, db, plan.reason)
                        rows = GlancePlacement.layoutRows(context, HomeLayouts.COVER)
                        full = GlancePlacement.fullWidth(context)
                    }
                    if (plan.ok) {
                        val userChanged = storedRows != lastStoredRows || storedWidth != lastStoredWidth
                        val keepForUndo = sizeChanged && userChanged && !undone && plan.moved > 0 && GlancePlacement.held == null
                        // A copy of the whole home screen before a resize moves anything (Backup &
                        // restore > Restore home from before the Glance resize)
                        if (keepForUndo) GlanceResizeBackup.save(context, db.db, m, lastStoredRows, lastStoredWidth, storedRows, storedWidth, plan.moved, lastStored)
                        val written = applyPlanChecked(db, items, plan, idp.numColumns, idp.numRows, newReserved, allowsOverlap(context, m))
                        if (written && keepForUndo) {
                            GlanceReflowUndo.record(
                                context, plan.moves, lastStoredRows, lastStoredWidth, storedRows, storedWidth,
                                before = lastStored, after = stored, resize = resize,
                            )
                        } else if (written && sizeChanged && userChanged && !undone && plan.moved == 0) {
                            // Origami (1 Jan 2027): resized without moving anything; an older snapshot
                            // of this layout isn't the last resize any more
                            GlanceReflowUndo.forgetLayout(context, inner = false)
                        } else if (!written && sizeChanged && GlancePlacement.held == null) {
                            // Nothing was written: the layout is still the old size's, so keep it
                            keepSize(context, items, idp, m, rows, full, appliedRows, appliedFull, lastStoredRows, lastStoredWidth, keptHeights(context, stored, lastStored), oldReserved, db, "the written layout failed its checks")
                            rows = GlancePlacement.layoutRows(context, HomeLayouts.COVER)
                            full = GlancePlacement.fullWidth(context)
                        }
                    } else if (!samePlacement) {
                        // Last resort (a placement switch only, never a size change): the old rules,
                        // which may shorten a widget taller than the page below the Glance rather
                        // than leave it where the loader would drop it.
                        Log.e(TAG, "reflow: ${plan.reason}; falling back to moving items out of the Glance rows")
                        moveItemsOutOfTopRow(context, db, idp, rows * m)
                    } else {
                        Log.w(TAG, "reflow: ${plan.reason}; nothing moved")
                    }
                }
            }
            prefs.edit()
                .remove(KEY_REPLACED)
                .putString(KEY_APPLIED, placement?.toString() ?: OFF)
                .putInt(KEY_ROWS, rows)
                .putBoolean(KEY_FULL, full)
                .putInt(KEY_STORED_ROWS, if (GlancePlacement.held != null) lastStoredRows else storedRows)
                .putInt(KEY_STORED_COVER, if (GlancePlacement.held != null) lastStored.cover else stored.cover)
                .putInt(KEY_STORED_INNER, if (GlancePlacement.held != null) lastStored.inner else stored.inner)
                .putString(KEY_STORED_WIDTH, if (GlancePlacement.held != null) lastStoredWidth else storedWidth)
                .apply()
        } catch (e: RuntimeException) {
            Log.e(TAG, "Failed to apply Glance placement $placement", e)
        }
        applyInner(
            context, db, placement, idp, m,
            innerResize(context, prefs, replaced, storedWidth, lastStoredWidth, stored, lastStored, resize),
        )
    }

    /**
     * Origami (1 Jan 2027): the heights to put back when the cover's (or the shared) layout can't
     * take the asked-for size: with separate home screens only the cover's (the inner layout is
     * laid out on its own), else both screens' last applied heights.
     */
    private fun keptHeights(context: Context, stored: GlanceHeightSplit.Heights, lastStored: GlanceHeightSplit.Heights) =
        if (SeparateLayouts.isOn(context)) GlanceHeightSplit.Heights(lastStored.cover, stored.inner) else lastStored

    /** The inner layout's view of this load (M5): its own screen's height, its own last applied one. */
    private fun innerResize(
        context: Context,
        prefs: android.content.SharedPreferences,
        replaced: Boolean,
        storedWidth: String,
        lastStoredWidth: String,
        stored: GlanceHeightSplit.Heights,
        lastStored: GlanceHeightSplit.Heights,
        resize: Long,
    ): InnerResize {
        val rows = GlancePlacement.layoutRows(context, HomeLayouts.INNER)
        val storedRows = GlancePlacement.layoutStoredRows(context, HomeLayouts.INNER)
        val lastStoredRows = if (replaced) storedRows else prefs.getInt(KEY_STORED_ROWS_INNER, storedRows)
        return InnerResize(replaced, rows, storedRows, storedWidth, lastStoredRows, lastStoredWidth, stored, lastStored, resize)
    }

    /** Origami: the cover pass's view of this load, for the inner layout's own reflow (M5). */
    private class InnerResize(
        val replaced: Boolean,
        val rows: Int,
        val storedRows: Int,
        val storedWidth: String,
        val lastStoredRows: Int,
        val lastStoredWidth: String,
        val stored: GlanceHeightSplit.Heights,
        val lastStored: GlanceHeightSplit.Heights,
        val resize: Long,
    ) {
        val userChanged get() = storedRows != lastStoredRows || storedWidth != lastStoredWidth
    }

    /**
     * Origami: separate layouts (M2), the inner layout's own Glance, on `favorites_inner` with the
     * wide page's grid and the inner reserved rows. Does nothing while "Same home screen on both
     * screens" is on or without the inner table, so with the switch off this is exactly today.
     *
     * Only the every-load part runs here: "Move anywhere" adds the inner layout's own Glance
     * widget when it has none; otherwise the Glance widget row goes and anything the loader would
     * drop (under the Glance, off the wide grid) moves to a free cell or a new page of the inner
     * layout, through the same checked, rolled-back-on-failure write as the cover's. Nothing is
     * deleted. M5: a Glance size change reflows the inner layout too, with its own Undo.
     */
    private fun applyInner(context: Context, db: ModelDbController, placement: GlancePlacement?, idp: InvariantDeviceProfile, m: Int, r: InnerResize) {
        if (!SeparateLayouts.isOn(context)) return
        val table = HomeLayouts.INNER_TABLE
        val log = app.lawnchair.layouts.LayoutEditRules.TAG
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        try {
            if (!SeparateLayouts.innerTableExists(db.db)) return
            val grid = SeparateLayouts.gridForLayout(context, idp, HomeLayouts.INNER)
            val cols = grid[0]
            val gridRows = grid[1]
            if (placement == GlancePlacement.FREE) {
                addWidgetIfMissing(context, db, cols, gridRows, r.rows * m, table, HomeLayouts.INNER)
                prefs.edit().putString(KEY_APPLIED_INNER, placement.toString()).putInt(KEY_ROWS_INNER, r.rows).putInt(KEY_STORED_ROWS_INNER, r.storedRows).apply()
                return
            }
            db.delete(
                table,
                "${Favorites.ITEM_TYPE}=${Favorites.ITEM_TYPE_CUSTOM_APPWIDGET} AND ${Favorites.APPWIDGET_PROVIDER}=?",
                arrayOf(GlanceWidget.COMPONENT.flattenToString()),
            )
            if (placement == null) {
                prefs.edit().putString(KEY_APPLIED_INNER, OFF).apply()
                return
            }
            // M5: the inner layout gets the same reflow as the cover when the Glance size changes
            // (each page moves down as a whole, only what is pushed past the bottom goes to the
            // next page, never deleted), with its own moves kept for Undo. Before M5 (no record
            // of what it was laid out for), a load only recovers, exactly as in M2.
            val appliedPlacement = prefs.getString(KEY_APPLIED_INNER, null)
            val samePlacement = r.replaced || appliedPlacement == null || appliedPlacement == placement.toString()
            val appliedRows = if (r.replaced || !prefs.contains(KEY_ROWS_INNER)) r.rows else prefs.getInt(KEY_ROWS_INNER, r.rows)
            val sizeChanged = samePlacement && appliedRows != r.rows
            val reflow = sizeChanged || !samePlacement
            val oldReserved: (Int) -> Int = { screen ->
                if (!samePlacement) 0 else SeparateLayouts.innerGlanceReservedRows(context, screen, appliedRows) * m
            }
            val reserved: (Int) -> Int = { screen -> SeparateLayouts.glanceReservedRows(context, HomeLayouts.INNER, screen) * m }
            val undone = GlanceReflowUndo.restoreIfAsked(
                context, db, r.storedRows, r.storedWidth, cols, gridRows, reserved, m, table,
            )
            val items = readDesktopItems(db, table).filter { !it.isGlance }.map {
                GlanceReflow.Item(it.id, it.screen, it.x, it.y, it.spanX, it.spanY)
            }
            val overlap = allowsOverlap(context, m)
            fun recoverPlan() = GlanceReflow.recover(
                items, cols, gridRows, reserved,
                allowOverlap = overlap, firstNewScreen = db.getNewScreenId(HomeLayouts.INNER), step = m,
            )
            var plan = if (reflow) {
                GlanceReflow.plan(
                    items, cols, gridRows, oldReserved, reserved,
                    allowShift = samePlacement && !undone, firstNewScreen = db.getNewScreenId(HomeLayouts.INNER), step = m,
                )
            } else {
                recoverPlan()
            }
            var reflowed = reflow
            if (!plan.ok && reflow) {
                // Nothing is deleted or shrunk: only what the loader would drop moves on its own
                Log.w(log, "glance reflow (inner layout): ${plan.reason}; only moving what's under the Glance")
                plan = recoverPlan()
                reflowed = false
            }
            if (!plan.ok) {
                Log.w(TAG, "inner layout: ${plan.reason}; nothing moved")
                return
            }
            if (reflow) {
                Log.i(log, "glance reflow (inner layout): Glance $appliedRows -> ${r.rows} rows, ${plan.moved} item(s) to move${if (plan.newScreens.isNotEmpty()) ", new pages ${plan.newScreens}" else ""}")
            }
            val written = applyPlanChecked(db, items, plan, cols, gridRows, reserved, overlap, table)
            if (!written) {
                // The layout is still laid out for the old size; the next load tries again
                Log.w(log, "glance reflow (inner layout): not written; kept for the next load")
                return
            }
            if (reflowed && sizeChanged && !undone) {
                if (r.userChanged && plan.moved > 0) {
                    GlanceReflowUndo.record(
                        context, plan.moves, r.lastStoredRows, r.lastStoredWidth, r.storedRows, r.storedWidth, table,
                        before = GlanceHeightSplit.Heights(r.lastStored.cover, r.lastStoredRows),
                        after = GlanceHeightSplit.Heights(r.stored.cover, r.storedRows),
                        resize = r.resize,
                    )
                } else if (r.userChanged) {
                    GlanceReflowUndo.forgetInner(context)
                }
            }
            prefs.edit().putString(KEY_APPLIED_INNER, placement.toString()).putInt(KEY_ROWS_INNER, r.rows).putInt(KEY_STORED_ROWS_INNER, r.storedRows).apply()
        } catch (e: RuntimeException) {
            Log.e(TAG, "inner layout: failed to apply Glance placement $placement; nothing changed", e)
        }
    }

    /**
     * The home screen was replaced by a copy laid out for the Glance size now in the settings
     * ([GlanceResizeBackup]): the next load takes it as it is (only the recovery runs).
     */
    @JvmStatic
    fun layoutReplaced(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_REPLACED, true)
            .commit()
    }

    /**
     * Origami: the inner layout was replaced (a fresh start, a copy of the cover, or their Undo):
     * forget what the old inner layout was laid out for, so the next load only recovers (puts
     * the Glance on / moves what is under it) and never reflows the new rows for an old size.
     */
    @JvmStatic
    fun innerLayoutReplaced(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .remove(KEY_APPLIED_INNER)
            .remove(KEY_ROWS_INNER)
            .commit()
    }

    /** The Glance rows page [screen] keeps for [placement] at [rows] rows and full width [full]. */
    private fun reservedFor(placement: GlancePlacement, screen: Int, rows: Int, full: Boolean): Int = when (placement) {
        GlancePlacement.PINNED ->
            if (screen == WorkspaceLayoutManager.FIRST_SCREEN_ID || (full && screen == GlancePlacement.SECOND_SCREEN_ID)) rows else 0
        GlancePlacement.EVERY_PAGE -> rows
        else -> 0
    }

    /**
     * The asked-for size can't be laid out: nothing moves, the size the layout has is held and the
     * setting goes back to it. Returns the plan for the kept size (normally nothing to move).
     */
    private fun keepSize(
        context: Context,
        items: List<GlanceReflow.Item>,
        idp: InvariantDeviceProfile,
        m: Int,
        rows: Int,
        full: Boolean,
        appliedRows: Int,
        appliedFull: Boolean,
        lastStoredRows: Int,
        lastStoredWidth: String,
        kept: GlanceHeightSplit.Heights,
        oldReserved: (Int) -> Int,
        db: ModelDbController,
        reason: String,
    ): GlanceReflow.Plan {
        Log.w(TAG, "reflow: can't fit the home screen around a $rows-row${if (full) " full-width" else ""} Glance ($reason); keeping $appliedRows rows${if (appliedFull) " full width" else ""}")
        GlancePlacement.held = GlancePlacement.Companion.Held(
            GlancePlacement.layoutWantedRows(context, HomeLayouts.COVER), GlancePlacement.wantsFullWidth(context), appliedRows, appliedFull,
        )
        GlanceReflowUndo.refused(context, lastStoredRows, lastStoredWidth, kept)
        return GlanceReflow.recover(
            items, idp.numColumns, idp.numRows, oldReserved,
            allowOverlap = allowsOverlap(context, m), firstNewScreen = db.newScreenId, step = m,
        )
    }

    /** Whether the loader keeps items that overlap (DIY fine grid / free canvas, or the overlap setting). */
    private fun allowsOverlap(context: Context, m: Int): Boolean = m > 1 || runCatching {
        val prefs2 = app.lawnchair.preferences2.PreferenceManager2.INSTANCE.get(context)
        prefs2.allowWidgetOverlap.firstCached(prefs2)
    }.getOrDefault(false)

    /**
     * Writes [plan]'s moves in one transaction: only the page and cell change, never the size;
     * each one logged. Then reads the table back: every item still there, at its size, where the
     * plan put it, inside the grid and below the Glance. Anything else rolls the whole write back
     * (nothing changes) and returns false.
     */
    private fun applyPlanChecked(
        db: ModelDbController,
        items: List<GlanceReflow.Item>,
        plan: GlanceReflow.Plan,
        columns: Int,
        rows: Int,
        reserved: (Int) -> Int,
        allowOverlap: Boolean,
        table: String = Favorites.TABLE_NAME, // Origami: favorites_inner for the inner layout (M2)
    ): Boolean {
        if (plan.moves.isEmpty()) return true
        val problems = GlanceReflow.verify(items, plan, columns, rows) {
            reserved(it).coerceIn(0, rows - 1)
        }
        if (problems.isNotEmpty()) {
            Log.e(TAG, "reflow: plan rejected before writing (${problems.size} problem(s), first: ${problems.first()}); nothing moved")
            return false
        }
        val sql = db.db
        sql.beginTransaction()
        try {
            val guardBefore = HomeItemGuardDb.count(sql, table)
            for (move in plan.moves) {
                val values = ContentValues().apply {
                    put(Favorites.SCREEN, move.toScreen)
                    put(Favorites.CELLX, move.toX)
                    put(Favorites.CELLY, move.toY)
                }
                sql.update(table, values, "${BaseColumns._ID}=?", arrayOf(move.id.toString()))
            }
            // Read back: the same items, where the plan says
            val expected = items.associateBy { it.id }.toMutableMap()
            plan.moves.forEach { mv -> expected[mv.id]?.let { expected[mv.id] = it.copy(screen = mv.toScreen, x = mv.toX, y = mv.toY) } }
            val now = readDesktopItems(db, table).filter { !it.isGlance }.associateBy { it.id }
            val wrong = expected.values.firstOrNull { e ->
                val n = now[e.id]
                n == null || n.screen != e.screen || n.x != e.x || n.y != e.y || n.spanX != e.spanX || n.spanY != e.spanY
            }
            if (wrong != null) {
                Log.e(TAG, "reflow: item ${wrong.id} isn't where the plan put it after writing; rolled back, nothing moved")
                return false
            }
            // The written layout, checked again as the loader will read it: no new overlap, nothing
            // under the Glance or off the grid, and nothing the loader would drop that it kept before
            val written = now.values.map { GlanceReflow.Item(it.id, it.screen, it.x, it.y, it.spanX, it.spanY) }
            val res: (Int) -> Int = { reserved(it).coerceIn(0, rows - 1) }
            val again = GlanceReflow.overlappingPairs(written) - GlanceReflow.overlappingPairs(items)
            val dropsBefore = GlanceReflow.loaderDrops(items, columns, rows, allowOverlap) { 0 }
            val dropsAfter = GlanceReflow.loaderDrops(written, columns, rows, allowOverlap, res)
            val under = written.firstOrNull { it.y < res(it.screen) }
            val newDrops = dropsAfter - dropsBefore
            if (again.isNotEmpty() || under != null || newDrops.isNotEmpty()) {
                Log.e(
                    TAG,
                    "reflow: the written layout failed the loader's checks (" +
                        (again.firstOrNull()?.let { "items ${it.first} and ${it.second} overlap" } ?: under?.let { "item ${it.id} under the Glance" } ?: "the loader would drop ${newDrops.first()}") +
                        "); rolled back, nothing moved",
                )
                return false
            }
            // Origami: the item-count guard (moves only)
            HomeItemGuardDb.verify(sql, "Glance reflow", guardBefore, HomeItemGuard.Expect.Same, table)
            sql.setTransactionSuccessful()
        } catch (e: RuntimeException) {
            Log.e(TAG, "reflow: writing failed; rolled back, nothing moved", e)
            return false
        } finally {
            sql.endTransaction()
        }
        plan.moves.forEach { Log.i(TAG, "reflow: $it") }
        Log.i(TAG, "reflow${if (table != Favorites.TABLE_NAME) " ($table)" else ""}: ${plan.moved} item(s) moved${if (plan.newScreens.isNotEmpty()) ", new pages ${plan.newScreens}" else ""}; checked, all ${items.size} items in place")
        return true
    }

    private fun addWidgetIfMissing(context: Context, db: ModelDbController, idp: InvariantDeviceProfile, rows: Int) =
        addWidgetIfMissing(context, db, idp.numColumns, idp.numRows, rows, Favorites.TABLE_NAME, HomeLayouts.COVER)

    /** Origami: [addWidgetIfMissing] on one home table with its own grid (separate layouts, M2). */
    private fun addWidgetIfMissing(context: Context, db: ModelDbController, columns: Int, gridRows: Int, rows: Int, table: String, layout: Int) {
        val items = readDesktopItems(db, table)
        if (items.any { it.isGlance }) return

        // The top of the first page, or the first free full-width row(s) on it, or a new page.
        val occupied = occupancy(columns, gridRows, items.filter { it.screen == WorkspaceLayoutManager.FIRST_SCREEN_ID }, reservedRows = 0)
        var screen = WorkspaceLayoutManager.FIRST_SCREEN_ID
        var row = (0..gridRows - rows).firstOrNull { occupied.isRegionVacant(0, it, columns, rows) }
        if (row == null) {
            screen = if (table == Favorites.TABLE_NAME) db.newScreenId else db.getNewScreenId(layout)
            row = 0
        }

        val manager = CustomWidgetManager.INSTANCE.get(context)
        val widgetId = minOf(
            manager.allocateCustomAppWidgetId(GlanceWidget.COMPONENT),
            LauncherAppWidgetInfo.CUSTOM_WIDGET_ID,
        )
        val values = ContentValues().apply {
            put(BaseColumns._ID, db.generateNewItemId())
            put(Favorites.CONTAINER, Favorites.CONTAINER_DESKTOP)
            put(Favorites.SCREEN, screen)
            put(Favorites.CELLX, 0)
            put(Favorites.CELLY, row)
            put(Favorites.SPANX, columns)
            put(Favorites.SPANY, rows)
            put(Favorites.ITEM_TYPE, Favorites.ITEM_TYPE_CUSTOM_APPWIDGET)
            put(Favorites.APPWIDGET_ID, widgetId)
            put(Favorites.APPWIDGET_PROVIDER, GlanceWidget.COMPONENT.flattenToString())
            put(Favorites.PROFILE_ID, db.getSerialNumberForUser(Process.myUserHandle()))
            put(Favorites.RESTORED, 0)
        }
        db.insert(table, values)
        Log.d(TAG, "Added the Glance widget on screen $screen row $row${if (table != Favorites.TABLE_NAME) " ($table)" else ""}")
    }

    /**
     * Fold: "Move anywhere" with a new Glance height: a widget still at the old height grows to the
     * new one when the rows below it are free, or shrinks to it. A widget the user resized keeps
     * its size.
     */
    private fun resizeWidget(db: ModelDbController, idp: InvariantDeviceProfile, oldRows: Int, rows: Int, m: Int) {
        val items = readDesktopItems(db)
        val glance = items.firstOrNull { it.isGlance } ?: return
        // Fold: DIY fine grid, a "row" is m sub-cells
        if (glance.spanY != oldRows * m) return
        val newSpanY = rows * m
        if (newSpanY > glance.spanY) {
            if (glance.y + newSpanY > idp.numRows) return
            val others = occupancy(idp, items.filter { it.screen == glance.screen && it !== glance }, reservedRows = 0)
            if (!others.isRegionVacant(glance.x, glance.y + glance.spanY, glance.spanX, newSpanY - glance.spanY)) return
        }
        val values = ContentValues().apply { put(Favorites.SPANY, newSpanY) }
        db.update(values, "${BaseColumns._ID}=?", arrayOf(glance.id.toString()))
        Log.d(TAG, "Resized the Glance widget to $newSpanY rows")
    }

    private fun moveItemsOutOfTopRow(context: Context, db: ModelDbController, idp: InvariantDeviceProfile, rows: Int) {
        val byScreen = readDesktopItems(db).groupBy { it.screen }
        var overflowScreen = -1
        var overflow: GridOccupancy? = null
        // Fold: never reserve the whole page
        val reserved = rows.coerceIn(1, maxOf(1, idp.numRows - 1))

        for ((screen, items) in byScreen) {
            if (!GlancePlacement.reservesTopRow(context, screen)) continue
            val blocked = items.filter { it.y < reserved }
            if (blocked.isEmpty()) continue
            val occupied = occupancy(idp, items - blocked.toSet(), reservedRows = reserved)

            for (item in blocked) {
                // A widget as tall as the page loses rows so it fits below the Glance.
                val spanY = minOf(item.spanY, idp.numRows - reserved)
                val cell = IntArray(2)
                // Fold: straight down below the Glance rows, keeping its size and column
                if (item.x + item.spanX <= idp.numColumns &&
                    occupied.isRegionVacant(item.x, reserved, item.spanX, spanY)
                ) {
                    cell[0] = item.x
                    cell[1] = reserved
                    occupied.markCells(cell[0], cell[1], item.spanX, spanY, true)
                    update(db, item, screen, cell, spanY)
                    continue
                }
                if (occupied.findVacantCell(cell, item.spanX, spanY)) {
                    occupied.markCells(cell[0], cell[1], item.spanX, spanY, true)
                    update(db, item, screen, cell, spanY)
                    continue
                }
                // Fold: no room at full size: a tall item keeps its place, losing the rows that
                // overlap the Glance (its bottom edge stays put)
                val keptSpanY = item.y + item.spanY - reserved
                if (keptSpanY in 1 until spanY && item.x + item.spanX <= idp.numColumns &&
                    occupied.isRegionVacant(item.x, reserved, item.spanX, keptSpanY)
                ) {
                    cell[0] = item.x
                    cell[1] = reserved
                    occupied.markCells(cell[0], cell[1], item.spanX, keptSpanY, true)
                    update(db, item, screen, cell, keptSpanY)
                    continue
                }
                // The page is full: move it to a new page (reserving its Glance rows too).
                if (overflow == null || !overflow.findVacantCell(cell, item.spanX, spanY)) {
                    overflowScreen = maxOf(db.newScreenId, overflowScreen + 1)
                    overflow = occupancy(idp, emptyList(), reservedRows = reserved)
                    if (!overflow.findVacantCell(cell, item.spanX, spanY)) continue
                }
                overflow.markCells(cell[0], cell[1], item.spanX, spanY, true)
                update(db, item, overflowScreen, cell, spanY)
            }
        }
    }

    private fun update(db: ModelDbController, item: Item, screen: Int, cell: IntArray, spanY: Int) {
        val values = ContentValues().apply {
            put(Favorites.SCREEN, screen)
            put(Favorites.CELLX, cell[0])
            put(Favorites.CELLY, cell[1])
            put(Favorites.SPANY, spanY)
        }
        db.update(values, "${BaseColumns._ID}=?", arrayOf(item.id.toString()))
        Log.d(TAG, "Moved item ${item.id} out of the Glance row to screen $screen (${cell[0]}, ${cell[1]})")
    }

    private fun occupancy(idp: InvariantDeviceProfile, items: List<Item>, reservedRows: Int): GridOccupancy =
        occupancy(idp.numColumns, idp.numRows, items, reservedRows)

    private fun occupancy(columns: Int, rows: Int, items: List<Item>, reservedRows: Int): GridOccupancy {
        val occupied = GridOccupancy(columns, rows)
        if (reservedRows > 0) occupied.markCells(0, 0, columns, reservedRows, true)
        items.forEach { occupied.markCells(it.x, it.y, it.spanX, it.spanY, true) }
        return occupied
    }

    /** The desktop rows of [table] (`favorites` unless the inner layout's, separate layouts M2). */
    internal fun readDesktopItems(db: ModelDbController, table: String = Favorites.TABLE_NAME): List<Item> {
        val glance = GlanceWidget.COMPONENT.flattenToString()
        val items = mutableListOf<Item>()
        db.query(
            table,
            arrayOf(
                BaseColumns._ID, Favorites.SCREEN, Favorites.CELLX, Favorites.CELLY,
                Favorites.SPANX, Favorites.SPANY, Favorites.ITEM_TYPE, Favorites.APPWIDGET_PROVIDER,
            ),
            "${Favorites.CONTAINER}=${Favorites.CONTAINER_DESKTOP}",
            null,
            null,
        ).use { c ->
            while (c.moveToNext()) {
                items += Item(
                    id = c.getInt(0),
                    screen = c.getInt(1),
                    x = c.getInt(2),
                    y = c.getInt(3),
                    spanX = maxOf(1, c.getInt(4)),
                    spanY = maxOf(1, c.getInt(5)),
                    isGlance = c.getInt(6) == Favorites.ITEM_TYPE_CUSTOM_APPWIDGET && c.getString(7) == glance,
                )
            }
        }
        return items
    }
}
