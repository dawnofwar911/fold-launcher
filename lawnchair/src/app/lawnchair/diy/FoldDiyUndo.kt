package app.lawnchair.diy

import android.view.View
import com.android.launcher3.BubbleTextView
import com.android.launcher3.CellLayout
import com.android.launcher3.Launcher
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.celllayout.CellLayoutLayoutParams
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.widget.LauncherAppWidgetHostView
import com.android.launcher3.widget.util.WidgetSizes

/**
 * Fold Launcher: DIY mode's Undo - the last [MAX] moves and resizes of the session.
 *
 * Each entry is the item's place and size (screen, cell, spans) and its style (icon size, widget
 * scale, z order) from before the change. Undo puts them back, also across pages. Entries whose
 * item has gone (removed, put in a folder or the dock) are skipped. Cleared when DIY mode ends.
 */
object FoldDiyUndo {

    const val MAX = 10

    class Snapshot(
        val id: Int,
        val screenId: Int,
        val x: Int,
        val y: Int,
        val spanX: Int,
        val spanY: Int,
        val style: FoldItemStyles.Style?,
    )

    private val stack = ArrayDeque<Snapshot>()

    /** Called when Undo becomes (un)available, to update the bar. */
    @JvmField
    var onChanged: (() -> Unit)? = null

    val canUndo get() = stack.isNotEmpty()

    /** The item as it is now, from its view when it has one on the desktop. */
    @JvmStatic
    fun capture(info: ItemInfo, view: View?): Snapshot? {
        if (info.container != Favorites.CONTAINER_DESKTOP) return null
        val lp = view?.layoutParams as? CellLayoutLayoutParams
        return Snapshot(
            id = info.id,
            screenId = info.screenId,
            x = lp?.cellX ?: info.cellX,
            y = lp?.cellY ?: info.cellY,
            spanX = lp?.cellHSpan ?: info.spanX,
            spanY = lp?.cellVSpan ?: info.spanY,
            style = FoldItemStyles.get(info.id),
        )
    }

    @JvmStatic
    fun push(snapshot: Snapshot?) {
        if (snapshot == null) return
        stack.addLast(snapshot)
        while (stack.size > MAX) stack.removeFirst()
        onChanged?.invoke()
    }

    @JvmStatic
    fun clear() {
        stack.clear()
        onChanged?.invoke()
    }

    /** Undoes the last change that can still be undone. Returns false when there was none. */
    @JvmStatic
    fun undo(launcher: Launcher): Boolean {
        while (stack.isNotEmpty()) {
            val s = stack.removeLast()
            if (restore(launcher, s)) {
                onChanged?.invoke()
                return true
            }
        }
        onChanged?.invoke()
        return false
    }

    private fun restore(launcher: Launcher, s: Snapshot): Boolean {
        val workspace = launcher.workspace ?: return false
        val view = workspace.mapOverItems { info, _ -> info != null && info.id == s.id } ?: return false
        val info = view.tag as? ItemInfo ?: return false
        if (info.container != Favorites.CONTAINER_DESKTOP) return false
        val from = view.parent?.parent as? CellLayout ?: return false
        val to = workspace.getScreenWithId(s.screenId) ?: return false

        FoldItemStyles.set(launcher, s.id, s.style ?: FoldItemStyles.Style())
        from.markCellsAsUnoccupiedForView(view)
        info.spanX = s.spanX
        info.spanY = s.spanY
        if (from !== to) {
            from.removeView(view)
            workspace.addInScreen(view, Favorites.CONTAINER_DESKTOP, s.screenId, s.x, s.y, s.spanX, s.spanY)
        } else {
            val lp = view.layoutParams as CellLayoutLayoutParams
            lp.cellX = s.x
            lp.cellY = s.y
            lp.tmpCellX = s.x
            lp.tmpCellY = s.y
            lp.cellHSpan = s.spanX
            lp.cellVSpan = s.spanY
            to.markCellsAsOccupiedForView(view)
        }
        FoldItemStyles.apply(view, true)
        if (view is BubbleTextView) view.setTextVisibility(!FoldItemStyles.hidesLabel(info))
        if (view is LauncherAppWidgetHostView) {
            WidgetSizes.updateWidgetSizeRanges(view, launcher, s.spanX, s.spanY)
        }
        to.foldApplyZ(view)
        view.requestLayout()
        (view.parent as? View)?.requestLayout()
        launcher.modelWriter.modifyItemInDatabase(info, Favorites.CONTAINER_DESKTOP, s.screenId, s.x, s.y, s.spanX, s.spanY)
        return true
    }
}
