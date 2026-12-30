package app.lawnchair.preferences

import app.lawnchair.preferences.ScreenScope.Screen

/**
 * Origami: which screen's settings Settings edits (see [ScreenScope] and
 * docs/PER_SCREEN_SETTINGS.md). Pure logic, no Android, so it's unit tested.
 *
 * Settings follows the hinge: it edits the screen the phone is using ([physical]), and folding or
 * unfolding while Settings is open switches the edited screen at once. Picking the other screen
 * in the Cover / Inner pill "peeks" at its settings; the peek ends (snaps back to the screen in
 * use) on the next fold or unfold, or when Settings is opened afresh ([reset]: a fresh start, a new
 * intent, or back after more than 10 s away).
 */
class ScreenEditState {

    /** The screen being peeked at, or null when Settings edits the screen in use. */
    var peek: Screen? = null
        private set

    /**
     * Developer options › Force screen profile: the screen whose settings are edited and used
     * whichever way the phone is, or null (Automatic). Kept in memory only, so a restart goes
     * back to Automatic; a fold or Settings opened afresh doesn't end it.
     */
    var forced: Screen? = null
        private set

    /** The screen whose settings Settings shows and changes. */
    fun editing(physical: Screen): Screen = forced ?: peek ?: physical

    /** Whether Settings shows the screen that isn't in use. */
    fun isPeeking(physical: Screen): Boolean = editing(physical) != physical

    /**
     * The pill: picking the screen in use ends a peek, picking the other one starts it. While a
     * profile is forced, the pill changes which one.
     */
    fun pick(screen: Screen, physical: Screen) {
        if (forced != null) {
            forced = screen
            peek = null
            return
        }
        peek = if (screen == physical) null else screen
    }

    /** Developer options: force [screen]'s profile, or null for Automatic (follows the hinge). */
    fun force(screen: Screen?) {
        forced = screen
        peek = null
    }

    /** The phone folded or unfolded: back to the screen in use. Returns whether a peek ended. */
    fun onPhysicalChanged(): Boolean {
        val wasPeeking = peek != null
        peek = null
        return wasPeeking
    }

    /** Settings opened afresh: back to the screen in use (a forced profile stays). */
    fun reset() {
        peek = null
    }

    /**
     * One store a setting lives in (the launcher SharedPreferences, Folder style, the DataStore):
     * its stored [values] with both screens' keys (the cover's under the key, the inner screen's
     * under the key + [ScreenScope.INNER_SUFFIX]), and each key's default in its stored form
     * ([defaultOf]; null when it isn't known). A key that isn't set on a screen reads as its
     * default there.
     */
    class Store(
        val values: Map<String, Any?>,
        val defaultOf: (String) -> Any? = { null },
    )

    companion object {
        /** Floats closer than this are the same setting value (sliders: 0.9 and 0.90000004). */
        const val FLOAT_TOLERANCE = 1e-4

        /**
         * Whether any of [keys] that is per-screen ([isPerScreen]) has a different value on the
         * two screens in any of [stores] (the stored values with both screens' keys: the cover's
         * under the key, the inner screen's under the key + [ScreenScope.INNER_SUFFIX]). A key a
         * store doesn't hold on either screen is the same (the default) on both.
         */
        fun anyDiffers(
            keys: Collection<String>,
            stores: List<Map<String, Any?>>,
            isPerScreen: (String) -> Boolean,
        ): Boolean = differing(keys, stores.map { Store(it) }, isPerScreen).isNotEmpty()

        /**
         * The per-screen keys among [keys] ([isPerScreen]) whose value differs between the two
         * screens in one of [stores]. A setting differs only when what each screen reads is
         * different: a key that isn't set on a screen reads as its default there, so a screen set
         * back to the default (or to the other screen's value) no longer differs, whether or not
         * its key is still stored. Floats compare within [FLOAT_TOLERANCE].
         */
        fun differing(
            keys: Collection<String>,
            stores: List<Store>,
            isPerScreen: (String) -> Boolean,
        ): Set<String> = keys.filterTo(LinkedHashSet()) { key ->
            isPerScreen(key) && stores.any { store ->
                val values = store.values
                val cover = values[key]
                val inner = values[key + ScreenScope.INNER_SUFFIX]
                (cover != null || inner != null) && effectiveDiffers(cover, inner, store.defaultOf(key))
            }
        }

        /**
         * Whether a setting stored as [cover] and [inner] (null: not set on that screen) reads
         * differently on the two screens, with [default] (its stored form; null when unknown) read
         * where it isn't set. With no known default, set on one screen only counts as different.
         */
        fun effectiveDiffers(cover: Any?, inner: Any?, default: Any?): Boolean =
            !sameValue(cover ?: default, inner ?: default)

        /** Two stored setting values are the same (numbers by value, floats within [FLOAT_TOLERANCE]). */
        fun sameValue(a: Any?, b: Any?): Boolean = when {
            a === b -> true

            a == null || b == null -> false

            a is ByteArray && b is ByteArray -> a.contentEquals(b)

            a is Number && b is Number -> if (a is Float || a is Double || b is Float || b is Double) {
                kotlin.math.abs(a.toDouble() - b.toDouble()) <= FLOAT_TOLERANCE
            } else {
                a.toLong() == b.toLong()
            }

            else -> a == b
        }
    }
}
