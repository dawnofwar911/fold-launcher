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

package app.lawnchair.smartspace.glance.app

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.smartspace.glance.wide.GlanceHostSpace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * Origami: the one source of truth for "Enhanced Glance is the Glance source" ([EgGlanceGating.isActive]:
 * chosen as the provider, and installed, signed by a pinned key, API v1+). Every EG-only hosting
 * setting reads it: GlancePlacement (placement, height) for the layout, Settings to show or hide
 * the rows ([rememberEgGlanceActive]), and settings search.
 *
 * It follows the provider choice and the app's install state (Enhanced Glance's package added,
 * removed, updated) live. When it changes, the workspace is reloaded once so the Glance's rows,
 * widget and every-page overlay follow (GlancePlacementMigration runs on the load). A drop while
 * Enhanced Glance is still chosen is applied only if it is still true after [SETTLE_MS], so an app
 * update (removed, then added again) never moves the home layout.
 *
 * The first read is synchronous (the provider pref from the cache, the app from the package
 * manager), so the loader gets the right placement on a cold start before anything is collected.
 */
object EgGlanceState {

    private const val TAG = "FoldGlance"
    private const val SETTLE_MS = 3_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _active = MutableStateFlow(false)

    @Volatile private var started = false

    /** Whether Enhanced Glance is the Glance source now. Cheap after the first call. */
    @JvmStatic
    fun isActive(context: Context): Boolean {
        ensureStarted(context)
        return _active.value
    }

    /** [isActive] as a flow (for Settings and anything that redraws on a change). */
    @JvmStatic
    fun active(context: Context): StateFlow<Boolean> {
        ensureStarted(context)
        return _active.asStateFlow()
    }

    private fun readNow(context: Context, mode: String): Boolean =
        EgGlanceGating.isActive(mode, EnhancedGlanceAppClient.get(context).isUsableNow())

    private fun ensureStarted(context: Context) {
        if (started) return
        synchronized(this) {
            if (started) return
            val app = context.applicationContext
            val prefs2 = PreferenceManager2.getInstance(app)
            _active.value = runCatching { readNow(app, prefs2.smartspaceMode.firstCached(prefs2).toString()) }
                .getOrDefault(false)
            started = true
            Log.i(TAG, "eg-glance: source active=${_active.value}")
            watch(app, prefs2)
        }
    }

    private fun watch(app: Context, prefs2: PreferenceManager2) {
        val client = EnhancedGlanceAppClient.get(app)
        // glance-settings v1: Enhanced Glance shows Origami's size settings read-only; tell it on a change
        scope.launch {
            combine(
                prefs2.glanceHeight.get(),
                prefs2.glanceWidth.get(),
                prefs2.glancePlacement.get(),
                prefs2.glanceWideInner.get(),
            ) { rows, width, placement, wide -> listOf(rows, width, placement.toString(), wide) }
                .distinctUntilChanged()
                .drop(1)
                .collect { GlanceHostSpace.hostSettingsChanged(app) }
        }
        scope.launch {
            // installed only signals a package change (it starts false until the client has
            // checked); the value itself is read again from the package manager.
            combine(prefs2.smartspaceMode.get(), client.installed) { mode, _ -> mode.toString() }
                .collect { mode ->
                    var now = readNow(app, mode)
                    val was = _active.value
                    if (EgGlanceGating.needsSettle(was, now, mode)) {
                        delay(SETTLE_MS)
                        now = readNow(app, prefs2.smartspaceMode.firstCached(prefs2).toString())
                    }
                    if (now == _active.value) return@collect
                    _active.value = now
                    Log.i(TAG, "eg-glance: source active=$now (provider $mode), reloading home for the Glance layout")
                    runCatching { prefs2.reloadWorkspace() }
                        .onFailure { Log.w(TAG, "eg-glance: couldn't reload home", it) }
                }
        }
    }
}

/** Origami: [EgGlanceState.isActive], redrawn when it changes (EG-only hosting rows in Settings). */
@Composable
fun rememberEgGlanceActive(): Boolean {
    val context = LocalContext.current
    val active by EgGlanceState.active(context).collectAsState()
    return active
}
