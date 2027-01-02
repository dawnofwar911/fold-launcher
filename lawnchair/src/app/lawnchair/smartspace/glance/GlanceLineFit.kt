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

package app.lawnchair.smartspace.glance

import android.content.Context
import android.text.Layout
import android.text.TextUtils
import android.util.AttributeSet
import android.view.View.MeasureSpec
import android.widget.TextView
import app.lawnchair.smartspace.DoubleShadowTextView
import app.lawnchair.views.CustomTextView

/**
 * Origami: keeps a one-line TextView showing the [GlanceSubtitle] fit of its parts for the room it
 * really has, refitting whenever that room changes (fold/unfold, Normal/Full Glance width, an icon
 * coming or going). Without parts it shows the plain text, as before.
 */
class GlanceLineFit(private val view: TextView) {
    private var full: CharSequence? = null
    private var parts: List<GlanceSubtitle.Part>? = null
    private var lead: String? = null

    /** The text's room in px at the last measure; 0 until measured. */
    var room = 0
        private set

    /**
     * Shows [full], or with [parts] the fit of [lead] + parts for the last known room (refitted
     * on the next measure). Returns true when the shown text changed.
     */
    fun set(full: CharSequence?, parts: List<GlanceSubtitle.Part>?, lead: String? = null): Boolean {
        this.full = full
        this.parts = parts?.takeIf { it.isNotEmpty() }
        this.lead = lead
        return apply()
    }

    /** Call from onMeasure with the view's own width spec: refits when it is an exact width. */
    fun onMeasure(widthMeasureSpec: Int) {
        if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.EXACTLY) return
        val r = MeasureSpec.getSize(widthMeasureSpec) - view.compoundPaddingLeft - view.compoundPaddingRight
        room = r
        apply()
    }

    /**
     * The text for [roomPx]; the plain text when there is no room yet. Without parts a line joined
     * like them is fitted by its pieces ([GlanceSubtitle.partsOf]); a piece still too wide is cut
     * after a whole word ([GlanceSubtitle.wholeWords]), never mid-word (EG PR #69, 2 Jan 2027).
     */
    fun textFor(roomPx: Int): CharSequence? {
        if (roomPx <= 0) return full
        val paint = view.paint
        val measure: (String) -> Float = { Layout.getDesiredWidth(it, paint) }
        val p = parts ?: GlanceSubtitle.partsOf(full)
        if (p == null) {
            val plain = full ?: return null
            if (Layout.getDesiredWidth(plain, paint) <= roomPx) return plain
            return GlanceSubtitle.wholeWords(plain.toString(), roomPx.toFloat(), measure)
        }
        return GlanceSubtitle.wholeWords(GlanceSubtitle.fit(p, roomPx.toFloat(), measure, lead), roomPx.toFloat(), measure)
    }

    private fun apply(): Boolean {
        val text = textFor(room)
        if (TextUtils.equals(view.text, text)) return false
        view.text = text
        return true
    }
}

/** Origami: the 2-row Glance's support line, fitted from its parts ([GlanceLineFit]). */
class GlanceFitTextView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : DoubleShadowTextView(context, attrs) {
    val fit = GlanceLineFit(this)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        fit.onMeasure(widthMeasureSpec)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}

/** Origami: a plain (no double shadow) fitted line, for the wide Glance's tiles. */
class GlanceFitPlainTextView(context: Context) : CustomTextView(context) {
    val fit = GlanceLineFit(this)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        fit.onMeasure(widthMeasureSpec)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}
