package app.lawnchair.origamitests

import android.content.ComponentName
import android.os.Looper
import app.lawnchair.foldmotion.WidgetContent
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Widget content kept and asked for again ([WidgetContent]). 1 Jan 2027 11:19 (Alex, nightly 479):
 * the Health widget went blank after "provider changed" was applied on the widget host's thread
 * (CalledFromWrongThreadException) and the views update after it was lost.
 */
@RunWith(OrigamiRobolectricRunner::class)
@Config(sdk = [36])
class WidgetContentTest {

    @Test fun onTheMainThreadNothingIsPostedAndTheCallerGoesOn() {
        var ran = false
        assertFalse(WidgetContent.postIfOffMain { ran = true })
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(ran)
    }

    @Test fun updatesFromTheHostThreadRunOnTheMainThreadInTheOrderTheyCame() {
        // startListening's batch: provider changed (clears the view) then the new views
        val ran = Collections.synchronizedList(ArrayList<String>())
        val posted = BooleanArray(2)
        val done = CountDownLatch(1)
        val main = Looper.getMainLooper().thread
        Thread({
            posted[0] = WidgetContent.postIfOffMain {
                ran += "provider changed on " + (if (Thread.currentThread() == main) "main" else "other")
            }
            posted[1] = WidgetContent.postIfOffMain {
                ran += "views on " + (if (Thread.currentThread() == main) "main" else "other")
            }
            done.countDown()
        }, "UiThreadHelper").start()
        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertTrue(posted[0] && posted[1])
        assertTrue(ran.isEmpty())
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("provider changed on main", "views on main"), ran.toList())
    }

    @Test fun aThrowWhileApplyingAnUpdateStillMeansTheHostListens() {
        // The 11:19:45.966 case: the view's requestLayout refused the host thread
        val wrongThread = object : RuntimeException("Only the original thread that created a view hierarchy can touch its views.") {}
        wrongThread.stackTrace = arrayOf(
            StackTraceElement("android.view.ViewRootImpl", "requestLayout", "ViewRootImpl.java", 3614),
            StackTraceElement("android.appwidget.AppWidgetHostView", "applyContent", "AppWidgetHostView.java", 776),
            StackTraceElement("android.appwidget.AppWidgetHost", "startListening", "AppWidgetHost.java", 296),
        )
        assertTrue(WidgetContent.failedWhileApplying(wrongThread))
        assertTrue(WidgetContent.failedWhileApplying(RuntimeException(wrongThread)))
    }

    @Test fun aFailedSystemCallIsNotListening() {
        val binder = RuntimeException("DeadObjectException")
        binder.stackTrace = arrayOf(
            StackTraceElement("android.os.BinderProxy", "transact", "BinderProxy.java", 1),
            StackTraceElement("android.appwidget.AppWidgetHost", "startListening", "AppWidgetHost.java", 280),
        )
        assertFalse(WidgetContent.failedWhileApplying(binder))
        assertFalse(WidgetContent.failedWhileApplying(null))
    }

    @Test fun eachWidgetIsAskedAgainAtMostEvery30Seconds() {
        val l = WidgetContent.RefetchLimiter()
        assertTrue(l.tryAsk(139, now = 1_000))
        assertFalse(l.tryAsk(139, now = 20_000))
        assertTrue(l.tryAsk(135, now = 20_000))
        assertTrue(l.tryAsk(139, now = 31_000))
    }

    @Test fun theLogLineNamesTheWidgetAndItsState() {
        val name = WidgetContent.name(139, ComponentName("com.fitbit.FitbitMobile", "com.fitbit.FitbitMobile.widget.Provider"))
        assertEquals(
            "widget content: id 139 com.fitbit.FitbitMobile/.widget.Provider: no content, on home; content applied again",
            WidgetContent.line(name, "no content, on home; " + WidgetContent.Refetch.GOT_CONTENT.label),
        )
        assertEquals("id 7 (no provider)", WidgetContent.name(7, null))
    }

    @Test fun aTouchOnAResizeHandleKeepsTheFrameAnywhereElseClosesIt() {
        // frame 300 x 500 px, 48 px touch targets, resizable both ways
        fun on(x: Int, y: Int, h: Boolean = true, v: Boolean = true) =
            WidgetContent.onResizeHandle(x, y, 300, 500, 48, 0, 0, h, v)
        assertTrue(on(10, 250)) // left handle
        assertTrue(on(290, 250)) // right
        assertTrue(on(150, 10)) // top
        assertTrue(on(150, 490)) // bottom
        assertFalse(on(150, 250)) // the widget's middle
        assertFalse(on(-5, 250)) // outside the frame
        assertFalse(on(400, 900))
        assertFalse(on(10, 250, h = false)) // not resizable sideways
        assertFalse(on(150, 10, v = false))
    }

    @Test fun twoViewsOfOneWidgetAreTheSameWidgetAndTheLiveOneIsKept() {
        // 11:44 recording: the Health widget's stale loading view behind its live view, one cell
        val stale = app.lawnchair.foldmotion.WidgetDuplicates.Key(itemId = 42, appWidgetId = 139)
        val live = app.lawnchair.foldmotion.WidgetDuplicates.Key(itemId = 42, appWidgetId = 139)
        val untaggedCopy = app.lawnchair.foldmotion.WidgetDuplicates.Key(itemId = -1, appWidgetId = 139)
        val other = app.lawnchair.foldmotion.WidgetDuplicates.Key(itemId = 43, appWidgetId = 135)
        assertTrue(app.lawnchair.foldmotion.WidgetDuplicates.sameWidget(stale, live))
        assertTrue(app.lawnchair.foldmotion.WidgetDuplicates.sameWidget(untaggedCopy, live))
        assertFalse(app.lawnchair.foldmotion.WidgetDuplicates.sameWidget(other, live))
        // keep the one the host updates, else the one with content, else the newest
        assertEquals(0, app.lawnchair.foldmotion.WidgetDuplicates.survivor(listOf(true, false), listOf(false, true)))
        assertEquals(1, app.lawnchair.foldmotion.WidgetDuplicates.survivor(listOf(false, false), listOf(false, true)))
        assertEquals(2, app.lawnchair.foldmotion.WidgetDuplicates.survivor(listOf(false, false, false), listOf(false, false, false)))
        assertEquals(null, app.lawnchair.foldmotion.WidgetDuplicates.keyOf(null, 0))
        assertEquals(untaggedCopy, app.lawnchair.foldmotion.WidgetDuplicates.keyOf(null, 139))
    }
}
