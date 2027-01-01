package app.lawnchair.origamitests

import android.view.WindowManager
import app.lawnchair.dock.DockDockMove
import app.lawnchair.dock.DockGeometry
import app.lawnchair.dock.DockKeyboardPlacement
import app.lawnchair.dock.DockOverlay
import app.lawnchair.dock.DockRect
import app.lawnchair.dock.DockTrigger
import app.lawnchair.dock.DockTriggerMove
import app.lawnchair.dock.NO_MOVE_ANIMATION_FLAG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Alex's video (1 Jan 2027, build 544): right after an app switch the trigger's hint pill slid
 * diagonally across the keyboard to the right edge when the keyboard came up. The strip became
 * the side handle through updateViewLayout and Android animated the window's move. Now a change of
 * place re-adds the trigger (never slides), every dock window opts out of move animations, and the
 * dock only follows the keyboard vertically.
 */
@RunWith(OrigamiRobolectricRunner::class)
@Config(sdk = [36])
class OrigamiDockImeDriftTest {

    // Fold8 Ultra inner screen (OrigamiDockSplitTest): 2256 × 2504 px @ 2.625, inset 65 px
    private val w = 2256
    private val h = 2504
    private val d = 2.625f
    private val inset = 65

    private fun strip() = DockGeometry.triggerRect(DockTrigger.BOTTOM, w, h, d, inset, 24, 60)

    @Test
    fun keyboardUpTurnsTheStripIntoAHandleByReAddingNotMoving() {
        val kbTop = 1500
        val handle = DockKeyboardPlacement.handleRect(DockTrigger.BOTTOM, w, d, kbTop)
        val how = DockTriggerMove.how(strip(), DockTrigger.BOTTOM, handle, DockKeyboardPlacement.handleTrigger(DockTrigger.BOTTOM))
        assertEquals(DockTriggerMove.How.READD, how)
    }

    @Test
    fun keyboardDownPutsTheStripBackByReAdding() {
        val handle = DockKeyboardPlacement.handleRect(DockTrigger.BOTTOM, w, d, 1500)
        assertEquals(DockTriggerMove.How.READD, DockTriggerMove.how(handle, DockTrigger.RIGHT, strip(), DockTrigger.BOTTOM))
    }

    @Test
    fun handleFollowingTheKeyboardUpAndDownIsAnUpdate() {
        val a = DockKeyboardPlacement.handleRect(DockTrigger.BOTTOM, w, d, 1500)
        val b = DockKeyboardPlacement.handleRect(DockTrigger.BOTTOM, w, d, 1400)
        assertEquals(a.left, b.left)
        assertEquals(DockTriggerMove.How.UPDATE, DockTriggerMove.how(a, DockTrigger.RIGHT, b, DockTrigger.RIGHT))
    }

    @Test
    fun anySidewaysMoveReAdds() {
        val a = DockRect(100, 2400, 1100, 2439)
        val b = DockRect(140, 2400, 1140, 2439)
        assertEquals(DockTriggerMove.How.READD, DockTriggerMove.how(a, DockTrigger.BOTTOM, b, DockTrigger.BOTTOM))
    }

    @Test
    fun sameOrFirstPlacement() {
        assertEquals(DockTriggerMove.How.SAME, DockTriggerMove.how(strip(), DockTrigger.BOTTOM, strip(), DockTrigger.BOTTOM))
        assertEquals(DockTriggerMove.How.ADD, DockTriggerMove.how(null, null, strip(), DockTrigger.BOTTOM))
        val taller = strip().copy(top = strip().top - 10)
        assertEquals(DockTriggerMove.How.UPDATE, DockTriggerMove.how(strip(), DockTrigger.BOTTOM, taller, DockTrigger.BOTTOM))
    }

    @Test
    fun dockFollowsTheKeyboardVerticallyOnly() {
        val (x, y) = DockDockMove.keyboardTarget(312, 1100)
        assertEquals(312, x)
        assertEquals(1100, y)
        assertTrue(DockDockMove.describe(312, 2300, 312, 1100, "keyboard up").contains("x 312 (kept)"))
    }

    @Test
    fun logLineNamesBothPlacesAndWhy() {
        val handle = DockKeyboardPlacement.handleRect(DockTrigger.BOTTOM, w, d, 1500)
        val reason = DockTriggerMove.reason(DockTrigger.BOTTOM, DockTrigger.RIGHT, overKeyboard = true, keyboardTop = 1500)
        val line = DockTriggerMove.describe(DockTriggerMove.How.READD, strip(), DockTrigger.BOTTOM, handle, DockTrigger.RIGHT, reason)
        assertTrue(line, line.startsWith("trigger readd: bottom ["))
        assertTrue(line, line.contains("-> right [${handle.left},"))
        assertTrue(line, line.contains("keyboard up (top at 1500 px)"))
        assertEquals("keyboard down: right side handle back to bottom strip", DockTriggerMove.reason(DockTrigger.RIGHT, DockTrigger.BOTTOM, false, 0))
    }

    @Test
    fun everyDockWindowOptsOutOfMoveAnimations() {
        assertEquals(0x40, NO_MOVE_ANIMATION_FLAG)
        val lp = DockOverlay.overlayParams(100, 100, touchable = true)
        val field = WindowManager.LayoutParams::class.java.getField("privateFlags")
        assertTrue((field.getInt(lp) and NO_MOVE_ANIMATION_FLAG) != 0)
        val constant = runCatching { WindowManager.LayoutParams::class.java.getField("PRIVATE_FLAG_NO_MOVE_ANIMATION").getInt(null) }.getOrNull()
        if (constant != null) assertEquals(constant, NO_MOVE_ANIMATION_FLAG)
    }
}
