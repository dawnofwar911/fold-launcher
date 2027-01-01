package app.lawnchair.layouts

/**
 * Where a newly installed app's icon goes on a home layout (see InstallPlacementTest).
 *
 * 1 Jan 2027 19:39 (Alex, #117 build 523, separate home screens): an app installed while unfolded
 * went to the inner screen (right) but on a brand-new page, not the first free cell of an inner
 * page. Launcher3 skips page 0 entirely while the Glance is pinned to it (its first page was the
 * QSB's). The inner screen starts as one page under the Glance ("Start inner screen fresh"), so
 * every install made a new page. On the inner layout page 0 is now searched like any other page,
 * below its Glance rows (which stay free); the cover keeps Launcher3's rule exactly.
 */
object InstallPlacement {

    /** Whether the search skips page [firstPage] altogether (Launcher3: while the Glance is pinned). */
    @JvmStatic
    fun skipsFirstPage(separate: Boolean, layout: Int, glancePinned: Boolean): Boolean =
        glancePinned && !(separate && layout == HomeLayouts.INNER)

    /** The top rows kept free on a page: the every-page Glance's or that page's own, the larger. */
    @JvmStatic
    fun reservedRows(everyPageRows: Int, pageRows: Int): Int = maxOf(everyPageRows, pageRows, 0)

    /**
     * The first page of [pages] (in their order) where [fits] finds room, skipping [firstPage]
     * when [skipFirst]; null when none has room (the caller adds a page at the end).
     */
    @JvmStatic
    fun firstPageWithRoom(
        pages: IntArray,
        skipFirst: Boolean,
        firstPage: Int,
        fits: java.util.function.IntPredicate,
    ): Int? {
        for (page in pages) {
            if (skipFirst && page == firstPage) continue
            if (fits.test(page)) return page
        }
        return null
    }
}
