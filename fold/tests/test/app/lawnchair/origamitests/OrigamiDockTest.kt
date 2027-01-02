package app.lawnchair.origamitests

import app.lawnchair.dock.DockAutoHide
import app.lawnchair.dock.DockDropPreview
import app.lawnchair.dock.DockDropTarget
import app.lawnchair.dock.DockDropZones
import app.lawnchair.dock.DockForeground
import app.lawnchair.dock.DockForegroundRules
import app.lawnchair.dock.DockGeometry
import app.lawnchair.dock.DockGesture
import app.lawnchair.dock.DockHaptics
import app.lawnchair.dock.DockLayout
import app.lawnchair.dock.DockPair
import app.lawnchair.dock.DockRecents
import app.lawnchair.dock.DockRect
import app.lawnchair.dock.DockRunState
import app.lawnchair.dock.DockRunning
import app.lawnchair.dock.DockTask
import app.lawnchair.dock.DockTrigger
import app.lawnchair.dock.DockTriggerGesture
import app.lawnchair.dock.DockTriggerGesture.Out
import app.lawnchair.dock.MruEntry
import app.lawnchair.preferences.TaskbarOff
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Origami Dock's pure rules (work/dock-design/DESIGN.md): the recents list, the hide rules, the
 * strip / handle geometry and dock slots, the reveal gesture and the menu placement.
 */
class OrigamiDockTest {

    // Fold8 inner screen as the spec assumes it: 420 dpi, 1812 × 2024 px portrait (691 × 771 dp)
    private val density = 2.625f
    private val w = 1812
    private val h = 2024

    // ---- recents ----

    @Test fun recentsRecordMovesToTheFrontWithoutDuplicates() {
        var list = emptyList<MruEntry>()
        list = DockRecents.record(list, "maps", 1)
        list = DockRecents.record(list, "mail", 2)
        list = DockRecents.record(list, "maps", 3)
        assertEquals(listOf("maps", "mail"), list.map { it.pkg })
        assertEquals(3L, list.first().lastSeen)
        // Blank names are ignored
        assertEquals(list, DockRecents.record(list, " ", 4))
    }

    @Test fun recentsKeepAtMostTwenty() {
        var list = emptyList<MruEntry>()
        for (i in 0 until 30) list = DockRecents.record(list, "app$i", i.toLong())
        assertEquals(DockRecents.MAX_ENTRIES, list.size)
        assertEquals("app29", list.first().pkg)
        assertEquals("app10", list.last().pkg)
    }

    @Test fun visibleRecentsLeaveOutTheAppOnScreenPinnedOrigamiAndUnlaunchable() {
        val list = listOf("chrome", "outlook", "maps", "origami", "systemui", "settings.provider", "spotify", "youtube")
            .mapIndexed { i, p -> MruEntry(p, 100L - i) }
        val shown = DockRecents.visible(
            list,
            current = "chrome",
            pinned = setOf("outlook"),
            excluded = setOf("origami", "systemui"),
            launchable = { it != "settings.provider" },
            count = 3,
        )
        assertEquals(listOf("maps", "spotify", "youtube"), shown)
        assertTrue(DockRecents.visible(list, null, emptySet(), emptySet(), { true }, 0).isEmpty())
    }

    @Test fun usageSeedMergesNewestFirstOnePerPackage() {
        val mru = listOf(MruEntry("maps", 50), MruEntry("mail", 40))
        val usage = listOf(MruEntry("mail", 60), MruEntry("camera", 10))
        val seeded = DockRecents.seed(mru, usage)
        assertEquals(listOf("mail", "maps", "camera"), seeded.map { it.pkg })
        assertEquals(60L, seeded.first().lastSeen)
    }

    @Test fun recentsSurviveEncodeAndDecode() {
        val list = listOf(MruEntry("com.google.android.apps.maps", 1735600000000), MruEntry("com.microsoft.office.outlook", 1735500000000))
        assertEquals(list, DockRecents.decode(DockRecents.encode(list)))
        assertTrue(DockRecents.decode(null).isEmpty())
        assertEquals(listOf(MruEntry("a", 1)), DockRecents.decode("a|1\nbroken\n|5\nb|x"))
    }

    // ---- geometry ----

    @Test fun stripSitsCentredDirectlyAboveTheGestureInset() {
        val inset = 63 // 24 dp at 2.625
        val r = DockGeometry.stripRect(w, h, density, inset, 12, 40)
        assertEquals(h - inset, r.bottom)
        assertEquals(32, r.height) // 12 dp
        assertEquals(725, r.width) // 40 % of 1812
        assertEquals(r.left.toFloat(), (w - r.right).toFloat(), 1f) // centred (± 1 px)
        // Settings are clamped to 8–32 dp and 25–80 %
        assertEquals(84, DockGeometry.stripRect(w, h, density, inset, 40, 40).height)
        assertEquals(21, DockGeometry.stripRect(w, h, density, inset, 2, 40).height)
        assertEquals((w * 0.25f).toInt(), DockGeometry.stripRect(w, h, density, inset, 12, 5).width)
        assertEquals((w * 0.8f).roundToInt(), DockGeometry.stripRect(w, h, density, inset, 12, 100).width)
        // A negative inset never pushes it below the screen
        assertEquals(h, DockGeometry.stripRect(w, h, density, -10, 12, 40).bottom)
    }

    @Test fun edgeHandleIs24By120dpAt52Percent() {
        val left = DockGeometry.handleRect(DockTrigger.LEFT, w, h, density)
        val right = DockGeometry.handleRect(DockTrigger.RIGHT, w, h, density)
        assertEquals(0, left.left)
        assertEquals(63, left.width)
        assertEquals(315, left.height)
        assertEquals(w, right.right)
        assertEquals(h * 0.52f, (left.top + left.bottom) / 2f, 1f)
        assertEquals(left, DockGeometry.triggerRect(DockTrigger.LEFT, w, h, density, 63, 12, 40))
    }

    @Test fun slotRuleMatchesTheSpec() {
        // Portrait 691 dp: 10 slots; landscape 771 dp: 12
        assertEquals(10, DockGeometry.slots(691f, 2))
        assertEquals(12, DockGeometry.slots(771f, 2))
        assertEquals(0, DockGeometry.slots(40f, 2))
    }

    @Test fun portraitDockIsDrawerSixPinnedThreeRecents599dp() {
        val l = DockLayout.fit(691f, drawerButton = true, pinnedCount = 6, recentsSetting = 3, recentsAvailable = 8)
        assertEquals(6, l.pinned)
        assertEquals(3, l.recents)
        assertEquals(2, l.dividers)
        assertEquals(599f, l.widthDp, 0.01f)
    }

    @Test fun landscapeDockFitsFiveRecents711dp() {
        val l = DockLayout.fit(771f, drawerButton = true, pinnedCount = 6, recentsSetting = 5, recentsAvailable = 8)
        assertEquals(12, l.slots)
        assertEquals(5, l.recents)
        assertEquals(711f, l.widthDp, 0.01f)
        // Portrait caps recents at 3 next to 6 pinned, even when 5 are asked for
        assertEquals(3, DockLayout.fit(691f, true, 6, 5, 8).recents)
    }

    @Test fun recentsShrinkFirstAndExtraPinnedAreDropped() {
        val l = DockLayout.fit(691f, drawerButton = true, pinnedCount = 11, recentsSetting = 3, recentsAvailable = 3)
        assertEquals(9, l.pinned)
        assertEquals(0, l.recents)
        assertEquals(2, l.pinnedDropped)
        assertTrue(l.widthDp <= 691f - 48f)
    }

    @Test fun emptyRecentsShowATwoSlotPlaceholderAndZeroRecentsNoDivider() {
        val empty = DockLayout.fit(691f, true, 6, 3, 0)
        assertTrue(empty.recentsPlaceholder)
        assertEquals(2, empty.dividers)
        val none = DockLayout.fit(691f, true, 6, 0, 5)
        assertFalse(none.recentsPlaceholder)
        assertEquals(0, none.recents)
        assertEquals(1, none.dividers)
        val noDrawer = DockLayout.fit(691f, false, 6, 0, 0)
        assertEquals(0, noDrawer.dividers)
        assertEquals(24f + 6 * 44f + 5 * 12f, noDrawer.widthDp, 0.01f)
    }

    @Test fun menuStaysOffTheCreaseAndTheEdges() {
        val menuW = (DockGeometry.MENU_WIDTH_DP * density).toInt()
        val crease = w / 2f
        // An icon just left of the crease: the menu moves wholly left of it, 12 dp clear
        val left = DockGeometry.menuLeft(crease - 40f, menuW, w, density, portrait = true)
        assertTrue(left + menuW <= crease - 12 * density + 1)
        // Just right of it: wholly right
        val right = DockGeometry.menuLeft(crease + 40f, menuW, w, density, portrait = true)
        assertTrue(right >= crease + 12 * density - 1)
        // Near the screen edge: 16 dp in
        assertEquals(16 * density, DockGeometry.menuLeft(10f, menuW, w, density, portrait = true).toFloat(), 1f)
        assertTrue(DockGeometry.menuLeft(w - 10f, menuW, w, density, portrait = true) + menuW <= w - 16 * density + 1)
        // Landscape: the crease is horizontal, a centred menu may sit over the middle
        val centred = DockGeometry.menuLeft(crease, menuW, w, density, portrait = false)
        assertTrue(centred < crease && centred + menuW > crease)
    }

    // ---- gesture ----

    @Test fun upwardSwipeRevealsAfterSlop() {
        assertEquals(DockGesture.Decision.PENDING, DockGesture.recognise(DockTrigger.BOTTOM, 0f, -4f))
        assertEquals(DockGesture.Decision.REVEAL, DockGesture.recognise(DockTrigger.BOTTOM, 3f, -9f))
        // A diagonal steeper than 0.8 still counts, a flatter one waits
        assertEquals(DockGesture.Decision.REVEAL, DockGesture.recognise(DockTrigger.BOTTOM, 7f, -10f))
        assertEquals(DockGesture.Decision.PENDING, DockGesture.recognise(DockTrigger.BOTTOM, 9f, -10f))
    }

    @Test fun horizontalOrDownwardMovesAbandon() {
        assertEquals(DockGesture.Decision.ABANDON, DockGesture.recognise(DockTrigger.BOTTOM, 30f, -10f))
        assertEquals(DockGesture.Decision.ABANDON, DockGesture.recognise(DockTrigger.BOTTOM, -17f, 0f))
        assertEquals(DockGesture.Decision.ABANDON, DockGesture.recognise(DockTrigger.BOTTOM, 0f, 9f))
    }

    @Test fun edgeHandlesRevealInward() {
        assertEquals(DockGesture.Decision.REVEAL, DockGesture.recognise(DockTrigger.LEFT, 10f, 2f))
        assertEquals(DockGesture.Decision.ABANDON, DockGesture.recognise(DockTrigger.LEFT, -10f, 0f))
        assertEquals(DockGesture.Decision.REVEAL, DockGesture.recognise(DockTrigger.RIGHT, -10f, 2f))
        assertEquals(10f, DockGesture.travel(DockTrigger.RIGHT, -10f, 0f), 0f)
    }

    @Test fun followProgressRubberBandAndCommit() {
        assertEquals(0.5f, DockGesture.progress(20f), 1e-4f)
        assertEquals(1f, DockGesture.progress(80f), 1e-4f)
        assertEquals(0f, DockGesture.overshootDp(40f), 0f)
        assertEquals(3.5f, DockGesture.overshootDp(50f), 1e-4f)
        assertEquals(24f, DockGesture.overshootDp(500f), 0f)
        assertEquals(0f, DockGesture.alpha(0f), 0f)
        assertEquals(1f, DockGesture.alpha(0.6f), 1e-4f)
        assertEquals(0.96f, DockGesture.scale(0f), 1e-4f)
        assertEquals(1f, DockGesture.scale(1f), 1e-4f)
        // p ≥ 0.4 (16 dp of travel) or a 600 dp/s fling with 8 dp
        assertTrue(DockGesture.commits(16f, 0f))
        assertFalse(DockGesture.commits(15f, 0f))
        assertTrue(DockGesture.commits(8f, 650f))
        assertFalse(DockGesture.commits(7f, 2000f))
        assertFalse(DockGesture.commits(12f, 500f))
        // One haptic: only the move that crosses 0.4
        assertTrue(DockGesture.crossesCommit(15f, 17f))
        assertFalse(DockGesture.crossesCommit(17f, 20f))
        // Moving back 8 dp cancels
        assertTrue(DockGesture.cancelsByMovingBack(30f, 22f))
        assertFalse(DockGesture.cancelsByMovingBack(30f, 23f))
    }

    @Test fun swipeDownOnTheDockDismisses() {
        assertTrue(DockGesture.dismissesDown(16f, 0f))
        assertTrue(DockGesture.dismissesDown(4f, 450f))
        assertFalse(DockGesture.dismissesDown(10f, 100f))
        assertFalse(DockGesture.dismissesDown(-20f, 900f))
    }

    @Test fun autoHideChoices() {
        assertEquals(4000L, DockAutoHide.delayMs(4))
        assertNull(DockAutoHide.delayMs(0))
        assertEquals(1, DockAutoHide.index(4))
        assertEquals(3, DockAutoHide.index(0))
        assertEquals(1, DockAutoHide.index(7)) // unknown -> the 4 s default
    }

    // ---- the trigger's touch (DockTriggerGesture), positions in dp, y down ----

    /** Fold8 inner screen: the strip's default is 14 dp × 60 % (build 282), just above a 65 px (24.8 dp) inset. */
    @Test fun defaultStripIs14dpBy60PercentOnTheFold8() {
        val r = DockGeometry.stripRect(2256, 2504, density, 65, DockGeometry.STRIP_HEIGHT_DEFAULT_DP, DockGeometry.STRIP_WIDTH_DEFAULT_PERCENT)
        assertEquals(37, r.height) // 14 dp; 53 px (20 dp) in build 281 covered apps' input bars
        assertEquals(1354, r.width) // 60 %, was 902 px (40 %)
        assertEquals(2439, r.bottom) // on the top of the gesture inset, never in it
        assertEquals(2402, r.top)
    }

    @Test fun shortSwipeUpFromTheStripOpens() {
        val g = DockTriggerGesture(DockTrigger.BOTTOM)
        assertEquals(Out.Down, g.down(500f, 920f, 0))
        assertEquals(Out.None, g.move(500f, 916f, 16)) // 4 dp: under the slop
        val start = g.move(501f, 910f, 32)
        assertTrue(start is Out.RevealStart)
        assertEquals(DockTriggerGesture.State.REVEALING, g.state)
        // The finger has left the 20 dp strip: the window that took the down still gets the moves
        assertTrue(g.move(501f, 896f, 64) is Out.Follow)
        val end = g.up(501f, 896f, 80, 300f) as Out.End
        assertTrue(end.commit)
        assertEquals(24f, end.travelDp, 1e-3f)
        assertEquals(DockTriggerGesture.State.IDLE, g.state)
    }

    @Test fun quickFlickOpensWithOnly8dp() {
        val g = DockTriggerGesture(DockTrigger.BOTTOM)
        g.down(500f, 920f, 0)
        assertTrue(g.move(500f, 911f, 10) is Out.RevealStart)
        val end = g.up(500f, 911f, 20, 900f) as Out.End
        assertTrue(end.why, end.commit)
        // The same 9 dp slowly: not enough
        g.down(500f, 920f, 100)
        g.move(500f, 911f, 150)
        val slow = g.up(500f, 911f, 400, 100f) as Out.End
        assertFalse(slow.commit)
        assertTrue(slow.why, slow.why.startsWith("short"))
    }

    @Test fun sidewaysAndDownwardMovesAreRejectedWithAReason() {
        val g = DockTriggerGesture(DockTrigger.BOTTOM)
        g.down(500f, 920f, 0)
        val side = g.move(530f, 915f, 30) as Out.Rejected
        assertTrue(side.why, side.why.startsWith("sideways"))
        assertEquals(Out.None, g.move(530f, 880f, 60)) // rejected stays rejected
        // ...and the app gets the move instead (pass-through along the finger's path)
        assertEquals(Out.PassThrough(DockTriggerGesture.PassKind.STROKE, 70), g.up(530f, 880f, 70, 2000f))
        g.down(500f, 920f, 100)
        val down = g.move(500f, 930f, 120) as Out.Rejected
        assertTrue(down.why, down.why.contains("away from the screen"))
    }

    @Test fun movingBackCancelsTheReveal() {
        val g = DockTriggerGesture(DockTrigger.BOTTOM)
        g.down(500f, 920f, 0)
        g.move(500f, 900f, 20)
        val back = g.move(500f, 909f, 40) as Out.End
        assertFalse(back.commit)
        assertTrue(back.why, back.why.startsWith("moved back"))
    }

    @Test fun holdOpensWithoutASwipe() {
        // The bottom strip (hold turned on in Settings) takes 600 ms
        val g = DockTriggerGesture(DockTrigger.BOTTOM, holdToOpen = true)
        g.down(500f, 920f, 1000)
        assertEquals(Out.None, g.holdCheck(1400)) // too soon
        g.move(502f, 918f, 1450) // a little wobble is still a hold
        assertEquals(Out.Hold(600), g.holdCheck(1600))
        assertEquals(DockTriggerGesture.State.HELD, g.state)
        // Lifting (or moving) after the hold does nothing more
        assertEquals(Out.None, g.move(500f, 880f, 1500))
        assertEquals(Out.None, g.up(500f, 880f, 1600, 0f))
    }

    @Test fun holdIsAlsoSeenOnAMoveAndNotWhenOffOrMoved() {
        val g = DockTriggerGesture(DockTrigger.BOTTOM, holdToOpen = true)
        g.down(500f, 920f, 0)
        assertEquals(Out.Hold(650), g.move(501f, 921f, 650))
        val edge = DockTriggerGesture(DockTrigger.RIGHT, holdToOpen = true)
        edge.down(855f, 500f, 0)
        assertEquals(Out.Hold(400), edge.holdCheck(400)) // edge handles: 400 ms
        val off = DockTriggerGesture(DockTrigger.BOTTOM, holdToOpen = false)
        off.down(500f, 920f, 0)
        assertEquals(Out.None, off.holdCheck(1000))
        // Hold off: a still finger is the app's long-press
        assertEquals(Out.PassThrough(DockTriggerGesture.PassKind.LONG_PRESS, 1000), off.up(500f, 920f, 1000, 0f))
        // Moved 8 dp sideways first (not enough to reject): no longer a hold
        val moved = DockTriggerGesture(DockTrigger.BOTTOM, holdToOpen = true)
        moved.down(500f, 920f, 0)
        moved.move(509f, 920f, 100)
        assertEquals(Out.None, moved.holdCheck(500))
    }

    @Test fun tapPassesThroughToTheApp() {
        val g = DockTriggerGesture(DockTrigger.BOTTOM)
        g.down(500f, 920f, 0)
        assertEquals(Out.PassThrough(DockTriggerGesture.PassKind.TAP, 120), g.up(500f, 921f, 120, 0f))
    }

    @Test fun systemCancelNeverOpens() {
        val g = DockTriggerGesture(DockTrigger.BOTTOM)
        g.down(500f, 920f, 0)
        g.move(500f, 900f, 20)
        val end = g.cancel() as Out.End
        assertFalse(end.commit)
        assertTrue(end.why, end.why.contains("cancelled by the system"))
        g.down(500f, 920f, 100)
        assertTrue(g.cancel() is Out.Rejected)
        assertEquals(Out.None, g.cancel())
    }

    @Test fun edgeHandlesSwipeInward() {
        val left = DockTriggerGesture(DockTrigger.LEFT)
        left.down(5f, 500f, 0)
        assertTrue(left.move(15f, 502f, 20) is Out.RevealStart)
        assertTrue((left.up(30f, 502f, 60, 0f) as Out.End).commit)
        val right = DockTriggerGesture(DockTrigger.RIGHT)
        right.down(855f, 500f, 0)
        assertTrue(right.move(845f, 500f, 20) is Out.RevealStart)
        assertTrue((right.up(835f, 500f, 60, 0f) as Out.End).commit)
        // Outward (off the screen) is rejected
        right.down(855f, 500f, 100)
        assertTrue(right.move(865f, 500f, 120) is Out.Rejected)
    }

    @Test fun feedOverHomeStaysHome() {
        val feed = "dev.dawnofwar911.enhancedfeed"
        assertTrue(DockForegroundRules.feedOverHome(feed, feed, DockForeground.ORIGAMI_HOME))
        assertFalse(DockForegroundRules.feedOverHome(feed, feed, DockForeground.APP))
        assertFalse(DockForegroundRules.feedOverHome("com.example", feed, DockForeground.ORIGAMI_HOME))
        assertFalse(DockForegroundRules.feedOverHome(feed, null, DockForeground.ORIGAMI_HOME))
    }

    // ---- running dots, haptics, drop preview, taskbar (stage 1) ----

    @Test fun runningDots() {
        val tasks = listOf(
            DockTask(1, "com.spotify", visible = true),
            DockTask(2, "com.whatsapp", visible = false),
            DockTask(3, "com.sec.android.app.launcher", visible = false),
            DockTask(4, "dev.x", visible = false, activity = "dev.x.MyLauncher"),
        )
        val homes = setOf("com.sec.android.app.launcher")
        val s = DockRunning.states(listOf("com.spotify", "com.whatsapp", "com.maps", "com.sec.android.app.launcher", "dev.x"), tasks, setOf("com.front"), homes)
        assertEquals(DockRunState.ON_SCREEN, s["com.spotify"])
        assertEquals(DockRunState.RUNNING, s["com.whatsapp"])
        assertEquals(DockRunState.NONE, s["com.maps"])
        assertEquals(DockRunState.NONE, s["com.sec.android.app.launcher"])
        assertEquals(DockRunState.NONE, s["dev.x"])
        // Without Shizuku (no tasks): only the app in front
        val front = DockRunning.states(listOf("com.front", "com.whatsapp"), emptyList(), setOf("com.front"), homes)
        assertEquals(DockRunState.ON_SCREEN, front["com.front"])
        assertEquals(DockRunState.NONE, front["com.whatsapp"])
        assertTrue(DockRunning.alpha(DockRunState.ON_SCREEN) > DockRunning.alpha(DockRunState.RUNNING))
        assertEquals(0f, DockRunning.alpha(DockRunState.NONE), 0f)
    }

    @Test fun pairDot() {
        val p = DockPair("a", "b")
        assertEquals(DockRunState.ON_SCREEN, DockRunning.pairState(p, mapOf("a" to DockRunState.ON_SCREEN, "b" to DockRunState.ON_SCREEN)))
        assertEquals(DockRunState.RUNNING, DockRunning.pairState(p, mapOf("a" to DockRunState.ON_SCREEN)))
        assertEquals(DockRunState.NONE, DockRunning.pairState(p, emptyMap()))
    }

    @Test fun haptics() {
        assertTrue(DockHaptics.allowed(true, 1))
        assertTrue(DockHaptics.allowed(true, null))
        assertFalse(DockHaptics.allowed(true, 0))
        assertFalse(DockHaptics.allowed(false, 1))
        assertTrue(DockHaptics.crossesIntoHalf(DockDropTarget.CANCEL, DockDropTarget.LEFT))
        assertTrue(DockHaptics.crossesIntoHalf(DockDropTarget.LEFT, DockDropTarget.RIGHT))
        assertFalse(DockHaptics.crossesIntoHalf(DockDropTarget.LEFT, DockDropTarget.LEFT))
        assertFalse(DockHaptics.crossesIntoHalf(DockDropTarget.LEFT, DockDropTarget.FULL_SCREEN))
        assertFalse(DockHaptics.crossesIntoHalf(DockDropTarget.CANCEL, DockDropTarget.POPUP))
        assertTrue(DockHaptics.revealTick(alreadyTicked = false))
        assertFalse(DockHaptics.revealTick(alreadyTicked = true))
    }

    @Test fun dropPreviewArea() {
        val zones = DockDropZones.of(2160, 1856, 2.625f, 1600, popupAvailable = false)
        assertEquals(DockRect(0, 0, 1080, 1856 - 200), DockDropPreview.area(DockDropTarget.LEFT, zones, 2160, 1856, 200))
        assertEquals(DockRect(1080, 0, 2160, 1856 - 200), DockDropPreview.area(DockDropTarget.RIGHT, zones, 2160, 1856, 200))
        assertEquals(zones.full, DockDropPreview.area(DockDropTarget.FULL_SCREEN, zones, 2160, 1856, 200))
        assertNull(DockDropPreview.area(DockDropTarget.CANCEL, zones, 2160, 1856, 200))
        assertEquals((96 * 2.625f).toInt(), DockDropPreview.iconPx(DockRect(0, 0, 1080, 1656), 2.625f))
        assertEquals(40, DockDropPreview.iconPx(DockRect(0, 0, 100, 100), 2.625f))
    }

    @Test fun taskbarOffOnlyWhenOnAndOnce() {
        assertEquals(TaskbarOff.Plan.BACKUP_AND_TURN_OFF, TaskbarOff.plan(true, 0))
        assertEquals(TaskbarOff.Plan.NOTHING, TaskbarOff.plan(false, 0))
        assertEquals(TaskbarOff.Plan.NOTHING, TaskbarOff.plan(null, 0))
        // After Restore settings put it back on, the step doesn't undo the restore
        assertEquals(TaskbarOff.Plan.NOTHING, TaskbarOff.plan(true, TaskbarOff.DONE))
    }
}
