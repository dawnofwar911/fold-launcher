package app.lawnchair.diy

import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.InputType
import android.text.TextPaint
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import app.lawnchair.BlankActivity
import com.android.launcher3.CellLayout
import com.android.launcher3.Launcher
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.android.launcher3.celllayout.CellLayoutLayoutParams
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.util.Executors.MAIN_EXECUTOR
import com.android.launcher3.util.Executors.MODEL_EXECUTOR
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Origami: DIY Home stickers - decorative items on the home screen, like Good Lock's: an
 * emoji or text label, a shape (rounded square or circle, any colour and opacity) or an image
 * from the gallery. They are moved, resized, rotated, layered, locked, grouped and removed like
 * any item, and can open an app when tapped ("Sticker action").
 *
 * Stored in [TABLE] in the launcher database (so backups carry them): page, place and size in
 * whole cells (floats, so they survive precision changes), rotation, z order, lock, group, type,
 * payload (JSON) and the action's component. A sticker's view is a [FoldStickerView] in the
 * page's item container with a [FoldStickerInfo] tag (id = minus the row id, container desktop,
 * a type no launcher code acts on); it takes no cells and never reorders. Bound after every
 * workspace bind ([bind]). Images are copied into the app's files.
 */
object FoldStickers {

    const val AVAILABLE = true
    const val TABLE = "fold_stickers"
    private const val TAG = "FoldStickers"
    private const val IMAGE_DIR = "fold_stickers"
    private const val MAX_IMAGE_PX = 1024

    const val TYPE_EMOJI = "emoji"
    const val TYPE_TEXT = "text"
    const val TYPE_SHAPE = "shape"
    const val TYPE_IMAGE = "image"

    private val EMOJIS = listOf(
        "😀", "😍", "🥳", "😎", "🤩", "😺", "🐶", "🦊",
        "🐼", "🌸", "🌿", "🌙", "☀️", "⭐", "✨", "🌈",
        "🔥", "⚡", "❤️", "💙", "💚", "💛", "💜", "🤍",
        "🎵", "🎮", "📷", "☕", "🍕", "🚀", "🎉", "💡",
    )
    private val COLORS = intArrayOf(
        0xFFFFFFFF.toInt(), 0xFF202124.toInt(), 0xFFF28B82.toInt(), 0xFFFBBC04.toInt(),
        0xFF81C995.toInt(), 0xFF8AB4F8.toInt(), 0xFFC58AF9.toInt(), 0xFFFF8BCB.toInt(),
    )

    private var lastTab = 0

    // Origami: which page each sticker is on (row id -> page), so a page holding only stickers
    // counts as a page: kept when empty pages are removed and created again on load. Filled
    // from the table on the model thread (stickerPages, bind) and kept up to date on add, move
    // and delete.
    private val pageByRow = java.util.concurrent.ConcurrentHashMap<Long, Int>()
    private var shapeColor = 0xFF8AB4F8.toInt()
    private var shapeAlpha = 0.6f

    // ---- Database ----

    private fun db(context: Context): SQLiteDatabase =
        LauncherAppState.getInstance(context.applicationContext).model.modelDbController.db

    @JvmStatic
    fun create(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS $TABLE (" +
                "_id INTEGER PRIMARY KEY AUTOINCREMENT, page INTEGER NOT NULL, " +
                "x REAL NOT NULL, y REAL NOT NULL, w REAL NOT NULL, h REAL NOT NULL, " +
                "rotation REAL NOT NULL DEFAULT 0, z INTEGER NOT NULL DEFAULT 0, " +
                "type TEXT NOT NULL, payload TEXT, action_component TEXT, " +
                "locked INTEGER NOT NULL DEFAULT 0, group_id INTEGER NOT NULL DEFAULT 0)",
        )
    }

    private class Row(
        val id: Long, val page: Int, val x: Float, val y: Float, val w: Float, val h: Float,
        val rotation: Float, val z: Int, val type: String, val payload: String,
        val action: String?, val locked: Boolean, val group: Int,
    )

    private fun ensureSaver() {
        if (FoldItemStyles.foreignSaver != null) return
        FoldItemStyles.foreignSaver = { context, id, style -> saveStyle(context, id, style) }
    }

    // ---- Pages ----

    /** Origami: whether a sticker is saved on page [screenId] (bound or not). Any thread. */
    @JvmStatic
    fun hasStickersOn(screenId: Int): Boolean = pageByRow.containsValue(screenId)

    /**
     * Origami: the pages that hold stickers. Off the main thread (the loader, see
     * WorkspaceData.collectWorkspaceScreens) it reads the table, which follows the grid's
     * database; on the main thread it answers from what is known.
     */
    @JvmStatic
    fun stickerPages(context: Context): Set<Int> {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            try {
                val db = db(context)
                create(db)
                val fresh = HashMap<Long, Int>()
                db.rawQuery("SELECT _id, page FROM $TABLE", null).use { c ->
                    while (c.moveToNext()) fresh[c.getLong(0)] = c.getInt(1)
                }
                setPages(fresh)
            } catch (e: RuntimeException) {
                Log.e(TAG, "Couldn't read sticker pages", e)
            }
        }
        return pageByRow.values.filter { it >= 0 }.toSet()
    }

    private fun setPages(pages: Map<Long, Int>) {
        pageByRow.keys.retainAll(pages.keys)
        pageByRow.putAll(pages)
    }

    // ---- Binding ----

    /** Adds every sticker to its page (after the workspace is bound). */
    @JvmStatic
    fun bind(launcher: Launcher) {
        ensureSaver()
        val app = launcher.applicationContext
        MODEL_EXECUTOR.execute {
            val rows = ArrayList<Row>()
            try {
                val db = db(app)
                create(db)
                rows.clear()
                db.rawQuery(
                    "SELECT _id, page, x, y, w, h, rotation, z, type, payload, action_component, locked, group_id FROM $TABLE",
                    null,
                ).use { c ->
                    while (c.moveToNext()) {
                        rows += Row(
                            c.getLong(0), c.getInt(1), c.getFloat(2), c.getFloat(3), c.getFloat(4), c.getFloat(5),
                            c.getFloat(6), c.getInt(7), c.getString(8) ?: TYPE_EMOJI, c.getString(9) ?: "{}",
                            c.getString(10), c.getInt(11) != 0, c.getInt(12),
                        )
                    }
                }
                setPages(rows.associate { it.id to it.page })
            } catch (e: RuntimeException) {
                Log.e(TAG, "Couldn't read stickers", e)
            }
            MAIN_EXECUTOR.execute {
                try {
                    bindRows(launcher, rows)
                } catch (e: RuntimeException) {
                    Log.e(TAG, "Couldn't bind stickers", e)
                }
            }
        }
    }

    private fun bindRows(launcher: Launcher, rows: List<Row>) {
        val ws = launcher.workspace ?: return
        // Drop views from an earlier bind
        for (i in 0 until ws.childCount) {
            val cl = ws.getChildAt(i) as? CellLayout ?: continue
            val c = cl.shortcutsAndWidgets
            for (j in c.childCount - 1 downTo 0) {
                val v = c.getChildAt(j)
                if (v is FoldStickerView) c.removeView(v)
            }
        }
        val m = FineGrid.multiplier(launcher)
        for (r in rows) {
            val id = -r.id.toInt()
            FoldItemStyles.putForeign(id, FoldItemStyles.Style(z = r.z, rotation = r.rotation, locked = r.locked, groupId = r.group))
            val cl = ws.getScreenWithId(r.page)
            if (cl == null) {
                Log.w(TAG, "Sticker ${r.id} is on page ${r.page}, which isn't there")
                continue
            }
            val info = FoldStickerInfo(id, r.type, r.payload, r.action)
            val st = FoldDiyItems.State(
                id, r.page, (r.x * m).roundToInt(), (r.y * m).roundToInt(),
                max(1, (r.w * m).roundToInt()), max(1, (r.h * m).roundToInt()),
                FoldItemStyles.get(id) ?: FoldItemStyles.Style(),
            )
            addToPage(launcher, cl, FoldStickerView(launcher, info), st)
        }
    }

    /** Puts [view] on [cl] at [st] (bind, add, or a move to another page). */
    @JvmStatic
    fun addToPage(launcher: Launcher, cl: CellLayout, view: FoldStickerView, st: FoldDiyItems.State) {
        val info = view.info
        info.screenId = st.screenId
        info.cellX = st.x.coerceIn(0, cl.countX - 1)
        info.cellY = st.y.coerceIn(0, cl.countY - 1)
        info.spanX = st.spanX.coerceIn(1, cl.countX)
        info.spanY = st.spanY.coerceIn(1, cl.countY)
        val lp = CellLayoutLayoutParams(info.cellX, info.cellY, info.spanX, info.spanY)
        lp.canReorder = false
        (view.parent as? ViewGroup)?.removeView(view)
        if (!cl.addViewToCellLayout(view, -1, View.generateViewId(), lp, false)) {
            Log.w(TAG, "Sticker ${info.id} doesn't fit page ${st.screenId}")
            return
        }
        if (info.id in FoldDiyUndo.hidden) view.visibility = View.GONE
        view.setOnClickListener { onStickerClick(launcher, view) }
        view.isClickable = info.action != null
        cl.invalidate()
    }

    /** The sticker's view on the desktop, by its (negative) id. */
    @JvmStatic
    fun viewFor(launcher: Launcher, id: Int): View? {
        val ws = launcher.workspace ?: return null
        for (i in 0 until ws.childCount) {
            val cl = ws.getChildAt(i) as? CellLayout ?: continue
            val c = cl.shortcutsAndWidgets
            for (j in 0 until c.childCount) {
                val v = c.getChildAt(j)
                if (v is FoldStickerView && v.info.id == id) return v
            }
        }
        return null
    }

    // ---- Saving ----

    @JvmStatic
    fun saveGeometry(launcher: Launcher, view: FoldStickerView, st: FoldDiyItems.State) {
        val m = FineGrid.multiplier(launcher).toFloat()
        val rowId = -view.info.id
        pageByRow[rowId.toLong()] = st.screenId
        val app = launcher.applicationContext
        val style = st.style
        MODEL_EXECUTOR.execute {
            try {
                val db = db(app)
                create(db)
                db.update(
                    TABLE,
                    ContentValues().apply {
                        put("page", st.screenId)
                        put("x", st.x / m)
                        put("y", st.y / m)
                        put("w", st.spanX / m)
                        put("h", st.spanY / m)
                        put("rotation", style.rotation)
                        put("z", style.z)
                        put("locked", if (style.locked) 1 else 0)
                        put("group_id", style.groupId)
                    },
                    "_id=?",
                    arrayOf(rowId.toString()),
                )
            } catch (e: RuntimeException) {
                Log.e(TAG, "Couldn't save sticker $rowId", e)
            }
        }
    }

    private fun saveStyle(context: Context, id: Int, style: FoldItemStyles.Style) {
        val rowId = -id
        val app = context.applicationContext
        MODEL_EXECUTOR.execute {
            try {
                val db = db(app)
                create(db)
                db.update(
                    TABLE,
                    ContentValues().apply {
                        put("rotation", style.rotation)
                        put("z", style.z)
                        put("locked", if (style.locked) 1 else 0)
                        put("group_id", style.groupId)
                    },
                    "_id=?",
                    arrayOf(rowId.toString()),
                )
            } catch (e: RuntimeException) {
                Log.e(TAG, "Couldn't save sticker style $rowId", e)
            }
        }
    }

    private fun saveAction(context: Context, view: FoldStickerView) {
        val rowId = -view.info.id
        val action = view.info.action
        val app = context.applicationContext
        MODEL_EXECUTOR.execute {
            try {
                db(app).update(TABLE, ContentValues().apply { put("action_component", action) }, "_id=?", arrayOf(rowId.toString()))
            } catch (e: RuntimeException) {
                Log.e(TAG, "Couldn't save sticker action $rowId", e)
            }
        }
    }

    @JvmStatic
    fun delete(launcher: Launcher, view: FoldStickerView) {
        val rowId = -view.info.id
        val image = view.imageFile()
        FoldItemStyles.setLive(view.info.id, FoldItemStyles.Style())
        (view.parent as? ViewGroup)?.removeView(view)
        pageByRow.remove(rowId.toLong())
        launcher.workspace?.foldScheduleStripEmptyPages("sticker removed")
        val app = launcher.applicationContext
        MODEL_EXECUTOR.execute {
            try {
                db(app).delete(TABLE, "_id=?", arrayOf(rowId.toString()))
                image?.delete()
            } catch (e: RuntimeException) {
                Log.e(TAG, "Couldn't delete sticker $rowId", e)
            }
        }
    }

    // ---- Adding ----

    /** Inserts a new sticker in the middle of the current page, selects it, and records Undo. */
    private fun add(launcher: Launcher, type: String, payload: JSONObject, wCells: Float, hCells: Float) {
        val ws = launcher.workspace ?: return
        val cl = ws.getChildAt(ws.currentPage) as? CellLayout ?: return
        if (!cl.isFoldFreeCanvas) return
        val screenId = ws.getCellLayoutId(cl)
        if (screenId < 0) return
        ensureSaver()
        val m = FineGrid.multiplier(launcher)
        val top = minOf(cl.foldReservedRows, cl.countY - 1)
        val sx = max(1, (wCells * m).roundToInt()).coerceAtMost(cl.countX)
        val sy = max(1, (hCells * m).roundToInt()).coerceAtMost(cl.countY - top)
        val x = ((cl.countX - sx) / 2).coerceAtLeast(0)
        val y = (top + (cl.countY - top - sy) / 2).coerceAtLeast(top)
        val app = launcher.applicationContext
        val z = (FoldItemStyles.styleZMax() + 1)
        MODEL_EXECUTOR.execute {
            val rowId = try {
                val db = db(app)
                create(db)
                db.insert(
                    TABLE,
                    null,
                    ContentValues().apply {
                        put("page", screenId)
                        put("x", x / m.toFloat())
                        put("y", y / m.toFloat())
                        put("w", sx / m.toFloat())
                        put("h", sy / m.toFloat())
                        put("z", z)
                        put("type", type)
                        put("payload", payload.toString())
                    },
                )
            } catch (e: RuntimeException) {
                Log.e(TAG, "Couldn't add a sticker", e)
                -1L
            }
            if (rowId <= 0) return@execute
            pageByRow[rowId] = screenId
            MAIN_EXECUTOR.execute {
                val id = -rowId.toInt()
                FoldItemStyles.putForeign(id, FoldItemStyles.Style(z = z))
                val info = FoldStickerInfo(id, type, payload.toString(), null)
                val view = FoldStickerView(launcher, info)
                addToPage(launcher, cl, view, FoldDiyItems.State(id, screenId, x, y, sx, sy, FoldItemStyles.get(id) ?: FoldItemStyles.Style()))
                // Undo hides it (deleted at Done); Redo shows it again
                FoldDiyUndo.record(FoldDiyUndo.Entry(emptyList(), hide = listOf(id)))
                if (FoldDiyMode.isActive(launcher)) FoldDiySelection.selectOnly(view)
            }
        }
    }

    private fun addImage(launcher: Launcher, uri: Uri) {
        val app = launcher.applicationContext
        MODEL_EXECUTOR.execute {
            try {
                val dir = File(app.filesDir, IMAGE_DIR).apply { mkdirs() }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                app.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                var sample = 1
                while (max(bounds.outWidth, bounds.outHeight) / sample > MAX_IMAGE_PX * 2) sample *= 2
                val bmp = app.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
                } ?: return@execute
                val scale = minOf(1f, MAX_IMAGE_PX.toFloat() / max(bmp.width, bmp.height))
                val out = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).roundToInt(), (bmp.height * scale).roundToInt(), true) else bmp
                val file = File(dir, "sticker_${System.currentTimeMillis()}.png")
                FileOutputStream(file).use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
                val aspect = out.width.toFloat() / max(1, out.height)
                val w = if (aspect >= 1f) 2f else 2f * aspect
                val h = if (aspect >= 1f) 2f / aspect else 2f
                MAIN_EXECUTOR.execute {
                    add(launcher, TYPE_IMAGE, JSONObject().put("file", file.name), w, h)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Couldn't add an image sticker", e)
            }
        }
    }

    // ---- Tapping a sticker (outside DIY Home) ----

    private fun onStickerClick(launcher: Launcher, view: FoldStickerView) {
        if (FoldDiyMode.isActive(launcher)) return
        val cn = view.info.action?.let { ComponentName.unflattenFromString(it) } ?: return
        // A little press bounce (Good Lock's touch animation)
        view.animate().scaleX(0.9f).scaleY(0.9f).setDuration(80L).withEndAction {
            view.animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
        }.start()
        try {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(cn).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            val opts = android.app.ActivityOptions.makeScaleUpAnimation(view, 0, 0, view.width, view.height)
            launcher.startActivity(intent, opts.toBundle())
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't open the sticker's app $cn", e)
        }
    }

    // ---- The sticker panel (DIY Home toolbar) ----

    private fun dp(v: Float) = Utilities.dpToPx(v)

    /** The single selected sticker's id (the panel's Sticker action row is for it), or null. */
    @JvmStatic
    fun selectedStickerId(): Int? = (FoldDiySelection.views().singleOrNull() as? FoldStickerView)?.info?.id

    @JvmStatic
    fun pickerPanel(launcher: Launcher): View? {
        val ctx: Context = launcher
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val content = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val tabs = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val tabViews = ArrayList<TextView>()
        fun select(i: Int) {
            lastTab = i
            tabViews.forEachIndexed { j, t -> styleTab(launcher, t, i == j) }
            content.removeAllViews()
            content.addView(
                when (i) {
                    0 -> emojiTab(launcher)
                    1 -> textTab(launcher)
                    2 -> shapeTab(launcher)
                    else -> imageTab(launcher)
                },
            )
        }
        listOf(R.string.fold_diy_sticker_emoji, R.string.fold_diy_sticker_text, R.string.fold_diy_sticker_shape, R.string.fold_diy_sticker_image)
            .forEachIndexed { i, res ->
                val t = TextView(ctx).apply {
                    text = ctx.getString(res)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
                    setOnClickListener { select(i) }
                }
                tabViews += t
                tabs.addView(t, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(4f) })
            }
        col.addView(tabs)
        col.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8f) })
        actionRow(launcher)?.let { col.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8f) }) }
        select(lastTab)
        return col
    }

    private fun styleTab(launcher: Launcher, t: TextView, on: Boolean) {
        t.setTextColor(if (on) Color.BLACK else Color.WHITE)
        t.background = GradientDrawable().apply {
            cornerRadius = dp(16f).toFloat()
            setColor(if (on) Color.WHITE else Color.TRANSPARENT)
            if (!on) setStroke(dp(1f), ColorUtils.setAlphaComponent(Color.WHITE, 0x66))
        }
    }

    private fun emojiTab(launcher: Launcher): View {
        val grid = GridLayout(launcher).apply { columnCount = 8 }
        for (e in EMOJIS) {
            grid.addView(
                TextView(launcher).apply {
                    text = e
                    gravity = Gravity.CENTER
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
                    setOnClickListener { add(launcher, TYPE_EMOJI, JSONObject().put("text", e), 1f, 1f) }
                },
                GridLayout.LayoutParams().apply {
                    width = dp(40f)
                    height = dp(40f)
                },
            )
        }
        return grid
    }

    private fun textTab(launcher: Launcher): View {
        val row = LinearLayout(launcher).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val edit = EditText(launcher).apply {
            hint = launcher.getString(R.string.fold_diy_sticker_text_hint)
            setTextColor(Color.WHITE)
            setHintTextColor(ColorUtils.setAlphaComponent(Color.WHITE, 0x80))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            maxLines = 1
            minWidth = dp(180f)
        }
        row.addView(edit)
        row.addView(
            TextView(launcher).apply {
                text = launcher.getString(R.string.fold_diy_sticker_add)
                setTextColor(Color.BLACK)
                setPadding(dp(14f), dp(8f), dp(14f), dp(8f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(16f).toFloat()
                    setColor(Color.WHITE)
                }
                setOnClickListener {
                    val s = edit.text?.toString()?.trim().orEmpty()
                    if (s.isNotEmpty()) {
                        val w = (s.length * 0.35f).coerceIn(1f, 4f)
                        add(launcher, TYPE_TEXT, JSONObject().put("text", s).put("color", Color.WHITE), w, 0.6f)
                        edit.setText("")
                    }
                }
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8f) },
        )
        return row
    }

    private fun shapeTab(launcher: Launcher): View {
        val col = LinearLayout(launcher).apply { orientation = LinearLayout.VERTICAL }
        val shapes = LinearLayout(launcher).apply { orientation = LinearLayout.HORIZONTAL }
        fun shapeButton(circle: Boolean, desc: Int) = View(launcher).apply {
            contentDescription = launcher.getString(desc)
            background = GradientDrawable().apply {
                shape = if (circle) GradientDrawable.OVAL else GradientDrawable.RECTANGLE
                if (!circle) cornerRadius = dp(8f).toFloat()
                setColor(ColorUtils.setAlphaComponent(shapeColor, (shapeAlpha * 255).roundToInt()))
                setStroke(dp(1f), ColorUtils.setAlphaComponent(Color.WHITE, 0x80))
            }
            setOnClickListener {
                add(
                    launcher, TYPE_SHAPE,
                    JSONObject().put("shape", if (circle) "circle" else "rect").put("color", shapeColor).put("alpha", shapeAlpha.toDouble()),
                    1.5f, 1.5f,
                )
            }
        }
        shapes.addView(shapeButton(false, R.string.fold_diy_sticker_rect), LinearLayout.LayoutParams(dp(44f), dp(44f)).apply { marginEnd = dp(12f) })
        shapes.addView(shapeButton(true, R.string.fold_diy_sticker_circle), LinearLayout.LayoutParams(dp(44f), dp(44f)))
        col.addView(shapes)
        val swatches = LinearLayout(launcher).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8f), 0, 0)
        }
        for (c in COLORS) {
            swatches.addView(
                View(launcher).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(c)
                        setStroke(dp(if (c == shapeColor) 3f else 1f), if (c == shapeColor) Color.WHITE else 0x80FFFFFF.toInt())
                    }
                    setOnClickListener {
                        shapeColor = c
                        // redraw the tab with the new colour
                        (col.parent as? ViewGroup)?.let { p ->
                            p.removeAllViews()
                            p.addView(shapeTab(launcher))
                        }
                    }
                },
                LinearLayout.LayoutParams(dp(28f), dp(28f)).apply { marginEnd = dp(6f) },
            )
        }
        col.addView(swatches)
        col.addView(
            TextView(launcher).apply {
                text = launcher.getString(R.string.fold_diy_sticker_opacity)
                setTextColor(ColorUtils.setAlphaComponent(Color.WHITE, 0xB0))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(0, dp(8f), 0, 0)
            },
        )
        col.addView(
            SeekBar(launcher).apply {
                max = 100
                progress = (shapeAlpha * 100).roundToInt()
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, value: Int, fromUser: Boolean) {
                        shapeAlpha = (value / 100f).coerceIn(0.05f, 1f)
                    }

                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}

                    override fun onStopTrackingTouch(seekBar: SeekBar?) {
                        (col.parent as? ViewGroup)?.let { p ->
                            p.removeAllViews()
                            p.addView(shapeTab(launcher))
                        }
                    }
                })
            },
            LinearLayout.LayoutParams(dp(260f), ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        return col
    }

    private fun imageTab(launcher: Launcher): View = TextView(launcher).apply {
        text = launcher.getString(R.string.fold_diy_sticker_image)
        setTextColor(Color.BLACK)
        setPadding(dp(16f), dp(10f), dp(16f), dp(10f))
        background = GradientDrawable().apply {
            cornerRadius = dp(18f).toFloat()
            setColor(Color.WHITE)
        }
        setOnClickListener {
            val intent = Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
            CoroutineScope(Dispatchers.Main).launch {
                try {
                    val res = BlankActivity.startBlankActivityForResult(launcher, intent)
                    val uri = res.data?.data ?: return@launch
                    addImage(launcher, uri)
                } catch (e: Exception) {
                    Log.w(TAG, "Image picker failed", e)
                }
            }
        }
    }

    /** "Sticker action" for a single selected sticker: pick the app it opens, or clear it. */
    private fun actionRow(launcher: Launcher): View? {
        val v = FoldDiySelection.views().singleOrNull() as? FoldStickerView ?: return null
        val label = v.info.action?.let { a ->
            val cn = ComponentName.unflattenFromString(a)
            val name = cn?.let {
                try {
                    launcher.packageManager.getActivityInfo(it, 0).loadLabel(launcher.packageManager).toString()
                } catch (e: Exception) {
                    it.packageName
                }
            } ?: a
            launcher.getString(R.string.fold_diy_sticker_action_pick, name)
        } ?: launcher.getString(R.string.fold_diy_sticker_action)
        return TextView(launcher).apply {
            text = label
            setTextColor(Color.WHITE)
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            background = GradientDrawable().apply {
                cornerRadius = dp(16f).toFloat()
                setColor(Color.TRANSPARENT)
                setStroke(dp(1f), ColorUtils.setAlphaComponent(Color.WHITE, 0x66))
            }
            setOnClickListener {
                if (v.info.action != null) {
                    v.info.action = null
                    v.isClickable = false
                    saveAction(launcher, v)
                    text = launcher.getString(R.string.fold_diy_sticker_action)
                    return@setOnClickListener
                }
                val pick = Intent(Intent.ACTION_PICK_ACTIVITY)
                    .putExtra(Intent.EXTRA_INTENT, Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER))
                CoroutineScope(Dispatchers.Main).launch {
                    try {
                        val res = BlankActivity.startBlankActivityForResult(launcher, pick)
                        val cn = res.data?.component ?: return@launch
                        v.info.action = cn.flattenToString()
                        v.isClickable = true
                        saveAction(launcher, v)
                        val name = try {
                            launcher.packageManager.getActivityInfo(cn, 0).loadLabel(launcher.packageManager).toString()
                        } catch (e: Exception) {
                            cn.packageName
                        }
                        text = launcher.getString(R.string.fold_diy_sticker_action_pick, name)
                    } catch (e: Exception) {
                        Log.w(TAG, "App picker failed", e)
                        FoldDiyMode.hint(launcher, launcher.getString(R.string.fold_diy_sticker_action), anchor = null)
                    }
                }
            }
        }
    }
}

/** Origami: a sticker's item info - not a favorites row (negative id, type no code acts on). */
class FoldStickerInfo(id: Int, @JvmField val type: String, @JvmField var payload: String, @JvmField var action: String?) : ItemInfo() {
    init {
        this.id = id
        container = Favorites.CONTAINER_DESKTOP
        itemType = ITEM_TYPE_FOLD_STICKER
        title = type
    }

    companion object {
        const val ITEM_TYPE_FOLD_STICKER = 1001
    }
}

/** Origami: draws a DIY Home sticker (emoji/text fitted to its box, a shape, or an image). */
class FoldStickerView(context: Context, @JvmField val info: FoldStickerInfo) : View(context) {

    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var bitmap: Bitmap? = null
    private val json: JSONObject = try { JSONObject(info.payload) } catch (e: Exception) { JSONObject() }

    init {
        tag = info
        contentDescription = json.optString("text", info.type)
        if (info.type == FoldStickers.TYPE_IMAGE) {
            imageFile()?.let { f -> if (f.exists()) bitmap = BitmapFactory.decodeFile(f.absolutePath) }
        }
    }

    fun imageFile(): File? {
        if (info.type != FoldStickers.TYPE_IMAGE) return null
        val name = json.optString("file", "")
        if (name.isEmpty()) return null
        return File(File(context.filesDir, "fold_stickers"), name)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        when (info.type) {
            FoldStickers.TYPE_SHAPE -> {
                val color = json.optInt("color", 0xFF8AB4F8.toInt())
                val alpha = json.optDouble("alpha", 0.6).toFloat().coerceIn(0f, 1f)
                shapePaint.color = ColorUtils.setAlphaComponent(color, (alpha * 255).roundToInt())
                if (json.optString("shape") == "circle") {
                    canvas.drawOval(0f, 0f, w, h, shapePaint)
                } else {
                    val r = minOf(w, h) * 0.22f
                    canvas.drawRoundRect(0f, 0f, w, h, r, r, shapePaint)
                }
            }
            FoldStickers.TYPE_IMAGE -> {
                val b = bitmap ?: return
                val s = minOf(w / b.width, h / b.height)
                val dw = b.width * s
                val dh = b.height * s
                canvas.drawBitmap(b, null, RectF((w - dw) / 2, (h - dh) / 2, (w + dw) / 2, (h + dh) / 2), shapePaint)
            }
            else -> {
                val text = json.optString("text", "")
                if (text.isEmpty()) return
                textPaint.color = json.optInt("color", Color.WHITE)
                if (info.type == FoldStickers.TYPE_TEXT) {
                    textPaint.setShadowLayer(4f, 0f, 1.5f, 0x80000000.toInt())
                    textPaint.isFakeBoldText = true
                } else {
                    textPaint.clearShadowLayer()
                }
                // Fit the text to the box
                textPaint.textSize = 100f
                val tw = textPaint.measureText(text).coerceAtLeast(1f)
                val fm = textPaint.fontMetrics
                val th = (fm.descent - fm.ascent).coerceAtLeast(1f)
                val size = 100f * minOf(w * 0.94f / tw, h * 0.9f / th)
                textPaint.textSize = size
                val m = textPaint.fontMetrics
                val baseline = h / 2f - (m.ascent + m.descent) / 2f
                textPaint.textAlign = Paint.Align.CENTER
                canvas.drawText(text, w / 2f, baseline, textPaint)
            }
        }
    }
}
