package app.lawnchair.origamitests

import app.lawnchair.preferences.scope.GlancePlateSplit
import app.lawnchair.preferences.scope.PerScreenTrim
import app.lawnchair.preferences.scope.SettingScopes
import app.lawnchair.preferences.scope.SettingScopes.Scope
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Glance backdrop per screen (`GlancePlateSplit`, 31 Dec 2026: on for the inner screen, off
 * for the cover): split rather than shared, read shared until seeded, both screens seeded from the
 * one value, and its safety backup told apart from the per-screen trim's.
 */
class GlancePlateSplitTest {

    private val inner = SettingScopes.INNER_SUFFIX
    private val plate = "pref_foldGlanceBoldPlate"
    private val frosted = "pref_foldGlanceBoldPlateFrosted"

    @After fun gateOff() {
        SettingScopes.plateSplitPending = false
    }

    @Test fun splitAndReadSharedUntilSeeded() {
        assertEquals(GlancePlateSplit.KEYS, setOf(plate, frosted))
        for (key in GlancePlateSplit.KEYS) {
            assertTrue(key, key in SettingScopes.PER_SCREEN)
            assertFalse(key, key in SettingScopes.SHARED)
            assertFalse(key, key in PerScreenTrim.MOVED)
            assertEquals(key, Scope.PER_SCREEN, SettingScopes.scopeOf(key))
        }
        assertEquals(Scope.SHARED, SettingScopes.scopeOf(GlancePlateSplit.KEY_DONE))
        // until the one value is seeded into both screens, both read it shared
        SettingScopes.plateSplitPending = true
        assertEquals(Scope.SHARED, SettingScopes.scopeOf(plate))
        assertEquals(Scope.SHARED, SettingScopes.scopeOf(frosted))
        // nothing else is gated by it
        assertEquals(Scope.PER_SCREEN, SettingScopes.scopeOf("home_icon_size_factor"))
        SettingScopes.plateSplitPending = false
        assertEquals(Scope.PER_SCREEN, SettingScopes.scopeOf(plate))
    }

    private class Case(val why: String, val stored: Map<String, Any?>, val put: Map<String, Any>, val remove: Set<String>)

    @Test fun bothScreensAreSeededFromTheOneValue() {
        val cases = listOf(
            // plate on, frosted on (one value until now): the inner screen gets the same, nothing flips
            Case("both set", mapOf(plate to true, frosted to true, "home_icon_size_factor" to 1.1f), mapOf(plate + inner to true, frosted + inner to true), emptySet()),
            // never set: both screens read the default; a stale inner copy is removed
            Case("frosted unset, stale inner copy", mapOf(frosted + inner to true, plate to false), mapOf(plate + inner to false), setOf(frosted + inner)),
        )
        for (c in cases) {
            val edit = GlancePlateSplit.plan(c.stored)
            assertEquals(c.why, c.put, edit.put)
            assertEquals(c.why, c.remove, edit.remove)
        }
        // applied: every value kept, and running it again changes nothing
        val stored = cases[0].stored
        val after = PerScreenTrim.applied(stored, GlancePlateSplit.plan(stored))
        for ((k, v) in stored) assertEquals(k, v, after[k])
        assertTrue(GlancePlateSplit.plan(after).isEmpty)
        assertTrue(GlancePlateSplit.plan(emptyMap()).isEmpty)
    }

    @Test fun backupNote() {
        assertTrue(GlancePlateSplit.isSplitBackup(GlancePlateSplit.BACKUP_NOTE))
        assertFalse(GlancePlateSplit.isSplitBackup(PerScreenTrim.BACKUP_NOTE))
        assertFalse(PerScreenTrim.isTrimBackup(GlancePlateSplit.BACKUP_NOTE))
    }
}
