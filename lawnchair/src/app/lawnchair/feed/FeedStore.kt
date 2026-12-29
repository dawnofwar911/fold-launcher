package app.lawnchair.feed

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Origami: the one feed setting Origami still keeps itself, the backdrop opacity it sends to an
 * overlay feed (Enhanced Feed) as the glass key `dev.dawnofwar911.glass.opacity`
 * ([FeedGlassExtras]). Origami's own built-in feed was removed: the feed itself now lives only in
 * the Enhanced Feed app.
 *
 * Same SharedPreferences file ("fold_feed") and key as before, so the value the user set carries
 * over. The built-in feed's other saved data (sources, weights, hidden stories, caches) is no
 * longer read; [FeedMigration] deletes it once.
 */
class FeedStore private constructor(context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _backgroundOpacity = MutableStateFlow(readOpacity())

    /**
     * How opaque the feed's backdrop is over the blurred wallpaper, in percent (30-90), or -1 for
     * the default ([DEFAULT_OPACITY_DARK] / [DEFAULT_OPACITY_LIGHT]).
     */
    val backgroundOpacity: StateFlow<Int> = _backgroundOpacity.asStateFlow()

    fun setBackgroundOpacity(percent: Int) {
        val v = percent.coerceIn(MIN_OPACITY, MAX_OPACITY)
        prefs.edit().putInt(KEY_BACKGROUND_OPACITY, v).apply()
        _backgroundOpacity.value = v
    }

    /** The backdrop opacity to use, 0..1, for the dark or light theme. */
    fun backgroundOpacityFor(dark: Boolean): Float {
        val v = _backgroundOpacity.value
        return (if (v < 0) (if (dark) DEFAULT_OPACITY_DARK else DEFAULT_OPACITY_LIGHT) else v) / 100f
    }

    // Old saved data of another type must not crash the launcher: anything unreadable is the default.
    private fun readOpacity(): Int = runCatching { prefs.getInt(KEY_BACKGROUND_OPACITY, -1) }
        .getOrDefault(-1)
        .let { if (it < 0) -1 else it.coerceIn(MIN_OPACITY, MAX_OPACITY) }

    companion object {
        internal const val PREFS = "fold_feed"
        internal const val KEY_BACKGROUND_OPACITY = "background_opacity"
        const val MIN_OPACITY = 30
        const val MAX_OPACITY = 90
        const val DEFAULT_OPACITY_DARK = 58
        const val DEFAULT_OPACITY_LIGHT = 65

        @Volatile
        private var instance: FeedStore? = null

        fun get(context: Context): FeedStore = instance ?: synchronized(this) {
            instance ?: FeedStore(context.applicationContext).also { instance = it }
        }
    }
}
