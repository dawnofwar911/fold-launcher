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

package app.lawnchair.util

import android.content.Context
import android.util.Log
import app.lawnchair.FeedBridge
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.preferences2.PreferenceManager2
import java.io.File
import java.security.KeyStore
import kotlinx.coroutines.runBlocking

/**
 * Origami: deletes, once, what the removed built-in Glance and -1 feed left behind
 * ([LegacyGlanceFeedData]): their settings, encrypted sign-ins and Keystore keys, feed store and
 * caches. All of it was handed to Enhanced Glance / Enhanced Feed before this build. Runs on its
 * own thread; every step is guarded and logged under [TAG] (names only, never a value). Never throws.
 */
object LegacyGlanceFeedCleanup {
    const val TAG = "OrigamiCleanup"

    private const val STATE = "origami_cleanup"
    private const val KEY_DONE = "legacy_glance_feed_deleted_v1"

    @Volatile private var started = false

    /** From the launcher's onCreate, before the overlay client reads the provider. Main thread, cheap. */
    @JvmStatic
    fun fixFeedProvider(context: Context) {
        runCatching {
            val pref = PreferenceManager.getInstance(context).feedProvider
            val stored = pref.get()
            if (stored.trim() != LegacyGlanceFeedData.LEGACY_BUILT_IN_FEED_ID) return
            val usable = runCatching {
                FeedBridge.getInstance(context).resolveBridge(EnhancedAppPins.ENHANCED_FEED_PACKAGE)?.packageName ==
                    EnhancedAppPins.ENHANCED_FEED_PACKAGE
            }.getOrDefault(false)
            val next = LegacyGlanceFeedData.feedProviderFor(stored, usable) ?: return
            pref.set(next)
            Log.i(TAG, "feed provider: built-in feed -> '${next.ifEmpty { "(blank = stock default)" }}'")
        }.onFailure { Log.w(TAG, "feed provider check failed; left as it is", it) }
    }

    /** Deletes the leftovers on a side thread, once per install. */
    @JvmStatic
    fun runOnce(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        runCatching {
            Thread({ runCatching { cleanUp(app) }.onFailure { Log.w(TAG, "cleanup failed", it) } }, TAG).start()
        }.onFailure { Log.w(TAG, "couldn't start the cleanup", it) }
    }

    private fun cleanUp(context: Context) {
        val state = context.getSharedPreferences(STATE, Context.MODE_PRIVATE)
        if (state.getBoolean(KEY_DONE, false)) return
        val deleted = mutableListOf<String>()

        runCatching {
            val keys = LegacyGlanceFeedData.PREF_KEYS.flatMap { listOf(it, it + ScreenScope.INNER_SUFFIX) }.toSet()
            runBlocking { PreferenceManager2.getInstance(context).removeRawKeys(keys) }
        }.onFailure { Log.w(TAG, "couldn't delete the old Glance settings", it) }

        val keyStore = runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) } }.getOrNull()
        LegacyGlanceFeedData.CREDENTIAL_STORES.forEach { (dir, alias) ->
            runCatching {
                val folder = File(context.noBackupFilesDir, dir)
                if (folder.exists() && folder.deleteRecursively()) deleted += "$dir sign-in"
                if (keyStore?.containsAlias(alias) == true) {
                    keyStore.deleteEntry(alias)
                    deleted += "$alias key"
                }
            }.onFailure { Log.w(TAG, "couldn't delete the $dir sign-in", it) }
        }

        LegacyGlanceFeedData.PREFS_FILES.forEach { name ->
            runCatching { if (context.deleteSharedPreferences(name)) deleted += name }
                .onFailure { Log.w(TAG, "couldn't delete $name", it) }
        }
        runCatching {
            val api = context.getSharedPreferences(LegacyGlanceFeedData.GLANCE_API_PREFS, Context.MODE_PRIVATE)
            if (api.contains(LegacyGlanceFeedData.GLANCE_API_CARDS_KEY)) {
                api.edit().remove(LegacyGlanceFeedData.GLANCE_API_CARDS_KEY).apply()
                deleted += "posted cards"
            }
        }

        fun delete(dir: File, names: List<String>) = names.forEach { name ->
            runCatching {
                val f = File(dir, name)
                if (f.exists() && f.deleteRecursively()) deleted += name
            }
        }
        delete(context.noBackupFilesDir, LegacyGlanceFeedData.NO_BACKUP_FILES)
        delete(context.filesDir, LegacyGlanceFeedData.FILES)
        delete(context.cacheDir, LegacyGlanceFeedData.CACHE_FILES)

        state.edit().putBoolean(KEY_DONE, true).apply()
        Log.i(TAG, "built-in Glance/feed leftovers deleted: ${deleted.joinToString().ifEmpty { "none left" }}")
    }
}
