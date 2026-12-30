package app.lawnchair.origamitests

import app.lawnchair.blur.GlassOpacity
import app.lawnchair.diy.FineGridPlan
import app.lawnchair.preferences.RevealGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fold stability (build after 29 Dec 2026, home screen invisible after unfolding): the hidden
 * per-screen rebuild is always shown again, the Glass max opacity cap applied live, and the fine
 * grid never rewriting the layout when nothing changed.
 */
class FoldStabilityTest {

    // ---- RevealGate ----

    @Test fun revealGateShowsOnceWithElapsed() {
        val gate = RevealGate(1500)
        assertFalse(gate.isHidden)
        assertNull(gate.reveal(10)) // nothing hidden: nothing to show
        gate.hide(1000)
        assertTrue(gate.isHidden)
        assertEquals(240L, gate.reveal(1240))
        assertFalse(gate.isHidden)
        assertNull(gate.reveal(1300)) // the timeout after a signal does nothing
        println("tests: reveal gate once 5 cases")
    }

    @Test fun revealGateTimeout() {
        val gate = RevealGate(1500)
        assertFalse(gate.isOverdue(99_999)) // never hidden
        gate.hide(1000)
        assertFalse(gate.isOverdue(2499))
        assertTrue(gate.isOverdue(2500))
        assertEquals(1500L, gate.reveal(2500))
        assertFalse(gate.isOverdue(10_000))
        println("tests: reveal gate timeout 5 cases")
    }

    @Test fun revealGateSecondHideRestartsClock() {
        val gate = RevealGate(1500)
        gate.hide(1000)
        gate.hide(2000)
        assertFalse(gate.isOverdue(3000))
        assertEquals(100L, gate.reveal(2100))
        // A clock that went backwards never reports a negative time
        gate.hide(5000)
        assertEquals(0L, gate.reveal(4000))
        println("tests: reveal gate re-hide 3 cases")
    }

    // ---- Glass max opacity ----

    @Test fun glassOpacityFromPercent() {
        assertEquals(0.8f, GlassOpacity.fromPercent(80), 0.0001f)
        assertEquals(1f, GlassOpacity.fromPercent(150), 0.0001f)
        assertEquals(0f, GlassOpacity.fromPercent(-5), 0.0001f)
        println("tests: glass percent 3 cases")
    }

    @Test fun glassCapAlpha() {
        assertEquals(204, GlassOpacity.capAlpha(255, 0.8f))
        assertEquals(100, GlassOpacity.capAlpha(100, 0.8f)) // already translucent: unchanged
        assertEquals(255, GlassOpacity.capAlpha(255, 1f))
        assertEquals(0, GlassOpacity.capAlpha(255, 0f))
        assertEquals(255, GlassOpacity.capAlpha(999, 2f)) // clamped
        println("tests: glass cap alpha 5 cases")
    }

    @Test fun glassCapColorKeepsRgb() {
        val opaque = 0xFF123456.toInt()
        assertEquals(0xCC123456.toInt(), GlassOpacity.capColor(opaque, 0.8f))
        assertEquals(0x40ABCDEF, GlassOpacity.capColor(0x40ABCDEF, 0.8f))
        // Live re-cap works from the layer's own color: down then back up is lossless
        val down = GlassOpacity.capColor(opaque, 0.5f)
        assertEquals(0x80123456.toInt(), down)
        assertEquals(opaque, GlassOpacity.capColor(opaque, 1f))
        println("tests: glass cap color 4 cases")
    }

    // ---- Fine grid ----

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
