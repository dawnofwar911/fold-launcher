package app.lawnchair.origamitests

import app.lawnchair.foldmotion.FoldBindTiming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The fold timing baseline (separate-layouts plan, M0; `FoldBindTiming`): one "fold timing:" line
 * per fold with the configuration change's main-thread steps, when the bind started, bound the
 * first pages and every page, and the first frame after it, all from the fold.
 */
class FoldBindTimingTest {

    private fun relayout(): FoldBindTiming = FoldBindTiming("relayout", 1000L, 1000f / 120f).apply {
        screen = "inner"
        cause = "configuration change, now on the inner screen"
        decision = "home bound again from memory"
        mark("profile", 1003L)
        mark("listeners", 1005L)
        mark("ui", 1020L)
        onStartBinding(1022L)
        onFirstPageBound(1030L, 22, true)
        mark("bind call", 1034L)
        onAllPagesBound(1210L)
        frames.addInterval(8.3f)
        frames.addInterval(25f)
        onFirstFrame(1226L)
    }

    @Test fun oneLineWithEveryStep() {
        val t = relayout()
        assertTrue(t.complete)
        assertEquals(34L, t.handlerMs)
        val line = t.line()
        assertTrue(line, line.startsWith("fold timing: relayout to inner (home bound again from memory): config change 34 ms on the main thread [profile 3, listeners 2, ui 15, bind call 14]"))
        assertTrue(line, line.contains("bind start +22, first page +30 (22 items, sync), all pages +210, first frame +226 ms (bind to frame 204 ms)"))
        assertTrue(line, line.contains("frames: 2 frames"))
        assertTrue(line, line.contains("janky 1"))
        assertTrue(line, line.endsWith("cause: configuration change, now on the inner screen"))
        assertFalse(line, line.contains('\n'))
    }

    @Test fun noFrameBeforeTheLastBind() {
        val t = FoldBindTiming("relayout", 0L, 8.3f)
        t.onStartBinding(5L)
        t.onFirstFrame(6L)
        assertFalse(t.complete)
        t.onAllPagesBound(50L)
        assertTrue(t.waitsForFrame)
        t.onFirstFrame(60L)
        assertTrue(t.complete)
        assertFalse(t.waitsForFrame)
    }

    @Test fun aBindThatStartsAgainRestartsTheBindSteps() {
        val t = FoldBindTiming("relayout", 0L, 8.3f)
        t.onStartBinding(5L)
        t.onFirstPageBound(9L, 10, true)
        t.onStartBinding(300L)
        assertTrue(t.line(), t.line().contains("bind start +300, first page -"))
    }

    @Test fun rebuildAndIncomplete() {
        val t = FoldBindTiming("rebuild", 0L, 8.3f)
        t.screen = "cover"
        t.onLauncherCreated(120L)
        t.onStartBinding(-1L)
        val line = t.line("incomplete: no first frame after the bind within 10000 ms")
        assertTrue(line, line.startsWith("fold timing: rebuild to cover: launcher created +120, bind start -"))
        assertTrue(line, line.endsWith("; incomplete: no first frame after the bind within 10000 ms"))
    }
}
