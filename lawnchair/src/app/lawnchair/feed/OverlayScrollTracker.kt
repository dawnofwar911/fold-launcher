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

import java.util.Locale

/**
 * Origami: one -1 overlay (feed) transition, from the overlay's scroll progress as it arrives
 * (0 = home, 1 = feed fully open). A transition starts when the progress leaves rest (0 or 1)
 * and ends when it reaches rest again. Counts the progress updates and the longest gap between
 * them, for the "overlay scroll" debug line. Pure, so it is unit-tested.
 */
class OverlayScrollTracker {
    enum class Event { NONE, START, UPDATE, END }

    var moving = false
        private set
    var updates = 0
        private set
    var worstGapMs = 0L
        private set
    var durationMs = 0L
        private set

    /** The rest the transition left (0 or 1), and where it ended. */
    var from = 0f
        private set
    var to = 0f
        private set

    private var lastRest = 0f
    private var startMs = 0L
    private var lastMs = 0L

    fun onProgress(progress: Float, nowMs: Long): Event {
        val p = if (progress.isNaN()) 0f else progress.coerceIn(0f, 1f)
        val atRest = p <= 0f || p >= 1f
        if (!moving) {
            if (atRest) {
                lastRest = p
                return Event.NONE
            }
            moving = true
            from = lastRest
            to = p
            updates = 1
            worstGapMs = 0L
            durationMs = 0L
            startMs = nowMs
            lastMs = nowMs
            return Event.START
        }
        updates++
        val gap = nowMs - lastMs
        if (gap > worstGapMs) worstGapMs = gap
        lastMs = nowMs
        durationMs = nowMs - startMs
        to = p
        if (!atRest) return Event.UPDATE
        moving = false
        lastRest = p
        return Event.END
    }

    /** Ends a transition that stopped short of rest (the feed went away mid-swipe). */
    fun abandon(nowMs: Long): Boolean {
        if (!moving) return false
        moving = false
        durationMs = nowMs - startMs
        return true
    }

    /** "open", "close", "open cancelled" (back to home) or "close cancelled" (back to the feed). */
    fun label(): String = when {
        moving -> "unfinished"
        from <= 0f && to >= 1f -> "open"
        from >= 1f && to <= 0f -> "close"
        from <= 0f -> "open cancelled"
        else -> "close cancelled"
    }

    fun summary(): String = String.format(
        Locale.US,
        "%s, %d progress updates over %d ms, worst gap %d ms",
        label(), updates, durationMs, worstGapMs,
    )
}
