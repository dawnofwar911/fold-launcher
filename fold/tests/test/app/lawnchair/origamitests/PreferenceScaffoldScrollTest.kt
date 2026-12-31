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
}
