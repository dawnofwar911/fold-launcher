package app.lawnchair.origamitests

import app.lawnchair.smartspace.glance.wide.GlanceWideTileLook
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Alex (1 Jan 2027, inner screen, Dashboard and Card + tiles): the wide Glance's small cards drew
 * frosted glass with Frosted glass off. They follow the screen's Background plate / Frosted glass.
 */
class GlanceWideTileLookTest {

    @Test fun frostedOffNeverBlursTheTiles() {
        // plate off, frosted off (Alex's screenshot): plain tint
        assertTrue(GlanceWideTileLook.tintOnly(plate = false, frosted = false, onePlateDrawn = false))
        // plate on, frosted off: the soft plate behind, tint on it
        assertTrue(GlanceWideTileLook.tintOnly(plate = true, frosted = false, onePlateDrawn = true))
        // plate on, frosted off, one plate not drawn (Glance under 2 rows): still no blur
        assertTrue(GlanceWideTileLook.tintOnly(plate = true, frosted = false, onePlateDrawn = false))
    }

    @Test fun plateOffIgnoresAStaleFrostedValue() {
        // Frosted glass is only shown under Background plate; a value left on doesn't blur the tiles
        assertFalse(GlanceWideTileLook.tilesFrosted(plate = false, frosted = true, onePlateDrawn = false))
    }

    @Test fun frostedPlateIsTheOneBlurredLayer() {
        // build 332: the one frosted plate behind, the tiles a light tint on it (no frost on frost)
        assertTrue(GlanceWideTileLook.tintOnly(plate = true, frosted = true, onePlateDrawn = true))
    }

    @Test fun frostedWithoutTheOnePlateFrostsEachTile() {
        assertTrue(GlanceWideTileLook.tilesFrosted(plate = true, frosted = true, onePlateDrawn = false))
    }
}
