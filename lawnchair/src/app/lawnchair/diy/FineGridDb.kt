package app.lawnchair.diy

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.provider.BaseColumns
import android.util.Log
import androidx.annotation.WorkerThread
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.util.GridOccupancy
import kotlin.math.abs

/**
 * Origami: keeps the favorites table in step with the DIY fine grid ([FineGrid]).
 *
 * The multiplier the desktop rows were written with is stored in the same database file, in a
 * one-row table ([META_TABLE]), so it travels with backups and with the file itself. Whenever the
 * loader opens the database and that number differs from the grid in use, [ensure] converts every
 * desktop item (position and span) inside one exclusive transaction that also writes the new
 * number, so a crash can never convert twice. Dock and folder contents are never touched.
 *
 * Conversion rules (from multiplier a to b, positions and spans scaled by b / a):
 * - Up (1 -> N): exact, x * N, span * N. Nothing can collide.
 * - Down (N -> 1, or N -> M): rounded to the nearest cell, spans at least 1, clamped to the grid
 *   and below the Glance rows. Between fine precisions (Free 24x -> 4x...) overlapping items stay
 *   overlapped. To whole cells, an item whose spot is taken moves to the nearest free spot of the
 *   same size on its page, or to a new page. With "Allow widget overlap" on, widgets keep their
 *   spot and icons only avoid other icons (the overlap the user built is kept).
 * - Widget stack members take their stack's new span.
 */
object FineGridDb {

    private const val TAG = "FoldFineGrid"
    const val META_TABLE = "fold_meta"
    private const val KEY_MULTIPLIER = "grid_multiplier"
    private const val KEY_STACK_REPAIR = "stack_span_repair"
    private val LOCK = Any()
    private const val MAX_NEW_PAGES = 30

    private class Row(
        val id: Int,
        var screen: Int,
        var x: Int,
        var y: Int,
        var spanX: Int,
        var spanY: Int,
        val type: Int,
    ) {
        val isWidget get() = !FineGrid.isIconType(type)
    }

    /** Creates the meta table if needed. */
    private fun createMeta(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS $META_TABLE (key TEXT PRIMARY KEY, value INTEGER)")
    }

    /** The multiplier stored in [db], or null when this database never saw the fine grid. */
    @JvmStatic
    fun readMultiplier(db: SQLiteDatabase): Int? = runCatching {
        createMeta(db)
        db.rawQuery("SELECT value FROM $META_TABLE WHERE key=?", arrayOf(KEY_MULTIPLIER)).use { c ->
            if (c.moveToFirst()) c.getInt(0) else null
        }
    }.getOrNull()

    @JvmStatic
    fun writeMultiplier(db: SQLiteDatabase, multiplier: Int) {
        createMeta(db)
        db.execSQL(
            "INSERT OR REPLACE INTO $META_TABLE (key, value) VALUES (?, ?)",
            arrayOf<Any>(KEY_MULTIPLIER, multiplier),
        )
    }

    /** Fold: a number kept in [META_TABLE] under [key], or null. */
    @JvmStatic
    fun readMeta(db: SQLiteDatabase, key: String): Long? = runCatching {
        createMeta(db)
        db.rawQuery("SELECT value FROM $META_TABLE WHERE key=?", arrayOf(key)).use { c ->
            if (c.moveToFirst()) c.getLong(0) else null
        }
    }.getOrNull()

    /** Fold: keeps [value] in [META_TABLE] under [key]. */
    @JvmStatic
    fun writeMeta(db: SQLiteDatabase, key: String, value: Long) {
        createMeta(db)
        db.execSQL(
            "INSERT OR REPLACE INTO $META_TABLE (key, value) VALUES (?, ?)",
            arrayOf<Any>(key, value),
        )
    }

    /** Called when the favorites table is recreated empty: forget the multiplier and the styles. */
    @JvmStatic
    fun onEmptyDbCreated(db: SQLiteDatabase) {
        runCatching {
            db.execSQL("DROP TABLE IF EXISTS $META_TABLE")
            db.execSQL("DROP TABLE IF EXISTS ${FoldItemStyles.TABLE}")
            // Fold: a backup of another layout means nothing for a new, empty one
            db.execSQL("DROP TABLE IF EXISTS ${FoldLayoutBackup.TABLE}")
            db.execSQL("DROP TABLE IF EXISTS ${FoldLayoutBackup.STYLE_TABLE}")
            db.execSQL("DROP TABLE IF EXISTS ${FoldLayoutBackup.INNER_TABLE}")
            // Origami: the inner screen's layout (separate layouts) is kept: favorites being
            // recreated empty is never a new file, and the inner layout is the user's own
            // (HomeLayouts.dropInnerOnEmptyDb, separate-layouts plan "Empty database")
            if (app.lawnchair.layouts.HomeLayouts.dropInnerOnEmptyDb(wholeFileNew = false)) {
                db.execSQL("DROP TABLE IF EXISTS ${app.lawnchair.layouts.HomeLayouts.INNER_TABLE}")
            }
        }.onFailure { Log.w(TAG, "Couldn't clear the fine grid tables", it) }
    }

    /**
     * Converts the desktop rows of [db] to the multiplier of [idp] when they were written with a
     * different one. Runs on the model thread before the items are read.
     */
    @JvmStatic
    @WorkerThread
    fun ensure(context: Context, db: SQLiteDatabase, idp: InvariantDeviceProfile) {
        val target = FineGrid.multiplier(idp)
        convertTo(context, db, target, idp.logicalColumns, idp.logicalRows, backup = true)
        // Fold: one-time repair of items piled up by the DIY resize bug (test bundle 2)
        FoldLayoutBackup.recoverOnce(context, db, target, idp.logicalColumns, idp.logicalRows)
    }

    /**
     * Before a grid size migration: brings the source database back to whole cells so the
     * migration (which knows nothing about sub-cells) works on the grid it expects. The target
     * is marked whole-cell afterwards with [markWholeCells] and converted up by the next load.
     */
    @JvmStatic
    @WorkerThread
    fun prepareForGridMigration(
        context: Context,
        source: SQLiteDatabase,
        srcColumns: Int,
        srcRows: Int,
        migrationNeeded: Boolean,
    ) {
        if (srcColumns <= 0 || srcRows <= 0) return
        val stored = readMultiplier(source)
        // Fold: only before a migration that really runs. Launcher3 calls the migration on every
        // load and it returns at once when nothing changed; rounding the layout to whole cells
        // then (and converting it back up) lost sub-cell positions and overlaps on every
        // launcher recreate or fold rebuild.
        if (!FineGridPlan.shouldPrepareForMigration(migrationNeeded, stored)) return
        Log.i(TAG, "Grid migration: converting the source grid ${srcColumns}x$srcRows from x$stored to whole cells")
        convertTo(context, source, 1, srcColumns, srcRows)
    }

    @JvmStatic
    fun markWholeCells(db: SQLiteDatabase) {
        runCatching { writeMultiplier(db, 1) }
            .onFailure { Log.w(TAG, "Couldn't mark the migrated grid", it) }
    }

    private fun convertTo(
        context: Context,
        db: SQLiteDatabase,
        target: Int,
        columns: Int,
        rows: Int,
        backup: Boolean = false,
    ) = synchronized(LOCK) {
        try {
            db.beginTransaction()
            try {
                // Origami: the item-count guard (moves only; a loss rolls the batch back)
                val guardBefore = HomeItemGuardDb.count(db)
                createMeta(db)
                val stored = readMultiplier(db)
                val items = readDesktop(db)
                val from = sourceMultiplier(items, stored, columns, rows)
                // Origami: separate layouts (M5), the inner layout's rows were written with the
                // same multiplier (one per file), on the inner screen's own grid
                val inner = innerGrid(context, db, columns, rows)
                val innerItems = if (inner != null) readDesktop(db, app.lawnchair.layouts.HomeLayouts.INNER_TABLE) else null
                val innerFrom = if (inner != null && innerItems != null) sourceMultiplier(innerItems, stored, inner[0], inner[1]) else from
                val coverConverts = FineGridPlan.needsConversion(from, target, items.size)
                val innerConverts = innerItems != null && FineGridPlan.needsConversion(innerFrom, target, innerItems.size)
                val innerGuardBefore = if (inner != null) HomeItemGuardDb.count(db, app.lawnchair.layouts.HomeLayouts.INNER_TABLE) else null
                if (coverConverts || innerConverts) {
                    // Fold: a copy of the layout before every precision change (DIY safety net;
                    // Origami: both layouts, M5)
                    if (backup) {
                        FoldLayoutBackup.save(context, db, from, columns, rows, "precision x$from -> x$target")
                    }
                }
                if (coverConverts) {
                    Log.i(TAG, "Converting ${items.size} desktop items from x$from to x$target (grid ${columns}x$rows)")
                    convert(context, db, items, from, target, columns, rows)
                }
                if (innerConverts && inner != null && innerItems != null) {
                    Log.i(app.lawnchair.layouts.LayoutEditRules.TAG, "fine grid: converting ${innerItems.size} inner layout items from x$innerFrom to x$target (inner grid ${inner[0]}x${inner[1]})")
                    convert(
                        context, db, innerItems, innerFrom, target, inner[0], inner[1],
                        table = app.lawnchair.layouts.HomeLayouts.INNER_TABLE,
                        reservedOf = { screen -> app.lawnchair.layouts.SeparateLayouts.innerGlanceReservedRows(context, screen) },
                    )
                }
                if (FineGridPlan.needsMultiplierWrite(stored, target)) writeMultiplier(db, target)
                repairStacksOnce(db, target, columns, rows)
                HomeItemGuardDb.verify(db, "fine grid to x$target", guardBefore, HomeItemGuard.Expect.Same)
                // Origami: the inner layout too; a loss there rolls both back (M5)
                if (innerGuardBefore != null) {
                    HomeItemGuardDb.verify(db, "fine grid to x$target", innerGuardBefore, HomeItemGuard.Expect.Same, app.lawnchair.layouts.HomeLayouts.INNER_TABLE)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } catch (e: RuntimeException) {
            // Leave the rows as they were; the loader then drops only what doesn't fit.
            Log.e(TAG, "Fine grid conversion failed", e)
        }
    }

    /**
     * The multiplier the rows were written with: the stored one when the items fit it, otherwise
     * (a database restored or copied without its meta table) the smallest one they fit.
     */
    private fun sourceMultiplier(items: List<Row>, stored: Int?, columns: Int, rows: Int): Int {
        val assumed = stored ?: 1
        if (fits(items, columns * assumed, rows * assumed)) return assumed
        for (m in intArrayOf(1, 2, 3, 4, FineGrid.FREE)) {
            if (fits(items, columns * m, rows * m)) {
                Log.w(TAG, "Rows don't fit x$assumed; treating them as x$m")
                return m
            }
        }
        return assumed
    }

    private fun fits(items: List<Row>, countX: Int, countY: Int) =
        items.all { it.x >= 0 && it.y >= 0 && it.x + it.spanX <= countX && it.y + it.spanY <= countY }

    /**
     * Origami: separate layouts (M5), the inner layout's grid in whole cells (its stored columns
     * and rows, else twice the cover's columns), or null when [db] has no inner table. The inner
     * table is converted whenever it exists, switch on or off, so a layout kept for later is
     * never left at an old precision.
     */
    private fun innerGrid(context: Context, db: SQLiteDatabase, columns: Int, rows: Int): IntArray? {
        if (!app.lawnchair.layouts.SeparateLayouts.innerTableExists(db)) return null
        val p = runCatching { app.lawnchair.layouts.SeparateLayouts.prefs(context) }.getOrNull()
        val storedCols = p?.getInt(app.lawnchair.layouts.SeparateLayouts.KEY_INNER_COLUMNS, 0) ?: 0
        val storedRows = p?.getInt(app.lawnchair.layouts.SeparateLayouts.KEY_INNER_ROWS, 0) ?: 0
        return app.lawnchair.layouts.WideHome.homeGrid(true, columns, rows, storedCols, storedRows)
    }

    private fun readDesktop(db: SQLiteDatabase, table: String = Favorites.TABLE_NAME): MutableList<Row> {
        val rows = mutableListOf<Row>()
        db.query(
            table,
            arrayOf(
                BaseColumns._ID, Favorites.SCREEN, Favorites.CELLX, Favorites.CELLY,
                Favorites.SPANX, Favorites.SPANY, Favorites.ITEM_TYPE,
            ),
            "${Favorites.CONTAINER}=?",
            arrayOf(Favorites.CONTAINER_DESKTOP.toString()),
            null, null, null,
        ).use { c ->
            while (c.moveToNext()) {
                rows += Row(
                    id = c.getInt(0),
                    screen = c.getInt(1),
                    x = c.getInt(2),
                    y = c.getInt(3),
                    spanX = c.getInt(4).coerceAtLeast(1),
                    spanY = c.getInt(5).coerceAtLeast(1),
                    type = c.getInt(6),
                )
            }
        }
        return rows
    }

    private fun scale(v: Int, from: Int, to: Int): Int = FineGridPlan.scale(v, from, to)

    private fun convert(
        context: Context,
        db: SQLiteDatabase,
        items: MutableList<Row>,
        from: Int,
        to: Int,
        columns: Int,
        rows: Int,
        // Origami: separate layouts (M5), the table and its Glance rows (favorites: the cover's)
        table: String = Favorites.TABLE_NAME,
        reservedOf: (Int) -> Int = { screen ->
            app.lawnchair.layouts.SeparateLayouts.glanceReservedRows(context, app.lawnchair.layouts.HomeLayouts.COVER, screen)
        },
    ) {
        val countX = columns * to
        val countY = rows * to
        val down = to < from
        val overlap = runCatching {
            val prefs = PreferenceManager2.getInstance(context)
            prefs.allowWidgetOverlap.firstCached()
        }.getOrDefault(false)

        // New geometry, clamped to the grid and below the Glance rows.
        val reservedByScreen = HashMap<Int, Int>()
        fun reserved(screen: Int) = reservedByScreen.getOrPut(screen) {
            (runCatching { reservedOf(screen) }.getOrDefault(0) * to)
                .coerceIn(0, maxOf(0, countY - 1))
        }
        var clamped = false
        for (item in items) {
            val sx = scale(item.spanX, from, to).coerceIn(1, countX)
            val sy = scale(item.spanY, from, to).coerceIn(1, countY)
            val nx = scale(item.x, from, to)
            val ny = scale(item.y, from, to)
            val top = if (item.isWidget && sy > countY - reserved(item.screen)) 0 else reserved(item.screen)
            val cx = nx.coerceIn(0, countX - sx)
            val cy = ny.coerceIn(minOf(top, countY - sy), countY - sy)
            if (cx != nx || cy != ny) clamped = true
            item.x = cx
            item.y = cy
            item.spanX = sx
            item.spanY = sy
        }

        // Rounding (or clamping) can make items collide; place them again, biggest first.
        // Fold: between fine precisions (say Free -> 4x) overlaps are kept: the loader accepts
        // them with the fine grid on, and the user built them. Only whole cells de-overlap.
        val keepOverlaps = to > 1
        if ((down || clamped) && !keepOverlaps) {
            var nextScreen = (items.maxOfOrNull { it.screen } ?: 0) + 1
            val grids = HashMap<Int, GridOccupancy>()
            fun grid(screen: Int) = grids.getOrPut(screen) {
                GridOccupancy(countX, countY).also { g ->
                    val r = reserved(screen)
                    if (r > 0) g.markCells(0, 0, countX, r, true)
                }
            }
            val order = items.sortedWith(
                compareBy<Row> { if (it.isWidget) 0 else 1 }
                    .thenByDescending { it.spanX * it.spanY }
                    .thenBy { it.screen }.thenBy { it.y }.thenBy { it.x },
            )
            for (item in order) {
                // With overlap on, widgets stay where they are and don't push icons around.
                if (overlap && item.isWidget) continue
                val g = grid(item.screen)
                if (!g.isRegionVacant(item.x, item.y, item.spanX, item.spanY)) {
                    val spot = nearestVacant(g, item.x, item.y, item.spanX, item.spanY)
                    if (spot != null) {
                        item.x = spot[0]
                        item.y = spot[1]
                    } else {
                        // Full page: the first page after the last one with room for it.
                        val cell = IntArray(2)
                        var tries = 0
                        while (tries++ < MAX_NEW_PAGES) {
                            val ng = grid(nextScreen)
                            if (FineGrid.findVacantCell(ng, cell, item.spanX, item.spanY, reserved(nextScreen), to)) {
                                item.screen = nextScreen
                                item.x = cell[0]
                                item.y = cell[1]
                                break
                            }
                            nextScreen++
                        }
                        // Too big even for an empty page: it keeps its clamped spot.
                    }
                }
                grid(item.screen).markCells(item.x, item.y, item.spanX, item.spanY, true)
            }
        }

        for (item in items) {
            val values = ContentValues().apply {
                put(Favorites.SCREEN, item.screen)
                put(Favorites.CELLX, item.x)
                put(Favorites.CELLY, item.y)
                put(Favorites.SPANX, item.spanX)
                put(Favorites.SPANY, item.spanY)
            }
            db.update(table, values, "${BaseColumns._ID}=?", arrayOf(item.id.toString()))
            if (item.type == Favorites.ITEM_TYPE_WIDGET_STACK) {
                // Stack members follow their stack.
                val child = ContentValues().apply {
                    put(Favorites.SPANX, item.spanX)
                    put(Favorites.SPANY, item.spanY)
                }
                db.update(table, child, "${Favorites.CONTAINER}=?", arrayOf(item.id.toString()))
            }
        }
    }

    /**
     * One-time repair (Fold, Dec 2026): a widget stack shown shorter than its cells after the fine
     * grid was switched on. The stored rows were not changed by that bug (it was the stack
     * letterboxing its widgets at a max size rounded to sub-cells), but a stack whose row ended up
     * smaller than its widgets' rows (say a crash between the stack's update and its members')
     * gets its size back from its widgets, where that space is free; members always end up with
     * their stack's span.
     */
    private fun repairStacksOnce(db: SQLiteDatabase, m: Int, columns: Int, rows: Int) {
        val done = runCatching {
            db.rawQuery("SELECT value FROM $META_TABLE WHERE key=?", arrayOf(KEY_STACK_REPAIR)).use { c ->
                c.moveToFirst() && c.getInt(0) >= 1
            }
        }.getOrDefault(false)
        if (done) return
        val desktop = readDesktop(db)
        val countX = columns * m
        val countY = rows * m
        for (stack in desktop.filter { it.type == Favorites.ITEM_TYPE_WIDGET_STACK }) {
            var childX = 0
            var childY = 0
            db.query(
                Favorites.TABLE_NAME,
                arrayOf(Favorites.SPANX, Favorites.SPANY),
                "${Favorites.CONTAINER}=?",
                arrayOf(stack.id.toString()),
                null, null, null,
            ).use { c ->
                while (c.moveToNext()) {
                    childX = maxOf(childX, c.getInt(0))
                    childY = maxOf(childY, c.getInt(1))
                }
            }
            var sx = stack.spanX
            var sy = stack.spanY
            if (childX > sx || childY > sy) {
                val wantX = maxOf(sx, childX).coerceAtMost(countX - stack.x)
                val wantY = maxOf(sy, childY).coerceAtMost(countY - stack.y)
                val free = desktop.none { o ->
                    o.id != stack.id && o.screen == stack.screen &&
                        o.x < stack.x + wantX && stack.x < o.x + o.spanX &&
                        o.y < stack.y + wantY && stack.y < o.y + o.spanY
                }
                if (free && (wantX != sx || wantY != sy)) {
                    Log.i(TAG, "Restoring widget stack ${stack.id} from ${sx}x$sy to ${wantX}x$wantY")
                    sx = wantX
                    sy = wantY
                    db.update(
                        Favorites.TABLE_NAME,
                        ContentValues().apply {
                            put(Favorites.SPANX, sx)
                            put(Favorites.SPANY, sy)
                        },
                        "${BaseColumns._ID}=?",
                        arrayOf(stack.id.toString()),
                    )
                }
            }
            if (childX != 0 && (childX != sx || childY != sy)) {
                db.update(
                    Favorites.TABLE_NAME,
                    ContentValues().apply {
                        put(Favorites.SPANX, sx)
                        put(Favorites.SPANY, sy)
                    },
                    "${Favorites.CONTAINER}=?",
                    arrayOf(stack.id.toString()),
                )
            }
        }
        db.execSQL(
            "INSERT OR REPLACE INTO $META_TABLE (key, value) VALUES (?, ?)",
            arrayOf<Any>(KEY_STACK_REPAIR, 1),
        )
    }

    /** The free spot closest to (x, y) for a [spanX] x [spanY] item, or null. */
    private fun nearestVacant(g: GridOccupancy, x: Int, y: Int, spanX: Int, spanY: Int): IntArray? {
        val countX = g.cells.size
        val countY = if (countX > 0) g.cells[0].size else 0
        var best: IntArray? = null
        var bestDist = Int.MAX_VALUE
        for (cy in 0..countY - spanY) {
            for (cx in 0..countX - spanX) {
                val d = abs(cx - x) * abs(cx - x) + abs(cy - y) * abs(cy - y)
                if (d < bestDist && g.isRegionVacant(cx, cy, spanX, spanY)) {
                    bestDist = d
                    best = intArrayOf(cx, cy)
                }
            }
        }
        return best
    }
}
