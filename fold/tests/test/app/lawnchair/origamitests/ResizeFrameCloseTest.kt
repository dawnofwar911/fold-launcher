package app.lawnchair.origamitests

import app.lawnchair.debug.CrashTrim
import app.lawnchair.foldmotion.ResizeFrameClose
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The widget resize frame closes once ([ResizeFrameClose]). 1 Jan 2027 19:38 (Alex, builds 520 and
 * 523, either screen): resizing a widget again crashed home with a StackOverflowError, because the
 * frame's removal hid its window and that closed (and removed) it again, without end.
 */
class ResizeFrameCloseTest {

    /** A stand-in for the frame: handleClose removes it, and the removal hides its window. */
    private class Frame {
        val gate = ResizeFrameClose()
        var open = true
        var attached = true
        var removals = 0
        var depth = 0

        fun foldClose() {
            if (!gate.shouldAutoClose(open)) return
            close()
        }

        fun close() { handleClose(); open = false }

        fun handleClose() {
            if (!gate.begin()) return
            try {
                open = false
                depth++
                check(depth < 50) { "closed itself again and again" }
                removals++
                onWindowVisibilityChanged(visible = false) // what removeView does, still attached
                attached = false
            } finally {
                gate.end()
            }
        }

        fun onWindowVisibilityChanged(visible: Boolean) {
            if (gate.closeOnWindowHidden(visible, open, attached)) foldClose()
        }
    }

    @Test fun touchOutsideClosesOnceAndRemovesOnce() {
        val f = Frame()
        f.foldClose()
        assertFalse(f.open)
        assertEquals(1, f.removals)
        assertFalse(f.gate.closing)
    }

    @Test fun stockCloseAllAlsoClosesOnce() {
        val f = Frame()
        f.close()
        assertEquals(1, f.removals)
    }

    @Test fun aNestedCloseIsIgnoredAndCounted() {
        val gate = ResizeFrameClose()
        assertTrue(gate.begin())
        assertFalse(gate.begin())
        assertEquals(1, gate.ignored)
        gate.end()
        assertTrue(gate.begin()) // a later, separate close still runs
        gate.end()
    }

    @Test fun hidingHomeClosesAnOpenAttachedFrame() {
        val gate = ResizeFrameClose()
        assertTrue(gate.closeOnWindowHidden(visible = false, open = true, attached = true))
        assertFalse(gate.closeOnWindowHidden(visible = true, open = true, attached = true))
        assertFalse(gate.closeOnWindowHidden(visible = false, open = false, attached = true))
        assertFalse(gate.closeOnWindowHidden(visible = false, open = true, attached = false))
        gate.begin()
        assertFalse(gate.closeOnWindowHidden(visible = false, open = true, attached = true))
        assertFalse(gate.shouldAutoClose(open = true))
        gate.end()
        assertTrue(gate.shouldAutoClose(open = true))
    }

    @Test fun aSecondResizeAfterTheFirstClosedWorks() {
        // The exact repro: resize, frame closes, resize again (a new frame), touch outside.
        val first = Frame(); first.foldClose()
        val second = Frame(); second.foldClose()
        assertEquals(1, first.removals)
        assertEquals(1, second.removals)
    }

    @Test fun aRunawayTraceKeepsItsHeadAndTail() {
        val trace = (listOf("java.lang.StackOverflowError") + (1..9000).map { "\tat Frame.f$it" }).joinToString("\n")
        val out = CrashTrim.trimTrace(trace).split('\n')
        assertEquals(CrashTrim.HEAD + CrashTrim.TAIL + 1, out.size)
        assertEquals("java.lang.StackOverflowError", out.first())
        assertTrue(out[CrashTrim.HEAD].contains("lines left out"))
        assertEquals("\tat Frame.f9000", out.last())
        assertEquals("short\ntrace", CrashTrim.trimTrace("short\ntrace"))
    }

    @Test fun theLogKeepsAtMostALimitOfAndroidRuntimeLinesInARow() {
        val limiter = CrashTrim.RuntimeRunLimiter(max = 3)
        val written = mutableListOf<String>()
        (1..10).forEach { written += limiter.accept("01-01 19:38:56.9 1 1 E AndroidRuntime: \tat f$it") }
        written += limiter.accept("01-01 19:38:57.7 2 2 D FoldHome: home load")
        assertEquals(5, written.size)
        assertTrue(written[3].contains("7 AndroidRuntime lines left out"))
        assertTrue(written[4].contains("FoldHome"))
        assertEquals(listOf("x E AndroidRuntime: at g"), limiter.accept("x E AndroidRuntime: at g"))
    }
}
