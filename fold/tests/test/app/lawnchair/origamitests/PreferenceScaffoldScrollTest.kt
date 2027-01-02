package app.lawnchair.origamitests

import app.lawnchair.ui.preferences.components.layout.PreferenceScaffoldScroll
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Build 370: the Settings home (crane header, no app bar) couldn't scroll on the cover because
 * the collapsing app bar's scroll connection was still attached and consumed every upward drag.
 */
class PreferenceScaffoldScrollTest {

    @Test
    fun aPageWithItsOwnHeaderScrollsItAwayWithTheList() {
        for (hasHeader in listOf(true, false)) {
            // build 370: the collapsing top bar takes the scroll only when there is one
            assertEquals("top bar takes scroll, header $hasHeader", !hasHeader, PreferenceScaffoldScroll.topBarTakesScroll(hasHeader = hasHeader))
            // build 372: the crane header was drawn over the list with no background, so the search
            // bar and rows slid under the logo; it is now the list's first item, with an opaque
            // status-bar strip
            assertEquals("header scrolls, header $hasHeader", hasHeader, PreferenceScaffoldScroll.headerScrollsWithContent(hasHeader = hasHeader))
            assertEquals("status bar strip only, header $hasHeader", hasHeader, PreferenceScaffoldScroll.statusBarStripOnly(hasHeader = hasHeader))
        }
    }
}
