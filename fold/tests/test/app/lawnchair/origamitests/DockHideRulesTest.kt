package app.lawnchair.origamitests

import app.lawnchair.dock.DockForeground
import app.lawnchair.dock.DockHideReason
import app.lawnchair.dock.DockHideRules
import app.lawnchair.dock.DockSignals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Origami Dock's hide rules (`DockHideRules`, work/dock-design/DESIGN.md): which state hides the
 * strip and why, in order (folded first; keyboard and picture-in-picture only while the window
 * list is used; with the keyboard side handle the strip stays), the keyboard's 300 ms return, and
 * the inner-screen and shade checks.
 */
class DockHideRulesTest {
    private val showing = DockSignals(enabled = true, innerScreen = true, foreground = DockForeground.APP)

    @Test fun reasonForEachState() {
        val all = showing.copy(innerScreen = false, keyguardLocked = true, keyboardUp = true, pipUp = true)
        val rows: List<Triple<String, DockSignals, DockHideReason?>> = listOf(
            // shows over an app on the inner screen
            Triple("an app", showing, null),
            Triple("front not known", showing.copy(foreground = DockForeground.UNKNOWN), null),
            Triple("Origami's own Settings", showing.copy(foreground = DockForeground.ORIGAMI_OTHER), null),
            // every hide rule hides
            Triple("off", showing.copy(enabled = false), DockHideReason.DISABLED),
            Triple("folded", showing.copy(innerScreen = false), DockHideReason.FOLDED),
            Triple("screen off", showing.copy(screenOn = false), DockHideReason.SCREEN_OFF),
            Triple("locked", showing.copy(keyguardLocked = true), DockHideReason.KEYGUARD),
            Triple("TalkBack", showing.copy(touchExploration = true), DockHideReason.TALKBACK),
            Triple("Origami home", showing.copy(foreground = DockForeground.ORIGAMI_HOME), DockHideReason.ORIGAMI_HOME),
            Triple("recents", showing.copy(foreground = DockForeground.SYSTEM_RECENTS), DockHideReason.RECENTS),
            Triple("shade", showing.copy(shadeOpen = true), DockHideReason.SHADE),
            Triple("keyboard", showing.copy(keyboardUp = true), DockHideReason.KEYBOARD),
            Triple("picture-in-picture", showing.copy(pipUp = true), DockHideReason.PIP),
            Triple("game", showing.copy(foregroundIsGame = true), DockHideReason.GAME),
            // order: folded wins over everything but off
            Triple("folded + locked + keyboard + pip", all, DockHideReason.FOLDED),
            Triple("all that and off", all.copy(enabled = false), DockHideReason.DISABLED),
            // Hide over the keyboard off: the window list isn't read, the strip stays
            Triple("window list off", showing.copy(useWindowList = false, keyboardUp = true, pipUp = true), null),
            Triple("Hide in games off", showing.copy(hideInGames = false, foregroundIsGame = true), null),
            // build 282: keyboard side handle keeps the strip (as a handle above the keyboard)
            Triple("keyboard, side handle", showing.copy(keyboardUp = true, keyboardHandle = true), null),
            Triple("keyboard, hide mode", showing.copy(keyboardUp = true, keyboardHandle = false), DockHideReason.KEYBOARD),
            Triple("the dock's own drawer search", showing.copy(keyboardUp = true, keyboardHandle = false, drawerOpen = true), null),
            Triple("side handle, locked", showing.copy(keyboardUp = true, keyboardHandle = true, keyguardLocked = true), DockHideReason.KEYGUARD),
            Triple("side handle, Origami home", showing.copy(keyboardHandle = true, foreground = DockForeground.ORIGAMI_HOME), DockHideReason.ORIGAMI_HOME),
            Triple("side handle, pip", showing.copy(keyboardHandle = true, pipUp = true), DockHideReason.PIP),
        )
        for ((why, state, reason) in rows) assertEquals(why, reason, DockHideRules.reason(state))
    }

    @Test fun keyboardReturnWaits300ms() {
        assertEquals(300L, DockHideRules.showDelayMs(DockHideReason.KEYBOARD, null))
        assertEquals(0L, DockHideRules.showDelayMs(DockHideReason.SHADE, null))
        assertEquals(0L, DockHideRules.showDelayMs(null, DockHideReason.KEYBOARD))
    }

    @Test fun innerScreenAndShadeChecks() {
        val h = 2024
        assertTrue(DockHideRules.isInnerScreen(691))
        assertTrue(DockHideRules.isInnerScreen(600))
        assertFalse(DockHideRules.isInnerScreen(411))
        assertTrue(DockHideRules.looksLikeShade(true, 2000, h))
        assertFalse(DockHideRules.looksLikeShade(true, 120, h))
        assertFalse(DockHideRules.looksLikeShade(false, h, h))
    }
}
