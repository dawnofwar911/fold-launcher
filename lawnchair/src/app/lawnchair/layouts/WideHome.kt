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

package app.lawnchair.layouts

/**
 * Origami: the inner screen's home as one wide page (separate-layouts plan v2, M2; pure,
 * SeparateLayoutsBindTest).
 *
 * With "Same home screen on both screens" on (the default, and the only state while
 * [SeparateLayouts.AVAILABLE] is false) every answer here is Launcher3's own: the inner screen
 * pairs pages 0+1, 2+3 on two panels and both screens share the cover's grid.
 *
 * With it off, the inner screen shows its own layout ([HomeLayouts.INNER], table
 * `favorites_inner`) as **one wide page**: one panel across the whole screen, no page pairing,
 * its own grid (by default today's rows and twice today's columns, so the migration's paired
 * pages fit exactly). `DeviceProperties.isTwoPanels` is not touched: it also picks the inner
 * screen's dock, drawer, folder and widget-picker specs, which stay as they are. Only the home
 * workspace asks [isWideHome] (`DeviceProfile.isWideHome()`).
 */
object WideHome {

    /** Whether the home workspace is one wide page: inner screen (two panels) and separate on. */
    @JvmStatic
    fun isWideHome(isTwoPanels: Boolean, separateOn: Boolean): Boolean = isTwoPanels && separateOn

    /** Whether the home workspace pairs pages on two panels (Launcher3's two-panel home). */
    @JvmStatic
    fun pairsPages(isTwoPanels: Boolean, wideHome: Boolean): Boolean = isTwoPanels && !wideHome

    /** Panels the home workspace shows side by side: 2 when paired, else 1 (wide or cover). */
    @JvmStatic
    fun panelCount(isTwoPanels: Boolean, wideHome: Boolean): Int =
        if (pairsPages(isTwoPanels, wideHome)) 2 else 1

    /**
     * Whether the paper unfold turns home as two panels (each page turns about the hinge as one
     * sheet, pages currentPage and currentPage + 1) or as one page (each item turns about the
     * shared hinge line, left items on the left half, right items on the right). Same question
     * as [pairsPages]: on the wide inner page there is one page across the hinge.
     *
     * Bug (M3 test APK, Alex 1 Jan): the unfold asked `isTwoPanels` (the device), so the wide
     * inner page was turned whole as the *right* panel about its own middle, and its neighbour
     * page was posed too: every item swung one way (left to right) and only the middle ones,
     * near the pivot, looked right. With the layouts shared this is exactly `isTwoPanels`.
     */
    @JvmStatic
    fun unfoldTwoPanels(isTwoPanels: Boolean, wideHome: Boolean): Boolean = pairsPages(isTwoPanels, wideHome)

    /** The workspace pages the paper unfold moves, from the page in front. */
    @JvmStatic
    fun unfoldPages(currentPage: Int, twoPanels: Boolean): List<Int> =
        if (twoPanels) listOf(currentPage, currentPage + 1) else listOf(currentPage)

    /**
     * The "unfold anim:" log line: pieces posed, the layout home shows, whether that layout was
     * bound for this screen on the fold (separate on: each screen binds its own layout), and how
     * the run turns it.
     */
    @JvmStatic
    fun unfoldAnimLine(views: Int, separateOn: Boolean, wideHome: Boolean, twoPanels: Boolean): String =
        "unfold anim: views=$views layout=${if (wideHome) "inner" else if (separateOn) "cover" else "shared"} " +
            "rebound=$separateOn mode=${if (twoPanels) "two panels" else "one page"}"

    /** The layout the screen in use shows: the inner one only on the inner screen with separate on. */
    @JvmStatic
    fun shownLayout(isTwoPanels: Boolean, separateOn: Boolean): Int =
        if (isWideHome(isTwoPanels, separateOn)) HomeLayouts.INNER else HomeLayouts.COVER

    /**
     * The inner layout's columns: the stored value when there is one (M5's setting), else twice
     * the cover's (the two panels of today's inner screen side by side). Never below the cover's.
     */
    @JvmStatic
    fun innerColumns(coverColumns: Int, stored: Int): Int =
        if (stored > 0) stored.coerceAtLeast(1) else (coverColumns * 2).coerceAtLeast(1)

    /** The inner layout's rows: the stored value when there is one, else the cover's. */
    @JvmStatic
    fun innerRows(coverRows: Int, stored: Int): Int =
        if (stored > 0) stored.coerceAtLeast(1) else coverRows.coerceAtLeast(1)

    /**
     * The grid (columns, rows) the home pages of the screen in use have: the cover's grid, except
     * on the wide inner page.
     */
    @JvmStatic
    fun homeGrid(wideHome: Boolean, coverColumns: Int, coverRows: Int, storedInnerColumns: Int, storedInnerRows: Int): IntArray =
        if (wideHome) intArrayOf(innerColumns(coverColumns, storedInnerColumns), innerRows(coverRows, storedInnerRows))
        else intArrayOf(coverColumns, coverRows)

    /**
     * The grid the loader checks a row of [layout] against. The cover's rows (and, with separate
     * off, every row) use the cover's grid, as Launcher3 does; inner rows use the inner grid, so a
     * wide-page item at x >= the cover's columns is in bounds (M1 could only skip those).
     */
    @JvmStatic
    fun gridForLayout(layout: Int, separateOn: Boolean, coverColumns: Int, coverRows: Int, storedInnerColumns: Int, storedInnerRows: Int): IntArray =
        homeGrid(separateOn && layout == HomeLayouts.INNER, coverColumns, coverRows, storedInnerColumns, storedInnerRows)

    /**
     * Whether the top row(s) of page [screenId] of [layout] are kept for the pinned Glance, given
     * what the Glance settings ask for today ([pinned], [everyPage], [pairedFullWidth]: a
     * full-width Glance spanning the inner screen's two panels, which reserves page 1 too).
     *
     * Separate off: exactly today's rule. Separate on: each layout has only its own pages, none
     * paired, so a pinned Glance keeps rows on page 0 only (the cover's page 1 keeps nothing: the
     * empty Glance rows there become free cells; nothing moves) and "every page" keeps them on
     * every page of either layout.
     */
    @JvmStatic
    fun reservesGlanceRows(
        separateOn: Boolean,
        screenId: Int,
        pinned: Boolean,
        everyPage: Boolean,
        pairedFullWidth: Boolean,
    ): Boolean = when {
        everyPage -> true
        !pinned -> false
        screenId == FIRST_SCREEN -> true
        else -> !separateOn && screenId == SECOND_SCREEN && pairedFullWidth
    }

    /**
     * The pinned Glance's width in cells. Shared layouts: the cover's columns (one panel; a
     * full-width Glance on two panels is drawn by the overlay across the pair). Wide inner page:
     * full width is the whole wide page, normal width one cover page's worth of columns.
     */
    @JvmStatic
    fun glanceSpanX(wideHome: Boolean, fullWidth: Boolean, coverColumns: Int, homeColumns: Int): Int = when {
        !wideHome -> coverColumns
        fullWidth -> homeColumns
        else -> minOf(coverColumns, homeColumns)
    }

    /**
     * Whether the Glance floats in the overlay. Shared layouts: as today ([overlayWanted]: every
     * page, or full width across the two panels). Wide inner page: only for every page; a
     * full-width pinned Glance is simply a wide item in page 0's grid (no pair to span).
     */
    @JvmStatic
    fun usesGlanceOverlay(wideHome: Boolean, everyPage: Boolean, overlayWanted: Boolean): Boolean =
        overlayWanted && (everyPage || !wideHome)

    /**
     * The largest home grid (columns, rows) of either screen: how far a widget may grow. Shared
     * layouts: the cover's grid (the one grid both screens use). Separate: the larger of the
     * cover's and the inner page's, each way.
     */
    @JvmStatic
    fun largestGrid(separateOn: Boolean, coverColumns: Int, coverRows: Int, innerColumns: Int, innerRows: Int): IntArray =
        if (!separateOn) intArrayOf(coverColumns, coverRows)
        else intArrayOf(maxOf(coverColumns, innerColumns), maxOf(coverRows, innerRows))

    /**
     * The smallest home grid of either screen: the default size a new widget takes, so it fits
     * on the screen it is dropped on whichever that is. Shared layouts: the cover's grid.
     */
    @JvmStatic
    fun smallestGrid(separateOn: Boolean, coverColumns: Int, coverRows: Int, innerColumns: Int, innerRows: Int): IntArray =
        if (!separateOn) intArrayOf(coverColumns, coverRows)
        else intArrayOf(minOf(coverColumns, innerColumns), minOf(coverRows, innerRows))

    const val FIRST_SCREEN = 0
    const val SECOND_SCREEN = 1
}
