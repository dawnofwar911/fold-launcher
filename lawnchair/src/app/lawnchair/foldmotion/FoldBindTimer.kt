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

package app.lawnchair.foldmotion

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import com.android.launcher3.Launcher

/**
 * Origami: times each fold's home rebind and redraw on the main thread and writes one
 * "fold timing:" line to the FoldHome log per fold ([FoldBindTiming]). Measures only: it changes
 * nothing about the fold. Main thread only; every hook is a no-op when no fold is being timed,
 * so a cold start or a bind for another reason writes nothing.
 */
object FoldBindTimer {

    private const val TAG = "FoldHome"

    private val handler = Handler(Looper.getMainLooper())
    private var current: FoldBindTiming? = null

    /** The launcher created by a rebuild: binds of the old (hidden, going) one don't count. */
    private var rebuilt: java.lang.ref.WeakReference<Launcher>? = null

    private fun counts(launcher: Launcher): Boolean {
        val r = rebuilt?.get() ?: return true
        return r === launcher
    }

    private val timeout = Runnable { finish("incomplete: no first frame after the bind within ${FoldBindTiming.TIMEOUT_MS} ms") }

    private val frameCallback = object : Choreographer.FrameCallback {
        var lastFrameNanos = 0L
        override fun doFrame(frameTimeNanos: Long) {
            val t = current ?: return
            if (lastFrameNanos > 0L) t.frames.addInterval((frameTimeNanos - lastFrameNanos) / 1_000_000f)
            lastFrameNanos = frameTimeNanos
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private fun screenOf(launcher: Launcher): String = runCatching {
        if (launcher.deviceProfile.deviceProperties.isTablet) "inner" else "cover"
    }.getOrDefault("?")

    private fun vsyncOf(launcher: Launcher): Float = runCatching {
        val hz = launcher.window?.decorView?.display?.refreshRate ?: 0f
        if (hz > 1f) 1000f / hz else FoldBindTiming.DEFAULT_VSYNC_MS
    }.getOrDefault(FoldBindTiming.DEFAULT_VSYNC_MS)

    private fun begin(kind: String, vsyncMs: Float): FoldBindTiming {
        current?.let { finish("cut short by the next fold") }
        val t = FoldBindTiming(kind, SystemClock.uptimeMillis(), vsyncMs)
        current = t
        rebuilt = null
        frameCallback.lastFrameNanos = 0L
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        Choreographer.getInstance().postFrameCallback(frameCallback)
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, FoldBindTiming.TIMEOUT_MS)
        return t
    }

    private fun finish(outcome: String?) {
        val t = current ?: return
        current = null
        rebuilt = null
        handler.removeCallbacks(timeout)
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        Log.d(TAG, t.line(outcome))
    }

    /** Launcher.onHandleConfigurationChanged, first thing ([cause] null for a fold). */
    @JvmStatic
    fun onConfigurationChange(launcher: Launcher, cause: String?) = guard {
        val t = begin(if (cause == null) "relayout" else "settings relayout", vsyncOf(launcher))
        if (cause != null) t.cause = cause
    }

    /** The configuration change didn't change the device profile: not a fold, nothing logged. */
    @JvmStatic
    fun cancel() = guard {
        val t = current ?: return@guard
        if (t.kind.endsWith("relayout") && t.bindStartMs < 0L) {
            current = null
            handler.removeCallbacks(timeout)
            Choreographer.getInstance().removeFrameCallback(frameCallback)
        }
    }

    /** One main-thread step of the configuration change has ended. */
    @JvmStatic
    fun mark(launcher: Launcher, step: String) = guard {
        val t = current ?: return@guard
        t.mark(step, SystemClock.uptimeMillis())
        t.screen = screenOf(launcher)
    }

    /** What the model did with the fold's bind (LauncherModel.rebindForDeviceProfileChange). */
    @JvmStatic
    fun noteDecision(decision: String, cause: String) = guard {
        val t = current ?: return@guard
        t.decision = decision
        if (t.cause.isEmpty()) t.cause = cause
    }

    /**
     * How the fold's bind picked its items (ModelCallbacks.bindCompleteModelAsync, main thread):
     * the first report of this fold counts.
     */
    @JvmStatic
    fun notePlan(plan: String) = guard {
        val t = current ?: return@guard
        if (t.plan == null) t.plan = plan
    }

    /** ScreenScope's hidden rebuild is about to recreate the launcher. */
    @JvmStatic
    fun onRebuildStart(reason: String) = guard {
        // Straight after the fold's configuration change: the same fold, now a rebuild
        val running = current
        val t = if (running != null && running.kind == "relayout" && running.createdAtMs < 0L) {
            running.also { it.kind = "rebuild" }
        } else {
            begin("rebuild", FoldBindTiming.DEFAULT_VSYNC_MS)
        }
        t.cause = reason
    }

    /** Launcher.onCreate, after its device profile is set. */
    @JvmStatic
    fun onLauncherCreated(launcher: Launcher) = guard {
        val t = current ?: return@guard
        if (t.kind != "rebuild") return@guard
        t.onLauncherCreated(SystemClock.uptimeMillis())
        // The bind steps from here are the new launcher's
        t.onStartBinding(-1L)
        rebuilt = java.lang.ref.WeakReference(launcher)
        t.screen = screenOf(launcher)
    }

    /** Launcher.startBinding. */
    @JvmStatic
    fun onStartBinding(launcher: Launcher) = guard {
        val t = current ?: return@guard
        if (!counts(launcher)) return@guard
        t.onStartBinding(SystemClock.uptimeMillis())
        t.screen = screenOf(launcher)
    }

    /** Launcher.bindComplete: the first pages are bound. */
    @JvmStatic
    fun onFirstPageBound(launcher: Launcher, items: Int, sync: Boolean) = guard {
        if (!counts(launcher)) return@guard
        current?.onFirstPageBound(SystemClock.uptimeMillis(), items, sync)
    }

    /** Launcher.finishBindingItems: every page is bound; the line is written at the next frame. */
    @JvmStatic
    fun onAllPagesBound(launcher: Launcher) = guard {
        val t = current ?: return@guard
        if (!counts(launcher) || t.bindStartMs < 0L) return@guard
        t.onAllPagesBound(SystemClock.uptimeMillis())
        val root = launcher.window?.decorView
        val done = Runnable {
            if (current === t && t.waitsForFrame) {
                t.onFirstFrame(SystemClock.uptimeMillis())
                finish(null)
            }
        }
        if (root != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Called once the frame that has the bound pages is drawn and handed to the display
            root.viewTreeObserver.registerFrameCommitCallback(done)
            root.invalidate()
        } else {
            Choreographer.getInstance().postFrameCallback { handler.post(done) }
        }
    }

    private inline fun guard(block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            // Timing only: never let it break a fold
            Log.w(TAG, "fold timing failed", t)
            current = null
        }
    }
}
