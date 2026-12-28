package app.lawnchair.search.fold

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.speech.RecognizerIntent
import android.util.Log
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.search.algorithms.engine.provider.web.GoogleWebSearchProvider
import app.lawnchair.search.algorithms.engine.provider.web.WebSearchProvider
import java.util.Locale

/**
 * Fold Launcher: Pixel-style drawer search helpers.
 *
 * - Google searches go to the Google app ([Intent.ACTION_WEB_SEARCH]) when it is installed and
 *   fall back to https://www.google.com/search in the browser.
 * - Enter runs the top result only when it is an exact app-name match, otherwise searches Google.
 * - The dock search bar can ask for the keyboard on the next drawer open, so it rises with the
 *   drawer instead of popping up afterwards.
 */
object FoldSearch {
    private const val TAG = "FoldSearch"
    const val GOOGLE_PACKAGE = "com.google.android.googlequicksearchbox"

    /**
     * Set by the dock search bar just before it opens the drawer: the next NORMAL -> ALL_APPS
     * transition shows the keyboard even when "Automatically show keyboard" is off.
     * Main thread only.
     */
    var keyboardRequestedForNextOpen = false

    fun isPixelSearch(context: Context): Boolean =
        PreferenceManager2.getInstance(context).foldPixelSearch.firstCached()

    /** True when the web provider for suggestions and the last row is Google. */
    fun usesGoogle(provider: WebSearchProvider): Boolean = provider == GoogleWebSearchProvider

    fun isGoogleAppInstalled(context: Context): Boolean = runCatching {
        context.packageManager.getApplicationInfo(GOOGLE_PACKAGE, 0).enabled
    }.getOrDefault(false)

    /** Google app search for [query], falling back to Google in the browser. */
    fun googleSearchIntent(context: Context, query: String): Intent {
        val appIntent = Intent(Intent.ACTION_WEB_SEARCH)
            .setPackage(GOOGLE_PACKAGE)
            .putExtra(SearchManager.QUERY, query)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (appIntent.resolveActivity(context.packageManager) != null) return appIntent
        return googleWebIntent(query)
    }

    fun googleWebIntent(query: String): Intent = Intent(
        Intent.ACTION_VIEW,
        Uri.parse("https://www.google.com/search?q=" + Uri.encode(query)),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Starts a Google search for [query]. Returns false when nothing could handle it. */
    fun launchGoogleSearch(context: Context, query: String): Boolean {
        val intent = googleSearchIntent(context, query)
        return try {
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Google app search failed, trying the browser", e)
            runCatching { context.startActivity(googleWebIntent(query)) }.isSuccess
        }
    }

    /**
     * Google voice search, the same as the mic on Pixel's search bar. Tries hands-free voice
     * search in the Google app first, then the Google app's voice command.
     */
    fun googleVoiceIntent(context: Context): Intent? {
        val candidates = listOf(
            Intent(RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE).setPackage(GOOGLE_PACKAGE),
            Intent(Intent.ACTION_VOICE_COMMAND).setPackage(GOOGLE_PACKAGE),
        )
        return candidates
            .map { it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK) }
            .firstOrNull { it.resolveActivity(context.packageManager) != null }
    }

    fun normalize(text: CharSequence?): String =
        text?.toString()?.trim()?.lowercase(Locale.getDefault()).orEmpty()

    /** Exact app-name match, ignoring case and surrounding spaces. */
    fun isExactMatch(query: String, title: CharSequence?): Boolean {
        val q = normalize(query)
        return q.isNotEmpty() && q == normalize(title)
    }

    /** True when [title] starts with the query, or one of its words does. */
    fun isPrefixMatch(query: String, title: CharSequence?): Boolean {
        val q = normalize(query)
        if (q.isEmpty()) return false
        val t = normalize(title)
        return t.startsWith(q) || t.split(' ', '-', '_').any { it.startsWith(q) }
    }

    private val WORD_SPLIT = Regex("[^\\p{L}\\p{N}]+")

    /** The words of [text], split on spaces and punctuation ("Hotspot & tethering" -> hotspot, tethering). */
    fun words(text: CharSequence?): List<String> = normalize(text).split(WORD_SPLIT).filter { it.isNotEmpty() }

    /**
     * True when [title] starts with the query or one of its words does. Used for one-letter
     * queries, where substring and fuzzy matches are noise ("t" finding YouTube).
     */
    fun isWordStartMatch(query: String, title: CharSequence?): Boolean {
        val q = normalize(query)
        if (q.isEmpty()) return false
        return normalize(title).startsWith(q) || words(title).any { it.startsWith(q) }
    }
}
