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
 * The inner screen's Dock style ([HomeDockStyle]; docs/HOME_DOCK.md): a style only derives what it
 * needs from Dock icons / rows / pages / width, dock items keep their ranks (order) through every
 * style and count switch, and an item that doesn't fit is hidden on that screen, never removed.
 * Also each style's options: search bar in the row, the tray, the split dock, resting at one row.
 */
class HomeDockStyleTest {

    private val allStyles = Style.entries

    @Test
    fun standardIsExactlyTheStoredSettings() {
        for (icons in 3..10) for (rows in 1..2) for (pages in 1..5) {
            assertEquals(Layout(icons, rows, pages, false), HomeDockStyle.inner(Style.STANDARD, icons, rows, pages))
        }
        assertEquals(Style.STANDARD, Style.of(null))
        assertEquals(Style.STANDARD, Style.of("dock_v9")) // unknown (or a later build's) value
        assertEquals(Style.TRAY, Style.of("tray"))
        assertEquals(Style.SPLIT, Style.of("split"))
        assertEquals(Style.EXTENDED, Style.of("extended"))
        assertEquals(Style.TWO_ROWS, Style.of("two_rows"))
    }

    @Test
    fun stylesDeriveOnlyWhatTheyNeed() {
        // Extended row: at least 6 icons, one row, full width; icons above 6 and pages kept
        assertEquals(Layout(6, 1, 1, true), HomeDockStyle.inner(Style.EXTENDED, 5, 1, 1))
        assertEquals(Layout(9, 1, 3, true), HomeDockStyle.inner(Style.EXTENDED, 9, 2, 3))
        // Two rows + pages: two rows, at least two pages; icons kept
        assertEquals(Layout(5, 2, 2, false), HomeDockStyle.inner(Style.TWO_ROWS, 5, 1, 1))
        assertEquals(Layout(7, 2, 4, false), HomeDockStyle.inner(Style.TWO_ROWS, 7, 1, 4))
        // What Settings shows as set by the style, and the sliders' minimums
        assertTrue(HomeDockStyle.fixes(Style.EXTENDED, Setting.ROWS))
        assertTrue(HomeDockStyle.fixes(Style.EXTENDED, Setting.WIDTH))
        assertFalse(HomeDockStyle.fixes(Style.EXTENDED, Setting.ICONS))
        assertTrue(HomeDockStyle.fixes(Style.TWO_ROWS, Setting.ROWS))
        assertFalse(HomeDockStyle.fixes(Style.TWO_ROWS, Setting.PAGES))
        for (s in Setting.entries) assertFalse(HomeDockStyle.fixes(Style.STANDARD, s))
        assertEquals(6, HomeDockStyle.minimum(Style.EXTENDED, Setting.ICONS))
        assertEquals(2, HomeDockStyle.minimum(Style.TWO_ROWS, Setting.PAGES))
        assertEquals(3, HomeDockStyle.minimum(Style.STANDARD, Setting.ICONS))
        assertEquals(1, HomeDockStyle.minimum(Style.STANDARD, Setting.PAGES))
    }
    @Test
    fun positionAndRankRoundTrip() {
        for (style in allStyles) for (icons in 3..10) for (rows in 1..2) for (pages in 1..5) {
            val layout = HomeDockStyle.inner(style, icons, rows, pages)
            for (rank in 0 until layout.capacity) {
                val (page, x, y) = HomeDockStyle.position(rank, layout).toList()
                assertTrue(page < layout.pages && x < layout.icons && y < layout.rows)
                assertEquals(rank, HomeDockStyle.rank(page, x, y, layout))
            }
        }
    }

    @Test
    fun itemsKeepTheirOrderAndAreNeverLostAcrossSwitches() {
        // 12 dock items, ranks 0..11 (gaps allowed); switch through every style and count
        val ranks = listOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11)
        val sequence = listOf(
            Triple(Style.STANDARD, 5, 1), Triple(Style.EXTENDED, 5, 1), Triple(Style.TWO_ROWS, 5, 1),
            Triple(Style.STANDARD, 3, 1), Triple(Style.EXTENDED, 10, 1), Triple(Style.TWO_ROWS, 7, 2),
            Triple(Style.STANDARD, 5, 1),
        )
        for ((style, icons, pages) in sequence) {
            val layout = HomeDockStyle.inner(style, icons, 1, pages)
            val shown = HomeDockStyle.shown(ranks, layout)
            // Shown in rank order (reading order across rows and pages), and exactly those that fit
            assertEquals(ranks.filter { it < layout.capacity }, shown)
            val positions = shown.map { HomeDockStyle.position(it, layout).toList() }
            assertEquals(positions.size, positions.toSet().size) // no two items in one cell
            val readingOrder = positions.map { (p, x, y) -> (p * layout.rows + y) * layout.icons + x }
            assertEquals(readingOrder.sorted(), readingOrder)
            // The rest are hidden on this screen, not removed: the database still holds every rank
            val cover = Layout(5, 1, pages, false)
            val slots = HomeDockStyle.databaseSlots(cover, layout, icons)
            assertTrue(slots >= layout.capacity && slots >= cover.capacity)
        }
        // Back on the starting dock, the same items in the same places
        val start = HomeDockStyle.inner(Style.STANDARD, 5, 1, 1)
        assertEquals(listOf(0, 1, 2, 3, 4), HomeDockStyle.shown(ranks, start))
    }

    @Test
    fun eachScreenFollowsItsOwnCount() {
        // Cover 5 icons x 1 row, inner Two rows + pages with 7 icons: the same ranks
        val ranks = (0 until 20).toList()
        val cover = Layout(5, 1, 1, false)
        val inner = HomeDockStyle.inner(Style.TWO_ROWS, 7, 1, 1)
        assertEquals((0 until 5).toList(), HomeDockStyle.shown(ranks, cover))
        assertEquals((0 until 20).toList(), HomeDockStyle.shown(ranks, inner).take(20))
        // The cover's items are the inner screen's first ones, in the same order
        assertEquals(HomeDockStyle.shown(ranks, cover), HomeDockStyle.shown(ranks, inner).take(5))
        // The database holds what the larger dock shows (an item dropped there is never past it)
        assertEquals(inner.capacity, HomeDockStyle.databaseSlots(cover, inner, 7))
        assertEquals(10, HomeDockStyle.databaseSlots(Layout(5, 2, 1, false), HomeDockStyle.inner(Style.STANDARD, 5, 2, 1), 5))
        // Never less than the inner screen's Dock icons, as before
        assertEquals(8, HomeDockStyle.databaseSlots(Layout(5, 1, 1, false), null, 8))
        assertFalse(HomeDockStyle.isShown(-1, inner))
    }

    // ---- the other styles (Alex 31 Dec 21:31 "do them"): Extended row with the search bar in the
    // row (A), Swipe-up tray (B), Split dock (C), Two rows + pages resting at one row (D). Layout
    // math only; every style keeps the dock's ranks and never drops one from the database ----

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
        // default options: the split dock shows recents
        val splitDefault = HomeDockStyle.inner(Style.SPLIT, 5, 1, 2, Options.DEFAULT)
        assertTrue(splitDefault.split && splitDefault.splitRecents > 0)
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
}
