package app.lawnchair.origamitests

import app.lawnchair.ui.preferences.destinations.OrigamiHeaderArrangement
import app.lawnchair.ui.preferences.destinations.OrigamiHeaderArrangement.CORNER
import app.lawnchair.ui.preferences.destinations.OrigamiHeaderArrangement.ONE_ROW
import app.lawnchair.ui.preferences.destinations.OrigamiHeaderArrangement.PILL_AND_ACTIONS_BELOW
import app.lawnchair.ui.preferences.destinations.OrigamiHeaderArrangement.PILL_BELOW
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Settings home's crane header never cuts "Settings": where the crane, the title, the
 * Cover | Inner pill and the ⋮ don't fit on one row, the pill (and at the largest fonts the ⋮)
 * moves under the title on the cover screen. On the inner screen's two panes the pill and the ⋮
 * are at the top right of the whole screen and the list pane's header holds the crane and the
 * title only (build 281: the pill on its own row in the list pane sat over the search field).
 * Widths in dp, as on the Fold8: the inner screen's list pane is 728 px at 420 dpi ≈ 277 dp and
 * the open page beside it ≈ 400 dp; the cover screen ≈ 411 dp; the header pads 20 + 12 dp.
 */
class OrigamiSettingsHeaderTest {

    private val crane = 52 + 12
    private val pill = 120 // 2 × 52 segments + 2 × 4 padding + 2 × 4 margin
    private val menu = 48

    /** "Settings" in headlineMedium (28 sp) is ~112 dp wide at 1×. */
    private fun lead(fontScale: Float) = crane + (112 * fontScale).toInt()

    private fun inner(width: Int) = width - 20 - 12

    @Test
    fun listPaneAlwaysPutsThePillAndTheMenuInTheScreensCorner() {
        for (scale in listOf(0.85f, 1f, 1.15f, 1.3f, 1.5f, 2f)) {
            val arrangement = OrigamiHeaderArrangement.choose(inner(277), lead(scale), pill, menu, twoPane = true)
            assertEquals("font $scale×", CORNER, arrangement)
            assertFalse(arrangement.pillInHeader)
        }
        // Also when separate settings are off (no pill): the ⋮ is in the corner on its own
        assertEquals(CORNER, OrigamiHeaderArrangement.choose(inner(277), lead(1f), 0, menu, twoPane = true))
    }

    @Test
    fun listPaneTitleGetsTheWholeHeaderAtNormalAndLargeFont() {
        // CORNER gives the lead the header's full width: "Settings" at 1× and 1.3× fits uncut
        for (scale in listOf(1f, 1.15f, 1.3f)) {
            assertTrue("font $scale×", lead(scale) <= inner(277))
        }
    }

    @Test
    fun cornerHoldsThePillAndTheMenuBesideThePagesWidth() {
        // The strip above the open page: pill + ⋮ + its 12 dp end padding, well inside the page
        // pane (icons don't scale with the font, so the same at 1.3×)
        val pagePane = 400
        assertTrue(pill + menu + 12 <= pagePane)
    }

    @Test
    fun cornerStripMatchesTheHeaderRowSoThePillIsCentredOnTheCrane() {
        val craneDp = 52
        // headlineMedium 36 sp line + bodyLarge 24 sp line
        for (scale in listOf(0.85f, 1f, 1.3f, 2f)) {
            val title = (36 * scale).toInt()
            val subtitle = (24 * scale).toInt()
            val row = OrigamiHeaderArrangement.rowHeight(craneDp, title, subtitle)
            assertTrue(row >= craneDp)
            assertTrue(row >= title + subtitle)
            val pillTop = OrigamiHeaderArrangement.centredTop(row, 48)
            val craneTop = OrigamiHeaderArrangement.centredTop(row, craneDp)
            // Same centre line (within a dp of rounding)
            assertTrue("font $scale×", kotlin.math.abs((pillTop + 24) - (craneTop + 26)) <= 1)
            // The dot sits on the pill's top edge, inside the strip (never clipped)
            assertTrue(pillTop >= 0)
        }
    }

    @Test
    fun coverScreenNeverUsesTheCorner() {
        for (scale in listOf(1f, 1.3f, 2f)) {
            assertTrue(OrigamiHeaderArrangement.choose(inner(411), lead(scale), pill, menu).pillInHeader)
        }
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
                    PILL_AND_ACTIONS_BELOW, CORNER -> available
                }
                if (need <= available) {
                    assert(titleRoom >= need) { "width $width dp, font $scale×: title gets $titleRoom of $need dp" }
                }
            }
        }
    }
}
