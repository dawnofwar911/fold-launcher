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

package app.lawnchair.views

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import com.android.launcher3.CellLayout
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.android.launcher3.Workspace
import com.android.launcher3.util.Themes

/**
 * Origami: a short hint, with the paper crane, on a home screen that has nothing on it yet (one
 * page, no apps, widgets or Glance). Drawn by the page's own item container, so it goes away as
 * soon as something is added and comes back if the last item is removed. Never shown on a page
 * that has anything on it, on the dock, in folders or while there are other pages.
 */
class OrigamiEmptyHomeHint(private val container: ViewGroup) {

    private val context = container.context
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = runCatching { Themes.getAttrColor(context, R.attr.workspaceTextColor) }.getOrDefault(Color.WHITE)
        textSize = Utilities.dpToPx(15f).toFloat()
        setShadowLayer(Utilities.dpToPx(2f).toFloat(), 0f, Utilities.dpToPx(1f).toFloat(), 0x66000000)
    }
    private val crane: Drawable? = runCatching {
        ContextCompat.getDrawable(context, R.drawable.ic_origami_monochrome)?.mutate()?.apply {
            setTint(textPaint.color)
        }
    }.getOrNull()
    private val text = context.getString(R.string.fold_empty_home_hint)
    private var layout: StaticLayout? = null
    private var layoutWidth = -1

    fun draw(canvas: Canvas) {
        if (!shouldShow()) return
        val width = container.width - container.paddingLeft - container.paddingRight
        if (width <= 0 || container.height <= 0) return
        val textWidth = (width * 0.8f).toInt().coerceAtMost(Utilities.dpToPx(320f))
        if (layout == null || layoutWidth != textWidth) {
            layout = StaticLayout.Builder.obtain(text, 0, text.length, textPaint, textWidth)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setLineSpacing(0f, 1.15f)
                .build()
            layoutWidth = textWidth
        }
        val textLayout = layout ?: return
        val craneSize = Utilities.dpToPx(56f)
        val gap = Utilities.dpToPx(12f)
        val blockHeight = craneSize + gap + textLayout.height
        val top = (container.height * 0.55f - blockHeight / 2f).toInt().coerceAtLeast(0)
        val centerX = container.paddingLeft + width / 2
        crane?.let {
            it.setBounds(centerX - craneSize / 2, top, centerX + craneSize / 2, top + craneSize)
            it.alpha = 220
            it.draw(canvas)
        }
        canvas.save()
        canvas.translate((centerX - textWidth / 2).toFloat(), (top + craneSize + gap).toFloat())
        textLayout.draw(canvas)
        canvas.restore()
    }

    private fun shouldShow(): Boolean {
        if (container.childCount != 0) return false
        val page = container.parent as? CellLayout ?: return false
        val workspace = page.parent as? Workspace<*> ?: return false
        if (workspace.childCount != 1 || workspace.getChildAt(0) !== page) return false
        return page.visibility == View.VISIBLE
    }
}
