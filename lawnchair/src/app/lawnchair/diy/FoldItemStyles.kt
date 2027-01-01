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
 * Origami: per-item size on the desktop (DIY grid), like Good Lock's Home Up.
 *
 * - App icons and folders: icon size 40-250 % and label on/off.
 * - Widgets and stacks: "scale contents" 30-300 %: the widget is laid out at its cell size
 *   divided by the scale and drawn scaled, so its contents get smaller or bigger inside the same
 *   cells. DIY resizing sets it on its own when a widget is made smaller than its provider's
 *   minimum or bigger than its maximum.
 * - Z order (DIY free canvas): higher is drawn on top; 0 = load order.
 *
 * Stored in a side table of the launcher database keyed by the favorites row id
 * ([TABLE]), so the favorites schema is unchanged and the styles travel with the database file
 * (backups). Rows whose item is gone are pruned on every load. The UI reads an in-memory copy.
 */
object FoldItemStyles {

    private const val TAG = "FoldItemStyles"
    const val TABLE = "fold_item_style"

    const val MIN_ICON_SCALE = 0.4f
    const val MAX_ICON_SCALE = 2.5f
    const val MIN_WIDGET_SCALE = 0.3f
    const val MAX_WIDGET_SCALE = 3f

    /** The Scale contents sheet keeps its gentler range; DIY resizing may go further. */
    const val SHEET_MIN_WIDGET_SCALE = 0.7f
    const val SHEET_MAX_WIDGET_SCALE = 1.3f

    data class Style @JvmOverloads constructor(
        val iconScale: Float = 1f,
        val hideLabel: Boolean = false,
        val widgetScale: Float = 1f,
        val z: Int = 0,
        /**
         * Fold: DIY "scale to fit". When > 0, the widget keeps a layout box of this aspect ratio
         * (width / height, unitless so it survives precision changes) drawn uniformly at
         * [widgetScale] and centred in its cells, instead of being laid out at its cells / scale
         * (which squashed a stack into one tiny line when only its height was made smaller).
         */
        val widgetAspect: Float = 0f,
        /** Fold: DIY rotation in degrees (-180..180], applied with View.setRotation on the desktop. */
        val rotation: Float = 0f,
        /** Fold: DIY Lock - the item can't be moved or resized in DIY mode. */
        val locked: Boolean = false,
        /** Fold: DIY Group - items with the same non-zero group select and move together. */
        val groupId: Int = 0,
    ) {
        val isDefault get() = iconScale == 1f && !hideLabel && widgetScale == 1f && z == 0 && widgetAspect == 0f &&
            rotation == 0f && !locked && groupId == 0

        /** Fold: this style with another widget scale and fit aspect, the rest kept. */
        fun withWidgetScale(scale: Float, aspect: Float) = copy(widgetScale = scale, widgetAspect = aspect)
    }

    private val styles = ConcurrentHashMap<Int, Style>()

    @Volatile
    private var maxZ = 0

    @Volatile
    private var minZ = 0

    private fun create(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS $TABLE (" +
                "item_id INTEGER PRIMARY KEY, icon_scale REAL NOT NULL DEFAULT 1, " +
                "hide_label INTEGER NOT NULL DEFAULT 0, widget_scale REAL NOT NULL DEFAULT 1, " +
                "z_order INTEGER NOT NULL DEFAULT 0)",
        )
        // Tables made before the free canvas lack the z column.
        val hasZ = db.rawQuery("PRAGMA table_info($TABLE)", null).use { c ->
            var found = false
            val nameIdx = c.getColumnIndex("name")
            while (c.moveToNext()) if (c.getString(nameIdx) == "z_order") found = true
            found
        }
        if (!hasZ) db.execSQL("ALTER TABLE $TABLE ADD COLUMN z_order INTEGER NOT NULL DEFAULT 0")
        // Fold: the scale-to-fit aspect (DIY widget resize), added to older tables
        val hasAspect = db.rawQuery("PRAGMA table_info($TABLE)", null).use { c ->
            var found = false
            val nameIdx = c.getColumnIndex("name")
            while (c.moveToNext()) if (c.getString(nameIdx) == "widget_aspect") found = true
            found
        }
        if (!hasAspect) db.execSQL("ALTER TABLE $TABLE ADD COLUMN widget_aspect REAL NOT NULL DEFAULT 0")
        // Fold: DIY Home rotation, lock and group (Dec 2026), added to older tables
        val cols = db.rawQuery("PRAGMA table_info($TABLE)", null).use { c ->
            val names = HashSet<String>()
            val nameIdx = c.getColumnIndex("name")
            while (c.moveToNext()) names += c.getString(nameIdx)
            names
        }
        if ("rotation" !in cols) db.execSQL("ALTER TABLE $TABLE ADD COLUMN rotation REAL NOT NULL DEFAULT 0")
        if ("locked" !in cols) db.execSQL("ALTER TABLE $TABLE ADD COLUMN locked INTEGER NOT NULL DEFAULT 0")
        if ("group_id" !in cols) db.execSQL("ALTER TABLE $TABLE ADD COLUMN group_id INTEGER NOT NULL DEFAULT 0")
    }

    /** Reads the styles of the current database (model thread, every load). */
    @JvmStatic
    @WorkerThread
    fun load(db: SQLiteDatabase) {
        try {
            create(db)
            // Origami: separate layouts (M3), the inner layout's items keep their styles too
            val inner = app.lawnchair.layouts.SeparateLayouts.innerTableExists(db)
            db.execSQL(
                "DELETE FROM $TABLE WHERE item_id NOT IN (SELECT _id FROM ${Favorites.TABLE_NAME})" +
                    if (inner) " AND item_id NOT IN (SELECT _id FROM ${app.lawnchair.layouts.HomeLayouts.INNER_TABLE})" else "",
            )
            val loaded = HashMap<Int, Style>()
            db.rawQuery("SELECT item_id, icon_scale, hide_label, widget_scale, z_order, widget_aspect, rotation, locked, group_id FROM $TABLE", null).use { c ->
                while (c.moveToNext()) {
                    loaded[c.getInt(0)] = Style(
                        iconScale = c.getFloat(1).coerceIn(MIN_ICON_SCALE, MAX_ICON_SCALE),
                        hideLabel = c.getInt(2) != 0,
                        widgetScale = c.getFloat(3).coerceIn(MIN_WIDGET_SCALE, MAX_WIDGET_SCALE),
                        z = c.getInt(4),
                        widgetAspect = c.getFloat(5).let { if (it > 0f && it.isFinite()) it.coerceIn(0.05f, 20f) else 0f },
                        rotation = c.getFloat(6).let { if (it.isFinite()) normalizeDegrees(it) else 0f },
                        locked = c.getInt(7) != 0,
                        groupId = c.getInt(8),
                    )
                }
            }
            styles.keys.removeAll { it >= 0 } // Fold: sticker styles (negative ids) stay
            styles.putAll(loaded)
            maxZ = loaded.values.maxOfOrNull { it.z }?.coerceAtLeast(0) ?: 0
            minZ = loaded.values.minOfOrNull { it.z }?.coerceAtMost(0) ?: 0
        } catch (e: RuntimeException) {
            Log.e(TAG, "Couldn't load item styles", e)
        }
    }

    @JvmStatic
    fun get(id: Int): Style? = styles[id]

    /** Fold: an angle in (-180, 180]. */
    @JvmStatic
    fun normalizeDegrees(d: Float): Float {
        var a = d % 360f
        if (a <= -180f) a += 360f
        if (a > 180f) a -= 360f
        return if (kotlin.math.abs(a) < 0.01f) 0f else a
    }

    /** Fold: the item's DIY rotation in degrees (desktop only). */
    @JvmStatic
    fun rotation(info: ItemInfo?): Float =
        if (info == null || info.container != Favorites.CONTAINER_DESKTOP) 0f else styles[info.id]?.rotation ?: 0f

    /** Fold: a new DIY group id, unused by any item. */
    @JvmStatic
    fun newGroupId(): Int = (styles.values.maxOfOrNull { it.groupId } ?: 0) + 1

    /** Fold: the ids of every item in DIY group [groupId]. */
    @JvmStatic
    fun groupMembers(groupId: Int): List<Int> =
        if (groupId == 0) emptyList() else styles.entries.filter { it.value.groupId == groupId }.map { it.key }

    /**
     * Fold: a persistence hook for styles of items that are not favorites rows (DIY stickers,
     * negative ids), which keep their style in their own table.
     */
    @JvmField
    var foreignSaver: ((Context, Int, Style) -> Unit)? = null

    /** The item's stored z order (0 when it has none). */
    @JvmStatic
    fun z(id: Int): Int = styles[id]?.z ?: 0

    /** Puts the item on top of every other item (DIY: last moved on top, Bring to front). */
    @JvmStatic
    fun bringToFront(context: Context, id: Int) {
        val cur = styles[id] ?: Style()
        if (cur.z == maxZ && maxZ > 0 && styles.values.count { it.z == maxZ } == 1) return
        maxZ += 1
        set(context, id, cur.copy(z = maxZ))
    }

    /** Puts the item below every other item (DIY: Send to back). */
    @JvmStatic
    fun sendToBack(context: Context, id: Int) {
        val cur = styles[id] ?: Style()
        minZ -= 1
        set(context, id, cur.copy(z = minZ))
    }

    /** Changes the in-memory style only (live preview while resizing); [set] saves it. */
    @JvmStatic
    fun setLive(id: Int, style: Style) {
        if (style.isDefault) styles.remove(id) else styles[id] = style
    }

    @JvmStatic
    fun iconScale(info: ItemInfo?): Float =
        if (info == null || info.container != Favorites.CONTAINER_DESKTOP) 1f else styles[info.id]?.iconScale ?: 1f

    @JvmStatic
    fun hidesLabel(info: ItemInfo?): Boolean =
        info != null && info.container == Favorites.CONTAINER_DESKTOP && styles[info.id]?.hideLabel == true

    @JvmStatic
    fun widgetScale(info: ItemInfo?): Float =
        if (info == null || info.container != Favorites.CONTAINER_DESKTOP) 1f else styles[info.id]?.widgetScale ?: 1f

    /**
     * Fold: DIY scale to fit. [base] is the widget's draw scale as [DeviceProfile.getAppWidgetScale]
     * gives it (already times [Style.widgetScale]); [cellW] x [cellH] is the size of its cells in
     * px. With a [Style.widgetAspect], returns per-axis scales that lay the widget out in the box of
     * that aspect which, drawn at the uniform scale, fits its cells (the smaller of the two is
     * that scale, and the layout centres the box). Otherwise returns [base].
     */
    @JvmStatic
    fun fitWidgetScale(info: ItemInfo?, base: android.graphics.PointF, cellW: Float, cellH: Float): android.graphics.PointF {
        if (info == null || info.container != Favorites.CONTAINER_DESKTOP) return base
        val st = styles[info.id] ?: return base
        val a = st.widgetAspect
        val s = st.widgetScale
        if (a <= 0f || s <= 0f || cellW <= 0f || cellH <= 0f) return base
        val vx = base.x / s
        val vy = base.y / s
        val boxW = minOf(cellW / s, a * cellH / s)
        val boxH = boxW / a
        if (boxW <= 0f || boxH <= 0f) return base
        return android.graphics.PointF(vx * cellW / boxW, vy * cellH / boxH)
    }

    /** Saves [style] for the item [id]: in memory now, in the database on the model thread. */
    @JvmStatic
    fun set(context: Context, id: Int, style: Style) {
        if (style.isDefault) styles.remove(id) else styles[id] = style
        if (style.z > maxZ) maxZ = style.z
        if (style.z < minZ) minZ = style.z
        if (id < 0) {
            // Fold: a DIY sticker - saved with the sticker
            foreignSaver?.invoke(context, id, style)
            return
        }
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
                            put("z_order", style.z)
                            put("widget_aspect", style.widgetAspect)
                            put("rotation", style.rotation)
                            put("locked", if (style.locked) 1 else 0)
                            put("group_id", style.groupId)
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
        // Fold: DIY rotation (any desktop item, widgets included), about the footprint's centre
        val rot = style?.rotation ?: 0f
        if (view.rotation != rot) view.rotation = rot
        if (view is FolderIcon) view.foldOnRotationChanged()
    }

    /** Fold: the highest z order in use (a new DIY sticker goes on top). */
    @JvmStatic
    fun styleZMax(): Int = maxZ

    /** Fold: also loads sticker styles into the in-memory map (they're not in [TABLE]). */
    @JvmStatic
    fun putForeign(id: Int, style: Style) {
        if (style.isDefault) styles.remove(id) else styles[id] = style
        if (style.z > maxZ) maxZ = style.z
        if (style.z < minZ) minZ = style.z
    }
}
