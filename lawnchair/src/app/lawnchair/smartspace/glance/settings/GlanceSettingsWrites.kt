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
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import com.android.launcher3.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Origami: writes from the Glance size sheet (build 328 "the shared settings aren't doing
 * anything"). Each write runs here, outside the sheet's composition, so closing the sheet never
 * cancels it; it has a deadline ([TIMEOUT_MS]); every write, its time and any failure go to
 * fold.log (tag FoldGlance); a failure tells the user in a short message instead of doing nothing.
 */
object GlanceSettingsWrites {
    private const val TAG = "FoldGlance"

    /** The longest one settings write may take before it counts as failed. */
    const val TIMEOUT_MS = 3_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Runs [write] (named [what] in the log) off the main thread, with a deadline. */
    fun write(context: Context, what: String, write: suspend () -> Unit) {
        val app = context.applicationContext
        val started = SystemClock.uptimeMillis()
        Log.i(TAG, "settings: size sheet writes $what")
        scope.launch {
            val done = runCatching { withTimeoutOrNull(TIMEOUT_MS) { write(); true } }
                .onFailure { Log.w(TAG, "settings: writing $what failed", it) }
                .getOrNull()
            val ms = SystemClock.uptimeMillis() - started
            if (done == true) {
                Log.i(TAG, "settings: wrote $what in $ms ms")
            } else {
                if (done == null) Log.w(TAG, "settings: writing $what didn't finish in $TIMEOUT_MS ms")
                GlanceSettingsErrors.show(app, GlanceSettingsErrors.Kind.SAVE_FAILED)
            }
        }
    }
}

/** The short messages a Glance settings failure shows (at most one every few seconds). */
object GlanceSettingsErrors {
    enum class Kind { SAVE_FAILED, EG_REFUSED }

    private const val MIN_GAP_MS = 3_000L
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var lastAt = 0L

    fun show(context: Context, kind: Kind) {
        val now = SystemClock.uptimeMillis()
        if (now - lastAt < MIN_GAP_MS) return
        lastAt = now
        val res = when (kind) {
            Kind.SAVE_FAILED -> R.string.glance_settings_error_save
            Kind.EG_REFUSED -> R.string.glance_settings_error_eg
        }
        Log.w("FoldGlance", "settings: told the user: ${kind.name}")
        val app = context.applicationContext
        main.post { runCatching { Toast.makeText(app, res, Toast.LENGTH_LONG).show() } }
    }
}
