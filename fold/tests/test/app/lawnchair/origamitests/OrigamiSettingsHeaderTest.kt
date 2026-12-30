package app.lawnchair.origamitests

import app.lawnchair.ui.preferences.destinations.OrigamiHeaderArrangement
import app.lawnchair.ui.preferences.destinations.OrigamiHeaderArrangement.ONE_ROW
import app.lawnchair.ui.preferences.destinations.OrigamiHeaderArrangement.PILL_AND_ACTIONS_BELOW
import app.lawnchair.ui.preferences.destinations.OrigamiHeaderArrangement.PILL_BELOW
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The Settings home's crane header never cuts "Settings": where the crane, the title, the
 * Cover | Inner pill and the ⋮ don't fit on one row, the pill (and at the largest fonts the ⋮)
 * moves under the title. Widths in dp, as on the Fold8: the inner screen's list pane is 728 px at
 * 420 dpi ≈ 277 dp; the cover screen ≈ 411 dp; the header pads 20 + 12 dp.
 */
class OrigamiSettingsHeaderTest {

    private val crane = 52 + 12
    private val pill = 120 // 2 × 52 segments + 2 × 4 padding + 2 × 4 margin
    private val menu = 48

    /** "Settings" in headlineMedium (28 sp) is ~112 dp wide at 1×. */
    private fun lead(fontScale: Float) = crane + (112 * fontScale).toInt()

    private fun inner(width: Int) = width - 20 - 12

    @Test
    fun listPaneAtNormalFontMovesThePillUnderTheTitle() {
        // The bug: one row left "Settings" ~45 dp and it showed "Settin…"
        assertEquals(PILL_BELOW, OrigamiHeaderArrangement.choose(inner(277), lead(1f), pill, menu))
    }

    @Test
    fun listPaneAtSlightlyLargerFontKeepsTheMenuBesideTheTitle() {
        assertEquals(PILL_BELOW, OrigamiHeaderArrangement.choose(inner(277), lead(1.15f), pill, menu))
    }

    @Test
    fun listPaneAtLargeFontMovesTheMenuToo() {
        assertEquals(PILL_AND_ACTIONS_BELOW, OrigamiHeaderArrangement.choose(inner(277), lead(1.3f), pill, menu))
        assertEquals(PILL_AND_ACTIONS_BELOW, OrigamiHeaderArrangement.choose(inner(277), lead(2f), pill, menu))
    }

    @Test
    fun coverScreenKeepsTheMockupsSingleRow() {
        assertEquals(ONE_ROW, OrigamiHeaderArrangement.choose(inner(411), lead(1f), pill, menu))
    }

    @Test
    fun coverScreenAtLargeFontWrapsRatherThanCuts() {
        assertEquals(PILL_BELOW, OrigamiHeaderArrangement.choose(inner(411), lead(1.5f), pill, menu))
    }

    @Test
    fun noPillWhenSettingsAreSharedStaysOneRow() {
        assertEquals(ONE_ROW, OrigamiHeaderArrangement.choose(inner(277), lead(1f), 0, menu))
    }

    @Test
    fun theTitleAlwaysGetsItsFullWidthWhenTheHeaderCanHoldIt() {
        for (width in 200..800 step 7) {
            for (scale in listOf(0.85f, 1f, 1.15f, 1.3f, 1.5f, 2f)) {
                val available = inner(width)
                val need = lead(scale)
                val titleRoom = when (OrigamiHeaderArrangement.choose(available, need, pill, menu)) {
                    ONE_ROW -> available - pill - menu
                    PILL_BELOW -> available - menu
                    PILL_AND_ACTIONS_BELOW -> available
                }
                if (need <= available) {
                    assert(titleRoom >= need) { "width $width dp, font $scale×: title gets $titleRoom of $need dp" }
                }
            }
        }
    }
}
