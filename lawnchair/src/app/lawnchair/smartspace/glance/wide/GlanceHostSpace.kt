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

package app.lawnchair.smartspace.glance.wide

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import dev.dawnofwar911.core.protocol.GlanceHost
import dev.dawnofwar911.core.protocol.GlanceWide
import dev.dawnofwar911.core.protocol.Packages
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Origami: glance-wide v1, Origami's side of "where and how big". The Glance views report the
 * space they draw in ([report], per surface: the inner screen and the cover), the Enhanced Glance
 * client sends it to the app (setHostSpace) whenever it changes, and [GlanceHostProvider] answers
 * "is Origami hosting Enhanced Glance?" for the app's settings (with [GlanceHost.ACTION_HOST_CHANGED]
 * on a change). All state is kept here, in memory, for the launcher's process.
 */
object GlanceHostSpace {
    private const val TAG = "FoldGlance"
    private const val BROADCAST_DELAY_MS = 1_000L

    data class Snapshot(
        val generation: Long,
        val hosting: Boolean,
        val wideAllowed: Boolean,
        val surfaces: List<GlanceWideModel.Space>,
        val updatedAt: Long,
    ) {
        val active: GlanceWideModel.Space? get() = surfaces.firstOrNull { it.active }
    }

    private val lock = Any()
    private val surfaces = LinkedHashMap<String, GlanceWideModel.Space>()
    private var hosting = false
    private var wideAllowed = true
    private var generation = 0L

    private val _snapshot = MutableStateFlow(Snapshot(0L, false, true, emptyList(), 0L))

    /** The space as Origami last saw it; a new value on every real change (sizes to the whole dp). */
    val snapshot: StateFlow<Snapshot> = _snapshot.asStateFlow()

    @Volatile private var appContext: Context? = null
    private val main = Handler(Looper.getMainLooper())
    private val broadcast = Runnable { sendChanged() }

    /** A Glance view on [space]'s surface measured itself; it is the active surface now. */
    fun report(context: Context, space: GlanceWideModel.Space) {
        appContext = context.applicationContext
        val changed = synchronized(lock) {
            val old = surfaces[space.surface]
            val othersActive = surfaces.values.any { it.surface != space.surface && it.active }
            if (old != null && old.sameAs(space) && !othersActive) return
            if (space.active) {
                for ((k, v) in surfaces.toList()) if (k != space.surface && v.active) surfaces[k] = v.copy(active = false)
            }
            surfaces[space.surface] = space
            publishLocked()
            true
        }
        if (changed) {
            Log.d(TAG, "wide: space ${space.surface} ${Math.round(space.widthDp)}x${Math.round(space.heightDp)} dp, ${space.rows} rows (gen $generation)")
            scheduleBroadcast()
        }
    }

    /** Whether Origami draws Enhanced Glance's cards (its provider, At a Glance on) and allows wide. */
    fun setHostState(context: Context, hosting: Boolean, wideAllowed: Boolean) {
        appContext = context.applicationContext
        synchronized(lock) {
            if (this.hosting == hosting && this.wideAllowed == wideAllowed && generation > 0L) return
            this.hosting = hosting
            this.wideAllowed = wideAllowed
            publishLocked()
        }
        Log.i(TAG, "wide: host state hosting=$hosting wideAllowed=$wideAllowed")
        scheduleBroadcast()
    }

    private fun publishLocked() {
        generation++
        _snapshot.value = Snapshot(generation, hosting, wideAllowed, surfaces.values.toList(), System.currentTimeMillis())
    }

    /** The setHostSpace Bundle for [s]. */
    fun spaceBundle(host: String, s: Snapshot = snapshot.value): Bundle =
        GlanceWideBundles.bundle(GlanceWideModel.spaceTree(host, s.hosting, s.wideAllowed, s.generation, s.surfaces))

    /** The GlanceHost getHost reply. */
    fun hostBundle(): Bundle {
        val s = snapshot.value
        return Bundle().apply {
            putInt(GlanceHost.KEY_VERSION, GlanceHost.VERSION)
            putString(GlanceHost.KEY_CONTRACT, GlanceWide.CONTRACT)
            putInt(GlanceHost.KEY_CONTRACT_VERSION, GlanceWide.VERSION)
            putBoolean(GlanceHost.KEY_HOSTING, s.hosting)
            putBoolean(GlanceHost.KEY_WIDE_ALLOWED, s.wideAllowed)
            putLong(GlanceHost.KEY_UPDATED_AT, maxOf(s.updatedAt, settingsUpdatedAt))
            putParcelableArrayList(
                GlanceWide.KEY_SURFACES,
                ArrayList(s.surfaces.map { GlanceWideBundles.bundle(GlanceWideModel.surfaceTree(it)) }),
            )
        }
    }

    @Volatile private var settingsUpdatedAt = 0L

    /**
     * glance-settings v1: one of Origami's Glance size / look settings changed (rows, width,
     * placement, plate, wide layouts): tell Enhanced Glance so its read-only copy follows.
     */
    fun hostSettingsChanged(context: Context) {
        appContext = context.applicationContext
        settingsUpdatedAt = System.currentTimeMillis()
        Log.d(TAG, "settings: host settings changed, telling Enhanced Glance")
        main.post { scheduleBroadcast() }
    }

    private fun scheduleBroadcast() {
        main.removeCallbacks(broadcast)
        main.postDelayed(broadcast, BROADCAST_DELAY_MS)
    }

    private fun sendChanged() {
        val ctx = appContext ?: return
        runCatching {
            ctx.sendBroadcast(
                Intent(GlanceHost.ACTION_HOST_CHANGED)
                    .setPackage(Packages.ENHANCED_GLANCE)
                    .putExtra(GlanceHost.KEY_UPDATED_AT, maxOf(snapshot.value.updatedAt, settingsUpdatedAt)),
            )
        }.onFailure { Log.w(TAG, "wide: host-changed broadcast failed", it) }
    }
}
