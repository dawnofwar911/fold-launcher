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

package app.lawnchair.dock

import android.app.AppOpsManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import com.android.launcher3.LauncherPrefs
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Origami Dock: what Settings and the service share. The settings' stored keys (PreferenceManager
 * `origamiDock*`, read raw here so the service needs no launcher objects to start), whether
 * Android's accessibility service is on, Usage access, the disclosure consent and the intents
 * that open Android's screens.
 */
object OrigamiDock {
    const val TAG = "OrigamiDock"

    const val KEY_ENABLED = "pref_origamiDockEnabled"
    const val KEY_TRIGGER = "pref_origamiDockTrigger"
    const val KEY_STRIP_HEIGHT = "pref_origamiDockStripHeight"
    const val KEY_STRIP_WIDTH = "pref_origamiDockStripWidth"
    const val KEY_HANDLE_HINT = "pref_origamiDockHandleHint"
    const val KEY_HOLD_TO_OPEN = "pref_origamiDockHoldToOpen"

    /** Developer options › Show trigger strip: tints the trigger and counts touches outside it. */
    const val KEY_DEBUG_STRIP = "pref_origamiDockDebugStrip"

    /**
     * Origami Dock › Split with Shizuku: the SystemUI shell command (moveToSideStage). A Developer
     * option, off, after build 292 restarted SystemUI with it while a split was up; on by default
     * since build 307 showed it is the only way One UI splits from full screen (guarded by
     * DockWmShellGuard, never while a split is up).
     */
    const val KEY_SHELL_SPLIT = "pref_origamiDockShellSplit"
    const val KEY_SPLIT_COVER = "pref_origamiDockSplitCover"
    const val KEY_PINNED = "pref_origamiDockPinned"

    /** Pinned apps › Custom: its own list ([DockCustomPins]); the Home dock is never touched. */
    const val KEY_CUSTOM_APPS = "pref_origamiDockCustomApps"

    /** Saved app pairs ([DockPairs]). */
    const val KEY_PAIRS = "pref_origamiDockPairs"
    const val KEY_RECENTS = "pref_origamiDockRecents"
    const val KEY_DRAWER_BUTTON = "pref_origamiDockDrawerButton"
    const val KEY_AUTO_HIDE = "pref_origamiDockAutoHide"
    const val KEY_HIDE_KEYBOARD = "pref_origamiDockHideKeyboard"

    /** With the keyboard up: "handle" (side handle above it, default) or "hide" ([DockKeyboardMode]). */
    const val KEY_KEYBOARD_MODE = "pref_origamiDockKeyboardMode"
    const val KEY_HIDE_FULLSCREEN = "pref_origamiDockHideFullscreen"
    const val KEY_HAPTICS = "pref_origamiDockHaptics"
    const val KEY_CONSENT = "pref_origamiDockConsent"

    /** The disclosure text's version (board 07); a new version asks again. */
    const val DISCLOSURE_VERSION = 1

    /** The MRU's own small file (package names and times only), cleared when the dock is turned off. */
    const val MRU_FILE = "origami_dock_recents"
    const val MRU_KEY = "mru"

    /** One UI Home: the recents provider on Samsung, never in Recents, hides the strip when in front. */
    val ONE_UI_HOME = setOf("com.sec.android.app.launcher")
    const val SYSTEM_UI = "com.android.systemui"

    fun prefs(context: Context): SharedPreferences = LauncherPrefs.getPrefs(context)

    /** The settings as the service uses them. */
    data class DockSettings(
        val enabled: Boolean,
        val trigger: DockTrigger,
        val stripHeightDp: Int,
        val stripWidthPercent: Int,
        val handleHint: Boolean,
        val holdToOpen: Boolean,
        val debugStrip: Boolean,
        val shellSplit: Boolean,
        val splitCover: Boolean = true,
        val recents: Int,
        val drawerButton: Boolean,
        val autoHideSeconds: Int,
        val useWindowList: Boolean,
        val keyboardMode: DockKeyboardMode,
        val hideFullscreen: Boolean,
        val haptics: Boolean,
        val pinnedMode: DockPinnedMode = DockPinnedMode.HOME,
    )

    fun settings(context: Context): DockSettings {
        val sp = prefs(context)
        return DockSettings(
            enabled = sp.getBoolean(KEY_ENABLED, false),
            trigger = DockTrigger.of(sp.getString(KEY_TRIGGER, DockTrigger.BOTTOM.id)),
            stripHeightDp = DockGeometry.clampHeightDp(intOf(sp, KEY_STRIP_HEIGHT, DockGeometry.STRIP_HEIGHT_DEFAULT_DP)),
            stripWidthPercent = DockGeometry.clampWidthPercent(intOf(sp, KEY_STRIP_WIDTH, DockGeometry.STRIP_WIDTH_DEFAULT_PERCENT)),
            handleHint = sp.getBoolean(KEY_HANDLE_HINT, false),
            holdToOpen = sp.getBoolean(KEY_HOLD_TO_OPEN, false),
            // Developer options › Show trigger strip, only while Developer options are shown
            debugStrip = sp.getBoolean(KEY_DEBUG_STRIP, false) &&
                sp.getBoolean(app.lawnchair.debug.DeveloperOptions.KEY_SHOWN, false),
            shellSplit = sp.getBoolean(KEY_SHELL_SPLIT, true),
            splitCover = sp.getBoolean(KEY_SPLIT_COVER, true),
            recents = intOf(sp, KEY_RECENTS, 3).coerceIn(0, 5),
            drawerButton = sp.getBoolean(KEY_DRAWER_BUTTON, true),
            autoHideSeconds = intOf(sp, KEY_AUTO_HIDE, DockAutoHide.DEFAULT_SECONDS),
            useWindowList = sp.getBoolean(KEY_HIDE_KEYBOARD, true),
            keyboardMode = DockKeyboardMode.of(sp.getString(KEY_KEYBOARD_MODE, DockKeyboardMode.HANDLE.id)),
            hideFullscreen = sp.getBoolean(KEY_HIDE_FULLSCREEN, true),
            haptics = sp.getBoolean(KEY_HAPTICS, true),
            pinnedMode = DockPinnedMode.of(sp.getString(KEY_PINNED, DockPinnedMode.HOME.id)),
        )
    }

    private fun intOf(sp: SharedPreferences, key: String, def: Int): Int = try {
        sp.getInt(key, def)
    } catch (_: ClassCastException) {
        runCatching { sp.getFloat(key, def.toFloat()).toInt() }.getOrDefault(def)
    }

    fun customApps(context: Context): List<String> = DockCustomPins.decode(prefs(context).getString(KEY_CUSTOM_APPS, ""))

    fun setCustomApps(context: Context, list: List<String>) {
        prefs(context).edit().putString(KEY_CUSTOM_APPS, DockCustomPins.encode(list)).apply()
    }

    fun pairs(context: Context): List<DockPair> = DockPairs.decode(prefs(context).getString(KEY_PAIRS, ""))

    fun setPairs(context: Context, pairs: List<DockPair>) {
        prefs(context).edit().putString(KEY_PAIRS, DockPairs.encode(pairs)).apply()
    }

    fun serviceComponent(context: Context): ComponentName = ComponentName(context, OrigamiDockService::class.java)

    /** Whether Android's accessibility service for the dock is turned on (Settings › Accessibility). */
    fun isServiceEnabled(context: Context): Boolean = runCatching {
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val me = serviceComponent(context)
        enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
    }.getOrDefault(false)

    /** TalkBack (touch exploration) is on: the strip is off, Settings says why. */
    fun isTouchExploration(context: Context): Boolean = runCatching {
        context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true
    }.getOrDefault(false)

    fun hasUsageAccess(context: Context): Boolean = runCatching {
        val ops = context.getSystemService(AppOpsManager::class.java) ?: return false
        @Suppress("DEPRECATION")
        ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    fun hasConsent(context: Context): Boolean = prefs(context).getString(KEY_CONSENT, "").orEmpty()
        .substringBefore('@').toIntOrNull() == DISCLOSURE_VERSION

    /** What the consent is stored as: the text version and the date it was agreed to. */
    fun consentValue(now: Long = System.currentTimeMillis()): String =
        "$DISCLOSURE_VERSION@" + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))

    /** Opens Android's screen for the dock's accessibility service (or the list, if that fails). */
    fun openAccessibilitySettings(context: Context) {
        val component = serviceComponent(context).flattenToString()
        val detail = Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
            .putExtra(Intent.EXTRA_COMPONENT_NAME, component)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val list = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // Fragment arguments highlight the row on the list where the detail screen isn't there
        val bundle = android.os.Bundle().apply { putString(":settings:fragment_args_key", component) }
        list.putExtra(":settings:fragment_args_key", component).putExtra(":settings:show_fragment_args", bundle)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) context.startActivity(detail) else context.startActivity(list)
        } catch (_: ActivityNotFoundException) {
            runCatching { context.startActivity(list) }
        } catch (_: SecurityException) {
            runCatching { context.startActivity(list) }
        }
    }

    fun openUsageAccessSettings(context: Context) {
        val app = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val list = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(app)
        } catch (_: Exception) {
            runCatching { context.startActivity(list) }
        }
    }

    /** Turning the dock off clears what it remembered (§10). */
    fun clearRecents(context: Context) {
        context.getSharedPreferences(MRU_FILE, Context.MODE_PRIVATE).edit().clear().apply()
    }
}
