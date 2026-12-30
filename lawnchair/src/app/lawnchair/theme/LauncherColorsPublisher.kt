package app.lawnchair.theme

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import app.lawnchair.theme.color.ColorOption
import dev.dawnofwar911.core.protocol.LauncherColors
import dev.dawnofwar911.core.protocol.Packages
import dev.kdrag0n.monet.theme.ColorScheme as MonetColorScheme

/**
 * Origami: publishes the scheme Origami's settings draw with for the "Use launcher's colours"
 * option of Enhanced Glance and Enhanced Feed (origami-core [LauncherColors]).
 *
 * [currentBundle] answers [LauncherColorsProvider]'s getScheme call. [schedule] is called on every
 * possible change (accent option, colour style, wallpaper / system palette, theme mode); after
 * [DEBOUNCE_MS] the scheme is built again and, only when a colour or the source really changed,
 * [LauncherColors.KEY_UPDATED_AT] moves on and [LauncherColors.ACTION_COLORS_CHANGED] goes to each
 * Enhanced app by package. The last signature and updatedAt are kept across restarts, so a
 * restart with the same colours keeps the same updatedAt and sends nothing.
 */
class LauncherColorsPublisher(
    private val context: Context,
    private val accent: () -> ColorOption,
    private val scheme: () -> MonetColorScheme,
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val handler = Handler(Looper.getMainLooper())
    private val lock = Any()
    private val check = Runnable { snapshot() }

    /** Look again after the changes settle. */
    fun schedule() {
        handler.removeCallbacks(check)
        handler.postDelayed(check, DEBOUNCE_MS)
    }

    fun currentBundle(): Bundle = LauncherColorsScheme.toBundle(snapshot())

    private fun snapshot(): Map<String, Any> {
        val source = LauncherColorsScheme.sourceOf(accent())
        val colors = LauncherColorsScheme.colorValues(scheme())
        val signature = LauncherColorsScheme.signature(source, colors)
        val updatedAt: Long
        val changed: Boolean
        synchronized(lock) {
            val stored = prefs.getString(KEY_SIGNATURE, null)
            val storedAt = prefs.getLong(KEY_UPDATED_AT, 0L)
            changed = stored != signature || storedAt == 0L
            updatedAt = if (changed) System.currentTimeMillis() else storedAt
            if (changed) {
                prefs.edit().putString(KEY_SIGNATURE, signature).putLong(KEY_UPDATED_AT, updatedAt).apply()
            }
        }
        if (changed) broadcast(updatedAt, source)
        return LauncherColorsScheme.payload(source, updatedAt, colors)
    }

    private fun broadcast(updatedAt: Long, source: String) {
        Log.i(TAG, "launcher colours changed (source=$source, updatedAt=$updatedAt)")
        for (pkg in TARGETS) {
            try {
                context.sendBroadcast(
                    Intent(LauncherColors.ACTION_COLORS_CHANGED)
                        .setPackage(pkg)
                        .putExtra(LauncherColors.KEY_UPDATED_AT, updatedAt),
                )
            } catch (e: Exception) {
                Log.w(TAG, "colours broadcast to $pkg failed", e)
            }
        }
    }

    companion object {
        private const val TAG = "FoldTheme"
        private const val PREFS = "origami_launcher_colors"
        private const val KEY_SIGNATURE = "signature"
        private const val KEY_UPDATED_AT = "updatedAt"
        const val DEBOUNCE_MS = 500L
        val TARGETS = listOf(Packages.ENHANCED_GLANCE, Packages.ENHANCED_FEED)
    }
}
