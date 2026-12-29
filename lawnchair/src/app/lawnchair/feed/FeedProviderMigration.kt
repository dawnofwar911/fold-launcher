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

import app.lawnchair.util.EnhancedAppPins

/**
 * Origami: the pure rule for the saved feed provider once Origami's built-in -1 feed was removed.
 * No Android types, so it is unit tested (fold/parity/test, OrigamiLogicTest).
 *
 * The built-in feed was saved as [LEGACY_BUILT_IN_FEED_ID], and on the Origami build a blank
 * provider (never chosen) also meant the built-in feed. Such a choice moves to Enhanced Feed when
 * it is installed and trusted. Otherwise the legacy id is cleared to blank (upstream Lawnchair's
 * default) and the switch is remembered as pending: the first time Enhanced Feed is usable later,
 * a provider that is still blank moves to it, once. Choosing any provider ends the pending switch.
 * Every other provider is left alone.
 */
object FeedProviderMigration {
    /** What pref_feedProvider held when Origami's built-in feed was chosen. Not a real package. */
    const val LEGACY_BUILT_IN_FEED_ID = "dev.dawnofwar911.foldlauncher.feed"

    /** [value]: the new provider, or null to leave it as it is. [pending]: switch to Enhanced Feed once it is usable. */
    data class Result(val value: String?, val pending: Boolean)

    /**
     * [alreadyMigrated]: a blank was already handled once, so a blank now is upstream's default and
     * only moves while [pendingSwitch].
     */
    fun migrate(
        stored: String?,
        isOrigamiBuild: Boolean,
        alreadyMigrated: Boolean,
        pendingSwitch: Boolean,
        enhancedFeedUsable: Boolean,
    ): Result {
        val value = stored?.trim().orEmpty()
        val legacy = value == LEGACY_BUILT_IN_FEED_ID
        val blankMeantBuiltIn = value.isEmpty() && isOrigamiBuild && !alreadyMigrated
        if (legacy || blankMeantBuiltIn) {
            return when {
                enhancedFeedUsable -> Result(EnhancedAppPins.ENHANCED_FEED_PACKAGE, pending = false)
                legacy -> Result("", pending = true)
                else -> Result(null, pending = true)
            }
        }
        if (!pendingSwitch) return Result(null, pending = false)
        // A provider the user chose since: the switch is no longer wanted.
        if (value.isNotEmpty()) return Result(null, pending = false)
        return if (enhancedFeedUsable) Result(EnhancedAppPins.ENHANCED_FEED_PACKAGE, pending = false) else Result(null, pending = true)
    }
}
