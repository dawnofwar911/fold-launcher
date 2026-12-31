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

import app.lawnchair.dock.DockCoverRules
import app.lawnchair.dock.DockNoTask
import app.lawnchair.dock.DockNoTaskWay
import app.lawnchair.dock.DockRect
import app.lawnchair.dock.DockSplitPlan
import app.lawnchair.dock.DockTask
import app.lawnchair.dock.DockTaskList
import app.lawnchair.dock.DockWindowsResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Origami Dock build 316 (Alex, 31 Dec 2026 04:28, "Can we remove that flash?"): an app with no
 * task dropped on a half is started behind the app on screen and its own task moved into the side
 * stage once it is listed and not visible; the old way (full screen, then move the other app)
 * only when that doesn't work, and the split cover over both.
 */
class OrigamiDockNoFlashTest {
    private val settings = DockTask(9534, "app.lawnchair.fold", true, ".ui.preferences.PreferenceActivity")
    private val spark = "com.readdle.spark"

    private fun t(id: Int, pkg: String, visible: Boolean?) = DockTask(id, pkg, visible)

    @Test fun planGoesStraightToFrontFromFullScreenAndBehindOnlyFromASplit() {
        // Build 385: launch behind cost 2.5 s from full screen and never moved anything
        assertEquals(listOf(DockNoTaskWay.FRONT), DockNoTask.plan(fromSplit = false, behindAllowed = true))
        assertEquals(listOf(DockNoTaskWay.FRONT), DockNoTask.plan(fromSplit = false, behindAllowed = false))
        assertEquals(listOf(DockNoTaskWay.BEHIND), DockNoTask.plan(fromSplit = true, behindAllowed = true))
        // never front from a split (One UI closes it): nothing, a refusal for that drop
        assertEquals(emptyList<DockNoTaskWay>(), DockNoTask.plan(fromSplit = true, behindAllowed = false))
    }

    @Test fun behindLaunchUsesNewDocumentAndNewTask() {
        // ActivityStarter honours launch behind only with FLAG_ACTIVITY_NEW_DOCUMENT
        assertEquals(0x00080000, DockNoTask.FLAG_NEW_DOCUMENT)
        assertEquals(0x10000000 or 0x00080000, DockNoTask.BEHIND_FLAGS)
        assertEquals(0, DockNoTask.BEHIND_FLAGS and DockSplitPlan.FLAG_LAUNCH_ADJACENT)
        assertEquals(0, DockNoTask.BEHIND_FLAGS and DockSplitPlan.FLAG_MULTIPLE_TASK)
    }

    @Test fun waitsUntilTheNewTaskIsListed() {
        val v = DockNoTask.afterBehind(listOf(settings), spark, settings, DockWindowsResult.FULL_SCREEN)
        assertTrue(v is DockNoTask.Behind.Wait)
        assertTrue((v as DockNoTask.Behind.Wait).why.contains("no task"))
        assertTrue(DockNoTask.afterBehind(emptyList(), spark, settings, DockWindowsResult.FULL_SCREEN) is DockNoTask.Behind.Wait)
    }

    @Test fun waitsWhileTheBehindTaskIsStillVisible() {
        // Launch behind keeps the new activity visible until it has drawn: two visible tasks, never a WMShell call
        val tasks = listOf(settings, t(9560, spark, true))
        val v = DockNoTask.afterBehind(tasks, spark, settings, DockWindowsResult.FULL_SCREEN)
        assertTrue(v is DockNoTask.Behind.Wait)
        assertEquals(2, DockTaskList.visibleCount(tasks))
    }

    @Test fun readyOnceListedHiddenAndTheAppOnScreenIsAlone() {
        val tasks = listOf(settings, t(9560, spark, false), t(9400, "com.spotify.music", false))
        val v = DockNoTask.afterBehind(tasks, spark, settings, DockWindowsResult.FULL_SCREEN)
        assertEquals(DockNoTask.Behind.Ready(t(9560, spark, false)), v)
        // window list off: the task list alone
        assertTrue(DockNoTask.afterBehind(tasks, spark, settings, DockWindowsResult.UNKNOWN) is DockNoTask.Behind.Ready)
    }

    @Test fun notReadyWhileTheScreenIsMovingOrSplit() {
        val tasks = listOf(settings, t(9560, spark, false))
        assertTrue(DockNoTask.afterBehind(tasks, spark, settings, DockWindowsResult.SETTLING) is DockNoTask.Behind.Wait)
        assertTrue(DockNoTask.afterBehind(tasks, spark, settings, DockWindowsResult.SPLIT) is DockNoTask.Behind.Wait)
        assertTrue(DockNoTask.afterBehind(tasks, spark, settings, DockWindowsResult.POPUP) is DockNoTask.Behind.Wait)
    }

    @Test fun notReadyWhenAnotherTaskIsVisibleOrTheAppOnScreenWentAway() {
        val other = listOf(t(9534, "app.lawnchair.fold", false), t(9560, spark, false), t(9600, "com.whatsapp", true))
        assertTrue(DockNoTask.afterBehind(other, spark, settings, DockWindowsResult.FULL_SCREEN) is DockNoTask.Behind.Wait)
        val gone = listOf(t(9560, spark, false), t(9600, "com.whatsapp", true))
        val v = DockNoTask.afterBehind(gone, spark, settings, DockWindowsResult.FULL_SCREEN)
        assertTrue(v is DockNoTask.Behind.Wait)
        assertTrue((v as DockNoTask.Behind.Wait).why.contains("isn't listed"))
    }

    @Test fun cameToFrontWhenOneUiIgnoresLaunchBehind() {
        // singleTask apps (or One UI) bring it up anyway: it is visible, the app that was on screen isn't
        val tasks = listOf(t(9560, spark, true), t(9534, "app.lawnchair.fold", false))
        assertEquals(DockNoTask.Behind.CameToFront(t(9560, spark, true)), DockNoTask.afterBehind(tasks, spark, settings, DockWindowsResult.FULL_SCREEN))
    }

    private class FakeStore(var moved: Int = 0, var failed: Int = 0) : DockNoTask.Memory.Store {
        override fun load() = moved to failed
        override fun save(moved: Int, failed: Int) {
            this.moved = moved
            this.failed = failed
        }
    }

    @Test fun oneFailureNeverRefusesTheSessionOrTheApp() {
        // Build 385: one time-out refused the app for the session ("Open it once, then drop it again")
        val m = DockNoTask.Memory()
        m.recordTimedOut(clean = true)
        assertTrue(m.behindAllowed())
    }

    @Test fun failuresWithACutTaskListDontCount() {
        // Build 385's three time-outs were apps below the 16 KB cut: they say nothing about launch behind
        val m = DockNoTask.Memory()
        repeat(5) { m.recordTimedOut(clean = false) }
        m.recordCameToFront(clean = false)
        assertTrue(m.behindAllowed())
        assertEquals(0, m.phoneFailed)
        assertEquals(5, m.timedOut)
    }

    @Test fun phoneSkipsBehindAfterCleanFailuresAndKeepsItAcrossSessions() {
        val store = FakeStore()
        val m = DockNoTask.Memory(store)
        m.recordTimedOut(clean = true)
        m.recordCameToFront(clean = true)
        assertFalse(m.behindAllowed())
        assertTrue(m.summary().contains("off on this phone"))
        assertEquals(2, store.failed)
        // a new session on the same system build reads it back
        assertFalse(DockNoTask.Memory(store).behindAllowed())
        // another system build starts from nothing
        assertTrue(DockNoTask.Memory(FakeStore()).behindAllowed())
    }

    @Test fun oneMoveKeepsBehindOnForThePhone() {
        val store = FakeStore()
        val m = DockNoTask.Memory(store)
        m.recordMoved()
        repeat(4) { m.recordTimedOut(clean = true) }
        assertTrue(m.behindAllowed())
        assertTrue(m.summary().contains("moved 1"))
        assertFalse(m.summary().contains("off on this phone"))
        assertTrue(DockNoTask.Memory(store).behindAllowed())
    }

    @Test fun coverLiftsOnTheSplitOnly() {
        assertTrue(DockCoverRules.liftsOn(DockWindowsResult.SPLIT))
        assertTrue(DockCoverRules.liftsOn(DockWindowsResult.POPUP))
        assertFalse(DockCoverRules.liftsOn(DockWindowsResult.FULL_SCREEN))
        assertFalse(DockCoverRules.liftsOn(DockWindowsResult.SETTLING))
        assertFalse(DockCoverRules.liftsOn(DockWindowsResult.UNKNOWN))
        assertTrue(DockCoverRules.MAX_MS in 4000L..10_000L)
        assertTrue(DockCoverRules.SHOWN_WAIT_MS >= DockCoverRules.FADE_IN_MS)
    }

    @Test fun coverHalvesMatchOneUiSplit() {
        // build 313's split: [0,0][1120,2504] + [1136,0][2256,2504]
        val (l, r) = DockCoverRules.halves(2256, 2504, 16)
        assertEquals(DockRect(0, 0, 1120, 2504), l)
        assertEquals(DockRect(1136, 0, 2256, 2504), r)
        val (l0, r0) = DockCoverRules.halves(1000, 800, 0)
        assertEquals(500, l0.right)
        assertEquals(500, r0.left)
        // an absurd gap is clamped
        val (lg, rg) = DockCoverRules.halves(1000, 800, 900)
        assertTrue(lg.width > 0 && rg.width > 0)
    }

    @Test fun probeLogsOnlySplitServices() {
        assertTrue(DockNoTask.interestingService("multiwindow"))
        assertTrue(DockNoTask.interestingService("activity_task"))
        assertFalse(DockNoTask.interestingService("wifi"))
        assertFalse(DockNoTask.interestingService(""))
    }
}
