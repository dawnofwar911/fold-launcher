package app.lawnchair.hotseat

/**
 * Origami: the home screen dock's **Dock style** on the inner screen (Dock › Icons › Dock style;
 * docs/HOME_DOCK.md). Pure, so it is unit tested (HomeDockStyleTest).
 *
 * A style never has settings of its own: it reuses Dock icons, Dock rows, Dock pages and Dock width.
 * What a style needs from them is *derived* here every time the layout is built, never written back
 * to the stored settings, so it is never a difference between the screens (no differs dot, not in
 * "N settings differ") and switching back to Standard gives every stored value back as it was.
 *
 * Dock items: the dock is one ordered list of items (each item's rank, Launcher3's hotseat
 * `screenId`). A style or a count only changes how many ranks fit on this screen and how they wrap
 * into rows and pages: rank r goes to page r / (icons × rows), then row and column in reading
 * order. Nothing is renumbered, moved or deleted: an item past what fits is kept in the database
 * and simply not drawn on this screen ([isShown]); it is drawn again when the count or style lets it
 * fit, and the cover and inner screen each show what their own count fits.
 */
object HomeDockStyle {

    /** Stored values (pref_foldHomeDockStyle); unknown values read as [Style.STANDARD]. */
    enum class Style(val key: String) {
        /** Today's dock: exactly Dock icons / rows / pages / width. */
        STANDARD("standard"),

        /** A: one row across the whole inner screen; at least [EXTENDED_MIN_ICONS] icons. */
        EXTENDED("extended"),

        /** D: two rows, and pages to swipe between (at least [TWO_ROWS_MIN_PAGES]). */
        TWO_ROWS("two_rows"),
        ;

        companion object {
            @JvmStatic
            fun of(key: String?): Style = entries.firstOrNull { it.key == key } ?: STANDARD
        }
    }

    const val KEY = "pref_foldHomeDockStyle"
    const val EXTENDED_MIN_ICONS = 6
    const val TWO_ROWS_MIN_PAGES = 2
    const val MAX_ICONS = 10
    const val MAX_ROWS = 2
    const val MAX_PAGES = 5

    /** What a dock setting is on this screen, and whether the style sets it. */
    enum class Setting { ICONS, ROWS, PAGES, WIDTH }

    /** The dock as this screen lays it out. */
    data class Layout(val icons: Int, val rows: Int, val pages: Int, val fullWidth: Boolean) {
        /** Items this screen can show (every page). */
        val capacity: Int get() = icons * rows * pages
        val slotsPerPage: Int get() = icons * rows
    }

    /**
     * The inner screen's dock for [style] from the stored Dock icons (inner), rows and pages.
     * Only raises a value the style needs (a minimum), or fixes rows; never lowers icons or pages,
     * so a style never shows fewer items than Standard with the same settings (except Extended's
     * one row, whose items past the row move to the next pages when Dock pages allows).
     */
    @JvmStatic
    fun inner(style: Style, icons: Int, rows: Int, pages: Int): Layout {
        val i = icons.coerceIn(1, MAX_ICONS)
        val r = rows.coerceIn(1, MAX_ROWS)
        val p = pages.coerceIn(1, MAX_PAGES)
        return when (style) {
            Style.STANDARD -> Layout(i, r, p, fullWidth = false)
            Style.EXTENDED -> Layout(maxOf(i, EXTENDED_MIN_ICONS), 1, p, fullWidth = true)
            Style.TWO_ROWS -> Layout(i, 2, maxOf(p, TWO_ROWS_MIN_PAGES), fullWidth = false)
        }
    }

    /** [inner] by the stored key. */
    @JvmStatic
    fun inner(styleKey: String?, icons: Int, rows: Int, pages: Int): Layout = inner(Style.of(styleKey), icons, rows, pages)

    /**
     * Whether [style] sets [setting] (Settings shows the derived value with the reason, instead of
     * the stored one, while editing the inner screen). Icons and pages stay adjustable above the
     * style's minimum; rows (Extended and Two rows) and width (Extended) are fixed.
     */
    @JvmStatic
    fun fixes(style: Style, setting: Setting): Boolean = when (style) {
        Style.STANDARD -> false
        Style.EXTENDED -> setting == Setting.ROWS || setting == Setting.WIDTH
        Style.TWO_ROWS -> setting == Setting.ROWS
    }

    /** The lowest value [setting] can take under [style] (its slider starts there). */
    @JvmStatic
    fun minimum(style: Style, setting: Setting): Int = when {
        style == Style.EXTENDED && setting == Setting.ICONS -> EXTENDED_MIN_ICONS
        style == Style.TWO_ROWS && setting == Setting.PAGES -> TWO_ROWS_MIN_PAGES
        setting == Setting.ICONS -> 3
        else -> 1
    }

    /**
     * The dock database's size: every rank either screen can show, so an item placed on the larger
     * dock is never past the database's end (Launcher3 would skip it on the next load). At least
     * the inner screen's Dock icons, as before.
     */
    @JvmStatic
    fun databaseSlots(cover: Layout, inner: Layout?, innerIcons: Int): Int =
        maxOf(cover.capacity, inner?.capacity ?: 0, innerIcons)

    /** Whether the item at [rank] is drawn on a screen laid out as [layout]. */
    @JvmStatic
    fun isShown(rank: Int, layout: Layout): Boolean = rank >= 0 && rank < layout.capacity

    /** Page, column and row of [rank] on [layout] (reading order, page by page). */
    @JvmStatic
    fun position(rank: Int, layout: Layout): IntArray {
        val perPage = maxOf(1, layout.slotsPerPage)
        val local = rank % perPage
        return intArrayOf(rank / perPage, local % layout.icons, local / layout.icons)
    }

    /** The rank at [page], [x], [y] (the inverse of [position]). */
    @JvmStatic
    fun rank(page: Int, x: Int, y: Int, layout: Layout): Int = page * layout.slotsPerPage + y * layout.icons + x

    /** The ranks a screen laid out as [layout] shows, from the items' [ranks], in order. */
    @JvmStatic
    fun shown(ranks: List<Int>, layout: Layout): List<Int> = ranks.filter { isShown(it, layout) }.sorted()
}
