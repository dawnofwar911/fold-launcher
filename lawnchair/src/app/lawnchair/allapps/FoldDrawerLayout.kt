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

package app.lawnchair.allapps

import android.content.Context
import android.graphics.Rect
import android.view.View
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.util.OrigamiLookRules
import com.android.launcher3.BaseActivity
import com.android.launcher3.DeviceProfile
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.Utilities
import com.android.launcher3.views.ActivityContext

/**
 * Origami: the fold-aware app drawer (App drawer > Fold-aware layout).
 *
 * - Inner screen: the app grid splits into two panes, one either side of the hinge, with the
 *   search bar first, above both. The two middle columns move apart ([HingeGutterDecoration]), so
 *   no icon sits on the fold. Only with an even column count.
 * - Cover screen: optional compact rows ([cellHeightFactor]), so more apps fit on the narrow screen.
 *
 * Nothing changes on a phone that doesn't fold, or with the settings off (two panes: inner screen
 * only; compact rows: cover screen only; see ScreenOnly).
 */
object FoldDrawerLayout {

    /** Row height on the cover with compact rows, as a factor of the normal row height. */
    const val COVER_COMPACT_ROW_FACTOR = 0.85f

    /** How far apart the two panes move, in dp (also drawn by App drawer's preview, DrawerPreviewSpec). */
    const val HINGE_GUTTER_DP = 24f

    private fun prefs(context: Context) = PreferenceManager2.getInstance(context)

    private fun isFoldable() = InvariantDeviceProfile.deviceType == InvariantDeviceProfile.TYPE_MULTI_DISPLAY

    @JvmStatic
    fun isEnabled(context: Context): Boolean = runCatching {
        isFoldable() && prefs(context).foldAwareDrawer.firstCached(prefs(context))
    }.getOrDefault(false)

    /**
     * Extra factor for the drawer's row height: compact rows on the cover screen, else 1. Its own
     * setting, used on the cover only (ScreenOnly); no longer tied to the inner screen's two panes.
     */
    @JvmStatic
    fun cellHeightFactor(context: Context, isTwoPanels: Boolean): Float {
        if (isTwoPanels || !isFoldable()) return 1f
        val compact = runCatching { prefs(context).foldDrawerCompactCover.firstCached(prefs(context)) }
            .getOrDefault(false)
        return if (compact) COVER_COMPACT_ROW_FACTOR else 1f
    }

    /** Adds the two-pane split to the drawer's app list (not the search results). */
    @JvmStatic
    fun attach(recyclerView: RecyclerView) {
        for (i in 0 until recyclerView.itemDecorationCount) {
            if (recyclerView.getItemDecorationAt(i) is HingeGutterDecoration) return
        }
        recyclerView.addItemDecoration(HingeGutterDecoration())
    }

    /**
     * Moves the left pane's columns left and the right pane's right, so the grid reads as two
     * panes either side of the hinge. Checked on every layout, so a fold or unfold that keeps the
     * same drawer (the device profile changes in place) switches it on or off.
     */
    private class HingeGutterDecoration : RecyclerView.ItemDecoration() {
        override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
            outRect.setEmpty()
            val lm = parent.layoutManager as? GridLayoutManager ?: return
            val lp = view.layoutParams as? GridLayoutManager.LayoutParams ?: return
            val dp: DeviceProfile = runCatching {
                ActivityContext.lookupContext<BaseActivity>(parent.context).deviceProfile
            }.getOrNull() ?: return
            if (!dp.deviceProperties.isTwoPanels || !isEnabled(parent.context)) return
            val columns = dp.numShownAllAppsColumns
            val spanCount = lm.spanCount
            val spanSize = lp.spanSize
            val spanIndex = lp.spanIndex
            // Only app icons and folders (one column each), never headers or full-width rows.
            if (columns <= 0 || spanIndex < 0 || spanSize <= 0 || spanSize * columns != spanCount) return
            val column = spanIndex / spanSize
            val gutter = Utilities.dpToPx(HINGE_GUTTER_DP)
            val insets = OrigamiLookRules.hingeGutterInsets(column, columns, gutter)
            val rtl = parent.layoutDirection == View.LAYOUT_DIRECTION_RTL
            outRect.left = if (rtl) insets[1] else insets[0]
            outRect.right = if (rtl) insets[0] else insets[1]
        }
    }
}
