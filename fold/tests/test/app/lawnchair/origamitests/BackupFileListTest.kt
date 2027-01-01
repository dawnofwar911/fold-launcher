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

package app.lawnchair.origamitests

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import app.lawnchair.backup.LawnchairBackup
import app.lawnchair.backup.RestoreLogic
import app.lawnchair.backup.preview.HomePreviewBuilder
import app.lawnchair.backup.preview.HomePreviewSources
import app.lawnchair.backup.preview.PreviewGrid
import app.lawnchair.backup.preview.SeparatePreviewSpec
import app.lawnchair.layouts.HomeLayouts
import app.lawnchair.layouts.SeparateLayouts
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Backups carry the separate-layouts switch (M3): the backup file list has
 * shared_prefs/origami_separate_layouts.xml next to the launcher's own files, a restore of a
 * backup from before separate layouts writes the switch off (same home screen on both screens),
 * and the restore preview reads the backup's inner home only when that backup had it on.
 */
@RunWith(OrigamiRobolectricRunner::class)
@Config(sdk = [36], shadows = [OrigamiShadowLauncherApps::class])
class BackupFileListTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun backupFileListHasTheSeparateLayoutsFile() {
        val files = LawnchairBackup.getFiles(context, forRestore = true)
        val file = files[LawnchairBackup.SEPARATE_LAYOUTS_FILE_NAME]
        assertNotNull(file)
        assertEquals("origami_separate_layouts.xml", LawnchairBackup.SEPARATE_LAYOUTS_FILE_NAME)
        assertTrue(file!!.path.endsWith("shared_prefs/" + SeparateLayouts.PREFS + ".xml"))
        // Everything that was backed up before still is
        listOf(
            LawnchairBackup.LAUNCHER_DB_FILE_NAME,
            "com.android.launcher3.prefs.xml",
            "preferences",
            "preferences.preferences_pb",
            "fold_diy_mode.xml",
            "fold_glance_placement.xml",
        ).forEach { assertTrue("missing $it", it in files.keys) }
    }

    @Test fun restoreWritesTheSwitchOffOnlyForALayoutFromBeforeSeparateLayouts() {
        assertTrue(RestoreLogic.separateLayoutsOffForRestore(stagedSeparateFile = false, stagedLauncherDb = true))
        assertFalse(RestoreLogic.separateLayoutsOffForRestore(stagedSeparateFile = true, stagedLauncherDb = true))
        // No layout in the restore (wallpaper only): this phone's switch stays
        assertFalse(RestoreLogic.separateLayoutsOffForRestore(stagedSeparateFile = false, stagedLauncherDb = false))
    }

    @Test fun switchOffKeepsTheInnerGrid() {
        val dir = File(context.cacheDir, "sl_off").apply { deleteRecursively(); mkdirs() }
        val current = File(dir, "current.xml")
        current.writeText(
            """<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <boolean name="separate_layouts_on" value="true" />
    <int name="inner_columns" value="12" />
    <int name="inner_rows" value="8" />
</map>
""",
        )
        val out = File(dir, "out.xml")
        LawnchairBackup.separateLayoutsOff(current, out)
        val values = HomePreviewSources.readPrefsXml(out)
        assertEquals("false", values[SeparateLayouts.KEY_ON])
        assertEquals("12", values[SeparateLayouts.KEY_INNER_COLUMNS])
        assertEquals("8", values[SeparateLayouts.KEY_INNER_ROWS])

        // No file on the phone yet: just the switch, off
        val fresh = File(dir, "fresh.xml")
        LawnchairBackup.separateLayoutsOff(null, fresh)
        assertEquals(mapOf(SeparateLayouts.KEY_ON to "false"), HomePreviewSources.readPrefsXml(fresh))
        dir.deleteRecursively()
    }

    private fun layoutDb(withInner: Boolean): SQLiteDatabase {
        val db = SQLiteDatabase.create(null)
        val tables = if (withInner) listOf("favorites", HomeLayouts.INNER_TABLE) else listOf("favorites")
        tables.forEach {
            db.execSQL(
                "CREATE TABLE $it (_id INTEGER PRIMARY KEY, container INTEGER, itemType INTEGER, screen INTEGER, " +
                    "cellX INTEGER, cellY INTEGER, spanX INTEGER, spanY INTEGER, rank INTEGER, intent TEXT, appWidgetProvider TEXT, icon BLOB)",
            )
        }
        fun add(table: String, id: Int, x: Int, pkg: String) = db.insert(
            table,
            null,
            ContentValues().apply {
                put("_id", id)
                put("container", HomePreviewBuilder.CONTAINER_DESKTOP)
                put("itemType", 0)
                put("screen", 0)
                put("cellX", x)
                put("cellY", 1)
                put("spanX", 1)
                put("spanY", 1)
                put("rank", 0)
                put("intent", "#Intent;component=$pkg/$pkg.Main;end")
            },
        )
        add("favorites", 1, 0, "com.cover")
        if (withInner) {
            add(HomeLayouts.INNER_TABLE, 2, 0, "com.left")
            add(HomeLayouts.INNER_TABLE, 3, 8, "com.right")
        }
        return db
    }

    private val grid = PreviewGrid(columns = 5, rows = 7, coverDock = 5, innerDock = 6)

    @Test fun backupPreviewReadsTheInnerTableWhenSeparateWasOn() {
        layoutDb(withInner = true).use { db ->
            val on = mapOf(SeparatePreviewSpec.KEY_ON to "true")
            val inner = HomePreviewSources.separateInner(db, on, grid, HashMap())
            assertNotNull(inner)
            assertEquals(10, inner!!.columns)
            assertEquals(7, inner.gridRows)
            assertEquals(2, inner.rows.size)
            val preview = HomePreviewBuilder.build(HomePreviewSources.readRows(db, "favorites", HashMap()), grid, inner)
            assertEquals(1, preview.cover.panels[0].size)
            assertEquals(2, preview.inner.panels[0].size)
            assertEquals(1, preview.inner.panels.size)
            // Switched off in that backup (inner table kept): the shared pair
            assertNull(HomePreviewSources.separateInner(db, mapOf(SeparatePreviewSpec.KEY_ON to "false"), grid, HashMap()))
        }
    }

    @Test fun backupFromBeforeSeparateLayoutsHasNoInnerHome() {
        layoutDb(withInner = false).use { db ->
            assertNull(HomePreviewSources.separateInner(db, emptyMap(), grid, HashMap()))
            // Even if a switch said on, no inner table means nothing separate to show
            assertNull(HomePreviewSources.separateInner(db, mapOf(SeparatePreviewSpec.KEY_ON to "true"), grid, HashMap()))
        }
    }
}
