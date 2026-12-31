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

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

/**
 * An app pair's dock icon: the left app's icon at the top left and the right app's at the
 * bottom right, each 64 % of the slot, on a faint rounded plate (one shape, no colour of its own).
 */
class DockPairIcon(
    left: Drawable?,
    right: Drawable?,
    private val plateColor: Int,
) : Drawable() {
    private val a: Drawable? = left?.constantState?.newDrawable()?.mutate() ?: left
    private val b: Drawable? = right?.constantState?.newDrawable()?.mutate() ?: right
    private val plate = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = plateColor }
    private val rect = RectF()
    private var alphaValue = 255

    override fun draw(canvas: Canvas) {
        val r = bounds
        if (r.isEmpty) return
        val w = r.width().toFloat()
        val h = r.height().toFloat()
        rect.set(r.left.toFloat(), r.top.toFloat(), r.right.toFloat(), r.bottom.toFloat())
        plate.alpha = (android.graphics.Color.alpha(plateColor) * alphaValue / 255f).toInt()
        canvas.drawRoundRect(rect, w * 0.3f, h * 0.3f, plate)
        val s = (w * SHARE).toInt()
        val pad = (w * 0.04f).toInt()
        a?.apply {
            setBounds(r.left + pad, r.top + pad, r.left + pad + s, r.top + pad + s)
            alpha = alphaValue
            draw(canvas)
        }
        b?.apply {
            setBounds(r.right - pad - s, r.bottom - pad - s, r.right - pad, r.bottom - pad)
            alpha = alphaValue
            draw(canvas)
        }
    }

    override fun setAlpha(alpha: Int) {
        alphaValue = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        a?.colorFilter = colorFilter
        b?.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    companion object {
        const val SHARE = 0.64f
    }
}
