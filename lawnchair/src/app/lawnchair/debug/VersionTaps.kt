/*
 * Copyright (C) 2027 dawnofwar911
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

package app.lawnchair.debug

/**
 * Taps on About & troubleshooting › Version, counted towards showing Developer options the way
 * Android's build number works: [needed] taps, each within [gapMs] of the one before (a slower
 * tap starts the count again). Pure Kotlin, unit tested on the JVM (VersionTapsTest); the toast
 * for each [Message] is [DeveloperOptions.versionTapped]'s.
 *
 * Once shown, a burst of taps gives one "already enabled" message, not one per tap: a tap within
 * [gapMs] of the last tap, or while the last message is still on screen ([messageMs]), says nothing.
 */
class VersionTaps(
    private val needed: Int = DEFAULT_NEEDED,
    private val gapMs: Long = DEFAULT_GAP_MS,
    private val messageMs: Long = MESSAGE_MS,
) {
    sealed interface Message {
        /** "N taps away from developer options". */
        data class TapsLeft(val left: Int) : Message

        /** This tap showed Developer options. */
        data object Enabled : Message

        /** Developer options were already shown. */
        data object AlreadyEnabled : Message
    }

    private var count = 0
    private var lastTapAt = NEVER
    private var lastMessageAt = NEVER

    /**
     * A tap at [now] (ms, a monotonic clock) with Developer options [shown] or not. Returns the
     * message to show, or null for none.
     */
    fun tap(now: Long, shown: Boolean): Message? {
        val quick = lastTapAt != NEVER && now - lastTapAt in 0..gapMs
        lastTapAt = now
        if (shown) {
            count = 0
            val onScreen = lastMessageAt != NEVER && now - lastMessageAt in 0..messageMs
            if (quick || onScreen) return null
            lastMessageAt = now
            return Message.AlreadyEnabled
        }
        count = if (quick) count + 1 else 1
        val left = needed - count
        val message = when {
            left <= 0 -> {
                count = 0
                Message.Enabled
            }
            hint(left) -> Message.TapsLeft(left)
            else -> null
        }
        if (message != null) lastMessageAt = now
        return message
    }

    companion object {
        const val DEFAULT_NEEDED = 7
        const val DEFAULT_GAP_MS = 1_500L

        /** About how long a short Toast stays on screen. */
        const val MESSAGE_MS = 2_000L

        private const val NEVER = Long.MIN_VALUE

        /** Whether [left] taps to go gets a hint: the last four, as Android's build number. */
        fun hint(left: Int): Boolean = left in 1..4
    }
}
