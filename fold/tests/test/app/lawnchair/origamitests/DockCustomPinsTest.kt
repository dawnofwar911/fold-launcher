package app.lawnchair.origamitests

import app.lawnchair.dock.DockCustomPins
import app.lawnchair.dock.DockPinnedMode
import org.junit.Assert.assertEquals
import org.junit.Test

/** Origami Dock's custom pinned list (`DockCustomPins`, `DockPinnedMode`; stage 1, 31 Dec 2026). */
class DockCustomPinsTest {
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
}
