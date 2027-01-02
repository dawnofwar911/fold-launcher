package app.lawnchair.origamitests

import app.lawnchair.ui.preferences.components.layout.PreferenceScaffoldScroll
import androidx.compose.ui.graphics.Color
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

    @Test
    fun theHeaderKeepsThePageBackgroundWhenScrolled() {
        // 2 Jan 2027: the header turned surfaceContainerHighest once a pane scrolled, so the
        // unfolded Fold's open page had a different top (status bar too) from the list pane
        for (page in listOf(Color(0xFF0F0D13), Color(0xFFEDE7F1))) {
            val (rest, scrolled) = PreferenceScaffoldScroll.headerColours(page)
            assertEquals("at rest", page, rest)
            assertEquals("scrolled", page, scrolled)
        }
    }
}
