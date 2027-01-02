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

import app.lawnchair.smartspace.glance.GlanceSizePreviewSpec
import app.lawnchair.smartspace.glance.GlanceSizePreviewSpec.Cell
import app.lawnchair.smartspace.glance.GlanceSizePreviewSpec.Input
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Size and position's live preview (settings audit v3): the layout maths, in the screen's own dp. */
class GlanceSizePreviewSpecTest {

    private val cover = Input(screenWidthDp = GlanceSizePreviewSpec.COVER_WIDTH_DP, inner = false, fullWidth = false, glanceRows = 1, columns = 5)
    private val inner = Input(screenWidthDp = GlanceSizePreviewSpec.INNER_WIDTH_DP, inner = true, fullWidth = false, glanceRows = 2, columns = 5)

    @Test fun coverGlanceSpansTheScreenWithOneRowOfAppsUnder() {
        val l = GlanceSizePreviewSpec.layout(cover)
        val grid = 411f - 2 * GlanceSizePreviewSpec.SIDE_DP
        assertEquals(grid, l.glanceWidthDp, 0.01f)
        assertEquals(grid / 5, l.cellWidthDp, 0.01f)
        assertEquals(5, l.apps.size)
        assertTrue(l.apps.all { it.row == 1 })
        assertNull(l.hingeXDp)
    }

    @Test fun heightFollowsThePickedRows() {
        val one = GlanceSizePreviewSpec.layout(cover)
        val three = GlanceSizePreviewSpec.layout(cover.copy(glanceRows = 3))
        assertEquals(one.cellHeightDp * 3, three.glanceHeightDp, 0.01f)
        assertEquals(one.heightDp + 2 * one.cellHeightDp, three.heightDp, 0.01f)
        // The app row sits right under the Glance
        assertTrue(three.apps.all { it.row == 3 })
        assertEquals(three.glanceTopDp + three.glanceHeightDp, three.cellTopDp(3), 0.01f)
    }

    @Test fun rowsAreKeptInRange() {
        assertEquals(1, GlanceSizePreviewSpec.layout(cover.copy(glanceRows = 0)).glanceRows)
        assertEquals(3, GlanceSizePreviewSpec.layout(cover.copy(glanceRows = 9)).glanceRows)
    }

    @Test fun innerNormalWidthIsOnePageWithTheOtherPagesAppsBesideIt() {
        val l = GlanceSizePreviewSpec.layout(inner)
        val grid = 859f - 2 * GlanceSizePreviewSpec.SIDE_DP
        assertEquals(grid / 2f, l.glanceWidthDp, 0.01f)
        assertEquals(10, l.columns)
        assertEquals(859f / 2f, l.hingeXDp!!, 0.01f)
        // Under the Glance: a row across both pages; beside it: the second page's apps from the top
        assertEquals(10 + 2 * 5, l.apps.size)
        assertTrue(Cell(5, 0) in l.apps)
        assertFalse(Cell(4, 0) in l.apps)
    }

    @Test fun innerFullWidthSpansBothPages() {
        val l = GlanceSizePreviewSpec.layout(inner.copy(fullWidth = true))
        assertEquals(859f - 2 * GlanceSizePreviewSpec.SIDE_DP, l.glanceWidthDp, 0.01f)
        assertEquals(10, l.apps.size)
        assertTrue(l.apps.all { it.row == 2 })
    }

    @Test fun fullWidthMeansNothingOnTheCover() {
        assertEquals(
            GlanceSizePreviewSpec.layout(cover).glanceWidthDp,
            GlanceSizePreviewSpec.layout(cover.copy(fullWidth = true)).glanceWidthDp,
            0.01f,
        )
    }

    @Test fun theScreensOwnCellHeightWins() {
        assertEquals(120f, GlanceSizePreviewSpec.layout(cover.copy(cellHeightDp = 120f)).cellHeightDp, 0.01f)
        val estimated = GlanceSizePreviewSpec.layout(cover)
        assertEquals(estimated.cellWidthDp * GlanceSizePreviewSpec.CELL_ASPECT, estimated.cellHeightDp, 0.01f)
    }
}
