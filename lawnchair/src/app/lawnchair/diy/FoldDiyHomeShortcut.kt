package app.lawnchair.diy

import android.view.View
import app.lawnchair.LawnchairLauncher
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.LauncherSettings
import com.android.launcher3.R
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.popup.SystemShortcut

/**
 * Fold Launcher: "DIY Home" in an app's long-press popup on the home screen (Good Lock's quick
 * option): opens the DIY Home editor with that app selected.
 */
class FoldDiyHomeShortcut(
    launcher: LawnchairLauncher,
    itemInfo: ItemInfo,
    originalView: View,
) : SystemShortcut<LawnchairLauncher>(
    R.drawable.ic_fold_diy_grid,
    R.string.fold_diy_mode,
    launcher,
    itemInfo,
    originalView,
) {
    override fun onClick(v: View) {
        AbstractFloatingView.closeAllOpenViews(mTarget)
        FoldDiyMode.enterAndSelect(mTarget, mOriginalView)
    }

    companion object {
        /** Offered for desktop items while DIY Home is off. */
        @JvmStatic
        fun offers(launcher: LawnchairLauncher, info: ItemInfo?, view: View?): Boolean =
            info != null && view != null && info.container == LauncherSettings.Favorites.CONTAINER_DESKTOP &&
                !FoldDiyMode.isActive(launcher)

        @JvmField
        val DIY_HOME = SystemShortcut.Factory { launcher: LawnchairLauncher, itemInfo: ItemInfo, view: View ->
            if (offers(launcher, itemInfo, view)) FoldDiyHomeShortcut(launcher, itemInfo, view) else null
        }
    }
}
