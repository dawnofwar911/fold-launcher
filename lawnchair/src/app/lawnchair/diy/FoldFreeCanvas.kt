package app.lawnchair.diy

import android.graphics.Rect
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.View
import com.android.launcher3.CellLayout
import com.android.launcher3.Launcher
import com.android.launcher3.Utilities
import com.android.launcher3.celllayout.CellLayoutLayoutParams

/**
 * Fold Launcher: helpers shared by the DIY free canvas's drag, drop and resize code: the other
 * items' rectangles, the page frame for [FoldSnap], the snap threshold and the snap haptic.
 * All rectangles are in the page's ([CellLayout]) coordinates.
 */
object FoldFreeCanvas {

    /** Snap distance (Good Lock feels like 6-8 dp). */
    private const val SNAP_DP = 7f

    private val tmpRect = Rect()

    /** Whether alignment snapping applies right now (DIY's Snap toggle, no second finger down). */
    @JvmStatic
    fun snapEnabled(launcher: Launcher): Boolean =
        FoldDiyMode.snapOn(launcher) && !FoldDiyGestures.secondFingerDown

    /** The footprint of [child] on [cl], as laid out (temp coordinates while resizing). */
    @JvmStatic
    fun footprint(cl: CellLayout, child: View, out: RectF) {
        val lp = child.layoutParams as? CellLayoutLayoutParams ?: return
        val x = if (lp.useTmpCoords) lp.tmpCellX else lp.cellX
        val y = if (lp.useTmpCoords) lp.tmpCellY else lp.cellY
        cl.cellToRect(x, y, lp.cellHSpan, lp.cellVSpan, tmpRect)
        out.set(tmpRect)
    }

    /** The rectangles of every visible item on [cl] but [exclude]. */
    @JvmStatic
    fun itemRects(cl: CellLayout, exclude: View?): ArrayList<RectF> {
        val container = cl.shortcutsAndWidgets
        val out = ArrayList<RectF>(container.childCount)
        for (i in 0 until container.childCount) {
            val c = container.getChildAt(i)
            if (c === exclude || c.visibility != View.VISIBLE) continue
            if (c.layoutParams !is CellLayoutLayoutParams) continue
            val r = RectF()
            footprint(cl, c, r)
            out += r
        }
        return out
    }

    /** The page's item area (below the Glance rows) and the screen's centre lines on [cl]. */
    @JvmStatic
    fun frame(launcher: Launcher, cl: CellLayout): FoldSnap.Frame {
        val f = FoldSnap.Frame()
        val reserved = cl.foldReservedRows.coerceIn(0, maxOf(0, cl.countY - 1))
        cl.cellToRect(0, reserved, cl.countX, cl.countY - reserved, tmpRect)
        f.bounds.set(tmpRect)
        val dl = launcher.dragLayer
        val c = floatArrayOf(dl.width / 2f, dl.height / 2f)
        dl.mapCoordInSelfToDescendant(cl, c)
        f.centerX = c[0]
        f.centerY = c[1]
        return f
    }

    /** How much [cl] is scaled on screen (spring-loaded pages are smaller). */
    @JvmStatic
    fun scaleOf(launcher: Launcher, cl: CellLayout): Float {
        val s = launcher.dragLayer.getDescendantCoordRelativeToSelf(cl, floatArrayOf(0f, 0f))
        return if (s > 0f) s else 1f
    }

    /** The snap threshold in [cl]'s own pixels (about 7 dp on screen). */
    @JvmStatic
    fun threshold(launcher: Launcher, cl: CellLayout): Float =
        Utilities.dpToPx(SNAP_DP) / scaleOf(launcher, cl)

    /**
     * Plays one light tick when a new snap engages (the guides' signature changed to a snapped
     * one). Returns the signature to remember.
     */
    @JvmStatic
    fun tickOnNewSnap(view: View, guides: FoldSnap.Guides, lastSignature: Long): Long {
        val sig = guides.signature
        if (sig != 0L && sig != lastSignature) {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        return sig
    }
}

/**
 * Fold Launcher: DIY free canvas z order - "Bring to front" / "Send to back" in the long-press
 * popups of apps, folders, widgets and stacks (free-canvas pages only). Saved per item
 * ([FoldItemStyles.Style.z]) and undoable.
 */
object FoldZOrder {

    /** Whether [view] sits on a free-canvas page, so the z order items are offered. */
    @JvmStatic
    fun offers(view: View?): Boolean {
        val cl = view?.parent?.parent as? CellLayout ?: return false
        val info = view.tag as? com.android.launcher3.model.data.ItemInfo ?: return false
        return info.container == com.android.launcher3.LauncherSettings.Favorites.CONTAINER_DESKTOP &&
            cl.isFoldFreeCanvas
    }

    @JvmStatic
    fun bringToFront(launcher: Launcher, view: View) = change(launcher, view, front = true)

    @JvmStatic
    fun sendToBack(launcher: Launcher, view: View) = change(launcher, view, front = false)

    private fun change(launcher: Launcher, view: View, front: Boolean) {
        val cl = view.parent?.parent as? CellLayout ?: return
        val info = view.tag as? com.android.launcher3.model.data.ItemInfo ?: return
        FoldDiyUndo.push(FoldDiyUndo.capture(info, view))
        if (front) FoldItemStyles.bringToFront(launcher, info.id) else FoldItemStyles.sendToBack(launcher, info.id)
        cl.foldApplyZ(view)
    }
}
