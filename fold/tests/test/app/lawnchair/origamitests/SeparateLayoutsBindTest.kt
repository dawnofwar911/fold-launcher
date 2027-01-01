package app.lawnchair.origamitests

import app.lawnchair.foldmotion.FoldBindTiming
import app.lawnchair.layouts.HomeLayouts
import app.lawnchair.layouts.HomeLayouts.COVER
import app.lawnchair.layouts.HomeLayouts.INNER
import app.lawnchair.layouts.LayoutBindSet
import app.lawnchair.layouts.SeparateLayouts
import app.lawnchair.layouts.WideHome
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Separate home screens, the inner layout itself (separate-layouts plan v2, M2; `WideHome`,
 * `LayoutBindSet`, `HomeLayouts.layoutForAddedItem`): with "Same home screen on both screens" on
 * (the only state in M2: the switch still can't be turned on) every answer is Launcher3's own:
 * the inner screen pairs pages on two panels, both screens use the cover's grid, the Glance keeps
 * today's rows, every item is bound and nothing is prepared. With it on, the inner screen is one
 * wide page with its own grid, a bind shows only the shown screen's layout, the other layout is
 * prepared ahead and used only while the model is unchanged, and new items land in the layout
 * they are added to.
 */
class SeparateLayoutsBindTest {

    private data class Item(val id: Int, val layout: Int, val container: Int = -100)

    // ---- Unfold animation on the wide inner page (M3 test APK bug, 1 Jan) ----

    @Test fun unfoldTurnsTheWideInnerPageAsOnePageAboutTheHinge() {
        // Separate on, inner screen: one wide page, only the page in front moves
        assertFalse(WideHome.unfoldTwoPanels(isTwoPanels = true, wideHome = true))
        assertEquals(listOf(3), WideHome.unfoldPages(3, twoPanels = false))
        assertEquals(
            "unfold anim: views=12 layout=inner rebound=true mode=one page",
            WideHome.unfoldAnimLine(12, separateOn = true, wideHome = true, twoPanels = false),
        )
    }

    @Test fun unfoldWithSameHomeScreenIsUnchangedTwoPanels() {
        // Same home screen: exactly isTwoPanels, the pair in front moves as before
        assertTrue(WideHome.unfoldTwoPanels(isTwoPanels = true, wideHome = false))
        assertFalse(WideHome.unfoldTwoPanels(isTwoPanels = false, wideHome = false))
        assertEquals(listOf(2, 3), WideHome.unfoldPages(2, twoPanels = true))
        assertEquals(
            "unfold anim: views=20 layout=shared rebound=false mode=two panels",
            WideHome.unfoldAnimLine(20, separateOn = false, wideHome = false, twoPanels = true),
        )
    }

    // ---- M3: the switch can be turned on (Settings), default same home screen ----

    @Test fun theSwitchCanBeTurnedOnFromM3() {
        assertTrue("M3 adds the migration and the Settings row", SeparateLayouts.AVAILABLE)
    }

    @Test fun offTheInnerScreenStaysTwoPairedPanelsWithTheCoversGrid() {
        assertFalse(WideHome.isWideHome(isTwoPanels = true, separateOn = false))
        assertTrue(WideHome.pairsPages(isTwoPanels = true, wideHome = false))
        assertEquals(2, WideHome.panelCount(isTwoPanels = true, wideHome = false))
        assertEquals(1, WideHome.panelCount(isTwoPanels = false, wideHome = false))
        assertEquals(COVER, WideHome.shownLayout(isTwoPanels = true, separateOn = false))
        assertArrayEquals(intArrayOf(5, 7), WideHome.homeGrid(false, 5, 7, 14, 9))
        assertArrayEquals(intArrayOf(5, 7), WideHome.gridForLayout(INNER, false, 5, 7, 14, 9))
    }

    @Test fun offEveryItemIsBoundAndCallbacksReachEverything() {
        val items = listOf(Item(1, COVER), Item(2, INNER), Item(3, COVER))
        assertEquals(items, LayoutBindSet.select(items, separateOn = false, shownLayout = INNER) { it.layout })
        assertTrue(LayoutBindSet.shows(false, COVER, INNER))
        assertTrue(LayoutBindSet.shows(false, INNER, COVER))
    }

    @Test fun offNewItemsAreAlwaysTheCovers() {
        assertEquals(COVER, HomeLayouts.layoutForAddedItem(false, INNER, INNER))
        assertEquals(COVER, HomeLayouts.layoutForAddedItem(false, INNER, null))
    }

    @Test fun offTheGlanceKeepsTodaysRows() {
        // pinned: page 0; a full-width Glance on the inner screen's two panels also keeps page 1
        assertTrue(WideHome.reservesGlanceRows(false, 0, pinned = true, everyPage = false, pairedFullWidth = false))
        assertFalse(WideHome.reservesGlanceRows(false, 1, pinned = true, everyPage = false, pairedFullWidth = false))
        assertTrue(WideHome.reservesGlanceRows(false, 1, pinned = true, everyPage = false, pairedFullWidth = true))
        assertFalse(WideHome.reservesGlanceRows(false, 2, pinned = true, everyPage = false, pairedFullWidth = true))
        assertTrue(WideHome.reservesGlanceRows(false, 3, pinned = false, everyPage = true, pairedFullWidth = false))
        assertFalse(WideHome.reservesGlanceRows(false, 0, pinned = false, everyPage = false, pairedFullWidth = false))
    }

    // ---- Widget span limits and the every-page Glance on the wide page (M2 4/n) ----

    @Test fun widgetLimitsAreTheCoverGridWhileOff() {
        assertArrayEquals(intArrayOf(4, 6), WideHome.largestGrid(false, 4, 6, 8, 6))
        assertArrayEquals(intArrayOf(4, 6), WideHome.smallestGrid(false, 4, 6, 8, 6))
    }

    @Test fun widgetsGrowToTheWidePageAndDefaultToTheSmallerGrid() {
        assertArrayEquals(intArrayOf(8, 6), WideHome.largestGrid(true, 4, 6, 8, 6))
        assertArrayEquals(intArrayOf(4, 6), WideHome.smallestGrid(true, 4, 6, 8, 6))
        // each way on its own (an inner grid with fewer rows than the cover)
        assertArrayEquals(intArrayOf(8, 6), WideHome.largestGrid(true, 4, 6, 8, 5))
        assertArrayEquals(intArrayOf(4, 5), WideHome.smallestGrid(true, 4, 6, 8, 5))
    }

    @Test fun everyPageGlanceFloatsOnTheWidePageWithoutAPair() {
        // every page: the overlay, on the wide page too (one slot per page, no pair to span)
        assertTrue(WideHome.usesGlanceOverlay(wideHome = true, everyPage = true, overlayWanted = true))
        // full width at the top of page 0: a wide item in the grid, no overlay
        assertFalse(WideHome.usesGlanceOverlay(wideHome = true, everyPage = false, overlayWanted = true))
        // the slot is the whole wide page for full width, one cover page's worth otherwise
        assertEquals(8, WideHome.glanceSpanX(wideHome = true, fullWidth = true, coverColumns = 4, homeColumns = 8))
        assertEquals(4, WideHome.glanceSpanX(wideHome = true, fullWidth = false, coverColumns = 4, homeColumns = 8))
        // every page of either layout keeps the Glance rows
        assertTrue(WideHome.reservesGlanceRows(true, 3, pinned = false, everyPage = true, pairedFullWidth = false))
    }

    // ---- One wide inner page ----

    @Test fun onTheInnerScreenIsOneWidePage() {
        assertTrue(WideHome.isWideHome(isTwoPanels = true, separateOn = true))
        assertFalse(WideHome.pairsPages(isTwoPanels = true, wideHome = true))
        assertEquals(1, WideHome.panelCount(isTwoPanels = true, wideHome = true))
        assertEquals(INNER, WideHome.shownLayout(isTwoPanels = true, separateOn = true))
        // the cover is never wide
        assertFalse(WideHome.isWideHome(isTwoPanels = false, separateOn = true))
        assertEquals(COVER, WideHome.shownLayout(isTwoPanels = false, separateOn = true))
    }

    @Test fun theInnerGridDefaultsToTodaysTwoPanelsSideBySide() {
        assertArrayEquals(intArrayOf(10, 7), WideHome.homeGrid(true, 5, 7, 0, 0))
        // the fine grid counts sub-cells: x24 on a 5x7 grid
        assertArrayEquals(intArrayOf(240, 168), WideHome.homeGrid(true, 120, 168, 0, 0))
        // a stored inner grid (M5's setting) wins
        assertArrayEquals(intArrayOf(8, 6), WideHome.homeGrid(true, 5, 7, 8, 6))
        assertEquals(10, WideHome.innerColumns(5, -3))
    }

    @Test fun theLoaderChecksInnerRowsAgainstTheInnerGrid() {
        // x = 7 on a 5-column cover grid is out of bounds; on the 10-column wide page it is in
        val inner = WideHome.gridForLayout(INNER, true, 5, 7, 0, 0)
        assertEquals(10, inner[0])
        assertTrue(7 + 2 <= inner[0])
        assertArrayEquals(intArrayOf(5, 7), WideHome.gridForLayout(COVER, true, 5, 7, 0, 0))
    }

    @Test fun onTheCoversSecondPageKeepsNoGlanceRows() {
        // the paired page-1 reservation goes on both screens: nothing moves, the rows become free
        assertTrue(WideHome.reservesGlanceRows(true, 0, pinned = true, everyPage = false, pairedFullWidth = true))
        assertFalse(WideHome.reservesGlanceRows(true, 1, pinned = true, everyPage = false, pairedFullWidth = true))
        // every page stays every page
        assertTrue(WideHome.reservesGlanceRows(true, 1, pinned = false, everyPage = true, pairedFullWidth = false))
    }

    @Test fun theGlanceOnTheWidePageIsAWideItemNotAPairedOverlay() {
        // shared layouts: today's width and overlay, whatever the wide answers would be
        assertEquals(5, WideHome.glanceSpanX(false, fullWidth = true, coverColumns = 5, homeColumns = 10))
        assertTrue(WideHome.usesGlanceOverlay(false, everyPage = false, overlayWanted = true))
        assertFalse(WideHome.usesGlanceOverlay(false, everyPage = false, overlayWanted = false))
        // wide page: full width is the whole page, normal width one cover page's worth
        assertEquals(10, WideHome.glanceSpanX(true, fullWidth = true, coverColumns = 5, homeColumns = 10))
        assertEquals(5, WideHome.glanceSpanX(true, fullWidth = false, coverColumns = 5, homeColumns = 10))
        assertEquals(4, WideHome.glanceSpanX(true, fullWidth = false, coverColumns = 5, homeColumns = 4))
        // a full-width pinned Glance doesn't float on the wide page; every page still does
        assertFalse(WideHome.usesGlanceOverlay(true, everyPage = false, overlayWanted = true))
        assertTrue(WideHome.usesGlanceOverlay(true, everyPage = true, overlayWanted = true))
    }

    // ---- Bind per layout ----

    @Test fun onABindShowsOnlyTheShownLayoutFolderContentsIncluded() {
        val folder = Item(10, INNER)
        val child = Item(11, INNER, container = 10)
        val items = listOf(Item(1, COVER), folder, child, Item(2, COVER, container = -101), Item(3, INNER, container = -101))
        val inner = LayoutBindSet.select(items, true, INNER) { it.layout }
        assertEquals(listOf(folder, child, Item(3, INNER, container = -101)), inner)
        val cover = LayoutBindSet.select(items, true, COVER) { it.layout }
        assertEquals(listOf(Item(1, COVER), Item(2, COVER, container = -101)), cover)
        assertEquals(items.size, inner.size + cover.size)
    }

    @Test fun onAlexsLayoutCopiedSplitsIntoTwoWholeLayouts() {
        val cover = LayoutFixtures.load("alex-cover-5x7").items.map { Item(it.id, COVER, it.container) }
        val inner = cover.map { Item(it.id + 1000, INNER, if (it.container >= 0) it.container + 1000 else it.container) }
        val all = cover + inner
        assertEquals(cover, LayoutBindSet.select(all, true, COVER) { it.layout })
        assertEquals(inner, LayoutBindSet.select(all, true, INNER) { it.layout })
        // every folder child is bound with its folder
        val innerIds = inner.map { it.id }.toSet()
        inner.filter { it.container >= 0 }.forEach { assertTrue("child ${it.id}", it.container in innerIds) }
    }

    @Test fun onCallbacksReachOnlyTheShownLayout() {
        assertTrue(LayoutBindSet.shows(true, INNER, INNER))
        assertFalse(LayoutBindSet.shows(true, INNER, COVER))
        assertFalse(LayoutBindSet.shows(true, COVER, INNER))
    }

    // ---- Preload ----

    @Test fun aPreparedSetIsUsedOnlyWhileTheModelIsUnchanged() {
        val cache = LayoutBindSet.Cache<List<Int>>()
        val key = LayoutBindSet.Key(version = 3, modification = 12, layout = INNER)
        val set = LayoutBindSet.Prepared(key, listOf(1, 2), tookMs = 2)
        cache.put(set)
        assertSame(set, cache.get(key))
        assertTrue(cache.has(key))
        // an add, remove or update since, or a new load: stale, the bind makes the set again
        assertNull(cache.get(key.copy(modification = 13)))
        assertNull(cache.get(key.copy(version = 4)))
        // the other layout has its own slot
        assertNull(cache.get(key.copy(layout = COVER)))
        val cover = LayoutBindSet.Prepared(key.copy(layout = COVER), listOf(3), 1)
        cache.put(cover)
        assertNotNull(cache.get(key))
        assertSame(cover, cache.get(key.copy(layout = COVER)))
        // a newer set replaces the old one of its layout
        val newer = LayoutBindSet.Prepared(key.copy(modification = 13), listOf(1), 1)
        cache.put(newer)
        assertNull(cache.get(key))
        assertSame(newer, cache.get(key.copy(modification = 13)))
        cache.clear()
        assertFalse(cache.has(key.copy(modification = 13)))
    }

    @Test fun theNextFoldPreparesTheOtherLayout() {
        assertEquals(INNER, LayoutBindSet.otherLayout(COVER))
        assertEquals(COVER, LayoutBindSet.otherLayout(INNER))
    }

    @Test fun theFoldTimingLineSaysWhetherTheSetWasPreloaded() {
        assertEquals("inner layout preloaded (84 of 168 items)", LayoutBindSet.planNote(INNER, true, 84, 168, 3))
        assertEquals("cover layout built 4 ms (84 of 168 items)", LayoutBindSet.planNote(COVER, false, 84, 168, 4))
        val t = FoldBindTiming("relayout", 0L, 8.3f)
        assertFalse(t.line().contains("bind items"))
        t.plan = "inner layout preloaded (84 of 168 items)"
        val line = t.line()
        assertTrue(line, line.contains("; bind items: inner layout preloaded (84 of 168 items); frames: "))
    }

    // ---- New items ----

    @Test fun onNewItemsLandInTheLayoutTheyAreAddedTo() {
        // dropped on the wide inner page by the launcher's writer
        assertEquals(INNER, HomeLayouts.layoutForAddedItem(true, INNER, null))
        // into a folder: the folder's layout, whatever screen the writer works for
        assertEquals(COVER, HomeLayouts.layoutForAddedItem(true, INNER, COVER))
        assertEquals(INNER, HomeLayouts.layoutForAddedItem(true, COVER, INNER))
        // the model's own background writers add to the cover until M4 stamps the install queue
        assertEquals(COVER, HomeLayouts.layoutForAddedItem(true, COVER, null))
    }
}
