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

import android.animation.ValueAnimator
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
import android.view.WindowInsets
import android.view.WindowInsetsAnimation
import android.view.WindowManager
import android.view.animation.PathInterpolator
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
    /** Saved app pairs that fit (stage 1), shown after the pinned apps in the same group. */
    val pairs: List<DockPairEntry> = emptyList(),
)

/** An app pair with both apps resolved (the dock draws them as one composited icon). */
class DockPairEntry(val pair: DockPair, val left: DockApp, val right: DockApp)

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

        /** The old v1 drawer (Origami home with its drawer open): only when the dock has no app list. */
        fun onOpenDrawer()
        fun onSplit(app: DockApp)
        fun onPopup(app: DockApp)
        fun onAppInfo(app: DockApp)

        /** A drag from the dock or its drawer was dropped on [target] (never CANCEL). */
        fun onDrop(app: DockApp, target: DockDropTarget)

        /** Every app for the dock's drawer, A–Z, Hidden apps left out. */
        fun drawerApps(): List<DockApp>

        /** The drawer opened or closed (its search field's keyboard must not hide the dock). */
        fun onDrawerChanged(open: Boolean)

        /** Pop-up windows can be opened (Shizuku): the menu row and the drag's centre target. */
        fun popupAvailable(): Boolean

        /** A left drop lands on the left (Shizuku's WMShell command); otherwise it's best effort. */
        fun leftReliable(): Boolean

        /** A drag started (the split's task list is read now, before the drop). */
        fun onDragStarted(app: DockApp)

        /** A touch that would have started a drag didn't: [why] is logged and shown. */
        fun onDragRefused(app: DockApp, why: String)
        fun currentPackage(): String?
        fun hapticsOn(): Boolean
        fun autoHideMs(): Long?
        fun log(message: String)

        /** Stage 1: tapping a pair opens both apps in split (the existing split route). */
        fun onOpenPair(pair: DockPair)

        /** The split on screen can be saved as a pair (both halves known). */
        fun canSavePair(): Boolean

        /** Saves the split on screen as a pair; a line for the toast. */
        fun onSavePair(): String

        fun onRemovePair(pair: DockPair)

        /** A short message (toast). */
        fun showMessage(message: String)

        /** The keyboard's inset while it animates (WindowInsetsAnimation, when this window gets IME insets). */
        fun onImeProgress(imeBottomPx: Int)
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

    // Frame stats for the reveal and the drag (main thread, shared with Origami's home)
    private val frames = DockFrames(context) { callbacks.log(it) }

    // The dock's drawer (a window above the dock) and a drag in progress (the targets window)
    private var drawer: DockDrawerPanel? = null
    private var drawerButtonView: ImageView? = null
    private var drag: DockDragView? = null
    private var dragApp: DockApp? = null
    private var dragSource: View? = null
    private var dragFromDrawer = false
    private var dragTarget = DockDropTarget.CANCEL
    private var dragSlotX = 0f
    private var dragSlotY = 0f

    // Stage 1: running dots by package or pair id, the reveal's one tick, the keyboard move
    private val dots = HashMap<String, MutableList<View>>()
    private var revealTicked = false
    private var imeAnim: ValueAnimator? = null
    private var imeLiveLogged = false
    private val decelerate = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)

    val isShowing: Boolean get() = root != null
    val isOpen: Boolean get() = root != null && (state == State.OPEN || state == State.OPENING)
    val drawerOpen: Boolean get() = drawer != null
    val dragging: Boolean get() = drag != null

    // ---- reveal ----

    /** The reveal started: adds the window with the dock below its rest, invisible. */
    fun begin(content: DockContent, screen: DockScreen, style: DockStyle) {
        removeNow("replaced")
        this.content = content
        this.screen = screen
        this.style = style
        state = State.FOLLOWING
        lastTravel = 0f
        revealTicked = false
        dots.clear()
        imeLiveLogged = false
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
            watchIme(r)
            callbacks.log("reveal start: ${content.pinned.size} pinned, ${content.recents.size} recents, drawer ${content.drawerButton}, ${"%.0f".format(content.widthDp)} dp wide")
            frames.start("reveal")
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
            revealTicked = true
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
        // Stage 1: one light tick when the dock has opened (a hold or a tap open has no commit point)
        if (DockHaptics.revealTick(revealTicked)) {
            revealTicked = true
            haptic(HapticFeedbackConstants.CLOCK_TICK)
        }
        frames.stop("open")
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
        closeDrawer(reason, animate = false)
        if (drag != null && !reason.startsWith("drop")) removeDrag()
        callbacks.log("hide: $reason")
        frames.stop("hidden: $reason")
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
        closeDrawer(reason, animate = false)
        removeDrag()
        if (reason != "replaced") callbacks.log("hide: $reason (at once)")
        frames.stop("removed: $reason")
        removeWindow(r)
    }

    private fun removeWindow(r: View) {
        runCatching { wm.removeViewImmediate(r) }
        if (root === r) {
            imeAnim?.cancel()
            imeAnim = null
            dots.clear()
            root = null
            panel = null
            icons = emptyList()
            state = State.HIDING
        }
    }

    /** Rotation: lays the open dock out again for the new screen instead of dismissing it (§4.2). */
    fun relayout(content: DockContent, screen: DockScreen, style: DockStyle) {
        if (root == null || state == State.HIDING) return
        removeDrag()
        closeDrawer("rotation", animate = false)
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
        if (state != State.OPEN || menu != null || drawer != null || drag != null || root?.fingerDown == true) return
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
                    if (state == State.HIDING) return@setOnClickListener
                    if (drawer != null) {
                        closeDrawer("drawer button", animate = true)
                    } else if (!openDrawer()) {
                        // No app list to show (launcher model not loaded): v1's way, Origami's drawer
                        callbacks.log("drawer button: no app list, opening Origami's drawer")
                        callbacks.onOpenDrawer()
                        hide("drawer button")
                    }
                }
            }
            drawerButtonView = v
            groups += listOf(frame(v, style, inset = 2f))
        }
        if (content.pinned.isNotEmpty() || content.pairs.isNotEmpty()) {
            groups += content.pinned.map { app -> withDot(frame(appIcon(app, style), style), app.pkg, style) } +
                content.pairs.map { entry -> withDot(frame(pairIcon(entry, style), style), entry.pair.id, style) }
        }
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
            groups += content.recents.map { app -> withDot(frame(appIcon(app, style), style), app.pkg, style) }
        }
        groups.forEachIndexed { gi, group ->
            if (gi > 0) {
                // The divider's touch target is the whole gap (same width as the line and its
                // margins): long-press it to save the split on screen as a pair (stage 1)
                val gap = style.pxi(DockGeometry.DIVIDER_GAP_DP - 2f)
                val line = View(context).apply { setBackgroundColor(style.divider) }
                val holder = FrameLayout(context).apply {
                    addView(line, FrameLayout.LayoutParams(style.pxi(DockGeometry.DIVIDER_WIDTH_DP), style.pxi(DockGeometry.DIVIDER_HEIGHT_DP.toFloat()), Gravity.CENTER))
                    contentDescription = context.getString(R.string.origami_dock_save_pair)
                    setOnLongClickListener {
                        if (state == State.HIDING) return@setOnLongClickListener false
                        savePair("divider")
                        true
                    }
                }
                p.addView(holder, LinearLayout.LayoutParams(style.pxi(DockGeometry.DIVIDER_WIDTH_DP) + 2 * gap, style.pxi(48f)))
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
                // A touch on the menu, or the outside touch that just closed it, leaves the dock open;
                // with the drawer open, the drawer window decides (a touch in it is outside the dock)
                if (menu != null || drawer != null || drag != null || android.os.SystemClock.uptimeMillis() - menuClosedAt < 400) return
                hide("tap outside")
            }
            override fun onSwipeDown() = hide("swipe down")
            override fun onTouch(down: Boolean) = onTouchActivity(down)
            override fun onEmptyTap() {
                if (drawer != null) closeDrawer("tap on the dock's margin", animate = true) else hide("tap outside")
            }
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
        // Long-press opens the menu; moving on from it (or a quick pull up) drags the app (§4.4)
        val touch = DragTouch(app, this, quickPull = true, fromDrawer = false)
        setOnTouchListener(touch)
        setOnLongClickListener {
            if (state == State.HIDING) return@setOnLongClickListener false
            openMenu(this, app, style)
            touch.longPressed = true
            // From here a move drags the app: the dock's swipe-down dismiss mustn't take it
            parent?.requestDisallowInterceptTouchEvent(true)
            true
        }
    }

    // ---- stage 1: pairs, running dots, keyboard ----

    /** A pair's composited icon: tap opens both in split, long-press offers Remove pair. */
    private fun pairIcon(entry: DockPairEntry, style: DockStyle): View = ImageView(context).apply {
        setImageDrawable(DockPairIcon(entry.left.icon, entry.right.icon, style.surfaceVariant))
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = context.getString(R.string.origami_dock_pair_description, entry.left.label, entry.right.label)
        setOnClickListener {
            if (menu != null) closeMenu()
            if (state == State.HIDING) return@setOnClickListener
            callbacks.onOpenPair(entry.pair)
            hide("pair ${entry.pair.id}")
        }
        setOnLongClickListener {
            if (state == State.HIDING) return@setOnLongClickListener false
            openPairMenu(this, entry, style)
            true
        }
    }

    /** Wraps an icon's 48 dp frame with its running dot (hidden until [setRunning] says). */
    private fun withDot(frame: View, key: String, style: DockStyle): View {
        val f = frame as? FrameLayout ?: return frame
        val d = style.pxi(4f)
        val dot = View(context).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(style.peach)
            }
            alpha = 0f
            translationY = style.px(5f)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        f.addView(dot, FrameLayout.LayoutParams(d, d, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        dots.getOrPut(key) { mutableListOf() } += dot
        return f
    }

    /** Running dots: [states] by package; pairs from their two apps. Main thread. */
    fun setRunning(states: Map<String, DockRunState>) {
        if (root == null) return
        val c = content ?: return
        val all = HashMap<String, DockRunState>(states)
        c.pairs.forEach { all[it.pair.id] = DockRunning.pairState(it.pair, states) }
        val reduced = style?.reducedMotion == true
        for ((key, views) in dots) {
            val a = DockRunning.alpha(all[key] ?: DockRunState.NONE)
            views.forEach { v -> if (reduced) v.alpha = a else v.animate().alpha(a).setDuration(160).start() }
        }
    }

    private fun savePair(how: String) {
        if (!callbacks.canSavePair()) {
            callbacks.log("save pair ($how): no split with two known apps on screen")
            callbacks.showMessage(context.getString(R.string.origami_dock_save_pair_none))
            return
        }
        haptic(HapticFeedbackConstants.LONG_PRESS)
        val line = callbacks.onSavePair()
        callbacks.log("save pair ($how): $line")
        callbacks.showMessage(line)
    }

    /**
     * The keyboard came or went (or the drawer took the keyboard's place): the dock (and its
     * drawer) move to where [sc] says they sit now, instead of staying where they opened (build
     * 394 video: stuck mid-screen after the keyboard closed). Main thread.
     */
    fun followKeyboard(sc: DockScreen, why: String) {
        val r = root ?: return
        if (state == State.HIDING) return
        val c = content ?: return
        val s = style ?: return
        val lp = r.layoutParams as? WindowManager.LayoutParams ?: return
        screen = sc
        val target = dockParams(c, sc, s).y
        if (!DockImeFollow.needsMove(lp.y, target)) return
        if (menu != null) closeMenu()
        val from = lp.y
        val drawerRoot = drawer?.root
        val drawerLp = drawerRoot?.layoutParams as? WindowManager.LayoutParams
        val drawerFrom = drawerLp?.y ?: 0
        imeAnim?.cancel()
        callbacks.log("keyboard: dock ${if (target > from) "down" else "up"} from y=$from to y=$target px ($why)")
        // Up and down only: the dock's x is never touched by the keyboard
        DockPositionLog.d(DockDockMove.describe(lp.x, from, DockDockMove.keyboardTarget(lp.x, target).first, target, why))
        fun place(y: Int) {
            if (root !== r) return
            lp.y = y
            runCatching { wm.updateViewLayout(r, lp) }
            if (drawerLp != null && drawerRoot != null && drawer?.root === drawerRoot) {
                drawerLp.y = drawerFrom + (y - from)
                runCatching { wm.updateViewLayout(drawerRoot, drawerLp) }
            }
        }
        if (s.reducedMotion) {
            place(target)
            return
        }
        imeAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220
            interpolator = decelerate
            addUpdateListener { place(from + ((target - from) * (it.animatedValue as Float)).toInt()) }
            start()
        }
    }

    /** A live keyboard inset (WindowInsetsAnimation): the dock follows it frame by frame. */
    fun followKeyboardLive(insetPx: Int) {
        val r = root ?: return
        if (state == State.HIDING) return
        val c = content ?: return
        val sc = screen ?: return
        val s = style ?: return
        val lp = r.layoutParams as? WindowManager.LayoutParams ?: return
        val target = dockParams(c, sc.copy(gestureInsetPx = insetPx), s).y
        if (!DockImeFollow.needsMove(lp.y, target)) return
        imeAnim?.cancel()
        if (!imeLiveLogged) {
            imeLiveLogged = true
            DockPositionLog.d(DockDockMove.describe(lp.x, lp.y, lp.x, target, "keyboard animation, following live"))
        }
        lp.y = target
        runCatching { wm.updateViewLayout(r, lp) }
    }

    private fun openPairMenu(icon: View, entry: DockPairEntry, style: DockStyle) {
        closeMenu()
        val sc = screen ?: return
        main.removeCallbacks(autoHide)
        if (callbacks.hapticsOn()) icon.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        menuIcon = icon
        val m = DockMenuView(context)
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = style.panel(fill = style.menuSurface)
            elevation = style.px(8f)
            setPadding(0, style.pxi(8f), 0, style.pxi(8f))
        }
        col.addView(TextView(context).apply {
            text = context.getString(R.string.origami_dock_pair_title, entry.left.label, entry.right.label)
            setTextColor(style.onSurface)
            textSize = 15f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            setPadding(style.pxi(20f), 0, style.pxi(20f), 0)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, style.pxi(52f)))
        col.addView(menuRow(style, context.getString(R.string.origami_dock_remove_pair), null) {
            callbacks.onRemovePair(entry.pair)
            closeMenu()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, style.pxi(52f)))
        val menuW = style.pxi(DockGeometry.MENU_WIDTH_DP.toFloat())
        m.addView(col, FrameLayout.LayoutParams(menuW, ViewGroup.LayoutParams.WRAP_CONTENT))
        m.onOutside = { closeMenu() }
        m.measure(View.MeasureSpec.makeMeasureSpec(menuW, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(sc.height, View.MeasureSpec.AT_MOST))
        val loc = IntArray(2)
        icon.getLocationOnScreen(loc)
        val left = DockGeometry.menuLeft(loc[0] + icon.width / 2f, menuW, sc.width, sc.density, sc.portrait)
        val top = (loc[1] - style.px(DockGeometry.MENU_ABOVE_ICON_DP.toFloat()) - m.measuredHeight).toInt().coerceAtLeast(style.pxi(40f))
        val params = overlayParams(menuW, m.measuredHeight, touchable = true).apply {
            gravity = Gravity.TOP or Gravity.START
            x = left
            y = top
            title = "OrigamiDockMenu"
        }
        try {
            wm.addView(m, params)
            menu = m
            callbacks.log("menu: pair ${entry.pair.id}")
        } catch (t: Throwable) {
            Log.w(OrigamiDock.TAG, "pair menu window not added", t)
        }
    }

    /** Listens for the keyboard's own animation on the dock window, where Android sends it IME insets. */
    private fun watchIme(r: View) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        r.setWindowInsetsAnimationCallback(object : WindowInsetsAnimation.Callback(WindowInsetsAnimation.Callback.DISPATCH_MODE_STOP) {
            override fun onProgress(insets: WindowInsets, running: MutableList<WindowInsetsAnimation>): WindowInsets {
                if (running.any { it.typeMask and WindowInsets.Type.ime() != 0 }) {
                    callbacks.onImeProgress(insets.getInsets(WindowInsets.Type.ime()).bottom)
                }
                return insets
            }
        })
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

    /** The dock panel's top edge on screen (px). */
    private fun dockTop(): Int {
        val sc = screen ?: return 0
        val s = style ?: return 0
        return sc.height - sc.gestureInsetPx - s.pxi(DockGeometry.DOCK_GAP_ABOVE_INSET_DP.toFloat()) - s.pxi(DockGeometry.DOCK_HEIGHT_DP.toFloat())
    }

    // ---- the dock's drawer (Alex, build 281) ----

    /** Opens the drawer above the dock; false when there is no app list to show. */
    private fun openDrawer(): Boolean {
        val sc = screen ?: return false
        val s = style ?: return false
        val apps = callbacks.drawerApps()
        if (apps.isEmpty()) return false
        closeMenu()
        main.removeCallbacks(autoHide)
        val dockWidth = panel?.width?.takeIf { it > 0 } ?: s.pxi(content?.widthDp ?: 400f)
        val rect = DockDrawerLogic.panelRect(sc.width, sc.height, sc.density, dockTop(), dockWidth)
        val d = DockDrawerPanel(context, s, apps, rect.width, drawerListener)
        val params = overlayParams(rect.width, rect.height, touchable = true).apply {
            // The one focusable dock window: its search field can have the keyboard
            flags = flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            gravity = Gravity.TOP or Gravity.START
            x = rect.left
            y = rect.top
            title = "OrigamiDockDrawer"
        }
        try {
            wm.addView(d.root, params)
        } catch (t: Throwable) {
            Log.w(OrigamiDock.TAG, "drawer window not added", t)
            callbacks.log("drawer: window not added (${t.javaClass.simpleName})")
            return false
        }
        drawer = d
        drawerButtonView?.apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = s.px(DockGeometry.ICON_DP * 0.3f)
                setColor(s.accentContainer)
            }
            imageTintList = android.content.res.ColorStateList.valueOf(s.onAccentContainer)
        }
        callbacks.onDrawerChanged(true)
        callbacks.log(
            "drawer open: ${apps.size} apps, ${DockDrawerLogic.columns(rect.width / sc.density)} columns, " +
                "[${rect.left},${rect.top}][${rect.right},${rect.bottom}] px",
        )
        if (callbacks.hapticsOn()) root?.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        // Unfolds upward from the dock like the menu: scaleY 0.9 → 1 from its bottom edge
        val p = d.panel
        if (!s.reducedMotion) {
            p.pivotY = rect.height.toFloat()
            p.pivotX = rect.width / 2f
            p.scaleY = 0.9f
            p.alpha = 0f
            p.translationY = s.px(12f)
            p.animate().alpha(1f).setDuration(140).start()
            spring(p, DynamicAnimation.SCALE_Y, 1f, 380f, 0.85f)
            spring(p, DynamicAnimation.TRANSLATION_Y, 0f, 380f, 0.85f)
        } else {
            p.alpha = 0f
            p.animate().alpha(1f).setDuration(120).start()
        }
        return true
    }

    /** Closes the drawer (the dock stays open unless the caller hides it too). */
    fun closeDrawer(why: String, animate: Boolean) {
        val d = drawer ?: return
        drawer = null
        callbacks.log("drawer closed: $why")
        val s = style
        drawerButtonView?.apply {
            if (s != null) {
                background = s.drawerButton()
                imageTintList = android.content.res.ColorStateList.valueOf(s.onSurface)
            }
        }
        if (animate && s != null && !s.reducedMotion) {
            d.panel.animate().alpha(0f).translationY(s.px(12f)).setDuration(120).withEndAction {
                runCatching { wm.removeViewImmediate(d.root) }
            }.start()
        } else {
            runCatching { wm.removeViewImmediate(d.root) }
        }
        callbacks.onDrawerChanged(false)
        scheduleAutoHide()
    }

    private val drawerListener = object : DockDrawerPanel.Listener {
        override fun bindApp(cell: View, icon: View, app: DockApp) {
            cell.setOnClickListener {
                if (menu != null) closeMenu()
                if (state == State.HIDING || drawer == null) return@setOnClickListener
                launchFromDrawer(app)
            }
            val touch = DragTouch(app, icon, quickPull = false, fromDrawer = true)
            cell.setOnTouchListener(touch)
            cell.setOnLongClickListener {
                if (state == State.HIDING) return@setOnLongClickListener false
                val s = style ?: return@setOnLongClickListener false
                openMenu(icon, app, s)
                touch.longPressed = true
                // From here a move drags the app: the grid mustn't scroll instead
                cell.parent?.requestDisallowInterceptTouchEvent(true)
                true
            }
        }

        override fun onLaunch(app: DockApp) = launchFromDrawer(app)

        override fun onOutside(rawX: Float, rawY: Float) {
            // A touch on the dock or the menu isn't outside; anywhere else closes everything
            if (menu != null || drag != null || android.os.SystemClock.uptimeMillis() - menuClosedAt < 400) return
            if (inWindow(root, rawX, rawY)) return
            hide("tap outside the drawer")
        }

        override fun onBack() {
            if (menu != null) closeMenu() else closeDrawer("back", animate = true)
        }

        override fun log(message: String) = callbacks.log(message)
    }

    private fun launchFromDrawer(app: DockApp) {
        if (app.pkg == callbacks.currentPackage()) {
            callbacks.log("drawer: tap on the app on screen (${app.pkg}): hide only")
            hide("tap current app")
            return
        }
        callbacks.onLaunch(app)
        hide("launch ${app.pkg} from the drawer")
    }

    private fun inWindow(v: View?, rawX: Float, rawY: Float): Boolean {
        v ?: return false
        if (rawX == 0f && rawY == 0f) return false
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        return rawX >= loc[0] && rawX < loc[0] + v.width && rawY >= loc[1] && rawY < loc[1] + v.height
    }

    // ---- drag to split (§4.4, v2) ----

    /**
     * Watches a touch on an app icon (dock) or cell (drawer). A move of 8 dp after the long-press
     * (the menu is open), or a quick 24 dp pull up on a dock icon, lifts the app and starts the
     * drag; from then on this window's touch stream drives the targets window, up drops.
     */
    private inner class DragTouch(
        private val app: DockApp,
        private val icon: View,
        private val quickPull: Boolean,
        private val fromDrawer: Boolean,
    ) : View.OnTouchListener {
        var longPressed = false
        private var dragging = false
        private var refusedLogged = false
        private var downX = 0f
        private var downY = 0f

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            val density = v.resources.displayMetrics.density
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    longPressed = false
                    dragging = false
                    refusedLogged = false
                    return false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (dragging) {
                        moveDrag(e.rawX, e.rawY)
                        return true
                    }
                    val dx = (e.rawX - downX) / density
                    val dy = (e.rawY - downY) / density
                    val start = (longPressed && DockDragRules.startsAfterLongPress(dx, dy)) ||
                        (quickPull && !longPressed && DockDragRules.startsByQuickPull(dx, dy))
                    if (start && !canDrag(app)) {
                        // Told only for a clear pull (24 dp), not a finger settling on the menu
                        if (!refusedLogged && kotlin.math.hypot(dx, dy) >= DockDragRules.QUICK_PULL_DP) {
                            refusedLogged = true
                            callbacks.onDragRefused(app, dragRefusal(app))
                        }
                        return false
                    }
                    if (start) {
                        dragging = true
                        v.cancelLongPress()
                        v.isPressed = false
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        startDrag(app, icon, fromDrawer, e.rawX, e.rawY, if (longPressed) "long-press" else "quick pull")
                        return true
                    }
                    return false
                }
                MotionEvent.ACTION_UP -> {
                    if (dragging) {
                        dragging = false
                        endDrag(e.rawX, e.rawY, cancelled = false)
                        return true
                    }
                    return false
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        dragging = false
                        endDrag(e.rawX, e.rawY, cancelled = true)
                        return true
                    }
                    return false
                }
            }
            return dragging
        }
    }

    private fun canDrag(app: DockApp): Boolean =
        state != State.HIDING && drag == null && app.pkg != callbacks.currentPackage()

    /** Why [canDrag] said no, in words for the toast. */
    private fun dragRefusal(app: DockApp): String = when {
        app.pkg == callbacks.currentPackage() -> "${app.label} is the app on screen already"
        drag != null -> "Another app is being dragged"
        else -> "The dock is closing"
    }

    private fun startDrag(app: DockApp, icon: View, fromDrawer: Boolean, x: Float, y: Float, how: String) {
        val sc = screen ?: return
        val s = style ?: return
        closeMenu()
        main.removeCallbacks(autoHide)
        val zones = DockDropZones.of(sc.width, sc.height, sc.density, dockTop(), callbacks.popupAvailable())
        val loc = IntArray(2)
        icon.getLocationOnScreen(loc)
        dragSlotX = loc[0] + icon.width / 2f
        dragSlotY = loc[1] + icon.height / 2f
        val v = DockDragView(context, s, zones, app.icon, app.label, leftBestEffort = !callbacks.leftReliable(), startX = x, startY = y)
        val params = overlayParams(sc.width, sc.height, touchable = false).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = 0
            this.y = 0
            title = "OrigamiDockTargets"
        }
        try {
            wm.addView(v, params)
        } catch (t: Throwable) {
            Log.w(OrigamiDock.TAG, "targets window not added", t)
            callbacks.log("drag: targets window not added (${t.javaClass.simpleName})")
            return
        }
        drag = v
        dragApp = app
        dragSource = icon
        dragFromDrawer = fromDrawer
        icon.alpha = 0.25f
        // The drawer folds away while the app is carried (its window stays: it owns the touch)
        drawer?.panel?.animate()?.alpha(0f)?.setDuration(if (s.reducedMotion) 0L else 120L)?.start()
        v.appear()
        dragTarget = v.moveTo(x, y)
        haptic(if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.DRAG_START else HapticFeedbackConstants.LONG_PRESS)
        frames.start("drag")
        callbacks.onDragStarted(app)
        callbacks.log("drag start: ${app.pkg} from the ${if (fromDrawer) "drawer" else "dock"} ($how), popup target ${zones.popup != null}, left ${if (callbacks.leftReliable()) "reliable" else "best effort"}")
    }

    private fun moveDrag(x: Float, y: Float) {
        val v = drag ?: return
        val t = v.moveTo(x, y)
        if (t != dragTarget) {
            // Stage 1: a light tick only when the drag crosses into a half
            if (DockHaptics.crossesIntoHalf(dragTarget, t)) {
                haptic(if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_TICK else HapticFeedbackConstants.CLOCK_TICK)
            }
            dragTarget = t
        }
    }

    private fun endDrag(x: Float, y: Float, cancelled: Boolean) {
        val v = drag ?: return
        val app = dragApp ?: return
        val target = if (cancelled) DockDropTarget.CANCEL else v.moveTo(x, y)
        frames.stop("dropped on ${target.name.lowercase()}")
        callbacks.log("drag end: ${app.pkg} -> ${target.name.lowercase()}${if (cancelled) " (cancelled by the system)" else ""}")
        if (target == DockDropTarget.CANCEL) {
            haptic(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS)
            val source = dragSource
            v.cancelTo(dragSlotX, dragSlotY) {
                removeDrag()
                source?.alpha = 1f
                drawer?.panel?.animate()?.alpha(1f)?.setDuration(120L)?.start()
                scheduleAutoHide()
            }
            return
        }
        haptic(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY)
        // The launch fires as the drop starts (§7)
        callbacks.onDrop(app, target)
        v.drop(target) { removeDrag() }
        hide("drop ${app.pkg} on ${target.name.lowercase()}")
    }

    private fun removeDrag() {
        val v = drag ?: return
        drag = null
        dragApp = null
        dragSource?.alpha = 1f
        dragSource = null
        v.cancelAnimations()
        runCatching { wm.removeViewImmediate(v) }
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
        if (!onScreen && callbacks.popupAvailable()) {
            rows += menuRow(style, context.getString(R.string.origami_dock_menu_popup), context.getString(R.string.origami_dock_menu_popup_summary)) {
                callbacks.onPopup(app)
                hide("pop-up ${app.pkg}")
            }
        }
        // Stage 1: a split on screen can be kept as a pair
        if (callbacks.canSavePair()) {
            rows += menuRow(style, context.getString(R.string.origami_dock_save_pair), null) {
                closeMenu()
                savePair("menu")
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
        val above = (loc[1] - style.px(DockGeometry.MENU_ABOVE_ICON_DP.toFloat()) - menuH).toInt()
        // An icon near the top (in the drawer) gets its menu below it
        val top = if (above >= style.pxi(40f)) above else (loc[1] + icon.height + style.pxi(DockGeometry.MENU_ABOVE_ICON_DP.toFloat())).coerceAtMost(sc.height - menuH - style.pxi(16f))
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
            return WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT).noMoveAnimation().apply {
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
