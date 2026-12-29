package app.lawnchair.feed

import android.util.Log
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.SystemClock
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.window.BackEvent
import androidx.annotation.RequiresApi
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.PausableMonotonicFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import app.lawnchair.LawnchairLauncher
import app.lawnchair.blur.FoldScreenWallpapers
import app.lawnchair.blur.GLASS_STYLE_LIQUID
import app.lawnchair.blur.GlassBlurConfig
import app.lawnchair.blur.LiveWallpaperCapture
import app.lawnchair.blur.canBlurLauncherSurfaces
import app.lawnchair.blur.hasCompositorBlur
import app.lawnchair.blur.isLauncherGlassSupported
import app.lawnchair.blur.isLiveWallpaper
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.theme.blur.GlassDrawable
import app.lawnchair.ui.preferences.PreferenceActivity
import app.lawnchair.ui.preferences.navigation.FoldFeedSettings
import com.android.launcher3.Insettable
import com.android.launcher3.InsettableFrameLayout
import com.android.launcher3.Utilities
import com.android.launcher3.util.BackPressHandler
import com.android.launcher3.util.SystemUiController
import com.android.systemui.plugins.shared.LauncherOverlayManager
import com.android.systemui.plugins.shared.LauncherOverlayManager.LauncherOverlayCallbacks
import com.android.systemui.plugins.shared.LauncherOverlayManager.LauncherOverlayTouchProxy
import kotlin.math.abs
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Fold Launcher: the built-in -1 screen. Replaces Google's overlay client ([app.lawnchair.nexuslauncher.OverlayCallbackImpl])
 * when the Fold feed is the chosen feed provider.
 *
 * How it hooks in: Launcher3 already turns an overscroll past page 0 into overlay events. Once we
 * call [LawnchairLauncher.setLauncherOverlay] with this object, the workspace's
 * OverlayEdgeEffect sends us the finger's progress (0..1 of the screen width) through
 * [onOverlayMotionEvent]. We move our panel by it and report it back through
 * [LauncherOverlayCallbacks.onOverlayScrollChanged], which is what slides and fades the
 * DragLayer (workspace, dock) to the right, exactly as it does for Discover. On release we settle
 * open or closed with the fling velocity.
 *
 * The panel itself is a full-screen view added to the LauncherRootView above the DragLayer (so it
 * doesn't slide with it). It is INVISIBLE while closed, so it takes no touches and draws nothing,
 * but stays composed, so opening is instant. Swiping left on it, Back, and Home close it.
 */
class FoldFeedOverlay(private val launcher: LawnchairLauncher) : LauncherOverlayManager, LauncherOverlayTouchProxy {

    private var callbacks: LauncherOverlayCallbacks? = null
    private var panel: FeedPanelView? = null
    private var enabled = PreferenceManager2.getInstance(launcher).enableFeed.firstCached()
    private var attachedToLauncher = false
    private var progress = 0f
    private var animator: ValueAnimator? = null
    private var dragging = false

    /** The open/close drag in progress: where the finger and the panel were when it began. */
    private var dragStartRawX = 0f
    private var dragStartProgress = 0f
    private var workspaceDrag = false
    private var velocityTracker: VelocityTracker? = null

    /** The predictive-back peek (px), added to the panel's position by [applyTranslation] only. */
    private var peekPx = 0f
    private var barsLight: Int = -1
    /** Recreated if [onActivityDestroyed] cancelled it but the launcher keeps using this overlay. */
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** The display the panel was built for (width x height in px, density); see [onDeviceProvideChanged]. */
    private var panelDisplayKey: String? = null

    /** Recent panel rebuilds after an error, to stop a rebuild loop (see [recoverPanel]). */
    private val recoveries = ArrayDeque<Long>()
    private var timerJob: Job? = null
    private var resumed = false

    /** Whether the launcher is started (visible); the feed's own frame clock pauses while it isn't. */
    private var started = true

    /** Story opened in a Custom Tab, for the dwell signal when the launcher comes back. */
    private var openedItem: FeedItem? = null
    private var openedAt = 0L

    private val repository by lazy { FeedRepository.get(launcher) }
    private val store by lazy { FeedStore.get(launcher) }
    private val density get() = launcher.resources.displayMetrics.density
    private val flingThreshold get() = 500 * density

    /** Set from the composition: whether the panel shows light content on a dark background. */
    @Volatile var panelIsDark = true

    val isOpen get() = progress >= 1f

    // ---- Enable / attach ----

    init {
        FeedDiagnostics.overlaySelected = true
        FeedDiagnostics.overlayEnabled = enabled
        FeedDiagnostics.overlayAttached = false
        FeedDiagnostics.panelBuilt = false
        Log.i(FEED_TAG, "overlay created (feed enabled=$enabled)")
        if (!enabled) Log.w(FEED_TAG, "feed won't open: the feed is switched off (Home screen > Feed)")
    }

    fun setEnabled(enable: Boolean) {
        if (enabled == enable) return
        enabled = enable
        FeedDiagnostics.overlayEnabled = enable
        Log.i(FEED_TAG, "feed ${if (enable) "enabled" else "disabled"} in settings")
        if (!enable) setProgress(0f)
        updateAttachment("enabled=$enable")
    }

    private fun updateAttachment(reason: String) {
        val workspace = launcher.workspace
        if (workspace == null) {
            Log.w(FEED_TAG, "overlay not attached yet ($reason): no workspace")
            return
        }
        val want = enabled
        if (want == attachedToLauncher) return
        attachedToLauncher = want
        launcher.setLauncherOverlay(if (want) this else null)
        noteAttach(reason)
        if (want) ensurePanelOrNull() else removePanel()
        if (workspace.isAttachedToWindow) workspace.invalidate()
    }

    private fun noteAttach(reason: String) {
        FeedDiagnostics.overlayAttached = attachedToLauncher
        FeedDiagnostics.workspaceHasOverlay = runCatching { launcher.workspace?.hasOverlay() }.getOrNull()
        FeedDiagnostics.lastAttachAt = System.currentTimeMillis()
        FeedDiagnostics.lastAttachReason = "(${if (attachedToLauncher) "attached" else "detached"}: $reason)"
        Log.i(FEED_TAG, "overlay ${if (attachedToLauncher) "attached" else "detached"} ($reason)")
    }

    /**
     * Makes sure the swipe from the first home page reaches this overlay whenever the feed is
     * enabled. Called on every launcher create and resume (and after a recreate, which is a new
     * create): if anything left the workspace without its overlay (a recreate, a switchOverlay, a
     * rebind for the other screen), it is attached again here instead of the feed never opening.
     */
    fun ensureAttached(reason: String) {
        try {
            if (launcher.isDestroyed) return
            if (!scope.isActive) scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
            if (!enabled) {
                if (attachedToLauncher) updateAttachment(reason)
                return
            }
            val workspace = launcher.workspace ?: return
            // Before the window is attached, onAttachedToWindow attaches it (and builds the panel).
            if (!launcher.rootView.isAttachedToWindow) return
            if (attachedToLauncher && workspace.hasOverlay()) {
                FeedDiagnostics.workspaceHasOverlay = true
                return
            }
            Log.w(
                FEED_TAG,
                "overlay was not attached ($reason: attached=$attachedToLauncher workspaceHasOverlay=${workspace.hasOverlay()}), attaching",
            )
            attachedToLauncher = true
            launcher.setLauncherOverlay(this)
            noteAttach("repaired on $reason")
            ensurePanelOrNull()
            if (workspace.isAttachedToWindow) workspace.invalidate()
        } catch (e: RuntimeException) {
            Log.e(FEED_TAG, "attaching the feed overlay failed ($reason)", e)
            FeedDiagnostics.error("attach failed ($reason): $e")
        }
    }

    override fun onAttachedToWindow() {
        if (!scope.isActive) scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        updateAttachment("window attached")
    }

    /**
     * Fold/unfold (or any other display change). The launcher activity survives it, so the panel
     * would carry everything it built for the other screen into this one: its ComposeView (and the
     * touch/fling configuration Compose captured when it was created), and the story grid's
     * LazyStaggeredGridState, laid out for the other screen's lane count (one lane on the cover,
     * two on the inner screen). Carried over like that, flings on the inner screen stopped dead on
     * release, while a feed first built on the inner screen scrolled fine. So the panel is rebuilt
     * from scratch for the new display, exactly as if the launcher had started there; the list
     * comes back at the same story through [FeedViewMemory]'s anchor.
     */
    override fun onDeviceProvideChanged() {
        val view = panel ?: return
        val key = displayKey()
        if (key == panelDisplayKey) return
        Log.i(FEED_TAG, "display changed ($panelDisplayKey -> $key), rebuilding the feed panel")
        rebuildPanel()
        if (view === panel) Log.w(FEED_TAG, "feed panel rebuild skipped")
    }

    private fun displayKey(): String {
        val dm = launcher.resources.displayMetrics
        // Fold: the launcher window's real size, not the profile's (a launcher created mid-fold
        // can hold the other screen's profile for a moment)
        if (Utilities.ATLEAST_R) {
            runCatching { launcher.windowManager.currentWindowMetrics.bounds }.getOrNull()?.let {
                if (it.width() > 0 && it.height() > 0) return "${it.width()}x${it.height()}@${dm.densityDpi}"
            }
        }
        val dp = launcher.deviceProfile
        return "${dp.deviceProperties.widthPx}x${dp.deviceProperties.heightPx}@${dm.densityDpi}"
    }

    /**
     * Replaces the panel with a fresh one in the same open/closed state. A settle in progress is
     * finished first and a drag in progress is dropped, so the feed is never left half open.
     */
    private fun rebuildPanel() {
        if (!attachedToLauncher || panel == null) return
        try {
            animator?.end()
            animator = null
            if (dragging) {
                dragging = false
                velocityTracker?.recycle()
                velocityTracker = null
            }
            removePanel()
            val view = ensurePanel()
            applyTranslation(view)
            view.visibility = if (progress > 0f) View.VISIBLE else View.INVISIBLE
            view.shown.value = progress >= 1f
            updatePanelClock()
        } catch (e: RuntimeException) {
            Log.e(FEED_TAG, "rebuilding the feed panel failed", e)
        }
    }

    /**
     * Called by the panel when its UI threw (touch, measure, layout or draw). The exception is
     * logged and the panel is rebuilt on the next frame instead of the feed staying dead. More than
     * [MAX_RECOVERIES] in a minute means it keeps failing: the feed closes instead of looping.
     */
    fun recoverPanel(from: FeedPanelView, e: Throwable) {
        Log.e(FEED_TAG, "feed UI failed, rebuilding the panel", e)
        FeedDiagnostics.error("feed UI failed: $e")
        val now = SystemClock.elapsedRealtime()
        while (recoveries.isNotEmpty() && now - recoveries.first() > 60_000L) recoveries.removeFirst()
        recoveries.addLast(now)
        FeedDiagnostics.recoveries = recoveries.size
        launcher.rootView.post {
            if (panel !== from) return@post
            if (recoveries.size > MAX_RECOVERIES) {
                // Only this panel goes: the overlay stays attached, and the next open builds a
                // new panel (the count forgets failures older than a minute, and a launcher
                // restart starts from zero).
                Log.e(FEED_TAG, "feed UI keeps failing (${recoveries.size} in a minute), closing the feed; the next open builds a new panel")
                animator?.cancel()
                animator = null
                dragging = false
                setProgress(0f)
                removePanel()
            } else {
                rebuildPanel()
            }
        }
    }

    override fun onDetachedFromWindow() = Unit

    /** [ensurePanel], but a panel that can't be built is logged (with why) instead of thrown. */
    private fun ensurePanelOrNull(): FeedPanelView? = try {
        ensurePanel()
    } catch (e: RuntimeException) {
        Log.e(FEED_TAG, "feed won't open: the feed panel couldn't be built", e)
        FeedDiagnostics.error("panel build failed: $e")
        FeedDiagnostics.panelBuilt = false
        null
    }

    private fun ensurePanel(): FeedPanelView {
        panel?.let { return it }
        val root = launcher.rootView
        val view = FeedPanelView(launcher, this)
        view.layoutParams = InsettableFrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            .apply { ignoreInsets = true }
        view.visibility = View.INVISIBLE
        try {
            root.addView(view)
            view.setInsets(root.insets)
        } catch (e: RuntimeException) {
            // Don't leave a half-added panel behind.
            runCatching { view.release() }
            runCatching { root.removeView(view) }
            throw e
        }
        panel = view
        FeedDiagnostics.panelBuilt = true
        panelDisplayKey = displayKey()
        updatePanelClock()
        // Creates the repository (cached pills and stories) and loads the strip if it is stale.
        repository.refreshStripIfStale()
        // After the first layout, so sizes and window state are real.
        view.post { if (panel === view) logPanelState("built") }
        return view
    }

    /**
     * The feed composes on its own Recomposer and frame clock (see [FeedPanelView]), running
     * while the launcher is started and always while the feed is on screen.
     */
    private fun updatePanelClock() {
        panel?.setFrameClockRunning(started || resumed || progress > 0f)
    }

    /**
     * One line under FoldFeed describing the panel as built for the current display, so a logcat
     * after a fold/unfold shows what the feed got: `adb logcat -s FoldFeed`.
     */
    fun logPanelState(reason: String) {
        val view = panel ?: return
        try {
            val dm = launcher.resources.displayMetrics
            val vc = ViewConfiguration.get(view.context)
            val displayId = if (Utilities.ATLEAST_R) launcher.display?.displayId ?: -1 else -1
            val window = if (Utilities.ATLEAST_R) {
                launcher.windowManager.currentWindowMetrics.bounds.let { "${it.width()}x${it.height()}" }
            } else {
                "?"
            }
            val root = launcher.rootView
            val loc = IntArray(2).also { view.getLocationOnScreen(it) }
            val dp = launcher.deviceProfile
            Log.i(
                FEED_TAG,
                "panel $reason: display=$displayId key=$panelDisplayKey window=$window " +
                    "root=${root.width}x${root.height} panel=${view.width}x${view.height}@${loc[0]},${loc[1]} " +
                    "tx=${view.translationX} hwAccel=${view.isHardwareAccelerated} " +
                    "density=${dm.density} dpi=${dm.densityDpi} lanes=${view.lanes} " +
                    "deviceWidthDp=${(dp.deviceProperties.widthPx / dm.density).toInt()} " +
                    "glass=${view.isGlass} maxFling=${vc.scaledMaximumFlingVelocity} minFling=${vc.scaledMinimumFlingVelocity} " +
                    "touchSlop=${vc.scaledTouchSlop} lifecycle=${launcher.lifecycle.currentState} " +
                    "started=$started resumed=$resumed clockRunning=${view.isFrameClockRunning} " +
                    "progress=$progress visible=${view.visibility == View.VISIBLE} attached=${view.isAttachedToWindow}",
            )
        } catch (e: RuntimeException) {
            Log.w(FEED_TAG, "panel state log failed", e)
        }
    }

    private fun removePanel() {
        panel?.let { p ->
            runCatching { p.release() }.onFailure { Log.w(FEED_TAG, "releasing the feed panel failed", it) }
            runCatching { (p.parent as? ViewGroup)?.removeView(p) }
        }
        panel = null
        FeedDiagnostics.panelBuilt = false
    }

    // ---- LauncherOverlayTouchProxy (workspace overscroll) ----

    override fun setOverlayCallbacks(callbacks: LauncherOverlayCallbacks?) {
        this.callbacks = callbacks
    }

    // The workspace's own fling velocity is measured in its local coordinates, which move with the
    // DragLayer while the feed slides in; ours comes from screen coordinates instead.
    override fun onFlingVelocity(velocity: Float) = Unit

    /**
     * The opening drag from the home screen. The finger's position maps 1:1 to the panel from
     * [MotionEvent.getRawX] deltas: the workspace's scrollProgress (and its local x) is measured
     * inside the DragLayer, which this very progress slides to the right, so following it fed the
     * panel's own movement back into the finger position and made it jitter. Once the feed is
     * fully open, stray workspace pulls are ignored: only the panel's own swipe closes it.
     */
    override fun onOverlayMotionEvent(ev: MotionEvent, scrollProgress: Float) {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (progress >= 1f && animator == null) {
                    workspaceDrag = false
                    return
                }
                workspaceDrag = true
                FeedDiagnostics.lastOpenAt = System.currentTimeMillis()
                if (!prepareOpen()) {
                    workspaceDrag = false
                    return
                }
                beginDrag(ev.rawX, ev.rawY)
                velocityTracker?.let { track(it, ev, ev.rawX, ev.rawY) }
                repository.refreshIfStale()
                repository.refreshStripIfStale()
            }
            MotionEvent.ACTION_MOVE -> if (workspaceDrag) dragTo(ev, ev.rawX, ev.rawY)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!workspaceDrag) return
                workspaceDrag = false
                val v = endDrag(ev, ev.rawX, ev.rawY)
                settle(open = v > flingThreshold || (progress > 0.4f && v > -flingThreshold), velocity = abs(v))
            }
        }
    }

    /**
     * Starts a drag from wherever the panel is drawn now; a running settle stops right there.
     * [x], [y] are the finger in a space that doesn't move with the panel: screen coordinates for
     * the workspace's opening drag, the root view's coordinates for the panel's closing drag.
     */
    private fun beginDrag(x: Float, @Suppress("UNUSED_PARAMETER") y: Float) {
        animator?.cancel()
        animator = null
        dragging = true
        peekPx = 0f
        dragStartRawX = x
        dragStartProgress = progress
        velocityTracker?.recycle()
        velocityTracker = VelocityTracker.obtain()
    }

    private fun dragTo(ev: MotionEvent, x: Float, y: Float) {
        if (!dragging) return
        velocityTracker?.let { track(it, ev, x, y) }
        val width = (panel?.width?.takeIf { it > 0 } ?: launcher.rootView.width).coerceAtLeast(1)
        val dx = x - dragStartRawX
        val towardsOpen = if (Utilities.isRtl(launcher.resources)) -dx else dx
        setProgress(dragStartProgress + towardsOpen / width)
    }

    /** Ends a drag; returns the finger's velocity towards opening (px/s). */
    private fun endDrag(ev: MotionEvent, x: Float, y: Float): Float {
        dragging = false
        val tracker = velocityTracker ?: return 0f
        track(tracker, ev, x, y)
        tracker.computeCurrentVelocity(1000)
        val vx = tracker.xVelocity
        tracker.recycle()
        velocityTracker = null
        return if (Utilities.isRtl(launcher.resources)) -vx else vx
    }

    /** Adds [ev] to [tracker] at ([x], [y]), so a moving view can't skew the velocity. */
    private fun track(tracker: VelocityTracker, ev: MotionEvent, x: Float, y: Float) {
        val copy = MotionEvent.obtain(ev)
        copy.setLocation(x, y)
        tracker.addMovement(copy)
        copy.recycle()
    }

    /**
     * Before the panel shows: after more than [FeedViewMemory.KEEP_MS] closed, back to the top
     * with the freshest ranking; otherwise exactly where it was.
     */
    /** Returns false when there is no panel to show (it couldn't be built; the reason is logged). */
    private fun prepareOpen(): Boolean {
        // A panel that lost its window or was built for the other screen is replaced first.
        panel?.let { p ->
            if (p.parent == null || (launcher.rootView.isAttachedToWindow && !p.isAttachedToWindow)) {
                Log.w(FEED_TAG, "feed panel was detached, rebuilding it")
                removePanel()
            } else if (panelDisplayKey != displayKey()) {
                Log.i(FEED_TAG, "feed panel built for another display, rebuilding it")
                rebuildPanel()
            }
        }
        val view = ensurePanelOrNull() ?: return false
        if (progress > 0f) return true
        if (FeedViewMemory.takeExpired()) {
            FeedViewMemory.reset()
            FeedImages.forgetLayouts()
            repository.clearStoryHold()
            repository.scrolledDown = false
            repository.applyPending()
            view.scrollToTop()
        }
        return true
    }

    // ---- Panel drag (closing by swiping left) ----

    /** [x], [y]: the finger in the root view's coordinates (see [FeedPanelView.dispatchTouchEvent]). */
    fun onPanelDragStart(ev: MotionEvent, x: Float, y: Float) {
        workspaceDrag = false
        beginDrag(x, y)
        velocityTracker?.let { track(it, ev, x, y) }
    }

    fun onPanelDrag(ev: MotionEvent, x: Float, y: Float) = dragTo(ev, x, y)

    fun onPanelDragEnd(ev: MotionEvent, x: Float, y: Float) {
        if (!dragging) return
        val v = endDrag(ev, x, y)
        settle(open = v > flingThreshold || (progress > 0.6f && v > -flingThreshold), velocity = abs(v))
    }

    // ---- Progress ----

    private fun setProgress(value: Float) {
        val p = value.coerceIn(0f, 1f)
        val wasOpen = progress >= 1f
        val wasShowing = progress > 0f
        progress = p
        FeedDiagnostics.progress = p
        if (p <= 0f) peekPx = 0f
        val view = panel
        if (view != null) {
            applyTranslation(view)
            val visibility = if (p > 0f) View.VISIBLE else View.INVISIBLE
            if (view.visibility != visibility) {
                view.visibility = visibility
                updatePanelClock()
            }
            val shown = p >= 1f
            if (view.shown.value != shown) view.shown.value = shown
        }
        // The DragLayer's slide and fade follow the same value: one source of truth per frame.
        callbacks?.onOverlayScrollChanged(p)
        updateSystemBars(p)
        if (p >= 1f && !wasOpen) onOpened()
        if (p <= 0f && wasOpen) onClosed()
        // Even a peek that never fully opened counts as having been on screen.
        if (p <= 0f && wasShowing) FeedViewMemory.noteClosed()
    }

    /**
     * The only writer of the panel's position: a RenderNode property, so a frame of dragging is
     * neither a layout nor a recomposition. Fully open and not peeking, it is exactly 0.
     */
    private fun applyTranslation(target: FeedPanelView? = panel) {
        val view = target ?: return
        val width = view.width.takeIf { it > 0 } ?: launcher.rootView.width
        val direction = if (Utilities.isRtl(launcher.resources)) 1f else -1f
        val tx = direction * (width * (1f - progress) + peekPx * progress)
        if (view.translationX != tx) view.translationX = tx
    }

    private fun settle(open: Boolean, velocity: Float) {
        animator?.cancel()
        val target = if (open) 1f else 0f
        val distance = abs(target - progress)
        if (distance == 0f) {
            setProgress(target)
            return
        }
        val width = (panel?.width ?: launcher.rootView.width).coerceAtLeast(1)
        val byVelocity = if (velocity > 0f) (distance * width / velocity * 1000f * 1.6f).toLong() else Long.MAX_VALUE
        val duration = minOf((SETTLE_MAX_MS * distance).toLong().coerceAtLeast(120L), byVelocity.coerceAtLeast(120L))
        animator = ValueAnimator.ofFloat(progress, target).apply {
            this.duration = duration
            interpolator = EMPHASIZED_DECELERATE
            addUpdateListener { setProgress(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animator === animation) animator = null
                }
            })
            start()
        }
    }

    private fun onOpened() {
        FeedDiagnostics.lastOpenedAt = System.currentTimeMillis()
        logPanelState("opened")
        val s = repository.state.value
        if (s.loaded && s.items.isEmpty()) {
            Log.w(FEED_TAG, "feed opened with 0 stories (refreshing=${s.refreshing} error=${s.error}; last refresh: ${FeedDiagnostics.lastRefreshResult.ifEmpty { "none yet" }})")
        }
        FeedViewMemory.closedAt = 0L
        repository.refreshIfStale()
        repository.refreshStripIfStale()
        startTimer()
    }

    /** Closing keeps the position; [prepareOpen] decides on the next open whether it still holds. */
    private fun onClosed() {
        timerJob?.cancel()
        FeedViewMemory.noteClosed()
    }

    private fun updateSystemBars(p: Float) {
        val controller = launcher.systemUiController ?: return
        // 0 = the launcher's own bars, 1 = light-content, 2 = dark-content; only sent on change.
        val wanted = if (p > 0.5f) (if (panelIsDark) 1 else 2) else 0
        if (wanted == barsLight) return
        barsLight = wanted
        if (wanted != 0) {
            controller.updateUiState(SystemUiController.UI_STATE_WIDGET_BOTTOM_SHEET, !panelIsDark)
        } else {
            controller.updateUiState(SystemUiController.UI_STATE_WIDGET_BOTTOM_SHEET, 0)
        }
    }

    // ---- LauncherOverlayManager ----

    override fun openOverlay() {
        FeedDiagnostics.lastOpenAt = System.currentTimeMillis()
        if (!attachedToLauncher) {
            Log.w(FEED_TAG, "feed won't open: overlay not attached (feed enabled=$enabled)")
            ensureAttached("open")
            if (!attachedToLauncher) return
        }
        if (!prepareOpen()) return
        settle(open = true, velocity = 0f)
    }

    override fun hideOverlay(animate: Boolean) = hideOverlay(if (animate) 250 else 0)

    override fun hideOverlay(duration: Int) {
        if (progress <= 0f) return
        if (duration <= 0) {
            animator?.cancel()
            setProgress(0f)
        } else {
            settle(open = false, velocity = 0f)
        }
    }

    override fun onActivityStarted() {
        started = true
        updatePanelClock()
    }

    override fun onActivityStopped() {
        started = false
        resumed = false
        updatePanelClock()
    }

    override fun onActivityResumed() {
        resumed = true
        started = true
        ensureAttached("overlay resume")
        updatePanelClock()
        openedItem?.let { item ->
            FeedLearning.dwell(store, item, SystemClock.elapsedRealtime() - openedAt)
            openedItem = null
        }
        if (isOpen) {
            barsLight = -1
            updateSystemBars(progress)
            repository.refreshIfStale()
            repository.refreshStripIfStale()
            startTimer()
        }
    }

    override fun onActivityPaused() {
        resumed = false
        timerJob?.cancel()
    }

    override fun onActivityDestroyed() {
        if (progress > 0f) FeedViewMemory.noteClosed()
        timerJob?.cancel()
        animator?.cancel()
        removePanel()
        scope.cancel()
        // Launcher.switchOverlay calls this and then reuses the same overlay: attach again then.
        attachedToLauncher = false
        FeedDiagnostics.overlayAttached = false
        Log.i(FEED_TAG, "overlay detached (activity destroyed)")
        FeedImages.persist(launcher)
    }

    /** While the feed is showing: the strip every 2 minutes (live scores), stories every hour. */
    private fun startTimer() {
        if (timerJob?.isActive == true) return
        timerJob = scope.launch {
            while (isActive) {
                delay(STRIP_REFRESH_MS)
                if (!resumed || !isOpen) break
                repository.refreshStrip()
                repository.refreshIfStale()
            }
        }
    }

    // ---- Back ----

    /** Whether the current back gesture is ours (started while the feed showed). */
    private var backGesture = false

    /**
     * Back while the feed shows. This is only an entry in the launcher's own handler list (picked
     * at the start of each gesture by [canHandleBack]); it never touches the window's
     * OnBackInvokedDispatcher. Each callback checks that the gesture is still ours and the panel
     * still attached, because the system keeps animating progress after release and after the
     * feed may already have closed.
     */
    @get:RequiresApi(34)
    val backHandler: BackPressHandler by lazy {
        object : BackPressHandler {
            override fun canHandleBack(): Boolean = attachedToLauncher && progress > 0f && panel != null

            override fun onBackStarted(backEvent: BackEvent) {
                backGesture = attachedToLauncher && progress > 0f
            }

            override fun onBackProgressed(backEvent: BackEvent) {
                if (!backGesture) return
                guarded {
                    // A small peek, like predictive back elsewhere.
                    val p = panel
                    if (p != null && p.isAttachedToWindow && animator == null && !dragging && progress > 0f) {
                        peekPx = backEvent.progress * 48 * density
                        applyTranslation(p)
                    }
                }
            }

            override fun onBackCancelled() {
                backGesture = false
                guarded {
                    peekPx = 0f
                    panel?.let { if (it.isAttachedToWindow) applyTranslation(it) }
                }
            }

            override fun onBackInvoked() {
                // 3-button navigation calls this without onBackStarted.
                backGesture = false
                guarded { if (attachedToLauncher && progress > 0f) hideOverlay(true) }
            }
        }
    }

    /** Last resort: a back callback must never crash the launcher. */
    private inline fun guarded(block: () -> Unit) {
        try {
            block()
        } catch (e: IllegalStateException) {
            Log.w(TAG, "back callback after the feed went away", e)
        }
    }

    // ---- Actions from the panel ----

    fun openStory(item: FeedItem) {
        // First, so the learning nudge below doesn't reorder the list behind the story.
        repository.noteStoryOpened()
        FeedLearning.opened(store, item)
        openedItem = item
        openedAt = SystemClock.elapsedRealtime()
        openUrl(item.link)
    }

    fun openUrl(url: String) {
        val uri = Uri.parse(url)
        try {
            CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(launcher, uri)
        } catch (e: Exception) {
            runCatching { launcher.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }

    fun openSettings() {
        runCatching { launcher.startActivity(PreferenceActivity.createIntent(launcher, FoldFeedSettings)) }
    }

    /** Glass settings for the feed, following Lawnchair's Glass & blur switch and style, or null. */
    fun glassConfig(context: Context): GlassBlurConfig? {
        val prefs = PreferenceManager.getInstance(context)
        if (!isLauncherGlassSupported || !prefs.glassBlurEnabled.get()) return null
        // Decided for the screen the panel is built on: after a fold/unfold the other screen may
        // have a live wallpaper (glass then needs the capture) where this one had a static one.
        isLiveWallpaper(refresh = true)
        if (!canBlurLauncherSurfaces()) return null
        return GlassBlurConfig(
            radiusDp = prefs.glassBlurRadius.get(),
            maxOpacity = prefs.glassMaxOpacity.get() / 100f,
            liquidGlass = prefs.glassBlurStyle.get() == GLASS_STYLE_LIQUID,
            textureIntensity = if (prefs.glassTextureEnabled.get()) prefs.glassTextureIntensity.get() / 100f else 0f,
        )
    }

    companion object {
        private const val TAG = "FoldFeedOverlay"
        const val FEED_TAG = "FoldFeed"
        private const val MAX_RECOVERIES = 3
        private const val SETTLE_MAX_MS = 380f
        private const val STRIP_REFRESH_MS = 2 * 60_000L
        private val EMPHASIZED_DECELERATE = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
    }
}

/**
 * Fold Launcher: the full-screen container of the feed. Hosts the Compose UI, takes the launcher's
 * insets, draws the blurred-wallpaper glass background when Glass & blur is on, and turns a
 * leftward horizontal swipe into closing the feed (except over the horizontally scrolling pills).
 */
@SuppressLint("ViewConstructor")
class FeedPanelView(context: Context, private val overlay: FoldFeedOverlay) :
    FrameLayout(context),
    Insettable {

    val insets = mutableStateOf(Rect())

    /** Whether the feed is fully open. Changes only at the end of a drag, never per frame. */
    val shown = mutableStateOf(false)

    /**
     * The story list's scroll state, owned here rather than by the composition, so recomposing,
     * the ComposeView re-attaching or the launcher pausing for a story never resets it. Its
     * position follows the first visible item's key when cards around it change.
     */
    val gridState = LazyStaggeredGridState()

    /** Area (in this view's coordinates) where horizontal swipes belong to the pill row. */
    val stripBounds = Rect()

    private var glass: GlassDrawable? = null
    private val compose = ComposeView(context)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    /** Lanes the story grid laid out last (1 on the cover, 2 inside), for the FoldFeed log. */
    @Volatile var lanes = 0

    // ---- Own Recomposer ----
    //
    // The feed does not use the launcher window's shared Recomposer. That one's frame clock is
    // paused and resumed by the launcher activity's Lifecycle, which Launcher3 drives from activity
    // callbacks (and sets back to CREATED in onSaveInstanceState); if it is left paused after a
    // fold/unfold, nothing that waits for a frame runs - a fling stops dead the moment the finger
    // lifts (dragging still moves the list, it needs no frame), animations freeze and state
    // changes don't recompose - and a fresh panel inherits the same paused clock. A Recomposer of
    // our own with its own pausable frame clock runs whenever the overlay says so: while the
    // launcher is started, and always while the feed is on screen.
    private val frameClock = PausableMonotonicFrameClock(
        AndroidUiDispatcher.CurrentThread[MonotonicFrameClock]
            ?: error("AndroidUiDispatcher has no frame clock"),
    )
    private val recomposerContext = AndroidUiDispatcher.CurrentThread + frameClock +
        CoroutineExceptionHandler { _, e ->
            // A failure inside the feed's composition: rebuild the panel instead of crashing the launcher.
            post { fail(e) }
        }
    private val recomposer = Recomposer(recomposerContext)
    private val recomposerJob: Job = CoroutineScope(recomposerContext).launch {
        recomposer.runRecomposeAndApplyChanges()
    }

    val isFrameClockRunning get() = !frameClock.isPaused

    fun setFrameClockRunning(running: Boolean) {
        if (released) return
        if (running) frameClock.resume() else frameClock.pause()
    }

    init {
        isClickable = true
        clipChildren = false
        applyBackground()
        compose.setParentCompositionContext(recomposer)
        compose.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindowOrReleasedFromPool)
        compose.setContent { FeedScreen(panel = this, overlay = overlay) }
        addView(compose, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    /**
     * Glass on: the launcher's own blurred wallpaper (or the compositor blur), with no tint of its
     * own. The feed draws its own strong scrim over this (see FeedScreen), so the text stays
     * readable even where the blur doesn't apply and the wallpaper shows through sharp.
     */
    fun applyBackground() {
        val config = overlay.glassConfig(context)
        glass?.release()
        glass = null
        if (config != null) {
            val drawable = GlassDrawable(
                config.copy(liquidGlass = false, maxOpacity = 1f, textureIntensity = 0f, radiusDp = maxOf(config.radiusDp, MIN_BLUR_DP)),
                resources.displayMetrics.density,
            )
            drawable.setUseHomeBackdrop(true)
            drawable.setColor(Color.TRANSPARENT)
            glass = drawable
            background = drawable
        } else {
            background = null
        }
        Log.i(
            FoldFeedOverlay.FEED_TAG,
            "glass: ${if (config != null) "on" else "off"} (compositor=${hasCompositorBlur()} live=${isLiveWallpaper()} " +
                "capture=${LiveWallpaperCapture.canCapture(context)} screen=${FoldScreenWallpapers.screenOf(context)})",
        )
    }

    val isGlass get() = glass != null

    override fun setInsets(insets: Rect) {
        this.insets.value = Rect(insets)
    }

    private companion object {
        /** The feed's backdrop is blurred this much at least (the most the Glass & blur setting offers), so a see-through backdrop keeps text readable. */
        const val MIN_BLUR_DP = 64

        /** A release this recent belongs to the fling that asks for its velocity. */
        const val RELEASE_FRESH_MS = 200L
    }

    private val viewScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Back to the first card, instantly (the panel is still hidden when this is called). */
    fun scrollToTop() {
        viewScope.launch { runCatching { gridState.scrollToItem(0) } }
    }

    fun release() {
        released = true
        viewScope.cancel()
        glass?.release()
        glass = null
        background = null
        compose.disposeComposition()
        recomposer.cancel()
        recomposerJob.cancel()
        gestureVelocity?.recycle()
        gestureVelocity = null
    }

    // ---- Recovery ----
    //
    // An exception from the feed's UI in touch handling, measure, layout or draw is caught here,
    // logged under FoldFeed, and the overlay rebuilds the panel, instead of the launcher crashing
    // or the feed staying dead until a restart.
    private var released = false
    private var failed = false

    private fun fail(e: Throwable) {
        if (failed || released) return
        failed = true
        overlay.recoverPanel(this, e)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        try {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        } catch (e: RuntimeException) {
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
            fail(e)
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        try {
            super.onLayout(changed, left, top, right, bottom)
        } catch (e: RuntimeException) {
            fail(e)
        }
    }

    override fun dispatchDraw(canvas: android.graphics.Canvas) {
        if (failed || released) return
        try {
            super.dispatchDraw(canvas)
        } catch (e: RuntimeException) {
            fail(e)
        }
    }

    // ---- Touch ----
    //
    // Every event of every gesture is seen here first, before any child and whoever the touch
    // target is. The close swipe used to be decided in onInterceptTouchEvent, which a ViewGroup
    // only calls while a child holds the touch, and never again once a child (Compose, after it
    // consumed a movement) has disallowed intercepting: wherever the touch went down on a spot the
    // Compose content didn't claim, or Compose started a scroll first, the swipe couldn't close
    // the feed. Positions are taken in the parent's (root view's) coordinates, from this view's own
    // position, so neither its slide nor the window's raw screen coordinates can skew them.

    private enum class Gesture { NONE, UNDECIDED, STRIP, SCROLL, CLOSE }

    private var gesture = Gesture.NONE
    private var downX = 0f
    private var downY = 0f
    private var gestureVelocity: VelocityTracker? = null

    /** Scroll-direction velocity (px/s, positive = towards later cards) of the last release. */
    private var releaseVelocity = 0f
    private var releaseAt = 0L
    private var gestureLog = ""

    /**
     * The finger's velocity at the last release, measured here from every event in this view's
     * own coordinates, as a scroll velocity (positive scrolls towards later cards), or null when
     * the last release is too old to belong to the fling asking for it. Read once.
     */
    fun takeReleaseVelocity(): Float? {
        val at = releaseAt
        releaseAt = 0L
        if (at == 0L || SystemClock.uptimeMillis() - at > RELEASE_FRESH_MS) return null
        return releaseVelocity
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (failed || released) return true
        return try {
            routeTouch(ev)
        } catch (e: RuntimeException) {
            fail(e)
            true
        }
    }

    private fun routeTouch(ev: MotionEvent): Boolean {
        val px = ev.x + left + translationX
        val py = ev.y + top + translationY
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = px
                downY = py
                gesture = if (stripBounds.contains(ev.x.toInt(), ev.y.toInt())) Gesture.STRIP else Gesture.UNDECIDED
                gestureVelocity?.recycle()
                gestureVelocity = VelocityTracker.obtain()
                gestureLog = "down=(${ev.x.toInt()},${ev.y.toInt()}) raw=(${ev.rawX.toInt()},${ev.rawY.toInt()})"
            }
            MotionEvent.ACTION_MOVE -> if (gesture == Gesture.UNDECIDED) {
                val dx = px - downX
                val dy = py - downY
                // Decided once, the first time the finger leaves the slop circle: a deliberate
                // swipe towards closing (mostly horizontal) closes; anything else is a scroll
                // and never moves the panel for the rest of the gesture.
                if (dx * dx + dy * dy > touchSlop.toFloat() * touchSlop) {
                    val rtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
                    val closing = if (rtl) dx > 0 else dx < 0
                    if (closing && abs(dx) > touchSlop * 0.75f && abs(dx) > abs(dy) * 1.5f) {
                        gesture = Gesture.CLOSE
                        // The children lose this gesture: whatever they started (a press, a scroll) is cancelled.
                        val cancel = MotionEvent.obtain(ev)
                        cancel.action = MotionEvent.ACTION_CANCEL
                        super.dispatchTouchEvent(cancel)
                        cancel.recycle()
                        parent?.requestDisallowInterceptTouchEvent(true)
                        overlay.onPanelDragStart(ev, px, py)
                        return true
                    }
                    gesture = Gesture.SCROLL
                }
            }
        }
        if (gesture == Gesture.CLOSE) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_MOVE -> overlay.onPanelDrag(ev, px, py)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    overlay.onPanelDragEnd(ev, px, py)
                    Log.d(FoldFeedOverlay.FEED_TAG, "gesture close: $gestureLog")
                    gesture = Gesture.NONE
                }
            }
            return true
        }
        // Velocity in this view's own coordinates (it never moves vertically), for the fling.
        gestureVelocity?.let { tracker ->
            val copy = MotionEvent.obtain(ev)
            copy.setLocation(ev.x, ev.y)
            tracker.addMovement(copy)
            copy.recycle()
            if (ev.actionMasked == MotionEvent.ACTION_UP) {
                tracker.computeCurrentVelocity(1000, ViewConfiguration.get(context).scaledMaximumFlingVelocity.toFloat())
                // Finger moving up (negative y velocity) scrolls towards later cards.
                releaseVelocity = -tracker.yVelocity
                releaseAt = SystemClock.uptimeMillis()
            }
        }
        val handled = super.dispatchTouchEvent(ev)
        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
            if (gesture == Gesture.SCROLL) {
                Log.d(FoldFeedOverlay.FEED_TAG, "gesture scroll: $gestureLog child=$handled releaseV=${releaseVelocity.toInt()}")
            }
            gesture = Gesture.NONE
            gestureVelocity?.recycle()
            gestureVelocity = null
        }
        // The whole gesture stays here even where no child takes it, so nothing reaches the
        // home screen underneath.
        return true
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean = true // swallow, nothing reaches the home screen

}
