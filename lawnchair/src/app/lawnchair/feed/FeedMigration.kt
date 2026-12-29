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
import java.io.File
import java.util.concurrent.Executors

/**
 * Origami: moves the saved feed provider off Origami's removed built-in feed
 * ([FeedProviderMigration]) and deletes the built-in feed's own saved data once. Runs on the main
 * thread from the launcher's onCreate, before the overlay client reads the provider. Never throws:
 * old or unreadable saved data leaves the provider as it is.
 */
object FeedMigration {
    private const val TAG = "FoldFeed"
    private const val PREFS = "origami_feed_migration"
    private const val KEY_DONE = "builtin_feed_removed_v1"

    @Volatile private var ran = false

    @JvmStatic
    fun run(context: Context) {
        if (ran) return
        ran = true
        runCatching { migrate(context.applicationContext) }
            .onFailure { Log.w(TAG, "feed provider migration failed; provider left as it is", it) }
    }

    private fun migrate(context: Context) {
        val state = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val done = state.getBoolean(KEY_DONE, false)
        val pref = PreferenceManager.getInstance(context).feedProvider
        val stored = pref.get()
        val isOrigami = OrigamiBuild.isOrigami(context)
        // Only look for Enhanced Feed when the stored value could move.
        val mightMove = stored.trim() == FeedProviderMigration.LEGACY_BUILT_IN_FEED_ID ||
            (stored.isBlank() && isOrigami && !done)
        if (mightMove) {
            val usable = runCatching {
                FeedBridge.getInstance(context).resolveBridge(EnhancedAppPins.ENHANCED_FEED_PACKAGE)?.packageName ==
                    EnhancedAppPins.ENHANCED_FEED_PACKAGE
            }.getOrDefault(false)
            val next = FeedProviderMigration.migrate(stored, isOrigami, done, usable)
            if (next != null && next != stored) {
                pref.set(next)
                Log.i(TAG, "feed provider: built-in feed removed, '${stored.ifEmpty { "(blank)" }}' -> '${next.ifEmpty { "(blank = stock default)" }}' (Enhanced Feed usable=$usable)")
            } else {
                Log.i(TAG, "feed provider: built-in feed removed, keeping '${stored.ifEmpty { "(blank = stock default)" }}' (Enhanced Feed usable=$usable)")
            }
        }
        if (!done) {
            state.edit().putBoolean(KEY_DONE, true).apply()
            deleteBuiltInData(context)
        }
    }

    /**
     * The built-in feed's stories, strip and image caches and its settings except the backdrop
     * opacity; and the removed built-in Glance's card cache, network cache and the credentials it
     * kept (Home Assistant token, Octopus Energy key, Google Home sign-in) with their Keystore keys,
     * which nothing reads any more. Enhanced Glance keeps its own.
     */
    private fun deleteBuiltInData(context: Context) {
        Executors.newSingleThreadExecutor().execute {
            runCatching {
                File(context.noBackupFilesDir, "fold_glance_cards_v1.json").delete()
                File(context.noBackupFilesDir, "fold_glance_cards_v1.json.tmp").delete()
                listOf("home_assistant", "octopus", "google_home").forEach { File(context.noBackupFilesDir, it).deleteRecursively() }
                File(context.cacheDir, "glance_net").deleteRecursively()
                val keyStore = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                listOf("fold_home_assistant_v1", "fold_octopus_v1", "fold_google_home_v1").forEach { alias ->
                    runCatching { if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias) }
                }
                Log.i(TAG, "built-in Glance data deleted (card cache, credentials)")
            }.onFailure { Log.w(TAG, "couldn't delete the built-in Glance's data", it) }
            runCatching {
                listOf(
                    File(context.filesDir, "fold_feed_cache.json"),
                    File(context.filesDir, "fold_feed_cache.json.tmp"),
                    File(context.filesDir, "fold_feed_strip.json"),
                    File(context.filesDir, "fold_feed_strip.json.tmp"),
                    File(context.cacheDir, "fold_feed_images_v2.json"),
                ).forEach { if (it.exists()) it.delete() }
                val prefs = context.getSharedPreferences(FeedStore.PREFS, Context.MODE_PRIVATE)
                val editor = prefs.edit()
                prefs.all.keys.filter { it != FeedStore.KEY_BACKGROUND_OPACITY }.forEach { editor.remove(it) }
                editor.apply()
                Log.i(TAG, "built-in feed data deleted (backdrop opacity kept)")
            }.onFailure { Log.w(TAG, "couldn't delete the built-in feed's data", it) }
        }
    }
}
