package app.lawnchair.origamitests

import app.lawnchair.smartspace.glance.settings.GlanceSizeDraft
import app.lawnchair.smartspace.glance.settings.GlanceSizeDraft.Move
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Origami settings B+ stage 3: the Glance size page previews height and width and saves only on
 * Apply; Cancel (or leaving the page) changes nothing.
 */
class GlanceSizeDraftTest {

    @Test fun nothingPickedIsUnchanged() {
        val d = GlanceSizeDraft.of(2, "normal", null, null)
        assertFalse(d.changed)
        assertEquals(Move.NONE, d.move)
        assertNull(d.rowsToSave())
        assertNull(d.widthToSave())
    }

    @Test fun tallerMovesAppsDownShorterMovesThemBackUp() {
        assertEquals(Move.DOWN, GlanceSizeDraft.of(1, "normal", 3, null).move)
        assertEquals(Move.UP, GlanceSizeDraft.of(3, "normal", 2, null).move)
        assertEquals(Move.WIDTH_ONLY, GlanceSizeDraft.of(2, "normal", null, "full").move)
        // Height wins over width in the line under the preview
        assertEquals(Move.DOWN, GlanceSizeDraft.of(1, "normal", 2, "full").move)
    }

    @Test fun applySavesOnlyWhatChanged() {
        val d = GlanceSizeDraft.of(2, "normal", 3, "normal")
        assertEquals(3, d.rowsToSave())
        assertNull(d.widthToSave())
        val w = GlanceSizeDraft.of(2, "normal", 2, "full")
        assertNull(w.rowsToSave())
        assertEquals("full", w.widthToSave())
        // Never outside the allowed rows
        assertEquals(3, GlanceSizeDraft.of(2, "normal", 7, null).rowsToSave(maxRows = 3))
    }

    @Test fun pickingTheStoredValueAgainIsNoChange() {
        assertFalse(GlanceSizeDraft.of(2, "full", 2, "full").changed)
    }

    @Test fun cancelGoesBackToWhatIsSaved() {
        val d = GlanceSizeDraft.of(1, "normal", 3, "full").cancelled()
        assertFalse(d.changed)
        assertEquals(1, d.rows)
        assertEquals("normal", d.width)
    }

    @Test fun onceApplyLandsTheDraftIsUnchanged() {
        val picked = GlanceSizeDraft.of(1, "normal", 3, "full")
        assertTrue(picked.changed)
        assertFalse(picked.withStored(3, "full").changed)
    }
}
