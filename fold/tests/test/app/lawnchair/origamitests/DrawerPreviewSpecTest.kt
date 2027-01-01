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

import app.lawnchair.allapps.DrawerPreviewSpec
import app.lawnchair.allapps.DrawerPreviewSpec.Input
import app.lawnchair.allapps.FoldDrawerLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** App drawer's preview: the layout maths (DrawerPreviewSpec), in the screen's own dp. */
class DrawerPreviewSpecTest {

    private val cover = Input(screenWidthDp = DrawerPreviewSpec.COVER_WIDTH_DP, inner = false, columns = 4)
    private val inner = Input(screenWidthDp = DrawerPreviewSpec.INNER_WIDTH_DP, inner = true, columns = 6)

    @Test fun columnsFollowSameSettingsLikeTheRow() {
        // Same settings on: the one value, or the screen's own key while it isn't set yet
        assertEquals(5, DrawerPreviewSpec.columns(perScreen = false, inner = true, cover = 4, innerColumns = 6, same = 5))
        assertEquals(6, DrawerPreviewSpec.columns(perScreen = false, inner = true, cover = 4, innerColumns = 6, same = -1))
        // Separate screens: each screen's own count
        assertEquals(4, DrawerPreviewSpec.columns(perScreen = true, inner = false, cover = 4, innerColumns = 6, same = 5))
        assertEquals(6, DrawerPreviewSpec.columns(perScreen = true, inner = true, cover = 4, innerColumns = 6, same = 5))
        // Kept in the slider's range
        assertEquals(DrawerPreviewSpec.MAX_COLUMNS, DrawerPreviewSpec.columns(true, false, 40, 6, -1))
    }

    @Test fun coverGridIsEvenlySpacedAcrossTheScreen() {
        val l = DrawerPreviewSpec.layout(cover)
        val side = DrawerPreviewSpec.COVER_BASE.sidePaddingDp
        assertEquals((411f - 2 * side) / 4, l.cellWidthDp, 0.01f)
        assertEquals(4, l.columnCentresDp.size)
        assertEquals(side + l.cellWidthDp / 2, l.columnCentresDp.first(), 0.01f)
        assertEquals(411f - side - l.cellWidthDp / 2, l.columnCentresDp.last(), 0.01f)
        assertFalse(l.twoPanes)
        assertNull(l.hingeXDp)
    }

    @Test fun rowHeightAndCompactRows() {
        val base = DrawerPreviewSpec.COVER_BASE.cellHeightDp
        assertEquals(base, DrawerPreviewSpec.layout(cover).cellHeightDp, 0.01f)
        assertEquals(base * 0.5f, DrawerPreviewSpec.layout(cover.copy(rowHeight = 0.5f)).cellHeightDp, 0.01f)
        // Compact rows: cover only, and only on a foldable
        val compact = cover.copy(compactCover = true)
        assertEquals(base * FoldDrawerLayout.COVER_COMPACT_ROW_FACTOR, DrawerPreviewSpec.layout(compact).cellHeightDp, 0.01f)
        assertEquals(base, DrawerPreviewSpec.layout(compact.copy(foldable = false)).cellHeightDp, 0.01f)
        val innerBase = DrawerPreviewSpec.INNER_BASE.cellHeightDp
        assertEquals(innerBase, DrawerPreviewSpec.layout(inner.copy(compactCover = true)).cellHeightDp, 0.01f)
        // Three rows, under the search bar
        val l = DrawerPreviewSpec.layout(cover)
        assertEquals(l.gridTopDp + 3 * l.cellHeightDp, l.heightDp, 0.01f)
    }

    @Test fun foldAwareSplitsTheInnerGridAtTheHinge() {
        val l = DrawerPreviewSpec.layout(inner.copy(foldAware = true))
        assertTrue(l.twoPanes)
        assertEquals(DrawerPreviewSpec.INNER_WIDTH_DP / 2, l.hingeXDp!!, 0.01f)
        // The middle columns move apart by the drawer's gutter; each pane stays evenly spaced
        assertEquals(FoldDrawerLayout.HINGE_GUTTER_DP, DrawerPreviewSpec.hingeGapDp(l), 0.6f)
        val c = l.columnCentresDp
        assertEquals(c[1] - c[0], c[2] - c[1], 0.6f)
        assertEquals(c[4] - c[3], c[5] - c[4], 0.6f)
        // Mirrored about the hinge
        for (i in 0 until 3) assertEquals(l.hingeXDp!! - c[i], c[5 - i] - l.hingeXDp!!, 0.6f)
    }

    @Test fun noSplitOffTheInnerScreenOrWithAnOddColumnCount() {
        assertFalse(DrawerPreviewSpec.layout(inner).twoPanes) // setting off
        assertFalse(DrawerPreviewSpec.layout(inner.copy(foldAware = true, columns = 5)).twoPanes)
        assertFalse(DrawerPreviewSpec.layout(cover.copy(foldAware = true)).twoPanes)
        assertFalse(DrawerPreviewSpec.layout(inner.copy(foldAware = true, foldable = false)).twoPanes)
        assertEquals(0f, DrawerPreviewSpec.hingeGapDp(DrawerPreviewSpec.layout(inner)), 0f)
    }

    @Test fun iconSizeScalesAndStaysInItsColumn() {
        val base = DrawerPreviewSpec.COVER_BASE.iconDp
        assertEquals(base, DrawerPreviewSpec.layout(cover).iconDp, 0.01f)
        assertEquals(base * 0.5f, DrawerPreviewSpec.layout(cover.copy(iconSize = 0.5f)).iconDp, 0.01f)
        // Ten columns at 150 %: the icon is capped by its column
        val tight = DrawerPreviewSpec.layout(cover.copy(columns = 10, iconSize = 1.5f))
        assertTrue(tight.iconDp <= tight.cellWidthDp)
        assertTrue(tight.iconDp < base * 1.5f)
    }

    @Test fun labelsTheirSizeAndTwoLines() {
        val on = DrawerPreviewSpec.layout(cover)
        assertEquals(DrawerPreviewSpec.COVER_BASE.labelSp, on.labelSp, 0.01f)
        assertEquals(1, on.labelLines)
        assertEquals(DrawerPreviewSpec.COVER_BASE.labelSp * 1.2f, DrawerPreviewSpec.layout(cover.copy(labelSize = 1.2f)).labelSp, 0.01f)
        val off = DrawerPreviewSpec.layout(cover.copy(labels = false))
        assertEquals(0f, off.labelSp, 0f)
        assertEquals(0, off.labelLines)
        // Two-line labels add a line of text to the row, as the drawer does
        val two = DrawerPreviewSpec.layout(cover.copy(twoLineLabels = true))
        assertEquals(2, two.labelLines)
        assertEquals(on.cellHeightDp + on.labelSp * DrawerPreviewSpec.LINE_HEIGHT, two.cellHeightDp, 0.01f)
        // Icon and label sit centred in the row
        assertTrue(on.iconTopInCellDp >= 0f)
    }

    @Test fun searchBarOffMovesTheGridUp() {
        val with = DrawerPreviewSpec.layout(cover)
        val without = DrawerPreviewSpec.layout(cover.copy(searchBar = false))
        assertTrue(with.searchBar)
        assertFalse(without.searchBar)
        assertEquals(DrawerPreviewSpec.SEARCH_HEIGHT_DP + DrawerPreviewSpec.SEARCH_GAP_DP, with.gridTopDp - without.gridTopDp, 0.01f)
    }

    @Test fun innerIsSmallerPerIconThanCoverWhenScaledToTheSameCard() {
        // The card scales the screen to its width: a wider screen with more columns reads smaller
        val card = 380f
        val c = DrawerPreviewSpec.layout(cover)
        val i = DrawerPreviewSpec.layout(inner)
        assertTrue(i.iconDp * card / i.widthDp < c.iconDp * card / c.widthDp)
    }
}
