package app.lawnchair.origamitests

import app.lawnchair.foldmotion.UnfoldBind
import app.lawnchair.foldmotion.UnfoldContent
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Home's reload around an unfold ([UnfoldBind]) and what widgets and the Glance really draw
 * ([UnfoldContent]). Alex, build 273: "still a bit of pop in and redraw of widgets at the end";
 * the 19:22 log had a bind at t=0.79 snapping the run to rest (89 px) and the Glance slot (an
 * empty View the width of the page) counted as overlapping the row below at t=0.
 */
class UnfoldBindTest {

    @Test fun aReloadAfterTheLastBindIsPendingUntilItsBindOrItGoesStale() {
        // 19:22:01.924 reload asked, bind at 02.943 (1019 ms later)
        assertTrue(UnfoldBind.reloadPending(requestedAt = 1924, boundAt = 0, now = 2300))
        assertFalse(UnfoldBind.reloadPending(requestedAt = 1924, boundAt = 2943, now = 2950))
        // No reload asked
        assertFalse(UnfoldBind.reloadPending(requestedAt = 0, boundAt = 0, now = 2300))
        // Asked long ago and never bound (no callbacks): not waited for
        assertFalse(UnfoldBind.reloadPending(1924, 0, 1924 + UnfoldBind.RELOAD_FRESH_MS + 1))
    }

    @Test fun theRunWaitsForAPendingReloadOnlySoLong() {
        assertTrue(UnfoldBind.keepWaiting(pending = true, waitingSince = 0, now = 2300))
        assertTrue(UnfoldBind.keepWaiting(true, 2300, 2300 + UnfoldBind.RELOAD_WAIT_MAX_MS - 1))
        assertFalse(UnfoldBind.keepWaiting(true, 2300, 2300 + UnfoldBind.RELOAD_WAIT_MAX_MS))
        assertFalse(UnfoldBind.keepWaiting(pending = false, waitingSince = 0, now = 2300))
        // The 19:22:02 run: ready at 02.297, bind at 02.943, 646 ms: inside the wait
        assertTrue(UnfoldBind.keepWaiting(true, 2297, 2942))
    }

    @Test fun widgetsSettleBrieflyAfterABindOfThisUnfold() {
        assertTrue(UnfoldBind.widgetsSettling(boundAt = 2943, unfoldSeenAt = 1906, now = 2950))
        assertFalse(UnfoldBind.widgetsSettling(2943, 1906, 2943 + UnfoldBind.WIDGET_SETTLE_MS))
        // A bind from before this unfold doesn't hold it
        assertFalse(UnfoldBind.widgetsSettling(boundAt = 1500, unfoldSeenAt = 1906, now = 1910))
        assertFalse(UnfoldBind.widgetsSettling(boundAt = 0, unfoldSeenAt = 0, now = 10))
    }

    @Test fun aContinuedRunPicksUpAtTheSameProgressAndEndsAtRest() {
        assertEquals(0.7893f, UnfoldBind.continuedT(0.7893f, 0f), 1e-6f)
        assertEquals(1f, UnfoldBind.continuedT(0.7893f, 1f), 1e-6f)
        assertEquals(0.5f + 0.5f * 0.5f, UnfoldBind.continuedT(0.5f, 0.5f), 1e-6f)
        // Monotonic, never past 1
        var last = 0f
        for (i in 0..100) {
            val t = UnfoldBind.continuedT(0.3f, i / 100f)
            assertTrue(t >= last)
            assertTrue(t <= 1f)
            last = t
        }
        // The clock covers only what is left (the same speed as the original run)
        assertEquals(158L, UnfoldBind.remainingMs(750, 0.7893f))
        assertEquals(750L, UnfoldBind.remainingMs(750, 0f))
        assertEquals(1L, UnfoldBind.remainingMs(750, 1f))
    }

    @Test fun anInnerSizeLayoutRightAfterFoldingIsNotAnUnfold() {
        // 19:21:57.003 cover in front, 57.029 "unfold seen (first inner layout)"
        assertTrue(UnfoldBind.isFoldInProgress(physicalIsCover = true, coverSince = 57003, now = 57029))
        assertTrue(UnfoldBind.isFoldInProgress(true, 47602, 48723))
        // The display already says inner, or it can't be read: an unfold as before
        assertFalse(UnfoldBind.isFoldInProgress(false, 57003, 57029))
        assertFalse(UnfoldBind.isFoldInProgress(null, 57003, 57029))
        // Long after folding the display reading may lag the layout: an unfold as before
        assertFalse(UnfoldBind.isFoldInProgress(true, 57003, 57003 + UnfoldBind.FOLD_SETTLE_MS + 1))
    }

    @Test fun theBindIsPlacedOnTheUnfoldsTimelineForTheLog() {
        assertEquals(
            "+1037 ms after unfold seen, during the run at t=0.79 (638 ms in)",
            UnfoldBind.phase(at = 2943, unfoldSeenAt = 1906, posedAt = 2063, runStartAt = 2305, runT = 0.7893f, runEndAt = 0),
        )
        assertEquals(
            "+1833 ms after unfold seen, 574 ms after the run ended",
            UnfoldBind.phase(52952, 51119, 51354, 51616, null, 52378),
        )
        assertEquals("+500 ms after unfold seen, while posed (100 ms)", UnfoldBind.phase(1500, 1000, 1400, 0, null, 0))
        assertEquals("before the pose", UnfoldBind.phase(1500, 0, 0, 0, null, 0))
    }

    @Test fun aWidgetsContentIsWhatItsViewsDraw() {
        // A 2x2 widget host 400x400 whose RemoteViews root (no background) holds a card with a
        // background inset 24 px: the card is the content, not the cell
        val card = UnfoldContent.Node(24f, 24f, 376f, 376f, drawsItself = true, children = listOf(UnfoldContent.Node(0f, 0f, 10f, 10f)))
        val root = UnfoldContent.Node(0f, 0f, 400f, 400f, children = listOf(card))
        val host = UnfoldContent.Node(0f, 0f, 400f, 400f, children = listOf(root))
        assertArrayEquals(floatArrayOf(24f, 24f, 376f, 376f), UnfoldContent.drawnBounds(host), 1e-4f)
        // Text lines without backgrounds: their union
        val lines = UnfoldContent.Node(
            0f, 0f, 1107f, 512f,
            children = listOf(
                UnfoldContent.Node(40f, 30f, 600f, 150f),
                UnfoldContent.Node(40f, 160f, 900f, 230f),
                UnfoldContent.Node(40f, 240f, 500f, 300f, visible = false),
            ),
        )
        assertArrayEquals(floatArrayOf(40f, 30f, 900f, 230f), UnfoldContent.drawnBounds(lines), 1e-4f)
    }

    @Test fun anEmptySlotOrAViewThatDrawsItselfHasNoInnerContent() {
        // The Glance slot: an empty View (no children); the caller looks at the Glance instead
        assertNull(UnfoldContent.drawnBounds(UnfoldContent.Node(0f, 0f, 1107f, 512f)))
        // A group with a background is drawn whole
        assertNull(UnfoldContent.drawnBounds(UnfoldContent.Node(0f, 0f, 100f, 100f, drawsItself = true, children = listOf(UnfoldContent.Node(1f, 1f, 2f, 2f)))))
        // Children outside are clipped to the view
        val out = UnfoldContent.Node(0f, 0f, 100f, 100f, children = listOf(UnfoldContent.Node(-20f, 50f, 140f, 120f)))
        assertArrayEquals(floatArrayOf(0f, 50f, 100f, 100f), UnfoldContent.drawnBounds(out), 1e-4f)
        // Nothing visible
        val hidden = UnfoldContent.Node(0f, 0f, 100f, 100f, children = listOf(UnfoldContent.Node(0f, 0f, 50f, 50f, visible = false)))
        assertNull(UnfoldContent.drawnBounds(hidden))
    }

    @Test fun deepGroupsStopAtTheDepthLimit() {
        var n = UnfoldContent.Node(10f, 10f, 20f, 20f)
        repeat(UnfoldContent.MAX_DEPTH + 2) { n = UnfoldContent.Node(1f, 1f, 50f, 50f, children = listOf(n)) }
        val top = UnfoldContent.Node(0f, 0f, 60f, 60f, children = listOf(n))
        val b = UnfoldContent.drawnBounds(top)!!
        // Taken whole at the limit: a box inside the view, not the deepest leaf
        assertTrue(b[0] >= 0f && b[2] <= 60f && b[2] > b[0])
    }

    @Test fun theGlanceContentMapsOntoItsSlotByProportion() {
        assertArrayEquals(
            floatArrayOf(20f, 15f, 450f, 115f),
            UnfoldContent.scaled(floatArrayOf(40f, 30f, 900f, 230f), 1107f * 2, 512f * 2, 1107f, 512f),
            1e-3f,
        )
    }
}
