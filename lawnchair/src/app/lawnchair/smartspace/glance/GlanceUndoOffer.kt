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
 * Origami: when home shows the snackbar for the last Glance resize ([GlanceReflowUndo]). Pure
 * rules, no Android types (fold/tests, GlanceReflowTest).
 *
 * A resize can come from anywhere (the Glance size sheet in Settings, Enhanced Glance's "Make
 * Glance bigger" over its own app, Settings closed or open), and the reflow runs on the home
 * load that follows, often while home is behind another screen or is being rebuilt. So the offer
 * waits: it is shown the first time home is started, resumed, focused and bound, within
 * [VALID_MS] of the resize; until then it stays pending. If home goes away within [MIN_SEEN_MS]
 * of showing it (the user hardly saw it), it is offered again, at most [MAX_SHOWS] times.
 */
object GlanceUndoOffer {

    /** How long after the resize the snackbar may still appear. */
    const val VALID_MS = 10 * 60_000L

    /** Shown for less than this before home went away: offer it again. */
    const val MIN_SEEN_MS = 3_000L

    /** At most this many showings of one offer. */
    const val MAX_SHOWS = 3

    data class Home(
        val started: Boolean,
        val resumed: Boolean,
        val focused: Boolean,
        val loading: Boolean,
    )

    sealed class Decision(val reason: String) {
        class Show(reason: String) : Decision(reason)

        /** Keep the offer for a later resume; [retrySoon]: home is about to be ready (check again shortly). */
        class Wait(reason: String, val retrySoon: Boolean) : Decision(reason)
        class Drop(reason: String) : Decision(reason)
    }

    /**
     * @param ageMs since the resize was recorded
     * @param hasContent the offer has something to show (a kept snapshot with moves, or "refused")
     * @param shows how many times it was already shown
     */
    fun decide(ageMs: Long, hasContent: Boolean, shows: Int, home: Home): Decision = when {
        !hasContent -> Decision.Drop("nothing to undo (no snapshot kept)")
        ageMs < 0 -> Decision.Drop("clock went back")
        ageMs > VALID_MS -> Decision.Drop("expired (${ageMs / 1000} s after the resize, valid ${VALID_MS / 1000} s)")
        shows >= MAX_SHOWS -> Decision.Drop("already shown $shows times")
        !home.started -> Decision.Wait("home not visible (stopped)", retrySoon = false)
        !home.resumed -> Decision.Wait("home not in front (paused)", retrySoon = false)
        home.loading -> Decision.Wait("home still loading", retrySoon = false)
        !home.focused -> Decision.Wait("home not focused yet", retrySoon = true)
        else -> Decision.Show("home visible")
    }

    /** Whether a showing that ended (home went away) [seenMs] after it appeared is offered again. */
    fun reofferAfter(seenMs: Long, shows: Int, ageMs: Long): Boolean =
        seenMs in 0 until MIN_SEEN_MS && shows < MAX_SHOWS && ageMs in 0..VALID_MS
}
