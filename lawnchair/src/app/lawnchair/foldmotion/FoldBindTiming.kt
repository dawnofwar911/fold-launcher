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

/**
 * Origami: one fold's home timeline, for one "fold timing:" line in the FoldHome log (pure,
 * FoldBindTimingTest). The baseline the separate-layouts plan compares every later stage with
 * (docs/plans/SEPARATE_LAYOUTS.md "Fold speed": the bind on the main thread no more than one
 * frame slower than today).
 *
 * Times are uptime ms. A fold is either a relayout (the launcher's configuration change: new
 * device profile, UI re-applied, home bound again from memory) or a hidden rebuild (a create-only
 * setting differs between the screens, so the launcher Activity is recreated). [mark] records the
 * main-thread steps of the configuration change itself; the bind's steps follow
 * ([onStartBinding], [onFirstPageBound], [onAllPagesBound]) and the line is complete at the
 * first frame drawn after the last bind ([onFirstFrame]).
 */
class FoldBindTiming(
    /** "relayout" (configuration change) or "rebuild" (hidden launcher recreate). */
    var kind: String,
    val startMs: Long,
    vsyncMs: Float,
) {
    var screen: String = "?"
    var cause: String = ""
    var decision: String? = null

    /**
     * How the bind picked its items: "items split N ms (...)" with the layouts shared, or the
     * separate-layouts note ("inner layout preloaded (...)" / "... built N ms (...)"). Null: not
     * reported (the line is as before).
     */
    var plan: String? = null

    /** Main-thread steps of the configuration change, in order: name to duration (ms). */
    val steps = mutableListOf<Pair<String, Long>>()
    private var lastMarkMs = startMs

    var createdAtMs = -1L
        private set
    var bindStartMs = -1L
        private set
    var firstPageMs = -1L
        private set
    var firstPageItems = -1
        private set
    var firstPageSync = false
        private set
    var allPagesMs = -1L
        private set
    var firstFrameMs = -1L
        private set

    /** UI-thread frame intervals from the fold until the first frame after the bind. */
    val frames = UnfoldFrameTiming(vsyncMs)

    fun mark(step: String, nowMs: Long) {
        steps += step to (nowMs - lastMarkMs).coerceAtLeast(0L)
        lastMarkMs = nowMs
    }

    /** Main-thread time of the configuration change's own steps. */
    val handlerMs: Long get() = steps.sumOf { it.second }

    fun onLauncherCreated(nowMs: Long) {
        if (createdAtMs < 0) createdAtMs = nowMs
    }

    fun onStartBinding(nowMs: Long) {
        // A bind that starts again (a load's own bind after the fold's) restarts the bind steps
        bindStartMs = nowMs
        firstPageMs = -1L
        allPagesMs = -1L
        firstFrameMs = -1L
    }

    fun onFirstPageBound(nowMs: Long, items: Int, sync: Boolean) {
        firstPageMs = nowMs
        firstPageItems = items
        firstPageSync = sync
    }

    fun onAllPagesBound(nowMs: Long) {
        allPagesMs = nowMs
    }

    /** Whether the line waits for the first frame now (the last bind step has run). */
    val waitsForFrame: Boolean get() = allPagesMs >= 0 && firstFrameMs < 0

    fun onFirstFrame(nowMs: Long) {
        if (allPagesMs >= 0 && firstFrameMs < 0) firstFrameMs = nowMs
    }

    val complete: Boolean get() = firstFrameMs >= 0

    private fun at(ms: Long) = if (ms < 0) "-" else "+${ms - startMs}"

    /**
     * "fold timing: relayout to inner (home bound again from memory): config change 34 ms on the
     * main thread [profile 3, ui 18, bind call 13]; bind start +14, first page +30 (22 items, sync),
     * all pages +210, first frame +226 ms; frames: ...; cause ...". [outcome] is added when the line
     * is written before the first frame (a timeout, another fold).
     */
    fun line(outcome: String? = null): String = buildString {
        append("fold timing: ").append(kind).append(" to ").append(screen)
        decision?.let { append(" (").append(it).append(')') }
        append(": ")
        if (steps.isNotEmpty()) {
            append("config change ").append(handlerMs).append(" ms on the main thread [")
            append(steps.joinToString(", ") { (n, d) -> "$n $d" })
            append("]; ")
        }
        if (createdAtMs >= 0) append("launcher created ").append(at(createdAtMs)).append(", ")
        append("bind start ").append(at(bindStartMs))
        append(", first page ").append(at(firstPageMs))
        if (firstPageMs >= 0) {
            append(" (").append(firstPageItems).append(" items, ").append(if (firstPageSync) "sync" else "async").append(')')
        }
        append(", all pages ").append(at(allPagesMs))
        append(", first frame ").append(at(firstFrameMs)).append(" ms")
        if (firstFrameMs >= 0 && firstPageMs >= 0) {
            append(" (bind to frame ").append(firstFrameMs - (if (bindStartMs >= 0) bindStartMs else startMs)).append(" ms)")
        }
        plan?.let { append("; bind items: ").append(it) }
        append("; frames: ").append(frames.summary())
        if (cause.isNotEmpty()) append("; cause: ").append(cause)
        if (outcome != null) append("; ").append(outcome)
    }

    companion object {
        /** The vsync at 120 Hz, when the display's own isn't known. */
        const val DEFAULT_VSYNC_MS = 1000f / 120f

        /** A line is written by then even when the bind never reports. */
        const val TIMEOUT_MS = 10_000L
    }
}
