package app.lawnchair.origamitests

import app.lawnchair.smartspace.glance.wide.GlanceWideSwipe
import app.lawnchair.smartspace.glance.wide.GlanceWideSwipe.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Wide Glance swipe (Alex, 31 Dec, video 18163): a swipe on the detail panel or tiles pages the
 * cards like one on the card itself; taps there still work; up/down is left to home.
 */
class GlanceWideSwipeTest {

    private val slop = 24f

    @Test fun watchesTouchesOnThePanelOfAWideGlance() {
        assertTrue(GlanceWideSwipe.shouldTrack(wideActive = true, preview = false, cards = 3, downOnPager = false))
    }

    @Test fun leavesThePagerItsOwnSwipes() {
        assertFalse(GlanceWideSwipe.shouldTrack(wideActive = true, preview = false, cards = 3, downOnPager = true))
    }

    @Test fun neverWatchesTheUsualCardThePreviewOrOneCard() {
        assertFalse(GlanceWideSwipe.shouldTrack(wideActive = false, preview = false, cards = 3, downOnPager = false))
        assertFalse(GlanceWideSwipe.shouldTrack(wideActive = true, preview = true, cards = 3, downOnPager = false))
        assertFalse(GlanceWideSwipe.shouldTrack(wideActive = true, preview = false, cards = 1, downOnPager = false))
        assertFalse(GlanceWideSwipe.shouldTrack(wideActive = true, preview = false, cards = 0, downOnPager = false))
    }

    @Test fun aTapOrJitterStaysWithThePanel() {
        assertEquals(Decision.PENDING, GlanceWideSwipe.decide(0f, 0f, slop, 3))
        assertEquals(Decision.PENDING, GlanceWideSwipe.decide(10f, -8f, slop, 3))
        assertEquals(Decision.PENDING, GlanceWideSwipe.decide(slop, 0f, slop, 3)) // at the slop, not past it
    }

    @Test fun aSidewaysSwipePagesTheCardsBothWays() {
        assertEquals(Decision.PAGE, GlanceWideSwipe.decide(-30f, 5f, slop, 3))
        assertEquals(Decision.PAGE, GlanceWideSwipe.decide(30f, -12f, slop, 3))
        assertEquals(Decision.PAGE, GlanceWideSwipe.decide(25f, 24f, slop, 2)) // just more sideways
    }

    @Test fun upAndDownIsLeftToHome() {
        assertEquals(Decision.RELEASE, GlanceWideSwipe.decide(4f, 30f, slop, 3))
        assertEquals(Decision.RELEASE, GlanceWideSwipe.decide(-10f, -40f, slop, 3))
        assertEquals(Decision.RELEASE, GlanceWideSwipe.decide(30f, 30f, slop, 3)) // a diagonal tie is not a card swipe
    }

    @Test fun nothingToPageLetsGo() {
        assertEquals(Decision.RELEASE, GlanceWideSwipe.decide(-60f, 0f, slop, 1))
    }
}
