package app.lawnchair.origamitests

import app.lawnchair.dock.DockSearchWidth
import app.lawnchair.dock.DockSearchWidth.Mode
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The dock's Search bar width (Dock › Search bar › Width, [DockSearchWidth]): its own setting,
 * per screen, independent of Dock icons / Dock width; unset it keeps each layout's old look.
 */
class DockSearchWidthTest {

    // Inner screen two-page home, roughly the Fold8 Ultra's: 1812 px inside the padding,
    // outer icon edges 1700 px apart across both pages
    private val available = 1812
    private val grid = 1700

    @Test
    fun unsetKeepsWhatEachLayoutHad() {
        // One panel (cover): the home grid, as before; two panels (inner): the dock's width (-1)
        assertEquals(Mode.GRID, DockSearchWidth.mode(DockSearchWidth.AUTO, twoPanels = false))
        assertEquals(Mode.DOCK, DockSearchWidth.mode(DockSearchWidth.AUTO, twoPanels = true))
        assertEquals(700, DockSearchWidth.widthPx(DockSearchWidth.AUTO, false, 800, 700))
        assertEquals(-1, DockSearchWidth.widthPx(DockSearchWidth.AUTO, true, available, grid))
        assertEquals(Mode.GRID, DockSearchWidth.mode(Float.NaN, false))
    }

    @Test
    fun oldStoredValuesStillMeanTheSame() {
        // Before this change -1 was "Search bar matches home grid" and 0.6-1 the slider
        assertEquals(Mode.GRID, DockSearchWidth.mode(-1f, false))
        assertEquals(700, DockSearchWidth.widthPx(-1f, false, 800, 700))
        assertEquals(Mode.CUSTOM, DockSearchWidth.mode(0.6f, false))
        assertEquals(480, DockSearchWidth.widthPx(0.6f, false, 800, 700))
        assertEquals(800, DockSearchWidth.widthPx(1f, false, 800, 700))
    }

    @Test
    fun innerScreenCanBeWide() {
        // Home grid on two panels spans both; Custom 100% is the full width
        assertEquals(grid, DockSearchWidth.widthPx(DockSearchWidth.MATCH_GRID, true, available, grid))
        assertEquals(available, DockSearchWidth.widthPx(1f, true, available, grid))
        assertEquals(Math.round(available * 0.75f), DockSearchWidth.widthPx(0.75f, true, available, grid))
        // Match dock keeps Launcher3's own (dock icons) width on either screen
        assertEquals(-1, DockSearchWidth.widthPx(DockSearchWidth.MATCH_DOCK, true, available, grid))
        assertEquals(-1, DockSearchWidth.widthPx(DockSearchWidth.MATCH_DOCK, false, 800, 700))
    }

    @Test
    fun customIsClampedAndGridNeverWiderThanTheScreen() {
        assertEquals(Math.round(available * DockSearchWidth.MIN_FACTOR), DockSearchWidth.widthPx(0.05f, true, available, grid))
        assertEquals(available, DockSearchWidth.widthPx(7f, true, available, grid))
        assertEquals(available, DockSearchWidth.widthPx(DockSearchWidth.MATCH_GRID, true, available, available + 50))
        assertEquals(-1, DockSearchWidth.widthPx(1f, true, 0, grid))
        assertEquals(-1, DockSearchWidth.widthPx(DockSearchWidth.MATCH_GRID, true, available, 0))
    }

    @Test
    fun choosingStoresExplicitValuesAndCustomKeepsItsWidth() {
        assertEquals(DockSearchWidth.MATCH_DOCK, DockSearchWidth.storedFor(Mode.DOCK, DockSearchWidth.AUTO, 0.9f))
        assertEquals(DockSearchWidth.MATCH_GRID, DockSearchWidth.storedFor(Mode.GRID, 0.8f, 0.9f))
        // Custom starts where the bar is, and keeps a width already chosen
        assertEquals(0.9f, DockSearchWidth.storedFor(Mode.CUSTOM, DockSearchWidth.MATCH_GRID, 0.9f), 0.0001f)
        assertEquals(0.7f, DockSearchWidth.storedFor(Mode.CUSTOM, 0.7f, 0.9f), 0.0001f)
        assertEquals(DockSearchWidth.MIN_FACTOR, DockSearchWidth.storedFor(Mode.CUSTOM, DockSearchWidth.AUTO, 0.1f), 0.0001f)
        // Each stored choice reads back as itself on both layouts
        for (two in listOf(false, true)) {
            assertEquals(Mode.DOCK, DockSearchWidth.mode(DockSearchWidth.MATCH_DOCK, two))
            assertEquals(Mode.GRID, DockSearchWidth.mode(DockSearchWidth.MATCH_GRID, two))
            assertEquals(Mode.CUSTOM, DockSearchWidth.mode(0.5f, two))
        }
    }
}
