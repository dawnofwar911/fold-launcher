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

import java.time.Duration
import java.time.LocalDateTime

/**
 * Origami: the feed header's wall clock (greeting and date). Pure, so it is unit tested
 * (fold/parity/test). Same rule as Enhanced Feed's FeedClock (feed-parity branch).
 */
object FeedClock {
    /** Slack after the hour, so the tick lands on the new hour rather than just before it. */
    const val SLACK_MS = 1_000L

    /**
     * How long from [now] until just after the next full hour. Every greeting boundary (05:00,
     * 12:00, 18:00) and midnight (the date) is a full hour, so ticking hourly catches all of them.
     */
    fun millisUntilNextHour(now: LocalDateTime): Long {
        val next = now.withMinute(0).withSecond(0).withNano(0).plusHours(1)
        return Duration.between(now, next).toMillis().coerceAtLeast(0L) + SLACK_MS
    }

    enum class Greeting { MORNING, AFTERNOON, EVENING }

    /** 05:00-11:59 morning, 12:00-17:59 afternoon, otherwise evening. */
    fun greeting(hour: Int): Greeting = when (hour) {
        in 5..11 -> Greeting.MORNING
        in 12..17 -> Greeting.AFTERNOON
        else -> Greeting.EVENING
    }
}
