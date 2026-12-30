package app.lawnchair.origamitests

import app.lawnchair.foldmotion.FoldHomeReload
import app.lawnchair.foldmotion.FoldHomeReload.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a fold does to home ([FoldHomeReload]). Alex, build 273 (19:22 log): every fold read home
 * from the database again, because each fold came while the previous load was still reading
 * apps / shortcuts / widgets (5-6 s) and Launcher3's rebind stopped it and started a new one.
 */
class FoldHomeReloadTest {

    @Test fun aFoldDuringALoadThatHasBoundHomeBindsFromMemoryAndKeepsTheLoad() {
        // 19:21:57 fold to the cover: the load from 19:21:51 had bound home (19:21:52.9) and was
        // reading all apps; it was stopped at 19:21:59.757 and home read again
        val d = FoldHomeReload.decide(hasLoader = true, loaderBoundHome = true, modelLoaded = false)
        assertEquals(Action.BIND_KEEP_LOADING, d.action)
        assertFalse(d.reloads)
        assertTrue(d.bindsFromMemory)
    }

    @Test fun aFoldBeforeTheRunningLoadHasBoundHomeLeavesTheBindToTheLoad() {
        // 19:22:01.906 unfold: the load started at 19:22:00.922 was still reading the workspace
        val d = FoldHomeReload.decide(hasLoader = true, loaderBoundHome = false, modelLoaded = false)
        assertEquals(Action.LET_LOAD_BIND, d.action)
        assertFalse(d.reloads)
        assertFalse(d.bindsFromMemory)
        // Also when an older load had finished: the queued one binds for the new screen
        assertEquals(Action.LET_LOAD_BIND, FoldHomeReload.decide(true, false, true).action)
    }

    @Test fun aFoldWithHomeLoadedBindsFromMemoryAsLauncher3Does() {
        val d = FoldHomeReload.decide(hasLoader = false, loaderBoundHome = false, modelLoaded = true)
        assertEquals(Action.BIND_LOADED, d.action)
        assertFalse(d.reloads)
        assertTrue(d.bindsFromMemory)
    }

    @Test fun onlyAHomeThatIsNotLoadedAndNotLoadingIsReadFromTheDatabase() {
        val d = FoldHomeReload.decide(hasLoader = false, loaderBoundHome = false, modelLoaded = false)
        assertEquals(Action.LOAD, d.action)
        assertTrue(d.reloads)
        // Every other combination never reloads
        for (has in listOf(true, false)) for (bound in listOf(true, false)) for (loaded in listOf(true, false)) {
            if (!has && !loaded) continue
            assertFalse("has=$has bound=$bound loaded=$loaded", FoldHomeReload.decide(has, bound, loaded).reloads)
        }
    }

    @Test fun theLogSaysRelayoutOnlyOrReloadWithTheReason() {
        assertTrue(FoldHomeReload.decide(true, true, false).logLine("cover").startsWith("fold: relayout only ("))
        assertTrue(FoldHomeReload.decide(false, false, true).logLine("inner").startsWith("fold: relayout only ("))
        val reload = FoldHomeReload.decide(false, false, false).logLine("inner")
        assertTrue(reload, reload.startsWith("fold: reload (home not loaded yet; inner)"))
    }

    @Test fun theModelStateChangeNamesEachFieldThatDiffers() {
        val names = arrayOf("numColumns", "numRows", "numDatabaseHotseatIcons", "iconBitmapSize", "dbFile")
        val cover = arrayOf<Any?>(5, 7, 6, 147, "launcher_7_5_5.db")
        // Same grid, dock and database on both screens: no reload
        assertEquals("", FoldHomeReload.modelStateChange(names, cover, cover.copyOf()))
        assertFalse(FoldHomeReload.modelChanged(cover, cover.copyOf()))
        val inner = arrayOf<Any?>(5, 7, 5, 168, "launcher_7_5_5.db")
        assertEquals(
            "numDatabaseHotseatIcons 6 -> 5, iconBitmapSize 147 -> 168",
            FoldHomeReload.modelStateChange(names, cover, inner),
        )
        assertTrue(FoldHomeReload.modelChanged(cover, inner))
        // A field without a name, and a different field count
        assertEquals("#1 2 -> 3, fields 2 -> 3", FoldHomeReload.modelStateChange(arrayOf("a"), arrayOf(1, 2), arrayOf(1, 3, 4)))
    }

    // ---- Build 285 (Alex, 22:01): the launcher recreated while home loads ----

    @Test fun aLauncherRecreatedWhileALoadThatHasBoundHomeRunsIsBoundFromMemoryAndTheLoadKept() {
        // 22:01:04.15: the new Activity's addCallbacksAndLoad, the load 3 s into its all-apps pass
        val d = FoldHomeReload.decideCallbacksChange(
            hasLoader = true, isHomeLoad = true, stopped = false, loaderBoundHome = true, newCallbacks = 1,
        )
        assertEquals(FoldHomeReload.CallbacksAction.KEEP_LOAD_BIND_FROM_MEMORY, d.action)
        assertTrue(d.bindsNow)
    }

    @Test fun theOldLauncherGoingAwayKeepsTheLoad() {
        // 22:01:04.144: Launcher.onDestroy -> removeCallbacks stopped the load ("Loader stopping")
        val d = FoldHomeReload.decideCallbacksChange(
            hasLoader = true, isHomeLoad = true, stopped = false, loaderBoundHome = true, newCallbacks = 0,
        )
        assertEquals(FoldHomeReload.CallbacksAction.KEEP_LOAD, d.action)
        assertFalse(d.bindsNow)
    }

    @Test fun aLauncherAddedBeforeTheLoadBoundHomeGetsTheLoadsOwnBind() {
        val d = FoldHomeReload.decideCallbacksChange(
            hasLoader = true, isHomeLoad = true, stopped = false, loaderBoundHome = false, newCallbacks = 1,
        )
        assertEquals(FoldHomeReload.CallbacksAction.KEEP_LOAD, d.action)
        assertFalse(d.bindsNow)
    }

    @Test fun withNoLoadAStoppedLoadOrAPreviewLoadLauncher3DecidesAsBefore() {
        assertEquals(
            FoldHomeReload.CallbacksAction.RELOAD,
            FoldHomeReload.decideCallbacksChange(false, false, false, false, 1).action,
        )
        assertEquals(
            FoldHomeReload.CallbacksAction.RELOAD,
            FoldHomeReload.decideCallbacksChange(true, true, true, true, 1).action,
        )
        assertEquals(
            FoldHomeReload.CallbacksAction.RELOAD,
            FoldHomeReload.decideCallbacksChange(true, false, false, true, 1).action,
        )
    }

    @Test fun theCallbacksLogLineSaysTheLoadWasKept() {
        val d = FoldHomeReload.decideCallbacksChange(true, true, false, true, 1)
        assertEquals(
            "launcher added while home loads: home bound from memory, the running load kept " +
                "(the running load has bound home; apps, shortcuts and widgets follow from it)",
            d.logLine("launcher added while home loads"),
        )
    }
}
