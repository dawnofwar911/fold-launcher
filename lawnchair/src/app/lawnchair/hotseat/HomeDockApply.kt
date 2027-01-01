package app.lawnchair.hotseat

/**
 * Origami: how the inner screen's Dock style ([HomeDockStyle]) is applied to the real home dock
 * (`DeviceProfile`, `Hotseat`, `HotseatPagedView`). Pure, so the decisions are unit tested
 * (HomeDockApplyTest); docs/HOME_DOCK.md "Applying a style".
 *
 * Found on Alex's Fold (1 Jan 2027 recording): picking a style stored it and rebuilt the dock, but
 * - **Extended row** showed Dock icons (6) in the middle, not across the screen: the spacing between
 *   dock icons is capped at the hotseat spec's largest icon gap, so a full-width row fell back to
 *   the usual width. A full-width row now spreads its icons with no cap ([borderSpace]).
 * - **Split dock** (and Extended row's Search bar in the row) left the bar above the icons: the bar
 *   only went into the row on Launcher3's *scalable* grids, and the hotseat's widths were only worked
 *   out there. Origami lays that row out itself (HomeDockSplit, the inline bar's width), so the
 *   grid's kind no longer decides it ([searchInRow], [sizesHotseat]).
 * - **Two rows + pages** drew the next dock page right beside the current one (the dock is narrower
 *   than the screen and nothing clipped its pages), so it looked like one long row of duplicates.
 *   A paged dock now draws only its current page ([clipsPages]).
 */
object HomeDockApply {

    /** Log tag of the one line per applied style (`dock style: applied ...`). */
    const val TAG = "FoldHomeDock"

    /**
     * Whether the style puts the search bar in the dock's row on this screen: Extended row with
     * Search bar in the row, or Split dock; only with a search bar, the dock along the bottom and no
     * taskbar. The grid being scalable or not doesn't matter (it used to, so Split did nothing there).
     */
    @JvmStatic
    fun searchInRow(
        layout: HomeDockStyle.Layout?,
        qsbEnabled: Boolean,
        taskbar: Boolean,
        fixedLandscape: Boolean,
        verticalBar: Boolean,
        qsbHeightPx: Int,
    ): Boolean = layout != null &&
        layout.inlineSearch &&
        qsbEnabled &&
        !taskbar &&
        !fixedLandscape &&
        !verticalBar &&
        qsbHeightPx > 0

    /**
     * Whether the hotseat's width and icon spacing are worked out for this dock (Launcher3 only does
     * it on scalable grids): always there, and for a style that needs them (full width or the bar in
     * the row) on any grid. Standard and the one-row styles keep exactly what they had.
     */
    @JvmStatic
    fun sizesHotseat(scalableGrid: Boolean, layout: HomeDockStyle.Layout?): Boolean =
        scalableGrid || (layout != null && (layout.fullWidth || layout.inlineSearch))

    /**
     * The gap between dock icons across [widthPx]: what's left after the [icons] over the gaps
     * ([icons] - 1 + [extraBorders]), at most [maxSpacePx] (the spec's largest gap) except for a
     * [fullWidth] row (Extended row), which spreads over the whole width. Never negative.
     */
    @JvmStatic
    fun borderSpace(widthPx: Float, iconSizePx: Int, icons: Int, extraBorders: Int, maxSpacePx: Int, fullWidth: Boolean): Int {
        val borders = icons - 1 + extraBorders
        if (borders <= 0) return 0
        val space = ((widthPx - iconSizePx.toFloat() * icons) / borders).toInt()
        return if (fullWidth) maxOf(0, space) else minOf(space, maxSpacePx)
    }

    /** Whether a dock with [pageCount] pages draws only its current page (no neighbour beside it). */
    @JvmStatic
    fun clipsPages(pageCount: Int): Boolean = pageCount > 1

    /** Where the search bar sits, for the log line. */
    @JvmStatic
    fun searchPlace(qsbEnabled: Boolean, inRow: Boolean, aboveDock: Boolean): String = when {
        !qsbEnabled -> "off"
        inRow -> "row"
        aboveDock -> "above"
        else -> "below"
    }

    /**
     * The one log line for the dock as laid out (`dock style: applied <style> ...`), so a report
     * can say what home really did with the picked style.
     */
    @JvmStatic
    fun describe(
        style: HomeDockStyle.Style,
        layout: HomeDockStyle.Layout,
        shownIcons: Int,
        rows: Int,
        pages: Int,
        search: String,
        split: Boolean,
        tray: Boolean,
        borderPx: Int,
        dockWidthPx: Int,
        screenWidthPx: Int,
        scalableGrid: Boolean,
    ): String = buildString {
        append("dock style: applied ").append(style.key)
        append(" icons=").append(shownIcons)
        append(" rows=").append(rows)
        append(" pages=").append(pages)
        append(" fullWidth=").append(layout.fullWidth)
        append(" search=").append(search)
        append(" split=").append(split)
        if (split) append(" recents=").append(layout.splitRecents)
        append(" tray=").append(tray)
        if (tray) append(" trayRanks=").append(layout.trayRanks)
        append(" gap=").append(borderPx).append("px")
        append(" width=").append(dockWidthPx).append('/').append(screenWidthPx).append("px")
        append(" scalableGrid=").append(scalableGrid)
    }

    /**
     * What the log line says is missing compared with the style's own picture (empty = as drawn in
     * the picker): a style that asked for something the dock couldn't do here is named in the log.
     */
    @JvmStatic
    fun missing(layout: HomeDockStyle.Layout, searchInRowApplied: Boolean, trayApplied: Boolean, rows: Int, pages: Int): List<String> {
        val out = ArrayList<String>()
        if (layout.inlineSearch && !searchInRowApplied) out += "search bar in the row"
        if (layout.hasTray && !trayApplied) out += "tray"
        if (rows != layout.rows) out += "rows ${layout.rows}"
        if (pages != layout.pages) out += "pages ${layout.pages}"
        return out
    }
}
