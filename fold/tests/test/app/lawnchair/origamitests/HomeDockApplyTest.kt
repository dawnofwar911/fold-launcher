package app.lawnchair.origamitests

import app.lawnchair.hotseat.HomeDockApply
import app.lawnchair.hotseat.HomeDockStyle
import app.lawnchair.hotseat.HomeDockStyle.Options
import app.lawnchair.hotseat.HomeDockStyle.Style
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * How a picked Dock style is applied to the real home dock ([HomeDockApply]; docs/HOME_DOCK.md
 * "Applying a style"): each of the five styles has to change what home shows, the way its picture
 * in the picker does, on the inner screen's grid whatever its kind.
 */
class HomeDockApplyTest {

    private fun inner(style: Style, options: Options = Options.DEFAULT) =
        HomeDockStyle.inner(style, 5, 1, 2, options)

    private fun inRow(layout: HomeDockStyle.Layout?, qsb: Boolean = true, taskbar: Boolean = false) =
        HomeDockApply.searchInRow(layout, qsb, taskbar, fixedLandscape = false, verticalBar = false, qsbHeightPx = 48)

    @Test
    fun splitDockPutsTheBarInTheRowOnAnyGrid() {
        // Before: only on Launcher3's scalable grids, so Split dock did nothing on Alex's inner screen
        assertTrue(inRow(inner(Style.SPLIT)))
        assertTrue(HomeDockApply.sizesHotseat(scalableGrid = false, layout = inner(Style.SPLIT)))
    }

    @Test
    fun extendedRowInlineSearchOnlyWhenAskedFor() {
        assertFalse(inRow(inner(Style.EXTENDED)))
        assertTrue(inRow(inner(Style.EXTENDED, Options(inlineSearch = true))))
    }

    @Test
    fun barStaysOutOfTheRowWithoutABarOrWithTheTaskbar() {
        assertFalse(inRow(inner(Style.SPLIT), qsb = false))
        assertFalse(inRow(inner(Style.SPLIT), taskbar = true))
        assertFalse(HomeDockApply.searchInRow(inner(Style.SPLIT), true, false, fixedLandscape = false, verticalBar = true, qsbHeightPx = 48))
        assertFalse(HomeDockApply.searchInRow(inner(Style.SPLIT), true, false, fixedLandscape = false, verticalBar = false, qsbHeightPx = 0))
        assertFalse(inRow(null))
    }

    @Test
    fun standardAndOneRowStylesKeepLauncher3sSizingOnOtherGrids() {
        // Standard, Swipe-up tray, Two rows: nothing new on a non-scalable grid
        for (style in listOf(Style.STANDARD, Style.TRAY, Style.TWO_ROWS)) {
            assertFalse(style.key, HomeDockApply.sizesHotseat(false, inner(style)))
            assertTrue(style.key, HomeDockApply.sizesHotseat(true, inner(style)))
        }
        assertFalse(HomeDockApply.sizesHotseat(false, null))
        assertTrue(HomeDockApply.sizesHotseat(false, inner(Style.EXTENDED)))
    }

    @Test
    fun extendedRowSpreadsAcrossTheWholeWidth() {
        // 6 icons of 100 px over 2000 px: 5 gaps of 280 px, not the spec's largest gap (48 px)
        val full = HomeDockApply.borderSpace(2000f, 100, 6, 0, maxSpacePx = 48, fullWidth = true)
        assertEquals(280, full)
        val spread = 6 * 100 + 5 * full
        assertEquals(2000, spread)
        // every other dock keeps the cap, exactly as Launcher3's own calculation
        assertEquals(48, HomeDockApply.borderSpace(2000f, 100, 6, 0, maxSpacePx = 48, fullWidth = false))
        assertEquals(((700f - 600f).toInt()) / 5, HomeDockApply.borderSpace(700f, 100, 6, 0, 48, false))
        assertEquals(0, HomeDockApply.borderSpace(500f, 100, 6, 0, 48, fullWidth = true)) // never negative
        assertEquals(0, HomeDockApply.borderSpace(500f, 100, 1, 0, 48, fullWidth = true)) // no gaps
    }

    @Test
    fun aPagedDockDrawsOnlyThePageInView() {
        // Two rows + pages: the next page was drawn beside the current one
        assertTrue(HomeDockApply.clipsPages(inner(Style.TWO_ROWS).pages))
        assertEquals(2, inner(Style.TWO_ROWS).pages)
        assertEquals(2, inner(Style.TWO_ROWS).rows)
        assertFalse(HomeDockApply.clipsPages(1))
    }

    @Test
    fun everyStyleHasSomethingVisibleToShow() {
        // What each picture draws, the real dock now does on the inner screen (5 Dock icons, 1 row)
        val ext = inner(Style.EXTENDED)
        assertTrue(ext.fullWidth)
        assertEquals(6, ext.icons)
        assertTrue(inner(Style.TRAY).hasTray) // the handle above the dock
        assertTrue(inner(Style.SPLIT).split && inner(Style.SPLIT).splitRecents > 0)
        assertEquals(2, inner(Style.TWO_ROWS).rows)
        assertTrue(inner(Style.TWO_ROWS, Options(restOneRow = true)).hasTray)
    }

    @Test
    fun logLineSaysWhatHomeDid() {
        val split = inner(Style.SPLIT)
        val line = HomeDockApply.describe(Style.SPLIT, split, 5, 1, 1, "row", split = true, tray = false,
            borderPx = 24, dockWidthPx = 800, screenWidthPx = 2000, scalableGrid = false)
        assertTrue(line, line.startsWith("dock style: applied split icons=5 rows=1 pages=1"))
        assertTrue(line, line.contains("search=row split=true recents=3"))
        assertTrue(line, line.contains("scalableGrid=false"))
        assertEquals(emptyList<String>(), HomeDockApply.missing(split, searchInRowApplied = true, trayApplied = false, rows = 1, pages = 1))
        assertEquals(listOf("search bar in the row"), HomeDockApply.missing(split, false, false, 1, 1))
        val tray = inner(Style.TRAY)
        assertEquals(listOf("tray"), HomeDockApply.missing(tray, false, trayApplied = false, rows = 1, pages = 1))
        assertEquals("above", HomeDockApply.searchPlace(true, false, true))
        assertEquals("off", HomeDockApply.searchPlace(false, true, true))
    }
}
