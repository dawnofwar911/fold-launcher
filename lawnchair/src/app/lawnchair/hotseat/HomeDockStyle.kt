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

        /**
         * B: today's dock (Dock icons, one row) at rest; swipe up on it (or tap its handle) for a
         * tray with the dock items that don't fit the row, recent apps and the home folders.
         */
        TRAY("tray"),

        /** C: pinned apps | search bar | recent apps, one full-width row. */
        SPLIT("split"),

        /** D: two rows, and pages to swipe between (at least [TWO_ROWS_MIN_PAGES]). */
        TWO_ROWS("two_rows"),
        ;

        /** Whether this style opens a tray from the dock (B, or D resting at one row). */
        fun hasTray(options: Options): Boolean = this == TRAY || (this == TWO_ROWS && options.restOneRow)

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

    /** B: dock items the tray holds past the row (Tray apps; the mockup's "up to 10 pinned"). */
    const val TRAY_MAX_APPS = 10
    const val TRAY_DEFAULT_APPS = 10

    /** C: recent apps after the divider (the same 0–5 as Origami Dock's Recents). */
    const val SPLIT_MAX_RECENTS = 5
    const val SPLIT_DEFAULT_RECENTS = 3

    /**
     * The per-style options (each its own inner-only setting, docs/HOME_DOCK.md). The defaults are
     * what each style did before it had the option, so a stored dock never changes by itself.
     */
    data class Options(
        /** A: the search bar inline at the start of the extended row instead of above/below it. */
        val inlineSearch: Boolean = false,
        /** D: rest at one row; swipe up on the dock (or tap its handle) for both rows and the pages. */
        val restOneRow: Boolean = false,
        /** B: how many dock items the tray holds past the row (0–[TRAY_MAX_APPS]). */
        val trayApps: Int = TRAY_DEFAULT_APPS,
        /** C: recent apps after the divider (0–[SPLIT_MAX_RECENTS]); 0 = no recents side. */
        val splitRecents: Int = SPLIT_DEFAULT_RECENTS,
    ) {
        companion object {
            @JvmField
            val DEFAULT = Options()
        }
    }

    /** What a dock setting is on this screen, and whether the style sets it. */
    enum class Setting { ICONS, ROWS, PAGES, WIDTH }

    /**
     * The dock as this screen lays it out. [icons] × [rows] × [pages] is what the dock itself draws;
     * [trayRanks] more ranks after those are held by the tray (B, D resting at one row), so the
     * database keeps them ([reach]). [inlineSearch]: the search bar sits in the row (A inline, C);
     * [splitRecents]: C's recent-app slots after the divider (not dock items, never stored).
     */
    data class Layout(
        val icons: Int,
        val rows: Int,
        val pages: Int,
        val fullWidth: Boolean,
        val trayRanks: Int = 0,
        val inlineSearch: Boolean = false,
        val splitRecents: Int = 0,
        val split: Boolean = false,
    ) {
        /** Items the dock itself shows (every page). */
        val capacity: Int get() = icons * rows * pages
        val slotsPerPage: Int get() = icons * rows

        /** Every rank this screen shows, the dock's and the tray's (what the database must hold). */
        val reach: Int get() = capacity + trayRanks

        /** Whether this layout opens a tray (it holds ranks the dock doesn't draw). */
        val hasTray: Boolean get() = trayRanks > 0

        /** A with the search bar in the row: Launcher3's inline search bar at the row's start. */
        val isInlineRow: Boolean get() = inlineSearch && !split
    }

    /**
     * The inner screen's dock for [style] from the stored Dock icons (inner), rows and pages.
     * Only raises a value the style needs (a minimum), or fixes rows; never lowers icons or pages,
     * so a style never shows fewer items than Standard with the same settings (except Extended's
     * one row, whose items past the row move to the next pages when Dock pages allows).
     */
    @JvmStatic
    @JvmOverloads
    fun inner(style: Style, icons: Int, rows: Int, pages: Int, options: Options = Options.DEFAULT): Layout {
        val i = icons.coerceIn(1, MAX_ICONS)
        val r = rows.coerceIn(1, MAX_ROWS)
        val p = pages.coerceIn(1, MAX_PAGES)
        return when (style) {
            Style.STANDARD -> Layout(i, r, p, fullWidth = false)
            Style.EXTENDED -> Layout(maxOf(i, EXTENDED_MIN_ICONS), 1, p, fullWidth = true, inlineSearch = options.inlineSearch)
            // B: the row is Dock icons; the tray holds Tray apps more ranks after it
            Style.TRAY -> Layout(i, 1, 1, fullWidth = false, trayRanks = options.trayApps.coerceIn(0, TRAY_MAX_APPS))
            // C: the pinned side is Dock icons, one row and page; search inline in the centre
            Style.SPLIT -> Layout(
                i, 1, 1, fullWidth = false, inlineSearch = true,
                splitRecents = options.splitRecents.coerceIn(0, SPLIT_MAX_RECENTS), split = true,
            )
            Style.TWO_ROWS -> {
                val open = Layout(i, 2, maxOf(p, TWO_ROWS_MIN_PAGES), fullWidth = false)
                if (!options.restOneRow) {
                    open
                } else {
                    // D at rest: the first row of the first page; the rest are in the tray, in the
                    // same reading order as the open dock ([expanded])
                    Layout(i, 1, 1, fullWidth = false, trayRanks = open.capacity - i)
                }
            }
        }
    }

    /** [inner] by the stored key. */
    @JvmStatic
    @JvmOverloads
    fun inner(styleKey: String?, icons: Int, rows: Int, pages: Int, options: Options = Options.DEFAULT): Layout =
        inner(Style.of(styleKey), icons, rows, pages, options)

    /**
     * The dock the tray shows: D resting at one row opens to both rows and every page (the same
     * ranks in the same places as without Rest at one row); B is one row of Dock icons followed by
     * the tray's ranks, wrapped at Dock icons per row.
     */
    @JvmStatic
    fun expanded(style: Style, icons: Int, rows: Int, pages: Int, options: Options): Layout {
        val rest = inner(style, icons, rows, pages, options)
        return when (style) {
            Style.TWO_ROWS -> inner(style, icons, rows, pages, options.copy(restOneRow = false))
            Style.TRAY -> {
                val totalRows = (rest.reach + rest.icons - 1) / maxOf(1, rest.icons)
                Layout(rest.icons, maxOf(1, totalRows), 1, fullWidth = false)
            }
            else -> rest
        }
    }

    /** The tray's ranks for [rest] (the ones the dock doesn't draw), in order. */
    @JvmStatic
    fun trayRanks(rest: Layout): IntRange = rest.capacity until rest.reach

    /**
     * The first free rank the tray can take a new item at, from the [used] ranks, or -1 when the
     * tray is full. Only the tray's own ranks: a free slot in the row is filled by dropping on it.
     */
    @JvmStatic
    fun firstFreeTrayRank(rest: Layout, used: Collection<Int>): Int {
        val taken = used.toHashSet()
        return trayRanks(rest).firstOrNull { it !in taken } ?: -1
    }

    /**
     * Whether [style] sets [setting] (Settings shows the derived value with the reason, instead of
     * the stored one, while editing the inner screen). Icons and pages stay adjustable above the
     * style's minimum; rows (Extended and Two rows) and width (Extended) are fixed.
     */
    @JvmStatic
    fun fixes(style: Style, setting: Setting): Boolean = when (style) {
        Style.STANDARD -> false
        Style.EXTENDED -> setting == Setting.ROWS || setting == Setting.WIDTH
        // B and C: one row and one page (the tray / recents use the space instead)
        Style.TRAY, Style.SPLIT -> setting == Setting.ROWS || setting == Setting.PAGES || setting == Setting.WIDTH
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
     *
     * Origami: separate layouts (M2): each layout keeps its own dock rows in its own table, but
     * the loader checks both tables' dock ranks against this one count, so it stays the larger of
     * the two screens' docks in separate mode too: a rank one screen shows is never dropped by the
     * other's smaller dock. Lowering a count never deletes; ranks past a dock stay stored, hidden.
     */
    @JvmStatic
    fun databaseSlots(cover: Layout, inner: Layout?, innerIcons: Int): Int =
        maxOf(cover.reach, inner?.reach ?: 0, innerIcons)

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
