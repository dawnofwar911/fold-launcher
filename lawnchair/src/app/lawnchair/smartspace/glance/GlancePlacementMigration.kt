package app.lawnchair.smartspace.glance

import android.content.ContentValues
import android.content.Context
import android.os.Process
import android.provider.BaseColumns
import android.util.Log
import androidx.annotation.WorkerThread
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.WorkspaceLayoutManager
import com.android.launcher3.model.ModelDbController
import com.android.launcher3.model.data.LauncherAppWidgetInfo
import com.android.launcher3.util.GridOccupancy
import com.android.launcher3.widget.custom.CustomWidgetManager

/**
 * Fold Launcher: brings the workspace DB in line with [GlancePlacement] before the loader reads
 * it (the loader drops items that overlap a reserved row, so they must be moved first).
 *
 * - "Move anywhere": adds the Glance widget at the top of the first page when switching to it.
 * - Otherwise: removes the Glance widget, and moves items out of every reserved top row (rows 0-1
 *   with "Glance height: 2 rows") to the first free cell on their page, or onto a new page when it
 *   is full.
 *
 * Switching the Glance height between 1 and 2 rows keeps the layout: going to 2 rows shifts a
 * page's items down one row when its bottom row is free (otherwise only row 1 is moved out), and
 * going back to 1 row shifts them up again. In "Move anywhere" the widget grows to / shrinks from
 * 2 rows instead.
 *
 * Everything except adding the widget is idempotent and runs on every load, so a widget the user
 * removed in "Move anywhere" is not added back.
 */
object GlancePlacementMigration {

    private const val TAG = "GlancePlacement"
    private const val PREFS_NAME = "fold_glance_placement"
    private const val KEY_APPLIED = "applied"
    private const val KEY_ROWS = "rows" // Fold: the Glance height (rows) last applied
    private const val OFF = "off"

    private class Item(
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
        val rows = GlancePlacement.rows(context)
        // Fold: DIY fine grid; [rows] stays in whole rows (it is what's remembered), the grid
        // work below is in sub-cells.
        val m = idp.foldGridMultiplier.coerceAtLeast(1)
        val applied = prefs.getString(KEY_APPLIED, null)
        val appliedRows = if (prefs.contains(KEY_ROWS)) prefs.getInt(KEY_ROWS, rows) else rows
        val samePlacement = applied == (placement?.toString() ?: OFF)
        try {
            if (placement == GlancePlacement.FREE) {
                if (applied != placement.toString()) {
                    addWidgetIfMissing(context, db, idp, rows * m)
                } else if (appliedRows != rows) {
                    resizeWidget(db, idp, rows, m)
                }
            } else {
                db.delete(
                    "${Favorites.ITEM_TYPE}=${Favorites.ITEM_TYPE_CUSTOM_APPWIDGET} AND ${Favorites.APPWIDGET_PROVIDER}=?",
                    arrayOf(GlanceWidget.COMPONENT.flattenToString()),
                )
                // Fold: keep the layout when only the Glance height changed
                if (placement != null && samePlacement && appliedRows != rows) {
                    shiftPages(context, db, idp, down = rows > appliedRows, m = m)
                }
                moveItemsOutOfTopRow(context, db, idp, rows * m)
            }
            prefs.edit()
                .putString(KEY_APPLIED, placement?.toString() ?: OFF)
                .putInt(KEY_ROWS, rows)
                .apply()
        } catch (e: RuntimeException) {
            Log.e(TAG, "Failed to apply Glance placement $placement", e)
        }
    }

    private fun addWidgetIfMissing(context: Context, db: ModelDbController, idp: InvariantDeviceProfile, rows: Int) {
        val items = readDesktopItems(db)
        if (items.any { it.isGlance }) return

        // The top of the first page, or the first free full-width row(s) on it, or a new page.
        val occupied = occupancy(idp, items.filter { it.screen == WorkspaceLayoutManager.FIRST_SCREEN_ID }, reservedRows = 0)
        var screen = WorkspaceLayoutManager.FIRST_SCREEN_ID
        var row = (0..idp.numRows - rows).firstOrNull { occupied.isRegionVacant(0, it, idp.numColumns, rows) }
        if (row == null) {
            screen = db.newScreenId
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
            put(Favorites.SPANX, idp.numColumns)
            put(Favorites.SPANY, rows)
            put(Favorites.ITEM_TYPE, Favorites.ITEM_TYPE_CUSTOM_APPWIDGET)
            put(Favorites.APPWIDGET_ID, widgetId)
            put(Favorites.APPWIDGET_PROVIDER, GlanceWidget.COMPONENT.flattenToString())
            put(Favorites.PROFILE_ID, db.getSerialNumberForUser(Process.myUserHandle()))
            put(Favorites.RESTORED, 0)
        }
        db.insert(values)
        Log.d(TAG, "Added the Glance widget on screen $screen row $row")
    }

    /**
     * Fold: "Move anywhere" with a new Glance height: grows a 1-row widget to 2 rows when the row
     * below it is free, or shrinks a 2-row widget back to 1 row.
     */
    private fun resizeWidget(db: ModelDbController, idp: InvariantDeviceProfile, rows: Int, m: Int) {
        val items = readDesktopItems(db)
        val glance = items.firstOrNull { it.isGlance } ?: return
        // Fold: DIY fine grid, a "row" is m sub-cells
        val newSpanY = when {
            rows == 1 && glance.spanY == 2 * m -> m
            rows == 2 && glance.spanY == m && glance.y + m < idp.numRows -> {
                val others = occupancy(idp, items.filter { it.screen == glance.screen && it !== glance }, reservedRows = 0)
                if (others.isRegionVacant(glance.x, glance.y + m, glance.spanX, m)) 2 * m else return
            }
            else -> return
        }
        val values = ContentValues().apply { put(Favorites.SPANY, newSpanY) }
        db.update(values, "${BaseColumns._ID}=?", arrayOf(glance.id.toString()))
        Log.d(TAG, "Resized the Glance widget to $newSpanY rows")
    }

    /**
     * Fold: after a Glance height change, shifts each reserving page's items one row [down] (only
     * when the page's bottom row is free) or back up (only when row 1 is free), so the page keeps
     * its layout instead of having single items moved around.
     */
    private fun shiftPages(context: Context, db: ModelDbController, idp: InvariantDeviceProfile, down: Boolean, m: Int = 1) {
        // Fold: DIY fine grid, a row is m sub-cells
        for ((screen, items) in readDesktopItems(db).groupBy { it.screen }) {
            if (!GlancePlacement.reservesTopRow(context, screen) || items.isEmpty()) continue
            if (down) {
                // Room below: nothing touches the bottom row.
                if (items.any { it.y + it.spanY > idp.numRows - m }) continue
                items.filter { it.y >= m }.forEach { shift(db, it, it.y + m) }
            } else {
                // Row 1 (the second Glance row) is free, so everything below can move up into it.
                if (items.any { it.y < 2 * m && it.y + it.spanY > m }) continue
                items.filter { it.y >= 2 * m }.forEach { shift(db, it, it.y - m) }
            }
        }
    }

    private fun shift(db: ModelDbController, item: Item, y: Int) {
        val values = ContentValues().apply { put(Favorites.CELLY, y) }
        db.update(values, "${BaseColumns._ID}=?", arrayOf(item.id.toString()))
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

    private fun occupancy(idp: InvariantDeviceProfile, items: List<Item>, reservedRows: Int): GridOccupancy {
        val occupied = GridOccupancy(idp.numColumns, idp.numRows)
        if (reservedRows > 0) occupied.markCells(0, 0, idp.numColumns, reservedRows, true)
        items.forEach { occupied.markCells(it.x, it.y, it.spanX, it.spanY, true) }
        return occupied
    }

    private fun readDesktopItems(db: ModelDbController): List<Item> {
        val glance = GlanceWidget.COMPONENT.flattenToString()
        val items = mutableListOf<Item>()
        db.query(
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
