package app.lawnchair.origamitests

import android.view.WindowManager
import app.lawnchair.dock.DockDockMove
import app.lawnchair.dock.DockGeometry
import app.lawnchair.dock.DockImeFollow
import app.lawnchair.dock.DockInsets
import app.lawnchair.dock.DockKeyboardMode
import app.lawnchair.dock.DockKeyboardPlacement
import app.lawnchair.dock.DockOverlay
import app.lawnchair.dock.DockRect
import app.lawnchair.dock.DockTrigger
import app.lawnchair.dock.DockTriggerMove
import app.lawnchair.dock.NO_MOVE_ANIMATION_FLAG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Origami Dock and the keyboard (`DockKeyboardMode`, `DockKeyboardPlacement`, `DockImeFollow`,
 * `DockTriggerMove`, `DockDockMove`): the side handle above the keyboard (build 282), the keyboard
 * top when its bounds look wrong, the dock dropping back down when the keyboard closes (stage 1
 * video), and the trigger re-added rather than slid across the keyboard (Alex's video, 1 Jan 2027,
 * build 544: every dock window opts out of move animations, the dock follows the keyboard
 * vertically only).
 */
@RunWith(OrigamiRobolectricRunner::class)
@Config(sdk = [36])
class DockKeyboardTest {

    // Fold8 Ultra inner screen (build 281 report): 2256 × 2504 px @ 2.625, inset 65 px
    private val w = 2256
    private val h = 2504
    private val d = 2.625f
    private val inset = 65

    private fun strip() = DockGeometry.triggerRect(DockTrigger.BOTTOM, w, h, d, inset, 24, 60)

    @Test fun keyboardModeDefaultsToTheHandle() {
        assertEquals(DockKeyboardMode.HANDLE, DockKeyboardMode.of(null))
        assertEquals(DockKeyboardMode.HANDLE, DockKeyboardMode.of("junk"))
        assertEquals(DockKeyboardMode.HIDE, DockKeyboardMode.of("hide"))
    }

    @Test fun sideHandleSitsOnTheEdgeAboveTheKeyboard() {
        val kbTop = 1500
        val r = DockKeyboardPlacement.handleRect(DockTrigger.BOTTOM, w, d, kbTop)
        assertEquals(w, r.right)
        assertEquals((24 * d).toInt(), r.width, 1)
        assertEquals((96 * d).toInt(), r.height, 1)
        assertTrue("above the keyboard", r.bottom <= kbTop - (16 * d).toInt())
        assertTrue("below the status bar", r.top >= (40 * d).toInt())
        val left = DockKeyboardPlacement.handleRect(DockTrigger.LEFT, w, d, kbTop)
        assertEquals(0, left.left)
        assertEquals(DockTrigger.RIGHT, DockKeyboardPlacement.handleTrigger(DockTrigger.BOTTOM))
        assertEquals(DockTrigger.LEFT, DockKeyboardPlacement.handleTrigger(DockTrigger.LEFT))
        // The dock then sits on the keyboard's top edge
        assertEquals(h - kbTop, DockKeyboardPlacement.dockInset(h, kbTop, 65))
        assertEquals(65, DockKeyboardPlacement.dockInset(h, h - 10, 65))
    }

    @Test fun keyboardTopFallsBackWhenItsBoundsLookWrong() {
        assertEquals(1500, DockKeyboardPlacement.keyboardTop(1500, h, h))
        val guess = (h * 0.55f).toInt()
        assertEquals(guess, DockKeyboardPlacement.keyboardTop(0, h, h)) // whole screen
        assertEquals(guess, DockKeyboardPlacement.keyboardTop(100, h, h)) // most of it
        assertEquals(guess, DockKeyboardPlacement.keyboardTop(1500, 1500, h)) // empty
    }

    @Test fun anImmersiveAppsZeroInsetKeepsTheLastReading() {
        assertEquals(65, DockInsets.effective(0, 65))
        assertEquals(80, DockInsets.effective(80, 65))
        assertEquals(0, DockInsets.effective(0, 0))
    }

    @Test fun keyboardVideoScenarioDockDropsBackDown() {
        // Fold8 inner screen 2160 × 1856-ish; gesture inset 48 px; keyboard top at 1100 px
        val h = 1856
        val gesture = 48
        val withKb = DockImeFollow.inset(keyboardUp = true, keyboardTop = 1100, screenH = h, gestureInsetPx = gesture, handleMode = true, drawerOpen = false)
        assertEquals(h - 1100, withKb)
        // Drawer opened: its window takes the focus, the app's keyboard closes
        val drawer = DockImeFollow.inset(true, 1100, h, gesture, handleMode = true, drawerOpen = true)
        assertEquals(gesture, drawer)
        val closed = DockImeFollow.inset(false, 0, h, gesture, handleMode = true, drawerOpen = true)
        assertEquals(gesture, closed)
        val windowH = 300
        val yUp = DockImeFollow.windowY(h, withKb, windowH)
        val yDown = DockImeFollow.windowY(h, closed, windowH)
        assertTrue(yDown > yUp)
        assertTrue(DockImeFollow.needsMove(yUp, yDown))
        assertFalse(DockImeFollow.needsMove(yDown, yDown + 1))
        // Hide mode: never above the keyboard
        assertEquals(gesture, DockImeFollow.inset(true, 1100, h, gesture, handleMode = false, drawerOpen = false))
    }

    @Test fun keyboardLiveInset() {
        assertEquals(48, DockImeFollow.liveInset(0, 48, handleMode = true, drawerOpen = false))
        assertEquals(700, DockImeFollow.liveInset(700, 48, handleMode = true, drawerOpen = false))
        assertEquals(48, DockImeFollow.liveInset(700, 48, handleMode = true, drawerOpen = true))
        assertEquals(48, DockImeFollow.liveInset(700, 48, handleMode = false, drawerOpen = false))
    }

    private class Move(val why: String, val from: DockRect?, val fromTrigger: DockTrigger?, val to: DockRect, val toTrigger: DockTrigger, val how: DockTriggerMove.How)

    @Test fun theTriggerIsReAddedNeverSlid() {
        val handle = DockKeyboardPlacement.handleRect(DockTrigger.BOTTOM, w, d, 1500)
        val higher = DockKeyboardPlacement.handleRect(DockTrigger.BOTTOM, w, d, 1400)
        assertEquals(handle.left, higher.left)
        val moves = listOf(
            Move("keyboard up: strip becomes the side handle", strip(), DockTrigger.BOTTOM, handle, DockKeyboardPlacement.handleTrigger(DockTrigger.BOTTOM), DockTriggerMove.How.READD),
            Move("keyboard down: handle back to the strip", handle, DockTrigger.RIGHT, strip(), DockTrigger.BOTTOM, DockTriggerMove.How.READD),
            Move("handle following the keyboard up and down", handle, DockTrigger.RIGHT, higher, DockTrigger.RIGHT, DockTriggerMove.How.UPDATE),
            Move("any sideways move", DockRect(100, 2400, 1100, 2439), DockTrigger.BOTTOM, DockRect(140, 2400, 1140, 2439), DockTrigger.BOTTOM, DockTriggerMove.How.READD),
            Move("same place", strip(), DockTrigger.BOTTOM, strip(), DockTrigger.BOTTOM, DockTriggerMove.How.SAME),
            Move("first placement", null, null, strip(), DockTrigger.BOTTOM, DockTriggerMove.How.ADD),
            Move("taller in place", strip(), DockTrigger.BOTTOM, strip().copy(top = strip().top - 10), DockTrigger.BOTTOM, DockTriggerMove.How.UPDATE),
        )
        for (m in moves) assertEquals(m.why, m.how, DockTriggerMove.how(m.from, m.fromTrigger, m.to, m.toTrigger))
        // the FoldDock log line names both places and why
        val reason = DockTriggerMove.reason(DockTrigger.BOTTOM, DockTrigger.RIGHT, overKeyboard = true, keyboardTop = 1500)
        val line = DockTriggerMove.describe(DockTriggerMove.How.READD, strip(), DockTrigger.BOTTOM, handle, DockTrigger.RIGHT, reason)
        assertTrue(line, line.startsWith("trigger readd: bottom ["))
        assertTrue(line, line.contains("-> right [${handle.left},"))
        assertTrue(line, line.contains("keyboard up (top at 1500 px)"))
        assertEquals("keyboard down: right side handle back to bottom strip", DockTriggerMove.reason(DockTrigger.RIGHT, DockTrigger.BOTTOM, false, 0))
    }

    @Test fun dockFollowsTheKeyboardVerticallyOnly() {
        val (x, y) = DockDockMove.keyboardTarget(312, 1100)
        assertEquals(312, x)
        assertEquals(1100, y)
        assertTrue(DockDockMove.describe(312, 2300, 312, 1100, "keyboard up").contains("x 312 (kept)"))
    }

    @Test fun everyDockWindowOptsOutOfMoveAnimations() {
        assertEquals(0x40, NO_MOVE_ANIMATION_FLAG)
        val lp = DockOverlay.overlayParams(100, 100, touchable = true)
        val field = WindowManager.LayoutParams::class.java.getField("privateFlags")
        assertTrue((field.getInt(lp) and NO_MOVE_ANIMATION_FLAG) != 0)
        val constant = runCatching { WindowManager.LayoutParams::class.java.getField("PRIVATE_FLAG_NO_MOVE_ANIMATION").getInt(null) }.getOrNull()
        if (constant != null) assertEquals(constant, NO_MOVE_ANIMATION_FLAG)
    }

    private fun assertEquals(expected: Int, actual: Int, tolerance: Int) {
        assertTrue("expected $expected ± $tolerance, was $actual", kotlin.math.abs(expected - actual) <= tolerance)
    }
}
