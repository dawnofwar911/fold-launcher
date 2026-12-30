package app.lawnchair.foldmotion

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlendMode
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.Display
import android.view.FrameMetrics
import android.view.View
import android.view.ViewTreeObserver
import android.view.Window
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import app.lawnchair.LawnchairApp
import app.lawnchair.LawnchairLauncher
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.theme.blur.GlassDrawable
import app.lawnchair.theme.blur.HomeBackdrop
import app.lawnchair.util.getFolderAnimDuration
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.CellLayout
import com.android.launcher3.Launcher
import com.android.launcher3.LauncherState
import com.android.launcher3.Reorderable
import com.android.launcher3.ShortcutAndWidgetContainer
import com.android.launcher3.folder.FolderIcon
import com.android.launcher3.util.MultiTranslateDelegate
import com.android.launcher3.widget.NavigableAppWidgetHostView
import com.android.launcher3.statemanager.StateManager
import java.lang.ref.WeakReference

/**
 * Origami "Fold animations" (Settings > Look > Motion, on by default).
 *
 * 1. Unfold animation ("Unfold animation": [UnfoldStyle]; Paper unfold by default): when the inner
 *    screen comes on after the cover, home's two halves spring flat from a valley fold with real
 *    perspective, a soft crease shadow sweeps off, a paper sheen travels outward and the icons
 *    cascade from the hinge (PaperUnfold, 750 ms, curves in [FoldMotionTimeline]). With
 *    animations removed (animator scale 0) a lighter variant plays only the sheen, no movement.
 * 2. Folders open like a sheet unfolding from its crease ([decorateFolder]); closing reverses it.
 *
 * Stability rules (Alex uses the launcher daily):
 * - Nothing here hides home. No launcher view's alpha or visibility is touched; the shading is
 *   drawn in the root view's overlay (no layout, no touches), and the only changes are transforms
 *   (rotationY, pivots, camera distance, translation, scale). At the end each one it wrote is set
 *   to the value Launcher's own state gives (rotationY 0, the item's translate-delegate sum and
 *   own scale), never a stale start value; a relayout mid-run snaps to rest; and a rest check
 *   (end and +500 ms) logs any view or property still not at rest.
 * - Any touch down or launcher state change snaps everything to rest in the same frame, so a tap
 *   never lands on a moved target; so does a bind (it can add or replace views mid-animation).
 * - It never runs while a per-screen rebuild has home hidden ([ScreenScope.isHiddenForRebuild]),
 *   nor outside the normal home state, with a folder or popup open, or when the switch is off.
 * - Everything is restored on end, on cancel, on pause, and by a hard timeout, and every entry
 *   point is wrapped so an error only skips the animation.
 */
object FoldMotion {

    private const val TAG = "FoldMotion"

    /**
     * How long after the screens swap an unfold may still be shown. On the Fold the glass blur
     * recreates the launcher on unfold, and the new Activity's first bind can take well over a
     * second, so the window covers recreate + bind + first drawn frame.
     */
    private const val UNFOLD_WINDOW_MS = 4000L

    /**
     * How long after home's first drawn frame on the inner screen the reveal starts. On the Fold8
     * the inner panel is still in One UI's own screen-on transition for a moment after the
     * window is resized and drawn (14:40 log: OPENED 17.324, resized 17.365, first frame ~17.48),
     * so a start right on that frame spent the tilt where it couldn't be seen.
     */
    private const val DISPLAY_SETTLE_MS = 140L

    /** If the armed frame never draws, check again after this long. */
    private const val DRAW_WAIT_MS = 400L

    /**
     * How long a new launcher Activity is given to finish its first bind (which replaces the
     * workspace pages) before the reveal goes ahead on a real drawn frame alone. A recreate can
     * reuse the bound model without a fresh bind.
     */
    private const val BIND_WAIT_MS = 1500L
    private const val RETRY_MS = 32L

    /**
     * How long the reveal waits for the glass blur's new copy for the inner screen (rendered on a
     * background thread after the window changes size) before it goes ahead anyway. While it
     * runs it holds the glass, so a copy that lands meanwhile is applied after the last frame.
     */
    private const val GLASS_SETTLE_MAX_MS = 900L

    /** The second rest check, after the end's layout pass and the held glass have landed. */
    private const val REST_RECHECK_MS = 500L

    /** Restores everything even if the animator never ends (e.g. the window went away). */
    private const val HARD_TIMEOUT_MS = 1800L

    /** The folder sheet's camera distance (dp). */
    private const val CAMERA_DISTANCE_DP = 10000f

    /** The unfold's camera distance (× density, as the concept: 9000 × density). */
    private const val UNFOLD_CAMERA_DP = 9000f

    /** System › Advanced › Slow unfold animation (5×): how much slower it plays (debug). */
    private const val SLOW_FACTOR = 5L

    /** Progress at which the seam (the halves' inner edges at the hinge) is logged. */
    private val SEAM_SAMPLES = floatArrayOf(0f, 0.15f, 0.3f, 0.5f, 0.75f, 0.95f)

    /**
     * Progress at which the held glass is re-recorded once (see [HomeBackdrop.refreshHeld]):
     * glass slices are recorded with the view's window matrix when drawn, and the hold kept the
     * start pose's slice all the way, so at the end every glass surface jumped to its true one.
     * Re-recorded mid-run (while moving) and again once the motion is within a hair of rest, the
     * end changes nothing that can be seen.
     */
    private val GLASS_REFRESH_AT = floatArrayOf(0.55f, 0.90f)

    /** How much longer than the run the glass hold may last before it lets go by itself. */
    private const val HOLD_MARGIN_MS = 1250L

    /** 5 with the debug option on, else 1. */
    private fun slowFactor(context: Context): Long = try {
        if (PreferenceManager.getInstance(context).foldSlowUnfold.get()) SLOW_FACTOR else 1L
    } catch (t: Throwable) {
        1L
    }

    private val handler = Handler(Looper.getMainLooper())
    private val trigger = UnfoldTrigger(UNFOLD_WINDOW_MS)
    private var appContext: Context? = null
    private var displayListenerRegistered = false
    private var pendingLauncher: WeakReference<Launcher>? = null
    private var running: Running? = null

    /** The launcher Activity whose bind last completed (a recreated Activity is not bound yet). */
    private var boundLauncher: WeakReference<Launcher>? = null
    private var seenLauncher: WeakReference<Launcher>? = null
    private var seenAt = 0L

    /** Ready and waiting for one real drawn frame before the reveal starts. */
    private var armed: Armed? = null

    /** When the reveal started waiting for the glass blur to settle (0 = not waiting). */
    private var glassWaitSince = 0L

    /** The last reason the reveal was held back (logged once per change, per unfold). */
    private var lastWait: String? = null

    private val retry: Runnable = Runnable { tryPlay() }

    /** The switch, and the system's animation setting (scale 0 / remove animations). */
    @JvmStatic
    fun isEnabled(context: Context): Boolean = try {
        ValueAnimator.areAnimatorsEnabled() &&
            PreferenceManager.getInstance(context).foldAnimations.get()
    } catch (t: Throwable) {
        false
    }

    /** The chosen unfold animation (Settings > Look > Motion > Unfold animation). */
    @JvmStatic
    fun unfoldStyle(context: Context): UnfoldStyle = try {
        UnfoldStyle.fromId(PreferenceManager.getInstance(context).foldUnfoldAnimation.get())
    } catch (t: Throwable) {
        UnfoldStyle.DEFAULT
    }

    // ---- Unfold reveal: signals from the launcher ----

    /** A touch went down on home: a running unfold snaps to rest at once. */
    @JvmStatic
    fun onTouchDown() {
        running?.let { r -> runCatching { r.finish("touch") } }
    }

    /** The launcher's device profile changed (Launcher.updateDeviceProfile). */
    @JvmStatic
    fun onDeviceProfile(launcher: Launcher) {
        safely("profile") {
            // A new device profile relays home out: a running reveal snaps to rest first
            running?.let { if (it.launcher.get() === launcher) it.finish("profile") }
            init(launcher)
            noteScreen(launcher, launcher.deviceProfile?.deviceProperties?.isTablet)
            schedule(launcher)
        }
    }

    /** The launcher finished binding (a fold can rebind the workspace). */
    @JvmStatic
    fun onLauncherBound(launcher: Launcher) {
        safely("bound") {
            boundLauncher = WeakReference(launcher)
            // A bind can replace the views being moved: put them back first
            running?.let { if (it.launcher.get() === launcher) it.finish("bind") }
            schedule(launcher)
        }
    }

    @JvmStatic
    fun onLauncherResumed(launcher: Launcher) {
        safely("resumed") {
            init(launcher)
            noteScreen(launcher, null)
            schedule(launcher)
        }
    }

    /** Leaving home stops a running reveal and puts everything back at once. */
    @JvmStatic
    fun onLauncherPaused(launcher: Launcher) {
        safely("paused") {
            running?.let { if (it.launcher.get() === launcher) it.finish("paused") }
            armed?.let { if (it.launcher.get() === launcher) disarm() }
        }
    }

    private fun init(launcher: Launcher) {
        if (appContext == null) appContext = launcher.applicationContext
        val app = appContext ?: return
        if (displayListenerRegistered) return
        runCatching {
            val dm = app.getSystemService(DisplayManager::class.java) ?: return
            dm.registerDisplayListener(object : DisplayManager.DisplayListener {
                override fun onDisplayAdded(displayId: Int) = Unit
                override fun onDisplayRemoved(displayId: Int) = Unit
                override fun onDisplayChanged(displayId: Int) {
                    if (displayId != Display.DEFAULT_DISPLAY) return
                    safely("display") {
                        noteScreen(app, null)
                        pickLauncher()?.let { schedule(it) }
                    }
                }
            }, handler)
            displayListenerRegistered = true
        }.onFailure { Log.w(TAG, "display listener failed", it) }
    }

    /** Which screen is in front now (from the display, else the profile). */
    private fun noteScreen(context: Context, profileIsTablet: Boolean?) {
        val physical = ScreenScope.physicalScreen(context)
        val screen = when {
            physical != null -> if (physical == ScreenScope.Screen.INNER) UnfoldTrigger.Screen.INNER else UnfoldTrigger.Screen.COVER
            profileIsTablet != null -> if (profileIsTablet) UnfoldTrigger.Screen.INNER else UnfoldTrigger.Screen.COVER
            else -> return
        }
        if (screen == UnfoldTrigger.Screen.COVER) {
            running?.finish("folded")
            disarm()
        }
        if (trigger.onScreen(screen, SystemClock.uptimeMillis())) {
            lastWait = null
            glassWaitSince = 0L
            Log.d(TAG, "unfold seen")
        }
    }

    private fun schedule(launcher: Launcher) {
        if (!trigger.isDue(SystemClock.uptimeMillis())) return
        pendingLauncher = WeakReference(launcher)
        handler.removeCallbacks(retry)
        handler.post(retry)
    }

    /**
     * Plays the reveal once home is really there on the inner screen and drawing; retries until
     * then. Each reason it waits (or gives up) is logged once.
     */
    private fun tryPlay() {
        safely("play") {
            val now = SystemClock.uptimeMillis()
            if (!trigger.isDue(now)) {
                if (trigger.consume(now).not() && lastWait != null) {
                    Log.d(TAG, "unfold skipped: window passed (${UNFOLD_WINDOW_MS} ms) while waiting: $lastWait")
                    lastWait = null
                }
                disarm()
                return@safely
            }
            // Re-picked on every retry: the launcher showing home now, not a stale or stopped one
            val launcher = pickLauncher()
            if (launcher == null || launcher.isDestroyed || launcher.isFinishing) {
                waitFor("no live launcher (recreating)")
                return@safely
            }
            val reduced = !ValueAnimator.areAnimatorsEnabled()
            val switchOn = try {
                PreferenceManager.getInstance(launcher).foldAnimations.get()
            } catch (t: Throwable) {
                false
            }
            if (!switchOn) {
                skip("Fold animations switch is off")
                return@safely
            }
            if (unfoldStyle(launcher) == UnfoldStyle.OFF) {
                skip("Unfold animation is Off")
                return@safely
            }
            val notReady = notReadyReason(launcher)
            if (notReady != null) {
                // The frame that starts it must come after everything settled: arm again later
                disarm()
                waitFor(notReady)
                return@safely
            }
            // Ready: start on the frame after the next one that really draws, so the reveal is
            // never spent on frames held back (initial-bind pre-draw hold, recreate, jank).
            val a = armed
            if (a == null || a.launcher.get() !== launcher) {
                disarm()
                Log.d(TAG, "unfold ready; starts on the next drawn frame")
                armed = Armed(launcher)
                return@safely
            }
            if (!a.drawn) {
                if (now - a.since > DRAW_WAIT_MS) {
                    waitFor("no frame drawn yet")
                    disarm()
                    armed = Armed(launcher)
                } else {
                    handler.removeCallbacks(retry)
                    handler.postDelayed(retry, DRAW_WAIT_MS)
                }
                return@safely
            }
            val settledFor = now - a.drawnAt
            if (settledFor < DISPLAY_SETTLE_MS) {
                // Drawn: give the panel's own screen-on transition time to finish
                handler.removeCallbacks(retry)
                handler.postDelayed(retry, DISPLAY_SETTLE_MS - settledFor)
                return@safely
            }
            disarm()
            if (!trigger.consume(now)) return@safely
            lastWait = null
            glassWaitSince = 0L
            running?.finish("restart")
            // Reduced motion (animator scale 0 / remove animations): the sheen only, no movement
            running = if (reduced) ReducedSheen.start(launcher) else PaperUnfold.start(launcher)
        }
    }

    private fun waitFor(reason: String) {
        if (reason != lastWait) {
            Log.d(TAG, "unfold waiting: $reason")
            lastWait = reason
        }
        handler.removeCallbacks(retry)
        handler.postDelayed(retry, RETRY_MS)
    }

    private fun skip(reason: String) {
        Log.d(TAG, "unfold skipped: $reason")
        lastWait = null
        trigger.cancel()
        disarm()
    }

    private fun disarm() {
        armed?.release()
        armed = null
    }

    /** Waits for one real draw of the launcher's root, then asks [tryPlay] again. */
    private class Armed(launcher: Launcher) {
        val launcher = WeakReference(launcher)
        val since = SystemClock.uptimeMillis()
        var drawn = false
            private set

        /** When the first frame after arming drew (uptime ms). */
        var drawnAt = 0L
            private set
        private val root: View? = launcher.rootView
        private val listener = ViewTreeObserver.OnDrawListener {
            if (!drawn) {
                drawn = true
                drawnAt = SystemClock.uptimeMillis()
                // Listeners can't be removed inside onDraw; the next frame starts the reveal.
                handler.post { release() }
                handler.removeCallbacks(retry)
                handler.post(retry)
            }
        }

        init {
            runCatching {
                root?.viewTreeObserver?.addOnDrawListener(listener)
                root?.invalidate()
            }
            handler.removeCallbacks(retry)
            handler.postDelayed(retry, DRAW_WAIT_MS)
        }

        fun release() {
            runCatching { root?.viewTreeObserver?.removeOnDrawListener(listener) }
        }
    }

    /** What [launcher] looks like now, for [UnfoldHome]. */
    private fun homeState(launcher: Launcher): UnfoldHome.State {
        val windowVisible = runCatching {
            val decor = launcher.window?.decorView
            decor != null && decor.isAttachedToWindow && decor.windowVisibility == View.VISIBLE
        }.getOrDefault(false)
        return UnfoldHome.State(
            started = launcher.isStarted,
            resumed = launcher.hasBeenResumed(),
            windowFocused = runCatching { launcher.hasWindowFocus() }.getOrDefault(false),
            windowVisible = windowVisible,
            destroyed = launcher.isDestroyed,
            finishing = launcher.isFinishing,
        )
    }

    /** The live launcher showing home now (see [UnfoldHome.pick]); more than one can be alive. */
    private fun pickLauncher(): Launcher? {
        val signalled = pendingLauncher?.get()
        val all = LinkedHashSet<Launcher>()
        runCatching { all.addAll(LawnchairApp.launchers) }
        (LawnchairLauncher.instance as? Launcher)?.let { all.add(it) }
        signalled?.let { all.add(it) }
        return UnfoldHome.pick(all.map { it to homeState(it) }, signalled)
    }

    /** Why the launcher can't show the reveal yet, or null when it can. */
    private fun notReadyReason(launcher: Launcher): String? {
        if (launcher.isChangingConfigurations) return "launcher is being recreated"
        if (ScreenScope.isHiddenForRebuild()) return "home hidden for a per-screen rebuild"
        if (boundLauncher?.get() !== launcher) {
            val now = SystemClock.uptimeMillis()
            if (seenLauncher?.get() !== launcher) {
                seenLauncher = WeakReference(launcher)
                seenAt = now
            }
            if (now - seenAt < BIND_WAIT_MS) return "waiting for this launcher's first bind"
        }
        // Resumed, or started with its window focused / visible: with per-screen settings applied
        // live the launcher stays resumed across the unfold and no onResume comes
        if (!UnfoldHome.isShowingHome(homeState(launcher))) return "launcher not showing home (not started / no window)"
        if (!launcher.isInState(LauncherState.NORMAL)) return "not on the home state"
        if (AbstractFloatingView.getTopOpenView(launcher) != null) return "a folder or popup is open"
        val root = launcher.rootView ?: return "no root view"
        if (!root.isAttachedToWindow || root.width <= 0 || root.height <= 0) return "overlay not attached / root not laid out"
        val density = root.resources.displayMetrics.density
        if (minOf(root.width, root.height) / density < 600f) return "not laid out for the inner screen yet"
        val displayState = runCatching { root.display?.state }.getOrNull()
        if (displayState != null && displayState != Display.STATE_ON) return "inner display not fully on (state $displayState)"
        val ws = launcher.workspace ?: return "no workspace"
        if (ws.childCount <= 0 || ws.width <= 0) return "workspace empty"
        // Last: the glass blur rendering its copy for the new screen (its redraw of every glass
        // surface and the texture upload would land mid-animation)
        val settling = runCatching { HomeBackdrop.current()?.isSettling == true }.getOrDefault(false)
        if (settling) {
            val now = SystemClock.uptimeMillis()
            if (glassWaitSince == 0L) glassWaitSince = now
            if (now - glassWaitSince < GLASS_SETTLE_MAX_MS) return "glass blur still rendering for this screen"
            if (lastWait != GLASS_LATE) {
                Log.d(TAG, "unfold going ahead: glass blur still rendering after $GLASS_SETTLE_MAX_MS ms (held until the end)")
                lastWait = GLASS_LATE
            }
        }
        return null
    }

    private const val GLASS_LATE = "glass late"

    /** A running unfold; [finish] puts every view back exactly as it found it (idempotent). */
    private abstract class Running(val launcher: WeakReference<Launcher>) {
        abstract fun finish(reason: String)
    }

    /**
     * A view the unfold moves: what it was at the start, which properties the unfold writes, and
     * how it is put back. At the end every property it wrote is set to the value Launcher's own
     * state gives now ([LauncherRest]: the item's translate delegate and reorder/fit/DIY scale),
     * not to a value saved at the start, which can be stale (an animation of Launcher's still
     * running when it was taken, or a relayout since). A property it never wrote is left alone.
     */
    private class Saved(val view: View) {
        private val pivotX = view.pivotX
        private val pivotY = view.pivotY

        /** The pivot it rests with (what a moved pivot's scale shift is measured from). */
        val startPivotX: Float get() = pivotX
        val startPivotY: Float get() = pivotY
        private val camera = view.cameraDistance
        private val translationX = view.translationX
        private val translationY = view.translationY
        private val scaleX = view.scaleX
        private val scaleY = view.scaleY
        private val pivotSet = Build.VERSION.SDK_INT < Build.VERSION_CODES.P || view.isPivotSet
        private val layerType = view.layerType

        /**
         * Launcher's own translation for the item at the start: the base the cascade moves from
         * (worked out once, so a frame allocates nothing).
         */
        val baseTranslationX = LauncherRest.translationX(view, translationX)
        val baseTranslationY = LauncherRest.translationY(view, translationY)

        /** Launcher's own scale for the item at the start (a widget's fit, a DIY folder's size). */
        val baseScaleX = LauncherRest.scaleX(view, scaleX)
        val baseScaleY = LauncherRest.scaleY(view, scaleY)

        /** The pose at the start, and the rest Launcher's state gave then (for the start check). */
        val startPose: UnfoldPose = LauncherRest.pose(view, layered = false, highRate = false)
        val startRest: UnfoldPose = UnfoldPose(
            rotation = view.rotation,
            rotationX = view.rotationX,
            rotationY = 0f,
            scaleX = baseScaleX,
            scaleY = baseScaleY,
            translationX = baseTranslationX,
            translationY = baseTranslationY,
        )

        /** Properties the unfold writes on this view (only these are reset at the end). */
        var writesRotation = false
        var writesTranslation = false
        var writesScale = false
        var writesPivot = false

        /** Whether the unfold gave this view a hardware layer (taken off again in [restore]). */
        var layered = false
            private set

        /** Whether the unfold ever gave it one (a layer still on after the end is reported). */
        private var gaveLayer = false

        /**
         * Renders the view once into a GPU texture for the animation, so each frame only moves
         * that texture (rotation, translation and scale are layer properties and don't redraw
         * it). Only for a view with no layer of its own.
         */
        fun useHardwareLayer(): Boolean {
            if (layered || layerType != View.LAYER_TYPE_NONE) return false
            return runCatching {
                view.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                layered = true
                gaveLayer = true
                true
            }.getOrDefault(false)
        }

        /** Where this view should be at rest now (rotationY 0, Launcher's scale and translation). */
        fun rest(): UnfoldPose = UnfoldPose(
            rotation = view.rotation,
            rotationX = view.rotationX,
            rotationY = if (writesRotation) 0f else view.rotationY,
            scaleX = if (writesScale) LauncherRest.scaleX(view, scaleX) else view.scaleX,
            scaleY = if (writesScale) LauncherRest.scaleY(view, scaleY) else view.scaleY,
            translationX = if (writesTranslation) LauncherRest.translationX(view, translationX) else view.translationX,
            translationY = if (writesTranslation) LauncherRest.translationY(view, translationY) else view.translationY,
        )

        fun pose(highRate: Boolean): UnfoldPose = LauncherRest.pose(view, gaveLayer, highRate)

        /** Puts the view at its true rest (idempotent). */
        fun restore() {
            if (writesRotation) runCatching { view.rotationY = 0f }
            if (writesScale) runCatching { LauncherRest.applyScale(view, scaleX, scaleY) }
            if (writesTranslation) runCatching { LauncherRest.applyTranslation(view, translationX, translationY) }
            if (writesPivot) {
                runCatching {
                    view.cameraDistance = camera
                    if (pivotSet) {
                        view.pivotX = pivotX
                        view.pivotY = pivotY
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        view.resetPivot()
                    }
                }
            }
            if (layered) {
                layered = false
                runCatching { view.setLayerType(View.LAYER_TYPE_NONE, null) }
            }
        }
    }

    /**
     * The transform Launcher's own state gives an item: its translation is the sum of its
     * [MultiTranslateDelegate] parts and its scale the reorder bounce scale times the item's own
     * fit / DIY size. Anything else (the Glance container, a sticker) keeps the value it had
     * when the run started, which Launcher doesn't own.
     */
    private object LauncherRest {
        private fun parts(d: MultiTranslateDelegate, x: Boolean): FloatArray {
            val out = FloatArray(MultiTranslateDelegate.COUNT) { Float.NaN }
            for (i in 0 until MultiTranslateDelegate.COUNT) {
                out[i] = try {
                    (if (x) d.getTranslationX(i) else d.getTranslationY(i)).value
                } catch (t: Throwable) {
                    Float.NaN // a delegate with fewer parts
                }
            }
            return out
        }

        fun translationX(v: View, fallback: Float): Float = (v as? Reorderable)?.translateDelegate
            ?.let { UnfoldRest.translationRest(parts(it, true)) } ?: fallback

        fun translationY(v: View, fallback: Float): Float = (v as? Reorderable)?.translateDelegate
            ?.let { UnfoldRest.translationRest(parts(it, false)) } ?: fallback

        private fun ownScale(v: View): Float? = when (v) {
            is FolderIcon -> v.reorderBounceScale * v.foldScale
            is NavigableAppWidgetHostView -> v.scaleToFit * v.reorderBounceScale
            is Reorderable -> v.reorderBounceScale
            else -> null
        }

        fun scaleX(v: View, fallback: Float): Float = ownScale(v) ?: fallback
        fun scaleY(v: View, fallback: Float): Float = ownScale(v) ?: fallback

        /** Re-applies the item's own scale through its setter (so its composition is kept). */
        fun applyScale(v: View, fallbackX: Float, fallbackY: Float) {
            if (v is Reorderable) {
                v.setReorderBounceScale(v.reorderBounceScale)
            } else {
                v.scaleX = fallbackX
                v.scaleY = fallbackY
            }
        }

        /** Re-applies the delegate's sum to the view (the unfold wrote the view directly). */
        fun applyTranslation(v: View, fallbackX: Float, fallbackY: Float) {
            val d = (v as? Reorderable)?.translateDelegate
            if (d != null) {
                d.getTranslationX(0).let { it.setValue(it.value) }
                d.getTranslationY(0).let { it.setValue(it.value) }
            } else {
                v.translationX = fallbackX
                v.translationY = fallbackY
            }
        }

        fun pose(v: View, layered: Boolean, highRate: Boolean) = UnfoldPose(
            rotation = v.rotation,
            rotationX = v.rotationX,
            rotationY = v.rotationY,
            scaleX = v.scaleX,
            scaleY = v.scaleY,
            translationX = v.translationX,
            translationY = v.translationY,
            hardwareLayer = layered && v.layerType == View.LAYER_TYPE_HARDWARE,
            highFrameRate = highRate,
        )

        /** "Kind[index] Class@id" for a rest-check line. */
        fun name(v: View, label: String): String {
            val id = runCatching {
                if (v.id != View.NO_ID) v.resources.getResourceEntryName(v.id) else null
            }.getOrNull() ?: Integer.toHexString(System.identityHashCode(v))
            return "$label ${v.javaClass.simpleName}@$id"
        }
    }

    /**
     * One moving piece of home: a whole page (two panels), an item on a page, the Glance or a
     * dock icon, with how it moves.
     */
    private class Piece(
        val saved: Saved,
        /** Fold sign: rotationY = sign × angle (0 = it does not fold). */
        val foldSign: Float,
        val kind: Kind,
        /** Columns from the hinge (icons), or 0..1 distance from the hinge (dock). */
        val ring: Float,
        val row: Int,
        /** +1 moves right toward the hinge, -1 left. */
        val towardHinge: Float,
        /** The view's parent's top-left in root coordinates at rest (for the seam log). */
        val parentX: Float = 0f,
        val parentY: Float = 0f,
    ) {
        /**
         * How far the unfold moved the pivot from the one the view rests with: the pivot sits on
         * the shared hinge point so home folds as one sheet, but a scale about that far pivot
         * would also move the view, so apply() takes that shift, (1 - total scale) × this, back
         * out. With the item's own scale (a fitted widget, a DIY folder) not 1 the shift is not
         * 0 even at rest, so it is taken out at rest too, and restoring the pivot at the end moves
         * nothing.
         */
        val pivotDx = saved.view.pivotX - saved.startPivotX
        val pivotDy = saved.view.pivotY - saved.startPivotY

        /**
         * A page's inner edge (its local x: the right edge of the left page, 0 on the right), held
         * where it rests while the page turns about the shared hinge point (see [holdInnerEdge]).
         */
        var innerLocalX = Float.NaN

        /** The x offset the unfold has added to a page's own translationX (taken off again at the end). */
        var edgeOffsetX = 0f

        /**
         * The cascade's pull toward the hinge at the start (px, ≥ 0), capped so the item never
         * reaches the hinge line (see [UnfoldHinge.maxPullPx]).
         */
        var pullPx = 0f

        /** The half it belongs to (an item, a dock icon); null: not checked against the hinge (a page). */
        var side: UnfoldHinge.Side? = null

        /** How far its animated bounds went over the hinge (px) and at what progress (logged). */
        var worstOverPx = 0f
        var worstOverT = 0f

        /** Distance from the shared pivot to the view's farthest point (px), for the landing log. */
        val reach: Float = maxOf(kotlin.math.abs(saved.view.pivotX), kotlin.math.abs(saved.view.pivotX - saved.view.width))
        val reachY: Float = maxOf(kotlin.math.abs(saved.view.pivotY), kotlin.math.abs(saved.view.pivotY - saved.view.height))

        init {
            // What apply() writes, so finish() resets exactly those (pivots: see start())
            when (kind) {
                Kind.PAGE -> {
                    saved.writesRotation = true
                    saved.writesPivot = true
                }
                Kind.ICON, Kind.GLANCE -> {
                    if (foldSign != 0f) saved.writesRotation = true
                    saved.writesTranslation = true
                    saved.writesScale = true
                }
                Kind.DOCK -> {
                    if (foldSign != 0f) saved.writesRotation = true
                    saved.writesTranslation = true
                    saved.writesScale = true
                }
                Kind.STILL -> Unit
            }
        }

        val label: String get() = kind.name.lowercase()

        enum class Kind { PAGE, ICON, GLANCE, DOCK, STILL }
    }

    /**
     * A view's clipping, lifted while the unfold runs and put back at the end. The halves are
     * clipped surfaces whose inner edges sit on the hinge (each page's item container clips to its
     * padding and outline, the workspace clips each page to its bounds), so anything that moved
     * over the hinge mid-run was sliced there. [keepChildClip]: the item container keeps clipping
     * each item to the item's own bounds (as at rest), only the clip to the container goes.
     */
    private class ClipLift(private val view: android.view.ViewGroup, private val label: String, private val keepChildClip: Boolean) {
        private val children = view.clipChildren
        private val padding = view.clipToPadding
        private val outline = view.clipToOutline
        private var lifted = ""

        fun lift() {
            val what = ArrayList<String>(3)
            runCatching {
                if (!keepChildClip && children) {
                    view.clipChildren = false
                    what += "children"
                }
                if (padding) {
                    view.clipToPadding = false
                    what += "padding"
                }
                if (outline) {
                    view.clipToOutline = false
                    what += "outline"
                }
            }
            lifted = what.joinToString("+")
        }

        fun restore() {
            runCatching {
                if (view.clipChildren != children) view.clipChildren = children
                if (view.clipToPadding != padding) view.clipToPadding = padding
                if (view.clipToOutline != outline) view.clipToOutline = outline
            }
        }

        fun describe(): String? = if (lifted.isEmpty()) null else "$label ($lifted)"
    }

    /** The hinge line in root x, and what start() found and changed about it (for the hinge log). */
    private class HingeSetup(
        val hingeX: Float,
        val acrossAtRest: List<String>,
        val byCentre: List<String>,
        val capped: List<String>,
        val clips: List<ClipLift>,
    )

    /**
     * Paper unfold ([UnfoldStyle.PAPER]). Two panels: each visible CellLayout rotates about the
     * hinge (left pivot at its right edge, right pivot at its left edge). One wide page: each item
     * on it gets its own rotation with its pivot on the shared hinge line and page centre, so the
     * page projects as one sheet folding about the hinge; an item across the hinge stays flat.
     * Nothing is ever sliced at the hinge ([UnfoldHinge]): each item belongs wholly to one half,
     * its cascade pull toward the hinge is capped so it never reaches the line, the halves'
     * clips (workspace → page, item container padding/outline) are lifted while it runs, and every
     * frame checks each item's animated bounds against the hinge ("unfold hinge: ..." log line).
     * The fold sign is worked out with the same camera maths the RenderNode uses, so the outer
     * edges always come toward the viewer (a valley fold) whatever the platform's sign.
     *
     * Smoothness (120 Hz on the Fold's inner screen):
     * - Every moving item (icon, folder, widget, Glance, dock icon) is drawn once into its own
     *   hardware layer for the animation (750 ms), so a frame is only textures being moved:
     *   nothing is redrawn, widgets don't re-render, glass paths and their blur masks aren't
     *   re-rasterised. Layers come off in [finish]. One wide page can't be split into two
     *   rotating views without hiding the page itself, so its items fold one by one about the
     *   shared hinge, each as a layer, which costs the same as two halves.
     * - The layers are built in a frame of their own, at the start pose, before the clock starts.
     * - Glass ([HomeBackdrop]) is held while it runs: no redraw of the glass surfaces that move,
     *   a live-wallpaper stream paused, and a new blurred copy that finishes meanwhile is applied
     *   after the last frame. The reveal also waits (up to [GLASS_SETTLE_MAX_MS]) for a copy
     *   still rendering for the new screen before it starts.
     * - A view with compositor blur regions inside keeps no layer (the regions follow the view's
     *   own position, which a layer would hide from them).
     * - It asks for the high refresh rate (Android 15+) while it runs, and logs its frame timing.
     */
    private class PaperUnfold(
        launcher: WeakReference<Launcher>,
        private val root: View,
        private val pieces: List<Piece>,
        private val density: Float,
        private val drawable: UnfoldShadeDrawable,
        private val stateManager: StateManager<LauncherState, Launcher>?,
        private val backdrop: HomeBackdrop?,
        private val probe: FrameProbe?,
        /**
         * Home's frame: root, drag layer, workspace, hotseat, the pages and their item containers
         * (watched for a relayout mid-run, laid out again at the end, and rest-checked).
         */
        private val structure: List<Pair<View, String>>,
        /** The run's length: [FoldMotionTimeline.UNFOLD_DURATION_MS], × 5 with the slow debug option. */
        private val durationMs: Long,
        /** The camera's focal distance as the RenderNode sees it (px). */
        private val focal: Float,
        /** Measures the halves' inner edges at the hinge at a few frames (null: nothing to pair). */
        private val seam: SeamProbe?,
        /** The hinge line, what sat across it, which pulls were capped, which clips were lifted. */
        private val hinge: HingeSetup,
    ) : Running(launcher) {
        private var animator: ValueAnimator? = null
        private var done = false
        private var layoutSnapPosted = false

        /**
         * A layout pass that moves or resizes home's frame or a moving item mid-run (inner-screen
         * relayout, a bind or the Glance landing) would leave the start-of-run pivots and bases
         * wrong: everything snaps to its rest at once instead.
         */
        private val layoutListener = View.OnLayoutChangeListener { v, l, t, r, b, ol, ot, or_, ob ->
            if (!done && !layoutSnapPosted && UnfoldRest.boundsChanged(l, t, r, b, ol, ot, or_, ob)) {
                layoutSnapPosted = true
                val why = "layout: ${LauncherRest.name(v, "relaid out")} ${or_ - ol}x${ob - ot}@$ol,$ot -> ${r - l}x${b - t}@$l,$t"
                handler.post { finish(why) }
            }
        }
        private val watched = ArrayList<View>()
        /** Views asked for the high refresh rate while it runs, with what they asked before. */
        private val rateViews = ArrayList<View>()
        private var savedRates = FloatArray(0)
        private val hardTimeout = Runnable { finish("timeout") }
        private val startFrame = Runnable { startClock() }
        private val stateListener = object : StateManager.StateListener<LauncherState> {
            override fun onStateTransitionStart(toState: LauncherState) {
                handler.post { finish("state") }
            }
        }

        fun apply(t: Float) {
            val angle = FoldMotionTimeline.foldAngle(t)
            for (i in pieces.indices) {
                val p = pieces[i]
                val v = p.saved.view
                when (p.kind) {
                    Piece.Kind.PAGE -> {
                        v.rotationY = p.foldSign * angle
                        holdInnerEdge(p)
                    }
                    Piece.Kind.ICON -> {
                        val c = FoldMotionTimeline.iconCascade(t, p.ring, p.row)
                        if (p.foldSign != 0f) v.rotationY = p.foldSign * angle
                        val s = FoldMotionTimeline.scaleFor(c, FoldMotionTimeline.ICON_START_SCALE)
                        val sx = s * p.saved.baseScaleX
                        val sy = s * p.saved.baseScaleY
                        v.translationX = p.saved.baseTranslationX + p.towardHinge * p.pullPx * c -
                            (1f - sx) * p.pivotDx
                        v.translationY = p.saved.baseTranslationY - (1f - sy) * p.pivotDy
                        v.scaleX = sx
                        v.scaleY = sy
                    }
                    Piece.Kind.GLANCE -> {
                        val g = FoldMotionTimeline.glance(t)
                        if (p.foldSign != 0f) v.rotationY = p.foldSign * angle
                        val s = FoldMotionTimeline.scaleFor(g, FoldMotionTimeline.GLANCE_START_SCALE)
                        val sx = s * p.saved.baseScaleX
                        val sy = s * p.saved.baseScaleY
                        v.translationX = p.saved.baseTranslationX + p.towardHinge * p.pullPx * g -
                            (1f - sx) * p.pivotDx
                        v.translationY = p.saved.baseTranslationY - (1f - sy) * p.pivotDy
                        v.scaleX = sx
                        v.scaleY = sy
                    }
                    Piece.Kind.DOCK -> {
                        val d = FoldMotionTimeline.dock(t, p.ring)
                        if (p.foldSign != 0f) v.rotationY = p.foldSign * angle
                        val s = FoldMotionTimeline.scaleFor(d, FoldMotionTimeline.DOCK_START_SCALE)
                        val sx = s * p.saved.baseScaleX
                        val sy = s * p.saved.baseScaleY
                        // Only a folding dock icon moved its pivot; a flat one keeps Launcher's translationX
                        if (p.pivotDx != 0f) v.translationX = p.saved.baseTranslationX - (1f - sx) * p.pivotDx
                        v.translationY = p.saved.baseTranslationY + FoldMotionTimeline.DOCK_DROP_DP * density * d - (1f - sy) * p.pivotDy
                        v.scaleX = sx
                        v.scaleY = sy
                    }
                    Piece.Kind.STILL -> Unit
                }
            }
            if (t < 1f) runCatching { checkHinge(t) }
            // Only the overlay redraws (a few gradient rects); the views above only move.
            drawable.progress = t
            drawable.invalidateSelf()
            if (t < 1f) {
                lastT = t
                while (glassRefreshes < GLASS_REFRESH_AT.size && t >= GLASS_REFRESH_AT[glassRefreshes]) {
                    glassRefreshes++
                    runCatching { backdrop?.refreshHeld() }
                }
                if (seamNext < SEAM_SAMPLES.size && t >= SEAM_SAMPLES[seamNext]) {
                    while (seamNext < SEAM_SAMPLES.size && t >= SEAM_SAMPLES[seamNext]) seamNext++
                    runCatching { seam?.sample(t, angle, (t * durationMs).toLong()) }
                }
            }
        }

        private val edgePts = FloatArray(2)
        private val cornerPts = FloatArray(8)

        /**
         * Every item's animated bounds this frame, in root coordinates (its own matrix and every
         * parent's up to the root, so the page's turn and the workspace scroll are in), against the
         * hinge line: anything over it from its own half is kept for the hinge log. Four corners
         * through a few matrices per item, no allocation.
         */
        private fun checkHinge(t: Float) {
            for (i in pieces.indices) {
                val p = pieces[i]
                val side = p.side ?: continue
                if (side == UnfoldHinge.Side.ACROSS) continue
                val v = p.saved.view
                val w = v.width.toFloat()
                val h = v.height.toFloat()
                val pts = cornerPts
                pts.fill(0f)
                pts[2] = w
                pts[5] = h
                pts[6] = w
                pts[7] = h
                if (!mapToRoot(v, pts)) continue
                val minX = minOf(minOf(pts[0], pts[2]), minOf(pts[4], pts[6]))
                val maxX = maxOf(maxOf(pts[0], pts[2]), maxOf(pts[4], pts[6]))
                val over = UnfoldHinge.overHingePx(side, minX, maxX, hinge.hingeX)
                if (over > p.worstOverPx) {
                    p.worstOverPx = over
                    p.worstOverT = t
                }
            }
        }

        /** Maps [pts] from [v]'s own coordinates to [root]'s (false: not under the root). */
        private fun mapToRoot(v: View, pts: FloatArray): Boolean {
            var cur: View = v
            var guard = 0
            while (cur !== root) {
                if (++guard > 32) return false
                val m = cur.matrix
                if (!m.isIdentity) m.mapPoints(pts)
                val parent = cur.parent as? View ?: return false
                val dx = (cur.left - parent.scrollX).toFloat()
                val dy = (cur.top - parent.scrollY).toFloat()
                var k = 0
                while (k < pts.size) {
                    pts[k] += dx
                    pts[k + 1] += dy
                    k += 2
                }
                cur = parent
            }
            return true
        }

        /**
         * Keeps a page's inner edge exactly where it rests while it turns. Both pages turn about
         * one point on the hinge line with one camera (so they project as one sheet), but their
         * inner edges sit a few px either side of the hinge, and turning moves a point that far
         * from the pivot (foreshortening and perspective) a little toward the hinge: the seam
         * would close by a few px at the start. The page's own RenderNode matrix says by how much
         * this frame, and an x offset on top of the page's own translation takes it back out
         * (translation is applied after the 3D turn, so this is exact). At flat it is 0.
         */
        private fun holdInnerEdge(p: Piece) {
            val x = p.innerLocalX
            if (x.isNaN()) return
            val v = p.saved.view
            val own = v.translationX - p.edgeOffsetX
            if (p.edgeOffsetX != 0f) v.translationX = own
            edgePts[0] = x
            edgePts[1] = v.height / 2f
            v.matrix.mapPoints(edgePts)
            val drift = edgePts[0] - (x + own)
            val offset = if (kotlin.math.abs(drift) < 0.01f) 0f else -drift
            p.edgeOffsetX = offset
            if (offset != 0f) v.translationX = own + offset
        }

        private fun hingeLine(): String {
            val crossed = ArrayList<String>()
            for (i in pieces.indices) {
                val p = pieces[i]
                if (p.worstOverPx > UnfoldHinge.CROSS_TOLERANCE_PX) {
                    crossed += "${LauncherRest.name(p.saved.view, "${p.label}[$i]")} ${p.side?.name?.lowercase()} " +
                        "over ${"%.1f".format(java.util.Locale.US, p.worstOverPx)} px at t=${"%.2f".format(java.util.Locale.US, p.worstOverT)}"
                }
            }
            return UnfoldHinge.summary(pieces.size, hinge.acrossAtRest, hinge.byCentre, hinge.capped, hinge.clips.mapNotNull { it.describe() }, crossed) +
                " (hinge x ${"%.1f".format(java.util.Locale.US, hinge.hingeX)})"
        }

        /** The last progress drawn before the end (the frame the end's reset follows). */
        private var lastT = 0f
        private var glassRefreshes = 0
        private var seamNext = 0

        /**
         * How far the last frame before the end was from rest, worked out from the curves for
         * every piece (fold of its farthest point, its pull and its scale gap), and logged with
         * the bounds: under [UnfoldSeam.LANDING_MAX_PX] px and [UnfoldSeam.LANDING_MAX_DEG]°
         * the end's reset can't be seen.
         */
        private fun landingLine(reason: String): String {
            val t = lastT
            val angle = FoldMotionTimeline.foldAngle(t)
            var worstPx = 0f
            var worstLabel = "-"
            for (i in pieces.indices) {
                val p = pieces[i]
                val v = p.saved.view
                val size = maxOf(v.width, v.height).toFloat()
                val folds = p.foldSign != 0f
                val px = when (p.kind) {
                    Piece.Kind.PAGE -> UnfoldSeam.foldOffsetPx(p.reach, p.reachY, angle, focal)
                    Piece.Kind.ICON -> UnfoldSeam.itemOffsetPx(
                        if (folds) angle else 0f, p.reach, p.reachY, focal,
                        FoldMotionTimeline.iconCascade(t, p.ring, p.row), FoldMotionTimeline.iconPullDp(p.ring) * density,
                        FoldMotionTimeline.ICON_START_SCALE, size,
                    )
                    Piece.Kind.GLANCE -> UnfoldSeam.itemOffsetPx(
                        if (folds) angle else 0f, p.reach, p.reachY, focal,
                        FoldMotionTimeline.glance(t), FoldMotionTimeline.GLANCE_PULL_DP * density,
                        FoldMotionTimeline.GLANCE_START_SCALE, size,
                    )
                    Piece.Kind.DOCK -> UnfoldSeam.itemOffsetPx(
                        if (folds) angle else 0f, p.reach, p.reachY, focal,
                        FoldMotionTimeline.dock(t, p.ring), FoldMotionTimeline.DOCK_DROP_DP * density,
                        FoldMotionTimeline.DOCK_START_SCALE, size,
                    )
                    Piece.Kind.STILL -> 0f
                }
                if (px > worstPx) {
                    worstPx = px
                    worstLabel = "${p.label}[$i]"
                }
            }
            val ok = UnfoldSeam.landsClean(worstPx, angle)
            return "unfold landing ($reason): last frame t=${"%.4f".format(java.util.Locale.US, t)} " +
                "(${(t * durationMs).toLong()} of $durationMs ms): max ${"%.3f".format(java.util.Locale.US, worstPx)} px ($worstLabel), " +
                "${"%.4f".format(java.util.Locale.US, angle)}° from rest; " +
                (if (ok) "ok" else "OVER") + " (< ${UnfoldSeam.LANDING_MAX_PX} px / ${UnfoldSeam.LANDING_MAX_DEG}°)"
        }

        override fun finish(reason: String) {
            if (done) return
            done = true
            handler.removeCallbacks(hardTimeout)
            runCatching { root.removeCallbacks(startFrame) }
            animator?.let {
                it.removeAllListeners()
                it.removeAllUpdateListeners()
                runCatching { it.cancel() }
            }
            for (v in watched) runCatching { v.removeOnLayoutChangeListener(layoutListener) }
            watched.clear()
            // A page's inner-edge offset comes off its own translation (never a start copy)
            for (p in pieces) {
                if (p.edgeOffsetX != 0f) {
                    runCatching { p.saved.view.translationX -= p.edgeOffsetX }
                    p.edgeOffsetX = 0f
                }
            }
            // Every property it wrote goes to Launcher's own rest value now, not a start value
            for (p in pieces) p.saved.restore()
            // The halves' clips go back on (lifted so nothing could be sliced at the hinge)
            for (c in hinge.clips) c.restore()
            runCatching { root.overlay.remove(drawable) }
            runCatching { stateManager?.removeStateListener(stateListener) }
            val rated = rateViews.zip(savedRates.asList())
            restoreFrameRate()
            // One layout pass of home's item containers, so anything Launcher sets at layout time
            // (the dock's bubble adjustment, widget centring) is applied over the final pose
            for ((v, _) in structure) {
                if (v is ShortcutAndWidgetContainer) runCatching { v.requestLayout() }
            }
            // After the views are back at rest, so held glass redraws land on the final layout
            runCatching { backdrop?.releaseHold() }
            runCatching { probe?.stop(reason) }
            if (running === this) running = null
            if (reason != "end") Log.d(TAG, "unfold snapped to rest ($reason)")
            runCatching { seam?.log() }
            runCatching { Log.d(TAG, hingeLine()) }
            runCatching { Log.d(TAG, landingLine(reason)) }
            // Proof for the next log: anything not at rest now, and again once layout and the
            // held glass have landed (something of Launcher's moving it after the end shows there)
            logRestCheck("end", rated)
            handler.postDelayed({ logRestCheck("+500 ms", rated) }, REST_RECHECK_MS)
        }

        private fun logRestCheck(stage: String, rated: List<Pair<View, Float>>) {
            try {
                Log.d(TAG, restCheck(stage, rated))
            } catch (t: Throwable) {
                Log.w(TAG, "unfold rest check ($stage) failed", t)
            }
        }

        /** Every moving item against its rest, home's frame against identity (see [UnfoldRest]). */
        private fun restCheck(stage: String, rated: List<Pair<View, Float>>): String {
            val off = ArrayList<String>()
            var checked = 0
            val high = HashSet<View>()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                for ((v, before) in rated) {
                    val now = runCatching { v.requestedFrameRate }.getOrDefault(before)
                    if (now == View.REQUESTED_FRAME_RATE_CATEGORY_HIGH && before != now) high += v
                }
            }
            for (i in pieces.indices) {
                val p = pieces[i]
                val v = p.saved.view
                checked++
                off += UnfoldRest.deviations(LauncherRest.name(v, "${p.label}[$i]"), p.saved.pose(v in high), p.saved.rest())
            }
            for ((v, label) in structure) {
                checked++
                val rest = UnfoldPose(rotation = v.rotation)
                off += UnfoldRest.deviations(LauncherRest.name(v, label), LauncherRest.pose(v, false, v in high), rest)
            }
            // Developer options › Rest check toast: the settled result (+500 ms), on screen
            if (stage != "end") {
                val ctx = (pieces.firstOrNull()?.saved?.view ?: structure.firstOrNull()?.first)?.context
                if (ctx != null) app.lawnchair.debug.OrigamiDevTools.restCheck(ctx, checked, off.size)
            }
            return UnfoldRest.summary(stage, checked, off)
        }

        /**
         * Android 15+ picks the refresh rate each frame from the views that drew or moved in it,
         * and on the Fold8 it fell from high to normal (60 Hz) 60 ms into the run. Every view that
         * moves, its containers and the root (which redraws the shading every frame) ask for the
         * high category until [finish].
         */
        private fun requestHighFrameRate(extra: List<View?>) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
            val views = LinkedHashSet<View>()
            views += root
            extra.forEach { if (it != null) views += it }
            pieces.forEach { views += it.saved.view }
            val saved = FloatArray(views.size)
            var n = 0
            for (v in views) {
                try {
                    val before = v.requestedFrameRate
                    v.requestedFrameRate = View.REQUESTED_FRAME_RATE_CATEGORY_HIGH
                    saved[n++] = before
                    rateViews += v
                } catch (t: Throwable) {
                    // left as it was
                }
            }
            savedRates = saved
        }

        private fun restoreFrameRate() {
            if (rateViews.isEmpty()) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                for (i in rateViews.indices) runCatching { rateViews[i].requestedFrameRate = savedRates[i] }
            }
            rateViews.clear()
        }

        /** Sets everything up at the start pose; the clock starts on the next frame. */
        fun prepare(containers: List<View?>) {
            runCatching { stateManager?.addStateListener(stateListener) }
            val watch = LinkedHashSet<View>()
            structure.forEach { watch += it.first }
            pieces.forEach { watch += it.saved.view }
            for (v in watch) {
                runCatching {
                    v.addOnLayoutChangeListener(layoutListener)
                    watched += v
                }
            }
            handler.postDelayed(hardTimeout, HARD_TIMEOUT_MS + (durationMs - FoldMotionTimeline.UNFOLD_DURATION_MS).coerceAtLeast(0L))
            runCatching { requestHighFrameRate(containers) }
            for (c in hinge.clips) c.lift()
            root.overlay.add(drawable)
            apply(0f)
            // This frame builds the layers (a static pose, so a slow one isn't seen as a stutter);
            // the animator's own first frame is the one after it.
            root.postOnAnimation(startFrame)
        }

        private fun startClock() {
            if (done) return
            val a = ValueAnimator.ofFloat(0f, 1f)
            a.duration = durationMs
            a.interpolator = LinearInterpolator() // the curves are in FoldMotionTimeline
            a.addUpdateListener { anim ->
                if (done) return@addUpdateListener
                try {
                    apply(anim.animatedFraction)
                } catch (t: Throwable) {
                    Log.e(TAG, "unfold frame failed", t)
                    finish("error")
                }
            }
            a.addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) = finish("end")
                override fun onAnimationCancel(animation: Animator) = finish("cancel")
            })
            animator = a
            runCatching { probe?.startClock(durationMs) }
            a.start()
        }

        companion object {
            fun start(launcher: Launcher): Running? {
                val setupStart = SystemClock.uptimeMillis()
                val root = launcher.rootView ?: return null
                val res = root.resources
                val dm = res.displayMetrics
                val density = dm.density
                val ws = launcher.workspace ?: return null
                val twoPanel = launcher.deviceProfile?.deviceProperties?.isTwoPanels == true
                val camera = UNFOLD_CAMERA_DP * density
                val rootLoc = IntArray(2).also { root.getLocationInWindow(it) }
                val hinge = root.width / 2f
                val pieces = ArrayList<Piece>()
                val structure = ArrayList<Pair<View, String>>()
                var layers = 0
                var unlayered = 0
                fun layer(saved: Saved) {
                    // Compositor blur regions follow their view's own position; a layer hides it
                    if (GlassDrawable.hasCompositorBlurWithin(saved.view)) {
                        unlayered++
                    } else if (saved.useHardwareLayer()) {
                        layers++
                    }
                }
                val dpi = dm.densityDpi
                val focal = UnfoldSeam.focalPx(camera, dpi)
                // Valley signs for the two sides of the shared hinge (outer edges come nearer)
                val leftSign = valleySign(-hinge, root.height / 2f, camera, dpi)
                val rightSign = valleySign(root.width - hinge, root.height / 2f, camera, dpi)
                var seamLeft: Piece? = null
                var seamRight: Piece? = null
                var dockLeft: Piece? = null
                var dockRight: Piece? = null
                var dockFolds = false
                val acrossAtRest = ArrayList<String>()
                val byCentre = ArrayList<String>()
                val capped = ArrayList<String>()
                val clips = ArrayList<ClipLift>()
                val marginPx = UnfoldHinge.MARGIN_DP * density
                /**
                 * Which half [saved]'s item belongs to (root x of its rest bounds, its parent at
                 * [parentX]) and the pull it may have toward the hinge: [wantedPx] capped so its
                 * near edge stays on its own side the whole run.
                 */
                fun hingeFit(piece: Piece, parentX: Float, wantedPx: Float, startScale: Float) {
                    val saved = piece.saved
                    val v = saved.view
                    val w = v.width.toFloat()
                    val px = saved.startPivotX
                    val base = saved.baseScaleX
                    val x0 = parentX + v.left + saved.baseTranslationX
                    val restLeft = x0 + px * (1f - base)
                    val restRight = x0 + px + (w - px) * base
                    val side = UnfoldHinge.side(minOf(restLeft, restRight), maxOf(restLeft, restRight), hinge)
                    piece.side = side
                    val name = LauncherRest.name(v, "${piece.label}[${pieces.size}]")
                    if (restLeft < hinge && restRight > hinge && side != UnfoldHinge.Side.ACROSS) byCentre += "$name ${side.name.lowercase()}"
                    if (side == UnfoldHinge.Side.ACROSS || wantedPx <= 0f) {
                        piece.pullPx = 0f
                        return
                    }
                    val left = side == UnfoldHinge.Side.LEFT
                    val gap = if (left) hinge - restRight else restLeft - hinge
                    val arm = if (left) w - px else px
                    val max = UnfoldHinge.maxPullPx(gap, arm, base, startScale, FoldMotionTimeline.FOLD_START_DEG, marginPx)
                    piece.pullPx = UnfoldHinge.cappedPull(wantedPx, max)
                    if (piece.pullPx < wantedPx - 0.05f) {
                        capped += "$name gap ${"%.0f".format(java.util.Locale.US, gap)} px: " +
                            "${"%.0f".format(java.util.Locale.US, wantedPx)}->${"%.0f".format(java.util.Locale.US, piece.pullPx)} px"
                    }
                }
                try {
                    clips += ClipLift(ws, "workspace", keepChildClip = false)
                    val pageIndices = if (twoPanel) listOf(ws.currentPage, ws.currentPage + 1) else listOf(ws.currentPage)
                    val pages = pageIndices.mapNotNull { i ->
                        val cl = ws.getPageAt(i) as? CellLayout ?: return@mapNotNull null
                        val container = cl.shortcutsAndWidgets ?: return@mapNotNull null
                        if (cl.width <= 0 || container.width <= 0) null else Triple(i, cl, container)
                    }
                    val hotseat = launcher.hotseat
                    val dockItems = hotseat?.shortcutsAndWidgets
                    // The dock folds with the sheet unless it has a background bar of its own,
                    // which stays flat (the icons would slide off it); then it is the spine.
                    dockFolds = hotseat != null && dockItems != null && hotseat.background == null
                    // One pivot for everything that folds: a point on the hinge line, level with
                    // the middle of what folds (pages, and the dock when it folds), in root
                    // coordinates. Same point and same camera distance for every view, so the
                    // halves project as one sheet and meet at the hinge for the whole run.
                    var top = Float.MAX_VALUE
                    var bottom = -Float.MAX_VALUE
                    for ((_, cl, _) in pages) {
                        val l = IntArray(2).also { cl.getLocationInWindow(it) }
                        top = minOf(top, (l[1] - rootLoc[1]).toFloat())
                        bottom = maxOf(bottom, (l[1] - rootLoc[1] + cl.height).toFloat())
                    }
                    if (dockFolds && dockItems != null && dockItems.height > 0) {
                        val l = IntArray(2).also { dockItems.getLocationInWindow(it) }
                        top = minOf(top, (l[1] - rootLoc[1]).toFloat())
                        bottom = maxOf(bottom, (l[1] - rootLoc[1] + dockItems.height).toFloat())
                    }
                    val pivotRootY = if (top <= bottom) (top + bottom) / 2f else root.height / 2f
                    // The pages' parent's origin in root coordinates (for the seam log)
                    val wsLoc = IntArray(2).also { ws.getLocationInWindow(it) }
                    val wsX = (wsLoc[0] - rootLoc[0] - ws.scrollX).toFloat()
                    val wsY = (wsLoc[1] - rootLoc[1] - ws.scrollY).toFloat()
                    for ((i, cl, container) in pages) {
                        structure += cl to "page$i"
                        structure += container to "page$i items"
                        clips += ClipLift(cl, "page$i", keepChildClip = false)
                        clips += ClipLift(container, "page$i items", keepChildClip = true)
                        val loc = IntArray(2).also { container.getLocationInWindow(it) }
                        val cx0 = (loc[0] - rootLoc[0]).toFloat()
                        val cy0 = (loc[1] - rootLoc[1]).toFloat()
                        // The hinge in the container's own coordinates
                        val hingeX = hinge - cx0
                        val cellW = container.width / cl.countX.coerceAtLeast(1).toFloat()
                        val cellH = container.height / cl.countY.coerceAtLeast(1).toFloat()
                        if (twoPanel) {
                            val clLoc = IntArray(2).also { cl.getLocationInWindow(it) }
                            val clX = (clLoc[0] - rootLoc[0]).toFloat()
                            val clY = (clLoc[1] - rootLoc[1]).toFloat()
                            val left = clX + cl.width / 2f < hinge
                            val saved = Saved(cl)
                            saved.writesPivot = true
                            // On the shared hinge point, not the page's own inner edge: the two
                            // pages' inner edges sit either side of a gap, and pivoting each on
                            // its own edge gave the halves two cameras and two hinge lines
                            cl.pivotX = hinge - clX
                            cl.pivotY = pivotRootY - clY
                            cl.cameraDistance = camera
                            // The page itself keeps no layer: its items have their own, and a page
                            // layer would be redrawn every frame as they cascade inside it
                            val piece = Piece(
                                saved, if (left) leftSign else rightSign, Piece.Kind.PAGE, 0f, 0, 0f,
                                parentX = wsX, parentY = wsY,
                            )
                            piece.innerLocalX = if (left) cl.width.toFloat() else 0f
                            pieces += piece
                            if (left) seamLeft = piece else seamRight = piece
                        }
                        var nearestLeft = Float.MAX_VALUE
                        var nearestRight = Float.MAX_VALUE
                        for (c in 0 until container.childCount) {
                            val child = container.getChildAt(c) ?: continue
                            if (child.visibility != View.VISIBLE || child.width <= 0) continue
                            val cx = child.left + child.width / 2f
                            val spansHinge = child.left < hingeX && child.right > hingeX
                            val onLeft = cx < hingeX
                            val saved = Saved(child)
                            if (spansHinge && !twoPanel) {
                                // Across the hinge: stays flat as one piece, only the shading shows
                                acrossAtRest += LauncherRest.name(child, "still[${pieces.size}]")
                                pieces += Piece(saved, 0f, Piece.Kind.STILL, 0f, 0, 0f)
                                continue
                            }
                            val sign = if (twoPanel) 0f else if (onLeft) leftSign else rightSign
                            if (!twoPanel) {
                                saved.writesPivot = true
                                child.pivotX = hingeX - child.left
                                child.pivotY = pivotRootY - cy0 - child.top
                                child.cameraDistance = camera
                            }
                            val ring = (kotlin.math.abs(cx - hingeX) / cellW - 0.5f).coerceAtLeast(0f)
                            val row = ((child.top + child.height / 2f) / cellH).toInt()
                            val toward = if (onLeft) 1f else -1f
                            val glance = child.javaClass.name.let { it.contains("Smartspace", true) || it.contains("Glance", true) }
                            layer(saved)
                            val piece = Piece(
                                saved, sign, if (glance) Piece.Kind.GLANCE else Piece.Kind.ICON, ring, row, toward,
                                parentX = cx0, parentY = cy0,
                            )
                            if (glance) {
                                hingeFit(piece, cx0, FoldMotionTimeline.GLANCE_PULL_DP * density, FoldMotionTimeline.GLANCE_START_SCALE)
                            } else {
                                hingeFit(piece, cx0, FoldMotionTimeline.iconPullDp(ring) * density, FoldMotionTimeline.ICON_START_SCALE)
                            }
                            pieces += piece
                            if (!twoPanel) {
                                // One page: the seam is between the items nearest the hinge
                                val gap = if (onLeft) hingeX - child.right else child.left - hingeX
                                if (onLeft && gap < nearestLeft) {
                                    nearestLeft = gap
                                    seamLeft = piece
                                } else if (!onLeft && gap < nearestRight) {
                                    nearestRight = gap
                                    seamRight = piece
                                }
                            }
                        }
                    }
                    // The dock: folds with the sheet about the same pivot (see dockFolds), and its
                    // icons settle last
                    dockItems?.let { dock ->
                        structure += dock to "dock items"
                        launcher.hotseat?.let { clips += ClipLift(it, "hotseat", keepChildClip = false) }
                        clips += ClipLift(dock, "dock items", keepChildClip = true)
                        val loc = IntArray(2).also { dock.getLocationInWindow(it) }
                        val dx0 = (loc[0] - rootLoc[0]).toFloat()
                        val dy0 = (loc[1] - rootLoc[1]).toFloat()
                        val hingeX = hinge - dx0
                        val half = (dock.width / 2f).coerceAtLeast(1f)
                        var nearestLeft = Float.MAX_VALUE
                        var nearestRight = Float.MAX_VALUE
                        for (c in 0 until dock.childCount) {
                            val child = dock.getChildAt(c) ?: continue
                            if (child.visibility != View.VISIBLE) continue
                            val cx = child.left + child.width / 2f
                            val saved = Saved(child)
                            val spansHinge = child.left < hingeX && child.right > hingeX
                            val onLeft = cx < hingeX
                            var sign = 0f
                            if (dockFolds && !spansHinge) {
                                sign = if (onLeft) leftSign else rightSign
                                saved.writesPivot = true
                                child.pivotX = hingeX - child.left
                                child.pivotY = pivotRootY - dy0 - child.top
                                child.cameraDistance = camera
                            }
                            layer(saved)
                            val piece = Piece(
                                saved, sign, Piece.Kind.DOCK, (kotlin.math.abs(cx - hingeX) / half).coerceIn(0f, 1f), 0, 0f,
                                parentX = dx0, parentY = dy0,
                            )
                            // No sideways pull on the dock; the side is for the crossing check
                            hingeFit(piece, dx0, 0f, FoldMotionTimeline.DOCK_START_SCALE)
                            if (spansHinge) {
                                piece.side = UnfoldHinge.Side.ACROSS
                                acrossAtRest += LauncherRest.name(child, "dock[${pieces.size}] flat")
                            }
                            pieces += piece
                            if (sign != 0f) {
                                val gap = if (onLeft) hingeX - child.right else child.left - hingeX
                                if (onLeft && gap < nearestLeft) {
                                    nearestLeft = gap
                                    dockLeft = piece
                                } else if (!onLeft && gap < nearestRight) {
                                    nearestRight = gap
                                    dockRight = piece
                                }
                            }
                        }
                    }
                } catch (t: Throwable) {
                    Log.e(TAG, "unfold setup failed", t)
                    for (p in pieces) p.saved.restore()
                    return null
                }

                structure += root to "root"
                launcher.dragLayer?.let { structure += it to "dragLayer" }
                structure += ws to "workspace"
                launcher.hotseat?.let { structure += it to "hotseat" }
                // A piece not at Launcher's own rest when the run starts (an animation of
                // Launcher's still running) shows here; the end puts it at rest regardless
                runCatching {
                    val off = ArrayList<String>()
                    for (i in pieces.indices) {
                        val p = pieces[i]
                        off += UnfoldRest.deviations(LauncherRest.name(p.saved.view, "${p.label}[$i]"), p.saved.startPose, p.saved.startRest)
                    }
                    Log.d(TAG, UnfoldRest.summary("start", pieces.size, off))
                }

                val drawable = UnfoldShadeDrawable(creaseX = hinge, reduced = false)
                drawable.setBounds(0, 0, root.width, root.height)
                val stateManager = runCatching { launcher.stateManager }.getOrNull()
                // Glass surfaces stop following the moving views until the last frame
                val durationMs = FoldMotionTimeline.UNFOLD_DURATION_MS * slowFactor(launcher)
                val backdrop = runCatching {
                    HomeBackdrop.current()?.takeIf { it.holdForAnimation(durationMs + HOLD_MARGIN_MS) }
                }.getOrNull()
                val label = "paper, ${if (twoPanel) "two panels" else "one page"}, ${pieces.size} pieces, " +
                    "$layers layers" + (if (unlayered > 0) ", $unlayered without (compositor blur)" else "") +
                    (if (backdrop != null) ", glass held" else "") +
                    ", shared hinge pivot" +
                    (if (dockFolds) ", dock folds" else ", dock flat") +
                    (if (durationMs != FoldMotionTimeline.UNFOLD_DURATION_MS) ", slow ${durationMs / FoldMotionTimeline.UNFOLD_DURATION_MS}×" else "")
                val probe = runCatching { FrameProbe.start(launcher, root, label) }.getOrNull()
                val seam = SeamProbe.of(seamLeft, seamRight, dockLeft, dockRight, if (twoPanel) "pages" else "items")
                val r = PaperUnfold(
                    WeakReference(launcher), root, pieces, density, drawable, stateManager, backdrop, probe, structure,
                    durationMs, focal, seam,
                    HingeSetup(hinge, acrossAtRest, byCentre, capped, clips),
                )
                try {
                    r.prepare(listOf(ws, launcher.hotseat, launcher.dragLayer))
                    Log.d(TAG, "unfold: $label (setup ${SystemClock.uptimeMillis() - setupStart} ms)")
                    return r
                } catch (t: Throwable) {
                    Log.e(TAG, "unfold failed", t)
                    r.finish("error")
                    return null
                }
            }

            /**
             * The rotationY sign (+1 or -1) that brings a point [outerDx] px from the pivot
             * toward the viewer, worked out with [Camera] (the RenderNode's own 3D transform:
             * camera at z = -distance / dpi, rotateY then project). +1 if it can't be worked out.
             */
            fun valleySign(outerDx: Float, halfHeight: Float, cameraDistancePx: Float, densityDpi: Int): Float = try {
                val cam = Camera()
                val m = Matrix()
                cam.setLocation(0f, 0f, -kotlin.math.abs(cameraDistancePx) / densityDpi.coerceAtLeast(1))
                cam.rotateY(FoldMotionTimeline.FOLD_START_DEG)
                cam.getMatrix(m)
                val pt = floatArrayOf(outerDx, -halfHeight)
                m.mapPoints(pt)
                // Nearer the viewer the edge projects taller than it is
                if (kotlin.math.abs(pt[1]) > halfHeight) 1f else -1f
            } catch (t: Throwable) {
                Log.w(TAG, "fold sign fallback", t)
                1f
            }
        }
    }

    /**
     * The seam: where the two halves' inner edges are at the hinge at a few frames of the run, on
     * screen (each view's own RenderNode matrix, perspective included), against where they rest.
     * "gap" is how far the seam opened (+) or closed / overlapped (-) beyond its gap at rest, "dy"
     * how far the two edges are apart vertically (a step at the hinge). Pairs: the two pages (two
     * panels) or the items nearest the hinge each side (one page), and the dock icons nearest it
     * when the dock folds. Logged once, at the end.
     */
    private class SeamProbe private constructor(
        private val label: String,
        private val left: Piece,
        private val right: Piece,
        private val dockLeft: Piece?,
        private val dockRight: Piece?,
    ) {
        private val samples = StringBuilder()
        private var worstGap = 0f
        private var worstDy = 0f
        private val pts = FloatArray(6)
        private val restGap = restX(right, false) - restX(left, true)
        private val dockRestGap = if (dockLeft != null && dockRight != null) restX(dockRight, false) - restX(dockLeft, true) else Float.NaN
        private val lxs = FloatArray(3)
        private val lys = FloatArray(3)

        /** The inner edge's x at rest in root coordinates (the right edge of a left piece). */
        private fun restX(p: Piece, isLeft: Boolean): Float {
            val v = p.saved.view
            val x = if (isLeft) v.width.toFloat() else 0f
            return p.parentX + v.left + p.saved.baseTranslationX + p.saved.startPivotX + p.saved.baseScaleX * (x - p.saved.startPivotX)
        }

        /** Maps the inner edge (top, middle, bottom) of [p] to root coordinates into [pts]. */
        private fun edge(p: Piece, isLeft: Boolean) {
            val v = p.saved.view
            val x = if (isLeft) v.width.toFloat() else 0f
            val h = v.height.toFloat()
            for (k in 0 until 3) {
                pts[2 * k] = x
                pts[2 * k + 1] = h * k / 2f
            }
            v.matrix.mapPoints(pts)
            for (k in 0 until 3) {
                pts[2 * k] += p.parentX + v.left
                pts[2 * k + 1] += p.parentY + v.top
            }
        }

        private fun pair(l: Piece, r: Piece, rest: Float, name: String) {
            edge(l, true)
            for (k in 0 until 3) {
                lxs[k] = pts[2 * k]
                lys[k] = pts[2 * k + 1]
            }
            edge(r, false)
            // The same heights on both edges only for the pages; items differ, so take the middles
            val sameRows = l.kind == Piece.Kind.PAGE
            var gap = 0f
            var dy = 0f
            for (k in 0 until 3) {
                val g = (pts[2 * k] - lxs[k]) - rest
                if (kotlin.math.abs(g) > kotlin.math.abs(gap)) gap = g
                if (sameRows || k == 1) {
                    val d = pts[2 * k + 1] - lys[k]
                    // Items at different heights: compare their middles' offsets from rest instead
                    val restDy = if (sameRows) 0f else (r.parentY + r.saved.view.top + r.saved.view.height / 2f) - (l.parentY + l.saved.view.top + l.saved.view.height / 2f)
                    if (kotlin.math.abs(d - restDy) > kotlin.math.abs(dy)) dy = d - restDy
                }
            }
            worstGap = maxOf(worstGap, kotlin.math.abs(gap))
            worstDy = maxOf(worstDy, kotlin.math.abs(dy))
            samples.append(" $name gap ").append(fmt(gap, true)).append(" dy ").append(fmt(dy, false))
        }

        fun sample(t: Float, angle: Float, ms: Long) {
            if (samples.isNotEmpty()) samples.append(" |")
            samples.append(" t=").append("%.2f".format(java.util.Locale.US, t)).append(" (").append(ms).append(" ms) ")
                .append("%.1f".format(java.util.Locale.US, angle)).append("°:")
            pair(left, right, restGap, label)
            val dl = dockLeft
            val dr = dockRight
            if (dl != null && dr != null) pair(dl, dr, dockRestGap, "dock")
        }

        fun log() {
            if (samples.isEmpty()) return
            Log.d(
                TAG,
                "unfold seam ($label${if (dockLeft != null) " + dock" else ""}, rest gap ${"%.1f".format(java.util.Locale.US, restGap)} px" +
                    (if (!dockRestGap.isNaN()) ", dock ${"%.1f".format(java.util.Locale.US, dockRestGap)} px" else "") +
                    "):$samples; worst gap ${"%.2f".format(java.util.Locale.US, worstGap)} px, dy ${"%.2f".format(java.util.Locale.US, worstDy)} px",
            )
        }

        private fun fmt(v: Float, signed: Boolean): String =
            (if (signed && v >= 0f) "+" else "") + "%.2f".format(java.util.Locale.US, v)

        companion object {
            fun of(left: Piece?, right: Piece?, dockLeft: Piece?, dockRight: Piece?, label: String): SeamProbe? =
                if (left == null || right == null) null else SeamProbe(label, left, right, dockLeft, dockRight)
        }
    }

    /**
     * Frame timing for one unfold, logged once when it ends (to FoldLog's file too): the UI
     * thread's frame intervals from [Choreographer] (missed vsyncs show as long gaps) and each
     * rendered frame's [FrameMetrics] (total time against its deadline, GPU time), plus the
     * worst frame of the layer-building frame before the clock starts.
     */
    private class FrameProbe private constructor(
        private val window: Window?,
        private val label: String,
        private val refreshHz: Float,
    ) {
        private val vsyncMs = 1000f / refreshHz
        private val ui = UnfoldFrameTiming(vsyncMs)
        private val render = UnfoldRenderTiming(vsyncMs)
        private val prepNanos = System.nanoTime()

        @Volatile private var startNanos = Long.MAX_VALUE

        @Volatile private var stopNanos = Long.MAX_VALUE
        private var lastFrame = 0L
        private var active = false
        private var stopped = false
        private var prepWorstMs = 0f
        private var prepFrames = 0
        private var startUptime = 0L

        private val frameCallback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!active) return
                if (lastFrame == 0L) {
                    startNanos = frameTimeNanos
                } else {
                    ui.addInterval((frameTimeNanos - lastFrame) / 1_000_000f)
                }
                lastFrame = frameTimeNanos
                Choreographer.getInstance().postFrameCallback(this)
            }
        }

        // Runs on the metrics thread; every field it writes is only read there.
        private val metricsListener = Window.OnFrameMetricsAvailableListener { _, m, _ ->
            val vsync = m.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP)
            if (vsync < prepNanos || vsync > stopNanos) return@OnFrameMetricsAvailableListener
            val total = m.getMetric(FrameMetrics.TOTAL_DURATION) / 1_000_000f
            if (vsync < startNanos) {
                prepFrames++
                prepWorstMs = maxOf(prepWorstMs, total)
                return@OnFrameMetricsAvailableListener
            }
            var deadline = Float.NaN
            var gpu = Float.NaN
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                deadline = m.getMetric(FrameMetrics.DEADLINE) / 1_000_000f
                gpu = m.getMetric(FrameMetrics.GPU_DURATION) / 1_000_000f
            }
            val uiMs = (
                m.getMetric(FrameMetrics.INPUT_HANDLING_DURATION) + m.getMetric(FrameMetrics.ANIMATION_DURATION) +
                    m.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION) + m.getMetric(FrameMetrics.DRAW_DURATION)
                ) / 1_000_000f
            render.add(
                totalMs = total,
                deadlineMs = deadline,
                gpuMs = gpu,
                uiMs = uiMs,
                syncMs = m.getMetric(FrameMetrics.SYNC_DURATION) / 1_000_000f,
                commandMs = m.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION) / 1_000_000f,
                swapMs = m.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION) / 1_000_000f,
            )
        }
        private var listening = false

        private fun listen() {
            val w = window ?: return
            val h = metricsHandler() ?: return
            runCatching {
                w.addOnFrameMetricsAvailableListener(metricsListener, h)
                listening = true
            }.onFailure { Log.w(TAG, "frame metrics unavailable", it) }
        }

        /** The animator's clock starts: frame intervals count from its first frame. */
        fun startClock(durationMs: Long) {
            if (stopped || active) return
            active = true
            startUptime = SystemClock.uptimeMillis()
            val slow = if (durationMs != FoldMotionTimeline.UNFOLD_DURATION_MS) ", slow ${durationMs / FoldMotionTimeline.UNFOLD_DURATION_MS}× (debug)" else ""
            Log.d(TAG, "unfold clock start at uptime $startUptime (display ${"%.0f".format(java.util.Locale.US, refreshHz)} Hz, $durationMs ms$slow)")
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }

        fun stop(reason: String) {
            if (stopped) return
            stopped = true
            active = false
            runCatching { Choreographer.getInstance().removeFrameCallback(frameCallback) }
            stopNanos = System.nanoTime()
            val endUptime = SystemClock.uptimeMillis()
            val span = if (startUptime > 0L) "uptime $startUptime to $endUptime (${endUptime - startUptime} ms)" else "clock never started"
            val uiLine = ui.summary()
            // Metrics for the last frames arrive a little later, on the metrics thread
            handler.postDelayed({
                if (listening) runCatching { window?.removeOnFrameMetricsAvailableListener(metricsListener) }
                val post = Runnable {
                    Log.d(
                        TAG,
                        "unfold frames ($label, ended: $reason, $span) display ${"%.0f".format(java.util.Locale.US, refreshHz)} Hz " +
                            "(${"%.1f".format(java.util.Locale.US, vsyncMs)} ms): ui $uiLine; render ${render.summary()}; " +
                            "layer build ${if (prepFrames > 0) "%.1f ms".format(java.util.Locale.US, prepWorstMs) else "n/a"}",
                    )
                    // Developer options › Frame stats toast
                    window?.context?.let {
                        app.lawnchair.debug.OrigamiDevTools.frameStats(it, com.android.launcher3.R.string.origami_dev_frames_unfold, ui.frames, ui.janky, ui.worstMs)
                    }
                }
                val h = if (listening) metricsHandler() else null
                if (h != null) h.post(post) else post.run()
            }, METRICS_FLUSH_MS)
        }

        companion object {
            private const val METRICS_FLUSH_MS = 300L
            private var thread: HandlerThread? = null
            private var threadHandler: Handler? = null

            /** A background thread for frame metrics, made once and kept. Main thread only. */
            fun metricsHandler(): Handler? {
                threadHandler?.let { return it }
                return runCatching {
                    val t = HandlerThread("FoldMotionFrames", android.os.Process.THREAD_PRIORITY_BACKGROUND)
                    t.start()
                    thread = t
                    Handler(t.looper).also { threadHandler = it }
                }.getOrNull()
            }

            fun start(launcher: Launcher, root: View, label: String): FrameProbe {
                val hz = runCatching { root.display?.refreshRate }.getOrNull()?.takeIf { it >= 1f } ?: 60f
                return FrameProbe(launcher.window, label, hz).also { it.listen() }
            }
        }
    }

    /**
     * Reduced motion: no movement at all, only the paper sheen passing outward from the hinge
     * (250 ms). Driven by frame callbacks on the uptime clock (animators are off).
     */
    private class ReducedSheen(
        launcher: WeakReference<Launcher>,
        private val root: View,
        private val drawable: UnfoldShadeDrawable,
    ) : Running(launcher) {
        private var done = false
        private val start = SystemClock.uptimeMillis()
        private val hardTimeout = Runnable { finish("timeout") }
        private val frame = object : Runnable {
            override fun run() {
                if (done) return
                val t = (SystemClock.uptimeMillis() - start) / FoldMotionTimeline.REDUCED_DURATION_MS.toFloat()
                if (t >= 1f) {
                    finish("end")
                    return
                }
                drawable.progress = t
                drawable.invalidateSelf()
                root.postOnAnimation(this)
            }
        }

        override fun finish(reason: String) {
            if (done) return
            done = true
            handler.removeCallbacks(hardTimeout)
            runCatching { root.removeCallbacks(frame) }
            runCatching { root.overlay.remove(drawable) }
            if (running === this) running = null
            if (reason != "end") Log.d(TAG, "reduced unfold stopped ($reason)")
        }

        companion object {
            fun start(launcher: Launcher): Running? {
                val root = launcher.rootView ?: return null
                val drawable = UnfoldShadeDrawable(creaseX = root.width / 2f, reduced = true)
                drawable.setBounds(0, 0, root.width, root.height)
                val r = ReducedSheen(WeakReference(launcher), root, drawable)
                return try {
                    root.overlay.add(drawable)
                    handler.postDelayed(r.hardTimeout, HARD_TIMEOUT_MS)
                    root.postOnAnimation(r.frame)
                    Log.d(TAG, "unfold: reduced (sheen only)")
                    r
                } catch (t: Throwable) {
                    Log.e(TAG, "reduced unfold failed", t)
                    r.finish("error")
                    null
                }
            }
        }
    }

    /**
     * Drawn over home in the root view's overlay: the valley shadow in the crease (a gaussian that
     * widens as it fades, so it sweeps off rather than shrinking to a line) and a broad ramp toward
     * it, a warm persimmon bloom in its core, and the paper sheen travelling from the hinge to the
     * edges (added light). No stroke anywhere. One draw a frame and nothing allocated in it: the
     * gradients are built once (the ramp when the bounds are set) and each band is placed with the
     * canvas matrix, so no shader is changed (a new local matrix rebuilds the native shader).
     */
    private class UnfoldShadeDrawable(
        private val creaseX: Float,
        private val reduced: Boolean,
    ) : Drawable() {
        var progress = 0f
        private val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = gaussian(NAVY) }
        /** A broad gaussian hump, not the old linear tent: the tent's peak was a ridge right on the hinge. */
        private val ramp = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = gaussian(NAVY) }
        private val bloom = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            additive()
            shader = gaussian(PERSIMMON)
        }
        private val sheen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            additive()
            shader = gaussian(PAPER)
        }

        override fun draw(canvas: Canvas) {
            val t = progress
            val b = bounds
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            val half = maxOf(creaseX, w - creaseX).coerceAtLeast(1f)
            if (reduced) {
                drawSheen(canvas, h, half, FoldMotionTimeline.reducedSheenPosition(t), FoldMotionTimeline.reducedSheenStrength(t))
                return
            }
            // Broad ramp darkening toward the crease (both halves)
            val r = FoldMotionTimeline.creaseRamp(t)
            if (r > 0.004f) drawBand(canvas, ramp, creaseX, FoldMotionTimeline.RAMP_WIDTH * half, r, h)
            // The valley shadow, widening as it fades
            val s = FoldMotionTimeline.creaseShade(t)
            if (s > 0.004f) drawBand(canvas, shade, creaseX, FoldMotionTimeline.creaseWidth(t) * half, s, h)
            // Warm bloom in the crease core
            val bl = FoldMotionTimeline.bloom(t)
            if (bl > 0.004f) drawBand(canvas, bloom, creaseX, FoldMotionTimeline.BLOOM_WIDTH * half, bl, h)
            drawSheen(canvas, h, half, FoldMotionTimeline.sheenPosition(t), FoldMotionTimeline.sheenStrength(t))
        }

        private fun drawSheen(canvas: Canvas, h: Float, half: Float, position: Float, strength: Float) {
            if (strength <= 0.004f) return
            val offset = position * half
            drawBand(canvas, sheen, creaseX - offset, 0.09f * half, strength, h)
            drawBand(canvas, sheen, creaseX + offset, 0.09f * half, strength, h)
        }

        /** A gaussian band centred on [x], [width] px wide (its 1/e half-width), at [alpha]. */
        private fun drawBand(canvas: Canvas, paint: Paint, x: Float, width: Float, alpha: Float, h: Float) {
            if (width <= 0.5f) return
            val reach = GAUSS_REACH * width
            paint.alpha = (alpha.coerceIn(0f, 1f) * 255).toInt()
            // The shader spans x = -1..1; the canvas stretches it to the band
            val save = canvas.save()
            canvas.translate(x, 0f)
            canvas.scale(reach, 1f)
            canvas.drawRect(-1f, 0f, 1f, h, paint)
            canvas.restoreToCount(save)
        }

        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(colorFilter: ColorFilter?) = Unit

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

        companion object {
            private const val NAVY = 0xFF080C1A.toInt()
            private const val PERSIMMON = 0xFFE8643C.toInt()
            private const val PAPER = 0xFFECE4D6.toInt()

            /** The band reaches this many half-widths each side (exp(-2.5²) ≈ 0.2%). */
            private const val GAUSS_REACH = 2.5f
            private const val STOPS = 17

            /** exp(-z²) across z = -2.5..2.5, laid out over x = -1..1 (placed by the canvas). */
            fun gaussian(color: Int): Shader {
                val rgb = color and 0x00FFFFFF
                val colors = IntArray(STOPS)
                val positions = FloatArray(STOPS)
                for (i in 0 until STOPS) {
                    val p = i / (STOPS - 1f)
                    val z = GAUSS_REACH * (2f * p - 1f)
                    val a = (kotlin.math.exp(-(z * z)) * 255).toInt().coerceIn(0, 255)
                    colors[i] = (a shl 24) or rgb
                    positions[i] = p
                }
                return LinearGradient(-1f, 0f, 1f, 0f, colors, positions, Shader.TileMode.CLAMP)
            }

            private fun Paint.additive() {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    blendMode = BlendMode.PLUS
                } else {
                    xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
                }
            }
        }
    }

    // ---- Folders: open like a sheet unfolding ----

    /**
     * Adds the sheet motion to a folder's open or close [set] (FolderAnimationManager's): the
     * folder scales in vertically from its middle (the crease) with a slight tilt; closing runs
     * it backwards. Only the Folder view's scaleY, rotationX, pivot and camera distance are used
     * (the existing animation moves it and scales its content and footer, never the Folder
     * itself), and all four are put back when the set ends or is cancelled.
     */
    @JvmStatic
    fun decorateFolder(folder: View, set: AnimatorSet, opening: Boolean) {
        try {
            addFolderSheet(folder, set, opening)
        } catch (t: Throwable) {
            Log.e(TAG, "skipped (folder)", t)
        }
    }

    private fun addFolderSheet(folder: View, set: AnimatorSet, opening: Boolean) {
        val context = folder.context
        if (!isEnabled(context)) return
        val duration = getFolderAnimDuration(context).toLong()
        if (duration <= 0L) return
        val a = ValueAnimator.ofFloat(0f, 1f)
        a.duration = duration
        a.interpolator = if (opening) DecelerateInterpolator(1.6f) else AccelerateInterpolator(1.6f)
        val density = folder.resources.displayMetrics.density
        val sheet = FolderSheet(folder)
        a.addUpdateListener { anim ->
            if (!sheet.active) return@addUpdateListener
            val p = FoldMotionTimeline.sheetProgress(anim.animatedFraction, opening)
            folder.scaleY = FoldMotionTimeline.sheetScaleY(p)
            folder.rotationX = FoldMotionTimeline.sheetRotationX(p)
        }
        // Set on start (FolderAnimationManager sets the pivot when it builds the set) and put
        // back when the whole set ends, in the same callback pass as the Folder's own end
        // listener, so a closing folder never flashes back to full height before it is removed.
        set.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationStart(animation: Animator) {
                runCatching {
                    sheet.save()
                    folder.pivotX = folder.width / 2f
                    folder.pivotY = folder.height / 2f
                    folder.cameraDistance = CAMERA_DISTANCE_DP * density
                    val p0 = FoldMotionTimeline.sheetProgress(0f, opening)
                    folder.scaleY = FoldMotionTimeline.sheetScaleY(p0)
                    folder.rotationX = FoldMotionTimeline.sheetRotationX(p0)
                }.onFailure {
                    Log.e(TAG, "folder sheet failed", it)
                    sheet.restore()
                }
            }

            override fun onAnimationEnd(animation: Animator) = sheet.restore()
        })
        set.play(a)
    }

    /** The Folder's own transform before the sheet motion, put back once (idempotent). */
    private class FolderSheet(private val folder: View) {
        private var saved: FloatArray? = null
        val active: Boolean get() = saved != null

        fun save() {
            saved = floatArrayOf(folder.scaleY, folder.rotationX, folder.pivotX, folder.pivotY, folder.cameraDistance)
        }

        fun restore() {
            val s = saved ?: return
            saved = null
            runCatching {
                folder.scaleY = s[0]
                folder.rotationX = s[1]
                folder.pivotX = s[2]
                folder.pivotY = s[3]
                folder.cameraDistance = s[4]
            }
        }
    }

    private inline fun safely(where: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            Log.e(TAG, "skipped ($where)", t)
            runCatching { running?.finish("error") }
        }
    }
}
