package app.lawnchair.origamitests

import app.lawnchair.feed.OverlayScrollTracker
import app.lawnchair.feed.OverlayScrollTracker.Event
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The -1 overlay slide tracker behind home's high frame rate during a feed slide: a slide starts
 * when the progress leaves rest and always ends at rest, so the frame-rate request is released.
 */
class OverlayScrollTrackerTest {

    @Test fun restIsNotASlide() {
        val t = OverlayScrollTracker()
        assertEquals(Event.NONE, t.onProgress(0f, 0))
        assertEquals(Event.NONE, t.onProgress(0f, 8))
        assertEquals(Event.NONE, t.onProgress(1f, 16))
        assertFalse(t.moving)
    }

    @Test fun closeCountsUpdatesAndWorstGap() {
        val t = OverlayScrollTracker()
        t.onProgress(1f, 0)
        assertEquals(Event.START, t.onProgress(0.9f, 100))
        assertEquals(Event.UPDATE, t.onProgress(0.5f, 108))
        assertEquals(Event.UPDATE, t.onProgress(0.2f, 158))
        assertEquals(Event.END, t.onProgress(0f, 166))
        assertFalse(t.moving)
        assertEquals(4, t.updates)
        assertEquals(50L, t.worstGapMs)
        assertEquals(66L, t.durationMs)
        assertEquals("close", t.label())
    }

    @Test fun openAndCancelledSlides() {
        val t = OverlayScrollTracker()
        t.onProgress(0.3f, 0)
        t.onProgress(1f, 10)
        assertEquals("open", t.label())
        t.onProgress(0.7f, 20)
        t.onProgress(1f, 30)
        assertEquals("close cancelled", t.label())
        t.onProgress(0f, 40) // straight to rest: a one-update "close" with no START
        t.onProgress(0.1f, 50)
        t.onProgress(0f, 60)
        assertEquals("open cancelled", t.label())
    }

    @Test fun outOfRangeAndNaNAreRest() {
        val t = OverlayScrollTracker()
        assertEquals(Event.NONE, t.onProgress(-0.5f, 0))
        assertEquals(Event.NONE, t.onProgress(Float.NaN, 0))
        assertEquals(Event.START, t.onProgress(0.5f, 0))
        assertEquals(Event.END, t.onProgress(1.7f, 10))
    }

    @Test fun abandonEndsOnlyAMovingSlide() {
        val t = OverlayScrollTracker()
        assertFalse(t.abandon(0))
        t.onProgress(0.4f, 0)
        assertTrue(t.abandon(500))
        assertFalse(t.moving)
        assertEquals(500L, t.durationMs)
    }
}
