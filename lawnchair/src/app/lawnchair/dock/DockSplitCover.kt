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

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager

/**
 * Origami Dock › Cover the split switch (build 316, Alex: "Can we remove that flash?"): while the
 * dock opens an app that has no task beside the one on screen, a full-screen accessibility
 * overlay draws the split as it will look (the app that stays on its half, the dropped app on
 * the other, each as its icon and name on a panel, the divider's gap between) from before the
 * launch until the window list reads the split, then fades. Whatever One UI shows underneath
 * (the app full screen for a moment, the split animation) is never seen.
 *
 * Never touchable or focusable (touches go to the apps under it), no screen content read (icons
 * and labels only, no screenshot), and it always goes: on the split, when the request ends or
 * is cancelled, on screen off, and after [DockCoverRules.MAX_MS] whatever happens. Main thread.
 */
class DockSplitCover(private val context: Context, private val wm: WindowManager, private val log: (String) -> Unit) {

    /** One half: the app's icon and name. */
    class Half(val icon: Drawable?, val label: CharSequence, val dropped: Boolean)

    private val main = Handler(Looper.getMainLooper())
    private var view: CoverView? = null
    private var shownAt = 0L
    private var lifting = false
    private val failsafe = Runnable { lift("still up after ${DockCoverRules.MAX_MS} ms (failsafe)", fade = false) }

    val isShowing: Boolean get() = view != null

    /**
     * Shows the cover over the whole screen; [onShown] runs once its first frame is on screen
     * (after the fade-in), or at once when the window couldn't be added.
     */
    fun show(left: Half, right: Half, screenW: Int, screenH: Int, style: DockStyle, why: String, onShown: (Boolean) -> Unit) {
        removeNow("replaced")
        val v = CoverView(context, left, right, style)
        val params = DockOverlay.overlayParams(screenW, screenH, touchable = false).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            title = "OrigamiDockSplitCover"
            // Translucent (from overlayParams) so the fade works; the view itself paints every pixel
            windowAnimations = 0
        }
        val t0 = SystemClock.uptimeMillis()
        try {
            wm.addView(v, params)
        } catch (t: Throwable) {
            log("split cover: not shown ($why): ${t.javaClass.simpleName}: ${t.message}")
            onShown(false)
            return
        }
        view = v
        shownAt = t0
        lifting = false
        main.removeCallbacks(failsafe)
        main.postDelayed(failsafe, DockCoverRules.MAX_MS)
        v.alpha = 0f
        var done = false
        val shown = Runnable {
            if (done) return@Runnable
            done = true
            log("split cover: on screen ($why) ${SystemClock.uptimeMillis() - t0} ms after it was added, ${screenW}×$screenH")
            onShown(true)
        }
        v.animate().alpha(1f).setDuration(if (style.reducedMotion) 0L else DockCoverRules.FADE_IN_MS)
            .withEndAction { v.postOnAnimation(shown) }.start()
        v.startDropPulse(style.reducedMotion)
        // Never leave the worker waiting on an animation that didn't run
        main.postDelayed(shown, DockCoverRules.SHOWN_WAIT_MS)
    }

    /** Fades the cover out after [DockCoverRules.LIFT_DELAY_MS] (the split's halves draw first); idempotent. */
    fun lift(why: String, fade: Boolean = true) {
        val v = view ?: return
        if (lifting && fade) return
        lifting = true
        main.removeCallbacks(failsafe)
        val up = SystemClock.uptimeMillis() - shownAt
        if (!fade) {
            log("split cover: removed ($why) after $up ms")
            removeView(v)
            return
        }
        main.postDelayed({
            if (view !== v) return@postDelayed
            log("split cover: lifting ($why) after ${SystemClock.uptimeMillis() - shownAt} ms")
            v.animate().cancel()
            v.animate().alpha(0f).setDuration(DockCoverRules.FADE_OUT_MS).withEndAction { removeView(v) }.start()
            // and gone even when the animation never ends
            main.postDelayed({ removeView(v) }, DockCoverRules.FADE_OUT_MS + 300L)
        }, DockCoverRules.LIFT_DELAY_MS)
    }

    /** Gone at once (screen off, service torn down). */
    fun removeNow(why: String) {
        val v = view ?: return
        main.removeCallbacks(failsafe)
        log("split cover: removed now ($why) after ${SystemClock.uptimeMillis() - shownAt} ms")
        removeView(v)
    }

    private fun removeView(v: CoverView) {
        if (view === v) view = null
        v.animate().cancel()
        v.stopDropPulse()
        if (v.isAttachedToWindow) runCatching { wm.removeViewImmediate(v) }
    }

    /** The preview: two panels, an icon and a name on each. */
    private class CoverView(context: Context, private val left: Half, private val right: Half, private val style: DockStyle) : View(context) {
        private val back = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (style.dark) Color.rgb(14, 11, 9) else Color.rgb(232, 226, 218) }
        private val panel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = style.menuSurface }
        private val panelLit = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = blend(style.menuSurface, style.accentContainer, 0.35f) }
        private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = style.onSurface
            textSize = style.px(16f)
            textAlign = Paint.Align.CENTER
        }
        private val rect = RectF()
        private var pulse = 1f
        private var pulseAnimator: android.animation.ValueAnimator? = null

        fun startDropPulse(reduced: Boolean) {
            if (reduced) return
            pulseAnimator = android.animation.ValueAnimator.ofFloat(0.9f, 1f).apply {
                duration = 260L
                interpolator = android.view.animation.DecelerateInterpolator()
                addUpdateListener {
                    pulse = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        fun stopDropPulse() {
            pulseAnimator?.cancel()
            pulseAnimator = null
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), back)
            val (l, r) = DockCoverRules.halves(width, height, DockCoverRules.GAP_PX)
            drawHalf(canvas, l, left)
            drawHalf(canvas, r, right)
        }

        private fun drawHalf(canvas: Canvas, box: DockRect, half: Half) {
            val radius = style.px(24f)
            rect.set(box.left.toFloat(), box.top.toFloat(), box.right.toFloat(), box.bottom.toFloat())
            canvas.drawRoundRect(rect, radius, radius, if (half.dropped) panelLit else panel)
            val size = style.px(88f) * (if (half.dropped) pulse else 1f)
            val cx = box.centerX
            val cy = box.top + box.height / 2f - style.px(16f)
            half.icon?.let { d ->
                d.setBounds((cx - size / 2).toInt(), (cy - size / 2).toInt(), (cx + size / 2).toInt(), (cy + size / 2).toInt())
                d.draw(canvas)
            }
            val label = TextUtils.ellipsize(half.label, text, box.width - style.px(48f), TextUtils.TruncateAt.END).toString()
            canvas.drawText(label, cx, cy + style.px(88f) / 2 + style.px(32f), text)
        }

        private fun blend(a: Int, b: Int, t: Float): Int = Color.rgb(
            (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt(),
        )
    }
}
