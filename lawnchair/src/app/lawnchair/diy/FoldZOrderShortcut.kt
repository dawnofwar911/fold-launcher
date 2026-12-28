package app.lawnchair.diy

import android.view.View
import app.lawnchair.LawnchairLauncher
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.R
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.popup.SystemShortcut

/**
 * Fold Launcher: "Bring to front" / "Send to back" in an app's or folder's long-press popup on a
 * DIY free-canvas page ([FoldZOrder]).
 */
class FoldZOrderShortcut(
    launcher: LawnchairLauncher,
    itemInfo: ItemInfo,
    originalView: View,
    private val front: Boolean,
) : SystemShortcut<LawnchairLauncher>(
    if (front) R.drawable.ic_fold_bring_front else R.drawable.ic_fold_send_back,
    if (front) R.string.fold_diy_bring_front else R.string.fold_diy_send_back,
    launcher,
    itemInfo,
    originalView,
) {
    override fun onClick(v: View) {
        AbstractFloatingView.closeAllOpenViews(mTarget)
        if (front) FoldZOrder.bringToFront(mTarget, mOriginalView) else FoldZOrder.sendToBack(mTarget, mOriginalView)
    }

    companion object {
        @JvmField
        val BRING_TO_FRONT = SystemShortcut.Factory { launcher: LawnchairLauncher, itemInfo: ItemInfo, view: View ->
            if (FoldZOrder.offers(view)) FoldZOrderShortcut(launcher, itemInfo, view, true) else null
        }

        @JvmField
        val SEND_TO_BACK = SystemShortcut.Factory { launcher: LawnchairLauncher, itemInfo: ItemInfo, view: View ->
            if (FoldZOrder.offers(view)) FoldZOrderShortcut(launcher, itemInfo, view, false) else null
        }
    }
}
