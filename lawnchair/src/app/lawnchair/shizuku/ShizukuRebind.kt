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

package app.lawnchair.shizuku

/**
 * Binding a Shizuku user service again after it dropped (pure, see ShizukuRebindTest). On Alex's
 * Fold, Shizuku runs over wireless debugging and goes away when Wi-Fi changes or Auto Blocker
 * stops it; the dock's shell service went with it and stayed gone until Origami restarted.
 *
 * Each drop is retried after a growing wait ([DELAYS_MS]), at most [MAX_ATTEMPTS] times; after
 * that it waits quietly for Shizuku to come back ([reset], from Shizuku's binder-received
 * listener) or the next use. A successful bind starts the count again ([onConnected]).
 */
class ShizukuRebind {

    /** Tries since the last success or reset. */
    var attempts: Int = 0
        private set

    private var gaveUpSaid = false

    /** The wait before the next try, counting it; null when out of tries. */
    fun nextDelay(): Long? {
        if (attempts >= MAX_ATTEMPTS) return null
        val d = DELAYS_MS[attempts.coerceAtMost(DELAYS_MS.size - 1)]
        attempts++
        return d
    }

    /** True once per run of failed tries, when they are used up: the one log line about it. */
    fun takeGaveUp(): Boolean {
        if (attempts < MAX_ATTEMPTS || gaveUpSaid) return false
        gaveUpSaid = true
        return true
    }

    fun onConnected() {
        attempts = 0
        gaveUpSaid = false
    }

    /** Shizuku came back, or the dock was used again: a fresh set of tries. */
    fun reset() {
        attempts = 0
        gaveUpSaid = false
    }

    companion object {
        @JvmField
        val DELAYS_MS = longArrayOf(1_000L, 2_000L, 5_000L, 10_000L, 30_000L, 60_000L)

        const val MAX_ATTEMPTS = 6

        /** After Shizuku's binder arrives, before binding (it is still starting). */
        const val AFTER_RETURN_MS = 500L

        /** A bind with no answer in this long is given up and retried. */
        const val BIND_TIMEOUT_MS = 5_000L
    }
}
