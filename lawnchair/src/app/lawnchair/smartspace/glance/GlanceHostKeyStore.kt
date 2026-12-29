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

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import app.lawnchair.util.LegacyGlanceFeedData
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Origami: the host key EnhancedGlanceAppClient hands to Enhanced Glance (`set_host_key`), so
 * automations set up with Origami's old Glance API key (Home Assistant, Tasker) keep posting
 * straight to Enhanced Glance. Origami no longer takes or forwards posts itself, and no longer
 * shows or makes a key: the cards API lives in Enhanced Glance (docs/ENHANCED_APPS.md).
 *
 * One-time tidy on first read: the old "Allow apps to post" switch and trusted-senders list are
 * deleted. A key that was only ever stored while that switch was off was never handed over, so
 * nobody uses it, and it is deleted too; then nothing is handed over (an empty key clears it).
 */
class GlanceHostKeyStore private constructor(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences(LegacyGlanceFeedData.GLANCE_API_PREFS, Context.MODE_PRIVATE)

    private val _key = MutableStateFlow(migrate())

    /** The key to hand over, or "" for none. */
    val key: StateFlow<String> = _key.asStateFlow()

    private fun migrate(): String {
        val legacy = LegacyGlanceFeedData.GLANCE_API_RELAY_KEYS.filter { prefs.contains(it) }
        if (legacy.isNotEmpty()) {
            val wasAllowed = prefs.getBoolean(LegacyGlanceFeedData.GLANCE_API_ALLOW_KEY, false)
            val edit = prefs.edit()
            legacy.forEach { edit.remove(it) }
            if (!wasAllowed) edit.remove(KEY_KEY)
            edit.apply()
            Log.i(TAG, "old Glance API settings deleted${if (wasAllowed) "; host key kept" else " with the unused key"}")
        }
        return prefs.getString(KEY_KEY, null)?.trim().orEmpty()
    }

    companion object {
        private const val TAG = "OrigamiHostKey"
        private const val KEY_KEY = LegacyGlanceFeedData.GLANCE_API_HOST_KEY

        @Volatile private var instance: GlanceHostKeyStore? = null

        fun get(context: Context): GlanceHostKeyStore = instance ?: synchronized(this) {
            instance ?: GlanceHostKeyStore(context.applicationContext).also { instance = it }
        }
    }
}
