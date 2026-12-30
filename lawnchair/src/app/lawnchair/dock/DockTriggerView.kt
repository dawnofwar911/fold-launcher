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

/**
 * The trigger window's view (§4.1, §5.1): the bottom strip or an edge handle. It draws nothing
 * (never invalidates) unless the handle hint is on, and then only a faint pill for 1.2 s after an
 * app switch. A touch that starts on it is tracked; once it is recognised as the reveal it drives
 * the dock (the window that got ACTION_DOWN keeps the whole gesture); a tap is swallowed (v1).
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

        /** A tap (or a hold) on the strip, swallowed in v1 (tap pass-through is v3). */
        fun onTriggerTap(durationMs: Long)

        /** A horizontal move on the strip: nothing happens. */
        fun onTriggerAbandon()
    }

    var trigger: DockTrigger = DockTrigger.BOTTOM
    var hintColor: Int = 0
        set(value) {
            field = value
            hintPaint.color = value
        }

    private val density = resources.displayMetrics.density
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hintRect = RectF()
    private var hintAlpha = 0f
    private var hintAnimator: android.animation.ValueAnimator? = null

    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var decision = DockGesture.Decision.PENDING
    private var maxTravel = 0f
    private var lastTravel = 0f
    private var tracker: VelocityTracker? = null

    init {
        setWillNotDraw(true)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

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
                    setWillNotDraw(true)
                }
            })
        }
        hintAnimator = a
        a.start()
    }

    override fun onDraw(canvas: Canvas) {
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
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                downTime = SystemClock.uptimeMillis()
                decision = DockGesture.Decision.PENDING
                maxTravel = 0f
                lastTravel = 0f
                tracker?.recycle()
                tracker = VelocityTracker.obtain().also { it.addMovement(event) }
                callbacks.onTriggerDown()
            }
            MotionEvent.ACTION_MOVE -> {
                tracker?.addMovement(event)
                val dx = (event.rawX - downX) / density
                val dy = (event.rawY - downY) / density
                val travel = DockGesture.travel(trigger, dx, dy)
                when (decision) {
                    DockGesture.Decision.PENDING -> {
                        decision = DockGesture.recognise(trigger, dx, dy)
                        if (decision == DockGesture.Decision.REVEAL) {
                            callbacks.onRevealStart()
                            callbacks.onRevealFollow(travel)
                        } else if (decision == DockGesture.Decision.ABANDON) {
                            callbacks.onTriggerAbandon()
                        }
                    }
                    DockGesture.Decision.REVEAL -> {
                        if (DockGesture.cancelsByMovingBack(maxTravel, travel)) {
                            decision = DockGesture.Decision.ABANDON
                            callbacks.onRevealEnd(false, 0f, travel)
                        } else {
                            callbacks.onRevealFollow(travel)
                        }
                    }
                    DockGesture.Decision.ABANDON -> Unit
                }
                maxTravel = maxOf(maxTravel, travel)
                lastTravel = travel
            }
            MotionEvent.ACTION_UP -> {
                tracker?.addMovement(event)
                val dx = (event.rawX - downX) / density
                val dy = (event.rawY - downY) / density
                val travel = DockGesture.travel(trigger, dx, dy)
                when (decision) {
                    DockGesture.Decision.REVEAL -> {
                        val v = velocityToward()
                        callbacks.onRevealEnd(DockGesture.commits(travel, v), v, travel)
                    }
                    DockGesture.Decision.PENDING -> callbacks.onTriggerTap(SystemClock.uptimeMillis() - downTime)
                    DockGesture.Decision.ABANDON -> Unit
                }
                decision = DockGesture.Decision.ABANDON
                tracker?.recycle()
                tracker = null
            }
            MotionEvent.ACTION_CANCEL -> {
                if (decision == DockGesture.Decision.REVEAL) callbacks.onRevealEnd(false, 0f, lastTravel)
                decision = DockGesture.Decision.ABANDON
                tracker?.recycle()
                tracker = null
            }
        }
        return true
    }

    /** Release velocity toward the screen, in dp/s. */
    private fun velocityToward(): Float {
        val t = tracker ?: return 0f
        t.computeCurrentVelocity(1000)
        val vx = t.xVelocity / density
        val vy = t.yVelocity / density
        return DockGesture.travel(trigger, vx, vy)
    }
}
