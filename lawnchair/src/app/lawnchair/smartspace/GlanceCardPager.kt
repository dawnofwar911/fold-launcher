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

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import androidx.viewpager.widget.ViewPager
import app.lawnchair.smartspace.glance.wide.GlancePagerMotion

/**
 * Origami: the Glance's card pager. On the wide Glance each page spans the card and its detail
 * panel (one page, GlancePagerMotion), but a touch that goes down on the panel's part is left to
 * the panel and to BcSmartspaceView's swipe hand-off, as before the pager spanned it: a tap on the
 * panel never opens the card, and its buttons still get their taps. Otherwise a plain ViewPager.
 */
class GlanceCardPager @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : ViewPager(context, attrs) {

    /** The card's right edge in this pager's coordinates; the panel's part starts there. -1: none. */
    var cardRight: Int = -1

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && !GlancePagerMotion.pagerTakesDown(ev.x, cardRight)) return false
        return super.dispatchTouchEvent(ev)
    }
}
