package app.lawnchair.origamitests

import app.lawnchair.dock.DockShellCommands
import app.lawnchair.dock.DockSplitMethod
import app.lawnchair.dock.DockSplitOutcome
import app.lawnchair.dock.DockSplitPlan
import app.lawnchair.dock.DockSplitSequence
import app.lawnchair.dock.DockSplitSide
import app.lawnchair.dock.DockSplitWatch
import app.lawnchair.dock.DockTask
import app.lawnchair.dock.DockTaskList
import app.lawnchair.dock.DockWindowsResult
import app.lawnchair.dock.DockWmShellGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Origami Dock build 307 (Alex, 31 Dec 2026: "somewhat works with Shizuku on"): launch adjacent
 * opened the app full screen 4 times out of 4 on One UI 8 and the accessibility split toggle
 * isn't listed, so Split with Shizuku (WMShell moveToSideStage) is the way, on by default and
 * guarded: SystemUI's pid before and after, one call at least 1.5 s apart, never while a split is
 * up, off for the session after a SystemUI restart. Also: a third app dropped on a split did
 * nothing ("split before try 2/2"), and Origami's own Settings on screen read as "?".
 */
class OrigamiDockSplitShizukuTest {

    // ---- the plan ----

    @Test fun fromFullScreenWithShizukuTriesWmShellThenAdjacent() {
        // build 307: "will try shell_split → adjacent" (toggle not listed on One UI 8)
        assertEquals(listOf(DockSplitMethod.SHELL_SPLIT, DockSplitMethod.ADJACENT), DockSplitPlan.forSplit(shellSplit = true, toggleListed = false))
    }

    @Test fun onASplitOnlyTheAdjacentLaunchRuns() {
        // never WMShell (the build 292 restart) and never the toggle (it would close the split)
        val plan = DockSplitPlan.forSplit(shellSplit = true, toggleListed = true, splitUp = true)
        // build 313: then, from full screen only, the kept app goes back beside it (SHELL_REJOIN)
        assertEquals(listOf(DockSplitMethod.ADJACENT, DockSplitMethod.SHELL_REJOIN), plan)
        assertEquals(listOf(DockSplitMethod.ADJACENT), DockSplitPlan.forSplit(shellSplit = false, toggleListed = true, splitUp = true))
        assertFalse(DockSplitMethod.SHELL_SPLIT in plan)
    }

    @Test fun aSplitThatWasAlreadyUpDoesNotEndTheRequest() {
        // 00:19:12 "split before try 2/2 the screen reads SPLIT ... 2 ms after the request": Messages never launched
        assertEquals(DockSplitOutcome.SPLIT, DockSplitSequence.beforeTry(DockSplitMethod.ADJACENT, 1, DockWindowsResult.SPLIT).first?.outcome)
        val (stop, skip) = DockSplitSequence.beforeTry(DockSplitMethod.ADJACENT, 1, DockWindowsResult.SPLIT, splitAtStart = true)
        assertNull(stop)
        assertNull(skip)
        // and WMShell still never runs on it
        assertNotNull(DockSplitSequence.beforeTry(DockSplitMethod.SHELL_SPLIT, 0, DockWindowsResult.SPLIT, splitAtStart = true).second)
    }

    // ---- the watch, when the split was up before the try ----

    @Test fun aSplitAlreadyOnScreenOnlyCountsOnceTheAppCameUp() {
        val watch = DockSplitWatch(0)
        assertEquals(DockSplitWatch.Verdict.Wait, watch.feed(DockWindowsResult.SPLIT, "s", 400, targetShown = false))
        assertEquals(DockSplitWatch.Verdict.Wait, watch.feed(DockWindowsResult.SPLIT, "s", 600, targetShown = false))
        assertEquals(DockSplitWatch.Verdict.Wait, watch.feed(DockWindowsResult.SPLIT, "s", 800, targetShown = false))
        val v = watch.feed(DockWindowsResult.SPLIT, "s", 1000, targetShown = true)
        assertTrue(v is DockSplitWatch.Verdict.Done && v.result == DockWindowsResult.SPLIT)
    }

    @Test fun aSplitThatNeverShowsTheAppEndsAtTheDeadline() {
        val watch = DockSplitWatch(0)
        var v: DockSplitWatch.Verdict = DockSplitWatch.Verdict.Wait
        var t = 400L
        while (v == DockSplitWatch.Verdict.Wait && t < 10_000) {
            v = watch.feed(DockWindowsResult.SPLIT, "s", t, targetShown = false)
            t += DockSplitWatch.POLL_MS
        }
        assertTrue(v is DockSplitWatch.Verdict.Done && v.result == DockWindowsResult.SPLIT)
        assertTrue((v as DockSplitWatch.Verdict.Done).ms >= DockSplitWatch.DEADLINE_MS)
        assertEquals(DockSplitOutcome.UNCHANGED, DockSplitSequence.replaceOutcome(DockWindowsResult.SPLIT, targetSeen = false, undecided = false))
    }

    @Test fun replaceOutcomes() {
        assertEquals(DockSplitOutcome.SPLIT, DockSplitSequence.replaceOutcome(DockWindowsResult.SPLIT, targetSeen = true, undecided = false))
        // One UI closed the split and opened it full screen
        assertEquals(DockSplitOutcome.NOTHING_WORKED, DockSplitSequence.replaceOutcome(DockWindowsResult.FULL_SCREEN, targetSeen = true, undecided = false))
        assertEquals(DockSplitOutcome.POPUP, DockSplitSequence.replaceOutcome(DockWindowsResult.POPUP, targetSeen = true, undecided = false))
        assertEquals(DockSplitOutcome.UNDECIDED, DockSplitSequence.replaceOutcome(DockWindowsResult.SETTLING, targetSeen = true, undecided = true))
        assertEquals(DockSplitOutcome.UNCHECKED, DockSplitSequence.replaceOutcome(DockWindowsResult.UNKNOWN, targetSeen = false, undecided = false))
    }

    // ---- the guard ----

    @Test fun guardKeepsCallsApart() {
        val g = DockWmShellGuard()
        assertEquals(0L, g.waitMs(1000))
        assertTrue(g.beforeCall(11026, 1000))
        assertTrue(g.called(1000, 11026))
        assertEquals(DockWmShellGuard.MIN_GAP_MS - 500, g.waitMs(1500))
        assertEquals(0L, g.waitMs(1000 + DockWmShellGuard.MIN_GAP_MS))
    }

    @Test fun guardNeverCallsBlind() {
        val g = DockWmShellGuard()
        assertFalse(g.beforeCall(null, 0))
        // not a restart: only this call is skipped
        assertNull(g.disabledReason)
        assertTrue(g.beforeCall(11026, 100))
    }

    @Test fun aSystemUiRestartAfterOurCallTurnsTheWayOff() {
        // build 292: SystemUI pid 6407 → 11026 0.7 s after moveToSideStage
        val g = DockWmShellGuard()
        assertTrue(g.beforeCall(6407, 0))
        assertTrue(g.called(10, 6407))
        assertFalse(g.afterCall(11026))
        assertNotNull(g.disabledReason)
        assertTrue(g.disabledReason!!.contains("6407 → 11026"))
        // and it stays off
        assertFalse(g.beforeCall(11026, 120_000))
    }

    @Test fun aRestartSeenAtTheNextCallIsAttributedWithinAMinute() {
        val g = DockWmShellGuard()
        assertTrue(g.beforeCall(6407, 0))
        g.called(0, 6407)
        assertTrue(g.afterCall(6407))
        // SystemUI restarted later, 20 s after our call: ours, off
        assertFalse(g.beforeCall(11026, 20_000))
        assertNotNull(g.disabledReason)
    }

    @Test fun aRestartLongAfterOurLastCallIsNotOurs() {
        val g = DockWmShellGuard()
        assertTrue(g.beforeCall(6407, 0))
        g.called(0, 6407)
        assertTrue(g.beforeCall(11026, DockWmShellGuard.ATTRIBUTE_MS + 1))
        assertNull(g.disabledReason)
    }

    @Test fun anotherPidInTheCallsOwnDumpTurnsTheWayOff() {
        val g = DockWmShellGuard()
        assertTrue(g.beforeCall(6407, 0))
        assertFalse(g.called(5, 11026))
        assertNotNull(g.disabledReason)
        val h = DockWmShellGuard()
        assertTrue(h.beforeCall(6407, 0))
        assertFalse(h.observed(11026))
        assertNotNull(h.disabledReason)
    }

    @Test fun systemUiGoneAfterACallTurnsTheWayOff() {
        val g = DockWmShellGuard()
        assertTrue(g.beforeCall(11026, 0))
        g.called(0, null)
        assertFalse(g.afterCall(null))
        assertNotNull(g.disabledReason)
    }

    // ---- reading the shell ----

    @Test fun pidsFromPidofPsAndTheDumpHeader() {
        assertEquals(11026, DockShellCommands.parsePid("11026\n"))
        assertNull(DockShellCommands.parsePid(""))
        assertNull(DockShellCommands.parsePid("pidof: not found"))
        // build 307's own moveToSideStage output
        val dump = "SystemUI Revival Count:0 SERVICE com.android.systemui/.SystemUIService f28b847 pid=11026 user=0 Client: Dump starting: 12-31 00:19:07.239"
        assertEquals(11026, DockShellCommands.pidFromDump(dump))
        assertNull(DockShellCommands.pidFromDump("exit=0"))
        val ps = "  PID NAME\n    1 init\n 2210 com.android.systemui:screenshot\n11026 com.android.systemui\n 9398 dev.dawnofwar911.foldlauncher\n"
        assertEquals(11026, DockShellCommands.pidFromPs(ps))
        assertEquals(listOf("pidof", "com.android.systemui"), DockShellCommands.systemUiPid())
    }

    @Test fun moveToSideStageTakesTheAskedSide() {
        // 00:19:07 "moveToSideStage 9538 (com.readdle.spark) 1": Spark to the right, Settings stayed left
        assertEquals(
            listOf("dumpsys", "activity", "service", "SystemUIService", "WMShell", "splitscreen", "moveToSideStage", "9538", "1"),
            DockShellCommands.moveToSideStage(9538, DockSplitSide.RIGHT),
        )
        assertEquals("0", DockShellCommands.moveToSideStage(9538, DockSplitSide.LEFT).last())
    }

    @Test fun helpSectionForTheLog() {
        val help = "Window Manager Shell commands:\n  bubbles removeAll\n  splitscreen\n    moveToSideStage <taskId> <SideStagePosition>\n    removeFromSideStage <taskId>\n"
        val s = DockShellCommands.helpSection(help)
        assertTrue(s.startsWith("splitscreen moveToSideStage"))
        assertFalse(s.contains('\n'))
        assertEquals("(no splitscreen section)", DockShellCommands.helpSection("bubbles removeAll"))
        assertTrue(DockShellCommands.helpSection("splitscreen " + "x".repeat(2000), max = 50).endsWith("…"))
    }

    @Test fun theAppOnScreenWhenTheServiceDidNotNameIt() {
        // 00:18:51: Origami's Settings on screen, "no task found for the app on screen (?)"
        val tasks = listOf(
            DockTask(9534, "dev.dawnofwar911.foldlauncher", true),
            DockTask(8391, "com.sec.android.app.launcher", false),
            DockTask(9533, "dev.dawnofwar911.foldlauncher", false),
            DockTask(9499, "com.hark.android", false),
        )
        assertEquals(9534, DockTaskList.onlyVisibleOther(tasks, "com.readdle.spark", setOf("com.sec.android.app.launcher"))?.id)
        assertEquals(1, DockTaskList.visibleCount(tasks))
        // two visible (a split): none
        val split = tasks + DockTask(9538, "com.readdle.spark", true)
        assertNull(DockTaskList.onlyVisibleOther(split, "com.google.android.apps.messaging", setOf("com.sec.android.app.launcher")))
        assertEquals(2, DockTaskList.visibleCount(split))
        // the target itself on screen doesn't count
        assertNull(DockTaskList.onlyVisibleOther(listOf(DockTask(9538, "com.readdle.spark", true)), "com.readdle.spark", emptySet()))
        // One UI's home visible doesn't count
        assertNull(DockTaskList.onlyVisibleOther(listOf(DockTask(8391, "com.sec.android.app.launcher", true)), "com.readdle.spark", setOf("com.sec.android.app.launcher")))
    }
}
