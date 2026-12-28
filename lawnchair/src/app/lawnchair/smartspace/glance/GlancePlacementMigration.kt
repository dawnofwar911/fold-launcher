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
 * - Otherwise: removes the Glance widget, and moves items out of every reserved row 0 to the first
 *   free cell on their page, or onto a new page when it is full.
 *
 * Everything except adding the widget is idempotent and runs on every load, so a widget the user
 * removed in "Move anywhere" is not added back.
 */
object GlancePlacementMigration {

    private const val TAG = "GlancePlacement"
    private const val PREFS_NAME = "fold_glance_placement"
    private const val KEY_APPLIED = "applied"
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
        try {
            if (placement == GlancePlacement.FREE) {
                if (prefs.getString(KEY_APPLIED, null) != placement.toString()) {
                    addWidgetIfMissing(context, db, idp)
                }
            } else {
                db.delete(
                    "${Favorites.ITEM_TYPE}=${Favorites.ITEM_TYPE_CUSTOM_APPWIDGET} AND ${Favorites.APPWIDGET_PROVIDER}=?",
                    arrayOf(GlanceWidget.COMPONENT.flattenToString()),
                )
                moveItemsOutOfTopRow(context, db, idp)
            }
            prefs.edit().putString(KEY_APPLIED, placement?.toString() ?: OFF).apply()
        } catch (e: RuntimeException) {
            Log.e(TAG, "Failed to apply Glance placement $placement", e)
        }
    }

    private fun addWidgetIfMissing(context: Context, db: ModelDbController, idp: InvariantDeviceProfile) {
        val items = readDesktopItems(db)
        if (items.any { it.isGlance }) return

        // The top of the first page, or the first free full-width row on it, or a new page.
        val occupied = occupancy(idp, items.filter { it.screen == WorkspaceLayoutManager.FIRST_SCREEN_ID }, reserveTopRow = false)
        var screen = WorkspaceLayoutManager.FIRST_SCREEN_ID
        var row = (0 until idp.numRows).firstOrNull { occupied.isRegionVacant(0, it, idp.numColumns, 1) }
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
            put(Favorites.SPANY, 1)
            put(Favorites.ITEM_TYPE, Favorites.ITEM_TYPE_CUSTOM_APPWIDGET)
            put(Favorites.APPWIDGET_ID, widgetId)
            put(Favorites.APPWIDGET_PROVIDER, GlanceWidget.COMPONENT.flattenToString())
            put(Favorites.PROFILE_ID, db.getSerialNumberForUser(Process.myUserHandle()))
            put(Favorites.RESTORED, 0)
        }
        db.insert(values)
        Log.d(TAG, "Added the Glance widget on screen $screen row $row")
    }

    private fun moveItemsOutOfTopRow(context: Context, db: ModelDbController, idp: InvariantDeviceProfile) {
        val byScreen = readDesktopItems(db).groupBy { it.screen }
        var overflowScreen = -1
        var overflow: GridOccupancy? = null

        for ((screen, items) in byScreen) {
            if (!GlancePlacement.reservesTopRow(context, screen)) continue
            val blocked = items.filter { it.y == 0 }
            if (blocked.isEmpty()) continue
            val occupied = occupancy(idp, items - blocked.toSet(), reserveTopRow = true)

            for (item in blocked) {
                // A widget as tall as the page loses one row so it fits below the Glance.
                val spanY = minOf(item.spanY, idp.numRows - 1)
                val cell = IntArray(2)
                if (occupied.findVacantCell(cell, item.spanX, spanY)) {
                    occupied.markCells(cell[0], cell[1], item.spanX, spanY, true)
                    update(db, item, screen, cell, spanY)
                    continue
                }
                // The page is full: move it to a new page (reserving its row 0 too).
                if (overflow == null || !overflow.findVacantCell(cell, item.spanX, spanY)) {
                    overflowScreen = maxOf(db.newScreenId, overflowScreen + 1)
                    overflow = occupancy(idp, emptyList(), reserveTopRow = true)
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

    private fun occupancy(idp: InvariantDeviceProfile, items: List<Item>, reserveTopRow: Boolean): GridOccupancy {
        val occupied = GridOccupancy(idp.numColumns, idp.numRows)
        if (reserveTopRow) occupied.markCells(0, 0, idp.numColumns, 1, true)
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
