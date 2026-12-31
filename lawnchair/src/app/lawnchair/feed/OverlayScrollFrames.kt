/*
 * Copyright (C) 2026 dawnofwar911
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.feed

import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.FrameMetrics
import android.view.View
import android.view.Window
import app.lawnchair.foldmotion.UnfoldFrameTiming
import app.lawnchair.foldmotion.UnfoldRenderTiming
import com.android.launcher3.Launcher
import java.util.Locale

/**
 * Origami: keeps home at the full refresh rate while the -1 overlay (Enhanced Feed) slides, and
 * logs how each slide rendered.
 *
 * During an overlay slide the touches belong to the feed's window, and home only moves its drag
 * layer (translation and alpha, DragLayer.onOverlayScrollChanged). Android 15+ picks each
 * window's refresh rate from the views that draw in a frame; with no touch on home and only
 * small glass surfaces redrawing, the Fold8 ran home at 30 to 60 Hz with dropped frames while
 * the feed ran at 120: closing the feed showed the bare wallpaper for up to 110 ms, then the
 * icons faded in in 3 to 6 visible steps (screen recording, 30 Dec 2026). As FoldMotion does for
 * the unfold, the drag layer, the workspace, the dock and the root ask for the high category
 * while the slide runs, and the drag layer is redrawn each frame so that vote is cast.
 *
 * Main thread only.
 */
class OverlayScrollFrames(private val launcher: Launcher) {
    private val handler = Handler(Looper.getMainLooper())
    private val tracker = OverlayScrollTracker()
    private var probe: Probe? = null

    private val rateViews = ArrayList<View>()
    private var savedRates = FloatArray(0)

    private val restore = Runnable { restoreFrameRate() }
    private val stall = Runnable {
        if (tracker.abandon(SystemClock.uptimeMillis())) finish("stalled")
    }

    /** Every overlay progress, before home applies it. */
    fun onProgress(progress: Float) {
        val now = SystemClock.uptimeMillis()
        when (tracker.onProgress(progress, now)) {
            OverlayScrollTracker.Event.START -> {
                handler.removeCallbacks(restore)
                requestHighFrameRate()
                probe?.stop()
                probe = Probe.start(launcher.window, launcher.dragLayer)
                armStall()
            }
            OverlayScrollTracker.Event.UPDATE -> armStall()
            OverlayScrollTracker.Event.END -> finish("rest")
            OverlayScrollTracker.Event.NONE -> Unit
        }
    }

    fun release() {
        handler.removeCallbacks(stall)
        handler.removeCallbacks(restore)
        tracker.abandon(SystemClock.uptimeMillis())
        probe?.stop()
        probe = null
        restoreFrameRate()
    }

    private fun armStall() {
        handler.removeCallbacks(stall)
        handler.postDelayed(stall, STALL_MS)
    }

    private fun finish(reason: String) {
        handler.removeCallbacks(stall)
        // A few more frames at the high rate, so the frame at rest is drawn at it too.
        handler.removeCallbacks(restore)
        handler.postDelayed(restore, RESTORE_DELAY_MS)
        val p = probe
        probe = null
        val line = "overlay scroll (${tracker.summary()}, ended: $reason, frame rate high on ${rateViews.size} views)"
        if (p == null) Log.d(TAG, line) else p.stopAndLog(line)
    }

    private fun requestHighFrameRate() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
        if (rateViews.isNotEmpty()) return // still held from the last slide
        val views = LinkedHashSet<View>()
        runCatching { launcher.dragLayer }.getOrNull()?.let { views += it }
        runCatching { launcher.workspace }.getOrNull()?.let { views += it }
        runCatching { launcher.hotseat }.getOrNull()?.let { views += it }
        runCatching { launcher.window?.decorView }.getOrNull()?.let { views += it }
        val saved = FloatArray(views.size)
        var n = 0
        for (v in views) {
            try {
                val before = v.requestedFrameRate
                v.requestedFrameRate = View.REQUESTED_FRAME_RATE_CATEGORY_HIGH
                saved[n++] = before
                rateViews += v
            } catch (t: Throwable) {
                // left as it was
            }
        }
        savedRates = saved
    }

    private fun restoreFrameRate() {
        if (rateViews.isEmpty()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            for (i in rateViews.indices) runCatching { rateViews[i].requestedFrameRate = savedRates[i] }
        }
        rateViews.clear()
        savedRates = FloatArray(0)
    }

    /**
     * One slide's frames: home's UI-thread frame intervals (Choreographer) and its rendered
     * frames (FrameMetrics). Its frame callback also redraws the drag layer, whose vote for the
     * high category only counts in frames where it draws.
     */
    private class Probe(
        private val window: Window?,
        private val dragLayer: View?,
        private val refreshHz: Float,
    ) {
        private val vsyncMs = 1000f / refreshHz
        private val ui = UnfoldFrameTiming(vsyncMs)
        private val render = UnfoldRenderTiming(vsyncMs)
        private val startNanos = System.nanoTime()

        @Volatile private var stopNanos = Long.MAX_VALUE
        private var lastFrame = 0L
        private var active = true
        private var listening = false

        private val frameCallback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!active) return
                if (lastFrame != 0L) ui.addInterval((frameTimeNanos - lastFrame) / 1_000_000f)
                lastFrame = frameTimeNanos
                dragLayer?.invalidate()
                Choreographer.getInstance().postFrameCallback(this)
            }
        }

        // Runs on the metrics thread; every field it writes is only read there.
        private val metricsListener = Window.OnFrameMetricsAvailableListener { _, m, _ ->
            val vsync = m.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP)
            if (vsync < startNanos || vsync > stopNanos) return@OnFrameMetricsAvailableListener
            var deadline = Float.NaN
            var gpu = Float.NaN
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                deadline = m.getMetric(FrameMetrics.DEADLINE) / 1_000_000f
                gpu = m.getMetric(FrameMetrics.GPU_DURATION) / 1_000_000f
            }
            val uiMs = (
                m.getMetric(FrameMetrics.INPUT_HANDLING_DURATION) + m.getMetric(FrameMetrics.ANIMATION_DURATION) +
                    m.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION) + m.getMetric(FrameMetrics.DRAW_DURATION)
                ) / 1_000_000f
            render.add(
                totalMs = m.getMetric(FrameMetrics.TOTAL_DURATION) / 1_000_000f,
                deadlineMs = deadline,
                gpuMs = gpu,
                uiMs = uiMs,
                syncMs = m.getMetric(FrameMetrics.SYNC_DURATION) / 1_000_000f,
                commandMs = m.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION) / 1_000_000f,
                swapMs = m.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION) / 1_000_000f,
            )
        }

        private fun begin() {
            Choreographer.getInstance().postFrameCallback(frameCallback)
            val w = window ?: return
            val h = metricsHandler() ?: return
            runCatching {
                w.addOnFrameMetricsAvailableListener(metricsListener, h)
                listening = true
            }.onFailure { Log.w(TAG, "overlay scroll: frame metrics unavailable", it) }
        }

        fun stop() {
            if (!active) return
            active = false
            stopNanos = System.nanoTime()
            runCatching { Choreographer.getInstance().removeFrameCallback(frameCallback) }
            if (listening) runCatching { window?.removeOnFrameMetricsAvailableListener(metricsListener) }
            listening = false
        }

        fun stopAndLog(line: String) {
            active = false
            stopNanos = System.nanoTime()
            runCatching { Choreographer.getInstance().removeFrameCallback(frameCallback) }
            val uiLine = ui.summary()
            val wasListening = listening
            listening = false
            // Metrics for the last frames arrive a little later, on the metrics thread.
            Handler(Looper.getMainLooper()).postDelayed({
                if (wasListening) runCatching { window?.removeOnFrameMetricsAvailableListener(metricsListener) }
                val post = Runnable {
                    Log.d(
                        TAG,
                        "$line display ${"%.0f".format(Locale.US, refreshHz)} Hz: ui $uiLine; render ${render.summary()}",
                    )
                    // Origami: Developer options › Frame stats toast
                    (window?.context ?: dragLayer?.context)?.let {
                        app.lawnchair.debug.OrigamiDevTools.frameStats(it, com.android.launcher3.R.string.origami_dev_frames_feed, ui.frames, ui.janky, ui.worstMs)
                    }
                }
                val h = if (wasListening) metricsHandler() else null
                if (h != null) h.post(post) else post.run()
            }, METRICS_FLUSH_MS)
        }

        companion object {
            private var threadHandler: Handler? = null

            /** A background thread for frame metrics, made once and kept. Main thread only. */
            fun metricsHandler(): Handler? {
                threadHandler?.let { return it }
                return runCatching {
                    val t = HandlerThread("FoldFeedFrames", android.os.Process.THREAD_PRIORITY_BACKGROUND)
                    t.start()
                    Handler(t.looper).also { threadHandler = it }
                }.getOrNull()
            }

            fun start(window: Window?, dragLayer: View?): Probe {
                val hz = runCatching { dragLayer?.display?.refreshRate }.getOrNull()?.takeIf { it >= 1f } ?: 60f
                return Probe(window, dragLayer, hz).also { it.begin() }
            }
        }
    }

    companion object {
        private const val TAG = "FoldFeed"

        /** No progress for this long mid-slide: the feed went away; let home go back to normal. */
        private const val STALL_MS = 1_500L
        private const val RESTORE_DELAY_MS = 150L
        private const val METRICS_FLUSH_MS = 300L
    }
}
