package app.lawnchair.origamitests

import app.lawnchair.hotseat.HomeDockStyle
import app.lawnchair.hotseat.HomeDockStyle.Layout
import app.lawnchair.hotseat.HomeDockStyle.Setting
import app.lawnchair.hotseat.HomeDockStyle.Style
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
    fun switchingBackGivesTheSameDock() {
        // Nothing is stored by a style, so Standard after any style is the stored settings again
        for (style in allStyles) for (icons in 3..10) for (rows in 1..2) for (pages in 1..5) {
            HomeDockStyle.inner(style, icons, rows, pages)
            assertEquals(Layout(icons, rows, pages, false), HomeDockStyle.inner(Style.STANDARD, icons, rows, pages))
        }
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

    @Test
    fun dockStyleIsInnerScreenOnly() {
        // One value, no __inner copy, never a difference between the screens
        assertTrue(HomeDockStyle.KEY in ScreenOnly.INNER)
        assertEquals(ScreenScope.Screen.INNER, ScreenOnly.screenOf(HomeDockStyle.KEY))
    }
}
