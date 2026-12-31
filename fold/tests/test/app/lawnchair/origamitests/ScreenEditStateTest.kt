package app.lawnchair.origamitests

import app.lawnchair.preferences.ScreenEditState
import app.lawnchair.preferences.ScreenScope.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Cover / Inner pill in Settings (docs/PER_SCREEN_SETTINGS.md): Settings edits the screen in
 * use and follows the hinge live; picking the other screen peeks at it until the next fold.
 */
class ScreenEditStateTest {

    @Test fun editsTheScreenInUseAndFollowsTheHinge() {
        val s = ScreenEditState()
        assertEquals(Screen.INNER, s.editing(Screen.INNER))
        assertFalse(s.isPeeking(Screen.INNER))
        // Folded with Settings open: now the cover, straight away
        s.onPhysicalChanged()
        assertEquals(Screen.COVER, s.editing(Screen.COVER))
        assertFalse(s.isPeeking(Screen.COVER))
    }

    @Test fun pickingTheOtherScreenPeeks() {
        val s = ScreenEditState()
        s.pick(Screen.COVER, physical = Screen.INNER)
        assertEquals(Screen.COVER, s.editing(Screen.INNER))
        assertTrue(s.isPeeking(Screen.INNER))
        // Picking the screen in use again ends the peek
        s.pick(Screen.INNER, physical = Screen.INNER)
        assertNull(s.peek)
        assertFalse(s.isPeeking(Screen.INNER))
    }

    @Test fun aFoldEndsThePeek() {
        val s = ScreenEditState()
        s.pick(Screen.COVER, physical = Screen.INNER)
        assertTrue(s.onPhysicalChanged())
        // Folded: the cover is in use and edited, no peek
        assertEquals(Screen.COVER, s.editing(Screen.COVER))
        assertFalse(s.isPeeking(Screen.COVER))
        // Unfolded again: the inner screen, not the old peek
        assertFalse(s.onPhysicalChanged())
        assertEquals(Screen.INNER, s.editing(Screen.INNER))
    }

    @Test fun reopeningSettingsEndsThePeek() {
        val s = ScreenEditState()
        s.pick(Screen.INNER, physical = Screen.COVER)
        s.reset()
        assertEquals(Screen.COVER, s.editing(Screen.COVER))
    }

    @Test fun aForcedProfileHoldsThroughFoldsAndReopening() {
        val s = ScreenEditState()
        s.force(Screen.COVER)
        assertEquals(Screen.COVER, s.editing(Screen.INNER))
        assertTrue(s.isPeeking(Screen.INNER))
        // A fold, an unfold and Settings opened afresh keep it
        assertFalse(s.onPhysicalChanged())
        assertEquals(Screen.COVER, s.editing(Screen.COVER))
        assertFalse(s.isPeeking(Screen.COVER))
        s.onPhysicalChanged()
        s.reset()
        assertEquals(Screen.COVER, s.editing(Screen.INNER))
        // The pill changes the forced screen instead of peeking
        s.pick(Screen.INNER, physical = Screen.COVER)
        assertEquals(Screen.INNER, s.forced)
        assertNull(s.peek)
        assertEquals(Screen.INNER, s.editing(Screen.COVER))
        // Automatic: follows the hinge again
        s.force(null)
        assertEquals(Screen.COVER, s.editing(Screen.COVER))
        assertEquals(Screen.INNER, s.editing(Screen.INNER))
    }

    @Test fun forcingEndsAPeek() {
        val s = ScreenEditState()
        s.pick(Screen.COVER, physical = Screen.INNER)
        s.force(Screen.INNER)
        assertNull(s.peek)
        assertFalse(s.isPeeking(Screen.INNER))
    }

    @Test fun differsOnlyForPerScreenKeysWithDifferentValues() {
        val perScreen = { key: String -> key != "shared" }
        val main = mapOf<String, Any?>(
            "dock_width" to 100, "dock_width__inner" to 90,
            "labels" to true, "labels__inner" to true,
            "shared" to 1, "shared__inner" to 2,
        )
        val stores = listOf(main)
        assertTrue(ScreenEditState.anyDiffers(listOf("labels", "dock_width"), stores, perScreen))
        assertFalse(ScreenEditState.anyDiffers(listOf("labels"), stores, perScreen))
        // A shared key never counts, whatever is stored under its inner name
        assertFalse(ScreenEditState.anyDiffers(listOf("shared"), stores, perScreen))
        // Unset on both screens: the default on both
        assertFalse(ScreenEditState.anyDiffers(listOf("missing"), stores, perScreen))
        // Set on one screen only: differs
        assertTrue(ScreenEditState.anyDiffers(listOf("x"), listOf(mapOf("x__inner" to 3)), perScreen))
        // Any store counts (launcher prefs, Folder style, DataStore)
        assertTrue(
            ScreenEditState.anyDiffers(listOf("folder_cols"), listOf(main, mapOf("folder_cols" to 4)), perScreen),
        )
    }
}
