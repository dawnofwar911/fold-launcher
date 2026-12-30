package app.lawnchair.ui.preferences.destinations

/**
 * Origami: how the Settings home's crane header lays out its three parts — the lead (crane +
 * "Settings" / "Origami"), the Cover | Inner pill and the overflow ⋮ — in the width it has, so the
 * title is never cut ("Settin…" on the inner screen's ~280 dp list pane).
 *
 * - [ONE_ROW]: everything on one row, as the v2 mockups (01 cover, 02 inner) show it, when the
 *   title fits at its full width beside the pill and the ⋮.
 * - [PILL_BELOW]: the crane, the title and the ⋮ on the first row, the pill on a row of its own
 *   under them, aligned to the end (the two-pane list pane, or the cover screen at a large font).
 * - [PILL_AND_ACTIONS_BELOW]: the crane and the title alone on the first row and the pill with
 *   the ⋮ under them, when even the ⋮ beside the title would cut it (very large font scales).
 *
 * Widths are in any one unit (px in the layout, dp in tests); pure so it is unit tested
 * (fold/tests: OrigamiSettingsHeaderTest).
 */
enum class OrigamiHeaderArrangement {
    ONE_ROW,
    PILL_BELOW,
    PILL_AND_ACTIONS_BELOW,
    ;

    companion object {
        /**
         * [available] is the header's inner width (after its padding); [lead] is the crane, its
         * gap and the title at full size (the wider of "Settings" and "Origami"); [pill] and
         * [actions] are the pill's and the ⋮'s widths (0 when there is none: separate settings
         * off, no menu).
         */
        fun choose(available: Int, lead: Int, pill: Int, actions: Int): OrigamiHeaderArrangement = when {
            lead + pill + actions <= available -> ONE_ROW
            lead + actions <= available -> PILL_BELOW
            else -> PILL_AND_ACTIONS_BELOW
        }
    }
}
