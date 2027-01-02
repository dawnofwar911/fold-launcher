package app.lawnchair.origamitests

import app.lawnchair.smartspace.glance.wide.GlancePagerMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Alex (1 Jan 2027, video 18350, unfolded Fold8 Ultra): swiping the wide At a Glance faded cards
 * in place, left the strip blank mid-swipe and made the pips jump. The wide Glance now slides.
 * Alex (2 Jan 2027, videos 18485/18486): card, panel and tiles slid separately (three widgets).
 * Enhanced Glance's request (2 Jan 2027, EG PR #69 / nightly 264, "wide Glance must page as one
 * widget"): card + panel are one page (one container, one stride, one clip) and the tiles stay
 * still, changing only the slots that differ once the swipe settles.
 */
class GlancePagerMotionTest {

    // B on the Fold's inner screen, as EG measures it: hero 490 (card 269 | gap 12 | panel 209),
    // page margin = the gap, so the pager's stride is 502
    private val hero = 490
    private val card = 269
    private val gap = 12
    private val stride = (hero + gap).toFloat()

    @Test fun cardAndPanelMoveAsOnePage() {
        val page = GlancePagerMotion.pageBoxes(hasPanel = true, heroWidth = hero, cardWidth = card, gap = gap)
        assertEquals(GlancePagerMotion.PageBoxes(0, 269, 281, 490), page)
        // One clip: both boxes lie inside the page, which is the pager's box (the hero)
        assertTrue(page.cardLeft >= 0 && page.panelRight <= hero)
        // No panel: the card takes the hero (contract 5.3), the page keeps the same size
        val alone = GlancePagerMotion.pageBoxes(hasPanel = false, heroWidth = hero, cardWidth = card, gap = gap)
        assertEquals(GlancePagerMotion.PageBoxes(0, 490, 490, 490), alone)
        assertFalse(alone.hasPanel)
        // Card 3 in front, dragging towards card 4: 3 goes out, 4 comes in, side by side
        assertEquals(0f, GlancePagerMotion.shift(3, 3, 0f, stride), 0.01f)
        assertEquals(-125.5f, GlancePagerMotion.shift(3, 3, 0.25f, stride), 0.01f)
        assertEquals(376.5f, GlancePagerMotion.shift(4, 3, 0.25f, stride), 0.01f)
        for (o in listOf(0.1f, 0.5f, 0.9f)) {
            // One stride: a card's panel is at its page's shift + the panel box, so the card-to-
            // panel distance never changes mid-swipe (no seam), and the next card's panel comes
            // in exactly one stride after the one going out (never on top of it)
            val out = GlancePagerMotion.shift(3, 3, o, stride)
            val inc = GlancePagerMotion.shift(4, 3, o, stride)
            assertEquals(page.panelLeft.toFloat(), (out + page.panelLeft) - (out + page.cardLeft), 0.01f)
            assertEquals(stride, (inc + page.panelLeft) - (out + page.panelLeft), 0.01f)
            assertEquals(stride, (inc + page.cardLeft) - (out + page.cardLeft), 0.01f)
        }
        // NaN offsets (a pager at zero width) are treated as at rest
        assertEquals(0f, GlancePagerMotion.shift(3, 3, Float.NaN, stride), 0.01f)
        // The card's text keeps to the card box: its page keeps the panel's room (gap + panel) free
        assertEquals(221, GlancePagerMotion.cardInset(hasPanel = true, heroWidth = hero, cardWidth = card))
        assertEquals(0, GlancePagerMotion.cardInset(hasPanel = false, heroWidth = hero, cardWidth = card))
    }

    @Test fun neverBlankHalfway() {
        // Halfway, half of each card's page is inside the pager: something is always drawn
        val out = GlancePagerMotion.shift(3, 3, 0.5f, stride)
        val inc = GlancePagerMotion.shift(4, 3, 0.5f, stride)
        assertTrue(out > -stride && inc < stride)
    }

    @Test fun tilesNeverMoveMidSwipe() {
        for (o in listOf(0f, 0.01f, 0.25f, 0.5f, 0.75f, 0.99f, 1f, Float.NaN)) {
            assertEquals("offset $o", 0f, GlancePagerMotion.tilesShift(3, o), 0f)
        }
    }

    @Test fun tilesChangeOnlyOnSettleAndOnlyWhereTheListDiffers() {
        // EG sends the same tileIds on every card (a, b, c, d); the front card is skipped, order kept
        val onA = listOf("b", "c", "d")
        val onB = listOf("a", "c", "d")
        // Mid-swipe: nothing, whatever the lists
        assertEquals(GlancePagerMotion.TilesChange.KEEP, GlancePagerMotion.tilesChange(settled = false, shown = onA, next = onB))
        assertEquals(GlancePagerMotion.TilesChange.KEEP, GlancePagerMotion.tilesChange(false, emptyList(), listOf("c")))
        // Settled on b: only the slot the new front card left changes (the previous front takes it)
        assertEquals(GlancePagerMotion.TilesChange.SLOTS, GlancePagerMotion.tilesChange(true, onA, onB))
        assertEquals(listOf(0), GlancePagerMotion.changedSlots(onA, onB))
        assertEquals(listOf(1), GlancePagerMotion.changedSlots(listOf("a", "c", "d"), listOf("a", "b", "d")))
        // The same list: nothing happens
        assertEquals(GlancePagerMotion.TilesChange.KEEP, GlancePagerMotion.tilesChange(true, onA, onA))
        assertEquals(emptyList<Int>(), GlancePagerMotion.changedSlots(onA, onA))
        assertEquals(GlancePagerMotion.TilesChange.KEEP, GlancePagerMotion.tilesChange(true, emptyList(), emptyList()))
        // Another number of tiles (other boxes), or tiles appearing: laid out again, no motion
        assertEquals(GlancePagerMotion.TilesChange.RELAYOUT, GlancePagerMotion.tilesChange(true, listOf("b", "c"), listOf("c")))
        assertEquals(GlancePagerMotion.TilesChange.RELAYOUT, GlancePagerMotion.tilesChange(true, emptyList(), listOf("c")))
        // Payloads without tileIds ("next" fill) rotate the list: every slot changes (fixtures 01/03)
        assertEquals(listOf(0, 1), GlancePagerMotion.changedSlots(listOf("b", "c"), listOf("c", "d")))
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
