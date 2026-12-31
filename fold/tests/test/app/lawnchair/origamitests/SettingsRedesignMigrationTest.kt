package app.lawnchair.origamitests

import app.lawnchair.preferences.scope.ScreenPairs
import app.lawnchair.preferences.scope.SettingScopes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Settings redesign: dock icons and drawer columns follow "Same settings on both screens"
 * (ScreenPairs, One UI's Cover screen mirroring), and the one-time migration carries every current
 * value forward: it only adds the one values, never changes or removes another key.
 */
class SettingsRedesignMigrationTest {

    private val inner = SettingScopes.INNER_SUFFIX

    /** A snapshot shaped like Alex's settings (build 352): Same settings on, dock 5 / 10, drawer 4 / 6. */
    private val alex: Map<String, Any?> = linkedMapOf(
        "pref_foldPerScreenSettings" to false,
        "pref_hotseatColumns" to 5,
        "pref_hotseatColumnsUnfolded" to 10,
        "pref_hotseatRows" to 1,
        "pref_dockPages" to 1,
        "pref_foldHomeDockStyle" to "extended",
        "drawer_columns" to 4,
        "drawer_columns$inner" to 5, // the dead inner copy (never read): kept as it is
        "drawer_columns_unfolded" to 6,
        "home_icon_size_factor" to 1.1f,
        "home_icon_size_factor$inner" to 0.9f,
        "fold_dock_width_factor" to 0.95f,
        "fold_dock_width_factor$inner" to 1f,
        "glance_width" to "full",
        "glance_wide_inner" to true,
        "pref_workspaceColumns" to 5,
        "pref_workspaceRows" to 6,
    )

    private fun ints(m: Map<String, Any?>): Map<String, Int?> = ScreenPairs.ALL.flatMap { listOf(it.cover, it.inner, it.same) }
        .associateWith { (m[it] as? Int) }

    private fun applied(before: Map<String, Any?>, plan: ScreenPairs.Plan): Map<String, Any?> = before + plan.put

    @Test fun alexSameOnNoEarlierChoiceKeepsInner() {
        val plan = ScreenPairs.plan(separate = false, values = ints(alex), keptInnerNote = null)
        assertEquals(mapOf(ScreenPairs.DOCK_SAME to 10, ScreenPairs.DRAWER_SAME to 6), plan.put)
        assertTrue(plan.keptInner)
        assertFalse(plan.keptFromNote)
        assertEquals("dock=-1;drawer=-1", plan.undo)
    }

    @Test fun noValueIsLost() {
        val plan = ScreenPairs.plan(separate = false, values = ints(alex), keptInnerNote = null)
        val after = applied(alex, plan)
        // Every key there before still has exactly its value (the per-screen keys included)
        for ((k, v) in alex) assertEquals(k, v, after[k])
        // Only the one values are new
        assertEquals(setOf(ScreenPairs.DOCK_SAME, ScreenPairs.DRAWER_SAME), after.keys - alex.keys)
        // Undo gives back exactly what was there (unset)
        val undone = after.toMutableMap()
        for ((k, v) in ScreenPairs.parseUndo(plan.undo)) if (v > 0) undone[k] = v else undone.remove(k)
        assertEquals(alex, undone)
    }

    @Test fun anEarlierTurnOnChoiceIsKept() {
        val notes = listOf("before settings redesign", "before Same settings on both screens, keeping COVER", "before B+ (separate=true)")
        assertEquals(false, ScreenPairs.keptInnerFromNotes(notes))
        assertEquals(true, ScreenPairs.keptInnerFromNotes(listOf("before Same settings on both screens, keeping INNER")))
        assertNull(ScreenPairs.keptInnerFromNotes(listOf("before B+ (separate=false)")))
        val plan = ScreenPairs.plan(separate = false, values = ints(alex), keptInnerNote = ScreenPairs.keptInnerFromNotes(notes))
        assertEquals(mapOf(ScreenPairs.DOCK_SAME to 5, ScreenPairs.DRAWER_SAME to 4), plan.put)
        assertTrue(plan.keptFromNote)
    }

    @Test fun separateScreensKeepTheirOwnValues() {
        val plan = ScreenPairs.plan(separate = true, values = ints(alex), keptInnerNote = null)
        assertTrue(plan.isEmpty)
        assertNull(plan.undo)
    }

    @Test fun equalValuesJoinWithNoUndo() {
        val same = alex + mapOf("pref_hotseatColumnsUnfolded" to 5, "drawer_columns_unfolded" to 4)
        val plan = ScreenPairs.plan(separate = false, values = ints(same), keptInnerNote = null)
        assertEquals(mapOf(ScreenPairs.DOCK_SAME to 5, ScreenPairs.DRAWER_SAME to 4), plan.put)
        assertNull(plan.undo)
    }

    @Test fun anExistingOneValueIsNeverChanged() {
        val set = alex + mapOf(ScreenPairs.DOCK_SAME to 7)
        val plan = ScreenPairs.plan(separate = false, values = ints(set), keptInnerNote = null)
        assertEquals(mapOf(ScreenPairs.DRAWER_SAME to 6), plan.put)
        assertEquals("drawer=-1", plan.undo)
    }

    @Test fun unreadableValuesAreSkipped() {
        val plan = ScreenPairs.plan(separate = false, values = mapOf("pref_hotseatColumns" to 5), keptInnerNote = null)
        assertTrue(plan.isEmpty)
    }

    @Test fun whatEachScreenShows() {
        // Same settings on with one value: both screens the same (the inner one shows it larger)
        assertEquals(ScreenPairs.Counts(10, 10), ScreenPairs.dockIcons(separate = false, cover = 5, inner = 10, same = 10))
        assertEquals(ScreenPairs.Counts(6, 6), ScreenPairs.drawerColumns(separate = false, cover = 4, inner = 6, same = 6))
        // Separate, or no one value yet: as before
        assertEquals(ScreenPairs.Counts(5, 10), ScreenPairs.dockIcons(separate = true, cover = 5, inner = 10, same = 10))
        assertEquals(ScreenPairs.Counts(5, 10), ScreenPairs.dockIcons(separate = false, cover = 5, inner = 10, same = -1))
        assertEquals(ScreenPairs.Counts(4, 4), ScreenPairs.dockIcons(separate = true, cover = 6, inner = 4, same = -1))
        assertEquals(ScreenPairs.Counts(4, 6), ScreenPairs.drawerColumns(separate = true, cover = 4, inner = 6, same = 3))
        assertEquals(ScreenPairs.Counts(7, 7), ScreenPairs.drawerColumns(separate = true, cover = 7, inner = 6, same = -1))
    }

    @Test fun undoLineRoundTrip() {
        assertEquals(mapOf(ScreenPairs.DOCK_SAME to -1, ScreenPairs.DRAWER_SAME to 8), ScreenPairs.parseUndo("dock=-1;drawer=8"))
        assertTrue(ScreenPairs.parseUndo(null).isEmpty())
        assertTrue(ScreenPairs.parseUndo("junk;x=1").isEmpty())
    }

    @Test fun registryScopes() {
        // drawer_columns is the cover's key of a pair now, like pref_hotseatColumns (P2)
        for (k in listOf("drawer_columns", "drawer_columns_unfolded", "pref_hotseatColumns", "pref_hotseatColumnsUnfolded", ScreenPairs.DOCK_SAME, ScreenPairs.DRAWER_SAME)) {
            assertEquals(k, SettingScopes.Scope.SHARED, SettingScopes.scopeOf(k))
        }
        assertEquals(ScreenPairs.DOCK, ScreenPairs.of("pref_hotseatColumnsUnfolded"))
        assertEquals(ScreenPairs.DRAWER, ScreenPairs.of("drawer_columns"))
        assertNull(ScreenPairs.of("home_icon_size_factor"))
    }
}
