package app.lawnchair.origamitests

import app.lawnchair.smartspace.glance.wide.GlancePagerMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Alex (1 Jan 2027, video 18350, unfolded Fold8 Ultra): swiping the wide At a Glance faded cards
 * in place, left the strip blank mid-swipe and made the pips jump. The wide Glance now slides.
 * Alex (2 Jan 2027, videos 18485/18486): card, panel and tiles slid separately (three widgets);
 * now card + panel are one page and the tiles stay still until the swipe settles.
 */
class GlancePagerMotionTest {

    // The pager spans card (300) + gap (20) + panel (480): stride = hero 800 + page margin 20
    private val stride = 820f

    @Test fun cardAndPanelMoveAsOnePage() {
        // Card 3 in front, dragging towards card 4: 3 goes out, 4 comes in, side by side
        assertEquals(0f, GlancePagerMotion.shift(3, 3, 0f, stride), 0.01f)
        assertEquals(-205f, GlancePagerMotion.shift(3, 3, 0.25f, stride), 0.01f)
        assertEquals(615f, GlancePagerMotion.shift(4, 3, 0.25f, stride), 0.01f)
        // Each panel keeps to its card: a page's left edge is index x stride - scrollX, the panel's
        // shift the same, so the card-to-panel distance never changes during the swipe (no seam)
        for (o in listOf(0.1f, 0.5f, 0.9f)) {
            val scrollX = (3 + o) * stride
            for (card in 3..4) {
                val pageLeft = card * stride - scrollX
                assertEquals(pageLeft, GlancePagerMotion.shift(card, 3, o, stride), 0.01f)
            }
            // The two panels always sit one stride apart: never on top of each other (no ghosting)
            val gap = GlancePagerMotion.shift(4, 3, o, stride) - GlancePagerMotion.shift(3, 3, o, stride)
            assertEquals(stride, gap, 0.01f)
        }
        // NaN offsets (a pager at zero width) are treated as at rest
        assertEquals(0f, GlancePagerMotion.shift(3, 3, Float.NaN, stride), 0.01f)
        // The card's text keeps to the card box: its page keeps the panel's room (gap + panel) free
        assertEquals(500, GlancePagerMotion.cardInset(hasPanel = true, heroWidth = 800, cardWidth = 300))
        assertEquals(0, GlancePagerMotion.cardInset(hasPanel = false, heroWidth = 800, cardWidth = 300))
        // A touch on the panel's part isn't the pager's (the panel and the swipe hand-off get it)
        assertTrue(GlancePagerMotion.pagerTakesDown(120f, cardRight = 300))
        assertFalse(GlancePagerMotion.pagerTakesDown(420f, cardRight = 300))
        assertTrue(GlancePagerMotion.pagerTakesDown(420f, cardRight = -1))
    }

    @Test fun neverBlankHalfway() {
        // Halfway, half of each card's panel is inside its box: something is always drawn
        val out = GlancePagerMotion.shift(3, 3, 0.5f, stride)
        val inc = GlancePagerMotion.shift(4, 3, 0.5f, stride)
        assertTrue(out > -stride && inc < stride)
    }

    @Test fun clipKeepsTheWindowOnTheWholePage() {
        // The window is the pager's box (card + panel), which starts 320 px left of the panel:
        // shifted 120 px left, draw from x=-200 of the panel; 300 px right, from x=-620
        assertEquals(-200 to 600, GlancePagerMotion.clip(-120f, windowLeft = -320, windowWidth = 800))
        assertEquals(-620 to 180, GlancePagerMotion.clip(300f, windowLeft = -320, windowWidth = 800))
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

    @Test fun nearestCardIsTheOneMostInView() {
        assertEquals(3, GlancePagerMotion.nearest(3, 0.49f, 6))
        assertEquals(4, GlancePagerMotion.nearest(3, 0.5f, 6))
        assertEquals(5, GlancePagerMotion.nearest(5, 0.9f, 6))
    }

    @Test fun tilesStayUntilSettledThenCrossfade() {
        // Settled on a card whose tiles are other cards in the same boxes: a short crossfade
        assertEquals(GlancePagerMotion.TilesChange.CROSSFADE, GlancePagerMotion.tilesChange(listOf("b", "c"), listOf("c", "d")))
        // The same cards: nothing happens
        assertEquals(GlancePagerMotion.TilesChange.KEEP, GlancePagerMotion.tilesChange(listOf("b", "c"), listOf("b", "c")))
        assertEquals(GlancePagerMotion.TilesChange.KEEP, GlancePagerMotion.tilesChange(emptyList(), emptyList()))
        // Another number of tiles (other boxes), or tiles appearing: laid out again, no fade
        assertEquals(GlancePagerMotion.TilesChange.RELAYOUT, GlancePagerMotion.tilesChange(listOf("b", "c"), listOf("c")))
        assertEquals(GlancePagerMotion.TilesChange.RELAYOUT, GlancePagerMotion.tilesChange(emptyList(), listOf("c")))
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
