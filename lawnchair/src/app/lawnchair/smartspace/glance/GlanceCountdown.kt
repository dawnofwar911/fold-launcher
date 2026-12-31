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

package app.lawnchair.smartspace.glance

/**
 * Origami: the 1-row Glance's ticking timer title (Enhanced Glance launcher API section 4: the
 * header action's `titleFormat` + `countdownEndsAt`). Pure, so it is unit tested
 * (fold/parity/test, OrigamiLogicTest).
 */
object GlanceCountdown {

    /**
     * "4:32", "1:02:03"; rounds down like android.widget.Chronometer, so it matches Samsung's Now
     * Bar and reads 0:00 in the last second (Enhanced Glance's docs/LAUNCHER_API.md).
     */
    fun formatRemaining(remainingMs: Long): String {
        val totalSeconds = remainingMs.coerceAtLeast(0) / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%d:%02d".format(minutes, seconds)
    }

    /** A java.util.Formatter format with exactly one `%s` and every other `%` doubled. */
    fun isValidFormat(format: String?): Boolean {
        if (format.isNullOrEmpty() || format.length > 200) return false
        var placeholders = 0
        var i = 0
        while (i < format.length) {
            if (format[i] == '%') {
                val next = format.getOrNull(i + 1) ?: return false
                when (next) {
                    '%' -> Unit
                    's' -> placeholders++
                    else -> return false
                }
                i += 2
            } else {
                i++
            }
        }
        return placeholders == 1
    }

    /** The title to show now, or null once the countdown has ended (then the plain title is shown). */
    fun title(format: String?, endsAt: Long?, now: Long): String? {
        if (endsAt == null || endsAt <= now || !isValidFormat(format)) return null
        return runCatching { String.format(format!!, formatRemaining(endsAt - now)) }.getOrNull()
    }

    /**
     * Milliseconds until the shown seconds change (at least 16 ms). Rounding down, "0:05" turns
     * into "0:04" once less than 5000 ms are left, so the tick is 1 ms past the whole second.
     */
    fun nextTickDelay(endsAt: Long, now: Long): Long {
        val remaining = endsAt - now
        if (remaining <= 0) return 0
        return (remaining % 1000 + 1).coerceAtLeast(MIN_DELAY_MS)
    }

    /**
     * The 2-row bold Glance's countdown (GlanceBoldView): its changed digits roll for [rollMs], and
     * the roll should be half done on the second. So the time is shown half a roll ahead
     * ([rollingRemaining]) and the next tick is when that shifted time crosses a whole second:
     * half a roll before the real one. When that is under 16 ms away, it falls back to the old
     * tick, [lateMs] after the real second.
     */
    fun rollingTickDelay(endsAt: Long, now: Long, rollMs: Long, lateMs: Long): Long {
        val remaining = endsAt - now
        if (remaining <= 0) return 0
        val intoSecond = remaining % 1000
        val fallback = (if (intoSecond == 0L) 1000L else intoSecond) + lateMs
        val shifted = rollingRemaining(endsAt, now, rollMs)
        if (shifted <= 0) return fallback
        // Rounding down, the shown second changes 1 ms after the shifted time passes a whole second.
        val delay = shifted % 1000 + 1
        return if (delay < MIN_DELAY_MS) fallback else delay
    }

    /** The time left to show for the bold countdown: half a roll ahead (see [rollingTickDelay]). */
    fun rollingRemaining(endsAt: Long, now: Long, rollMs: Long): Long = endsAt - now - rollMs / 2

    private const val MIN_DELAY_MS = 16L
}
