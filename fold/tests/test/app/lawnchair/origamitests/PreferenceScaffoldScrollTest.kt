package app.lawnchair.origamitests

import app.lawnchair.ui.preferences.components.layout.PreferenceScaffoldScroll
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Build 370: the Settings home (crane header, no app bar) couldn't scroll on the cover because
 * the collapsing app bar's scroll connection was still attached and consumed every upward drag.
 */
class PreferenceScaffoldScrollTest {

    @Test
    fun pageWithItsOwnHeaderKeepsItsScroll() {
        assertFalse(PreferenceScaffoldScroll.topBarTakesScroll(hasHeader = true))
    }

    @Test
    fun standardTopBarStillCollapses() {
        assertTrue(PreferenceScaffoldScroll.topBarTakesScroll(hasHeader = false))
    }

    // Build 372: the crane header was drawn over the list with no background, so the search bar
    // and rows slid under the logo. It is now the list's first item, with an opaque status-bar strip
    @Test
    fun pageWithItsOwnHeaderScrollsItAwayWithTheList() {
        assertTrue(PreferenceScaffoldScroll.headerScrollsWithContent(hasHeader = true))
        assertTrue(PreferenceScaffoldScroll.statusBarStripOnly(hasHeader = true))
    }

    @Test
    fun standardTopBarStaysTheTopBar() {
        assertFalse(PreferenceScaffoldScroll.headerScrollsWithContent(hasHeader = false))
        assertFalse(PreferenceScaffoldScroll.statusBarStripOnly(hasHeader = false))
    }
}
