/*
 * Copyright (C) 2027 dawnofwar911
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

package app.lawnchair.backup.preview

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.util.Log
import android.util.Xml
import app.lawnchair.LawnchairProto.BackupInfo
import app.lawnchair.backup.LawnchairBackup
import app.lawnchair.backup.layoutimport.LayoutImporter
import app.lawnchair.diy.FineGridDb
import app.lawnchair.diy.FoldLayoutBackup
import app.lawnchair.layouts.HomeLayouts
import app.lawnchair.layouts.SeparateLayouts
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.preferences.scope.ScreenPairs
import app.lawnchair.smartspace.glance.GlanceResizeBackup
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.util.Executors.MODEL_EXECUTOR
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.xmlpull.v1.XmlPullParser

/**
 * Origami: where each backup and restore preview gets its rows. Every one reads the layout that
 * would be on home afterwards (the backup's database, the copy an Undo puts back, the Nova file,
 * the layout file's plan) or, for Create backup, the home being saved. Returns null when the rows
 * can't be read; the preview then draws the two empty screens.
 *
 * Separate layouts (M3): [separateInner] gives the inner screen its own home when the layout had
 * separate home screens on (a backup: its own switch and inner grid; the live home:
 * [SeparateLayouts.isOn]). Otherwise the inner screen draws the shared rows as its pair of pages.
 * Sources that put back only the cover's table (Glance-resize and DIY copies, Import layout and
 * its Undo) leave the inner home as it is, so with separate on they show the live inner home.
 */
object HomePreviewSources {

    private const val TAG = "FoldBackupPreview"
    private const val PREFS_XML = "com.android.launcher3.prefs.xml"
    private const val NOVA_DB = "nova.db"
    private const val NOVA_XML = "nova.xml"

    private val modelDispatcher by lazy { MODEL_EXECUTOR.asCoroutineDispatcher() }

    // ---- Sources ----

    /** The home inside a backup file ([backup] has read its info). */
    suspend fun fromBackup(context: Context, backup: LawnchairBackup): HomePreview? = withContext(Dispatchers.IO) {
        val dir = tempDir(context)
        try {
            val names = backup.extract(setOf(LawnchairBackup.LAUNCHER_DB_FILE_NAME, PREFS_XML, SeparatePreviewSpec.PREFS_XML), dir)
            if (LawnchairBackup.LAUNCHER_DB_FILE_NAME !in names) return@withContext null
            val prefs = File(dir, PREFS_XML).takeIf { it.exists() }?.let { readPrefsXml(it) }.orEmpty()
            // Separate layouts: the backup's own switch and inner grid (none before separate layouts)
            val separate = File(dir, SeparatePreviewSpec.PREFS_XML).takeIf { it.exists() }?.let { readPrefsXml(it) }.orEmpty()
            SQLiteDatabase.openDatabase(File(dir, LawnchairBackup.LAUNCHER_DB_FILE_NAME).path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                val blobs = HashMap<String, ByteArray>()
                val rows = readRows(db, Favorites.TABLE_NAME, blobs)
                val grid = backupGrid(backup.info, prefs, FineGridDb.readMultiplier(db) ?: 1)
                HomePreviewBuilder.build(rows, grid, separateInner(db, separate, grid, blobs), blobs).also { log("backup", it) }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "home preview: backup not read", t)
            null
        } finally {
            dir.deleteRecursively()
        }
    }

    /** The home as it is now (Create backup). */
    suspend fun current(context: Context): HomePreview? = fromLiveTable(context, Favorites.TABLE_NAME) { db -> FineGridDb.readMultiplier(db) ?: 1 }

    /** The copy "Restore home from before the Glance resize" puts back. */
    suspend fun glanceResizeCopy(context: Context): HomePreview? =
        fromLiveTable(context, GlanceResizeBackup.TABLE) { GlanceResizeBackup.multiplier(context) }

    /** The copy "Restore layout from before DIY" puts back. */
    suspend fun diyCopy(context: Context): HomePreview? =
        fromLiveTable(context, FoldLayoutBackup.TABLE) { db -> FoldLayoutBackup.backupMultiplier(db) ?: 1 }

    /** The home "Undo import" (the layout file's home-only snapshot) puts back. */
    suspend fun layoutImportUndo(context: Context): HomePreview? = withContext(Dispatchers.IO) {
        try {
            val snapshot = LayoutImporter.undoSnapshot(context) ?: return@withContext null
            val idp = LauncherAppState.getIDP(context)
            val docks = liveDocks(context)
            val grid = PreviewGrid(
                columns = snapshot.optInt(LayoutImporter.UNDO_KEY_COLUMNS, idp.logicalColumns),
                rows = snapshot.optInt(LayoutImporter.UNDO_KEY_ROWS, idp.logicalRows),
                coverDock = docks.cover,
                innerDock = docks.inner,
                multiplier = snapshot.optInt(LayoutImporter.UNDO_KEY_MULTIPLIER, 1),
            )
            // The Undo puts back the cover's table only; the inner home stays as it is
            val blobs = HashMap<String, ByteArray>()
            val inner = withContext(modelDispatcher) { liveSeparateInner(context, blobs) }
            HomePreviewBuilder.build(rowsFromJson(snapshot.optJSONArray(LayoutImporter.UNDO_KEY_ITEMS) ?: JSONArray()), grid, inner, blobs)
                .also { log("layout import undo", it) }
        } catch (t: Throwable) {
            Log.w(TAG, "home preview: import undo copy not read", t)
            null
        }
    }

    /** The home a Nova Launcher backup would give, at its own grid ([columns] x [rows], [dock]). */
    suspend fun fromNova(context: Context, uri: Uri, columns: Int?, rows: Int?, dock: Int?): HomePreview? = withContext(Dispatchers.IO) {
        val dir = tempDir(context)
        try {
            LawnchairBackup.extractZip(context, uri, setOf(NOVA_DB, NOVA_XML), dir)
            val file = File(dir, NOVA_DB).takeIf { it.exists() } ?: return@withContext null
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                val blobs = HashMap<String, ByteArray>()
                val list = readRows(db, "favorites", blobs, nova = true)
                val idp = LauncherAppState.getIDP(context)
                val docks = liveDocks(context)
                val d = dock?.takeIf { it > 0 }
                val grid = PreviewGrid(
                    columns = columns?.takeIf { it > 0 } ?: idp.logicalColumns,
                    rows = rows?.takeIf { it > 0 } ?: idp.logicalRows,
                    coverDock = d ?: docks.cover,
                    innerDock = d ?: docks.inner,
                )
                HomePreviewBuilder.build(list, grid, blobs = blobs).also { log("nova", it) }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "home preview: Nova backup not read", t)
            null
        } finally {
            dir.deleteRecursively()
        }
    }

    /**
     * The home a layout file's [plan] would give, both screens. Import layout writes the cover's
     * table (the shared home); with separate home screens on, the inner home stays as it is, so
     * the inner screen shows the live inner home (M3 has no per-screen import target yet).
     */
    suspend fun forLayoutPlan(context: Context, plan: LayoutImporter.Plan): HomePreview? {
        val blobs = HashMap<String, ByteArray>()
        val inner = withContext(modelDispatcher) {
            runCatching { liveSeparateInner(context, blobs) }
                .onFailure { Log.w(TAG, "home preview: inner home not read", it) }
                .getOrNull()
        }
        return runCatching { fromLayoutPlan(context, plan, inner, blobs) }
            .onFailure { Log.w(TAG, "home preview: layout file not drawn", it) }
            .getOrNull()
    }

    /** The home a layout file's [plan] would give (before it is applied); [inner] see [forLayoutPlan]. */
    fun fromLayoutPlan(
        context: Context,
        plan: LayoutImporter.Plan,
        inner: PreviewInner? = null,
        blobs: Map<String, ByteArray> = emptyMap(),
    ): HomePreview {
        val rows = ArrayList<PreviewRow>()
        var nextId = 1
        plan.pages.forEachIndexed { page, items ->
            items.forEach { planned ->
                val s = planned.source
                val id = nextId++
                when (planned) {
                    is LayoutImporter.PlannedShortcut -> rows += PreviewRow(
                        id, HomePreviewBuilder.CONTAINER_DESKTOP, Favorites.ITEM_TYPE_APPLICATION, page,
                        s.x, s.y, 1, 1, 0, HomePreviewKeys.component(planned.app.target.component.flattenToString()),
                    )
                    is LayoutImporter.PlannedFolder -> {
                        rows += PreviewRow(id, HomePreviewBuilder.CONTAINER_DESKTOP, Favorites.ITEM_TYPE_FOLDER, page, s.x, s.y, 1, 1, 0, null)
                        planned.apps.forEachIndexed { rank, app ->
                            rows += PreviewRow(nextId++, id, Favorites.ITEM_TYPE_APPLICATION, 0, 0, 0, 1, 1, rank, HomePreviewKeys.component(app.target.component.flattenToString()))
                        }
                    }
                    is LayoutImporter.PlannedWidget -> rows += PreviewRow(
                        id, HomePreviewBuilder.CONTAINER_DESKTOP, Favorites.ITEM_TYPE_APPWIDGET, page,
                        s.x, s.y, s.spanX, s.spanY, 0, HomePreviewKeys.pkg(planned.provider.provider.packageName),
                    )
                }
            }
        }
        plan.hotseat.forEachIndexed { rank, app ->
            rows += PreviewRow(nextId++, HomePreviewBuilder.CONTAINER_HOTSEAT, Favorites.ITEM_TYPE_APPLICATION, rank, rank, 0, 1, 1, rank, HomePreviewKeys.component(app.target.component.flattenToString()))
        }
        val docks = liveDocks(context)
        val grid = PreviewGrid(plan.columns, plan.rows, docks.cover, docks.inner)
        return HomePreviewBuilder.build(rows, grid, inner, blobs).also { log("layout file", it) }
    }

    /**
     * Home screen › Foldable screens: the cover as it is and the inner screen as "Copy cover home to
     * inner screen" ([copy]) or a fresh start would leave it, on the default wide inner grid.
     */
    suspend fun innerAfter(context: Context, copy: Boolean): HomePreview? = withContext(modelDispatcher) {
        try {
            val db = LauncherAppState.getInstance(context).model.modelDbController.db
            val blobs = HashMap<String, ByteArray>()
            val rows = readRows(db, Favorites.TABLE_NAME, blobs)
            val idp = LauncherAppState.getIDP(context)
            val m = (FineGridDb.readMultiplier(db) ?: 1).coerceAtLeast(1)
            val docks = liveDocks(context)
            val grid = PreviewGrid(idp.logicalColumns, idp.logicalRows, docks.cover, docks.inner, m)
            val inner = PreviewInner(
                SeparatePreviewSpec.innerAfter(rows, copy, idp.numColumns),
                app.lawnchair.layouts.WideHome.innerColumns(idp.logicalColumns, 0),
                app.lawnchair.layouts.WideHome.innerRows(idp.logicalRows, 0),
                m,
            )
            HomePreviewBuilder.build(rows, grid, inner, blobs).also { log(if (copy) "inner copy" else "inner fresh", it) }
        } catch (t: Throwable) {
            Log.w(TAG, "home preview: inner ${if (copy) "copy" else "fresh start"} not drawn", t)
            null
        }
    }

    // ---- Separate layouts hook ----

    /**
     * The separate inner home in a backup's layout database, or null to draw the shared rows on
     * the inner screen: the `favorites_inner` rows ([HomeLayouts.INNER_TABLE]) on the inner grid
     * when the backup had separate home screens on ([separate]: its separate-layouts settings,
     * empty for a backup from before separate layouts). [grid] is the cover's.
     */
    fun separateInner(db: SQLiteDatabase, separate: Map<String, String>, grid: PreviewGrid, blobs: MutableMap<String, ByteArray>): PreviewInner? {
        val size = SeparatePreviewSpec.innerGridFromPrefs(separate, tableExists(db, HomeLayouts.INNER_TABLE), grid.columns, grid.rows)
            ?: return null
        return PreviewInner(readRows(db, HomeLayouts.INNER_TABLE, blobs), size[0], size[1], grid.multiplier)
    }

    /**
     * The live inner home (model thread), or null while "Same home screen on both screens" is on:
     * [SeparateLayouts.isOn] and the stored inner grid (as SeparateLayouts.homeGrid reads it).
     */
    private fun liveSeparateInner(context: Context, blobs: MutableMap<String, ByteArray>): PreviewInner? {
        if (!SeparateLayouts.isOn(context)) return null
        val db = LauncherAppState.getInstance(context).model.modelDbController.db
        val idp = LauncherAppState.getIDP(context)
        val p = SeparateLayouts.prefs(context)
        val size = SeparatePreviewSpec.innerGrid(
            separateOn = true,
            innerTableExists = SeparateLayouts.innerTableExists(db),
            coverColumns = idp.logicalColumns,
            coverRows = idp.logicalRows,
            storedInnerColumns = p.getInt(SeparateLayouts.KEY_INNER_COLUMNS, 0),
            storedInnerRows = p.getInt(SeparateLayouts.KEY_INNER_ROWS, 0),
        ) ?: return null
        val m = (FineGridDb.readMultiplier(db) ?: 1).coerceAtLeast(1)
        return PreviewInner(readRows(db, HomeLayouts.INNER_TABLE, blobs), size[0], size[1], m)
    }

    // ---- Reading ----

    private suspend fun fromLiveTable(context: Context, table: String, multiplier: (SQLiteDatabase) -> Int): HomePreview? =
        withContext(modelDispatcher) {
            try {
                val db = LauncherAppState.getInstance(context).model.modelDbController.db
                if (!tableExists(db, table)) return@withContext null
                val blobs = HashMap<String, ByteArray>()
                val rows = readRows(db, table, blobs)
                val idp = LauncherAppState.getIDP(context)
                val docks = liveDocks(context)
                val grid = PreviewGrid(idp.logicalColumns, idp.logicalRows, docks.cover, docks.inner, multiplier(db).coerceAtLeast(1))
                // Create backup: the live inner home. Glance-resize / DIY copies put back the
                // cover's table only (they hold no inner rows), so the inner home stays as it is.
                val inner = liveSeparateInner(context, blobs)
                HomePreviewBuilder.build(rows, grid, inner, blobs).also { log(table, it) }
            } catch (t: Throwable) {
                Log.w(TAG, "home preview: $table not read", t)
                null
            }
        }

    private fun liveDocks(context: Context): ScreenPairs.Counts {
        val prefs = PreferenceManager.getInstance(context)
        val separate = runCatching { prefs.sp.getBoolean(ScreenScope.KEY_ENABLED, false) }.getOrDefault(false)
        val cover = runCatching { prefs.hotseatColumns.get() }.getOrDefault(LauncherAppState.getIDP(context).numDatabaseHotseatIcons)
        val inner = runCatching { prefs.hotseatColumnsUnfolded.get() }.getOrDefault(cover)
        val same = runCatching { prefs.foldDockIconsSame.get() }.getOrDefault(-1)
        return ScreenPairs.dockIcons(separate, cover, inner, same)
    }

    /** The grid a backup's rows were written for: its grid state, its dock settings. */
    @JvmStatic
    fun backupGrid(info: BackupInfo, prefs: Map<String, String>, multiplier: Int): PreviewGrid {
        val dims = info.gridState.gridSize.orEmpty().split(',').mapNotNull { it.trim().toIntOrNull() }
        val columns = dims.getOrNull(0)?.takeIf { it > 0 } ?: prefs["pref_workspaceColumns"]?.toIntOrNull() ?: 5
        val rows = dims.getOrNull(1)?.takeIf { it > 0 } ?: prefs["pref_workspaceRows"]?.toIntOrNull() ?: 6
        val dbDock = info.gridState.hotseatCount.takeIf { it > 0 } ?: 5
        val separate = prefs[ScreenScope.KEY_ENABLED] == "true"
        val cover = prefs[ScreenPairs.DOCK.cover]?.toIntOrNull() ?: dbDock
        val inner = prefs[ScreenPairs.DOCK.inner]?.toIntOrNull() ?: dbDock
        val same = prefs[ScreenPairs.DOCK.same]?.toIntOrNull() ?: -1
        val docks = ScreenPairs.dockIcons(separate, cover, inner, same)
        return PreviewGrid(columns, rows, docks.cover, docks.inner, multiplier.coerceAtLeast(1))
    }

    /** A layout table's rows; [nova]: a Nova Launcher database (its dock place is cellX). */
    @JvmStatic
    fun readRows(db: SQLiteDatabase, table: String, blobs: MutableMap<String, ByteArray>, nova: Boolean = false): List<PreviewRow> {
        val out = ArrayList<PreviewRow>()
        db.rawQuery("SELECT * FROM \"$table\"", null).use { c ->
            val col = Columns(c)
            while (c.moveToNext()) {
                val type = col.int(c, Favorites.ITEM_TYPE) ?: continue
                if (type < 0) continue
                val id = col.int(c, "_id") ?: continue
                val container = col.int(c, Favorites.CONTAINER) ?: continue
                val cellX = col.int(c, Favorites.CELLX) ?: 0
                val screen = if (nova && container == HomePreviewBuilder.CONTAINER_HOTSEAT) cellX else col.int(c, Favorites.SCREEN) ?: 0
                val key = when (HomePreviewBuilder.kindOf(type)) {
                    PreviewKind.APP -> {
                        val blob = col.blob(c, Favorites.ICON)
                        val fromIntent = HomePreviewKeys.ofIntentUri(col.string(c, Favorites.INTENT))
                        if (fromIntent == null && blob != null && blob.isNotEmpty()) {
                            (HomePreviewKeys.BLOB + "$table/$id").also { blobs[it] = blob }
                        } else {
                            fromIntent
                        }
                    }
                    PreviewKind.WIDGET -> HomePreviewKeys.ofProvider(col.string(c, Favorites.APPWIDGET_PROVIDER))
                    PreviewKind.FOLDER -> null
                }
                out += PreviewRow(
                    id = id,
                    container = container,
                    itemType = type,
                    screen = screen,
                    cellX = cellX,
                    cellY = col.int(c, Favorites.CELLY) ?: 0,
                    spanX = col.int(c, Favorites.SPANX) ?: 1,
                    spanY = col.int(c, Favorites.SPANY) ?: 1,
                    rank = col.int(c, Favorites.RANK) ?: 0,
                    iconKey = key,
                )
            }
        }
        return out
    }

    /** Rows saved as JSON objects of column values (Import layout's Undo copy). */
    @JvmStatic
    fun rowsFromJson(items: JSONArray): List<PreviewRow> {
        val out = ArrayList<PreviewRow>()
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            val type = o.optInt(Favorites.ITEM_TYPE, -1)
            if (type < 0 || !o.has("_id") || !o.has(Favorites.CONTAINER)) continue
            val key = when (HomePreviewBuilder.kindOf(type)) {
                PreviewKind.APP -> HomePreviewKeys.ofIntentUri(o.optString(Favorites.INTENT, "").takeIf { it.isNotEmpty() })
                PreviewKind.WIDGET -> HomePreviewKeys.ofProvider(o.optString(Favorites.APPWIDGET_PROVIDER, "").takeIf { it.isNotEmpty() })
                PreviewKind.FOLDER -> null
            }
            out += PreviewRow(
                id = o.optInt("_id"),
                container = o.optInt(Favorites.CONTAINER),
                itemType = type,
                screen = o.optInt(Favorites.SCREEN),
                cellX = o.optInt(Favorites.CELLX),
                cellY = o.optInt(Favorites.CELLY),
                spanX = o.optInt(Favorites.SPANX, 1),
                spanY = o.optInt(Favorites.SPANY, 1),
                rank = o.optInt(Favorites.RANK),
                iconKey = key,
            )
        }
        return out
    }

    /** A SharedPreferences file's top-level values as written (attribute or text), by key. */
    @JvmStatic
    fun readPrefsXml(file: File): Map<String, String> = runCatching {
        val out = HashMap<String, String>()
        file.inputStream().use { input ->
            val reader = Xml.newPullParser()
            reader.setInput(input, null)
            while (reader.next() != XmlPullParser.END_DOCUMENT) {
                if (reader.eventType != XmlPullParser.START_TAG || reader.depth != 2) continue
                val name = reader.getAttributeValue(null, "name") ?: continue
                val value = reader.getAttributeValue(null, "value")
                    ?: if (reader.next() == XmlPullParser.TEXT) reader.text else null
                if (value != null) out[name] = value
            }
        }
        out
    }.getOrElse {
        Log.w(TAG, "home preview: settings in the backup not read", it)
        emptyMap()
    }

    private fun tableExists(db: SQLiteDatabase, table: String): Boolean =
        db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name=?", arrayOf(table)).use { it.moveToFirst() }

    private fun tempDir(context: Context) = File(context.cacheDir, "home_preview_${UUID.randomUUID()}").apply { mkdirs() }

    private fun log(what: String, preview: HomePreview) {
        val c = preview.cover
        val i = preview.inner
        Log.i(
            TAG,
            "home preview: $what cover ${c.columns}x${c.rows} ${c.panels.sumOf { it.size }} items dock ${c.dock.count { it != null }}/${c.dock.size} pages ${c.pageCount}; " +
                "inner ${i.columns}x${i.rows} x${i.panels.size} ${i.panels.sumOf { it.size }} items dock ${i.dock.count { it != null }}/${i.dock.size} pages ${i.pageCount}",
        )
    }

    /** Column lookups that tolerate a table without some columns (older or other launchers). */
    private class Columns(c: Cursor) {
        private val index = (0 until c.columnCount).associateBy { c.getColumnName(it) }

        fun int(c: Cursor, name: String): Int? = index[name]?.takeIf { !c.isNull(it) }?.let {
            if (c.getType(it) == Cursor.FIELD_TYPE_FLOAT) c.getDouble(it).toInt() else c.getLong(it).toInt()
        }

        fun string(c: Cursor, name: String): String? = index[name]?.takeIf { !c.isNull(it) }?.let { c.getString(it) }

        fun blob(c: Cursor, name: String): ByteArray? = index[name]?.takeIf { !c.isNull(it) && c.getType(it) == Cursor.FIELD_TYPE_BLOB }?.let { c.getBlob(it) }
    }
}
