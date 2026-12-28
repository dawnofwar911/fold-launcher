package app.lawnchair.smartspace.glance

import android.content.Context
import androidx.annotation.StringRes
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import com.android.launcher3.R
import com.android.launcher3.WorkspaceLayoutManager

/**
 * Fold Launcher: where At a Glance sits on the home screen.
 *
 * - [PINNED]: fixed in row 0 of the first page (Lawnchair's behaviour).
 * - [FREE]: a built-in widget ([GlanceWidget]) the user can move and resize; no row is reserved.
 * - [EVERY_PAGE]: row 0 is kept free on every page and one Glance floats above them
 *   ([GlanceOverlay]), so it stays put while the pages scroll.
 */
enum class GlancePlacement(
    private val key: String,
    @StringRes val labelResId: Int,
    @StringRes val descriptionResId: Int?,
) {
    PINNED("pinned", R.string.glance_placement_pinned, null),
    FREE("free", R.string.glance_placement_free, R.string.glance_placement_free_description),
    EVERY_PAGE("everyPage", R.string.glance_placement_every_page, R.string.glance_placement_every_page_description),
    ;

    override fun toString() = key

    companion object {
        @JvmStatic
        fun fromString(value: String): GlancePlacement = values().firstOrNull { it.key == value } ?: PINNED

        /** The placement in effect, or null when At a Glance is turned off. */
        @JvmStatic
        fun current(context: Context): GlancePlacement? {
            val prefs = PreferenceManager2.INSTANCE.get(context)
            if (!prefs.enableSmartspace.firstCached(prefs)) return null
            return prefs.glancePlacement.firstCached(prefs)
        }

        /** Whether the pinned Glance lives in the workspace grid (first page or every page). */
        @JvmStatic
        fun isPinned(context: Context): Boolean = current(context).let { it == PINNED || it == EVERY_PAGE }

        @JvmStatic
        fun isOnEveryPage(context: Context): Boolean = current(context) == EVERY_PAGE

        @JvmStatic
        fun isFree(context: Context): Boolean = current(context) == FREE

        /** Whether row 0 of the desktop page [screenId] is kept free for the Glance. */
        @JvmStatic
        fun reservesTopRow(context: Context, screenId: Int): Boolean = when (current(context)) {
            PINNED -> screenId == WorkspaceLayoutManager.FIRST_SCREEN_ID
            EVERY_PAGE -> true
            else -> false
        }
    }
}
