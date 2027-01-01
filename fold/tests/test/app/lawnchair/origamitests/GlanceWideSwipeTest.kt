package app.lawnchair.origamitests

import app.lawnchair.smartspace.glance.wide.GlanceWideSwipe
import app.lawnchair.smartspace.glance.wide.GlanceWideSwipe.Box
import app.lawnchair.smartspace.glance.wide.GlanceWideSwipe.Decision
import app.lawnchair.smartspace.glance.wide.GlanceWideSwipe.Target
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

    // Build 430 (1 Jan): the right-hand detail panel is not clickable, so the parent container
    // took the touch and the Glance never saw the swipe. The Glance now claims such a down.

    // The wide Glance as Alex has it (Card layout, panel on the right), in px
    private val card = Box(Target.CARD, 0f, 20f, 900f, 480f)
    private val panel = Box(Target.PANEL, 940f, 0f, 1900f, 500f)
    private val plate = Box(Target.PLATE, 0f, 0f, 1900f, 500f)
    private val dots = Box(Target.DOTS, 40f, 440f, 200f, 480f)
    private val layout = listOf(dots, panel, card, plate) // topmost first

    @Test fun findsWhatIsUnderTheFinger() {
        assertEquals(Target.PANEL, GlanceWideSwipe.targetAt(1400f, 250f, layout))
        assertEquals(Target.CARD, GlanceWideSwipe.targetAt(300f, 250f, layout))
        assertEquals(Target.DOTS, GlanceWideSwipe.targetAt(100f, 460f, layout)) // dots over the card
        assertEquals(Target.PLATE, GlanceWideSwipe.targetAt(920f, 250f, layout)) // between card and panel
        assertEquals(Target.GAP, GlanceWideSwipe.targetAt(1950f, 250f, layout))
        assertEquals(Target.GAP, GlanceWideSwipe.targetAt(1400f, 250f, emptyList()))
    }

    @Test fun watchesEverythingButTheCard() {
        for (t in listOf(Target.PANEL, Target.TILE, Target.PLATE, Target.DOTS, Target.GAP)) {
            assertTrue(t.name, GlanceWideSwipe.shouldTrack(wideActive = true, preview = false, cards = 4, target = t))
        }
        assertFalse(GlanceWideSwipe.shouldTrack(wideActive = true, preview = false, cards = 4, target = Target.CARD))
    }

    @Test fun claimsADownOnThePanelNoChildTook() {
        assertTrue(GlanceWideSwipe.claimDown(tracked = true, childTookDown = false))
    }

    @Test fun leavesADownATileTookToTheTile() {
        assertFalse(GlanceWideSwipe.claimDown(tracked = true, childTookDown = true))
    }

    @Test fun neverClaimsAnUnwatchedDown() {
        // The usual card, the card box itself, one card: home keeps the touch exactly as before
        assertFalse(GlanceWideSwipe.claimDown(tracked = false, childTookDown = false))
    }

    @Test fun aSwipeOnThePanelAsAlexDidItPages() {
        // Right-to-left on the panel (video 18163): 4 cards, 8 dp slop at 420 dpi = 21 px
        val slop420 = 21f
        assertEquals(Decision.PENDING, GlanceWideSwipe.decide(-12f, 3f, slop420, 4))
        assertEquals(Decision.PAGE, GlanceWideSwipe.decide(-40f, 6f, slop420, 4))
    }

    @Test fun logLinesSayWhatHappened() {
        assertEquals(
            "glance swipe: down on panel, 4 cards, watching (down taken by glance)",
            GlanceWideSwipe.downLine(Target.PANEL, true, 4, "glance"),
        )
        assertEquals("glance swipe: down on card, 4 cards, the pager handles it", GlanceWideSwipe.downLine(Target.CARD, false, 4, null))
        assertEquals("glance swipe: down on panel, 1 cards, not watched", GlanceWideSwipe.downLine(Target.PANEL, false, 1, null))
        assertEquals(
            "glance swipe: sideways (dx -15 dp, dy 2 dp, on the panel): handed to the pager",
            GlanceWideSwipe.decisionLine(Decision.PAGE, -15.2f, 2.4f, "on the panel"),
        )
        assertTrue(GlanceWideSwipe.decisionLine(Decision.RELEASE, 1f, 30f, "on the panel").contains("not handed to the pager"))
        assertEquals("glance swipe: done, card 1 -> 2", GlanceWideSwipe.endLine(paged = true, cancelled = false, fromCard = 0, toCard = 1))
        assertTrue(GlanceWideSwipe.endLine(paged = false, cancelled = false, fromCard = 0, toCard = 0).contains("not handed"))
        assertTrue(GlanceWideSwipe.endLine(paged = true, cancelled = true, fromCard = 2, toCard = 2).startsWith("glance swipe: cancelled"))
    }
}
