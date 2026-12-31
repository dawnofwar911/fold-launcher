package app.lawnchair.hotseat

import android.view.View
import app.lawnchair.LawnchairLauncher
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.LauncherSettings
import com.android.launcher3.R
import com.android.launcher3.model.data.AppInfo
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.model.data.WorkspaceItemInfo
import com.android.launcher3.popup.SystemShortcut

/**
 * Origami: "Add to dock tray" in an app's long-press popup (Home or the drawer) while the inner
 * screen's Dock style has a tray. Adds a copy at the tray's first free rank ([HomeDockTray.add]);
 * the app stays where it was, and nothing in the dock moves.
 */
class HomeDockTrayShortcut(
    launcher: LawnchairLauncher,
    itemInfo: ItemInfo,
    originalView: View,
) : SystemShortcut<LawnchairLauncher>(R.drawable.ic_fold_dock_tray_add, R.string.fold_home_dock_tray_add, launcher, itemInfo, originalView) {

    override fun onClick(v: View) {
        AbstractFloatingView.closeAllOpenViews(mTarget)
        HomeDockTray.add(mTarget, mItemInfo)
    }

    companion object {
        @JvmField
        val ADD_TO_TRAY = SystemShortcut.Factory { launcher: LawnchairLauncher, itemInfo: ItemInfo, view: View ->
            if (offers(launcher, itemInfo)) HomeDockTrayShortcut(launcher, itemInfo, view) else null
        }

        private fun offers(launcher: LawnchairLauncher, info: ItemInfo): Boolean {
            if (!launcher.deviceProfile.isFoldDockTray) return false
            if (info.container == LauncherSettings.Favorites.CONTAINER_HOTSEAT) return false
            return info is AppInfo ||
                (info is WorkspaceItemInfo && info.itemType == LauncherSettings.Favorites.ITEM_TYPE_APPLICATION)
        }
    }
}
