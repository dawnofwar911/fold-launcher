package app.lawnchair.diy

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import android.view.View
import androidx.annotation.WorkerThread
import com.android.launcher3.BubbleTextView
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.folder.FolderIcon
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.util.Executors.MODEL_EXECUTOR
import java.util.concurrent.ConcurrentHashMap

/**
 * Fold Launcher: per-item size on the desktop (DIY grid), like Good Lock's Home Up.
 *
 * - App icons and folders: icon size 60-160 % and label on/off.
 * - Widgets: "scale contents" 70-130 %: the widget is laid out at its cell size divided by the
 *   scale and drawn scaled, so its contents get smaller or bigger inside the same cells.
 *
 * Stored in a side table of the launcher database keyed by the favorites row id
 * ([TABLE]), so the favorites schema is unchanged and the styles travel with the database file
 * (backups). Rows whose item is gone are pruned on every load. The UI reads an in-memory copy.
 */
object FoldItemStyles {

    private const val TAG = "FoldItemStyles"
    const val TABLE = "fold_item_style"

    const val MIN_ICON_SCALE = 0.6f
    const val MAX_ICON_SCALE = 1.6f
    const val MIN_WIDGET_SCALE = 0.7f
    const val MAX_WIDGET_SCALE = 1.3f

    data class Style(
        val iconScale: Float = 1f,
        val hideLabel: Boolean = false,
        val widgetScale: Float = 1f,
    ) {
        val isDefault get() = iconScale == 1f && !hideLabel && widgetScale == 1f
    }

    private val styles = ConcurrentHashMap<Int, Style>()

    private fun create(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS $TABLE (" +
                "item_id INTEGER PRIMARY KEY, icon_scale REAL NOT NULL DEFAULT 1, " +
                "hide_label INTEGER NOT NULL DEFAULT 0, widget_scale REAL NOT NULL DEFAULT 1)",
        )
    }

    /** Reads the styles of the current database (model thread, every load). */
    @JvmStatic
    @WorkerThread
    fun load(db: SQLiteDatabase) {
        try {
            create(db)
            db.execSQL(
                "DELETE FROM $TABLE WHERE item_id NOT IN (SELECT _id FROM ${Favorites.TABLE_NAME})",
            )
            val loaded = HashMap<Int, Style>()
            db.rawQuery("SELECT item_id, icon_scale, hide_label, widget_scale FROM $TABLE", null).use { c ->
                while (c.moveToNext()) {
                    loaded[c.getInt(0)] = Style(
                        iconScale = c.getFloat(1).coerceIn(MIN_ICON_SCALE, MAX_ICON_SCALE),
                        hideLabel = c.getInt(2) != 0,
                        widgetScale = c.getFloat(3).coerceIn(MIN_WIDGET_SCALE, MAX_WIDGET_SCALE),
                    )
                }
            }
            styles.clear()
            styles.putAll(loaded)
        } catch (e: RuntimeException) {
            Log.e(TAG, "Couldn't load item styles", e)
        }
    }

    @JvmStatic
    fun get(id: Int): Style? = styles[id]

    @JvmStatic
    fun iconScale(info: ItemInfo?): Float =
        if (info == null || info.container != Favorites.CONTAINER_DESKTOP) 1f else styles[info.id]?.iconScale ?: 1f

    @JvmStatic
    fun hidesLabel(info: ItemInfo?): Boolean =
        info != null && info.container == Favorites.CONTAINER_DESKTOP && styles[info.id]?.hideLabel == true

    @JvmStatic
    fun widgetScale(info: ItemInfo?): Float =
        if (info == null || info.container != Favorites.CONTAINER_DESKTOP) 1f else styles[info.id]?.widgetScale ?: 1f

    /** Saves [style] for the item [id]: in memory now, in the database on the model thread. */
    @JvmStatic
    fun set(context: Context, id: Int, style: Style) {
        if (style.isDefault) styles.remove(id) else styles[id] = style
        val app = context.applicationContext
        MODEL_EXECUTOR.execute {
            try {
                val db = LauncherAppState.getInstance(app).model.modelDbController.db
                create(db)
                if (style.isDefault) {
                    db.delete(TABLE, "item_id=?", arrayOf(id.toString()))
                } else {
                    db.insertWithOnConflict(
                        TABLE,
                        null,
                        ContentValues().apply {
                            put("item_id", id)
                            put("icon_scale", style.iconScale)
                            put("hide_label", if (style.hideLabel) 1 else 0)
                            put("widget_scale", style.widgetScale)
                        },
                        SQLiteDatabase.CONFLICT_REPLACE,
                    )
                }
            } catch (e: RuntimeException) {
                Log.e(TAG, "Couldn't save the style of item $id", e)
            }
        }
    }

    /**
     * Applies the stored icon size and label to an app icon or folder view; [onDesktop] is false
     * for the dock and folders, which always use the default size.
     */
    @JvmStatic
    fun apply(view: View, onDesktop: Boolean) {
        val info = view.tag as? ItemInfo
        val style = if (onDesktop && info != null) styles[info.id] else null
        when (view) {
            is BubbleTextView -> view.setFoldIconScale(style?.iconScale ?: 1f)
            is FolderIcon -> {
                view.setFoldScale(style?.iconScale ?: 1f)
                view.setFoldHideLabel(style?.hideLabel == true)
            }
        }
    }
}
