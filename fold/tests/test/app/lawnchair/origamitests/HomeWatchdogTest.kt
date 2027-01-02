package app.lawnchair.origamitests

import app.lawnchair.foldmotion.HomeWatchdog
import app.lawnchair.foldmotion.HomeWatchdog.Heal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The home check 2 s after home is shown ([HomeWatchdog]); build 285, Alex 22:01. */
class HomeWatchdogTest {

    private fun snap(
        firstBindPending: Boolean = false,
        widgets: Int = 8,
        noContent: Int = 0,
        held: Int = 0,
        unapplied: Int = 0,
        placeholders: Int = 0,
        listening: Boolean = true,
        holds: List<String> = emptyList(),
        dotsConnected: Boolean = true,
        dotsRefreshed: Boolean = true,
    ) = HomeWatchdog.Snapshot(
        shownForMs = 2000,
        firstBindPending = firstBindPending,
        widgets = widgets,
        widgetsWithoutContent = noContent,
        widgetsHeld = held,
        widgetsWithHeldUpdate = unapplied,
        deferredPlaceholders = placeholders,
        hostListening = listening,
        holds = holds,
        dotsConnected = dotsConnected,
        dotsRefreshedSinceShown = dotsRefreshed,
    )

    @Test fun aHealthyHomeIsOkAndHealsNothing() {
        val s = snap()
        val v = HomeWatchdog.evaluate(s)
        assertTrue(v.ok)
        assertTrue(v.heals.isEmpty())
        assertEquals("home check (+2000 ms after home shown): ok (8 widgets with content, dots refreshed)", HomeWatchdog.logLine(s, v, emptyList()))
    }

    @Test fun the2201Case_firstBindMissingAndNoDots_bindsFromMemoryAndRefreshesDots() {
        // 22:01:04.3: the recreated launcher held its drawing for its first bind (2.5 s), and the
        // dots refresh asked on resume waited behind the home load on the model thread
        val v = HomeWatchdog.evaluate(snap(firstBindPending = true, widgets = 0, dotsRefreshed = false))
        assertFalse(v.ok)
        assertTrue(Heal.BIND_FROM_MEMORY in v.heals)
        assertTrue(Heal.REFRESH_DOTS in v.heals)
    }

    @Test fun holdsStillOnAreLetGo() {
        val v = HomeWatchdog.evaluate(snap(holds = listOf("frames held for a rebind 2100 ms")))
        assertEquals(setOf(Heal.RELEASE_HOLDS), v.heals)
        assertTrue(v.problems.single().contains("frames held for a rebind"))
    }

    @Test fun heldWidgetsOrUpdatesNeverAppliedAreApplied() {
        assertEquals(setOf(Heal.APPLY_HELD_UPDATES), HomeWatchdog.evaluate(snap(held = 2)).heals)
        assertEquals(setOf(Heal.APPLY_HELD_UPDATES), HomeWatchdog.evaluate(snap(unapplied = 1)).heals)
        // the "home check" log line says what was found and healed
        val s = snap(held = 1, dotsRefreshed = false)
        val v = HomeWatchdog.evaluate(s)
        val line = HomeWatchdog.logLine(s, v, listOf("held widget updates applied (1 widgets)", "dots refreshed"))
        assertTrue(line, line.startsWith("home check (+2000 ms after home shown): 1 widgets held, 0 with an update never applied; notification dots not refreshed since home was shown; healed: "))
    }

    @Test fun placeholdersAreInflatedOnlyWhenTheHostListens() {
        assertEquals(setOf(Heal.INFLATE_PLACEHOLDERS), HomeWatchdog.evaluate(snap(placeholders = 5)).heals)
        val notListening = HomeWatchdog.evaluate(snap(placeholders = 5, listening = false))
        assertFalse(notListening.ok)
        assertTrue(notListening.heals.isEmpty())
    }

    @Test fun aWidgetWithoutContentIsAskedForItAgain() {
        // 1 Jan 2027 11:19: the Health widget's content was lost on the way (not slow); the log
        // said "nothing to heal" on every check after it
        val s = snap(noContent = 2, widgets = 6)
        val v = HomeWatchdog.evaluate(s)
        assertFalse(v.ok)
        assertEquals(setOf(Heal.REQUEST_CONTENT), v.heals)
        assertEquals(
            "home check (+2000 ms after home shown): 2 of 6 widgets without content from their provider yet; " +
                "healed: widget content asked for again (2 widgets, 1 with content now)",
            HomeWatchdog.logLine(s, v, listOf("widget content asked for again (2 widgets, 1 with content now)")),
        )
    }

    @Test fun contentIsNotAskedForWhileTheHostIsNotListening() {
        val s = snap(noContent = 1, listening = false)
        val v = HomeWatchdog.evaluate(s)
        assertFalse(v.ok)
        assertTrue(v.heals.isEmpty())
        assertEquals(
            "home check (+2000 ms after home shown): 1 of 8 widgets without content from their provider yet; nothing to heal",
            HomeWatchdog.logLine(s, v, emptyList()),
        )
    }

    @Test fun heldUpdatesAreAppliedBeforeContentIsAskedFor() {
        val v = HomeWatchdog.evaluate(snap(noContent = 1, unapplied = 1))
        assertEquals(listOf(Heal.APPLY_HELD_UPDATES, Heal.REQUEST_CONTENT), v.heals.toList())
    }

    @Test fun dotsOffInSystemSettingsIsNotAProblem() {
        val s = snap(dotsConnected = false, dotsRefreshed = false)
        val v = HomeWatchdog.evaluate(s)
        assertTrue(v.ok)
        assertTrue(HomeWatchdog.logLine(s, v, emptyList()).endsWith("dots off)"))
    }
}
