package app.lawnchair.origamitests

import app.lawnchair.blur.ReplyCloser
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Live wallpaper glass crash (build 278, 30 Dec 2026, "This HardwareBuffer has been closed and
 * cannot be written to a parcel"): the capture service closes each frame only on the binder
 * thread that returned it, after its reply is written, so an overlapping call can never close a
 * frame still waiting to be sent.
 */
class ReplyCloserTest {

    private class Buffer : AutoCloseable {
        var closes = 0
        val isClosed get() = closes > 0
        override fun close() {
            closes++
        }
    }

    @Test fun heldUntilReplyThenClosedOnce() {
        val closer = ReplyCloser<Buffer>()
        val frame = Buffer()
        assertSame(frame, closer.hold(frame))
        assertTrue(closer.isHolding)
        assertFalse(frame.isClosed) // still open while the stub writes the reply
        closer.closeHeld()
        assertEquals(1, frame.closes)
        closer.closeHeld() // the next transaction on this thread: nothing left to close
        assertEquals(1, frame.closes)
        assertFalse(closer.isHolding)
        println("tests: reply closer hold/close 5 cases")
    }

    @Test fun anOverlappingCallNeverClosesAnotherThreadsFrame() {
        val closer = ReplyCloser<Buffer>()
        val first = Buffer()
        val second = Buffer()
        val firstReturned = CountDownLatch(1)
        val secondDone = CountDownLatch(1)
        var firstOpenWhenWritten = false
        val a = Thread {
            closer.hold(first)
            firstReturned.countDown()
            // The other binder thread runs a whole call before this reply is written.
            secondDone.await(5, TimeUnit.SECONDS)
            firstOpenWhenWritten = !first.isClosed
            closer.closeHeld()
        }
        val b = Thread {
            firstReturned.await(5, TimeUnit.SECONDS)
            closer.hold(second)
            closer.closeHeld()
            secondDone.countDown()
        }
        a.start()
        b.start()
        a.join(5000)
        b.join(5000)
        assertTrue(firstOpenWhenWritten)
        assertEquals(1, first.closes)
        assertEquals(1, second.closes)
        println("tests: reply closer overlapping binder threads 3 cases")
    }

    @Test fun unsentFrameOnSameThreadIsClosedByTheNextHold() {
        val closer = ReplyCloser<Buffer>()
        val lost = Buffer()
        val next = Buffer()
        closer.hold(lost) // reply never written (transaction failed before closeHeld)
        closer.hold(next)
        assertEquals(1, lost.closes)
        assertFalse(next.isClosed)
        closer.hold(null) // a null frame holds nothing and frees the previous one
        assertEquals(1, next.closes)
        assertFalse(closer.isHolding)
        println("tests: reply closer leftovers 4 cases")
    }

    @Test fun closeThatThrowsIsSwallowed() {
        val closer = ReplyCloser<AutoCloseable>()
        closer.hold(AutoCloseable { throw IllegalStateException("already closed") })
        closer.closeHeld()
        assertFalse(closer.isHolding)
        println("tests: reply closer throwing close 1 case")
    }
}
