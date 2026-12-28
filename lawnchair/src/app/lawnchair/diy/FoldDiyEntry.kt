package app.lawnchair.diy

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.Launcher
import com.android.launcher3.LauncherState
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.android.launcher3.dragndrop.DragLayer
import com.android.launcher3.statemanager.StateManager
import com.android.launcher3.views.BaseDragLayer
import kotlin.math.hypot

/**
 * Fold Launcher: ways into DIY Home, as in Good Lock.
 *
 * - The home screen edit mode (long-press menu → Edit home screen, or a two-finger pinch in on
 *   the home screen) shows a "DIY Home" button at the top right.
 * - The long-press menu keeps its "DIY Home" item, and app, folder and widget popups have one
 *   too ([FoldDiyHomeShortcut], [FoldDiyMode.enterAndSelect]).
 */
object FoldDiyEntry {

    private const val PINCH_IN = 0.72f

    private var pill: View? = null
    private var pinchSpan0 = 0f
    private var pinching = false
    private var swallow = false

    @JvmStatic
    fun install(launcher: Launcher) {
        launcher.stateManager.addStateListener(object : StateManager.StateListener<LauncherState> {
            override fun onStateTransitionStart(toState: LauncherState) {
                if (toState == LauncherState.EDIT_MODE) showPill(launcher) else hidePill()
            }

            override fun onStateTransitionComplete(finalState: LauncherState) {
                if (finalState == LauncherState.EDIT_MODE) showPill(launcher) else hidePill()
            }
        })
    }

    private fun showPill(launcher: Launcher) {
        if (pill?.isAttachedToWindow == true) return
        hidePill()
        val dp = { v: Float -> Utilities.dpToPx(v) }
        val v = TextView(launcher).apply {
            text = launcher.getString(R.string.fold_diy_mode)
            setTextColor(Color.BLACK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(16f), dp(9f), dp(16f), dp(9f))
            background = GradientDrawable().apply {
                cornerRadius = dp(20f).toFloat()
                setColor(Color.WHITE)
            }
            elevation = dp(4f).toFloat()
            setOnClickListener {
                hidePill()
                FoldDiyMode.enter(launcher)
            }
        }
        val lp = BaseDragLayer.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.TOP or Gravity.END
            topMargin = dp(12f)
            rightMargin = dp(16f)
            marginEnd = dp(16f)
        }
        launcher.dragLayer.addView(v, lp)
        v.alpha = 0f
        v.animate().alpha(1f).setDuration(180L).start()
        pill = v
    }

    private fun hidePill() {
        pill?.let { (it.parent as? ViewGroup)?.removeView(it) }
        pill = null
    }

    /** Two-finger pinch in on the home screen opens the edit mode (outside DIY Home). */
    @JvmStatic
    fun onTouch(launcher: Launcher, dragLayer: DragLayer, ev: MotionEvent): Int {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) swallow = false
        if (swallow) {
            // the rest of a pinch that opened the edit mode
            if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) swallow = false
            return FoldDiyGestures.CONSUME
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> pinching = false
            MotionEvent.ACTION_POINTER_DOWN -> {
                pinching = ev.pointerCount == 2 && launcher.isInState(LauncherState.NORMAL) &&
                    !launcher.dragController.isDragging &&
                    AbstractFloatingView.getTopOpenView(launcher) == null &&
                    !launcher.workspace.isPageInTransition
                if (pinching) pinchSpan0 = span(ev)
            }
            MotionEvent.ACTION_MOVE -> if (pinching && ev.pointerCount >= 2 && pinchSpan0 > Utilities.dpToPx(60f)) {
                if (span(ev) < pinchSpan0 * PINCH_IN) {
                    pinching = false
                    swallow = true
                    launcher.stateManager.goToState(LauncherState.EDIT_MODE)
                    return FoldDiyGestures.CONSUME_AND_CANCEL
                }
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> pinching = false
        }
        return FoldDiyGestures.PASS
    }

    private fun span(ev: MotionEvent) = hypot(ev.getX(0) - ev.getX(1), ev.getY(0) - ev.getY(1))
}
