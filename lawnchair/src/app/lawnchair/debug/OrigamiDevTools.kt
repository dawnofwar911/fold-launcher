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

package app.lawnchair.debug

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.format.DateUtils
import android.util.Log
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.core.content.edit
import app.lawnchair.FeedBridge
import app.lawnchair.LawnchairApp
import app.lawnchair.blur.LiveWallpaperCapture
import app.lawnchair.nexuslauncher.OverlayCallbackImpl
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.util.EnhancedAppIdentity
import app.lawnchair.util.EnhancedAppPins
import com.android.launcher3.BuildConfig
import com.android.launcher3.LauncherPrefs
import com.android.launcher3.R
import com.android.launcher3.util.OnboardingPrefs
import com.android.systemui.shared.system.BlurUtils
import dev.dawnofwar911.core.protocol.LauncherColors
import java.util.Locale

/**
 * Origami: what Settings › About & troubleshooting › Developer options does outside its page
 * (work/settings-design/developer-audit.md): the rest-check and frame-stats toasts FoldMotion and
 * OverlayScrollFrames raise, the Diagnostics rows' readings (feed and overlay, colours provider,
 * device capabilities), Reset tips, and the release-build defaults. Nothing here may throw into
 * its caller.
 */
object OrigamiDevTools {
    private const val TAG = "FoldLog"

    private val main by lazy { Handler(Looper.getMainLooper()) }

    // ---- Release builds ----

    /**
     * At start: release builds never trust any feed app ("Trust any feed app" is a debug-build
     * row, and FeedBridge ignores the setting in release builds too), so a value left on by an
     * older build is cleared.
     */
    @JvmStatic
    fun enforceReleaseDefaults(context: Context) {
        if (BuildConfig.DEBUG) return
        runCatching {
            val sp = LauncherPrefs.getPrefs(context)
            if (sp.getBoolean("pref_ignoreFeedWhitelist", false)) {
                sp.edit { putBoolean("pref_ignoreFeedWhitelist", false) }
                Log.i(TAG, "release build: Trust any feed app was on, turned off")
            }
        }
    }

    // ---- Toasts ----

    // Only while Developer options are shown (DeveloperOptions): hidden, the toasts are off
    private fun enabled(context: Context, pick: (PreferenceManager) -> Boolean): Boolean = try {
        val prefs = PreferenceManager.getInstance(context)
        prefs.enableDebugMenu.get() && pick(prefs)
    } catch (t: Throwable) {
        false
    }

    private fun toast(context: Context, text: String) {
        val app = context.applicationContext ?: context
        val show = Runnable { runCatching { Toast.makeText(app, text, Toast.LENGTH_SHORT).show() } }
        if (Looper.myLooper() == Looper.getMainLooper()) show.run() else main.post(show)
    }

    /** FoldMotion's rest check after an unfold: [off] of [checked] views not at rest. */
    @JvmStatic
    fun restCheck(context: Context, checked: Int, off: Int) {
        if (!enabled(context) { it.debugRestCheckToast.get() }) return
        val text = if (off == 0) {
            context.getString(R.string.origami_dev_rest_ok, checked)
        } else {
            context.getString(R.string.origami_dev_rest_off, off, checked)
        }
        toast(context, text)
    }

    /** An unfold's or a feed swipe's frames (UnfoldFrameTiming): frames, janky, worst. */
    @JvmStatic
    fun frameStats(context: Context, @StringRes what: Int, frames: Int, janky: Int, worstMs: Float) {
        if (frames <= 0 || !enabled(context) { it.debugFrameStatsToast.get() }) return
        val worst = String.format(Locale.US, "%.1f", worstMs)
        toast(context, context.getString(R.string.origami_dev_frames, context.getString(what), frames, janky, worst))
    }

    // ---- Diagnostics ----

    /** "Enhanced Feed · bound · trusted key", the Feed and overlay row's summary. */
    fun feedSummary(context: Context): String = try {
        val parts = ArrayList<String>()
        val enabled = runCatching { PreferenceManager2.getInstance(context).enableFeed.firstCached() }.getOrDefault(true)
        val pkg = runCatching { FeedBridge.getInstance(context).resolveBridge()?.packageName }.getOrNull()
        if (pkg == null) {
            parts += context.getString(R.string.origami_dev_feed_none)
        } else {
            parts += appLabel(context, pkg)
            if (!enabled) parts += context.getString(R.string.origami_dev_feed_off)
            parts += context.getString(
                if (OverlayCallbackImpl.overlayAttached) R.string.origami_dev_feed_bound else R.string.origami_dev_feed_not_bound,
            )
            if (pkg == EnhancedAppPins.ENHANCED_FEED_PACKAGE) {
                val trusted = EnhancedAppIdentity.isTrusted(context, pkg, EnhancedAppPins.ENHANCED_FEED, "FoldFeed")
                parts += context.getString(if (trusted) R.string.origami_dev_feed_trusted else R.string.origami_dev_feed_untrusted)
            }
            val last = OverlayCallbackImpl.lastScrollUptime
            if (last > 0L) {
                val ago = DateUtils.formatElapsedTime((SystemClock.uptimeMillis() - last) / 1000L)
                parts += context.getString(R.string.origami_dev_feed_scrolled, ago)
            }
        }
        parts.joinToString(" · ")
    } catch (t: Throwable) {
        Log.w(TAG, "feed summary failed", t)
        "?"
    }

    private fun appLabel(context: Context, pkg: String): String = runCatching {
        val pm = context.packageManager
        pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString()
    }.getOrDefault(pkg)

    /**
     * The bundle "Use launcher's colours" gives other apps, read through Origami's own provider
     * (LauncherColorsProvider, `call(content://<package>.colors, getScheme)`), one key per line.
     * Null if the provider gave nothing.
     */
    fun colorsDump(context: Context): String? = try {
        val uri = Uri.parse("content://${context.packageName}.colors")
        val bundle = context.contentResolver.call(uri, LauncherColors.METHOD_GET_SCHEME, null, null)
        bundle?.let { describe(it) }
    } catch (t: Throwable) {
        Log.w("FoldTheme", "colours provider dump failed", t)
        null
    }

    private fun describe(bundle: Bundle, indent: String = ""): String = buildString {
        for (key in bundle.keySet().sorted()) {
            @Suppress("DEPRECATION")
            val value = bundle.get(key)
            when (value) {
                is Bundle -> {
                    appendLine("$indent$key:")
                    append(describe(value, "$indent  "))
                }
                is Int -> appendLine("$indent$key: #${String.format(Locale.US, "%08X", value)}")
                is IntArray -> appendLine("$indent$key: ${value.joinToString { "#" + String.format(Locale.US, "%08X", it) }}")
                is Array<*> -> appendLine("$indent$key: ${value.joinToString()}")
                else -> appendLine("$indent$key: $value")
            }
        }
    }

    /** Device capabilities: each reading, label and whether it holds. */
    fun capabilities(context: Context): List<Pair<Int, Boolean>> = listOf(
        R.string.origami_dev_cap_blurs to runCatching { BlurUtils.supportsBlursOnWindows() }.getOrDefault(false),
        R.string.origami_dev_cap_suggestions to runCatching {
            context.checkCallingOrSelfPermission(Manifest.permission.PACKAGE_USAGE_STATS) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false),
        R.string.origami_dev_cap_recents to runCatching { LawnchairApp.isRecentsEnabled }.getOrDefault(false),
        R.string.origami_dev_cap_live_wallpaper to runCatching { LiveWallpaperCapture.hasPermission() }.getOrDefault(false),
    )

    fun copy(context: Context, label: String, text: String) {
        runCatching {
            context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, text))
        }
    }

    // ---- Resets ----

    /**
     * Reset tips: Launcher3's onboarding counters (the drawer bounce, the dock tips, the taskbar
     * tips, the drawer visit count) and the built-in Glance's "Long-press to open settings" card.
     * Origami's own setup isn't re-run by this (pref_origamiSetupDone stays).
     */
    fun resetTips(context: Context) {
        runCatching {
            val keys = listOf(
                OnboardingPrefs.HOME_BOUNCE_SEEN.sharedPrefKey,
                OnboardingPrefs.HOME_BOUNCE_COUNT.sharedPrefKey,
                OnboardingPrefs.HOTSEAT_DISCOVERY_TIP_COUNT.sharedPrefKey,
                OnboardingPrefs.HOTSEAT_LONGPRESS_TIP_SEEN.sharedPrefKey,
                OnboardingPrefs.TASKBAR_EDU_TOOLTIP_STEP.sharedPrefKey,
                OnboardingPrefs.ALL_APPS_VISITED_COUNT.sharedPrefKey,
            )
            LauncherPrefs.getPrefs(context).edit { keys.forEach { remove(it) } }
            PreferenceManager.getInstance(context).hasOpenedSettings.set(false)
            Log.i(TAG, "developer options: tips reset (${keys.joinToString()})")
        }.onFailure { Log.w(TAG, "reset tips failed", it) }
    }
}
