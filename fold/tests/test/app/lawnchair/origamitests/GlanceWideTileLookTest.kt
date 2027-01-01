package app.lawnchair.origamitests

import app.lawnchair.smartspace.glance.wide.GlanceWideTileLook
import app.lawnchair.smartspace.glance.wide.GlanceWideTileLook.Look
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Alex (1 Jan 2027, inner screen, Dashboard and Card + tiles): the wide Glance's small cards drew
 * frosted glass with Frosted glass off. They follow the screen's Background plate / Frosted glass,
 * and with Background plate off they have no background at all, like the top text area.
 */
class GlanceWideTileLookTest {

    @Test fun plateOffMeansNoBackgroundAtAll() {
        // plate off, frosted off (Alex): no glass, no tint, text only
        assertEquals(Look.NONE, GlanceWideTileLook.look(plate = false, frosted = false, onePlateDrawn = false))
        assertTrue(GlanceWideTileLook.bare(plate = false, frosted = false, onePlateDrawn = false))
    }

    @Test fun plateOffIgnoresAStaleFrostedValue() {
        // Frosted glass is only shown under Background plate; a value left on neither blurs nor tints the tiles
        assertEquals(Look.NONE, GlanceWideTileLook.look(plate = false, frosted = true, onePlateDrawn = false))
        assertFalse(GlanceWideTileLook.tilesFrosted(plate = false, frosted = true, onePlateDrawn = false))
    }

    @Test fun plateOnFrostedOffIsATintWithNoBlur() {
        // the soft plate behind, tint on it
        assertEquals(Look.TINT, GlanceWideTileLook.look(plate = true, frosted = false, onePlateDrawn = true))
        // one plate not drawn (Glance under 2 rows): still a tint, no blur
        assertEquals(Look.TINT, GlanceWideTileLook.look(plate = true, frosted = false, onePlateDrawn = false))
        assertFalse(GlanceWideTileLook.bare(plate = true, frosted = false, onePlateDrawn = true))
    }

    @Test fun frostedPlateIsTheOneBlurredLayer() {
        // build 332: the one frosted plate behind, the tiles a light tint on it (no frost on frost)
        assertEquals(Look.TINT, GlanceWideTileLook.look(plate = true, frosted = true, onePlateDrawn = true))
    }

    @Test fun frostedWithoutTheOnePlateFrostsEachTile() {
        assertEquals(Look.FROSTED, GlanceWideTileLook.look(plate = true, frosted = true, onePlateDrawn = false))
        assertTrue(GlanceWideTileLook.tilesFrosted(plate = true, frosted = true, onePlateDrawn = false))
    }
}
