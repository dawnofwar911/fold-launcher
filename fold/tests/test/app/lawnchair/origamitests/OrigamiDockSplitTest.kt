package app.lawnchair.origamitests

import app.lawnchair.dock.DockDragRules
import app.lawnchair.dock.DockDrawerLogic
import app.lawnchair.dock.DockDropTarget
import app.lawnchair.dock.DockDropZones
import app.lawnchair.dock.DockForeground
import app.lawnchair.dock.DockForegroundRules
import app.lawnchair.dock.DockHideReason
import app.lawnchair.dock.DockHideRules
import app.lawnchair.dock.DockInsets
import app.lawnchair.dock.DockKeyboardMode
import app.lawnchair.dock.DockKeyboardPlacement
import app.lawnchair.dock.DockRect
import app.lawnchair.dock.DockShellCommands
import app.lawnchair.dock.DockSignals
import app.lawnchair.dock.DockSplitCheck
import app.lawnchair.dock.DockSplitMethod
import app.lawnchair.dock.DockSplitPlan
import app.lawnchair.dock.DockSplitSide
import app.lawnchair.dock.DockTaskList
import app.lawnchair.dock.DockTrigger
import app.lawnchair.dock.DockWindowBox
import app.lawnchair.dock.DockWindowsResult
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Origami Dock build 282 (Alex on 281: not everywhere, no drag to split, drawer goes home, split
 * doesn't open): the keyboard side handle, overlay windows that aren't app switches, drag
 * targets, the did-it-split check, the split plan and shell commands, and the dock's drawer.
 */
class OrigamiDockSplitTest {

    // The Fold8 Ultra inner screen from the build 281 report: 2256 × 2504 px @ 2.625, inset 65 px
    private val w = 2256
    private val h = 2504
    private val d = 2.625f
    private val dockTop = h - 65 - (8 * d).toInt() - (64 * d).toInt()

    // ---- keyboard: side handle instead of hiding ----

    private val showing = DockSignals(enabled = true, innerScreen = true, foreground = DockForeground.APP)

    @Test fun keyboardUpKeepsTheStripWithTheSideHandle() {
        assertNull(DockHideRules.reason(showing.copy(keyboardUp = true, keyboardHandle = true)))
        assertEquals(DockHideReason.KEYBOARD, DockHideRules.reason(showing.copy(keyboardUp = true, keyboardHandle = false)))
        // The dock's own drawer search never hides it
        assertNull(DockHideRules.reason(showing.copy(keyboardUp = true, keyboardHandle = false, drawerOpen = true)))
        // Everything else still hides
        assertEquals(DockHideReason.KEYGUARD, DockHideRules.reason(showing.copy(keyboardUp = true, keyboardHandle = true, keyguardLocked = true)))
        assertEquals(DockHideReason.ORIGAMI_HOME, DockHideRules.reason(showing.copy(keyboardHandle = true, foreground = DockForeground.ORIGAMI_HOME)))
        assertEquals(DockHideReason.PIP, DockHideRules.reason(showing.copy(keyboardHandle = true, pipUp = true)))
    }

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

    // ---- front app: overlays aren't app switches ----

    @Test fun onlyAppWindowsCountAsTheAppInFront() {
        assertTrue(DockForegroundRules.countsAsFront(DockForegroundRules.WINDOW_APPLICATION))
        assertTrue(DockForegroundRules.countsAsFront(null))
        assertFalse(DockForegroundRules.countsAsFront(DockForegroundRules.WINDOW_SYSTEM)) // Dynamic Island, screen recorder
        assertFalse(DockForegroundRules.countsAsFront(DockForegroundRules.WINDOW_ACCESSIBILITY_OVERLAY))
        assertFalse(DockForegroundRules.countsAsFront(DockForegroundRules.WINDOW_INPUT_METHOD))
    }

    // ---- drag targets (board 04) ----

    @Test fun dropZonesFollowBoard04() {
        val z = DockDropZones.of(w, h, d, dockTop, popupAvailable = true)
        assertEquals(DockDropTarget.FULL_SCREEN, z.hitTest(w / 2f, 70 * d))
        assertEquals(DockDropTarget.RIGHT, z.hitTest(w * 0.75f, h / 2f))
        assertEquals(DockDropTarget.LEFT, z.hitTest(w * 0.25f, h / 2f))
        assertEquals(DockDropTarget.CANCEL, z.hitTest(w / 2f, dockTop + 10f))
        assertEquals(DockDropTarget.CANCEL, z.hitTest(w / 2f, h - 20f))
        val p = z.popup
        assertNotNull(p)
        assertEquals(DockDropTarget.POPUP, z.hitTest(p!!.centerX, (p.top + p.bottom) / 2f))
        // The gap on the hinge goes to the nearer half
        assertEquals(DockDropTarget.RIGHT, z.hitTest(w / 2f + 2f, h / 2f))
        assertEquals(DockDropTarget.LEFT, z.hitTest(w / 2f - 2f, h / 2f))
        // Halves meet the hinge with 6 dp each side, end 16 dp above the dock
        assertEquals(w / 2 + (6 * d).toInt(), z.right.left, 1)
        assertEquals(dockTop - (16 * d).toInt(), z.left.bottom, 1)
    }

    @Test fun noPopupTargetWithoutShizuku() {
        val z = DockDropZones.of(w, h, d, dockTop, popupAvailable = false)
        assertNull(z.popup)
        assertNull(z.rectOf(DockDropTarget.POPUP))
        assertNull(z.rectOf(DockDropTarget.CANCEL))
    }

    @Test fun dragStartsAfterTheLongPressOrAQuickPull() {
        assertFalse(DockDragRules.startsAfterLongPress(3f, 4f))
        assertTrue(DockDragRules.startsAfterLongPress(6f, 6f))
        assertTrue(DockDragRules.startsByQuickPull(5f, -30f))
        assertFalse(DockDragRules.startsByQuickPull(40f, -30f)) // sideways
        assertFalse(DockDragRules.startsByQuickPull(0f, 30f)) // down is the dismiss
        assertEquals(DockSplitSide.LEFT, DockDragRules.sideOf(DockDropTarget.LEFT))
        assertEquals(DockSplitSide.RIGHT, DockDragRules.sideOf(DockDropTarget.RIGHT))
        assertNull(DockDragRules.sideOf(DockDropTarget.FULL_SCREEN))
    }

    // ---- did it split? ----

    private fun app(l: Int, t: Int, r: Int, b: Int) = DockWindowBox(DockForegroundRules.WINDOW_APPLICATION, DockRect(l, t, r, b))

    @Test fun splitCheckReadsTheWindowList() {
        // Build 281: one full-screen window 600 ms after the adjacent launch
        assertEquals(DockWindowsResult.FULL_SCREEN, DockSplitCheck.result(listOf(app(0, 0, w, h)), w, h))
        assertEquals(DockWindowsResult.SPLIT, DockSplitCheck.result(listOf(app(0, 0, 1120, h), app(1136, 0, w, h)), w, h))
        // Build 292: a divider with an app still full screen is the split animating in, not a split
        assertEquals(
            DockWindowsResult.SETTLING,
            DockSplitCheck.result(listOf(app(0, 0, w, h), DockWindowBox(DockForegroundRules.WINDOW_SPLIT_DIVIDER, DockRect(1120, 0, 1136, h))), w, h),
        )
        assertEquals(DockWindowsResult.POPUP, DockSplitCheck.result(listOf(app(0, 0, w, h), app(300, 400, 1500, 1800)), w, h))
        assertEquals(DockWindowsResult.UNKNOWN, DockSplitCheck.result(emptyList(), w, h))
        assertEquals("2 app windows [0,0][1120,2504] [1136,0][2256,2504]", DockSplitCheck.describe(listOf(app(0, 0, 1120, h), app(1136, 0, w, h))))
    }

    // ---- the plan and the shell ----

    @Test fun splitPlanIsPublicApisUnlessTheDeveloperOptionIsOn() {
        // Build 292: WMShell's command restarted SystemUI, so it runs only with its developer option
        assertEquals(listOf(DockSplitMethod.ADJACENT), DockSplitPlan.forSplit(shellSplit = false, toggleListed = false))
        assertEquals(listOf(DockSplitMethod.ADJACENT, DockSplitMethod.A11Y_TOGGLE), DockSplitPlan.forSplit(shellSplit = false, toggleListed = true))
        assertEquals(
            listOf(DockSplitMethod.SHELL_SPLIT, DockSplitMethod.ADJACENT, DockSplitMethod.A11Y_TOGGLE),
            DockSplitPlan.forSplit(shellSplit = true, toggleListed = true),
        )
        // No pop-up in the split ladder (it landed on a working split in 292)
        assertFalse(DockSplitPlan.forSplit(shellSplit = true, toggleListed = true).any { it == DockSplitMethod.SHELL_POPUP || it == DockSplitMethod.OPTIONS_POPUP })
        assertEquals(DockSplitMethod.SHELL_POPUP, DockSplitPlan.forPopup(true).first())
        assertEquals(listOf(DockSplitMethod.OPTIONS_POPUP), DockSplitPlan.forPopup(false))
        // NEW_TASK | MULTIPLE_TASK | LAUNCH_ADJACENT
        assertEquals(0x18001000, DockSplitPlan.ADJACENT_FLAGS)
        assertEquals(7, DockSplitPlan.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)
    }

    @Test fun popupBoundsSitOnTheChosenSide() {
        val c = DockSplitPlan.popupBounds(w, h, null)
        assertEquals(w - c.right, c.left, 1)
        assertTrue(DockSplitPlan.popupBounds(w, h, DockSplitSide.RIGHT).right > w * 0.9f)
        assertTrue(DockSplitPlan.popupBounds(w, h, DockSplitSide.LEFT).left < w * 0.1f)
    }

    @Test fun shellCommandsAreWmShellsOwn() {
        assertEquals(
            listOf("dumpsys", "activity", "service", "SystemUIService", "WMShell", "splitscreen", "moveToSideStage", "42", "1"),
            DockShellCommands.moveToSideStage(42, DockSplitSide.RIGHT),
        )
        assertEquals("0", DockShellCommands.moveToSideStage(42, DockSplitSide.LEFT).last())
        assertEquals(DockSplitSide.LEFT, DockSplitSide.RIGHT.opposite)
        assertEquals(listOf("am", "start", "--windowingMode", "5", "--user", "0", "-n", "com.x/.Main"), DockShellCommands.startPopup("com.x/.Main", 0))
        assertTrue(DockShellCommands.supportsMoveToSideStage("splitscreen\n  moveToSideStage <taskId> <SideStagePosition>"))
        assertFalse(DockShellCommands.supportsMoveToSideStage("pip\n  help"))
        assertTrue(DockShellCommands.moveLooksRefused("Unknown command: splitscreen"))
        assertFalse(DockShellCommands.moveLooksRefused(""))
        assertEquals(0 to "ok\nmore", DockShellCommands.parseResult("exit=0\nok\nmore"))
        assertEquals(-1 to "", DockShellCommands.parseResult(null))
        assertEquals(255 to "", DockShellCommands.parseResult("exit=255"))
    }

    @Test fun taskListParsesBothShellFormats() {
        val stack = """
            RootTask id=12 bounds=[0,0][2256,2504] displayId=0 userId=0
              taskId=812: com.android.chrome/com.google.android.apps.chrome.Main bounds=[0,0][2256,2504] userId=0 visible=true topActivity=ComponentInfo{com.android.chrome/org.chromium.chrome.browser.ChromeTabbedActivity}
            RootTask id=11 bounds=[0,0][2256,2504] displayId=0 userId=0
              taskId=790: com.hark.android/com.hark.android.MainActivity bounds=[0,0][2256,2504] userId=0 visible=false topActivity=ComponentInfo{com.hark.android/com.hark.android.MainActivity}
        """.trimIndent()
        val tasks = DockTaskList.parse(stack)
        assertEquals(listOf(812, 790), tasks.map { it.id })
        assertEquals(true, DockTaskList.taskOf(tasks, "com.android.chrome")?.visible)
        assertEquals(790, DockTaskList.taskOf(tasks, "com.hark.android")?.id)
        assertNull(DockTaskList.taskOf(tasks, "com.whatsapp"))
        val dump = """
              * Task{e3f1a2 #812 type=standard A=10171:com.android.chrome U=0 visible=true visibleRequested=true mode=fullscreen translucent=false sz=1}
              * Task{c0ffee #1 type=home A=10045:com.sec.android.app.launcher U=0 visible=false mode=fullscreen}
              * Task{abc123 #790 type=standard A=10333:com.hark.android U=0 visible=false mode=fullscreen}
        """.trimIndent()
        val t2 = DockTaskList.parse(dump)
        assertEquals(listOf(812, 790), t2.map { it.id })
        assertEquals("com.hark.android", t2[1].pkg)
        assertEquals(false, t2[1].visible)
    }

    // ---- the dock's drawer ----

    private val labels = listOf("Chrome", "WhatsApp", "Écran", "1Password", "calendar", "Hark", "Google Maps", "Maps")

    @Test fun drawerSortsAToZWithNumbersLast() {
        val order = DockDrawerLogic.sortedIndices(labels, Locale.UK)
        assertEquals(listOf("calendar", "Chrome", "Écran", "Google Maps", "Hark", "Maps", "WhatsApp", "1Password"), order.map { labels[it] })
        assertEquals("E", DockDrawerLogic.letterOf("Écran"))
        assertEquals("#", DockDrawerLogic.letterOf("1Password"))
        assertEquals("#", DockDrawerLogic.letterOf(""))
    }

    @Test fun drawerSearchPutsStartsFirstThenWordsThenContains() {
        val order = DockDrawerLogic.sortedIndices(labels, Locale.UK)
        assertEquals(listOf("Maps", "Google Maps"), DockDrawerLogic.filter(labels, order, "map").map { labels[it] })
        assertEquals(listOf("Écran"), DockDrawerLogic.filter(labels, order, "ecr").map { labels[it] })
        assertEquals(listOf("WhatsApp", "1Password"), DockDrawerLogic.filter(labels, order, "a").filter { labels[it] in setOf("WhatsApp", "1Password") }.map { labels[it] })
        assertEquals(order, DockDrawerLogic.filter(labels, order, "  "))
        assertTrue(DockDrawerLogic.filter(labels, order, "zzz").isEmpty())
    }

    @Test fun drawerRowsHaveALetterHeaderPerLetterExceptWhileSearching() {
        val order = DockDrawerLogic.sortedIndices(labels, Locale.UK)
        val rows = DockDrawerLogic.rows(labels, order, searching = false)
        val headers = rows.filterIsInstance<DockDrawerLogic.Row.Header>().map { it.letter }
        assertEquals(listOf("C", "E", "G", "H", "M", "W", "#"), headers)
        assertEquals(labels.size + headers.size, rows.size)
        assertTrue(DockDrawerLogic.rows(labels, order, searching = true).none { it is DockDrawerLogic.Row.Header })
    }

    @Test fun drawerPanelFitsAboveTheDock() {
        val r = DockDrawerLogic.panelRect(w, h, d, dockTop, (543 * d).toInt())
        assertEquals(dockTop - (12 * d).toInt(), r.bottom, 1)
        assertTrue(r.top >= (56 * d).toInt())
        assertTrue(r.height <= h * 0.62f + 1)
        assertTrue(r.width <= (760 * d).toInt() + 1)
        assertEquals(w - r.right, r.left, 1)
        assertEquals(6, DockDrawerLogic.columns(r.width / d))
        assertEquals(3, DockDrawerLogic.columns(200f))
        assertEquals(8, DockDrawerLogic.columns(2000f))
    }

    private fun assertEquals(expected: Int, actual: Int, tolerance: Int) {
        assertTrue("expected $expected ± $tolerance, was $actual", kotlin.math.abs(expected - actual) <= tolerance)
    }
}
