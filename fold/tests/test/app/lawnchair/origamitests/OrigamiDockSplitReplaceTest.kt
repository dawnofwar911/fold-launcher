/*
 * Copyright (C) 2026 dawnofwar911
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.origamitests

import app.lawnchair.dock.DockForegroundRules
import app.lawnchair.dock.DockRect
import app.lawnchair.dock.DockSplitCheck
import app.lawnchair.dock.DockSplitMembers
import app.lawnchair.dock.DockSplitMethod
import app.lawnchair.dock.DockSplitPlan
import app.lawnchair.dock.DockSplitReplace
import app.lawnchair.dock.DockSplitSide
import app.lawnchair.dock.DockTask
import app.lawnchair.dock.DockTaskList
import app.lawnchair.dock.DockWindowBox
import app.lawnchair.dock.DockWindowsResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Origami Dock build 332 (Alex, 31 Dec 2026 10:18): Spark dropped right of Hark split fine; then
 * Settings dropped on the right half of Hark | Spark: launch adjacent made One UI close the split
 * (Settings full screen, two panes), and the rejoin (WMShell moveToSideStage of Hark 9499, 0.6 s
 * after the split closed) restarted SystemUI (pid 11026 → 27133). Alex 10:20: the second drop
 * must end Hark left, Settings right. Readings below are that debug report's.
 */
class OrigamiDockSplitReplaceTest {
    private val w = 2256
    private val h = 2504
    private val homes = setOf("com.sec.android.app.launcher")
    private val hark = "com.hark.android"
    private val spark = "com.readdle.spark"
    private val settings = "com.android.settings"

    private fun app(l: Int, t: Int, r: Int, b: Int, pkg: String? = null) = DockWindowBox(DockForegroundRules.WINDOW_APPLICATION, DockRect(l, t, r, b), pkg)
    private val divider = DockWindowBox(DockForegroundRules.WINDOW_SPLIT_DIVIDER, DockRect(1120, 0, 1136, h))

    // 10:18:09 "screen now SPLIT (2 app windows [1136,0][2256,2504] com.readdle.spark [0,0][1120,2504] com.hark.android, divider)"
    private val splitBoxes = listOf(app(1136, 0, w, h, spark), app(0, 0, 1120, h, hark), divider)

    // 10:18:10.256 "FULL_SCREEN, 2 app windows [857,0][2256,2504] [0,0][857,2504], panes of one app"
    private val settingsPanes = listOf(app(857, 0, w, h, settings), app(0, 0, 857, h, settings))

    // 10:18:08 drag start: "19 tasks, 2 visible" (Hark 9499 | Spark 9500), Settings not in the list
    private val tasksAtDrag = listOf(
        DockTask(9499, hark, true, "com.hark.android.MainActivity"),
        DockTask(9500, spark, true, "com.readdle.spark.app.SparkActivity"),
        DockTask(8391, "com.sec.android.app.launcher", false, "com.android.quickstep.RecentsActivity"),
        DockTask(9583, "dev.dawnofwar911.foldlauncher", false, "app.lawnchair.LawnchairLauncher"),
        DockTask(9600, "com.google.android.apps.chromecast.app", false),
        DockTask(9492, "com.spotify.music", false),
    )

    @Test fun theScreenIsASplitWithHarkLeftSparkRight() {
        assertEquals(DockWindowsResult.SPLIT, DockSplitCheck.result(splitBoxes, w, h))
        assertEquals(hark, DockSplitCheck.packageOnSide(splitBoxes, DockSplitSide.LEFT, w, h))
        assertEquals(DockWindowsResult.FULL_SCREEN, DockSplitCheck.result(settingsPanes, w, h))
    }

    @Test fun withShizukuTheDropReplacesTheHalfNoAdjacentNoRejoin() {
        assertEquals(listOf(DockSplitMethod.SHELL_REPLACE), DockSplitPlan.forSplit(shellSplit = true, toggleListed = false, splitUp = true))
        // Shizuku off or paused (guard): the only public way
        assertEquals(listOf(DockSplitMethod.ADJACENT), DockSplitPlan.forSplit(shellSplit = false, toggleListed = false, splitUp = true))
        // from full screen nothing changed
        assertEquals(listOf(DockSplitMethod.SHELL_SPLIT, DockSplitMethod.ADJACENT), DockSplitPlan.forSplit(shellSplit = true, toggleListed = false))
    }

    @Test fun settingsWithNoTaskIsStartedBehindTheSplit() {
        val d = DockSplitReplace.decide(DockWindowsResult.SPLIT, tasksAtDrag, settings, hark, DockSplitSide.RIGHT, DockSplitMembers(), 10_000, homes)
        assertTrue(d is DockSplitReplace.Decision.LaunchBehind)
        assertEquals(setOf(9499, 9500), (d as DockSplitReplace.Decision.LaunchBehind).splitTasks.map { it.id }.toSet())
    }

    @Test fun settingsWithATaskIsMovedIntoTheRightHalf() {
        val tasks = tasksAtDrag + DockTask(9601, settings, false, "com.android.settings.Settings")
        val d = DockSplitReplace.decide(DockWindowsResult.SPLIT, tasks, settings, hark, DockSplitSide.RIGHT, DockSplitMembers(), 10_000, homes)
        assertTrue(d is DockSplitReplace.Decision.Move)
        d as DockSplitReplace.Decision.Move
        assertEquals(9601, d.task.id)
        assertEquals(DockSplitSide.RIGHT, d.side)
        assertEquals(1, d.side.wmShellPosition)
    }

    @Test fun refusalsLeaveTheSplitAlone() {
        val tasks = tasksAtDrag + DockTask(9601, settings, false)
        val m = DockSplitMembers()
        // not a settled split (the 292 / 332 restarts were both on a split One UI had closed)
        assertTrue(DockSplitReplace.decide(DockWindowsResult.FULL_SCREEN, tasks, settings, hark, DockSplitSide.RIGHT, m, 0, homes) is DockSplitReplace.Decision.Refuse)
        assertTrue(DockSplitReplace.decide(DockWindowsResult.SETTLING, tasks, settings, hark, DockSplitSide.RIGHT, m, 0, homes) is DockSplitReplace.Decision.Refuse)
        // one visible task: no split
        val oneVisible = tasks.map { if (it.id == 9500) it.copy(visible = false) else it }
        assertTrue(DockSplitReplace.decide(DockWindowsResult.SPLIT, oneVisible, settings, hark, DockSplitSide.RIGHT, m, 0, homes) is DockSplitReplace.Decision.Refuse)
        // the kept app isn't on the split
        assertTrue(DockSplitReplace.decide(DockWindowsResult.SPLIT, tasks, settings, "com.whatsapp", DockSplitSide.RIGHT, m, 0, homes) is DockSplitReplace.Decision.Refuse)
        // the dropped app is already a half
        assertTrue(DockSplitReplace.decide(DockWindowsResult.SPLIT, tasks, spark, hark, DockSplitSide.RIGHT, m, 0, homes) is DockSplitReplace.Decision.Refuse)
        // empty task list
        assertTrue(DockSplitReplace.decide(DockWindowsResult.SPLIT, emptyList(), settings, hark, DockSplitSide.RIGHT, m, 0, homes) is DockSplitReplace.Decision.Refuse)
    }

    @Test fun afterTheLaunchBehindTheSplitMustStillBeUp() {
        val halves = tasksAtDrag.filter { it.visible == true }
        // listed, not visible, both halves visible, screen split: move it
        val ready = DockSplitReplace.afterBehind(tasksAtDrag + DockTask(9601, settings, false), settings, halves, DockWindowsResult.SPLIT)
        assertEquals(DockSplitReplace.Behind.Ready(DockTask(9601, settings, false)), ready)
        // not listed yet
        assertTrue(DockSplitReplace.afterBehind(tasksAtDrag, settings, halves, DockWindowsResult.SPLIT) is DockSplitReplace.Behind.Wait)
        // 10:18:10 state: One UI brought Settings up full screen and closed the split: stop, no WMShell
        val closed = listOf(DockTask(9601, settings, true), DockTask(9499, hark, false), DockTask(9500, spark, false))
        assertTrue(DockSplitReplace.afterBehind(closed, settings, halves, DockWindowsResult.FULL_SCREEN) is DockSplitReplace.Behind.SplitClosed)
        assertTrue(DockSplitReplace.afterBehind(closed, settings, halves, DockWindowsResult.SETTLING) is DockSplitReplace.Behind.SplitClosed)
        // screen still moving with the halves up: wait
        assertTrue(DockSplitReplace.afterBehind(tasksAtDrag + DockTask(9601, settings, false), settings, halves, DockWindowsResult.SETTLING) is DockSplitReplace.Behind.Wait)
    }

    @Test fun theRejoinStateOfThisLogIsRefused() {
        // 10:18:09 split Hark 9499 | Spark 9500 seen; 10:18:10.657 One UI closed it; 10:18:11.27 the
        // rejoin moved 9499 and SystemUI restarted. Now any move of 9499 / 9500 within 15 s is refused
        val m = DockSplitMembers()
        m.onSplit(setOf(9499, 9500))
        assertNull(m.unsafe(9499, 9_000))
        m.onClosed(10_657)
        assertNotNull(m.unsafe(9499, 11_271))
        assertNotNull(m.unsafe(9500, 11_271))
        assertNull(m.unsafe(9601, 11_271))
        // build 313: Spark moved 37 s after its split closed was fine
        assertNull(m.unsafe(9499, 10_657 + DockSplitMembers.SETTLE_MS))
        // a new split with those tasks clears it
        m.onClosed(20_000)
        m.onSplit(setOf(9499, 9601))
        assertNull(m.unsafe(9499, 20_100))
    }

    @Test fun aReplaceNeverMovesATaskFromASplitOneUiJustClosed() {
        val m = DockSplitMembers()
        m.onSplit(setOf(9499, 9500, 9492))
        m.onClosed(0)
        // the dropped app's task (Spotify 9492) was on the closed split: refused
        val d = DockSplitReplace.decide(DockWindowsResult.SPLIT, tasksAtDrag, "com.spotify.music", hark, DockSplitSide.RIGHT, m, 1_000, homes)
        assertTrue(d is DockSplitReplace.Decision.Refuse)
    }

    @Test fun theResultIsCheckedPerHalf() {
        val after = listOf(app(1136, 0, w, h, settings), app(0, 0, 1120, h, hark), divider)
        assertEquals(DockSplitReplace.Verify.BOTH, DockSplitReplace.verify(after, settings, hark, DockSplitSide.RIGHT, w, h))
        // nothing moved yet: Spark still on the right
        assertEquals(DockSplitReplace.Verify.NOT_THERE, DockSplitReplace.verify(splitBoxes, settings, hark, DockSplitSide.RIGHT, w, h))
        // Settings right, but the left isn't Hark
        val wrong = listOf(app(1136, 0, w, h, settings), app(0, 0, 1120, h, spark), divider)
        assertEquals(DockSplitReplace.Verify.TARGET_ONLY, DockSplitReplace.verify(wrong, settings, hark, DockSplitSide.RIGHT, w, h))
    }

    @Test fun theDragTaskListParses() {
        val out = """
              taskId=9499: com.hark.android/com.hark.android.MainActivity bounds=[0,0][1120,2504] userId=0 visible=true
              taskId=9500: com.readdle.spark/com.readdle.spark.app.SparkActivity bounds=[1136,0][2256,2504] userId=0 visible=true
              taskId=8391: com.sec.android.app.launcher/com.android.quickstep.RecentsActivity bounds=[0,0][2256,2504] userId=0 visible=false
        """.trimIndent()
        val tasks = DockTaskList.parse(out)
        assertEquals(2, DockTaskList.visibleCount(tasks))
        assertTrue(DockSplitReplace.decide(DockWindowsResult.SPLIT, tasks, settings, hark, DockSplitSide.RIGHT, DockSplitMembers(), 0, homes) is DockSplitReplace.Decision.LaunchBehind)
    }
}
