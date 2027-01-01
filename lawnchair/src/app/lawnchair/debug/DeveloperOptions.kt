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

package app.lawnchair.debug

import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import app.lawnchair.preferences.PreferenceManager
import com.android.launcher3.LauncherPrefs
import com.android.launcher3.R

/**
 * Developer options (About & troubleshooting), hidden by default: tapping the version seven times
 * shows the page's row in Troubleshooting ([VersionTaps]); its "Show developer options" switch
 * hides it again. Stored as pref_enableDebugMenu (shared by both screens, not per screen).
 *
 * While hidden the page and its rows are out of both settings searches (OrigamiRowCondition.DEVELOPER),
 * and its on-screen aids (slow unfold, rest check and frame stats toasts, the dock's trigger strip,
 * component names in Customise) are off, so nothing debug shows with no switch in reach; their
 * values are kept and come back when it is shown again. Log settings (tags, verbose, crash
 * notification) keep working, since Share debug logs (About) uses them.
 */
object DeveloperOptions {
    private const val TAG = "FoldSettings"
    const val KEY_SHOWN = "pref_enableDebugMenu"

    /** One-time step: hidden by default from this build on, also for phones that had it shown. */
    const val KEY_HIDDEN_ONCE = "fold_dev_options_hidden_once"

    fun shown(context: Context): Boolean = runCatching {
        PreferenceManager.getInstance(context).enableDebugMenu.get()
    }.getOrDefault(false)

    fun set(context: Context, on: Boolean) {
        runCatching { PreferenceManager.getInstance(context).enableDebugMenu.set(on) }
        Log.d(TAG, "developer options ${if (on) "shown" else "hidden"}")
    }

    /**
     * Once (process start): Developer options start hidden, even where they were shown before
     * (Alex, 1 Jan 2027). Nothing on the page is reset; seven taps on the version bring it back.
     */
    fun hideOnce(context: Context) {
        runCatching {
            val sp = LauncherPrefs.getPrefs(context.applicationContext ?: context)
            if (sp.getBoolean(KEY_HIDDEN_ONCE, false)) return
            val was = sp.getBoolean(KEY_SHOWN, false)
            sp.edit().putBoolean(KEY_SHOWN, false).putBoolean(KEY_HIDDEN_ONCE, true).apply()
            if (was) Log.i(TAG, "developer options hidden by default (were shown); tap the version 7 times to show")
        }
    }

    /**
     * The one message for the version taps. Android queues every Toast and shows each for its
     * full time, so separate toasts for fast taps fall behind the count; each new one cancels
     * the one before, so it always says the current count.
     */
    private var toast: Toast? = null

    /** A tap on the version in About: counts towards showing Developer options. */
    fun versionTapped(context: Context, taps: VersionTaps) {
        val message = taps.tap(SystemClock.elapsedRealtime(), shown(context)) ?: return
        val text = when (message) {
            is VersionTaps.Message.TapsLeft -> if (message.left == 1) {
                context.getString(R.string.origami_dev_tap_left)
            } else {
                context.getString(R.string.origami_dev_taps_left, message.left)
            }
            VersionTaps.Message.Enabled -> {
                set(context, true)
                context.getString(R.string.origami_dev_unlocked)
            }
            VersionTaps.Message.AlreadyEnabled -> context.getString(R.string.origami_dev_already_on)
        }
        toast?.cancel()
        toast = Toast.makeText(context.applicationContext ?: context, text, Toast.LENGTH_SHORT).also { it.show() }
    }
}
