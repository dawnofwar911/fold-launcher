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
import app.lawnchair.dock.DockSplitMethod
import app.lawnchair.dock.DockSplitOutcome
import app.lawnchair.dock.DockSplitPlan
import app.lawnchair.dock.DockSplitSequence
import app.lawnchair.dock.DockSplitSide
import app.lawnchair.dock.DockSplitWatch
import app.lawnchair.dock.DockTaskList
import app.lawnchair.dock.DockWindowBox
import app.lawnchair.dock.DockWindowsResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Origami Dock build 313 (Alex, 31 Dec 2026 03:54: "a lot of lag there and screens I know can be
 * dragged aren't working"), on the readings of that debug report: Samsung Settings' two panes
 * read as a split, drops on a split ended full screen with nothing put back, and an empty
 * window list mid-change ended a request as "unchecked".
 */
class OrigamiDockBuild313Test {
    private val w = 2256
    private val h = 2504

    private fun app(l: Int, t: Int, r: Int, b: Int, pkg: String? = null) = DockWindowBox(DockForegroundRules.WINDOW_APPLICATION, DockRect(l, t, r, b), pkg)
    private fun divider(l: Int, t: Int, r: Int, b: Int) = DockWindowBox(DockForegroundRules.WINDOW_SPLIT_DIVIDER, DockRect(l, t, r, b))
    private fun read(vararg boxes: DockWindowBox) = DockSplitCheck.result(boxes.toList(), w, h)

    // ---- panes of one app are one window ----

    @Test fun samsungSettingsTwoPanesAreOneFullScreenApp() {
        // 03:53:22 "screen now SPLIT (2 app windows [857,0][2256,2504] [0,0][857,2504])": Settings alone
        assertEquals(DockWindowsResult.FULL_SCREEN, read(app(857, 0, w, h), app(0, 0, 857, h)))
        assertNull(DockSplitCheck.orientation(listOf(app(857, 0, w, h), app(0, 0, 857, h)), w, h))
        // with packages read: the same app either way
        assertEquals(DockWindowsResult.FULL_SCREEN, read(app(857, 0, w, h, "com.android.settings"), app(0, 0, 857, h, "com.android.settings")))
        assertTrue(DockSplitCheck.describe(listOf(app(857, 0, w, h), app(0, 0, 857, h))).contains("panes of one app"))
    }

    @Test fun aRealSplitIsStillASplit() {
        // 03:53:01 "[1136,0][2256,2504] [0,0][1120,2504], divider"
        assertEquals(DockWindowsResult.SPLIT, read(app(1136, 0, w, h), app(0, 0, 1120, h), divider(1120, 0, 1136, h)))
        // the divider not listed: the 16 px gap still says split
        assertEquals(DockWindowsResult.SPLIT, read(app(1136, 0, w, h), app(0, 0, 1120, h)))
        // two different apps edge to edge are two apps
        assertEquals(DockWindowsResult.SPLIT, read(app(0, 0, 1128, h, "com.readdle.spark"), app(1128, 0, w, h, "com.spotify.music")))
        // a pane app inside one half of a split: two panes + the other half
        assertEquals(
            DockWindowsResult.SPLIT,
            read(app(0, 0, 1120, h, "com.readdle.spark"), app(1136, 0, 1500, h, "com.android.settings"), app(1500, 0, w, h, "com.android.settings"), divider(1120, 0, 1136, h)),
        )
        assertEquals(DockWindowsResult.FULL_SCREEN, read(app(0, 0, w, h)))
    }

    @Test fun theAppOnEachHalf() {
        val boxes = listOf(app(0, 0, 1120, h, "dev.dawnofwar911.foldlauncher"), app(1136, 0, w, h, "com.readdle.spark"), divider(1120, 0, 1136, h))
        assertEquals("dev.dawnofwar911.foldlauncher", DockSplitCheck.packageOnSide(boxes, DockSplitSide.LEFT, w, h))
        assertEquals("com.readdle.spark", DockSplitCheck.packageOnSide(boxes, DockSplitSide.RIGHT, w, h))
        val stacked = listOf(app(0, 0, w, 1244, "a"), app(0, 1260, w, h, "b"))
        assertEquals("a", DockSplitCheck.packageOnSide(stacked, DockSplitSide.LEFT, w, h))
        assertEquals("b", DockSplitCheck.packageOnSide(stacked, DockSplitSide.RIGHT, w, h))
        assertNull(DockSplitCheck.packageOnSide(listOf(app(0, 0, 1120, h), app(1136, 0, w, h)), DockSplitSide.LEFT, w, h))
    }

    // ---- a drop on a split ----

    @Test fun aDropOnASplitNoLongerLaunchesAdjacentThenRejoins() {
        // build 332: the rejoin (WMShell on the kept app after One UI closed the split) restarted
        // SystemUI; a drop on a split now replaces the asked half in place, nothing else
        val plan = DockSplitPlan.forSplit(shellSplit = true, toggleListed = false, splitUp = true)
        assertEquals(listOf(DockSplitMethod.SHELL_REPLACE), plan)
        assertEquals(DockSplitOutcome.NOTHING_WORKED, DockSplitSequence.replaceOutcome(DockWindowsResult.FULL_SCREEN, targetSeen = true, undecided = false))
        assertEquals(DockSplitSequence.Next.Stop(DockSplitOutcome.NOTHING_WORKED), DockSplitSequence.afterCheck(plan, 0, DockWindowsResult.FULL_SCREEN, undecided = false))
        // the replace runs only on a settled split
        assertNull(DockSplitSequence.beforeTry(DockSplitMethod.SHELL_REPLACE, 0, DockWindowsResult.SPLIT, splitAtStart = true).second)
        assertNotNull(DockSplitSequence.beforeTry(DockSplitMethod.SHELL_REPLACE, 0, DockWindowsResult.FULL_SCREEN, splitAtStart = true).second)
        assertNotNull(DockSplitSequence.beforeTry(DockSplitMethod.SHELL_REPLACE, 0, DockWindowsResult.SETTLING, splitAtStart = true).second)
        assertNotNull(DockSplitSequence.beforeTry(DockSplitMethod.SHELL_SPLIT, 0, DockWindowsResult.UNKNOWN).second)
    }

    @Test fun theKeptAppComingBackIsNotMovingOn() {
        assertFalse(DockSplitSequence.movedOn("dev.dawnofwar911.foldlauncher", true, false, target = "com.spotify.music", onScreen = "com.readdle.spark", keep = "dev.dawnofwar911.foldlauncher"))
        assertTrue(DockSplitSequence.movedOn("com.whatsapp", true, false, target = "com.spotify.music", onScreen = "com.readdle.spark", keep = "dev.dawnofwar911.foldlauncher"))
    }

    @Test fun fromASplitFullScreenWithTheAppIsAnAnswerAtOnce() {
        // 03:52:24 FULL_SCREEN at +808 ms: no need to wait 1.8 s when the split was up before
        val watch = DockSplitWatch(0, fromSplit = true, windowListOn = true)
        assertEquals(DockSplitWatch.Verdict.Wait, watch.feed(DockWindowsResult.SPLIT, "s", 400, targetShown = false))
        assertEquals(DockSplitWatch.Verdict.Wait, watch.feed(DockWindowsResult.FULL_SCREEN, "f", 800, targetShown = true))
        assertEquals(DockSplitWatch.Verdict.Wait, watch.feed(DockWindowsResult.FULL_SCREEN, "f", 1000, targetShown = true))
        val v = watch.feed(DockWindowsResult.FULL_SCREEN, "f", 1200, targetShown = true)
        assertTrue(v is DockSplitWatch.Verdict.Done && v.result == DockWindowsResult.FULL_SCREEN && v.ms < DockSplitWatch.FULL_SCREEN_AFTER_MS)
        // not before the app came up
        val w2 = DockSplitWatch(0, fromSplit = true, windowListOn = true)
        w2.feed(DockWindowsResult.FULL_SCREEN, "f", 400, targetShown = false)
        assertEquals(DockSplitWatch.Verdict.Wait, w2.feed(DockWindowsResult.FULL_SCREEN, "f", 1000, targetShown = false))
    }

    @Test fun anEmptyWindowListMidChangeIsWaitedOut() {
        // 03:53:11 "+602 ms: UNKNOWN, 0 app windows" then "unchecked" 220 ms later
        val watch = DockSplitWatch(0, fromSplit = true, windowListOn = true)
        assertEquals(DockSplitWatch.Verdict.Wait, watch.feed(DockWindowsResult.UNKNOWN, "", 600))
        assertEquals(DockSplitWatch.Verdict.Wait, watch.feed(DockWindowsResult.UNKNOWN, "", 820))
        assertEquals(DockSplitWatch.Verdict.Wait, watch.feed(DockWindowsResult.FULL_SCREEN, "f", 1020, targetShown = true))
        assertEquals(DockSplitWatch.Verdict.Wait, watch.feed(DockWindowsResult.FULL_SCREEN, "f", 1220, targetShown = true))
        assertTrue(watch.feed(DockWindowsResult.FULL_SCREEN, "f", 1420, targetShown = true) is DockSplitWatch.Verdict.Done)
        // still empty after a second: unknown
        val w2 = DockSplitWatch(0, windowListOn = true)
        w2.feed(DockWindowsResult.UNKNOWN, "", 400)
        assertEquals(DockSplitWatch.Verdict.Wait, w2.feed(DockWindowsResult.UNKNOWN, "", 1200))
        assertTrue(w2.feed(DockWindowsResult.UNKNOWN, "", 1400) is DockSplitWatch.Verdict.Done)
    }

    @Test fun theKeptTaskIsTheOneThatWasOnTheSplitNeverAHome() {
        val stack = """
              taskId=9560: com.spotify.music/com.spotify.music.MainActivity bounds=[0,0][2256,2504] userId=0 visible=true
              taskId=9546: dev.dawnofwar911.foldlauncher/app.lawnchair.LawnchairLauncher bounds=[0,0][2256,2504] userId=0 visible=false
              taskId=9553: dev.dawnofwar911.foldlauncher/app.lawnchair.ui.preferences.PreferenceActivity bounds=[0,0][2256,2504] userId=0 visible=false
        """.trimIndent()
        val tasks = DockTaskList.parse(stack)
        assertEquals("app.lawnchair.LawnchairLauncher", tasks[1].activity)
        // known from the drag: that task
        assertEquals(9553, DockTaskList.keepTask(tasks, "dev.dawnofwar911.foldlauncher", 9553)?.id)
        // not known: the newest one that isn't Origami's home
        assertEquals(9553, DockTaskList.keepTask(tasks, "dev.dawnofwar911.foldlauncher", null)?.id)
        // never the app on screen
        assertNull(DockTaskList.keepTask(tasks, "com.spotify.music", null))
    }
}
