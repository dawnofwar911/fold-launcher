package app.lawnchair.feed

import android.content.Context
import app.lawnchair.preferences.PreferenceManager

/**
 * Fold Launcher: the built-in -1 screen feed ("Fold feed"), an in-process replacement for
 * Google Discover. It is one more choice under Home screen > Feed provider, stored in the same
 * preference as the external providers under the id [PROVIDER_ID]. On the fold flavour a blank
 * preference (never chosen) means the Fold feed, so it works out of the box.
 */
object FoldFeed {
    /** Stored in pref_feedProvider when the built-in feed is chosen. Not a real package. */
    const val PROVIDER_ID = "dev.dawnofwar911.foldlauncher.feed"

    private const val FOLD_PACKAGE_PREFIX = "dev.dawnofwar911.foldlauncher"

    fun isFoldBuild(context: Context): Boolean = context.packageName.startsWith(FOLD_PACKAGE_PREFIX)

    /** True when [providerValue] (the stored feed provider) means the built-in feed. */
    fun isBuiltIn(context: Context, providerValue: String): Boolean =
        providerValue == PROVIDER_ID || (providerValue.isBlank() && isFoldBuild(context))

    fun isSelected(context: Context): Boolean =
        isBuiltIn(context, PreferenceManager.getInstance(context).feedProvider.get())
}
