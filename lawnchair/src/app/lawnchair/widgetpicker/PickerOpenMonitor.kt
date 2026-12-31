package app.lawnchair.widgetpicker

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.View
import app.lawnchair.foldmotion.UnfoldFrameTiming

/**
 * Origami: the widget picker's open, on the main thread.
 *
 * - While the sheet slides up, widget previews wait ([PreviewQueue]): a layout preview is a
 *   RemoteViews inflated on the main thread, and eight of them in the first frames made the
 *   open stutter (build 292 video, 23:14: frames 100-150 ms apart during the slide-up;
 *   "Choreographer: Skipped 30 frames" 600 ms after the sheet was attached). The cells, their
 *   labels and their empty, correctly sized preview boxes are drawn at once; the previews go
 *   in two per frame once the sheet is up.
 * - One FoldWidget line per open: "picker open: first frame N ms, list ready N ms, previews N/N
 *   in N ms, ... frames: <janky frames>" ([PickerOpenTimeline], [UnfoldFrameTiming]).
 */
object PickerOpenMonitor {
    private const val TAG = "FoldWidget"

    /** The open animation's end can be missed (cancelled, no animation): let go after this. */
    private const val MAX_HOLD_MS = 900L

    /** The line is written when the previews are in, or after this. */
    private const val MAX_WATCH_MS = 2_500L

    private val queue = PreviewQueue(perFrame = 2)
    private val handler = Handler(Looper.getMainLooper())

    private var timeline: PickerOpenTimeline? = null
    private var frames: UnfoldFrameTiming? = null
    private var lastFrameNanos = 0L
    private var openedAtMs = 0L
    private var watching = false
    private var source = "?"
    private var draining = false

    private val releaseRunnable = Runnable { release("timeout") }
    private val finishRunnable = Runnable { finish("timeout") }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!watching) return
            if (lastFrameNanos != 0L) {
                frames?.addInterval((frameTimeNanos - lastFrameNanos) / 1_000_000f)
            } else {
                timeline?.onFirstFrame(SystemClock.uptimeMillis())
            }
            lastFrameNanos = frameTimeNanos
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private val drainCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (queue.holding) {
                draining = false
                return
            }
            if (queue.drainFrame()) {
                Choreographer.getInstance().postFrameCallback(this)
            } else {
                draining = false
            }
        }
    }

    /** The picker is about to open (before its first frame); [sheet] gives the refresh rate. */
    @JvmStatic
    fun onOpenStart(sheet: View, widgetsFrom: String) {
        reset()
        openedAtMs = SystemClock.uptimeMillis()
        timeline = PickerOpenTimeline(openedAtMs)
        val hz = sheet.display?.refreshRate ?: 120f
        frames = UnfoldFrameTiming(if (hz > 1f) 1000f / hz else 8.33f)
        source = widgetsFrom
        watching = true
        queue.hold()
        Choreographer.getInstance().postFrameCallback(frameCallback)
        handler.postDelayed(releaseRunnable, MAX_HOLD_MS)
        handler.postDelayed(finishRunnable, MAX_WATCH_MS)
    }

    /** The open animation ended (or was cancelled): the held previews go in. */
    @JvmStatic
    fun onOpenAnimationEnd() {
        release("open animation ended")
    }

    /** The picker closed: anything still held is dropped with its cells. */
    @JvmStatic
    fun onClosed() {
        if (watching) finish("closed")
        reset()
    }

    /** What the picker's list area shows now (list, loading or empty). */
    @JvmStatic
    fun onListState(state: PickerListState) {
        timeline?.onList(SystemClock.uptimeMillis(), state)
    }

    /** A cell asked for its preview while the picker opens. */
    @JvmStatic
    fun onPreviewRequested() {
        if (watching) timeline?.onPreviewRequested()
    }

    /**
     * A preview is ready to go into its cell: runs [apply] now, or after the open animation.
     * Returns whether it ran now.
     */
    @JvmStatic
    fun submitPreview(apply: Runnable): Boolean = queue.submit(apply)

    /** The cell was recycled before its held preview went in. */
    @JvmStatic
    fun cancelPreview(apply: Runnable) = queue.cancel(apply)

    /** A preview was put in its cell. */
    @JvmStatic
    fun onPreviewShown() {
        val t = timeline ?: return
        if (!watching) return
        t.onPreviewShown(SystemClock.uptimeMillis())
        if (!queue.holding && queue.size == 0 && t.previewsShown >= t.previewsTotal) {
            // One more frame so the last preview's own frame is counted
            handler.post { finish("previews in") }
        }
    }

    private fun release(reason: String) {
        handler.removeCallbacks(releaseRunnable)
        if (!queue.holding) return
        queue.release()
        if (queue.size > 0 && !draining) {
            draining = true
            Choreographer.getInstance().postFrameCallback(drainCallback)
        }
        if (reason == "timeout") Log.d(TAG, "picker open: previews let go after $MAX_HOLD_MS ms (no animation end)")
    }

    private fun finish(why: String) {
        if (!watching) return
        watching = false
        handler.removeCallbacks(finishRunnable)
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        val t = timeline ?: return
        val f = frames
        Log.i(TAG, t.line(f?.summary() ?: "-", queue.deferredTotal, source) + " ($why)")
    }

    private fun reset() {
        handler.removeCallbacks(releaseRunnable)
        handler.removeCallbacks(finishRunnable)
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        Choreographer.getInstance().removeFrameCallback(drainCallback)
        draining = false
        watching = false
        lastFrameNanos = 0L
        queue.clear()
        timeline = null
        frames = null
    }
}
