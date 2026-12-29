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

import android.content.Context
import android.util.Log
import app.lawnchair.FeedBridge
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.util.EnhancedAppPins
import app.lawnchair.util.OrigamiBuild

/**
 * Origami: moves the saved feed provider off Origami's removed built-in feed
 * ([FeedProviderMigration]) to Enhanced Feed: at once when it is installed and trusted, else the
 * first time it is (checked on every launch and when a package is installed). Runs on the main
 * thread from the launcher's onCreate, before the overlay client reads the provider. Never throws.
 * The built-in feed's own data is handed to Enhanced Feed and deleted by
 * app.lawnchair.handover.OrigamiHandover, never here.
 */
object FeedMigration {
    private const val TAG = "FoldFeed"
    private const val PREFS = "origami_feed_migration"
    private const val KEY_DONE = "builtin_feed_removed_v1"
    private const val KEY_PENDING = "switch_to_enhanced_feed_pending"

    @JvmStatic
    fun run(context: Context) {
        runCatching { migrate(context.applicationContext) }
            .onFailure { Log.w(TAG, "feed provider migration failed; provider left as it is", it) }
    }

    /** Whether Origami is still waiting to switch the -1 page to Enhanced Feed (for the install offer). */
    fun switchPending(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_PENDING, false)

    private fun migrate(context: Context) {
        val state = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val done = state.getBoolean(KEY_DONE, false)
        val pending = state.getBoolean(KEY_PENDING, false)
        val pref = PreferenceManager.getInstance(context).feedProvider
        val stored = pref.get()
        val isOrigami = OrigamiBuild.isOrigami(context)
        val mightMove = stored.trim() == FeedProviderMigration.LEGACY_BUILT_IN_FEED_ID ||
            (stored.isBlank() && isOrigami && !done) || pending
        if (!mightMove) {
            if (!done) state.edit().putBoolean(KEY_DONE, true).apply()
            return
        }
        val usable = runCatching {
            FeedBridge.getInstance(context).resolveBridge(EnhancedAppPins.ENHANCED_FEED_PACKAGE)?.packageName ==
                EnhancedAppPins.ENHANCED_FEED_PACKAGE
        }.getOrDefault(false)
        val result = FeedProviderMigration.migrate(stored, isOrigami, done, pending, usable)
        if (result.value != null && result.value != stored) {
            pref.set(result.value)
            Log.i(TAG, "feed provider: '${stored.ifEmpty { "(blank)" }}' -> '${result.value.ifEmpty { "(blank = stock default)" }}' (Enhanced Feed usable=$usable)")
        } else {
            Log.i(TAG, "feed provider: keeping '${stored.ifEmpty { "(blank = stock default)" }}' (Enhanced Feed usable=$usable, switch pending=${result.pending})")
        }
        state.edit().putBoolean(KEY_DONE, true).putBoolean(KEY_PENDING, result.pending).apply()
    }
}
