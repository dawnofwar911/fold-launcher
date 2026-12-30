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
import android.content.Intent
import android.net.Uri
import android.util.Log

/**
 * Origami: where Origami's settings send the user now that the Glance sources and the feed live in
 * Enhanced Glance and Enhanced Feed: their own settings screens when installed, their download
 * page when not.
 */
object EnhancedAppLinks {
    const val GLANCE_PACKAGE = EnhancedAppPins.ENHANCED_GLANCE_PACKAGE
    const val FEED_PACKAGE = EnhancedAppPins.ENHANCED_FEED_PACKAGE
    // The nightly pre-releases: /releases/latest skips pre-releases, so it found nothing.
    const val GLANCE_DOWNLOAD = "https://github.com/dawnofwar911/enhanced-glance/releases/tag/glance-nightly"
    const val FEED_DOWNLOAD = "https://github.com/dawnofwar911/enhanced-feed/releases/tag/feed-nightly"

    private const val TAG = "FoldGlance"

    fun isInstalled(context: Context, pkg: String): Boolean =
        runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess

    /** "1.0 (44)" for an installed app, or null when it isn't installed. */
    fun installedVersion(context: Context, pkg: String): String? = runCatching {
        val info = context.packageManager.getPackageInfo(pkg, 0)
        val name = info.versionName?.takeIf { it.isNotBlank() }
        val code = info.longVersionCode
        if (name != null) "$name ($code)" else code.toString()
    }.getOrNull()

    /** Opens the app (its launch activity is its settings screen); false when it isn't installed. */
    fun open(context: Context, pkg: String): Boolean {
        val intent = runCatching { context.packageManager.getLaunchIntentForPackage(pkg) }.getOrNull() ?: return false
        return runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true }
            .onFailure { Log.w(TAG, "couldn't open $pkg", it) }
            .getOrDefault(false)
    }

    /** The app's download page (GitHub releases; Obtainium can track it too). */
    fun download(context: Context, url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { Log.w(TAG, "couldn't open $url", it) }
    }

    /**
     * The app's own settings screen: its ACTION_APPLICATION_PREFERENCES activity when it exports
     * one, else its launch activity; null when it isn't installed.
     */
    fun settingsIntent(context: Context, pkg: String): Intent? {
        val prefs = Intent(Intent.ACTION_APPLICATION_PREFERENCES).setPackage(pkg)
        val resolves = runCatching { context.packageManager.resolveActivity(prefs, 0) != null }.getOrDefault(false)
        val intent = if (resolves) prefs else runCatching { context.packageManager.getLaunchIntentForPackage(pkg) }.getOrNull()
        return intent?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /**
     * Opens the app's own settings screen (its ACTION_APPLICATION_PREFERENCES activity) when it
     * exports one, else the app itself; false when it isn't installed.
     */
    fun openSettings(context: Context, pkg: String): Boolean {
        val prefs = Intent(Intent.ACTION_APPLICATION_PREFERENCES).setPackage(pkg)
        val resolves = runCatching { context.packageManager.resolveActivity(prefs, 0) != null }.getOrDefault(false)
        if (resolves) {
            val ok = runCatching { context.startActivity(prefs.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true }
                .onFailure { Log.w(TAG, "couldn't open $pkg settings", it) }
                .getOrDefault(false)
            if (ok) return true
        }
        return open(context, pkg)
    }

    /** Open the app if installed, else its download page. */
    fun openOrDownload(context: Context, pkg: String, url: String) {
        if (!open(context, pkg)) download(context, url)
    }

    /** Open the app's settings if installed, else its download page. */
    fun openSettingsOrDownload(context: Context, pkg: String, url: String) {
        if (!openSettings(context, pkg)) download(context, url)
    }
}
