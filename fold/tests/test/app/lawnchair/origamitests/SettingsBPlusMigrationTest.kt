package app.lawnchair.origamitests

import app.lawnchair.preferences.ScreenEditState
import app.lawnchair.preferences.scope.SettingScopes
import app.lawnchair.preferences.scope.SettingsBPlusPlan
import app.lawnchair.preferences.scope.SettingsBackupCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Origami settings B+: the first start backs up every settings store, then sets "Same settings on
 * both screens" from the old "Separate settings" switch without changing what either screen reads;
 * a restore puts every setting back exactly (docs/PER_SCREEN_SETTINGS.md, "Moving to B+").
 */
class SettingsBPlusMigrationTest {

    private val inner = SettingScopes.INNER_SUFFIX
    private val enabled = "pref_foldPerScreenSettings"

    @Test fun separateOffBecomesSameOnBoth() {
        val p = SettingsBPlusPlan.plan(separateNow = false, differing = setOf("ignored"))
        assertTrue(p.sameOnBoth)
        assertTrue(p.differing.isEmpty())
    }

    @Test fun separateOnAndNothingDiffersBecomesSameOnBoth() {
        assertTrue(SettingsBPlusPlan.plan(separateNow = true, differing = emptySet()).sameOnBoth)
    }

    @Test fun separateOnAndSomethingDiffersStaysSeparate() {
        val p = SettingsBPlusPlan.plan(separateNow = true, differing = setOf("home_icon_size_factor"))
        assertFalse(p.sameOnBoth)
        assertEquals(setOf("home_icon_size_factor"), p.differing)
    }

    /** What decides the plan: per-screen keys only, defaults read where unset, floats within 0.0001. */
    @Test fun differsIsReadFromStorage() {
        val values = mapOf<String, Any?>(
            enabled to true,
            "home_icon_size_factor" to 1f, "home_icon_size_factor$inner" to 1.00001f, // same (tolerance)
            "drawer_columns" to 5, "drawer_columns$inner" to 6, // differs
            "pref_origamiDockEnabled" to true, "pref_origamiDockEnabled$inner" to false, // screen-only: one value
            "icon_shape" to "a", "icon_shape$inner" to "b", // shared: never read per screen
        )
        val keys = values.keys.mapTo(LinkedHashSet()) { it.removeSuffix(inner) }
        val differing = ScreenEditState.differing(keys, listOf(ScreenEditState.Store(values)), SettingScopes::isPerScreen)
        assertEquals(setOf("drawer_columns"), differing)
        // Set on one screen only, back to its default: no difference when the default is known
        val oneSide = mapOf<String, Any?>("show_icon_labels_in_drawer$inner" to true)
        assertTrue(ScreenEditState.differing(setOf("show_icon_labels_in_drawer"), listOf(ScreenEditState.Store(oneSide) { true }), SettingScopes::isPerScreen).isEmpty())
        // ...and a difference when it isn't (so the migration keeps the screens separate)
        assertEquals(1, ScreenEditState.differing(setOf("show_icon_labels_in_drawer"), listOf(ScreenEditState.Store(oneSide)), SettingScopes::isPerScreen).size)
    }

    @Test fun backupRoundTripKeepsEveryTypeExactly() {
        val launcher = mapOf<String, Any?>(
            "b" to true, "i" to 7, "l" to 1_700_000_000_000L, "f" to 0.9f, "s" to "x \"quoted\"\n", "set" to setOf("b", "a"),
            "n" to null,
        )
        val ds = mapOf<String, Any?>("d" to 0.25, "drawer_columns$inner" to 6)
        val text = SettingsBackupCodec.encode(mapOf("launcher" to launcher, "datastore" to ds), 42L, "note")
        val back = SettingsBackupCodec.decode(text)
        assertEquals(42L, back.createdAt)
        assertEquals("note", back.note)
        assertEquals(launcher.filterValues { it != null }, back.stores.getValue("launcher"))
        assertEquals(ds, back.stores.getValue("datastore"))
        assertTrue(back.stores.getValue("launcher")["i"] is Int)
        assertTrue(back.stores.getValue("launcher")["l"] is Long)
        assertTrue(back.stores.getValue("launcher")["f"] is Float)
        assertTrue(back.stores.getValue("datastore")["d"] is Double)
    }

    @Test fun aBadBackupIsNeverRead() {
        for (bad in listOf("", "{}", "not json", """{"format":99,"createdAt":1,"stores":{}}""")) {
            try {
                SettingsBackupCodec.decode(bad)
                fail("decoded: $bad")
            } catch (e: Exception) {
                // expected
            }
        }
    }

    @Test fun restorePutsSettingsBackAndLeavesEverythingElse() {
        val isSetting = { key: String -> SettingScopes.declarations(key).isNotEmpty() }
        val backup = mapOf<String, Any>(enabled to true, "drawer_columns" to 5, "drawer_columns$inner" to 6, "launcher_state" to 1)
        val current = mapOf<String, Any?>(enabled to false, "drawer_columns" to 5, "home_icon_size_factor$inner" to 0.8f, "launcher_state" to 2)
        val plan = SettingsBackupCodec.restorePlan(current, backup, isSetting)
        assertEquals(mapOf(enabled to true, "drawer_columns$inner" to 6), plan.put)
        assertEquals(setOf("home_icon_size_factor$inner"), plan.remove)
        // Not a setting: neither written nor removed
        assertFalse("launcher_state" in plan.put || "launcher_state" in plan.remove)
        // Restoring what is already there changes nothing
        assertTrue(SettingsBackupCodec.restorePlan(backup, backup, isSetting).isEmpty)
    }

    /** Migrate, then restore: the stored settings are exactly as before. */
    @Test fun migrationIsReversible() {
        val before = mapOf<String, Any>(enabled to true, "drawer_columns" to 5, "drawer_columns$inner" to 5)
        val keys = before.keys.mapTo(LinkedHashSet()) { it.removeSuffix(inner) }
        val differing = ScreenEditState.differing(keys, listOf(ScreenEditState.Store(before)), SettingScopes::isPerScreen)
        val plan = SettingsBPlusPlan.plan(before[enabled] == true, differing)
        assertTrue(plan.sameOnBoth)
        val after = before + (enabled to false) // the only change the migration makes
        val backup = SettingsBackupCodec.decode(SettingsBackupCodec.encode(mapOf("launcher" to before), 1L, "")).stores.getValue("launcher")
        val restore = SettingsBackupCodec.restorePlan(after, backup) { SettingScopes.declarations(it).isNotEmpty() }
        val restored = (after - restore.remove) + restore.put
        assertEquals(before, restored)
    }

    @Test fun runningThePlanAgainChangesNothing() {
        val once = SettingsBPlusPlan.plan(separateNow = true, differing = emptySet())
        val twice = SettingsBPlusPlan.plan(separateNow = once.separateAfter, differing = emptySet())
        assertEquals(once.separateAfter, twice.separateAfter)
    }
}
