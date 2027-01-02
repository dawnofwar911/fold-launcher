/*
 * Copyright (C) 2027 dawnofwar911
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

package app.lawnchair.smartspace

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import app.lawnchair.smartspace.glance.wide.GlanceWidePanelView

/**
 * Origami (2 Jan 2027, Enhanced Glance PR #69 "wide Glance must page as one widget"): one page of
 * the Glance's card pager: the card, and on the wide Glance that card's own detail panel beside it
 * (GlancePagerMotion.pageBoxes). The pager moves the page as one, so card and panel slide by one
 * stride inside one clip and the next card comes in with its panel already bound. Off the wide
 * Glance it is just the card.
 *
 * A touch that goes down on the panel goes only to the panel (its buttons, its rows): a tap there
 * never opens the card. A sideways drag is still taken by the pager, as on the card.
 */
@SuppressLint("ViewConstructor")
class GlanceWidePage(context: Context, val card: BcSmartspaceCard) : FrameLayout(context) {

    /** The card's detail panel on the wide Glance; made the first time a card has one. */
    var panel: GlanceWidePanelView? = null
        private set

    private var downOnPanel = false

    init {
        clipChildren = true
        addView(card, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER_VERTICAL))
    }

    /** The card's height in the page ([height] px, or the whole page for <= 0), centred. */
    fun setCardHeight(height: Int) {
        val lp = card.layoutParams as LayoutParams
        val h = if (height > 0) height else LayoutParams.MATCH_PARENT
        if (lp.height == h && lp.gravity == Gravity.CENTER_VERTICAL) return
        lp.height = h
        lp.gravity = Gravity.CENTER_VERTICAL
        card.layoutParams = lp
    }

    /** The panel, placed at [left], [top] ([width] x [height] px) in this page; made when needed. */
    fun placePanel(left: Int, top: Int, width: Int, height: Int): GlanceWidePanelView {
        val p = panel ?: GlanceWidePanelView(context).also {
            it.visibility = View.GONE
            addView(it, LayoutParams(0, 0))
            panel = it
        }
        val lp = p.layoutParams as LayoutParams
        if (lp.leftMargin != left || lp.topMargin != top || lp.width != width || lp.height != height) {
            lp.gravity = Gravity.TOP or Gravity.START
            lp.leftMargin = left
            lp.topMargin = top
            lp.width = width
            lp.height = height
            p.layoutParams = lp
        }
        return p
    }

    /** Shows or hides the panel (it stays made). */
    fun showPanel(show: Boolean) {
        val p = panel ?: return
        val v = if (show) View.VISIBLE else View.GONE
        if (p.visibility != v) p.visibility = v
    }

    /** The card leaves the page (the card hand-off animates a card on its own). */
    fun releaseCard() {
        if (card.parent === this) removeView(card)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val p = panel
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            downOnPanel = p != null && p.visibility == View.VISIBLE &&
                ev.x >= p.left && ev.x < p.right && ev.y >= p.top && ev.y < p.bottom
        }
        if (!downOnPanel || p == null) return super.dispatchTouchEvent(ev)
        val copy = MotionEvent.obtain(ev)
        try {
            copy.offsetLocation((scrollX - p.left).toFloat(), (scrollY - p.top).toFloat())
            p.dispatchTouchEvent(copy)
        } finally {
            copy.recycle()
        }
        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) downOnPanel = false
        // Taken here whatever the panel did, so the card under it never sees it
        return true
    }
}
