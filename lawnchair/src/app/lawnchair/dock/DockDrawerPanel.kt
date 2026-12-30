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
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.android.launcher3.R

/**
 * The dock's own app drawer (Alex, build 281: "opening the app drawer goes home instead of opening
 * one in the dock"): a panel that unfolds upward from the dock with a search field and every app
 * A–Z (Origami's all-apps list, so its icon pack and Hidden apps apply). Tap opens the app; a
 * long-press opens the dock's menu, and moving on from it drags the app to a split target.
 * Outside tap or Back closes it. Its window is the one dock window that takes focus, so the
 * search field can have the keyboard.
 */
@SuppressLint("ViewConstructor")
class DockDrawerPanel(
    context: Context,
    private val style: DockStyle,
    private val apps: List<DockApp>,
    private val widthPx: Int,
    private val listener: Listener,
) {
    interface Listener {
        /** Sets the tap, long-press and drag handling of one app cell ([icon] is what lifts). */
        fun bindApp(cell: View, icon: View, app: DockApp)
        fun onLaunch(app: DockApp)
        fun onOutside(rawX: Float, rawY: Float)
        fun onBack()
        fun log(message: String)
    }

    private val labels = apps.map { it.label.toString() }
    private val order = apps.indices.toList() // already sorted A–Z by DockApps
    private var rows: List<DockDrawerLogic.Row> = DockDrawerLogic.rows(labels, order, searching = false)
    private var shown: List<Int> = order
    private val columns = DockDrawerLogic.columns(widthPx / style.px(1f))

    val root: DockDrawerRoot = DockDrawerRoot(context)
    val panel: LinearLayout
    val search: EditText
    private val list: RecyclerView
    private val empty: TextView
    private val adapter = Adapter()

    init {
        panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = style.panel(fill = style.menuSurface)
            elevation = style.px(8f)
            setPadding(style.pxi(14f), style.pxi(14f), style.pxi(14f), style.pxi(6f))
            clipToPadding = false
        }
        search = EditText(context).apply {
            hint = context.getString(R.string.origami_dock_drawer_search)
            setHintTextColor(style.onSurfaceVariant)
            setTextColor(style.onSurface)
            textSize = 16f
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            background = GradientDrawable().apply {
                cornerRadius = style.px(22f)
                setColor(style.field)
            }
            setPadding(style.pxi(18f), 0, style.pxi(18f), 0)
            gravity = Gravity.CENTER_VERTICAL
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) = filter(s?.toString().orEmpty())
            })
            setOnEditorActionListener { _, actionId, event ->
                val go = actionId == EditorInfo.IME_ACTION_GO || (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_UP)
                if (go) shown.firstOrNull()?.let { listener.onLaunch(apps[it]) }
                go
            }
        }
        panel.addView(search, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, style.pxi(44f)))
        list = RecyclerView(context).apply {
            layoutManager = GridLayoutManager(context, columns).apply {
                spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                    override fun getSpanSize(position: Int): Int = if (rows.getOrNull(position) is DockDrawerLogic.Row.Header) columns else 1
                }
            }
            adapter = this@DockDrawerPanel.adapter
            clipToPadding = false
            setPadding(0, style.pxi(4f), 0, style.pxi(8f))
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            isVerticalScrollBarEnabled = true
        }
        panel.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = style.pxi(8f) })
        empty = TextView(context).apply {
            text = context.getString(R.string.origami_dock_drawer_empty)
            setTextColor(style.onSurfaceVariant)
            textSize = 14f
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        panel.addView(empty, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, style.pxi(80f)))
        root.addView(panel, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.listener = listener
        // The search field's keyboard covers the bottom of the panel: the grid ends above it
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            root.setOnApplyWindowInsetsListener { _, insets ->
                val ime = insets.getInsets(WindowInsets.Type.ime()).bottom
                val lp = panel.layoutParams as FrameLayout.LayoutParams
                if (lp.bottomMargin != ime) {
                    lp.bottomMargin = ime
                    panel.layoutParams = lp
                    listener.log("drawer: keyboard ${if (ime > 0) "covers $ime px" else "gone"}")
                }
                insets
            }
        }
    }

    /** Filters the grid as the search text changes (no headers while searching). */
    @SuppressLint("NotifyDataSetChanged")
    fun filter(query: String) {
        shown = DockDrawerLogic.filter(labels, order, query)
        rows = DockDrawerLogic.rows(labels, shown, searching = query.isNotBlank())
        adapter.notifyDataSetChanged()
        empty.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
        list.visibility = if (shown.isEmpty()) View.GONE else View.VISIBLE
        list.scrollToPosition(0)
    }

    private class Holder(view: View) : RecyclerView.ViewHolder(view)

    private inner class Adapter : RecyclerView.Adapter<Holder>() {
        override fun getItemCount(): Int = rows.size

        override fun getItemViewType(position: Int): Int = if (rows[position] is DockDrawerLogic.Row.Header) 0 else 1

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val ctx = parent.context
            if (viewType == 0) {
                return Holder(TextView(ctx).apply {
                    setTextColor(style.onSurfaceVariant)
                    textSize = 13f
                    setPadding(style.pxi(10f), style.pxi(10f), 0, style.pxi(2f))
                    layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                })
            }
            val cell = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(style.pxi(4f), style.pxi(8f), style.pxi(4f), style.pxi(6f))
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, style.pxi(98f))
                isClickable = true
                background = android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(style.divider),
                    null,
                    GradientDrawable().apply {
                        cornerRadius = style.px(18f)
                        setColor(android.graphics.Color.WHITE)
                    },
                )
            }
            cell.addView(ImageView(ctx).apply { scaleType = ImageView.ScaleType.FIT_CENTER }, LinearLayout.LayoutParams(style.pxi(52f), style.pxi(52f)))
            cell.addView(TextView(ctx).apply {
                setTextColor(style.onSurface)
                textSize = 12f
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_HORIZONTAL
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = style.pxi(6f) })
            return Holder(cell)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            when (val row = rows[position]) {
                is DockDrawerLogic.Row.Header -> (holder.itemView as TextView).text = row.letter
                is DockDrawerLogic.Row.App -> {
                    val app = apps[row.index]
                    val cell = holder.itemView as LinearLayout
                    val icon = cell.getChildAt(0) as ImageView
                    val label = cell.getChildAt(1) as TextView
                    icon.setImageDrawable(app.icon)
                    label.text = app.label
                    cell.contentDescription = app.label
                    listener.bindApp(cell, icon, app)
                }
            }
        }
    }
}

/**
 * The drawer window's root: a touch outside it (not on the dock, the caller checks) or Back
 * closes it. Same app's windows get real coordinates for ACTION_OUTSIDE, so a touch on the dock
 * can be told from one on the app underneath.
 */
class DockDrawerRoot(context: Context) : FrameLayout(context) {
    var listener: DockDrawerPanel.Listener? = null
    private var backCallback: Any? = null

    init {
        isFocusableInTouchMode = true
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE) {
            listener?.onOutside(ev.rawX, ev.rawY)
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) listener?.onBack()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (Build.VERSION.SDK_INT >= 33) {
            val cb = android.window.OnBackInvokedCallback { listener?.onBack() }
            runCatching {
                findOnBackInvokedDispatcher()?.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, cb)
                backCallback = cb
            }
        }
    }

    override fun onDetachedFromWindow() {
        if (Build.VERSION.SDK_INT >= 33) {
            val cb = backCallback as? android.window.OnBackInvokedCallback
            if (cb != null) runCatching { findOnBackInvokedDispatcher()?.unregisterOnBackInvokedCallback(cb) }
            backCallback = null
        }
        super.onDetachedFromWindow()
    }
}
