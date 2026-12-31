package app.lawnchair.origamitests

import app.lawnchair.dock.MruEntry
import app.lawnchair.hotseat.HomeDockRecents
import app.lawnchair.hotseat.HomeDockSplit
import app.lawnchair.hotseat.HomeDockStyle
import app.lawnchair.hotseat.HomeDockStyle.Layout
import app.lawnchair.hotseat.HomeDockStyle.Options
import app.lawnchair.hotseat.HomeDockStyle.Setting
import app.lawnchair.hotseat.HomeDockStyle.Style
import app.lawnchair.hotseat.TrayGesture
import app.lawnchair.preferences.ScreenOnly
import app.lawnchair.preferences.ScreenScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rest of the home dock styles (docs/HOME_DOCK.md, Alex 31 Dec 21:31 "do them"): Extended row
 * with the search bar in the row (A), Swipe-up tray (B), Split dock (C) and Two rows + pages
 * resting at one row (D). Layout math only; every style keeps the dock's ranks and never drops
 * one from the database.
 */
class HomeDockStylesBuildTest {

    private val keys = listOf(
        "pref_foldHomeDockInlineSearch", "pref_foldHomeDockRestOneRow", "pref_foldHomeDockTrayApps",
        "pref_foldHomeDockTrayRecents", "pref_foldHomeDockTrayFolders", "pref_foldHomeDockSplitRecents",
    )

    @Test
    fun defaultOptionsChangeNothingForTheExistingStyles() {
        // A stored dock looks exactly as before this build until an option is switched on
        for (style in listOf(Style.STANDARD, Style.EXTENDED, Style.TWO_ROWS)) for (icons in 3..10) for (rows in 1..2) for (pages in 1..5) {
            val before = HomeDockStyle.inner(style, icons, rows, pages)
            val now = HomeDockStyle.inner(style, icons, rows, pages, Options.DEFAULT)
            assertEquals(before, now)
            assertEquals(0, now.trayRanks)
            assertFalse(now.inlineSearch)
            assertFalse(now.split)
            assertEquals(now.capacity, now.reach)
        }
        assertEquals(Layout(6, 1, 1, true), HomeDockStyle.inner(Style.EXTENDED, 5, 1, 1, Options.DEFAULT))
    }

    @Test
    fun extendedRowWithTheSearchBarInTheRow() {
        val a = HomeDockStyle.inner(Style.EXTENDED, 9, 2, 1, Options(inlineSearch = true))
        assertEquals(Layout(9, 1, 1, true, inlineSearch = true), a)
        assertTrue(a.isInlineRow)
        assertFalse(a.split)
        // Only Extended row takes the option
        assertFalse(HomeDockStyle.inner(Style.STANDARD, 5, 1, 1, Options(inlineSearch = true)).inlineSearch)
        assertFalse(HomeDockStyle.inner(Style.TWO_ROWS, 5, 1, 1, Options(inlineSearch = true)).inlineSearch)
    }

    @Test
    fun trayHoldsTheRanksAfterTheRow() {
        val rest = HomeDockStyle.inner(Style.TRAY, 5, 2, 3, Options(trayApps = 10))
        assertEquals(Layout(5, 1, 1, false, trayRanks = 10), rest)
        assertTrue(rest.hasTray)
        assertEquals(5, rest.capacity)
        assertEquals(15, rest.reach)
        assertEquals(5 until 15, HomeDockStyle.trayRanks(rest))
        // The database keeps every tray rank, on either screen's count
        assertEquals(15, HomeDockStyle.databaseSlots(Layout(5, 1, 1, false), rest, 5))
        // Adding goes to the first free tray rank, never into the row or past the tray
        assertEquals(5, HomeDockStyle.firstFreeTrayRank(rest, listOf(0, 1, 2)))
        assertEquals(7, HomeDockStyle.firstFreeTrayRank(rest, listOf(0, 5, 6, 8)))
        assertEquals(-1, HomeDockStyle.firstFreeTrayRank(rest, (0 until 15).toList()))
        // Tray apps 0 = no tray; clamped to 10
        assertFalse(HomeDockStyle.inner(Style.TRAY, 5, 1, 1, Options(trayApps = 0)).hasTray)
        assertEquals(10, HomeDockStyle.inner(Style.TRAY, 5, 1, 1, Options(trayApps = 99)).trayRanks)
        // The tray's grid: the row then the tray ranks, Dock icons per row
        val open = HomeDockStyle.expanded(Style.TRAY, 5, 1, 1, Options(trayApps = 10))
        assertEquals(5, open.icons)
        assertEquals(3, open.rows)
        assertTrue(open.capacity >= rest.reach)
        assertTrue(Style.TRAY.hasTray(Options.DEFAULT))
    }

    @Test
    fun twoRowsRestingAtOneRowKeepsEveryItemInItsPlace() {
        for (icons in 3..10) for (pages in 1..5) {
            val open = HomeDockStyle.inner(Style.TWO_ROWS, icons, 1, pages)
            val rest = HomeDockStyle.inner(Style.TWO_ROWS, icons, 1, pages, Options(restOneRow = true))
            // At rest: the first row of the first page; the tray holds the rest
            assertEquals(Layout(icons, 1, 1, false, trayRanks = open.capacity - icons), rest)
            assertEquals(open.capacity, rest.reach)
            // Opened, it's exactly the dock without Rest at one row
            assertEquals(open, HomeDockStyle.expanded(Style.TWO_ROWS, icons, 1, pages, Options(restOneRow = true)))
            // The row's items sit where they sit on the open dock
            for (rank in 0 until icons) {
                assertEquals(HomeDockStyle.position(rank, open).toList(), HomeDockStyle.position(rank, rest).toList())
            }
            // Nothing past the database's end
            assertTrue(HomeDockStyle.databaseSlots(Layout(5, 1, 1, false), rest, icons) >= open.capacity)
        }
        assertTrue(Style.TWO_ROWS.hasTray(Options(restOneRow = true)))
        assertFalse(Style.TWO_ROWS.hasTray(Options.DEFAULT))
    }

    @Test
    fun splitDockIsOneRowWithItsSearchBarInline() {
        val c = HomeDockStyle.inner(Style.SPLIT, 5, 2, 3, Options(splitRecents = 3))
        assertEquals(Layout(5, 1, 1, false, inlineSearch = true, splitRecents = 3, split = true), c)
        assertFalse(c.isInlineRow)
        assertEquals(5, c.reach) // recents are never dock items
        assertEquals(5, HomeDockStyle.inner(Style.SPLIT, 5, 1, 1, Options(splitRecents = 9)).splitRecents)
        assertEquals(0, HomeDockStyle.inner(Style.SPLIT, 5, 1, 1, Options(splitRecents = 0)).splitRecents)
        for (s in listOf(Setting.ROWS, Setting.PAGES, Setting.WIDTH)) {
            assertTrue(HomeDockStyle.fixes(Style.SPLIT, s))
            assertTrue(HomeDockStyle.fixes(Style.TRAY, s))
        }
        assertFalse(HomeDockStyle.fixes(Style.SPLIT, Setting.ICONS))
    }

    @Test
    fun splitGeometryCentresTheSearchBar() {
        val g = HomeDockSplit.layout(2000, 100, 1900, 100, 40, 5, 3, 300, 0)
        assertEquals(100, g.pinnedLeft)
        assertEquals(760, g.pinnedRight)
        assertEquals(1520, g.recentsLeft)
        assertEquals(1900, g.recentsRight)
        assertEquals(3, g.recents)
        assertEquals(1480, g.dividerX)
        assertEquals(840, g.qsbLeft)
        assertEquals(1160, g.qsbRight)
        assertEquals(1000, (g.qsbLeft + g.qsbRight) / 2)
        // The Search bar width setting caps it, still centred
        val capped = HomeDockSplit.layout(2000, 100, 1900, 100, 40, 5, 3, 200, 250)
        assertEquals(250, capped.qsbWidth)
        assertEquals(1000, (capped.qsbLeft + capped.qsbRight) / 2)
    }

    @Test
    fun splitRecentsShrinkFirstPinnedNever() {
        // Too narrow for the bar at its minimum: recents go, pinned stay
        val g = HomeDockSplit.layout(2000, 100, 1900, 100, 40, 5, 3, 400, 0)
        assertEquals(0, g.recents)
        assertEquals(-1, g.dividerX)
        assertEquals(760, g.pinnedRight)
        assertTrue(g.qsbLeft >= g.pinnedRight)
        assertTrue(g.qsbRight <= 1900)
        // Every size: the parts never overlap, recents never exceed the setting, all inside the grid
        for (width in listOf(1000, 1600, 1812, 2200)) for (pinned in 0..10) for (recents in 0..5) for (min in listOf(100, 250, 400)) {
            val left = width / 20
            val right = width - left
            val s = HomeDockSplit.layout(width, left, right, 90, 30, pinned, recents, min, 0)
            assertTrue(s.recents in 0..recents)
            assertEquals(left, s.pinnedLeft)
            assertEquals(left + HomeDockSplit.block(pinned, 90, 30), s.pinnedRight)
            if (s.qsbWidth > 0) assertTrue("bar after pinned $width $pinned $recents", s.qsbLeft >= s.pinnedRight)
            if (s.recents > 0) {
                assertTrue("bar before recents", s.qsbRight <= s.dividerX)
                assertTrue(s.dividerX < s.recentsLeft)
                assertEquals(right, s.recentsRight)
                assertTrue(s.qsbWidth >= min)
            }
        }
    }

    @Test
    fun trayGesture() {
        val slop = 24f
        assertTrue(TrayGesture.opensTray(0f, -30f, slop))
        assertTrue(TrayGesture.opensTray(10f, -30f, slop))
        assertFalse(TrayGesture.opensTray(0f, -10f, slop)) // not past the slop
        assertFalse(TrayGesture.opensTray(0f, 40f, slop)) // down
        assertFalse(TrayGesture.opensTray(50f, -30f, slop)) // more sideways: the dock pages / home
        assertTrue(TrayGesture.isHorizontal(50f, -30f, slop))
        assertFalse(TrayGesture.isHorizontal(10f, -30f, slop))
    }

    @Test
    fun recentsAreReadOnlyNewestFirstAfterClear() {
        val list = listOf(MruEntry("a", 10), MruEntry("b", 30), MruEntry("c", 20), MruEntry("d", 5), MruEntry("pinned", 40))
        assertEquals(listOf("b", "c", "a"), HomeDockRecents.visible(list, 0, setOf("pinned"), emptySet(), { true }, 3))
        // Clear hides what was seen until then
        assertEquals(listOf("b", "c"), HomeDockRecents.visible(list, 15, setOf("pinned"), emptySet(), { true }, 5))
        assertEquals(listOf("b"), HomeDockRecents.visible(list, 15, setOf("pinned"), setOf("c"), { true }, 5))
        assertEquals(listOf("c"), HomeDockRecents.visible(list, 15, setOf("pinned"), emptySet(), { it != "b" }, 5))
        assertEquals(emptyList<String>(), HomeDockRecents.visible(list, 0, emptySet(), emptySet(), { true }, 0))
    }

    @Test
    fun optionsAreInnerScreenOnly() {
        for (k in keys) {
            assertTrue(k, k in ScreenOnly.INNER)
            assertEquals(k, ScreenScope.Screen.INNER, ScreenOnly.screenOf(k))
        }
    }
}
