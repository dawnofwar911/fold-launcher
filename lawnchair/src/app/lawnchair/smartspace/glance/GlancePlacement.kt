package app.lawnchair.smartspace.glance

import android.content.Context
import androidx.annotation.StringRes
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.smartspace.glance.app.EgGlanceGating
import app.lawnchair.smartspace.glance.app.EgGlanceState
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.R
import com.android.launcher3.WorkspaceLayoutManager

/**
 * Origami: where At a Glance sits on the home screen.
 *
 * - [PINNED]: fixed in row 0 of the first page (Lawnchair's behaviour).
 * - [FREE]: a built-in widget ([GlanceWidget]) the user can move and resize; no row is reserved.
 * - [EVERY_PAGE]: row 0 is kept free on every page and one Glance floats above them
 *   ([GlanceOverlay]), so it stays put while the pages scroll.
 *
 * With "Glance height: 2 rows" ([rows]), the pinned Glance takes rows 0-1 instead of row 0, and
 * the "Move anywhere" widget starts 2 rows tall.
 *
 * Placement and height are Enhanced Glance hosting settings: they apply only while Enhanced Glance
 * is the Glance source ([EgGlanceState]). Otherwise the Glance is laid out as upstream Lawnchair:
 * [PINNED], 1 row ([EgGlanceGating]); the stored values are kept for when Enhanced Glance is back.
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
            val stored = prefs.glancePlacement.firstCached(prefs)
            return fromString(EgGlanceGating.placement(EgGlanceState.isActive(context), stored.toString()))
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

        /** The smallest grid that can give the Glance 2 rows and still hold icons below it. */
        private const val MIN_ROWS_FOR_TALL = 4

        /**
         * How many grid rows the Glance takes: the "Glance height" setting (1 or 2; 1 unless
         * Enhanced Glance is the source), dropped to 1 on a grid too short to spare a second row.
         * Independent of the placement.
         */
        @JvmStatic
        fun rows(context: Context): Int {
            if (wantedRows(context) == 1) return 1
            // Fold: the visible grid's rows (the DIY fine grid counts sub-cells)
            return rows(context, InvariantDeviceProfile.INSTANCE.get(context).logicalRows)
        }

        /** [rows] for a grid of [numRows] rows. */
        @JvmStatic
        fun rows(context: Context, numRows: Int): Int =
            if (wantedRows(context) == 2 && numRows >= MIN_ROWS_FOR_TALL) 2 else 1

        private fun wantedRows(context: Context): Int {
            val prefs = PreferenceManager2.INSTANCE.get(context)
            return EgGlanceGating.rows(EgGlanceState.isActive(context), prefs.glanceHeight.firstCached(prefs))
        }

        /** How many top rows of the desktop page [screenId] are kept free for the Glance (0-2). */
        @JvmStatic
        fun reservedRows(context: Context, screenId: Int): Int =
            if (reservesTopRow(context, screenId)) rows(context) else 0
    }
}
