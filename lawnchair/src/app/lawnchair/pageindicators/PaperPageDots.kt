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

package app.lawnchair.pageindicators

import android.content.Context
import android.util.Log
import androidx.annotation.VisibleForTesting
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import java.util.Collections
import java.util.WeakHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Origami: Settings › Home screen › Grid › Page dots › "Folded-paper page dots", live.
 *
 * Every page indicator (workspace, folders, the dock's pages, widget picker, Settings previews)
 * registers here when it is made and gets the setting's value back. One collector watches the
 * preference and tells each live indicator when it changes, so the new look shows at once
 * without recreating the launcher. Indicators are held weakly: one that is gone is simply dropped.
 */
object PaperPageDots {

    private const val TAG = "PaperPageDots"

    /** An indicator that draws folded-paper or plain dots. Called on the main thread. */
    fun interface Listener {
        fun onPaperDotsChanged(paper: Boolean)
    }

    private val live: MutableSet<Listener> = Collections.newSetFromMap(WeakHashMap())

    /** The setting as the collector last saw it; null until its first value. */
    @Volatile
    private var known: Boolean? = null

    @Volatile
    private var watching = false

    /** Tests turn the preference collector off, so only their own values reach the indicators. */
    @VisibleForTesting
    @Volatile
    var watchPreference = true

    /**
     * Registers [listener] for changes and returns whether dots are folded paper now. Plain dots
     * when the preferences can't be read (preview or test contexts without them).
     */
    @JvmStatic
    fun register(context: Context, listener: Listener): Boolean {
        add(listener)
        val prefs = try {
            PreferenceManager2.getInstance(context)
        } catch (e: Exception) {
            return known ?: false
        }
        startWatching(prefs)
        known?.let { return it }
        return try {
            prefs.foldPaperPageDots.firstCached(prefs)
        } catch (e: Exception) {
            false
        }
    }

    @JvmStatic
    fun unregister(listener: Listener) {
        synchronized(live) { live.remove(listener) }
    }

    @VisibleForTesting
    fun add(listener: Listener) {
        synchronized(live) { live.add(listener) }
    }

    private fun startWatching(prefs: PreferenceManager2) {
        if (watching || !watchPreference) return
        synchronized(this) {
            if (watching) return
            watching = true
        }
        try {
            CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).launch {
                prefs.foldPaperPageDots.get().distinctUntilChanged().collect { publish(it) }
            }
        } catch (e: Exception) {
            Log.w(TAG, "can't watch the folded-paper dots setting", e)
            watching = false
        }
    }

    /** Stores [paper] and tells every live indicator whose value differs. */
    @VisibleForTesting
    fun publish(paper: Boolean) {
        known = paper
        val targets = synchronized(live) { live.toList() }
        for (listener in targets) {
            try {
                listener.onPaperDotsChanged(paper)
            } catch (e: Exception) {
                Log.w(TAG, "page indicator update failed", e)
            }
        }
    }

    @VisibleForTesting
    fun liveCount(): Int = synchronized(live) { live.size }

    @VisibleForTesting
    fun knownValue(): Boolean? = known

    @VisibleForTesting
    fun resetForTest() {
        synchronized(live) { live.clear() }
        known = null
    }
}
