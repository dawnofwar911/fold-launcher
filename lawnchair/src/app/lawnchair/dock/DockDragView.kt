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

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.text.TextPaint
import android.view.View
import android.view.animation.PathInterpolator
import kotlin.math.max

/**
 * The drag targets window (§3 window 3, board 04): full screen, never touchable (the drag keeps
 * flowing to the window that got ACTION_DOWN, the dock or its drawer). Draws the scrim, the
 * targets (Open full screen band, Split left / Split right, Pop-up view with Shizuku), the lit
 * target (accent container fill, 3 dp accent rim, a soft bloom) and the lifted icon under the
 * finger. Only transforms, alpha and colour animate (§7).
 */
@SuppressLint("ViewConstructor")
class DockDragView(
    context: Context,
    private val style: DockStyle,
    private val zones: DockDropZones,
    iconIn: Drawable?,
    private val label: CharSequence,
    private val leftBestEffort: Boolean,
    startX: Float,
    startY: Float,
) : View(context) {

    private val density = resources.displayMetrics.density

    /** A copy: the dock's own icon keeps its bounds and alpha. */
    private val icon: Drawable? = iconIn?.constantState?.newDrawable(resources)?.mutate() ?: iconIn
    private val emphasized = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
    private val accelerate = PathInterpolator(0.3f, 0f, 0.8f, 0.15f)

    private var fingerX = startX
    private var fingerY = startY
    private var lit: DockDropTarget = DockDropTarget.CANCEL
    private var litProgress = 0f
    private var appear = 0f
    private var iconScale = 1f
    private var iconAlpha = 1f
    private var iconX = startX
    private var iconY = startY

    private val scrim = Paint().apply { color = Color.BLACK }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val dashed = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        pathEffect = DashPathEffect(floatArrayOf(8f * density, 6f * density), 0f)
    }
    private val bloom = Paint(Paint.ANTI_ALIAS_FLAG)
    private val title = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 20f * density
        textAlign = Paint.Align.CENTER
        isFakeBoldText = false
    }
    private val note = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 14f * density
        textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()

    // Stage 1 drop preview (One UI drag-to-split): the half it lands in, softly lit, the app's icon large in it
    private val previewFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val previewRim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val previewIcon: Drawable? = iconIn?.constantState?.newDrawable(resources)?.mutate()
    private val previewRect = RectF()
    private var appearAnim: ValueAnimator? = null
    private var litAnim: ValueAnimator? = null
    private var iconAnim: ValueAnimator? = null

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** Scrim 0 → 32 % over 150 ms, targets 0.98 → 1 with alpha (§7), the icon lifts 1 → 1.3. */
    fun appear() {
        if (style.reducedMotion) {
            appear = 1f
            iconScale = 1f
            invalidate()
            return
        }
        appearAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 180
            interpolator = emphasized
            addUpdateListener {
                appear = it.animatedValue as Float
                iconScale = 1f + 0.3f * appear
                invalidate()
            }
            start()
        }
    }

    /** The finger moved; returns the target under it (the caller gives the haptic on a change). */
    fun moveTo(x: Float, y: Float): DockDropTarget {
        fingerX = x
        fingerY = y
        iconX = x
        iconY = y
        val t = zones.hitTest(x, y)
        if (t != lit) {
            lit = t
            litAnim?.cancel()
            litProgress = 0f
            litAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = if (style.reducedMotion) 0 else 120
                addUpdateListener {
                    litProgress = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }
        invalidate()
        return t
    }

    /** Drop: the icon flies to the target's centre, 1.3 → 0.6×, and fades (160 ms); then [end]. */
    fun drop(target: DockDropTarget, end: () -> Unit) {
        val r = zones.rectOf(target)
        if (r == null || style.reducedMotion) {
            fadeOut(end)
            return
        }
        val fromX = iconX
        val fromY = iconY
        val fromScale = iconScale
        iconAnim?.cancel()
        iconAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 160
            interpolator = accelerate
            addUpdateListener {
                val f = it.animatedValue as Float
                iconX = fromX + (r.centerX - fromX) * f
                iconY = fromY + ((r.top + r.bottom) / 2f - fromY) * f
                iconScale = fromScale + (0.6f - fromScale) * f
                iconAlpha = 1f - f
                appear = 1f - f * 0.8f
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) = end()
            })
            start()
        }
    }

    /** Cancel: the icon goes back to its slot ([slotX], [slotY]) and everything fades (§7 cancel). */
    fun cancelTo(slotX: Float, slotY: Float, end: () -> Unit) {
        if (style.reducedMotion) {
            fadeOut(end)
            return
        }
        val fromX = iconX
        val fromY = iconY
        val fromScale = iconScale
        iconAnim?.cancel()
        iconAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 240
            interpolator = PathInterpolator(0.34f, 1.3f, 0.64f, 1f)
            addUpdateListener {
                val f = it.animatedValue as Float
                iconX = fromX + (slotX - fromX) * f
                iconY = fromY + (slotY - fromY) * f
                iconScale = fromScale + (1f - fromScale) * f
                appear = max(0f, 1f - f * 1.2f)
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) = end()
            })
            start()
        }
    }

    private fun fadeOut(end: () -> Unit) {
        animate().alpha(0f).setDuration(120).withEndAction { end() }.start()
    }

    fun cancelAnimations() {
        appearAnim?.cancel()
        litAnim?.cancel()
        iconAnim?.cancel()
        animate().cancel()
    }

    override fun onDraw(canvas: Canvas) {
        scrim.alpha = (0.32f * 255 * appear).toInt()
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrim)
        val s = 0.98f + 0.02f * appear
        canvas.save()
        canvas.scale(s, s, width / 2f, height / 2f)
        drawTarget(canvas, DockDropTarget.FULL_SCREEN, zones.full, 28f, "Open full screen", null)
        drawTarget(canvas, DockDropTarget.LEFT, zones.left, 28f, "Split left", if (leftBestEffort) "May open on the right" else null)
        drawTarget(canvas, DockDropTarget.RIGHT, zones.right, 28f, "Split right", null)
        zones.popup?.let { drawTarget(canvas, DockDropTarget.POPUP, it, 24f, "Pop-up view", "Shizuku") }
        canvas.restore()
        // Over the targets: the half it lands in, then the icon under the finger
        drawPreview(canvas)
        drawIcon(canvas)
    }

    private fun drawTarget(canvas: Canvas, target: DockDropTarget, r: DockRect, radiusDp: Float, text: String, sub: String?) {
        // A half under the finger is the preview's (drawPreview): its target stays quiet
        val half = target == DockDropTarget.LEFT || target == DockDropTarget.RIGHT
        val isLit = lit == target && !half
        val p = if (isLit) litProgress else 0f
        val a = appear
        rect.set(r.left.toFloat(), r.top.toFloat(), r.right.toFloat(), r.bottom.toFloat())
        val radius = radiusDp * density
        // The lit half's own target fades back so the preview reads first
        val quiet = if (half && lit == target) 1f - 0.6f * litProgress else 1f
        fill.color = blend(style.targetSurface, style.litSurface, p)
        fill.alpha = (Color.alpha(fill.color) * a * quiet).toInt()
        canvas.drawRoundRect(rect, radius, radius, fill)
        if (isLit && p > 0f) {
            // A soft radial bloom (16 % accent) under the finger, and the 3 dp rim: light, not a line
            val bloomR = max(rect.width(), rect.height()) * 0.6f
            bloom.shader = RadialGradient(
                fingerX.coerceIn(rect.left, rect.right), fingerY.coerceIn(rect.top, rect.bottom), bloomR,
                Color.argb((41 * p * a).toInt(), Color.red(style.peach), Color.green(style.peach), Color.blue(style.peach)),
                Color.TRANSPARENT, Shader.TileMode.CLAMP,
            )
            canvas.save()
            canvas.clipRect(rect)
            canvas.drawRoundRect(rect, radius, radius, bloom)
            canvas.restore()
            rim.strokeWidth = 1.5f * density * p
            rim.color = style.peach
            rim.alpha = (255 * a * p).toInt()
            val inset = rim.strokeWidth / 2f
            rect.inset(inset, inset)
            canvas.drawRoundRect(rect, radius, radius, rim)
            rect.inset(-inset, -inset)
        } else if (target == DockDropTarget.LEFT && leftBestEffort) {
            dashed.color = style.onSurfaceVariant
            dashed.alpha = (160 * a).toInt()
            canvas.drawRoundRect(rect, radius, radius, dashed)
        }
        val textColor = style.onSurface
        title.color = textColor
        title.alpha = (255 * a * quiet).toInt()
        note.color = if (isLit) textColor else style.onSurfaceVariant
        note.alpha = (220 * a).toInt()
        val cy = rect.centerY()
        val line = when {
            isLit && target == DockDropTarget.POPUP -> "Release to open $label here"
            half && lit == target -> null
            else -> sub
        }
        if (line != null && rect.height() > 64f * density) {
            canvas.drawText(text, rect.centerX(), cy - 4f * density, title)
            canvas.drawText(line, rect.centerX(), cy + 22f * density, note)
        } else {
            canvas.drawText(text, rect.centerX(), cy + title.textSize / 3f, title)
        }
    }

    /** The half the app will land in: a soft peach wash, a fine rim, the app's icon large in its middle. */
    private fun drawPreview(canvas: Canvas) {
        if (lit != DockDropTarget.LEFT && lit != DockDropTarget.RIGHT) return
        val area = DockDropPreview.area(lit, zones, width, height, height - zones.cancelTop) ?: return
        val p = litProgress * appear
        if (p <= 0f) return
        val m = 8f * density
        previewRect.set(area.left + m, area.top + m + 36f * density, area.right - m, area.bottom - m)
        val radius = 28f * density
        previewFill.color = style.previewFill
        previewFill.alpha = (Color.alpha(style.previewFill) * p).toInt()
        canvas.drawRoundRect(previewRect, radius, radius, previewFill)
        previewRim.strokeWidth = 1.5f * density
        previewRim.color = style.peach
        previewRim.alpha = (128 * p).toInt()
        canvas.drawRoundRect(previewRect, radius, radius, previewRim)
        val d = previewIcon ?: return
        val size = DockDropPreview.iconPx(area, density) * (0.85f + 0.15f * p)
        val cx = previewRect.centerX()
        val cy = previewRect.centerY()
        d.setBounds((cx - size / 2f).toInt(), (cy - size / 2f).toInt(), (cx + size / 2f).toInt(), (cy + size / 2f).toInt())
        d.alpha = (255 * p).toInt().coerceIn(0, 255)
        d.draw(canvas)
    }

    private fun drawIcon(canvas: Canvas) {
        val d = icon ?: return
        // Over a half the preview carries the icon: the one under the finger steps back
        val overHalf = (lit == DockDropTarget.LEFT || lit == DockDropTarget.RIGHT)
        val size = DockGeometry.ICON_DP * density * iconScale * (if (overHalf) 1f - 0.25f * litProgress else 1f)
        val l = (iconX - size / 2f).toInt()
        val t = (iconY - size / 2f - 24f * density * (iconScale - 1f) / 0.3f).toInt()
        d.setBounds(l, t, l + size.toInt(), t + size.toInt())
        val old = d.alpha
        d.alpha = (255 * iconAlpha * (if (overHalf) 1f - 0.4f * litProgress else 1f)).toInt().coerceIn(0, 255)
        d.draw(canvas)
        d.alpha = old
    }

    private fun blend(a: Int, b: Int, t: Float): Int {
        val f = t.coerceIn(0f, 1f)
        return Color.argb(
            (Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * f).toInt(),
            (Color.red(a) + (Color.red(b) - Color.red(a)) * f).toInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * f).toInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * f).toInt(),
        )
    }
}
