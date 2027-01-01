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

package app.lawnchair.dock

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import kotlin.math.roundToInt

/**
 * The trigger window's view (§4.1, §5.1): the bottom strip or an edge handle. It draws nothing
 * (never invalidates) unless the handle hint is on, and then only a faint pill for 1.2 s after an
 * app switch, or unless Developer options › Show trigger strip tints it. A touch that starts on it
 * is fed to [DockTriggerGesture] (the window that got ACTION_DOWN keeps the whole gesture, also
 * once the finger leaves the strip); a swipe or a hold opens the dock; anything else (a tap, a
 * long-press, a sideways or downward move) is handed back for the service to replay in the app.
 * Every event on it is logged with its position, travel and velocity, and why a gesture was turned
 * down. With the debug tint on, the window also watches outside touches (Android zeroes their
 * coordinates for other apps' windows), which tells a finger that missed the strip from a strip
 * that gets no touches at all.
 */
@SuppressLint("ViewConstructor")
class DockTriggerView(
    context: Context,
    private val callbacks: Callbacks,
) : View(context) {

    interface Callbacks {
        /** A finger went down on the trigger: a good moment to read the dock's apps. */
        fun onTriggerDown()

        /** The reveal started: add the dock window. */
        fun onRevealStart()

        /** The finger moved: [travelDp] toward the screen since the touch went down. */
        fun onRevealFollow(travelDp: Float)

        /** The finger lifted: open (commit) or spring back. */
        fun onRevealEnd(commit: Boolean, velocityDpPerS: Float, travelDp: Float)

        /** A finger held still on the trigger: open the dock without a swipe. */
        fun onTriggerHold(heldMs: Long)

        /**
         * A touch that wasn't the dock's (a tap, a long-press, a sideways or downward move): the
         * service replays it in the app underneath. [path] is the finger's raw screen path in px
         * (x, y pairs), the first point where it went down.
         */
        fun onTriggerPassThrough(kind: DockTriggerGesture.PassKind, path: FloatArray, durationMs: Long)

        /** A move that isn't the reveal (sideways, away from the screen, cancelled): nothing happens. */
        fun onTriggerAbandon(why: String)

        fun hapticsOn(): Boolean

        fun log(message: String)
    }

    var trigger: DockTrigger = DockTrigger.BOTTOM
        set(value) {
            field = value
            gesture.trigger = value
        }
    var holdToOpen: Boolean
        get() = gesture.holdToOpen
        set(value) {
            gesture.holdToOpen = value
        }
    var hintColor: Int = 0
        set(value) {
            field = value
            hintPaint.color = value
        }

    /** Developer options › Show trigger strip: tints the whole window (green while a finger is on it). */
    var debugTint: Boolean = false
        set(value) {
            field = value
            updateWillDraw()
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val debugPaint = Paint().apply { style = Paint.Style.FILL }
    private val debugEdge = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val hintRect = RectF()
    private var hintAlpha = 0f
    private var hintAnimator: android.animation.ValueAnimator? = null

    private val gesture = DockTriggerGesture(longPressMs = android.view.ViewConfiguration.getLongPressTimeout().toLong())

    /** The finger's path since the down (raw px), for a stroke pass-through. */
    private val path = ArrayList<Float>(64)
    private var tracker: VelocityTracker? = null
    private var downRawX = 0f
    private var downRawY = 0f
    private var fingerOn = false
    private var outsideCount = 0
    private var touchCount = 0
    private val holdCheck = Runnable { dispatch(gesture.holdCheck(SystemClock.uptimeMillis())) }

    init {
        setWillNotDraw(true)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** Touches seen since the window was added: on it, and outside it (debug tint only). */
    fun touchSummary(): String = "$touchCount on the strip, $outsideCount outside it"

    private fun updateWillDraw() = setWillNotDraw(!debugTint && hintAlpha <= 0f)

    /** Shows the hint pill for 1.2 s (fade in 120 ms, out 300 ms). */
    fun flashHint(reducedMotion: Boolean) {
        hintAnimator?.cancel()
        setWillNotDraw(false)
        val a = android.animation.ValueAnimator.ofFloat(0f, 1f, 1f, 0f).apply {
            duration = 1200L
            addUpdateListener {
                val t = it.animatedFraction * 1200f
                hintAlpha = when {
                    reducedMotion -> if (t < 1080f) 1f else 0f
                    t < 120f -> t / 120f
                    t < 900f -> 1f
                    else -> ((1200f - t) / 300f).coerceIn(0f, 1f)
                }
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    hintAlpha = 0f
                    invalidate()
                    updateWillDraw()
                }
            })
        }
        hintAnimator = a
        a.start()
    }

    /** Stops a hint pill at once (the trigger is moving to another place: the pill mustn't travel with it). */
    fun cancelHint() {
        if (hintAnimator == null && hintAlpha <= 0f) return
        hintAnimator?.removeAllUpdateListeners()
        hintAnimator?.cancel()
        hintAnimator = null
        hintAlpha = 0f
        invalidate()
        updateWillDraw()
    }

    override fun onDraw(canvas: Canvas) {
        if (debugTint) {
            debugPaint.color = if (fingerOn) DEBUG_TOUCH else DEBUG_FILL
            debugEdge.color = if (fingerOn) DEBUG_TOUCH_EDGE else DEBUG_EDGE
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), debugPaint)
            val e = debugEdge.strokeWidth / 2f
            canvas.drawRect(e, e, width - e, height - e, debugEdge)
        }
        if (hintAlpha <= 0f) return
        hintPaint.alpha = (android.graphics.Color.alpha(hintColor) * hintAlpha).toInt()
        val r = 2f * density
        if (trigger == DockTrigger.BOTTOM) {
            val w = 36f * density
            val top = 4f * density
            hintRect.set((width - w) / 2f, top, (width + w) / 2f, top + 4f * density)
        } else {
            val h = 72f * density
            val edge = 2f * density
            val left = if (trigger == DockTrigger.LEFT) edge else width - edge - 4f * density
            hintRect.set(left, (height - h) / 2f, left + 4f * density, (height + h) / 2f)
        }
        canvas.drawRoundRect(hintRect, r, r, hintPaint)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        // An edge handle keeps Android's back gesture out of its 24 × 120 dp (C2, well under the cap)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            systemGestureExclusionRects = if (trigger == DockTrigger.BOTTOM) emptyList() else listOf(Rect(0, 0, width, height))
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val now = event.eventTime
        val xDp = event.rawX / density
        val yDp = event.rawY / density
        when (event.actionMasked) {
            MotionEvent.ACTION_OUTSIDE -> {
                outsideCount++
                if (outsideCount <= 30 || outsideCount % 25 == 0) {
                    val where = if (event.rawX == 0f && event.rawY == 0f) "in another app's window (Android hides where)" else "at ${event.rawX.roundToInt()},${event.rawY.roundToInt()} px"
                    callbacks.log("strip: touch outside #$outsideCount $where")
                }
                return false
            }
            MotionEvent.ACTION_DOWN -> {
                touchCount++
                fingerOn = true
                downRawX = event.rawX
                downRawY = event.rawY
                tracker?.recycle()
                tracker = VelocityTracker.obtain().also { it.addMovement(event) }
                logEvent("down", event, 0f)
                path.clear()
                path.add(event.rawX)
                path.add(event.rawY)
                removeCallbacks(holdCheck)
                if (gesture.holdToOpen) postDelayed(holdCheck, DockGesture.holdMs(trigger))
                dispatch(gesture.down(xDp, yDp, now))
                if (debugTint) invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                tracker?.addMovement(event)
                if (path.size < 400) {
                    path.add(event.rawX)
                    path.add(event.rawY)
                }
                val v = velocityToward()
                logEvent("move", event, v)
                dispatch(gesture.move(xDp, yDp, now))
            }
            MotionEvent.ACTION_UP -> {
                tracker?.addMovement(event)
                path.add(event.rawX)
                path.add(event.rawY)
                val v = velocityToward()
                logEvent("up", event, v)
                removeCallbacks(holdCheck)
                dispatch(gesture.up(xDp, yDp, now, v))
                endTouch()
            }
            MotionEvent.ACTION_CANCEL -> {
                logEvent("cancel", event, 0f)
                removeCallbacks(holdCheck)
                dispatch(gesture.cancel())
                endTouch()
            }
            else -> logEvent("action ${event.actionMasked}", event, 0f)
        }
        return true
    }

    private fun endTouch() {
        fingerOn = false
        tracker?.recycle()
        tracker = null
        if (debugTint) invalidate()
    }

    private fun dispatch(out: DockTriggerGesture.Out) {
        when (out) {
            DockTriggerGesture.Out.None -> Unit
            DockTriggerGesture.Out.Down -> callbacks.onTriggerDown()
            is DockTriggerGesture.Out.RevealStart -> {
                callbacks.onRevealStart()
                callbacks.onRevealFollow(out.travelDp)
            }
            is DockTriggerGesture.Out.Follow -> callbacks.onRevealFollow(out.travelDp)
            is DockTriggerGesture.Out.End -> {
                callbacks.log("strip: ${if (out.commit) "open" else "no open"}: ${out.why}")
                callbacks.onRevealEnd(out.commit, out.velocityDpPerS, out.travelDp)
            }
            is DockTriggerGesture.Out.Hold -> {
                removeCallbacks(holdCheck)
                if (callbacks.hapticsOn()) performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                callbacks.onTriggerHold(out.heldMs)
            }
            is DockTriggerGesture.Out.PassThrough -> callbacks.onTriggerPassThrough(out.kind, path.toFloatArray(), out.durationMs)
            is DockTriggerGesture.Out.Rejected -> {
                removeCallbacks(holdCheck)
                callbacks.onTriggerAbandon(out.why)
            }
        }
    }

    /** One line per event: where, how far from the down, how fast, what the gesture is doing. */
    private fun logEvent(what: String, e: MotionEvent, velocityDpPerS: Float) {
        val dx = (e.rawX - downRawX) / density
        val dy = (e.rawY - downRawY) / density
        val travel = DockGesture.travel(trigger, dx, dy)
        val obscured = when {
            e.flags and MotionEvent.FLAG_WINDOW_IS_OBSCURED != 0 -> " obscured"
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q &&
                e.flags and MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED != 0 -> " partly-obscured"
            else -> ""
        }
        callbacks.log(
            "strip touch $what x=${e.rawX.roundToInt()} y=${e.rawY.roundToInt()} px (view y ${e.y.roundToInt()}) " +
                "dx=${"%.1f".format(dx)} dy=${"%.1f".format(dy)} dp travel=${"%.1f".format(travel)} dp v=${"%.0f".format(velocityDpPerS)} dp/s " +
                "state=${gesture.state.name.lowercase()}$obscured",
        )
    }

    /** Velocity toward the screen, in dp/s. */
    private fun velocityToward(): Float {
        val t = tracker ?: return 0f
        t.computeCurrentVelocity(1000)
        val vx = t.xVelocity / density
        val vy = t.yVelocity / density
        return DockGesture.travel(trigger, vx, vy)
    }

    private companion object {
        const val DEBUG_FILL = 0x66FF2D95
        const val DEBUG_EDGE = 0xFFFF2D95.toInt()
        const val DEBUG_TOUCH = 0x8800C853.toInt()
        const val DEBUG_TOUCH_EDGE = 0xFF00C853.toInt()
    }
}
