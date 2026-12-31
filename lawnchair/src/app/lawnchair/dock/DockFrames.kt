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

package app.lawnchair.dock

import android.content.Context
import android.os.SystemClock
import android.view.Choreographer
import android.view.WindowManager
import app.lawnchair.foldmotion.UnfoldFrameTiming

/**
 * Frame stats for one dock motion (the reveal, a drag), from the main thread's Choreographer:
 * the dock's windows draw on Origami's main thread, shared with its home and Settings, so a
 * stall there is a stall in the dock (Alex, build 313: "a lot of lag there"). Logs
 * "frames (reveal, open): 62 frames over 520 ms, mean 8.4 ms (119 Hz used), janky 1 (>12.5 ms),
 * missed vsyncs 1, worst 18.0 ms". Main thread only.
 */
class DockFrames(private val context: Context, private val log: (String) -> Unit) {
    private var name: String? = null
    private var timing: UnfoldFrameTiming? = null
    private var last = 0L
    private var startedAt = 0L

    private val callback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            val t = timing ?: return
            if (last != 0L) t.addInterval((frameTimeNanos - last) / 1_000_000f)
            last = frameTimeNanos
            if (SystemClock.uptimeMillis() - startedAt > MAX_MS) {
                stop("still running after $MAX_MS ms")
                return
            }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun start(what: String) {
        if (name != null) stop("replaced by $what")
        val hz = refreshHz()
        name = what
        timing = UnfoldFrameTiming(1000f / hz)
        last = 0L
        startedAt = SystemClock.uptimeMillis()
        runCatching { Choreographer.getInstance().postFrameCallback(callback) }
    }

    fun stop(how: String) {
        val n = name ?: return
        val t = timing
        name = null
        timing = null
        runCatching { Choreographer.getInstance().removeFrameCallback(callback) }
        if (t != null) log("frames ($n, $how): ${t.summary()}, ${SystemClock.uptimeMillis() - startedAt} ms in all")
    }

    private fun refreshHz(): Float = runCatching {
        @Suppress("DEPRECATION")
        context.getSystemService(WindowManager::class.java)?.defaultDisplay?.refreshRate
    }.getOrNull()?.takeIf { it >= 1f } ?: 60f

    companion object {
        /** Never measure for longer than this (a drag held still, a stuck reveal). */
        const val MAX_MS = 8_000L
    }
}
