package app.lawnchair.diy

import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import com.android.launcher3.BubbleTextView
import com.android.launcher3.CellLayout
import com.android.launcher3.Launcher
import com.android.launcher3.dragndrop.DragLayer
import com.android.launcher3.folder.FolderIcon
import com.android.launcher3.model.data.ItemInfo
import kotlin.math.hypot

/**
 * Fold Launcher: DIY mode touch handling, called first from [DragLayer.dispatchTouchEvent].
 *
 * - Tracks whether a second finger is down: holding one turns alignment snapping off while
 *   dragging or resizing (for precise free placement), like Good Lock.
 * - Two-finger pinch on an app icon or folder (DIY mode, nothing being dragged) scales it
 *   smoothly, 40-250 %, about its centre ([FoldIconResizeFrame.Session]).
 */
object FoldDiyGestures {

    const val PASS = 0
    const val CONSUME = 1

    /** Consume, and send the children a cancel first (a pinch took over the gesture). */
    const val CONSUME_AND_CANCEL = 2

    /** A second finger is on the screen. */
    @JvmField
    @Volatile
    var secondFingerDown = false

    private var pinch: FoldIconResizeFrame.Session? = null
    private var startSpan = 0f
    private val tmp = Rect()

    @JvmStatic
    fun onTouch(launcher: Launcher, dragLayer: DragLayer, ev: MotionEvent): Int {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> secondFingerDown = false
            MotionEvent.ACTION_POINTER_DOWN -> secondFingerDown = true
            MotionEvent.ACTION_POINTER_UP -> secondFingerDown = ev.pointerCount > 2
        }

        val p = pinch
        if (p != null) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_MOVE -> if (ev.pointerCount >= 2 && startSpan > 0f) {
                    p.applyFactor(span(ev) / startSpan, 0.5f, 0.5f)
                }
                MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    p.commit()
                    pinch = null
                }
            }
            return CONSUME
        }

        if (ev.actionMasked == MotionEvent.ACTION_POINTER_DOWN && ev.pointerCount == 2
            && FoldDiyMode.isActive(launcher) && !launcher.dragController.isDragging
        ) {
            val mx = (ev.getX(0) + ev.getX(1)) / 2f
            val my = (ev.getY(0) + ev.getY(1)) / 2f
            val view = iconAt(launcher, dragLayer, mx, my) ?: return PASS
            FoldIconResizeFrame.dismiss()
            val session = FoldIconResizeFrame.Session(launcher, view)
            if (session.cl == null) return PASS
            pinch = session
            startSpan = span(ev)
            return CONSUME_AND_CANCEL
        }
        return PASS
    }

    private fun span(ev: MotionEvent) = hypot(ev.getX(0) - ev.getX(1), ev.getY(0) - ev.getY(1))

    /** The top-most app icon or folder on a visible desktop page under (x, y). */
    private fun iconAt(launcher: Launcher, dragLayer: DragLayer, x: Float, y: Float): View? {
        val workspace = launcher.workspace ?: return null
        for (i in 0 until workspace.childCount) {
            val cl = workspace.getChildAt(i) as? CellLayout ?: continue
            if (!cl.isShown) continue
            val container = cl.shortcutsAndWidgets
            for (j in container.childCount - 1 downTo 0) {
                val c = container.getChildAt(j)
                if (c.visibility != View.VISIBLE) continue
                if (c !is BubbleTextView && c !is FolderIcon) continue
                if (!FoldIconResizeFrame.canResize(c.tag as? ItemInfo)) continue
                dragLayer.getDescendantRectRelativeToSelf(c, tmp)
                if (tmp.contains(x.toInt(), y.toInt())) return c
            }
        }
        return null
    }
}
