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

    companion object {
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
        ): Boolean = keys.any { key ->
            isPerScreen(key) && stores.any { store ->
                !sameValue(store[key], store[key + ScreenScope.INNER_SUFFIX])
            }
        }

        private fun sameValue(a: Any?, b: Any?): Boolean = when {
            a is ByteArray && b is ByteArray -> a.contentEquals(b)
            else -> a == b
        }
    }
}
