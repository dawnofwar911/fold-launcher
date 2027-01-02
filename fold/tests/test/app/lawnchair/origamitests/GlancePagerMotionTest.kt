package app.lawnchair.origamitests

import app.lawnchair.smartspace.glance.wide.GlancePagerMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Alex (1 Jan 2027, video 18350, unfolded Fold8 Ultra): swiping the wide At a Glance faded cards
 * in place, left the strip blank mid-swipe and made the pips jump. The wide Glance now slides.
 */
class GlancePagerMotionTest {

    private val stride = 500f

    @Test fun panelAndTilesSlideWithTheFinger() {
        // Card 3 in front, dragging towards card 4: 3 goes out, 4 comes in, side by side
        assertEquals(0f, GlancePagerMotion.shift(3, 3, 0f, stride), 0.01f)
        assertEquals(-125f, GlancePagerMotion.shift(3, 3, 0.25f, stride), 0.01f)
        assertEquals(375f, GlancePagerMotion.shift(4, 3, 0.25f, stride), 0.01f)
        // The two always sit one stride apart: never on top of each other (no ghosting)
        for (o in listOf(0.1f, 0.5f, 0.9f)) {
            val gap = GlancePagerMotion.shift(4, 3, o, stride) - GlancePagerMotion.shift(3, 3, o, stride)
            assertEquals(stride, gap, 0.01f)
        }
        // NaN offsets (a pager at zero width) are treated as at rest
        assertEquals(0f, GlancePagerMotion.shift(3, 3, Float.NaN, stride), 0.01f)
    }

    @Test fun neverBlankHalfway() {
        // Halfway, half of each card's panel is inside its box: something is always drawn
        val out = GlancePagerMotion.shift(3, 3, 0.5f, stride)
        val inc = GlancePagerMotion.shift(4, 3, 0.5f, stride)
        assertTrue(out > -stride && inc < stride)
    }

    @Test fun clipKeepsTheWindowInPlace() {
        // Shifted 120 px left: draw from x=120 of the view, so the window stays over its box
        assertEquals(120 to 520, GlancePagerMotion.clip(-120f, 400))
        assertEquals(-300 to 100, GlancePagerMotion.clip(300f, 400))
    }

    @Test fun neighbourIsTheOtherCardOfThePair() {
        assertEquals(4, GlancePagerMotion.peerFor(front = 3, position = 3, offset = 0.2f, count = 6))
        assertEquals(3, GlancePagerMotion.peerFor(front = 4, position = 3, offset = 0.7f, count = 6))
        // At rest, past the end, or a jump over several cards: none
        assertEquals(-1, GlancePagerMotion.peerFor(3, 3, 0f, 6))
        assertEquals(-1, GlancePagerMotion.peerFor(5, 5, 0.3f, 6))
        assertEquals(-1, GlancePagerMotion.peerFor(0, 3, 0.3f, 6))
        assertEquals(-1, GlancePagerMotion.peerFor(0, 0, 0.5f, 1))
    }

    @Test fun differentBoxesSwapAtHalfway() {
        assertEquals(3, GlancePagerMotion.frontWhenShapesDiffer(3, 0.49f, 6))
        assertEquals(4, GlancePagerMotion.frontWhenShapesDiffer(3, 0.5f, 6))
        assertEquals(5, GlancePagerMotion.frontWhenShapesDiffer(5, 0.9f, 6))
    }

    @Test fun pipsWindowOnlyMovesAtItsEdge() {
        // 25 cards, 10 pips: paging 3 -> 4 inside the window keeps it where it is
        assertEquals(0, GlancePagerMotion.dotWindowStart(previous = 0, active = 3, next = 4, dots = 10, pages = 25))
        // Reaching the last-but-one pip with more cards beyond: slides by one
        assertEquals(1, GlancePagerMotion.dotWindowStart(previous = 0, active = 8, next = 9, dots = 10, pages = 25))
        // Going back towards the start slides it back
        assertEquals(4, GlancePagerMotion.dotWindowStart(previous = 5, active = 6, next = 5, dots = 10, pages = 25))
        // At the very end the window stops; the active pip reaches the last pip
        assertEquals(15, GlancePagerMotion.dotWindowStart(previous = 15, active = 24, next = 24, dots = 10, pages = 25))
        // Everything fits: no window
        assertEquals(0, GlancePagerMotion.dotWindowStart(previous = 3, active = 7, next = 8, dots = 10, pages = 9))
    }

    @Test fun pipsWindowMovesOnePipPerCard() {
        var start = 0
        for (card in 0 until 24) {
            val next = GlancePagerMotion.dotWindowStart(start, card, card + 1, 10, 25)
            assertTrue("window moved ${next - start} at card $card", next - start in 0..1)
            start = next
        }
    }

    @Test fun sameFrontCardGetsNoHandOff() {
        // EG 2 Jan: the same card rebuilt must not fade through an almost empty Glance
        assertTrue(!GlancePagerMotion.handOffWanted("cal-1", "cal-1"))
        assertTrue(GlancePagerMotion.handOffWanted("cal-1", "timer-1"))
        assertTrue(GlancePagerMotion.handOffWanted(null, "timer-1"))
    }
}
