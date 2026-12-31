package app.lawnchair.origamitests

import app.lawnchair.smartspace.glance.GlanceReflow
import app.lawnchair.smartspace.glance.GlanceReflow.Item
import app.lawnchair.smartspace.glance.GlanceUndoOffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Build 332 (31 Dec 08:47): Enhanced Glance's "Make Glance bigger" took the full-width Glance from
 * 2 to 3 rows on Alex's inner screen (DIY fine grid x24: 5 columns = 120, 7 rows = 168, every
 * page reserves the Glance rows). The reflow moved 26 items and kept a snapshot, but the Undo
 * snackbar never appeared (the bind finished while home was behind Enhanced Glance). Also the
 * loader logged Chrome (176) "already occupied": a Fitbit widget (165) sits 3 sub-cells over it,
 * placed by Alex on the free canvas, before and after the reflow.
 *
 * These tests pin: the plan for that layout, that it adds no overlap and nothing the loader
 * would drop, that Undo (and setting the size straight back) puts all 26 back exactly, overlaps
 * included, that Undo never lands an item on another, and when home shows the offer.
 */
class GlanceReflowUndoTest {

    private val cols = 120
    private val rows = 168
    private val step = 24

    /** id, from screen, x, y, to screen, x, y: the 26 moves in fold.log. */
    private val logged = listOf(
        intArrayOf(6, 0, 0, 48, 0, 0, 72),
        intArrayOf(175, 0, 24, 48, 0, 24, 72),
        intArrayOf(174, 0, 48, 48, 0, 48, 72),
        intArrayOf(173, 0, 72, 48, 0, 72, 72),
        intArrayOf(177, 0, 96, 48, 0, 96, 72),
        intArrayOf(172, 0, 0, 72, 0, 0, 96),
        intArrayOf(176, 0, 48, 72, 0, 48, 96),
        intArrayOf(12, 0, 72, 72, 0, 72, 96),
        intArrayOf(13, 0, 96, 72, 0, 96, 96),
        intArrayOf(165, 0, 48, 93, 0, 48, 117),
        intArrayOf(14, 0, 72, 96, 0, 72, 120),
        intArrayOf(29, 0, 96, 96, 0, 96, 120),
        intArrayOf(41, 0, 0, 120, 0, 0, 144),
        intArrayOf(42, 0, 24, 120, 0, 24, 144),
        intArrayOf(169, 0, 48, 120, 1, 48, 72),
        intArrayOf(43, 0, 0, 144, 1, 0, 96),
        intArrayOf(57, 0, 24, 144, 1, 24, 96),
        intArrayOf(58, 1, 0, 48, 1, 0, 120),
        intArrayOf(161, 1, 24, 48, 1, 24, 120),
        intArrayOf(73, 1, 0, 72, 1, 0, 144),
        intArrayOf(104, 1, 0, 96, 2, 0, 72),
        intArrayOf(113, 1, 24, 96, 2, 24, 72),
        intArrayOf(128, 1, 48, 96, 2, 48, 72),
        intArrayOf(137, 1, 72, 96, 2, 72, 72),
        intArrayOf(155, 1, 96, 96, 2, 96, 72),
        intArrayOf(171, 1, 0, 120, 2, 0, 96),
    )

    // The Samsung Weather widget (169) is 1x2; the rest are taken as 1x1 (the log has no spans)
    private fun span(id: Int) = if (id == 169) 24 to 48 else 24 to 24
    private val before = logged.map { (id, s, x, y) -> Item(id, s, x, y, span(id).first, span(id).second) }
    private val reserved2: (Int) -> Int = { 2 * step }
    private val reserved3: (Int) -> Int = { 3 * step }

    private fun apply(items: List<Item>, plan: GlanceReflow.Plan): List<Item> {
        val to = plan.moves.associateBy { it.id }
        return items.map { i -> to[i.id]?.let { i.copy(screen = it.toScreen, x = it.toX, y = it.toY) } ?: i }
    }

    private fun grow() = GlanceReflow.plan(before, cols, rows, reserved2, reserved3, allowShift = true, firstNewScreen = 2, step = step)

    @Test fun build332PlanMatchesTheLog() {
        val plan = grow()
        assertTrue(plan.reason, plan.ok)
        assertEquals(26, plan.moved)
        assertEquals(listOf(2), plan.newScreens)
        val to = plan.moves.associateBy { it.id }
        for (m in logged) {
            val mv = to.getValue(m[0])
            assertEquals("item ${m[0]}", Triple(m[4], m[5], m[6]), Triple(mv.toScreen, mv.toX, mv.toY))
        }
    }

    @Test fun build332ReflowAddsNoCollision() {
        val after = apply(before, grow())
        // The only overlap is the one Alex made (Fitbit 165 over Chrome 176), before and after
        assertEquals(setOf(165 to 176), GlanceReflow.overlappingPairs(before))
        assertEquals(GlanceReflow.overlappingPairs(before), GlanceReflow.overlappingPairs(after))
        // The fine grid keeps overlaps: the loader drops nothing, before or after
        assertTrue(GlanceReflow.loaderDrops(before, cols, rows, allowOverlap = true, reserved2).isEmpty())
        assertTrue(GlanceReflow.loaderDrops(after, cols, rows, allowOverlap = true, reserved3).isEmpty())
        // Without overlaps allowed both would be at risk, already before the reflow (not new)
        val strictBefore = GlanceReflow.loaderDrops(before, cols, rows, allowOverlap = false, reserved2)
        val strictAfter = GlanceReflow.loaderDrops(after, cols, rows, allowOverlap = false, reserved3)
        assertEquals(setOf(165, 176), strictBefore)
        assertTrue(strictBefore.containsAll(strictAfter))
        // Chrome stays on the first page, one row down, beside the widget as before
        assertEquals(Triple(0, 48, 96), after.first { it.id == 176 }.let { Triple(it.screen, it.x, it.y) })
    }

    @Test fun loaderDropsFindsOffGridAndGlanceRows() {
        val items = listOf(Item(1, 0, 0, 160, 24, 24), Item(2, 0, 0, 24, 24, 24), Item(3, 0, 48, 48, 24, 24))
        assertEquals(setOf(1), GlanceReflow.loaderDrops(items, cols, rows, allowOverlap = true, reserved2))
        assertEquals(setOf(1, 2), GlanceReflow.loaderDrops(items, cols, rows, allowOverlap = false, reserved2))
    }

    @Test fun plainShrinkLeavesTwelveDisplaced() {
        // Why setting the size straight back must be Undo: a second reflow shifts pages back up
        // but doesn't bring carried items home (this is what build 332 did)
        val after = apply(before, grow())
        val shrink = GlanceReflow.plan(after, cols, rows, reserved3, reserved2, allowShift = true, firstNewScreen = 3, step = step)
        assertTrue(shrink.reason, shrink.ok)
        val out = apply(after, shrink).associateBy { it.id }
        val displaced = before.count { b -> out.getValue(b.id).let { it.screen != b.screen || it.x != b.x || it.y != b.y } }
        assertEquals(12, displaced)
    }

    @Test fun undoPutsAll26BackExactly() {
        val after = apply(before, grow())
        val moves = logged.map { GlanceReflow.UndoMove(it[0], it[1], it[2], it[3], it[4], it[5], it[6]) }
        val undo = GlanceReflow.undoPlan(after, moves, cols, rows, reserved2, firstNewScreen = 3, step = step)
        assertTrue(undo.reason, undo.ok)
        assertEquals(26, undo.moved)
        assertTrue(undo.moves.all { it.why == GlanceReflow.WHY_UNDO })
        val out = apply(after, undo).sortedBy { it.id }
        assertEquals(before.sortedBy { it.id }, out)
    }

    @Test fun undoKeepsTheUsersOwnMovesAndNeverStacks() {
        val after = apply(before, grow())
        val moves = logged.map { GlanceReflow.UndoMove(it[0], it[1], it[2], it[3], it[4], it[5], it[6]) }
        // Since the resize the user moved 43 into 6's old spot (page 0, 0,48)
        val moved = after.map { if (it.id == 43) it.copy(screen = 0, x = 0, y = 48) else it }
        val undo = GlanceReflow.undoPlan(moved, moves, cols, rows, reserved2, firstNewScreen = 3, step = step)
        assertTrue(undo.reason, undo.ok)
        assertTrue(undo.moves.none { it.id == 43 }) // the user's move stays
        val out = apply(moved, undo)
        assertTrue((GlanceReflow.overlappingPairs(out) - GlanceReflow.overlappingPairs(before)).isEmpty())
        val six = out.first { it.id == 6 }
        assertFalse("6 isn't stacked on 43", six.screen == 0 && six.x == 0 && six.y == 48)
        assertEquals(0, six.x % step)
        assertEquals(0, six.y % step)
        assertTrue(GlanceReflow.loaderDrops(out, cols, rows, allowOverlap = true, reserved2).isEmpty())
    }

    @Test fun offerWaitsForHomeThenShows() {
        val away = GlanceUndoOffer.Home(started = false, resumed = false, focused = false, loading = false)
        val behind = GlanceUndoOffer.Home(started = true, resumed = false, focused = false, loading = false)
        val unfocused = GlanceUndoOffer.Home(started = true, resumed = true, focused = false, loading = false)
        val loading = GlanceUndoOffer.Home(started = true, resumed = true, focused = true, loading = true)
        val front = GlanceUndoOffer.Home(started = true, resumed = true, focused = true, loading = false)
        assertTrue(GlanceUndoOffer.decide(1_000, true, 0, away) is GlanceUndoOffer.Decision.Wait)
        assertTrue(GlanceUndoOffer.decide(1_000, true, 0, behind) is GlanceUndoOffer.Decision.Wait)
        assertTrue(GlanceUndoOffer.decide(1_000, true, 0, loading) is GlanceUndoOffer.Decision.Wait)
        val d = GlanceUndoOffer.decide(1_000, true, 0, unfocused)
        assertTrue(d is GlanceUndoOffer.Decision.Wait && d.retrySoon)
        assertTrue(GlanceUndoOffer.decide(1_000, true, 0, front) is GlanceUndoOffer.Decision.Show)
        // Still offered minutes later (Settings open, back home later)
        assertTrue(GlanceUndoOffer.decide(5 * 60_000L, true, 0, front) is GlanceUndoOffer.Decision.Show)
        assertTrue(GlanceUndoOffer.decide(GlanceUndoOffer.VALID_MS + 1, true, 0, front) is GlanceUndoOffer.Decision.Drop)
        assertTrue(GlanceUndoOffer.decide(1_000, false, 0, front) is GlanceUndoOffer.Decision.Drop)
        assertTrue(GlanceUndoOffer.decide(1_000, true, GlanceUndoOffer.MAX_SHOWS, front) is GlanceUndoOffer.Decision.Drop)
    }

    @Test fun offerComesBackWhenHardlySeen() {
        assertTrue(GlanceUndoOffer.reofferAfter(seenMs = 200, shows = 1, ageMs = 2_000))
        assertFalse(GlanceUndoOffer.reofferAfter(seenMs = 5_000, shows = 1, ageMs = 8_000))
        assertFalse(GlanceUndoOffer.reofferAfter(seenMs = 200, shows = GlanceUndoOffer.MAX_SHOWS, ageMs = 2_000))
        assertFalse(GlanceUndoOffer.reofferAfter(seenMs = 200, shows = 1, ageMs = GlanceUndoOffer.VALID_MS + 1))
    }
}
