package app.lawnchair.hotseat

import android.graphics.Rect
import android.view.MotionEvent
import android.view.ViewConfiguration
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.Launcher
import com.android.launcher3.LauncherState
import com.android.launcher3.Utilities
import com.android.launcher3.util.TouchController
import kotlin.math.abs

/**
 * Origami: opens the home dock's tray ([HomeDockTray]) with a swipe up that starts on the dock, or
 * a tap on its handle, while the Dock style has a tray (Swipe-up tray, or Two rows + pages resting
 * at one row). Checked before the drawer's swipe-up, so a swipe that starts anywhere else on Home
 * still opens the drawer; a sideways swipe on the dock is left to the dock and the home pages.
 */
class HomeDockTrayTouchController(private val launcher: Launcher) : TouchController {

    private val slop = ViewConfiguration.get(launcher).scaledTouchSlop
    private val rect = Rect()
    private var tracking = false
    private var onHandle = false
    private var downX = 0f
    private var downY = 0f
    private var consumed = false

    override fun onControllerInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                consumed = false
                tracking = canStart(ev)
                downX = ev.x
                downY = ev.y
                // A tap on the handle is ours from the start (the handle sits above the dock)
                return tracking && onHandle
            }
            MotionEvent.ACTION_MOVE -> {
                if (!tracking) return false
                val dx = ev.x - downX
                val dy = ev.y - downY
                if (TrayGesture.isHorizontal(dx, dy, slop.toFloat())) {
                    tracking = false
                    return false
                }
                if (TrayGesture.opensTray(dx, dy, slop.toFloat())) {
                    tracking = false
                    consumed = true
                    HomeDockTray.open(launcher, "swipe")
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> tracking = false
        }
        return false
    }

    override fun onControllerTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (onHandle && !consumed && TrayGesture.opensTray(ev.x - downX, ev.y - downY, slop.toFloat())) {
                consumed = true
                HomeDockTray.open(launcher, "handle swipe")
            }
            MotionEvent.ACTION_UP -> {
                if (onHandle && !consumed && abs(ev.x - downX) < slop && abs(ev.y - downY) < slop) {
                    HomeDockTray.open(launcher, "handle")
                }
                consumed = false
                onHandle = false
            }
            MotionEvent.ACTION_CANCEL -> {
                consumed = false
                onHandle = false
            }
        }
        return true
    }

    private fun canStart(ev: MotionEvent): Boolean {
        onHandle = false
        if ((ev.edgeFlags and Utilities.EDGE_NAV_BAR) != 0) return false
        if (!launcher.deviceProfile.isFoldDockTray) return false
        if (!launcher.isInState(LauncherState.NORMAL)) return false
        if (AbstractFloatingView.getTopOpenView(launcher) != null) return false
        val hotseat = launcher.hotseat ?: return false
        val handle = hotseat.foldTrayHandle
        if (handle != null) {
            launcher.dragLayer.getDescendantRectRelativeToSelf(handle, rect)
            if (rect.contains(ev.x.toInt(), ev.y.toInt())) {
                onHandle = true
                return true
            }
        }
        return launcher.dragLayer.isEventOverView(hotseat, ev)
    }
}

/** The tray gesture's rules, pure (HomeDockStyleTest). */
object TrayGesture {
    /** A swipe past [slop] that is more sideways than up or down: the dock's and the pages'. */
    @JvmStatic
    fun isHorizontal(dx: Float, dy: Float, slop: Float): Boolean = abs(dx) > slop && abs(dx) > abs(dy)

    /** A swipe up past [slop] that is more up than sideways opens the tray. */
    @JvmStatic
    fun opensTray(dx: Float, dy: Float, slop: Float): Boolean = dy < -slop && abs(dy) > abs(dx)
}
