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

import app.lawnchair.dock.DockCustomPins
import app.lawnchair.dock.DockDropPreview
import app.lawnchair.dock.DockDropTarget
import app.lawnchair.dock.DockDropZones
import app.lawnchair.dock.DockHaptics
import app.lawnchair.dock.DockImeFollow
import app.lawnchair.dock.DockPair
import app.lawnchair.dock.DockPairOpen
import app.lawnchair.dock.DockPairs
import app.lawnchair.dock.DockPinnedMode
import app.lawnchair.dock.DockRect
import app.lawnchair.dock.DockRunState
import app.lawnchair.dock.DockRunning
import app.lawnchair.dock.DockSplitSide
import app.lawnchair.dock.DockTask
import app.lawnchair.preferences.TaskbarOff
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Origami Dock stage 1 (31 Dec 2026): pinned list, pairs, running dots, haptics, keyboard, drop preview, taskbar. */
class OrigamiDockStage1Test {

    // ---- 1. Custom pinned list ----

    @Test fun customPinsRoundTripAndDedupe() {
        val raw = "com.a/.Main\n\ncom.b/.B\ncom.a/.Main\nnot-a-component\n"
        val list = DockCustomPins.decode(raw)
        assertEquals(listOf("com.a/.Main", "com.b/.B"), list)
        assertEquals(list, DockCustomPins.decode(DockCustomPins.encode(list)))
        assertEquals(emptyList<String>(), DockCustomPins.decode(null))
    }

    @Test fun customPinsAddRemoveMoveAndCap() {
        var l = DockCustomPins.add(emptyList(), "com.a/.A")
        l = DockCustomPins.add(l, "com.b/.B")
        l = DockCustomPins.add(l, "com.a/.A")
        assertEquals(listOf("com.a/.A", "com.b/.B"), l)
        assertEquals(listOf("com.b/.B", "com.a/.A"), DockCustomPins.move(l, 0, 1))
        assertEquals(listOf("com.b/.B", "com.a/.A"), DockCustomPins.move(l, 0, 99))
        assertEquals(l, DockCustomPins.move(l, 5, 0))
        assertEquals(listOf("com.b/.B"), DockCustomPins.remove(l, "com.a/.A"))
        val full = (1..DockCustomPins.MAX).map { "com.p$it/.M" }
        assertEquals(full, DockCustomPins.add(full, "com.extra/.M"))
    }

    @Test fun switchingModeKeepsTheHomeListAndTheCustomList() {
        val home = listOf("home1", "home2")
        val launchable = mapOf("com.a/.A" to "A", "com.b/.B" to "B")
        val custom = listOf("com.b/.B", "com.gone/.G", "com.a/.A")
        assertEquals(home, DockCustomPins.resolve(DockPinnedMode.HOME, home, custom, launchable))
        // Uninstalled apps drop out of what's shown, not out of the stored list
        assertEquals(listOf("B", "A"), DockCustomPins.resolve(DockPinnedMode.CUSTOM, home, custom, launchable))
        assertEquals(home, DockCustomPins.resolve(DockPinnedMode.HOME, home, custom, launchable))
        assertEquals(DockPinnedMode.HOME, DockPinnedMode.of(null))
        assertEquals(DockPinnedMode.CUSTOM, DockPinnedMode.of("custom"))
    }

    // ---- 2. App pairs ----

    @Test fun pairsStorage() {
        val pairs = DockPairs.decode("com.a|com.b\nbad\ncom.c|com.c\n|com.x\ncom.b|com.a\ncom.d|com.e")
        // Same two apps either way round count once (the first kept on decode)
        assertEquals(listOf(DockPair("com.a", "com.b"), DockPair("com.d", "com.e")), pairs)
        assertEquals(pairs, DockPairs.decode(DockPairs.encode(pairs)))
    }

    @Test fun savingTheSameAppsAgainTakesTheNewHalves() {
        val start = listOf(DockPair("com.a", "com.b"), DockPair("com.c", "com.d"))
        val next = DockPairs.add(start, DockPair("com.b", "com.a"))!!
        assertEquals(listOf(DockPair("com.c", "com.d"), DockPair("com.b", "com.a")), next)
        assertNull(DockPairs.add(start, DockPair("com.a", "com.a")))
    }

    @Test fun pairsCapDropsTheOldest() {
        var l = emptyList<DockPair>()
        for (i in 1..DockPairs.MAX + 1) l = DockPairs.add(l, DockPair("l$i", "r$i"))!!
        assertEquals(DockPairs.MAX, l.size)
        assertEquals(DockPair("l2", "r2"), l.first())
        assertEquals(DockPairs.MAX - 1, DockPairs.remove(l, "l2|r2").size)
    }

    @Test fun pairFromSplit() {
        val ex = setOf("com.sec.android.app.launcher", "dev.dawnofwar911.foldlauncher")
        assertEquals(DockPair("com.spotify", "com.whatsapp"), DockPairs.fromSplit("com.spotify", "com.whatsapp", ex))
        assertNull(DockPairs.fromSplit("com.spotify", null, ex))
        assertNull(DockPairs.fromSplit("com.spotify", "com.spotify", ex))
        assertNull(DockPairs.fromSplit("dev.dawnofwar911.foldlauncher", "com.spotify", ex))
    }

    @Test fun openingAPairUsesTheSplitRoute() {
        val p = DockPair("com.l", "com.r")
        assertEquals(DockPairOpen.Step.Split("com.r", DockSplitSide.RIGHT, "com.l"), DockPairOpen.plan(p, "com.l"))
        assertEquals(DockPairOpen.Step.Split("com.l", DockSplitSide.LEFT, "com.r"), DockPairOpen.plan(p, "com.r"))
        assertEquals(
            DockPairOpen.Step.LaunchThenSplit("com.l", DockPairOpen.Step.Split("com.r", DockSplitSide.RIGHT, "com.l")),
            DockPairOpen.plan(p, "com.other"),
        )
        assertEquals(DockPairOpen.Step.AlreadyOpen, DockPairOpen.plan(p, "com.l", "com.l", "com.r"))
        // Half of it on a split already: the other half is replaced in place
        assertEquals(DockPairOpen.Step.Split("com.r", DockSplitSide.RIGHT, "com.l"), DockPairOpen.plan(p, "com.x", "com.l", "com.x"))
        assertEquals(DockPairOpen.Step.Split("com.l", DockSplitSide.LEFT, "com.r"), DockPairOpen.plan(p, "com.x", "com.x", "com.r"))
    }

    // ---- 4. Running dots ----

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

    // ---- 5. Haptics ----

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

    // ---- 6. Keyboard ----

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

    // ---- 3. Drop preview ----

    @Test fun dropPreviewArea() {
        val zones = DockDropZones.of(2160, 1856, 2.625f, 1600, popupAvailable = false)
        assertEquals(DockRect(0, 0, 1080, 1856 - 200), DockDropPreview.area(DockDropTarget.LEFT, zones, 2160, 1856, 200))
        assertEquals(DockRect(1080, 0, 2160, 1856 - 200), DockDropPreview.area(DockDropTarget.RIGHT, zones, 2160, 1856, 200))
        assertEquals(zones.full, DockDropPreview.area(DockDropTarget.FULL_SCREEN, zones, 2160, 1856, 200))
        assertNull(DockDropPreview.area(DockDropTarget.CANCEL, zones, 2160, 1856, 200))
        assertEquals((96 * 2.625f).toInt(), DockDropPreview.iconPx(DockRect(0, 0, 1080, 1656), 2.625f))
        assertEquals(40, DockDropPreview.iconPx(DockRect(0, 0, 100, 100), 2.625f))
    }

    // ---- 7. Taskbar on the phone ----

    @Test fun taskbarOffOnlyWhenOnAndOnce() {
        assertEquals(TaskbarOff.Plan.BACKUP_AND_TURN_OFF, TaskbarOff.plan(true, 0))
        assertEquals(TaskbarOff.Plan.NOTHING, TaskbarOff.plan(false, 0))
        assertEquals(TaskbarOff.Plan.NOTHING, TaskbarOff.plan(null, 0))
        // After Restore settings put it back on, the step doesn't undo the restore
        assertEquals(TaskbarOff.Plan.NOTHING, TaskbarOff.plan(true, TaskbarOff.DONE))
    }
}
