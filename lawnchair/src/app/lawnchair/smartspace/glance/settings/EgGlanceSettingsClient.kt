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

package app.lawnchair.smartspace.glance.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import app.lawnchair.smartspace.glance.app.EnhancedGlanceAppClient
import app.lawnchair.smartspace.glance.settings.GlanceSettingsContract as C
import app.lawnchair.smartspace.glance.wide.GlanceWideBundles
import app.lawnchair.util.EnhancedAppLinks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Origami: reads and writes Enhanced Glance's own Glance settings over glance-settings v1 (EG's
 * `<package>.glancesettings` provider), so Origami's At a Glance page shows EG's layout options
 * beside Origami's size and look while it hosts EG.
 *
 * Tolerant by design: an Enhanced Glance without the provider (older builds), another version, a
 * provider in another package, an untrusted signature, an exception or a slow answer all read as
 * [State.Unsupported], and Settings falls back to today's "open Enhanced Glance" links.
 */
object EgGlanceSettingsClient {
    private const val TAG = "FoldGlance"

    sealed interface State {
        data object Unknown : State
        data object Unsupported : State
        data class Ready(val schema: GlanceSettingsModel.Schema) : State
    }

    /**
     * The longest Settings waits for Enhanced Glance's provider. A binder call can't be cancelled,
     * so it runs on [ipc] and Settings stops waiting after this (build 328: never hang on EG).
     */
    const val CALL_TIMEOUT_MS = 2_500L

    /** Where provider calls run, outside any screen's scope, so a closed sheet never cancels a write. */
    private val ipc = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow<State>(State.Unknown)
    val state: StateFlow<State> = _state.asStateFlow()

    private fun pkg(context: Context) = EnhancedGlanceAppClient.get(context).appPackage()

    private fun uri(pkg: String) = Uri.parse("content://$pkg${C.AUTHORITY_SUFFIX}")

    /** The provider is EG's own (same package) and EG is trusted (pinned signature, API v1+). */
    private fun trusted(context: Context, pkg: String): Boolean = runCatching {
        val info = context.packageManager.resolveContentProvider(pkg + C.AUTHORITY_SUFFIX, 0) ?: return false
        info.packageName == pkg && EnhancedGlanceAppClient.get(context).isUsableNow()
    }.getOrDefault(false)

    private fun request(context: Context): Bundle = Bundle().apply {
        putInt(C.KEY_VERSION, C.VERSION)
        putString(C.KEY_HOST, context.packageName)
    }

    private fun callNow(context: Context, method: String, extras: Bundle): Map<String, Any?>? {
        val pkg = pkg(context)
        if (!trusted(context, pkg)) {
            Log.w(TAG, "settings: $method skipped, $pkg has no trusted glancesettings provider")
            return null
        }
        return runCatching {
            val reply = context.contentResolver.call(uri(pkg), method, null, extras)
            if (reply == null) Log.w(TAG, "settings: $method answered null by $pkg (refused or failed there)")
            GlanceWideBundles.tree(reply, EgGlanceSettingsClient::class.java.classLoader!!)
        }.onFailure { Log.w(TAG, "settings: $method failed", it) }.getOrNull()
    }

    /** [callNow] with a deadline ([CALL_TIMEOUT_MS]): null when it fails or takes too long. */
    private suspend fun call(context: Context, method: String, extras: Bundle): Map<String, Any?>? {
        val started = System.currentTimeMillis()
        val pending = ipc.async { callNow(context, method, extras) }
        val reply = withTimeoutOrNull(CALL_TIMEOUT_MS) { pending.await() }
        if (reply == null && pending.isActive) {
            Log.w(TAG, "settings: $method timed out after ${CALL_TIMEOUT_MS} ms (Enhanced Glance didn't answer)")
        } else {
            Log.d(TAG, "settings: $method took ${System.currentTimeMillis() - started} ms")
        }
        return reply
    }

    /** Reads EG's schema again (Settings resume, EG's change broadcast). */
    suspend fun refresh(context: Context): State = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val schema = GlanceSettingsModel.parse(call(app, C.METHOD_GET_SETTINGS, request(app)))
        val next = if (schema != null) State.Ready(schema) else State.Unsupported
        if (next != _state.value) Log.d(TAG, "settings: Enhanced Glance glance-settings ${if (schema != null) "v1, revision ${schema.revision}" else "not supported (links only)"}")
        _state.value = next
        next
    }

    /**
     * Sets EG's [key] to [value] (a choice's String or a switch's Boolean): shown at once, then the
     * schema EG answers with (or a fresh read) replaces it. False when EG refused it.
     */
    suspend fun set(context: Context, key: String, value: Any): Boolean {
        val app = context.applicationContext
        // On [ipc]: closing the page or sheet mid-write doesn't cancel it
        val ok = ipc.async { setNow(app, key, value) }.await()
        if (!ok) GlanceSettingsErrors.show(app, GlanceSettingsErrors.Kind.EG_REFUSED)
        return ok
    }

    private suspend fun setNow(app: Context, key: String, value: Any): Boolean {
        val before = _state.value
        (before as? State.Ready)?.let { _state.value = State.Ready(GlanceSettingsModel.withValue(it.schema, key, value)) }
        val extras = request(app).apply {
            putString(C.KEY_KEY, key)
            when (value) {
                is Boolean -> putBoolean(C.KEY_VALUE, value)
                else -> putString(C.KEY_VALUE, value.toString())
            }
            (_state.value as? State.Ready)?.let { putLong(C.KEY_REVISION, it.schema.revision) }
        }
        val reply = call(app, C.METHOD_SET_SETTING, extras)
        val ok = reply?.get(C.KEY_OK) as? Boolean ?: false
        if (!ok) {
            Log.w(TAG, "settings: Enhanced Glance didn't take $key=$value (${reply?.get(C.KEY_ERROR) ?: "no answer"})")
        } else {
            Log.i(TAG, "settings: Enhanced Glance set $key=$value")
        }
        // setSetting answers with the whole schema; otherwise put back what was shown and read it again
        val schema = GlanceSettingsModel.parse(reply)
        if (schema != null) {
            _state.value = State.Ready(schema)
        } else {
            if (!ok) _state.value = before
            refresh(app)
        }
        return ok
    }

    /**
     * Opens Enhanced Glance's own settings at [section] (glance-settings v1), or its settings
     * screen on an older build.
     */
    fun open(context: Context, section: String?) {
        val pkg = pkg(context)
        val intent = Intent(C.ACTION_OPEN_EG_SETTINGS).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (section != null) intent.putExtra(C.EXTRA_SECTION, section)
        val resolves = runCatching { context.packageManager.resolveActivity(intent, 0) != null }.getOrDefault(false)
        val opened = resolves && runCatching { context.startActivity(intent); true }.getOrDefault(false)
        if (!opened) EnhancedAppLinks.openSettings(context, pkg)
    }
}
