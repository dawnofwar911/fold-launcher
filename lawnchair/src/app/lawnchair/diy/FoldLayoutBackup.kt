package app.lawnchair.diy

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.provider.BaseColumns
import android.util.Log
import androidx.annotation.WorkerThread
import app.lawnchair.smartspace.glance.GlancePlacement
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.util.Executors.MAIN_EXECUTOR
import com.android.launcher3.util.Executors.MODEL_EXECUTOR
import com.android.launcher3.util.GridOccupancy

/**
 * Origami: a safety copy of the home screen layout for DIY mode, and a one-time recovery.
 *
 * **Backup.** Before DIY mode is entered and before the fine grid's precision changes (the loader
 * converting the rows, [FineGridDb]), the whole favorites table is copied into [TABLE] (and the
 * item styles into [STYLE_TABLE]) in the same database file, with the multiplier the copy was
 * written with in `fold_meta`. Settings → Home screen → Layout → "Restore layout from before DIY"
 * puts that copy back ([restoreAsync]); the next load converts it to the grid in use. A layout
 * that already looks broken (see [findBroken]) never overwrites a good copy.
 *
 * **Recovery (once, Dec 2026).** Test bundle 2 hid every icon and folder after a widget was
 * resized in DIY mode: a free-canvas resize switched every item on the page to its never-filled
 * temp cell (0,0), so they were drawn piled up under the Glance. That was a view state only (a
 * rebind brought them back), but in case any row was written there, the first load with this
 * build looks for desktop items piled on one spot at the top left, under the Glance rows, or off
 * the grid, and puts each back: where the backup has it when there is a backup, otherwise in the
 * first free cell-aligned spot on its page in id order (or a new page). Every move is logged
 * under [LOG_TAG].
 */
object FoldLayoutBackup {

    const val LOG_TAG = "FoldDiy"
    const val TABLE = "favorites_fold_backup"
    const val STYLE_TABLE = "fold_item_style_fold_backup"

    /**
     * Origami: separate layouts (M5), the inner layout's copy, taken with the cover's whenever the
     * database has an inner table and put back with it (the fine grid converts both).
     */
    const val INNER_TABLE = "favorites_inner_fold_backup"
    private const val KEY_BACKUP_MULTIPLIER = "backup_multiplier"
    private const val KEY_BACKUP_TIME = "backup_time"
    private const val KEY_RECOVERY = "diy_pile_recovery"
    private const val RECOVERY_VERSION = 1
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
        val isIcon get() = FineGrid.isIconType(type)
    }

    // ---- Backup ----

    /** Whether [db] holds a backup. */
    @JvmStatic
    @WorkerThread
    fun hasBackup(db: SQLiteDatabase): Boolean = runCatching {
        tableExists(db, TABLE) && FineGridDb.readMeta(db, KEY_BACKUP_MULTIPLIER) != null
    }.getOrDefault(false)

    /** Origami: the multiplier the copy in [db] was written at, or null (the restore preview). */
    @JvmStatic
    @WorkerThread
    fun backupMultiplier(db: SQLiteDatabase): Int? = FineGridDb.readMeta(db, KEY_BACKUP_MULTIPLIER)?.toInt()?.coerceAtLeast(1)

    /**
     * Copies the favorites table (and item styles) of [db], written at [multiplier], into the
     * backup tables, unless the layout looks broken. Safe inside or outside a transaction.
     */
    @JvmStatic
    @WorkerThread
    fun save(context: Context, db: SQLiteDatabase, multiplier: Int, columns: Int, rows: Int, reason: String): Boolean {
        return try {
            val desktop = readDesktop(db, Favorites.TABLE_NAME)
            if (desktop.isEmpty()) return false
            val broken = findBroken(context, desktop, multiplier, columns, rows)
            if (broken.isNotEmpty() && hasBackup(db)) {
                Log.w(LOG_TAG, "Not backing up ($reason): ${broken.size} items look misplaced; keeping the older backup")
                return false
            }
            db.beginTransaction()
            try {
                db.execSQL("DROP TABLE IF EXISTS $TABLE")
                db.execSQL("CREATE TABLE $TABLE AS SELECT * FROM ${Favorites.TABLE_NAME}")
                db.execSQL("DROP TABLE IF EXISTS $STYLE_TABLE")
                if (tableExists(db, FoldItemStyles.TABLE)) {
                    db.execSQL("CREATE TABLE $STYLE_TABLE AS SELECT * FROM ${FoldItemStyles.TABLE}")
                }
                // Origami: separate layouts (M5), the inner layout with it (an older copy of
                // another inner layout never stays beside this cover copy)
                db.execSQL("DROP TABLE IF EXISTS $INNER_TABLE")
                if (tableExists(db, app.lawnchair.layouts.HomeLayouts.INNER_TABLE)) {
                    db.execSQL("CREATE TABLE $INNER_TABLE AS SELECT * FROM ${app.lawnchair.layouts.HomeLayouts.INNER_TABLE}")
                }
                FineGridDb.writeMeta(db, KEY_BACKUP_MULTIPLIER, multiplier.coerceAtLeast(1).toLong())
                FineGridDb.writeMeta(db, KEY_BACKUP_TIME, System.currentTimeMillis())
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            Log.i(LOG_TAG, "Layout backed up ($reason): ${desktop.size} desktop items at x$multiplier" +
                if (tableExists(db, INNER_TABLE)) ", inner layout too" else "")
            true
        } catch (e: RuntimeException) {
            Log.e(LOG_TAG, "Couldn't back up the layout ($reason)", e)
            false
        }
    }

    /** [save] on the model thread, from the database and grid in use (DIY mode about to start). */
    @JvmStatic
    fun saveAsync(context: Context, reason: String) {
        val app = context.applicationContext
        MODEL_EXECUTOR.execute {
            try {
                val db = LauncherAppState.getInstance(app).model.modelDbController.db
                val idp = InvariantDeviceProfile.INSTANCE.get(app)
                val stored = FineGridDb.readMultiplier(db) ?: FineGrid.multiplier(idp)
                save(app, db, stored, idp.logicalColumns, idp.logicalRows, reason)
            } catch (e: RuntimeException) {
                Log.e(LOG_TAG, "Couldn't back up the layout ($reason)", e)
            }
        }
    }

    /**
     * Puts the backup back into the favorites table of [db] (and the item styles), with the
     * multiplier it was written at so the next load converts it. Returns false without a backup.
     */
    @JvmStatic
    @WorkerThread
    fun restore(db: SQLiteDatabase): Boolean {
        if (!hasBackup(db)) return false
        val multiplier = FineGridDb.readMeta(db, KEY_BACKUP_MULTIPLIER)?.toInt() ?: return false
        val count = db.rawQuery("SELECT COUNT(*) FROM $TABLE", null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
        if (count == 0) return false
        db.beginTransaction()
        try {
            val guardBefore = HomeItemGuardDb.count(db)
            copyTable(db, TABLE, Favorites.TABLE_NAME)
            if (tableExists(db, STYLE_TABLE) && tableExists(db, FoldItemStyles.TABLE)) {
                copyTable(db, STYLE_TABLE, FoldItemStyles.TABLE)
            }
            // Origami: separate layouts (M5), the inner layout's copy too, whole or not at all
            val inner = app.lawnchair.layouts.HomeLayouts.INNER_TABLE
            val innerCount = if (tableExists(db, INNER_TABLE) && tableExists(db, inner)) {
                db.rawQuery("SELECT COUNT(*) FROM $INNER_TABLE", null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
            } else {
                -1
            }
            val innerGuardBefore = if (innerCount > 0) HomeItemGuardDb.count(db, inner) else null
            if (innerGuardBefore != null) copyTable(db, INNER_TABLE, inner)
            FineGridDb.writeMultiplier(db, multiplier.coerceAtLeast(1))
            // Origami: the backup arrives whole or not at all
            HomeItemGuardDb.verify(db, "restore layout backup", guardBefore, HomeItemGuard.Expect.Exactly(count))
            if (innerGuardBefore != null) {
                HomeItemGuardDb.verify(db, "restore layout backup", innerGuardBefore, HomeItemGuard.Expect.Exactly(innerCount), inner)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        Log.i(LOG_TAG, "Layout restored from the backup ($count rows, x$multiplier)")
        if (tableExists(db, INNER_TABLE)) Log.i(app.lawnchair.layouts.LayoutEditRules.TAG, "fine grid undo: inner layout restored from its copy too")
        return true
    }

    /**
     * Settings → Restore layout from before DIY: [restore] on the model thread, then a reload.
     * [onDone] gets whether there was a backup, on the main thread.
     */
    @JvmStatic
    fun restoreAsync(context: Context, onDone: (Boolean) -> Unit) {
        val app = context.applicationContext
        MODEL_EXECUTOR.execute {
            val ok = try {
                val model = LauncherAppState.getInstance(app).model
                restore(model.modelDbController.db)
            } catch (e: RuntimeException) {
                Log.e(LOG_TAG, "Couldn't restore the layout", e)
                false
            }
            MAIN_EXECUTOR.execute {
                if (ok) LauncherAppState.getInstance(app).model.forceReload()
                onDone(ok)
            }
        }
    }

    // ---- Recovery ----

    /**
     * Once per database: puts back desktop items that ended up piled on one spot at the top
     * left, under the Glance rows, or off the grid. Runs on the model thread in [FineGridDb.ensure],
     * after the rows have been converted to [m] and before they are read.
     */
    @JvmStatic
    @WorkerThread
    fun recoverOnce(context: Context, db: SQLiteDatabase, m: Int, columns: Int, rows: Int) {
        try {
            if ((FineGridDb.readMeta(db, KEY_RECOVERY) ?: 0L) >= RECOVERY_VERSION) return
            val items = readDesktop(db, Favorites.TABLE_NAME)
            val broken = findBroken(context, items, m, columns, rows)
            db.beginTransaction()
            try {
                val guardBefore = HomeItemGuardDb.count(db)
                if (broken.isNotEmpty()) {
                    Log.w(LOG_TAG, "Recovery: ${broken.size} desktop items piled up, under the Glance or off the grid")
                    recover(context, db, items, broken, m, columns, rows)
                } else {
                    Log.i(LOG_TAG, "Recovery: the layout looks fine (${items.size} desktop items)")
                }
                FineGridDb.writeMeta(db, KEY_RECOVERY, RECOVERY_VERSION.toLong())
                HomeItemGuardDb.verify(db, "pile-up recovery", guardBefore, HomeItemGuard.Expect.Same)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } catch (e: RuntimeException) {
            Log.e(LOG_TAG, "Recovery failed; the layout was left as it was", e)
        }
    }

    private fun reservedRows(context: Context, screen: Int, m: Int, countY: Int): Int =
        (runCatching { GlancePlacement.reservedRows(context, screen) }.getOrDefault(0) * m)
            .coerceIn(0, maxOf(0, countY - 1))

    /**
     * The ids of desktop items that look misplaced:
     * - off the grid (the loader would delete them);
     * - an app or folder inside the Glance's reserved rows;
     * - piled up: two or more items on the very same top-left spot of the page (0 and the first
     *   row under the Glance), or three or more on any one spot. The first of a pile (lowest id)
     *   stays; the others move.
     */
    private fun findBroken(context: Context, items: List<Row>, m: Int, columns: Int, rows: Int): Set<Int> {
        val countX = columns * m
        val countY = rows * m
        val broken = LinkedHashSet<Int>()
        for (it in items) {
            if (it.spanX > countX || it.spanY > countY) continue // can't be placed anyway
            if (it.x < 0 || it.y < 0 || it.x + it.spanX > countX || it.y + it.spanY > countY) {
                broken += it.id
                continue
            }
            val reserved = reservedRows(context, it.screen, m, countY)
            if (it.isIcon && it.y < reserved) broken += it.id
        }
        items.filter { it.id !in broken }
            .groupBy { Triple(it.screen, it.x, it.y) }
            .forEach { (key, group) ->
                if (group.size < 2) return@forEach
                val reserved = reservedRows(context, key.first, m, countY)
                val topLeft = key.second == 0 && key.third <= reserved
                if (topLeft || group.size >= 3) {
                    group.sortedBy { it.id }.drop(1).forEach { broken += it.id }
                }
            }
        return broken
    }

    private fun recover(
        context: Context,
        db: SQLiteDatabase,
        items: List<Row>,
        broken: Set<Int>,
        m: Int,
        columns: Int,
        rows: Int,
    ) {
        val countX = columns * m
        val countY = rows * m
        val byId = items.associateBy { it.id }

        // 1. From the backup, where it has the item on a good spot.
        val fromBackup = HashMap<Int, Row>()
        if (hasBackup(db)) {
            val bm = FineGridDb.readMeta(db, KEY_BACKUP_MULTIPLIER)?.toInt()?.coerceAtLeast(1) ?: 1
            val backup = readDesktop(db, TABLE)
            val backupBroken = findBroken(context, backup, bm, columns, rows)
            for (b in backup) {
                if (b.id !in broken || b.id in backupBroken) continue
                val cur = byId[b.id] ?: continue
                val x = scale(b.x, bm, m)
                val y = scale(b.y, bm, m)
                val sx = cur.spanX
                val sy = cur.spanY
                if (x < 0 || y < 0 || x + sx > countX || y + sy > countY) continue
                if (cur.isIcon && y < reservedRows(context, b.screen, m, countY)) continue
                fromBackup[b.id] = Row(b.id, b.screen, x, y, sx, sy, cur.type)
            }
        }

        // 2. Everything else: the first free cell-aligned spot on its page, in id order.
        val grids = HashMap<Int, GridOccupancy>()
        fun grid(screen: Int) = grids.getOrPut(screen) {
            GridOccupancy(countX, countY).also { g ->
                val r = reservedRows(context, screen, m, countY)
                if (r > 0) g.markCells(0, 0, countX, r, true)
            }
        }
        for (it in items) {
            if (it.id in broken) continue
            grid(it.screen).markCells(it.x, it.y, it.spanX, it.spanY, true)
        }
        for (r in fromBackup.values) grid(r.screen).markCells(r.x, r.y, r.spanX, r.spanY, true)
        var nextScreen = (items.maxOfOrNull { it.screen } ?: 0) + 1
        val cell = IntArray(2)
        for (id in broken.sorted()) {
            val item = byId[id] ?: continue
            val restored = fromBackup[id]
            val from = "screen ${item.screen} (${item.x},${item.y}) ${item.spanX}x${item.spanY}"
            if (restored != null) {
                item.screen = restored.screen
                item.x = restored.x
                item.y = restored.y
                Log.i(LOG_TAG, "Recovery: item $id from $from back to its backed-up spot screen ${item.screen} (${item.x},${item.y})")
            } else {
                val sx = item.spanX.coerceIn(1, countX)
                val sy = item.spanY.coerceIn(1, countY)
                var placed = FineGrid.findVacantCell(grid(item.screen), cell, sx, sy, reservedRows(context, item.screen, m, countY), m)
                if (!placed) {
                    var tries = 0
                    while (tries++ < MAX_NEW_PAGES) {
                        if (FineGrid.findVacantCell(grid(nextScreen), cell, sx, sy, reservedRows(context, nextScreen, m, countY), m)) {
                            item.screen = nextScreen
                            placed = true
                            break
                        }
                        nextScreen++
                    }
                }
                if (!placed) {
                    Log.w(LOG_TAG, "Recovery: no room for item $id ($from); left as it was")
                    continue
                }
                item.x = cell[0]
                item.y = cell[1]
                item.spanX = sx
                item.spanY = sy
                grid(item.screen).markCells(item.x, item.y, sx, sy, true)
                Log.i(LOG_TAG, "Recovery: item $id from $from re-placed at screen ${item.screen} (${item.x},${item.y})")
            }
            db.update(
                Favorites.TABLE_NAME,
                ContentValues().apply {
                    put(Favorites.SCREEN, item.screen)
                    put(Favorites.CELLX, item.x)
                    put(Favorites.CELLY, item.y)
                    put(Favorites.SPANX, item.spanX)
                    put(Favorites.SPANY, item.spanY)
                },
                "${BaseColumns._ID}=?",
                arrayOf(id.toString()),
            )
        }
    }

    // ---- Helpers ----

    private fun scale(v: Int, from: Int, to: Int): Int =
        if (from == to) v else if (to % from == 0) v * (to / from) else Math.round(v.toFloat() * to / from)

    private fun tableExists(db: SQLiteDatabase, table: String): Boolean =
        db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name=?", arrayOf(table)).use { it.moveToFirst() }

    private fun columnsOf(db: SQLiteDatabase, table: String): List<String> =
        db.rawQuery("PRAGMA table_info($table)", null).use { c ->
            val idx = c.getColumnIndex("name")
            val out = mutableListOf<String>()
            while (c.moveToNext()) out += c.getString(idx)
            out
        }

    /** Replaces every row of [to] with the rows of [from] (the columns both have). */
    private fun copyTable(db: SQLiteDatabase, from: String, to: String) {
        val fromCols = columnsOf(db, from).toSet()
        val cols = columnsOf(db, to).filter { it in fromCols }
        require(cols.isNotEmpty()) { "No columns in common between $from and $to" }
        val list = cols.joinToString(",") { "\"$it\"" }
        db.execSQL("DELETE FROM $to")
        db.execSQL("INSERT INTO $to ($list) SELECT $list FROM $from")
    }

    private fun readDesktop(db: SQLiteDatabase, table: String): List<Row> {
        val out = mutableListOf<Row>()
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
                out += Row(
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
        return out
    }
}
