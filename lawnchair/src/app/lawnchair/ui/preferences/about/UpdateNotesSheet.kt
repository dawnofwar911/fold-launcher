/*
 * Copyright (c) 2027 dawnofwar911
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

package app.lawnchair.ui.preferences.about

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Origami: the Updates sheet's notes are ready BEFORE the sheet opens, so it opens once, at its
 * full height, and never grows while it is open (as Enhanced Glance / Feed). Tapping Download and
 * install shows progress on that row while the notes load ([load]); after [FETCH_TIMEOUT_MS] the
 * sheet opens anyway with the last notes this channel loaded, or the offline line. The last notes
 * per channel are kept ([Cache]) so opening the sheet again is instant.
 */
object UpdateNotesSheet {

    /** How long the tapped row waits for GitHub before the sheet opens with what it has. */
    const val FETCH_TIMEOUT_MS = 3_000L

    /** Which notes: the channel, the installed build and the offered one. */
    data class Key(
        val channel: UpdateChannel,
        val fromBuild: Int,
        val fromSha: String,
        val toTag: String,
        val toBuild: Int,
        val toSha: String,
    )

    /** What the sheet opens with. */
    sealed interface Outcome {
        val notes: ChangelogState?

        /** Just loaded (or already part of the update check). */
        data class Fresh(override val notes: ChangelogState) : Outcome

        /** Loaded earlier for this same update: instant. */
        data class Cached(override val notes: ChangelogState) : Outcome

        /**
         * GitHub didn't answer in time (or at all): the last notes this channel loaded for the
         * same installed build, marked as such, else null (the sheet says it couldn't load them).
         */
        data class Fallback(override val notes: ChangelogState?) : Outcome
    }

    /** The last notes loaded on each channel. Thread-safe; lives as long as the process. */
    class Cache {
        private val last = HashMap<UpdateChannel, Pair<Key, ChangelogState>>()

        @Synchronized
        fun put(key: Key, notes: ChangelogState) {
            last[key.channel] = key to notes
        }

        /** The notes for exactly this update, if this channel's last load was for it. */
        @Synchronized
        fun exact(key: Key): ChangelogState? = last[key.channel]?.takeIf { it.first == key }?.second

        /**
         * This channel's last notes when they were for the same installed build (an older offer on
         * the same channel: still the changes you'd get, if not all of them); null otherwise.
         */
        @Synchronized
        fun lastFor(key: Key): ChangelogState? = last[key.channel]
            ?.takeIf { (k, _) -> k.fromBuild == key.fromBuild && k.fromSha == key.fromSha }
            ?.second

        @Synchronized
        fun clear() = last.clear()
    }

    /**
     * The notes for [key]: [known] when the update check already fetched them, else the cache,
     * else [fetch] within [timeoutMs]; a fetch that fails, answers null or runs out of time falls
     * back to [Cache.lastFor]. Whatever is fetched is cached.
     */
    suspend fun load(
        key: Key,
        cache: Cache,
        known: ChangelogState? = null,
        timeoutMs: Long = FETCH_TIMEOUT_MS,
        fetch: suspend () -> ChangelogState?,
    ): Outcome {
        if (known != null) {
            cache.put(key, known)
            return Outcome.Fresh(known)
        }
        cache.exact(key)?.let { return Outcome.Cached(it) }
        val fresh = withTimeoutOrNull(timeoutMs) {
            try {
                fetch()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
        if (fresh != null) {
            cache.put(key, fresh)
            return Outcome.Fresh(fresh)
        }
        return Outcome.Fallback(cache.lastFor(key))
    }
}
