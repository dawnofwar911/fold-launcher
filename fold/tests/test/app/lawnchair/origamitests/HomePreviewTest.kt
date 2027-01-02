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

import app.lawnchair.backup.RestoreLogic
import app.lawnchair.backup.preview.HomePreviewBuilder
import app.lawnchair.backup.preview.HomePreviewKeys
import app.lawnchair.backup.preview.PreviewGrid
import app.lawnchair.backup.preview.PreviewInner
import app.lawnchair.backup.preview.PreviewKind
import app.lawnchair.backup.preview.PreviewRow
import app.lawnchair.backup.preview.SeparatePreviewSpec
import app.lawnchair.layouts.SeparateLayouts
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Backup and restore previews: a layout's rows drawn on the cover and the inner screen. */
class HomePreviewTest {

    private val desktop = HomePreviewBuilder.CONTAINER_DESKTOP
    private val dock = HomePreviewBuilder.CONTAINER_HOTSEAT

    private fun row(id: Int, container: Int, type: Int, screen: Int, x: Int = 0, y: Int = 0, w: Int = 1, h: Int = 1, rank: Int = 0, key: String? = "p:app$id") =
        PreviewRow(id, container, type, screen, x, y, w, h, rank, key)

    private val rows = listOf(
        row(1, desktop, 0, 0, x = 1, y = 2),
        row(2, desktop, 4, 0, x = 0, y = 0, w = 4, h = 2, key = "p:widget"),
        row(3, desktop, 2, 1, x = 3, y = 4, key = null),
        row(4, 3, 0, 0, rank = 1),
        row(5, 3, 0, 0, rank = 0),
        row(6, desktop, 0, 2),
        row(7, dock, 0, 0),
        row(8, dock, 0, 5),
        row(9, dock, 4, 1, key = "p:dockwidget"),
    )
    private val grid = PreviewGrid(columns = 5, rows = 7, coverDock = 5, innerDock = 6)

    @Test fun coverShowsTheFirstPageInnerThePairOfPages() {
        val preview = HomePreviewBuilder.build(rows, grid)
        assertEquals(1, preview.cover.panels.size)
        assertEquals(2, preview.cover.panels[0].size) // page 0: app + widget
        assertEquals(2, preview.inner.panels.size) // pages 0 and 1 side by side
        assertEquals(1, preview.inner.panels[1].size) // the folder on page 1
        assertEquals(3, preview.cover.pageCount) // pages 0, 1, 2
        assertEquals(2, preview.inner.pageCount) // pairs (0,1) and (2,3)
        assertEquals(5, preview.cover.columns)
        assertEquals(5, preview.inner.columns) // shared layout: each page at the same grid
    }

    @Test fun dockPlacesFollowEachScreen() {
        val preview = HomePreviewBuilder.build(rows, grid)
        assertEquals(5, preview.cover.dock.size)
        assertEquals(6, preview.inner.dock.size)
        assertNull(preview.cover.dock.getOrNull(5)) // rank 5 only on the inner screen
        assertEquals("p:app8", preview.inner.dock[5]?.iconKey)
        assertNull(preview.inner.dock[1]) // a widget never draws in the dock
    }

    @Test fun foldersShowTheirFirstAppsInOrderWidgetsTheirSpan() {
        val page1 = HomePreviewBuilder.build(rows, grid).inner.panels[1]
        val folder = page1.single()
        assertEquals(PreviewKind.FOLDER, folder.kind)
        assertEquals(listOf("p:app5", "p:app4"), folder.folderKeys)
        val widget = HomePreviewBuilder.build(rows, grid).cover.panels[0].first { it.kind == PreviewKind.WIDGET }
        assertEquals(4f, widget.spanX)
        assertEquals(2f, widget.spanY)
    }

    @Test fun fineGridSubCellsAreDividedOut() {
        val fine = listOf(row(1, desktop, 0, 0, x = 6, y = 9, w = 3, h = 3), row(2, desktop, 4, 0, x = 0, y = 0, w = 12, h = 6))
        val screen = HomePreviewBuilder.build(fine, grid.copy(multiplier = 3)).cover
        val app = screen.panels[0].first { it.kind == PreviewKind.APP }
        assertEquals(2f, app.x)
        assertEquals(3f, app.y)
        assertEquals(1f, app.spanX)
        val widget = screen.panels[0].first { it.kind == PreviewKind.WIDGET }
        assertEquals(4f, widget.spanX)
        assertEquals(2f, widget.spanY)
    }

    @Test fun itemsOffTheGridAreLeftOutAndSpansClipped() {
        val odd = listOf(row(1, desktop, 0, 0, x = 9, y = 0), row(2, desktop, 4, 0, x = 3, y = 5, w = 4, h = 4))
        val items = HomePreviewBuilder.build(odd, grid).cover.panels[0]
        assertEquals(1, items.size)
        assertEquals(2f, items[0].spanX)
        assertEquals(2f, items[0].spanY)
    }

    @Test fun noFirstPageStartsAtTheLowestPage() {
        val later = listOf(row(1, desktop, 0, 3))
        val preview = HomePreviewBuilder.build(later, grid)
        assertEquals(1, preview.cover.panels[0].size)
        // Inner pairs start on an even page: 2 and 3
        assertEquals(0, preview.inner.panels[0].size)
        assertEquals(1, preview.inner.panels[1].size)
    }

    @Test fun separateInnerUsesItsOwnRowsAndGrid() {
        val inner = PreviewInner(listOf(row(20, desktop, 0, 0, x = 8, y = 1)), columns = 10, gridRows = 7)
        val preview = HomePreviewBuilder.build(rows, grid, inner)
        assertEquals(1, preview.inner.panels.size)
        assertEquals(10, preview.inner.columns)
        assertEquals(8f, preview.inner.panels[0].single().x)
        assertEquals(2, preview.cover.panels[0].size) // the cover keeps the cover rows
    }

    @Test fun innerAfterCopyPutsThePairsOnTheWidePage() {
        val inner = SeparatePreviewSpec.innerAfter(rows, copy = true, coverColumns = 5)
        assertEquals(rows.size, inner.size)
        val folder = inner.single { it.itemType == 2 }
        assertEquals(0, folder.screen) // cover page 1 -> right half of inner page 0
        assertEquals(8, folder.cellX)
        assertEquals(1, inner.single { it.iconKey == "p:app6" }.screen) // cover page 2 -> inner page 1
        assertEquals(2, inner.count { it.container == folder.id }) // the folder's apps follow it
        assertTrue(inner.all { it.id > rows.maxOf { r -> r.id } })
        val preview = HomePreviewBuilder.build(rows, grid, PreviewInner(inner, columns = 10, gridRows = 7))
        assertEquals(3, preview.inner.panels[0].size) // app, widget and the folder on one wide page
    }

    @Test fun innerAfterFreshIsTheDockOnly() {
        val inner = SeparatePreviewSpec.innerAfter(rows, copy = false, coverColumns = 5)
        assertEquals(listOf("p:app7", "p:app8"), inner.map { it.iconKey })
        assertTrue(inner.all { it.container == dock })
        val preview = HomePreviewBuilder.build(rows, grid, PreviewInner(inner, columns = 10, gridRows = 7))
        assertTrue(preview.inner.panels[0].isEmpty())
        assertEquals(2, preview.inner.dock.count { it != null })
    }

    @Test fun emptyLayoutStillHasBothScreens() {
        val preview = HomePreviewBuilder.build(emptyList(), grid)
        assertEquals(1, preview.cover.pageCount)
        assertEquals(2, preview.inner.panels.size)
        assertTrue(preview.iconKeys.isEmpty())
    }

    @Test fun iconKeysFromIntents() {
        assertEquals(
            "c:com.spotify.music/com.spotify.music.MainActivity",
            HomePreviewKeys.ofIntentUri("#Intent;action=android.intent.action.MAIN;category=android.intent.category.LAUNCHER;launchFlags=0x10200000;component=com.spotify.music/.MainActivity;end"),
        )
        assertEquals(
            "c:com.a/com.b.Main",
            HomePreviewKeys.ofIntentUri("#Intent;component=com.a/com.b.Main;end"),
        )
        assertEquals("p:com.google.android.gm", HomePreviewKeys.ofIntentUri("#Intent;action=com.android.launcher3.DEEP_SHORTCUT;package=com.google.android.gm;S.shortcut_id=compose;end"))
        assertNull(HomePreviewKeys.ofIntentUri(null))
        assertEquals("p:com.fitbit", HomePreviewKeys.ofProvider("com.fitbit/com.fitbit.Widget"))
        assertEquals("com.a", HomePreviewKeys.packageOf("c:com.a/com.a.B"))
        assertEquals("com.a", HomePreviewKeys.packageOf("p:com.a"))
        assertNull(HomePreviewKeys.packageOf("b:favorites/3"))
    }

    // ---- Separate layouts (M3): when a layout has its own inner home ----

    @Test fun separateSpecKeysMatchTheSwitchFile() {
        assertEquals(SeparateLayouts.PREFS + ".xml", SeparatePreviewSpec.PREFS_XML)
        assertEquals(SeparateLayouts.PREFS + ".xml", RestoreLogic.SEPARATE_LAYOUTS_FILE)
        assertEquals(SeparateLayouts.KEY_ON, SeparatePreviewSpec.KEY_ON)
        assertEquals(SeparateLayouts.KEY_ON, RestoreLogic.SEPARATE_LAYOUTS_KEY_ON)
        assertEquals(SeparateLayouts.KEY_INNER_COLUMNS, SeparatePreviewSpec.KEY_INNER_COLUMNS)
        assertEquals(SeparateLayouts.KEY_INNER_ROWS, SeparatePreviewSpec.KEY_INNER_ROWS)
    }

    @Test fun innerHomeOnlyWhenSeparateWasOnAndTheTableIsThere() {
        assertNull(SeparatePreviewSpec.innerGrid(false, true, 5, 7, 0, 0)) // same home screen
        assertNull(SeparatePreviewSpec.innerGrid(true, false, 5, 7, 0, 0)) // no inner table
        // Derived: twice the cover's columns, the cover's rows (the wide page as migrated)
        assertArrayEquals(intArrayOf(10, 7), SeparatePreviewSpec.innerGrid(true, true, 5, 7, 0, 0))
        // Stored inner grid wins
        assertArrayEquals(intArrayOf(12, 8), SeparatePreviewSpec.innerGrid(true, true, 5, 7, 12, 8))
    }

    @Test fun backupFromBeforeSeparateLayoutsDrawsTheSharedPair() {
        // No separate-layouts file in the backup: empty settings
        assertNull(SeparatePreviewSpec.innerGridFromPrefs(emptyMap(), innerTableExists = false, coverColumns = 5, coverRows = 7))
        // Switched off (inner table kept for next time): still the shared pair
        assertNull(SeparatePreviewSpec.innerGridFromPrefs(mapOf(SeparatePreviewSpec.KEY_ON to "false"), true, 5, 7))
        val preview = HomePreviewBuilder.build(rows, grid, null)
        assertEquals(2, preview.inner.panels.size)
    }

    @Test fun backupWithSeparateOnDrawsItsInnerHomeWide() {
        val prefs = mapOf(SeparatePreviewSpec.KEY_ON to "true", SeparatePreviewSpec.KEY_INNER_COLUMNS to "0", SeparatePreviewSpec.KEY_INNER_ROWS to "0")
        val size = SeparatePreviewSpec.innerGridFromPrefs(prefs, innerTableExists = true, coverColumns = 5, coverRows = 7)!!
        val innerRows = listOf(
            row(30, desktop, 0, 0, x = 1, y = 1),
            row(31, desktop, 0, 0, x = 7, y = 3), // right half of the wide page
            row(32, desktop, 4, 0, x = 3, y = 0, w = 4, h = 2, key = "p:across"), // across the middle
            row(33, dock, 0, 4),
        )
        val preview = HomePreviewBuilder.build(rows, grid, PreviewInner(innerRows, size[0], size[1]))
        assertEquals(1, preview.inner.panels.size)
        assertEquals(10, preview.inner.columns)
        assertEquals(3, preview.inner.panels[0].size)
        assertEquals(7f, preview.inner.panels[0].first { it.iconKey == "p:app31" }.x)
        assertEquals("p:app33", preview.inner.dock[4]?.iconKey)
        // The cover still draws the cover's rows and dock
        assertEquals(2, preview.cover.panels[0].size)
        assertEquals("p:app7", preview.cover.dock[0]?.iconKey)
    }
}
