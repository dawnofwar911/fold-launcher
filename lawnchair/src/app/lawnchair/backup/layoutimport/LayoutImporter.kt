package app.lawnchair.backup.layoutimport

import app.lawnchair.diy.HomeItemGuard
import app.lawnchair.diy.HomeItemGuardDb
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.UserHandle
import android.provider.BaseColumns
import android.util.Base64
import android.util.Log
import app.lawnchair.backup.layoutimport.LayoutAppResolver.Target
import app.lawnchair.diy.FineGrid
import app.lawnchair.diy.FineGridDb
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.smartspace.glance.GlancePlacement
import app.lawnchair.smartspace.glance.GlanceWidget
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.model.ModelDbController
import com.android.launcher3.model.data.AppInfo
import com.android.launcher3.model.data.LauncherAppWidgetInfo
import com.android.launcher3.util.Executors.MODEL_EXECUTOR
import com.android.launcher3.util.GridOccupancy
import com.android.launcher3.widget.LauncherWidgetHolder
import com.android.launcher3.widget.WidgetAddFlowHandler
import com.android.launcher3.widget.util.WidgetSizes
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * Origami: applies a [LayoutFile] to the home screen.
 *
 * [plan] matches every app and widget against what is installed, for a preview. [apply] saves the
 * current layout for [undo], optionally sets the grid to the file's, then replaces the home screen
 * pages (and the dock, when the file has one) in the launcher's own database and reloads it.
 * Fold's Glance keeps its place: rows it reserves stay free and its widget ("Move anywhere") stays.
 *
 * Launcher3 keeps one layout for both screens of a foldable (the inner screen shows the same
 * pages two at a time), so the layout is written for the grid in use. A file made for the inner
 * screen with twice the columns is split into left and right pages there.
 */
object LayoutImporter {

    private const val TAG = "FoldLayoutImport"
    private const val MODEL_WAIT_MS = 8_000L
    private const val UNDO_DIR = "fold_layout_import"
    private const val UNDO_FILE = "undo.json"
    private const val GRID_WAIT_MS = 5_000L
    private const val GRID_POLL_MS = 100L
    private const val FOLDER_COLUMNS = 4
    private const val CHUNK = 200
    private const val KEY_COLUMNS = "columns"
    private const val KEY_ROWS = "gridRows"
    private const val KEY_ITEMS = "items"
    private const val KEY_MULTIPLIER = "foldGridMultiplier" // Fold: DIY fine grid

    // Origami: the Undo copy's keys, for the restore preview (HomePreviewSources)
    const val UNDO_KEY_COLUMNS = KEY_COLUMNS
    const val UNDO_KEY_ROWS = KEY_ROWS
    const val UNDO_KEY_ITEMS = KEY_ITEMS
    const val UNDO_KEY_MULTIPLIER = KEY_MULTIPLIER

    data class PlannedApp(val item: LayoutApp, val target: Target)

    sealed interface PlannedItem {
        val source: LayoutItem
    }

    data class PlannedShortcut(override val source: LayoutItem, val app: PlannedApp) : PlannedItem

    data class PlannedFolder(
        override val source: LayoutItem,
        val title: String,
        val apps: List<PlannedApp>,
    ) : PlannedItem

    data class PlannedWidget(
        override val source: LayoutItem,
        val option: LayoutAppResolver.WidgetOption,
    ) : PlannedItem {
        val provider: AppWidgetProviderInfo get() = option.info
        val user: UserHandle get() = option.user
    }

    /** Each widget in the file and what it matched, for the preview and the summary. */
    data class WidgetEntry(
        val source: LayoutItem,
        /** The installed provider it will use, or null (not installed, or left out by choice). */
        val match: LayoutAppResolver.WidgetOption?,
        /** The app the file guesses it belongs to. */
        val guessedApp: String,
        /** True when the user picked the match (or chose to leave it out) in the preview. */
        val chosen: Boolean,
    ) {
        val name: String get() = source.label ?: guessedApp
    }

    /** What happened to one widget on [apply]. */
    data class WidgetOutcome(
        val sourceId: Int,
        /** The row in the launcher's database, or -1 when there was no room for it. */
        val rowId: Int,
        val appWidgetId: Int,
        val provider: AppWidgetProviderInfo,
        val user: UserHandle,
        /** Bound to its provider (else it shows "tap to set up", which asks for the permission). */
        val bound: Boolean,
        /** Has its own settings screen to go through ("tap to set up" opens it). */
        val needsConfigure: Boolean,
    ) {
        val placed get() = rowId >= 0
    }

    data class Plan(
        val file: LayoutFile,
        val columns: Int,
        val rows: Int,
        val gridChanges: Boolean,
        val splitForInner: Boolean,
        val pages: List<List<PlannedItem>>,
        val hotseat: List<PlannedApp>,
        val missingApps: List<String>,
        val missingWidgets: List<String>,
        val displayMismatch: Boolean,
        val currentDisplay: LayoutFile.Display,
        val widgetEntries: List<WidgetEntry>,
        /** Every installed widget provider, for choosing another match. */
        val widgetOptions: List<LayoutAppResolver.WidgetOption>,
    ) {
        val foundApps get() = hotseat.size + pages.sumOf { page ->
            page.sumOf {
                when (it) {
                    is PlannedShortcut -> 1
                    is PlannedFolder -> it.apps.size
                    is PlannedWidget -> 0
                }
            }
        }
        val folders get() = pages.sumOf { page -> page.count { it is PlannedFolder } }
        val widgets get() = pages.flatten().filterIsInstance<PlannedWidget>()
    }

    data class Result(
        val placed: Int,
        val movedToNewPage: Int,
        val skippedHotseat: Int,
        val widgets: List<WidgetOutcome>,
    )

    fun readFile(context: Context, uri: Uri): LayoutFile {
        val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
            ?: error("Unable to open $uri")
        return LayoutFile.parse(text)
    }

    fun currentDisplay(context: Context): LayoutFile.Display {
        val twoPanels = runCatching {
            InvariantDeviceProfile.INSTANCE.get(context).getDeviceProfile(context).deviceProperties.isTwoPanels
        }.getOrDefault(false)
        return if (twoPanels) LayoutFile.Display.INNER else LayoutFile.Display.COVER
    }

    /**
     * [widgetChoices] overrides the automatic widget match by [LayoutItem.id]: an option key
     * ([LayoutAppResolver.WidgetOption.key]), or null to leave that widget out.
     */
    suspend fun plan(
        context: Context,
        file: LayoutFile,
        applyGrid: Boolean,
        widgetChoices: Map<Int, String?> = emptyMap(),
    ): Plan = withContext(Dispatchers.IO) {
        val idp = InvariantDeviceProfile.INSTANCE.get(context)
        val display = currentDisplay(context)
        val split = display == LayoutFile.Display.INNER && file.display == LayoutFile.Display.INNER &&
            file.columns != null && file.columns == idp.logicalColumns * 2
        val wantedColumns = if (split) idp.logicalColumns else file.columns ?: idp.logicalColumns
        val wantedRows = file.rows ?: idp.logicalRows
        val gridChanges = applyGrid && (wantedColumns != idp.logicalColumns || wantedRows != idp.logicalRows)
        val columns = if (applyGrid) wantedColumns else idp.logicalColumns
        val rows = if (applyGrid) wantedRows else idp.logicalRows

        val resolver = LayoutAppResolver(context)
        val missingApps = mutableListOf<String>()
        val missingWidgets = mutableListOf<String>()
        val widgetEntries = mutableListOf<WidgetEntry>()
        fun resolveWidget(item: LayoutItem): LayoutAppResolver.WidgetOption? {
            val chosen = widgetChoices.containsKey(item.id)
            val match = if (chosen) {
                widgetChoices[item.id]?.let(resolver::widgetOption)
            } else {
                resolver.resolveWidget(item)
            }
            widgetEntries += WidgetEntry(item, match, resolver.guessedWidgetApp(item), chosen)
            if (match == null && !chosen) missingWidgets += item.label ?: resolver.guessedWidgetApp(item)
            Log.i(
                TAG,
                "Plan widget #${item.id} '${item.label}' ${item.spanX}x${item.spanY} at ${item.x},${item.y}: " +
                    (match?.let { "${it.appLabel} / ${it.widgetLabel} (${it.info.provider}, user ${it.user})" } ?: "no match") +
                    if (chosen) " (chosen)" else "",
            )
            return match
        }
        fun resolve(app: LayoutApp): PlannedApp? = resolver.resolve(app)?.let { PlannedApp(app, it) }
            ?: run {
                missingApps += app.label
                null
            }

        val sourcePages = if (split) splitPages(file.pages, idp.logicalColumns) else file.pages
        val pages = sourcePages.map { page ->
            page.mapNotNull { item ->
                when (item.type) {
                    LayoutItem.Type.APP -> item.app?.let(::resolve)?.let { PlannedShortcut(item, it) }
                    LayoutItem.Type.FOLDER -> {
                        val apps = item.apps.mapNotNull(::resolve)
                        if (apps.isEmpty()) null else PlannedFolder(item, item.label.orEmpty(), apps)
                    }
                    LayoutItem.Type.WIDGET -> resolveWidget(item)?.let { PlannedWidget(item, it) }
                    // Fold's own Glance stands in for the other launcher's top widget.
                    LayoutItem.Type.GLANCE -> null
                }
            }
        }
        Plan(
            file = file,
            columns = columns,
            rows = rows,
            gridChanges = gridChanges,
            splitForInner = split,
            pages = pages,
            hotseat = file.hotseat.mapNotNull(::resolve),
            missingApps = missingApps,
            missingWidgets = missingWidgets,
            displayMismatch = file.display != null && file.display != display,
            currentDisplay = display,
            widgetEntries = widgetEntries.distinctBy { it.source.id }.sortedBy { it.source.id },
            widgetOptions = resolver.widgetOptions,
        )
    }

    /** Pages twice as wide as the grid become a left and a right page (the inner screen's pair). */
    private fun splitPages(pages: List<List<LayoutItem>>, columns: Int): List<List<LayoutItem>> = pages.flatMap { page ->
        val left = page.filter { it.x < columns }.map { it.copy(spanX = minOf(it.spanX, columns - it.x)) }
        val right = page.filter { it.x >= columns }.map { it.copy(x = it.x - columns) }
        listOf(left, right)
    }

    fun hasUndo(context: Context) = undoFile(context).exists()

    /** When the snapshot [undo] puts back was saved, or null when there is none (Backup & import › Undo). */
    fun undoTakenAt(context: Context): Long? = undoFile(context).takeIf { it.exists() }?.lastModified()

    /** Origami: the Undo copy as saved, or null (the restore preview reads it; nothing is changed). */
    fun undoSnapshot(context: Context): JSONObject? =
        undoFile(context).takeIf { it.exists() }?.let { runCatching { JSONObject(it.readText()) }.getOrNull() }

    private fun undoFile(context: Context) = File(File(context.filesDir, UNDO_DIR), UNDO_FILE)

    /**
     * Saves the current layout, sets the grid when [Plan.gridChanges], and writes the planned
     * layout.
     *
     * Widgets: their ids are allocated (and bound, when the system already allows it) on the
     * model thread inside the same transaction that writes their rows. Ids allocated earlier, before
     * a grid change, were swept away by the reload's "ghost widget" clean-up (any id of the
     * launcher's host that isn't in the database is deleted), so the rows then pointed at dead ids
     * and the loader dropped them. A widget that isn't bound yet is written the way Launcher3
     * writes a restored widget (id allocated but not valid), so it shows as "tap to set up" in its
     * cell instead of being removed; [markBound] upgrades it once the permission is given.
     */
    suspend fun apply(context: Context, plan: Plan): Result {
        val idp = InvariantDeviceProfile.INSTANCE.get(context)
        val model = LauncherAppState.getInstance(context).model
        val oldColumns = idp.logicalColumns
        val oldRows = idp.logicalRows

        // Origami: a full safety backup too (settings and widgets included), for Backup & restore >
        // Undo last import; the snapshot below is what "Undo import" puts back
        app.lawnchair.backup.SafetyBackups.take(context, app.lawnchair.backup.SafetyBackups.REASON_IMPORT)
        // Saved first, from the grid in use, so undo always has the layout from before.
        withContext(MODEL_EXECUTOR.asCoroutineDispatcher()) {
            saveSnapshot(context, model.modelDbController, oldColumns, oldRows)
        }
        if (plan.gridChanges) {
            Log.i(TAG, "Grid ${oldColumns}x$oldRows -> ${plan.columns}x${plan.rows}")
            setGrid(context, plan.columns, plan.rows)
            // Let the reload (and grid migration) the grid change started finish before writing.
            withTimeoutOrNull(MODEL_WAIT_MS) {
                while (!model.isModelLoaded()) delay(GRID_POLL_MS)
            } ?: Log.w(TAG, "The launcher didn't finish reloading after the grid change in time")
        }

        // The model thread runs the loader too, so this waits for any grid migration to finish.
        val result = withContext(MODEL_EXECUTOR.asCoroutineDispatcher()) {
            writeLayout(context, model.modelDbController, plan)
        }
        withContext(Dispatchers.Main) { model.forceReload() }
        Log.i(TAG, "Imported layout: placed=${result.placed} moved=${result.movedToNewPage} widgets=${result.widgets}")
        return result
    }

    /**
     * Records that the widget in [rowId] is now bound (the permission was given in the import
     * screen), so it loads as a real widget, or as "tap to set up" for its own settings.
     */
    suspend fun markBound(context: Context, rowId: Int, needsConfigure: Boolean) {
        val model = LauncherAppState.getInstance(context).model
        withContext(MODEL_EXECUTOR.asCoroutineDispatcher()) {
            val restored = if (needsConfigure) LauncherAppWidgetInfo.FLAG_UI_NOT_READY else LauncherAppWidgetInfo.RESTORE_COMPLETED
            val rows = model.modelDbController.update(
                ContentValues().apply { put(Favorites.RESTORED, restored) },
                "${BaseColumns._ID}=?",
                arrayOf(rowId.toString()),
            )
            Log.i(TAG, "Widget row $rowId marked bound (restored=$restored, rows=$rows)")
        }
    }

    suspend fun reload(context: Context) {
        val model = LauncherAppState.getInstance(context).model
        withContext(Dispatchers.Main) { model.forceReload() }
    }

    /** Whether the launcher needs [info]'s settings screen before the widget works (as Launcher3 decides). */
    fun needsConfigure(info: AppWidgetProviderInfo): Boolean = WidgetAddFlowHandler(info).needsConfigure()

    /** Puts back the layout saved by the last [apply]. Returns false when there is none. */
    suspend fun undo(context: Context): Boolean {
        val file = undoFile(context)
        if (!file.exists()) return false
        val snapshot = withContext(Dispatchers.IO) { JSONObject(file.readText()) }
        val idp = InvariantDeviceProfile.INSTANCE.get(context)
        val columns = snapshot.optInt(KEY_COLUMNS, idp.logicalColumns)
        val rows = snapshot.optInt(KEY_ROWS, idp.logicalRows)
        if (columns != idp.logicalColumns || rows != idp.logicalRows) setGrid(context, columns, rows)

        val model = LauncherAppState.getInstance(context).model
        withContext(MODEL_EXECUTOR.asCoroutineDispatcher()) {
            restoreSnapshot(
                context,
                model.modelDbController,
                snapshot.getJSONArray(KEY_ITEMS),
                snapshot.optInt(KEY_MULTIPLIER, 1),
            )
        }
        withContext(Dispatchers.Main) { model.forceReload() }
        withContext(Dispatchers.IO) { file.delete() }
        return true
    }

    private suspend fun setGrid(context: Context, columns: Int, rows: Int) {
        val prefs = PreferenceManager.getInstance(context)
        val idp = InvariantDeviceProfile.INSTANCE.get(context)
        withContext(Dispatchers.Main) {
            prefs.batchEdit {
                prefs.workspaceColumns.set(columns)
                prefs.workspaceRows.set(rows)
            }
            idp.onPreferencesChanged(context)
        }
        withTimeoutOrNull(GRID_WAIT_MS) {
            while (idp.logicalColumns != columns || idp.logicalRows != rows) delay(GRID_POLL_MS)
        } ?: Log.w(TAG, "The grid didn't change to ${columns}x$rows in time")
        // Let the launcher queue its reload (and grid migration) before we queue our write.
        delay(GRID_POLL_MS * 3)
    }

    private fun writeLayout(
        context: Context,
        db: ModelDbController,
        plan: Plan,
    ): Result {
        val idp = InvariantDeviceProfile.INSTANCE.get(context)
        val columns = idp.logicalColumns
        val rows = idp.logicalRows
        // Fold: DIY fine grid. The plan is in whole cells; rows are written in sub-cells.
        val m = idp.foldGridMultiplier.coerceAtLeast(1)
        val gridX = columns * m
        val gridY = rows * m
        val replaceHotseat = plan.hotseat.isNotEmpty()
        val sqlDb = db.db
        var placed = 0
        var moved = 0
        var skippedHotseat = 0
        val widgetOutcomes = mutableListOf<WidgetOutcome>()
        val host = AppWidgetHost(context, LauncherWidgetHolder.APPWIDGET_HOST_ID)
        val manager = AppWidgetManager.getInstance(context)
        val insert = { item: PlannedItem, screen: Int, x: Int, y: Int, spanX: Int, spanY: Int ->
            insertItem(context, db, host, manager, item, screen, x, y, spanX, spanY)?.also { widgetOutcomes += it }
        }

        sqlDb.beginTransaction()
        try {
            // Origami: the item-count guard logs what the import replaced (its Undo copy is
            // already saved, so a replace is never refused)
            val guardBefore = HomeItemGuardDb.count(sqlDb)
            // Clear the pages (and the dock), keeping Fold's Glance widget where it is.
            val glance = GlanceWidget.COMPONENT.flattenToString()
            val removedContainers = mutableListOf<Int>()
            val containers = buildList {
                add(Favorites.CONTAINER_DESKTOP)
                if (replaceHotseat) add(Favorites.CONTAINER_HOTSEAT)
            }.joinToString(",")
            val where = "${Favorites.CONTAINER} IN ($containers) AND NOT (" +
                "${Favorites.ITEM_TYPE}=${Favorites.ITEM_TYPE_CUSTOM_APPWIDGET} AND ${Favorites.APPWIDGET_PROVIDER}=?)"
            db.query(arrayOf(BaseColumns._ID), where, arrayOf(glance), null).use { cursor ->
                while (cursor.moveToNext()) removedContainers += cursor.getInt(0)
            }
            db.delete(where, arrayOf(glance))
            // Folder and app pair contents, a level deep.
            removedContainers.chunked(CHUNK).forEach { ids ->
                db.delete("${Favorites.CONTAINER} IN (${ids.joinToString(",")})", null)
            }

            // What stays on each page (the Glance widget), plus the rows the Glance keeps free.
            val kept = mutableMapOf<Int, MutableList<IntArray>>()
            db.query(
                arrayOf(Favorites.SCREEN, Favorites.CELLX, Favorites.CELLY, Favorites.SPANX, Favorites.SPANY),
                "${Favorites.CONTAINER}=${Favorites.CONTAINER_DESKTOP}",
                null,
                null,
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    kept.getOrPut(cursor.getInt(0)) { mutableListOf() } +=
                        intArrayOf(cursor.getInt(1), cursor.getInt(2), cursor.getInt(3), cursor.getInt(4))
                }
            }
            fun occupancyFor(screen: Int) = GridOccupancy(gridX, gridY).also { grid ->
                kept[screen]?.forEach { grid.markCells(it[0], it[1], it[2], it[3], true) }
                if (GlancePlacement.reservesTopRow(context, screen)) grid.markCells(0, 0, gridX, m, true)
            }

            val overflow = mutableListOf<PlannedItem>()
            plan.pages.forEachIndexed { screen, page ->
                val grid = occupancyFor(screen)
                // If the Glance keeps row 0 free here and the page starts there, move it down a row.
                val shift = if (GlancePlacement.reservesTopRow(context, screen) &&
                    page.any { it.source.y == 0 } &&
                    page.all { it.source.y + it.source.spanY < rows }
                ) {
                    1
                } else {
                    0
                }
                page.sortedWith(compareBy<PlannedItem>({ it.source.y }, { it.source.x })).forEach { item ->
                    val spanX = item.spanXFor(columns) * m
                    val spanY = item.spanYFor(rows) * m
                    val x = item.source.x * m
                    val y = (item.source.y + shift) * m
                    val cell = when {
                        grid.isRegionVacant(x, y, spanX, spanY) -> intArrayOf(x, y)
                        else -> IntArray(2).takeIf { FineGrid.findVacantCell(grid, it, spanX, spanY, 0, m) }
                    }
                    if (cell == null) {
                        overflow += item
                    } else {
                        grid.markCells(cell[0], cell[1], spanX, spanY, true)
                        insert(item, screen, cell[0], cell[1], spanX, spanY)
                        placed++
                    }
                }
            }
            // Whatever didn't fit goes on pages after the last one.
            var screen = plan.pages.size
            var grid = occupancyFor(screen)
            for (item in overflow) {
                val spanX = item.spanXFor(columns) * m
                val spanY = item.spanYFor(rows) * m
                val cell = IntArray(2)
                if (!FineGrid.findVacantCell(grid, cell, spanX, spanY, 0, m)) {
                    screen++
                    grid = occupancyFor(screen)
                    if (!FineGrid.findVacantCell(grid, cell, spanX, spanY, 0, m)) {
                        if (item is PlannedWidget) {
                            Log.w(TAG, "No room for widget #${item.source.id} ${spanX}x$spanY")
                            widgetOutcomes += WidgetOutcome(item.source.id, -1, -1, item.provider, item.user, false, false)
                        }
                        continue
                    }
                }
                grid.markCells(cell[0], cell[1], spanX, spanY, true)
                insert(item, screen, cell[0], cell[1], spanX, spanY)
                placed++
                moved++
            }

            if (replaceHotseat) {
                val capacity = idp.numDatabaseHotseatIcons
                plan.hotseat.forEachIndexed { rank, app ->
                    if (rank >= capacity) {
                        skippedHotseat++
                        return@forEachIndexed
                    }
                    insertApp(db, app.target, Favorites.CONTAINER_HOTSEAT, rank, rank, 0, rank)
                }
            }
            HomeItemGuardDb.verify(sqlDb, "import layout", guardBefore, HomeItemGuard.Expect.Replace)
            sqlDb.setTransactionSuccessful()
        } finally {
            sqlDb.endTransaction()
        }
        return Result(placed = placed, movedToNewPage = moved, skippedHotseat = skippedHotseat, widgets = widgetOutcomes)
    }

    private fun PlannedItem.spanXFor(columns: Int) = if (this is PlannedWidget) source.spanX.coerceIn(1, columns) else 1
    private fun PlannedItem.spanYFor(rows: Int) = if (this is PlannedWidget) source.spanY.coerceIn(1, rows) else 1

    /** Writes [item]; returns the outcome for a widget, null for anything else. */
    private fun insertItem(
        context: Context,
        db: ModelDbController,
        host: AppWidgetHost,
        manager: AppWidgetManager,
        item: PlannedItem,
        screen: Int,
        x: Int,
        y: Int,
        spanX: Int,
        spanY: Int,
    ): WidgetOutcome? = when (item) {
        is PlannedShortcut -> {
            insertApp(db, item.app.target, Favorites.CONTAINER_DESKTOP, screen, x, y, 0, spanX, spanY)
            null
        }
        is PlannedFolder -> {
            val folderId = db.generateNewItemId()
            db.insert(
                ContentValues().apply {
                    put(BaseColumns._ID, folderId)
                    put(Favorites.TITLE, item.title)
                    put(Favorites.CONTAINER, Favorites.CONTAINER_DESKTOP)
                    put(Favorites.SCREEN, screen)
                    put(Favorites.CELLX, x)
                    put(Favorites.CELLY, y)
                    put(Favorites.SPANX, spanX) // Fold: DIY fine grid footprint
                    put(Favorites.SPANY, spanY)
                    put(Favorites.ITEM_TYPE, Favorites.ITEM_TYPE_FOLDER)
                    put(Favorites.RESTORED, 0)
                    put(Favorites.RANK, 0)
                    put(Favorites.PROFILE_ID, db.getSerialNumberForUser(android.os.Process.myUserHandle()))
                },
            )
            item.apps.forEachIndexed { rank, app ->
                insertApp(db, app.target, folderId, 0, rank % FOLDER_COLUMNS, rank / FOLDER_COLUMNS, rank)
            }
            null
        }
        is PlannedWidget -> insertWidget(context, db, host, manager, item, screen, x, y, spanX, spanY)
    }

    private fun insertWidget(
        context: Context,
        db: ModelDbController,
        host: AppWidgetHost,
        manager: AppWidgetManager,
        item: PlannedWidget,
        screen: Int,
        x: Int,
        y: Int,
        spanX: Int,
        spanY: Int,
    ): WidgetOutcome {
        val provider = item.provider
        val needsConfigure = LayoutImporter.needsConfigure(provider)
        val appWidgetId = runCatching { host.allocateAppWidgetId() }
            .onFailure { Log.w(TAG, "Couldn't allocate a widget id for ${provider.provider}", it) }
            .getOrDefault(-1)
        val options = runCatching {
            WidgetSizes.getWidgetSizeOptions(context, provider.provider, spanX, spanY)
        }.getOrNull()
        val bound = appWidgetId > 0 && runCatching {
            manager.bindAppWidgetIdIfAllowed(appWidgetId, item.user, provider.provider, options)
        }.onFailure { Log.w(TAG, "bindAppWidgetIdIfAllowed failed for ${provider.provider}", it) }
            .getOrDefault(false)
        val restored = when {
            bound && needsConfigure -> LauncherAppWidgetInfo.FLAG_UI_NOT_READY
            bound -> LauncherAppWidgetInfo.RESTORE_COMPLETED
            // Shown as "tap to set up", which asks for the bind permission with this id.
            appWidgetId > 0 -> LauncherAppWidgetInfo.FLAG_ID_NOT_VALID or LauncherAppWidgetInfo.FLAG_ID_ALLOCATED
            // The loader allocates an id (and tries to bind) itself.
            else -> LauncherAppWidgetInfo.FLAG_ID_NOT_VALID
        }
        val rowId = db.generateNewItemId()
        db.insert(
            ContentValues().apply {
                put(BaseColumns._ID, rowId)
                put(Favorites.CONTAINER, Favorites.CONTAINER_DESKTOP)
                put(Favorites.SCREEN, screen)
                put(Favorites.CELLX, x)
                put(Favorites.CELLY, y)
                put(Favorites.SPANX, spanX)
                put(Favorites.SPANY, spanY)
                put(Favorites.ITEM_TYPE, Favorites.ITEM_TYPE_APPWIDGET)
                put(Favorites.APPWIDGET_ID, appWidgetId)
                put(Favorites.APPWIDGET_PROVIDER, provider.provider.flattenToString())
                put(Favorites.PROFILE_ID, db.getSerialNumberForUser(item.user))
                put(Favorites.RESTORED, restored)
                put(Favorites.RANK, 0)
                put(Favorites.OPTIONS, 0)
            },
        )
        Log.i(
            TAG,
            "Widget #${item.source.id} ${provider.provider} -> row $rowId id $appWidgetId at $screen:$x,$y ${spanX}x$spanY " +
                "bound=$bound needsConfigure=$needsConfigure restored=$restored",
        )
        return WidgetOutcome(item.source.id, rowId, appWidgetId, provider, item.user, bound, needsConfigure)
    }

    private fun insertApp(
        db: ModelDbController,
        target: Target,
        container: Int,
        screen: Int,
        x: Int,
        y: Int,
        rank: Int,
        spanX: Int = 1,
        spanY: Int = 1,
    ) {
        db.insert(
            ContentValues().apply {
                put(BaseColumns._ID, db.generateNewItemId())
                put(Favorites.TITLE, target.label)
                put(Favorites.INTENT, AppInfo.makeLaunchIntent(target.component).toUri(0))
                put(Favorites.CONTAINER, container)
                put(Favorites.SCREEN, screen)
                put(Favorites.CELLX, x)
                put(Favorites.CELLY, y)
                put(Favorites.SPANX, spanX)
                put(Favorites.SPANY, spanY)
                put(Favorites.ITEM_TYPE, Favorites.ITEM_TYPE_APPLICATION)
                put(Favorites.RESTORED, 0)
                put(Favorites.RANK, rank)
                put(Favorites.PROFILE_ID, db.getSerialNumberForUser(target.user))
            },
        )
    }

    private fun saveSnapshot(context: Context, db: ModelDbController, columns: Int, rows: Int) {
        val rowsJson = JSONArray()
        db.query(null, null, null, null).use { cursor ->
            while (cursor.moveToNext()) {
                val row = JSONObject()
                for (i in 0 until cursor.columnCount) {
                    val name = cursor.getColumnName(i)
                    when (cursor.getType(i)) {
                        Cursor.FIELD_TYPE_NULL -> Unit
                        Cursor.FIELD_TYPE_INTEGER -> row.put(name, cursor.getLong(i))
                        Cursor.FIELD_TYPE_FLOAT -> row.put(name, cursor.getDouble(i))
                        Cursor.FIELD_TYPE_BLOB -> row.put(name, JSONObject().put("blob", Base64.encodeToString(cursor.getBlob(i), Base64.NO_WRAP)))
                        else -> row.put(name, cursor.getString(i))
                    }
                }
                rowsJson.put(row)
            }
        }
        val file = undoFile(context)
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        val multiplier = FineGridDb.readMultiplier(db.db) ?: 1 // Fold: the rows' DIY grid multiplier
        tmp.writeText(
            JSONObject().put(KEY_COLUMNS, columns).put(KEY_ROWS, rows).put(KEY_MULTIPLIER, multiplier)
                .put(KEY_ITEMS, rowsJson).toString(),
        )
        tmp.renameTo(file)
    }

    private fun restoreSnapshot(context: Context, db: ModelDbController, rows: JSONArray, multiplier: Int) {
        val sqlDb = db.db
        val keptWidgetIds = mutableSetOf<Int>()
        for (i in 0 until rows.length()) {
            val row = rows.getJSONObject(i)
            if (row.optInt(Favorites.ITEM_TYPE) == Favorites.ITEM_TYPE_APPWIDGET) keptWidgetIds += row.optInt(Favorites.APPWIDGET_ID)
        }
        // Widgets added by the import go away with it.
        val importedWidgetIds = mutableListOf<Int>()
        db.query(arrayOf(Favorites.APPWIDGET_ID), "${Favorites.ITEM_TYPE}=${Favorites.ITEM_TYPE_APPWIDGET}", null, null).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getInt(0)
                if (id > 0 && id !in keptWidgetIds) importedWidgetIds += id
            }
        }
        sqlDb.beginTransaction()
        try {
            val guardBefore = HomeItemGuardDb.count(sqlDb)
            db.delete(null, null)
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                val values = ContentValues()
                row.keys().forEach { key ->
                    when (val value = row.get(key)) {
                        is JSONObject -> values.put(key, Base64.decode(value.getString("blob"), Base64.NO_WRAP))
                        is Int -> values.put(key, value)
                        is Long -> values.put(key, value)
                        is Double -> values.put(key, value)
                        is Number -> values.put(key, value.toLong())
                        else -> values.put(key, value.toString())
                    }
                }
                db.insert(values)
            }
            // Fold: the restored rows use the snapshot's DIY grid; the reload converts them
            FineGridDb.writeMultiplier(sqlDb, multiplier.coerceAtLeast(1))
            // Origami: the Undo copy arrives whole or not at all (then the import stays, and so
            // does its Undo file)
            HomeItemGuardDb.verify(
                sqlDb, "undo import layout", guardBefore, HomeItemGuard.Expect.Exactly(rows.length()),
            )
            sqlDb.setTransactionSuccessful()
        } finally {
            sqlDb.endTransaction()
        }
        if (importedWidgetIds.isNotEmpty()) {
            val host = AppWidgetHost(context, LauncherWidgetHolder.APPWIDGET_HOST_ID)
            importedWidgetIds.forEach { id -> runCatching { host.deleteAppWidgetId(id) } }
        }
    }
}
