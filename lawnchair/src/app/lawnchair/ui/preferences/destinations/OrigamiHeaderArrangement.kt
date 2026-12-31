package app.lawnchair.ui.preferences.destinations

/**
 * Origami: how the Settings home's crane header lays out its three parts — the lead (crane +
 * "Settings" / "Origami"), the Cover | Inner pill and the overflow ⋮ — in the width it has, so the
 * title is never cut ("Settin…" on the inner screen's ~280 dp list pane).
 *
 * - [ONE_ROW]: everything on one row, as the v2 mockups (01 cover, 02 inner) show it, when the
 *   title fits at its full width beside the pill and the ⋮.
 * - [PILL_BELOW]: the crane, the title and the ⋮ on the first row, the pill on a row of its own
 *   under them, aligned to the end (the cover screen at a large font).
 * - [PILL_AND_ACTIONS_BELOW]: the crane and the title alone on the first row and the pill with
 *   the ⋮ under them, when even the ⋮ beside the title would cut it (very large font scales).
 * - [CORNER]: the inner screen's two panes. The header holds the crane and the title only, and
 *   the pill then the ⋮ sit at the top right of the whole screen, at the end of the strip above
 *   the open page, centred on the header's row ([OrigamiScreenCorner]). Build 281 had the pill on
 *   a row of its own in the ~280 dp list pane, over the search field.
 *
 * Widths and heights are in any one unit (px in the layout, dp in tests); pure so it is unit
 * tested (fold/tests: OrigamiSettingsHeaderTest).
 */
enum class OrigamiHeaderArrangement {
    ONE_ROW,
    PILL_BELOW,
    PILL_AND_ACTIONS_BELOW,
    CORNER,
    ;

    /** Whether the pill and the ⋮ are drawn in the header itself (not in the screen's corner). */
    val pillInHeader: Boolean get() = this != CORNER

    companion object {
        /**
         * [available] is the header's inner width (after its padding); [lead] is the crane, its
         * gap and the title at full size (the wider of "Settings" and "Origami"); [pill] and
         * [actions] are the pill's and the ⋮'s widths (0 when there is none: separate settings
         * off, no menu). [twoPane]: the header is the inner screen's list pane, so the pill and
         * the ⋮ go to the screen's top-right corner ([CORNER]) whatever the widths.
         */
        fun choose(
            available: Int,
            lead: Int,
            pill: Int,
            actions: Int,
            twoPane: Boolean = false,
        ): OrigamiHeaderArrangement = when {
            twoPane -> CORNER
            lead + pill + actions <= available -> ONE_ROW
            lead + actions <= available -> PILL_BELOW
            else -> PILL_AND_ACTIONS_BELOW
        }

        /**
         * The header's first row: the crane, or the title over "Origami" when the two lines are
         * taller (any font scale above ~0.9×). The corner strip takes the same height, so the pill
         * and the ⋮ are centred on the crane's row in the other pane.
         */
        fun rowHeight(crane: Int, titleLine: Int, subtitleLine: Int): Int = maxOf(crane, titleLine + subtitleLine)

        /** Where an item [item] tall is placed in a row [row] tall: centred on it. */
        fun centredTop(row: Int, item: Int): Int = (row - item) / 2
    }
}
