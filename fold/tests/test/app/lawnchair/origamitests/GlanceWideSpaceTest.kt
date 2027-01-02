package app.lawnchair.origamitests

import app.lawnchair.smartspace.glance.wide.GlanceWideSpace
import app.lawnchair.smartspace.glance.wide.GlanceWideSpace.BoldSlots
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Enhanced Glance PR #61 (2 Jan 2027): the wide Glance uses its room. Panel text scales with the
 * Glance's height, the card goes bold from ~80 dp, a lone timer row is a big countdown, an hourly
 * panel drops its caption before clipping hours, a player card gets a panel, and a card that stays
 * in front has no fade hand-off.
 */
class GlanceWideSpaceTest {

    @Test fun panelScaleFollowsTheHeight() {
        assertEquals(1f, GlanceWideSpace.panelScale(60f), 0f)
        assertEquals(1f, GlanceWideSpace.panelScale(88f), 0f)
        assertEquals(1.2f, GlanceWideSpace.panelScale(162f), 0.001f)
        assertEquals(1.4f, GlanceWideSpace.panelScale(236f), 0.001f)
        assertEquals(1.4f, GlanceWideSpace.panelScale(400f), 0.001f)
        assertEquals(1f, GlanceWideSpace.panelScale(Float.NaN), 0f)
        println("tests: panel scale 88 dp x1.0, 162 dp x1.2, 236 dp x1.4")
    }

    @Test fun panelScaleSnapsSoSmallChangesDoNotRebuild() {
        // 0.05 steps: a couple of dp either way gives the same scale
        assertEquals(GlanceWideSpace.panelScale(160f), GlanceWideSpace.panelScale(162f), 0f)
        var last = 1f
        for (h in 88..300) {
            val s = GlanceWideSpace.panelScale(h.toFloat())
            assertTrue("never shrinks as the Glance grows ($h dp)", s >= last)
            last = s
        }
    }

    @Test fun squeezeGivesUpTheHeadlineFirst() {
        val wanted = BoldSlots(eyebrow = 22, headline = 50, progress = 10, support = 24, buttons = 0)
        val s = GlanceWideSpace.squeezeBold(96, wanted, headlineMin = 29, progressShown = false, eyebrowMin = 17, supportMin = 19)
        assertEquals(BoldSlots(22, 40, 10, 24, 0), s)
    }

    @Test fun squeezeThenDropsAnEmptyTrackThenShrinksTheLines() {
        val wanted = BoldSlots(eyebrow = 22, headline = 50, progress = 10, support = 24, buttons = 0)
        // 80 dp hero less ~12 dp of pips and a 2 dp gap: 66 of slots
        val s = GlanceWideSpace.squeezeBold(66, wanted, headlineMin = 29, progressShown = false, eyebrowMin = 17, supportMin = 19)
        assertEquals(29, s.headline)
        assertEquals(0, s.progress)
        assertEquals(66, s.total)
        assertTrue(s.eyebrow in 17..22 && s.support in 19..24)
    }

    @Test fun squeezeKeepsAShownTrackAndTheButtons() {
        val wanted = BoldSlots(eyebrow = 22, headline = 50, progress = 10, support = 24, buttons = 44)
        val s = GlanceWideSpace.squeezeBold(100, wanted, headlineMin = 29, progressShown = true, eyebrowMin = 17, supportMin = 19)
        assertEquals(10, s.progress)
        assertEquals(44, s.buttons)
        // Can't fit: every line at its smallest, the rest is the caller's (the card stays 1-row)
        assertEquals(BoldSlots(17, 29, 10, 19, 44), s)
    }

    @Test fun squeezeLeavesAFittingBlockAlone() {
        val wanted = BoldSlots(22, 50, 10, 24, 0)
        assertEquals(wanted, GlanceWideSpace.squeezeBold(200, wanted, 29, false, 17, 19))
    }

    @Test fun boldNeedsEightyDpAndTheBlockToFit() {
        assertTrue(GlanceWideSpace.boldFits(heroPx = 90, minHeroPx = 80, smallestBlockPx = 78))
        assertFalse("under 80 dp", GlanceWideSpace.boldFits(heroPx = 79, minHeroPx = 80, smallestBlockPx = 60))
        assertFalse("buttons or plate don't fit", GlanceWideSpace.boldFits(heroPx = 100, minHeroPx = 80, smallestBlockPx = 121))
        assertFalse(GlanceWideSpace.boldFits(heroPx = 0, minHeroPx = 0, smallestBlockPx = 0))
    }

    @Test fun onlyALoneRunningTimerIsBig() {
        val now = 1_000L
        assertEquals(0, GlanceWideSpace.singleCountdown(listOf(5_000L), now))
        assertEquals(1, GlanceWideSpace.singleCountdown(listOf(null, 5_000L, null), now))
        assertNull("two timers stay rows", GlanceWideSpace.singleCountdown(listOf(5_000L, 6_000L), now))
        assertNull("no timer", GlanceWideSpace.singleCountdown(listOf(null, null), now))
        assertNull("ended", GlanceWideSpace.singleCountdown(listOf(500L), now))
        assertNull(GlanceWideSpace.singleCountdown(emptyList(), now))
    }

    @Test fun hourlyDropsTheCaptionBeforeClippingHours() {
        assertTrue(GlanceWideSpace.hourlyKeepsCaption(panelHeight = 120, captionHeight = 16, gap = 6, hoursHeight = 70))
        assertFalse(GlanceWideSpace.hourlyKeepsCaption(panelHeight = 80, captionHeight = 16, gap = 6, hoursHeight = 70))
        assertTrue("exact fit keeps it", GlanceWideSpace.hourlyKeepsCaption(92, 16, 6, 70))
        assertTrue("not measured yet", GlanceWideSpace.hourlyKeepsCaption(0, 16, 6, 70))
    }

    @Test fun sameCardInFrontHasNoHandOff() {
        assertFalse(GlanceWideSpace.handOffNeeded("timer", "timer"))
        assertTrue(GlanceWideSpace.handOffNeeded("weather", "timer"))
        assertTrue(GlanceWideSpace.handOffNeeded(null, "timer"))
    }

    @Test fun playerCardGetsAPanelOnlyWithoutTheAppsOwn() {
        assertTrue(GlanceWideSpace.nowPlayingPanel(isMedia = true, hasPanel = false, artCount = 1, buttonCount = 2))
        assertTrue(GlanceWideSpace.nowPlayingPanel(isMedia = true, hasPanel = false, artCount = 0, buttonCount = 1))
        assertFalse("app sent a panel", GlanceWideSpace.nowPlayingPanel(true, true, 1, 2))
        assertFalse("nothing to move", GlanceWideSpace.nowPlayingPanel(true, false, 0, 0))
        assertFalse("not a player", GlanceWideSpace.nowPlayingPanel(false, false, 1, 2))
    }
}
