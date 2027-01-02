package app.lawnchair.origamitests

import app.lawnchair.preferences.scope.GlanceHeightSplit
import app.lawnchair.preferences.scope.GlanceHeightSplit.Changed
import app.lawnchair.preferences.scope.GlanceHeightSplit.Heights
import app.lawnchair.preferences.scope.GlanceHeightSplit.Resize
import app.lawnchair.preferences.scope.GlancePlateSplit
import app.lawnchair.preferences.scope.PerScreenTrim
import app.lawnchair.preferences.scope.SettingScopes
import app.lawnchair.preferences.scope.SettingScopes.Scope
import app.lawnchair.smartspace.glance.GlancePlacement
import app.lawnchair.smartspace.glance.GlanceReflow
import app.lawnchair.smartspace.glance.GlanceReflow.Item
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The built-in Glance height per screen (Alex, 1 Jan 2027; GlanceHeightSplit,
 * docs/PER_SCREEN_SETTINGS.md "Glance height per screen"): its scope, the one-time migration that
 * gives the inner screen today's height, which height each home layout reflows for, and Undo's
 * per-screen heights.
 */
class GlanceHeightSplitTest {

    private val key = GlanceHeightSplit.KEY
    private val inner = SettingScopes.INNER_SUFFIX

    @After fun reset() {
        SettingScopes.heightSplitPending = false
    }

    // ---- Scope ----

    @Test fun heightIsPerScreenNotShared() {
        assertEquals(setOf("glance_height_rows"), GlanceHeightSplit.KEYS)
        assertTrue(key in SettingScopes.PER_SCREEN)
        assertFalse(key in SettingScopes.SHARED)
        assertFalse(key in PerScreenTrim.MOVED)
        assertEquals(Scope.PER_SCREEN, SettingScopes.scopeOf(key))
        assertEquals(Scope.SHARED, SettingScopes.scopeOf(GlanceHeightSplit.KEY_DONE))
        assertTrue(GlanceHeightSplit.KEY_DONE in SettingScopes.SHARED)
        // Width stays on the inner screen only
        assertEquals(Scope.INNER_ONLY, SettingScopes.scopeOf("glance_width"))
    }

    @Test fun heightReadsSharedUntilTheInnerCopyIsSeeded() {
        SettingScopes.heightSplitPending = true
        assertEquals(Scope.SHARED, SettingScopes.scopeOf(key))
        // nothing else is gated by it
        assertEquals(Scope.PER_SCREEN, SettingScopes.scopeOf("pref_foldGlanceBoldPlate"))
        assertEquals(key, GlanceHeightSplit.storedKey(innerScreen = true, separateSettings = true))
        SettingScopes.heightSplitPending = false
        assertEquals(Scope.PER_SCREEN, SettingScopes.scopeOf(key))
        assertEquals(key + inner, GlanceHeightSplit.storedKey(innerScreen = true, separateSettings = true))
    }

    @Test fun storedKeyFollowsSameSettingsOnBothScreens() {
        assertEquals(key, GlanceHeightSplit.storedKey(innerScreen = false, separateSettings = true))
        assertEquals(key + inner, GlanceHeightSplit.storedKey(innerScreen = true, separateSettings = true))
        // Same settings on: one value for both screens
        assertEquals(key, GlanceHeightSplit.storedKey(innerScreen = true, separateSettings = false))
        val values = mapOf<String, Any?>(key to 1, key + inner to 3)
        assertEquals(1, GlanceHeightSplit.storedRows(values, innerScreen = false, separateSettings = true))
        assertEquals(3, GlanceHeightSplit.storedRows(values, innerScreen = true, separateSettings = true))
        assertEquals(1, GlanceHeightSplit.storedRows(values, innerScreen = true, separateSettings = false))
        assertEquals(1, GlanceHeightSplit.storedRows(emptyMap(), innerScreen = true, separateSettings = true))
    }

    // ---- Migration ----

    @Test fun migrationCopiesTodaysHeightToBothScreensSoNothingMoves() {
        val values = mapOf<String, Any?>(key to 2, "home_icon_size_factor" to 1.1f)
        val edit = GlanceHeightSplit.plan(values)
        assertEquals(mapOf<String, Any>(key + inner to 2), edit.put)
        assertTrue(edit.remove.isEmpty())
        val after = PerScreenTrim.applied(values, edit)
        assertEquals(2, GlanceHeightSplit.storedRows(after, innerScreen = false, separateSettings = true))
        assertEquals(2, GlanceHeightSplit.storedRows(after, innerScreen = true, separateSettings = true))
        assertEquals(1.1f, after["home_icon_size_factor"])
        // Running it again changes nothing
        assertTrue(GlanceHeightSplit.plan(after).isEmpty)
    }

    @Test fun migrationLeavesAnUnsetHeightTheDefaultOnBoth() {
        assertTrue(GlanceHeightSplit.plan(emptyMap()).isEmpty)
        // A stale inner copy from an older build is removed, so both read the default
        val edit = GlanceHeightSplit.plan(mapOf(key + inner to 3))
        assertTrue(edit.put.isEmpty())
        assertEquals(setOf(key + inner), edit.remove)
    }

    @Test fun migrationOverwritesADifferentInnerCopy() {
        val edit = GlanceHeightSplit.plan(mapOf(key to 1, key + inner to 3))
        assertEquals(mapOf<String, Any>(key + inner to 1), edit.put)
    }

    @Test fun backupNoteIsItsOwn() {
        assertEquals("before Glance height per screen", GlanceHeightSplit.BACKUP_NOTE)
        assertTrue(GlanceHeightSplit.isSplitBackup(GlanceHeightSplit.BACKUP_NOTE))
        assertFalse(GlanceHeightSplit.isSplitBackup(GlancePlateSplit.BACKUP_NOTE))
        assertFalse(GlancePlateSplit.isSplitBackup(GlanceHeightSplit.BACKUP_NOTE))
        assertFalse(PerScreenTrim.isTrimBackup(GlanceHeightSplit.BACKUP_NOTE))
        // The plate split's plan is unchanged by the shared helper
        assertEquals(GlancePlateSplit.seedInner(GlancePlateSplit.KEYS, mapOf("pref_foldGlanceBoldPlate" to true)).put, GlancePlateSplit.plan(mapOf("pref_foldGlanceBoldPlate" to true)).put)
    }

    // ---- Which height each layout reflows for ----

    @Test fun separateLayoutsReflowEachForItsOwnScreen() {
        // Cover 1, inner 3: the cover layout keeps 1 row, the inner layout 3
        assertEquals(1, GlanceHeightSplit.layoutRows(separateLayouts = true, innerLayout = false, cover = 1, inner = 3))
        assertEquals(3, GlanceHeightSplit.layoutRows(separateLayouts = true, innerLayout = true, cover = 1, inner = 3))
        // A change on the inner screen only changes the inner layout's rows
        val coverBefore = GlanceHeightSplit.layoutRows(true, false, 1, 2)
        val coverAfter = GlanceHeightSplit.layoutRows(true, false, 1, 3)
        assertEquals(coverBefore, coverAfter)
        assertEquals(3, GlanceHeightSplit.layoutRows(true, true, 1, 3))
        // And a change on the cover only the cover layout's
        assertEquals(2, GlanceHeightSplit.layoutRows(true, true, 2, 2))
        assertEquals(GlanceHeightSplit.layoutRows(true, true, 1, 2), GlanceHeightSplit.layoutRows(true, true, 3, 2))
    }

    @Test fun oneSharedLayoutKeepsTheLargerHeightFree() {
        for (c in 1..3) for (i in 1..3) {
            val reserved = GlanceHeightSplit.layoutRows(separateLayouts = false, innerLayout = false, cover = c, inner = i)
            assertEquals(maxOf(c, i), reserved)
            // Neither screen's Glance is taller than the rows kept free: nothing sits under it
            assertTrue(c <= reserved && i <= reserved)
            // The inner flag is irrelevant for the one layout
            assertEquals(reserved, GlanceHeightSplit.layoutRows(false, true, c, i))
        }
    }

    @Test fun sharedLayoutReflowLeavesNothingUnderEitherScreensGlance() {
        val cols = 4
        val rows = 6
        // One page, a full row at the top and a widget below; cover grows 1 -> 2 while the inner
        // screen is at 3: the shared layout was laid out for 3 and stays so (nothing moves)
        val items = listOf(Item(1, 0, 0, 3, 1, 1), Item(2, 0, 1, 3, 2, 2), Item(3, 0, 0, 5, 4, 1))
        val old = GlanceHeightSplit.layoutRows(false, false, cover = 1, inner = 3)
        val new = GlanceHeightSplit.layoutRows(false, false, cover = 2, inner = 3)
        assertEquals(old, new)
        // Now the inner screen goes 3 -> 1 with the cover at 2: reflow for 2, items move up one
        val shrink = GlanceReflow.plan(
            items, cols, rows, { if (it == 0) GlanceHeightSplit.layoutRows(false, false, 2, 3) else 0 },
            { if (it == 0) GlanceHeightSplit.layoutRows(false, false, 2, 1) else 0 },
            allowShift = true, firstNewScreen = 1,
        )
        assertTrue(shrink.reason, shrink.ok)
        val placed = items.associateBy { it.id }.toMutableMap()
        shrink.moves.forEach { m -> placed[m.id] = placed.getValue(m.id).copy(screen = m.toScreen, x = m.toX, y = m.toY) }
        // The cover's 2-row Glance still has nothing under it; nothing deleted or resized
        assertEquals(items.map { it.id }.toSet(), placed.keys)
        placed.values.filter { it.screen == 0 }.forEach { assertTrue("$it under the 2-row Glance", it.y >= 2) }
        items.forEach { assertEquals(it.spanX to it.spanY, placed.getValue(it.id).spanX to placed.getValue(it.id).spanY) }
        // Growing the inner screen back to 3 pushes the page down again, for both screens
        val grow = GlanceReflow.plan(
            placed.values.toList(), cols, rows, { if (it == 0) 2 else 0 },
            { if (it == 0) GlanceHeightSplit.layoutRows(false, false, 2, 3) else 0 },
            allowShift = true, firstNewScreen = 1,
        )
        assertTrue(grow.reason, grow.ok)
        val grown = placed.toMutableMap()
        grow.moves.forEach { m -> grown[m.id] = grown.getValue(m.id).copy(screen = m.toScreen, x = m.toX, y = m.toY) }
        grown.values.filter { it.screen == 0 }.forEach { assertTrue("$it under the 3-row Glance", it.y >= 3) }
        assertEquals(items.size, grown.size)
    }

    @Test fun eachScreenDrawsItsOwnHeightWithinTheGrid() {
        // rowsFor is per screen: a 3-row Glance on a 6-row grid, 1 row on a 3-row grid
        assertEquals(3, GlancePlacement.rowsFor(3, 6))
        assertEquals(1, GlancePlacement.rowsFor(3, 3))
        assertEquals(2, GlancePlacement.rowsFor(2, 4))
    }

    // ---- Undo ----

    @Test fun undoPutsBackOnlyTheResizedScreen() {
        // Separate layouts, inner 2 -> 3: only the inner screen goes back
        assertEquals(null to 2, GlanceHeightSplit.undoHeights(cover = null, inner = Resize(Heights(1, 2), Heights(1, 3))))
        // Cover 1 -> 2 on a shared layout (inner at 3): only the cover goes back
        assertEquals(1 to null, GlanceHeightSplit.undoHeights(cover = Resize(Heights(1, 3), Heights(2, 3)), inner = null))
        // The cover resized, then the inner screen changed without moving anything: Undo of the
        // cover's resize leaves the inner screen's later height alone
        assertEquals(1 to null, GlanceHeightSplit.undoHeights(Resize(Heights(1, 2), Heights(2, 2)), null))
        // Both layouts resized in one go (Same settings on): both screens go back
        assertEquals(1 to 1, GlanceHeightSplit.undoHeights(Resize(Heights(1, 1), Heights(2, 2)), Resize(Heights(1, 1), Heights(2, 2))))
        // Each screen from its own layout's snapshot first
        assertEquals(2 to 1, GlanceHeightSplit.undoHeights(Resize(Heights(2, 5), Heights(3, 6)), Resize(Heights(7, 1), Heights(8, 2))))
        // Only the width changed: no height goes back
        assertEquals(null to null, GlanceHeightSplit.undoHeights(Resize(Heights(2, 2), Heights(2, 2)), null))
        assertEquals(null to null, GlanceHeightSplit.undoHeights(null, null))
        // A snapshot from before the split (one height): both screens, as before
        assertEquals(1 to 1, GlanceHeightSplit.undoHeights(Resize(Heights(1, 1), Heights(2, 2)), null))
    }
    @Test fun onlySnapshotsOfTheSameResizeAreUndoneTogether() {
        assertTrue(GlanceHeightSplit.sameResize(1234L, 1234L))
        assertFalse(GlanceHeightSplit.sameResize(1234L, 5678L))
        // A snapshot from an older build has no mark
        assertFalse(GlanceHeightSplit.sameResize(0L, 0L))
    }

    @Test fun changedNamesTheResizedScreens() {
        // (cover before, inner before, cover after, inner after) -> which screens were resized,
        // read from the heights and from a resize snapshot (`changedBy`)
        val cases = listOf(
            listOf(1, 2, 2, 2) to Changed.COVER,
            listOf(1, 2, 1, 3) to Changed.INNER,
            listOf(1, 1, 2, 2) to Changed.BOTH,
            listOf(2, 2, 2, 2) to Changed.NONE,
        )
        for ((h, expected) in cases) assertEquals("$h", expected, GlanceHeightSplit.changed(h[0], h[1], h[2], h[3]))
        assertEquals(Changed.INNER, GlanceHeightSplit.changedBy(null, Resize(Heights(1, 2), Heights(1, 3))))
        assertEquals(Changed.COVER, GlanceHeightSplit.changedBy(Resize(Heights(1, 3), Heights(2, 3)), null))
        assertEquals(Changed.BOTH, GlanceHeightSplit.changedBy(Resize(Heights(1, 1), Heights(2, 2)), null))
        assertEquals(Changed.NONE, GlanceHeightSplit.changedBy(Resize(Heights(2, 2), Heights(2, 2)), null))
        assertNull(GlanceHeightSplit.undoHeights(null, null).first)
    }
}
