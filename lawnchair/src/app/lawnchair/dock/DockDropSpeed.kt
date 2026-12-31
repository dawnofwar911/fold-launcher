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

// Origami Dock build 390 (Alex, 31 Dec 2026 21:20, "works really well, still could be slightly
// quicker"): our own time between the drop and WMShell's call was the task list (~110–130 ms) and
// then SystemUI's pid (~100 ms), one after the other, although the list read at drag start was
// ready 110–230 ms before the drop. Pure rules for OrigamiDockSpeedTest.

/**
 * The task list read at drag start ([DockSplitter.prefetch]) decides the drop when it is younger
 * than [MAX_AGE_MS] and nothing on screen changed since. A fresh list is still read at the drop,
 * alongside SystemUI's pid, and has to [agree] before WMShell is called: a task id that is gone
 * makes WMShell's moveToSideStage throw inside SystemUI ("Unknown taskId"), so a move never rests
 * on the old list alone.
 */
object DockTaskCache {
    const val MAX_AGE_MS = 1000L

    /** The screen as the window list reads it, without packages (drag start reads none). */
    fun screenKey(boxes: List<DockWindowBox>): String =
        DockSplitCheck.describe(boxes.map { it.copy(pkg = null) })

    /** Null when the list from the drag may decide the drop; else why not (for the log). */
    fun usable(ageMs: Long, frontThen: String?, frontNow: String?, screenThen: String?, screenNow: String?): String? = when {
        ageMs > MAX_AGE_MS -> "the list from the drag is $ageMs ms old (over $MAX_AGE_MS ms)"
        frontThen != frontNow -> "the app in front changed since the drag (${frontThen ?: "?"} → ${frontNow ?: "?"})"
        screenThen == null || screenNow == null -> "the screen couldn't be compared with the drag's"
        screenThen != screenNow -> "the screen changed since the drag ($screenThen → $screenNow)"
        else -> null
    }

    /**
     * Null when [fresh] gives the same decision as [cached] for [pkg]: the same visible tasks and
     * the same tasks of [pkg] (id, visible, activity). Every split decision ([DockSplitReplace.decide],
     * the full-screen move, the no-task ways) reads only those, so agreeing lists decide alike.
     */
    fun agree(cached: List<DockTask>, fresh: List<DockTask>, pkg: String): String? {
        if (fresh.isEmpty()) return "the fresh task list is empty"
        val visibleThen = cached.filter { it.visible == true }.map { it.id }.toSet()
        val visibleNow = fresh.filter { it.visible == true }.map { it.id }.toSet()
        if (visibleThen != visibleNow) return "visible tasks changed (${visibleThen.sorted()} → ${visibleNow.sorted()})"
        val mineThen = cached.filter { it.pkg == pkg }.map { Triple(it.id, it.visible, it.activity) }
        val mineNow = fresh.filter { it.pkg == pkg }.map { Triple(it.id, it.visible, it.activity) }
        if (mineThen != mineNow) return "$pkg's tasks changed (${mineThen.map { it.first }} → ${mineNow.map { it.first }})"
        return null
    }
}

/**
 * Where one drop's time went, as one log line at its end. Stages add up on the worker thread;
 * whatever isn't a stage (main-thread hops, the window reading before the move) is "other".
 */
class DockDropTiming(private val startedAt: Long) {
    private val stages = LinkedHashMap<String, Long>()
    private val notes = ArrayList<String>()

    @Synchronized
    fun add(stage: String, ms: Long) {
        stages[stage] = (stages[stage] ?: 0L) + maxOf(0L, ms)
    }

    @Synchronized
    fun note(text: String) {
        if (text !in notes) notes += text
    }

    @Synchronized
    fun ms(stage: String): Long? = stages[stage]

    /** One line: total, then each stage in the order it first ran, then other and the notes. */
    @Synchronized
    fun line(now: Long): String {
        val total = maxOf(0L, now - startedAt)
        val other = maxOf(0L, total - stages.values.sum())
        val parts = stages.map { (k, v) -> "$k $v" } + "other $other"
        return "timing: $total ms = ${parts.joinToString(" + ")} ms" + if (notes.isEmpty()) "" else " (${notes.joinToString("; ")})"
    }

    companion object {
        const val LIST = "list"
        const val DECISION = "decision"
        const val GAP = "gap"
        const val PID = "pid"
        const val VERIFY = "verify"
        const val BEHIND = "behind"
        const val FRONT = "front"
        const val SHELL = "shell call"
        const val SETTLE = "settle"
    }
}

/**
 * SystemUI's pid read at the drop (or alongside a launch-behind poll) stands in for the read
 * right before WMShell when it started at most [MAX_AGE_MS] ago and not before a wait for the
 * gap between calls ended (the same rule the full-screen no-task way has used since build 313).
 */
object DockDropPid {
    const val MAX_AGE_MS = 600L

    fun usable(startedAt: Long, now: Long, gapEndedAt: Long): Boolean =
        startedAt > 0 && now - startedAt <= MAX_AGE_MS && startedAt >= gapEndedAt
}
