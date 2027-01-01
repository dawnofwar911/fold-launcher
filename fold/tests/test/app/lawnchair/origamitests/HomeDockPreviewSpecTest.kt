package app.lawnchair.origamitests

import app.lawnchair.hotseat.HomeDockPreviewSpec
import app.lawnchair.hotseat.HomeDockPreviewSpec.Search
import app.lawnchair.hotseat.HomeDockStyle
import app.lawnchair.hotseat.HomeDockStyle.Options
import app.lawnchair.hotseat.HomeDockStyle.Style
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Dock style picker's pictures ([HomeDockPreviewSpec]) are the dock's own layout
 * ([HomeDockStyle.inner]): same icons per row, rows, ranks in reading order, tray handle, Split
 * dock's recents and search bar, so a picture never promises a dock the style doesn't draw.
 */
class HomeDockPreviewSpecTest {

    private fun spec(style: Style, icons: Int = 5, rows: Int = 1, pages: Int = 1, options: Options = Options.DEFAULT, search: Boolean = true, above: Boolean = true) =
        HomeDockPreviewSpec.of(style, icons, rows, pages, options, search, above)

    @Test fun standardIsTheStoredDock() {
        val s = spec(Style.STANDARD, icons = 5, rows = 2, pages = 3)
        assertEquals(listOf((0..4).toList(), (5..9).toList()), s.rows)
        assertEquals(3, s.pages)
        assertFalse(s.handle)
        assertFalse(s.fullWidth)
        assertEquals(Search.ABOVE, s.search)
        assertEquals(Search.BELOW, spec(Style.STANDARD, above = false).search)
        assertEquals(Search.NONE, spec(Style.STANDARD, search = false).search)
    }

    @Test fun extendedRowIsOneFullWidthRowOfAtLeastSix() {
        val s = spec(Style.EXTENDED, icons = 5, rows = 2)
        assertEquals(listOf((0..5).toList()), s.rows)
        assertTrue(s.fullWidth)
        assertEquals(Search.ABOVE, s.search)
        assertEquals(Search.ROW_START, spec(Style.EXTENDED, options = Options(inlineSearch = true)).search)
    }

    @Test fun trayShowsTheRowAndItsHandle() {
        val s = spec(Style.TRAY, icons = 5, rows = 2, pages = 3)
        assertEquals(listOf((0..4).toList()), s.rows)
        assertTrue(s.handle)
        assertEquals(1, s.pages)
        assertFalse(spec(Style.TRAY, options = Options(trayApps = 0)).handle)
    }

    @Test fun splitShowsPinnedSearchAndRecents() {
        val s = spec(Style.SPLIT, icons = 4)
        assertEquals(listOf((0..3).toList()), s.rows)
        assertEquals(Search.CENTRE, s.search)
        assertEquals(HomeDockStyle.SPLIT_DEFAULT_RECENTS, s.recents)
        assertEquals(0, spec(Style.SPLIT, options = Options(splitRecents = 0)).recents)
        assertEquals(Search.NONE, spec(Style.SPLIT, search = false).search)
    }

    @Test fun twoRowsShowsBothRowsAndPagesOrRestsAtOne() {
        val open = spec(Style.TWO_ROWS, icons = 5, rows = 1, pages = 1)
        assertEquals(2, open.rows.size)
        assertEquals(HomeDockStyle.TWO_ROWS_MIN_PAGES, open.pages)
        assertFalse(open.handle)
        val rest = spec(Style.TWO_ROWS, icons = 5, options = Options(restOneRow = true))
        assertEquals(listOf((0..4).toList()), rest.rows)
        assertTrue(rest.handle)
    }

    @Test fun picturesMatchTheDockLayoutForEveryStyle() {
        for (style in Style.entries) for (icons in 3..10) for (rows in 1..2) for (pages in 1..3) {
            val layout = HomeDockStyle.inner(style, icons, rows, pages)
            val s = spec(style, icons, rows, pages)
            assertEquals(layout.rows, s.rows.size)
            assertEquals(layout.icons, s.columns)
            assertEquals(layout.hasTray, s.handle)
            assertEquals(layout.fullWidth, s.fullWidth)
            assertEquals((0 until layout.slotsPerPage).toList(), s.rows.flatten())
        }
    }
}
