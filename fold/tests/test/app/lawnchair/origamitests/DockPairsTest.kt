package app.lawnchair.origamitests

import app.lawnchair.dock.DockPair
import app.lawnchair.dock.DockPairOpen
import app.lawnchair.dock.DockPairs
import app.lawnchair.dock.DockSplitSide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Origami Dock's app pairs (`DockPairs`, `DockPairOpen`; stage 1, 31 Dec 2026): storage, cap, a pair from a split, opening one. */
class DockPairsTest {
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
}
// CI skip test (temporary, not merged)
