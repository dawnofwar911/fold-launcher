package app.lawnchair.diy

import android.view.MotionEvent
import com.android.launcher3.Launcher
import com.android.launcher3.dragndrop.DragLayer

/**
 * Fold Launcher: DIY touch handling, called first from [DragLayer.dispatchTouchEvent].
 *
 * - Tracks whether a second finger is down (the launcher's own drag places freely, without
 *   alignment snapping, while one is held).
 * - While DIY Home is on, everything on the desktop goes to [FoldDiyTouch] first (select, move,
 *   scale, rotate; nothing launches).
 * - Otherwise a two-finger pinch in on the home screen opens the home screen edit mode, where
 *   the "DIY Home" button is ([FoldDiyEntry]).
 */
object FoldDiyGestures {

    const val PASS = 0
    const val CONSUME = 1

    /** Consume, and send the children a cancel first (a gesture was taken over mid-way). */
    const val CONSUME_AND_CANCEL = 2

    /** A second finger is on the screen. */
    @JvmField
    @Volatile
    var secondFingerDown = false

    @JvmStatic
    fun onTouch(launcher: Launcher, dragLayer: DragLayer, ev: MotionEvent): Int {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> secondFingerDown = false
            MotionEvent.ACTION_POINTER_DOWN -> secondFingerDown = true
            MotionEvent.ACTION_POINTER_UP -> secondFingerDown = ev.pointerCount > 2
        }
        // Fold: Alex's daily launcher - a DIY bug must never take the home screen down
        return try {
            if (FoldDiyMode.isActive(launcher)) {
                FoldDiyTouch.onTouch(launcher, dragLayer, ev)
            } else {
                FoldDiyEntry.onTouch(launcher, dragLayer, ev)
            }
        } catch (e: RuntimeException) {
            android.util.Log.e("FoldDiy", "DIY touch failed", e)
            PASS
        }
    }
}
