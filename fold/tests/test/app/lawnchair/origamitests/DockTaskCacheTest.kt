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
import app.lawnchair.dock.DockSplitMembers
import app.lawnchair.dock.DockSplitReplace
import app.lawnchair.dock.DockSplitSide
import app.lawnchair.dock.DockTask
import app.lawnchair.dock.DockTaskCache
import app.lawnchair.dock.DockWindowBox
import app.lawnchair.dock.DockWindowsResult
import app.lawnchair.dock.DockWmShellGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Origami Dock's drag task list reused at the drop (`DockTaskCache`, build 390: the drop read the
 * task list again, ~110–130 ms, although the drag's list was 0–300 ms old). The drag's list
 * decides only when it is young, the screen is the same and a fresh list agrees; the WMShell
 * guard rules stay. The drop's timing line is `DockDropTimingTest`.
 */
class DockTaskCacheTest {
    private val homes = setOf("com.sec.android.app.launcher")
    private val origami = "dev.dawnofwar911.foldlauncher"
    private val spotify = "com.spotify.music"
    private val spark = "com.readdle.spark"
    private val settings = "com.android.settings"

    private fun app(l: Int, r: Int, pkg: String? = null) =
        DockWindowBox(DockForegroundRules.WINDOW_APPLICATION, DockRect(l, 0, r, 2504), pkg)
    private val divider = DockWindowBox(DockForegroundRules.WINDOW_SPLIT_DIVIDER, DockRect(1120, 0, 1136, 2504))

    /** 21:19:32 in build 390: Origami | Spotify split, Spark has tasks 9712 and 9538. */
    private val drag = listOf(
        DockTask(9720, origami, true, "app.lawnchair.ui.preferences.PreferenceActivity"),
        DockTask(9492, spotify, true, "com.spotify.music.MainActivity"),
        DockTask(9712, spark, false, "com.readdle.spark.app.MainActivity"),
        DockTask(9538, spark, false, "com.readdle.spark.app.MainActivity"),
        DockTask(9667, settings, false, "com.android.settings.Settings"),
    )

    @Test fun theDragListDecidesWhenYoungAndTheScreenIsTheSame() {
        val screen = DockTaskCache.screenKey(listOf(app(0, 1120), divider, app(1136, 2256)))
        assertNull(DockTaskCache.usable(116, origami, origami, screen, screen))
        assertNull(DockTaskCache.usable(0, origami, origami, screen, screen))
        assertNull(DockTaskCache.usable(DockTaskCache.MAX_AGE_MS, origami, origami, screen, screen))
    }

    @Test fun theDragListIsNotUsedWhenOldOrSomethingChanged() {
        val split = DockTaskCache.screenKey(listOf(app(0, 1120), divider, app(1136, 2256)))
        val full = DockTaskCache.screenKey(listOf(app(0, 2256)))
        assertNotNull(DockTaskCache.usable(1001, origami, origami, split, split))
        assertNotNull(DockTaskCache.usable(100, origami, spotify, split, split))
        assertNotNull(DockTaskCache.usable(100, origami, origami, full, split))
        assertNotNull(DockTaskCache.usable(100, origami, origami, null, split))
        assertNotNull(DockTaskCache.usable(100, origami, origami, split, null))
    }

    @Test fun theScreenKeyIgnoresPackages() {
        // The drag reads the window list without packages, the drop with them
        val noPkg = DockTaskCache.screenKey(listOf(app(0, 1120), divider, app(1136, 2256)))
        val withPkg = DockTaskCache.screenKey(listOf(app(0, 1120, origami), divider, app(1136, 2256, spotify)))
        assertEquals(noPkg, withPkg)
    }

    @Test fun aFreshListThatAgreesKeepsTheDecision() {
        val fresh = drag.map { it.copy() }
        assertNull(DockTaskCache.agree(drag, fresh, spark))
        // the order of the split's tasks and other apps' hidden tasks don't matter
        val reordered = listOf(fresh[1], fresh[0], fresh[4], fresh[2], fresh[3]) + DockTask(9800, "com.example.other", false)
        assertNull(DockTaskCache.agree(drag, reordered, spark))
        // and both lists decide the same move
        val a = DockSplitReplace.decide(DockWindowsResult.SPLIT, drag, spark, spotify, DockSplitSide.RIGHT, DockSplitMembers(), 0, homes)
        val b = DockSplitReplace.decide(DockWindowsResult.SPLIT, reordered, spark, spotify, DockSplitSide.RIGHT, DockSplitMembers(), 0, homes)
        assertTrue(a is DockSplitReplace.Decision.Move)
        assertEquals((a as DockSplitReplace.Decision.Move).task.id, (b as DockSplitReplace.Decision.Move).task.id)
        assertEquals(9712, a.task.id)
    }

    @Test fun aFreshListThatDisagreesIsDecidedAgain() {
        // the dropped app's task went away: never move the old id (WMShell throws inside SystemUI)
        assertNotNull(DockTaskCache.agree(drag, drag.filter { it.id != 9712 }, spark))
        // the dropped app's task became visible
        assertNotNull(DockTaskCache.agree(drag, drag.map { if (it.id == 9712) it.copy(visible = true) else it }, spark))
        // the split changed
        assertNotNull(DockTaskCache.agree(drag, drag.map { if (it.id == 9492) it.copy(visible = false) else it }, spark))
        // the dropped app's tasks in another order: the move takes the first one, so decide again
        assertNotNull(DockTaskCache.agree(drag, listOf(drag[0], drag[1], drag[3], drag[2], drag[4]), spark))
        // the dropped app got a new task
        assertNotNull(DockTaskCache.agree(drag, drag + DockTask(9750, spark, false, "x"), spark))
        // nothing read
        assertNotNull(DockTaskCache.agree(drag, emptyList(), spark))
    }

    @Test fun anAppWithNoTaskInBothListsAgrees() {
        val linkedin = "com.linkedin.android"
        assertNull(DockTaskCache.agree(drag, drag.map { it.copy() }, linkedin))
        assertNotNull(DockTaskCache.agree(drag, drag + DockTask(9746, linkedin, true), linkedin))
    }

    @Test fun theSafetyRulesStay() {
        // Only timing changed: the gap between WMShell calls, the after-check and the 15 s block stay
        assertEquals(1500L, DockWmShellGuard.MIN_GAP_MS)
        assertEquals(1000L, DockWmShellGuard.AFTER_CHECK_MS)
        val members = DockSplitMembers()
        members.onSplit(setOf(9720, 9492))
        members.onClosed(10_000)
        assertNotNull(members.unsafe(9492, 10_000 + 14_999))
        assertNull(members.unsafe(9492, 10_000 + 15_000))
        // launch behind still moves only a listed task that isn't visible
        val split = drag.filter { it.visible == true }
        val visibleBehind = drag + DockTask(9746, "com.linkedin.android", true)
        assertTrue(DockSplitReplace.afterBehind(visibleBehind, "com.linkedin.android", split, DockWindowsResult.SPLIT) is DockSplitReplace.Behind.Wait)
        val drawn = drag + DockTask(9746, "com.linkedin.android", false)
        val ready = DockSplitReplace.afterBehind(drawn, "com.linkedin.android", split, DockWindowsResult.SPLIT)
        assertTrue(ready is DockSplitReplace.Behind.Ready)
    }

}
