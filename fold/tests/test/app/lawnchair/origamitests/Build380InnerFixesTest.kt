package app.lawnchair.origamitests

import app.lawnchair.ui.popup.HomePopupWidth
import app.lawnchair.ui.preferences.navigation.SettingsDeepLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Build 380, inner screen of the Fold (Alex, 31 Dec 2026): the home long-press menu stretched
 * across the screen, and the search bar's Customise opened Search with Home screen selected.
 */
class Build380InnerFixesTest {

    private val cap = 945 // 360 dp at 2.625

    @Test fun coverMenuWidthIsUnchanged() {
        // Lawnchair's rule on a phone: half the window, upright or sideways
        assertEquals(540, HomePopupWidth.carouselWidthPx(1080, isPhone = true, isLandscape = false, coverPortraitWidthPx = 1080, maxPx = cap))
        assertEquals(1260, HomePopupWidth.carouselWidthPx(2520, isPhone = true, isLandscape = true, coverPortraitWidthPx = 1080, maxPx = cap))
    }

    @Test fun innerMenuIsTheCoversWidth() {
        // Was 80% of the inner window (1,456 px of 1,820): now the cover's half width
        assertEquals(540, HomePopupWidth.carouselWidthPx(1820, isPhone = false, isLandscape = false, coverPortraitWidthPx = 1080, maxPx = cap))
        assertEquals(540, HomePopupWidth.carouselWidthPx(2020, isPhone = false, isLandscape = true, coverPortraitWidthPx = 1080, maxPx = cap))
    }

    @Test fun tabletWithoutCoverIsCapped() {
        assertEquals(cap, HomePopupWidth.carouselWidthPx(1820, isPhone = false, isLandscape = false, coverPortraitWidthPx = null, maxPx = cap))
        assertEquals(800, HomePopupWidth.carouselWidthPx(1600, isPhone = false, isLandscape = true, coverPortraitWidthPx = null, maxPx = cap))
    }

    @Test fun subPagesOpenAboveTheirEntrysPage() {
        // Search bar Customise: Search, then Search bar on top (Back goes to Search)
        assertTrue(SettingsDeepLink.opensAboveTop("search/dock-bar", "search"))
        assertTrue(SettingsDeepLink.opensAboveTop("glance/size", "glance"))
        // An entry's own page (maybe at a row) is opened as it is
        assertFalse(SettingsDeepLink.opensAboveTop("search", "search"))
        assertFalse(SettingsDeepLink.opensAboveTop("glance", "glance"))
        // A picker of its own goes above its entry's page
        assertTrue(SettingsDeepLink.opensAboveTop(null, "apps"))
    }
}
