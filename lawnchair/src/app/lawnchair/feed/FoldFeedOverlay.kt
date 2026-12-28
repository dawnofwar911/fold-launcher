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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import app.lawnchair.LawnchairLauncher
import app.lawnchair.blur.GLASS_STYLE_LIQUID
import app.lawnchair.blur.GlassBlurConfig
import app.lawnchair.blur.canBlurLauncherSurfaces
import app.lawnchair.blur.isLauncherGlassSupported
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
    private var flingVelocity = 0f
    private var dragging = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var timerJob: Job? = null
    private var resumed = false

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

    fun setEnabled(enable: Boolean) {
        if (enabled == enable) return
        enabled = enable
        if (!enable) setProgress(0f)
        updateAttachment()
    }

    private fun updateAttachment() {
        val workspace = launcher.workspace ?: return
        val want = enabled
        if (want == attachedToLauncher) return
        attachedToLauncher = want
        launcher.setLauncherOverlay(if (want) this else null)
        if (want) ensurePanel() else removePanel()
        if (workspace.isAttachedToWindow) workspace.invalidate()
    }

    override fun onAttachedToWindow() {
        updateAttachment()
    }

    override fun onDetachedFromWindow() = Unit

    private fun ensurePanel(): FeedPanelView {
        panel?.let { return it }
        val root = launcher.rootView
        val view = FeedPanelView(launcher, this)
        view.layoutParams = InsettableFrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            .apply { ignoreInsets = true }
        view.visibility = View.INVISIBLE
        root.addView(view)
        view.setInsets(root.insets)
        panel = view
        return view
    }

    private fun removePanel() {
        panel?.let { p ->
            p.release()
            (p.parent as? ViewGroup)?.removeView(p)
        }
        panel = null
    }

    // ---- LauncherOverlayTouchProxy (workspace overscroll) ----

    override fun setOverlayCallbacks(callbacks: LauncherOverlayCallbacks?) {
        this.callbacks = callbacks
    }

    override fun onFlingVelocity(velocity: Float) {
        flingVelocity = velocity
    }

    override fun onOverlayMotionEvent(ev: MotionEvent, scrollProgress: Float) {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                animator?.cancel()
                dragging = true
                flingVelocity = 0f
                onDragStart()
            }
            MotionEvent.ACTION_MOVE -> if (dragging) setProgress(scrollProgress)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!dragging) return
                dragging = false
                val rtl = Utilities.isRtl(launcher.resources)
                val v = if (rtl) -flingVelocity else flingVelocity
                settle(open = v > flingThreshold || (progress > 0.4f && v > -flingThreshold), velocity = abs(v))
            }
        }
    }

    private fun onDragStart() {
        ensurePanel()
        repository.refreshIfStale()
    }

    // ---- Panel drag (closing by swiping left) ----

    fun onPanelDragStart() {
        animator?.cancel()
        dragging = true
    }

    fun onPanelDrag(newProgress: Float) {
        if (dragging) setProgress(newProgress)
    }

    fun onPanelDragEnd(velocityLeft: Float) {
        dragging = false
        settle(open = !(velocityLeft > flingThreshold || (progress < 0.6f && velocityLeft > -flingThreshold)), velocity = abs(velocityLeft))
    }

    // ---- Progress ----

    private fun setProgress(value: Float) {
        val p = value.coerceIn(0f, 1f)
        val wasOpen = progress >= 1f
        progress = p
        val view = panel
        if (view != null) {
            val width = view.width.takeIf { it > 0 } ?: launcher.rootView.width
            val rtl = Utilities.isRtl(launcher.resources)
            view.translationX = (if (rtl) 1f else -1f) * width * (1f - p)
            view.visibility = if (p > 0f) View.VISIBLE else View.INVISIBLE
            view.feedProgress.value = p
        }
        callbacks?.onOverlayScrollChanged(p)
        updateSystemBars(p)
        if (p >= 1f && !wasOpen) onOpened()
        if (p <= 0f && wasOpen) onClosed()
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
        repository.refreshIfStale()
        startTimer()
    }

    private fun onClosed() {
        timerJob?.cancel()
        panel?.scrollToTopLater()
    }

    private fun updateSystemBars(p: Float) {
        val controller = launcher.systemUiController ?: return
        if (p > 0.5f) {
            controller.updateUiState(SystemUiController.UI_STATE_WIDGET_BOTTOM_SHEET, !panelIsDark)
        } else {
            controller.updateUiState(SystemUiController.UI_STATE_WIDGET_BOTTOM_SHEET, 0)
        }
    }

    // ---- LauncherOverlayManager ----

    override fun openOverlay() {
        if (!attachedToLauncher) return
        ensurePanel()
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

    override fun onActivityResumed() {
        resumed = true
        openedItem?.let { item ->
            FeedLearning.dwell(store, item, SystemClock.elapsedRealtime() - openedAt)
            openedItem = null
        }
        if (isOpen) {
            updateSystemBars(progress)
            repository.refreshIfStale()
            startTimer()
        }
    }

    override fun onActivityPaused() {
        resumed = false
        timerJob?.cancel()
    }

    override fun onActivityDestroyed() {
        timerJob?.cancel()
        animator?.cancel()
        removePanel()
        scope.cancel()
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
                        p.translationX = -backEvent.progress * 48 * density
                    }
                }
            }

            override fun onBackCancelled() {
                backGesture = false
                guarded { panel?.let { if (progress >= 1f) it.translationX = 0f } }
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
        if (!isLauncherGlassSupported || !prefs.glassBlurEnabled.get() || !canBlurLauncherSurfaces()) return null
        return GlassBlurConfig(
            radiusDp = prefs.glassBlurRadius.get(),
            maxOpacity = prefs.glassMaxOpacity.get() / 100f,
            liquidGlass = prefs.glassBlurStyle.get() == GLASS_STYLE_LIQUID,
            textureIntensity = if (prefs.glassTextureEnabled.get()) prefs.glassTextureIntensity.get() / 100f else 0f,
        )
    }

    companion object {
        private const val TAG = "FoldFeedOverlay"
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
    val feedProgress = mutableStateOf(0f)
    val scrollToTopRequest = mutableStateOf(0)

    /** Area (in this view's coordinates) where horizontal swipes belong to the pill row. */
    val stripBounds = Rect()

    private var glass: GlassDrawable? = null
    private val compose = ComposeView(context)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var horizontal = false
    private var undecided = false
    private var velocityTracker: VelocityTracker? = null

    init {
        isClickable = true
        clipChildren = false
        applyBackground()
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
    }

    val isGlass get() = glass != null

    override fun setInsets(insets: Rect) {
        this.insets.value = Rect(insets)
    }

    private companion object {
        /** The feed's backdrop is blurred at least this much, whatever the glass setting. */
        const val MIN_BLUR_DP = 48
    }

    fun scrollToTopLater() {
        scrollToTopRequest.value++
    }

    fun release() {
        glass?.release()
        glass = null
        background = null
        compose.disposeComposition()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                horizontal = false
                undecided = !stripBounds.contains(ev.x.toInt(), ev.y.toInt())
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().also { it.addMovement(ev) }
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(ev)
                if (undecided) {
                    val dx = ev.x - downX
                    val dy = ev.y - downY
                    val rtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
                    val closing = if (rtl) dx > touchSlop else dx < -touchSlop
                    if (closing && abs(dx) > abs(dy) * 1.5f) {
                        undecided = false
                        horizontal = true
                        downX = ev.x
                        overlay.onPanelDragStart()
                        parent?.requestDisallowInterceptTouchEvent(true)
                        return true
                    } else if (abs(dy) > touchSlop) {
                        undecided = false
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                velocityTracker?.recycle()
                velocityTracker = null
            }
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!horizontal) return true // swallow, so nothing reaches the home screen underneath
        velocityTracker?.addMovement(ev)
        val rtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
        val w = width.coerceAtLeast(1).toFloat()
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - downX
                overlay.onPanelDrag(1f + (if (rtl) -dx else dx) / w)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val tracker = velocityTracker
                tracker?.computeCurrentVelocity(1000)
                val vx = tracker?.xVelocity ?: 0f
                overlay.onPanelDragEnd(if (rtl) vx else -vx)
                horizontal = false
                velocityTracker?.recycle()
                velocityTracker = null
            }
        }
        return true
    }
}
