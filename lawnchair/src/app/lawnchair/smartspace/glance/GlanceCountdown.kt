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

import kotlin.math.ceil

/**
 * Origami: the 1-row Glance's ticking timer title (Enhanced Glance launcher API section 4: the
 * header action's `titleFormat` + `countdownEndsAt`). Pure, so it is unit tested
 * (fold/parity/test, OrigamiLogicTest).
 */
object GlanceCountdown {

    /** "4:32", "1:02:03"; rounds up so it reads 0:01 until the last second is gone (Enhanced Glance's GlanceTimers.formatRemaining). */
    fun formatRemaining(remainingMs: Long): String {
        val totalSeconds = ceil(remainingMs.coerceAtLeast(0) / 1000.0).toLong()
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

    /** Milliseconds until the shown seconds change (at least 16 ms). */
    fun nextTickDelay(endsAt: Long, now: Long): Long {
        val remaining = endsAt - now
        if (remaining <= 0) return 0
        val intoSecond = remaining % 1000
        return (if (intoSecond == 0L) 1000L else intoSecond).coerceAtLeast(16L)
    }
}
