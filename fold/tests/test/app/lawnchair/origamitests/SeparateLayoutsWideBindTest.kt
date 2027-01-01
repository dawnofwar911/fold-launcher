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
import android.provider.BaseColumns
import android.util.SparseArray
import androidx.test.core.app.ApplicationProvider
import app.lawnchair.layouts.HomeLayouts
import app.lawnchair.layouts.SeparateLayouts
import app.lawnchair.layouts.WideHome
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.model.data.WorkspaceData
import com.android.launcher3.model.data.WorkspaceItemInfo
import com.android.launcher3.util.GridOccupancy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Separate layouts M2 on real launcher objects (Robolectric): a bind on the wide inner page takes
 * exactly the inner layout's items from the one model, they fit the wide grid with nothing
 * overlapping (the right half at x >= the cover's columns), the cover's bind takes only the
 * cover's, the fold's prepared set is used while the model is unchanged, and with the switch off
 * every bind is exactly today's (the whole model, the same object, no note). Also the inner table
 * on a real SQLite database: linked widget ids are kept while the other table uses them.
 *
 * The switch is forced on through SeparateLayouts.setOnForTest; the app itself still can't turn
 * it on (SeparateLayouts.AVAILABLE).
 */
@RunWith(OrigamiRobolectricRunner::class)
@Config(sdk = [36], shadows = [OrigamiShadowLauncherApps::class])
class SeparateLayoutsWideBindTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() = SeparateLayouts.setOnForTest(null)

    private fun item(id: Int, layout: Int, screen: Int, x: Int, y: Int, spanX: Int = 1, spanY: Int = 1): WorkspaceItemInfo =
        WorkspaceItemInfo().apply {
            this.id = id
            this.layout = layout
            container = Favorites.CONTAINER_DESKTOP
            screenId = screen
            cellX = x
            cellY = y
            this.spanX = spanX
            this.spanY = spanY
        }

    /** Cover 4 x 6; the inner page the same rows and 8 columns (pages 0 + 1 side by side). */
    private fun model(version: Int = 1): WorkspaceData {
        val items = SparseArray<ItemInfo>()
        listOf(
            // cover: page 0 and page 1
            item(1, HomeLayouts.COVER, 0, 0, 1),
            item(2, HomeLayouts.COVER, 0, 3, 5),
            item(3, HomeLayouts.COVER, 1, 0, 0, 4, 2),
            // inner: one wide page 0, left half (old page 0) and right half (old page 1, x + 4)
            item(11, HomeLayouts.INNER, 0, 0, 1),
            item(12, HomeLayouts.INNER, 0, 3, 5),
            item(13, HomeLayouts.INNER, 0, 4, 0, 4, 2),
            item(14, HomeLayouts.INNER, 0, 7, 5),
            item(15, HomeLayouts.INNER, 1, 2, 2, 2, 2),
        ).forEach { items.put(it.id, it) }
        return WorkspaceData.ImmutableWorkspaceData(version, 0, emptyList(), items)
    }

    @Test
    fun theStoredDefaultIsSameHomeScreen() {
        SeparateLayouts.setOnForTest(null)
        assertFalse(SeparateLayouts.isOn(context))
    }

    @Test
    fun switchOffBindsTheWholeModelAsToday() {
        SeparateLayouts.setOnForTest(false)
        val all = model()
        val (cover, coverNote) = SeparateLayouts.itemsToBind(context, all, HomeLayouts.COVER)
        val (inner, innerNote) = SeparateLayouts.itemsToBind(context, all, HomeLayouts.INNER)
        assertSame(all, cover)
        assertSame(all, inner)
        assertNull(coverNote)
        assertNull(innerNote)
        // the home grid is the cover's, the Glance keeps its paired rows as today
        assertEquals(listOf(4, 6), WideHome.homeGrid(false, 4, 6, 0, 0).toList())
        assertEquals(1, WideHome.panelCount(isTwoPanels = false, wideHome = false))
        assertEquals(2, WideHome.panelCount(isTwoPanels = true, wideHome = WideHome.isWideHome(true, false)))
    }

    @Test
    fun wideInnerPageBindsOnlyTheInnerLayoutAndItFits() {
        SeparateLayouts.setOnForTest(true)
        val all = model()
        val (inner, note) = SeparateLayouts.itemsToBind(context, all, HomeLayouts.INNER)
        assertEquals(setOf(11, 12, 13, 14, 15), inner.map { it.id }.toSet())
        assertTrue(inner.all { it.layout == HomeLayouts.INNER })
        assertTrue(note!!.startsWith("inner layout built"))

        // one panel, the wide grid: every inner item inside it, none on another
        assertTrue(WideHome.isWideHome(isTwoPanels = true, separateOn = true))
        assertEquals(1, WideHome.panelCount(isTwoPanels = true, wideHome = true))
        val grid = WideHome.homeGrid(true, 4, 6, 0, 0)
        assertEquals(listOf(8, 6), grid.toList())
        inner.groupBy { it.screenId }.forEach { (_, page) ->
            val occ = GridOccupancy(grid[0], grid[1])
            page.forEach {
                assertTrue("item ${it.id} inside the wide grid", it.cellX + it.spanX <= grid[0] && it.cellY + it.spanY <= grid[1])
                assertTrue("item ${it.id} on a free cell", occ.isRegionVacant(it.cellX, it.cellY, it.spanX, it.spanY))
                occ.markCells(it.cellX, it.cellY, it.spanX, it.spanY, true)
            }
        }
        // the right half would be off the cover's grid: why the loader checks per layout
        val coverGrid = WideHome.gridForLayout(HomeLayouts.COVER, true, 4, 6, 0, 0)
        assertFalse(inner.filter { it.id == 13 || it.id == 14 }.any { it.cellX + it.spanX <= coverGrid[0] })
    }

    @Test
    fun coverBindsOnlyTheCoverLayout() {
        SeparateLayouts.setOnForTest(true)
        val (cover, _) = SeparateLayouts.itemsToBind(context, model(), HomeLayouts.COVER)
        assertEquals(setOf(1, 2, 3), cover.map { it.id }.toSet())
    }

    @Test
    fun foldUsesThePreparedSetWhileTheModelIsUnchanged() {
        SeparateLayouts.setOnForTest(true)
        val all = model(version = 7)
        SeparateLayouts.preload(context, all, HomeLayouts.INNER)
        val (first, note) = SeparateLayouts.itemsToBind(context, all, HomeLayouts.INNER)
        assertTrue(note!!.startsWith("inner layout preloaded"))
        assertEquals(5, first.count())
        // a new load (another version) makes it stale: built again, still right
        val reloaded = model(version = 8)
        val (again, note2) = SeparateLayouts.itemsToBind(context, reloaded, HomeLayouts.INNER)
        assertTrue(note2!!.startsWith("inner layout built"))
        assertEquals(first.map { it.id }.toSet(), again.map { it.id }.toSet())
    }

    @Test
    fun linkedWidgetIdsAreKeptWhileTheOtherTableUsesThem() {
        val db = SQLiteDatabase.create(null)
        try {
            Favorites.addTableToDb(db, 0L, true, HomeLayouts.COVER_TABLE)
            assertFalse(SeparateLayouts.innerTableExists(db))
            // no inner table: Launcher3's own behaviour, the id may go
            fun widget(table: String, id: Int, widgetId: Int) {
                db.insert(table, null, ContentValues().apply {
                    put(BaseColumns._ID, id)
                    put(Favorites.CONTAINER, Favorites.CONTAINER_DESKTOP)
                    put(Favorites.ITEM_TYPE, Favorites.ITEM_TYPE_APPWIDGET)
                    put(Favorites.APPWIDGET_ID, widgetId)
                    put(Favorites.SCREEN, 0)
                    put(Favorites.CELLX, 0)
                    put(Favorites.CELLY, 0)
                    put(Favorites.SPANX, 2)
                    put(Favorites.SPANY, 2)
                })
            }
            widget(HomeLayouts.COVER_TABLE, 1, 70)
            assertTrue(SeparateLayouts.mayDeleteHostId(db, 70, HomeLayouts.COVER_TABLE, 1))

            SeparateLayouts.createInnerTable(db, 0L)
            assertTrue(SeparateLayouts.innerTableExists(db))
            widget(HomeLayouts.INNER_TABLE, 11, 70) // linked: the same widget on both screens
            widget(HomeLayouts.INNER_TABLE, 12, 71) // inner only
            assertFalse(SeparateLayouts.mayDeleteHostId(db, 70, HomeLayouts.COVER_TABLE, 1))
            assertFalse(SeparateLayouts.mayDeleteHostId(db, 70, HomeLayouts.INNER_TABLE, 11))
            assertTrue(SeparateLayouts.mayDeleteHostId(db, 71, HomeLayouts.INNER_TABLE, 12))
            assertEquals(listOf(70, 71), SeparateLayouts.widgetIdsIn(db, HomeLayouts.INNER_TABLE).sorted())
        } finally {
            db.close()
        }
    }
}
