package app.lawnchair.origamitests

import app.lawnchair.diy.FineGridPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The DIY fine grid leaves the layout alone when nothing changed (`FineGridPlan`): no whole-cell
 * rounding without a real grid migration, no conversion or backup at the same precision.
 */
class FineGridPlanTest {

    @Test fun fineGridNoMigrationNoRounding() {
        // The bug: every load rounded the x24 layout to whole cells (and back) with no migration
        assertFalse(FineGridPlan.shouldPrepareForMigration(migrationNeeded = false, storedMultiplier = 24))
        assertFalse(FineGridPlan.shouldPrepareForMigration(migrationNeeded = false, storedMultiplier = 4))
        assertFalse(FineGridPlan.shouldPrepareForMigration(migrationNeeded = false, storedMultiplier = null))
        // A real migration still starts from whole cells
        assertTrue(FineGridPlan.shouldPrepareForMigration(migrationNeeded = true, storedMultiplier = 24))
        assertFalse(FineGridPlan.shouldPrepareForMigration(migrationNeeded = true, storedMultiplier = 1))
        assertFalse(FineGridPlan.shouldPrepareForMigration(migrationNeeded = true, storedMultiplier = null))
        assertFalse(FineGridPlan.shouldMarkWholeCells(migrationRan = false))
        assertTrue(FineGridPlan.shouldMarkWholeCells(migrationRan = true))
        println("tests: fine grid migration 8 cases")
    }

    @Test fun fineGridSamePrecisionIsNoOp() {
        assertFalse(FineGridPlan.needsConversion(from = 24, target = 24, itemCount = 27))
        assertFalse(FineGridPlan.needsConversion(from = 1, target = 1, itemCount = 27))
        assertFalse(FineGridPlan.needsConversion(from = 1, target = 24, itemCount = 0))
        assertTrue(FineGridPlan.needsConversion(from = 1, target = 24, itemCount = 27))
        assertTrue(FineGridPlan.needsConversion(from = 24, target = 4, itemCount = 1))
        assertFalse(FineGridPlan.needsMultiplierWrite(stored = 24, target = 24))
        assertTrue(FineGridPlan.needsMultiplierWrite(stored = null, target = 24))
        assertTrue(FineGridPlan.needsMultiplierWrite(stored = 1, target = 24))
        println("tests: fine grid no-op 8 cases")
    }

    @Test fun fineGridScale() {
        // Same precision: unchanged (sub-cell positions kept exactly)
        listOf(0, 1, 13, 23, 119).forEach { assertEquals(it, FineGridPlan.scale(it, 24, 24)) }
        // Up is exact
        assertEquals(48, FineGridPlan.scale(2, 1, 24))
        assertEquals(12, FineGridPlan.scale(2, 4, 24))
        // Down rounds: why a needless x24 -> x1 -> x24 round trip loses positions
        val roundTrip = FineGridPlan.scale(FineGridPlan.scale(13, 24, 1), 1, 24)
        assertEquals(24, roundTrip)
        assertEquals(1, FineGridPlan.scale(13, 24, 1))
        assertEquals(0, FineGridPlan.scale(11, 24, 1))
        println("tests: fine grid scale 10 cases")
    }
}
