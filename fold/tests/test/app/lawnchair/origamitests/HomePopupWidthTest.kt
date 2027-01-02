package app.lawnchair.origamitests

import app.lawnchair.ui.popup.HomePopupWidth
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The home long-press menu's width (`HomePopupWidth`). Build 380 (Alex, 31 Dec 2026): on the
 * inner screen it stretched across the screen; now it is the cover's width.
 */
class HomePopupWidthTest {

    private val cap = 945 // 360 dp at 2.625

    private class Case(val why: String, val windowPx: Int, val isPhone: Boolean, val isLandscape: Boolean, val coverPx: Int?, val expected: Int)

    @Test fun menuWidth() {
        val cases = listOf(
            // Lawnchair's rule on a phone (the cover): half the window, upright or sideways
            Case("cover upright", 1080, true, false, 1080, 540),
            Case("cover sideways", 2520, true, true, 1080, 1260),
            // the inner screen: was 80% of the window (1,456 px of 1,820), now the cover's half width
            Case("inner upright", 1820, false, false, 1080, 540),
            Case("inner sideways", 2020, false, true, 1080, 540),
            // a tablet without a cover is capped
            Case("tablet upright", 1820, false, false, null, cap),
            Case("tablet sideways", 1600, false, true, null, 800),
        )
        for (c in cases) {
            assertEquals(c.why, c.expected, HomePopupWidth.carouselWidthPx(c.windowPx, isPhone = c.isPhone, isLandscape = c.isLandscape, coverPortraitWidthPx = c.coverPx, maxPx = cap))
        }
    }
}
