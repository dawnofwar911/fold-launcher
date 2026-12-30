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
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.android.launcher3.R
import kotlin.math.abs

/** What one reveal shows: drawer button, pinned and recent apps that fit (§5.2). */
class DockContent(
    val drawerButton: Boolean,
    val pinned: List<DockApp>,
    val recents: List<DockApp>,
    val recentsPlaceholder: Boolean,
    val widthDp: Float,
)

/** The screen the dock is laid out on, read live from the service's WindowManager. */
data class DockScreen(val width: Int, val height: Int, val density: Float, val gestureInsetPx: Int) {
    val portrait: Boolean get() = width <= height
    val widthDp: Float get() = width / density
}

/**
 * The dock window (§3 window 2) and its long-press menu: added when a reveal starts, removed once
 * it has hidden. Both are TYPE_ACCESSIBILITY_OVERLAY, never focusable (back and the keyboard stay
 * the app's); the dock watches outside touches, which still reach the app. Motion follows §7:
 * the dock tracks the finger, then interruptible springs take over with the release velocity.
 */
class DockOverlay(
    private val context: Context,
    private val wm: WindowManager,
    private val callbacks: Callbacks,
) {
    interface Callbacks {
        fun onLaunch(app: DockApp)
        fun onOpenDrawer()
        fun onSplit(app: DockApp)
        fun onAppInfo(app: DockApp)
        fun currentPackage(): String?
        fun hapticsOn(): Boolean
        fun autoHideMs(): Long?
        fun log(message: String)
    }

    private enum class State { FOLLOWING, OPENING, OPEN, HIDING }

    private val main = Handler(Looper.getMainLooper())
    private var root: DockRootView? = null
    private var panel: LinearLayout? = null
    private var icons: List<View> = emptyList()
    private var menu: View? = null
    private var menuIcon: View? = null
    private var menuClosedAt = 0L
    private var state = State.HIDING
    private var style: DockStyle? = null
    private var screen: DockScreen? = null
    private var content: DockContent? = null
    private var hiddenOffset = 0f
    private var lastTravel = 0f
    private val springs = mutableListOf<SpringAnimation>()
    private val autoHide = Runnable { hide("auto-hide") }

    val isShowing: Boolean get() = root != null
    val isOpen: Boolean get() = root != null && (state == State.OPEN || state == State.OPENING)

    // ---- reveal ----

    /** The reveal started: adds the window with the dock below its rest, invisible. */
    fun begin(content: DockContent, screen: DockScreen, style: DockStyle) {
        removeNow("replaced")
        this.content = content
        this.screen = screen
        this.style = style
        state = State.FOLLOWING
        lastTravel = 0f
        val r = build(content, screen, style)
        hiddenOffset = style.px(DockGeometry.DOCK_HEIGHT_DP + DockGeometry.DOCK_GAP_ABOVE_INSET_DP + screen.gestureInsetPx / screen.density)
        panel?.apply {
            translationY = hiddenOffset
            alpha = 0f
            scaleX = 0.96f
            scaleY = 0.96f
        }
        spreadStartPose()
        try {
            wm.addView(r, dockParams(content, screen, style))
            root = r
            callbacks.log("reveal start: ${content.pinned.size} pinned, ${content.recents.size} recents, drawer ${content.drawerButton}, ${"%.0f".format(content.widthDp)} dp wide")
        } catch (t: Throwable) {
            Log.w(OrigamiDock.TAG, "dock window not added", t)
            root = null
        }
    }

    /** The finger moved: the dock follows (§4.1) and the commit point gives one haptic. */
    fun follow(travelDp: Float) {
        val p = panel ?: return
        if (state != State.FOLLOWING) return
        val s = style ?: return
        val progress = DockGesture.progress(travelDp)
        p.translationY = hiddenOffset * (1f - progress) - s.px(DockGesture.overshootDp(travelDp))
        p.alpha = DockGesture.alpha(progress)
        val scale = DockGesture.scale(progress)
        p.scaleX = scale
        p.scaleY = scale
        if (DockGesture.crossesCommit(lastTravel, travelDp)) {
            haptic(if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE else HapticFeedbackConstants.CLOCK_TICK)
        }
        lastTravel = travelDp
    }

    /** The finger lifted: springs to open with the release velocity, or back down and away. */
    fun release(commit: Boolean, velocityDpPerS: Float) {
        if (root == null) return
        if (!commit) {
            hide("reveal cancelled")
            return
        }
        val p = panel ?: return
        val s = style ?: return
        state = State.OPENING
        callbacks.log("reveal commit (${"%.0f".format(lastTravel)} dp, ${"%.0f".format(velocityDpPerS)} dp/s)")
        cancelSprings()
        if (s.reducedMotion) {
            p.translationY = 0f
            p.scaleX = 1f
            p.scaleY = 1f
            icons.forEach { it.translationX = 0f; it.scaleX = 1f; it.scaleY = 1f }
            p.animate().alpha(1f).setDuration(120).withEndAction { onOpened() }.start()
            return
        }
        p.animate().alpha(1f).setDuration(120).start()
        spring(p, DynamicAnimation.TRANSLATION_Y, 0f, 320f, 0.75f, -velocityDpPerS * s.px(1f)) { onOpened() }
        spring(p, DynamicAnimation.SCALE_X, 1f, 300f, 0.62f)
        spring(p, DynamicAnimation.SCALE_Y, 1f, 300f, 0.62f)
        // Icons spread from the crease: 12 ms per slot from the centre
        val centre = (icons.size - 1) / 2f
        icons.forEachIndexed { i, v ->
            main.postDelayed({
                if (root == null || state == State.HIDING) return@postDelayed
                spring(v, DynamicAnimation.TRANSLATION_X, 0f, 300f, 0.62f)
                spring(v, DynamicAnimation.SCALE_X, 1f, 300f, 0.62f)
                spring(v, DynamicAnimation.SCALE_Y, 1f, 300f, 0.62f)
            }, (abs(i - centre) * 12f).toLong())
        }
    }

    private fun onOpened() {
        if (state != State.OPENING) return
        state = State.OPEN
        scheduleAutoHide()
    }

    // ---- hide ----

    /** Hides the dock (and its menu) for [reason], then removes the window. */
    fun hide(reason: String) {
        val r = root ?: return
        if (state == State.HIDING) return
        state = State.HIDING
        main.removeCallbacks(autoHide)
        closeMenu()
        callbacks.log("hide: $reason")
        val p = panel
        val s = style
        cancelSprings()
        if (p == null || s == null || s.reducedMotion) {
            (p ?: r).animate().alpha(0f).setDuration(120).withEndAction { removeWindow(r) }.start()
            return
        }
        // Critically damped (≈ 180 ms); alpha goes over the last 60 %
        p.animate().alpha(0f).setStartDelay(72).setDuration(108).start()
        spring(p, DynamicAnimation.TRANSLATION_Y, hiddenOffset, 500f, 1f) { removeWindow(r) }
        // Belt and braces: never leave a window behind if the spring is interrupted
        main.postDelayed({ if (root === r && state == State.HIDING) removeWindow(r) }, 600)
    }

    /** Removes everything at once (fold, service off, rotation rebuild). */
    fun removeNow(reason: String) {
        val r = root ?: return
        main.removeCallbacks(autoHide)
        cancelSprings()
        closeMenu()
        if (reason != "replaced") callbacks.log("hide: $reason (at once)")
        removeWindow(r)
    }

    private fun removeWindow(r: View) {
        runCatching { wm.removeViewImmediate(r) }
        if (root === r) {
            root = null
            panel = null
            icons = emptyList()
            state = State.HIDING
        }
    }

    /** Rotation: lays the open dock out again for the new screen instead of dismissing it (§4.2). */
    fun relayout(content: DockContent, screen: DockScreen, style: DockStyle) {
        if (root == null || state == State.HIDING) return
        removeNow("replaced")
        begin(content, screen, style)
        panel?.apply {
            translationY = 0f
            alpha = 1f
            scaleX = 1f
            scaleY = 1f
        }
        icons.forEach { it.translationX = 0f; it.scaleX = 1f; it.scaleY = 1f }
        state = State.OPEN
        callbacks.log("relayout: ${screen.width}×${screen.height} px, ${content.pinned.size} pinned + ${content.recents.size} recents")
        scheduleAutoHide()
    }

    // ---- auto-hide ----

    private fun scheduleAutoHide() {
        main.removeCallbacks(autoHide)
        if (state != State.OPEN || menu != null || root?.fingerDown == true) return
        val ms = callbacks.autoHideMs() ?: return
        main.postDelayed(autoHide, ms)
    }

    private fun onTouchActivity(down: Boolean) {
        if (down) main.removeCallbacks(autoHide) else scheduleAutoHide()
    }

    // ---- views ----

    private fun build(content: DockContent, screen: DockScreen, style: DockStyle): DockRootView {
        val r = DockRootView(context, style.px(1f))
        val p = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = style.panel()
            elevation = style.px(8f)
            setPadding(style.pxi(DockGeometry.SIDE_PADDING_DP - 2f), 0, style.pxi(DockGeometry.SIDE_PADDING_DP - 2f), 0)
            clipToPadding = false
            clipChildren = false
            // A tap between icons does nothing (it doesn't fall through to the root's dismiss)
            isClickable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val list = mutableListOf<View>()
        val groups = mutableListOf<List<View>>()
        if (content.drawerButton) {
            val v = ImageView(context).apply {
                setImageResource(R.drawable.ic_apps)
                imageTintList = android.content.res.ColorStateList.valueOf(style.onSurface)
                background = style.drawerButton()
                setPadding(style.pxi(10f), style.pxi(10f), style.pxi(10f), style.pxi(10f))
                contentDescription = context.getString(R.string.origami_dock_drawer_button)
                setOnClickListener {
                    callbacks.log("drawer button")
                    callbacks.onOpenDrawer()
                    hide("drawer button")
                }
            }
            groups += listOf(frame(v, style, inset = 2f))
        }
        if (content.pinned.isNotEmpty()) groups += content.pinned.map { app -> frame(appIcon(app, style), style) }
        if (content.recentsPlaceholder) {
            val t = TextView(context).apply {
                text = context.getString(R.string.origami_dock_recents_none)
                setTextColor(style.onSurfaceVariant)
                textSize = 13f
                gravity = Gravity.CENTER
                background = style.placeholder()
            }
            val w = DockGeometry.ICON_DP * 2 + DockGeometry.ICON_GAP_DP
            groups += listOf(FrameLayout(context).apply {
                addView(t, FrameLayout.LayoutParams(style.pxi(w.toFloat()), style.pxi(DockGeometry.ICON_DP.toFloat()), Gravity.CENTER))
                layoutParams = LinearLayout.LayoutParams(style.pxi(w + 4f), style.pxi(48f))
            })
        } else if (content.recents.isNotEmpty()) {
            groups += content.recents.map { app -> frame(appIcon(app, style), style) }
        }
        groups.forEachIndexed { gi, group ->
            if (gi > 0) {
                p.addView(View(context).apply { setBackgroundColor(style.divider) }, LinearLayout.LayoutParams(style.pxi(DockGeometry.DIVIDER_WIDTH_DP), style.pxi(DockGeometry.DIVIDER_HEIGHT_DP.toFloat())).apply {
                    marginStart = style.pxi(DockGeometry.DIVIDER_GAP_DP - 2f)
                    marginEnd = style.pxi(DockGeometry.DIVIDER_GAP_DP - 2f)
                })
            }
            group.forEachIndexed { i, v ->
                val lp = (v.layoutParams as? LinearLayout.LayoutParams) ?: LinearLayout.LayoutParams(style.pxi(48f), style.pxi(48f))
                if (i > 0) lp.marginStart = style.pxi(DockGeometry.ICON_GAP_DP - 4f)
                p.addView(v, lp)
                list += v
            }
        }
        r.addView(p, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, style.pxi(DockGeometry.DOCK_HEIGHT_DP.toFloat()), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = style.pxi(DockGeometry.DOCK_GAP_ABOVE_INSET_DP.toFloat())
        })
        r.listener = object : DockRootView.Listener {
            override fun onOutside() {
                // A touch on the menu, or the outside touch that just closed it, leaves the dock open
                if (menu != null || android.os.SystemClock.uptimeMillis() - menuClosedAt < 400) return
                hide("tap outside")
            }
            override fun onSwipeDown() = hide("swipe down")
            override fun onTouch(down: Boolean) = onTouchActivity(down)
            override fun onEmptyTap() = hide("tap outside")
        }
        panel = p
        icons = list
        return r
    }

    /** A 48 dp touch target around a 44 dp icon. */
    private fun frame(v: View, style: DockStyle, inset: Float = 2f): View = FrameLayout(context).apply {
        addView(v, FrameLayout.LayoutParams(style.pxi(DockGeometry.ICON_DP.toFloat()), style.pxi(DockGeometry.ICON_DP.toFloat()), Gravity.CENTER))
        layoutParams = LinearLayout.LayoutParams(style.pxi(DockGeometry.ICON_DP + 2 * inset), style.pxi(DockGeometry.ICON_DP + 2 * inset))
        clipChildren = false
    }

    private fun appIcon(app: DockApp, style: DockStyle): View = ImageView(context).apply {
        setImageDrawable(app.icon)
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = app.label
        setOnClickListener {
            if (menu != null) closeMenu()
            if (state == State.HIDING) return@setOnClickListener
            if (app.pkg == callbacks.currentPackage()) {
                callbacks.log("tap on the app on screen (${app.pkg}): hide only")
                hide("tap current app")
            } else {
                callbacks.onLaunch(app)
                hide("launch ${app.pkg}")
            }
        }
        setOnLongClickListener {
            if (state == State.HIDING) return@setOnLongClickListener false
            openMenu(this, app, style)
            true
        }
    }

    private fun dockParams(content: DockContent, screen: DockScreen, style: DockStyle): WindowManager.LayoutParams {
        val sideRoom = style.pxi(16f)
        val topRoom = style.pxi(36f)
        val maxW = screen.width - style.pxi(DockGeometry.SCREEN_MARGIN_DP * 2f)
        val w = minOf(maxW, style.pxi(content.widthDp)) + 2 * sideRoom
        val h = topRoom + style.pxi(DockGeometry.DOCK_HEIGHT_DP + DockGeometry.DOCK_GAP_ABOVE_INSET_DP.toFloat())
        return overlayParams(w, h, touchable = true).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (screen.width - w) / 2
            y = screen.height - screen.gestureInsetPx - h
            title = "OrigamiDock"
        }
    }

    // ---- long-press menu (§4.3, §5.3) ----

    private fun openMenu(icon: View, app: DockApp, style: DockStyle) {
        closeMenu()
        val sc = screen ?: return
        main.removeCallbacks(autoHide)
        if (callbacks.hapticsOn()) icon.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        menuIcon = icon
        spring(icon, DynamicAnimation.SCALE_X, 1.08f, 400f, 0.7f)
        spring(icon, DynamicAnimation.SCALE_Y, 1.08f, 400f, 0.7f)

        val m = DockMenuView(context)
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = style.panel(fill = style.menuSurface)
            elevation = style.px(8f)
            setPadding(0, style.pxi(8f), 0, style.pxi(8f))
        }
        col.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(style.pxi(16f), 0, style.pxi(16f), 0)
            addView(ImageView(context).apply { setImageDrawable(app.icon?.constantState?.newDrawable()?.mutate() ?: app.icon) }, LinearLayout.LayoutParams(style.pxi(32f), style.pxi(32f)))
            addView(TextView(context).apply {
                text = app.label
                setTextColor(style.onSurface)
                textSize = 16f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = style.pxi(12f) })
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, style.pxi(60f)))
        val rows = mutableListOf<View>()
        val onScreen = app.pkg == callbacks.currentPackage()
        // Open in split view: right half only in v1 (C7); hidden for the app already on screen and
        // for work-profile apps (LAUNCH_ADJACENT goes through startActivity for this user only)
        if (!onScreen && app.user == Process.myUserHandle()) {
            rows += menuRow(style, context.getString(R.string.origami_dock_menu_split), context.getString(R.string.origami_dock_menu_split_summary)) {
                callbacks.onSplit(app)
                hide("split ${app.pkg}")
            }
        }
        rows += menuRow(style, context.getString(R.string.origami_dock_menu_app_info), null) {
            callbacks.onAppInfo(app)
            hide("app info ${app.pkg}")
        }
        rows.forEach { col.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, style.pxi(52f))) }
        val menuW = style.pxi(DockGeometry.MENU_WIDTH_DP.toFloat())
        m.addView(col, FrameLayout.LayoutParams(menuW, ViewGroup.LayoutParams.WRAP_CONTENT))
        m.onOutside = { closeMenu() }
        m.measure(View.MeasureSpec.makeMeasureSpec(menuW, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(sc.height, View.MeasureSpec.AT_MOST))
        val menuH = m.measuredHeight
        val loc = IntArray(2)
        icon.getLocationOnScreen(loc)
        val iconCentre = loc[0] + icon.width / 2f
        val left = DockGeometry.menuLeft(iconCentre, menuW, sc.width, sc.density, sc.portrait)
        val top = (loc[1] - style.px(DockGeometry.MENU_ABOVE_ICON_DP.toFloat()) - menuH).toInt().coerceAtLeast(style.pxi(16f))
        val params = overlayParams(menuW, menuH, touchable = true).apply {
            gravity = Gravity.TOP or Gravity.START
            x = left
            y = top
            title = "OrigamiDockMenu"
        }
        try {
            wm.addView(m, params)
            menu = m
            callbacks.log("menu: ${app.pkg} at x=$left y=$top (${menuW}×$menuH px)")
        } catch (t: Throwable) {
            Log.w(OrigamiDock.TAG, "menu window not added", t)
            return
        }
        // Unfolds upward like paper: scaleY 0.85 → 1 from the icon's edge, rows from the bottom up
        if (!style.reducedMotion) {
            col.pivotY = menuH.toFloat()
            col.pivotX = (iconCentre - left).coerceIn(0f, menuW.toFloat())
            col.scaleY = 0.85f
            col.alpha = 0f
            col.animate().alpha(1f).setDuration(120).start()
            spring(col, DynamicAnimation.SCALE_Y, 1f, 420f, 0.8f)
            rows.asReversed().forEachIndexed { i, row ->
                row.alpha = 0f
                row.translationY = style.px(8f)
                row.animate().alpha(1f).translationY(0f).setStartDelay(18L * (i + 1)).setDuration(160).start()
            }
        }
    }

    private fun menuRow(style: DockStyle, title: String, summary: String?, onClick: () -> Unit): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(style.pxi(20f), 0, style.pxi(20f), 0)
        isClickable = true
        background = android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(style.divider),
            null,
            android.graphics.drawable.ColorDrawable(android.graphics.Color.WHITE),
        )
        addView(TextView(context).apply {
            text = title
            setTextColor(style.onSurface)
            textSize = 15f
        })
        if (summary != null) {
            addView(TextView(context).apply {
                text = summary
                setTextColor(style.onSurfaceVariant)
                textSize = 12f
            })
        }
        setOnClickListener { onClick() }
    }

    fun closeMenu() {
        val m = menu ?: return
        menu = null
        menuClosedAt = android.os.SystemClock.uptimeMillis()
        runCatching { wm.removeViewImmediate(m) }
        menuIcon?.let { icon ->
            spring(icon, DynamicAnimation.SCALE_X, 1f, 420f, 0.75f)
            spring(icon, DynamicAnimation.SCALE_Y, 1f, 420f, 0.75f)
        }
        menuIcon = null
        scheduleAutoHide()
    }

    // ---- helpers ----

    private fun spreadStartPose() {
        val s = style ?: return
        val p = panel ?: return
        if (s.reducedMotion) return
        val centre = (icons.size - 1) / 2f
        icons.forEachIndexed { i, v ->
            val toward = when {
                i < centre -> 1f
                i > centre -> -1f
                else -> 0f
            }
            v.translationX = toward * s.px(6f)
            v.scaleX = 0.92f
            v.scaleY = 0.92f
        }
        p.invalidate()
    }

    private fun haptic(constant: Int) {
        if (!callbacks.hapticsOn()) return
        root?.performHapticFeedback(constant)
    }

    private fun spring(view: View, property: DynamicAnimation.ViewProperty, to: Float, stiffness: Float, damping: Float, velocity: Float = 0f, end: (() -> Unit)? = null) {
        val anim = SpringAnimation(view, property, to).apply {
            spring = SpringForce(to).setStiffness(stiffness).setDampingRatio(damping)
            if (velocity != 0f) setStartVelocity(velocity)
            addEndListener { a, canceled, _, _ ->
                springs.remove(a as SpringAnimation)
                if (!canceled) end?.invoke()
            }
        }
        springs += anim
        anim.start()
    }

    private fun cancelSprings() {
        springs.toList().forEach { runCatching { it.cancel() } }
        springs.clear()
        panel?.animate()?.cancel()
    }

    companion object {
        /** An accessibility overlay that never takes focus or the keyboard. */
        fun overlayParams(w: Int, h: Int, touchable: Boolean): WindowManager.LayoutParams {
            var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
            flags = if (touchable) {
                flags or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            } else {
                flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            }
            return WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT).apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    fitInsetsTypes = 0
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
        }
    }
}

/**
 * The dock window's root: an outside touch (ACTION_OUTSIDE) or a tap on its empty margin hides
 * the dock; a swipe down on it (16 dp or 400 dp/s) dismisses it; any touch pauses auto-hide.
 */
@SuppressLint("ViewConstructor")
class DockRootView(context: Context, private val density: Float) : FrameLayout(context) {
    interface Listener {
        fun onOutside()
        fun onSwipeDown()
        fun onTouch(down: Boolean)
        fun onEmptyTap()
    }

    var listener: Listener? = null
    var fingerDown = false
        private set
    private var downY = 0f
    private var tracker: VelocityTracker? = null
    private var swiping = false
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    init {
        clipChildren = false
        clipToPadding = false
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_OUTSIDE -> {
                listener?.onOutside()
                return true
            }
            MotionEvent.ACTION_DOWN -> {
                fingerDown = true
                swiping = false
                downY = ev.rawY
                tracker?.recycle()
                tracker = VelocityTracker.obtain()
                listener?.onTouch(true)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                fingerDown = false
            }
        }
        tracker?.addMovement(ev)
        val handled = super.dispatchTouchEvent(ev)
        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
            tracker?.recycle()
            tracker = null
            listener?.onTouch(false)
        }
        return handled
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_MOVE && ev.rawY - downY > slop) {
            swiping = true
            return true
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> return true
            MotionEvent.ACTION_MOVE -> {
                val dy = (event.rawY - downY) / density
                if (swiping && DockGesture.dismissesDown(dy, 0f)) {
                    swiping = false
                    listener?.onSwipeDown()
                }
            }
            MotionEvent.ACTION_UP -> {
                val dy = (event.rawY - downY) / density
                val t = tracker
                t?.computeCurrentVelocity(1000)
                val v = (t?.yVelocity ?: 0f) / density
                if (swiping) {
                    if (DockGesture.dismissesDown(dy, v)) listener?.onSwipeDown()
                } else {
                    // A tap on the window's transparent margin, not on an icon
                    listener?.onEmptyTap()
                }
                swiping = false
            }
        }
        return true
    }
}

/** The menu window's root: an outside touch closes the menu (the dock stays open). */
class DockMenuView(context: Context) : FrameLayout(context) {
    var onOutside: (() -> Unit)? = null

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE) {
            onOutside?.invoke()
            return true
        }
        return super.dispatchTouchEvent(ev)
    }
}
